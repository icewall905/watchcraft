"""Captured media (pictures, clips, PDFs) as files under ASSETS_DIR; capturedasset rows hold only metadata.

Legacy rows keep their bytes in `data` (path == ''); `read` serves both, `migrate_batch` moves them over.
"""
import asyncio
import logging
import os
from pathlib import Path

from sqlalchemy import case, func, text, update
from sqlmodel import Session, select

from .. import config
from ..db import session
from .models import CapturedAsset

log = logging.getLogger(__name__)
BATCH_ROWS = 50
BATCH_BYTES = 64_000_000


def rel_path(iid: int, kind: str) -> str:
    return f'{iid % 256:02x}/{iid}-{kind}'


def _abs(rel: str) -> Path:
    root = config.ASSETS_DIR
    p = (root / rel).resolve()
    if root not in p.parents:
        raise ValueError('Asset path escapes the assets directory.')
    return p


def _put(rel: str, data: bytes) -> None:
    p = _abs(rel)
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_name(f'{p.name}.{os.getpid()}.tmp')
    try:
        tmp.write_bytes(data)
        os.replace(tmp, p)
    finally:
        tmp.unlink(missing_ok=True)


def read(asset: CapturedAsset) -> bytes:
    """Bytes of an asset; b'' when the file is missing (treated as an unreadable capture)."""
    if not asset.path:
        return bytes(asset.data or b'')
    try:
        return _abs(asset.path).read_bytes()
    except (FileNotFoundError, ValueError):
        log.warning('asset file missing: %s', asset.path)
        return b''


def write(asset: CapturedAsset, data: bytes) -> None:
    """Store bytes as a file and point the row at it. Caller adds/commits the row."""
    rel = asset.path or rel_path(asset.item_id, asset.kind)
    _put(rel, data)
    asset.path, asset.data, asset.size = rel, b'', len(data)


def delete(s: Session, asset: CapturedAsset) -> None:
    """Delete the row (not committed) and its file."""
    if asset.path:
        try:
            _abs(asset.path).unlink(missing_ok=True)
        except ValueError:
            pass
    s.delete(asset)


def size_expr():
    """Byte size per row, also for legacy rows saved without a size."""
    return case((CapturedAsset.size > 0, CapturedAsset.size), else_=func.length(CapturedAsset.data))


def total_size(s: Session) -> int:
    return int(s.exec(select(func.coalesce(func.sum(CapturedAsset.size), 0))).one())


def evict_oldest(s: Session, need: int, keep: tuple[int, str] | None = None) -> int:
    """Delete oldest assets (insertion order) until `need` bytes are freed. Returns bytes freed.
    Deletes nothing (returns 0) when even all other assets would not free enough."""
    if need <= 0:
        return 0
    picked, freed = [], 0
    for a in s.exec(select(CapturedAsset).order_by(text('rowid'))):
        if freed >= need:
            break
        if keep and (a.item_id, a.kind) == keep:
            continue
        picked.append(a)
        freed += a.size
    if freed < need:
        return 0
    for a in picked:
        delete(s, a)
    s.flush()
    return freed


def migrate_batch(limit: int = BATCH_ROWS) -> int:
    """Move up to `limit` legacy BLOB rows to files. Idempotent; returns rows moved."""
    moved = 0
    with session() as s:
        rows = s.exec(select(CapturedAsset.item_id, CapturedAsset.kind, CapturedAsset.data)
                      .where(CapturedAsset.path == '', func.length(CapturedAsset.data) > 0).limit(limit)).all()
        budget = BATCH_BYTES
        for iid, kind, data in rows:
            rel = rel_path(iid, kind)
            _put(rel, bytes(data))
            # Core UPDATE: no ORM events, so kid-safe verdicts for these pictures stay valid.
            s.exec(update(CapturedAsset).where(CapturedAsset.item_id == iid, CapturedAsset.kind == kind,
                                               CapturedAsset.path == '')
                   .values(path=rel, data=b'', size=func.max(CapturedAsset.size, len(data))))
            moved += 1
            budget -= len(data)
            if budget <= 0:
                break
        s.commit()
    return moved


async def migrate_loop(pause: float = 0.5) -> None:
    """Background: drain legacy rows in small transactions so the app stays responsive."""
    await asyncio.sleep(30)
    total = 0
    while True:
        try:
            n = await asyncio.to_thread(migrate_batch)
        except Exception:  # noqa: BLE001 — retry later; never take the app down
            log.exception('asset migration batch failed')
            await asyncio.sleep(60)
            continue
        total += n
        if not n:
            if total:
                log.info('asset migration done: %d rows moved; run scripts/vacuum_db.py to reclaim space', total)
            return
        await asyncio.sleep(pause)
