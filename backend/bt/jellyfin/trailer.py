"""YouTube trailer cache for The Marquee.

A movie page asks for its trailer here: it is downloaded in the background, one at a time, straight
into this process, and then played from disk by the app's own player. Full quality, no ads, no browser
tab, seeking is instant. Files live at MEDIA_DIR/trailers/<id[:2]>/<id>.mp4, keyed by YouTube id so two
movies with the same trailer share one copy.

This runs here rather than in the offline cache worker (bt.downloader) because a trailer is a few tens
of megabytes and must be ready seconds after a page opens; a separate process would need IPC for that.
BT_TRAILERS=0 turns the downloads off (tests, offline machines): pages then offer nothing to play.
"""
from __future__ import annotations

import logging
import os
import queue
import re
import shutil
import threading
import time
from pathlib import Path
from typing import Optional

from .. import ytdl
from ..config import MEDIA_DIR

log = logging.getLogger("bt.jellyfin.trailer")

VID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
MAX_HEIGHT = 2160      # the highest H.264 a trailer offers (YouTube stops at 1080p); the app plays mp4
KEEP = 12              # trailers kept on disk; the least recently downloaded go first
FAIL_COOLDOWN_S = 900  # a trailer that just failed is not retried on every page view
STAGE_MAX_AGE_S = 24 * 3600  # interrupted staging dirs older than this are removed
MAX_SEEN = 200         # remembered outcomes before the oldest are forgotten

_lock = threading.Lock()
_jobs: dict[str, dict] = {}
_queue: "queue.Queue[str]" = queue.Queue()
_worker: Optional[threading.Thread] = None


def enabled() -> bool:
    return os.environ.get("BT_TRAILERS", "1").strip().lower() not in ("0", "false", "no", "off")


def root() -> Path:
    return MEDIA_DIR / "trailers"


def path(video_id: str) -> Path:
    """Where a trailer's merged mp4 lives once it is ready."""
    return root() / video_id[:2] / f"{video_id}.mp4"


def cached(video_id: str) -> bool:
    return bool(VID_RE.match(video_id or "")) and path(video_id).is_file()


def state(video_id: str) -> dict:
    """`ready` (on disk), `queued`/`downloading` (in progress), `error` (with a message) or `none`."""
    if cached(video_id):
        return {"status": "ready", "progress": 1.0, "error": ""}
    with _lock:
        job = _jobs.get(video_id)
        if not job:
            return {"status": "none", "progress": 0.0, "error": ""}
        return {"status": job["status"], "progress": round(float(job.get("progress") or 0.0), 3),
                "error": job.get("error") or ""}


def ensure(video_id: str, force: bool = False) -> dict:
    """Queue a download unless the trailer is cached, running, or failed too recently.
    `force` retries a failure right away (the player's "Try again")."""
    if not VID_RE.match(video_id or "") or not enabled() or cached(video_id):
        return state(video_id)
    with _lock:
        job = _jobs.get(video_id)
        if job and job["status"] in ("queued", "downloading"):
            return {"status": job["status"], "progress": round(float(job.get("progress") or 0.0), 3),
                    "error": job.get("error") or ""}
        if job and job["status"] == "error" and not force and time.monotonic() - job["at"] < FAIL_COOLDOWN_S:
            return {"status": "error", "progress": 0.0, "error": job.get("error") or ""}
        _remember(video_id, {"status": "queued", "progress": 0.0, "error": "", "at": time.monotonic()})
    _queue.put(video_id)
    _start()
    return state(video_id)


# ---------------------------------------------------------------- worker

def _remember(video_id: str, job: dict) -> None:
    """Record an outcome. Call with `_lock` held."""
    if len(_jobs) >= MAX_SEEN:
        for old in sorted(_jobs, key=lambda k: _jobs[k].get("at", 0.0))[:len(_jobs) - MAX_SEEN + 1]:
            _jobs.pop(old, None)
    _jobs[video_id] = job


def _set(video_id: str, status: str, progress: float = 0.0, error: str = "") -> None:
    with _lock:
        _remember(video_id, {"status": status, "progress": progress, "error": error, "at": time.monotonic()})


def _start() -> None:
    global _worker
    with _lock:
        if _worker is not None and _worker.is_alive():
            return
        _worker = threading.Thread(target=_run, name="jellyfin-trailers", daemon=True)
        _worker.start()


def _run() -> None:
    while True:
        video_id = _queue.get()
        try:
            _download(video_id)
        except Exception:  # one broken trailer must never stop the queue
            log.exception("trailer %s failed unexpectedly", video_id)
            _set(video_id, "error", error="The trailer could not be downloaded.")
        finally:
            _queue.task_done()


def _hook(video_id: str, d: dict) -> None:
    if d.get("status") != "downloading":
        return
    total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
    done = d.get("downloaded_bytes") or 0
    _set(video_id, "downloading", min(1.0, done / total) if total and done else 0.0)


def _download(video_id: str) -> None:
    """Download one trailer into the cache. Blocking; failures are recorded, never raised."""
    stage = root() / ".tmp" / video_id
    _set(video_id, "downloading")
    try:
        stage.mkdir(parents=True, exist_ok=True)
        result = ytdl.download(video_id, str(stage), MAX_HEIGHT, 0,
                               lambda d: _hook(video_id, d), origin="jellyfin-trailer")
        dest = path(video_id)
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(str(result["path"]), dest)
    except Exception as e:
        log.warning("trailer %s: %s", video_id, e)
        _set(video_id, "error", error=str(e)[:300] or type(e).__name__)
    else:
        log.info("trailer %s ready (%s)", video_id, dest)
        with _lock:
            _jobs.pop(video_id, None)
        _prune()
    finally:
        shutil.rmtree(stage, ignore_errors=True)


def _prune() -> None:
    try:
        files = sorted(root().glob("*/*.mp4"), key=lambda p: p.stat().st_mtime, reverse=True)
        for old in files[KEEP:]:
            old.unlink(missing_ok=True)
        # A download interrupted by a restart leaves its staging dir; drop the stale ones.
        cutoff = time.time() - STAGE_MAX_AGE_S
        with _lock:
            running = set(_jobs)
        for stage in (root() / ".tmp").glob("*"):
            if stage.name not in running and stage.is_dir() and stage.stat().st_mtime < cutoff:
                shutil.rmtree(stage, ignore_errors=True)
    except OSError as e:
        log.warning("could not prune the trailer cache: %s", e)
