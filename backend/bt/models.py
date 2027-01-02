"""SQLModel tables. Shared by api and worker processes (same SQLite file)."""
from datetime import datetime, timezone
from typing import Optional

from sqlalchemy import JSON, Column, Text, UniqueConstraint
from sqlmodel import Field, SQLModel


def now() -> datetime:
    return datetime.now(timezone.utc)


def J(default=None):
    """JSON column field."""
    return Field(default_factory=(lambda: [] if default is None else default.copy()), sa_column=Column(JSON))


class Setting(SQLModel, table=True):
    key: str = Field(primary_key=True)
    value: dict = Field(default_factory=dict, sa_column=Column(JSON))


class Profile(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    name: str
    emoji: str = "🙂"
    color: str = "#7c5cff"
    role: str = "adult"  # adult, child (admin = legacy open mode); changed only by the account owner
    prefs: dict = J({})  # per-profile overrides (e.g. sponsorblock, player)
    # Child profiles: the grown-ups' own safety instructions for this child's AI checks (hub/kidsafe.py).
    # Not part of prefs, so a child's own profile edits can never change it.
    safety_rails: str = Field(default="", sa_column_kwargs={"server_default": ""})
    # Child profiles: parental-control switches set by grown-ups ({feature: bool}; bt/parental.py).
    parental: dict = Field(default_factory=dict, sa_column=Column(JSON, nullable=False, server_default="{}"))
    created_at: datetime = Field(default_factory=now)
    # Owning account (docs/ACCOUNTS.md). NULL = from before accounts, waiting for an admin to assign it.
    account_id: Optional[int] = Field(default=None, foreign_key="account.id", index=True)


class Account(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    username: str = Field(index=True, unique=True)  # lowercase
    password_hash: str = ""  # empty until the invite is redeemed
    role: str = "user"  # admin | user
    disabled: bool = False
    settings: dict = J({})  # per-account settings keys (accounts.ACCOUNT_KEYS)
    created_at: datetime = Field(default_factory=now)


class AccountSession(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    public_id: str = Field(index=True, unique=True)
    token_hash: str = Field(index=True, unique=True)
    account_id: int = Field(foreign_key="account.id", index=True)
    device_label: str = ""
    user_agent: str = ""
    created_at: datetime = Field(default_factory=now)
    last_seen_at: datetime = Field(default_factory=now)
    revoked_at: Optional[datetime] = None


class AccountInvite(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    token_hash: str = Field(index=True, unique=True)
    account_id: int = Field(foreign_key="account.id", index=True)
    purpose: str = "register"  # register | reset
    created_by: Optional[int] = None
    created_at: datetime = Field(default_factory=now)
    expires_at: datetime
    used_at: Optional[datetime] = None


class DeviceCode(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    code: str = Field(index=True, unique=True)
    poll_hash: str = Field(index=True, unique=True)
    device_label: str = ""
    user_agent: str = ""
    expires_at: datetime
    account_id: Optional[int] = None  # set on approval
    claimed: bool = False


class Category(SQLModel, table=True):
    kind: str = "playlist"  # playlist | shorts (independently configured local feed) | manual (hand-picked, never curated)
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(foreign_key="profile.id", index=True)
    name: str
    emoji: str = "✨"
    color: str = "#7c5cff"
    brief: str = Field(default="", sa_column=Column(Text))  # free-text description for the AI
    seed_queries: list = J()
    seed_channels: list = J()  # channel ids/handles/urls
    include_keywords: list = J()
    exclude_keywords: list = J()
    min_duration_s: int = 60
    max_duration_s: int = 3600
    language: str = ""
    max_age_days: int = 0  # 0 = any
    target_queue: int = 20  # stop searching when this many unwatched accepted
    threshold: int = 65  # accept score
    priority: int = 1  # 1..5
    kid_safe: bool = False
    enabled: bool = True
    position: int = 0
    created_at: datetime = Field(default_factory=now)
    last_worked_at: Optional[datetime] = None


class Channel(SQLModel, table=True):
    id: str = Field(primary_key=True)  # UC...
    name: str = ""
    handle: str = ""
    avatar: str = ""
    updated_at: datetime = Field(default_factory=now)


class ProfileChannel(SQLModel, table=True):
    __table_args__ = (UniqueConstraint("profile_id", "channel_id"),)
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(foreign_key="profile.id", index=True)
    channel_id: str = Field(index=True)
    subscribed: bool = False
    blocked: bool = False
    trust: float = 0.0  # -1..1, adjusted by feedback
    last_feed_check: Optional[datetime] = None


class Video(SQLModel, table=True):
    id: str = Field(primary_key=True)  # 11-char YT id
    title: str = ""
    channel_id: str = Field(default="", index=True)
    channel_name: str = ""
    duration_s: int = 0
    published_at: Optional[datetime] = None
    thumbnail: str = ""
    view_count: int = 0
    like_count: int = 0
    description: str = Field(default="", sa_column=Column(Text))
    tags: list = J()
    chapters: list = J()  # [{start_time,end_time,title}]
    transcript: str = Field(default="", sa_column=Column(Text))
    comments: list = J()  # [{author,text,likes}]
    is_short: bool = False
    shorts_verified: bool = False  # Public Shorts tab or canonical Shorts URL, not a duration guess.
    is_live: bool = False
    fetched_at: Optional[datetime] = None  # basic metadata
    enriched_at: Optional[datetime] = None  # transcript+comments


class Candidate(SQLModel, table=True):
    __table_args__ = (UniqueConstraint("category_id", "video_id"),)
    id: Optional[int] = Field(default=None, primary_key=True)
    category_id: int = Field(foreign_key="category.id", index=True)
    video_id: str = Field(index=True)  # no FK: rows may be flushed before their Video
    # found -> enriched -> accepted | rejected ; error
    status: str = Field(default="found", index=True)
    source: str = ""  # "search: <q>" | "rss" | "related:<id>" | "manual"
    score: Optional[int] = None
    summary: str = Field(default="", sa_column=Column(Text))
    reasons: list = J()
    red_flags: list = J()
    tags: list = J()
    error: str = ""
    dismissed: bool = False
    created_at: datetime = Field(default_factory=now)
    judged_at: Optional[datetime] = None


class Feedback(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(foreign_key="profile.id", index=True)
    video_id: str = Field(default="", index=True)  # retained for video compatibility; empty for hub articles
    content_type: str = Field(default="video")  # video | article
    item_id: Optional[int] = Field(default=None)  # ContentItem id when content_type=article
    category_id: Optional[int] = None
    rating: int = 0  # -1 dislike, 0 neutral/note, 1 like, 2 love
    chips: list = J()
    text: str = Field(default="", sa_column=Column(Text))
    processed: bool = False  # distilled into lessons by worker
    created_at: datetime = Field(default_factory=now)


class Lesson(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(foreign_key="profile.id", index=True)
    content_type: str = Field(default="video")  # video | article
    category_id: Optional[int] = None  # None = applies to all of profile's categories
    channel_id: Optional[str] = None
    text: str = Field(sa_column=Column(Text))
    weight: float = 1.0
    active: bool = True
    source_feedback_ids: list = J()
    created_at: datetime = Field(default_factory=now)
    updated_at: datetime = Field(default_factory=now)


class LessonEvidenceState(SQLModel, table=True):
    """Verified evidence for an inferred rule; separate table needs no legacy ALTER."""
    lesson_id: int = Field(primary_key=True)
    profile_id: int = Field(index=True)
    signature: str
    protected: bool = False
    assessments: dict = J({})
    updated_at: datetime = Field(default_factory=now)


class LessonRevision(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    lesson_id: int = Field(index=True)
    profile_id: int = Field(index=True)
    before: str = Field(sa_column=Column(Text))
    after: str = Field(sa_column=Column(Text))
    reason: str = Field(sa_column=Column(Text))
    evidence: dict = J({})
    created_at: datetime = Field(default_factory=now)


class MemoryCore(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(index=True)
    content_type: str = Field(default="video")  # video | article
    text: str = Field(sa_column=Column(Text))
    sources: dict = J({})
    budget_tokens: int = 15000
    created_at: datetime = Field(default_factory=now)


class LlmRequest(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    created_at: datetime = Field(default_factory=now, index=True)
    task: str = ""
    model: str = ""
    input_tokens: int = 0
    cached_tokens: int = 0
    estimated: bool = True
    input_chars: int = 0
    core_chars: int = 0
    correction_chars: int = 0
    ok: bool = False


class WatchHistory(SQLModel, table=True):
    __table_args__ = (UniqueConstraint("profile_id", "video_id"),)
    id: Optional[int] = Field(default=None, primary_key=True)
    profile_id: int = Field(foreign_key="profile.id", index=True)
    video_id: str = Field(index=True)
    category_id: Optional[int] = None
    position_s: float = 0
    duration_s: float = 0
    finished: bool = False
    started_at: Optional[datetime] = None  # first play; updated_at moves with every later one
    updated_at: datetime = Field(default_factory=now, index=True)


class VideoImpression(SQLModel, table=True):
    """A playlist card that was really on screen, so "not played" can be told from "never shown"."""
    category_id: int = Field(primary_key=True)
    video_id: str = Field(primary_key=True)
    profile_id: int = Field(index=True)
    first_shown: datetime = Field(default_factory=now)
    last_shown: datetime = Field(default_factory=now)
    times: int = 1  # separate visits


class AgentEvent(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    ts: datetime = Field(default_factory=now, index=True)
    level: str = "info"  # debug|info|warn|error|success
    kind: str = ""  # plan|search|rss|metadata|transcript|comments|judge|accept|reject|learn|sleep|backoff|error
    message: str = ""
    profile_id: Optional[int] = None
    category_id: Optional[int] = None
    video_id: Optional[str] = None
    payload: dict = J({})


class YtRequest(SQLModel, table=True):
    """Every outbound YouTube request (worker + api) for budgeting/visibility."""
    id: Optional[int] = Field(default=None, primary_key=True)
    ts: datetime = Field(default_factory=now, index=True)
    origin: str = "worker"  # worker | user
    kind: str = ""
    ok: bool = True
    detail: str = ""


class Download(SQLModel, table=True):
    """Locally cached copy of a video (merged H.264/AAC mp4 under MEDIA_DIR)."""
    video_id: str = Field(primary_key=True)
    status: str = Field(default="queued", index=True)  # queued|downloading|done|error|evicted
    path: str = ""  # relative to MEDIA_DIR
    size_bytes: int = 0
    height: int = 0
    vcodec: str = ""
    progress: float = 0.0
    error: str = ""
    attempts: int = 0
    pinned: bool = False  # manual "Save offline": never auto-evicted
    requested_by_profile: Optional[int] = None
    created_at: datetime = Field(default_factory=now)
    finished_at: Optional[datetime] = None
    last_played_at: Optional[datetime] = None


class ReencodeJob(SQLModel, table=True):
    video_id: str = Field(primary_key=True)
    status: str = "queued"  # queued | error
    error: str = ""
    created_at: datetime = Field(default_factory=now)


class ReencodeResult(SQLModel, table=True):
    id: Optional[int] = Field(default=None, primary_key=True)
    video_id: str = Field(index=True)
    source: str = "existing"  # existing | new
    outcome: str = ""  # saved | not_smaller | failed
    original_bytes: int = 0
    output_bytes: int = 0
    created_at: datetime = Field(default_factory=now, index=True)


class PlaybackTarget(SQLModel, table=True):
    id: str = Field(primary_key=True)
    name: str
    token_hash: str
    last_seen: float = 0
    state: dict = J({})
    command: dict = J({})
    # Sender pairing: {'code': 6 digits, 'profiles': [profile_id]} filled at registration.
    pair: dict = J({})
    # Simple send limiter: {'ts': window_start, 'n': commands in window}.
    rate: dict = J({})


class GeneratedSubtitles(SQLModel, table=True):
    """One durable generated alternative per globally shared video."""
    video_id: str = Field(primary_key=True)
    status: str = 'queued'
    requested_by: int = 0
    local_only: bool = False  # automatic feed jobs never fetch remote media
    retry_count: int = 0
    retry_at: float = 0
    progress: float = 0
    error: str = ''
    language: str = ''
    fingerprint: str = ''
    completed_s: float = 0
    duration_s: float = 0
    cues: list = J()
    vtt: str = Field(default='', sa_column=Column(Text))
    updated_at: float = Field(default=0, index=True)
    token: str = ''
    lease_until: float = 0
