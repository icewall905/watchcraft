"""Captured media as files: write/read/delete, legacy BLOB rows, background migration, eviction."""
import pytest
from sqlmodel import SQLModel
from bt import db, config
from bt.db import init_db, session
from bt.hub import assets, capture
from bt.hub.models import CapturedAsset, ContentItem
from bt.models import Profile


@pytest.fixture(autouse=True)
def fresh():
    with db.engine.begin() as c: c.exec_driver_sql('DROP TABLE IF EXISTS content_fts')
    SQLModel.metadata.drop_all(db.engine); init_db()
    yield
    SQLModel.metadata.drop_all(db.engine); init_db()


def test_write_read_delete():
    a = CapturedAsset(item_id=300, kind='image', mime='image/png', data=b'')
    assets.write(a, b'hello')
    assert a.path == '2c/300-image' and a.data == b'' and a.size == 5
    assert (config.ASSETS_DIR / a.path).read_bytes() == b'hello'
    assert assets.read(a) == b'hello'
    with session() as s:
        s.add(a); s.commit()
        row = s.get(CapturedAsset, (300, 'image'))
        assert assets.read(row) == b'hello' and assets.total_size(s) == 5
        assets.delete(s, row); s.commit()
        assert s.get(CapturedAsset, (300, 'image')) is None
    assert not (config.ASSETS_DIR / '2c/300-image').exists()


def test_legacy_blob_read_and_migration_batches():
    with session() as s:
        for i in range(1, 6):
            s.add(CapturedAsset(item_id=i, kind='image', mime='image/png', data=b'blob%d' % i, size=5))
        s.commit()
        assert assets.read(s.get(CapturedAsset, (2, 'image'))) == b'blob2'
    assert assets.migrate_batch(limit=3) == 3
    assert assets.migrate_batch(limit=3) == 2
    assert assets.migrate_batch(limit=3) == 0  # idempotent
    with session() as s:
        for i in range(1, 6):
            a = s.get(CapturedAsset, (i, 'image'))
            assert a.path and a.data == b'' and a.size == 5 and assets.read(a) == b'blob%d' % i


def test_missing_file_reads_empty():
    assert assets.read(CapturedAsset(item_id=9, kind='image', mime='x', data=b'', path='09/9-image')) == b''


def _seed(n):
    with session() as s:
        s.add(Profile(name='P')); 
        for i in range(n):
            s.add(ContentItem(url=f'https://x.test/{i}', title=str(i), type='news', provider='t'))
        s.commit()


def test_cap_without_eviction_fails_and_with_eviction_drops_oldest(monkeypatch):
    monkeypatch.setattr(capture, 'hub_worker_allowed', lambda s, p: True)
    monkeypatch.setattr(capture, 'visible', lambda s, p, i: True)
    monkeypatch.setattr(capture, '_valid_asset', lambda k, m, d: True)
    monkeypatch.setattr(capture, 'asset_cap', lambda s: 10)
    capture.save_asset(1, 1, 'image', 'u', b'aaaaaa', 'image/png')
    with pytest.raises(ValueError, match='limit'):
        capture.save_asset(1, 2, 'image', 'u', b'bbbbbb', 'image/png')
    monkeypatch.setattr(capture, 'get_settings', lambda s: {'local_library': {'asset_evict_oldest': True}})
    capture.save_asset(1, 2, 'image', 'u', b'bbbbbb', 'image/png')
    with session() as s:
        assert s.get(CapturedAsset, (1, 'image')) is None
        assert assets.read(s.get(CapturedAsset, (2, 'image'))) == b'bbbbbb'
    assert not (config.ASSETS_DIR / '01/1-image').exists()
    with pytest.raises(ValueError, match='limit'):  # bigger than the whole cap
        capture.save_asset(1, 3, 'image', 'u', b'c' * 11, 'image/png')
