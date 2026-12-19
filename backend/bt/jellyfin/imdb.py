"""IMDb ratings for The Marquee from IMDb's public dataset (title.ratings.tsv.gz).

Jellyseerr gives IMDb scores for films only, so shows (and films Seerr has no score for) are looked up here by
IMDb id. wc-api downloads the file (~8 MB, refreshed daily by IMDb; personal, non-commercial use) at most once a
day in a background thread and keeps it as a small SQLite table next to the app's data. Until the first download
has finished, lookups answer None. BT_IMDB=0 turns the downloads off (tests, offline machines).
"""
from __future__ import annotations

import gzip
import logging
import os
import re
import sqlite3
import threading
import time
from pathlib import Path

import httpx

from ..config import DATA_DIR

log = logging.getLogger(__name__)

URL = 'https://datasets.imdbws.com/title.ratings.tsv.gz'
MAX_AGE = 24 * 3600.0       # refresh once the table is a day old
RETRY_AFTER = 3600.0         # after a failed download
MIN_ROWS = 100_000           # a real file has ~1.5 M; fewer means a truncated or wrong download

# Tests swap in an httpx.MockTransport here.
transport: httpx.BaseTransport | None = None

_lock = threading.Lock()
_worker: threading.Thread | None = None
_failed_at = 0.0
_IMDB_ID = re.compile(r'tt(\d{5,10})')


def enabled() -> bool:
    return os.environ.get('BT_IMDB', '1').strip().lower() not in ('0', 'false', 'no', 'off')


def path() -> Path:
    return DATA_DIR / 'imdb-ratings.sqlite3'


def _age() -> float | None:
    try:
        return time.time() - path().stat().st_mtime
    except OSError:
        return None


def rating(imdb_id: str | None) -> float | None:
    """The IMDb average rating for a `tt…` id, or None (unknown id, no table yet, or too few votes to rate)."""
    m = _IMDB_ID.fullmatch((imdb_id or '').strip())
    if not m or not enabled():
        return None
    ensure_fresh()
    if not path().exists():
        return None
    try:
        con = sqlite3.connect(path().as_uri() + '?mode=ro', uri=True, timeout=2)
        try:
            row = con.execute('SELECT rating FROM ratings WHERE id = ?', (int(m.group(1)),)).fetchone()
        finally:
            con.close()
    except sqlite3.Error as e:
        log.warning('IMDb ratings table unreadable: %s', e)
        return None
    return row[0] if row and 0 <= row[0] <= 10 else None


def ensure_fresh() -> None:
    """Start a background download when the table is missing or a day old; never blocks the caller."""
    global _worker
    age = _age()
    if age is not None and age < MAX_AGE:
        return
    with _lock:
        if (_worker and _worker.is_alive()) or time.monotonic() - _failed_at < RETRY_AFTER and _failed_at:
            return
        _worker = threading.Thread(target=_refresh_safely, name='imdb-ratings', daemon=True)
        _worker.start()


def _refresh_safely() -> None:
    global _failed_at
    try:
        n = refresh()
        log.info('IMDb ratings table refreshed: %d titles', n)
    except Exception as e:  # noqa: BLE001 - a background job: log and retry later
        _failed_at = time.monotonic()
        log.warning('IMDb ratings download failed: %s', e)


def refresh() -> int:
    """Download the dataset and swap in a new table. Returns the number of rows."""
    tmp = path().with_suffix('.tmp')
    tmp.unlink(missing_ok=True)
    rows = 0
    con = sqlite3.connect(tmp)
    try:
        con.execute('CREATE TABLE ratings (id INTEGER PRIMARY KEY, rating REAL NOT NULL, votes INTEGER NOT NULL) WITHOUT ROWID')
        with httpx.Client(transport=transport, timeout=httpx.Timeout(60.0), follow_redirects=True) as cl:
            with cl.stream('GET', URL) as r:
                r.raise_for_status()
                lines = gzip.open(_Stream(r.iter_bytes()), 'rt', encoding='utf-8')
                batch: list[tuple[int, float, int]] = []
                for line in lines:
                    parts = line.rstrip('\n').split('\t')
                    m = _IMDB_ID.fullmatch(parts[0]) if len(parts) == 3 else None
                    if not m:
                        continue  # header or junk
                    try:
                        batch.append((int(m.group(1)), float(parts[1]), int(parts[2])))
                    except ValueError:
                        continue
                    if len(batch) >= 50_000:
                        con.executemany('INSERT OR REPLACE INTO ratings VALUES (?, ?, ?)', batch)
                        rows += len(batch)
                        batch.clear()
                con.executemany('INSERT OR REPLACE INTO ratings VALUES (?, ?, ?)', batch)
                rows += len(batch)
        if rows < MIN_ROWS:
            raise ValueError(f'only {rows} rows')
        con.commit()
    except BaseException:
        con.close()
        tmp.unlink(missing_ok=True)
        raise
    con.close()
    os.replace(tmp, path())
    return rows


class _Stream:
    """A file-like reader over httpx's byte iterator, so gzip can decompress while downloading."""

    def __init__(self, chunks):
        self._chunks = iter(chunks)
        self._buf = b''

    def readable(self) -> bool:
        return True

    def read(self, n: int = -1) -> bytes:
        while n < 0 or len(self._buf) < n:
            chunk = next(self._chunks, None)
            if chunk is None:
                break
            self._buf += chunk
        if n < 0:
            out, self._buf = self._buf, b''
        else:
            out, self._buf = self._buf[:n], self._buf[n:]
        return out
