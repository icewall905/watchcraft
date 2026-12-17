"""The Hub tables (schema v2). Canonical content is stored once; everything
profile-specific (discoveries, state, collections, topics, alerts) is a relation."""
import time
from typing import Optional

from sqlalchemy import JSON, Column, Index, LargeBinary, Text, UniqueConstraint
from sqlmodel import Field, SQLModel


def J(default=None):
    return Field(default_factory=(lambda: [] if default is None else default.copy()), sa_column=Column(JSON))


def T(default=''):
    return Field(default=default, sa_column=Column(Text, default=default))


class Curator(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    name: str
    instructions: str = ''
    # v1 single-source fields: kept for rollback; v2 uses CuratorSource.
    provider: str = 'rss'
    source: str = ''
    interval_hours: int = 6  # 0 = manual only
    enabled: bool = True
    next_run: float = 0
    last_success: float | None = None
    error: str = ''
    # v2
    kind: str = 'watch'  # watch | research
    description: str = ''
    icon: str = '✦'
    color: str = '#ffb547'
    tone: str = 'friendly'  # narration voice for this agent's timeline
    queries: list = J()
    keywords: list = J()
    exclusions: list = J()
    content_types: list = J()
    ai_enabled: bool = False
    min_score: int = 0
    max_per_run: int = 500  # article collectors find a deep feed; the scheduler still backs off when stocked
    collection_id: int | None = None
    topic_id: int | None = None
    alert_enabled: bool = False
    alert_keywords: list = J()
    alert_min_severity: str = 'high'
    subject: str = ''
    subject_type: str = ''
    aliases: list = J()
    # Curator feedback from findings ("more like this" / "less relevant"): learned title terms.
    tuned_up: list = J()
    tuned_down: list = J()
    report: str = ''
    report_at: float | None = None
    report_refs: list = J()  # item ids; report citation [n] = report_refs[n-1]
    last_run: float | None = None
    last_status: str = ''
    created_at: float = Field(default_factory=time.time)


class Source(SQLModel, table=True):
    __table_args__ = (UniqueConstraint('profile_id', 'provider', 'url'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    provider: str
    name: str = ''
    url: str = ''
    enabled: bool = True
    last_success: float | None = None
    last_error: str = ''
    last_checked: float | None = None
    item_count: int = 0
    created_at: float = Field(default_factory=time.time)
    config: dict = J({})  # declarative watcher rules (see hub/watchers.py); {} = provider defaults
    last_repair: float | None = None  # last automatic repair attempt
    rules_changed_at: float | None = None  # page changes across a rule change are not alerted


class WatcherRevision(SQLModel, table=True):
    """Every tested watcher-rule change, so a source can be inspected and rolled back."""
    id: Optional[int] = Field(default=None, primary_key=True)
    source_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    created_at: float = Field(default_factory=time.time)
    config: dict = J({})
    reason: str = ''  # edit | repair | auto-repair | rollback
    item_count: int = 0
    sample: list = J()


class SitemapEntry(SQLModel, table=True):
    """URLs a sitemap source has listed, to tell new and updated pages from known ones."""
    __table_args__ = (UniqueConstraint('source_id', 'url'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    source_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    url: str
    lastmod: float | None = None
    first_seen: float = Field(default_factory=time.time)
    last_seen: float = Field(default_factory=time.time)
    changed_at: float = Field(default_factory=time.time, index=True)
    change: str = 'new'  # baseline | new | updated


class PageRevision(SQLModel, table=True):
    """Profile-scoped observations of a monitored page, oldest first."""
    id: Optional[int] = Field(default=None, primary_key=True)
    source_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    observed_at: float = Field(default_factory=time.time)
    digest: str
    title: str = ''
    body: str = T()


class SourceCheck(SQLModel, table=True):
    """A bounded history of actual source checks, scoped to the owning profile."""
    id: Optional[int] = Field(default=None, primary_key=True)
    source_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    checked_at: float = Field(default_factory=time.time)
    trigger: str = ''
    status: str = ''
    item_count: int = 0
    error: str = ''


class SourcePoll(SQLModel, table=True):
    """Shared raw public-feed responses; never contains curator/profile interpretation."""
    key: str = Field(primary_key=True)
    fetched_at: float = 0
    items: list = J()
    error: str = ''
    lease_until: float = 0
    lease_token: str = ''


class ScoutPlan(SQLModel, table=True):
    __table_args__ = (UniqueConstraint('profile_id', 'query'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    query: str
    interval_hours: int = 24
    enabled: bool = True
    next_run: float = 0
    created_at: float = Field(default_factory=time.time)


class ScoutRun(SQLModel, table=True):
    """Profile-owned, bounded research results; suggestions require explicit approval."""
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    query: str = ''
    status: str = 'running'
    created_at: float = Field(default_factory=time.time)
    finished_at: float | None = None
    suggestions: list = J()
    sitemaps: list = J()
    error: str = ''


class CuratorSource(SQLModel, table=True):
    curator_id: int = Field(primary_key=True)
    source_id: int = Field(primary_key=True, index=True)
    sitemap_cursor: float | None = None  # start of the run that last read this sitemap (see engine.track_sitemap)


class ContentItem(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    url: str = Field(unique=True)
    type: str = Field(default='web', index=True)
    title: str
    summary: str = T()  # from the source, never AI
    body: str = T()  # extracted plain text (bounded) for full-text search
    author: str = ''
    publisher: str = ''
    image: str = ''
    published_at: float | None = Field(default=None, index=True)
    first_seen: float = Field(default_factory=time.time, index=True)
    provider: str = ''
    external_id: str = Field(default='', index=True)
    meta: dict = J({})  # type-specific source metadata
    enrichment: dict = J({})  # AI output, kept apart from source facts


class CaptureJob(SQLModel, table=True):
    profile_id: int = Field(primary_key=True)
    item_id: int = Field(primary_key=True)
    status: str = Field(default='queued', index=True)
    attempts: int = 0
    next_run: float = Field(default=0, index=True)
    lease: float = 0
    error: str = ''
    summary_status: str = 'pending'
    updated_at: float = Field(default_factory=time.time)


class CapturedAsset(SQLModel, table=True):
    item_id: int = Field(primary_key=True)
    kind: str = Field(primary_key=True)  # image | document | video
    mime: str
    data: bytes = Field(sa_column=Column(LargeBinary, nullable=False))
    size: int = 0
    source_url: str = ''
    # Relative to ASSETS_DIR. Empty = legacy row whose bytes are still in `data` (moved by bt.hub.assets.migrate).
    path: str = ''


class CapturedPage(SQLModel, table=True):
    item_id: int = Field(primary_key=True)
    links: list = J()
    captured_at: float = Field(default_factory=time.time)
    truncated: bool = False


class CuratorRun(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    curator_id: int = Field(index=True)
    profile_id: int
    started_at: float = Field(default_factory=time.time)
    finished_at: float | None = None
    status: str = 'running'  # running | ok | partial | failed
    trigger: str = 'schedule'
    new_items: int = 0
    seen_items: int = 0
    errors: list = J()


class CuratorDiscovery(SQLModel, table=True):
    __table_args__ = (UniqueConstraint('curator_id', 'item_id'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    curator_id: int = Field(index=True)
    item_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    source_id: int | None = None
    query: str = ''
    found_at: float = Field(default_factory=time.time, index=True)
    score: float | None = None
    reason: str = ''


class ItemState(SQLModel, table=True):
    profile_id: int = Field(primary_key=True)
    item_id: int = Field(primary_key=True, index=True)
    saved: bool = False
    saved_at: float | None = None
    favorite: bool = False
    read_later: bool = False
    archived: bool = False
    dismissed: bool = False
    read_at: float | None = None
    notes: str = T()
    tags: list = J()
    rating: int = 0  # -1 dislike, 1 like


class Collection(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    name: str
    description: str = ''
    icon: str = '📁'
    color: str = '#ffb547'
    view: str = 'grid'
    pinned: bool = False
    created_at: float = Field(default_factory=time.time)


class CollectionItem(SQLModel, table=True):
    collection_id: int = Field(primary_key=True)
    item_id: int = Field(primary_key=True, index=True)
    added_at: float = Field(default_factory=time.time)


class Topic(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    name: str
    description: str = T()
    keywords: list = J()
    notes: str = T()
    kind: str = 'knowledge'  # knowledge | news
    muted: bool = False
    pinned: bool = False
    created_at: float = Field(default_factory=time.time)


class TopicItem(SQLModel, table=True):
    topic_id: int = Field(primary_key=True)
    item_id: int = Field(primary_key=True, index=True)
    added_at: float = Field(default_factory=time.time)


class ScoutReportConfig(SQLModel, table=True):
    profile_id: int = Field(primary_key=True)
    frequency: str = 'manual'
    next_run: float | None = None
    show_home: bool = False


class ScoutReportIssue(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    curator_id: int | None = None
    period: str = 'daily'
    created_at: float = Field(default_factory=time.time, index=True)
    item_ids: list = J()
    sections: dict = J({})


class Briefing(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    name: str
    curator_ids: list = J()
    topic_ids: list = J()
    frequency: str = 'manual'  # manual | daily | weekly
    length: str = 'concise'
    last_generated: float | None = None
    next_run: float | None = None
    created_at: float = Field(default_factory=time.time)


class BriefingIssue(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    briefing_id: int = Field(index=True)
    created_at: float = Field(default_factory=time.time)
    content: str = T()
    item_ids: list = J()
    ai: bool = False


class Alert(SQLModel, table=True):
    __table_args__ = (UniqueConstraint('profile_id', 'item_id'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    item_id: int
    curator_id: int | None = None
    severity: str = 'info'
    title: str = ''
    reason: str = ''
    state: str = Field(default='new', index=True)  # new | read | resolved
    snooze_until: float | None = None
    created_at: float = Field(default_factory=time.time)


class SavedSearch(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    name: str
    query: str = ''
    filters: dict = J({})
    pinned: bool = False
    created_at: float = Field(default_factory=time.time)


class MemeExample(SQLModel, table=True):
    """A collected meme example: hash identity + template link on top of the canonical ContentItem."""
    item_id: int = Field(primary_key=True)
    media_sha: str = T('')          # sha256 of the exact captured media bytes
    phash: str = T('')              # 64-bit dHash hex for visual examples ('' for text-only)
    text_sha: str = T('')           # normalized caption hash for text memes
    community: str = T('')          # community/hashtag/account the example came from
    language: str = T('')
    has_media: bool = False
    dup_of: int | None = None       # item id of the exact-media/caption original this repeats
    format_id: int | None = Field(default=None, index=True)
    analyzed_at: float = Field(default_factory=time.time)


class MemeFormat(SQLModel, table=True):
    """A recurring joke/visual template: created once two examples are perceptually or textually alike."""
    id: Optional[int] = Field(default=None, primary_key=True)
    name: str = ''
    kind: str = 'visual'            # visual | text
    phash: str = T('')              # exemplar dHash hex (visual formats)
    exemplar_item_id: int | None = None
    example_count: int = 1
    community_count: int = 1
    first_seen: float = Field(default_factory=time.time)
    last_seen: float = Field(default_factory=time.time)
    created_at: float = Field(default_factory=time.time)
    updated_at: float = Field(default_factory=time.time)


class MemeTrend(SQLModel, table=True):
    """Observed activity around a format or community. Every metric is counted, never estimated."""
    __table_args__ = (UniqueConstraint('target_kind', 'target_key'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    target_kind: str = 'format'     # format | community
    target_key: str = ''            # format id as string, or community label
    state: str = 'newly_observed'   # newly_observed | emerging | trending | established | fading
    prev_state: str = T('')
    first_observed: float | None = None
    last_observed: float | None = None
    observations: list = J()        # [{'day': 'YYYY-MM-DD', 'count': n}, …] newest last, 30 days
    metrics: dict = J({})           # counted metrics + sample flag
    evidence: list = J()            # human-readable factual sentences backing the label
    updated_at: float = Field(default_factory=time.time)


class MemeTrendState(SQLModel, table=True):
    """Per-profile follow/hide on a trend."""
    profile_id: int = Field(primary_key=True)
    trend_id: int = Field(primary_key=True)
    followed: bool = False
    hidden: bool = False


class ItemVector(SQLModel, table=True):
    """Embedding for one item under one model. Switching models re-embeds instead of mixing spaces."""
    item_id: int = Field(primary_key=True)
    model: str = Field(primary_key=True)
    dim: int = 0
    # Packed float32, not JSON text: 3 KB per 768-dim vector instead of 17 KB, and unpacking
    # costs microseconds where json.loads cost 0.22 ms. `dim` is the length check.
    vector: bytes = Field(default=b'', sa_column=Column(LargeBinary, default=b''))
    created_at: float = Field(default_factory=time.time)


# ---------- Master curator: per-profile verdicts, stories, daily editions and learned taste

class ItemVerdict(SQLModel, table=True):
    """The master curator's final word on one item for one profile. Scouts find; this decides what is shown."""
    __table_args__ = (Index('ix_itemverdict_feed', 'profile_id', 'tier', 'final'),)
    profile_id: int = Field(primary_key=True)
    item_id: int = Field(primary_key=True, index=True)
    quality: float = 0       # 0–100: is it any good, regardless of taste
    relevance: float = 0     # 0–100: does it match this profile
    final: float = 0
    tier: str = 'keep'  # feature | keep | set_aside | reject
    reasons: list = J()      # short tags, e.g. ["stale", "duplicate", "liked source"]
    judged_by: str = 'rules'  # rules | llm
    pass_version: int = 0
    overruled: str = ''      # '' | promoted | demoted: the user's call, which later passes keep
    overruled_at: float | None = None  # user's action time; judge passes update judged_at independently
    forced: bool = False     # tier fixed by a rule or the user, not by score: a model has nothing to add
    judged_at: float = Field(default_factory=time.time)


class Story(SQLModel, table=True):
    """Items about the same thing (a news event, a meme format, a topic thread), folded into one entry.
    Shared across profiles like ContentItem; what each profile sees comes from its verdicts."""
    id: Optional[int] = Field(default=None, primary_key=True)
    kind: str = Field(default='news', index=True)  # news | meme_format | topic
    title: str = ''
    summary: str = T()
    lead_item_id: int | None = None
    first_seen: float = Field(default_factory=time.time)
    last_seen: float = Field(default_factory=time.time, index=True)
    heat: float = 0


class StoryItem(SQLModel, table=True):
    """An item belongs to at most one story."""
    item_id: int = Field(primary_key=True)
    story_id: int = Field(index=True)
    added_at: float = Field(default_factory=time.time)


class Edition(SQLModel, table=True):
    """One profile's calm daily overview: ordered sections of featured items and stories."""
    __table_args__ = (UniqueConstraint('profile_id', 'day'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    day: str = Field(index=True)  # YYYY-MM-DD in the profile's household timezone
    intro: str = T()
    intro_refs: list = J()   # intro citation [n] = intro_refs[n-1]
    sections: list = J()     # [{"key": "stories", "title": ..., "story_ids": [...], "item_ids": [...]}]
    shown_item_ids: list = J()  # what the reader has already seen today; later passes never reshuffle these
    source_run_ids: list = J()
    built_at: float = Field(default_factory=time.time)
    updated_at: float = Field(default_factory=time.time)


class HubLesson(SQLModel, table=True):
    """A plain-language taste rule learned from what a profile keeps, dismisses or overrules."""
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    text: str = T()
    reason: str = T()        # the learner's one-sentence why, shown beside the lesson
    scope: str = ''          # '' = all hub items, or a type such as meme / news / article
    polarity: int = 1        # 1 more like this, -1 less like this
    weight: float = 1.0
    evidence: int = 0
    active: bool = True
    user_edited: bool = False  # the user wrote or changed it; consolidation must not rewrite it
    source_item_ids: list = J()
    last_evidence_at: float = Field(default_factory=time.time)  # decay runs from here, not from edits
    created_at: float = Field(default_factory=time.time)
    updated_at: float = Field(default_factory=time.time)


class HubPreferenceCore(SQLModel, table=True):
    """The consolidated taste summary the curator reads, rebuilt nightly from active lessons."""
    profile_id: int = Field(primary_key=True)
    text: str = T()
    sources: dict = J({})
    built_at: float = Field(default_factory=time.time)


class MasterQueue(SQLModel, table=True):
    """A profile whose hub items changed and await a curator pass. Runs debounce into one pass."""
    profile_id: int = Field(primary_key=True)
    first_at: float = Field(default_factory=time.time)  # first unjudged change; bounds the debounce
    due_at: float = Field(default_factory=time.time, index=True)
    lease_until: float = 0
    gen: int = 0       # bumped by every change; a pass only clears the row if nothing changed since its claim
    attempts: int = 0  # passes that skipped model judging (GPU busy) or failed; bounded retries


class ArticleShare(SQLModel, table=True):
    """Explicit public access to one archive; revoking deletes the opaque capability."""
    profile_id: int = Field(primary_key=True)
    item_id: int = Field(primary_key=True)
    token: str = Field(unique=True, index=True)
    created_at: float = Field(default_factory=time.time)


class ArticleText(SQLModel, table=True):
    """Retain the original extracted source beside a conservative worker-cleaned reading copy."""
    item_id: int = Field(primary_key=True)
    raw_body: str = T()
    status: str = 'queued'
    version: int = 0
    removed: int = 0
    reviewed_at: float = 0
    backfill: bool = False


class NewsImpression(SQLModel, table=True):
    """When a profile's News feed last showed an article; drives a fresh For you mix per visit."""
    profile_id: int = Field(primary_key=True)
    item_id: int = Field(primary_key=True)
    first_shown: float = Field(default_factory=time.time)
    last_shown: float = Field(default_factory=time.time, index=True)
    prev_shown: float = 0  # last_shown before the current visit touched it, keeping that visit's order stable
    visits: int = 1  # distinct visits that showed it, so repeat exposure sinks gradually


class MoodBoard(SQLModel, table=True):
    """An isolated visual curator; never enters the news or meme pipeline."""
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    name: str
    interests: str
    instructions: str = ''
    enabled: bool = True
    interval_hours: int = 12
    next_run: float = 0
    last_run: float | None = None
    last_status: str = ''
    error: str = ''
    lease: str = ''
    build_started: float = 0
    revision: int = 0
    source_offset: int = 0
    target_images: int = 100
    avoid: str = ''           # Hard rejects for the vision judge ("text graphics, gaming chairs")
    seed_searches: str = ''   # Owner's own search phrases, used before AI-planned ones
    media: str = 'any'        # any | photos | gifs
    min_width: int = 0        # Skip captured images narrower than this (px)
    strictness: str = 'strict'  # strict | balanced
    child_friendly: bool = False  # safe sources + child-safety vision rule; always on for child profiles
    ai_images: str = 'reject'  # ignore | mark | reject — how the curator treats AI-generated images
    created_at: float = Field(default_factory=time.time)


class MoodPin(SQLModel, table=True):
    __table_args__ = (UniqueConstraint('board_id', 'source_url'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    board_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    title: str
    source_url: str
    image_url: str
    media_type: str = 'image'
    width: int = 0
    height: int = 0
    attribution: str = ''
    license: str = ''
    saved: bool = False
    hidden: bool = False
    ai_flag: str = ''  # why the curator thinks it is AI-generated ('' = not flagged)
    # Kid check on boards a child shares: '' unchecked | ok | hidden (failed or hidden by a grown-up) | override
    kid_state: str = ''
    kid_reason: str = ''
    created_at: float = Field(default_factory=time.time)


class MoodBoardMember(SQLModel, table=True):
    """Extra profiles that work on a board together with its owner (MoodBoard.profile_id)."""
    board_id: int = Field(primary_key=True)
    profile_id: int = Field(primary_key=True, index=True)
    added_by: int = 0
    created_at: float = Field(default_factory=time.time)


class MoodAsset(SQLModel, table=True):
    pin_id: int = Field(primary_key=True)
    mime: str
    data: bytes = Field(sa_column=Column(LargeBinary, nullable=False))


class MoodThumb(SQLModel, table=True):
    """Small WebP preview for the board grid. Empty `data` means "serve the original" (animated or undecodable)."""
    pin_id: int = Field(primary_key=True)
    mime: str = ''
    width: int = 0
    height: int = 0
    data: bytes = Field(sa_column=Column(LargeBinary, nullable=False))


class ExtensionKey(SQLModel, table=True):
    """Browser-extension connection key for one profile. Only a SHA-256 of the key is stored.

    Scope: list that profile's Mood Boards and add images to them. Nothing else."""
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    name: str = ''
    key_hash: str = Field(index=True, unique=True)
    hint: str = ''  # last 4 characters, to tell keys apart
    created_at: float = Field(default_factory=time.time)
    last_used: float = 0


class MoodPinNote(SQLModel, table=True):
    """Why the curator kept a pin: the vision model's own description and reason, shown in the viewer."""
    pin_id: int = Field(primary_key=True)
    seen: str = ''
    why: str = ''
    tags: list = J()  # up to 10 short words for what the judge thought of it ("Warm", "Cozy"), shown to the owner
    disputed: list = J()  # tags the owner said are wrong; taught back to the judge
    created_at: float = Field(default_factory=time.time)


class MoodVerdict(SQLModel, table=True):
    """Every vision verdict on a board candidate, kept or not: the curator's audit trail and lesson material.

    Rows without a pin are pruned after VERDICT_DAYS; a kept pin's row stays as that pin's full description."""
    id: Optional[int] = Field(default=None, primary_key=True)
    board_id: int = Field(index=True)
    pin_id: int | None = Field(default=None, index=True)
    source_url: str = ''
    host: str = ''
    dhash: int = 0  # 64-bit perceptual hash, stored signed; 0 = unknown
    description: dict = Field(default_factory=dict, sa_column=Column(JSON))
    fits: bool = False
    confidence: int = 0
    violations: list = J()
    why: str = ''
    rating: dict = J({})  # preference rating: subject_fit, appeal, quality, more/less matches, hard_violations
    created_at: float = Field(default_factory=time.time, index=True)


class MoodHash(SQLModel, table=True):
    """Perceptual hash of a stored pin, so near-identical pictures (same shoot, re-crops) are not found again."""
    pin_id: int = Field(primary_key=True)
    board_id: int = Field(index=True)
    dhash: int = 0


class MoodFeedback(SQLModel, table=True):
    """Owner's review of one pin, taught to that board's curator. 'bad' pins are hidden from the board."""
    pin_id: int = Field(primary_key=True)
    board_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    verdict: str  # 'good' | 'bad'
    note: str = ''
    title: str = ''  # Snapshot: the lesson survives if the pin later moves or is deleted.
    created_at: float = Field(default_factory=time.time)


class MoodPinVector(SQLModel, table=True):
    """Image+caption embedding of one pin under one embeddings model (packed float32).

    dim == 0 marks a pin whose image could not be embedded, so the sweep does not retry it forever."""
    pin_id: int = Field(primary_key=True)
    model: str = Field(primary_key=True)
    dim: int = 0
    vector: bytes = Field(default=b'', sa_column=Column(LargeBinary, default=b''))
    created_at: float = Field(default_factory=time.time)


class MoodImport(SQLModel, table=True):
    """Durable, profile-owned snapshot imports; no Pinterest credentials retained."""
    id: Optional[int] = Field(default=None, primary_key=True)
    board_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    url: str
    status: str = 'queued'
    imported: int = 0
    skipped: int = 0
    total: int = 0
    processed: list = J([])
    candidates: list = J([])
    fetched: bool = False
    error: str = ''
    lease: str = ''
    lease_until: float = 0
    created_at: float = Field(default_factory=time.time)
    # Whole-board paging, a slice per scheduler tick; see moodboard_imports.
    full: bool = False          # False: legacy 25-pin RSS snapshot (resumed once by resume_partial)
    board_ref: str = ''         # Pinterest board id
    cursor: str = ''            # bookmark of the next feed page
    exhausted: bool = False     # no further pages
    existing: int = 0           # pins already on the board
    failures: int = 0           # consecutive failed attempts, for backoff
    next_at: float = 0          # do not touch Pinterest for this job before this time
    note: str = ''              # why it is waiting


class MoodBoardBrief(SQLModel, table=True):
    """One board's curator brief: everything learned about the board, compiled into one editable prompt."""
    board_id: int = Field(primary_key=True)
    text: str = T()
    source_hash: str = ''          # what it was compiled from; a different hash means newer learnings exist
    compiled_at: float = 0
    edited_at: float = 0           # owner edited the text by hand after the last compile
    dropped: list = J()            # [{sid, text, why}] learned statements the compiler judged off-topic for this board
    absorbed: int = 0              # learned statements the last compile folded in (they then left the learned list)
    error: str = ''


class MoodBoardChat(SQLModel, table=True):
    """The correction chat on a board's "What it learned" page."""
    id: Optional[int] = Field(default=None, primary_key=True)
    board_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    role: str = 'user'             # user | curator
    text: str = T()
    proposal: dict = J({})         # {ops: [{op: add|edit|remove|scope, sid, text, polarity, before}]}
    proposal_status: str = 'none'  # none | pending | accepted | rejected | stale
    created_at: float = Field(default_factory=time.time)


class MoodReference(SQLModel, table=True):
    """One locally stored inspiration image per board, scoped through its owner."""
    board_id: int = Field(primary_key=True)
    name: str = ''
    mime: str
    data: bytes = Field(sa_column=Column(LargeBinary, nullable=False))


class MoodShareLink(SQLModel, table=True):
    """Public, revocable link to one Mood Board image or a whole board. Only a SHA-256 of the token is stored;
    deleting the row revokes it at once (every public request looks it up again)."""
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    kind: str  # 'pin' | 'board' (copies) | 'member' (joined a shared board) | 'added' (images added by a member)
    board_id: int = Field(index=True)
    pin_id: Optional[int] = None
    token_hash: str = Field(index=True, unique=True)
    hint: str = ''  # last 4 characters, to tell links apart
    include_source: bool = False  # owner chose to show the original image/page links
    expires_at: Optional[float] = None
    created_at: float = Field(default_factory=time.time)
    views: int = 0
    last_viewed: float = 0


class MoodShareNotice(SQLModel, table=True):
    """Tells a recipient profile that another household profile copied images onto one of their boards."""
    id: Optional[int] = Field(default=None, primary_key=True)
    recipient_id: int = Field(index=True)
    sender_id: int
    kind: str  # 'pin' | 'board' (copies) | 'member' (joined a shared board) | 'added' (images added by a member)
    board_id: int
    count: int = 1
    seen: bool = False
    created_at: float = Field(default_factory=time.time)


class KidSafeVerdict(SQLModel, table=True):
    """Kid-safety check of one Hub item under one set of safety rails. Child profiles only ever see
    items with a current, safe verdict for their own rails: no verdict (model off, error, not judged
    yet) means hidden. `rules` is kidsafe.rails_key of the child's rails; '' = the default rules only,
    so children with the same rails share verdicts."""
    item_id: int = Field(primary_key=True)
    rules: str = Field(default='', primary_key=True)
    safe: bool = False
    image_checked: bool = False  # the item's picture was seen by the vision model and passed
    reason: str = ''
    version: int = 0
    judged_at: float = Field(default_factory=time.time)


class MoodSite(SQLModel, table=True):
    """Shared, household-wide image-source "skill": a declarative recipe the board engine runs (never code).

    Written by the board source curator; any board may link to it through MoodBoardSource."""
    id: Optional[int] = Field(default=None, primary_key=True)
    host: str = Field(index=True)
    name: str = ''
    kind: str  # feed | gallery | search_template | subreddit — see board_recipes.KINDS
    recipe: dict = J({})
    recipe_key: str = Field(default='', index=True)  # host+kind+recipe hash, for de-duplication
    status: str = 'ok'  # ok | broken | disabled
    notes: str = ''  # why it was chosen / quirks, for the next curator
    failures: int = 0  # consecutive failed fetches
    last_ok: float = 0
    created_by_board: int = 0
    created_at: float = Field(default_factory=time.time)


class MoodBoardSource(SQLModel, table=True):
    """A board's use of one shared site recipe, with its own parameters and track record."""
    __table_args__ = (UniqueConstraint('board_id', 'site_id'),)
    id: Optional[int] = Field(default=None, primary_key=True)
    board_id: int = Field(index=True)
    site_id: int = Field(index=True)
    params: dict = J({})  # {'query': ...} for search templates
    enabled: bool = True
    added_by: str = 'curator'  # curator | user
    fit: int = 0  # images the curator's vision trial accepted (of `tried`)
    tried: int = 0
    hits: int = 0  # candidates delivered to board runs
    kept: int = 0  # of those, pinned
    last_run: float = 0
    created_at: float = Field(default_factory=time.time)


class MoodSourceHunt(SQLModel, table=True):
    """One run of the board source curator ("Find sources"); durable job row with a lease."""
    id: Optional[int] = Field(default=None, primary_key=True)
    board_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    status: str = 'queued'  # queued | running | complete | failed
    lease: str = ''
    lease_until: float = 0
    found: int = 0
    error: str = ''
    log: list = J([])  # [{at, step, message}], newest last, bounded
    created_at: float = Field(default_factory=time.time)
    started_at: float = 0
    finished_at: float = 0
