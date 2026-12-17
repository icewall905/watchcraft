"""FastAPI app: API under /api, SPA (static build) everywhere else."""
from contextlib import asynccontextmanager, suppress
import asyncio
import faulthandler
import os
import signal

from fastapi import Depends, FastAPI, Request
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles
from starlette.middleware.gzip import GZipMiddleware

from . import auth, parental
from .hub import api as hub_api, engine as hub_engine, master_api as hub_master_api, sharing as hub_sharing, moodboards, moodboard_imports, board_curator, board_brief, pinterest_live, extension as hub_extension, moodboard_share
from .hub import frontpage, personal_watch, watcher_push
from .knowledge import api as knowledge_api
from .commonroom import api as commonroom_api, expedition as commonroom_expedition, scheduler as commonroom_scheduler
from .api import agent as agent_api
from .music import api as music_api, service as music_service
from .jellyfin import api as jellyfin_api
from .jellyfin import seerr as jellyfin_seerr
from .api import core
from .api import accounts as accounts_api
from .api import proxy as proxy_api
from .api import video
from .api import ytimport
from .api import downloads
from .api import playback
from .api import speech
from .api import subtitles as subtitle_api
from . import subtitle_jobs
from .hub import assets as hub_assets
from .config import STATIC_DIR
from .db import init_db

@asynccontextmanager
async def lifespan(_app):
    init_db()
    task = asyncio.create_task(hub_engine.scheduler())
    fronts = asyncio.create_task(frontpage.scheduler())
    watches = asyncio.create_task(personal_watch.scheduler())
    watch_push = asyncio.create_task(watcher_push.scheduler())
    boards = asyncio.create_task(moodboards.scheduler())
    moods = asyncio.create_task(music_service.mood_scheduler())
    imports = asyncio.create_task(moodboard_imports.scheduler())
    hunts = asyncio.create_task(board_curator.scheduler())
    room = asyncio.create_task(commonroom_scheduler.scheduler())
    room_hunts = asyncio.create_task(commonroom_expedition.scheduler())
    assets_task = asyncio.create_task(hub_assets.migrate_loop())
    subs = (asyncio.create_task(subtitle_jobs.worker())
            if os.environ.get('BT_SUBTITLE_WORKER', '1').lower() in ('1', 'true', 'yes') else None)
    try:
        yield
    finally:
        task.cancel()
        fronts.cancel()
        watches.cancel()
        watch_push.cancel()
        boards.cancel()
        moods.cancel()
        imports.cancel()
        hunts.cancel()
        room.cancel()
        room_hunts.cancel()
        assets_task.cancel()
        if subs:
            subs.cancel()
        for running in (task, fronts, watches, watch_push, boards, moods, imports, hunts, room, room_hunts, assets_task, subs):
            if running is None:
                continue
            with suppress(asyncio.CancelledError):
                await running

# `docker kill -s USR1 wc-api` prints every thread's stack to the log: finds what is busy or holding a lock.
faulthandler.register(signal.SIGUSR1, all_threads=True)

app = FastAPI(title="The Hub", docs_url="/api/docs", openapi_url="/api/openapi.json", lifespan=lifespan,
              dependencies=[Depends(parental.gate)])

app.add_middleware(auth.AuthMiddleware)
# The TV reparses the whole bundle on every launch: send the text compressed. Starlette already skips
# image/*, video/* and audio/*, so the media the cache serves costs nothing extra.
app.add_middleware(GZipMiddleware, minimum_size=1024)
app.include_router(auth.router, prefix="/api")
app.include_router(core.router, prefix="/api")
app.include_router(accounts_api.router, prefix="/api")
app.include_router(hub_api.router, prefix="/api")
app.include_router(personal_watch.router, prefix="/api")
app.include_router(board_brief.router, prefix="/api")  # before moodboards: /learned is not a board id
app.include_router(moodboards.router, prefix="/api")
app.include_router(commonroom_api.router, prefix="/api")
app.include_router(hub_extension.router, prefix="/api")
app.include_router(pinterest_live.router, prefix="/api")
app.include_router(moodboard_imports.router, prefix="/api")
app.include_router(board_curator.router, prefix="/api")
app.include_router(moodboard_share.router, prefix="/api")
app.include_router(moodboard_share.public_router, prefix="/api")
app.include_router(hub_master_api.router, prefix="/api")
app.include_router(knowledge_api.router, prefix="/api")
app.include_router(hub_sharing.router, prefix="/api")
app.include_router(hub_sharing.public_router)
app.include_router(proxy_api.router, prefix="/api")
app.include_router(ytimport.router, prefix="/api")
app.include_router(video.router, prefix="/api")
app.include_router(downloads.router, prefix="/api")
app.include_router(playback.router, prefix="/api")
app.include_router(speech.router, prefix="/api")
app.include_router(subtitle_api.router, prefix="/api")

app.include_router(agent_api.router, prefix="/api")
app.include_router(music_api.router, prefix="/api")
app.include_router(jellyfin_seerr.router, prefix="/api")
app.include_router(jellyfin_api.router, prefix="/api")

@app.get("/api/health")
def health():
    return {"ok": True}


@app.get("/api/health/frontpage")
def health_frontpage():
    from .hub import health_probe
    return health_probe.frontpage()

class AppAssets(StaticFiles):
    """SvelteKit puts a content hash in every name under `_app/immutable`, so one download lasts until the
    hash changes; without this the browser revalidates ~60 files at every launch. `version.json` has to
    stay fresh or a new build is never noticed."""

    async def get_response(self, path, scope):
        response = await super().get_response(path, scope)
        response.headers["Cache-Control"] = ("public, max-age=31536000, immutable"
                                             if path.startswith("immutable/") else "no-cache")
        return response


if STATIC_DIR.exists():
    if (STATIC_DIR / "_app").exists():
        app.mount("/_app", AppAssets(directory=STATIC_DIR / "_app"), name="app-assets")

    @app.get("/{path:path}", include_in_schema=False)
    def spa(path: str, request: Request):
        if path.startswith("api/"):
            return JSONResponse({"detail": "Not found"}, status_code=404)
        f = (STATIC_DIR / path).resolve()
        if path and f.is_file() and STATIC_DIR.resolve() in f.parents:
            headers = {"Cache-Control": "no-cache"} if path in ("sw.js", "service-worker.js", "manifest.webmanifest") else {}
            return FileResponse(f, headers=headers)
        headers = {"Cache-Control": "no-cache"}
        if path.startswith("s/"):  # Public Mood Board links: the token is in the path.
            headers.update({"X-Robots-Tag": "noindex, nofollow, noarchive", "Referrer-Policy": "no-referrer"})
        return FileResponse(STATIC_DIR / "index.html", headers=headers)
