import time

import pytest
from fastapi.testclient import TestClient
from sqlmodel import SQLModel

from bt import db
from bt.db import init_db, save_setting, session
from bt.hub import ai, health_probe
from bt.hub.models import CaptureJob, Edition

STORIES = [{'key': 'lead', 'entries': [{'item_id': 1}]}]


@pytest.fixture(autouse=True)
def fresh_db(monkeypatch):
    with db.engine.begin() as conn:
        conn.exec_driver_sql('DROP TABLE IF EXISTS content_fts')
    SQLModel.metadata.drop_all(db.engine)
    init_db()
    monkeypatch.setattr(ai, 'enabled', lambda: True)
    yield


def edition(pid, intro='', built_ago=0.0, day='2026-12-17'):
    now = time.time()
    with session() as s:
        s.add(Edition(profile_id=pid, day=day, intro=intro, sections=STORIES, built_at=now - built_ago, updated_at=now))
        s.commit()


def test_healthy_when_editions_have_an_overview():
    edition(1, intro='A calm day [1].', built_ago=8 * 3600)
    edition(2, built_ago=600)  # just built: the overview may still come
    assert health_probe.frontpage() == {'ok': True, 'problems': [], 'no_intro': [], 'regenerate_stuck': [],
                                        'capture_due': 0, 'capture_stalled': False}


def test_missing_overview_hours_after_the_build_fails():
    edition(1, built_ago=8 * 3600)
    out = health_probe.frontpage()
    assert not out['ok'] and out['no_intro'] == [1]


def test_missing_overview_is_fine_without_ai(monkeypatch):
    monkeypatch.setattr(ai, 'enabled', lambda: False)
    edition(1, built_ago=8 * 3600)
    assert health_probe.frontpage()['ok']


def test_regenerate_pending_too_long_fails():
    edition(1, intro='x [1].')
    save_setting('watchcraft_master_manual:1', {'requested_at': time.time() - 2 * 3600, 'completed_at': 0})
    save_setting('watchcraft_master_manual:2', {'requested_at': time.time() - 60, 'completed_at': 0})
    edition(2, intro='x [1].')
    out = health_probe.frontpage()
    assert out['regenerate_stuck'] == [1] and not out['ok']


def test_capture_queue_that_finishes_nothing_fails():
    now = time.time()
    with session() as s:
        s.add(CaptureJob(profile_id=1, item_id=1, status='queued', next_run=0, updated_at=now))
        s.add(CaptureJob(profile_id=1, item_id=2, status='complete', updated_at=now - 3 * 3600))
        s.commit()
    out = health_probe.frontpage()
    assert out['capture_stalled'] and out['capture_due'] == 1 and not out['ok']
    with session() as s:
        s.add(CaptureJob(profile_id=1, item_id=3, status='complete', updated_at=now - 60))
        s.commit()
    assert health_probe.frontpage()['ok']


def test_probe_is_reachable_without_signing_in():
    from bt.main import app
    r = TestClient(app).get('/api/health/frontpage')
    assert r.status_code == 200 and r.json()['ok'] is True
