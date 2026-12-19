"""Jellyseerr (Seerr / Overseerr API v1): titles outside the Jellyfin library, cast pages, discovery rows
and "Add to wanted" requests for The Marquee.

The administrator enters the Jellyseerr URL and API key in Settings → Jellyfin; the key never reaches the
browser. Posters come from TMDB through /api/jellyfin/seerr/img, so the browser only talks to the Hub.
Grown-up profiles only: discovery is not age-filtered.
"""
from __future__ import annotations

import datetime as dt
import re
import threading
import time
from typing import Any, Literal

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request, Response
from pydantic import BaseModel, Field

from ..access import hub_allowed, profile_id, require_admin
from ..db import get_kv, save_setting, session
from . import client as jf
from . import imdb
from . import locale as loc
from . import trailer as trailer_cache
from .models import JellyfinLink

router = APIRouter(prefix='/jellyfin/seerr', tags=['jellyfin'])
CONFIG_KEY = 'jellyseerr'
TMDB_IMG = 'https://image.tmdb.org/t/p'
IMG_SIZES = {'w92', 'w185', 'w342', 'w500', 'w780', 'w1280', 'original'}

# Tests swap in an httpx.MockTransport here.
transport: httpx.BaseTransport | None = None
img_transport: httpx.AsyncBaseTransport | None = None

# mediaInfo.status in Seerr: 1 unknown, 2 pending, 3 processing, 4 partially available, 5 available, 6 deleted
_STATUS = {2: 'requested', 3: 'processing', 4: 'partial', 5: 'available'}
_TTL = 600.0
_RATINGS_TTL = 6 * 3600.0
_RATINGS_BACKOFF = 60.0
_ratings_down_until = 0.0
_cache: dict[str, tuple[float, Any]] = {}
_cache_lock = threading.Lock()


# ---------------------------------------------------------------- config and transport

def config() -> dict:
    return {'url': '', 'api_key': '', **get_kv(CONFIG_KEY)}


def configured() -> bool:
    c = config()
    return bool(c['url'] and c['api_key'])


def call(method: str, path: str, *, params: dict | None = None, json: Any = None,
         url: str | None = None, key: str | None = None, timeout: float = 15.0) -> Any:
    c = config()
    base, api_key = url or c['url'], key if key is not None else c['api_key']
    if not base or not api_key:
        raise HTTPException(409, 'Jellyseerr is not set up. An administrator can add it in Settings → Jellyfin.')
    try:
        with httpx.Client(base_url=base.rstrip('/') + '/api/v1', transport=transport, timeout=httpx.Timeout(timeout),
                          headers={'X-Api-Key': api_key, 'Accept': 'application/json'}) as cl:
            r = cl.request(method, path, params={k: v for k, v in (params or {}).items() if v not in (None, '')}, json=json)
    except httpx.HTTPError as e:
        raise HTTPException(502, f'Cannot reach Jellyseerr ({type(e).__name__}).') from e
    if r.status_code in (401, 403):
        raise HTTPException(502 if r.status_code == 401 else 403,
                            'Jellyseerr rejected the API key.' if r.status_code == 401 else 'Jellyseerr does not allow that.')
    if r.status_code == 404:
        raise HTTPException(404, 'Not found on Jellyseerr.')
    if r.status_code == 409:
        raise HTTPException(409, 'That title is already requested.')
    if r.status_code >= 400:
        msg = ''
        try:
            msg = str((r.json() or {}).get('message') or '')[:200]
        except ValueError:
            pass
        raise HTTPException(502, f'Jellyseerr error {r.status_code}{": " + msg if msg else ""}.')
    try:
        return r.json() if r.content else None
    except ValueError:
        return None


def cached(key: str, fn, ttl: float = _TTL):
    now = time.monotonic()
    with _cache_lock:
        hit = _cache.get(key)
        if hit and now - hit[0] < ttl:
            return hit[1]
    value = fn()
    with _cache_lock:
        if len(_cache) > 500:
            _cache.clear()
        _cache[key] = (now, value)
    return value


def clear_cache() -> None:
    global _ratings_down_until
    with _cache_lock:
        _cache.clear()
    _ratings_down_until = 0.0


# ---------------------------------------------------------------- access

def require_seerr(pid: int = Depends(profile_id)) -> int:
    with session() as s:
        if not hub_allowed(s, pid):
            raise HTTPException(403, 'Discovery and requests are for grown-up profiles.')
    if not configured():
        raise HTTPException(409, 'Jellyseerr is not set up. An administrator can add it in Settings → Jellyfin.')
    return pid


# ---------------------------------------------------------------- shapes

def img(path: str | None, size: str) -> str | None:
    if not path or not re.fullmatch(r'/[A-Za-z0-9_-]+\.(?:jpg|jpeg|png|webp)', path):
        return None
    return f'/api/jellyfin/seerr/img/{size}{path}'


def _status(info: dict | None) -> tuple[str, str | None]:
    info = info or {}
    return _STATUS.get(info.get('status') or 1, 'none'), info.get('jellyfinMediaId') or None


def title(r: dict) -> dict | None:
    kind = r.get('mediaType') or ('tv' if 'firstAirDate' in r or 'name' in r and 'title' not in r else 'movie')
    if kind not in ('movie', 'tv') or not r.get('id'):
        return None
    date = r.get('releaseDate') if kind == 'movie' else r.get('firstAirDate')
    status, jid = _status(r.get('mediaInfo'))
    return {'tmdb_id': r['id'], 'media_type': kind, 'title': r.get('title') or r.get('name') or '',
            'year': int(date[:4]) if date and date[:4].isdigit() else None, 'date': date or None,
            'overview': r.get('overview') or '', 'rating': r.get('voteAverage') or None,
            'poster': img(r.get('posterPath'), 'w342'), 'backdrop': img(r.get('backdropPath'), 'w1280'),
            'status': status, 'jellyfin_id': jid}


def person_card(r: dict) -> dict | None:
    if not r.get('id') or not r.get('name'):
        return None
    known = [t['title'] for t in (title(k) for k in r.get('knownFor') or []) if t][:3]
    return {'id': r['id'], 'name': r['name'], 'image': img(r.get('profilePath'), 'w185'),
            'department': r.get('knownForDepartment') or '', 'known_for': known}


def _titles(rows) -> list[dict]:
    seen, out = set(), []
    for r in rows or []:
        t = title(r) if isinstance(r, dict) else None
        if t and (t['media_type'], t['tmdb_id']) not in seen:
            seen.add((t['media_type'], t['tmdb_id']))
            out.append(t)
    return out


# ---------------------------------------------------------------- settings

class ConfigIn(BaseModel):
    url: str = Field('', max_length=300)
    api_key: str = Field('', max_length=200)  # blank keeps the saved key


@router.get('/config', dependencies=[Depends(require_admin)])
def get_config():
    c = config()
    return {'url': c['url'], 'has_key': bool(c['api_key'])}


@router.put('/config', dependencies=[Depends(require_admin)])
def put_config(body: ConfigIn):
    clear_cache()
    if not body.url.strip():
        save_setting(CONFIG_KEY, {'url': '', 'api_key': ''})
        return {'url': '', 'has_key': False}
    url = jf.normalize_url(body.url)
    key = body.api_key.strip() or config()['api_key']
    if not key:
        raise HTTPException(422, 'Enter the Jellyseerr API key (Jellyseerr → Settings → General).')
    status = call('GET', '/status', url=url, key=key)
    if not isinstance(status, dict) or 'version' not in status:
        raise HTTPException(502, 'That address did not answer like Jellyseerr.')
    call('GET', '/auth/me', url=url, key=key)  # checks the key
    save_setting(CONFIG_KEY, {'url': url, 'api_key': key})
    return {'url': url, 'has_key': True, 'version': status.get('version')}


@router.get('/status')
def get_status(pid: int = Depends(profile_id)):
    with session() as s:
        allowed = hub_allowed(s, pid)
    return {'configured': configured(), 'allowed': allowed}


# ---------------------------------------------------------------- browse

ROWS: dict[str, tuple[str, str, dict]] = {
    'trending': ('Trending this week', '/discover/trending', {}),
    'in_theaters': ('In theaters now', '/discover/movies', {'sortBy': 'popularity.desc', '_from': -42, '_to': 0}),
    'new_digital': ('New on digital', '/discover/movies',
                    {'sortBy': 'popularity.desc', '_from': -130, '_to': -40, 'voteCountGte': 40}),
    'upcoming_movies': ('Coming to theaters', '/discover/movies/upcoming', {}),
    'popular_movies': ('Popular movies', '/discover/movies', {'sortBy': 'popularity.desc'}),
    'popular_tv': ('Popular shows', '/discover/tv', {'sortBy': 'popularity.desc'}),
    'upcoming_tv': ('New and upcoming shows', '/discover/tv/upcoming', {}),
}


def _row_params(spec: dict) -> dict:
    today = dt.date.today()
    params = {k: v for k, v in spec.items() if not k.startswith('_')}
    if '_from' in spec:
        params['primaryReleaseDateGte'] = (today + dt.timedelta(days=spec['_from'])).isoformat()
        params['primaryReleaseDateLte'] = (today + dt.timedelta(days=spec['_to'])).isoformat()
    return params


@router.get('/discover')
def discover_rows(pid: int = Depends(require_seerr)):
    return [{'id': k, 'title': v[0]} for k, v in ROWS.items()]


@router.get('/discover/{row}')
def discover(row: str, page: int = 1, pid: int = Depends(require_seerr)):
    if row not in ROWS:
        raise HTTPException(404, 'unknown row')
    name, path, spec = ROWS[row]
    page = min(max(1, page), 20)
    lang = loc.tmdb_language(pid)
    params = {**_row_params(spec), 'page': page, 'language': lang}
    r = cached(f'd:{row}:{page}:{dt.date.today()}:{lang}', lambda: call('GET', path, params=params)) or {}
    return {'id': row, 'title': name, 'items': _titles(r.get('results')), 'page': page,
            'pages': r.get('totalPages') or 1}


@router.get('/search')
def search(q: str, page: int = 1, pid: int = Depends(require_seerr)):
    q = q.strip()[:100]
    if not q:
        return {'titles': [], 'people': []}
    r = call('GET', '/search', params={'query': q, 'page': min(max(1, page), 20), 'language': loc.tmdb_language(pid)}) or {}
    rows = [x for x in r.get('results') or [] if isinstance(x, dict)]
    return {'titles': _titles(x for x in rows if x.get('mediaType') in ('movie', 'tv')),
            'people': [p for p in (person_card(x) for x in rows if x.get('mediaType') == 'person') if p]}


def _cast(credits: dict | None) -> list[dict]:
    out = []
    for c in (credits or {}).get('cast') or []:
        if c.get('id') and c.get('name'):
            out.append({'id': c['id'], 'name': c['name'], 'role': c.get('character') or '', 'image': img(c.get('profilePath'), 'w185')})
    return out[:30]


def _crew(credits: dict | None) -> list[dict]:
    wanted = ('Director', 'Screenplay', 'Writer', 'Creator', 'Producer', 'Original Music Composer', 'Director of Photography')
    groups: dict[str, list[str]] = {}
    for c in (credits or {}).get('crew') or []:
        if c.get('job') in wanted and c.get('name') and c['name'] not in groups.setdefault(c['job'], []):
            groups[c['job']].append(c['name'])
    return [{'role': j, 'names': ', '.join(groups[j][:4])} for j in wanted if groups.get(j)]


def _trailer(videos) -> str | None:
    for v in videos or []:
        if v.get('site') == 'YouTube' and v.get('type') == 'Trailer' and re.fullmatch(r'[A-Za-z0-9_-]{11}', v.get('key') or ''):
            return v['key']
    return None


def _num(v, lo: float, hi: float) -> float | None:
    return v if isinstance(v, (int, float)) and not isinstance(v, bool) and lo <= v <= hi else None


def _parse_ratings(r) -> dict | None:
    """Seerr's ratingscombined gives {rt: {...}, imdb: {...}}; its TV /ratings gives the RT block alone."""
    if not isinstance(r, dict):
        return None
    rt = r.get('rt') if 'rt' in r or 'imdb' in r else r
    rt = rt if isinstance(rt, dict) else {}
    imdb = r.get('imdb') if isinstance(r.get('imdb'), dict) else {}
    out = {'rt_critics': _num(rt.get('criticsScore'), 0, 100), 'rt_critics_label': rt.get('criticsRating') or None,
           'rt_audience': _num(rt.get('audienceScore'), 0, 100), 'rt_audience_label': rt.get('audienceRating') or None,
           'rt_url': rt.get('url') or None, 'imdb': _num(imdb.get('criticsScore'), 0, 10), 'imdb_url': imdb.get('url') or None}
    if out['rt_critics'] is None and out['rt_audience'] is None:
        out.update(rt_critics_label=None, rt_audience_label=None, rt_url=None)
    if out['imdb'] is None:
        out['imdb_url'] = None
    return out if out['rt_critics'] is not None or out['rt_audience'] is not None or out['imdb'] is not None else None


_NO_RATINGS = {'rt_critics': None, 'rt_critics_label': None, 'rt_audience': None, 'rt_audience_label': None,
               'rt_url': None, 'imdb': None, 'imdb_url': None}


def external_ratings(media_type: str, tmdb_id: int | None, imdb_id: str | None = None) -> dict | None:
    """Rotten Tomatoes and IMDb scores. None when nothing is known.

    Jellyseerr gives RT for both and IMDb for films; IMDb's own dataset (imdb.py) fills in the IMDb score for
    shows and for films Seerr has none for. Works without Seerr too (IMDb only).
    """
    out = _seerr_ratings(media_type, tmdb_id)
    imdb_id = (imdb_id or '').strip()
    if (out is None or out['imdb'] is None) and media_type in ('movie', 'tv'):
        score = imdb.rating(imdb_id)
        if score is not None:
            out = {**(out or _NO_RATINGS), 'imdb': score, 'imdb_url': f'https://www.imdb.com/title/{imdb_id}/'}
    return out


def _seerr_ratings(media_type: str, tmdb_id: int | None) -> dict | None:
    """Rotten Tomatoes and IMDb scores through Jellyseerr, cached for hours. None when unknown or Seerr is down."""
    if media_type not in ('movie', 'tv') or not tmdb_id or not configured():
        return None
    path = f'/movie/{tmdb_id}/ratingscombined' if media_type == 'movie' else f'/tv/{tmdb_id}/ratings'

    def load():
        try:
            return _parse_ratings(call('GET', path, timeout=5.0))
        except HTTPException as e:
            if e.status_code == 404:  # Seerr's "no ratings for this title": remember that too.
                return None
            raise
    global _ratings_down_until
    key = f'r:{media_type}:{tmdb_id}'
    with _cache_lock:
        hit = _cache.get(key)
    if not hit and time.monotonic() < _ratings_down_until:
        return None  # Seerr failed a moment ago: don't make every page wait on its timeout
    try:
        return cached(key, load, ttl=_RATINGS_TTL)
    except HTTPException:
        # Transient: not cached per title, but pages skip the lookup for a minute.
        _ratings_down_until = time.monotonic() + _RATINGS_BACKOFF
        return None


def _english(path: str, key: str) -> dict:
    """Jellyseerr's default-language (English) record, for text TMDB has no Danish translation of."""
    try:
        return cached(key, lambda: call('GET', path) or {}, ttl=60) or {}
    except HTTPException:
        return {}


@router.get('/title/{media_type}/{tmdb_id}')
def title_detail(media_type: Literal['movie', 'tv'], tmdb_id: int, pid: int = Depends(require_seerr)):
    lang = loc.tmdb_language(pid)
    r = cached(f't:{media_type}:{tmdb_id}:{lang}', lambda: call('GET', f'/{media_type}/{tmdb_id}', params={'language': lang}),
               ttl=60) or {}
    if lang and not r.get('overview'):
        # TMDB leaves the overview empty when it has no Danish translation: keep the English one then.
        en = _english(f'/{media_type}/{tmdb_id}', f't:{media_type}:{tmdb_id}:None')
        r = {**r, 'overview': en.get('overview') or '', 'tagline': r.get('tagline') or en.get('tagline') or ''}
    out = title({**r, 'mediaType': media_type}) or {}
    rel = (r.get('relatedVideos') or [])
    seasons = []
    if media_type == 'tv':
        have = {s.get('seasonNumber'): _STATUS.get(s.get('status') or 1, 'none') for s in (r.get('mediaInfo') or {}).get('seasons') or []}
        seasons = [{'number': s['seasonNumber'], 'name': s.get('name') or f'Season {s["seasonNumber"]}',
                    'episodes': s.get('episodeCount') or 0, 'date': s.get('airDate'), 'status': have.get(s['seasonNumber'], 'none')}
                   for s in r.get('seasons') or [] if isinstance(s.get('seasonNumber'), int) and s['seasonNumber'] > 0]
    networks = [n.get('name') for n in (r.get('networks') or r.get('productionCompanies') or []) if n.get('name')]
    rating = None
    for rel_ in ((r.get('releases') or {}).get('results') or []):
        if rel_.get('iso_3166_1') == 'US':
            rating = next((d.get('certification') for d in rel_.get('release_dates') or [] if d.get('certification')), None)
    for cr in ((r.get('contentRatings') or {}).get('results') or []):
        if cr.get('iso_3166_1') == 'US':
            rating = cr.get('rating') or rating
    out.update(
        tagline=r.get('tagline') or '', genres=[g['name'] for g in r.get('genres') or [] if g.get('name')],
        runtime_min=r.get('runtime') or (r.get('episodeRunTime') or [None])[0], official_rating=rating,
        studios=networks[:4], status_text=r.get('status') or '', cast=_cast(r.get('credits')),
        crew=_crew(r.get('credits')) + ([{'role': 'Created by', 'names': ', '.join(c['name'] for c in r['createdBy'] if c.get('name'))}]
                                       if r.get('createdBy') else []),
        seasons=seasons, trailer_key=_trailer(rel), original_title=r.get('originalTitle') or r.get('originalName'),
        imdb_id=(r.get('externalIds') or {}).get('imdbId') or r.get('imdbId'))
    out['external_ratings'] = external_ratings(media_type, tmdb_id, out['imdb_id'])
    dk = loc.tmdb_dk_certification(r, media_type)
    out['dk_rating'] = {'label': dk, 'estimated': False} if dk else loc.dk_rating(rating)
    if out['trailer_key']:
        # Like a library film: opening the page fetches the trailer, so Play Trailer plays a local file.
        trailer_cache.ensure(out['trailer_key'])
    return out


@router.get('/title/{media_type}/{tmdb_id}/similar')
def title_similar(media_type: Literal['movie', 'tv'], tmdb_id: int, pid: int = Depends(require_seerr)):
    def load():
        try:
            return call('GET', f'/{media_type}/{tmdb_id}/recommendations', params={'language': lang}) or {}
        except HTTPException:
            return {}
    lang = loc.tmdb_language(pid)
    return {'items': _titles(cached(f's:{media_type}:{tmdb_id}:{lang}', load).get('results'))[:20]}


@router.get('/person/{person_id}')
def person(person_id: int, pid: int = Depends(require_seerr)):
    def load():
        p = call('GET', f'/person/{person_id}', params={'language': lang}) or {}
        credits = call('GET', f'/person/{person_id}/combined_credits', params={'language': lang}) or {}
        return p, credits
    lang = loc.tmdb_language(pid)
    p, credits = cached(f'p:{person_id}:{lang}', load)
    if lang and not p.get('biography'):
        p = {**p, 'biography': _english(f'/person/{person_id}', f'pe:{person_id}').get('biography') or ''}
    acted = _titles(sorted((c for c in credits.get('cast') or [] if isinstance(c, dict)),
                           key=lambda c: -(c.get('popularity') or 0)))
    seen = {(t['media_type'], t['tmdb_id']) for t in acted}
    crew = [t for t in _titles(sorted((c for c in credits.get('crew') or [] if isinstance(c, dict)),
                                      key=lambda c: -(c.get('popularity') or 0)))
            if (t['media_type'], t['tmdb_id']) not in seen]
    return {'id': person_id, 'name': p.get('name') or '', 'biography': p.get('biography') or '',
            'birth': p.get('birthday'), 'death': p.get('deathday'), 'birthplace': p.get('placeOfBirth'),
            'department': p.get('knownForDepartment') or '', 'image': img(p.get('profilePath'), 'w500'),
            'cast': acted[:60], 'crew': crew[:30]}


@router.get('/person-by-name')
def person_by_name(name: str, pid: int = Depends(require_seerr)):
    """Jellyfin cast lists have names, not TMDB ids: find the best TMDB match."""
    name = name.strip()[:100]
    if not name:
        raise HTTPException(422, 'name required')
    r = cached(f'pn:{name.lower()}', lambda: call('GET', '/search', params={'query': name}) or {})
    people = [x for x in r.get('results') or [] if isinstance(x, dict) and x.get('mediaType') == 'person']
    exact = [x for x in people if (x.get('name') or '').casefold() == name.casefold()] or people
    if not exact:
        raise HTTPException(404, f'No online profile found for {name}.')
    return {'id': exact[0]['id']}


# ---------------------------------------------------------------- requests

class RequestIn(BaseModel):
    media_type: Literal['movie', 'tv']
    tmdb_id: int = Field(gt=0)
    seasons: list[int] | None = None  # tv only; None = every season


def _seerr_user(pid: int) -> int | None:
    """The Jellyseerr user linked to this profile's Jellyfin account, so the request shows under their name."""
    with session() as s:
        link = s.get(JellyfinLink, pid)
    if not link or not link.user_id:
        return None
    try:
        users = cached('users', lambda: call('GET', '/user', params={'take': 500}) or {}, ttl=300)
    except HTTPException:
        return None
    want = link.user_id.replace('-', '').lower()
    for u in users.get('results') or []:
        if str(u.get('jellyfinUserId') or '').replace('-', '').lower() == want:
            return u.get('id')
    return None


@router.post('/request')
def request_title(body: RequestIn, pid: int = Depends(require_seerr)):
    payload: dict[str, Any] = {'mediaType': body.media_type, 'mediaId': body.tmdb_id}
    if body.media_type == 'tv':
        payload['seasons'] = sorted({s for s in body.seasons if s > 0}) if body.seasons else 'all'
    if (uid := _seerr_user(pid)) is not None:
        payload['userId'] = uid
    r = call('POST', '/request', json=payload) or {}
    with _cache_lock:
        for k in [k for k in _cache if k.startswith(f't:{body.media_type}:{body.tmdb_id}') or k.startswith('d:')]:
            _cache.pop(k, None)
    media = r.get('media') or {}
    status = _STATUS.get(media.get('status') or 2, 'requested')
    return {'ok': True, 'status': 'requested' if status == 'none' else status}


# ---------------------------------------------------------------- images

_aclient: httpx.AsyncClient | None = None


@router.get('/img/{size}/{name}')
async def image(size: str, name: str, request: Request):
    if size not in IMG_SIZES or not re.fullmatch(r'[A-Za-z0-9_-]+\.(?:jpg|jpeg|png|webp)', name):
        raise HTTPException(404)
    global _aclient
    if _aclient is None or _aclient.is_closed:
        _aclient = httpx.AsyncClient(transport=img_transport, timeout=httpx.Timeout(15.0), follow_redirects=False)
    try:
        r = await _aclient.get(f'{TMDB_IMG}/{size}/{name}')
    except httpx.HTTPError as e:
        raise HTTPException(502, 'image unavailable') from e
    if r.status_code != 200:
        raise HTTPException(404)
    ctype = r.headers.get('content-type', 'image/jpeg')
    if not ctype.startswith('image/'):
        raise HTTPException(404)
    return Response(r.content, media_type=ctype, headers={'Cache-Control': 'public, max-age=1209600, immutable',
                                                          'X-Content-Type-Options': 'nosniff'})
