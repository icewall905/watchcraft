"""Environment config and default runtime settings."""
import os
import secrets
from pathlib import Path

DATA_DIR = Path(os.environ.get("BT_DATA_DIR", "./data")).resolve()
DATA_DIR.mkdir(parents=True, exist_ok=True)
DB_PATH = DATA_DIR / "bt.sqlite3"
COOKIES_PATH = DATA_DIR / "cookies.txt"
# Captured pictures, clips and PDFs live here as plain files (rows in capturedasset keep only the metadata).
ASSETS_DIR = Path(os.environ.get("BT_ASSETS_DIR", DATA_DIR / "assets")).resolve()
MEDIA_DIR = Path(os.environ.get("BT_MEDIA_DIR", DATA_DIR / "media")).resolve()
STATIC_DIR = Path(os.environ.get("BT_STATIC_DIR", Path(__file__).parent / "static"))

# "accounts" (default): sign-in required. "open": legacy no-login household, for tests/dev only.
AUTH_MODE = os.environ.get("BT_AUTH", "accounts").strip().lower() or "accounts"


def _secret() -> str:
    if s := os.environ.get("BT_SECRET"):
        return s
    f = DATA_DIR / ".secret"
    if not f.exists():
        f.write_text(secrets.token_hex(32))
    return f.read_text().strip()


SECRET = _secret()
POT_URL = os.environ.get("BT_POT_URL", "http://pot:4416")

# Global settings (key -> default). Stored in Setting table, merged over these.
DEFAULT_SETTINGS: dict = {
    "stt": {
        "base_url": os.environ.get("WC_STT_BASE_URL", ""),
        "model": os.environ.get("WC_STT_MODEL", "Qwen/Qwen3-ASR-1.7B"),
        "api_key": os.environ.get("WC_STT_API_KEY", ""),
        "language": os.environ.get("WC_STT_LANGUAGE", ""),
        "subtitles_enabled": os.environ.get("WC_STT_SUBTITLES_ENABLED", "true").lower() in ("true", "1", "yes"),
    },
    "local_library": {"enabled": True, "asset_max_mb": 512, "rescue": True, "asset_evict_oldest": False},
    # Older databases remain ready; init_db opts new installations into the guide.
    "setup": {"completed": True},
    # Hub web search: "none" | "searxng" (self-hosted, trusted URL) | "brave" (API key).
    "search": {
        "provider": os.environ.get("WC_SEARCH_PROVIDER", "none"),
        "searxng_url": os.environ.get("WC_SEARXNG_URL", ""),
        "brave_api_key": os.environ.get("WC_BRAVE_API_KEY", ""),
        "hub_ai": True,  # use the configured LLM for curator relevance, drafts, reports and briefings
    },
    # Mood Board image sources. Social sources use public read APIs; Flickr/Tumblr only with a key.
    "moodboard_sources": {
        "web": True,  # SearXNG (search settings) with Wikimedia Commons fallback
        "reddit": True,
        "bluesky": True,
        "mastodon": True,
        "mastodon_instance": os.environ.get("WC_MOODBOARD_MASTODON_INSTANCE", "mastodon.social"),
        "flickr_api_key": os.environ.get("WC_FLICKR_API_KEY", ""),
        "tumblr_api_key": os.environ.get("WC_TUMBLR_API_KEY", ""),
        # GIF platforms (free API keys); used by board runs and by the source curator when set.
        "giphy_api_key": os.environ.get("WC_GIPHY_API_KEY", ""),
        "tenor_api_key": os.environ.get("WC_TENOR_API_KEY", ""),
        # Opt-in: Pinterest's robots.txt and terms forbid scraping. Slow, budgeted, auto-pausing (pinterest_guard).
        "pinterest": False,
        "source_timeout_s": 20,
    },
    # Common Room social sources. Reddit uses an app-only OAuth "script" app when both values are set
    # (about 100 requests/min, scores and comments); without them it falls back to public RSS.
    "commonroom": {
        "reddit_client_id": os.environ.get("WC_REDDIT_CLIENT_ID", ""),
        "reddit_secret": os.environ.get("WC_REDDIT_SECRET", ""),
        "stackexchange_key": os.environ.get("WC_STACKEXCHANGE_KEY", ""),
        "show_nsfw": False,  # grown-up profiles only; child profiles never see NSFW
    },
    # Alert delivery. An empty URL or host disables that channel; the password is redacted in responses.
    "notify": {
        "webhook_url": "",
        "ha_webhook_url": "",
        "email_host": "",
        "email_port": 587,
        "email_user": "",
        "email_password": "",
        "email_to": "",
        "email_starttls": True,
        "min_severity": "high",
    },
    "llm": {
        "base_url": os.environ.get("BT_LLM_BASE_URL", "http://10.0.10.23:8080/v1"),
        "model": os.environ.get("BT_LLM_MODEL", "currentmodel"),
        "api_key": os.environ.get("BT_LLM_API_KEY", ""),
        "timeout_s": 180,
        "thinking": True,  # False sends chat_template_kwargs.enable_thinking=false
        "max_retries": 2,
        "vision": True,
        "temperature": 0.4,
        "embed_model": os.environ.get("BT_LLM_EMBED_MODEL", ""),  # empty = semantic search off
        # Optional separate embeddings server. Empty = use the endpoint and key above.
        "embed_base_url": os.environ.get("BT_LLM_EMBED_BASE_URL", ""),
        "embed_api_key": os.environ.get("BT_LLM_EMBED_API_KEY", ""),
        # Optional cheap model for grunt work (screening, summaries, imports). Empty = use the model above.
        "worker_model": os.environ.get("BT_LLM_WORKER_MODEL", ""),
        "worker_base_url": os.environ.get("BT_LLM_WORKER_BASE_URL", ""),
        "worker_api_key": os.environ.get("BT_LLM_WORKER_API_KEY", ""),
        # Per-task endpoint choice {task: "worker" | "judge"}; unset tasks use llm.TASKS defaults.
        "routes": {},
    },
    "throttle": {
        "min_delay_s": 20,
        "max_delay_s": 60,
        "max_per_hour": 120,
        "max_per_day": 1200,
        "backoff_min_s": 3600,
        "backoff_max_s": 21600,
        "pause_while_playing": True,
        "quiet_hours": "",  # e.g. "01:00-07:00"
        "search_results": 15,
        "max_comments": 40,
        "transcript_max_chars": 40000,
        "proxy": "",  # route YouTube traffic through this proxy, e.g. socks5://user:pass@host:1080
    },
    "agent": {"enabled": True},
    # Hub agents (curators, Source Scout, briefings) allowed to work at the same time.
    "team": {"max_parallel": 1},
    "appearance": {"theme": "projector"},
    "memory": {"enabled": True, "time": "03:00", "timezone": "Europe/Copenhagen", "max_core_tokens": 15000},
    # The hub's master curator re-reads the day's finds and builds each profile's morning edition.
    # Uses the memory time zone; runs after the video memory pass so the two do not share the GPU.
    "hub_master": {"enabled": True, "time": "04:30"},
    "player": {
        "max_height": 1080,
        "prefer_codec": "avc1",  # avc1 | vp9 | av01
        "autoplay_next": True,
        "scroll_autoplay_next": True,
        "autoplay_delay_s": 10,  # countdown before the next suggestion plays (0 = at once)
        "preview_autoplay": True,  # silent card previews on hover/focus
        "preview_limit_s": 0,  # pause previews after this many seconds (0 = no limit)
        "default_speed": 1.0,
        "captions_lang": "",
    },
    "sponsorblock": {
        "enabled": True,
        # action per category: skip | ask | show | off
        "categories": {
            "sponsor": "skip", "selfpromo": "skip", "interaction": "skip",
            "intro": "ask", "outro": "ask", "preview": "show",
            "filler": "show", "music_offtopic": "skip", "poi_highlight": "show",
        },
        "min_segment_s": 1.0,
    },
    "extras": {"dearrow": False, "dearrow_thumbnails": False, "ryd": True, "hide_shorts": True},
    "cache": {
        "enabled": True,
        "auto": "accepted",  # accepted | manual
        "max_gb": 500,
        "max_height": 1080,
        "rate_limit": 8_000_000,  # bytes/s
        "min_gap_s": 30,
        "hw_transcode": False,  # re-encode new downloads with NVIDIA NVENC (Settings → Storage toggle)
    },
}
