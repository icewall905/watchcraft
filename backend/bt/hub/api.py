"""/api/hub — The Hub endpoints. Contract: docs/HUB.md. All data is profile-scoped."""
import hashlib
import json
import math
import re
import time
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import Response
from pydantic import BaseModel, Field as Input
from sqlalchemy import case, func, or_, text
from sqlmodel import Session, delete, select

from .. import curation
from ..access import CHILD_CURATOR_ACTIONS, KID_LOCKED, boards_allowed, hub_allowed, is_child, require_admin, require_hub
from ..api.core import profile_id
from ..config import DATA_DIR
from ..db import get_settings, save_setting, session
from ..models import AgentEvent, Download, Profile, Setting
from . import activity, ai, engine, kidsafe, memes, polling, repair, scout, slots, watchers
from . import assets
from .models import (Alert, Briefing, BriefingIssue, CaptureJob, CapturedAsset, CapturedPage, Collection, CollectionItem, ContentItem, Curator, CuratorDiscovery,
                     CuratorRun, CuratorSource, Edition, HubLesson, HubPreferenceCore, ItemState, ItemVerdict, MasterQueue, MemeExample, MemeFormat, MemeTrend, MemeTrendState, PageRevision, SavedSearch, ScoutPlan, ScoutRun, ScoutReportConfig, ScoutReportIssue, SitemapEntry, Source, SourceCheck, Topic, TopicItem, WatcherRevision)
from .models import StoryItem, MoodBoard, MoodPin, KidSafeVerdict
from .master import views as curation_views
from .master.cluster import same_story, title_key
from .providers import PROVIDERS, TYPE_KEYS, TYPES
from .templates import TEMPLATES

router = APIRouter(prefix='/hub', tags=['The Hub'], dependencies=[Depends(require_hub)])
MAX_CURATORS = 50


@router.get('/shelf')
def shelf_status(response: Response, pid: int = Depends(profile_id)):
    """Actual local inventory for this profile; reading never schedules work."""
    from .shelf import snapshot
    from .shelf_maintenance import status
    from ..agent.shelf import snapshot as video_snapshot
    response.headers['Cache-Control'] = 'private, no-store'
    with session() as s:
        inventory = snapshot(s, pid)
        inventory['videos'] = video_snapshot(s, pid, inventory['as_of'])
        inventory['maintenance'] = status(s, pid)
        return inventory


# ---------- helpers

def owned(s: Session, model, oid: int, pid: int):
    row = s.get(model, oid)
    if not row or getattr(row, 'profile_id', None) != pid:
        raise HTTPException(404, f'{model.__name__} not found')
    return row


def visible_ids(pid: int):
    """Item ids this profile may see: found by its curators, or touched by it. A child profile
    sees only those that passed the kid-safe check."""
    found = select(CuratorDiscovery.item_id).where(CuratorDiscovery.profile_id == pid).union(
        select(ItemState.item_id).where(ItemState.profile_id == pid))
    if curation_views.child(pid):
        return kidsafe.safe_ids(pid).where(KidSafeVerdict.item_id.in_(found))
    return found


def can_see(s: Session, pid: int, item_id: int) -> bool:
    seen = bool(s.exec(select(CuratorDiscovery.id).where(CuratorDiscovery.profile_id == pid, CuratorDiscovery.item_id == item_id)).first()
                or s.get(ItemState, (pid, item_id)))
    return seen and (not is_child(s, pid) or kidsafe.is_safe(s, item_id, pid))


def kid_guard(s: Session, pid: int) -> None:
    """Grown-up-only branch of an endpoint children may otherwise call."""
    if is_child(s, pid):
        raise HTTPException(403, KID_LOCKED)


def state_dict(st: ItemState | None) -> dict:
    if not st:
        return {'saved': False, 'favorite': False, 'read_later': False, 'archived': False, 'dismissed': False,
                'read_at': None, 'notes': '', 'tags': [], 'rating': 0}
    return {k: getattr(st, k) for k in ('saved', 'favorite', 'read_later', 'archived', 'dismissed', 'read_at', 'notes', 'tags', 'rating')}


def serialize(s: Session, pid: int, items: list[ContentItem]) -> list[dict]:
    if not items:
        return []
    ids = [i.id for i in items]
    states = {st.item_id: st for st in s.exec(select(ItemState).where(ItemState.profile_id == pid, ItemState.item_id.in_(ids))).all()}
    finds: dict[int, list] = {}
    for d, name in s.exec(select(CuratorDiscovery, Curator.name).join(Curator, Curator.id == CuratorDiscovery.curator_id)
                          .where(CuratorDiscovery.profile_id == pid, CuratorDiscovery.item_id.in_(ids))).all():
        finds.setdefault(d.item_id, []).append((d, name))
    images = set(s.exec(select(CapturedAsset.item_id).where(CapturedAsset.kind == 'image', CapturedAsset.item_id.in_(ids))).all())
    videos = set(s.exec(select(CapturedAsset.item_id).where(CapturedAsset.kind == 'video', CapturedAsset.item_id.in_(ids))).all())
    kid = is_child(s, pid)
    if kid:
        # Defence in depth: whatever query produced these, a child gets only kid-safe items, and
        # pictures only once the vision model checked them. Clips are never vision-checked.
        safe, pictured = kidsafe.safe_set(s, ids, pid), kidsafe.image_set(s, ids, pid)
        items = [i for i in items if i.id in safe]
        images &= pictured
        videos = set()
    out = []
    for i in items:
        f = sorted(finds.get(i.id, []), key=lambda x: -(x[0].score or 0))
        row = i.model_dump(exclude={'body'})
        if kid:
            row['kid_safe'] = True
            if i.id not in pictured:
                row['image'] = ''
                meta = dict(row.get('meta') or {})
                meta.pop('media', None)
                row['meta'] = meta
        out.append({**row, 'state': state_dict(states.get(i.id)),
                    'score': f[0][0].score if f else None, 'reason': f[0][0].reason if f else '',
                    'curator_names': list(dict.fromkeys(n for _, n in f)),
                    'curator_ids': list(dict.fromkeys(d.curator_id for d, _ in f)),
                    'local_image': i.id in images, 'local_video': i.id in videos})
    return out


def _clip_list(v, n=20, size=200) -> list[str]:
    return [str(x).strip()[:size] for x in (v or []) if str(x).strip()][:n]


_STOPWORDS = frozenset('the a an and or of for to in on with from this that your you it its at by is are was were how why what when'
                        ' new best top review guide tutorial watch video edition part using make made really very more most about just'.split())


def _clean_terms(values: list[str] | None) -> list[str]:
    """Words the person typed as the reason, bounded and lowercased."""
    out: list[str] = []
    for value in values or []:
        word = re.sub(r'\s+', ' ', str(value)).strip().lower()[:40]
        if len(word) >= 2 and word not in out:
            out.append(word)
    return out[:3]


def _salient(item, c) -> list[str]:
    """Up to three distinctive title words, skipping words the curator is set up to follow.

    Hyphens split rather than join. A title that is a URL slug would otherwise be learned as
    one long token like "university-ai-assistant-lec", which matches nothing else it is meant
    to describe.
    """
    tokens = r"[a-z][a-z'’]{2,}"
    own = set(re.findall(tokens, ' '.join([c.name, c.subject, *c.keywords, *c.queries, *c.aliases]).lower()))
    words = re.findall(tokens, (item.title or '').lower())
    from .meme_quality import GENERIC_MEME_TERMS
    neutral = GENERIC_MEME_TERMS if getattr(item, 'type', '') == 'meme' else ()
    return [w for w in dict.fromkeys(words) if w not in _STOPWORDS and w not in own and w not in neutral][:3]


# ---------- registry / counts

@router.get('/registry')
def registry():
    return {'types': [{'key': k, 'label': l, 'icon': i} for k, l, i in TYPES], 'providers': [p.info() for p in PROVIDERS.values()]}


@router.get('/counts')
def counts(pid: int = Depends(profile_id)):
    with session() as s:
        read = select(ItemState.item_id).where(ItemState.profile_id == pid, or_(ItemState.read_at != None, ItemState.dismissed == True))  # noqa: E711
        curated = curation_views.has_verdicts(s, pid)
        found = select(CuratorDiscovery.item_id).where(CuratorDiscovery.profile_id == pid)
        if curated:
            # Only what the curator chose to feature: a badge is an invitation, not a backlog.
            found = select(ItemVerdict.item_id).where(ItemVerdict.profile_id == pid, ItemVerdict.tier == 'feature',
                                                      curation_views.visible(pid, ItemVerdict.item_id))
        if is_child(s, pid):
            found = kidsafe.safe_ids(pid).where(KidSafeVerdict.item_id.in_(found))
        unread = s.exec(select(func.count(func.distinct(ContentItem.id))).where(
            ContentItem.id.in_(found), ContentItem.id.not_in(read))).one()
        alerts = s.exec(select(func.count()).select_from(Alert).where(Alert.profile_id == pid, Alert.state == 'new',
                                                                       or_(Alert.snooze_until == None, Alert.snooze_until < time.time()))).one()  # noqa: E711
        news = s.exec(select(func.count(func.distinct(ContentItem.id))).where(
            ContentItem.id.in_(found), ContentItem.type.in_(['news', 'article']),
            func.coalesce(ContentItem.published_at, ContentItem.first_seen) >= time.time() - 86400)).one()
        from .moodboard_share import unseen_count
        from ..commonroom.api import new_count as commonroom_new
        return {'discover_unread': unread, 'alerts_new': alerts, 'news_today': news,
                'boards_shared_new': unseen_count(s, pid) if boards_allowed(s, pid) else 0,
                'commonroom': commonroom_new(s, pid)}


# ---------- items

def fts_query(q: str) -> str:
    """User text → safe FTS5 query: quoted phrases kept, -term excluded, others prefix-matched."""
    phrases = re.findall(r'"([^"]+)"', q)
    rest = re.sub(r'"[^"]*"', ' ', q)
    pos, neg = [], []
    for tok in re.findall(r'-?[\w.\-]+', rest):
        (neg if tok.startswith('-') and len(tok) > 1 else pos).append(tok.lstrip('-'))
    clean = lambda t: '"' + t.replace('"', '') + '"'  # noqa: E731
    parts = [clean(p) for p in phrases] + [clean(t) + '*' for t in pos if t]
    expr = ' AND '.join(parts)
    if expr and neg:
        expr += ' ' + ' '.join(f'NOT {clean(t)}' for t in neg)
    return expr


def tag_terms(q: str, *, negated: bool = False) -> list[str]:
    """Plain words from a user query, for matching item tags. Phrases are skipped; -terms are the negated set."""
    rest = re.sub(r'"[^"]*"', ' ', q)
    words = [w for w in re.findall(r'-?[\w.]+', rest) if len(w) > 1 and w.startswith('-') == negated]
    return [w.lstrip('-').lower() for w in words][:6]


def _tag_match(terms: list[str], pid: int):
    """Items whose source tags (meta.tags) or this profile's own tags match any term."""
    like = ' OR '.join(f'lower(je.value) LIKE :t{i}' for i in range(len(terms)))
    params = {f't{i}': f'%{t}%' for i, t in enumerate(terms)}
    source = text("SELECT ci.id FROM contentitem ci, "
                  "json_each(CASE WHEN json_valid(ci.meta) THEN ci.meta ELSE '{}' END, '$.tags') je "
                  f'WHERE {like}').bindparams(**params)
    mine = text("SELECT ist.item_id FROM itemstate ist, "
                "json_each(CASE WHEN json_valid(ist.tags) THEN ist.tags ELSE '[]' END) je "
                f'WHERE ist.profile_id = :pid AND ({like})').bindparams(pid=pid, **params)
    return or_(ContentItem.id.in_(source), ContentItem.id.in_(mine))


def item_query(pid: int, *, section='discover', q='', type='', provider='', curator: int | None = None, saved=False,
               unread=False, favorite=False, read_later=False, archived=False, min_score: float | None = None,
               since: float | None = None, until: float | None = None, collection: int | None = None, topic: int | None = None):
    st = ItemState
    stmt = select(ContentItem).outerjoin(st, (st.item_id == ContentItem.id) & (st.profile_id == pid))
    if section in ('library', 'all') or saved or favorite or read_later or archived or collection or topic:
        stmt = stmt.where(ContentItem.id.in_(visible_ids(pid)))
    else:
        stmt = stmt.where(ContentItem.id.in_(select(CuratorDiscovery.item_id).where(CuratorDiscovery.profile_id == pid)))
        if curation_views.child(pid):
            stmt = stmt.where(kidsafe.ok(ContentItem.id, pid))
        stmt = stmt.where(or_(st.dismissed == None, st.dismissed == False))  # noqa: E711
    if section == 'library':
        stmt = stmt.where(or_(st.saved == True, st.favorite == True, st.read_later == True, st.archived == True))
        if not archived:
            stmt = stmt.where(or_(st.archived == None, st.archived == False))  # noqa: E711
    if section == 'news':
        stmt = stmt.where(ContentItem.type.in_(['news', 'article']))
    if q:
        hits = []
        expr = fts_query(q)
        if expr:
            hits.append(ContentItem.id.in_(text('SELECT rowid FROM content_fts WHERE content_fts MATCH :q').bindparams(q=expr)))
        terms = tag_terms(q)
        if terms:
            # A tag match surfaces an item even when the word is absent from its text.
            hits.append(_tag_match(terms, pid))
        if hits:
            stmt = stmt.where(or_(*hits))
        excluded = tag_terms(q, negated=True)
        if excluded:
            # -term excludes tagged items too, not only items whose text mentions it.
            stmt = stmt.where(~_tag_match(excluded, pid))
    if type:
        stmt = stmt.where(ContentItem.type.in_(type.split(',')))
    if provider:
        stmt = stmt.where(ContentItem.provider.in_(provider.split(',')))
    if curator or min_score is not None:
        sub = select(CuratorDiscovery.item_id).where(CuratorDiscovery.profile_id == pid)
        if curator:
            sub = sub.where(CuratorDiscovery.curator_id == curator)
        if min_score is not None:
            sub = sub.where(CuratorDiscovery.score >= min_score)
        stmt = stmt.where(ContentItem.id.in_(sub))
    if saved: stmt = stmt.where(st.saved == True)
    if favorite: stmt = stmt.where(st.favorite == True)
    if read_later: stmt = stmt.where(st.read_later == True)
    if archived and section == 'library': stmt = stmt.where(st.archived == True)
    if unread: stmt = stmt.where(st.read_at == None)  # noqa: E711
    when = func.coalesce(ContentItem.published_at, ContentItem.first_seen)
    if since and section == 'discover':
        # Discover is about what curators found recently, whatever the publication date.
        stmt = stmt.where(ContentItem.id.in_(select(CuratorDiscovery.item_id).where(
            CuratorDiscovery.profile_id == pid, CuratorDiscovery.found_at >= since)))
    elif since: stmt = stmt.where(when >= since)
    if until: stmt = stmt.where(when <= until)
    if collection:
        stmt = stmt.where(ContentItem.id.in_(select(CollectionItem.item_id).where(CollectionItem.collection_id == collection)))
    if topic:
        stmt = stmt.where(ContentItem.id.in_(select(TopicItem.item_id).where(TopicItem.topic_id == topic)))
    return stmt


@router.get('/items')
def items(section: str = 'discover', q: str = '', type: str = '', provider: str = '', curator: int | None = None,
          saved: bool = False, unread: bool = False, favorite: bool = False, read_later: bool = False, archived: bool = False,
          min_score: float | None = None, since: float | None = None, until: float | None = None, sort: str = 'newest',
          collection: int | None = None, topic: int | None = None, offset: int = 0, limit: int = 30,
          curation: str = 'curated', pid: int = Depends(profile_id)):
    limit = max(1, min(limit, 100))
    with session() as s:
        if collection: owned(s, Collection, collection, pid)
        if topic: owned(s, Topic, topic, pid)
        stmt = item_query(pid, section=section, q=q, type=type, provider=provider, curator=curator, saved=saved, unread=unread,
                          favorite=favorite, read_later=read_later, archived=archived, min_score=min_score, since=since,
                          until=until, collection=collection, topic=topic)
        # Feeds show what the curator kept; what you saved yourself is never filtered.
        mine = section == 'library' or saved or favorite or read_later or archived or collection or topic
        if (curation != 'all' or curation_views.child(pid)) and not mine:
            stmt = stmt.where(curation_views.curated(pid, ContentItem.id))
        total = s.exec(select(func.count()).select_from(stmt.subquery())).one()
        if sort == 'best':
            final = select(ItemVerdict.final).where(ItemVerdict.item_id == ContentItem.id,
                                                    ItemVerdict.profile_id == pid).scalar_subquery()
            stmt = stmt.order_by(final.desc().nulls_last(), ContentItem.first_seen.desc())
        elif sort == 'relevance':
            best = select(func.max(CuratorDiscovery.score)).where(CuratorDiscovery.item_id == ContentItem.id,
                                                                  CuratorDiscovery.profile_id == pid).scalar_subquery()
            stmt = stmt.order_by(best.desc().nulls_last(), ContentItem.first_seen.desc())
        elif sort == 'published':
            stmt = stmt.order_by(func.coalesce(ContentItem.published_at, ContentItem.first_seen).desc())
        elif sort == 'saved' and section == 'library':
            stmt = stmt.order_by(ItemState.saved_at.desc().nulls_last())
        else:
            stmt = stmt.order_by(ContentItem.first_seen.desc(), ContentItem.id.desc())
        rows = s.exec(stmt.offset(max(0, offset)).limit(limit)).all()
        return {'items': serialize(s, pid, list(rows)), 'total': total}


def related(s: Session, pid: int, item: ContentItem, n=6) -> list[ContentItem]:
    words = [w for w in re.findall(r'[\w-]{4,}', item.title.lower()) if w not in ai.STOP][:6]
    if not words:
        return []
    expr = ' OR '.join('"' + w + '"' for w in words)
    ids = [r[0] for r in s.exec(text('SELECT rowid FROM content_fts WHERE content_fts MATCH :q ORDER BY rank LIMIT 40').bindparams(q=expr)).all()]
    ids = [i for i in ids if i != item.id]
    if not ids:
        return []
    allowed = set(s.exec(select(ContentItem.id).where(ContentItem.id.in_(ids), ContentItem.id.in_(visible_ids(pid)))).all())
    keep = [i for i in ids if i in allowed][:n]
    found = {i.id: i for i in s.exec(select(ContentItem).where(ContentItem.id.in_(keep))).all()}
    return [found[i] for i in keep if i in found]


@router.get('/items/{iid}')
def item(iid: int, pid: int = Depends(profile_id)):
    with session() as s:
        it = s.get(ContentItem, iid)
        if not it or not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        out = serialize(s, pid, [it])[0]
        out['body'] = it.body[:kidsafe.BODY] if is_child(s, pid) else it.body  # a child reads what was judged
        job = s.get(CaptureJob, (pid, iid))
        out['capture'] = job.model_dump() if job else None
        video_id = it.meta.get('video_id') if it.type == 'video' else None
        download = s.get(Download, video_id) if video_id else None
        out['media_status'] = download.status if download else None
        out['local_assets'] = list(s.exec(select(CapturedAsset.kind).where(CapturedAsset.item_id == iid)).all())
        snapshot = s.get(CapturedPage, iid)
        out['capture_truncated'] = bool(snapshot and snapshot.truncated)
        out['local_links'] = []
        if snapshot:
            links = []
            for link in snapshot.links:
                try:
                    links.append((engine.canonical_url(link['url']), link['label']))
                except (ValueError, KeyError):
                    continue
            targets = {row.url: row.id for row in s.exec(select(ContentItem).where(
                ContentItem.url.in_([url for url, _ in links]), ContentItem.id.in_(visible_ids(pid)))).all()}
            out['local_links'] = [{'id': targets[url], 'label': label} for url, label in links
                                  if url in targets and targets[url] != iid]
        out['curators'] = [{'id': c.id, 'name': c.name, 'found_at': d.found_at, 'score': d.score, 'reason': d.reason, 'query': d.query}
                           for d, c in s.exec(select(CuratorDiscovery, Curator).join(Curator, Curator.id == CuratorDiscovery.curator_id)
                                              .where(CuratorDiscovery.item_id == iid, CuratorDiscovery.profile_id == pid)).all()]
        out['collections'] = list(s.exec(select(CollectionItem.collection_id).join(Collection, Collection.id == CollectionItem.collection_id)
                                         .where(CollectionItem.item_id == iid, Collection.profile_id == pid)).all())
        out['topics'] = list(s.exec(select(TopicItem.topic_id).join(Topic, Topic.id == TopicItem.topic_id)
                                    .where(TopicItem.item_id == iid, Topic.profile_id == pid)).all())
        out['related'] = serialize(s, pid, related(s, pid, it))
        return out


class FeedbackIn(BaseModel):
    curator_id: int
    verdict: str = Input(pattern='^(more|less)$')
    # What to learn when the title has nothing distinctive: the person said it instead.
    terms: list[str] | None = None


@router.post('/items/{iid}/curator-feedback')
def curator_feedback(iid: int, body: FeedbackIn, pid: int = Depends(profile_id)):
    """Tell a curator to prefer or de-prioritise finds shaped like this one. Real, explainable tuning."""
    from . import engine
    with session() as s:
        if not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        c = owned(s, Curator, body.curator_id, pid)
        item = s.get(ContentItem, iid)
        terms = _clean_terms(body.terms) or _salient(item, c)
        if not terms:
            raise HTTPException(422, 'Nothing distinctive in this finding to learn from.')
        keep, drop = ('tuned_up', 'tuned_down') if body.verdict == 'more' else ('tuned_down', 'tuned_up')
        values = _clip_list(getattr(c, keep))
        added = [t for t in terms if t not in values]
        # The newest feedback wins: a word moves out of the opposite list, and the oldest words make room.
        setattr(c, keep, (values + added)[-20:])
        setattr(c, drop, [t for t in _clip_list(getattr(c, drop)) if t not in terms])
        profile = s.get(Profile, pid)
        profile_prefs = dict(profile.prefs or {}) if profile else {}
        feedback_at = dict(profile_prefs.get('curator_feedback_at') or {})
        direction = 'up' if body.verdict == 'more' else 'down'
        for term in terms:
            feedback_at[f'{c.id}:{direction}:{str(term).casefold()}'] = time.time()
        profile_prefs['curator_feedback_at'] = {k: feedback_at[k] for k in list(feedback_at)[-200:]}
        if profile:
            profile.prefs = profile_prefs
            s.add(profile)
        s.add(c); s.commit(); s.refresh(c)
        return {'curator_id': c.id, 'verdict': body.verdict, 'added': added,
                'tuned_up': c.tuned_up, 'tuned_down': c.tuned_down}


@router.get('/capture/status')
def capture_status(pid: int = Depends(profile_id)):
    with session() as s:
        rows = s.exec(select(CaptureJob.status, func.count()).where(CaptureJob.profile_id == pid)
                      .group_by(CaptureJob.status)).all()
        used = assets.total_size(s)
        from .capture import asset_cap
        config = get_settings(s)['local_library']
        return {'counts': dict(rows), 'asset_bytes': used, 'asset_limit': asset_cap(s), **config}


class CaptureSettingsIn(BaseModel):
    enabled: bool
    asset_max_mb: int = Input(ge=50, le=200_000)  # files on disk since 011b731, not DB rows
    # Saving replaces the whole setting, so every field has to be here or it is lost.
    rescue: bool = True
    asset_evict_oldest: bool = False


@router.put('/capture/settings', dependencies=[Depends(require_admin)])
def set_capture_settings(body: CaptureSettingsIn):
    save_setting('local_library', body.model_dump())
    return body.model_dump()


@router.post('/capture/retry-failed')
def retry_failed_captures(pid: int = Depends(profile_id)):
    with session() as s:
        rows = s.exec(select(CaptureJob).where(CaptureJob.profile_id == pid,
                      CaptureJob.status.in_(['failed', 'partial']))).all()
        queued = 0
        for job in rows:
            if can_see(s, pid, job.item_id):
                job.status, job.attempts, job.next_run, job.error = 'queued', 0, 0, ''
                s.add(job)
                queued += 1
        s.commit()
        return {'queued': queued}


IMG_CACHE = DATA_DIR / 'imgcache'
IMG_MAX_BYTES = 5_000_000
IMG_TYPES = ('image/jpeg', 'image/png', 'image/gif', 'image/webp', 'image/avif')
IMG_CACHE_FILES = 2000
_img_pruned_at = [0.0]


def _image_mime(data: bytes) -> str:
    """Trust the bytes, not the Content-Type header."""
    if data.startswith(b'\xff\xd8\xff'):
        return 'image/jpeg'
    if data.startswith(b'\x89PNG\r\n\x1a\n'):
        return 'image/png'
    if data.startswith((b'GIF87a', b'GIF89a')):
        return 'image/gif'
    if data.startswith(b'RIFF') and data[8:12] == b'WEBP':
        return 'image/webp'
    if data[4:12] in (b'ftypavif', b'ftypavis'):
        return 'image/avif'
    return ''


def _prune_img_cache(now: float) -> None:
    """Keep the cache bounded; a household sees thousands of pictures over a year."""
    if now - _img_pruned_at[0] < 3600:
        return
    _img_pruned_at[0] = now
    files = [p for p in IMG_CACHE.rglob('*') if p.is_file()]
    if len(files) <= IMG_CACHE_FILES:
        return
    files.sort(key=lambda p: p.stat().st_mtime)
    for old in files[:len(files) - IMG_CACHE_FILES]:
        old.unlink(missing_ok=True)


@router.get('/items/{iid}/image')
def item_image(iid: int, pid: int = Depends(profile_id)):
    """Serve the publisher's picture through us, so the household's address never reaches them.

    Only an item's own stored image is served: this is not a general URL fetcher. Cached on
    disk by URL, because a feed re-renders the same pictures on every visit.
    """
    with session() as s:
        item = s.get(ContentItem, iid)
        if not item or not item.image or not can_see(s, pid, iid):
            raise HTTPException(404, 'No picture for this item.')
        if is_child(s, pid):
            # Only the captured bytes the vision model saw; the remote picture may differ.
            asset = s.get(CapturedAsset, (iid, 'image')) if kidsafe.image_ok(s, iid, pid) else None
            if not asset:
                raise HTTPException(404, 'No picture for this item.')
            return Response(assets.read(asset), media_type=asset.mime, headers={'Cache-Control': 'private, no-store',
                                                                         'X-Content-Type-Options': 'nosniff'})
        url = item.image
    try:
        url = curation.canonical(url)
    except ValueError:
        raise HTTPException(404, 'No picture for this item.')
    key = hashlib.sha256(url.encode()).hexdigest()
    path = IMG_CACHE / key[:2] / key
    if path.is_file():
        data = path.read_bytes()
        mime = _image_mime(data)
        if mime:
            return Response(data, media_type=mime, headers={'Cache-Control': 'private, max-age=86400'})
        path.unlink(missing_ok=True)
    try:
        data, _, _ = curation.fetch(url, kinds=IMG_TYPES, limit=IMG_MAX_BYTES, with_metadata=True)
    except Exception:  # noqa: BLE001 — a missing picture is not an error worth surfacing
        raise HTTPException(404, 'That picture could not be fetched.')
    mime = _image_mime(data)
    if not mime:
        raise HTTPException(404, 'That picture is not a supported image.')
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        _prune_img_cache(time.time())
    except OSError:
        pass  # a full disk must not break the card
    return Response(data, media_type=mime, headers={'Cache-Control': 'private, max-age=86400'})


@router.api_route('/items/{iid}/assets/{kind}', methods=['GET', 'HEAD'])
def item_asset(iid: int, kind: str, request: Request, w: int | None = None, pid: int = Depends(profile_id)):
    """A captured asset; `w` asks for a small pre-made WebP preview of the picture instead."""
    if kind not in ('image', 'document', 'video'):
        raise HTTPException(404, 'Asset not found')
    from . import thumbs
    with session() as s:
        if not can_see(s, pid, iid):
            raise HTTPException(404, 'Asset not found')
        if is_child(s, pid) and not (kind == 'image' and kidsafe.image_ok(s, iid, pid)):
            raise HTTPException(404, 'Asset not found')
        size = thumbs.width(w) if kind == 'image' else None
        if size:
            data = thumbs.get(s, iid, size)
            if data is None:
                raise HTTPException(404, 'Asset not found')
            # The browser may keep a preview, but only for the profile that asked for it.
            return Response(content=data if request.method != 'HEAD' else b'', media_type='image/webp',
                            headers={'X-Content-Type-Options': 'nosniff', 'Cache-Control': 'private, max-age=86400',
                                     'Vary': 'X-Profile-Id', 'Content-Length': str(len(data))})
        asset = s.get(CapturedAsset, (iid, kind))
        if not asset:
            raise HTTPException(404, 'Asset not found')
        data, mime = assets.read(asset), asset.mime
        if not data:
            raise HTTPException(404, 'Asset not found')
    headers = {'X-Content-Type-Options': 'nosniff', 'Content-Security-Policy': 'sandbox',
               'Cache-Control': 'private, no-store', 'Accept-Ranges': 'bytes'}
    status = 200
    length = len(data)
    value = request.headers.get('range') if request.method == 'GET' else None
    if value:
        match = re.fullmatch(r'bytes=(\d*)-(\d*)', value)
        if not match or not any(match.groups()):
            return Response(status_code=416, headers={**headers, 'Content-Range': f'bytes */{length}'})
        a, b = match.groups()
        start = int(a) if a else max(0, length - int(b))
        end = min(int(b), length - 1) if a and b else length - 1
        if start >= length or end < start:
            return Response(status_code=416, headers={**headers, 'Content-Range': f'bytes */{length}'})
        headers['Content-Range'] = f'bytes {start}-{end}/{length}'
        data, status = data[start:end + 1], 206
    headers['Content-Length'] = str(len(data))
    return Response(content=data if request.method != 'HEAD' else b'', status_code=status, media_type=mime, headers=headers)


@router.post('/items/{iid}/capture/queue')
def queue_item_capture(iid: int, pid: int = Depends(profile_id)):
    from .capture import enqueue
    with session() as s:
        s.exec(text('BEGIN IMMEDIATE'))
        if not s.get(ContentItem, iid) or not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        job = enqueue(s, pid, iid, retry=True)
        s.commit(); s.refresh(job)
        return job.model_dump()


@router.post('/items/{iid}/capture')
def capture_item(iid: int, pid: int = Depends(profile_id)):
    """Capture readable page text for an existing, visible item."""
    from .extract import extract_page
    with session() as s:
        it = s.get(ContentItem, iid)
        if not it or not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        url = it.url
    try:
        data, final, _ = curation.fetch(url, kinds=curation.HTML_TYPES, limit=3_000_000, with_metadata=True)
        page = extract_page(data, final)
        if not page['body']:
            raise ValueError('No readable text was found on this page.')
    except Exception as exc:
        raise HTTPException(422, f'Could not capture readable content: {engine._safe_error(exc)}') from exc
    summary = ''
    if ai.enabled():
        try:
            summary = ai.summarize_items([page]).get(0, '')
        except Exception:  # noqa: BLE001 — preserve capture if AI is unavailable
            pass
    with session() as s:
        it = s.get(ContentItem, iid)
        if not it or it.url != url or not can_see(s, pid, iid) or not hub_allowed(s, pid):
            raise HTTPException(404, 'Item not found')
        it.body = page['body']
        if summary:
            it.enrichment = {**it.enrichment, 'summary': summary}
        s.add(it); s.flush(); engine.index(s, it); s.commit()
    return {'ok': True}


class StateIn(BaseModel):
    saved: bool | None = None
    favorite: bool | None = None
    read_later: bool | None = None
    archived: bool | None = None
    dismissed: bool | None = None
    read: bool | None = None
    notes: str | None = Input(default=None, max_length=20000)
    tags: list[str] | None = None
    rating: int | None = Input(default=None, ge=-1, le=1)


def _apply_state(s: Session, pid: int, iid: int, data: dict) -> ItemState:
    st = s.get(ItemState, (pid, iid)) or ItemState(profile_id=pid, item_id=iid)
    if 'read' in data:
        st.read_at = (st.read_at or time.time()) if data.pop('read') else None
    if data.get('saved') and not st.saved:
        st.saved_at = time.time()
    if 'tags' in data:
        data['tags'] = list(dict.fromkeys(t.strip().lower()[:40] for t in data['tags'] if t.strip()))[:30]
    for k, v in data.items():
        setattr(st, k, v)
    s.add(st)
    return st


@router.post('/items/{iid}/state')
def set_state(iid: int, body: StateIn, pid: int = Depends(profile_id)):
    with session() as s:
        if not s.get(ContentItem, iid) or not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        st = _apply_state(s, pid, iid, body.model_dump(exclude_none=True))
        s.commit(); s.refresh(st)
        return state_dict(st)


class BulkStateIn(StateIn):
    item_ids: list[int] = Input(min_length=1, max_length=200)


@router.post('/items/state')
def set_state_many(body: BulkStateIn, pid: int = Depends(profile_id)):
    """Apply one state change to several items, e.g. every source of one story."""
    data = body.model_dump(exclude_none=True)
    ids = list(dict.fromkeys(data.pop('item_ids')))
    with session() as s:
        allowed = [i for i in ids if s.get(ContentItem, i) and can_see(s, pid, i)]
        if not allowed:
            raise HTTPException(404, 'Item not found')
        for iid in allowed:
            _apply_state(s, pid, iid, dict(data))
        s.commit()
        return {'updated': len(allowed)}


class ArticleFeedbackIn(BaseModel):
    rating: Literal[-1, 0, 1, 2] = 0
    chips: list[str] = Input(default_factory=list, max_length=20)
    text: str = Input(default='', max_length=1000)


@router.post('/items/{iid}/feedback')
def article_feedback(iid: int, body: ArticleFeedbackIn, pid: int = Depends(profile_id)):
    """Article-facing adapter to the same durable feedback and learner used by videos."""
    from ..api.core import FeedbackIn as SharedFeedbackIn, add_feedback
    with session() as s:
        feedback = add_feedback(SharedFeedbackIn(content_type='article', item_id=iid,
                               rating=body.rating, chips=_clip_list(body.chips, 20, 80),
                               text=body.text.strip()), pid=pid, s=s)
        result = {'state': state_dict(s.get(ItemState, (pid, iid))),
                  'feedback': feedback.model_dump(mode='json')}
    try:
        from .article_preferences import changed
        changed(pid)
    except Exception:
        # Durable feedback succeeded; a later learner/scheduler pass can refresh ranking.
        import logging
        logging.getLogger(__name__).exception('Article feedback refresh deferred')
    return result


class UrlIn(BaseModel):
    url: str = Input(max_length=2000)


@router.post('/items/import')
def import_url(body: UrlIn, pid: int = Depends(profile_id)):
    """Manual URL submission: extract the page and save it to the Library."""
    url = body.url.strip()
    if url.startswith('http://'):
        url = 'https://' + url[7:]
    try:
        data = PROVIDERS['page'].fetch(url, '')[0]
    except ValueError as e:
        raise HTTPException(422, str(e))
    except Exception:
        raise HTTPException(502, 'Could not fetch that page. Check the URL and that it is publicly reachable.')
    with session() as s:
        it = engine.upsert(s, data, 'page')
        if not it:
            raise HTTPException(422, 'Use a public HTTPS URL.')
        st = s.get(ItemState, (pid, it.id)) or ItemState(profile_id=pid, item_id=it.id)
        if not st.saved:
            st.saved, st.saved_at = True, time.time()
        s.add(st); s.commit()
        return serialize(s, pid, [it])[0]


NEWS_WINDOW = 3000          # items grouped and ranked per request; more than this sets total_capped
NEWS_PAGE, NEWS_PAGE_MAX, NEWS_LEGACY_PAGE = 30, 100, 300
NEWS_LATE_MAX = 500         # For you: stories arriving mid-visit appended after the visit's ranking
NEWS_MEMBERS_MAX = 2000     # extra stored-story members loaded for one page beyond the window
NEWS_FALLBACK_SPAN = 3 * 86400  # title-grouped coverage this far above a Latest cursor counts as already shown


def _casefold(value):
    return value.casefold() if isinstance(value, str) else value


def unicode_casefold(s: Session) -> None:
    """SQLite lower() only folds ASCII; register Python casefold so Danish/German keywords (Æ, Ø, Å, Ö, ß) match."""
    s.connection().connection.driver_connection.create_function('wc_casefold', 1, _casefold, deterministic=True)


def topic_match(t: Topic):
    """One topic membership rule for News: linked via TopicItem, or a keyword in title/summary (Unicode
    case-insensitive). Needs unicode_casefold(s) on the session first."""
    words = [str(k).strip().casefold() for k in (t.keywords or []) if str(k).strip()] or \
            ([t.name.strip().casefold()] if (t.name or '').strip() else [])
    title_hay = func.wc_casefold(func.coalesce(ContentItem.title, ''))
    summary_hay = func.wc_casefold(func.coalesce(ContentItem.summary, ''))
    conds = [ContentItem.id.in_(select(TopicItem.item_id).where(TopicItem.topic_id == t.id))]
    for w in words:
        conds += [title_hay.contains(w, autoescape=True), summary_hay.contains(w, autoescape=True)]
    return or_(*conds)


def _news_rows(s: Session, pid: int, stmt, extra: bool = False) -> list[dict]:
    """Light rows for grouping/ranking; full serialization is left for the returned page only."""
    enrich = ContentItem.enrichment
    has_summary = case((func.json_valid(enrich) == 1,
                        case((func.json_type(enrich, '$.summary') == 'text',
                              func.length(func.trim(func.json_extract(enrich, '$.summary')))), else_=0)), else_=0)
    cols = [ContentItem.id, ContentItem.title, ContentItem.published_at, ContentItem.first_seen, ContentItem.publisher,
            ContentItem.provider, ContentItem.type, StoryItem.story_id, ItemState.read_at, has_summary]
    rows = [{'id': r[0], 'title': r[1], 'published_at': r[2], 'first_seen': r[3], 'publisher': r[4], 'provider': r[5],
             'type': r[6], 'story_id': r[7], 'state': {'read_at': r[8]}, 'enrichment': {'summary': 'y' if r[9] else ''}}
            for r in s.execute(stmt.with_only_columns(*cols).outerjoin(StoryItem, StoryItem.item_id == ContentItem.id)).all()]
    if extra and rows:
        by_id = {r['id']: r for r in rows}
        ids = list(by_id)
        for r in rows:
            r['curator_ids'], r['local_image'] = [], False
        for n in range(0, len(ids), 900):
            chunk = ids[n:n + 900]
            for iid, cid in s.exec(select(CuratorDiscovery.item_id, CuratorDiscovery.curator_id).where(
                    CuratorDiscovery.profile_id == pid, CuratorDiscovery.item_id.in_(chunk))).all():
                if cid not in by_id[iid]['curator_ids']:
                    by_id[iid]['curator_ids'].append(cid)
            for iid in s.exec(select(CapturedAsset.item_id).where(CapturedAsset.kind == 'image', CapturedAsset.item_id.in_(chunk))).all():
                by_id[iid]['local_image'] = True
    return rows


@router.get('/news')
def news(days: int = 7, topic: int | None = None, curation: str = 'curated', mode: str = 'latest',
         seed: str = '', visit_at: float | None = None, limit: int | None = None, cursor: str = '',
         pid: int = Depends(profile_id)):
    """Recent articles grouped by the curator's stored stories, with title fallback, one page at a time.

    Muted topics and the selected topic filter in SQL before any window, so quiet topics stay reachable.
    latest pages by keyset (latest desc, key); mode=foryou ranks up to NEWS_WINDOW items once per visit
    (seed + visit_at, deterministic) and pages by offset into that ranking. `next_cursor` continues;
    `total_stories` counts stories from this page onward (all of them on the first page). A call with
    neither limit nor cursor returns the first NEWS_LEGACY_PAGE stories, as before pagination."""
    from . import news_mix
    if mode not in ('latest', 'foryou'):
        raise HTTPException(422, 'mode must be latest or foryou')
    now = time.time()
    if visit_at is not None and not math.isfinite(visit_at):
        raise HTTPException(422, 'visit_at must be a finite timestamp')
    days = max(1, min(days, 90))
    page_size = NEWS_LEGACY_PAGE if limit is None and not cursor else max(1, min(limit or NEWS_PAGE, NEWS_PAGE_MAX))
    tag = news_mix.params_tag(mode, days, topic, curation)
    position = None
    if cursor:
        try:
            raw = news_mix.decode_cursor(cursor)
            if raw.get('t') != tag:
                raise ValueError('cursor belongs to another list')
            if mode == 'foryou':
                # The cursor carries its visit (it wins over params), so later pages rank exactly like the first.
                position = {'o': max(0, int(raw['o'])), 'v': float(raw['v']), 's': str(raw['s'])}
                visit_at, seed = position['v'], position['s']
            else:
                position = {'l': float(raw['l']), 'k': str(raw['k'])}
            if not all(math.isfinite(position[f]) for f in ('v', 'l') if f in position):
                raise ValueError('invalid cursor')
        except (ValueError, KeyError, TypeError, OverflowError):
            raise HTTPException(422, 'invalid cursor')
    visit_at = min(visit_at or now, now)
    seed = seed or str(visit_at)
    since = (visit_at if mode == 'foryou' else now) - days * 86400
    when = func.coalesce(ContentItem.published_at, ContentItem.first_seen)
    with session() as s:
        unicode_casefold(s)
        if topic is not None:
            owned(s, Topic, topic, pid)
        topics = s.exec(select(Topic).where(Topic.profile_id == pid, Topic.kind == 'news')).all()
        base = item_query(pid, section='news', topic=None).where(when >= since)
        if curation != 'all' or curation_views.child(pid):
            base = base.where(curation_views.curated(pid, ContentItem.id))
        for t in topics:
            if t.muted:
                base = base.where(~topic_match(t))
        follow = next((t for t in topics if t.id == topic), None)
        if follow:
            base = base.where(topic_match(follow))
        newest = (when.desc(), ContentItem.id.desc())
        previous_visit, new_count = None, 0
        if mode == 'foryou':
            # The window is what existed when the visit began, so it cannot shift between pages; stories
            # that arrive later are fetched apart (oldest arrival first) and ranked after it.
            rows = _news_rows(s, pid, base.where(ContentItem.first_seen <= visit_at).order_by(*newest)
                              .limit(NEWS_WINDOW + 1), extra=True)
            capped = len(rows) > NEWS_WINDOW
            rows = rows[:NEWS_WINDOW]
            rows += _news_rows(s, pid, base.where(ContentItem.first_seen > visit_at)
                               .order_by(ContentItem.first_seen.asc(), ContentItem.id.asc()).limit(NEWS_LATE_MAX), extra=True)
            seen, previous_visit = news_mix.prior(s, pid, [r['id'] for r in rows], visit_at)
            ranked = news_mix.rank(news_mix.group_rows(rows), seen=seen, seed=seed, visit_at=visit_at,
                                   previous_visit=previous_visit)
            new_count = sum(1 for g in ranked if g.get('new'))
            offset = position['o'] if position else 0
            page = ranked[offset:offset + page_size]
            remaining = max(0, len(ranked) - offset)
            articles = sum(len(g['items']) for g in ranked[offset:])
            next_cursor = news_mix.encode_cursor({'t': tag, 'o': offset + len(page), 'v': visit_at, 's': seed}) \
                if page and offset + len(page) < len(ranked) else None
        else:
            stmt = base
            if position:
                stmt = stmt.where(when <= position['l'])
            rows = _news_rows(s, pid, stmt.order_by(*newest).limit(NEWS_WINDOW + 1))
            capped = len(rows) > NEWS_WINDOW
            rows = rows[:NEWS_WINDOW]
            above: set[int] = set()
            if position and rows:
                # Coverage just above the cursor belongs to stories already shown: fetch it so title-grouped
                # stories fold together and drop out, instead of resurfacing their older reports.
                near = _news_rows(s, pid, base.where(when > position['l'], when <= position['l'] + NEWS_FALLBACK_SPAN)
                                  .order_by(when.asc(), ContentItem.id.asc()).limit(1000))
                above = {r['id'] for r in near}
                rows = sorted(rows + near, key=lambda r: (-(r['published_at'] or r['first_seen'] or 0), -r['id']))
            groups = news_mix.group_rows(rows)
            if position:
                story_ids = list({g['story_id'] for g in groups if g['story_id'] is not None})
                passed: set[int] = set()
                for n in range(0, len(story_ids), 900):
                    passed.update(s.exec(base.where(when > position['l'], StoryItem.story_id.in_(story_ids[n:n + 900]))
                                         .with_only_columns(StoryItem.story_id).distinct()
                                         .join(StoryItem, StoryItem.item_id == ContentItem.id)).all())
                c_latest, c_key = position['l'], position['k']
                groups = [g for g in groups if g['story_id'] not in passed
                          and not any(i['id'] in above for i in g['items'])
                          and (g['latest'] < c_latest or (g['latest'] == c_latest and g['key'] > c_key))]
            if capped and rows:
                # Stories whose newest item sits at the window's oldest edge go to the next page.
                floor = min((r['published_at'] or r['first_seen'] or 0) for r in rows if r['id'] not in above)
                complete = [g for g in groups if g['latest'] > floor]
                groups = complete or groups
            page = groups[:page_size]
            remaining = len(groups)
            articles = sum(len(g['items']) for g in groups)
            last = page[-1] if page else None
            next_cursor = news_mix.encode_cursor({'t': tag, 'l': last['latest'], 'k': last['key']}) \
                if last and (len(groups) > len(page) or capped) else None
        # A capped window can cut a stored story's older coverage: load the page's remaining members
        # (same visibility, mutes, topic and range filters), so counts and sources are complete.
        page_stories = {g['story_id']: g for g in page if g['story_id'] is not None}
        if page_stories and capped:
            have = {i['id'] for g in page for i in g['items']}
            members = s.execute(base.where(ContentItem.id.in_(select(StoryItem.item_id).where(
                StoryItem.story_id.in_(list(page_stories)))), ContentItem.id.not_in(have))
                .with_only_columns(ContentItem.id, StoryItem.story_id).join(StoryItem, StoryItem.item_id == ContentItem.id)
                .order_by(*newest).limit(NEWS_MEMBERS_MAX)).all()
            for iid, sid in members:
                g = page_stories[sid]
                g['items'] = [*g['items'], {'id': iid}]
        # Serialize only this page's articles, in one pass.
        page_ids = [i['id'] for g in page for i in g['items']]
        full: dict[int, dict] = {}
        for n in range(0, len(page_ids), 900):
            chunk = s.exec(select(ContentItem).where(ContentItem.id.in_(page_ids[n:n + 900]))).all()
            full.update((d['id'], d) for d in serialize(s, pid, list(chunk)))
        selected = []
        for g in page:
            items = [full[i['id']] for i in g['items'] if i['id'] in full]
            selected.append({'key': g['key'], 'story_id': g['story_id'], 'title': g['title'], 'latest': g['latest'],
                             'items': items, **news_mix.coverage(items),
                             **({'seen': g.get('seen', False), 'new': g.get('new', False)} if mode == 'foryou' else {})})
        body = {'groups': selected, 'topics': [topic_dict(s, t) for t in topics], 'mode': mode,
                'previous_visit': previous_visit, 'new_count': new_count, 'target_articles': 100,
                'article_count': sum(len(g['items']) for g in selected), 'story_count': len(selected),
                'next_cursor': next_cursor, 'total_stories': remaining, 'total_articles': articles, 'total_capped': capped, 'limit': page_size,
                **({'seed': seed, 'visit_at': visit_at} if mode == 'foryou' else {})}
        if not cursor:
            from .news_supply import snapshot as news_supply
            body['supply'] = news_supply(s, pid)
        return body


NEWS_REFRESH_COOLDOWN = 15 * 60  # a curator that ran this recently has nothing new to find yet


@router.post('/news/refresh')
def news_refresh(pid: int = Depends(profile_id)):
    """Pull to refresh: send every article collector that has not run lately out for more now.

    Runs start in the background (the next_run lease prevents overlap); the reader's feed reloads
    at once and the new stories land as each run finishes. Returns how many collectors went out."""
    from .news_supply import news_curators
    now = time.time()
    with session() as s:
        started, busy, fresh = [], 0, 0
        for c in news_curators(s, pid):
            if c.last_status in ('running', 'queued') and c.next_run > now:
                busy += 1
            elif c.last_run and now - c.last_run < NEWS_REFRESH_COOLDOWN:
                fresh += 1
            else:
                c.next_run, c.last_status = 0, 'queued'
                s.add(c)
                started.append(c.id)
        s.commit()
    for cid in started:
        engine.start(cid)
    return {'started': len(started), 'running': busy, 'recent': fresh,
            'next_at': None if started or busy or not fresh else now + NEWS_REFRESH_COOLDOWN}


class NewsSeenIn(BaseModel):
    item_ids: list[int] = Input(max_length=300)
    visit_at: float


@router.post('/news/seen')
def news_seen(body: NewsSeenIn, pid: int = Depends(profile_id)):
    """Record which News articles this visit showed, so the next visit leads with others."""
    if not math.isfinite(body.visit_at):
        raise HTTPException(422, 'visit_at must be a finite timestamp')
    from . import news_mix
    with session() as s:
        return {'recorded': news_mix.record(s, pid, body.item_ids, body.visit_at)}


# ---------- collections

class CollectionIn(BaseModel):
    name: str | None = Input(default=None, min_length=1, max_length=100)
    description: str | None = Input(default=None, max_length=1000)
    icon: str | None = Input(default=None, max_length=8)
    color: str | None = Input(default=None, max_length=20)
    view: str | None = Input(default=None, pattern='^(grid|list|compact|reader|gallery)$')
    pinned: bool | None = None


def collection_dict(s, c: Collection) -> dict:
    n = s.exec(select(func.count()).select_from(CollectionItem).where(CollectionItem.collection_id == c.id)).one()
    return {**c.model_dump(), 'count': n}


@router.get('/collections')
def collections(pid: int = Depends(profile_id)):
    with session() as s:
        return [collection_dict(s, c) for c in s.exec(select(Collection).where(Collection.profile_id == pid).order_by(Collection.name)).all()]


@router.post('/collections')
def create_collection(body: CollectionIn, pid: int = Depends(profile_id)):
    if not body.name:
        raise HTTPException(422, 'Name required')
    with session() as s:
        c = Collection(profile_id=pid, **body.model_dump(exclude_none=True))
        s.add(c); s.commit(); s.refresh(c)
        return collection_dict(s, c)


@router.patch('/collections/{cid}')
def update_collection(cid: int, body: CollectionIn, pid: int = Depends(profile_id)):
    with session() as s:
        c = owned(s, Collection, cid, pid)
        for k, v in body.model_dump(exclude_none=True).items():
            setattr(c, k, v)
        s.add(c); s.commit(); s.refresh(c)
        return collection_dict(s, c)


@router.delete('/collections/{cid}')
def delete_collection(cid: int, pid: int = Depends(profile_id)):
    with session() as s:
        c = owned(s, Collection, cid, pid)
        s.exec(delete(CollectionItem).where(CollectionItem.collection_id == cid))
        for cur in s.exec(select(Curator).where(Curator.collection_id == cid)).all():
            cur.collection_id = None; s.add(cur)
        s.delete(c); s.commit()
        return {'ok': True}


@router.post('/collections/{cid}/items/{iid}')
def add_to_collection(cid: int, iid: int, pid: int = Depends(profile_id)):
    with session() as s:
        owned(s, Collection, cid, pid)
        if not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        if not s.get(CollectionItem, (cid, iid)):
            s.add(CollectionItem(collection_id=cid, item_id=iid))
        st = s.get(ItemState, (pid, iid)) or ItemState(profile_id=pid, item_id=iid)
        if not st.saved:
            st.saved, st.saved_at = True, time.time()
        s.add(st); s.commit()
        return {'ok': True}


@router.delete('/collections/{cid}/items/{iid}')
def remove_from_collection(cid: int, iid: int, pid: int = Depends(profile_id)):
    with session() as s:
        owned(s, Collection, cid, pid)
        s.exec(delete(CollectionItem).where(CollectionItem.collection_id == cid, CollectionItem.item_id == iid)); s.commit()
        return {'ok': True}


# ---------- sources

class SourceIn(BaseModel):
    provider: str | None = None
    name: str | None = Input(default=None, max_length=100)
    url: str | None = Input(default=None, max_length=2000)
    enabled: bool | None = None


def source_dict(s, src: Source, checks: list | None = None) -> dict:
    from . import repair
    health = (watchers.health(checks, src.enabled, src.provider, repair.counts_matter(src.provider))
              if checks is not None else repair.source_health(s, src))
    return {**src.model_dump(), 'config': src.config or {}, 'configurable': src.provider in watchers.CONFIGURABLE,
            'health': health, 'quality': repair.quality(s, src, checks),
            'curator_ids': list(s.exec(select(CuratorSource.curator_id).where(CuratorSource.source_id == src.id)).all())}


def _norm_source(provider: str, url: str) -> str:
    p = PROVIDERS.get(provider)
    if not p:
        raise HTTPException(422, 'Unknown provider')
    if not p.needs_url:
        return ''
    if not url:
        raise HTTPException(422, f'{p.label} needs a URL')
    try:
        if provider == 'lemmy':
            from .lemmy import normalize_source_url
            return normalize_source_url(url.strip())
        if provider in ('subreddit', 'reddit_memes'):
            from .providers import reddit_feed
            reddit_feed(url)  # validates; "r/news" style input becomes a full URL below
            url = url if '://' in url else 'https://www.reddit.com/r/' + url.strip().removeprefix('/').removeprefix('r/')
        if provider == 'tiktok':
            from .providers import tiktok_handle
            return f'https://www.tiktok.com/@{tiktok_handle(url)}'
        if provider == 'bluesky':
            from .providers import bluesky_source
            bluesky_source(url)
            url = url if '://' in url else 'https://bsky.app/profile/' + url.strip().lstrip('@')
        if provider == 'mastodon_trends':
            from .social_trends import _source
            _source(url.strip())
        return curation.canonical(url.strip())
    except ValueError as e:
        raise HTTPException(422, str(e))


def _source_metrics(s, pid: int, timeline: list[dict]) -> None:
    """Attach live provider metrics to timeline steps that name a source. Real state only."""
    seen = []
    for step in timeline:
        sid = step.get('source_id')
        if sid and sid not in seen:
            seen.append(sid)
    for sid in seen:
        row = s.exec(select(SourceCheck).where(SourceCheck.source_id == sid, SourceCheck.profile_id == pid)
                     .order_by(SourceCheck.id.desc()).limit(20)).all()
        src = s.get(Source, sid)
        if not src or src.profile_id != pid:
            continue
        health = watchers.health(row, src.enabled, src.provider, repair.counts_matter(src.provider)) if row \
            else repair.source_health(s, src)
        latest = row[0] if row else None
        for step in timeline:
            if step.get('source_id') == sid:
                step['source'] = {
                    'id': src.id, 'name': src.name or src.provider, 'provider': src.provider,
                    'mode': PROVIDERS[src.provider].mode if src.provider in PROVIDERS else '',
                    'shared': latest is not None and latest.trigger == 'shared',
                    'last_checked_at': latest.checked_at if latest else None,
                    'last_status': latest.status if latest else '',
                    'item_count': latest.item_count if latest else 0,
                    'last_error': latest.error if latest else '',
                    'last_success': src.last_success,
                    'health': {'status': health['status'], 'success_rate': health['success_rate'],
                               'trend': health['trend'], 'typical_count': health['typical_count'],
                               'consecutive_failures': health['consecutive_failures'],
                               'signals': [{'key': x['key'], 'message': x['message']}
                                           for x in health['signals'][:3]]},
                }


def get_or_create_source(s, pid: int, provider: str, url: str = '', name: str = '') -> Source:
    url = _norm_source(provider, url)
    src = s.exec(select(Source).where(Source.profile_id == pid, Source.provider == provider, Source.url == url)).first()
    if not src:
        src = Source(profile_id=pid, provider=provider, url=url, name=name or (url or PROVIDERS[provider].label))
        s.add(src); s.flush()
    return src


@router.get('/sources')
def sources(pid: int = Depends(profile_id)):
    with session() as s:
        rows = s.exec(select(Source).where(Source.profile_id == pid).order_by(Source.provider, Source.name)).all()
        checks = {}
        for c in s.exec(select(SourceCheck).where(SourceCheck.profile_id == pid).order_by(SourceCheck.id.desc())).all():
            checks.setdefault(c.source_id, []).append(c)  # at most 20 kept per source
        return [source_dict(s, x, checks.get(x.id, [])[:20]) for x in rows]


@router.post('/sources')
def create_source(body: SourceIn, pid: int = Depends(profile_id)):
    with session() as s:
        if is_child(s, pid):
            from .providers import KID_PROVIDERS
            # A child may add only the fixed-host keyword searches; never a URL to fetch.
            if (body.provider or '') not in KID_PROVIDERS or (body.url or '').strip():
                raise HTTPException(403, KID_LOCKED)
        src = get_or_create_source(s, pid, body.provider or '', body.url or '', body.name or '')
        s.commit(); s.refresh(src)
        return source_dict(s, src)


@router.patch('/sources/{sid}')
def update_source(sid: int, body: SourceIn, pid: int = Depends(profile_id)):
    with session() as s:
        src = owned(s, Source, sid, pid)
        if body.name is not None: src.name = body.name
        if body.enabled is not None: src.enabled = body.enabled
        if body.url is not None and body.url != src.url:
            url = _norm_source(src.provider, body.url)
            if s.exec(select(Source).where(Source.profile_id == pid, Source.provider == src.provider, Source.url == url, Source.id != sid)).first():
                raise HTTPException(409, 'That source already exists.')
            s.exec(delete(PageRevision).where(PageRevision.source_id == sid))
            s.exec(delete(SourceCheck).where(SourceCheck.source_id == sid))
            s.exec(delete(SitemapEntry).where(SitemapEntry.source_id == sid))
            # Rules and their history describe the old page, so they do not follow the source to a new URL.
            s.exec(delete(WatcherRevision).where(WatcherRevision.source_id == sid))
            src.config, src.last_repair = {}, None
            src.url = url
            src.last_checked = src.last_success = None; src.last_error = ''; src.item_count = 0
        s.add(src); s.commit(); s.refresh(src)
        return source_dict(s, src)


@router.delete('/sources/{sid}')
def delete_source(sid: int, pid: int = Depends(profile_id)):
    with session() as s:
        src = owned(s, Source, sid, pid)
        s.exec(delete(CuratorSource).where(CuratorSource.source_id == sid))
        s.exec(delete(PageRevision).where(PageRevision.source_id == sid))
        s.exec(delete(SourceCheck).where(SourceCheck.source_id == sid))
        s.exec(delete(SitemapEntry).where(SitemapEntry.source_id == sid))
        s.exec(delete(WatcherRevision).where(WatcherRevision.source_id == sid))
        s.delete(src); s.commit()
        return {'ok': True}


@router.get('/sources/{sid}/revisions')
def source_revisions(sid: int, pid: int = Depends(profile_id)):
    with session() as s:
        src = owned(s, Source, sid, pid)
        if src.provider != 'page_watch':
            raise HTTPException(422, 'This source is not a page change watcher.')
        rows = s.exec(select(PageRevision).where(PageRevision.source_id == sid, PageRevision.profile_id == pid)
                      .order_by(PageRevision.id.desc()).limit(20)).all()
        # Each revision carries its paragraph-level changes from the observation before it.
        return [{**r.model_dump(exclude={'digest', 'profile_id'}),
                 'diff': watchers.diff(rows[i + 1].body, r.body) if i + 1 < len(rows) else None}
                for i, r in enumerate(rows)]


@router.get('/sources/{sid}/changes')
def source_changes(sid: int, pid: int = Depends(profile_id)):
    """URLs a sitemap source has seen appear or update, newest first."""
    with session() as s:
        src = owned(s, Source, sid, pid)
        if src.provider != 'sitemap':
            raise HTTPException(422, 'This source is not a sitemap.')
        base = select(SitemapEntry).where(SitemapEntry.source_id == sid, SitemapEntry.profile_id == pid)
        counts = dict(s.exec(select(SitemapEntry.change, func.count()).where(SitemapEntry.source_id == sid,
                      SitemapEntry.profile_id == pid).group_by(SitemapEntry.change)).all())
        rows = s.exec(base.where(SitemapEntry.change != 'baseline').order_by(SitemapEntry.changed_at.desc()).limit(50)).all()
        return {'total': sum(counts.values()), 'new': counts.get('new', 0), 'updated': counts.get('updated', 0),
                'changes': [r.model_dump(include={'url', 'lastmod', 'first_seen', 'changed_at', 'change'}) for r in rows]}


class WatcherIn(BaseModel):
    config: dict = {}
    reason: Literal['edit', 'repair'] = 'edit'
    force: bool = False  # save even though the live test failed (e.g. the site is down right now)


def _rules(src: Source, config: dict) -> dict:
    try:
        return watchers.normalize(src.provider, config)
    except watchers.RuleError as e:
        raise HTTPException(422, str(e))


@router.get('/sources/{sid}/watcher')
def source_watcher(sid: int, pid: int = Depends(profile_id)):
    with session() as s:
        src = owned(s, Source, sid, pid)
        revisions = s.exec(select(WatcherRevision).where(WatcherRevision.source_id == sid, WatcherRevision.profile_id == pid)
                           .order_by(WatcherRevision.id.desc()).limit(20)).all()
        return {'config': src.config or {}, 'fields': sorted(watchers.FIELDS.get(src.provider, [])),
                'revisions': [r.model_dump(exclude={'profile_id'}) for r in revisions]}


@router.post('/sources/{sid}/watcher/test')
def test_watcher(sid: int, body: WatcherIn, pid: int = Depends(profile_id)):
    """Try rules against the live page without saving them."""
    from . import repair
    with session() as s:
        src = owned(s, Source, sid, pid)
    config = _rules(src, body.config)
    return {'config': config, **repair.test(src, config)}


@router.put('/sources/{sid}/watcher')
def save_watcher(sid: int, body: WatcherIn, pid: int = Depends(profile_id)):
    """Apply rules only with a live test result; a failed test is not saved unless forced."""
    from . import repair
    with session() as s:
        src = owned(s, Source, sid, pid)
    config = _rules(src, body.config)
    result = repair.test(src, config)
    return _apply_rules(src, sid, config, body.reason, result, body.force)


def _apply_rules(src: Source, sid: int, config: dict, reason: str, result: dict, force: bool) -> dict:
    from . import repair
    if not result['ok'] and not force:
        return {'saved': False, 'test': result}
    row = repair.save(src, config, reason, result)
    if row is None:
        raise HTTPException(404, 'Source not found')
    engine.record_source_check(row, 'test', result['count'], result['error'] if not result['ok'] else '')
    with session() as s:
        return {'saved': True, 'test': result, 'source': source_dict(s, s.get(Source, sid))}


class RollbackIn(BaseModel):
    force: bool = False


@router.post('/sources/{sid}/watcher/rollback/{rev_id}')
def rollback_watcher(sid: int, rev_id: int, body: RollbackIn | None = None, pid: int = Depends(profile_id)):
    """Re-apply earlier rules; like saving, a failed live test needs force."""
    from . import repair
    with session() as s:
        src = owned(s, Source, sid, pid)
        rev = s.get(WatcherRevision, rev_id)
        if not rev or rev.source_id != sid or rev.profile_id != pid:
            raise HTTPException(404, 'Revision not found')
        config = _rules(src, rev.config)
    result = repair.test(src, config)
    return _apply_rules(src, sid, config, 'rollback', result, bool(body and body.force))


@router.post('/sources/{sid}/repair')
def repair_source(sid: int, pid: int = Depends(profile_id)):
    """Diagnose and propose tested fixes; applying one is a separate, explicit step."""
    from . import repair
    with session() as s:
        src = owned(s, Source, sid, pid)
        if src.provider not in PROVIDERS:
            raise HTTPException(422, 'Unknown provider')
    return repair.propose(src)


@router.get('/sources/{sid}/checks')
def source_checks(sid: int, pid: int = Depends(profile_id)):
    with session() as s:
        owned(s, Source, sid, pid)
        return [r.model_dump(exclude={'profile_id'}) for r in
                s.exec(select(SourceCheck).where(SourceCheck.source_id == sid, SourceCheck.profile_id == pid)
                       .order_by(SourceCheck.id.desc()).limit(20)).all()]


@router.post('/sources/{sid}/test')
def test_source(sid: int, pid: int = Depends(profile_id)):
    with session() as s:
        src = owned(s, Source, sid, pid)
    p = PROVIDERS[src.provider]
    ok, reason = p.availability()
    if not ok:
        engine.record_source_check(src, 'test', 0, reason)
        return {'ok': False, 'count': 0, 'sample': [], 'error': reason}
    try:
        checked_at = None
        if p.mode == 'feed':
            result = polling.fetch(p, src.url, engine._safe_error, force=True, config=src.config or None)
            checked_at = result.fetched_at
            if result.error:
                raise ValueError(result.error)
            got = result.items
        else:
            got = p.run(src.url, 'open source' if p.mode == 'query' else '', src.config)
    except Exception as e:  # noqa: BLE001
        err = engine._safe_error(e)
        engine.record_source_check(src, 'test', 0, err, checked_at)
        return {'ok': False, 'count': 0, 'sample': [], 'error': err}
    engine.record_source_check(src, 'test', len(got), checked_at=checked_at)
    return {'ok': True, 'count': len(got), 'sample': watchers.preview(got, 5), 'error': ''}


# ---------- Source Scout

class ScoutInput(BaseModel):
    query: str = Input(min_length=1, max_length=2000)


class ScoutAccept(BaseModel):
    index: int = Input(ge=0, le=14)
    curator_id: int | None = None
    # A new curator to create and attach in the same step, so adding a site does not need a
    # separate trip to the curator form.
    curator_name: str | None = Input(default=None, max_length=100)


def _scout_events(s: Session, pid: int, rid: int):
    events = s.exec(select(AgentEvent).where(AgentEvent.kind == 'source_scout', AgentEvent.profile_id == pid,
                                             AgentEvent.payload['scout_run_id'].as_integer() == rid)
                    .order_by(AgentEvent.id)).all()
    from datetime import timezone
    return [{'kind': e.payload.get('step', ''), 'message': e.message,
             'at': e.ts.replace(tzinfo=timezone.utc).timestamp()} for e in events]


def _scout_dict(s: Session, row: ScoutRun):
    return {**row.model_dump(), 'events': _scout_events(s, row.profile_id, row.id)}


def _delete_scout_events(s: Session, pid: int, rid: int):
    s.exec(delete(AgentEvent).where(AgentEvent.kind == 'source_scout', AgentEvent.profile_id == pid,
                                    AgentEvent.payload['scout_run_id'].as_integer() == rid))


def _expire_scout_runs(s: Session):
    # A crashed process cannot leave research permanently running. Normal requests have a bounded fetch budget.
    stale = s.exec(select(ScoutRun).where(ScoutRun.status == 'running', ScoutRun.created_at < time.time() - 600)).all()
    for row in stale:
        row.status = 'failed'; row.error = 'Research was interrupted. Please try again.'; row.finished_at = time.time()
        s.add(row)


class ScoutPlanInput(BaseModel):
    query: str = Input(min_length=1, max_length=2000)
    interval_hours: int = Input(ge=24, le=168)


class ScoutPlanUpdate(BaseModel):
    enabled: bool | None = None
    interval_hours: int | None = Input(default=None, ge=24, le=168)


# ---------- research team overview

def _finds(s: Session, pid: int, curator_id: int, limit: int = 3) -> list[dict]:
    rows = s.exec(select(ContentItem, CuratorDiscovery, Source)
                  .join(CuratorDiscovery, CuratorDiscovery.item_id == ContentItem.id)
                  .outerjoin(Source, (Source.id == CuratorDiscovery.source_id) & (Source.profile_id == pid))
                  .where(CuratorDiscovery.curator_id == curator_id, CuratorDiscovery.profile_id == pid,
                         *([kidsafe.ok(ContentItem.id, pid)] if is_child(s, pid) else []))
                  .order_by(CuratorDiscovery.found_at.desc()).limit(limit)).all()
    return [{'id': item.id, 'title': item.title, 'found_at': discovery.found_at,
             'url': item.url, 'summary': item.summary[:350], 'publisher': item.publisher,
             'type': item.type, 'published_at': item.published_at,
             'source_name': source.name if source else item.publisher,
             'reason': discovery.reason[:350], 'score': discovery.score} for item, discovery, source in rows]


@router.get('/team')
def team(pid: int = Depends(profile_id)):
    """Real state of this profile's Hub agents plus the shared agent-slot usage. Nothing here is simulated."""
    from . import narrate
    from ..models import Profile as ProfileModel
    live = slots.snapshot(pid)
    jobs = {j['key']: j for j in live['jobs']}
    day = time.time() - 86400
    agents, journal = [], []
    with session() as s:
        profile_tone = narrate.profile_tone(s.get(ProfileModel, pid))
        for c in s.exec(select(Curator).where(Curator.profile_id == pid).order_by(Curator.id)).all():
            job = jobs.get(f'curator-{c.id}')
            last = s.exec(select(CuratorRun).where(CuratorRun.curator_id == c.id)
                          .order_by(CuratorRun.started_at.desc()).limit(1)).first()
            status = (job['state'] if job else 'running' if c.last_status == 'running' and c.next_run > time.time()
                      else 'waiting' if c.last_status == 'queued' else 'attention' if c.error or c.last_status == 'failed'
                      else 'paused' if not c.enabled else 'idle')
            found_today = s.exec(select(func.count()).select_from(CuratorDiscovery)
                                 .where(CuratorDiscovery.curator_id == c.id, CuratorDiscovery.found_at >= day)).one()
            timeline = activity.recent(s, pid, c.id, last.id) if last else []
            if timeline:
                _source_metrics(s, pid, timeline)
            agents.append({'key': f'curator-{c.id}', 'kind': 'curator', 'id': c.id, 'name': c.name, 'icon': c.icon,
                           'color': c.color, 'mission': c.description or c.instructions[:200], 'role': c.kind,
                           'tone': c.tone, 'status': status, 'since': job['since'] if job else None, 'error': c.error,
                           'enabled': c.enabled, 'next_run': c.next_run if c.enabled and c.next_run < 1e11 else None,
                           'last_run': c.last_run, 'found_today': found_today, 'finds': _finds(s, pid, c.id),
                           'timeline': timeline, 'doing': timeline[-1]['message'] if timeline else None,
                           'last': {'status': last.status, 'new_items': last.new_items, 'seen_items': last.seen_items,
                                    'started_at': last.started_at, 'finished_at': last.finished_at,
                                    'duration_s': round(last.finished_at - last.started_at, 1) if last.finished_at is not None and last.started_at is not None else None} if last else None})
        for r in s.exec(select(CuratorRun, Curator.name, Curator.icon).join(Curator, Curator.id == CuratorRun.curator_id)
                        .where(CuratorRun.profile_id == pid, CuratorRun.finished_at != None)
                        .order_by(CuratorRun.finished_at.desc()).limit(12)).all():
            run, name, icon = r
            journal.append({'at': run.finished_at, 'agent': f'curator-{run.curator_id}', 'name': name, 'icon': icon,
                            'kind': 'curator_run', 'status': run.status, 'new_items': run.new_items,
                            'seen_items': run.seen_items, 'errors': len(run.errors)})

        for board in s.exec(select(MoodBoard).where(MoodBoard.profile_id == pid).order_by(MoodBoard.id)).all():
            timeline = activity.board_recent(s, pid, board.id)
            active = bool(board.lease and board.build_started > time.time() - 1800)
            interrupted = bool(board.lease and not active)
            state = ('running' if active else 'attention' if interrupted or board.error else
                     'waiting' if board.last_status == 'queued' else 'paused' if not board.enabled else 'idle')
            pin_count = s.exec(select(func.count()).select_from(MoodPin).where(
                MoodPin.board_id == board.id, MoodPin.profile_id == pid, MoodPin.hidden == False)).one()
            found_today = s.exec(select(func.count()).select_from(MoodPin).where(
                MoodPin.board_id == board.id, MoodPin.profile_id == pid,
                MoodPin.hidden == False, MoodPin.created_at >= day)).one()
            agents.append({'key': f'moodboard-{board.id}', 'kind': 'moodboard', 'id': board.id,
                           'name': board.name, 'icon': '🖼️', 'color': '#d3a5d8',
                           'mission': board.interests, 'role': 'visual', 'status': state,
                           'since': board.build_started if active else None,
                           'error': 'The previous collection was interrupted; awaiting retry.' if interrupted else board.error,
                           'enabled': board.enabled, 'next_run': board.next_run if board.enabled else None,
                           'last_run': board.last_run or None, 'pin_count': pin_count, 'found_today': found_today,
                           'timeline': timeline, 'doing': timeline[-1]['message'] if timeline else None})
            for event in timeline:
                if event['step'] in ('complete', 'failed'):
                    journal.append({'at': event['at'], 'agent': f'moodboard-{board.id}', 'name': board.name,
                                    'icon': '🖼️', 'kind': 'moodboard_run',
                                    'status': 'failed' if event['step'] == 'failed' else 'ok',
                                    'new_items': event.get('added') or 0, 'title': event['message']})

        _expire_scout_runs(s); s.commit()
        runs = s.exec(select(ScoutRun).where(ScoutRun.profile_id == pid).order_by(ScoutRun.created_at.desc()).limit(6)).all()
        active = next((r for r in runs if r.status == 'running'), None)
        plans = s.exec(select(ScoutPlan).where(ScoutPlan.profile_id == pid, ScoutPlan.enabled == True)).all()
        job = jobs.get(f'scout-{pid}')
        doing = None
        if active:
            ev = _scout_events(s, pid, active.id)
            doing = ev[-1]['message'] if ev else 'Starting research.'
        finished = next((r for r in runs if r.status != 'running'), None)
        scout_timeline = _scout_events(s, pid, (active or finished).id)[-12:] if active or finished else []
        agents.append({'key': 'scout', 'kind': 'scout', 'id': None, 'name': 'Source Scout', 'icon': '🧭', 'color': '#5cc8ff',
                       'mission': 'Finds and tests new feeds and websites worth following.',
                       'tone': profile_tone,
                       'status': (job['state'] if job else 'running') if active else 'idle',
                       'since': active.created_at if active else None, 'doing': doing, 'query': active.query if active else '',
                       'timeline': [{'step': e['kind'], 'message': e['message'], 'at': e['at']} for e in scout_timeline],
                       'plans': len(plans), 'next_run': min((p.next_run for p in plans), default=None),
                       'last': {'query': finished.query, 'status': finished.status, 'suggestions': len(finished.suggestions),
                                'finished_at': finished.finished_at, 'error': finished.error} if finished else None})
        for r in runs:
            if r.status != 'running':
                journal.append({'at': r.finished_at or r.created_at, 'agent': 'scout', 'name': 'Source Scout', 'icon': '🧭',
                                'kind': 'scout_run', 'status': r.status, 'query': r.query, 'suggestions': len(r.suggestions)})

        master_job = jobs.get(f'master-{pid}')
        master_queue = s.get(MasterQueue, pid)
        master_enabled = get_settings(s)['hub_master'].get('enabled', True)
        latest_edition = s.exec(select(Edition).where(Edition.profile_id == pid)
                                .order_by(Edition.updated_at.desc()).limit(1)).first()
        agents.append({'key': f'master-{pid}', 'kind': 'master', 'id': None,
                       'name': 'Master Curator', 'icon': '✧', 'color': '#a3b5e0',
                       'mission': 'Selects your daily edition and learns what matters to you.',
                       'status': master_job['state'] if master_job else 'paused' if not master_enabled else 'waiting' if master_queue else 'idle',
                       'since': master_job['since'] if master_job else None,
                       'next_run': master_queue.due_at if master_enabled and master_queue else None,
                       'last_run': latest_edition.updated_at if latest_edition else None,
                       'enabled': master_enabled, 'doing': 'Selecting your edition.' if master_job else None})

        briefs = s.exec(select(Briefing).where(Briefing.profile_id == pid)).all()
        if briefs:
            writing = [j for j in live['jobs'] if j['kind'] == 'briefing']
            timeline = activity.briefing_recent(s, pid, [writing[0]['ref_id']] if writing else [b.id for b in briefs])
            if writing and timeline and timeline[-1]['at'] < writing[0]['since']:
                timeline = []
            failed = bool(timeline and timeline[-1]['step'] == 'failed')
            scheduled = [b.next_run for b in briefs if b.frequency != 'manual' and b.next_run]
            agents.append({'key': 'briefings', 'kind': 'briefing', 'id': None, 'name': 'Briefing Writer', 'icon': '📰',
                           'color': '#b18cff', 'mission': f'Writes {len(briefs)} briefing{"s" if len(briefs) != 1 else ""} from what your curators find.',
                           'tone': profile_tone,
                           'status': writing[0]['state'] if writing else 'attention' if failed else 'idle', 'since': writing[0]['since'] if writing else None,
                           'doing': timeline[-1]['message'] if timeline else None, 'timeline': timeline,
                           'error': timeline[-1]['message'] if failed else '',
                           'next_run': min(scheduled, default=None), 'last_run': max((b.last_generated or 0 for b in briefs), default=0) or None})
            for issue, name in s.exec(select(BriefingIssue, Briefing.name).join(Briefing, Briefing.id == BriefingIssue.briefing_id)
                                      .where(Briefing.profile_id == pid).order_by(BriefingIssue.created_at.desc()).limit(4)).all():
                journal.append({'at': issue.created_at, 'agent': 'briefings', 'name': 'Briefing Writer', 'icon': '📰',
                                'kind': 'briefing', 'status': 'ok', 'title': name, 'briefing_id': issue.briefing_id})
    journal.sort(key=lambda e: e['at'] or 0, reverse=True)
    return {'limit': live['limit'], 'running': live['running'], 'waiting': live['waiting'],
            'agents': agents, 'journal': journal[:20]}


@router.get('/scout/plans')
def scout_plans(pid: int = Depends(profile_id)):
    with session() as s:
        return [r.model_dump() for r in s.exec(select(ScoutPlan).where(ScoutPlan.profile_id == pid)
                                               .order_by(ScoutPlan.created_at.desc())).all()]


@router.post('/scout/plans')
def scout_plan_create(body: ScoutPlanInput, pid: int = Depends(profile_id)):
    query = body.query.strip()
    if not query: raise HTTPException(422, 'Enter a topic or HTTPS website URL.')
    if '://' in query and not query.lower().startswith('https://'):
        raise HTTPException(422, 'Use a public HTTPS website URL.')
    if query.lower().startswith('https://'):
        try: curation.canonical(query)
        except ValueError: raise HTTPException(422, 'Use a public HTTPS website URL.')
    elif not PROVIDERS['web_search'].availability()[0]:
        raise HTTPException(422, PROVIDERS['web_search'].availability()[1])
    with session() as s:
        s.exec(text('BEGIN IMMEDIATE'))
        row = s.exec(select(ScoutPlan).where(ScoutPlan.profile_id == pid, ScoutPlan.query == query)).first()
        if not row:
            if len(s.exec(select(ScoutPlan.id).where(ScoutPlan.profile_id == pid)).all()) >= 20:
                raise HTTPException(422, 'Maximum 20 scheduled Scout searches per profile.')
            row = ScoutPlan(profile_id=pid, query=query)
        row.enabled = True; row.interval_hours = body.interval_hours
        row.next_run = time.time() + body.interval_hours * 3600
        s.add(row); s.commit(); s.refresh(row)
        return row.model_dump()


@router.patch('/scout/plans/{plan_id}')
def scout_plan_update(plan_id: int, body: ScoutPlanUpdate, pid: int = Depends(profile_id)):
    with session() as s:
        row = owned(s, ScoutPlan, plan_id, pid)
        if body.interval_hours is not None: row.interval_hours = body.interval_hours
        if body.enabled is not None: row.enabled = body.enabled
        if row.enabled: row.next_run = time.time() + row.interval_hours * 3600
        s.add(row); s.commit(); s.refresh(row)
        return row.model_dump()


@router.delete('/scout/plans/{plan_id}')
def scout_plan_delete(plan_id: int, pid: int = Depends(profile_id)):
    with session() as s:
        row = owned(s, ScoutPlan, plan_id, pid)
        s.delete(row); s.commit()
        return {'ok': True}


@router.get('/scout/runs')
def scout_runs(pid: int = Depends(profile_id)):
    with session() as s:
        _expire_scout_runs(s); s.commit()
        return [_scout_dict(s, r) for r in s.exec(select(ScoutRun).where(ScoutRun.profile_id == pid)
                                               .order_by(ScoutRun.created_at.desc()).limit(50)).all()]


@router.post('/scout/runs')
def scout_run(body: ScoutInput, pid: int = Depends(profile_id)):
    return research_run(body, pid)


def research_run(body: ScoutInput, pid: int, scheduled: bool = False):
    """Scheduled research waits for an agent slot; research the user started begins at once."""
    query = body.query.strip()
    if not query: raise HTTPException(422, 'Enter a topic or HTTPS website URL.')
    if '://' in query and not query.lower().startswith('https://'):
        raise HTTPException(422, 'Use a public HTTPS website URL.')
    if not query.lower().startswith('https://'):
        ok, reason = PROVIDERS['web_search'].availability()
        if not ok: raise HTTPException(422, reason)
    with session() as s:
        # Serialize check-and-create across API workers and bound the number of network jobs.
        s.exec(text('BEGIN IMMEDIATE'))
        _expire_scout_runs(s)
        active = s.exec(select(ScoutRun).where(ScoutRun.status == 'running')).all()
        if any(r.profile_id == pid for r in active):
            raise HTTPException(409, 'A research run is already in progress for this profile.')
        if len(active) >= 4:
            raise HTTPException(429, 'Source Scout is busy. Try again shortly.')
        old = s.exec(select(ScoutRun).where(ScoutRun.profile_id == pid, ScoutRun.status != 'running')
                     .order_by(ScoutRun.created_at.desc()).offset(49)).all()
        for row in old:
            _delete_scout_events(s, pid, row.id); s.delete(row)
        run = ScoutRun(profile_id=pid, query=query)
        s.add(run); s.commit(); s.refresh(run)
        rid = run.id
    from . import narrate
    from ..models import Profile as ProfileModel
    # One shared, per-profile narration voice for the non-curator hub agents.
    with session() as s:
        tone = narrate.profile_tone(s.get(ProfileModel, pid))

    def emit(kind, message):
        # Short-lived transactions let other requests see real progress during network calls.
        with session() as s:
            row = s.get(ScoutRun, rid)
            if not row or row.status != 'running': raise ValueError('Research is no longer active.')
            if not hub_allowed(s, pid): raise ValueError('Profile access was restricted.')
            s.add(AgentEvent(kind='source_scout', profile_id=pid, message=message,
                             payload={'scout_run_id': rid, 'step': kind}))
            s.commit()
    try:
        with slots.slot(f'scout-{pid}', 'scout', rid, pid, query[:120], wait_s=300, priority=not scheduled,
                        on_wait=lambda: emit('queued', narrate.say(tone, 'scout.queued', seed=str(rid)))):
            with session() as s:
                # The interruption timeout counts from when research really starts, not from the queue.
                row = s.get(ScoutRun, rid)
                if row: row.created_at = time.time(); s.add(row); s.commit()
            suggestions, sitemaps = scout.research(query, emit, tone)
        if sitemaps:
            emit('sitemaps', narrate.say(tone, 'scout.sitemaps', seed=str(rid), links=narrate.phrase(len(sitemaps), 'sitemap link')))
        emit('complete', narrate.say(tone, 'scout.complete', seed=str(rid),
                                     found=narrate.phrase(len(suggestions), 'validated source')))
        with session() as s:
            row = s.get(ScoutRun, rid)
            if not row: raise HTTPException(404, 'Research run not found')
            if row.status != 'running': raise HTTPException(409, 'Research was interrupted.')
            row.suggestions = suggestions; row.sitemaps = sitemaps; row.status = 'complete'; row.finished_at = time.time()
            s.add(row); s.commit(); s.refresh(row)
            return _scout_dict(s, row)
    except HTTPException:
        raise
    except slots.Busy as exc:
        with session() as s:
            # It never started: drop the run so a scheduled plan retries shortly (429) instead of failing.
            row = s.get(ScoutRun, rid)
            if row: _delete_scout_events(s, pid, rid); s.delete(row); s.commit()
        raise HTTPException(429, str(exc)) from exc
    except Exception:
        with session() as s:
            row = s.get(ScoutRun, rid)
            if row:
                row.status = 'failed'; row.finished_at = time.time()
                row.error = 'Research could not be completed.'
                s.add(row); s.commit(); s.refresh(row)
                return _scout_dict(s, row)
        raise HTTPException(404, 'Research run not found')


@router.post('/scout/runs/{rid}/accept')
def scout_accept(rid: int, body: ScoutAccept, pid: int = Depends(profile_id)):
    with session() as s:
        run = owned(s, ScoutRun, rid, pid)
        if run.status != 'complete' or body.index >= len(run.suggestions):
            raise HTTPException(422, 'No validated suggestion at that position.')
        suggestion = run.suggestions[body.index]
        if suggestion.get('provider') not in ('rss', 'html_listing', 'sitemap', 'page_watch') or suggestion.get('validated') is not True:
            raise HTTPException(422, 'This suggestion is not a validated source.')
        if body.curator_id is not None: owned(s, Curator, body.curator_id, pid)
        url = suggestion['url']
        provider = suggestion['provider']
    try:
        validation = polling.fetch(PROVIDERS[provider], url, engine._safe_error, force=True)
        if validation.error:
            raise ValueError(validation.error)
        items = validation.items
    except Exception:
        raise HTTPException(422, 'This source could not be validated again. Research the site again.')
    with session() as s:
        if not hub_allowed(s, pid):
            raise HTTPException(403, 'Hub discovery and research are unavailable for this profile.')
        owned(s, ScoutRun, rid, pid)
        curator = owned(s, Curator, body.curator_id, pid) if body.curator_id is not None else None
        src = get_or_create_source(s, pid, provider, url, suggestion.get('name', ''))
        src.last_checked = src.last_success = validation.fetched_at; src.last_error = ''; src.item_count = len(items)
        if curator is None and body.curator_name:
            if s.exec(select(func.count()).select_from(Curator).where(Curator.profile_id == pid)).one() >= MAX_CURATORS:
                raise HTTPException(422, f'Maximum {MAX_CURATORS} curators per profile.')
            curator = Curator(profile_id=pid, name=body.curator_name, next_run=0)
            s.add(curator); s.flush()
        if curator and not s.get(CuratorSource, (curator.id, src.id)):
            s.add(CuratorSource(curator_id=curator.id, source_id=src.id))
        s.add(src); s.commit(); s.refresh(src)
        result = source_dict(s, src)
        if curator:
            s.refresh(curator)
            result['curator'] = curator_dict(s, curator)
    engine.record_source_check(src, 'validation', len(items), checked_at=validation.fetched_at)
    return result


@router.post('/curators/{cid}/follow-up')
def curator_follow_up(cid: int, pid: int = Depends(profile_id)):
    """Create a disabled, editable watch draft from a research curator.

    The research curator and its report remain intact. The draft reuses the
    approved source links but requires the user to edit and enable it before
    scheduled collection begins.
    """
    with session() as s:
        source = owned(s, Curator, cid, pid)
        if source.kind != 'research':
            raise HTTPException(422, 'Only a research brief can become a follow-up curator.')
        if s.exec(select(func.count()).select_from(Curator).where(Curator.profile_id == pid)).one() >= MAX_CURATORS:
            raise HTTPException(422, f'Maximum {MAX_CURATORS} curators per profile.')
        draft = Curator(profile_id=pid, name=f'{source.subject or source.name} follow-up'[:100],
                        description=f'Follow-up monitoring for {source.subject or source.name}.',
                        kind='watch', icon=source.icon, color=source.color, tone=source.tone,
                        instructions=source.instructions, queries=list(source.queries or []),
                        keywords=list(source.keywords or []), exclusions=list(source.exclusions or []),
                        content_types=list(source.content_types or []), interval_hours=0,
                        enabled=False, next_run=1e12, ai_enabled=source.ai_enabled,
                        max_per_run=source.max_per_run, alert_enabled=source.alert_enabled,
                        alert_keywords=list(source.alert_keywords or []), alert_min_severity=source.alert_min_severity,
                        subject=source.subject, subject_type=source.subject_type, aliases=list(source.aliases or []))
        s.add(draft); s.flush()
        for sid in s.exec(select(CuratorSource.source_id).where(CuratorSource.curator_id == cid)).all():
            s.add(CuratorSource(curator_id=draft.id, source_id=sid))
        s.commit(); s.refresh(draft)
        return curator_dict(s, draft)


@router.delete('/scout/runs/{rid}')
def scout_delete(rid: int, pid: int = Depends(profile_id)):
    with session() as s:
        row = owned(s, ScoutRun, rid, pid)
        if row.status == 'running': raise HTTPException(409, 'Wait until research finishes.')
        _delete_scout_events(s, pid, rid)
        s.delete(row); s.commit()
        return {'ok': True}


# ---------- curators

class CuratorIn(BaseModel):
    name: str | None = Input(default=None, min_length=1, max_length=100)
    description: str | None = Input(default=None, max_length=4000)
    icon: str | None = Input(default=None, max_length=8)
    color: str | None = Input(default=None, max_length=20)
    kind: str | None = Input(default=None, pattern='^(watch|research)$')
    tone: str | None = Input(default=None, pattern='^(professional|friendly|playful)$')
    instructions: str | None = Input(default=None, max_length=4000)
    queries: list[str] | None = None
    keywords: list[str] | None = None
    exclusions: list[str] | None = None
    content_types: list[str] | None = None
    source_ids: list[int] | None = None
    interval_hours: int | None = Input(default=None, ge=0, le=720)
    enabled: bool | None = None
    ai_enabled: bool | None = None
    min_score: int | None = Input(default=None, ge=0, le=100)
    max_per_run: int | None = Input(default=None, ge=1, le=1000)
    collection_id: int | None = None
    topic_id: int | None = None
    alert_enabled: bool | None = None
    alert_keywords: list[str] | None = None
    alert_min_severity: str | None = Input(default=None, pattern='^(info|low|medium|high|critical)$')
    subject: str | None = Input(default=None, max_length=300)
    subject_type: str | None = Input(default=None, pattern='^(|topic|organization|person|domain|product)$')
    aliases: list[str] | None = None
    tuned_up: list[str] | None = None
    tuned_down: list[str] | None = None


def curator_dict(s, c: Curator) -> dict:
    n = s.exec(select(func.count()).select_from(CuratorDiscovery).where(CuratorDiscovery.curator_id == c.id)).one()
    sids = list(s.exec(select(CuratorSource.source_id).where(CuratorSource.curator_id == c.id)).all())
    out = {**c.model_dump(exclude={'provider', 'source'}), 'source_ids': sids, 'discovery_count': n,
           'next_run': c.next_run if c.next_run < 1e11 else None}
    if is_child(s, c.profile_id):
        if c.report_refs and len(kidsafe.safe_set(s, c.report_refs, c.profile_id)) < len(set(c.report_refs)):
            out.update(report='', report_at=None, report_refs=[])  # written from items a child may not see
        if c.report and not c.report_refs:
            out['report'] = ''  # an unavailable-AI notice is fine; prose without citations is not checkable
    return out


def _kid_curator(s, data: dict, sids: list[int] | None, pid: int, current: Curator | None = None) -> None:
    """Kid-safe lock on a child's curator: topics only, kid providers only."""
    if not is_child(s, pid):
        return
    if current is not None and current.subject_type not in ('', 'topic') and data.get('subject_type') in (None, current.subject_type):
        raise HTTPException(403, 'Kid profiles can follow topics, not people, sites or organisations.')
    from .providers import KID_PROVIDERS
    if data.get('subject_type') not in (None, '', 'topic'):
        raise HTTPException(403, 'Kid profiles can follow topics, not people, sites or organisations.')
    if 'subject_type' in data:
        data['subject_type'] = 'topic'
    data.pop('aliases', None)
    for sid in sids or []:
        src = s.get(Source, sid)
        if not src or src.profile_id != pid or src.provider not in KID_PROVIDERS or src.url:
            raise HTTPException(403, KID_LOCKED)


def apply(s, c: Curator, body: CuratorIn, pid: int) -> None:
    data = body.model_dump(exclude_unset=True)
    sids = data.pop('source_ids', None)
    _kid_curator(s, data, sids, pid, c if c.id is not None else None)
    if data.get('tone') is None:
        data.pop('tone', None)  # null keeps the current voice; the column stays a valid tone
    for k in ('queries', 'keywords', 'exclusions', 'alert_keywords', 'aliases', 'tuned_up', 'tuned_down'):
        if k in data:
            data[k] = _clip_list(data[k])
    if 'content_types' in data:
        data['content_types'] = [t for t in data['content_types'] or [] if t in TYPE_KEYS]
    if data.get('collection_id'):
        owned(s, Collection, data['collection_id'], pid)
    if data.get('topic_id'):
        owned(s, Topic, data['topic_id'], pid)
    for k, v in data.items():
        setattr(c, k, v)
    if 'interval_hours' in data and c.enabled and c.next_run < time.time() + 900 and c.last_status == 'running':
        pass  # running: the run sets next_run when it finishes
    elif 'interval_hours' in data:
        c.next_run = engine.schedule_after(c.interval_hours) if c.last_run else (0 if c.interval_hours else 1e12)
    s.add(c); s.flush()
    if sids is not None:
        for sid in sids:
            owned(s, Source, sid, pid)
        s.exec(delete(CuratorSource).where(CuratorSource.curator_id == c.id))
        for sid in dict.fromkeys(sids):
            s.add(CuratorSource(curator_id=c.id, source_id=sid))


@router.get('/curators')
def curators(kind: str | None = None, pid: int = Depends(profile_id)):
    with session() as s:
        q = select(Curator).where(Curator.profile_id == pid)
        if kind:
            q = q.where(Curator.kind == kind)
        return [curator_dict(s, c) for c in s.exec(q.order_by(Curator.created_at.desc())).all()]


@router.get('/curators/templates')
def templates():
    return TEMPLATES


class DraftIn(BaseModel):
    goal: str = Input(min_length=2, max_length=2000)
    kind: str = Input(default='watch', pattern='^(watch|research)$')


@router.post('/curators/draft')
def draft(body: DraftIn, pid: int = Depends(profile_id)):
    """Propose a curator from natural language. Nothing is stored until the user approves."""
    with session() as s:
        kid = is_child(s, pid)
    d = ai.draft(body.goal, body.kind, kid=kid)
    with session() as s:
        existing = {x.provider: x.id for x in s.exec(select(Source).where(Source.profile_id == pid, Source.url == '')).all()}
    # Only feeds carry a URL to approve. Providers are already offered as tick boxes through
    # provider_keys, and a url-less row per provider gave the form duplicate list keys.
    feeds = {f['url']: str(f.get('name') or f['url'])[:100] for f in d['feeds']}
    return {'name': d['name'], 'description': d['description'], 'icon': d['icon'], 'kind': body.kind, 'instructions': body.goal,
            'queries': d['queries'], 'keywords': d['keywords'], 'exclusions': d['exclusions'], 'content_types': d['content_types'],
            'interval_hours': d['interval_hours'], 'ai_enabled': ai.enabled() and body.kind == 'watch', 'ai': d['ai'],
            'subject': body.goal if body.kind == 'research' else '', 'provider_keys': [p for p in d['providers'] if p in PROVIDERS],
            'source_ids': [existing[p] for p in d['providers'] if p in existing],
            'source_suggestions': [{'provider': 'rss', 'url': u, 'name': n, 'available': True} for u, n in feeds.items()]}


@router.post('/curators')
def create_curator(body: CuratorIn, pid: int = Depends(profile_id)):
    if not body.name:
        raise HTTPException(422, 'Name required')
    with session() as s:
        if s.exec(select(func.count()).select_from(Curator).where(Curator.profile_id == pid)).one() >= MAX_CURATORS:
            raise HTTPException(422, f'Maximum {MAX_CURATORS} curators per profile.')
        c = Curator(profile_id=pid, name=body.name, next_run=0)
        apply(s, c, body, pid)
        if c.interval_hours == 0 and c.kind == 'watch' and body.interval_hours is not None:
            c.next_run = 1e12
        s.commit(); s.refresh(c)
        return curator_dict(s, c)


@router.get('/curators/{cid}')
def curator(cid: int, pid: int = Depends(profile_id)):
    with session() as s:
        c = owned(s, Curator, cid, pid)
        out = curator_dict(s, c)
        out['runs'] = [r.model_dump() for r in s.exec(select(CuratorRun).where(CuratorRun.curator_id == cid).order_by(CuratorRun.started_at.desc()).limit(30)).all()]
        recent = s.exec(select(ContentItem).join(CuratorDiscovery, CuratorDiscovery.item_id == ContentItem.id)
                        .where(CuratorDiscovery.curator_id == cid).order_by(CuratorDiscovery.found_at.desc()))
        from itertools import islice
        from .research import person_match
        out['recent'] = serialize(s, pid, list(islice((i for i in recent if person_match(c, i.model_dump())), 60)))
        if is_child(s, pid):
            pass  # curator_dict already withheld a report a child may not read
        elif c.kind == 'research' and c.subject_type == 'person' and c.report_refs:
            refs = [s.get(ContentItem, iid) for iid in c.report_refs]
            if any(i is None or not person_match(c, i.model_dump()) for i in refs):
                # Old reports can contain unrelated identities. Require regeneration
                # rather than silently changing their numbered citation mapping.
                out.update(report='', report_at=None, report_refs=[])
        return out


@router.patch('/curators/{cid}')
def update_curator(cid: int, body: CuratorIn, pid: int = Depends(profile_id)):
    with session() as s:
        c = owned(s, Curator, cid, pid)
        apply(s, c, body, pid)
        s.commit(); s.refresh(c)
        return curator_dict(s, c)


@router.delete('/curators/{cid}')
def delete_curator(cid: int, pid: int = Depends(profile_id)):
    """Removes the curator, its runs and provenance links. Saved items stay in the Library."""
    with session() as s:
        c = owned(s, Curator, cid, pid)
        s.exec(delete(CuratorSource).where(CuratorSource.curator_id == cid))
        s.exec(delete(CuratorRun).where(CuratorRun.curator_id == cid))
        s.exec(delete(CuratorDiscovery).where(CuratorDiscovery.curator_id == cid))
        s.exec(delete(AgentEvent).where(AgentEvent.kind == activity.KIND, AgentEvent.profile_id == pid,
                                       AgentEvent.payload['curator_id'].as_integer() == cid))
        for a in s.exec(select(Alert).where(Alert.curator_id == cid)).all():
            a.curator_id = None; s.add(a)
        s.delete(c); s.commit()
        return {'ok': True}


@router.post('/curators/{cid}/find-sources')
def curator_find_sources(cid: int, pid: int = Depends(profile_id)):
    """Meme Tracker: AI proposes meme communities; the ones that return memes are added to the curator."""
    from . import meme_sources
    from .memes import is_meme_curator
    with session() as s:
        c = owned(s, Curator, cid, pid)
        if is_child(s, pid):
            raise HTTPException(403, KID_LOCKED)
        if not is_meme_curator(c):
            raise HTTPException(422, 'Finding sources is for Meme Tracker curators.')
        rows = s.exec(select(Source).join(CuratorSource, CuratorSource.source_id == Source.id)
                      .where(CuratorSource.curator_id == cid)).all()
        have = {r.url for r in rows if r.url}
        snapshot = c.model_copy()
    try:
        candidates = meme_sources.propose(snapshot, have)
    except ValueError as e:
        raise HTTPException(422, str(e)) from None
    except Exception as e:  # noqa: BLE001 — AI provider failure
        raise HTTPException(502, f'The AI could not suggest sources: {e}') from None
    added, skipped = [], []
    for provider, locator, name in candidates[:meme_sources.MAX_CANDIDATES]:
        if len(added) >= meme_sources.MAX_ADOPT:
            break
        try:
            url = _norm_source(provider, locator)
            if url in have:
                continue
            count = meme_sources.validate(provider, url)
        except Exception as e:  # noqa: BLE001 — hallucinated, dead or blocked community
            skipped.append({'provider': provider, 'url': locator, 'reason': str(getattr(e, 'detail', e))[:200]})
            continue
        with session() as s:
            src = get_or_create_source(s, pid, provider, url, name)
            if provider == 'lemmy':
                if (src.config or {}).get('item_type', 'meme') != 'meme':
                    s.rollback()  # the community is already read as news elsewhere; leave it alone
                    continue
                src.config = {**(src.config or {}), 'item_type': 'meme'}
                s.add(src)
            if not s.exec(select(CuratorSource).where(CuratorSource.curator_id == cid, CuratorSource.source_id == src.id)).first():
                s.add(CuratorSource(curator_id=cid, source_id=src.id))
            s.commit()
            added.append({'id': src.id, 'provider': provider, 'url': url, 'name': src.name, 'memes': count})
        have.add(url)
    return {'added': added, 'skipped': skipped}


@router.post('/curators/{cid}/{action}')
def curator_action(cid: int, action: str, pid: int = Depends(profile_id)):
    with session() as s:
        c = owned(s, Curator, cid, pid)
        if is_child(s, pid) and (action not in CHILD_CURATOR_ACTIONS or c.subject_type not in ('', 'topic')):
            raise HTTPException(403, KID_LOCKED)
        if action == 'run':
            if c.last_status in ('running', 'queued') and c.next_run > time.time():
                raise HTTPException(409, 'Already running')
            c.next_run, c.last_status = 0, 'queued'
            s.add(c); s.commit(); s.refresh(c)
            engine.start(cid)
            return curator_dict(s, c)
        elif action == 'pause':
            c.enabled = False
        elif action == 'resume':
            c.enabled = True
            if c.next_run >= 1e11 and c.interval_hours:
                c.next_run = 0
        elif action == 'duplicate':
            if s.exec(select(func.count()).select_from(Curator).where(Curator.profile_id == pid)).one() >= MAX_CURATORS:
                raise HTTPException(422, f'Maximum {MAX_CURATORS} curators per profile.')
            data = c.model_dump(exclude={'id', 'report', 'report_at', 'report_refs', 'last_run', 'last_success', 'last_status', 'error', 'created_at'})
            d = Curator(**{**data, 'name': f'{c.name} (copy)'[:100], 'enabled': False, 'next_run': 1e12})
            s.add(d); s.flush()
            for sid in s.exec(select(CuratorSource.source_id).where(CuratorSource.curator_id == cid)).all():
                s.add(CuratorSource(curator_id=d.id, source_id=sid))
            s.commit(); s.refresh(d)
            return curator_dict(s, d)
        elif action == 'clear-error':
            c.error = ''
        elif action == 'report':
            pass
        else:
            raise HTTPException(404, 'Unknown action')
        s.add(c); s.commit(); s.refresh(c)
        if action != 'report':
            return curator_dict(s, c)
    ai.research_report(cid)
    with session() as s:
        return curator_dict(s, s.get(Curator, cid))


@router.get('/curators/{cid}/export')
def export_curator(cid: int, pid: int = Depends(profile_id)):
    with session() as s:
        c = owned(s, Curator, cid, pid)
        srcs = s.exec(select(Source).join(CuratorSource, CuratorSource.source_id == Source.id).where(CuratorSource.curator_id == cid)).all()
        data = {'watchcraft_curator': 1, **c.model_dump(include={'name', 'description', 'icon', 'color', 'kind', 'instructions', 'queries',
                'keywords', 'exclusions', 'content_types', 'interval_hours', 'ai_enabled', 'min_score', 'max_per_run', 'alert_enabled',
                'alert_keywords', 'alert_min_severity', 'subject', 'subject_type', 'aliases'}),
                'sources': [{'provider': x.provider, 'url': x.url, 'name': x.name} for x in srcs]}
    name = re.sub(r'[^a-z0-9]+', '-', c.name.lower()).strip('-') or 'curator'
    return Response(json.dumps(data, indent=2), media_type='application/json',
                    headers={'Content-Disposition': f'attachment; filename="{name}.watchcraft.json"'})


# ---------- topics (knowledge + followed news topics)

class TopicIn(BaseModel):
    name: str | None = Input(default=None, min_length=1, max_length=100)
    description: str | None = Input(default=None, max_length=10000)
    keywords: list[str] | None = None
    notes: str | None = Input(default=None, max_length=50000)
    kind: str | None = Input(default=None, pattern='^(knowledge|news)$')
    muted: bool | None = None
    pinned: bool | None = None


def topic_dict(s, t: Topic) -> dict:
    n = s.exec(select(func.count()).select_from(TopicItem).where(TopicItem.topic_id == t.id)).one()
    last_added = s.exec(select(func.max(TopicItem.added_at)).where(TopicItem.topic_id == t.id)).one()
    return {**t.model_dump(), 'count': n, 'last_added': last_added}


@router.get('/topics')
def topics(kind: str | None = None, pid: int = Depends(profile_id)):
    with session() as s:
        q = select(Topic).where(Topic.profile_id == pid)
        if kind:
            q = q.where(Topic.kind == kind)
        rows = [topic_dict(s, t) for t in s.exec(q).all()]
        return sorted(rows, key=lambda t: (not t['pinned'], -(t['last_added'] or 0), t['name'].lower()))


@router.post('/topics')
def create_topic(body: TopicIn, pid: int = Depends(profile_id)):
    if not body.name:
        raise HTTPException(422, 'Name required')
    with session() as s:
        data = body.model_dump(exclude_none=True)
        data['keywords'] = _clip_list(data.get('keywords')) or [body.name.lower()]
        t = Topic(profile_id=pid, **data)
        s.add(t); s.commit(); s.refresh(t)
        return topic_dict(s, t)


@router.get('/topics/{tid}')
def topic(tid: int, pid: int = Depends(profile_id)):
    with session() as s:
        t = owned(s, Topic, tid, pid)
        out = topic_dict(s, t)
        linked = s.exec(select(ContentItem).join(TopicItem, TopicItem.item_id == ContentItem.id).where(TopicItem.topic_id == tid)
                        .order_by(TopicItem.added_at.desc()).limit(100)).all()
        out['items'] = serialize(s, pid, list(linked))
        expr = ' OR '.join('"' + k.replace('"', '') + '"' for k in (t.keywords or [t.name]) if k.strip())
        recent = []
        if expr:
            recent = s.exec(item_query(pid, section='discover').where(
                ContentItem.id.in_(text('SELECT rowid FROM content_fts WHERE content_fts MATCH :q').bindparams(q=expr)),
                ContentItem.id.not_in([i.id for i in linked] or [0])).order_by(ContentItem.first_seen.desc()).limit(20)).all()
        out['recent'] = serialize(s, pid, list(recent))
        out['curators'] = [{'id': c.id, 'name': c.name} for c in s.exec(select(Curator).where(Curator.profile_id == pid)).all()
                           if c.topic_id == tid or any(k.lower() in f'{c.name} {c.instructions} {" ".join(c.keywords)}'.lower() for k in (t.keywords or [t.name]))]
        others = s.exec(select(Topic).where(Topic.profile_id == pid, Topic.id != tid, Topic.kind == t.kind)).all()
        mine = {i.id for i in linked}
        out['related'] = [topic_dict(s, o) for o in others
                          if mine & set(s.exec(select(TopicItem.item_id).where(TopicItem.topic_id == o.id)).all())
                          or set(map(str.lower, o.keywords)) & set(map(str.lower, t.keywords))][:8]
        return out


@router.patch('/topics/{tid}')
def update_topic(tid: int, body: TopicIn, pid: int = Depends(profile_id)):
    with session() as s:
        t = owned(s, Topic, tid, pid)
        data = body.model_dump(exclude_none=True)
        if 'keywords' in data:
            data['keywords'] = _clip_list(data['keywords'])
        for k, v in data.items():
            setattr(t, k, v)
        s.add(t); s.commit(); s.refresh(t)
        return topic_dict(s, t)


@router.delete('/topics/{tid}')
def delete_topic(tid: int, pid: int = Depends(profile_id)):
    with session() as s:
        t = owned(s, Topic, tid, pid)
        s.exec(delete(TopicItem).where(TopicItem.topic_id == tid))
        for c in s.exec(select(Curator).where(Curator.topic_id == tid)).all():
            c.topic_id = None; s.add(c)
        s.delete(t); s.commit()
        return {'ok': True}


@router.post('/topics/{tid}/items/{iid}')
def link_topic(tid: int, iid: int, pid: int = Depends(profile_id)):
    with session() as s:
        owned(s, Topic, tid, pid)
        if not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        if not s.get(TopicItem, (tid, iid)):
            s.add(TopicItem(topic_id=tid, item_id=iid)); s.commit()
        return {'ok': True}


@router.delete('/topics/{tid}/items/{iid}')
def unlink_topic(tid: int, iid: int, pid: int = Depends(profile_id)):
    with session() as s:
        owned(s, Topic, tid, pid)
        s.exec(delete(TopicItem).where(TopicItem.topic_id == tid, TopicItem.item_id == iid)); s.commit()
        return {'ok': True}


# ---------- Scout Report: activity digest, separate from subject briefings

class ReportConfigInput(BaseModel):
    frequency: str | None = Input(default=None, pattern='^(manual|daily|weekly)$')
    show_home: bool | None = None


class ReportGenerateInput(BaseModel):
    period: str = Input(default='daily', pattern='^(daily|weekly)$')
    curator_id: int | None = None


@router.get('/scout-report/config')
def report_config(pid: int = Depends(profile_id)):
    with session() as s:
        row = s.get(ScoutReportConfig, pid)
        return row.model_dump() if row else {'profile_id': pid, 'frequency': 'manual', 'next_run': None, 'show_home': False}


@router.put('/scout-report/config')
def report_config_update(body: ReportConfigInput, pid: int = Depends(profile_id)):
    with session() as s:
        row = s.get(ScoutReportConfig, pid) or ScoutReportConfig(profile_id=pid)
        if body.frequency is not None and body.frequency != row.frequency:
            row.frequency = body.frequency
            row.next_run = None if body.frequency == 'manual' else time.time() + (86400 if body.frequency == 'daily' else 604800)
        if body.show_home is not None: row.show_home = body.show_home
        s.add(row); s.commit(); s.refresh(row)
        return row.model_dump()


def _kid_issue(s: Session, pid: int, issue: dict) -> dict:
    """A stored Scout Report as a child may read it: only kid-safe findings, no meme or alert lines."""
    if not is_child(s, pid):
        return issue
    sections = dict(issue.get('sections') or {})
    findings = sections.get('findings') or []
    safe = kidsafe.safe_set(s, [f.get('id') for f in findings if isinstance(f, dict)], pid)
    sections['findings'] = [f for f in findings if isinstance(f, dict) and f.get('id') in safe]
    sections['memes'], sections['alerts'] = [], []
    sections['stories'] = [x for x in sections.get('stories') or [] if isinstance(x, dict) and x.get('kind') not in ('meme', 'alerts')]
    return {**issue, 'sections': sections, 'item_ids': [f['id'] for f in sections['findings']]}


@router.get('/scout-report/issues')
def report_issues(pid: int = Depends(profile_id)):
    with session() as s:
        return [_kid_issue(s, pid, i.model_dump()) for i in s.exec(select(ScoutReportIssue).where(ScoutReportIssue.profile_id == pid)
                                                .order_by(ScoutReportIssue.created_at.desc()).limit(50)).all()]


@router.get('/scout-report/preview')
def report_preview(pid: int = Depends(profile_id)):
    """Home-card cases: disabled, enabled with no report yet, the newest report, and the schedule."""
    with session() as s:
        config = s.get(ScoutReportConfig, pid)
        if not config or not config.show_home:
            return {'enabled': False, 'issue': None}
        issue = s.exec(select(ScoutReportIssue).where(ScoutReportIssue.profile_id == pid, ScoutReportIssue.curator_id == None)
                       .order_by(ScoutReportIssue.created_at.desc()).limit(1)).first()
        issue_out = _kid_issue(s, pid, issue.model_dump()) if issue else None
        out = {'enabled': True, 'issue': issue_out,
               'frequency': config.frequency, 'next_run': config.next_run if config.next_run and config.frequency != 'manual' else None}
        if issue:
            sections = issue_out['sections'] or {}
            out['counts'] = {'findings': len(sections.get('findings') or []),
                             'runs': (sections.get('runs') or {}).get('count', 0),
                             'attention': (sections.get('runs') or {}).get('failed', 0) + len(sections.get('alerts') or []),
                             'stories': len(sections.get('stories') or [])}
        return out


@router.post('/scout-report/generate')
def report_generate(body: ReportGenerateInput, pid: int = Depends(profile_id)):
    from . import scout_report
    issue = scout_report.generate(pid, body.period, body.curator_id)
    with session() as s:
        return _kid_issue(s, pid, issue)


# ---------- briefings

class BriefingIn(BaseModel):
    name: str | None = Input(default=None, min_length=1, max_length=100)
    curator_ids: list[int] | None = None
    topic_ids: list[int] | None = None
    frequency: str | None = Input(default=None, pattern='^(manual|daily|weekly)$')
    length: str | None = Input(default=None, pattern='^(concise|detailed)$')


def _apply_briefing(s, b: Briefing, body: BriefingIn, pid: int) -> None:
    data = body.model_dump(exclude_none=True)
    for cid in data.get('curator_ids', []):
        owned(s, Curator, cid, pid)
    for tid in data.get('topic_ids', []):
        owned(s, Topic, tid, pid)
    for k, v in data.items():
        setattr(b, k, v)
    if 'frequency' in data:
        b.next_run = None if b.frequency == 'manual' else time.time() + (86400 if b.frequency == 'daily' else 7 * 86400)


@router.get('/briefings')
def briefings(pid: int = Depends(profile_id)):
    with session() as s:
        return s.exec(select(Briefing).where(Briefing.profile_id == pid).order_by(Briefing.created_at.desc())).all()


@router.post('/briefings')
def create_briefing(body: BriefingIn, pid: int = Depends(profile_id)):
    if not body.name:
        raise HTTPException(422, 'Name required')
    with session() as s:
        b = Briefing(profile_id=pid, name=body.name)
        _apply_briefing(s, b, body, pid)
        s.add(b); s.commit(); s.refresh(b)
        return b


@router.patch('/briefings/{bid}')
def update_briefing(bid: int, body: BriefingIn, pid: int = Depends(profile_id)):
    with session() as s:
        b = owned(s, Briefing, bid, pid)
        _apply_briefing(s, b, body, pid)
        s.add(b); s.commit(); s.refresh(b)
        return b


@router.delete('/briefings/{bid}')
def delete_briefing(bid: int, pid: int = Depends(profile_id)):
    with session() as s:
        b = owned(s, Briefing, bid, pid)
        s.exec(delete(BriefingIssue).where(BriefingIssue.briefing_id == bid))
        s.exec(delete(AgentEvent).where(AgentEvent.kind == activity.KIND, AgentEvent.profile_id == pid,
                                       AgentEvent.payload['briefing_id'].as_integer() == bid))
        s.delete(b); s.commit()
        return {'ok': True}


@router.post('/briefings/{bid}/generate')
def generate_briefing(bid: int, pid: int = Depends(profile_id)):
    with session() as s:
        b = owned(s, Briefing, bid, pid)
        name = b.name
    try:
        with slots.slot(f'briefing-{bid}', 'briefing', bid, pid, name, priority=True):
            return ai.generate_briefing(bid)
    except slots.Busy as exc:
        raise HTTPException(409, 'This briefing is already being written.') from exc


@router.get('/briefings/{bid}/issues')
def issues(bid: int, pid: int = Depends(profile_id)):
    with session() as s:
        owned(s, Briefing, bid, pid)
        rows = s.exec(select(BriefingIssue).where(BriefingIssue.briefing_id == bid).order_by(BriefingIssue.created_at.desc()).limit(50)).all()
        if is_child(s, pid):
            # Written prose cannot be partly filtered: a child reads only issues built from kid-safe items.
            rows = [r for r in rows if len(kidsafe.safe_set(s, r.item_ids or [], pid)) == len(set(r.item_ids or []))]
        return rows


# ---------- alerts

@router.get('/alerts')
def alerts(state: str = 'new', severity: str | None = None, curator_id: int | None = None,
           pid: int = Depends(profile_id)):
    with session() as s:
        q = select(Alert).where(Alert.profile_id == pid)
        if state == 'new':
            q = q.where(Alert.state == 'new', or_(Alert.snooze_until == None, Alert.snooze_until < time.time()))  # noqa: E711
        elif state == 'snoozed':
            q = q.where(Alert.state == 'new', Alert.snooze_until >= time.time())
        elif state != 'all':
            q = q.where(Alert.state == state)
        if severity:
            levels = [x.strip() for x in severity.split(',') if x.strip() in engine.SEVERITY]
            if levels:
                q = q.where(Alert.severity.in_(levels))
        if curator_id is not None:
            owned(s, Curator, curator_id, pid)
            q = q.where(Alert.curator_id == curator_id)
        rows = s.exec(q.order_by(Alert.created_at.desc()).limit(200)).all()
        its = {i['id']: i for i in serialize(s, pid, list(s.exec(select(ContentItem).where(ContentItem.id.in_([a.item_id for a in rows]))).all()))}
        return {'items': [{**a.model_dump(), 'item': its.get(a.item_id)} for a in rows if a.item_id in its], 'total': len(rows)}


class AlertStateIn(BaseModel):
    state: str = Input(pattern='^(new|read|resolved)$')
    snooze_hours: int | None = Input(default=None, ge=1, le=24 * 30)


@router.post('/alerts/{aid}/state')
def alert_state(aid: int, body: AlertStateIn, pid: int = Depends(profile_id)):
    with session() as s:
        a = owned(s, Alert, aid, pid)
        a.state = body.state
        a.snooze_until = time.time() + body.snooze_hours * 3600 if body.snooze_hours else None
        s.add(a); s.commit()
        return {'ok': True}


# ---------- search

@router.get('/search/semantic')
def semantic_search(q: str = '', limit: int = 20, pid: int = Depends(profile_id)):
    """Rank items by meaning rather than words. Needs an embeddings model; says so when it has none."""
    from . import semantic
    ok, reason = semantic.available()
    if not ok:
        return {'available': False, 'reason': reason, 'items': []}
    try:
        ranked = semantic.search(q.strip()[:300], pid, max(1, min(limit, 50)))
    except ValueError as e:
        return {'available': False, 'reason': str(e), 'items': []}
    with session() as s:
        rows = {i.id: i for i in s.exec(select(ContentItem).where(ContentItem.id.in_([i for i, _ in ranked] or [0]))).all()}
        items = serialize(s, pid, [rows[i] for i, _ in ranked if i in rows])
    scores = dict(ranked)
    for item in items:
        item['similarity'] = scores.get(item['id'])
    return {'available': True, 'reason': '', 'items': items}


@router.get('/search/semantic/status')
def semantic_status():
    from . import semantic
    return semantic.status()


@router.get('/search')
def search(q: str = '', type: str = '', provider: str = '', scope: str = 'all', offset: int = 0, limit: int = 30,
           curator: int | None = None, source: int | None = None, topic: int | None = None, tags: str = '',
           saved: bool = False, unread: bool = False, since: float | None = None, until: float | None = None,
           min_score: float | None = None, sort: str = 'relevance', pid: int = Depends(profile_id)):
    """Local search across indexed content, videos, curators, collections and topics. No AI per keystroke."""
    q = q.strip()[:300]
    if not q:
        return {'items': [], 'total': 0, 'videos': [], 'curators': [], 'collections': [], 'topics': []}
    like = f'%{q}%'
    with session() as s:
        # Filter IDs are profile-owned.  Rejecting foreign IDs before building the
        # query avoids using a topic/source as an oracle across profiles.
        if curator is not None: owned(s, Curator, curator, pid)
        if source is not None: owned(s, Source, source, pid)
        if topic is not None: owned(s, Topic, topic, pid)
        common = dict(type=type, provider=provider, curator=curator, saved=saved, unread=unread,
                      min_score=min_score, since=since, until=until, topic=topic)
        if scope == 'library':
            stmt = item_query(pid, section='library', **common)
        elif scope == 'knowledge':
            stmt = item_query(pid, section='library', **common).where(
                ContentItem.id.in_(select(TopicItem.item_id).join(Topic, Topic.id == TopicItem.topic_id).where(Topic.profile_id == pid)))
        else:
            stmt = item_query(pid, section='all', **common)
        if source:
            stmt = stmt.where(ContentItem.id.in_(select(CuratorDiscovery.item_id).where(
                CuratorDiscovery.profile_id == pid, CuratorDiscovery.source_id == source)))
        if tags:
            wanted = [x.strip() for x in tags.split(',') if x.strip()][:12]
            if wanted:
                # Tags are stored as JSON arrays; LIKE keeps this compatible with SQLite and existing databases.
                stmt = stmt.where(ItemState.profile_id == pid,
                                  *[ItemState.tags.like(f'%"{x.replace(chr(34), chr(39))}"%') for x in wanted])
        expr = fts_query(q)
        notes = select(ItemState.item_id).where(ItemState.profile_id == pid, ItemState.notes.like(like))
        if expr:
            indexed = ContentItem.id.in_(text('SELECT rowid FROM content_fts WHERE content_fts MATCH :q').bindparams(q=expr))
            # Notes are profile-private and are not part of the shared FTS index.
            stmt = stmt.where(or_(indexed, ContentItem.id.in_(notes)))
        else:
            stmt = stmt.where(ContentItem.id.in_(notes))
        if expr and sort == 'relevance':
            rank = text('(SELECT rank FROM content_fts WHERE content_fts MATCH :rq AND rowid = contentitem.id) NULLS LAST').bindparams(rq=expr)
            ordered = stmt.order_by(rank, ContentItem.first_seen.desc())
        else:
            when = func.coalesce(ContentItem.published_at, ContentItem.first_seen)
            ordered = stmt.order_by(when.desc(), ContentItem.id.desc())
        total = s.exec(select(func.count()).select_from(stmt.subquery())).one()
        rows = list(s.exec(ordered.offset(max(0, offset)).limit(max(1, min(limit, 100)))).all())
        videos = []
        if scope == 'all' and type in ('', 'video'):
            # The video library is household media, not one profile's findings: searching
            # "octopus" must find the octopus videos whoever's playlist collected them.
            # Channels this profile blocked stay out.
            from ..models import Candidate, Category, ProfileChannel, Video
            blocked = select(ProfileChannel.channel_id).where(ProfileChannel.profile_id == pid, ProfileChannel.blocked == True)  # noqa: E712
            vq = select(Video).where(Video.channel_id.not_in(blocked), or_(Video.title.like(like), Video.channel_name.like(like)))
            if is_child(s, pid):
                # A child searches only videos its own kid-safe categories accepted, not household media.
                vq = vq.where(Video.id.in_(select(Candidate.video_id).join(Category, Category.id == Candidate.category_id).where(
                    Category.profile_id == pid, Category.kid_safe == True, Candidate.status == 'accepted')))  # noqa: E712
            videos = [{'id': v.id, 'title': v.title, 'channel_name': v.channel_name, 'thumbnail': f'/api/thumb/{v.id}'}
                      for v in s.exec(vq
                                      .order_by(Video.published_at.desc().nulls_last()).limit(24)).all()]
        return {'items': serialize(s, pid, rows), 'total': total, 'videos': videos,
                'curators': [{'id': c.id, 'name': c.name, 'kind': c.kind} for c in s.exec(select(Curator).where(
                    Curator.profile_id == pid, or_(Curator.name.like(like), Curator.instructions.like(like), Curator.subject.like(like)))).all()][:10],
                'collections': [{'id': c.id, 'name': c.name} for c in s.exec(select(Collection).where(Collection.profile_id == pid, Collection.name.like(like))).all()][:10],
                'topics': [{'id': t.id, 'name': t.name, 'kind': t.kind} for t in s.exec(select(Topic).where(
                    Topic.profile_id == pid, or_(Topic.name.like(like), Topic.notes.like(like), Topic.description.like(like)))).all()][:10]}


class WebIn(BaseModel):
    q: str = Input(min_length=1, max_length=300)
    providers: list[str] = Input(default_factory=lambda: ['web_search'])


@router.post('/search/web')
def web_search(body: WebIn, pid: int = Depends(profile_id)):  # noqa: ARG001 — profile check gates access
    """Live external search. Results are NOT stored until the user saves one."""
    results, errors = [], []
    for key in body.providers[:6]:
        p = PROVIDERS.get(key)
        if not p or p.mode != 'query':
            errors.append({'provider': key, 'message': 'Not a searchable provider.'}); continue
        ok, reason = p.availability()
        if not ok:
            errors.append({'provider': key, 'message': reason}); continue
        try:
            for d in p.fetch('', body.q)[:15]:
                results.append({'title': d.get('title', ''), 'url': d.get('url', ''), 'snippet': (d.get('summary') or '')[:400],
                                'provider': key, 'type': d.get('type') or p.default_type})
        except Exception as e:  # noqa: BLE001
            errors.append({'provider': key, 'message': engine._safe_error(e)})
    seen, unique = set(), []
    for r in results:
        if r['url'] not in seen:
            seen.add(r['url']); unique.append(r)
    return {'results': unique, 'errors': errors}


class SavedSearchIn(BaseModel):
    name: str = Input(min_length=1, max_length=100)
    query: str = Input(default='', max_length=300)
    filters: dict = Input(default_factory=dict)
    pinned: bool = False


@router.get('/saved-searches')
def saved_searches(pid: int = Depends(profile_id)):
    with session() as s:
        return s.exec(select(SavedSearch).where(SavedSearch.profile_id == pid).order_by(SavedSearch.created_at.desc())).all()


@router.post('/saved-searches')
def create_saved_search(body: SavedSearchIn, pid: int = Depends(profile_id)):
    with session() as s:
        filters = {str(k)[:40]: str(v)[:200] for k, v in list(body.filters.items())[:20]}
        x = SavedSearch(profile_id=pid, name=body.name, query=body.query, filters=filters, pinned=body.pinned)
        s.add(x); s.commit(); s.refresh(x)
        return x


@router.delete('/saved-searches/{sid}')
def delete_saved_search(sid: int, pid: int = Depends(profile_id)):
    with session() as s:
        s.delete(owned(s, SavedSearch, sid, pid)); s.commit()
        return {'ok': True}



# ---------- Meme Radar

def _visible_to(col, pid: int):
    """Profile visibility for meme items: found by its curators or touched by it. Two INs keep
    the join graph clean; a union of differently-shaped selects makes SQLA warn about crosses.
    A child sees only memes whose picture passed the kid-safe check."""
    meme_ids = select(ContentItem.id).where(ContentItem.type == 'meme')
    found = select(CuratorDiscovery.item_id).where(CuratorDiscovery.profile_id == pid, CuratorDiscovery.item_id.in_(meme_ids))
    touched = select(ItemState.item_id).where(ItemState.profile_id == pid, ItemState.item_id.in_(meme_ids))
    seen = or_(col.in_(found), col.in_(touched))
    if curation_views.child(pid):
        return seen & col.in_(kidsafe.safe_ids(pid).where(KidSafeVerdict.image_checked == True))  # noqa: E712
    return seen


def _attach_meme(s: Session, rows: list[dict]) -> None:
    mapping = memes.example_map(s, [r['id'] for r in rows])
    for r in rows:
        r['meme'] = mapping.get(r['id'])


class MemeLanguageIn(BaseModel):
    hidden: bool = True


@router.post('/memes/languages/{code}/hide')
def hide_meme_language(code: str, body: MemeLanguageIn, pid: int = Depends(profile_id)):
    """Remember a language this profile does not want in the meme feed, or forget it again."""
    code = code.strip().lower()
    if not re.fullmatch(r'[a-z]{2,3}(?:-[a-z]{2,4})?', code):
        raise HTTPException(422, 'Use a language code such as de or pt-BR.')
    with session() as s:
        p = s.get(Profile, pid)
        prefs = dict(p.prefs or {})
        hidden = [x for x in (prefs.get('hidden_meme_languages') or []) if isinstance(x, str) and x != code]
        timestamps = dict(prefs.get('hidden_meme_languages_at') or {})
        if body.hidden:
            if code not in (prefs.get('hidden_meme_languages') or []):
                timestamps[code] = time.time()
            hidden.append(code)
        else:
            timestamps.pop(code, None)
        allowed = [x for x in (prefs.get('meme_languages') or []) if isinstance(x, str)]
        if allowed:  # keep the chosen languages in step with a hide or undo from the feed
            allowed = [x for x in allowed if x != code] + ([] if body.hidden else [code])
            prefs['meme_languages'] = allowed or [code]
        prefs['hidden_meme_languages'] = hidden[:20]
        prefs['hidden_meme_languages_at'] = timestamps
        p.prefs = prefs
        s.add(p); s.commit()
        return {'hidden_languages': prefs['hidden_meme_languages']}


class MemeLanguagesIn(BaseModel):
    languages: list[str] = Input(default_factory=list, max_length=60)


@router.put('/memes/languages')
def set_meme_languages(body: MemeLanguagesIn, pid: int = Depends(profile_id)):
    """The languages this profile wants in Meme Radar. Empty means every language. Memes with no detected
    language are always shown. A language chosen here is no longer hidden by an earlier thumbs-down."""
    codes = []
    for raw in body.languages:
        code = raw.strip().lower()
        if not re.fullmatch(r'[a-z]{2,3}(?:-[a-z]{2,4})?', code):
            raise HTTPException(422, 'Use language codes such as de or pt-br.')
        if code not in codes:
            codes.append(code)
    with session() as s:
        p = s.get(Profile, pid)
        prefs = dict(p.prefs or {})
        prefs['meme_languages'] = codes
        prefs['hidden_meme_languages'] = [x for x in (prefs.get('hidden_meme_languages') or []) if x not in codes]
        prefs['hidden_meme_languages_at'] = {k: v for k, v in (prefs.get('hidden_meme_languages_at') or {}).items()
                                             if k not in codes}
        p.prefs = prefs
        s.add(p); s.commit()
        return {'languages': codes, 'hidden_languages': prefs['hidden_meme_languages']}


MEME_REFRESH_COOLDOWN = 5 * 60


@router.post('/memes/refresh')
def refresh_memes(pid: int = Depends(profile_id)):
    """Ask enabled humor collectors for fresh posts; the worker keeps normal source pacing."""
    from .meme_quality import humor_curator
    now = time.time()
    with session() as s:
        started, busy, fresh, next_fresh = [], 0, 0, []
        for c in s.exec(select(Curator).where(Curator.profile_id == pid, Curator.enabled == True)).all():  # noqa: E712
            if not humor_curator(c):
                continue
            if c.last_status in ('running', 'queued') and (c.next_run or 0) > now:
                busy += 1
            elif c.last_run and now - c.last_run < MEME_REFRESH_COOLDOWN:
                fresh += 1
                next_fresh.append(c.last_run + MEME_REFRESH_COOLDOWN)
            else:
                c.next_run, c.last_status = 0, 'queued'
                s.add(c)
                started.append(c.id)
        s.commit()
    for cid in started:
        engine.start(cid)
    return {'started': len(started), 'running': busy, 'recent': fresh,
            'next_at': min(next_fresh) if fresh and not started and not busy else None}


@router.get('/memes/items')
def meme_items(view: str = 'examples', q: str = '', community: str = '', provider: str = '', language: str = '',
               format_id: int | None = None, topic: int = 0, since: float | None = None, until: float | None = None,
               offset: int = 0, limit: int = 30, curation: str = 'curated', cursor: str = '',
               pid: int = Depends(profile_id)):
    """Visual humor first; saved/history retain intentionally kept non-humor Moments.

    A keyset cursor keeps scrolling stable when earlier cards are hidden or new items arrive.
    Offset remains available to older clients; totals describe the complete matching feed.
    """
    after = None
    if cursor:
        try:
            stamp, iid = cursor.split(':')
            after = (float(stamp), int(iid))
            if not math.isfinite(after[0]) or after[0] < 0 or after[1] < 1:
                raise ValueError
        except (ValueError, TypeError):
            raise HTTPException(400, 'Invalid meme feed cursor') from None
    limit = max(1, min(limit, 100))
    with session() as s:
        st = ItemState
        stmt = (select(ContentItem).join(MemeExample, MemeExample.item_id == ContentItem.id)
                .outerjoin(st, (st.item_id == ContentItem.id) & (st.profile_id == pid))
                .where(ContentItem.type == 'meme', _visible_to(ContentItem.id, pid)))
        if view != 'history':
            stmt = stmt.where(or_(MemeExample.dup_of == None,  # noqa: E711
                                  ~_visible_to(MemeExample.dup_of, pid)))
        if view == 'examples':
            stmt = stmt.where(or_(st.dismissed == None, st.dismissed == False))  # noqa: E711
            hidden = [int(t.target_key) for t, ts in s.exec(
                select(MemeTrend, MemeTrendState).join(MemeTrendState, MemeTrendState.trend_id == MemeTrend.id)
                .where(MemeTrendState.profile_id == pid, MemeTrendState.hidden == True,  # noqa: E711
                       MemeTrend.target_kind == 'format')).all()]
            if hidden:
                stmt = stmt.where(or_(MemeExample.format_id == None, MemeExample.format_id.not_in(hidden)))  # noqa: E711
        if view == 'saved':
            stmt = stmt.where(st.saved == True)  # noqa: E711
        elif view == 'examples' and (curation != 'all' or curation_views.child(pid)):
            from .meme_quality import candidate_clause
            stmt = stmt.where(curation_views.curated(pid, ContentItem.id),
                              MemeExample.has_media == True, candidate_clause(ContentItem, has_media=MemeExample.has_media))  # noqa: E712
        if community:
            stmt = stmt.where(MemeExample.community == community)
        if language:
            stmt = stmt.where(MemeExample.language == language)
        # Languages this profile asked never to see again, learned from thumbs-down reasons.
        prefs = s.get(Profile, pid).prefs or {}
        hidden_languages = [x for x in (prefs.get('hidden_meme_languages') or []) if isinstance(x, str) and x]
        if hidden_languages:
            stmt = stmt.where(or_(MemeExample.language == '', MemeExample.language.not_in(hidden_languages)))
        # Only the languages this profile chose (none chosen = all); undetected language always passes.
        allowed_languages = [x for x in (prefs.get('meme_languages') or []) if isinstance(x, str) and x]
        if allowed_languages:
            stmt = stmt.where(or_(MemeExample.language == '', MemeExample.language.in_(allowed_languages)))
        if provider:
            stmt = stmt.where(ContentItem.provider.in_(provider.split(',')))
        if format_id:
            stmt = stmt.where(MemeExample.format_id == format_id)
        if topic:
            owned = select(Topic.id).where(Topic.id == topic, Topic.profile_id == pid)
            stmt = stmt.where(ContentItem.id.in_(select(TopicItem.item_id).where(TopicItem.topic_id.in_(owned))))
        if q:
            expr = fts_query(q)
            if expr:
                stmt = stmt.where(ContentItem.id.in_(text('SELECT rowid FROM content_fts WHERE content_fts MATCH :q').bindparams(q=expr)))
        when = func.coalesce(ContentItem.published_at, ContentItem.first_seen)
        if since: stmt = stmt.where(when >= since)
        if until: stmt = stmt.where(when <= until)
        total = s.exec(select(func.count()).select_from(stmt.subquery())).one()
        if after:
            stamp, iid = after
            stmt = stmt.where(or_(ContentItem.first_seen < stamp,
                                  (ContentItem.first_seen == stamp) & (ContentItem.id < iid)))
        rows = s.exec(stmt.order_by(ContentItem.first_seen.desc(), ContentItem.id.desc())
                      .offset(0 if after else max(0, offset)).limit(limit + 1)).all()
        has_more = len(rows) > limit
        rows = rows[:limit]
        out = serialize(s, pid, list(rows))
        _attach_meme(s, out)
        next_cursor = f'{rows[-1].first_seen}:{rows[-1].id}' if has_more and rows else None
        return {'items': out, 'total': total, 'has_more': has_more, 'next_cursor': next_cursor}


@router.get('/memes/facets')
def meme_facets(pid: int = Depends(profile_id)):
    with session() as s:
        vis = _visible_to(MemeExample.item_id, pid)
        communities = s.exec(select(MemeExample.community, func.count(MemeExample.item_id))
                             .where(MemeExample.community != '', vis)
                             .group_by(MemeExample.community).order_by(func.count(MemeExample.item_id).desc())
                             .limit(50)).all()
        languages = s.exec(select(MemeExample.language, func.count(MemeExample.item_id))
                           .where(MemeExample.language != '', vis)
                           .group_by(MemeExample.language).order_by(func.count(MemeExample.item_id).desc())
                           .limit(20)).all()
        prefs = s.get(Profile, pid).prefs or {}
        hidden = [x for x in (prefs.get('hidden_meme_languages') or []) if isinstance(x, str) and x]
        allowed = [x for x in (prefs.get('meme_languages') or []) if isinstance(x, str) and x]
        return {'communities': [{'key': c, 'count': n} for c, n in communities],
                'languages': [{'key': l, 'count': n} for l, n in languages],
                'hidden_languages': hidden, 'allowed_languages': allowed}


@router.get('/memes/trends')
def meme_trends(state: str = '', include_hidden: bool = False, pid: int = Depends(profile_id)):
    """Counted trend observations for this profile's collected memes; hidden trends only on request."""
    with session() as s:
        q = select(MemeTrend)
        if state:
            q = q.where(MemeTrend.state.in_([x for x in state.split(',') if x in memes.STATES]))
        trends = s.exec(q.order_by(MemeTrend.updated_at.desc()).limit(100)).all()
        out = []
        for t in trends:
            d = memes.trend_dict(s, t, pid)
            if not d['example_ids']:
                continue  # this profile has not collected any example of it
            if d['hidden'] and not include_hidden:
                continue
            out.append(d)
        return {'trends': out}


class TrendStateIn(BaseModel):
    followed: bool | None = None
    hidden: bool | None = None


@router.post('/memes/trends/{tid}/state')
def meme_trend_state(tid: int, body: TrendStateIn, pid: int = Depends(profile_id)):
    with session() as s:
        trend = s.get(MemeTrend, tid)
        if not trend or not memes.trend_dict(s, trend, pid)['example_ids']:
            raise HTTPException(404, 'Trend not found')
        st = s.get(MemeTrendState, (pid, tid)) or MemeTrendState(profile_id=pid, trend_id=tid)
        for k, v in body.model_dump(exclude_none=True).items():
            setattr(st, k, v)
        s.add(st); s.commit(); s.refresh(st)
        return {'followed': st.followed, 'hidden': st.hidden}


@router.get('/memes/formats')
def meme_formats(q: str = '', sort: str = 'new', offset: int = 0, limit: int = 30, pid: int = Depends(profile_id)):
    """Template groups earned their name from collected examples; 'new' is the newest grouping."""
    limit = max(1, min(limit, 100))
    with session() as s:
        grouped = select(MemeExample.format_id).where(_visible_to(MemeExample.item_id, pid))
        stmt = select(MemeFormat).where(MemeFormat.example_count >= 2, MemeFormat.id.in_(grouped))
        if q and not is_child(s, pid):  # names are not kid-checked, so a child cannot search them
            stmt = stmt.where(MemeFormat.name.ilike(f'%{q[:100]}%'))
        total = s.exec(select(func.count()).select_from(stmt.subquery())).one()
        order = MemeFormat.created_at.desc() if sort == 'new' else MemeFormat.last_seen.desc()
        rows = s.exec(stmt.order_by(order).offset(max(0, offset)).limit(limit)).all()
        out = []
        kid = is_child(s, pid)
        for f in rows:
            d = {'id': f.id, 'name': '' if kid else f.name, 'kind': f.kind, 'example_count': f.example_count,
                 'community_count': f.community_count, 'first_seen': f.first_seen, 'last_seen': f.last_seen,
                 'created_at': f.created_at}
            trend = s.exec(select(MemeTrend).where(MemeTrend.target_kind == 'format', MemeTrend.target_key == str(f.id))).first()
            d['state'] = trend.state if trend else 'newly_observed'
            d['featured_item_id'] = f.exemplar_item_id if not kid or kidsafe.image_ok(s, f.exemplar_item_id or 0, pid) else None
            out.append(d)
        return {'formats': out, 'total': total}


@router.get('/memes/formats/{fid}')
def meme_format(fid: int, pid: int = Depends(profile_id)):
    with session() as s:
        f = s.get(MemeFormat, fid)
        if not f:
            raise HTTPException(404, 'Format not found')
        members = s.exec(select(ContentItem).join(MemeExample, MemeExample.item_id == ContentItem.id)
                         .where(MemeExample.format_id == fid, _visible_to(ContentItem.id, pid))
                         .order_by(ContentItem.first_seen.desc()).limit(100)).all()
        if not members:
            raise HTTPException(404, 'Format not found')
        out = serialize(s, pid, list(members))
        if not out:
            raise HTTPException(404, 'Format not found')
        _attach_meme(s, out)
        return {'id': f.id, 'name': '' if is_child(s, pid) else f.name, 'kind': f.kind, 'example_count': f.example_count,
                'community_count': f.community_count, 'first_seen': f.first_seen, 'last_seen': f.last_seen,
                'items': out}


@router.get('/memes/items/{iid}/similar')
def meme_similar(iid: int, pid: int = Depends(profile_id)):
    with session() as s:
        it = s.get(ContentItem, iid)
        if not it or not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        ids = memes.similar_ids(s, iid)
        rows = s.exec(select(ContentItem).where(ContentItem.id.in_(ids), _visible_to(ContentItem.id, pid))).all()
        out = serialize(s, pid, list(rows))
        _attach_meme(s, out)
        return {'items': out}


class ExplainIn(BaseModel):
    refresh: bool = False


@router.post('/memes/items/{iid}/explain')
def meme_explain(iid: int, body: ExplainIn, pid: int = Depends(profile_id)):
    """Optional AI context. Stored separately from source facts; never invents an origin."""
    with session() as s:
        it = s.get(ContentItem, iid)
        if not it or it.type != 'meme' or not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        cached = it.enrichment.get('meme_explain') if it.enrichment else None
        if cached and not body.refresh:
            return {'ai': True, 'explanation': cached}
    if not ai.enabled():
        raise HTTPException(422, 'Meme explanations need the AI connection configured under Settings → AI.')
    try:
        with slots.slot(f'meme-explain-{iid}', 'meme_explain', iid, pid, 'Meme explanation'):
            with session() as s:
                it = s.get(ContentItem, iid)
                meta = it.meta or {}
                asset = s.get(CapturedAsset, (iid, 'image'))
                titles = list(s.exec(select(ContentItem.title).where(
                    ContentItem.id.in_(memes.similar_ids(s, iid) or [0]),
                    _visible_to(ContentItem.id, pid))).all())
                result = ai.explain_meme({'title': it.title, 'summary': it.summary, 'platform': meta.get('platform', ''),
                                          'community': meta.get('community', ''), 'tags': meta.get('tags', []),
                                          'first_seen': it.first_seen}, titles,
                                         assets.read(asset) if asset else None, asset.mime if asset else '')
    except slots.Busy:
        raise HTTPException(409, 'An explanation for this meme is already running.')
    except Exception as e:  # noqa: BLE001 — AI failures never break browsing
        raise HTTPException(502, f'The AI could not explain this meme ({engine._safe_error(e)}). Try again later.')
    result = {**{k: result.get(k, '') for k in ('what_shows', 'why_funny', 'referencing', 'origin', 'why_now', 'uncertain')},
              'ai': True, 'at': time.time()}
    with session() as s:
        it = s.get(ContentItem, iid)
        if not it or not can_see(s, pid, iid):
            raise HTTPException(404, 'Item not found')
        it.enrichment = {**it.enrichment, 'meme_explain': result}
        s.add(it); s.commit()
    return {'ai': True, 'explanation': result}


@router.post('/memes/sweep')
def meme_sweep():
    """Analyze collected meme examples and recount trends now instead of on the next scheduler tick."""
    return memes.sweep(throttled=False)


def delete_profile_data(s: Session, pid: int) -> None:
    """Called when a profile is deleted. Shared ContentItems stay (other profiles may reference them)."""
    from . import moodboards
    moodboards.delete_profile(s, pid)
    from . import moodboard_share
    moodboard_share.delete_profile(s, pid)
    from ..commonroom import api as commonroom_api
    commonroom_api.delete_profile(s, pid)
    from .models import ArticleShare
    from .personal_watch import PersonalWatch, WatchEvent, WatchObservation
    from .watcher_push import WatchDevice
    for model in (PersonalWatch, WatchEvent, WatchObservation, WatchDevice):
        s.exec(delete(model).where(model.profile_id == pid))
    s.exec(delete(ArticleShare).where(ArticleShare.profile_id == pid))
    cids = list(s.exec(select(Curator.id).where(Curator.profile_id == pid)).all())
    bids = list(s.exec(select(Briefing.id).where(Briefing.profile_id == pid)).all())
    colls = list(s.exec(select(Collection.id).where(Collection.profile_id == pid)).all())
    tids = list(s.exec(select(Topic.id).where(Topic.profile_id == pid)).all())
    s.exec(delete(CuratorSource).where(CuratorSource.curator_id.in_(cids or [0])))
    s.exec(delete(CuratorRun).where(CuratorRun.curator_id.in_(cids or [0])))
    s.exec(delete(BriefingIssue).where(BriefingIssue.briefing_id.in_(bids or [0])))
    s.exec(delete(CollectionItem).where(CollectionItem.collection_id.in_(colls or [0])))
    s.exec(delete(TopicItem).where(TopicItem.topic_id.in_(tids or [0])))
    s.exec(delete(AgentEvent).where(AgentEvent.kind.in_(['source_scout', activity.KIND]), AgentEvent.profile_id == pid))
    s.exec(delete(ScoutReportConfig).where(ScoutReportConfig.profile_id == pid))
    for model in (CaptureJob, CuratorDiscovery, ItemState, Alert, SavedSearch, Briefing, Collection, Topic, PageRevision, SourceCheck, SitemapEntry, WatcherRevision, Source, Curator, ScoutRun, ScoutPlan, ScoutReportIssue, MemeTrendState,
                  ItemVerdict, Edition, HubLesson, HubPreferenceCore, MasterQueue):
        s.exec(delete(model).where(model.profile_id == pid))
    from ..knowledge.models import KnowledgeChat, ProfileKnowledge, Teaching
    for model in (Teaching, ProfileKnowledge, KnowledgeChat):
        s.exec(delete(model).where(model.profile_id == pid))
    s.exec(delete(Setting).where(Setting.key.like(f'knowledge:mood:{pid}:%')))
    s.exec(delete(Setting).where(Setting.key == f'knowledge:music:{pid}'))
    from ..music import service as music_service
    music_service.delete_profile(s, pid)
    s.exec(delete(Setting).where(Setting.key.in_([f'watchcraft_master_nightly:{pid}', f'watchcraft_master_catchup:{pid}', f'watchcraft_master_manual:{pid}'])))
