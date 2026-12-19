"""Danish display for The Marquee: the profile preference `prefs.locale == 'da-DK'` (Settings → Appearance).

Jellyfin stores one metadata language per library and has no per-request translation, so library titles keep
the library's language. A Danish profile gets, on a title's page, the Danish title, overview, genres and tagline
from TMDB through Jellyseerr (`language=da`), and Danish age ratings everywhere:

- Medierådet ratings (A, 7, 11, 15) when Jellyfin or TMDB has a Danish one (`DK-7`, `DK-A`, TMDB country DK);
- otherwise an estimate from the US/other rating's minimum age, marked `estimated` so the page can say so.
"""
from __future__ import annotations

import re

from ..db import session
from ..models import Profile
from . import client as jf

DANISH = 'da-DK'
DK_LABELS = ('A', '7', '11', '15')


def profile_locale(pid: int | None) -> str:
    """The profile's display locale tag, or '' for the default (the browser's own)."""
    if pid is None:
        return ''
    with session() as s:
        p = s.get(Profile, pid)
    value = (p.prefs or {}).get('locale') if p else None
    return DANISH if value == DANISH else ''


def is_danish(pid: int | None) -> bool:
    return profile_locale(pid) == DANISH


def tmdb_language(pid: int | None) -> str | None:
    """`language` for Jellyseerr/TMDB requests; None keeps Jellyseerr's default (English)."""
    return 'da' if is_danish(pid) else None


def dk_label(rating: str | None) -> str | None:
    """A Danish (Medierådet) label from a Danish rating string: 'DK-7' → '7', 'DK-A' → 'A', TMDB '11' → '11'."""
    r = (rating or '').strip().upper().replace('_', '-')
    m = re.fullmatch(r'(?:DK[- ]?)?(A|7|11|15)', r)
    return m.group(1) if m else None


def estimate_dk(rating: str | None) -> str | None:
    """The Medierådet step at or above a non-Danish rating's minimum viewer age (estimate only).

    Rounds up, never down: an estimate must not make a title look suitable for younger children than its own
    rating says (PG-13 is 15 here, not 11).
    """
    age = jf.rating_age(rating)
    if age is None:
        return None
    if age <= 0:
        return 'A'
    if age <= 7:
        return '7'
    if age <= 11:
        return '11'
    return '15'


def dk_rating(rating: str | None) -> dict | None:
    """{'label', 'estimated'} for display, or None if there is nothing we understand."""
    if (label := dk_label(rating)) and (rating or '').strip().upper().startswith('DK'):
        return {'label': label, 'estimated': False}
    if label := estimate_dk(rating):
        return {'label': label, 'estimated': True}
    return None


def tmdb_dk_certification(r: dict, media_type: str) -> str | None:
    """Denmark's certification in a Jellyseerr movie/tv detail (TMDB release_dates / content_ratings)."""
    if media_type == 'movie':
        for rel in ((r.get('releases') or {}).get('results') or []):
            if rel.get('iso_3166_1') == 'DK':
                for d in rel.get('release_dates') or []:
                    if dk_label(d.get('certification')):
                        return dk_label(d.get('certification'))
        return None
    for cr in ((r.get('contentRatings') or {}).get('results') or []):
        if cr.get('iso_3166_1') == 'DK' and dk_label(cr.get('rating')):
            return dk_label(cr.get('rating'))
    return None
