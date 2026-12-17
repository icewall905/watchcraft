"""Unauthenticated probe for the homelab monitor (Syndex check `frontpage` on wc-api).

It answers only booleans, counts and profile ids, never content: ok is false when today's
Front Page has no AI overview hours after it was built, when a Regenerate has been pending far
longer than MANUAL_WAIT, or when local capture has queued work but finishes nothing."""
import time

from sqlmodel import func, select

from ..db import get_kv, session
from . import ai
from .master.schedule import MANUAL_WAIT
from .models import CaptureJob, Edition

INTRO_GRACE = 3 * 3600   # the nightly build plus a few master passes
MANUAL_STUCK = MANUAL_WAIT + 30 * 60
CAPTURE_STALL = 45 * 60


def frontpage(now: float | None = None) -> dict:
    now = now or time.time()
    problems: list[str] = []
    no_intro: list[int] = []
    stuck: list[int] = []
    with session() as s:
        latest = s.exec(select(Edition.profile_id, func.max(Edition.day)).group_by(Edition.profile_id)).all()
        for pid, day in latest:
            ed = s.exec(select(Edition).where(Edition.profile_id == pid, Edition.day == day)).first()
            if not ed or now - ed.updated_at > 36 * 3600:
                continue  # profile no longer reads The Front Page
            has_stories = any(sec.get('key') in ('lead', 'stories') and sec.get('entries') for sec in ed.sections)
            if ai.enabled() and has_stories and not ed.intro.strip() and now - ed.built_at > INTRO_GRACE:
                no_intro.append(pid)
            state = get_kv(f'watchcraft_master_manual:{pid}', {}, s=s)
            if state.get('requested_at', 0) > state.get('completed_at', 0) and now - state['requested_at'] > MANUAL_STUCK:
                stuck.append(pid)
        queued = s.exec(select(func.count()).select_from(CaptureJob).where(CaptureJob.status == 'queued',
                                                                            CaptureJob.next_run <= now)).one()
        last_done = s.exec(select(func.max(CaptureJob.updated_at)).where(CaptureJob.status.in_(('complete', 'partial', 'failed')))).one() or 0
    capture_stalled = bool(queued) and now - last_done > CAPTURE_STALL
    if no_intro:
        problems.append(f'Front Page without AI overview for profiles {no_intro}')
    if stuck:
        problems.append(f'Regenerate pending over {MANUAL_STUCK // 60} min for profiles {stuck}')
    if capture_stalled:
        problems.append(f'{queued} capture jobs due but none finished for {int((now - last_done) // 60)} min')
    return {'ok': not problems, 'problems': problems, 'no_intro': no_intro, 'regenerate_stuck': stuck,
            'capture_due': queued, 'capture_stalled': capture_stalled}
