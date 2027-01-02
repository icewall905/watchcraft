"""What became of the curator's video picks: shown, played, finished, liked or disliked.

The judge's score is a prediction; this is the result. `outcome()` turns one profile's ratings and watch
history for one video into a name and a -1..1 value. The planner and the judge read the positive ones as
examples of real taste, the planner also sees what each search and channel led to, and Statistics shows
the totals. "Seen it" and unplayed videos are neutral: neither says whether the person liked the video."""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Iterable, Optional

from sqlalchemy import case
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlmodel import Session, col, func, select

from ..models import Candidate, Category, Feedback, Profile, Video, VideoImpression, WatchHistory, now
from .learn import APPROVED_REJECTION
from .runtime import aware

VALUES = {"loved": 1.0, "liked": 0.8, "finished": 0.5, "partial": 0.1, "opened": 0.0, "watching": 0.0,
          "seen": 0.0, "none": 0.0, "abandoned": -0.3, "disliked": -1.0}
POSITIVE = ("loved", "liked", "finished")
END = 0.8  # played this far counts as finished; `finished` alone can also mean "Seen it"
EARLY = 0.25  # stopped before this and not picked up again: abandoned
MIN_PLAY_S = 15  # a shorter play of a normal video is a misclick or a peek, not a verdict
SETTLE = timedelta(days=2)  # an unfinished video may still be resumed
VISIT = timedelta(minutes=30)  # the same card seen again within this is the same visit
MATURE = timedelta(days=14)  # a pick gets this long to be played before it counts as not played
SOURCE_DAYS = 120
# Rows the person brought in themselves say nothing about how well the agent finds videos.
NOT_AGENT = ("import", "manual")


def outcome(rating: Optional[int], position_s: float = 0, duration_s: float = 0, finished: bool = False,
            updated_at: Optional[datetime] = None, short: bool = False, at: Optional[datetime] = None) -> str:
    """One name from VALUES. A rating beats anything the player recorded."""
    if rating:
        return "disliked" if rating < 0 else "loved" if rating >= 2 else "liked"
    position, duration = position_s or 0, duration_s or 0
    if position <= 0:
        return "seen" if finished else "none"
    part = position / duration if duration > 0 else None
    if part is not None and part >= END:
        return "finished"
    if finished:
        return "seen"  # marked as seen part-way through
    last = aware(updated_at)
    if last is not None and (at or now()) - last < SETTLE:
        return "watching"
    if part is None or (position < MIN_PLAY_S and not short):
        return "opened"
    return "abandoned" if part < EARLY else "partial"


@dataclass
class Result:
    name: str = "none"
    played: bool = False
    finished: bool = False  # played to the end, whatever the rating says
    started_at: Optional[datetime] = None
    last_at: Optional[datetime] = None
    rated_at: Optional[datetime] = None

    @property
    def value(self) -> float:
        return VALUES[self.name]


def results(s: Session, profile_id: int, at: Optional[datetime] = None) -> dict[str, Result]:
    """video_id -> Result for every video this profile rated, played or marked as seen."""
    ratings: dict[str, tuple[int, datetime]] = {}
    for vid, rating, chips, when in s.exec(
            select(Feedback.video_id, Feedback.rating, Feedback.chips, Feedback.created_at)
            .where(Feedback.profile_id == profile_id, Feedback.content_type == "video", Feedback.rating != 0)
            .order_by(Feedback.id)).all():
        # Overruling a rejection is a correction to the judge, given before watching: not a like.
        if APPROVED_REJECTION in (chips or []):
            continue
        ratings[vid] = (rating, aware(when))  # the last rating wins
    out = {}
    rows = s.exec(select(WatchHistory, Video.is_short).join(Video, Video.id == WatchHistory.video_id, isouter=True)
                  .where(WatchHistory.profile_id == profile_id)).all()
    for h, short in rows:
        rating, rated = ratings.pop(h.video_id, (None, None))
        played = (h.position_s or 0) > 0
        last = aware(h.updated_at)
        out[h.video_id] = Result(outcome(rating, h.position_s, h.duration_s, h.finished, h.updated_at, bool(short), at),
                                 played, played and outcome(None, h.position_s, h.duration_s) == "finished",
                                 (aware(h.started_at) or last) if played else None, last, rated)
    for vid, (rating, rated) in ratings.items():
        out[vid] = Result(outcome(rating), last_at=rated, rated_at=rated)
    return out


# ------------------------------------------------------------------ for the prompts

def _length(seconds: Optional[int]) -> str:
    seconds = int(seconds or 0)
    return f"{seconds // 60}:{seconds % 60:02d}" if seconds > 0 else "length unknown"


def enjoyed(s: Session, cat: Category, n: int = 10, elsewhere: int = 0, per_channel: int = 2,
            exclude: Optional[str] = None, known: Optional[dict[str, Result]] = None) -> list[str]:
    """Videos the person really loved, liked or finished: this playlist's first, then up to `elsewhere`
    from their other playlists (labelled, since those can be about something else)."""
    known = results(s, cat.profile_id) if known is None else known
    good = [vid for vid, r in known.items() if r.name in POSITIVE and vid != exclude]
    if not good:
        return []
    lists: dict[str, set[int]] = {}
    for vid, cid in s.exec(select(Candidate.video_id, Candidate.category_id)
                           .join(Category, Category.id == Candidate.category_id)
                           .where(Category.profile_id == cat.profile_id, col(Candidate.video_id).in_(good))).all():
        lists.setdefault(vid, set()).add(cid)
    videos = {v[0]: v for v in s.exec(select(Video.id, Video.title, Video.channel_id, Video.channel_name,
                                             Video.duration_s).where(col(Video.id).in_(list(lists)))).all()}
    oldest = aware(datetime(1970, 1, 1))
    order = sorted((vid for vid in lists if vid in videos),
                   key=lambda vid: (known[vid].value, known[vid].rated_at or known[vid].last_at or oldest), reverse=True)

    def take(vids: Iterable[str], limit: int, where: str) -> list[str]:
        out, per = [], {}
        for vid in vids:
            if len(out) >= limit:
                break
            _, title, channel_id, channel, seconds = videos[vid]
            key = channel_id or channel or vid
            if per.get(key, 0) >= per_channel or not title:
                continue
            per[key] = per.get(key, 0) + 1
            out.append(f"{title[:160]} — {channel or 'unknown creator'} — {_length(seconds)} — {known[vid].name}{where}")
        return out

    return (take((v for v in order if cat.id in lists[v]), n, "")
            + take((v for v in order if cat.id not in lists[v]), elsewhere, " (on another playlist)"))


def _tally(groups: dict, key: str, r: Result, shown: bool) -> None:
    g = groups.setdefault(key, {"picks": 0, "shown": 0, "played": 0, "finished": 0, "liked": 0, "disliked": 0, "abandoned": 0})
    g["picks"] += 1
    g["shown"] += shown or r.played
    g["played"] += r.played
    g["finished"] += r.finished
    g["liked"] += r.name in ("loved", "liked")
    g["disliked"] += r.name == "disliked"
    g["abandoned"] += r.name == "abandoned"


def _describe(g: dict) -> str:
    return (f"{g['picks']} picks, {g['played']} played, {g['finished']} finished, {g['liked']} liked, "
            f"{g['disliked']} disliked, {g['abandoned']} abandoned early")


def _agent_source(source: str) -> bool:
    return not (source or "").startswith(NOT_AGENT)


def _picked(status: str, r: Optional[Result]) -> bool:
    """The agent's picks. A dislike moves an accepted video to rejected; it was still a pick."""
    return status == "accepted" or (status == "rejected" and r is not None and r.name == "disliked")


def source_results(s: Session, cat: Category, n: int = 12, known: Optional[dict[str, Result]] = None) -> list[str]:
    """What the searches and channels behind this playlist's picks led to, for the planner: the ones that
    worked first, then the ones whose picks were shown and ignored. Searches with no evidence are left out."""
    known = results(s, cat.profile_id) if known is None else known
    shown = set(s.exec(select(VideoImpression.video_id).where(VideoImpression.category_id == cat.id)).all())
    rows = s.exec(select(Candidate.video_id, Candidate.status, Candidate.source, Video.channel_id, Video.channel_name)
                  .join(Video, Video.id == Candidate.video_id)
                  .where(Candidate.category_id == cat.id, col(Candidate.status).in_(("accepted", "rejected")),
                         Candidate.created_at >= now() - timedelta(days=SOURCE_DAYS))).all()
    groups: dict[str, dict] = {}
    for vid, status, source, channel_id, channel in rows:
        r = known.get(vid, Result())
        if not _agent_source(source) or not _picked(status, r):
            continue
        if (source or "").startswith("search:"):
            _tally(groups, source, r, vid in shown)
        if channel_id:
            _tally(groups, f"channel {channel or '?'} (id {channel_id})", r, vid in shown)

    def worth(g):
        return g["finished"] + 2 * g["liked"] - 2 * g["disliked"] - 0.5 * g["abandoned"]

    good = sorted((k for k, g in groups.items() if worth(g) > 0), key=lambda k: -worth(groups[k]))
    bad = sorted((k for k, g in groups.items() if worth(g) < 0), key=lambda k: worth(groups[k]))
    ignored = sorted((k for k, g in groups.items() if worth(g) == 0 and not g["played"] and g["shown"] >= 5),
                     key=lambda k: -groups[k]["shown"])
    keep = good[:n - n // 3]
    keep += (bad + ignored)[:n - len(keep)]
    return [f"{k}: {_describe(groups[k])}"
            + (f" ({groups[k]['shown']} of them shown, none played)" if k in ignored else "") for k in keep]


# ------------------------------------------------------------------ impressions

def record_shown(s: Session, profile_id: int, pairs: Iterable[tuple[int, str]], at: Optional[datetime] = None) -> int:
    """Note that these (playlist, video) cards were on screen. Only real entries of the profile's own
    playlists are kept. Repeats within VISIT count once. The caller commits."""
    at = at or now()
    wanted = set(pairs)
    if not wanted:
        return 0
    rows = s.exec(select(Candidate.category_id, Candidate.video_id).join(Category, Category.id == Candidate.category_id)
                  .where(Category.profile_id == profile_id, Category.kind != "manual",
                         col(Candidate.category_id).in_({c for c, _ in wanted}),
                         col(Candidate.video_id).in_({v for _, v in wanted}))).all()
    values = [{"category_id": c, "video_id": v, "profile_id": profile_id, "first_shown": at, "last_shown": at, "times": 1}
              for c, v in rows if (c, v) in wanted]
    if values:
        stmt = sqlite_insert(VideoImpression).values(values)
        s.execute(stmt.on_conflict_do_update(index_elements=["category_id", "video_id"], set_={
            "times": VideoImpression.times + case((VideoImpression.last_shown < at - VISIT, 1), else_=0),
            "last_shown": at}))
    return len(values)


# ------------------------------------------------------------------ the report

def _band(score: Optional[int]) -> str:
    if score is None:
        return "No score"
    return "90-100" if score >= 90 else "80-89" if score >= 80 else "70-79" if score >= 70 else "Below 70"


def report(s: Session, profile_ids: Optional[set[int]] = None, days: int = 90, at: Optional[datetime] = None) -> dict:
    """Picks made in the last `days` days and what came of them, by playlist, source and score.

    Totals count each video once per profile; the breakdowns count it on every playlist that holds it.
    `played_14d` looks only at picks old enough to have had their 14 days."""
    at = at or now()
    since = at - timedelta(days=days)
    profiles = {p.id: p.name for p in s.exec(select(Profile)).all() if profile_ids is None or p.id in profile_ids}
    cats = {c.id: c for c in s.exec(select(Category).where(Category.kind != "manual")).all() if c.profile_id in profiles}
    shown: dict[tuple[int, str], bool] = {}
    first_log = None
    for cid, vid, first in s.exec(select(VideoImpression.category_id, VideoImpression.video_id,
                                         VideoImpression.first_shown)).all():
        if cid in cats:
            shown[(cid, vid)] = True
            first_log = min(filter(None, (first_log, aware(first))))
    known = {pid: results(s, pid, at) for pid in profiles}

    def blank():
        return {"picks": 0, "shown": 0, "played": 0, "finished": 0, "liked": 0, "disliked": 0, "abandoned": 0,
                "mature": 0, "played_14d": 0}

    def add(row, r, was_shown, picked_at):
        row["picks"] += 1
        row["shown"] += was_shown or r.played
        row["played"] += r.played
        row["finished"] += r.finished
        row["liked"] += r.name in ("loved", "liked")
        row["disliked"] += r.name == "disliked"
        row["abandoned"] += r.name == "abandoned"
        if picked_at <= at - MATURE:
            row["mature"] += 1
            row["played_14d"] += bool(r.started_at and r.started_at <= picked_at + MATURE)

    playlists, sources, scores = {}, {}, {}
    unique: dict[tuple[int, str], tuple[Result, bool, datetime]] = {}
    agent_videos: set[tuple[int, str]] = set()
    rows = s.exec(select(Candidate.category_id, Candidate.video_id, Candidate.status, Candidate.source, Candidate.score,
                         func.coalesce(Candidate.judged_at, Candidate.created_at))
                  .where(col(Candidate.status).in_(("accepted", "rejected")))
                  .order_by(Candidate.id)).all() if cats else []
    for cid, vid, status, source, score, picked_at in rows:
        cat = cats.get(cid)
        if cat is None or not _agent_source(source):
            continue
        r = known[cat.profile_id].get(vid, Result())
        if not _picked(status, r):
            continue
        agent_videos.add((cat.profile_id, vid))
        picked_at = aware(datetime.fromisoformat(picked_at) if isinstance(picked_at, str) else picked_at)
        if picked_at is None or picked_at < since:
            continue
        seen = (cid, vid) in shown
        add(playlists.setdefault(cid, blank()), r, seen, picked_at)
        add(sources.setdefault((source or "other").split(":")[0].strip() or "other", blank()), r, seen, picked_at)
        add(scores.setdefault(_band(score), blank()), r, seen, picked_at)
        old = unique.get((cat.profile_id, vid))
        unique[(cat.profile_id, vid)] = ((r, seen, picked_at) if old is None
                                         else (r, seen or old[1], min(picked_at, old[2])))
    totals = blank()
    for r, seen, picked_at in unique.values():
        add(totals, r, seen, picked_at)

    # Plays and likes per week: raising the share by picking less is not an improvement.
    weeks = [{"start": (at - timedelta(days=7 * (i + 1))).date().isoformat(), "played": 0, "liked": 0, "picks": 0}
             for i in range(min(12, max(1, days // 7)))]

    def week(when) -> Optional[dict]:
        i = int((at - when).total_seconds() // (7 * 86400)) if when and when <= at else -1
        return weeks[i] if 0 <= i < len(weeks) else None

    for _, _, picked_at in unique.values():
        if (w := week(picked_at)) is not None:
            w["picks"] += 1
    for pid, vid in agent_videos:
        r = known[pid].get(vid)
        if r is None:
            continue
        if (w := week(r.started_at)) is not None:
            w["played"] += 1
        if r.name in ("loved", "liked") and (w := week(r.rated_at)) is not None:
            w["liked"] += 1
    return {
        "days": days, "shown_since": first_log.isoformat() if first_log else None, "totals": totals,
        "playlists": sorted(({"id": cid, "name": cats[cid].name, "emoji": cats[cid].emoji, "kind": cats[cid].kind,
                              "profile_id": cats[cid].profile_id, "profile_name": profiles[cats[cid].profile_id], **row}
                             for cid, row in playlists.items()), key=lambda x: (-x["played"], -x["picks"], x["id"])),
        "sources": [{"name": k, **v} for k, v in sorted(sources.items(), key=lambda kv: -kv[1]["picks"])],
        "scores": [{"name": k, **scores[k]} for k in ("90-100", "80-89", "70-79", "Below 70", "No score") if k in scores],
        "weeks": weeks,  # newest first
    }
