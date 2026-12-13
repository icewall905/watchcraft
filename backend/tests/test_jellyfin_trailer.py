"""The Marquee trailer cache: background download, state reporting, pruning and the switch."""
import os
import time
from pathlib import Path

import pytest

from bt import ytdl
from bt.jellyfin import trailer

VID = 'abcdefghijk'


@pytest.fixture(autouse=True)
def cache(monkeypatch, tmp_path):
    """Point the cache at a temp dir, enable the downloads, and leave each test an empty queue."""
    monkeypatch.setattr(trailer, 'MEDIA_DIR', tmp_path)
    monkeypatch.setenv('BT_TRAILERS', '1')
    # In-process downloads: a spawned child would not see the tests' fake ytdl.download.
    monkeypatch.setattr(trailer, '_fetch', trailer._fetch_inline)
    with trailer._lock:
        trailer._jobs.clear()
    drain()
    yield tmp_path
    drain()


def drain():
    while not trailer._queue.empty():
        trailer._queue.get_nowait()


def test_state_is_none_until_a_trailer_is_asked_for():
    assert trailer.state(VID) == {'status': 'none', 'progress': 0.0, 'error': ''}
    assert trailer.state('short') == {'status': 'none', 'progress': 0.0, 'error': ''}
    assert not trailer.cached(VID)


def test_download_puts_the_mp4_in_the_cache(monkeypatch, cache):
    seen = {}

    def fake_download(video_id, workdir, max_height=1080, rate_limit=0, hook=None, origin='worker'):
        seen.update(video_id=video_id, max_height=max_height, origin=origin)
        out = Path(workdir) / f'{video_id}.mp4'
        out.write_bytes(b'mp4')
        if hook:
            hook({'status': 'downloading', 'total_bytes': 100, 'downloaded_bytes': 50})
            hook({'status': 'finished'})
        return {'path': str(out), 'height': 1080, 'vcodec': 'avc1', 'acodec': 'mp4a', 'title': 'Trailer', 'info': {}}

    monkeypatch.setattr(ytdl, 'download', fake_download)
    trailer._download(VID)

    assert seen['video_id'] == VID and seen['origin'] == 'jellyfin-trailer'
    assert seen['max_height'] == trailer.MAX_HEIGHT == 2160  # top quality, not the offline cache's default
    assert trailer.cached(VID) and trailer.state(VID)['status'] == 'ready'
    assert trailer.path(VID).read_bytes() == b'mp4'
    assert not (cache / 'trailers' / '.tmp' / VID).exists()  # staging is cleaned up
    with trailer._lock:
        assert VID not in trailer._jobs


def test_a_failed_download_is_remembered_and_not_retried_at_once(monkeypatch):
    def blocked(*a, **kw):
        raise ytdl.YtBlocked('HTTP Error 429: Too Many Requests')

    monkeypatch.setattr(ytdl, 'download', blocked)
    trailer._download(VID)

    st = trailer.state(VID)
    assert st['status'] == 'error' and '429' in st['error']
    assert trailer.ensure(VID)['status'] == 'error'
    assert trailer._queue.empty()


def test_ensure_queues_once_and_force_retries_a_failure(monkeypatch):
    monkeypatch.setattr(trailer, '_start', lambda: None)
    assert trailer.ensure(VID)['status'] == 'queued'
    assert trailer.ensure(VID)['status'] == 'queued'
    assert trailer._queue.qsize() == 1

    trailer._set(VID, 'error', error='YouTube blocked the request.')
    assert trailer.ensure(VID)['status'] == 'error'
    assert trailer._queue.qsize() == 1
    assert trailer.ensure(VID, force=True)['status'] == 'queued'
    assert trailer._queue.qsize() == 2


def test_downloads_can_be_switched_off(monkeypatch):
    monkeypatch.setenv('BT_TRAILERS', '0')
    assert not trailer.enabled()
    assert trailer.ensure(VID)['status'] == 'none'
    assert trailer._queue.empty()


def test_progress_is_reported_while_downloading():
    trailer._hook(VID, {'status': 'downloading', 'total_bytes': 200, 'downloaded_bytes': 50})
    assert trailer.state(VID) == {'status': 'downloading', 'progress': 0.25, 'error': ''}
    trailer._hook(VID, {'status': 'downloading', 'total_bytes_estimate': 200, 'downloaded_bytes': 400})
    assert trailer.state(VID)['progress'] == 1.0


def test_pruning_keeps_the_newest_trailers(cache):
    made = []
    for i in range(trailer.KEEP + 2):
        p = cache / 'trailers' / f'{i:02d}' / f'{i:011d}.mp4'
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(b'mp4')
        os.utime(p, (1_000_000 + i, 1_000_000 + i))
        made.append(p)

    trailer._prune()

    left = sorted(cache.glob('trailers/*/*.mp4'))
    assert len(left) == trailer.KEEP
    assert made[0] not in left and made[1] not in left and made[-1] in left


def test_pruning_drops_stale_staging_dirs(cache):
    old, fresh = cache / 'trailers' / '.tmp' / 'old', cache / 'trailers' / '.tmp' / 'new'
    for d in (old, fresh):
        d.mkdir(parents=True)
        (d / 'part.mp4').write_bytes(b'partial')
    stale = time.time() - trailer.STAGE_MAX_AGE_S - 60
    os.utime(old, (stale, stale))

    trailer._prune()

    assert not old.exists() and fresh.exists()


class _ListQueue:
    def __init__(self):
        self.items = []

    def put(self, item):
        self.items.append(item)


def test_the_download_process_runs_niced_rate_capped_and_reports_progress(monkeypatch, tmp_path):
    seen = {}
    monkeypatch.setattr(os, 'nice', lambda n: seen.setdefault('nice', n))

    def fake_download(video_id, workdir, max_height=1080, rate_limit=0, hook=None, origin='worker'):
        seen.update(rate_limit=rate_limit, origin=origin)
        for done in (0, 1, 2, 50, 100):  # 1% steps are reported, sub-percent jitter is not
            hook({'status': 'downloading', 'total_bytes': 200, 'downloaded_bytes': done})
        return {'path': str(tmp_path / f'{video_id}.mp4')}

    monkeypatch.setattr(ytdl, 'download', fake_download)
    out = _ListQueue()
    trailer._child_main(VID, str(tmp_path), 1234, out)

    assert seen == {'nice': trailer.CHILD_NICE, 'rate_limit': 1234, 'origin': 'jellyfin-trailer'}
    assert out.items == [('progress', 0.0), ('progress', 0.01), ('progress', 0.25), ('progress', 0.5),
                         ('done', str(tmp_path / f'{VID}.mp4'))]


def test_a_failure_in_the_download_process_comes_back_as_a_message(monkeypatch, tmp_path):
    monkeypatch.setattr(os, 'nice', lambda n: 0)
    monkeypatch.setattr(ytdl, 'download', lambda *a, **kw: (_ for _ in ()).throw(ytdl.YtBlocked('HTTP Error 429')))
    out = _ListQueue()
    trailer._child_main(VID, str(tmp_path), 0, out)
    assert out.items == [('error', 'HTTP Error 429')]


def _child_ok(video_id, stage, rate_limit, out):
    out.put(('progress', 0.5))
    out.put(('done', f'{stage}/{video_id}.mp4'))


def _child_dies(video_id, stage, rate_limit, out):
    os._exit(3)


def test_a_real_child_process_hands_back_progress_and_the_path(tmp_path):
    seen = []
    assert trailer._fetch_in_child(VID, str(tmp_path), seen.append, target=_child_ok) == f'{tmp_path}/{VID}.mp4'
    assert seen == [0.5]


def test_a_child_that_dies_is_an_error_not_a_hang(tmp_path):
    with pytest.raises(RuntimeError, match='exit 3'):
        trailer._fetch_in_child(VID, str(tmp_path), lambda p: None, target=_child_dies)
