# Source Scout handover — 2026-10-30

## Captured media as files (assets directory)

- Pictures, clips and PDFs are files under `<data>/assets/<id%256 as 2 hex>/<item_id>-<kind>` (override `BT_ASSETS_DIR`);
  `capturedasset` rows keep mime/size/source_url/`path` only. `asset_max_mb` still caps the sum of `size`.
  Setting `local_library.asset_evict_oldest` (Team page: "Delete oldest media when full") evicts the oldest
  assets instead of failing a save.
- Deploy: the new `path` column is added automatically at start. ~30 s after start a background task moves legacy
  BLOB rows to files (50 rows / 64 MB per transaction, resumable; log line "asset migration done" at the end).
  The DB file does not shrink by itself.
- Reclaim DB space once migration is done: stop the app, `python scripts/vacuum_db.py <data>/bt.sqlite3`
  (needs free space ~ DB size; refuses while legacy rows remain), start the app.
- Backups must include `<data>/assets/`. The in-app `scripts/deploy.py backup` tar already covers the whole data dir.
  Host-side daily backups that copy only `bt.sqlite3` or use `VACUUM INTO` must add the assets directory
  (e.g. `rsync -a --link-dest=<previous>/assets <data>/assets/ <backup>/assets/` for hardlinked dailies).
  A DB restored without its assets directory keeps the rows but serves 404 for migrated media.
- Rollback to older code after migration: old code reads `data` (now empty) and would show no media. Restore the
  pre-migration DB backup, or re-run with the old DB; do not roll back code alone once rows are migrated.

## Accounts migration (one-way)

- Back up first (the standard deploy backup). The migration adds tables and a nullable column only.
- After deploy, existing profiles are unowned and nobody can sign in until an invite is redeemed. Run
  `docker compose exec bt-api python -m bt.accounts_cli invite mika --admin --base https://hub.tdgs.org`
  (and again for `ice`), open each link and register, then **Settings → Accounts → Unassigned profiles**
  to assign the old profiles.
- Rollback = restore the backup. The new tables and column are additive and old code ignores them, but old
  code has no account login: the previous shared-passphrase env (`BT_PASSWORD`) would be needed again.
- Spec and CLI: `docs/ACCOUNTS.md`.


## Data change — text-only Mastodon "memes" hidden (2026-11-13, user-approved)

- Removed 1,335 `CuratorDiscovery` rows of meme curators 4/9 whose item is a `mastodon` meme without media
  (saved/favourited kept); findings 3,164 -> 1,829. Not dismissed, so profile taste words and publisher scores
  are untouched. Items themselves remain. Backup `/root/compose/watchcraft-backups/20261113-hide-textmemes`
  (online DB, quick_check ok); `removed-discoveries.json` holds the rows for re-insert.

## Data change — Commons picks refreshed under the fun rule (2026-11-26, user-requested)

- Existing picks kept their old scores, so the feed looked unchanged after `92643e2`. `cr_refresh.py` (in backup
  `20261126-joy-92643e2/`) took the last 7 days of picks (2107), never touching saved picks or picks with feedback:
  an instant pass hid 531 that fail the new keep rule on their stored score/fun, then the new judge (taste memo,
  popularity) re-scored the other 1452 and hid 1073 more; 5 batches got no model answer and stayed as they were. No
  hidden pick had relevance ≥ 75. Every sub was queued to run with backfill.
- Visible last 7 days: Homelab 148 (avg fun 64), Local AI 48, Damnthatinterresting 249 (avg fun 73), Cats 1 (+9 new
  picks right after). The first runs afterwards kept 59 new posts.
- Undo: every pick this hid has `hidden_at = 1795681016.0`; `commonroom-picks-before-refresh-20261126.json` holds
  score/fun/kind/wildcard/hidden for all 2107 picks.

## Deployment record — Scout Report preview back on home (`e21ff61`, 2026-12-27)

- Deployed `bf91027..e21ff61` (frontend only; no schema change; `android/` untouched → no app release).
- `ScoutReportPreview` is drawn on The Screen again, next to the Today card. `28a6eaa` had dropped it while the setting
  "Show a Scout Report preview on home" stayed. Off by default; no profile had it on at the deploy.
- Browser tests brought up to date: `board-learned`, `scout-report`, `shelf-status`, `today`. Those and the other home-page
  specs pass; the full browser suite was not repeated.
- Prod files matched `bf91027` by sha256 before the rsync. Image `watchcraft:release-e21ff61` built and import-checked; pin
  moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no tracebacks.
- Backup `20261227-scoutpreview-e21ff61` (code only, `rollback.sh` → `release-bf91027`). Pruned `20261226-rowfollow-bf26846`
  and the image tag `release-60b2a9d`; three deploy backups left.

## Deployment record — Newest videos open The Screen (`bf91027`, 2026-12-27)

- Deployed `60b2a9d..bf91027` (frontend and backend; no schema change). `android/` changed → app release 0.2.9 (code 41).
- `GET /api/feed/latest`: up to 12 of the newest accepted videos over all of a profile's playlists, at most 3 per playlist
  first, without watched, disliked, dismissed or short ones. `LatestShowcase.svelte` replaces the single recommended video;
  the app shows the same row from the same endpoint and falls back to its old top pick on a server without it.
- Watched videos leave the lists: Back drops them from the restored list (`backCache.ts`), and a video counts as watched from
  92 %, or in its last 30 s once past 80 % (`_finish_line`). Hand-picked playlists keep them.
- Checked by `screen-latest`, `watched-leaves`, the full backend suite (1783) and Android unit tests (611), in the
  projector's Qt WebEngine version on the workstation, and in an Android emulator in TV mode. Not yet on the projector or a TV.
- Prod files matched `60b2a9d` by sha256 before the rsync. Image `watchcraft:release-bf91027` built and import-checked; pin
  moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no tracebacks.
- Backup `20261227-latest-bf91027` (code only, `rollback.sh` → `release-60b2a9d`). Pruned `20261225-remotesections-7b76d4a`
  and the image tag `release-bf26846`; three deploy backups left.

## Deployment record — Drop-down menus by remote (`60b2a9d`, 2026-12-27)

- Deployed `bf26846..60b2a9d` (frontend only; no schema change; `android/` untouched → no app release).
- OK on a native `<select>` opens the app's option list (`SelectOverlay` + `nav/selectMenu.svelte.ts`, sharing
  `form/OptionsDialog.svelte` with the Settings pickers) and writes the choice back with `input`/`change`. Only with
  remote keys on; mouse, touch and a normal keyboard keep the browser's menu.
- The menus on Find, News, Alerts, Library, item pages and the item filters, plus Find's two text boxes, are now
  reachable by remote. Boards, the Common Room thread editor and the share dialog still have no remote navigation.
- Checked by `tests/remote-select.spec.ts` and in the projector's Qt WebEngine version on the workstation.
- Prod files matched `bf26846` by sha256 before the rsync. Image `watchcraft:release-60b2a9d` built and import-checked;
  pin moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no tracebacks.
- Backup `20261227-remotemenus-60b2a9d` (code only, `rollback.sh` → `release-bf26846`). Pruned `20261225-aipickers-aeb6212`
  and `20261225-sidebarkeys-bfa1699`; three deploy backups left.

## Deployment record — Rows follow the remote's focus on the projector (`bf26846`, 2026-12-26)

- Deployed `7b76d4a..bf26846` (frontend `nav/engine.ts` + a browser test; no schema change; `android/` untouched → no
  app release).
- Why: on the projector the focus walked off screen while the row stayed at scroll 0. Its browser (hub-player, Qt
  WebEngine 6.8.2 = Chromium 122) drops the inner, sideways part of a smooth `scrollIntoView` when the page itself does
  not have to move. Desktop Chrome does not, so the browser tests never showed it. The nav engine now scrolls each box
  on its own, and jumps without animation while presses come quickly.
- Reproduced on the projector before the fix and in the same Qt WebEngine version on the workstation before and after;
  accepted by the user on the projector after the deploy.
- To debug the page inside hub-player: start it as `console` with `QTWEBENGINE_REMOTE_DEBUGGING=127.0.0.1:9334`.
- Prod files matched `7b76d4a` by sha256 before the rsync. Image `watchcraft:release-bf26846` built and import-checked;
  pin moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no tracebacks.
- Backup `20261226-rowfollow-bf26846` (code only, `rollback.sh` → `release-7b76d4a`). Nothing pruned: four deploy
  backups on disk, `20261225-sidebarkeys-bfa1699` is the next to go.

## Deployment record — Closed sections open with the remote (`7b76d4a`, 2026-12-25)

- Deployed `aeb6212..7b76d4a` (frontend `ContextCharts.svelte`, curator and memes pages + tests; no schema change;
  `android/` untouched → no app release). *Filter your feed* (memes), *… did not answer* (curators) and *Hourly figures*
  (Statistics, Settings → Memory) can be focused and opened with OK (part of B-160).
- Prod files matched `aeb6212` by sha256 before the rsync. Image `watchcraft:release-7b76d4a` built and import-checked;
  pin moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no tracebacks.
- Backup `20261225-remotesections-7b76d4a` (code only, `rollback.sh` → `release-aeb6212`). Pruned backups
  `20261220-cpufallback-36aecaf` and `20261225-rowarrows-dbfdaee` (manifest in the backups dir).

## Deployment record — AI model pickers reachable with the remote (`aeb6212`, 2026-12-25)

- Deployed `bfa1699..aeb6212` (frontend `AiTab.svelte` + `settings-walk.spec.ts`; no schema change; `android/`
  untouched → no app release). The heading of Settings → AI → *Where each request goes* can now be focused and opened
  with OK, so the per-task model pickers inside are reachable with arrow keys (B-159).
- Prod files matched `bfa1699` by sha256 before the rsync. Image `watchcraft:release-aeb6212` built and import-checked;
  pin moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no tracebacks; the
  public bundle contains the change.
- Backup `20261225-aipickers-aeb6212` (code only, `rollback.sh` → `release-bfa1699`). Nothing pruned: four deploy
  backups on disk, `20261220-cpufallback-36aecaf` is the next to go.

## Deployment record — Sidebar headings work with remote keys (`bfa1699`, 2026-12-25)

- Deployed `dbfdaee..bfa1699` (frontend `Sidebar.svelte` + `smoke.spec.ts`; no schema change; `android/` untouched → no
  app release). With remote keys on in the desktop layout, section headings can now be focused: collapsed sections open,
  and Left from Settings → Playlists reaches the sidebar (B-052).
- Prod files matched `dbfdaee` by sha256 before the rsync. Image `watchcraft:release-bfa1699` built and import-checked;
  pin moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no tracebacks; the
  public bundle contains the change.
- Backup `20261225-sidebarkeys-bfa1699` (code only, `rollback.sh` → `release-dbfdaee`). Pruned backup
  `20261219-strayvideo-048d515` (manifest in the backups dir).

## Deployment record — Arrow buttons on sideways rows (`dbfdaee`, 2026-12-25)

- Deployed `f78e00e..dbfdaee` (frontend `Row.svelte` + a browser test; no schema change; `android/` untouched → no app
  release). Rows on The Screen and The Marquee had a hidden scrollbar and no mouse control, so a mouse only reached the
  first cards; they now show left/right arrows (hidden on touch, and with a remote until a mouse is over the row).
- Prod `Row.svelte` matched `f78e00e` by sha256 before the rsync. Image `watchcraft:release-dbfdaee` built and
  import-checked; pin moved (`.bak` kept); four app services recreated healthy; local and public `/api/health` 200, no
  tracebacks; the public bundle contains the arrows.
- Browser tests pass except `smoke.spec.ts` keyboard-only, which fails the same way without this change (B-052).
- Backup `20261225-rowarrows-dbfdaee` (code only, `rollback.sh` → `release-36aecaf`). Three deploy backups on disk, so
  nothing pruned.

## Deployment record — Projector app shows the film instead of a stale page (`f78e00e`, 2026-12-20)

- Deployed `36aecaf..f78e00e`: only `scripts/projector/hub-player/hub-player` changed. Installed to
  `~console/.local/lib/hub-player/hub-player` (sha256 matches the commit) and restarted via `bt-mode`. No image rebuild,
  no schema change; `android/` untouched → no app release.
- Why: films played with sound behind a frozen picture of the play page (boot splash/gradient, spinner). Chromium
  keeps an opaque page's pixels under a page that later turns see-through (`html.wc-native-video`); reproduced on Xvfb
  with mpv drawing 120 frames per 5 s underneath. hub-player now sets the web view's background to alpha 1 and back
  when the film layer comes on, which makes Chromium repaint the whole page. Verified on Xvfb with the real play page.
- Diagnostics: the previous run's mpv log is kept as `hub-player-mpv.log.1`; `hub-player.log` records file load/end,
  film layer on/off and frames drawn every 5 s while a film is on.

## Deployment record — Stray cover track opens via lavf; projector decodes on the CPU when NVDEC is out of VRAM (`36aecaf`, 2026-12-20)

- Deployed `e546488..36aecaf`: `048d515` (play response `stray_video`; hub-player and wc-mpv-bridge open such files
  with `--demuxer=lavf`, Showman 7.0 s → 0.3 s to first frame) and `36aecaf` (players use `hwdec=nvdec` instead of
  `nvdec,auto-safe`). No schema change; `android/` untouched → no app release.
- Why `36aecaf`: on 2026-12-20 16:57 *Elf* (4K HEVC Main 10, 33 Mbps, DirectStream) froze after its first frame:
  ComfyUI held the RTX 3060's VRAM, NVDEC failed with `CUDA_ERROR_OUT_OF_MEMORY`, and auto-safe then picked
  `nvdec-copy`, which also needs VRAM. Plain `nvdec` falls back to the software decoder: the i3-12100 decodes that
  file at 2.15x (ffmpeg) and mpv played 20 s in 20.8 s with CUDA hidden (148% CPU).
- `048d515`'s first deploy attempt (2026-12-19) stopped after the source rsync and image build; by 2026-12-20 every
  `watchcraft:*` image except `release-5d12884` had been pruned outside the deploy, `release-048d515` included.
  Rebuilt from the prod source as `watchcraft:release-36aecaf`, import-checked; pin moved (`.bak` kept); four app
  services recreated healthy; local (port 6646) and public `/api/health` 200, no tracebacks.
- hub-player and wc-mpv-bridge installed to `~console` (sha256 match the commit); bridge restarted, hub-player was not
  running (it picks up the new code at the next `bt-mode` launch).
- Backups: `20261219-strayvideo-048d515` (source before 048d515) and `20261220-cpufallback-36aecaf` (players +
  `rollback.sh`, `rollback.override.yaml` → `release-5d12884`). Pruned `20261219-pauseclear-e546488`,
  `20261219-danish-5d12884`, `20261219-imdbtv-ab38feb` (manifest in the backups dir).

## Deployment record — Projector app: a reloaded film no longer opens paused (`e546488`, 2026-12-19)

- Deployed `be2ecd0..e546488` (`scripts/projector/hub-player/hub-player` only; no image rebuild, no service
  restart, `android/` untouched → no app release). mpv keeps `pause` across `loadfile`, so a film paused before a
  reload opened frozen at 0:00 while the page showed it playing (seen on *Michael McIntyre: Showman*); `load()` now
  clears `pause` first.
- Prod and projector copies matched `be2ecd0` by sha256 before the copy; `e546488` after
  (`/root/compose/watchcraft/scripts/projector/…` and `~console/.local/lib/hub-player/hub-player`). Backup
  `20261219-pauseclear-e546488` (both files + `DEPLOYED_COMMIT`, `rollback.sh` restores them; restart hub-player).
  `DEPLOYED_COMMIT` = `e546488`; running image stays `release-5d12884`.
- hub-player restarted as `console` with its X session environment; window "The Hub" up, page traffic in the API log.
  Playback on the projector not yet exercised.
- Pruned backup `20261219-ratings-11f589d` and image `release-827acb6` (manifest in the backups dir).

## Deployment record — The Marquee in Danish for Danish profiles (`5d12884`, 2026-12-19)

- Deployed `c28f994..5d12884` (backend: new `jellyfin/locale.py`, `client.py`, `seerr.py`, `api.py`; frontend: new
  `lib/locale.svelte.ts`, Marquee item/title/person pages, Settings → Appearance; tests; no schema change;
  `android/` untouched → no app release). Per-profile choice `prefs.locale = 'da-DK'`; other profiles unchanged.
- Age ratings for Danish profiles: Medierådet (A/7/11/15) when Jellyfin or TMDB has a Danish one, otherwise an
  estimate from the rating's minimum age, rounded **up** to the next Danish step and shown as `≈ N`.
- Prod files matched `c28f994` by sha256 and the four new files were absent before the rsync; `5d12884` after.
  Backup `20261219-danish-5d12884` (code only, `rollback.sh` → `release-ab38feb`, also removes the new files). Image
  `watchcraft:release-5d12884` built and import-checked; pin moved (`.bak` kept); four app services recreated healthy;
  local and public `/api/health` 200, no tracebacks.
- Live through Jellyseerr: *Turning Red* (508947) with `language=da` → title *Rød*, Danish overview, genres
  Animation/Familie/Komedie, Danish certification 7.
- Pruned backup `20261219-hubplayer-827acb6` and image `release-6ade830` (manifest in the backups dir).

## Deployment record — IMDb scores for shows from IMDb's dataset (`ab38feb`, 2026-12-19)

- Deployed `f058843..ab38feb` (backend: new `jellyfin/imdb.py`, `seerr.py`, `api.py`, tests; no schema change;
  `android/` untouched → no app release). New data file `data/imdb-ratings.sqlite3` (IMDb `title.ratings.tsv.gz`,
  refreshed by `wc-api` at most daily in a background thread; `BT_IMDB=0` turns it off). Not in the daily backup's
  DB copy and needs none: it is rebuilt from IMDb.
- Prod files matched `f058843` by sha256 and `imdb.py` was absent before the rsync; `ab38feb` after. Backup
  `20261219-imdbtv-ab38feb` (code only, `rollback.sh` → `release-11f589d`, also removes `imdb.py`). Image
  `watchcraft:release-ab38feb` built and import-checked; pin moved (`.bak` kept); four app services recreated healthy;
  local and public `/api/health` 200, no tracebacks.
- Live: `imdb.refresh()` inside `wc-api` loaded 1,744,805 titles in 4.3 s (37 MB); Game of Thrones now gets IMDb 9.2
  next to its RT 89% / 85%, Breaking Bad 9.5.
- Pruned backup `20261218-uosc-6ade830` and image `release-7e32ce2` (manifest in the backups dir).

## Deployment record — Marquee Rotten Tomatoes and IMDb scores (`11f589d`, 2026-12-19)

- Deployed `827acb6..11f589d` (backend `jellyfin/seerr.py` + `jellyfin/api.py`, Marquee item/title pages, tests,
  handover doc; no schema change; `android/` untouched → no app release).
- Prod files matched `827acb6` by sha256 (the handover doc matched `4ec605a`) before the rsync, and `11f589d` after.
  Backup `20261219-ratings-11f589d` (code only, `rollback.sh` → `release-827acb6`). Image `watchcraft:release-11f589d`
  built and import-checked, served bundle contains the new Details labels; pin moved (`.bak` kept); four app services
  recreated healthy; local and public `/api/health` 200, no tracebacks.
- Live: `seerr.external_ratings` inside `wc-api` returned The Matrix (RT 83% Certified Fresh, audience 85%, IMDb 8.7)
  and Game of Thrones (RT 89% / 85%, no IMDb: Seerr's TV endpoint has none).
- Pruned backup `20261218-marqueevoice-7e32ce2` and image `release-d06ac40` (manifest in the backups dir).

## Deployment record — Projector Hub app: The Marquee's player over mpv (`827acb6`, 2026-12-19)

- Deployed `6ade830..827acb6` (frontend play page + `lib/jellyfin/native.ts`, e2e spec, `scripts/projector/hub-player/`;
  no schema change; `android/` untouched → no app release). Pages without `window.wcNative` are unchanged.
- Projector box: Debian packages `python3-pyqt6 python3-pyqt6.qtwebengine python3-pyqt6.qtquick python3-mpv`
  installed; app in `~console/.local/lib/hub-player/` (symlink `~console/bin/hub-player`); `bt-mode` starts it with
  `--class bt-app` instead of Chromium (backup `bt-mode.bak.20261219-hub-player`, `BT_PLAYER=chromium` falls back).
  Tested on the real NVIDIA display with a local test page: `hwdec=nvdec`, video under a translucent page element,
  named Jellyfin subtitle, page-driven load/seek/pause/sub switch, foreign media links refused, remote keys reach
  the page (`BrowserBack`, Escape, Backspace, Space); hub.tdgs.org loads its sign-in page in the app.
- Prod file matched `699f1e7` by sha256 before the rsync. Backup `20261219-hubplayer-827acb6` (code only,
  `rollback.sh` → `release-6ade830`). Image `watchcraft:release-827acb6` built and import-checked; pin moved (`.bak`
  kept); four app services recreated healthy; `/api/health` 200; served play bundle contains `wcNative`.
- Pruned backup `20261218-auditfixes-d06ac40` and image `release-ad9e693` (manifest in the backups dir).

## Deployment record — Projector mpv gets uosc menus (`6ade830`, 2026-12-18)

- Deployed `7e32ce2..6ade830` (play page sends every external Jellyfin subtitle as `{url,title,lang,select}` in
  `sub_files`; `scripts/projector/` bridge v2, input.conf, remote Lua and vendored uosc 5.13.0; no schema change;
  `android/` untouched since `android-v0.2.8` → no app release). The projector host copy of the bridge/uosc was
  installed by hand under `console`; it loads at the next bt-mode start.
- Prod files matched `8a042e4` by sha256 before the rsync; the 45 added files did not exist.
- Backup `20261218-uosc-6ade830` (code only, `rollback.sh` → `release-7e32ce2`, also removes the added files). Image
  `watchcraft:release-6ade830` built and import-checked; pin moved (`.bak` kept); four app services recreated healthy;
  `/api/health` 200; served play bundle contains the named `sub_files`.
- Pruned backups `20261217-hlsprobe-ad9e693`, `20261217-marquee-seerr-assets-011b731`, `20261217-mpv-3640e67` and
  images `release-3640e67`, `release-011b731` (manifest in the backups dir). Kept image `release-ad9e693` as the
  `auditfixes-d06ac40` rollback target.

## Deployment record — The Marquee gets voice search (`7e32ce2`, 2026-12-18)

- Deployed `d06ac40..7e32ce2` (frontend only: `routes/jellyfin/+page.svelte`, two e2e specs, this doc; no schema
  change; `android/` untouched since `android-v0.2.8` → no app release). The Marquee's search form gets the same
  `VoiceSearch` mic as The Screen; the form is `data-nav-skip-initial` so a remote still lands on the library first.
- svelte-check 0 errors, build ok, `test:e2e voice-search marquee` 19 passed. Prod files matched `d06ac40` by sha256
  before the rsync.
- Backup `20261218-marqueevoice-7e32ce2` (code only, `rollback.sh` → `release-d06ac40`). Image
  `watchcraft:release-7e32ce2` built and import-checked; pin moved (`.bak` kept); four app services recreated healthy;
  live `/jellyfin` shows the mic inside the search form, `/api/health` 200.

## Deployment record — Audit fixes: settings key leak, kid-safe body gap, judge prompt injection (`d06ac40`, 2026-12-18)

- Deployed `ad9e693..d06ac40` (7 files: 3 backend + 3 tests + this doc; no schema change; `android/` untouched since
  `android-v0.2.8` → no app release). Three high-severity findings from the 2026-12-18 audit:
  B-123 `GET /api/settings` redacted *before* replacing admin-only sections with `DEFAULT_SETTINGS` for non-admin
  accounts, and those defaults are built from `os.environ` — env-configured keys (BT_LLM_API_KEY, WC_BRAVE_API_KEY,
  WC_REDDIT_SECRET, …) reached any non-admin household account in cleartext. Now redacts last.
  B-124 `kidsafe.BODY` 6000 → 3000, matching `ai._data`'s cap: children were served item-body chars 3000–6000 the
  kid-safe judge never read (Common Room already used BODY_SEEN=3000).
  B-125 the video agent's judge/screen prompts interpolated YouTube description, transcript, comments, result and
  queue titles raw; the model's self-reported `kid_safe` boolean is the only gate for child-visible playlists. The
  untrusted text is now escaped inside `<data>` under `hub.ai`'s GUARD instruction, like every fetched page.
  Planner/learner prompts unchanged (follow-up T-229).
- Regression tests for all three, each verified to fail on the old code; full suite 1753 passed with only the known
  environmental ffmpeg failures and two order-dependent flakes that pass in isolation. Prod files matched `ad9e693`
  by sha256 before the rsync (the handover doc was already at `1a037cd`) and matched `d06ac40` after it.
- Backup `20261218-auditfixes-d06ac40` (code only, `rollback.sh` → `release-ad9e693`). Image
  `watchcraft:release-d06ac40` built and import-checked (`kidsafe.BODY = 3000` inside); pin moved in
  `watchcraft-image.override.yaml` (`.bak` kept); four app services recreated healthy, public `/api/health` 200,
  `/api/health/frontpage` ok, no tracebacks in any app service log; running container confirmed to carry all three
  fixes.

## Deployment record — Marquee films start without the caption probe (`ad9e693`, 2026-12-17)

- Deployed `3640e67..ad9e693` (one frontend file; the Android and workflow commits in between do not reach prod).
  Shaka's closed-caption detection fetched segments 0, middle and last before playback and Jellyfin restarted ffmpeg
  for each; `disableClosedCaptionsDetection` turns it off. Image `release-ad9e693`, services healthy, public
  `/api/health` 200. Backup `20261217-hlsprobe-ad9e693` (`rollback.sh` → `release-3640e67`).
- Host change outside this repo: `CUDA_CACHE_PATH=/cache/nv` in the Jellyfin compose file. The container's `HOME` is
  not writable, so every HDR transcode recompiled its CUDA kernels: 72 frames took 6.7–9.5 s, now 0.6–0.9 s once
  cached. Old file kept as `docker-compose.yml.bak-20261217-cudacache`.

## Deployment record — The Marquee hands films to mpv (`3640e67`, 2026-12-17)

- Deployed `343db45..3640e67` (backend + frontend; no schema change). `POST /api/jellyfin/items/{id}/play` with
  `external: true` returns expiring (12 h) cookie-free links under `/api/jellyfin/xmedia/` (open path in `auth.py`);
  a device opened with `?player=mpv` hands films to `scripts/projector/wc-mpv-bridge` on 127.0.0.1:47810, which
  runs mpv with NVDEC. Installed on the projector box (mcpve, user `console`): mpv, the bridge, its input.conf,
  bt-mode opening `?player=mpv`, Chromium policy `LocalNetworkAccessAllowedForUrls`. Checked live: xmedia refuses a
  bad link (403), Chromium on the box reaches the bridge from hub.tdgs.org without a prompt. Backup
  `20261217-mpv-3640e67` (`rollback.sh` → `release-343db45`).

## Deployment record — no frosted-glass blur (`343db45`, 2026-12-17)

- Deployed `d161486..343db45` (frontend CSS only). All 22 `backdrop-filter` uses read `--blur`, now `none`;
  `.glass`/`.panel` use the near-opaque `--surface-glass`, and the modal scrim and DJ booth are darker. On prod
  no element has a backdrop filter. Backup `20261217-noblur-343db45` (`rollback.sh` → `release-d161486`).

## Deployment record — Front Page overview, health probe, 20 GB asset cap (`d161486`, 2026-12-17)

- Deployed `4520e4c..d161486` (backend + Team page; no schema change). Five of six profiles had no Front Page
  overview: the model often opens or closes with an uncited framing sentence and `ai._cited` rejected the whole
  text. Edition prose now trims an uncited opening/closing sentence (`trim_framing`); research reports and
  briefings stay strict. Profile 2's overview was written on the first pass after the deploy.
- New open probe `GET /api/health/frontpage` (booleans, counts, profile ids): overview missing 3 h after the
  build, Regenerate pending > 60 min, or due capture jobs with nothing finished for 45 min. Syndex check
  `service:10.0.10.73:wc-api#frontpage` (every 10 min, 3 fails to alert).
- Asset limit ceiling raised to 200 GB; prod `local_library.asset_max_mb` set 8192 → 20480. Requeued the 11,568
  image-only and 1,933 video capture jobs that had failed on the old limit (rows saved as
  `watchcraft-backups/requeue-20261217b-image-only-capturejobs.csv` and `requeue-20261217c-video-capturejobs.csv`).
- Backup `20261217-overview-probe-d161486` (code only, `rollback.sh` → `release-4520e4c`).

## Deployment record — Regenerate stops waiting for the model after 30 minutes (`4520e4c`, 2026-12-17)

- Deployed `011b731..4520e4c` (backend `hub/master/schedule.py` + its test; no schema change). Profile 2's Front Page
  showed "Regenerate (polishing…)" since a 07:59 request: the manual rebuild waits until the model has judged every
  pending item, and seven image memes came back `uncertain` on every pass (the model sees only their text), so the
  editor deferred them and the rebuild never finished. After `MANUAL_WAIT` (30 min) it now goes ahead on the rules
  verdicts. The rebuild completed at 10:14:40 on the next pass; `/today` shows "↻ Regenerate" and a full edition.
- Backup `20261217-manual-wait-4520e4c` (code only, `rollback.sh` → `release-011b731`, which needs no DB restore).
  Image import-checked; four app services healthy; no tracebacks; captured media served from `assets/` with Range
  (item 34310 image 9872 B, video 3,572,702 B).

## Deployment record — Marquee search, Jellyseerr, captured media as files (`011b731`, 2026-12-17)

- Deployed `34a5f7d..011b731` (37 non-`android/` paths; no app release, `android/` unchanged since `android-v0.2.7`).
  Marquee: on-screen keyboard OK submits the search; Jellyseerr search/title/person pages, Add to wanted, discovery
  rows (needs URL + API key in Settings → Jellyfin, not set yet); More like this; smoother cards. Captured media
  moved out of the DB (`capturedasset.path`, `<data>/assets/`).
- Backup `20261217-marquee-seerr-assets-011b731`: code (`previous-source.tgz`, `new-files.txt`), pre-migration DB
  `bt-predeploy.sqlite3` (`VACUUM INTO`, 6.7 GB, quick_check ok), `backup_daily.sh.orig`, `rollback.sh` → restores
  code, the pre-migration DB (writes after 09:40 CET lost) and `release-34a5f7d`. Prod sha256 of the 25 changed
  files matched `34a5f7d` before the rsync. Image `release-011b731` import-checked.
- Migration: all 11,106 assets moved to files in ~10 min (3.9 GB); 40 random files byte-identical to the snapshot.
  Then services stopped ~80 s for `scripts/vacuum_db.py`: DB 7.34 → 2.99 GB, quick_check ok.
- Prod-only `scripts/backup_daily.sh` (not in git) now also copies `data/assets/` into each daily, hardlinked
  (`rsync --link-dest`) against the previous daily; `backup_offsite.sh` already mirrors the whole daily dir.
- Pruned before deploying (`PRUNE-MANIFEST-20261217T083446Z.txt`): dailies 14–16 Dec, deploy backups
  `scroll-8bbbd3e`, `cachecleanup-688295b`, `perf-gzip-01cad4d`, `trailerproc-8b57c7b`; untagged images
  `release-8b57c7b`, `release-01cad4d`, `release-f079ff0`.
- Checks: four app services healthy on `release-011b731`; `/api/health` 200 on wc/hub/thehub.tdgs.org and
  `10.0.2.16:6646`; no tracebacks; api and worker can write `assets/`; hub.tdgs.org sign-in page renders, 73 assets 200.

## Deployment record — A Marquee stream that will not start falls back to plain H.264 (`34a5f7d`, 2026-12-14)

- Deployed `48253c5..34a5f7d` (backend Jellyfin only; no schema change; `android/` excluded). `Caps.mpegts` puts
  the transcoding profile on MPEG-TS segments, and the app's own player asks for a plain stream — H.264, AAC stereo,
  1080p SDR — once, at the position that failed. Before this, the retry resent the same caps and Jellyfin answered
  with the same HEVC: `log_20261213.log` shows one episode served as HEVC five times in one minute (22:03-22:04,
  three video copies and two `hevc_nvenc` encodes), never fetching a segment past `0.mp4`, while the official
  Jellyfin app played the same file as H.264 in MPEG-TS. Web clients are unchanged (`mpegts` defaults to false).
- Backup `20261214-marquee-fallback-34a5f7d` (code only, `rollback.sh` → `release-48253c5`). Image
  `release-34a5f7d` import-checked inside the image (`Caps` carries `mpegts`; `mpegts=False` → `mp4`, `True` → `ts`,
  `VideoCodec` `h264`); four app services recreated `--wait`, healthy; local, `wc.tdgs.org` and `hub.tdgs.org`
  `/api/health` 200, no tracebacks.
- App: android-v0.2.7 (`a3c65ed`), built and published by the tag workflow. Not installed on the Chromecast yet —
  V-168 covers that acceptance, together with the episode that started this.

## Deployment record — Native Marquee player support (`48253c5`, 2026-12-13)

- Deployed `f079ff0..48253c5` (backend Jellyfin only; no schema change). `Caps.native` (sent by app 0.2.6's own
  player) lets Jellyfin direct-play Matroska, switch audio inside the file and embed text/PGS subtitles; the play
  answer carries `video` (`width`, `height`, `codec`, `framerate`) so the app matches the TV's refresh rate. Web
  clients send no `native` and get the old profile unchanged.
- Backup `20261213-native-marquee-48253c5` (code only, `rollback.sh` → `release-f079ff0`). Image
  `release-48253c5` import-checked; four app services recreated `--wait`, healthy; public `/api/health` 200.
- App: android-v0.2.6 (`1c74de2`), installed on the Chromecast over adb and compiled `speed-profile`.

## Deployment record — TV keyboard stays down in The Marquee (`f079ff0`, 2026-12-13)

- Deployed `8b57c7b..f079ff0` (frontend nav engine + its e2e test; no backend or schema change). Automatic focus
  never lands on a text box, and a text box focused by the remote gets `inputmode="none"`, so the Chromecast's
  system keyboard no longer pops up on entering The Marquee (OK opens the app's own keyboard; a tap restores it).
- Backup `20261213-osk-f079ff0` (code only, `rollback.sh` → `release-8b57c7b`). Image `release-f079ff0`
  import-checked; four app services recreated `--wait`, healthy; public `/api/health` 200.
- Tests: targeted e2e (marquee, focus, navigation, search, a11y, mobile, hub) 31 passed; 13 focus-related specs
  71 passed, 3 failed — `settings-walk "ai"` and `smoke keyboard-only` fail on `8b57c7b` too, `preview` passes alone.

## Deployment record — Trailers in a child process, extras in parallel (`8b57c7b`, 2026-12-13)

- Deployed `01cad4d..8b57c7b` (backend, tests, CI/docs; `android/` excluded, no schema change). Marquee trailer
  downloads now run in a spawned child process (`os.nice(10)`, yt-dlp `ratelimit` 3 MB/s via `BT_TRAILER_RATE`);
  in-process they held the API's interpreter and uplink while videos played. `/api/video/{id}` starts the RYD and
  DeArrow lookups alongside the yt-dlp extraction instead of after it (prod `ytrequest`: cold extraction 2.3–4.6 s).
- Prod files matched `01cad4d` by sha256 before the sync and the local tree after it (rsync `--checksum`, no
  `--delete`). Image `watchcraft:release-8b57c7b` built and import-checked; a spawn check inside `wc-api` worked.
  Pin repointed (old kept as `.bak-01cad4d`); four app services recreated `--no-build --no-deps --wait`, healthy,
  public `/api/health` 200, no tracebacks.
- Tests before deploy: backend 1742 passed, 6 skipped.
- Backup `/root/compose/watchcraft-backups/20261213-trailerproc-8b57c7b` (code-only; `daily-20261213T023103Z` is
  the DB copy): `previous-source.tgz`, `files.txt`, `config.sha256`, `rollback.override.yaml`, `rollback.sh`
  (→ `release-01cad4d`), `old-DEPLOYED_COMMIT`. Pruned `20261212-trailers-46803c8` and dailies 09–12 Dec
  (`PRUNE-MANIFEST-*` written); `/mnt/nvme_data` 128 GB free.
- App: android-v0.2.5 (`06bf387`) plays The Marquee's `/jellyfin/play/…` full screen.

## Deployment record — Compressed bundle and immutable caching (`01cad4d`, 2026-12-12)

- Deployed `ca4942a..01cad4d`: only `backend/bt/main.py` and this file changed (7 commits; nothing under
  `android/` in the sync). `GZipMiddleware(minimum_size=1024)` plus an `AppAssets` subclass so `_app/immutable/*`
  is served `public, max-age=31536000, immutable` while `_app/version.json` stays `no-cache`. Reason: the
  Chromecast reparsed ~313 KB of JS/CSS at every launch and revalidated ~60 files each time, because
  `StaticFiles` sent no `Cache-Control` and nothing compressed the text.
- Prod `backend/bt/main.py` matched `ca4942a` by sha256 before the sync and matched the local tree after it
  (rsync `--checksum`, no `--delete`). Image `watchcraft:release-01cad4d` built and import-checked
  (`import bt.main` → ok); `/root/compose/watchcraft-image.override.yaml` repointed (old kept as
  `.bak-ca4942a`); the four app services recreated `--no-build --no-deps --wait`, all healthy, zero restarts.
- Verified live: `/api/health` 200; the shell HTML gzips 5757 → 1445 B; the 14 preloaded JS/CSS files total
  331,691 → 128,146 B with `content-encoding: gzip`; `_app/immutable/entry/start.*.js` carries
  `cache-control: public, max-age=31536000, immutable`; `_app/version.json` still `no-cache`.
- Tests before deploy: backend **1742 passed, 6 skipped, 0 failed** (8m25s).
- Backup `/root/compose/watchcraft-backups/20261212-perf-gzip-01cad4d` (on `/mnt/nvme_data`): `previous-source.tgz`,
  `files.txt`, `config.sha256` (`.env`, the four compose files and the pin), `rollback.override.yaml`,
  `rollback.sh` (→ `watchcraft:release-ca4942a`), `old-DEPLOYED_COMMIT`, and the DB snapshot `bt-online.sqlite3`
  (6.86 GB, `VACUUM INTO`, 57 s, `quick_check ok`).
- Not done: no app release (no `android/` change). The 22 `backdrop-filter` uses are still the prime suspect for
  the Chromecast's D-pad jank and were deliberately left alone in this pass.

## Deployment record — Saved copies whose playlists are gone are freed (`ca4942a`, 2026-12-12)

- Deployed `46803c8..ca4942a` (backend + docs, no `android/`, no schema change): a finished download whose
  every playlist was deleted is now dropped by the downloader's sweep (`_unwanted` reason "its playlist was
  deleted"), and `DELETE /api/categories/{id}` frees those copies at once in a background task (the sweep stays
  the safety net). Pinned "Save offline" copies, wanted music, a copy another list still holds and a copy with a
  file request in the last ten minutes are kept; queued rows stay `drop_dead_queue`'s so re-adding a video to a
  new list can queue it again. A sweep that drops more than ten copies emits one summary event instead of an
  "🗑️ Evicted" line per file. `688295b` is the fix; `ca4942a` only rewrites the summary's counts as "N with no
  playlist left", because the first sweep had already logged "908 its playlist was deleted".
- Backup `/root/compose/watchcraft-backups/20261212-cachecleanup-688295b`: previous source of the 6 changed files
  (`previous-source.tgz`, `files.txt`, `existing.txt`, empty `new-files.txt`), config hashes (`.env` and the four
  compose files plus the image pin), `release.override.yaml`, `rollback.override.yaml`, `rollback.sh`
  (→ `watchcraft:release-46803c8`) and the old `DEPLOYED_COMMIT`. DB snapshot `bt-online.sqlite3` (6.85 GB,
  `VACUUM INTO`, 40 s, `quick_check ok`); `.backup` was not retried.
- Prod files matched `46803c8` by sha256 for all six changed paths before the sync (rsync `--checksum`, no
  `--delete`) and matched the local tree right after it; the second step synced only
  `backend/bt/downloader/service.py` and `backend/tests/test_downloader.py`. Both images were built from that
  tree and import-checked inside the image (`BULK_EVICTS`, `drop_unwanted_many`, `BULK_LABELS`), then rolled with
  `--no-build --no-deps --wait`. The image pin now points at `release-ca4942a`; the old pin is kept as
  `/root/compose/watchcraft-image.override.yaml.bak-46803c8`. Zero restarts, local and public `/api/health` 200,
  no tracebacks in `wc-api` or `wc-downloader`. Running image `sha256:0c78de8cf499…` (recorded in
  `candidate-image`), `DEPLOYED_COMMIT` is `ca4942a`.
- Live effect: `done` 5844 copies / 989.0 GB → 4938 / 819.7 GB, one event
  "🧹 Freed 169.9 GB: 908 saved copies nobody wants any more (908 its playlist was deleted)". The 908 matches
  the pre-deploy query (~890 copies / 169 GB freeable): of the 1705 candidate-free copies, the rest are music
  kept by `music_offline.wanted_ids` (favourites, mixes, recent plays, For-you/DJ lists) or pinned. The two
  watched copies still on disk are music in mixes (Radiohead — High and Dry, Alyssa Grace — bloodstream) and
  stayed `done`, as designed.
- Post-deploy leftover check on the media NFS: 4941 `<shard>/<id>.mp4` files against 4941 `done` rows, nothing on
  disk without a row and no row without a file; no stray `.part`/non-mp4 files, no depth-1 files. The 800
  candidate-free copies that stayed are music (704 in a mix, 7 favourites, 78 played in the last 30 days, 135 in a
  For-you/DJ list, 3 pinned) and the 4 watched/rejected copies kept are music in mixes. 201 empty shard directories
  (left by evictions whose `rmdir` lost an NFS race) were removed; the 6 staging dirs belong to a queued and five
  error rows, which `reconcile` keeps on purpose. 1889 of the 23447 `video` rows reference nothing at all (~12 MB,
  metadata only) — left in place, tracked as I-026.
- No app release from this deploy: the concurrent Android work (`b320b62`, `c39d46d`, `a1860be`, `545067c`) is
  `android/`-only and excluded from the server sync; its release stays V-157. Hand checks stay in V-158.

## Deployment record — Marquee trailers play from a downloaded copy (`46803c8`, 2026-12-12)

- Deployed `c783361..46803c8` (backend + frontend, no `android/`, no schema change): opening a film's page queues
  its YouTube trailer once into `MEDIA_DIR/trailers` (best H.264/AAC mp4 up to 2160, the 12 most recent kept) and
  **Play Trailer** plays that file in an in-app overlay instead of opening a browser tab. The file route is a
  signed URL like images/media, so a `<video>` needs no header and no particular profile; child profiles still get
  no remote trailer. `BT_TRAILERS=0` turns the fetch off. `331ecb2` (test-only curation feeds) and `0bd8025`
  (the c783361 record) ride along in the range.
- Backup `/root/compose/watchcraft-backups/20261212-trailers-46803c8`: previous source of the 8 changed files,
  `files.txt`/`new-files.txt`, config hashes, `release.override.yaml`, `rollback.override.yaml` and `rollback.sh`
  (→ `watchcraft:release-c783361`). DB snapshot `bt-online.sqlite3` (6.84 GB, `VACUUM INTO`, `quick_check ok`):
  `sqlite3 .backup` kept restarting against this live 7.3 GB database and had to be abandoned, `VACUUM INTO`
  finished in 36 s — use it first next time.
- Prod files matched `c783361` by sha256 for every changed path before the sync (rsync `--checksum`, no `--delete`;
  note `head` on a piped rsync kills it with SIGPIPE, so log the list instead). App services run
  `watchcraft:release-46803c8` (`sha256:c22156e469eb…`), zero restarts, local `/api/health` and public
  `wc.tdgs.org` 200, no tracebacks.
- Live check: `bt.jellyfin.trailer.ensure('Way9Dexny3w')` inside `wc-api` fetched a 1920×1080 H.264/AAC 2:24
  trailer (28 MB) in 9 s into `/media/trailers/Wa/`, `ytrequest` row `origin=jellyfin-trailer`; the test file was
  then removed. Both trailer routes answer 401 without a session.
- The running stack's config-file label pointed at `…/20261128-cards-c783361/release.override.yaml`, which the
  2026-11-28 prune deleted, so any later `compose up` from the recorded file list would have failed. The image pin
  now lives at `/root/compose/watchcraft-image.override.yaml`, outside the pruned backup dir, and the containers
  were recreated against it. Recorded as B-106 (with the stale wiki recreate command).
- No app release. Acceptance on TV remote and phone is V-155.

## Deployment record — Save to playlist on every card; lists keep watched (`c783361`, 2026-11-28)

- Deployed `8bbbd3e..c783361` (backend + frontend, no `android/`, no schema change): every VideoCard carries
  "Save to playlist"; manual lists no longer hide finished videos (`_category_items`).
- Backup `/root/compose/watchcraft-backups/20261128-cards-c783361` (source tarball, online DB copy, config hashes,
  `rollback.sh` to `release-8bbbd3e`). Prod files matched `8bbbd3e` before rsync.
- `watchcraft:release-c783361` (`sha256:1a93b56814b6…`), zero restarts; local and public health 200.
- Pruned `20261126-joy-92643e2`, `daily-20261127T023241Z`, tag `release-92643e2`; `/mnt/nvme_data` 104 GB free.

## Deployment record — The Scroll picker in the app shell (`8bbbd3e`, 2026-11-27)

- Deployed `7693bf8..8bbbd3e` (frontend only): `3335388` rebased onto origin. Feed picker and empty-feed view render in
  the app shell; a playing feed goes full-screen on phones only (desktop keeps the sidebar). Player keeps origin's
  tap-to-show controls (transport, Done) under a glass toolbar (All feeds, feed + counter, Mute, X).
- All prod copies of changed files matched `7693bf8` before sync. All four application services run
  `watchcraft:release-8bbbd3e` (`sha256:cd52c56fbb68…`), zero restarts; local and public health 200, Compose and
  environment hashes unchanged, no tracebacks. No `android/` change, no app release.
- Tests: Scroll specs 32 passed; tv/navigation pass alone (B-105: tv drawer tests fail after `shorts.spec.ts` because of
  a leftover PIN-locked profile).
- Backup `20261127-scroll-8bbbd3e`: previous source, `new-files.txt`, `rollback.sh` (→ `release-7693bf8`); no new DB copy
  (no backend change; `20261127-save-7693bf8` has today's snapshot). Pruned `20261125-done-f2343b7` and tag
  `release-f2343b7` (`PRUNE-MANIFEST-20261127T185355Z.txt`). Backups live on `/mnt/nvme_data` (89% used).

## Deployment record — Save to playlist, hand-picked lists (`7693bf8`, 2026-11-27)

- Deployed `92643e2..7693bf8`: new category kind `manual` (hand-picked list). "Save to playlist" on watch info, search
  results and curated cards opens a dialog that picks or creates a list (curated playlists listed below it). Curator,
  shelf snapshot and agent queues skip `manual`; Home shows manual lists as rows. No schema change (`kind` is a string).
- All prod copies of changed files matched `92643e2` before sync. All four application services run
  `watchcraft:release-7693bf8` (`sha256:ede5a1147bc2…`), zero restarts; local and public health 200, Compose and
  environment hashes unchanged, no tracebacks; served bundle has the new dialog. No `android/` change, no app release.
- Tests: backend 1642 passed, 6 skipped, 1 failed (`test_collections_topics_briefing_fallback`, fails on clean HEAD too);
  browser specs (save-to-playlist, category, seen) 10 passed.
- Backup `20261127-save-7693bf8`: online SQLite snapshot (`VACUUM INTO`, 45 s, `quick_check` ok), previous source,
  `new-files.txt`, `rollback.sh` (→ `release-92643e2`). Rollback note: older images treat `kind='manual'` rows as curated
  playlists; set `enabled=0` for them first. Pruned dailies 21, 23–26 Nov and tag `release-0ac119f`
  (`PRUNE-MANIFEST-20261127T154537Z.txt`).

## Deployment record — Commons learns what is fun (`92643e2`, 2026-11-26)

- Deployed `f2343b7..92643e2`: fun-aware keep rule (relevance and fun together; dull posts need relevance ≥ line+15
  or 10+ replies), engagement per pick from opens/dwell/links/plays/comments/skips (`/events`), hourly joy sweep
  (priors per kind/community/platform/source, per-source shown/liked/skipped, throttle with Undo), daily taste memo
  plus owner note for the judge, community-relative popularity in the judge input, Meh button. Additive schema:
  `crevent` table, `crpick.opened_at/dwell_ms/engaged`, `crthreadsource.shown/liked/skipped/throttle/throttle_why`.
- All prod copies of changed files matched `f2343b7` before sync. All four application services run
  `watchcraft:release-92643e2` (`sha256:51ac0a633d4b…`), zero restarts; local and public health 200, Compose and
  environment hashes unchanged, no tracebacks. First sweep wrote priors for profiles 2 and 3 and a 12-rule taste memo
  for profile 2; no source throttled. Hit rate starts near 0 (history has no opens; seen-but-untouched counts as a skip).
- Tests: backend 1729 passed, 6 skipped, 1 failed (`test_shared_polling`, venv-only); Commons/Today browser specs 43 passed.
- Backup `20261126-joy-92643e2`: online SQLite snapshot (`VACUUM INTO`, 52 s, `quick_check` ok), previous source,
  `new-files.txt`, `rollback.sh` (→ `release-f2343b7`, removes the three new files; old code ignores the new columns).
  Pruned `20261125-locks-0ac119f` and tag `release-440e71d`; kept `20261125-done-f2343b7`.

## Deployment record — SQLite lock holders, agent stream CPU, Scroll Done (`0ac119f`, `f2343b7`, 2026-11-25)

- `0ac119f` (B-073): taste learning (`prefs.collect`) commits before its model call — it held the write lock
  43–131 s nightly; board hash sweep hashes images before writing; idle Watcher workers skip `BEGIN IMMEDIATE`
  when nothing is due. The `bt.db.locks` log now times from lock acquisition and reports the wait separately, so
  writers that waited 30 s and rolled back no longer look like holders. `docker kill -s USR1 wc-api` dumps all
  thread stacks to the API log.
- `806deba`: the once-a-second agent SSE poll no longer builds per-playlist candidate stats it discarded, and counts
  the YouTube budget in SQL; it was the top non-LLM stack in API samples while the API ran at 200% CPU.
- `f2343b7`: The Scroll has a ✓ Done button (marks seen: leaves the feed, no rating).
- No `database is locked` in the 10 minutes after `0ac119f`; API 40–110% CPU in that window (before: ~200%).
- Tests: backend 1719 passed, 6 skipped, 1 failed (`test_shared_polling`, venv-only). `shorts.spec.ts` 30 passed,
  1 failed (repeat-visits cache test, part of B-077).
- Backups `20261125-locks-0ac119f` (→ `release-440e71d`) and `20261125-done-f2343b7` (→ `release-0ac119f`).
  Removed `20261124-clean-440e71d`, `20261124-playlistbtn-a3f4872`, tags `release-a3f4872`, `release-131753d`.

## Deployment record — Clean tree at `440e71d` (2026-11-24)

- `b0e5277` (board pin tags and disputes) had been deployed from another checkout and never pushed; its 13 files were
  imported from production unchanged as `440e71d`, so the repository and production now hold the same code. After
  this rollout an rsync checksum dry run of `git archive 440e71d` against `/root/compose/watchcraft` (excluding
  `android/`) lists no differences. `DEPLOYED_COMMIT` is `440e71d`.
- All four application services run `watchcraft:release-440e71d` (`sha256:32b005fe8628…`); public health 200,
  Compose and environment hashes unchanged, no tracebacks.
- Tests before rollout: backend 1718 passed, 6 skipped, 1 failed (`test_shared_polling` concurrent pollers, which
  fails only under the B-072 venv workaround). Browser 288 passed; 24 tests fail the same way at `56c728a` (B-077).
- Production at the time logged ~35 `database is locked` errors per 30 min with the API near 200% CPU (B-073).
- Code-only backup `20261124-clean-440e71d` (`rollback.sh` → `release-a3f4872`); kept `20261124-playlistbtn-a3f4872`.
  Removed `20261124-scroll-131753d` and tag `release-464593e`. `picks-before-6185807.json` moved to the clean backup.

## Deployment record — Commons badge/Subs, The Scroll, New playlist (`a5efe66`, `464593e`, `131753d`, `a3f4872`, 2026-11-24)

- Four file-only rollouts on top of `2740136` (prod copies of every changed file matched `HEAD` before rsync):
  - `a5efe66`: a Commons chip with a badge opens the New view (not saved as the mode); the visit clears its badge.
  - `464593e`: Commons "Threads" are called "Subs" in labels and messages (API, code and DB names unchanged).
  - `131753d`: The Scroll keeps the sidebar in desktop mode at widths over 760 px (phones and TV mode stay full
    screen); unmuting carries over to later clips until muted, falling back to muted if the browser refuses sound.
  - `a3f4872`: The Screen shows "＋ New playlist" under the hero once playlists exist (new test file
    `frontend/tests/screen-new-playlist.spec.ts`).
- All four application services run `watchcraft:release-a3f4872` (`sha256:89d28b983d02…`); public health 200,
  Compose and environment hashes unchanged, no tracebacks after each rollout.
- Code-only backups `20261124-playlistbtn-a3f4872` (`rollback.sh` → `release-131753d`, removes the new test) and
  `20261124-scroll-131753d` (`rollback.sh` → `release-464593e`).
- Pruned to those two: removed `boardtags-b0e5277` (incl. its online DB snapshot; nightly `daily-*` remain),
  `newcount-2740136`, `badgenew-a5efe66`, `subs-464593e` and tags `release-b0e5277`, `release-6185807`,
  `release-2740136`, `release-a5efe66`. `picks-before-6185807.json` moved to `20261124-playlistbtn-a3f4872/`.

## Deployment record — Commons new-count on unopened threads (`2740136`, 2026-11-24)

- Deployed on top of prod's `b0e5277` (board tags; not in this checkout): only the 3 files of `56c728a..2740136`
  (`backend/bt/commonroom/api.py`, its test, `frontend/src/lib/hub/overview/loaders.ts`), whose prod copies matched
  `56c728a` before rsync. A thread never opened counts only the last day as new; the overview chip no longer falls
  back to the all-time pick count. No schema change.
- All four application services run `watchcraft:release-2740136` (`sha256:001b85c005a8…`); public health 200,
  Compose and environment hashes unchanged, no tracebacks.
- Code-only backup at `/root/compose/watchcraft-backups/20261124-newcount-2740136` (`rollback.sh` → `release-b0e5277`).
- Pruned to the newest two deploy backups (`newcount-2740136`, `boardtags-b0e5277`): removed `20261124-articles-b31e0f8`,
  `20261124-capture-6185807` and tags `release-b31e0f8`, `release-e4519d3`. `picks-before.json` moved to
  `20261124-boardtags-b0e5277/picks-before-6185807.json`.

## Deployment record — Commons scraps headline-only picks, summaries for every pick (`6185807`, 2026-11-24)

- Deployed `b31e0f8..6185807`: a pick must hold the post itself (own picture or clip, playable YouTube link, article
  text, or text of its own); link posts whose page yields no article are scrapped (pick deleted, candidate rejected,
  saved picks kept, `meta.scrapped`). The article sweep covers every picked post (`meta.captured`), summarises self
  posts too, reads GitHub, Discourse and Stack Exchange pages, retries unreachable pages 3 times, and keeps the
  scheduler on the 2 s cadence while a backlog remains. No schema change.
- All four application services run `watchcraft:release-6185807` (`sha256:5fd83997068…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks. First minutes: 433/3,079 picks
  captured, 31 scrapped.
- Backup at `/root/compose/watchcraft-backups/20261124-capture-6185807` (`rollback.sh` → `release-b31e0f8`), plus
  `picks-before.json` (all `crpick` rows and the picked posts' `crcandidate` statuses) to restore scrapped picks.
- Pruned to the newest two deploy backups (`capture-6185807`, `articles-b31e0f8`): removed `20261124-videofix-e4519d3`
  and the `release-8bde810` tag. `rating-replay-out.jsonl` moved to `20261124-capture-6185807/`.

## Deployment record — Commons judges and summarises whole articles (`b31e0f8`, 2026-11-24)

- Deployed `e4519d3..b31e0f8`: website/feed posts that bring only a teaser get their full article and the article's
  own headline before judging (`bt/commonroom/articles.py`); the judge reads up to 3,000 characters; kept posts get a
  2-4 sentence summary of the complete article (own page or linked article, `hub_summaries` role) shown on cards and
  in the post view, with the full article on demand. Child profiles keep the kid-checked teaser (`meta.teaser`).
  No schema change.
- All four application services run `watchcraft:release-b31e0f8` (`sha256:f60b9db3f743…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks. 9 summaries in the first two minutes;
  the reported safety-coffin post (8786) now has its real headline, the full 7,164-character article and a summary.
- Code-only backup at `/root/compose/watchcraft-backups/20261124-articles-b31e0f8` (`rollback.sh` → `release-e4519d3`).
- Pruned to the newest two deploy backups (`articles-b31e0f8`, `videofix-e4519d3`): removed `20261124-talk-8bde810`
  and the `release-66b833f` tag. `rating-replay-out.jsonl` moved to `20261124-videofix-e4519d3/`.

## Deployment record — Commons video fixes and re-curation (`e4519d3`, 2026-11-24)

- Deployed `8bde810..e4519d3`: a v.redd.it playlist Reddit refuses (403) falls back to the plain CMAF/DASH video
  and audio files; the video sweep covers every picked post with a video; YouTube links get a click-to-play
  youtube-nocookie player in the post view and a badge on cards. No schema change.
- All four application services run `watchcraft:release-e4519d3` (`sha256:8c4595916963…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks.
- Re-curation for profile 2 (user-approved): cleared `video_failed` on 1 post; hid 122 unsaved picks from the last
  7 days that the T-139 aggregator rule now rejects (radwebhosting, ossalt.com, awesome.ecosyste.ms, feedspot;
  reversible: `crpick.hidden`, `hidden_at` set); queued a source expedition and an immediate run for threads 1, 2, 4.
- Code-only backup at `/root/compose/watchcraft-backups/20261124-videofix-e4519d3` (`rollback.sh` → `release-8bde810`).
- Pruned to the newest two deploy backups (`videofix-e4519d3`, `talk-8bde810`): removed `20261124-videos-66b833f`
  and the `release-697e522` tag. `rating-replay-out.jsonl` moved to `20261124-talk-8bde810/`.

## Deployment record — Commons favours posts with conversations (`8bde810`, 2026-11-24)

- Deployed `66b833f..8bde810` (backend only, T-139): discovery puts discussion platforms first (HN and Lobsters
  now suggestible, Lemmy twins guessed for subreddits); zero-engagement aggregator/promo posts never reach the judge;
  replies give up to +8 over the keep line and nudge Today/Hot; Top needs a reply or 5+ votes. No schema change.
- All four application services run `watchcraft:release-8bde810` (`sha256:b989adcb538b…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks. Profile 2: Top 28 posts, 17 with
  replies; Today 15, 2 with replies (Today fills from new picks as threads run).
- Code-only backup at `/root/compose/watchcraft-backups/20261124-talk-8bde810` (`rollback.sh` → `release-66b833f`).
- Pruned to the newest two deploy backups (`talk-8bde810`, `videos-66b833f`): removed `20261124-postview-697e522`
  and the `release-fedd38f` tag. `rating-replay-out.jsonl` moved to `20261124-videos-66b833f/`.

## Deployment record — Commons post videos (`66b833f`, 2026-11-24)

- Deployed `697e522..66b833f`: scraped pages' og:video streams (v.redd.it via Reddit mirrors, Bluesky HLS) and
  direct video files become the post's video; each picked post's video is saved as a local faststart mp4 in
  `data/commonroom-media/` (best up to 720p with sound, at most 5 min / 60 MB, one per scheduler pass) and served
  with byte ranges; cards loop it silently, the post view plays it with sound. No schema change.
- All four application services run `watchcraft:release-66b833f` (`sha256:fe2679c6e1e2…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks. 40 picked posts carry a video;
  5 saved (68 MB) in the first two minutes. Watch disk use of `commonroom-media` (V-099).
- Code-only backup at `/root/compose/watchcraft-backups/20261124-videos-66b833f` (`rollback.sh` → `release-697e522`).
- Pruned to the newest two deploy backups (`videos-66b833f`, `postview-697e522`): removed `20261124-comments-fedd38f`
  and the `release-86429e8` tag. `rating-replay-out.jsonl` moved to `20261124-postview-697e522/`.

## Deployment record — Commons pictures, Reddit-mirror threads, post view (`697e522`, 2026-11-24)

- Deployed `fedd38f..697e522`: scraped pages, RSS entries and forum topics get their own page's share picture
  (Reddit previews upgraded to full size, site logos skipped); Reddit-mirror posts (reddclips.com) link their Reddit
  thread, take author and votes from the mirror, and read Reddit comments once Reddit API keys are set (none on prod;
  anonymous Reddit reads stay blocked, B-062); the post view was redesigned. No schema change.
- All four application services run `watchcraft:release-697e522` (`sha256:c1f92ab76c5a…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks; 15 posts gained pictures in the first
  90 s, the reported Scrabble post now has its full i.redd.it picture, author and 16,600 votes.
- Code-only backup at `/root/compose/watchcraft-backups/20261124-postview-697e522` (`rollback.sh` → `release-fedd38f`).
- Pruned to the newest two deploy backups (`postview-697e522`, `comments-fedd38f`): removed `20261124-livefix-86429e8`
  and the `release-f98b183` tag. `rating-replay-out.jsonl` moved to `20261124-comments-fedd38f/`.

## Deployment record — Commons comments always loaded (`fedd38f`, 2026-11-24)

- Deployed `86429e8..fedd38f`: the sweep keeps comments current for every picked post on a platform with comments
  (hourly under two days old, six-hourly up to a week, only when the count moved; 8 posts a tick); opening a post
  serves the stored tree at once (live fetch only when nothing is stored, or on Refresh); the post view loads
  comments without a button, sorts Best/New, tags the OP and folds long threads. No schema change.
- All four application services run `watchcraft:release-fedd38f` (`sha256:b045b14b53fa…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks; 20 trees refreshed in the first minute.
- Code-only backup at `/root/compose/watchcraft-backups/20261124-comments-fedd38f` (`rollback.sh` → `release-86429e8`).
- Pruned to the newest two deploy backups (`comments-fedd38f`, `livefix-86429e8`): removed `20261124-commons-f98b183`
  (its DB snapshot; the nightly `daily-20261124T023013Z` copy predates f98b183) and the `release-3240775` tag.
  `rating-replay-out.jsonl` moved to `20261124-livefix-86429e8/`.

## Deployment record — Commons badges, comment refetch, fun/kind re-judge (`86429e8`, 2026-11-24)

- Deployed `f98b183..86429e8` (backend only), after reviewing profile H's live Commons feed: hot/rising need real
  engagement (no badge for downvoted posts) and cut-offs use posts published in the last two days; comments of
  picked posts are refetched when empty or grown (2 h backoff); last week's picks without fun/kind are re-judged one
  batch a minute (score and status untouched). Additive schema: `crcomments.count`, `crcomments.checked_at`.
- All four application services run `watchcraft:release-86429e8` (`sha256:fd167729b581…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks after rollout.
- Code-only backup at `/root/compose/watchcraft-backups/20261124-livefix-86429e8`: previous source, `rollback.sh`
  (back to `release-f98b183`); DB snapshot from the same day in `20261124-commons-f98b183`.
- Pruned to the newest two deploy backups (`livefix-86429e8`, `commons-f98b183`): removed `20261122-sidebar-3240775`
  and the `release-9067770` tag. `rating-replay-out.jsonl` moved to `20261124-commons-f98b183/`.

## Deployment record — The Commons fun redesign (`f98b183`, 2026-11-24)

- Deployed `3240775..f98b183`: the judge scores fun and kind and lets delightful near-misses in as wildcards;
  cards show top replies, "Also on" chips for the same link elsewhere and hot/rising/fresh badges; Today, Hot, New,
  Top and Saved views with kind chips; Commons votes feed curator knowledge. Additive schema: `crpick.fun`,
  `crpick.kind`, `crpick.wildcard`, `crpost.link_key` (+ `ix_crpost_link_key`); link keys backfill 500 per tick.
- All four application services run `watchcraft:release-f98b183` (`sha256:44ce3e750baa…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks after rollout. Every feed mode answered
  on real data (profile 2: Today 15 with end card, Hot 30 all badged).
- Backup at `/root/compose/watchcraft-backups/20261124-commons-f98b183`: online SQLite snapshot (`quick_check` ok),
  previous source, `rollback.sh` (back to `release-3240775`; old code ignores the new columns).
- Pruned to the newest two deploy backups (`commons-f98b183`, `sidebar-3240775`): removed `20261122-hero-9067770`
  and the `release-2c2bd87` tag. `rating-replay-out.jsonl` moved to `20261122-sidebar-3240775/`.

## Deployment record — Sidebar logo fills the sidebar (`3240775`, 2026-11-22)

- Deployed `9067770..3240775` (frontend only): the expanded sidebar and the TV drawer show the Hub logo at full
  sidebar width with "The Hub" and its subtitle over it; the collapsed sidebar is unchanged. No schema change.
- All four application services run `watchcraft:release-3240775` (`sha256:f176737f6ac4…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged.
- Code-only backup at `/root/compose/watchcraft-backups/20261122-sidebar-3240775`: previous source,
  `rollback.sh` (back to `release-9067770`).
- Pruned to the newest two deploy backups (`sidebar-3240775`, `hero-9067770`): removed `20261122-logo-2c2bd87`
  and the `release-e5b3153` tag. `rating-replay-out.jsonl` moved to `20261122-hero-9067770/`.

## Deployment record — Large logo on sign-in and Front Page (`9067770`, 2026-11-22)

- Deployed `2c2bd87..9067770` (frontend only): the sign-in card and the Front Page masthead show the Hub logo
  large with the title and subtitle over it. The obsolete hexagon sources (`1296e44`) were removed from the prod
  tree too. No schema change.
- All four application services run `watchcraft:release-9067770` (`sha256:a5a71273e49e…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, served CSS has the new styles.
- Code-only backup at `/root/compose/watchcraft-backups/20261122-hero-9067770`: previous source including the
  deleted files (`deleted-files.txt`), `rollback.sh` (back to `release-2c2bd87`).
- Pruned to the newest two deploy backups (`hero-9067770`, `logo-2c2bd87`): removed `20261122-spotfix-e5b3153`
  (its online DB snapshot; nightly `daily-*` backups remain) and the `release-6e0d239` tag.
  `rating-replay-out.jsonl` moved to `20261122-logo-2c2bd87/`.

## Deployment record — Cleaned Hub logo (`2c2bd87`, 2026-11-22)

- Deployed `e5b3153..2c2bd87` (frontend only): new Hub logo artwork for the site logo, favicon and PWA icons.
  Android launcher icons changed in the same commit; they ship with the next APK. No schema change.
- All four application services run `watchcraft:release-2c2bd87` (`sha256:433193ac63a5…`) with zero restarts;
  public health 200, served `logo.png` matches the commit, Compose and environment hashes unchanged.
- Code-only backup at `/root/compose/watchcraft-backups/20261122-logo-2c2bd87`: previous source, `new-files.txt`,
  `rollback.sh` (back to `release-e5b3153`). The newest DB snapshot is in `20261122-spotfix-e5b3153`.
- Pruned to the newest two deploy backups (`logo-2c2bd87`, `spotfix-e5b3153`): removed
  `20261122-rating-6e0d239` (its `rating-replay-out.jsonl` moved to `20261122-spotfix-e5b3153/`) and the
  `release-35da711` tag.

## Deployment record — Board curator spot-check fixes (`e5b3153`, 2026-11-22)

- Deployed `6e0d239..e5b3153`: AI-generated pictures are vetoed on boards that reject AI; one failing search query
  no longer aborts a run with candidates; failed knowledge weave batches retry in pieces of five and over-long
  model statements are shortened (Ria's board lessons had been stuck for six nights). No schema change.
- All four application services run `watchcraft:release-e5b3153` (`sha256:1f0b70b39ba1…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks after rollout.
- Backup at `/root/compose/watchcraft-backups/20261122-spotfix-e5b3153`: online SQLite snapshot (`quick_check` ok),
  previous source, `rollback.sh` (back to `release-6e0d239`).
- Pruned to the newest two deploy backups (`spotfix-e5b3153`, `rating-6e0d239`): removed
  `20261122-brief-absorb-35da711` (its rating replay results moved to `20261122-rating-6e0d239/`) and the
  `release-efb4679` tag.

## Deployment record — Board preference rater (`6e0d239`, 2026-11-22)

- Deployed `35da711..6e0d239`. The vision model rates each board candidate against a structured taste profile
  (subject fit, appeal to this owner, quality, matched more/less items, hard violations); code combines the rating
  into the keep score (`RATE` in `moodboards.py`; `PREFERENCE_RATING = False` reverts to the older judge).
- Calibration: `scripts/board_rating_replay.py` on a snapshot copy, 128 owner-reviewed pictures over 4 boards:
  kept 35/41 approved and dropped 52/87 rejected, against 33/41 and 44/87 for the older judge. Raw results in
  `20261122-rating-6e0d239/rating-replay-out.jsonl`; the snapshot copy was deleted.
- Schema: additive column `moodverdict.rating`.
- All four application services run `watchcraft:release-6e0d239` (`sha256:87ca68f42967…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged, no tracebacks after rollout.
- Backup at `/root/compose/watchcraft-backups/20261122-rating-6e0d239`: online SQLite snapshot (`quick_check` ok),
  previous source, `new-files.txt`, `rollback.sh` (back to `release-35da711`).
- Pruned to the newest two deploy backups (`rating-6e0d239`, `brief-absorb-35da711`): removed
  `20261122-board-learning-efb4679` and its `rollback-20261122-board-*` tags.

## Deployment record — Brief absorbs learned board items (`35da711`, 2026-11-22)

- Deployed `efb4679..35da711`. Compiling a board brief folds that board's own learned items into it and removes
  them from the learned list (one knowledge version, cause `brief`); flagged, shared and mid-compile edits stay.
- Schema: additive column `moodboardbrief.absorbed`.
- All four application services run `watchcraft:release-35da711` (`sha256:9301e3ee34e9…`) with zero restarts;
  public health 200, Compose and environment hashes unchanged.
- Backup at `/root/compose/watchcraft-backups/20261122-brief-absorb-35da711`: online SQLite snapshot
  (`quick_check` ok), previous source, `rollback.sh` (back to `release-efb4679`).
- Pruned to the newest two deploy backups (`brief-absorb-35da711`, `board-learning-efb4679`): removed
  `20261120-screen-scroll-04fd5b6` and the `release-04fd5b6` tag.

## Deployment record — Board learning overview and image limit fix (`efb4679`, 2026-11-22)

- Deployed `04fd5b6..efb4679`. Hidden pins no longer count toward the 1,000-image limit (older hidden pictures are
  trimmed to 200 per board). New `/boards/learned` page per board: learned items, editable curator brief with
  "Refine master prompt now", correction chat, reviews with undo. The nightly pass refreshes changed briefs.
- Schema: two new tables (`moodboardbrief`, `moodboardchat`); old code ignores them.
- All four application services run `watchcraft:release-efb4679` (`sha256:bc2871c56858…`) with zero restarts;
  public health 200, served UI contains the new page, Compose and environment hashes unchanged.
- Backup at `/root/compose/watchcraft-backups/20261122-board-learning-efb4679`: online SQLite snapshot
  (`quick_check` ok), previous source, `new-files.txt`, `rollback.sh` with the previous service images.
- Pruned to the newest two deploy backups (`board-learning-efb4679`, `screen-scroll-04fd5b6`): removed
  `20261120-scroll-3f529ff`.

## Deployment record — The Screen keeps scroll position on Back (`04fd5b6`, 2026-11-20)

- Deployed `3f529ff..04fd5b6` (frontend only). Home and category pages keep the rows they last showed; a Back
  visit (browser or player Back, also after autoplay) renders them at once, so the scroll position restores in
  place. Mouse, touch and wheel cancel the nav engine's late focus restore. `d51d2bc`'s retry loop is gone.
- `screen-scroll-restore.spec.ts` (desktop via player Back, phone, category page) fails on the old code and passes.
  Full e2e: the remaining failures also fail on clean `d51d2bc` (27) or pass when rerun alone (5).
- All four application services run `watchcraft:release-04fd5b6` (`sha256:eea79e5df909…`) with zero restarts;
  public health 200, served UI contains the new chunk, Compose and environment hashes unchanged.
- Backup at `/root/compose/watchcraft-backups/20261120-screen-scroll-04fd5b6`: online SQLite snapshot
  (`quick_check` ok), previous source, `rollback.sh` with the previous service images. No schema change.
- Pruned to the newest two deploy backups (`screen-scroll-04fd5b6`, `scroll-3f529ff`): removed the eleven
  `20261119-*` dirs and `20261120-prepared-front-page-8594dbb` plus 32 older `watchcraft:rollback-*` tags
  (`PRUNE-MANIFEST-20261120T165049Z.txt`).

## Deployment record — The Scroll playback controls (`3f529ff`, 2026-11-20)

- Tap reveals the description and playback controls together. Four seconds of inactivity hides them.
  Playback controls include seek, previous and next clip, and a CC toggle that carries across clips.
  Settings → Player has a dedicated autoplay-next switch, enabled by default.
- All 34 focused browser tests and the backend autoplay settings test passed. Public health, Scroll,
  and Player Settings returned 200. The live settings resolver returned the Scroll autoplay default.
- All four application containers run the release image with zero restarts. SQLite snapshot passed
  `quick_check`, and Compose and environment file hashes matched before and after rollout.
- Backup and source/image rollback are at
  `/root/compose/watchcraft-backups/20261120-scroll-3f529ff`. No schema change.

## Deployment record — Background-prepared Front Page (`8594dbb`, 2026-11-20)

- A dedicated background loop refreshes editions and overviews every five minutes and schedules preparation on a
  cache miss. The Front Page reads the stored headline and intro and hydrates its visible entries. A recent previous
  edition can show while today's is prepared. Profile visibility checks and delivery accounting still apply.
- 101 focused backend tests and 17 Front Page browser tests passed. Both candidate-image prepared-path
  regressions passed. The live prepared headline handler returned an edition with a saved intro in 13 ms.
- Code and image rollback are at `/root/compose/watchcraft-backups/20261120-prepared-front-page-8594dbb`.
  No schema change.

## Deployment record — Marquee trailers and title details (`aa719dd`, 2026-11-19)

- Movie details show **Play Trailer** when Jellyfin exposes a playable local trailer or a supported YouTube
  trailer. Movie and episode details include available cast, crew, age ratings, dates, studios, and media
  information. The episode list retains Play and has a separate Details link.
- 12 Jellyfin backend tests and the Marquee browser test passed. The live linked Jellyfin smoke test
  returned a playable trailer link, 19 people on a sample movie, and an episode detail response. Production
  health passed. End-user playback acceptance is V-087.
- Code and image rollback are at `/root/compose/watchcraft-backups/20261119-marquee-details-aa719dd`.
  No schema change.

## Deployment record — Watcher check details and manual retry (`de7d6ce`, 2026-11-19)

- Active watches can queue an immediate check, subject to the existing run lease, provider backoff, and a short
  manual cooldown. The expandable report shows saved source samples and model evidence decisions when available.
- Added the `watchobservation` table. The verified online SQLite snapshot and code/image rollback are at
  `/root/compose/watchcraft-backups/20261119-watcher-details-de7d6ce`. The previous release ignores the added table.
- 39 focused backend tests and both Watcher browser tests passed. A disposable production candidate verified
  manual retry, stored evidence, and reasons. The production table, API, compiled UI, and service health passed.

## Deployment record — Watcher retry behavior (`545845c`, 2026-11-19)

- A watch gets one early retry after a transient failure, then returns to its configured cadence if the
  failure persists. Upstream backoff is honored. A failed run preserves its observation checkpoint and
  reports whether search or AI review failed without exposing upstream error text.
- 38 focused tests passed. The production candidate simulated an upstream timeout and verified a short
  retry, recovery, and unchanged notification history. Production service health and ntfy configuration passed.
- Code and image rollback are at `/root/compose/watchcraft-backups/20261119-watcher-retry-545845c`.

## Deployment record — Mobile Settings navigation (`896aa06`, 2026-11-19)

- Replaced the phone-width and Android Settings strip with a grouped section picker. **Notifications**
  includes Watcher app pairing and test controls plus server alert channels for admins. The existing
  Android app and legacy Settings links work with the consolidated page.
- Phone-width and Watcher browser tests, frontend build, and production health checks passed.
  Code and image rollback are at `/root/compose/watchcraft-backups/20261119-mobile-settings-896aa06`.

## Deployment record — Watcher notification settings (`7990aa7`, 2026-11-19)

- Moved Android pairing, disconnect controls, and the test notification into **Settings → Watcher notifications**.
  Test alerts remain available for the Front Page banner and route back to Settings. The Watcher update list
  shows updates from watches. Android 0.1.21 supports pairing and device controls from the new Settings tab.
- Backend and browser tests passed. The candidate verified test-event filtering and the live rollout confirmed
  the Settings asset, shared ntfy configuration, and service health. No schema change.
- Code and image rollback are at `/root/compose/watchcraft-backups/20261119-watcher-settings-7990aa7`.

## Deployment record — Watcher Android ntfy transport (`58366c6`, 2026-11-19)

- The production Hub now publishes generic Watcher notifications to `https://ntfy.tdgs.org`, the same
  origin used by Couples Game. WatchCraft provisions separate profile-owned topics. Android 0.1.20 uses
  a native foreground listener; connection capabilities are encrypted at rest on the phone.
- The production candidate paired a disposable profile, sent a test update through the shared ntfy
  endpoint, read it back, and revoked the pairing. The live endpoint, pairing UI, and all four
  WatchCraft services passed post-deploy checks. The existing Watcher schema is unchanged.
- Code, image, and environment rollback are at
  `/root/compose/watchcraft-backups/20261119-watcher-ntfy-58366c6`. Physical-device sleep and restart
  delivery are tracked in V-086.

## Deployment record — Watcher test notification (`9d354f8`, 2026-11-19)

- Added **Send test notification** under The Watcher updates. It creates a profile-owned update and goes through
  the same Front Page banner and Android push queue as regular matches. Android push requires Firebase setup.
- The backend and browser tests passed, and the production candidate created, listed, and marked a test update
  read in a disposable database. The live endpoint, UI asset, and service health passed after rollout.
- Code and image rollback is available at `/root/compose/watchcraft-backups/20261119-watcher-test-9d354f8`.
  The feature uses the existing Watcher tables.

## Deployment record — The Watcher (`b3376c2`, 2026-11-19)

- Deployed `2de0a7d..b3376c2` from `codex/android-app`. The Watcher saves profile-owned page, feed, release, and
  search checks on a recurring schedule, with unread updates in the Front Page banner.
- Backup at `/root/compose/watchcraft-backups/20261119-watcher-b3376c2` includes a verified online SQLite snapshot,
  previous source, config hashes, and `rollback.sh` with the previous service images. Deployment kept the production
  configuration and sidecars in place. The schema change adds the three Watcher tables.
- Tested the built image against the live GitHub CLI release source with a disposable database on the production host.
  Verified the custom schedule, first-check baseline, later findings, read action, and deletion. Production health,
  authenticated-route protection, Watcher routes, schema, and compiled UI passed. All four application services ran
  `sha256:e273d50093ca…` with zero restarts.
- Android CI passed signed APK assembly, unit tests, and release lint. The production API has no Firebase project
  configured. Background push acceptance is tracked in the vault as V-086.

- Follow-up `ce9d0d0` registered both Watcher AI tasks in model routing. The rollout reused the original DB snapshot
  and has a code/image rollback at `/root/compose/watchcraft-backups/20261119-watcher-ce9d0d0`. Production
  returned a two-condition release plan from the routed model. All four services ran `sha256:0246fa0883fc…`
  with zero restarts. The focused backend rerun passed all 36 cases after this change.

## Deployment record — Front Page best-of mosaic, jump bar, Commons always on (`e248cc1`, 2026-11-19)

- "The best of everything" mosaic (top pick of each page, lead excluded), sticky jump bar, page-coloured shelves with a
  featured first card, video lengths, square mix covers; The Commons always shows its best posts (new first, then the
  deep pool) and cards open `/common-room?post=<post id>` (new deep link on the Commons page); The Dispatch shows the
  latest issue's opening text. Fixed: the global `[data-area='hub'] .reading` style capped reading shelves. Frontend
  only; no schema or `android/` change.
- Before deploying: prod ran unpushed `b015e30`; its 12 files were imported as `da758fb` (see repair note above) and
  checksums of the 6 changed files matched prod before rsync.
- Code-only backup `/root/compose/watchcraft-backups/20261119-bestof-e248cc1` (previous source, config hashes,
  `rollback.sh` → `watchcraft:rollback-20261119-bestof-*`; DB backup is `20261119-mood-b015e30`). rsync (checksum) of
  the 7 files of `da758fb..e248cc1` (one new).
- Pruned to the newest two deploy backups (`bestof-e248cc1`, `mood-b015e30`): removed `20261118-jukebox-b7a3b7b`,
  `20261119-back-ead9e53` and their rollback images (~13 GB).
- All four `wc-*` on `sha256:919f7f7f…`, zero restarts, no tracebacks, health 200; sidecars untouched; served bundle has
  the mosaic.

## Repo repair — Mood Board deploy `b015e30` (2026-11-19)

- Prod ran `b015e30` (backup `20261119-mood-b015e30`), never pushed and without a record here. Its 12 changed
  source files (board curator/quality, mood boards, knowledge cleanup/collect/weave, Boards page, `board_audit.py`,
  tests) were imported from prod as-is. The Jukebox and Commons records lost in the `d6b9fa6` import are restored below.

## Deployment record — Android back keeps list position, dialog X, meme Find sources (`ead9e53`, 2026-11-19)

- Repo repair: prod ran `b7a3b7b`, but `b9bda0c`, `35bcc52`, `9fe5567`, `d68e6eb`, `21fb933` and `b7a3b7b` were never pushed
  from the clone that deployed them. `d6b9fa6` imports that prod tree (non-`android/`, minus ops-only
  `compose.host.yaml` and `scripts/backup_*.sh`) on top of `584003a`; merged into `codex/android-app` as `20c8886`.
  The original hashes no longer exist in git; `d6b9fa6` matches what prod ran.
- `7c15b84`/`f13a1e3`/`ead9e53`: Android app back (0.1.18, `android-v0.1.18`) first calls `window.watchcraftBack()`,
  which closes the top dialog (Commons post, Boards image viewer, meme detail, any `Modal`) and keeps the list in
  place; back from an open board restores the board overview scroll. Every `Modal` has a small X ("Close dialog").
  `358952f`/`72afa15`: Meme Tracker "Find sources" (new LLM task `meme_sources`), Reddit reads through API keys when set.
  No schema change.
- Backup `/root/compose/watchcraft-backups/20261119-back-ead9e53` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261119-back-*`). rsync (checksum) of the 13
  non-`android/` files of `d6b9fa6..ead9e53` (2 new). Pruned `daily-20261117T023043Z`, `daily-20261118T023111Z`
  (`PRUNE-MANIFEST-20261119T085042Z.txt`).
- All four `wc-*` run `sha256:3503431e…`, zero restarts, no tracebacks; health 200; served bundle has
  `watchcraftBack` and the dialog X. Sidecars untouched.

## Deployment record — Jukebox fresh-URL skips, lyrics on by default (`b7a3b7b`, 2026-11-18)

- Cause of Jukebox skips: googlevideo answers 403 for ~5-8 s after a stream URL is minted (TVHTML5; measured on
  prod 403 at 0-4 s, 206 from 8 s). The manifest's per-format checks ran at once, cached the refusals and
  re-extracted into a new fresh window -> "no DASH formats" 404 -> progressive fallback or skip; the next-track
  prefetch poisoned the check cache for the real play. Now failed checks are not cached and a refused
  manifest/fallback waits out `streams.URL_SETTLE_S` (10 s) before retrying. Lyrics overlay on by default,
  choice remembered per browser.
- Backup `/root/compose/watchcraft-backups/20261118-jukebox-b7a3b7b` (DB via `VACUUM INTO`, 38 s, quick_check ok;
  `.backup` on the live DB kept restarting for an hour), previous source, `rollback.sh` ->
  `watchcraft:rollback-20261118-jukebox-*`. rsync (checksum) of the 6 files of `ecfdbe0..b7a3b7b`.
- Pruned to the newest two deploy backups (`jukebox-b7a3b7b`, `commons-d68e6eb`): removed `browser-9fe5567` and its
  rollback images.
- All four `wc-*` on `sha256:76b7d9e4…`, zero restarts, health 200. Cold manifests for three tracks that had failed
  now return 200 in ~13 s (prefetched next tracks are already settled).

## Deployment record — Commons source expedition (`d68e6eb`, `21fb933`, 2026-11-18)

- `d68e6eb`: Common Room threads send a source expedition (library → model-named platform communities and RSS
  feeds → up to 3 web rounds; Discourse/feeds/scraped listings, browser fallback); new `rss`/`web` adapters;
  keyless Reddit hot/top rungs, exhausted ladders re-arm after 3 days, failing sources retried daily, host pauses
  not failures, skipped posts judged once more, cross-thread borrowing. New table `crsourcehunt`, additive columns on
  `crthread`/`crsource`/`crthreadsource`/`crcandidate`. `21fb933`: one refusal skips that platform for the hunt;
  mixed-case Lemmy links.
- Backup `/root/compose/watchcraft-backups/20261118-commons-d68e6eb` (online DB quick_check ok, config hashes,
  previous source incl. `discover.py`, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261118-commons-*`;
  covers both commits, old code ignores the new table/columns). rsync (checksum) of the 33 non-`android/` files of
  `9fe5567..d68e6eb`, `discover.py` removed; then `expedition.py` + its test for `21fb933`.
- Pruned deploy backups to the newest two (`20261118-browser-9fe5567`, `20261118-commons-d68e6eb`) and their
  rollback images; manifest `PRUNE-MANIFEST-20261118T125035Z.txt`, ~33 GB freed on `/mnt/nvme_data`.
- All four `wc-*` on `sha256:0815e0a7…`, zero restarts, no tracebacks, health 200, DB quick_check ok. Both threads'
  expeditions ran: Local AI 0 → 10 sources (5 rss, 4 web, 1 lemmy), Homelab +10 (lemmy, mastodon, devto, web);
  183 picks and 1,754 posts fetched in the 2 h after deploy. Reddit refuses every anonymous read from this host
  (404/429) — B-062.

## Deployment record — model routing, tenacious source curator, browser sidecar (`35bcc52`, `9fe5567`, 2026-11-18)

- `35bcc52`: every LLM call names a task (`llm.TASKS`); Settings → AI → "Where each request goes" sets worker or
  judge per task in `setting.llm.routes`. Unset = worker, except video verdicts, memory audits, inference review,
  Front Page re-check and knowledge chat (judge). Calls that silently used the judge before (video planning,
  reports/briefings, playlist brief, meme explain, curator setup, lessons, memory compaction) now use the worker.
- `9fe5567`: source curator tries library → model-named platforms (subreddits, Commons categories, Giphy/Tenor/
  Flickr/Tumblr/Bluesky/Mastodon searches) → up to 3 web rounds that learn from failures; blocked or JavaScript sites
  open in the browser sidecar (recipes `via: browser`). Optional `giphy_api_key` / `tenor_api_key` in Mood Board
  sources (none set yet). New compose services `wc-browser` (Chromium, no volume, internal networks only) and
  `wc-egress` (Squid, public 80/443 only); `wc-api` joined `watchcraft_browser-ctl`. See `docs/SECURITY.md`.
- Backup `/root/compose/watchcraft-backups/20261118-browser-9fe5567` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261118-browser-*`; it also removes the
  two sidecar containers and networks). rsync (checksum) of the 51 non-`android/` files of `072998f..9fe5567`.
- All four `wc-*` app containers on `sha256:d41cb7f0…`, sidecars healthy, zero restarts, no tracebacks, health 200.
  From `wc-api`: Pixabay renders (201 images); LAN, nip.io-to-LAN and metadata URLs refused. From `wc-browser`:
  direct LAN and internet fail; `wc-api` is reachable directly (documented residual).

## Deployment record — Board source curator and Find sources (`b9bda0c`, 2026-11-18)

- New boards queue a `MoodSourceHunt`; each board's **Find sources** dialog re-runs it. The curator plans web
  searches (LLM), triages hits, derives declarative recipes (`board_recipes`: site search, gallery, feed, subreddit),
  keeps those whose vision sample fits and saves them to the shared `MoodSite` library linked by `MoodBoardSource`.
  Board runs fetch up to 3 linked sources first; 5 failed fetches mark a recipe broken. Scheduler
  `board_curator.scheduler` in the API lifespan. Additive tables only: `moodsite`, `moodboardsource`, `moodsourcehunt`.
- Backup `/root/compose/watchcraft-backups/20261118-sources-b9bda0c` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261118-sources-*`). rsync (checksum) of the
  12 non-`android/` files of `c607db4..b9bda0c` (4 new). Rollback leaves the new tables; old code ignores them.
- All four `wc-*` run `sha256:506371b3…`, zero restarts, no tracebacks; health 200; new tables present; served bundle
  has the Find sources dialog. Existing boards have no sources until someone runs Find sources; not yet tried against
  live SearXNG/LLM.

## Deployment record — Front Page card shelves, pre-built overview and previews (`9fcc6e8`, `c607db4`, 2026-11-18)

- User feedback on `d0073a7`: picture-only tiles were unreadable and slow. Each page is now a shelf of cards with
  picture, title, summary (archived AI summary, else source summary) and source, plus all sub-category chips.
- The hub scheduler (`frontpage.tick`, every 5 min) pre-builds each profile's overview into
  `setting.frontpage_overview:<pid>` and 480 px WebP previews (800 px for the lead) in `data/item-previews/`
  (`c607db4` moved them out of the video thumbnail cache `data/thumbs`). `/hub/items/{id}/assets/image?w=` serves
  previews `private, max-age=86400`, `Vary: X-Profile-Id`; full captures unchanged (`no-store`). Children always get
  a live overview build. The browser keeps the last overview per profile (`wc-frontpage:<pid>`). The Scroll panel no
  longer requests shorts without a feed (400). No schema or `android/` change.
- Code-only backup `/root/compose/watchcraft-backups/20261118-shelves-9fcc6e8` (previous source, config hashes,
  `rollback.sh` → `watchcraft:rollback-20261118-shelves-*`; DB backup is `20261118-overview-d0073a7` from earlier
  today). Rollback also: `rm -rf data/item-previews` (optional, cache only).
- All four `wc-*` run `sha256:65310a11…`, zero restarts, no tracebacks. Snapshots exist for all 6 profiles; 50
  previews, 1.1 MB (a 124 KB capture → 15 KB preview); profile 2 overview served from a snapshot 11 s old.

## Deployment record — Front Page "Where to next" overview (`d0073a7`, 2026-11-18)

- Today shows the lead beside the masthead, then one panel per Hub page: cover picture, thumbnail strip, unread
  backlog with "+N today" and sub-category chips linking to the filtered page. New `GET /api/hub/today/overview`
  (front_page gate, child-allowed route, per-page parental switches, kid-safe ids); other pages use their own
  APIs. The Wire accepts `?topic=`. `WhatsNew.svelte` removed. No schema or `android/` change.
- Backup `/root/compose/watchcraft-backups/20261118-overview-d0073a7` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261118-overview-*`). rsync (checksum)
  of the 12 non-`android/` files of `2194e30..d0073a7` (3 new), `WhatsNew.svelte` deleted. No pruning.
- All four `wc-*` run `sha256:fd025042…`, zero restarts, no tracebacks; health 200; served bundle has the overview.
  Overview per profile 0.00–0.59 s (profile 2: wire 398, finds 2539, memes 1087 waiting, all with pictures);
  children get only switched-on pages.

## Deployment record — curator refills lists pinned "full" by old failures (`de3f9a0`, 2026-11-17)

- B-082: the curator idled with "All queues are full" while profile H lists held far fewer playable videos than
  their target (Liked Videos 78/200, Old Watch Later 78/200, Old watch-later-list 51/100, Black hat hacker fun
  118/150). Late-October evictions (never re-queued) and failed captions counted against the target+headroom refill
  ceiling forever. Failures accepted over 7 days ago (`FAILURE_SETTLE`) no longer hold a ceiling slot; recent ones
  still do. Read-only dry run on prod: deficits 0 -> 122/122/49/32 (+4 on Liked). No schema or `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-curator-de3f9a0` (online DB quick_check ok, config hashes,
  previous source, `rollback.sh` -> `watchcraft:rollback-20261117-curator-*`). rsync (checksum) of the 3 changed
  non-`android/` files of `24869ac..de3f9a0`. Pruned `20261117-parental-9405dcb` and its rollback tags.
- All four `wc-*` run `sha256:ec48550f…`, zero restarts; health 200; curator started and working.

## Deployment record — Play on for Marquee titles across accounts (`24869ac`, 2026-11-17)

- Screens signed in to another account (the shared `tv` account on "Media center") failed Marquee casts with
  "Playback could not start": the receiver could not switch to the sender's profile. Jellyfin commands now carry a
  signed 6 h cast grant (`bt/jellyfin/cast.py`, salt `jellyfin-cast`, delivered only in the receiver's heartbeat);
  `require_jellyfin` and the parental gate act as the grant's profile on `/api/jellyfin/*`. The player sends the
  `X-Cast-Grant` header while open and drops it on leave. YouTube casts from another account now play on the
  screen's own profile (no playlist context). No schema or `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-cast-24869ac` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-cast-*`). rsync (checksum) of the
  10 non-`android/` files of `13343e2..24869ac` (one new). Pruned `20261117-rails-21835db` and its rollback tags
  (`PRUNE-MANIFEST-20261117T194819Z.txt`).
- All four `wc-*` run `sha256:0d359275…`, zero restarts, no tracebacks; health 200; served bundle sends the grant.

## Deployment record — Marquee library age/genre filters, back keeps place (`13343e2`, 2026-11-17)

- Library pages get Age (3/7/10/13/16, steps that exist in the library) and Genre filter rows. Ages map the
  library's own rating strings (`jf.rating_age`; US PG = 8, FSK/number ratings use the number, unrated excluded) to
  an `officialRatings` list; new `GET /api/jellyfin/filters` reads `/Items/Filters`. Going back from a title
  restores the loaded list, filters and scroll spot (in-memory, per history entry). No schema or `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-marquee-13343e2` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-marquee-*`). rsync (checksum) of
  the 7 non-`android/` files of `9405dcb..13343e2` (one new). Pruned `20261117-collector-81334bb` and its rollback
  tags (`PRUNE-MANIFEST-20261117T192938Z.txt`).
- All four `wc-*` run `sha256:1c047fe0…`, zero restarts, no tracebacks; health 200; served bundle has the age filter.

## Deployment record — parental controls (`9405dcb`, 2026-11-17)

- Per child switches for each page and action (`bt/parental.py`; `profile.parental` JSON column, additive). An
  app-wide FastAPI dependency (`parental.gate`) answers 403 to a child's request for a switched-off feature; the web
  app hides it. Children start locked down (only The Screen): Ria (4) and Lily (5) had `{}` at deploy, so they see
  only The Screen until a grown-up opens Settings → Accounts → Parental controls. Safety rails moved into that panel
  and are now settable for children on their own accounts (`/api/admin/profiles/{id}/safety-rails|parental`).
  No `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-parental-9405dcb` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-parental-*`). Old code ignores the
  new column. rsync (checksum) of the 28 non-`android/` files of `35662fe..9405dcb` (three new). Pruned
  `20261117-player-da896c9` and its rollback tags (`PRUNE-MANIFEST-20261117T184718Z.txt`).
- All four `wc-*` run `sha256:d16c68c1…`, zero restarts, no tracebacks; health 200; served bundle has the panel.

## Deployment record — per-child safety rails (`21835db`, 2026-11-17)

- Grown-ups write each child profile's own AI safety instructions (`profile.safety_rails`, additive column; set via
  `PUT /api/profiles/{id}/safety-rails`). `kidsafeverdict` rebuilt on startup with a `rules` key in the primary key
  (verdicts per distinct rail set; prod had 0 rows). Rails also reach the child's curators, Master Curator and video
  playlist judge; Common Room and Mood Board checks must suit every child's rails. No `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-rails-21835db` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-rails-*`). Rollback note: old code reads
  `kidsafeverdict` by `item_id` only; after rollback restore the DB backup or verdicts with non-empty `rules` confuse
  it. rsync (checksum) of the 25 non-`android/` files of `81334bb..21835db` (one new). Pruned `20261117-shared-fceafda`
  and its rollback tags (`PRUNE-MANIFEST-20261117T174601Z.txt`).
- All four `wc-*` run `sha256:ea5ceae0…`, zero restarts, no tracebacks; health 200; served bundle has the rails field.

## Deployment record — faster Mood Board collector, login allows 10 tries (`81334bb`, 2026-11-17)

- Collector: already-pinned/duplicate hits no longer use run slots; 48 fresh candidates per run (30 hits per phrase,
  up to 4 planned phrases); previews download 4 at once, at most 2 per image host (social_fetch spacing and Pinterest
  budgets unchanged); a page with hits but nothing new retries the next page after 10 min. Login throttle 10 per
  username, 20 per address per 5 min (was 5/5). No schema or `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-collector-81334bb` (online DB quick_check ok, config hashes, previous
  source, empty `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-collector-*`). rsync (checksum) of the 6
  non-`android/` files of `da896c9..81334bb`. Pruned `20261117-extmenu-bb57c38` (5.2 GB) and its rollback tags.
- All four `wc-*` run `sha256:4ccda997…`, zero restarts, no tracebacks; health 200.

## Deployment record — watch page full screen + stream retry (`da896c9`, 2026-11-17)

- Watch page: full screen button in the player controls (Android app hides its bars via the WebView custom view);
  a failed progressive stream or a 30 s stall now spins ("Reconnecting…") and rebuilds the stream from the last position
  with backoff for up to 90 s before the error card; Try again resumes from that position. 404/live still fail at once.
  Web only; no schema or `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-player-da896c9` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-player-*`). rsync (checksum) of the 6
  non-`android/` files of `fceafda..b94bd16` (one new). Pruned `20261117-hubzip-7de0bd5` and its rollback tags
  (`PRUNE-MANIFEST-20261117T164555Z.txt`).
- All four `wc-*` run `sha256:c28eca39…`, zero restarts, no tracebacks; health 200; served bundle has the retry UI.

## Deployment record — shared Mood Boards (`fceafda`, 2026-11-17)

- Boards can have members (`moodboardmember` table, created on startup) who work on one board; child members force
  child-friendly and per-pin `kid_state`/`kid_reason` (`moodpin` columns, additive) decide what children see.
  Background `kid_sweep` in the worker judges unchecked pictures. Old image ignores the new table and columns.
  No `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-shared-fceafda` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-shared-*`). rsync (checksum) of the 17
  non-`android/` files of `bb57c38..fceafda` (two new). Pruned `20261117-kidcheck-4c2700b` and its rollback tags
  (`PRUNE-MANIFEST-20261117T154427Z.txt`).
- All four `wc-*` run `sha256:7eb457f0…`, zero restarts, no tracebacks; health, `/boards` 200.
- Converted M's board 3 "Ria" into a shared board: `board_members add 3 4` (Ria; board became child-friendly/strict),
  `board_members merge 7 3` (Ria's copy: 11 copied as checked, board 7 deleted). Kid sweep judged the 84 existing
  images in ~8 min: 87 shown to Ria, 8 hidden from her with reasons (pins 317, 330, 414, 471, 610, 1048, 1389, 1400),
  visible to M with "Hidden from kids".

## Deployment record — browser extension 1.3.0, menu on covered pictures (`bb57c38`, 2026-11-17)

- Extension zips only: The Hub menu also shows on link/page right-clicks and adds the picture underneath (Pinterest's
  transparent overlay). No server code, schema or `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-extmenu-bb57c38` (online DB quick_check ok, config hashes, previous
  source, empty `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-extmenu-*`). rsync (checksum) of the 5
  non-`android/` files of `7de0bd5..bb57c38`. Pruned `20261117-marquee-3c78e01` and its rollback tags
  (`PRUNE-MANIFEST-20261117T151122Z.txt`).
- All four `wc-*` run `sha256:3f65ec0e…`, zero restarts, no tracebacks; health, `/boards` 200; both served zips are
  1.3.0 with the image finder.

## Deployment record — extension downloads renamed to the-hub-*.zip (`7de0bd5`, 2026-11-17)

- `/extensions/the-hub-chrome.zip` and `the-hub-firefox.zip` replace `watchcraft-*.zip` (removed on prod; the old URLs
  now fall through to the app page). Same extension 1.2.0 "The Hub"; Firefox add-on id unchanged so it updates in place.
  No schema change; no `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-hubzip-7de0bd5` (online DB quick_check ok, config hashes, previous
  source incl. old zips, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-hubzip-*`). rsync (checksum) of
  the 6 non-`android/` files of `4c2700b..7de0bd5`. Pruned `20261117-accounts-28c3d1a` and its rollback tags
  (`PRUNE-MANIFEST-20261117T145618Z.txt`).
- All four `wc-*` run `sha256:b9986222…`, zero restarts, no tracebacks; health, `/boards`, both new zips 200
  (`application/zip`, manifest "The Hub" 1.2.0).

## Deployment record — kid-checked Mood Board adds, kid album fix, extension 1.2.0 (`4c2700b`, 2026-11-17)

- Every image shared to a child is vision kid-checked (child-friendly source boards no longer trusted); child profiles
  may add images (upload/link) only through the check; kid "Shared with you" album no longer blank (Pinterest status
  403 aborted the load); extension zips rebuilt as "The Hub" 1.2.0. No schema change; no `android/` change.
- Backup `/root/compose/watchcraft-backups/20261117-kidcheck-4c2700b` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-kidcheck-*`). rsync (checksum) of the 13
  non-`android/` files of `3c78e01..4c2700b` (one new). Pruned `20261117-thehub-ac689f7` and its rollback tags
  (`PRUNE-MANIFEST-20261117T145018Z.txt`).
- All four `wc-*` run `sha256:532a1961…`, zero restarts, no tracebacks; `hub.tdgs.org` health, `/boards` 200; served
  extension zip is "The Hub" 1.2.0.
- `python -m bt.hub.kid_recheck --apply --profile 4` (Ria): 92 judged, 5 hidden (pins 1441, 1457, 1459, 1497, 1503;
  `hidden=1`, reversible). Verdicts vary slightly between runs (a report-only run flagged 1521 instead of 1459).
  Lily's boards hold no stored images.

## Deployment record — The Marquee: Find, Play on, HDR profile, rename (`73f2a2d`, `3c78e01`, 2026-11-17)

- Ships `73f2a2d` (Jellyfin titles in Find and Play on, `VideoRangeType` in the device profile so HDR is tonemapped on
  the GPU for SDR screens, client name "The Hub") and `3c78e01` (The Cinema → The Marquee, projector-screen icon).
  No schema change. Android 0.1.15 (`android-v0.1.15`, APK released) adds The Marquee to the app menu.
- Prod Jellyfin (`jellyfin` container, 10.0.10.73:8096) runs NVENC on the RTX 3060 (encoding.xml `nvenc`, tonemapping
  on); a 4K HDR10 → `h264_nvenc` 720p test encode ran at 46 fps. The Hub has no Jellyfin configured yet.
- Backup `/root/compose/watchcraft-backups/20261117-marquee-3c78e01` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-marquee-*`). rsync (checksum) of the 19
  non-`android/` files of `9784620..3c78e01` (one new). Pruned `20261117-pinimport-eab933b` and its rollback tags
  (`PRUNE-MANIFEST-20261117T125349Z.txt`).
- All four `wc-*` run `sha256:1c730a4b…`, zero restarts, no tracebacks; DB quick_check ok; `hub.tdgs.org` health,
  `/jellyfin`, `/find` 200; `wc.tdgs.org` health 200.

## Deployment record — accounts and sign-in (`28c3d1a`, 2026-11-17)

- Real accounts (docs/ACCOUNTS.md): one-way migration adds `account`, `accountsession`, `accountinvite`, `devicecode`
  and nullable `profile.account_id`. `BT_AUTH` unset = accounts mode; old `BT_PASSWORD` in `.env` is now ignored
  (left in place). No `android/` change, no app release.
- Backup `/root/compose/watchcraft-backups/20261117-accounts-28c3d1a` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-accounts-*`; the old image ignores
  the new tables). rsync (checksum) of the 57 non-`android/` files of `2ef1016..28c3d1a` (11 new). Pruned
  `20261117-scroll-651c59b` and its rollback tags (`PRUNE-MANIFEST-20261117T121108Z.txt`).
- All four `wc-*` run `sha256:5dfbeb89…`, zero restarts; DB quick_check ok. "database is locked" in scheduler ticks
  and the first CLI call for ~20 s after start only (12:12:58–12:13:19 UTC), none after. `hub.tdgs.org` health and
  `/` 200, `/api/profiles` without cookie 401; `wc.tdgs.org` health 200.
- `bt.accounts_cli`: invited mika (admin), ice (admin), tv, lily, ria (links valid 14 days, single use, sent to the
  owner); profiles H → ice, M → mika, Fredagsfest! + Eveningfun → tv, Lily → lily, Ria → ria. H and M now list as
  `adult` profiles (admin is an account role).

## Deployment record — The Hub rebrand and The Cinema (`ac689f7`, 2026-11-17)

- Ships `73ad776` (The Cinema, Jellyfin browse/play; `jellyfinlink` table created on startup) and `ac689f7` (WatchCraft →
  The Hub: names, new logo/icons, in-app Hub section renamed Today). Served at `hub.tdgs.org` (DNS + Traefik set up by
  the owner); `wc.tdgs.org` keeps serving directly, no redirect. Android 0.1.14 (`android-v0.1.14`) moves saved
  `wc.tdgs.org` installs to `hub.tdgs.org`.
- Backup `/root/compose/watchcraft-backups/20261117-thehub-ac689f7` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-thehub-*`). rsync (checksum) of the 116
  non-`android/` files of `eab933b..ac689f7` (20 new). Pruned `20261117-player-ca70c40` and its rollback tags
  (`PRUNE-MANIFEST-20261117T101621Z.txt`).
- All four `wc-*` run `sha256:a88d93dd…`, zero restarts, no tracebacks; DB quick_check ok; health, `/`, `/today`,
  `/jellyfin`, manifest, icons 200 on `hub.tdgs.org`; title and manifest name "The Hub"; `wc.tdgs.org` health 200.

## Deployment record — Pinterest whole-board imports in the background (`eab933b`, 2026-11-17)

- Board imports page through Pinterest's board feed a slice per scheduler tick via `pinterest_guard`, resume after
  blocks/429s, and a sweep turns old 25-pin RSS imports into whole-board imports. Additive `moodimport` columns
  (`full`, `board_ref`, `cursor`, `exhausted`, `existing`, `failures`, `next_at`, `note`) created on startup; the old
  image ignores them. No Android change.
- Backup `/root/compose/watchcraft-backups/20261117-pinimport-eab933b` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-pinimport-*`). rsync (checksum) of
  the 9 files of `fff47bc..eab933b`. Pruned `20261116-frontpage-25997ec` and its rollback tags
  (`PRUNE-MANIFEST-20261117T084638Z.txt`).
- All four `wc-*` run `sha256:e30a1690…`, zero restarts, no tracebacks; health, `/`, `/boards` 200; DB quick_check ok.
  Board 2's import requeued as whole-board (import 6, `full=1`), waiting on the existing 24 h Pinterest pause from a
  403 at 2026-11-16 18:40 CET (old importer); resumes around 2026-11-17 18:40 CET.

## Deployment record — The Scroll speed-up and redesign (`651c59b`, 2026-11-17)

- Feed status caches the caption check per video; clip pages open only the clips they serve; the player reads ahead
  (captions, thumbnails, next video, next page). New feed cards and player look. No DB migration; no Android change.
- Backup `/root/compose/watchcraft-backups/20261117-scroll-651c59b` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-scroll-*`). rsync (checksum) of the 5 files
  of `0afec30..651c59b` (one new). Pruned `20261116-commons-6742bca` and its rollback tags
  (`PRUNE-MANIFEST-20261117T082837Z.txt`).
- All four `wc-*` run `sha256:502df1f3…`, zero restarts, no tracebacks; health, `/`, `/shorts` 200. Real-feed
  timings not taken: the profiles with Scroll feeds (2, 6) are PIN-protected (V-128).

## Deployment record — player autoplay and preview settings (`ca70c40`, 2026-11-17)

- Settings → Player: autoplay countdown length (0–60 s), preview autoplay on/off, preview time limit (0 = none).
  Server-wide `player` settings with new defaults; no DB migration. Android-only `325a2ce` is not part of the server.
- Backup `/root/compose/watchcraft-backups/20261117-player-ca70c40` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261117-player-*`). rsync (checksum) of the 9
  non-Android files of `25997ec..ca70c40`. Pruned `20261116-aimode-34b6bb6`, `daily-20261116T023455Z` and the
  `aimode` rollback tags (`PRUNE-MANIFEST-20261117T075806Z.txt`).
- All four `wc-*` run `sha256:bb9c11d8…`, zero restarts, no tracebacks; health, `/`, `/tv`, `/settings` 200; new
  settings in the served bundle.

## Deployment record — section names, What's new Front Page, landing page (`25997ec`, 2026-11-16)

- New section names (The Screen, The Scroll, The Jukebox, The Front Page, The Finds, The Wire, The Stacks, The
  Almanac, The Dispatch, The Study, The Scout); The Front Page opens with a 24-hour What's new grid per section;
  per-browser landing page under Settings → Appearance (skipped inside the Android app). Frontend only; the Android
  changes in this commit ship with the next app release.
- Backup `/root/compose/watchcraft-backups/20261116-frontpage-25997ec` (online DB quick_check ok, config hashes,
  previous source incl. the removed `TodayExtras.svelte`, `new-files.txt`, `rollback.sh` →
  `watchcraft:rollback-20261116-frontpage-*`). rsync (checksum) of the 27 web files of `6742bca..25997ec`; one file
  removed. Pruned `20261116-aimood-94a772a` and its rollback tags (`PRUNE-MANIFEST-20261116T200237Z.txt`).
- All four `wc-*` run `sha256:db3e0552…`, zero restarts, no tracebacks; health, `/today`, `/news`, `/settings`,
  `/common-room` 200; new names and landing setting in the served bundle.

## Deployment record — The Commons and The Boards (`6742bca`, 2026-11-16)

- Side menu: Mood Board → The Boards, Common Room → The Commons; Meme Radar leaves the menu and sits under The
  Commons via a Threads / Meme Radar switch (URLs unchanged). Frontend only.
- Backup `/root/compose/watchcraft-backups/20261116-commons-6742bca` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261116-commons-*`). rsync (checksum) of the 9 files
  of `34b6bb6..6742bca`. Pruned `20261116-crlang-b9136be` and its rollback tags (`PRUNE-MANIFEST-20261116T182747Z.txt`).
- All four `wc-*` run `sha256:ae46c379…`, zero restarts, no tracebacks; health, `/common-room`, `/memes`, `/boards`
  200; new labels in the served bundle.

## Deployment record — Mood Board AI-image setting (`34b6bb6`, 2026-11-16)

- Per-board `ai_images` (More tuning): Reject (default, previous behaviour), Mark (keep, `moodpin.ai_flag` from
  metadata or vision verdict → "AI" badge + viewer reason), Ignore (no check). Additive columns `moodboard.ai_images`
  (default `reject`), `moodpin.ai_flag`; created on startup — all 5 boards `reject`, quick_check ok.
- Backup `/root/compose/watchcraft-backups/20261116-aimode-34b6bb6` (online DB quick_check ok, config hashes, previous
  source, `rollback.sh` → `watchcraft:rollback-20261116-aimode-*`; the old image ignores the new columns). rsync
  (checksum) of the 10 files of `94a772a..34b6bb6`. Pruned `20261116-commonroom-5366932` and its rollback tags
  (`PRUNE-MANIFEST-20261116T173807Z.txt`).
- All four `wc-*` run `sha256:b6429746…`, zero restarts, no tracebacks; health and `/boards` 200; new setting in the
  served bundle. Backend 1533 passed/6 skipped; svelte-check, build and `boards.spec.ts` (22) passed.

## Deployment record — Mood Board AI-image filter (`94a772a`, 2026-11-16)

- "AI generated" thumbs-down reason; curator skips candidates whose metadata declares AI generation (C2PA/IPTC
  digital source type, SD/ComfyUI PNG params, generator EXIF) before the vision call, unless the board asks for AI
  art; vision prompt rejects AI-looking images. Code only, no schema change.
- Backup `/root/compose/watchcraft-backups/20261116-aimood-94a772a` (online DB quick_check ok, config hashes, previous
  source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261116-aimood-*`). rsync (checksum) of the 5 changed
  files. Pruned `20261116-kidshare-04231b4` and its rollback tags (`PRUNE-MANIFEST-20261116T172424Z.txt`).
- All four `wc-*` run `sha256:ece1ca2c…`, zero restarts, no tracebacks; health and `/boards` 200; new chip in the
  served bundle.

## Deployment record — Common Room post languages (`b9136be`, 2026-11-16)

- Posts keep a language (platform tag or guess; stored posts backfilled); a profile's chosen languages skip other
  posts before judging and filter the feed (unknown language shows). Language guesser also names non-Latin scripts
  and separates Danish/Norwegian; Meme Radar shares it. Additive schema: `crpost.language` + index.
- Backup `/root/compose/watchcraft-backups/20261116-crlang-b9136be` (online DB copy, quick_check ok, previous
  source); rollback images `watchcraft:rollback-20261116-crlang-*` (`columns` tags removed). Pruned
  `20261116-dllock-c88dbb0` (`PRUNE-MANIFEST-20261116T105237Z.txt`).
- All four `wc-*` run `sha256:ca3592cb…`, zero restarts, no tracebacks. Profile H set to Danish + English: 120 picks,
  115 visible; post languages en 399, unknown 105, it 10, de 3, es/fr/pt 2 each.

## Deployment record — Common Room (`5366932`, `5632d32`, 2026-11-16)

- Follow-up `0b144f1` (code only): `/visit` accepts the numeric thread id the page sends (opening/creating a thread
  failed with "Input should be a valid string"). Rollback tags `watchcraft:rollback-20261116-crvisit-*`; the
  intermediate `crreddit` tags were removed.
- Follow-up `bd0d9e5` (code only): kept link posts without media get the linked page's og:image (scheduler sweep,
  8 per tick, tried once; aggregator hosts skipped). Within a minute 20 of 23 checked picks had pictures; the media
  endpoint served them. Rollback tags `watchcraft:rollback-20261116-crpreview-*` (`crvisit` tags removed).
- Android `android-v0.1.11` / code 13 (`ff1acc8`) adds the Common Room tab; signed by the release workflow.
- Follow-up `67fe02e` (frontend only): Settings grouped by purpose; Reddit keys on Settings → Sources and keys →
  Common Room. Rollback tags `watchcraft:rollback-20261116-settings-*` (`crpreview` tags removed); previous source in
  `watchcraft-backups/previous-source-settings-bd0d9e5.tar.gz`. First started with `compose.yaml` alone by mistake
  (`bt-*` containers for ~1 min on the same `./data`), then redeployed with all three compose files; all four `wc-*`
  services run `sha256:8e213ea1…`, zero restarts, DB quick_check ok, health/`/settings`/`/common-room` 200. Always pass
  `-f compose.yaml -f compose.watchcraft.yaml -f compose.host.yaml`.
- Follow-up `3698048` + `723f299` (code only): Common Room card pictures were requested without `X-Profile-Id`
  and 404ed for every profile but the first; now loaded profile-aware. Picked posts' pictures are saved full size +
  WebP preview in `data/commonroom-media` and comments prefetched, so curated posts work offline. Meme Radar
  languages became a whitelist. Rollback tags `watchcraft:rollback-20261116-pictures-*` (`settings` tags removed);
  previous source `previous-source-pictures-67fe02e.tar.gz`. All four `wc-*` run `sha256:6fa981e1…`, zero restarts,
  no tracebacks; first minutes: 23 files / 1.7 MB stored, full + preview served for profile H; 4 of 39 pictured picks
  point at pictures their source no longer serves (HTTP 404).
- Follow-up `3a3002c` (code only): such pictures are dropped from the post and a picture failing in the browser hides
  its frame. Rollback tags `watchcraft:rollback-20261116-nobroken-*` (`pictures` tags removed). All four `wc-*` run
  `sha256:2bcbe1dd…`, zero restarts, no tracebacks; 34 of 34 listed pictures served, 62 files / 5.7 MB stored.
- Follow-up `277cd3e` (frontend only): desktop Common Room wall in up to four columns. Rollback tags
  `watchcraft:rollback-20261116-columns-*` (`nobroken` tags removed). All four `wc-*` run `sha256:c9b61172…`, zero
  restarts, no tracebacks; health and `/common-room` 200, new stylesheet served.

- New `/common-room`: per-interest Threads harvest Reddit/Lemmy/Mbin/Mastodon/Bluesky/HN/Lobsters/dev.to/Tildes/
  Stack Exchange/Discourse, judge with the worker model, New→Deep feed with backfill, teaching, kid gate. Additive
  schema: 13 `cr*` tables created by `init_db`. `5632d32`: keyless Reddit reads only the fresh RSS page (a live run
  tripped Reddit's 429 block, which also stalls News' Reddit feeds); backfill/search/comments need Settings keys.
- Backup `/root/compose/watchcraft-backups/20261116-commonroom-5366932` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`, `rollback.sh` → `watchcraft:rollback-20261116-commonroom-*`); `5632d32` code-only,
  rollback tags `watchcraft:rollback-20261116-crreddit-*`. Restored copy, network off: 86 tables' row counts unchanged,
  13 new, `init_db` twice, quick_check ok.
- Live run on a second restored copy (real network + LLM, prod untouched): AI discovered 5 sources, 702 posts fetched,
  31 of 60 kept, on-topic. Backend 1515 passed/6 skipped; frontend check/build and e2e passed.
- All four services run `sha256:bfb87e99a5172670df1f29739d8bfb0dade9a38e3f8cbe6b39146c9499caebe8`, zero restarts, no
  tracebacks; health, `/common-room` and `/api/hub/commonroom/threads` 200.
- Pruned rollback tags `dllock` and `kidsafe` (images removed; their backup dirs kept, so those rollbacks need an image
  rebuild) — `PRUNE-MANIFEST-20261116T074251Z.txt`.

## Deployment record — share Mood Board images to child profiles (`04231b4`, 2026-11-16)

- Child profiles are share targets; images from non-child-friendly boards pass the kid-safe picture bar on the vision
  model first (fail closed, ≤40 per share, rest held back); received boards are child-friendly; kids see notices.
  Code only. Vision model on; 2 child profiles.
- Backup `/root/compose/watchcraft-backups/20261116-kidshare-04231b4` (online DB quick_check ok, config hashes, previous
  source); rollback images `watchcraft:rollback-20261116-kidshare-*`, `rollback.sh`. rsync of the 8 changed files.
  Pruned `20261116-todaybest-ca21993` and its rollback tags (`PRUNE-MANIFEST-20261116T063040Z.txt`).
- All four services run `sha256:fb084b1800a14d4cbd3ac6267ae9b02237488925d397470b6a55522edb7d252b`, zero restarts,
  no tracebacks; health and `/boards` 200; new share bundle served.

## Deployment record — downloader survives a locked DB, slow write-lock logging (`c88dbb0`, 2026-11-16)

- The downloader exited (8× overnight) when its error event hit the same "database is locked"; now guarded. Write
  transactions holding SQLite's lock ≥10 s (`BT_SLOW_WRITE_S`) log `bt.db.locks` with their origin. Code only.
- Backup `/root/compose/watchcraft-backups/20261116-dllock-c88dbb0` (online DB quick_check ok, config hashes, previous
  source); rollback images `watchcraft:rollback-20261116-dllock-*`, `rollback.sh`. rsync of the 4 changed files.
  Pruned `20261115-merge-1bdbf34` and its rollback tags (`PRUNE-MANIFEST-20261116T054513Z.txt`).
- All four services run `sha256:4d9c28125acf4bb4437c4ec13603e33284c8cc807cce085985449c3f55d78ae1`, zero restarts,
  no tracebacks; health 200.

## Deployment record — Today best-of + Regenerate (`ca21993`, 2026-11-16)

- Today ranks widely covered News stories higher, adds briefing/research excerpt cards, and `POST /api/hub/today/regenerate`
  rebuilds the edition now and queues the master curator. Code only, no schema change.
- Backup `/root/compose/watchcraft-backups/20261116-todaybest-ca21993` (online DB quick_check ok, config hashes,
  previous source); rollback images `watchcraft:rollback-20261116-todaybest-*`, `rollback.sh`. rsync (checksum) of the
  8 changed files. Pruned `20261115-thumbs-dbc00ad`, `daily-20261115T165422Z` and the thumbs rollback tags
  (`PRUNE-MANIFEST-20261116T052813Z.txt`).
- All four services run `sha256:dbb51d87b7e40b1fc99a73943e83fb47c4aea372918cb3e9ed5fcbbba482e6c0`, zero restarts,
  no tracebacks; health and `/today` 200; new Today bundle served. Before deploy the downloader had restarted 8 times
  (unrelated, pre-existing).

## Deployment record — kid-safe Hub for child profiles (`0ec5d18`, 2026-11-15)

- Merge of 6435937: child profiles get every Hub area except Music and Sources behind a server-enforced kid-safe lock
  (route allowlist; per-item `kidsafeverdict`, fail closed; child curators limited to safe-search web, Bing News,
  Wikipedia). Additive table only.
- Backup `/root/compose/watchcraft-backups/20261115-kidsafe-0ec5d18` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`); rollback images `watchcraft:rollback-20261115-kidsafe-*`, `rollback.sh`.
  Pruned `20261115-reshuffle-874c971` and its rollback tags (`PRUNE-MANIFEST-20261115T195017Z.txt`).
- All four services run `sha256:3c92d244701286a6002384bfa80826eb908f3b8f9d54981d3dff1f5c1d31b3d7`, zero restarts,
  no tracebacks; health and `/library` 200; as a child profile `/api/hub/items` 200, `/api/hub/items/import` 403.

## Deployment record — curator learning, board Share, Pinterest search, child boards, share-sheet fix (`1bdbf34`, 2026-11-15)

- Range `dbc00ad..1bdbf34`: merged curator learning (ce7cdd7; new `profileknowledge`, `teaching`, `knowledgechat`
  tables, `/api/curator/knowledge*`), Mood Board Share (64a5261; `moodsharelink`, `moodsharenotice`,
  `/api/hub/mood-share/*`, public `/s/{token}`), opt-in Pinterest search (e53d939; off by default, guarded),
  child-friendly boards (6e26ea2) and the viewer share-sheet fix (1bdbf34). Additive tables/columns only.
- Backup `/root/compose/watchcraft-backups/20261115-merge-1bdbf34` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`); rollback images `watchcraft:rollback-20261115-merge-*`, `rollback.sh`.
  Pruned 8 older backups (~23 GB) and their rollback tags; see `PRUNE-MANIFEST-20261115T184047Z.txt`.
- All four services run `sha256:3ee04f862e119c898a68f08887765fd882b1d21098d7dfa4c959edfa623f730e`, zero restarts,
  no tracebacks; health, `/boards`, `/s/…` 200; new routes and tables present; previews 740/740.

## Deployment record — Mood Board grid previews + preloading (`dbc00ad`, 2026-11-15)

- Additive `moodthumb` table: 560 px WebP previews (empty data = serve original, for animated/small images), made
  lazily on `GET /api/hub/boards/{bid}/pins/{id}/thumb?v=` and backfilled 50 per Mood Board scheduler tick; cached
  `private, max-age=31536000, immutable` with `Vary: X-Profile-Id, Cookie`. `/media` stays `no-store`. Frontend
  preloads every loaded preview (4 at a time, idle time) and re-shows cached tiles instantly.
- Backup `/root/compose/watchcraft-backups/20261115-thumbs-dbc00ad` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt`); rollback images `watchcraft:rollback-20261115-thumbs-*`, `rollback.sh`.
- All four services run `sha256:9791c784a8baa7d6de6c1209c3b68b358e35d39a876ce05abdf129f1833042cb`, zero restarts, no
  tracebacks; health and `/boards` 200. After 60 s the backfill had 100/378 previews (avg ~40 KB vs ~870 KB originals).

## Deployment record — Mood Board Reshuffle (`874c971`, 2026-11-15)

- `POST /api/hub/boards/{bid}/reshuffle`: hides every visible pin that is neither saved nor marked Fits, drops their
  stored picture/vector/note (the link stays so the image is never found again; the 1,000 limit now counts stored
  pictures only), queues the curator. Confirm dialog + toolbar button. Code only.
- Backup `/root/compose/watchcraft-backups/20261115-reshuffle-874c971` (online DB quick_check ok, config hashes,
  previous source); rollback images `watchcraft:rollback-20261115-reshuffle-*`, `rollback.sh`.
- All four services run `sha256:c35efbff27bcea7601b39b97cf6a6b35264df58fef0a0cbecbecea443c13616d`, zero restarts, no
  tracebacks; health and `/boards` 200; reshuffle route registered; new bundle served.

## Deployment record — Mood Board icon action row (`508510d`, 2026-11-15)

- One icon row per image (thumbs up = Fits, thumbs down = Not a fit, heart = Save, trash = Remove); heart moved off
  the image overlay. Frontend only (`boards/+page.svelte`). Backup `/root/compose/watchcraft-backups/
  20261115-iconrow-508510d` (online DB quick_check ok, config hashes, previous source); rollback images
  `watchcraft:rollback-20261115-iconrow-*`, `rollback.sh`.
- All four services run `sha256:e851aeb8704a0a596a8fa44cb9015307fb0e135ad853c870c85a0a5d1ea4b306`, zero restarts, no
  tracebacks; health and `/boards` 200; new bundle served.

## Deployment record — stable Mood Board grid, Saved includes Fits, Remove (`d675d27`, 2026-11-15)

- Range `f16d882..d675d27`: fixed-placement columns (`PinColumns.svelte`) instead of CSS `columns`, so loading
  more, background finds, hiding and reviewing never move images; Saved filter/count = saved or marked Fits;
  Fits keeps the image in place; grid/viewer Remove hides an image without curator feedback. Code only.
- Backup `/root/compose/watchcraft-backups/20261115-stablegrid-d675d27` (online DB quick_check ok, config hashes,
  previous source of 3 files, `new-files.txt` for 1); rollback images `watchcraft:rollback-20261115-stablegrid-*`,
  `rollback.sh`. rsync of the 4 changed app files.
- All four services run `sha256:f2bf75249b8c11fc3fa837296104fcd5014c37e466012464b68960554fb0f32e`, zero restarts, no
  tracebacks; health and `/boards` 200; new bundle served. Board 2's Saved list now holds 7 saved + 13 Fits.

## Deployment record — browser extension "New board…" (`f121768`, 2026-11-15)

- `POST /api/ext/v1/boards` (key auth; same name reuses the board) and extension 1.1.0 with a New board… popup.
  Code only. Backup `/root/compose/watchcraft-backups/20261115-extnewboard-f121768` (online DB quick_check ok,
  config hashes, previous source of 9 files, `new-files.txt` for 2); rollback images
  `watchcraft:rollback-20261115-extnewboard-*`, `rollback.sh`. rsync of the 12 changed files.
- All four services run `sha256:eca7cc038ff0a49cb7615744945197ff269f880b728a044b3de2ff2d6dc55290`, zero restarts, no
  tracebacks; health, `/boards`, both zips (1.1.0, `newboard.*` inside) 200; board create without key 401.

## Deployment record — Mood Board polish, TV-mode remote keys, browser extension (`e88c4d0`, 2026-11-15)

- Range `7d15f92..e88c4d0`: remote-control keys only in TV mode (setting under Appearance); WatchCraft browser
  extension (Chrome/Firefox zips under `/extensions/`, per-profile bearer keys in the additive `extensionkey`
  table, `/api/ext/v1/` exempt from the password cookie); Mood Board overview, image viewer (zoom/share/
  download, vision notes in the additive `moodpinnote` table), curator tuning columns on `moodboard`
  (`avoid`, `seed_searches`, `media`, `min_width`, `strictness`, guarded ALTERs).
- Backup `/root/compose/watchcraft-backups/20261115-moodpolish-e88c4d0` (online DB quick_check ok, config hashes,
  previous source, `new-files.txt` for the 9 new files); rollback images `watchcraft:rollback-20261115-moodpolish-*`,
  `rollback.sh`. rsync of the 33 changed files.
- All four services run `sha256:3dc01de5944667f5a65de5913bc423ae30d2fd162fffbe10e51be0c04484bbf4`, zero restarts,
  no tracebacks; health, `/boards`, both extension zips 200; new columns and tables present; `/api/ext/v1/boards`
  without a key 401. Extension not yet tried in a real browser (V-102).

## Deployment record — Mood Board vision on the worker model (`7d15f92`, 2026-11-15)

- Vision judging/search planning on `role='worker'` (`10.0.10.9`, vision-capable) with 900 s timeouts, per-batch
  lease heartbeat, per-server LLM lock. Code only. Source backup `/root/compose/watchcraft-backups/
  20261115-visionworker-7d15f92` (DB backup `20261115-moodsearch-ed1ab7e` from earlier today); rollback images
  `watchcraft:rollback-20261115-visionworker-*`, `rollback.sh`. rsync changed the 4 files.
- Image `sha256:be62dc8daf3d82dd3e7c3a8433d5ca717af7be0cfb312abac0b7c59f7fa1be66`, zero restarts; health/`/boards` 200.
  The interrupted Homelab run's lease was released; the next run finished on the worker and added 8 images.

## Deployment record — Mood Board image search, pin review, per-image vision verdicts (`ed1ab7e`, 2026-11-15)

- Range `8a23fb9..ed1ab7e`: pin image+caption embeddings (configured `embeddinggemma2` at `10.0.10.73:8082`,
  llama.cpp multimodal input, 768 dims) in the additive `moodpinvector` table, swept 8 pins per 15 s by the
  Mood Board scheduler; `GET /api/hub/boards/search`; Fits / Not a fit review in the additive `moodfeedback`
  table, fed to the board curator; per-image describe-then-verdict vision schema; one failed vision batch no
  longer aborts a run (180 s vision timeout, distinct busy/failed message).
- Backup `/root/compose/watchcraft-backups/20261115-moodsearch-ed1ab7e` (online DB quick_check ok, config hashes,
  previous source of the 9 existing files); rollback images `watchcraft:rollback-20261115-moodsearch-api`/
  `-worker`/`-downloader`/`-subtitles`, `rollback.sh` (also removes the two new files). rsync (checksum) of the
  11 changed files, no deletions.
- All four services run `sha256:6bd6e2ac209cd3d0d12ba43a89d7244c0c5a39f29160f5427be410622449f326`, zero restarts,
  no tracebacks; health, `/`, `/boards` 200; both tables created. Live search on the Homelab board ("server
  rack") ranked rack/server-room pins first at 16/98 pins indexed.

## Deployment record — Mood Board targets, inspiration, social sources, Today/News split (`8a23fb9`, 2026-11-14)

- Range `1ec292b..8a23fb9`: per-board image target (default 100, max 1000, curator re-queues until reached),
  inspiration image (upload/URL) guiding vision curation, manual image add, boards UI redesign, social image
  sources (Reddit, Bluesky, Mastodon; Flickr/Tumblr with key) with a Search & sources settings card, Today/News
  split. Additive schema: `moodboard.target_images` column (default 100) and `moodreference` table, created at
  startup; verified present after deploy.
- Backup `/root/compose/watchcraft-backups/20261114-moodboard-8a23fb9` (online DB quick_check ok, config hashes,
  previous source, release file list); rollback images `watchcraft:rollback-20261114-moodboard-api`/`-worker`/
  `-downloader`/`-subtitles`, `rollback.sh`. rsync (checksum) of the 39 changed files, no deletions.
- All four services run `sha256:f26dc55c2b9e02265572a88d15d822385b153e54c6877e79b3ef42f9a4df6abd`, zero restarts,
  no tracebacks; health, `/`, `/boards`, `/today`, `/news`, `/settings` 200; `.env`/`compose.host.yaml` unchanged.
- Live source check from prod: 29 results from Commons, Pexels, Pixelfed and Mastodon; Reddit and Bluesky
  returned none (V-097).

## Deployment record — Meme Tracker real memes (`7356cd5`, 2026-11-13)

- New `reddit_memes` provider (direct image posts, NSFW/spoiler-tagged skipped), Lemmy `item_type: meme` keeps
  picture posts only, Mastodon meme queries no longer widen to generic tags, meme-community pictures/clips pass the
  keyword gate, Mastodon autopilot leaves curators with other meme sources alone, one shared 60 s Reddit pace
  (10 min rest after 429, capped 1 h). Code only; no schema change.
- Backup `/root/compose/watchcraft-backups/20261113-memes-7356cd5` (online DB quick_check ok, config hashes,
  previous source, `memes.py`); rollback images `watchcraft:rollback-20261113-memes-api`/`-worker`, `rollback.sh`.
  rsync (checksum) changed exactly the 12 files of `0b01869..7356cd5`.
- Image `sha256:4580e4443c0bafeec08173cc7b70645a537118dc12444bfb59656a79a35261d2`; recreated `bt-api`/`bt-worker`,
  zero restarts, no tracebacks; health 200 local/public; `/memes`, `/news`, `/` 200; config unchanged.
- Data (user-approved, `memes.py`): Meme Tracker detached 2 mastodon_trends + 5 Lemmy news communities (still on
  other curators), attached Reddit memes (memes, dankmemes, me_irl, wholesomememes, ProgrammerHumor, linuxmemes)
  and Lemmy meme communities (lemmy.world memes/lemmyshitpost/linuxmemes, programming.dev programmer_humor,
  lemmy.ml memes; Hot, 30), max_per_run 30 -> 150. First run: 97 new, every Reddit sub read without a 429.

## Deployment record — YouTube Shorts source + social sources attached (`9d12545`, 2026-11-13)

- New `youtube_shorts` query provider: Shorts per curator query via `ytdl.search_shorts`, clips saved locally at
  720x1280 as Moments (downloader options, honours downloader backoff, 1 h rest after a bot check, 40 clips/h,
  logged as YouTube requests; no page fetch). Code only; no schema change.
- Backup `/root/compose/watchcraft-backups/20261113-shorts-9d12545` (online DB quick_check ok, config hashes,
  previous source, `attach.py`); rollback images `watchcraft:rollback-20261113-shorts-api`/`-worker`, `rollback.sh`.
  rsync (checksum) changed exactly the 4 files of `5fe06dc..9d12545`.
- Image `sha256:fea319e7341207c8393ec840281503093ba4909825ec7adabd11816bdb63d814`; recreated `bt-api`/`bt-worker`,
  zero restarts, no tracebacks; health 200 local/public; `/music`, `/news`, `/memes`, `/` 200; config unchanged.
- Data (user-approved): `attach.py` attached Reddit (worldnews, news, europe, Denmark, MachineLearning, LocalLLaMA,
  homeassistant, netsec, cybersecurity), Bing News, Bluesky (Reuters, AP, BBC, Guardian) to the matching curators,
  YouTube Shorts to Meme Tracker, and created curator 9 "Video Moments" (profile 2, memes only, 6 h, 60/run:
  YouTube Shorts + TikTok bbcnews/reuters/washingtonpost/nytimes/nasa/natgeo). All enabled curators set due.

## Deployment record — Music Videos Dislike/Less + DJ offline picks (`b50327d`, 2026-11-13)

- 👎 Dislike song / 🔉 Less <artist> (new `MusicFavorite` kinds `dislike`/`less`, no schema change) filter the DJ,
  radio, For you and mixes and reach the AI DJ prompt. DJ picks are saved per profile (`music_dj:<pid>` setting) into
  the offline wanted set after favourites; lyrics prewarm per pick, one background auto-sync/transcribe of the next
  song per 30 days (`music_prewarm_synced` setting).
- Backup `/root/compose/watchcraft-backups/20261113-musictaste-b50327d` (online DB quick_check ok, config hashes,
  previous source); rollback images `watchcraft:rollback-20261113-musictaste-api`/`-worker`, `rollback.sh`.
  rsync (checksum) changed exactly the 12 files of `21a8e81..b50327d`.
- Image `sha256:aafb0845e7f4e57ce0ac2c16ac9c4319f78e875940494fdbee3a2cfd14632240`; recreated `bt-api`/`bt-worker`,
  zero restarts, no tracebacks; health 200 local/public; `/music`, `/news`, `/` 200; new bundle present;
  `.env`/`compose.host.yaml` unchanged. TV acceptance: V-084.

## Deployment record — Music Videos on a TV remote (`21a8e81`, 2026-11-13)

- Party/full-screen deck holds a nav scope (remote no longer lands on page buttons hidden behind it), new Full
  screen mode with idle-fading controls, lyrics retry after a failed first lookup. Frontend only; no data change.
- Backup `/root/compose/watchcraft-backups/20261113-music-21a8e81` (previous source, config hashes; no DB copy as
  nothing touches data); rollback images `watchcraft:rollback-20261113-music-api`/`-worker`, `rollback.sh`.
  rsync (checksum) changed exactly the 4 files of `fa472b2..21a8e81`.
- Image `sha256:7cebd08f072923011a55bc28f67d07083dd90dd0f8926d46fe0635a5c97f4b9c`; recreated `bt-api`/`bt-worker`,
  zero restarts, no tracebacks; health 200 local/public; `/music`, `/news`, `/` 200; new bundle present;
  `.env`/`compose.host.yaml` unchanged. TV acceptance: V-083.

## Deployment record — endless News, deeper curators, social sources (`fa472b2`, 2026-11-13)

- News Refresh/pull-to-refresh (`POST /api/hub/news/refresh`), dates/day headers, caught-up card; curator
  `max_per_run` default 500 (schema v5 lifted all 6 article curators from <500 to 500), 30-day article age guard,
  newest-first runs; providers `subreddit`, `bing_news`, `bluesky`, `tiktok` (clips via yt-dlp, allow-listed to
  tiktok.com, `^TikTok$` extractor only); Seen it/Dismiss bulk state. Additive migration only.
- Backup `/root/compose/watchcraft-backups/20261113-feeds-fa472b2` (online DB quick_check ok, schema 4, config
  hashes, previous source); rollback images `watchcraft:rollback-20261113-feeds-api`/`-worker`, `rollback.sh`
  (the old image ignores the raised budgets; restore the DB copy only if v5 itself must be undone). rsync
  (checksum, no `--delete`) changed exactly the 25 files of `6688115..fa472b2`.
- Image `sha256:a02d97842d9bf42902c6afe8b052ee5472357c752fdc64c6e7f760a2dbe1438a`; recreated `bt-api`/`bt-worker`
  only, zero restarts, no tracebacks. Health 200 local/public; `/news`, `/today`, `/memes`, `/` 200; quick_check ok;
  schema 5; `.env`/`compose.host.yaml` unchanged. From the prod container TikTok listing and Reddit RSS answered.
- Afterwards all 6 idle enabled curators were set due for a full refresh (one was already running).
  Acceptance: V-082.

## Deployment record — longer Today edition (`6688115`, 2026-11-08)

- Today holds up to 80 stories / 40 reads / 16 moments (was 30/20/10), opens with 16/9/6 and grows in steps; only
  rendered entries count as delivered. No schema change.
- Backup `/root/compose/watchcraft-backups/20261108-today-6688115` (online DB quick_check ok, config hashes,
  previous source); rollback images `watchcraft:rollback-20261108-today-api`/`-worker`, `rollback.sh`. rsync changed
  exactly the 7 files of `4cd898e..6688115`.
- Network-isolated copy: profile 2 edition rebuilt to lead 1 / stories 79 / reads 40 / memes 9 in 0.1 s.
- Image `sha256:c79d34e62ab48e6ec20ff4886fe0e2598a31621e8df27494b80bb0212cdd8c71`; `bt-api`/`bt-worker` recreated,
  zero restarts, no tracebacks; health 200 local/public; `/today`, `/news`, `/` 200; new bundle present;
  quick_check ok; profiles/PINs and `.env`/`compose.host.yaml` unchanged.

## Deployment record — News paging, per-interest refill, article upgrade, folded shelf (`1935ec2..4cd898e`, 2026-11-08)

- T-120 `1935ec2`: the capture lane re-reads recent `web` captures of news curators (one per 120 s, only when no
  capture job is due) and promotes those whose markup proves article identity; audits news curators that find
  no articles. T-121 `12143d4`: boost per interest (unseen/fresh shares), never saturated ones, quiet curators back
  off. T-122 + UI `4cd898e`: server-paged News (topic/mute filters in SQL, Unicode casefold, Latest keyset, For you
  per-visit ranking with late arrivals appended, interest balance, outlet/discussion counts); Today shelf folded
  into a side widget. No schema change.
- Backup `/root/compose/watchcraft-backups/20261108-news3-4cd898e` (online DB, quick_check ok, profile hash,
  config hashes, previous source); rollback images `watchcraft:rollback-20261108-news3-api`/`-worker`, `rollback.sh`.
  rsync (checksum, no `--delete`) changed exactly the 21 files of `c90a271..4cd898e`.
- Network-isolated run of the new image on a copy, profile 2 in-process: Latest 15 pages/429 stories, For you 14
  pages/411 stories, 0 duplicates, ≤0.08 s per page; shelf 0.05 s (General News saturated/not boosted; four other
  interests underserved, quiet backoff 2–24 h); upgrade dry run 118 web captures, 65 eligible. Copy removed.
- Image `sha256:18c73050056dd9380ad39c87ac2ee8dfeef4f251e59f9007290fae679f98d4d3`; recreated `bt-api`/`bt-worker`,
  zero restarts, no tracebacks. Health 200 local and public; `/news`, `/today`, `/` 200; bad cursor 422; new
  bundle present; quick_check ok; profiles/PINs hash and `.env`/`compose.host.yaml` unchanged.
- Acceptance pending: V-079 (fresh mix per visit), V-080 (article upgrade yield and per-interest refill on prod).

## Deployment record — News For you mix per visit (`c90a271`, 2026-11-08)

- News gets a For you tab (default) that leads each visit with stories not shown before; one visit (activity gap
  under 30 min) keeps its order and scroll. New table `newsimpression` (additive, created at startup) and
  `POST /api/hub/news/seen`. Latest stays chronological.
- Backup `/root/compose/watchcraft-backups/20261108-foryou-c90a271` (online DB, quick_check ok, profile hash,
  `.env`/`compose.host.yaml` hashes, previous source); rollback images `watchcraft:rollback-20261108-foryou-api`
  and `-worker`; `rollback.sh` there. rsync (checksum, no `--delete`) changed exactly the 9 files of
  `dffedb9..c90a271`.
- Before rollout the new image ran network-isolated on a copy of the backup: table created, quick_check ok,
  profile 2 For you returned 300 groups (13 publishers in the top 20) in 0.1 s; copy removed afterwards.
- Rebuilt `watchcraft:latest` (`sha256:e66056ba3ca88ab65f62e2989bd1a830a77dc7cfe915a16e96c70c48df7c1276`), recreated
  `bt-api`/`bt-worker` only; zero restarts, no tracebacks. Health 200 locally and on `wc.tdgs.org`; `/news`,
  `/today`, `/` 200; `visit_at=nan` 422; new bundle present; quick_check ok; profiles/PINs hash unchanged;
  `.env`/`compose.host.yaml` unchanged. Real-visit acceptance is V-079.

## Deployment record — curator draft no longer blanks the review form (`2eeb9f4`, 2026-11-07)

- Creating a curator reached "Review the proposal" with no form at all. `POST /api/hub/curators/draft` returned
  one `source_suggestions` row per provider, all with `url: ''`, and `CuratorForm.svelte:206` keys that list by
  `s.url`; Svelte raised `each_key_duplicate` while rendering and aborted the whole component, leaving only the
  heading and the draft badge. Every draft proposing two or more providers was affected, since `be67a59`. The
  existing browser test only checked the `?goal=` prefill and never clicked Draft.
- `source_suggestions` now carries feeds only, deduplicated by url; providers stay available as tick boxes through
  `provider_keys`. Backend 1041 passed/6 skipped; `svelte-check` 0 errors; `hub.spec.ts` 5/5. The extended browser
  test fails with the fix reverted.
- Backup `/root/compose/watchcraft-backups/20261107-draftfix-2eeb9f4` (online DB, integrity ok, source, config
  hashes); rollback image `watchcraft:rollback-20261107-draftfix-331d08a`. rsync (checksum, no `--delete`) changed
  exactly the 36 files of `3d8718a..2eeb9f4` — the Android client and this record aside, only `backend/bt/hub/api.py`,
  `backend/tests/test_curation.py` and `frontend/tests/hub.spec.ts`; `.env`/`compose.host.yaml` hashes unchanged.
  Rebuilt `watchcraft:latest` (`sha256:cbcc4d85f2e0204c746a4399fe2b2282dd9cc0e3d5acd0b3e11ac71c95d31698`), recreated
  `bt-api`/`bt-worker`/`bt-downloader`/`bt-subtitles`; all healthy, no errors in their logs.
- Checked on prod: health 200 locally and on `wc.tdgs.org`, `/curators/new` 200, `quick_check` ok, and the draft
  endpoint returns `source_suggestions: []` with `provider_keys` intact for both a one-provider and a four-provider
  goal (`nvd`, `github_search`, `cisa_kev`, `web_search`). No url-less or duplicate rows remain.
- Rollback: tag `watchcraft:rollback-20261107-draftfix-331d08a` as `watchcraft:latest`, restore `source.tar.gz`,
  run the two-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker bt-downloader
  bt-subtitles`, restore `DEPLOYED_COMMIT`. No schema or data change.

## Deployment record — Music section renamed Music Videos (`3d8718a`, 2026-11-07)

- The Watch-section entry, the TV-mode drawer entry, the page title and the `/music` heading now read "Music
  Videos". Route, the `Music player`/`Music sections` aria labels and "YouTube Music" are unchanged. Frontend only,
  no backend or schema change. `svelte-check` 0 errors; navigation + music browser tests 17/17.
- Backup `/root/compose/watchcraft-backups/20261107-musicvideos-3d8718a` (online DB, integrity ok, source, config
  hashes); rollback image `watchcraft:rollback-20261107-musicvideos-2d5c29e`. rsync (checksum, no `--delete`)
  changed exactly the commit's 4 files; `.env`/`compose.host.yaml` hashes unchanged. Rebuilt `watchcraft:latest`
  (`sha256:331d08a2b46a6938d8b7c42161e66c46349d3123271940af75c3c04b16140d9b`), recreated
  `bt-api`/`bt-worker`/`bt-downloader`/`bt-subtitles`; all healthy, no restarts, no errors in their logs.
- Checked on prod: health 200 locally and on `wc.tdgs.org`, `/music` 200, `quick_check` ok, and the served bundles
  carry "Music Videos" (nav node `0.DSLChTLh.js`, page node `18.FDCe1lrA.js`). `wc.nygaardboysen.dk` does not
  resolve from the host or from the dev machine — unrelated to this deploy, still open.
- Rollback: tag `watchcraft:rollback-20261107-musicvideos-2d5c29e` as `watchcraft:latest`, restore `source.tar.gz`,
  run the two-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker bt-downloader
  bt-subtitles`, restore `DEPLOYED_COMMIT`. No schema or data change.

## Deployment record — quick lyrics auto-sync and line fill (`f6e26d6`, `cc64bd7`, `2d5c29e`, 2026-11-07)

- Auto-sync was slow and could look stuck: it used the serial subtitle queue (whole song, sequential 12 s STT
  chunks), the page's poll re-queued failed jobs every 4 s, STT backoffs (1–15 min) showed only "Waiting…", and an
  unmatched transcript ended silently. Now songs with timed lyrics get a quick sync (`bt/music/sync.py`): an
  existing full transcript is used at once; otherwise the offline copy (or one audio fetch) and up to 10 samples
  (16 when video/lyrics length is ≥3 % off) are transcribed, re-fitted after each, early stop once two fits agree;
  8 min deadline, stale/replaced jobs restartable with per-job tokens, busy STT samples skipped, hand nudges made
  while listening kept, clear messages. Songs without lyrics keep the full transcript but polls never restart a
  failed job. The sung-line fill now runs until the next line starts (capped over >12 s breaks).
- Backend 1039+ passed; music browser tests 12/12; independent review approved after its fixes.
- Backups/rollback: DB backup `20261107-quicksync-f6e26d6` (integrity ok) before the first of these; rollback images
  `watchcraft:rollback-20261107-quicksync-70ceec2`, `…-samples-f6e26d6`, `…-fulltx-cc64bd7`. Code only, no schema
  change; all four app containers healthy, health 200.
- Measured on prod with real STT (dry runs, stored timings untouched): R U Mine 4–6 s (+23 s); Do I Wanna Know 36 s
  sampled / 0.1 s from its transcript (−1.0 / −1.4 s); Burn the Witch 37 s sampled gave a flat +8–10 s (speech
  recognition hears only ~8 lines), 0.0 s from its full transcript ×1.056 +2.2 s. Single samples can take ~34 s when
  the recogniser loops on "oh, oh, oh…" over instrumental parts.

## Deployment record — lyrics auto-sync fits speed and shift (`70ceec2`, 2026-11-07)

- Prod transcripts showed why auto-sync drifted: STT gives 6–12 s chunks without word timing, invents text over
  music (non-Latin runs, "oh, oh, oh"), and some videos are a slower/faster edit (Burn the Witch 240 s vs 221 s
  lyrics: +2 s early, +10 s by 2:10). The fit now interpolates words inside chunks, drops junk, matches lyric word
  pairs and fits video = rate × lyric + offset over the most agreeing lines (RANSAC-style; length hint).
  Backend 1030 passed/6 skipped; music browser tests 10/10; review approved, its three minors fixed.
- Also deployed earlier the same day: `99870ff` (adult profiles may stay without a PIN while children exist —
  admins still need one; Music in the TV-mode drawer). Backup `20261107-openadult-99870ff`, rollback image
  `watchcraft:rollback-20261107-openadult-dc6d3b3`. Prod then had 2 admins (PIN) and 4 children, no adults.
- This deploy: backup `/root/compose/watchcraft-backups/20261107-autosync-70ceec2` (online DB, integrity ok);
  rollback image `watchcraft:rollback-20261107-autosync-99870ff`. rsync changed exactly the commit's 7 files.
  `musiclyrics.rate` added, `quick_check` ok, all four app containers healthy, health 200. Fits on the prod
  transcripts: R U Mine +22.8 s, Burn the Witch ×1.056 +2.2 s, Do I Wanna Know −1.4 s. Stored offsets
  (Burn the Witch: manual −3.5 s) stay until someone presses Auto-sync again.
- Rollback: tag `watchcraft:rollback-20261107-autosync-99870ff` as `watchcraft:latest`, restore `source.tar.gz`,
  three-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker bt-downloader
  bt-subtitles`, restore `DEPLOYED_COMMIT`. The older image ignores the `rate` column.

## Deployment record — karaoke lyrics and saved mixes (`dc6d3b3`, 2026-11-07)

- Music karaoke: LRCLIB timed lyrics (version closest to the video length), sweep overlay, shared per-song
  timing nudge, auto-sync/transcription through the existing STT subtitle jobs, Web Audio vocal reducer. Save what
  is playing as a mix, keep a copy of curated/radio mixes, rename; front page opens with recent mixes and plays.
  New table `musiclyrics`; `musicmix.last_played_at` added by `init_db` (guarded ALTER). Backend 1018 passed/6
  skipped; music browser tests 10/10; independent review approved after two fixes.
- Backup `/root/compose/watchcraft-backups/20261107-karaoke-dc6d3b3` (online DB, integrity ok, source, config
  hashes); rollback image `watchcraft:rollback-20261107-karaoke-a487243`. rsync (checksum) changed exactly the
  commit's 13 files; config hashes unchanged. Recreated api/worker/downloader/subtitles; all healthy, health 200.
- Checked on prod: `last_played_at` column added, existing music rows kept (1 mix, 3 favourites, 2 plays),
  `quick_check` ok; LRCLIB reachable from the container (Billie Jean: 67 timed lines, 294 s, 0.2 s); STT enabled;
  bundle serves the karaoke view.
- Rollback: tag `watchcraft:rollback-20261107-karaoke-a487243` as `watchcraft:latest`, restore `source.tar.gz`,
  run the three-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker bt-downloader
  bt-subtitles`, restore `DEPLOYED_COMMIT`. The older image ignores `musiclyrics` and the extra column.

## Deployment record — Music section with live DJ and offline songs (`a487243`, 2026-11-07)

- New `/music` (Watch section, Hub-gated): YouTube Music official videos only (InnerTube search/radio,
  `MUSIC_VIDEO_TYPE_OMV`), favourite tracks/artists, seed/curator/manual mixes, For-you shelves, shuffle, live DJ
  with party mode. Wanted music (favourites, For-you, newest 25 mixes per profile, recent full plays; cap 800) gets
  its own downloader lane, is kept from eviction and is re-queued when evicted (not when deleted by hand, marked
  `Download.error = 'deleted by hand'`). Five new additive tables (`music*`); no change to existing rows.
  Backend suite 1004 passed/6 skipped; music browser tests 6/6; three independent review rounds addressed.
- Backup `/root/compose/watchcraft-backups/20261107-music-a487243` (online DB, integrity ok, source, config hashes);
  rollback image `watchcraft:rollback-20261107-music-39024ac`. rsync (checksum, no `--delete`) changed only the
  commit's 25 files plus two plan documents; `.env`/`compose.host.yaml` hashes unchanged. Rebuilt via `bt-api`,
  recreated `bt-api`/`bt-worker`/`bt-downloader`/`bt-subtitles` (downloader logic changed). All healthy, health 200.
- Checked on prod: `music*` tables created, `quick_check` ok; search 1.0 s, radio 0.5 s (46 official videos); the
  worker model DJ answered in 2.9 s and its picks resolved in 0.7 s; downloader `wanted_ids` 21 ms,
  `next_download` and `eviction_order` fine with no music yet; bundle serves `/music`.
- Known: some older official videos (Billie Jean `Zi_XLOBDo_Y`, Robyn `eH3giaIzONA`) fail DASH with "no DASH
  formats with byte ranges" — also on the watch page. The music player falls back to the progressive proxy
  (format 18, 360p) and the downloader stores them, so they play.
- Rollback: tag `watchcraft:rollback-20261107-music-39024ac` as `watchcraft:latest`, restore `source.tar.gz`, run
  the three-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker bt-downloader
  bt-subtitles`, restore `DEPLOYED_COMMIT`. The old image ignores the new tables; music Download rows stay ordinary
  non-pinned rows that `drop_dead_queue`/eviction clean up.

## Deployment record — one throttle turn per researched video (`833232b..39024ac`, 2026-11-06)

- Research waited a full 10–45 s jittered turn before metadata, captions and comments. The first request for a video
  still takes a full turn; captions and comments for the same video follow after 1–4 s (capped by the configured
  delays). Backoff, quiet hours, playback holds and hourly/daily caps apply to every request. An interrupted short
  gap cannot carry over into the next full turn. Backend suite 972 passed/6 skipped.
- Backup `/root/compose/watchcraft-backups/20261106-research-39024ac` (online DB integrity ok, source, config
  hashes); rollback image `watchcraft:rollback-20261106-research-2f34962`. rsync changed only `enrich.py`,
  `ratelimit.py` and one test; config hashes unchanged. Recreated `bt-api`/`bt-worker`; health 200.
- Measured on prod: research median 61.6 s → 15.8 s; 28 videos researched in 50 min before vs 42 in 27 min after
  (~2.8× per hour). Throttle waits 24.1 s → 3.3 s median. 113 worker requests in 27 min, 0 failed, no bot checks.
  The configured `max_per_hour` (200) is now reached and becomes the limit; judging (~20 s) is close behind.
- Rollback: tag `watchcraft:rollback-20261106-research-2f34962` as `watchcraft:latest`, restore `source.tar.gz`,
  run the three-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker`, restore
  `DEPLOYED_COMMIT`. No schema or data change.

## Deployment record — discovery stops re-fetching exhausted windows (`2f34962`, 2026-11-06)

- Problem (prod, 48h to 2026-11-06): 3,598 discovery runs, 3,389 added nothing (0.15 added/run, down from ~8 before
  Shorts categories existed); 128,676 "not a short" and 25,963 "already a candidate" skips. Plain `ytsearch` returns
  no Shorts because yt-dlp drops YouTube's `gridShelfViewModel` Shorts shelf, and every source re-fetched its same
  top results. YouTube ignored `sp` sort/upload-date parameters in live probes, so date sorting was not shipped.
- Change: Shorts categories search with the Shorts filter through yt-dlp's InnerTube client (our own shelf parser);
  per-source yield memory pages a dry source deeper, then rests it 1h..48h (feeds ≤3h, top-only re-checks after a
  rest); replanning no longer reuses tried queries. Backend suite 968 passed/6 skipped; independent review fixes applied.
- Backup `/root/compose/watchcraft-backups/20261106-discovery-2f34962` (online DB, integrity ok, source, config
  hashes). Rollback image `watchcraft:rollback-20261106-discovery-09bc970`. rsync without `--delete` changed only
  `ytdl.py`, `planner.py`, two tests and this document; `.env`/`compose.host.yaml` hashes unchanged. Built via
  `bt-api`, recreated `bt-api`/`bt-worker` only (downloader/subtitles keep the prior image). Health 200.
- First 32 minutes: 14 discovery runs, 147 added (10.5/run), zero dry query runs, no "not a short" skips; the
  backlog cap (235 "backlog full") now limits discovery instead of exhaustion. Researched videos 17 vs ~9.5 in an
  average 32 minutes before; 87 worker YouTube requests. No bot checks. Research (≈57s median, mostly throttle wait)
  is now the bottleneck.
- Rollback: tag `watchcraft:rollback-20261106-discovery-09bc970` as `watchcraft:latest`, restore `source.tar.gz`,
  run the three-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker`, restore
  `DEPLOYED_COMMIT`. No schema change; plan `yield` state is additive Setting data the old image ignores.

## Deployment record — immediate Shorts picker and visible exit (`eb9ae84`, 2026-11-03)

- Ships `84408b5` + `eb9ae84`: a five-minute memory-only feed cache scoped to profile/session; first visits seed profile-owned feed names from loaded categories while local availability is checked; counts remain explicitly unknown until refreshed. Background polling no longer supersedes slow pending requests. Batched scalar availability/stats queries avoid loading video transcripts/comments; playback still validates local files. Back to WatchCraft stays visible in picker/loading/playback/error states, with Feeds during playback.
- Validation: 794 backend tests passed, six skipped; final 21 Shorts browser checks passed, covering cached revisits, slow polling, profile/PIN isolation, provisional choices, authoritative empty replacement and exit controls. Frontend check/build passed (three existing CSS warnings); independent review approved; phone layout inspected at 390×600. Live availability timing varied from warm subsecond to a cold 7.8 s, so picker visibility is decoupled from that check rather than promising fixed I/O latency.
- Backup `/root/compose/watchcraft-backups/20261103-shorts-cache` retains original and fresh pre-picker databases and source. Rollbacks `watchcraft:rollback-20261103-shorts-cache` (69e7ec4) and `watchcraft:rollback-20261103-shorts-picker` (84408b5). Both isolated restored copies initialized with integrity/counts/profiles/PINs preserved and started twice successfully.
- Deployed `eb9ae84`; API/worker/downloader image `sha256:f82fd0eba54b7cbf80aa6e416cd767b0498e93ea5d41c366c4f9f2b1cb291034`, zero restarts. Local/public health and production integrity/configuration checks passed; new picker bundle present. Live Back to WatchCraft navigation returned to the main interface; actual adult feed rendering remains covered by isolated browser fixtures rather than entering real PINs.

## Deployment record — visible sidebar collapse toggle (`69e7ec4`, 2026-11-03)

- The sidebar collapse control now stays visible at the top, with `<<` to show icons only and `>>` to restore labels. Existing browser preference persists across reloads. Frontend check/build passed (three existing CSS warnings); both sidebar/TV browser regressions passed, including compact layout, reload persistence and expansion. Live public TV page was visually checked after collapsing.
- Backup `/root/compose/watchcraft-backups/20261103-sidebar`; rollback `watchcraft:rollback-20261103-sidebar` retains `d82a31c`. Isolated restored initialization preserved all table counts, profiles and PINs; service started twice and health/settings routes passed.
- Deployed `69e7ec4`, image `sha256:4b3e6e49545ed4817dd56674d634b5b377787dd63c500cd086a335376aae0429`; API/worker/downloader running with zero restarts. Local/public health, database integrity and configuration checks passed.

## Deployment record — local news archives (`d82a31c`, 2026-11-03)

- News story pages show archived text, AI summaries and uncropped locally stored images; the image opens at full size. Source titles lead to local archive details. Capture prefers fuller structured article text, rejects blank summaries, retains full social text, saves original social images, and follows Lemmy news article links while preserving post text and prior archives on failed retries.
- Verification: 793 backend tests passed, six skipped; final focused archive suite 69 passed; frontend check/build passed (three existing CSS warnings), six news/Hub browser checks plus two isolated renders of the actual story 57 content at desktop/phone widths with no overflow. Independent review approved.
- Backup `/root/compose/watchcraft-backups/20261103-archive`; rollback image `watchcraft:rollback-20261103-archive`. Isolated restored copy started twice with network disabled, integrity/profile/PIN checksums and content counts preserved; only isolated scheduler audit rows were added.
- Deployed `d82a31c`; API, worker and downloader run image `sha256:a26cac4f83b820d9c697564ea31f691fd1601d118e09bd0fcf24a0d14e1aecb6`, healthy with zero restarts. Local/public health and affected routes 200; new reader bundle present, production integrity/profile/PIN checksum and configuration unchanged. Story 57 retains 3,147 text characters, AI summary and an 80,848-byte WebP screenshot decoded at 972×717. Queued 125 existing captures for original-image upgrades; completion is background work.
- Actual public-story content was rendered on an isolated test server. The live browser session only had unprotected profiles with Hub disabled; real adult-profile UI acceptance remains in the vault.

## Deployment record — master curator scout card (`41ded70`, 2026-11-03)

- The Home scouts shelf linked the master curator (no curator id) to `/curators/null`, which failed with an integer
  parse error. It now links to Today and says "Selection queued" while a pass waits. Browser checks: scouts home,
  team and home focus (5 passed).
- Backup `/root/compose/watchcraft-backups/20261103-pre-shelf-41ded70`; rollback image
  `watchcraft:rollback-20261103-shelf-41ded70` retains `8869358`. Isolated restore ok (integrity, counts,
  profile/PIN checksum, started twice, routes 200, no tracebacks).
- `DEPLOYED_COMMIT=41ded70`; image `sha256:ae5f27716aadfa3a9185782fbea117f320657940b10d3f918753d560ac95a89e`, zero
  restarts; health, routes, integrity, profiles/PINs and configuration unchanged; bundle carries the new label.

## Deployment record — worker model on its own server, per-model test buttons (`8869358`, 2026-11-03)

- A worker with its own server and no model now uses a model that server lists instead of the judge's model name
  (which a separate vLLM rejects with 404); lookups are cached for 10 minutes and failures retried after 30 s. The
  model test shows the server's own error. In Settings the judge's model list and test now follow the judge fields
  and say "judge"; worker and embeddings keep their own tests.
- Release checks: 776 backend tests passed, six skipped; independent review approved; frontend type check clean
  (three existing CSS warnings), build ok; 12 browser checks (LLM providers, welcome, memory, hub).
- Backup `/root/compose/watchcraft-backups/20261103-pre-ai-8869358`; rollback image
  `watchcraft:rollback-20261103-ai-8869358` retains `3d00fb2`. Isolated restore: integrity, counts and profile/PIN
  checksum identical, started twice, routes 200, no tracebacks.
- `DEPLOYED_COMMIT=8869358`; image `sha256:8e2a7d00f09414e4c27b524dd9007fca443ec46d11a70a54069b6e2d130065a2`, zero
  restarts. Post-deploy: health, routes, integrity, profiles/PINs and configuration unchanged; the live worker
  resolves to `currentmodel` on `10.0.10.23`; the bundle carries "Test judge".

## Deployment record — fresh Hacker News, clean meme captions, faster settings (`3d00fb2`, 2026-11-03)

- General news queries ("latest news") read the Hacker News front page instead of a word search that only found
  days-old stories, so News and Today get current stories again. Links leave Mastodon meme captions; a bounded,
  versioned sweep pass (`watchcraft_meme_title_pass_v1`) cleans stored titles and their search index. Front-page web
  results need a section-like address. `get_settings` loads only known keys (the table holds thousands of cached
  video rows): `/api/hub/today` went from about 1.5 s to 0.1 s on a production copy.
- Release checks: 774 backend tests passed, six skipped; independent review approved after three rounds. Local
  Paper/Dusk checks on a sanitized production copy at 375 px phone and 1920×1080 TV mode: no horizontal overflow,
  Newsreader headings, TV arrow focus moves from the lead to Stories, Workshop opens on a Workshop page.
- Backup `/root/compose/watchcraft-backups/20261103-pre-feeds-3d00fb2`; rollback image
  `watchcraft:rollback-20261103-feeds-3d00fb2` retains `f3bbfca`. Isolated restore: integrity, counts and profile/PIN
  checksum identical, started twice, routes 200, no tracebacks; QA container removed.
- `DEPLOYED_COMMIT=3d00fb2`; image `sha256:e1dceb154bb73a3bc0da856673c2ee594415294e39e09055af639714910d17ad`, zero
  restarts. Post-deploy: local and public health 200, routes 200, integrity ok, profiles/PINs and `.env`/
  `compose.host.yaml` unchanged; live Hacker News front page returned 30 stories, `get_settings` 0.03 s.

## Deployment record — master curator and calm hub (`f3bbfca`, 2026-11-03)

- Ships `9181a57..f3bbfca`: master curator (rules, meme dedup, stored stories, scoring, tiered quotas, worker-model
  judging that yields to video, debounced post-run and nightly `hub_master` passes), daily Today edition, set-aside
  review and overrule, learned hub preferences, curated News/Meme Radar, editorial reading and Workshop pages,
  Paper/Dusk themes. Video routes unchanged. Calibrated on an offline replay of a local production snapshot
  (`scripts/master_curator_replay.py`).
- Release checks: 769 backend tests passed, six skipped; replay script tests 4 passed; frontend type check clean
  (three existing CSS warnings) and build ok; 38 browser checks across appearance, home focus, hub, memes, meme
  feedback, navigation, news, Scouts home, sidebar, Today and TV.
- Production runs one uvicorn worker and the hub scheduler only in `wc-api`, so the per-process `master.LOCK` covers
  every pass.
- Backup: `/root/compose/watchcraft-backups/20261103-pre-master-f3bbfca` (online and stopped-service databases,
  configuration, prior source); rollback image `watchcraft:rollback-20261103-master-f3bbfca` retains `98a0ba1`.
- Isolated restore ran `watchcraft:f3bbfca` on `127.0.0.1:6697`: integrity `ok`, every table count and the
  profile/PIN checksum identical, started twice, new tables created, `/`, `/today`, `/today/set-aside`, `/news`,
  `/memes`, `/discover`, `/settings`, `/tv`, `/shorts` 200, no tracebacks; QA container and data removed.
- Rollout extracted the committed source without deleting files, kept `.env` and `compose.host.yaml` (checksums
  verified), `DEPLOYED_COMMIT=f3bbfca`; API, worker and downloader run image
  `sha256:4f99ee15415d392d5bfd7cf780490cb97b9ba2dce4dfe34e01844f3f6dddaad8`, zero restarts.
- Post-deploy: local and both public health endpoints 200, all routes above plus `/team` 200, database integrity
  `ok`, profiles and PIN checksum unchanged. A first light pass ran for hub profiles 2 and 3: profile 2 got 377 verdicts (6 featured, 30 model-judged), both profiles have a 2026-11-03 edition, no tracebacks.
- Rollback: retag `watchcraft:rollback-20261103-master-f3bbfca` as `watchcraft:latest`, restore `source.tar.gz` from
  the backup, run the three-file Compose `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker
  bt-downloader`, restore `DEPLOYED_COMMIT`. New tables are additive; the old image ignores them.

## Deployment record — Shorts description hidden until tapped (`98a0ba1`, 2026-11-03)

- The Shorts player drew the description block (feed name, title, channel, score, summary) over every clip. It now
  starts hidden and toggles on a tap, click, or Enter/Space, and resets to hidden when the feed advances.
  `visibility: hidden` also stops the block from swallowing taps meant for the video.
- Release checks: 692 backend tests passed, six skipped; frontend type check clean (three existing CSS warnings) and
  build ok; 12 Shorts browser checks passed, including a new spec for hidden → shown → hidden → hidden on the next
  clip, plus the Shorts feed settings, feed guard, TV and phone suites.
- Backup: `/root/compose/watchcraft-backups/20261102-pre-shorts-meta-98a0ba1`, online and stopped-service databases
  plus prior source/configuration; rollback image `watchcraft:rollback-20261102-shorts-meta-98a0ba1` retains `7af36bf`.
- Isolated restore ran `watchcraft:98a0ba1` on `127.0.0.1:6697`: integrity `ok`, every original table count and the
  profile/PIN checksum identical, started twice, `/`, `/shorts`, `/discover` and `/settings` 200, no tracebacks.
- Rollout used rsync without `--delete` and preserved `.env` and `compose.host.yaml` (checksums verified before and
  after). `DEPLOYED_COMMIT=98a0ba1`; API, worker and downloader run image
  `sha256:913005e4289eccf81ae6e078902e0268ce4596a93ca2bd6a7c20985019d85642`, zero restarts.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/discover`, `/settings`, `/memes` and `/tv` return 200; database integrity `ok`, profiles and PIN
  checksum unchanged, configuration preserved; the deployed bundle contains the new hint string and the `.meta.show`
  rule; saved media returned 206 and decoded two seconds.
- Rollback: retag the retained rollback image as `watchcraft:latest` and run the existing three-file Compose
  `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker bt-downloader`; restore the prior marker.

## Deployment record — durable Seen it saves (`7af36bf`, 2026-11-02)

- Seen it now atomically upserts watched history and dismisses only this profile's candidates in one commit.
  Media eviction runs after the response in a separate session; failures are logged and the existing downloader
  sweep retries cleanup. An unavailable media mount no longer blocks the saved-state response.
- The client retries transient network/502/503/504 failures twice for this idempotent action, preserving the original
  profile (including the default-profile case) and avoiding duplicate gateway-error toasts.
- Release checks: 692 backend tests passed, six skipped; nine Seen it/feedback/remote browser checks passed, including
  injected 502 recovery and a profile selection change during retry. Frontend build/type check passed with three
  existing CSS warnings. Independent review approved the profile-preserving retry and backend changes.
- Backup: `/root/compose/watchcraft-backups/20261102-pre-seen-7af36bf`, online and stopped-service databases plus
  prior source/configuration; rollback image `watchcraft:rollback-20261102-seen-7af36bf` retains `36288b6`.
- Isolated restored copy initialized twice with every original table count and profile/PIN checksum preserved.
  Two real HTTP Seen it requests against disposable records returned 200 in 104 ms and 4 ms; one finished history
  row and the dismissed candidate were verified. No production viewing history was altered for this check.
- Production API/worker/downloader run image `sha256:1f7e62a90b3fd8cc8c408ac11e815d8d7afc792368755cd77b6c713371bda226`,
  marker `7af36bf`, zero restarts. Both public health endpoints and affected routes returned 200; integrity and
  profile/PIN/configuration checks passed. Saved media returned 206 and decoded two seconds without errors.
- Rollback: retag the retained rollback image as `watchcraft:latest` and run the existing three-file Compose
  `up -d --no-build --force-recreate --no-deps --wait bt-api bt-worker bt-downloader`; restore the prior marker.


## Deployment record — relevant person research (`36288b6`, 2026-11-02)

- Person research requires full-name or supplied-alias evidence, splits accidentally combined numeric handles,
  prioritizes quoted identity searches, and excludes zero-scored discoveries. Old unrelated findings are filtered
  before report/display limits; mixed-identity old reports require regeneration without renumbering their citations.
- Reports request synthesized, cited paragraphs with captured source text when available and numbered original-source
  links. Model failure is reported explicitly rather than replacing the summary with a raw search-result list.
- Release checks: 691 backend tests passed, six skipped; five Hub browser checks; frontend build and type check passed
  with three existing CSS warnings. Independent diff review approved the identity filtering and alias handling.
- Backup: `/root/compose/watchcraft-backups/20261102-pre-research-36288b6`, including online and final stopped-service
  SQLite backups, prior source/configuration and rollback image `watchcraft:rollback-20261102-research-36288b6`.
  Isolated restore initialized twice with every table count and profile/PIN checksum preserved; startup/health and
  identity checks passed. Production overlays, including the NVIDIA override, were retained unchanged.
- API, worker and downloader ran image `sha256:26082abc9090a0504c2bd5d442d251a33218a6fc53abcc067fafcfd2c558600c`,
  revision marker `36288b6`, with zero restarts. Local/public health, research/Find/TV/Memes routes, database integrity,
  profile/PIN checksum and configuration preservation passed. Saved media returned HTTP 206 and decoded two seconds.
  No real profile PINs were changed. The latest named report regeneration returned an explicit summary-unavailable state.


## Deployment record — search covers the whole video library (`4c99b05`, 2026-11-02)

- Covers `f66b85f..4c99b05`. Searching "octopus" returned nothing while the household held thirteen octopus
  videos: the video half of `/hub/search` only looked at candidates of this profile's playlists and its watch
  history, so a video another playlist collected was invisible. The page promises "everything WatchCraft has
  collected", and the video library is household media, so the search now covers all of it — channels this profile
  blocked stay out, and the page is adult-only anyway because the hub requires an adult profile. The video cap went
  from 12 to 24 and results are ordered by publish date.
- The empty state no longer pretends nothing exists: it names the scope ("this profile's findings and the
  household's video library") and offers the live YouTube search, and a typed query in the command palette offers
  "Search YouTube for …" as its first entry.
- Local verification: **688 backend tests passed, six skipped** (the video-search test now asserts that another
  playlist's video is found and a blocked channel is not); **2 new browser specs** for the empty state and the
  palette entry; **21 navigation/a11y/hub browser tests**; svelte-check 0 errors (three existing CSS warnings);
  production build.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-search-library`
  (integrity `ok`; 6 profiles, 7,766 videos, 29 categories, 501 items, 7,395 candidates, 2,299 downloads, 18
  sources, 9 curators). Rollback image `watchcraft:rollback-20261102-search-library` retains `f66b85f`
  (`f88da9de82d5`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:4c99b05` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical, started twice, all routes 200, no tracebacks. A disposable adult QA
  profile reproduced the complaint and the fix: `/api/hub/search?q=octopus` returned **13 videos** (previously 0)
  and `q=linux` returned 24 videos plus 14 items. The disposable containers and data were removed.
- Rollout used rsync without `--delete` and preserved `.env` and `compose.host.yaml` (checksums verified before and
  after). `DEPLOYED_COMMIT=4c99b05`; API, worker and downloader run image
  `sha256:98fc935a2e4f2ca3074748ce8b0a79790f86ed39940e9e6fd9dc40d640e04bbf` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/agent`, `/settings`, `/discover`, `/find`, `/memes`, `/api/categories` and `/api/downloads` return
  200; DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum `2c415ddd39a318be`); the
  deployed bundle contains the new empty state and the backend the household-wide video query.
- Rollback: `docker tag watchcraft:rollback-20261102-search-library watchcraft:latest` and rerun the three-file
  compose command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (curation measurement window), B-033, B-034, T-075 Stages E–G, and the physical device checks
  V-002/V-003/V-010/V-027. Item search stays per profile (findings carry per-profile state); only the video library
  is household-wide.

## Deployment record — meme language detection, language settings, GitHub backoff (`f66b85f`, 2026-11-02)

- Covers `3ec97d0..f66b85f`. Three changes.
- `19a3b5b`: Mastodon often leaves a status language null, so 27 of the collected memes had no language and could
  not offer the language reason. `memes.detect_language` now fills the gap from the caption: only words that belong
  to a single language count, and only a clear winner is used, so an emoji-only or two-word caption stays unknown
  rather than guessing and hiding the wrong memes. Existing examples are backfilled on the next sweep. Settings
  gains a **Meme languages** tab listing every language in the feed with its count and a Shown/Hidden switch, and
  `/memes/facets` reports the hidden list.
- `f66b85f`: the 6.5 s GitHub gap sat at 92% of the ten-a-minute search budget and six curators share one source, so
  a cycle asks for about thirty searches; the window tipped over and every later query 403'd, which is why the
  source still reported a rate limit after the first fix. The gap is now 12 s (half the budget), a refusal that
  names a reset blocks the host until that reset, and the engine stops asking that source instead of recording the
  same error six times.
- Local verification: **688 backend tests passed, six skipped** (new: language detection, the facets hidden list,
  the block-until-reset behaviour and the engine stopping after the first rate-limited query); **6 meme-feedback
  browser specs** including the Settings language switch; **32 settings-walk/a11y/memes browser tests**;
  svelte-check 0 errors (three existing CSS warnings); production build.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-lang-settings`
  (integrity `ok`; 6 profiles, 7,746 videos, 29 categories, 446 items, 7,340 candidates, 2,287 downloads, 18
  sources, 9 curators). Rollback image `watchcraft:rollback-20261102-lang-settings` retains `3ec97d0`
  (`85ba954bf77e`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:f66b85f` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical, started twice, all routes 200, no tracebacks. On that copy the backfill
  filled 12 of the 27 unknown languages (`en` 49→58, `es` 2→3, `pt` 0→2, 15 left unknown), and a disposable adult
  QA profile read `/memes/facets` (languages with counts, `hidden_languages: []`), hid `de` and saw it reported,
  then undid it. The disposable containers and data were removed.
- Rollout used rsync without `--delete` and preserved `.env` and `compose.host.yaml` (checksums verified before and
  after). `DEPLOYED_COMMIT=f66b85f`; API, worker and downloader run image
  `sha256:f88da9de82d501f5e26f7901b296918ab269e7740f72b017c06ee9b2a59a77ce` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/agent`, `/settings`, `/discover`, `/news`, `/library`, `/memes`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum
  `2c415ddd39a318be`); the deployed bundle contains the Meme languages tab and the backend exposes
  `detect_language` and `RateLimited`.
- Rollback: `docker tag watchcraft:rollback-20261102-lang-settings watchcraft:latest` and rerun the three-file
  compose command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (curation measurement window), B-033, B-034, T-075 Stages E–G, and the physical device checks
  V-002/V-003/V-010/V-027. The language detector is a stopword heuristic for Latin-script captions; Cyrillic, Greek
  and CJK captions stay unknown, and 15 memes remain unknown because their captions carry no words at all.

## Deployment record — thumbs down asks why, and a language answer really hides it (`3ec97d0`, 2026-11-02)

- Covers `1fb720f..3ec97d0`. Learning the title words was wrong: a German meme taught the curator "humor", "memes"
  and "source", which would suppress good memes too. A thumbs down now always asks why, and only the answer is
  learned.
- The question offers the reasons that actually work as one click: the meme's language (when it is not English),
  its community and its format, plus free text. A language answer hides that language from the meme feed for the
  profile, stored in `Profile.prefs['hidden_meme_languages']` through `POST /memes/languages/{code}/hide`. That is
  the only way "I do not speak German" can mean anything: the ranking only matches words in the title, so learning
  "german" would never fire. Any other answer goes to the curator's `tuned_down` as before. Skipping still leaves
  the meme hidden and keeps an Undo within reach.
- Local verification: **684 backend tests passed, six skipped** (two new: hiding a language removes it from the
  feed and undo restores it; nonsense codes are rejected); **5 meme-feedback browser specs** including the German
  case where the language chip posts `/memes/languages/de/hide`; **9 browser tests** across memes and a11y;
  svelte-check 0 errors (three existing CSS warnings); production build.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-why-ask`
  (integrity `ok`; 6 profiles, 7,731 videos, 29 categories, 411 items, 7,325 candidates, 2,285 downloads, 18
  sources, 9 curators). Rollback image `watchcraft:rollback-20261102-why-ask` retains `1fb720f`
  (`37e229eb4d6c`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:3ec97d0` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical, started twice, all routes 200, no tracebacks. A disposable adult QA
  profile drove the real path: its feed held 18 items with one Spanish meme, `POST /memes/languages/es/hide`
  returned `hidden_languages: ['es']`, the feed dropped to 17 with no Spanish left, and `{hidden: false}` restored
  18 with the Spanish meme back. The disposable containers and data were removed.
- Rollout used rsync without `--delete` and preserved `.env` and `compose.host.yaml` (checksums verified before and
  after). `DEPLOYED_COMMIT=3ec97d0`; API, worker and downloader run image
  `sha256:85ba954bf77e49cd6626ffae2c7568a3fceab33d2362a13fca9dc24bb2944e02` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/agent`, `/settings`, `/discover`, `/news`, `/library`, `/memes`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum
  `2c415ddd39a318be`); the deployed bundle contains the "Why hide this?" dialog and the backend exposes
  `hidden_meme_languages`.
- Rollback: `docker tag watchcraft:rollback-20261102-why-ask watchcraft:latest` and rerun the three-file compose
  command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (curation measurement window), B-033, B-034, T-075 Stages E–G, and the physical device checks
  V-002/V-003/V-010/V-027. Hidden languages live in profile prefs and have no settings screen yet; the only way to
  undo one is the toast's Undo.

## Deployment record — thumbs down always hides, and asks why when it cannot learn (`1fb720f`, 2026-11-02)

- Covers `0eaf673..1fb720f`. A meme whose title had no distinctive words made the curator feedback answer 422
  "Nothing distinctive in this finding to learn from", and because that call ran before the dismissal the whole
  thumbs down aborted: the meme stayed in the feed and the person got an error instead of a result. The Meme
  Tracker's own queries (`memes`, `linux memes`, `programming humor`, `AI memes`) are excluded from the words it
  learns, so a meme titled only "#memes" has nothing left to learn from — the case that failed.
- The dismissal now happens first, so the meme always leaves the feed. The feedback runs after it; when it still
  has nothing to learn from, the tracker asks "What should I avoid?" in a small dialog and sends that word as the
  reason. The feedback call no longer raises its own toast, so the question replaces the error instead of
  appearing beside it. `POST /items/{iid}/curator-feedback` accepts optional `terms` for exactly this case: the
  person's word is cleaned, bounded to three and learned into the curator's `tuned_down` instead of the title words.
- Local verification: **682 backend tests passed, six skipped** (two new cover the typed reason and its bounds);
  **4 meme-feedback browser specs** including one where the feedback answers 422 and the meme still disappears,
  the dialog appears and the typed word is sent as `terms`; **15 browser tests** across memes and a11y;
  svelte-check 0 errors (three existing CSS warnings); production build.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-thumbs-reason`
  (integrity `ok`; 6 profiles, 7,719 videos, 29 categories, 401 items, 7,294 candidates, 2,283 downloads, 18
  sources, 9 curators). Rollback image `watchcraft:rollback-20261102-thumbs-reason` retains `0eaf673`
  (`c8e20dfe5169`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:1fb720f` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical, started twice, all routes 200, no tracebacks. A disposable adult QA
  profile drove the real path: the meme feed held 18 items, a thumbs down dismissed the item (200, `dismissed:
  true`), the feed dropped to 17 with the item absent, and a feedback call carrying `terms: ["  Spongebob "]`
  returned `added: ['spongebob']` with `tuned_down` growing by exactly that word. The disposable containers and
  data were removed.
- Rollout used rsync without `--delete` and preserved `.env` and `compose.host.yaml` (checksums verified before and
  after). `DEPLOYED_COMMIT=1fb720f`; API, worker and downloader run image
  `sha256:37e229eb4d6c0cb534deac3168b3aea3e744108e3ae5653c2cfe7b5da4638c6b` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/agent`, `/settings`, `/discover`, `/news`, `/library`, `/memes`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum
  `2c415ddd39a318be`); the deployed bundle contains the "What should I avoid?" dialog and the backend exposes
  `_clean_terms`.
- Rollback: `docker tag watchcraft:rollback-20261102-thumbs-reason watchcraft:latest` and rerun the three-file
  compose command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (curation measurement window), B-033, B-034, T-075 Stages E–G, and the physical device checks
  V-002/V-003/V-010/V-027. A thumbs down hides the item and ranks its shape lower; it does not hard-exclude the
  words, so a different meme with the same words can still arrive.

## Deployment record — GitHub rate limits and meme thumbs-down hiding (`0eaf673`, 2026-11-02)

- Covers `dd88919..0eaf673`. Two changes.
- `b40dba5` (B-035): the GitHub repositories source failed with a bare "Source returned HTTP 403". GitHub's
  anonymous search API allows ten requests a minute and a curator with several queries exhausted it; the source's
  own check history showed `ok` at 13:43:30 and 13:44:14, then `failed` at 13:44:17, 13:44:18 and 13:47:47. Search
  calls are now spaced 6.5 s apart in-process, so eight queries stay inside the minute and concurrent curators
  queue instead of colliding. A refusal that names a reset reads "GitHub rate limit reached: 10 searches a minute
  without a token. It resets in 42s."; a 403 without a reset keeps its plain HTTP error. `curation.fetch` now reads
  `x-ratelimit-reset` when a host reports an exhausted quota, so `FetchError` carries the wait without `Retry-After`.
- `0eaf673`: a meme thumbs down only nudged the curator's ranking, so the meme stayed in the feed. It now also
  dismisses the item: the card leaves the feed immediately, the drawer closes, and the item stays dismissed for
  that profile, which keeps it out of Discover and Meme Radar for good. The curator feedback still runs so the
  shape ranks lower in future. The toast carries an Undo for eight seconds because a dismissal is not visible
  anywhere else in the UI.
- Local verification: **680 backend tests passed, six skipped** (five new cover the pacing, both GitHub providers'
  messages and the "not a quota" case); **7 browser tests** across meme-feedback and memes, including that a thumbs
  down removes the card, posts `{dismissed: true}` and offers Undo, and that the drawer closes; svelte-check 0
  errors (three existing CSS warnings); production build.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-meme-hide`
  (integrity `ok`; 6 profiles, 7,706 videos, 29 categories, 401 items, 7,281 candidates, 2,282 downloads, 18
  sources, 9 curators). Rollback image `watchcraft:rollback-20261102-meme-hide` retains `dd88919`
  (`3dcbf25c4c4a`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:0eaf673` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical, started twice, all routes 200, no tracebacks. On that copy the GitHub
  fix was exercised against the real API from inside the image (first search 0.7 s, second 6.6 s, both 15 items),
  and a disposable adult QA profile drove the dismissal path: the meme feed went from 18 items to 17 with the
  dismissed item absent, and `{dismissed: false}` brought it back to 18. The disposable containers and data were
  removed.
- Rollout used rsync without `--delete` and preserved `.env` and `compose.host.yaml` (checksums verified before and
  after). `DEPLOYED_COMMIT=0eaf673`; API, worker and downloader run image
  `sha256:c8e20dfe51690ccee523c021fcfd54948b97e1ed154c2b0e00d63fe924fe6951` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/agent`, `/settings`, `/discover`, `/news`, `/library`, `/memes`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum
  `2c415ddd39a318be`); the deployed bundle contains the new hide strings and the backend exposes the GitHub pacer.
- Rollback: `docker tag watchcraft:rollback-20261102-meme-hide watchcraft:latest` and rerun the three-file compose
  command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (curation measurement window), B-033, B-034, T-075 Stages E–G, and the physical device checks
  V-002/V-003/V-010/V-027. A thumbs down hides the item and ranks its shape lower; it does not hard-exclude the
  words, so a different meme with the same words can still arrive.

## Deployment record — meme thumbs up/down (`dd88919`, 2026-11-02)

- Covers `903b90e..dd88919`. Meme Radar had no way to say which memes were wanted short of opening an item and
  using the curator panel. Each meme card now carries thumbs up and down, and the drawer repeats them as labelled
  buttons. A thumb sends the existing `curator-feedback` verdict to every curator that found the meme, so the
  learned words land in that curator's `tuned_up`/`tuned_down` and rank future finds; the toast names what was
  learned. Items nobody curated show no thumbs.
- The card body stopped being one big button (a button cannot contain buttons): the picture and caption are the
  button that opens the drawer and the actions sit beside it, so a thumb never opens the meme. Item payloads now
  carry `curator_ids` beside `curator_names`, which is what lets a card send feedback without a second request.
- Local verification: **675 backend tests passed, six skipped** (the item-payload assertion now covers
  `curator_ids`); **16 browser tests** across a11y/navigation/hub/memes plus **two new meme-feedback specs** that
  stub the API and assert the POST body, the pressed state, that a thumb does not open the drawer and that an
  uncurated meme offers no thumbs; svelte-check 0 errors (three existing CSS warnings); production build; card
  layout, thumb containment and click targets checked at desktop and 390 px.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-meme-thumbs`
  (integrity `ok`; 6 profiles, 7,701 videos, 29 categories, 401 items, 7,276 candidates, 2,277 downloads, 18
  sources, 8 curators). Rollback image `watchcraft:rollback-20261102-meme-thumbs` retains `903b90e`
  (`5871cb7fdb59`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:dd88919` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical, started twice, `/`, `/shorts`, `/agent`, `/settings`, `/discover`,
  `/news`, `/library`, `/memes` and `/api/categories` all 200, no tracebacks. On that copy a disposable adult QA
  profile (created, PIN-set and given the meme curator inside the copy only) exercised the real path: the meme
  feed returned `curator_ids: [4]` with `curator_names: ['Meme Tracker']`, and a thumbs-up POST on item 151
  returned 200 with `added: ['disappointed', 'grindr', 'source']`, after which the curator's `tuned_up` held
  exactly those words and `tuned_down` stayed empty. The disposable containers and data were removed.
- Rollout used rsync without `--delete` (four frontend files changed, one added, one backend file changed) and
  preserved `.env` and `compose.host.yaml` (checksums verified before and after). `DEPLOYED_COMMIT=dd88919`; API,
  worker and downloader run image
  `sha256:3dcbf25c4c4a70c4fe6e944c834759ac002052bbff69837a14e7583128a9b42c` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/agent`, `/settings`, `/discover`, `/news`, `/library`, `/memes`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum
  `2c415ddd39a318be`); the deployed bundle contains the thumb labels and the backend exposes `curator_ids`; a
  read-only serialization of live meme items returns `curator_ids: [4]` for the Meme Tracker. The curation timing
  log keeps growing (345 events) and the worker is researching normally.
- Rollback: `docker tag watchcraft:rollback-20261102-meme-thumbs watchcraft:latest` and rerun the three-file
  compose command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (curation measurement window), B-033, B-034, T-075 Stages E–G, and the physical device checks
  V-002/V-003/V-010/V-027.

## Deployment record — live item filters and tag search (`903b90e`, 2026-11-02)

- Covers `cce22ea..903b90e`. Discover, News, Library and Meme Radar only filtered after a submit, and News and
  Library had no text filter at all. A shared `LiveFilter` writes the existing `q` URL parameter as the user types
  (250 ms debounce, `replaceState`, focus kept): Discover, Library and Meme Radar re-query, News filters its
  already-loaded stories in place.
- Item search now also matches tags. Source tags in `meta.tags` and the profile's own tags in `itemstate.tags` are
  matched through `json_each`, so a tag surfaces an article whose text never mentions it; `-term` excludes tagged
  items too and quoted phrases stay text-only. Cards show source tags beside the profile's own tags and both are
  buttons that set the filter; pages without a filter keep rendering them as plain text.
- Local verification: **675 backend tests passed, six skipped** (four new cover source tags, own tags, negation and
  the term parser); **25 browser tests** across hub/memes/navigation/a11y plus **four new live-filter specs** that
  stub the API and assert the list narrows without a submit and that a tag chip filters; svelte-check 0 errors
  (three existing CSS warnings); production build; rendered desktop and 390 px layouts checked for chip containment
  and horizontal overflow.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-live-filter`
  (integrity `ok`; 6 profiles, 7,701 videos, 29 categories, 300 items, 7,276 candidates, 2,274 downloads, 17
  sources, 5 curators). Rollback image `watchcraft:rollback-20261102-live-filter` retains `cce22ea`
  (`9d1be9f1544a`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:903b90e` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical, started twice, `/`, `/shorts`, `/agent`, `/settings`, `/discover`,
  `/news`, `/library`, `/memes` and `/api/categories` all 200, no tracebacks. On that copy a disposable adult QA
  profile (created and PIN-set inside the copy only) exercised the HTTP path: `q=memes` returned 21 items,
  `q=spongebob` 4, `q=linux` 7, `q=selfhosted` 0, at about 10 ms per query. Direct query comparison on the same
  data: `memes` 64 text-only → 80 tag-aware (+16), `spongebob` 17 → 17, `linux` 28 → 28. The disposable
  containers and data were removed.
- Rollout used rsync without `--delete` (six frontend files changed, three added, one backend file changed) and
  preserved `.env` and `compose.host.yaml` (checksums verified before and after). `DEPLOYED_COMMIT=903b90e`; API,
  worker and downloader run image
  `sha256:5871cb7fdb59220814d209a72f7c2726ee2318ffa3478240aa5bde4511528f26` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org` plus `https://watchcraft.tdgs.org` return 200; `/`,
  `/shorts`, `/agent`, `/settings`, `/discover`, `/news`, `/library`, `/memes`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum
  `2c415ddd39a318be`); the deployed bundle contains the new filter strings and the backend exposes `tag_terms`; a
  read-only query against the live database reproduces the isolated result (`memes` 64 → 80). The curation timing
  log from the previous release keeps growing (235 events) and the worker is judging normally.
- Rollback: `docker tag watchcraft:rollback-20261102-live-filter watchcraft:latest` and rerun the three-file
  compose command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (curation measurement window), B-033, B-034, T-075 Stages E–G, and the physical device checks
  V-002/V-003/V-010/V-027. The tag match is a `json_each` scan: fine at 300 items, the first thing to index if the
  table grows.

## Deployment record — curator-form defaults and video-curation throughput (`cce22ea`, 2026-11-02)

- Covers `a5f0e10..cce22ea`: `b3f280e` (default Mastodon and Lemmy endpoints in the curator form) and
  `068b92b` + `cce22ea` (T-075 Stages A–C and the Stage D quantum).
- `b3f280e`: the Where to look section offers one-click defaults — six Lemmy communities, five Mastodon trend
  feeds and six Mastodon instances — instead of only a typed URL. Clicking an existing default toggles its
  selection rather than duplicating the source. Every default was probed live before shipping; `lemmy.ca` and
  `discuss.tchncs.de` were dropped (404/400) and `infosec.exchange`, `mstdn.social` and `mstdn.ca` were dropped
  because they reject anonymous public timelines.
- `068b92b`: closed-vocabulary timing spans written to a private rotating `curation-timing.log` in the data
  directory, with `scripts/curation_timing_report.py` and `scripts/curation_lifecycle_report.py`; cache-only
  metadata lookup that cannot extract on a miss; caption-track check before the transcript turn; cached
  research that advances during a YouTube blocker; conditional candidate writes that never overwrite a manual
  decision or dismissal; and an AI lane that yields after one verdict once research has finished.
- `cce22ea`: curation acquires `min(setting, JUDGE_COMMENTS_MAX)` comments. Production asked for 60 while the
  judge reads 30. The player keeps its own on-demand fetch; its warm start from a curated video is now 30
  comments, which is the partial-cache behaviour already tracked as B-034.
- Local verification: **671 backend tests passed, six skipped**; **13 script tests passed**; svelte-check 0
  errors (three existing CSS warnings); production build; five Hub browser tests including the new default-endpoint
  spec. Offline before/after: warm research 3 limiter turns/3 calls → 0/0, cached-metadata + no-caption 3/3 → 1/1,
  comments 60 → 30, and a synthetic 20-item AI backlog first yield 400 s → 80 s with identical verdict throughput.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-curation-throughput`
  (integrity `ok`; 6 profiles, 7,674 videos, 29 categories, 147 history, 279 items, 279 capture jobs, 2,268
  downloads, 9 sources, 5 curators). Rollback image `watchcraft:rollback-20261102-curation-throughput` retains
  `a5f0e10` (`d8b33137875a`). Saved media was unchanged.
- Isolated restore of the online backup ran `watchcraft:cce22ea` on `127.0.0.1:6697`: integrity `ok`, every count
  and the profile/PIN checksum identical to production, started twice, `/`, `/shorts`, `/agent`, `/settings`,
  `/api/categories` and `/api/downloads` all 200, no tracebacks. A 100-second worker run on that copy produced
  `curation-timing.log` (0600) with 24 events across 12 stages, logged `Read 30 comments`, and the report script
  summarised it (comments p50 3.3 s, metadata 4.4 s, limiter_wait p50 13.7 s, metadata_cache misses under 8 ms).
  The disposable containers and data were removed.
- Rollout used rsync without `--delete` (five backend files changed, four backend files added, two frontend files
  changed, five scripts added) and preserved `.env` and `compose.host.yaml` (checksums verified before and after).
  `DEPLOYED_COMMIT=cce22ea`; API, worker and downloader run image
  `sha256:9d1be9f1544a65616d242d3990202a15a48836c51a90a03990cc614481e59c8c` with zero restarts and no tracebacks.
- Post-deploy: local `/api/health` OK and `https://wc.tdgs.org/api/health` plus `https://watchcraft.tdgs.org/api/health`
  return 200 (`bt.tdgs.org` returns 502 because that hostname belongs to the retired BetterTube install, not to
  WatchCraft); `/`, `/shorts`, `/agent`, `/settings`, `/discover`, `/api/categories` and `/api/downloads` return 200;
  DB integrity `ok`; profiles, roles and both PIN records unchanged (checksum `2c415ddd39a318be`); the deployed
  bundle contains the new default-endpoint strings; `data/curation-timing.log` is live and the worker logged
  `Read 30 comments`, `caption_check no_track` and `metadata_cache miss` within the first minutes.
- Rollback: `docker tag watchcraft:rollback-20261102-curation-throughput watchcraft:latest` and rerun the three-file
  compose command with `up -d --no-build --force-recreate --wait` (no schema change).
- Still open: V-040 (compare a fixed post-deploy window against the pre-deploy baseline), B-033, B-034, T-075
  Stages E–G, and the physical device checks V-002/V-003/V-010/V-027.

## Deployment record — child-friendliness scoped to the Kid-safe toggle (`6e82ee9`, 2026-11-02)

- Covers `4789e51..6e82ee9`. B-032: the judge prompt carried the child-safety rules for every playlist. The
  shared `FAMILY` preamble described the household as "parents and young kids", and the red-flag list
  unconditionally included sexual content, gore, swearing, scary content and "dangerous stunts kids could
  copy", so a playlist without the toggle was judged against what suits a six-year-old. Production has 27
  playlists, 14 of them without the toggle (Grownups, Cooking, Linux news, CVEs, Tech humor, …).
- The child-safety block now lives in `KID_SAFE_JUDGE` and is appended by `judge_system(cat)` only when that
  playlist has the toggle on. The base prompt keeps the integrity red flags (clickbait, low-effort,
  engagement bait, sponsorship, gambling, misinformation, cruelty presented as entertainment) and states
  that adult language, mature themes, violence, horror and sexual content are not red flags by themselves.
  `kid_safe` is still reported but is information only unless the playlist is marked kid-safe. `FAMILY` no
  longer assumes young children. The brief autofill no longer assumes a young audience or lists pranks and
  shouting as things to avoid. The per-playlist gate in `judge.decide` was already conditional and is
  unchanged.
- Local verification: **600 backend tests passed, two skipped**. A new test asserts the child-safety block is
  absent without the toggle and present with it; the brief-autofill test asserts the system prompt no longer
  assumes a young audience.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-kid-safe-scope`
  (integrity `ok`; 6 profiles, 7,496 videos, 27 categories, 141 history, 274 items, 274 capture jobs).
  Rollback image `watchcraft:rollback-20261102-kid-safe-scope` retains `4789e51`.
- Isolated restore of the online backup ran `watchcraft:6e82ee9`. The same synthetic stand-up clip (swearing,
  adult grievances) was judged twice against the real model at `10.0.10.23:8080`: under a playlist **without**
  the toggle it scored 62 with the single red flag "surface-level travel humor with minimal development" and
  no mention of swearing or children; under a playlist **with** the toggle it scored 12 with "swearing:
  'damn', 'what the hell'", "adult-themed comedy not suitable for young children" and "not appropriate for a
  ~6-year-old viewer". The API then started twice on that copy: health OK, integrity `ok`, all counts
  preserved, no tracebacks. `autofill-brief` for "Stand-up comedy" returned an adult-appropriate brief naming
  Dave Chappelle and John Mulaney with no child framing. The disposable container and data were removed.
- Rollout used rsync without `--delete` (five files changed, nothing removed) and preserved `.env` and
  `compose.host.yaml` (checksums verified before and after). `DEPLOYED_COMMIT=6e82ee9`; API, worker and
  downloader run image `sha256:de20ebb2e6b1…` with zero restarts and no tracebacks.
- Post-deploy: local and public `/api/health` OK; `/`, `/shorts`, `/agent`, `/settings`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged; the running
  image reports the KID-SAFE block absent for a non-kid-safe category and present for a kid-safe one, and
  `FAMILY` no longer mentions young kids.
- Rollback: `docker tag watchcraft:rollback-20261102-kid-safe-scope watchcraft:latest` and rerun the compose
  command (no schema change).
- Still open: B-008 (merge pause), B-019 (browser egress), T-069 (non-YouTube providers), and the physical
  device checks V-002/V-003/V-010/V-027. The planner prompt still lists "prank" and "reaction" among the
  formats to avoid, which will fight a playlist explicitly about them.

## Deployment record — dead download queue rows (`4789e51`, 2026-11-02)

- Covers `598e242..4789e51`. B-031: `next_download` only returns a non-pinned row whose candidate is still
  accepted and not dismissed, so rows left behind by a deleted or dismissed candidate sat in `queued`
  forever. `drop_dead_queue` deletes queued/error rows with no accepted, non-dismissed candidate; it runs
  next to `purge_unwanted` at the top of every `iterate`, so the count self-corrects within one cycle even
  while the cache is disabled. Pinned rows are kept (they are returned before the candidate lookup, so a
  manual "Save offline" still runs) and genuine `error` rows with a live candidate are kept.
- Local verification: **599 backend tests passed, two skipped** (two new tests cover the keep/drop matrix and
  the reported count). Against a copy of the production `download`/`candidate` tables: 24 queued/error rows
  in, the six dead ones out, all 18 real error rows kept.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-dead-queue`
  (integrity `ok`; 6 profiles, 7,406 videos, 27 categories, 141 history, 267 items, 267 capture jobs).
  Rollback image `watchcraft:rollback-20261102-dead-queue` retains `598e242`.
- Isolated restore of the online backup ran `watchcraft:4789e51`. With the cache disabled so the copy could
  not download, the downloader logged `dropped 6 dead queue rows (no accepted candidate)` and the queue went
  from 6 to 0 while all 18 `error` rows survived; a pinned row with no candidate was kept. The API then
  started twice on that copy: health OK, integrity `ok`, all counts preserved, no tracebacks, and
  `/api/downloads` reported `queued: 1` (the pinned probe) instead of 6. The disposable container and data
  were removed.
- Rollout used rsync without `--delete` (three files changed, nothing removed) and preserved `.env` and
  `compose.host.yaml` (checksums verified before and after). `DEPLOYED_COMMIT=4789e51`; API, worker and
  downloader run image `sha256:d2ed5f8787bb…` with zero restarts and no tracebacks.
- Post-deploy: the downloader logged the same `dropped 6 dead queue rows` line, `download` has no `queued`
  rows left, `/api/downloads` reports `{'done': 1115, 'error': 18}` and `queue 0` / "Nothing to download".
  Local and public `/api/health` OK; `/`, `/shorts`, `/agent`, `/settings`, `/api/categories` and
  `/api/downloads` return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged; an
  uncommitted probe confirmed `next_download` still returns a pinned row with no candidate, so manual
  "Save offline" is unaffected.
- Rollback: `docker tag watchcraft:rollback-20261102-dead-queue watchcraft:latest` and rerun the compose
  command (no schema change; the six deleted rows were dead and are not restored).
- Still open: B-008 (merge pause), B-019 (browser egress), T-069 (non-YouTube providers), and the physical
  device checks V-002/V-003/V-010/V-027.

## Deployment record — judge calibration, date-aware discovery, profile-scoped manifests and brief autofill (`598e242`, 2026-11-02)

- Covers `9c27ded..598e242`. B-028: the judge no longer reads popularity as quality, treats a missing
  transcript/comment section/description as missing evidence rather than a fault (in the system prompt and at
  the point of use), only treats a listed rejection as precedent when its reason is a real quality or safety
  failure, reads broad briefs at their own breadth, and lets variety break close calls instead of tightening
  them. Safety rules and the kid-safe gate are unchanged.
- B-029: the planner receives today's date and recency guidance, future-dated queries and seeds are dropped
  from the rotation and the prompt, and `approximate_date` is enabled for search and channel tabs so
  `published_at` exists at discovery and `max_age_days` can act before enrichment.
- B-024: Shaka now sends `X-Profile-Id` on same-origin manifest requests only, the prefetch fetch sends it
  too, and playback reads profile-merged player prefs instead of the global `max_height`.
- T-071: `POST /api/categories/autofill-brief` writes a 2-4 sentence brief from the playlist name; the form
  button warns without a name, regenerates an AI-written brief in one click and asks for a second press
  before replacing typed text.
- Local verification: **597 backend tests passed, two skipped**; svelte-check 0 errors (three existing CSS
  warnings); production build; **19 focused browser tests passed** including the new brief-autofill spec.
  The full browser suite ran 138 passed with 11 two-minute timeouts in tv/welcome/voice-search/memory specs
  that all pass in isolation on this loaded machine.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-brief-autofill`
  (integrity `ok`; 6 profiles, 7,359 videos, 26 categories, 140 history, 267 items, 267 capture jobs).
  Rollback image `watchcraft:rollback-20261102-brief-autofill` retains `9c27ded`.
- Isolated restore of the online backup ran `watchcraft:598e242` on `127.0.0.1:6698`, started twice:
  integrity `ok`, all counts preserved, no tracebacks. On that copy, with profile 1 PIN-locked, the manifest
  endpoint returned **403 without the header** (the B-024 bug) and **200 with a 282 KB MPD for unlocked
  profile 4**, while PIN-protected profile 2 stayed 403. `POST /api/categories/autofill-brief` returned a
  usable brief from the real model. The disposable container and data were removed.
- Rollout used rsync without `--delete` (12 source files changed, nothing removed) and preserved `.env` and
  `compose.host.yaml` (checksums verified before and after). `DEPLOYED_COMMIT=598e242`; API, worker and
  downloader run image `sha256:844e7b9fc470…` with zero restarts and no tracebacks.
- Post-deploy: local and public `/api/health` OK; `/`, `/shorts`, `/agent`, `/settings` and `/api/categories`
  return 200; DB integrity `ok`; profiles, roles and both PIN records unchanged; saved media served HTTP 206
  and decoded 20 frames; the deployed bundle contains the new brief-autofill strings and the backend exposes
  both autofill routes; the running image reports every new judge/planner prompt line and `future_dated`.
  Live `autofill-brief` on prod returned a usable brief for "Space for kids".
- Rollback: `docker tag watchcraft:rollback-20261102-brief-autofill watchcraft:latest` and rerun the compose
  command (no schema change in this release, so no data restore is needed).
- Still open: B-008 (merge pause), B-019 (browser egress), T-069 (non-YouTube providers), and the physical
  device checks V-002/V-003/V-010/V-027.

## Deployment record — persistent channel availability feedback (`2ec62a9`, 2026-11-02)

- Discovery plans retain up to 32 temporary unavailable-channel records across replanning,
  process restarts and playlist-brief/context invalidation. Records use the actual requested
  public tab URL: equivalent handle spellings/URL variants share evidence, channel IDs retain
  their case, and missing Shorts tabs do not disable videos/streams. The 24-hour retry expires
  automatically. Invalid/malformed/expired history is pruned. Successful extraction clears
  only its exact reference/tab.
- Only definitive `YtUnavailable` results enter this history, including an RSS failure followed
  by an unavailable public-channel fallback. Transient errors and blocking403/429 retain their
  existing retries/backoff. Empty valid channels are not recorded as failures. Explicit family
  seed preferences are retained while unavailable sources are temporarily skipped.
- Planner prompts receive technical failure/retry evidence, separate from taste feedback.
  Deterministic source filtering suppresses repeated references even if the model ignores that
  evidence. Malformed generated channel URLs are rejected before discovery. Up to 12 observed
  exact-name channel records can supply a stable ID after a guessed handle fails; these are
  possible alternatives rather than silently inferred aliases or creator/topic bans.
- Independent review approved the final patch. Full backend suite: **589 passed, six skipped**;
  after the final observed-channel-alternative addition, **77 agent tests passed, one skipped**.
  Frontend check/build passed with the existing three CSS warnings; **four focused browser
  regressions passed** for activity layout and separate feed configuration.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-channel-retry`.
  Rollback image `watchcraft:rollback-20261102-channel-retry` retains `a3dea76`. Original rows
  matched after two isolated initializations; network-isolated server startup and affected
  routes passed. Private configuration and the host GPU override were preserved.
- The exact release reproduced public `@Tasty/shorts`404, fetched two positively verified
  Shorts from stable channel `UCJFp8uSYCjXOMnkUyb3CQ3Q` (`@buzzfeedtasty`), then replanned
  with the existing guarded homelab model at `10.0.10.23:8080` on copied data. The real model
  chose that stable Tasty ID. Equivalent failed handles remained filtered after persisted
  reload/replan. The verification report is retained beside the backup.
- Rollout registered the independently fetched Tasty metadata and observed bad-handle failure
  on the affected feed's plan. It preserved current planner content, family seeds, briefs and
  subscriptions. This was rehearsed on the disposable copy before application with services
  stopped; no hard-coded creator correction exists in application code.
- `DEPLOYED_COMMIT=2ec62a9`; API, worker and downloader run image `sha256:a3b5f9768135a580…`
  with zero restarts; API is healthy and no new service tracebacks were found. Public/local
  health, `/shorts`, `/agent`, `/settings`, live failed-reference suppression and canonical
  alternative availability passed. Integrity/profile/PIN/environment checks passed; every
  playlist field except its normal work timestamp matches the final backup. Saved media
  returned HTTP206 and decoded 20 frames. Baseline: six profiles, 7,213 videos, 267 content
  items and 267 capture jobs. Backup and rollback image are retained.

## Deployment record — playlist-scoped discovery (`a3dea76`, 2026-11-02)

- Profile subscriptions are now optional planner suggestions, with names, handles and up to
  three recent titles. Each playlist explicitly selects up to four current, owned, subscribed,
  unblocked channels. Low-trust blocked channels are excluded. Shorts selections browse the
  public Shorts tab; ordinary playlists use selected RSS sources. Explicit seed sources remain.
- Versioned plans invalidate previous unrestricted subscription rotations. A fingerprint of
  the playlist brief and source constraints invalidates generated queries, channels and
  subscriptions after edits. If replanning fails, only current explicit sources remain and
  their rotation keeps its position. User briefs, seeds and subscriptions are preserved.
- The title screen receives the entire brief and honors a valid all-off-topic result. Only
  actual model failures retain the existing full-judge fallback. RSS provenance now includes
  its channel ID; planning receives category-scoped search/channel/RSS outcomes, including
  recovered channel provenance for historical generic RSS rows.
- Independent review approved the final patch. Full backend suite: **580 passed, six skipped**;
  after the final context/failure-path refinements, **69 agent tests passed, one skipped**.
  Frontend check/build passed with the existing three CSS warnings; **10 agent/Shorts browser
  regressions passed**, including local-only playback and mobile pagination.
- Fresh online and stopped-service backups: `/root/compose/watchcraft-backups/20261102-pre-playlist-relevance`.
  Retained rollback image: `watchcraft:rollback-20261102-playlist-relevance` (previous `b03cce0`).
  The release initialized a restored database twice without changing original rows and passed
  network-isolated server startup, health and affected routes.
- Real configured-model rehearsal used only the verified existing private endpoint at
  `10.0.10.23:8080`, with a destination guard and isolated database. Cooking selected Sorted Food
  and Poppy Cooks; cooking Shorts selected Poppy Cooks. Hacker news produced technology-focused
  queries and three selected subscriptions. The report is retained beside the backup.
- Re-screened 13 historical pending RSS candidates on the isolated copy. Guarded rollout
  cleanup rejected only three unambiguously unrelated hardware clips in cooking Shorts,
  checking candidate ID, category, video, title, prior status and source before mutation.
  Accepted/history rows were retained; technology candidates under a terse Hacker news brief
  remain for full review rather than a manual interpretation of that brief.
- `DEPLOYED_COMMIT=a3dea76`. API, worker and downloader run image `sha256:72aad76a613defee…`
  with zero restarts; API is healthy. Public/local health, `/shorts`, `/agent`, `/settings`,
  live subscription-source policy across all enabled playlists, database integrity,
  profile/PIN/config checksums and saved-media HTTP206 plus 20 decoded frames passed.
  Stopped-service baseline: six profiles, 7,193 videos, 267 content items and 267 capture jobs.


## Deployment record — public Shorts discovery recovery (`b03cce0`, 2026-11-02)

- Reproduced public `@Tasty` channel auth-check errors and RSS404 for Level1Techs
  (`UC4w1YQAJMWOz4qtxinq55LQ`). Dedicated feed channel discovery incorrectly requested
  `/videos`; it now selects `/shorts`. Validated public channel tabs use yt-dlp's
  supported `youtubetab:skip=authcheck` option; private playlist/import/cookie-test
  extraction remains unchanged. Public channel URL validation preserves shared URLs
  and encoded handles while rejecting non-YouTube hosts and private feed paths.
- RSS unavailability now gets one public-channel fallback with a separate channel
  rate-limit turn. Blocking403/429 retains normal backoff. Failed RSS checks update
  their attempt timestamp so they cannot keep taking priority over other sources.
- New additive `video.shorts_verified` records positive public Shorts-tab/URL evidence.
  Full watch-page metadata cannot erase that classification on 60–180second Shorts;
  older duration-only guesses still remain correctable. Existing rows default to false.
- The cooking channel is `@buzzfeedtasty`, stable ID `UCJFp8uSYCjXOMnkUyb3CQ3Q`.
  `@Tasty` itself returned404 after the misleading auth gate was removed. Live search
  and the correct public Shorts tab confirmed identity. One affected Shorts discovery
  plan was repaired to use that verified ID, retaining its other fields and saving
  the old value in `tasty-plan-before.json` beside the backup. User seed preferences,
  real profile PINs, cookies and proxy configuration were not replaced.
- Lead review inspected the actual changes; a separate reviewer could not be started
  because the agent thread limit was reached. **575 backend tests passed, six skipped**.
  The actual release image fetched two verified Shorts each from Tasty and Level1Techs
  using copied production connection settings. Migration ran twice on an isolated fresh
  backup and preserved original video/feed/profile/settings fields. Network-isolated
  server startup, health and Shorts delivery passed. No frontend behavior changed.
- Backup: `/root/compose/watchcraft-backups/20261102-pre-channel-recovery`, including
  online/stopped-service SQLite, private configuration, source and data extras. Rollback
  tag: `watchcraft:rollback-20261102-channel-recovery` (previous `9820424`). The extra
  video column is additive and older images ignore it.
- `DEPLOYED_COMMIT=b03cce0`; API, worker and downloader use image `sha256:b135d1aa77c4c81c…`
  with zero restarts. Public/local health, database integrity and profile/PIN/environment
  checks pass. Final baseline: six profiles, 7,157 videos, 262 content items and 262 capture
  jobs. Existing independent/local-only feed playback stays unchanged.

## Deployment record — separate local-only feeds (`9820424`, 2026-11-02)

- Corrects the earlier mixed Shorts stream. `/shorts` opens an explicit feed picker.
  Settings → Feeds reuses playlist-style briefs, sources, language, thresholds and
  queue sizes with second-based short-video durations. Feeds have a separate category
  kind; existing categories remain playlists and are never silently converted.
- The feed API requires an owned feed, excludes watched/unaccepted/unfinished clips,
  and verifies a readable, nonempty local file inside the media root. The player uses
  only `/api/video/{id}/file`; Shaka, YouTube manifests, proxy playback, streaming fallback
  and streaming warmup links were removed from the feed flow. Missing files offer a
  local availability refresh. Category-style feed links redirect to the picker before
  requesting a playlist grid or streaming warmup. The unused floating cast control is
  absent from Shorts.
- Accepted feed clips enter the downloader even when regular playlist auto-downloads
  are manual. Master storage/agent controls, pause, quota and backoff remain effective.
  Dedicated feeds ignore Hide Shorts while regular playlists retain that preference.
  Collection can be paused while existing local clips remain playable.
- Independent cross-review approved backend and frontend changes. Backend: **554 passed,
  six skipped**, followed by **five focused tests**, including added ownership/PIN cases.
  Frontend check/build passed with the existing three CSS warnings. **25 focused settings
  and feed tests passed**. The broader browser run passed 142 tests with one opt-in skip
  and a malformed synthetic-touch fixture failure; after correcting the Touch identifiers
  and target, **all 10 feed acceptance tests passed**, including phone swipes/pagination,
  independently configured feeds, real local MP4 decoding and zero stream/proxy requests.
- Fresh backup: `/root/compose/watchcraft-backups/20261102-pre-local-feeds`; rollback image
  `watchcraft:rollback-20261102-local-feeds` retains the previous `ebc5588`. Online and
  stopped-service SQLite snapshots, source/private configuration and data extras are
  preserved. The additive migration ran twice on a fresh restored copy; all existing
  table fields and playlist defaults matched. The final image booted without external
  networking and served a local clip with HTTP 206, then decoded 20 frames successfully.
- Existing playlists are preserved. New feeds are configured explicitly through the picker
  or Settings → Feeds. Physical phone/TV acceptance is still deferred by the user and
  tracked in the external vault.
- Later rollback note: older images do not understand the new category kind. After real
  feeds have been created, pause their collection (`enabled=0` for `kind='shorts'`) before
  an older-image rollback so the old curator does not process them as ordinary playlists.
  Preserve the rows and local media; no destructive database restore is required.
- Production runs image `sha256:bf2118c07e85ab51…` on API, worker and downloader with
  zero restarts; `DEPLOYED_COMMIT=9820424`. Public/local health passed. Database integrity,
  original playlist kinds, profile/PIN checksums and `.env`/NVIDIA override checks passed.
  The stopped-service baseline preserves six profiles, 7,149 videos, 262 content items
  and 262 capture jobs. The live feed API requires a selection and initially lists no
  automatically invented feeds. Public Shorts/settings pages return 200; existing saved
  media returns HTTP 206 and decodes 20 frames.

## Deployment record — reviewed features (`ebc5588`, 2026-11-01)

- Reviewed `db3a28c..8ac84a1`: curated YouTube Shorts swipe feed, capture work in its
  own bounded lane, and semantic search reporting its comparison capacity. TikTok and
  other short-video providers are outside this shipped implementation and tracked in
  the external vault.
- Review fixes `624727b..ebc5588`: deduplicate Shorts in SQL before paging; exclude
  loaded IDs so finished clips cannot shift later pages; serialize player attachment
  and destruction, discard stale async completions, preserve playback retry, advance
  automatically at page boundaries, and keep delayed feedback tied to its original clip.
  Busy capture dispatch no longer consumes a retry attempt. Shorts manifests carry the
  selected profile only to the same-origin manifest endpoint. Fullscreen layout removes
  the shell sidebar; scoped keyboard-focus rules preserve fixed/absolute control positions.
- Independent review approved the final changes. Backend: **550 passed, six skipped**.
  Frontend check/build passed with the existing three CSS warnings. All **12 focused
  Shorts checks** passed, including actual FFmpeg DASH media with distinct decoded sizes,
  advancing playback time, manifest recovery, stale load/unmount races, feedback,
  pagination and phone gestures. Rendered screenshots were inspected. The complete
  browser suite passed **144 tests**, with one opt-in live-service test skipped, in 6.7 minutes.
- Fresh backup: `/root/compose/watchcraft-backups/20261101-pre-reviewed-features` with
  verified online/stopped-service SQLite snapshots, private configuration, source and
  data extras. Rollback tag: `watchcraft:rollback-20261101-reviewed-features` (previous
  `3b4a03c`). The final image initialized an isolated backup twice with unchanged profile,
  settings, video, content, capture and generated-subtitle rows. A network-isolated server
  passed health and `/shorts` startup checks; copied production feed queries returned
  12/1/0/0/0/12 unwatched Shorts without duplicates, and semantic capacity reporting passed.
- Deployment used rsync without deletion and preserved `.env` and `compose.host.yaml`.
  `DEPLOYED_COMMIT=ebc5588`; API, worker and downloader use image `sha256:28f7cd7d23e8aa31…`
  with zero restarts. Public/local health passed; database integrity is `ok`; profile/PIN
  checksums match the stopped-service baseline of six profiles, 7,116 videos, 223 content
  items and 223 capture jobs. The running image returned 12 eligible Shorts for profile 1;
  semantic capacity/lane reporting checks passed. Public `/shorts`, `/find` and `/team`
  returned 200; a saved video returned HTTP 206 and decoded 20 frames.
- Physical phone/TV acceptance remains deferred by the user and tracked externally.
  The Shorts feed follows existing playlist duration and Hide Shorts preferences; this
  release preserves those preferences. Disable Hide Shorts in Settings → Extras and allow
  short durations in playlists to keep curators collecting new clips.

## Deployment record — generated subtitles (`3b4a03c`, 2026-11-01)

- Release `8e62bcb..3b4a03c` adds a Subs menu with on-demand local STT generation,
  progress/retry and persistent alternative VTT tracks. YouTube captions and Off remain
  selectable. Settings → Player exposes the shared speech URL, model, masked key,
  language, enable switch and draft connection test; voice search uses those live settings.
- Verified service: `http://10.0.10.73:8011/v1`, model `Qwen/Qwen3-ASR-1.7B`, backed by
  `/root/compose/stt-qwen-wyoming`. No changes to that service. It rejects timestamped
  `verbose_json`, so this implementation uses short pause-aware chunks and explicitly
  labels approximate cue timing. One video runs at a time; five pending jobs, four-hour
  video limit, durable chunk progress, total request deadlines and bounded temporary audio.
- Validation: full backend suite **543 passed, six skipped**, then **14 generated-subtitle
  tests passed**, including extra deadline and saved-audio coverage. Frontend check/build
  passed with the existing three CSS warnings. Earlier integrated settings/player/voice
  checks passed 27 tests; final caption suite passed **six**, including the real Qwen service.
  A 15-second excerpt of an already saved public video was transcribed and displayed in
  the player. Screenshot review exposed dim captions behind controls; cue placement now
  moves above visible controls and was rechecked visually. The release container also
  generated real Qwen captions using disposable data.
- Fresh backup: `/root/compose/watchcraft-backups/20261101-pre-generated-subs`, including
  online and final stopped-service SQLite snapshots, private configuration, source and
  data extras. Rollback image: `watchcraft:rollback-20261101-generated-subs` (previous
  `693fd02`). Isolated backup initialized twice with the final image; original profile,
  settings, video and content rows were preserved. The new table is additive and older
  images ignore it; rollback does not require restoring the live database.
- Production rolled out with rsync without deletion, preserving `.env` and `compose.host.yaml`.
  `DEPLOYED_COMMIT=3b4a03c`; API, worker and downloader use image `sha256:5872492ac908ee86…`
  with zero restarts. Public/local health passed, database integrity is `ok`, and the final
  baseline retains six profiles, 7,097 videos, 223 content items and 223 capture jobs. Profile
  and PIN checksums match; effective speech endpoint/model availability was checked inside
  the live API. A saved video returned HTTP 206 and decoded 20 frames successfully.
- Physical TV/projector/phone acceptance remains deferred by the user and tracked in the
  external vault. Browser and service probes establish neither remote-control nor casting
  acceptance on those devices.

## Deployment record — basic reliability (`693fd02`, 2026-11-01)

- Covers `a8f7c81..693fd02`: scanned-PDF OCR integration, explicit OCR truncation notices,
  official NVD API recovery, browser rendering refused on every host, complete-word curator
  feedback, and the screen-forgetting pairing race. Tests now isolate background dispatch,
  compare structured migration versions, reset memory fixtures, select a profile explicitly,
  and check the intended report finding and loaded video card.
- Release verification: **515 backend tests passed, six skipped; all 128 browser tests passed**
  together in 5.9 minutes. Frontend check/build passed with the existing three CSS compatibility
  warnings. Independent review approved the fixes and acceptance checks.
- Backup: `/root/compose/watchcraft-backups/20261101T1515-basics-a65a79e` contains a verified
  online database, data extras, private configuration, previous source and a stopped-service
  `final-before-rollout.sqlite3`. Rollback tag: `watchcraft:rollback-20261101T1515-basics`.
  Final snapshot: six profiles, 7,012 videos, 200 content items and 200 capture jobs.
- The backup initialized twice with the final image on an isolated restore. A release candidate
  also passed two server starts against that copy with networking disabled. A real image-only PDF was read by the shipped OCR binaries
  (76 characters, no truncation); a failed NVD advisory recovered 1,078 characters through its
  official API. The restored profile checksum matched the backup. Disposable data and intermediate
  release images were removed afterward.
- Source copied with rsync **without `--delete`**. `.env` and the NVIDIA host override were
  unchanged. API, worker and downloader run image `sha256:cffebd09cb0f1139…`; `DEPLOYED_COMMIT`
  is `693fd02`. Public and local health pass, all three app containers have zero restarts, database
  integrity is `ok`, and profile/PIN records match the final stopped-service snapshot.
- Live acceptance: `/`, `/sources`, `/team`, `/settings` and `/tv` return 200; a saved video returns
  HTTP 206 and decodes 20 frames from a bounded range. Both tracked YouTube cases (`dQw4w9WgXcQ`,
  `BYVZh5kqaFg`) served video/audio range requests and decoded five video frames at 360p during
  validation. Those probes do not establish physical-device acceptance or eliminate intermittent
  upstream restrictions. Physical TV/phone checks were deferred at the user's request.
- Requeued 38 failed NVD captures with staggered initial due times. The original job state is
  archived as `nvd-retry-before.json` beside the deployment backup. **All 38 recovered:** all 44
  NVD items now have local text and complete jobs, with no NVD errors. A scheduled curator also
  found and captured 20 additional items. Final state: 220 items/vectors, 198 complete captures,
  13 failed and nine partial; all vectors have valid binary lengths and integrity is `ok`. The
  remaining failures include publisher access restrictions, a certificate failure, an unreadable
  page, a timeout and a page over the HTML size limit; those limits were not weakened.
- No schema change. Rollback to the retained `a8f7c81` image is database-compatible: tag
  `watchcraft:rollback-20261101T1515-basics` as `watchcraft:latest`, then run the existing three-file
  Compose command with `up -d --no-build --wait`, and restore the prior `DEPLOYED_COMMIT` marker.
  Restore the backed-up source before rebuilding the old release. Do not restore the database
  merely to revert this image, because that would discard subsequent discoveries and captures.


## Deployment record — semantic storage, bug fixes, news pictures, capture rescue (`a8f7c81`, 2026-11-01)

- Covers `30ed766..a8f7c81`, twelve commits: semantic vectors as float32 BLOB with migration v3 and
  `MAX_COMPARE` 20,000; six bug fixes (playing copies never evicted, card download status, live
  download progress, stacked Save bars, `httpx2`, slug words in curator feedback); news pictures and
  feed presentation; curator creation during Source Scout accept; capture rescue.
- Backend suite: 489 passed, 6 skipped. `test_sitemap_cursor_is_per_curator` failed in the full run and
  passes solo and per-module — the known B-012 flake, unrelated. Svelte check: zero errors, three CSS
  compatibility warnings. Browser tests: team, hub, content, source-scout, navigation, offline,
  settings-walk, category-playlist all passed.
- Backup: `/root/compose/watchcraft-backups/20261101T100114Z-pre-rescue` — online SQLite backup
  (integrity `ok`, 6 profiles, 6,856 videos, 177 content items, 6 curators, 9 sources, 177 vectors,
  177 capture jobs, schema v2) plus the three compose files, `DEPLOYED_COMMIT` and the env archive.
  Rollback image: `watchcraft:rollback-20261101T100114Z-30ed766` (`3c0e15824e0a`).
- Rollout used rsync **without** `--delete`; 53 source files changed, nothing removed. Image rebuilt
  (1.2 GB → 1.94 GB) and now carries chromium, tesseract-ocr and bubblewrap. All four containers
  healthy. `DEPLOYED_COMMIT` is `a8f7c81`; API, worker and downloader run `watchcraft:latest`
  (`sha256:43f9b5677b18`).
- Migration v3 ran on start: schema version 3, all 177 vectors stored as `blob`, zero rows whose
  length disagrees with `dim`, and every table count unchanged. `PRAGMA quick_check` is `ok`.
- Verified after rollout: health 200 locally and publicly; `semantic.available()` true with 177 of 177
  items indexed and a live search returning hits; `MAX_COMPARE` 20,000; `/hub/items/118/image` returns
  a real 2,902-byte PNG through the proxy; the deployed bundle contains the news `story-meta`, the
  "Recover unreadable pages" toggle and "New curator"; `local_library` kept `asset_max_mb` 4096 and
  gained `rescue: true`; no tracebacks.
- **`render` does not work in this container.** bubblewrap cannot create a mount namespace: the host's
  `/` is a shared mount and the container lacks `CAP_SYS_ADMIN`, so bwrap exits "Failed to make /
  slave". Making it work needs `cap_add: [SYS_ADMIN]` plus seccomp and apparmor unconfined — the
  capability that enables container escape, for one of seven rescue tools. Not granted.
  `sandbox_works()` probes once and `render` declines; the other six tools run. Recorded in
  `docs/SECURITY.md` and `compose.yaml`.
- Not verified: the hub UI flows were checked at the bundle and API-function level, not by clicking
  through as an administrator. Profile 1 is a child, so hub endpoints correctly return 403 for it, and
  real profile PINs were not touched.
- Rollback: `docker tag watchcraft:rollback-20261101T100114Z-30ed766 watchcraft:latest` and rerun
  `docker compose -p watchcraft -f compose.yaml -f compose.watchcraft.yaml -f compose.host.yaml up -d
  --no-build --wait` from `/root/compose/watchcraft`. The vector repack was **in place**, so the old
  image reads JSON text and would fail on the repacked rows: restoring
  `20261101T100114Z-pre-rescue/bt.sqlite3` is required, with the application services stopped first.


## Deployment record — role probes and embeddings URL (`30ed766`, 2026-11-01)

- Covers `43cc914..30ed766`. `/agent/llm-test` takes a role, so the worker and embeddings servers can be
  tested from Settings → AI instead of waiting for a run; the probe resolves the same endpoint, key and model
  the runtime would use. The embeddings probe posts one word to `/embeddings` and reports the vector size —
  dimensions are read from the response and stored per model, so there is nothing to configure.
- Fixed a real defect found while checking the live configuration: a pasted `.../v1/embeddings` was posted to as
  `.../v1/embeddings/embeddings` and answered 404, so semantic search could never have worked with that value.
  `semantic.base_url()` strips a trailing `/embeddings`, and the role probe uses the same normalisation.
- No schema change.
- Backend suite: 461 passed, 6 skipped, no failures. Svelte check: zero errors, three CSS compatibility warnings.
  Browser tests: settings-walk 14, llm-providers 3 and welcome 3 passed.
- Backup: `/root/compose/watchcraft-backups/20261101T075743Z-pre-role-tests` (online SQLite, integrity `ok`;
  config archive). Rollback image: `watchcraft:rollback-20261101T075743Z-43cc914`.
- Rollout used rsync **without** `--delete`; all four containers healthy. `DEPLOYED_COMMIT` is `30ed766`; API,
  worker and downloader run `watchcraft:30ed766` (`sha256:3c0e15824e0a…`). Health passes locally and publicly,
  no tracebacks after start.
- Live acceptance: the configured embeddings server (`http://10.0.10.73:8082/v1`, model `embeddinggemma`)
  resolves correctly and `semantic.available()` is true; the scheduler sweep embedded 32 items at 768 dimensions.

## Deployment record — three AI roles (`43cc914`, 2026-11-01)

- Covers `40aa983..43cc914`. The AI tab now groups Judge, Worker and Embeddings, each with its own optional server
  and key. Embeddings may point at their own endpoint: a separate server never receives the judge's key, so a typo
  cannot send one service's credential to another, and a key set without a separate server means "same server,
  different credential". Both keys are redacted and preserved across saves, and a server URL that is not http(s) is
  refused rather than saved. The worker and embeddings groups used a `.grid` class that was never defined, so the
  fields stacked full width; it is defined now. The welcome guide reuses this component, so it shows only the judge
  connection — onboarding should not ask for three endpoints.
- No schema change. `config.py` gains `embed_base_url` and `embed_api_key`, both empty by default.
- Backend suite: 456 passed, 6 skipped, no failures. Svelte check: zero errors, three CSS compatibility warnings.
  Browser tests: welcome 3, settings-walk 14 and llm-providers 3 passed. The full suite reports 122 passed and the
  five known B-011 flakes.
- Test fixes for the rename: llm-providers and welcome use the new labels, and the settings walk now puts the caret
  at the end of a text field before pressing a direction. A field with a value consumes Left/Right to move its
  caret, so the old harness left the caret mid-value and could never arrow out to the right.
- Backup: `/root/compose/watchcraft-backups/20261101T074531Z-pre-embed-endpoint` (online SQLite, integrity `ok`,
  6 profiles, 6,767 videos, 6 curators, 151 content items; config archive). Rollback image:
  `watchcraft:rollback-20261101T074531Z-40aa983`.
- Isolated restore on `127.0.0.1:6699`: health 200, no tracebacks, integrity `ok`. The copy was removed.
- Rollout used rsync **without** `--delete`; all four containers healthy. `DEPLOYED_COMMIT` is `43cc914`; API,
  worker and downloader run `watchcraft:43cc914` (`sha256:503bb3d32b03…`). Health passes locally and publicly, no
  tracebacks after start, the live settings show all three roles with the optional fields empty, and the served
  bundle carries the Judge/Worker/Embeddings labels.

## Deployment record — judge and worker models (`40aa983`, 2026-11-01)

- Covers `168c120..40aa983`, the last open task (T-058). One model did everything, so a big model was spent
  screening search results and summarizing captured text. `llm._cfg(role)` now resolves an endpoint per role: the
  judge keeps the existing `model`, `base_url` and `api_key`; the worker uses `worker_model`, `worker_base_url`
  and `worker_api_key`, each falling back to the judge's value when unset, so a single-model setup behaves exactly
  as before. `chat()` and `chat_json()` take `role="judge"` by default and `_request` resolves the endpoint from
  it. Screening, captured-text summaries and playlist keyword suggestions pass `role="worker"`; verdicts,
  planning, review, reports, briefings, meme explanations and ranking stay on the judge. Settings → AI gains the
  three worker fields, with the key redacted and preserved across saves, and pointing the worker at a new server
  without a key is refused rather than silently reusing the judge's. The existing "Context by model" table already
  breaks requests down by model, so the split is observable without new UI.
- No schema change: `models.py`, `hub/models.py`, `hub/migrate.py` and `db.py` are untouched. `config.py` gains
  three settings keys with empty defaults, so nothing changes until an administrator sets a worker model.
- Backend suite: 452 passed, 6 skipped, no failures. Svelte check: zero errors, three CSS compatibility warnings.
  Browser tests for the touched area: settings-walk 14 and llm-providers 3 passed.
- Backup: `/root/compose/watchcraft-backups/20261101T070050Z-pre-t058` (online SQLite, integrity `ok`, 6 profiles,
  6,743 videos, 6 curators, 151 content items; config archive). Rollback image:
  `watchcraft:rollback-20261101T070050Z-168c120`. Separate media volume preserved.
- Isolated restore on `127.0.0.1:6699` with the new image: health 200, no tracebacks, integrity `ok`. The copy was
  removed.
- Rollout used rsync **without** `--delete`; compose project `watchcraft` with `compose.yaml`,
  `compose.watchcraft.yaml` and `compose.host.yaml`; all four containers healthy. `DEPLOYED_COMMIT` is `40aa983`;
  API, worker and downloader run `watchcraft:40aa983` (`sha256:f3210c60bf1a…`). Health passes locally and
  publicly, no tracebacks after start, and the live settings show `model: currentmodel` with an empty
  `worker_model` — the unchanged single-model behaviour.


## Deployment record — P7 hardening (`168c120`, 2026-11-01)

- Covers `a0e551a..168c120`, completing P7. Mostly verification that had never been written down, plus one
  real defect the new guard found. `tests/test_recovery.py`: interrupted curator runs are failed and their lease
  released, a stale capture lease is re-claimed, a live one is left alone, and a job for a profile that lost
  access is failed rather than run. `tests/test_performance.py` counts SQL statements instead of timing and
  found the home feed issuing four statements per playlist, two of them redundant — `_watched_ids` is now cached
  per request and the home feed skips the ownership lookup it had already proved, so four became two.
  `tests/tv.spec.ts` covers TV mode (collapsed sidebar, small drawer, video search instead of the command
  palette, remote-only navigation, switching back). `tests/mobile.spec.ts` covers the phone bottom bar, no
  sideways scroll on five pages, 40px tap targets and top bar reachability. `tests/a11y.spec.ts` covers
  accessible names on seven pages, alt text, labelled fields, no positive tabindex, one h1 and a visible focus
  ring. `tests/pwa.spec.ts` covers the manifest fields, the maskable icon, every icon resolving as a real PNG,
  and the declared theme colour and viewport. `docs/SECURITY.md` records the trust boundaries, what each control
  covers, and the known limits stated plainly.
- No schema change in this range: `models.py`, `hub/models.py`, `hub/migrate.py`, `db.py` and `config.py` are
  untouched.
- Backend suite: 446 passed, 6 skipped, no failures. Svelte check: zero errors, three CSS compatibility
  warnings. Full Playwright suite: 123 passed and the five known B-011 flakes (`scout-report`, `team`,
  `watchers` ×3), which fail identically on a stashed clean tree. The 22 new browser tests all pass.
- Backup: `/root/compose/watchcraft-backups/20261101T044247Z-pre-p7` (online SQLite, integrity `ok`, 6 profiles,
  6,581 videos, 6 curators, 151 content items, 20 meme examples; config archive). Rollback image:
  `watchcraft:rollback-20261101T044247Z-a0e551a`. Separate media volume preserved.
- Isolated restore on `127.0.0.1:6699` with the new image: health 200, no tracebacks, integrity `ok`, 6 profiles.
  The copy was removed.
- Rollout used rsync **without** `--delete`; compose project `watchcraft` with `compose.yaml`,
  `compose.watchcraft.yaml` and `compose.host.yaml`; all four containers healthy. `DEPLOYED_COMMIT` is
  `168c120`; API, worker and downloader run `watchcraft:168c120` (`sha256:587f491e0312…`). Health passes
  locally and publicly, no tracebacks after start, and `/`, `/memes`, `/sources`, `/settings` and `/find` all
  return 200.


## Deployment record — P6 advanced (`a0e551a`, 2026-11-01)

- Covers `c4ce003..a0e551a`, completing P6. Notifications (`fad2d39`): alert delivery to a JSON webhook, a Home
  Assistant webhook and SMTP email, driven from the scheduler past a stored cursor so a restart neither replays
  nor loses alerts; one failing channel never blocks the others and a broken channel never fails a curator run.
  Settings → Notifications configures them with a Send test action, and the email password is redacted. Desktop
  notifications are opt-in per browser and poll the alerts endpoint; there is no push server. Source quality
  (`fad2d39`): discoveries, acceptance rate and last contribution counted from `CuratorDiscovery`, with a
  productive/thin/noisy/idle verdict beside health on the Sources page. Providers (`fad2d39`): dev.to (the first
  query word becomes a tag) and Lobste.rs stories; Bluesky and Reddit were evaluated first and both answer 403 to
  datacenter IPs, so neither is offered. Relevance and search (`a0e551a`): profile-wide taste learned from saved,
  favourite, rated and dismissed items nudges a score ±5 and never past the keyword gate; semantic search indexes
  items through an optional embeddings model and powers Search by meaning in Find.
- Schema: one additive table, `itemvector` (item_id + model primary key, vector, dim). No existing column changed.
- Backend suite: 439 passed, 6 skipped, plus the known B-012 flake in the full run (passes solo). Svelte check:
  zero errors, three CSS compatibility warnings. Browser tests for the touched areas: settings-walk 20 (now
  covering the Search and Notifications tabs), hub 4, source-scout 1 passed.
- Backup: `/root/compose/watchcraft-backups/20261101T041605Z-pre-p6` (online SQLite, integrity `ok`, 6 profiles,
  6,543 videos, 6 curators, 151 content items, 20 meme examples, 0 alerts; config archive). Rollback image:
  `watchcraft:rollback-20261101T041605Z-c4ce003`. Separate media volume preserved.
- Isolated restore on `127.0.0.1:6699` with the new image: health 200, no tracebacks, integrity `ok`, counts
  unchanged, and `itemvector` created. The copy was removed.
- Rollout used rsync **without** `--delete`; compose project `watchcraft` with `compose.yaml`,
  `compose.watchcraft.yaml` and `compose.host.yaml`; all four containers healthy. `DEPLOYED_COMMIT` is `a0e551a`;
  API, worker and downloader run `watchcraft:a0e551a` (`sha256:ac125099bfb6…`). Health passes locally and
  publicly; no tracebacks after start; `itemvector` exists on production.
- In-container acceptance (the hub and admin routes need a PIN-unlocked profile, and four child profiles exist):
  `semantic.available()` reports "Set an embeddings model under Settings → AI." with 151 items and 0 indexed,
  `notify.channels()` reports every channel off, and `notify.dispatch()` skips with "no channels configured" —
  the honest unconfigured state rather than a silent failure.


## Deployment record — screen management and Meme Radar autonomy (`c4ce003`, 2026-11-01)

- Covers `c72081b..c4ce003`. Screen management (`e3619bf`): administrators remove a screen from the sender
  side, revoke one profile's pairing, and rotate a pairing code; Settings gains a Screens tab and the Play on
  picker gains "Forget this screen". Deleting a profile drops its pairings and any command it left in a
  screen's mailbox. Meme Radar (`28ccbf1`, `292f85d`, `67e4500`, `c4ce003`): the analysis sweep runs at the top
  of every scheduler tick instead of behind the agent-slot gate, `/memes` gains a Refresh radar action, a meme
  curator with no working public source probes public Mastodon instances with its own queries and creates or
  re-points its source, a run whose every item was rejected for its content type now says so instead of
  reporting `ok`, the curator form offers Mastodon as a source, and meme cards show the whole picture with a
  quiet caption. Image memes are analyzed as soon as their image lands, like clips already were.
- No schema migration: `models.py`, `hub/models.py`, `hub/migrate.py` and `db.py` are unchanged in this range.
- Backend suite: 424 passed, 6 skipped. Svelte check: zero errors, three CSS compatibility warnings. Browser
  tests for the touched areas: memes 4, hub 3, local-library 1, playback 2, settings-walk 14 passed. The full
  Playwright suite reports 96 passed and the six known B-011 flakes (`scout-report`, `team`, `watchers`), which
  fail identically on a stashed clean tree.
- Backups: `/root/compose/watchcraft-backups/20261101T032749Z-pre-meme-radar` (online SQLite, integrity `ok`,
  6 profiles, 6,507 videos, 6 curators, 131 content items, 2 playback targets, 8 sources; config archive) with
  rollback image `watchcraft:rollback-20261101T032749Z-c72081b`, and
  `/root/compose/watchcraft-backups/20261101T034552Z-pre-meme-cards` with rollback image
  `watchcraft:rollback-20261101T034552Z-67e4500`. Separate media volume preserved.
- Isolated restore of the first backup on `127.0.0.1:6699` with the new image: health 200, no tracebacks,
  integrity `ok`, counts unchanged. The copy was removed.
- Rollout used rsync **without** `--delete`; a before/after listing showed nothing missing. Compose project
  `watchcraft` with `compose.yaml`, `compose.watchcraft.yaml` and `compose.host.yaml`; all four containers
  healthy. `DEPLOYED_COMMIT` is `c4ce003`; API, worker and downloader run `watchcraft:c4ce003`
  (`sha256:e5c457c79505…`). Health passes locally and publicly; no tracebacks after start.
- Live acceptance on production: the Meme Tracker (curator 4) ran with zero sources, the autopilot added
  `https://mastodon.social`, and the run collected 20 memes from 281 source items with no errors; its timeline
  shows `source_repaired`. The next sweep analyzed the 16 image memes that were waiting, leaving 20 examples and
  2 counted community trends. No profile PINs were read or changed; the run was triggered in the container
  because the owning profile is PIN-protected.


## Deployment record — meme videos and live Mastodon (`c72081b`, 2026-10-31)

- Covers `51b5666..c72081b`: local MP4/WebM meme playback with native controls and seeking, capture status
  refresh/retry, 25 MB/three-minute clip limits, decoded-frame validation with network protocols disabled,
  exact video identity rebuilt after late capture, and authenticated GET/HEAD/single-range video assets.
  Reuses existing asset tables and storage cap; no schema migration.
- Mastodon ingestion validates the original HTTPS source, accepts public original posts only, supports instance
  and explicit hashtag URLs without broadening the latter, selects playable attachments with separate posters,
  and reports instances requiring authenticated timeline access. Independent provider and video reviews approved.
- Full backend suite: 412 passed, 6 skipped. Final video-specific regression run: 5 passed. Svelte check: zero
  errors, three CSS compatibility warnings; production build and six browser tests passed, including actual MP4
  playback, seeking and drawer cleanup.
- Backup: `/root/compose/watchcraft-backups/20261031T192708Z-pre-meme-video`, including verified SQLite,
  data extras and source/config archive, plus the immediate pre-rollout DB. Rollback image:
  `watchcraft:rollback-20261031T192708Z-51b5666`. Separate media volume preserved.
- Isolated restored backup started twice with integrity `ok` and unchanged original counts: 6 profiles,
  6,157 videos, 3 curators, 69 content items and 1 item-state row. Background work was disabled on the copy.
  A temporary Meme Tracker on the production host collected 30 real public Mastodon posts; a second run added
  zero duplicates. A real 83,978-byte clip was downloaded, frame-validated and served with HTTP 206. Real image
  captures produced a counted, sparse `newly_observed` trend. No sources were added to real profiles.
- API, worker and downloader use image `88052757…` (`watchcraft:c72081b`, also `latest`);
  `DEPLOYED_COMMIT` is `c72081b`. Local/public health and DB quick check passed; host override and profile PIN
  hashes matched their pre-rollout values. Existing route/API and saved-video playback checks passed.


## Deployment record — P5 Meme Radar (`51b5666`, 2026-10-31)

- Covers `b5a9358..51b5666`: Meme Radar, Mastodon ingestion, image/text identity and deduplication,
  visual format groups, counted trends, save/follow/hide, similar examples and optional AI explanations.
  Review corrected a Cartesian trend query, daily/weekly baseline units, rolling-window sample counts,
  dropped AI context and scalar title handling, filter loading/request loops, sensitive image metadata/previews,
  and profile visibility for duplicate items and format/trend actions. Four new tables are additive.
- Final full backend run: 390 passed, 6 skipped, two scheduler-related test failures (sitemap cursor and shared
  polling). Both passed in an isolated rerun alongside Meme Radar: 25 passed. These suite races are tracked in
  the vault. Svelte check: zero errors, three CSS compatibility warnings; production build passed; five browser
  tests passed, including populated filters, empty topics and sensitive previews.
- Backup: `/root/compose/watchcraft-backups/20261031T191525Z-pre-p5`, including verified online SQLite,
  data extras and source/config archive, plus `immediately-before-rollout.sqlite3`. Rollback image:
  `watchcraft:rollback-20261031T191525Z-b5a9358`. Separate media volume preserved.
- Restored backup started twice with integrity `ok`, preserving 6 profiles, 6,157 videos, 3 curators, 69 content
  items and 1 item-state row. Scheduling was disabled on the copy. Disposable profiles and five image fixtures
  verified grouping, exact trend counts, save/follow, similar examples, profile isolation and child denial.
  The acceptance container was removed.
- API, worker and downloader run image `a350a482…` (`watchcraft:51b5666`, also tagged `latest`);
  `DEPLOYED_COMMIT` is `51b5666`. Host override and all profile PIN records matched their pre-rollout hashes.
  Local/public health, public `/memes`, live Meme Radar APIs and existing routes passed; DB quick check `ok`.
  A saved video returned HTTP 206 and decoded 180 frames with 180 distinct hashes in three seconds.


## Deployment record — P4 content experiences (`b5a9358`, 2026-10-31)

- Covers `7ea4edc..b5a9358`: Discover and Find filtering, conservative news grouping, topic organization,
  Library descriptions and notes, structured recipe/pattern details, cited reports and briefings, alert filters,
  and an inactive research follow-up curator draft. No database migration was required.
- Backend: 375 passed, 6 skipped; Svelte check and production build passed; four Hub, Source Scout and access
  browser tests passed. The known sitemap test race appeared in an earlier full run and passed on the final run.
- Fresh online SQLite backup with integrity `ok`, data extras and source/config archive:
  `/root/compose/watchcraft-backups/20261031T173159Z-pre-b5a9358`. Rollback image:
  `watchcraft:rollback-20261031T173159Z-7ea4edc`. The separate media volume was not copied.
- An isolated restored copy started twice with integrity `ok`; 6 profiles, 6,068 videos, 3 curators, 69 content
  items and 1 item-state row were preserved. Scheduled work was disabled on the copy. P4 routes and profile-scoped
  API checks passed using a temporary copy-only profile; the disposable container was removed.
- Production API, worker and downloader run `watchcraft:b5a9358` (image `964efcad…`); the host override checksum
  matched, local and public health passed, P4 routes returned 200, and database quick check was `ok`. Live Find
  rendered its new filters and returned content results. A saved video returned HTTP 206 and decoded 207 frames
  with 206 distinct hashes. Physical TV acceptance remains tracked separately.

The user asked to stop at a good point and leave a handover. This is a tested Source Scout foundation; the larger
Source Scout and research-team roadmap remains open. **Deployed 2026-10-31:** `10.0.10.73:6646` (public endpoint
`https://wc.tdgs.org`) runs `c72081b` as image `watchcraft:c72081b` (also tagged `latest`) for the API, worker and
downloader. See "Deployment record" below. Pending work is tracked outside the repo (see the local `AGENTS.md`).

## What is implemented

- Sources has a Source Scout panel. A user can research an HTTPS site or a topic; topic searches use the existing,
  configured SearXNG/Brave web-search provider and give a configuration error if neither is enabled.
- Scout looks for advertised RSS/Atom/JSON feeds in HTML and HTTP Link headers, or a few common feed paths. Feeds
  are fetched and parsed before being suggested and are fetched and parsed again before approval. Empty, structurally
  valid feeds can be suggested; this does not claim that they currently contain items.
- When no working feed is found, a deterministic listing watcher can extract same-host links from semantic `article`
  elements. It is suggested only if it actually extracted sample links. This is a deliberately limited fixed rule,
  not a general CSS/XPath or AI-generated watcher.
- Sitemap references from HTML and robots.txt are shown as unverified leads, not claimed to be monitorable sources.
- Explicit approval adds a source to the existing profile-owned registry and may attach it to an existing curator.
  Existing curator scheduling and source health then handle monitoring. Scout does not automatically add sources.
- Runs, preview samples and milestones persist per profile. Milestones reuse `AgentEvent`, and are hidden from the
  legacy global video-agent events endpoint/stream to avoid leaking profile-specific Scout activity. A Scout plan can
  run daily or weekly, and can be paused, resumed or deleted. Jobs are claimed atomically and concurrent research is
  bounded. Converting a profile to child pauses its plans; Hub authorization blocks Scout endpoints for children.
- New tables `scoutplan` and `scoutrun` are additive, created by existing `SQLModel.metadata.create_all` on startup.
  Existing `AgentEvent` rows are used for activity; no existing table columns are changed. Runs interrupted for ten
  minutes are marked failed and allow new work. Research uses the existing hardened HTTPS/public-IP fetcher.

## Validation completed locally

- Complete backend suite: 261 passed, 6 skipped (before the final small feed-validation/interruption checks).
- The final targeted `tests/test_curation.py` and `tests/test_access.py` run passed 49 tests; it covers
  feed discovery and revalidation, HTML listing monitoring, JSON feeds, schedules, cross-profile isolation, and child
  restriction. A separate targeted run including setup passed 50 tests.
- Svelte check: zero errors and warnings. Production frontend build passed. Seven browser tests passed for Scout
  approval/history/schedule UI, child/admin access, and desktop/TV/mobile navigation.
- An earlier full-suite run from the repository root failed two subprocess imports due to the wrong working directory;
  running from `backend/` fixed that. A separate concurrent-first-start SQLite lock failure occurred once and did not
  recur in the following full or targeted runs. One existing Starlette/httpx deprecation warning remains.
- The browser Scout test mocks discovery responses; backend tests exercise discovery using fixtures. No real external
  website or provider acceptance test has been run for this new feature, and no physical TV test has been performed.

## Resume and deployment

1. Inspect `git status`, the branch and the current host state; do not overwrite any newer user changes.
2. Run `cd backend && .venv/bin/pytest tests/test_curation.py tests/test_access.py -q` and, if needed, the full
   backend suite (`.venv/bin/pytest tests -q`). Run `cd frontend && npm run check && npm run build`, then
   `npm run test:e2e -- source-scout.spec.ts access.spec.ts navigation.spec.ts --timeout 45000`.
3. Build the committed revision as a separate Docker image on `10.0.10.73`. Before production rollout, take a fresh
   backup of the current data and config, preserving the separate media directory, `compose.host.yaml` NVIDIA
   override and prior image. The earlier pre-Hub backup is under
   `/root/compose/watchcraft-backups/20261030T090143Z-43f6230`, but predates newer production activity.
4. Restore the fresh backup into isolated directories and run the new image against that copy. Confirm database
   integrity, existing profile/content counts, and creation of `scoutplan` and `scoutrun`; test startup twice.
5. Use a fresh isolated container on the real server for child/PIN and Scout acceptance. Test at least one real
   public feed and one real semantic article listing; use a configured search provider to test topic search if one is
   available. Confirm server egress, profile isolation, rejection/revalidation, curator attachment, and schedule
   pause/resume without altering production profiles. Dispose of the temporary test container/data afterward.
6. Deploy using `/root/compose/watchcraft/compose.yaml`, `compose.watchcraft.yaml`, and `compose.host.yaml` with
   project name `watchcraft`. Keep a rollback image and the fresh backup. Verify health, live Sources UI, actual
   playback and public proxy health; record the deployed code revision and update this handoff.

## Still to build

General declarative selectors and editing/version rollback, sitemap/page-change/API/browser watchers, source repair,
shared source polling, automatic adoption policies, AI relevance and investigation, source health analytics, and the
shared research-team experience. Scheduled Scout searches currently produce suggestions only, and there is no
automatic repair or unapproved source registration. These limitations are also listed in `docs/WATCHCRAFT.md` and
in the local `todo.md` (which is intentionally ignored by Git).

## Deployment record — 2026-10-30

- Local re-verification on `3668357`: backend 262 passed, 6 skipped; svelte-check 0 errors/warnings; production
  build; 7 Playwright tests (Scout, access, navigation) passed.
- Before rollout, prod API ran `880f732`; worker and downloader ran the `43f6230` image. Fresh online SQLite backup
  (integrity `ok`) plus data extras, `.env`/compose config, live source tree and running-image record:
  `/root/compose/watchcraft-backups/20261030T094200Z-pre-3668357`. Rollback image:
  `watchcraft:rollback-20261030T094200Z-880f732`; `watchcraft:43f6230` is also retained. Media directory
  `/mnt/local/localstorage/watchcraft` was not copied (unchanged by this release). `compose.host.yaml` checksum
  verified unchanged.
- Isolated restore of that backup ran `watchcraft:3668357` on `127.0.0.1:6699`, started twice: integrity `ok`,
  6 profiles / 4822 videos / 115 history rows / 17 categories preserved, `scoutplan` and `scoutrun` created.
- Isolated acceptance from the server (real egress), temporary profiles removed afterwards: lwn.net feed discovered,
  revalidated and attached to a curator; anthropic.com/news (no feed) produced an `html_listing` watcher with 35
  sample links, accepted to a curator; non-HTTPS rejected; `127.0.0.1` yields no suggestions; cross-profile run/plan
  access returns 404; plan create/pause/resume/delete; Scout milestones absent from global events; converting a
  PIN-protected adult to child disabled its plan and returned 403 for Scout plans and research. The disposable
  container and restored data were removed.
- Topic search was **not** tested: no SearXNG/Brave provider is configured in production (returns the configuration
  error as designed).
- Deployed with `docker compose -p watchcraft -f compose.yaml -f compose.watchcraft.yaml -f compose.host.yaml up -d
  --no-build --wait`: all containers healthy, local and public `/api/health` OK, live DB quick_check `ok` with Scout
  tables, `/sources` 200 locally and publicly, Scout API 200, deployed frontend bundle matches the local build, and a
  saved offline video served with HTTP 206 and decoded 3 s of distinct frames via ffmpeg.
- Rollback: `docker tag watchcraft:rollback-20261030T094200Z-880f732 watchcraft:latest` and rerun the compose command
  above (the new tables are additive and ignored by the old release). Restore the backup only if data must be reverted.
- Still not done: physical TV remote pass and a real topic-search provider test.

## Deployment record — curator feedback (`7ea4edc`, 2026-10-31)

- Covers `8a9df18..7ea4edc`: "More/Less like this" on findings tunes curator scores; adds `curator.tuned_up` and
  `curator.tuned_down` (JSON, default `[]`) through the additive hub migration.
- Backup (online SQLite `.backup`, integrity `ok`, data extras, config, source, running images):
  `/root/compose/watchcraft-backups/20261031T165936Z-pre-7ea4edc`. Rollback image:
  `watchcraft:rollback-20261031T165936Z-2cf0445` (`3a2cd13f…`, the image production was running). The old release
  ignores the two new columns.
- Isolated copy on `127.0.0.1:6699` from the backup: started twice, no tracebacks; both columns added with `[]` on all
  3 curators; feedback on the newest real finding returned 200 and learned two title words. The copy was removed.
- Rollout with rsync without `--delete`; nothing missing from the live directory.
- Production: API, worker and downloader run `watchcraft:7ea4edc` (`c9a54eb3…`); NVIDIA override checksum matches;
  health passes locally and publicly; quick check `ok`; columns present; `/`, `/curators`, `/team` return 200; no errors.

## Deployment record — discovery stories, child casting, Play on seeking (`2cf0445`, 2026-10-31)

- Covers `1bdeae1..2cf0445`: discovery stories and richer Scout Report home preview (`153655b`, review fixes
  `dea6042`); child profiles pair and cast again, receivers report duration, senders seek (`2cf0445`).
- Backup (online SQLite `.backup`, integrity `ok`, data extras, config, source, running images):
  `/root/compose/watchcraft-backups/20261031T161219Z-pre-2cf0445`. Rollback image:
  `watchcraft:rollback-20261031T161219Z-64d2b70` (`0e08cc92…`, the image production was running).
- Isolated copy on `127.0.0.1:6699` from the backup: started twice, no tracebacks. A child profile listed both screens,
  paired a test screen and sent a seek the receiver picked up; a weekly report built three stories from real runs and a
  research report. The copy was removed.
- Rollout with rsync without `--delete`; nothing missing from the live directory.
- Production: API, worker and downloader run `watchcraft:2cf0445` (`3a2cd13f…`); NVIDIA override checksum matches;
  health passes locally and publicly; quick check `ok`; `/`, `/sources`, `/team`, `/scout-report` return 200; no errors.

## Deployment record — provider metrics, pairing lockout (`64d2b70`, 2026-10-31)

- Covers `f514f64..64d2b70`: source provider metrics and run durations in Team timelines (`e3125cd`, `b7e9b65`);
  pairing lockout after five wrong codes, pairing form submit fix, secure legacy codes, empty details hidden (`64d2b70`).
- Backup (online SQLite `.backup`, integrity `ok`, data extras, config, source, running images):
  `/root/compose/watchcraft-backups/20261031T150002Z-pre-64d2b70`. Rollback image:
  `watchcraft:rollback-20261031T150002Z-f514f64` (`9cf874c2…`, the image production was running).
- Isolated copy on `127.0.0.1:6699` from the backup: started twice, no tracebacks, 6 profiles, both existing screens
  keep their codes. A test screen refused five wrong codes (403) and then the right one (429, locked); Team returned
  4 agents with 20 of 35 timeline steps carrying source metrics and run durations. The copy was removed.
- Rollout used rsync **without** `--delete`, so untracked operational files in the live directory stay; a before/after
  listing showed nothing missing. Files deleted from git must now be removed by hand (none in this range).
- Production: API, worker and downloader run `watchcraft:64d2b70` (`0e08cc92…`); NVIDIA override checksum matches;
  health passes locally and publicly; quick check `ok`; `/`, `/sources`, `/team` return 200; no errors after start.

## Deployment record — search relevance screen, playback pairing (`f514f64`, 2026-10-31)

- Covers `40a9025..f514f64`: off-topic title screen before research, skipping re-uploads of rejected titles,
  subject-anchored planner queries (`287faa0`, `f514f64`); playback sender pairing codes and child restrictions
  (`2618535`, `9dd082e`, `69f2174`); dead downloads response shapes removed (`9e3ac7a`).
- Backup (online SQLite `.backup`, integrity `ok`, data extras, config, source, running images):
  `/root/compose/watchcraft-backups/20261031T133341Z-pre-69f2174`. Rollback image:
  `watchcraft:rollback-20261031T133341Z-40a9025` (`ebfce570…`, the image production was running).
- Isolated copy on `127.0.0.1:6699`, first with `69f2174`, then from a fresh restore with `f514f64`; started twice
  each, no tracebacks, quick check `ok`, 6 profiles and 5,844 videos kept. Playback targets gained `pair`/`rate` and
  both existing screens received 6-digit pairing codes. `/`, `/sources`, `/team` returned 200.
- Acceptance with real YouTube searches and the production LLM on the copy: "cat leap" dropped two parkour
  tutorials; "wintergatan marble machine" dropped six music-only/reaction uploads for the engineering playlist;
  on-topic results ("unlikely animal friends", a cat riding a Roomba) were kept. The first copy showed the judge
  itself sometimes writes `off-topic:` red flags, so `f514f64` identifies screen rejections by their missing score.
  The copy and its data were removed.
- Production: API, worker and downloader run `watchcraft:f514f64` (`9cf874c2…`); NVIDIA override checksum matches;
  health passes locally and publicly; quick check `ok`; no tracebacks after start.
- The rsync rollout with `--delete` removed nine untracked operational files from the live directory (incident
  backups, deploy notes); they were restored from the backup's `source.tar.gz`. Future rollouts must exclude them
  or skip `--delete`.

## Deployment record — P1 watchers, narration modes, planner search yield (`40a9025`, 2026-10-31)

- Covers `c4ddd77..40a9025`: planner search yield, seed commas, narration modes and fixes, P1 watcher rules, sitemap
  tracking, page diffs and alerts, source health and repair. Production previously ran `28de7fd` (image `fd0fdee2…`).
- Backup before rollout (online SQLite `.backup`, integrity `ok`, plus data extras, config, source, running images):
  `/root/compose/watchcraft-backups/20261031T103738Z-pre-0c71555`. Rollback image:
  `watchcraft:rollback-20261031T103738Z-28de7fd` (the image production was running).
- Isolated copy on `127.0.0.1:6699`, started twice, first with `0c71555` and then, after a fix, from a fresh restore
  with `40a9025`. Quick check `ok`, 6 profiles and 5,746 videos kept; the new columns and tables were added. PINs were
  reset **on the disposable copy only**. Acceptance with real server egress (`p1_accept.py` in the backup directory):
  - All existing sources still test successfully with default rules.
  - An invalid selector is rejected. Repair on Debian News proposed two tested rule sets. Saved rules passed a live
    test (4 news items), and the rule history kept "original" and "repair".
  - WordPress news sitemap: the first curator read gave 30 new items out of 50, the second gave 0, and 1,242 URLs are
    tracked. A Debian page watcher with a content area tested successfully.
  - Another profile gets 404 for the rules and a child profile gets 403. The source list shows health.
  - The first copy showed the RDAP lookup as broken because a lookup may rightly find nothing. `40a9025` judges only
    list-style sources on empty results; the fresh copy then showed it healthy. Web search showed degraded from real
    earlier failures.
  - The copy and its container were removed.
- Production after the deploy:
  - API, worker and downloader run `watchcraft:40a9025` (`ebfce570…`); compose files unchanged and the NVIDIA override
    checksum matches. Health checks pass locally and publicly; quick_check `ok`; 6 profiles, 5,746 videos, 8 sources.
  - `/sources` and `/team` return 200 and the deployed bundle contains the watcher rules UI. Hub APIs refuse requests
    without the profile PIN (403), as intended.
  - A saved video served HTTP 206 for a range request and its first 4 MB decoded 537 frames. No tracebacks in the API
    or worker logs.
- The new dependencies (beautifulsoup4, soupsieve) are in the image. Selector rules run in a short-lived child
  process (`python -m bt.hub.watchers`) inside the API container.

## Deployment record — Agent Activity, parallel agents, new logo (`dfc8ed2`, 2026-10-30)

- Backup before rollout (online SQLite `.backup`, integrity `ok`, plus data extras, config, source, running images):
  `/root/compose/watchcraft-backups/20261030T102317Z-pre-dfc8ed2`. Rollback image:
  `watchcraft:rollback-20261030T102317Z-3668357`.
- Isolated copy on `127.0.0.1:6699` ran `watchcraft:dfc8ed2` and was started twice: integrity `ok`, counts kept.
  Production profiles now have PINs and child profiles, so PINs were reset **on the disposable copy only**.
  - `/api/hub/team` returned the profile's curator and Source Scout.
  - `team.max_parallel` defaults to 1. A value of 9 is rejected (400), a non-admin profile cannot change it (403),
    and an administrator can set it to 2.
  - A manual curator run showed "running" and then "idle" with 7 new items out of 100.
  - Another profile could not see the curator, and a child profile got 403.
  - The copy and its container were removed.
- Production after the deploy:
  - API, worker and downloader all run `watchcraft:dfc8ed2` (`e3b389cc…`). Health checks pass locally and
    publicly, the database quick_check is `ok` and counts are kept.
  - `/team`, `/logo.png` and `/favicon.png` return 200, and the deployed bundle contains Agent Activity.
  - `team.max_parallel` is 1, a saved video decoded 207 frames, and the API logs show no tracebacks.
- Known test-order issue: `smoke.spec.ts` leaves a second profile, so `source-scout.spec.ts` then shows the profile
  picker when both run in one batch. Each passes when run alone.

## Deployment record — source monitoring (`ed95110`, 2026-10-30)

- Added bounded sitemap/index monitoring, page text revisions with before/after excerpts, Scout page-monitoring
  fallback, and the latest 20 source checks. Partial multi-query failures retain their errors. These are incremental
  features; shared polling, selector configuration, automatic repair, notifications and full index traversal remain open.
- Backend release suite: 276 passed, 6 skipped. The access-test fixture no longer starts a live scheduler while
  rebuilding test tables, resolving its background-thread teardown warning. Remaining warning: test-client deprecation.
- Frontend check/build passed. Ten disposable browser checks passed for monitoring, Scout, roles/PINs, desktop/TV/mobile
  navigation and Agent Activity. These do not establish hardware TV acceptance.
- Backup: `/root/compose/watchcraft-backups/20261030T121656Z-pre-monitoring` contains a verified SQLite backup, private
  data extras/configuration, previous source and rollback image record. `final-before-rollout.sqlite3` is the additional
  backup taken with the three application services stopped immediately before rollout. Media was unchanged and not copied.
- Restored the first backup into an isolated directory and initialized twice with the release image: all original table
  counts, profile checksum and PIN records were preserved; new revision/check tables were created. Only the disposable
  copy received QA profiles. Real server-egress acceptance passed for example.org page monitoring (including unchanged
  detection), LWN RSS ingestion, source check history, child rejection and Django's sitemap (50 items).
- Production API/worker/downloader run `watchcraft:ed95110`, image `c104af291d7f…`. Public health and local `/sources`,
  `/team`, `/tv`, provider registry and check-history APIs passed. Deployed assets include the monitoring UI. Saved media
  returned HTTP 206 and decoded 180 changing frames in three seconds. Six profiles, 4,822 videos, 115 history rows,
  17 categories/playlists and the profile checksum were preserved. Host GPU override was retained.
- Rollback: tag `watchcraft:rollback-20261030T121656Z-pre-monitoring` as `watchcraft:latest`, then run
  `docker compose -p watchcraft -f compose.yaml -f compose.watchcraft.yaml -f compose.host.yaml up -d --no-build --wait`
  from `/root/compose/watchcraft`. New tables are additive. Restore the stopped-service backup only if reverting data is
  necessary, with all application services stopped first.
- Physical TV remote acceptance and topic search with a configured SearXNG/Brave provider remain unverified.

## Deployment record — shared polling (`96ec4de`, 2026-10-30)

- Scheduled feed providers now share a persisted raw response for five minutes across curators/profiles, with each
  curator's scoring and discoveries separate. Query providers are excluded. Manual runs, tests and Scout acceptance
  force freshness. Thirty-second failed-response reuse prevents retry storms; history labels reuse with the original
  fetch time. Capacity: 256 completed endpoints, two MB each, plus active leases. Slow checks renew their database
  lease; abandoned leases expire after three minutes. Waiting checks stop after 190 seconds.
- Backend: 282 passed, 6 skipped; frontend check/build passed; ten browser checks passed. Coverage includes independent
  cross-profile scoring, concurrent one-fetch behavior, persisted reuse in another interpreter, forced refresh, expired
  success/failure handling, lease renewal/interruption/recovery and storage bounds.
- Backup and rollback: `/root/compose/watchcraft-backups/20261030T123107Z-pre-shared-polling`, rollback image
  `watchcraft:rollback-20261030T123107Z-pre-shared-polling`. Includes verified online backup and final stopped-service
  backup `final-before-rollout.sqlite3`, configuration, data extras and previous source. Media was unchanged and not copied.
- Isolated restore initialized twice: all original table counts, profiles and PIN records preserved; `sourcepoll` created.
  Real public page/RSS/sitemap checks passed. Two real feed requests performed one network fetch with equal original
  timestamps. The disposable copy received QA profiles; production profile/PIN data was unchanged.
- API, worker and downloader deployed as `watchcraft:96ec4de`; six profiles, 4,822 videos, 115 history rows, 17 categories
  and profile checksum preserved. Host GPU override retained. Production health, new schema, source APIs/assets and
  saved-video HTTP/decode acceptance verified after rollout.
- Rollback: tag the rollback image as `watchcraft:latest` and run the existing three-file WatchCraft Compose command
  above with `up -d --no-build --wait`. Restore the stopped-service backup only when reverting data is necessary.
- P2 audit: existing team cards, deterministic narration, journals, Scout milestones, completed-run summaries and idle
  recent discoveries are implemented. Unified curator step timelines, richer preview/diagnostic UI, narration modes and
  the optional home shelf remain open, followed by Scout Report, Meme Radar and the rest of P3–P7.

## Deployment record — curator timelines and polling race fix (`e37d0e2`, 2026-10-30)

- Curator runs now emit real milestones into the existing profile-owned event store for source checks, shared-fetch reuse,
  mission matching, optional ranking/report writing and completion. Agent Activity expands the latest 12 milestones,
  including technical errors; up to 80 are retained per curator. Existing runs are not backfilled. Scout events use the
  same presentation. Curator/profile deletion removes private events, and both global video-event routes exclude them.
- Corrected a concurrent-poll edge case: freshness was calculated before obtaining the DB lock, so a response completed
  during the lock wait could look newer than the clock sample and trigger another fetch. Freshness now uses time read
  after locking. Regression coverage holds the lock while a response is published, then verifies that waiting reuses it.
- Full backend suite: 284 passed, 6 skipped. Ten release browser checks passed, plus a final team-layout check and seven
  focused polling tests. The team screenshot was visually inspected with expanded diagnostics. A live blocked-fetch
  test checks current progress, other-profile/global-stream isolation and true completion after the source returns.
- Backup: `/root/compose/watchcraft-backups/20261030T124046Z-pre-timelines`; previous image:
  `watchcraft:rollback-20261030T124046Z-pre-timelines`. Original counts/profile/PIN records survived two isolated
  initializations. Real page/RSS/sitemap checks, shared reuse and actual curator timeline/privacy acceptance passed.
- Production API/worker/downloader run `watchcraft:e37d0e2` (`09b759193f1f…`). Six profiles, 4,822 videos, 115 history
  records, 17 categories and the profile checksum were preserved. Public health, provider/history APIs, deployed
  monitoring/timeline assets and saved-video HTTP 206 with 180 changing decoded frames passed. GPU override retained.
- **Rollback compatibility:** previous images do not filter the new `hub_curator` event kind. Use the protected helper
  `python3 /root/compose/watchcraft-backups/20261030T124046Z-pre-timelines/rollback.py` for this rollback. It stops the
  application services, archives the entire current DB as `before-rollback.sqlite3`, removes private curator events
  before starting the old image, and restores the deployed-revision marker. Discoveries and profile state are retained.
  Automatic rollout failure uses the same privacy cleanup. Avoid an image-only rollback to pre-timeline releases once
  these events exist; the earlier image-only instructions describe historical releases.
- Disposable validation container/data were removed after acceptance. Roadmap items still open include detailed
  briefing milestones, richer finding previews, narration modes, optional home shelves, Scout Report and Meme Radar.

## Deployment record — discovery previews and briefing progress (`3f91e6d`, 2026-10-30)

- Recent discoveries now expand into a bounded source summary, source/publisher and timestamps, the curator's separate
  note, an internal finding link and the canonical original URL. Missing summaries are labeled; no new summary is
  generated. The API retains profile-owned discovery provenance and source ownership in the join.
- Briefing Writer records gathering/selection, actual AI-writing attempts or source-linked fallback, saving and completion
  in the existing private event store, retaining 80 events per briefing and displaying the latest 12 for its selected run.
  Progress is visible while generation runs, completion follows the issue commit, and deletion removes briefing events.
  AI writing now occurs outside the database session; profile access is checked again before saving. Failure narration
  does not assume an issue was never saved. Existing private event classification is retained for rollback compatibility.
- Verification: 286 backend tests passed, six skipped; frontend check/build clean. Ten browser checks passed across the
  acceptance batch and corrected team-test rerun; final expanded previews/progress screenshot visually inspected.
  Blocked-writer integration coverage verifies live progress before saving, exact source references afterwards, other-
  profile isolation and omission from shared streams. AI-disabled generation records fallback, with no invented AI step.
- Backup: `/root/compose/watchcraft-backups/20261030T130141Z-pre-previews`; rollback image:
  `watchcraft:rollback-20261030T130141Z-pre-previews` (previous application `e37d0e2`). Includes verified online and final
  stopped-service databases, protected data extras/config and source. Media was unchanged and not copied.
- Restored-copy initialization passed twice with all original counts, profile checksum and PIN records preserved.
  Real page/RSS/sitemap, shared-fetch reuse, evidence preview, source-linked briefing fallback/saved issue and milestone
  isolation checks passed on the final image. AI was disabled on the disposable copy only, leaving production settings
  untouched. The disposable container/data were removed after acceptance.
- API/worker/downloader run `watchcraft:3f91e6d`. Production health, monitoring APIs and deployed preview/timeline assets
  passed; saved media returned HTTP 206 and decoded 180 changing frames. Six profiles, 4,822 videos, 115 history rows,
  17 categories/playlists and profile checksum were preserved; host GPU override retained.
- Rollback to the retained `e37d0e2` image is compatible with the private event classification: tag the rollback image as
  `watchcraft:latest`, then run the existing three-file Compose command with `up -d --no-build --wait`. Reverting to a
  pre-timeline image still requires the private-event cleanup described in the earlier timeline deployment record.

## Deployment record — public social sources (`a5f0e10`, 2026-11-02)

- Deployed Lemmy community API/RSS collection and explicit Mastodon links/statuses/tags trends, with source settings,
  sampled coverage, canonical identity, shared feed polling, host pacing/backoff and social capture/evidence context.
- Full backend release suite: 647 passed, 6 skipped. Frontend check/build passed with three existing CSS warnings;
  six focused Hub/source browser checks passed and the rendered source settings were inspected before release.
- Backup: `/root/compose/watchcraft-backups/20261102-pre-social-a5f0e10`; rollback image:
  `watchcraft:rollback-20261102-social` (previous `6e82ee9`). Retained online and final pre-rollout SQLite backups,
  configuration and prior source. Saved media was unchanged. Host NVIDIA overlay retained.
- Isolated restored copy initialized twice with original table counts and profile/PIN records preserved; network-isolated
  API startup and provider registry passed using a disposable adult QA profile through normal PIN unlock.
- API/worker/downloader run image `sha256:d8b33137875a5486f574bb6e291220eb771d46c762735677fbc7dc667c469602`,
  revision marker `a5f0e10`, with zero restarts at acceptance. Production database integrity/profile/PIN checksum,
  public health, sources/curator/Shorts/TV routes, actual deployed UI assets, saved-video HTTP 206 and two-second decode passed.
- The production browser preserved the child-profile Sources restriction. Adult source editing was verified in local
  browser tests and isolated API acceptance; real adult profiles remained PIN-protected. No production source lists,
  curator assignments or PINs were changed by deployment.
- Rollback: tag `watchcraft:rollback-20261102-social` as `watchcraft:latest` and use the existing three-file Compose
  command with `up -d --no-build --wait`; source/configuration snapshots remain in the backup directory.

## Deployment record — active curation and fresh editions (`43f647f`, 2026-11-04)

- News/memes collect hourly, Home Assistant every two hours, security every three and AI research every six.
  Master selection catches up every 15 minutes, resumes bounded batches and retries busy/failed model work.
  Discovery uses the worker; uncertain editorial decisions escalate to the judge. Existing quality thresholds remain.
- Editions exclude previous-day deliveries/read/archive/dismissed items and age stale candidates; same-day placements
  remain stable. Today refreshes across midnight/focus with profile-safe requests. Intro citation validation remains strict.
- Added Ars Technica, Home Assistant and Simon Willison RSS/Atom feeds; removed incompatible source assignments from
  general news and irrelevant assignments from Home Assistant. Atom updated timestamps now preserve article age.
- Validation: 816 backend tests passed, six skipped; 11 Today/News browser checks passed; frontend check/build passed
  with three existing CSS warnings. Independent review approved. Isolated restored database initialized and started twice.
- Backup `/root/compose/watchcraft-backups/20261104-curation`; rollback `watchcraft:rollback-20261104-curation`
  (previous `eb9ae84`). Prior curator/source assignments are in protected `curation-config-before.json` in that backup;
  application image rollback alone does not reverse cadence/feed configuration. Retained source/database/config backups.
- API/worker/downloader use image `sha256:0c86a5c45b47295080bd2049ef34776718fcb61ea7353fe7d1768a0a47304526`,
  revision `43f647f`, zero restarts at acceptance. Public health and SQLite quick_check passed; .env/host-overlay hashes
  unchanged. All five live collection runs completed successfully, finding 98 items. Current edition gained a cited
  introduction and removed yesterday's repeated entries. Thirty RSS articles discovered; two captured with ready AI
  summaries at acceptance, 28 queued for normal background processing. This is initial-cycle acceptance, not queue completion.

## Deployment record — manual master rerun (`30e1369`, 2026-11-04)

- Today has a profile-owned “Rerun master curator” control with durable pending/completed state, coalesced requests,
  ten-second visible progress polling and profile-safe responses. Explicit reruns release same-day seen-position locks
  and regenerate selection/introduction after successful review, preserving delivery history and quality thresholds.
  Both nightly and normal dispatch consume manual requests; model errors, busy models and empty responses retry durably.
- Validation: 823 backend tests passed, six skipped; frontend check/build passed (three existing CSS warnings), all 11
  Today browser checks passed. Phone screenshot inspected and independent review approved lifecycle fixes.
- Backup `/root/compose/watchcraft-backups/20261104-manual-30e1369`; rollback image
  `watchcraft:rollback-20261104-manual` (previous `43f647f`). Online and final stopped-service backups retained.
  Restored copy preserved counts/profiles/PINs, initialized successfully and started twice with isolated networking.
- API/worker/downloader image `sha256:c8e984e4e80f756bb2f1010866e23e4ed20812e952aac11088d40ebda39f0621`,
  revision `30e1369`, zero restarts at acceptance. Public health/Today/News, deployed button assets, database integrity,
  profile/PIN preservation and host configuration hashes passed. Manual refresh requested for the active Hub profile.

## Deployment record — Feeds naming (`9b48d7e`, 2026-11-04)

- Renamed the Shorts section to Feeds in navigation, document title, settings links, player/exit labels and accessibility
  names. Extras describes the filtered content as short videos. Existing `/shorts` links and stored/API feed kinds remain
  compatible; the missing-selection API error now says “Select a feed”.
- Validation: nine focused backend tests, all 21 feed browser regressions, frontend check/build passed (three existing
  CSS warnings). Isolated restored database preserved counts/profiles/PINs and the application started twice; deployed
  Feeds assets and route checked before rollout.
- Backup `/root/compose/watchcraft-backups/20261104-feeds-9b48d7e`; rollback image
  `watchcraft:rollback-20261104-feeds` (previous `30e1369`). Configuration hashes retained and unchanged.
- Post-rollout public health/routes, database integrity and exact profile/PIN preservation passed. Live browser confirmed
  “Feeds · WatchCraft”, Feeds navigation, Leave Feeds and the main Feeds link. All services running with zero restarts.

## Deployment record — public article sharing (`171a6a5`, 2026-11-04)

- Article details and news-story source archives have an explicit Share article control. It creates a random 256-bit
  public capability, shows a copyable URL and permits revocation. Existing links are stable until revoked; regenerated
  links use a new token. Creation requires authenticated Hub access and ownership of the selected article.
- Public pages are standalone read-only HTML, available without household login or profile PIN. Only source title,
  publisher/author, original URL, archived text, stored raster image and AI summary are exposed. Notes, reading state,
  curator details, collections and other enrichment fields are excluded. HTML is escaped; restrictive CSP, no-referrer,
  no-store and noindex headers apply. Images require the same capability; active SVG content is excluded.
- Revocation immediately disables page and image. Profile removal or lost Hub/source visibility disables public delivery;
  a profile owner can still manage an existing token after discovery removal. Responses and UI requests are profile scoped.
- Validation: 829 backend tests passed/six skipped, final six focused sharing security checks passed, frontend check/build
  passed with three existing CSS warnings, four sharing/news browser checks passed. Desktop/phone layout inspected and
  independent review approved. Restored-copy initialization preserved counts/profiles/PINs; isolated image verified
  anonymous text/image/summary delivery behind a household password, restart persistence and page/image revocation.
- Backup `/root/compose/watchcraft-backups/20261104-sharing-171a6a5`; rollback image
  `watchcraft:rollback-20261104-sharing` (previous `9b48d7e`). Additive ArticleShare table is ignored by older images;
  an image rollback removes the public route and controls, retaining stored tokens for a subsequent compatible release.
- Production API/worker/downloader image `sha256:d0a5e1e308addd659ae01bdc9db5c1338d936f38a571db41156525269141aea3`,
  revision `171a6a5`, zero restarts. Public health/routes, sharing UI assets, unknown-token rejection with no-store headers,
  integrity/profile/PIN/configuration preservation and two-second saved-video decode passed. No production article was
  published automatically during validation; public sharing requires the reader's explicit per-article action.

## Deployment record — cleaner article archives (`baa7605`, 2026-11-04)

- HTML extraction prefers semantic publisher article bodies and removes structural newsletter/related/share/promotion
  widgets. Generic pages retain a fallback; quotations, following paragraphs, lists and preformatted code remain.
  The actual Guardian Hinton page extracts to 5,374 characters and retains the final Channel 4 airing paragraph.
- News/article/web captures now receive a worker cleanup review before summarisation. Workers may only remove whole
  indexed clutter paragraphs, never rewrite retained reporting. Strict result validation, a 40% removal guard and
  atomic fallback retain original text on errors. ArticleText preserves original extracted source separately.
- Existing readable archives enter bounded local-only review batches through normal durable capture jobs. Eligibility
  is filtered before batch limits; already-successful cleanup is reused on retries so errors cannot cumulatively trim
  text. New captures retain scheduling priority. Shared reading pages render separate escaped paragraphs.
- Validation: broad backend suite 858 passed/six skipped, 50 final focused extraction/worker/capture/sharing checks,
  four sharing/news browser checks. Independent review approved retry/backfill fixes. Real worker reviewed the old
  public example: 39 clutter paragraphs removed, 7,525 to 5,643 characters; article ending retained. No production
  content was changed by that probe. Restored image initialized with counts/profiles/PINs preserved, started twice,
  verified real Guardian extraction and retained the existing shared URL.
- Backup `/root/compose/watchcraft-backups/20261104-cleanup-baa7605`; rollback image
  `watchcraft:rollback-20261104-cleanup` (previous `171a6a5`). ArticleText is an additive table ignored by older images;
  original extracted text remains available for deliberate content restoration if reverting cleanup results.
- Final local-only attachment safeguard deployed as `c210238` (range `baa7605..c210238`); 51 final focused checks passed.
  Same isolated restore and twice-started checks passed for this exact image. Pre-follow-up data retained separately as
  `before-c210238.sqlite3`; initial pre-cleanup backup remains intact. Final API/worker/downloader image:
  `sha256:4ae32672adea96fb579688802e49097f0ee2011681f24d4efdee6b84253e6fd4`, zero restarts at acceptance.
- Refreshed the reported shared Guardian archive through normal capture/worker/summary: complete, cleanup reviewed,
  summary ready, reading text 5,314 characters, original 7,525 characters retained. Live browser inspection confirmed
  clean paragraphs, stored image and summary with the final article paragraph intact and newsletter/topics/cards gone.
  Initial backfill snapshot: three reviewed/47 queued. Remaining existing articles continue asynchronously.
- Production health/routes, integrity/profile/PIN/configuration preservation and saved-video two-second decode passed.

## Deployment record — always-captioned Reels and subtitle daemon (`2549876`, 2026-11-04)

- Added dedicated `bt-subtitles`/`wc-subtitles` service using the configured household STT endpoint. It runs without
  viewers, automatically fills four queue slots from readable, accepted, enabled local short-video feeds and reserves
  a fifth slot for viewing requests. Requested clips get priority. Stored valid VTT is reused; no automatic remote
  audio fallback is permitted for Reel jobs, including explicit retries and job upgrades.
- Daemon heartbeat remains responsive during transcription; Compose restarts it unless stopped. Interrupted jobs
  preserve completed chunks. Temporary connection/timeout/5xx/429 failures retry after 1/5/15 minutes; permanent
  no-speech/unreadable-audio/auth errors remain explicit failures. Additive local_only/retry_count/retry_at migration
  retains existing tracks. API's embedded subtitle worker is disabled in Compose to keep one dedicated consumer.
- Reels wait for a nonempty validated VTT before setting video source or playing. Captions render as an always-on,
  plain-text overlay; clips start muted and have an explicit unmute control. Progress, bounded polling, regeneration,
  retry and skip remain available with main navigation. Profile/clip races cannot start stale playback. Long phone
  captions sit above feedback controls and scrollable details. Timing is approximate (six-second local audio chunks).
- Validation: broad backend suite 881 passed/six skipped, final 52 subtitle/daemon/feed/provenance checks passed;
  frontend check/build passed with three existing CSS warnings; 26 browser checks plus final caption and actual-video
  layout checks passed. Independent review approved local-only, validation, daemon and durable-retry corrections.
- Actual configured Qwen STT generated a cached track for a 47.23-second local Reel (four original chunks, 1,025-byte
  VTT). Exact image on isolated restored DB preserved counts/profiles/PINs and API/daemon started twice. Real video
  and STT captions were played through a temporary SSH-only connection, media mounted read-only and transcription
  disabled on the disposable copy; browser confirmed muted=true, paused=false, advancing time and visible captions.
- Backup `/root/compose/watchcraft-backups/20261104-reels-2549876`; rollback image
  `watchcraft:rollback-20261104-reels` (previous `c210238`). Rollback script stops/removes the new daemon, retains a
  fresh pre-rollback DB, pauses local-only pending jobs so the old worker cannot fetch remote audio, restores the old
  Compose files and three-service topology, then starts the retained image. Schema additions are backward compatible.
- Production API/worker/downloader/subtitle daemon all use
  `sha256:e95971328d0de849b143d3c189f02bd216032f71e6e7ad4f95fc6634b6598038`, revision `2549876`, zero restarts.
  wc-subtitles healthy, /media read-only; wc-api embedded worker disabled. Public health/routes, database integrity,
  exact profile/PIN preservation, host config hashes and saved-video decode passed. Without a viewer, the new daemon
  generated four local-only ready tracks and had one running at 53.7% plus three queued at initial acceptance.
  Existing missing-caption backlog continues; clips remain playback-gated until their captions are ready.

## Deployment record — subtitle monitoring in Stats (`da6b9f4`, 2026-11-04)

- Added Reel subtitles coverage, queued/running/missing/retry/failure counts, active progress and daemon heartbeat
  to `/stats`. Visible pages refresh every ten seconds, coalescing overlapping requests. Admins see household
  totals; other profiles see their own jobs. Responses are private/no-store; locking or switching clears old data.
- Coverage counts distinct eligible unwatched local Reels, validates stored VTT and sanitizes failure messages.
  Heartbeat time is measured after file inspection to avoid a concurrent daemon update appearing stale.
- Validation: 45 focused backend checks, two final heartbeat regression tests, frontend check/build and eight
  Stats browser checks passed. Independent privacy/scoping review approved. Exact final image passed isolated
  restore/init/restart checks with media read-only and network disabled. Live Family Stats layout and fresh
  heartbeat verified; household totals checked server-side without changing or entering production PINs.
- API-only deployment: wc-api uses sha256:b914ec1ebfc1535d0b1fff46f493fc1acaf664aa69345eef9fe361fa9f32711c.
  Existing worker/downloader/subtitle daemon retain the prior 2549876 image. Subtitle daemon start time was
  unchanged throughout deployment. Public health/routes, database integrity, profiles/PINs, config hashes and
  saved-media decode passed.
- Backup `/root/compose/watchcraft-backups/20261104-stats-0891f9a`; rollback tag
  `watchcraft:rollback-20261104-stats`. API rollback uses no-deps recreation; subtitle generation stays running.

## Deployment record — expanded weekly News (`28fae21`, 2026-11-05)

- News defaults to a seven-day collection, up to 300 story groups from 1,200 visible candidates. Shared serialization
  replaces per-story queries. The UI displays 20 stories per finite page, counts articles separately from stories,
  preserves collection-wide filters, prefers AI archive summaries and links related coverage to local archives.
  Narrow layouts give topic and publisher controls full-width rows. Profile/PIN changes clear stale content.
- A profile-scoped target measures at least 100 distinct keep/feature news/articles over seven days, respecting
  dismissal and Unicode muted-topic matching. Successful scheduled watch curators explicitly configured for
  news/articles revisit existing sources hourly during a shortfall; configured intervals, run budgets and quality
  gates stay intact. Manual, disabled, research, failed/partial and unrestricted-type curators retain their cadence.
  The target depends on suitable source material; it does not promote rejected content or enlarge Today.
- Validation: 148 focused backend checks passed before the final Unicode fix; final supply/scheduler/API subset
  passed 29 checks. Frontend check/build passed (three existing CSS warnings); both News browser checks passed,
  including a 100-story five-page collection, filter reset and phone overflow. Desktop and 390px layout inspected.
  Independent implementation review and mobile follow-up approved.
- Exact final image initialized an isolated restored DB with networking disabled and media read-only, preserving
  counts/profiles/PINs, then started twice. Restored and live collection each returned 215 approved articles across
  192 stories, with 213 AI summaries. Live browser confirmed the existing child-profile Hub access restriction;
  adult collection counts were verified server-side without entering or changing real PINs.
- Backup `/root/compose/watchcraft-backups/20261105-news-ec3e674`; rollback image
  `watchcraft:rollback-20261105-news` retains prior API `da6b9f4`. API-only rollout deployed `28fae21`, image
  `sha256:1ad0da7c95d87700c1a51a75aac5d83e2c9948055e0e578c92538c5a4f466c32`, zero API restarts.
  Other services retain the prior 2549876 image. Subtitle daemon start time unchanged, healthy, zero restarts.
  Downloader was running with one recorded restart. Integrity/profiles/PINs/config hashes, public health/routes
  and saved-media decode passed.

## Deployment record — fuller Today edition (`9bc37cf`, 2026-11-05)

- Today now draws from visible quality-approved keep and feature verdicts: one lead, 29 further stories,
  20 reads and ten lighter items. Feature quotas stay intact. Freshness, story deduplication, dismissal,
  demotion and previous-day delivery gates still apply. Unclustered articles also enter Stories.
- Each section has a bounded preview (8/6/4) and explicit Show all/Show fewer controls, section totals,
  archive AI-summary preference and News exploration. Preview requests record only rendered section
  prefixes as delivered; collapsed candidates remain available for later editions. Legacy non-preview
  requests retain their existing delivery semantics. Profile/PIN/chooser changes reject stale responses.
- Each GET patches the edition immediately, retaining eligible delivered selections. A dedicated short
  edition lock and refreshing existing ORM state prevent stale sessions overwriting delivery history. AI
  prose runs outside that lock and merges into current sections only when its sources remain visible
  and approved. Retained per-story prose is cleared when supporting sources become ineligible.
- Validation: 97 focused backend checks passed, including preview delivery, same-day expansion, fresh
  keepers, stale-session delivery and concurrent prose updates. Frontend check/build passed (three
  existing CSS warnings); all 15 Today/Scouts browser checks passed. Expanded desktop/390px layouts
  inspected. Independent review approved the implementation and final state-refresh correction.
- Exact image on an isolated restored database preserved initialization counts/profiles/PINs and started
  twice with networking disabled and media read-only. Replay produced all 60 entries; preview delivery
  retained historical IDs without consuming hidden entries. Preview API measured 0.077s in that check.
- API-only production rollout expanded profile H from 13 to 60 entries (1/29/20/10). Ten still-eligible
  delivered selections were retained; three old delivered entries were already unavailable. Rebuilding
  the live edition took 0.089s and did not mark newly placed hidden entries delivered.
- Backup `/root/compose/watchcraft-backups/20261105-today-9bc37cf`; rollback
  `watchcraft:rollback-20261105-today` retains previous API `28fae21`. API image
  `sha256:8b0637f466489ab209934fe19502596f07fd5224b7f265a58618ed36acc2c761`, healthy, zero restarts.
  Other services retain 2549876; subtitle daemon stayed healthy with unchanged start time/zero restarts.
  Integrity, exact profile/PIN preservation, configuration hashes, public health/routes and saved-video
  decode passed. Downloader remained running with one recorded restart.

## Deployment record — larger article supply and shared feedback learning (`0f465c9`, 2026-11-05)

- Article controls now offer thumbs up/down, undo and optional reasons on News, Today, discovery/library cards
  and local article readers. They persist typed Feedback and ItemState together through the existing shared
  feedback API. Settings → Memory separates Articles and Videos, including feedback, editable explicit rules
  and compacted memory. Profile/item/access changes discard stale client responses.
- Article feedback uses the same learner, evidence review, explicit-rule protections and compaction as videos.
  Type-scoped rules, cores, publisher taste and model batches keep article preferences out of video/channel
  trust and other Hub genres. Latest-per-article evidence prevents repeated clicks or undo from manufacturing
  independent support. Collector and master judge consume both learned article rules and recent corrections.
- The seven-day stock target now requires 100 unread, unarchived approved articles with nonempty local text,
  retained original text, current worker cleanup and a saved AI summary. A 300-approved-candidate buffer
  supports refill. Scheduled article-capable watch collectors revisit hourly during either deficit, screening
  up to 100 candidates (hard limit 200), interleaving publishers and preserving configured nonarticle budgets.
  Master judging expands to 120 light/300 nightly items over seven days; rejection/quality gates remain intact.
- Validation: final full backend 936 passed/six skipped; frontend check/build passed with three existing CSS
  warnings; all 25 targeted browser checks passed, including vote/undo/reasons, scoped Memory, video Memory,
  News and Today. Phone layout inspected. Independent review approved the integrated implementation.
- Exact image on a private network-disabled restored database preserved all original shared-learning/profile/
  settings/channel fields and table counts across repeated initialization. New columns defaulted existing
  records to video. Disposable HTTP article voting/undo and memory checks passed; API and worker each started
  twice with media read-only. No test feedback was written to production.
- API and learning worker deployed together, image
  `sha256:a7f824fa1efe7b29d3fd5c40c5779a93fe36627d438e9eb9fe6571bdcb316335`, zero restarts at acceptance.
  Subtitle daemon remained healthy with unchanged start time/zero restarts; downloader remained running with
  unchanged start time/one historical restart. Integrity, exact profiles/PIN records, host configuration hashes,
  public health and News route passed. Live profile H had **200 ready articles and 233 approved candidates**
  at acceptance; four article-capable collectors and the master curator were queued to grow the buffer.
- Backup `/root/compose/watchcraft-backups/20261105-articles` contains the initial and final pre-rollout SQLite
  snapshots, source, private configuration, exact build, validation logs and guarded `rollback.sh`. Separate
  retained images: `watchcraft:rollback-20261105-articles-api` (9bc37cf) and
  `watchcraft:rollback-20261105-articles-worker` (2549876). Downloader/subtitle services are not recreated.
- Rollback MUST stop both API and worker, retain a new database backup, then run the saved
  `article_rollback.py` quarantine before starting pre-article images. Old workers do not understand types:
  quarantine sets article feedback processed/rating neutral, deactivates article lessons and invalidates article
  memory prefixes, while saving reversible field values privately in `quarantine.json`. Individual video rules
  remain the safe fallback if the latest old-style prefix is invalid. To return to typed code, keep both services
  stopped while restoring the saved fields, then start the typed images. Never restore this snapshot over a
  running learner. The additive schema itself needs no destructive downgrade.

## Deployment record — automatic shelf upkeep and Today inventory (`0c7023a..09bc970`, 2026-11-05)

- Today now shows actual article/video readiness, recent coverage, publisher/creator variety, interest/category
  gaps, pending preparation and unavailable media/captions. Shared videos count once in aggregate readiness,
  pending and failed totals; category targets remain category slots. Details link to collection activity and Stats.
  The independent request refreshes every minute while visible, coalesces requests and clears on profile/PIN/
  session changes. Failure does not block the edition. No cached cross-profile response is allowed.
- Every 15 minutes, a durable compare-and-swap check examines existing scheduled article watch interests. Low
  ready stock, fewer than three fresh stories or insufficient publisher variety can bring at most three collectors
  per profile forward, no more often than hourly. Disabled/manual/research agents, active leases, error/partial
  backoff and concurrent user control changes win. The normal slot limit and quality gates still own execution.
- Video refill now excludes age-ineligible and finished inventory, considers a small freshness/creator top-up,
  distinguishes pending preparation from terminal media problems and caps extra accepted stock at target plus
  3–10 items. Hourly cooldown and candidate-pipeline backpressure bound top-ups. Cached research can finish
  during cooldown without starting more discovery; explicit focused runs retain their override. Ready Shorts
  require valid cached captions. Missing file checks use safe path resolution, file metadata and read permission.
- Today rotates comparable publisher choices with a bounded score penalty rather than removing coverage.
  Delivered news/articles/memes expire after seven days unless explicitly promoted; seen eligible selections and
  user actions remain stable. Other evergreen types keep their existing 30-day window.
- Validation: broad backend suite 957 passed/six skipped; subsequent final focused checks passed, including
  19 video/upkeep cases after the aggregate-overlap correction. Frontend check/build passed with three existing
  CSS warnings; 17 Today/News/shelf browser checks passed, followed by all three final shelf checks. Mobile
  screenshot inspected. Independent review approved initial implementation and both final narrow corrections.
- Exact final image on a private restored database preserved all checked learning/profile/settings/channel
  fields and table counts across repeated initialization; API and worker each started twice with network disabled
  and media read-only. Initial inventory timing exposed media payload reads (34 seconds on the first scan).
  Removing those reads produced fresh-process checks of 0.616/0.263/0.260 seconds and category-needs 0.368s.
  Live final inventory measured 0.685s. No host cache flushing or production test votes were used.
- Rendered desktop inventory and surrounding Today content were inspected on an isolated, SSH-only clone,
  with collection paused and media read-only. Dependency overrides applied only to that disposable process;
  no real PINs were entered or changed. Temporary container, internal network and tunnel were removed.
- Final API/worker revision `09bc970`, image
  `sha256:15e6f8e960079f955da4c39f6bf4c3a59dbaae635f5c0840bde0fd5d0c8dd6e7`, healthy/running, zero restarts.
  Subtitle daemon retained its original healthy start time/zero restarts; downloader retained start time/one
  historical restart. Integrity, exact profiles/PINs, configuration hashes, public health/Today and saved-video
  decode passed. Final profile H snapshot: 216 ready articles, 94 fresh stories, 114 publishers; 662 playable
  videos, 14 recently published videos, 285 creators. Existing unavailable media/captions are reported honestly.
- Backup `/root/compose/watchcraft-backups/20261105-shelf` retains original and final pre-rollout databases,
  source/configuration, builds and validation logs. `rollback.sh` stops API/worker, retains a new DB backup and
  starts separate `watchcraft:rollback-20261105-shelf-api` / `watchcraft:rollback-20261105-shelf-worker` tags,
  both from prior `0f465c9`. Previous images already understand article learning; no quarantine is required for
  this rollback. Downstream services stay running. Conditional interrupted-job recovery found no owned active
  jobs needing recovery at the final rollout. The new maintenance state is additive Setting data.

## Deployment record — news coverage diagnostic and capture identity (`aec1a22..dffedb9`, 2026-11-08)

- Added a standard-library read-only SQLite coverage report for per-profile/curator article discovery,
  readiness, preparation blockers, provider/publisher coverage and publication/discovery clocks. Explicit
  scan truncation and reference targets prevent partial counts from appearing complete. Free-form
  instructions, profile names, article bodies and private application settings are omitted from output.
- Successful direct HTML capture now promotes generic web findings only when extraction identifies a
  structured article/news page, fills absent author/publisher/publication metadata, and queues normal
  master curation for eligible owning profiles. Existing metadata, specific types, concurrent edits and
  social-post identity are preserved. Already captured generic pages are not automatically relabeled.
- Both commits pushed to `origin/codex/android-app`. Full backend validation: 1044 passed, six skipped;
  final focused capture/report suites: 35 passed; frontend check/build passed (three existing CSS warnings),
  and both News browser regressions passed. Independent implementation and release-gate reviews approved.
- Exact release image initialized a private restored database twice with integrity, all table counts and
  protected profile/settings/curator/source/channel hashes preserved. API and worker each started twice
  with networking disabled and production media read-only. A disposable structured-HTML capture fixture
  passed extraction, metadata preservation, master queueing and actual News selection; no test records,
  feedback, playback history or PIN changes were written to production.
- API and worker deployed with `compose.host.yaml` and `--no-deps`; production marker `dffedb9`, image
  `sha256:2d7f4cd863688b4ac869ecaef79aac2c2f804773c1934a61e36d7b3c3709fb8c`.
  API healthy and worker running, both zero restarts. Downloader/subtitle images and start times unchanged.
  Local/public health, News/Today/Home routes, database integrity, exact profiles/PINs and private config
  hashes passed. Production saved-video decode passed; HTTP Range returned 206 on the disposable clone,
  avoiding production playback timestamp changes. This verifies deployment, not sustained per-interest
  freshness or human acceptance of curator relevance.
- Backup `/root/compose/watchcraft-backups/20261108-news-dffedb9` retains online and final pre-rollout DB
  snapshots, previous source, build/validation/rollout logs and `rollback.sh`. Previous revision `2eeb9f4`;
  rollback API/worker tags `watchcraft:rollback-20261108-news-api` and
  `watchcraft:rollback-20261108-news-worker`. Rollback stops API/worker, retains a fresh DB backup and
  restarts their prior images without restoring old data or recreating downloader/subtitles.


### 2026-11-14 — music imports and clean Meme Radar

- Deployed `2ed3c03` and `b1dfec1`, pushed to `origin/codex/android-app`. Music supports ordered YouTube/Music Assistant snapshot imports and seed-track mix creation. Meme Radar now requires captured humor, has separate humor judging and stable endless browsing.
- Full backend: 1162 passed, six skipped; frontend check/build passed (three existing CSS warnings); music/meme browser checks: 29 passed. Exact release image `watchcraft:release-b1dfec1`, digest `sha256:d9640af6e3ca67b1e47b09f166c4e9a55437a9e8ff73f8e022a541b5942f2bd2`.
- Backup `/root/compose/watchcraft-backups/20261114-music-memes` retains online SQLite backup, config/identity hashes, previous source and per-service rollback images/script. Isolated network-disabled restore preserved all table counts and profile/PIN fingerprint; init twice, media decode/range and master pass passed.
- All four services deployed with host overlay; API/subtitles healthy, all zero restarts. Local/public health, affected routes, integrity and unchanged configuration/profile/PIN hashes passed. Live browser checked uncropped meme layout. Normal master rejudging queued.
- Music Assistant URL/token are absent on production; actual provider/device acceptance remains in the external tracker.


### 2026-11-14 — deeper Today and Android navigation

- Today runtime `659186d` deployed; regression-only capacity assertions follow in `274a817`. Expanded from 80 stories/40 reads/16 memes to 300 stories/120 reads/32 memes. Existing topics and curators label and arrange unseen entries in short related runs; delivered ordering stays stable. Today now applies captured humor eligibility even to retained entries. Master review reserves reading-family capacity within its 2,000-item pass; empty-type article curators receive consistent supply boosts.
- Final backend 1166 passed/six skipped; frontend check/build passed (three existing CSS warnings); Today browser suite 14 passed. Independent review approved after correcting Android Playlists tab selection.
- Backup `/root/compose/watchcraft-backups/20261114-today`; exact image `watchcraft:release-659186d`, digest `sha256:260e50d3dbd458edd3ad879637369e5c8bd15129f09cc70e4cf8a1e463a0233c`. Network-disabled restored copy preserved all table counts and identity, expanded the real edition to 1+299/120/32, decoded/ranged media, patched deterministically and started API twice. Backup and per-service rollback images retained.
- Four services deployed with host overlay; API/subtitles healthy, all zero restarts. Public/local health, affected routes, DB integrity and unchanged configuration/profile/PIN hashes passed. Live Today browser verified counts, interest headings, 16→36 story expansion and no horizontal overflow. Clean meme feed supplied two disjoint 20-item pages from 337 eligible items.
- Android `c5c245f`, signed `android-v0.1.6`/code8 published with original certificate. TV submenu, top notification bell, Today/News/Meme Tracker defaults and device-local configurable shortcuts; Library remains in More. Fourteen unit tests, lint/build and signed CI passed; downloaded checksum/package/certificate verified. Native menu interaction, restart persistence and Obtainium/physical-device acceptance remain tracked externally.


### 2026-11-14 — mood background generator

- Deployed `7adba89..23235a1`: Music Videos has Mellow, Spooky, Romantic and Zen background presets plus custom text. Generated profile-owned mood mixes use existing asynchronous build/refresh/playback; generation never autoplays. Zen selection requests gentle family-friendly instrumental wind-down music.
- Mood-only YouTube Music search accepts known music uploads/art tracks/visualizers with its own cache; ordinary music search/radio stay official-video-only. Live strict Zen search returned zero; broader candidate returned eight real tracks with verified artist credits after correcting unfiltered Song/Video bylines.
- Full backend 1177 passed/six skipped; music browser suite21 passed; frontend check/build passed with three existing CSS warnings. Mobile custom-form screenshot inspected; independent implementation/search review passed. Exact image `watchcraft:release-23235a1`, digest `sha256:806d4b692672d17fc7db29f1713baea88f37dac7b47072929ec4dde328f430cb`.
- Backup `/root/compose/watchcraft-backups/20261114-mood` retains online snapshot/config identity fingerprints, old source and per-service rollback tags/script. Network-disabled restored copy preserved baseline counts and identity, saved/queued all four presets and custom mood, passed media decode/range and started API twice. All four services now run release image with zero restarts; API/subtitles healthy, public health/integrity/configuration/profile/PIN preservation passed. Live browser verified presets and custom form. Actual listening suitability remains external acceptance tracking.

### 2026-11-14 — independent image/GIF Mood Boards

- `54ea2fb` adds `/boards`, profile-owned boards with independent visual curators, interests/notes/cadence, scheduled and manual collection, masonry pagination, local images/GIFs, save/hide/move and credited source previews. `0f7f146` adds Android menu/shortcut access and publishes signed0.1.7/code9. Visual pins stay separate from ContentItems, News and Memes; profile deletion removes their private bytes.
- Full backend1220 passed/six skipped; final focused API/provider43 passed after stale-lease recovery fix; board/navigation browser9 passed; frontend check/build passed with three existing CSS warnings; Android15 unit tests/lint/build passed. Independent release review approved. Real production-host Commons search found five credited garden images and decoded436163bytes at1280×835; source documentation/captures and MIME/host changes verified.
- Exact image `watchcraft:release-0f7f146`, digest `sha256:2a7788d59a55f0b04cd619b2dec592968442066e101c774ded0173e8af49b598`; all four services deployed with host overlay, zero restarts, API/subtitles healthy. Public health, new route, database integrity, configuration and profile/PIN fingerprint preservation passed. Live authenticated browser verified sidebar/page and complete new-board curator form.
- Backup `/root/compose/watchcraft-backups/20261114-boards` retains online snapshot, identity/config baselines, source and per-service rollback images/script. Isolated network-disabled restore preserved all original table counts/identity with additive board tables, collected a fixture GIF, saved/served/scoped/deleted its board, passed existing media range/decode and started API twice. No fixture boards or private example interests were written to production.
- Published Android APK checksum/package/version and existing signing certificate verified. Real household board relevance, multi-day automatic collection and physical-device/Obtainium acceptance remain in the external tracker.

## Deployment record — Pinterest, visual boards, unified News and prepared moods (2026-11-14)

- Server revision `c41bb62` (includes `cfc5f82`); all four services run image
  `sha256:b6f58351a3e10e75c33751b2f7de39a3dca14198108c35373a0ecef20ed69ded`, zero restarts at check.
- Backup `/root/compose/watchcraft-backups/20261114-pinterest-news-moods` retains online DB,
  original source, configuration fingerprints, per-service rollback images and rollback script.
  Network-isolated restored migration preserved all 73 original table counts and profile/PIN
  fingerprints; board/Pinterest capture fixtures, local media/range and startup twice passed.
- Backend final suite: 1,243 passed, 6 skipped. Frontend check/build and targeted boards,
  News/Today/navigation/music browser regressions passed. Live configured vision endpoint
  distinguished image pixels; public Pinterest RSS returned 24 pins and a decoded local capture.
- Live `/news` shows Today followed by More news. Four preset mixes were prepared for the signed-in
  profile, each with 40 tracks; readable-local counts at check were 5/1/3/2 and other copies queued.
  Downloader was active. Readiness uses real files and never labels the pending whole mix ready.
- Android `android-v0.1.8` / code 10 built from `b2a5957`, with four configurable shortcut slots.
  Published APK checksum and original signing certificate verified.

## Deployment record — Mood Board discovery and real activity repair (2026-11-14)

- `b9ddda1` fixes B-066: configured SearXNG image discovery with Commons fallback, short planned
  queries, safe local raster capture and strict vision review. Empty runs report `no_matches`;
  the board shows last-result details and retry countdowns and follows active runs automatically.
  Profile-owned board milestones/cards now appear in Agent Activity with real search/review counts.
- Backup `/root/compose/watchcraft-backups/20261114-board-curation-fix` retains online DB, source,
  configuration fingerprints and per-service rollback images/script. Network-isolated restore
  preserved all 74 baseline table counts and profile/PIN identity; media, board activity, Pinterest
  fixtures and repeated startup passed.
- Final backend suite: 1,267 passed, 6 skipped. Frontend check/build passed (three existing warnings),
  boards/team/home-shelf browser regressions 13 passed; final rebuilt board regressions 7 passed.
- All four services run `sha256:6c5ed3dd6137b34415ad4311543f77f4f6743d22543d78a3f0f306f6c3d0f40f`,
  zero restarts at verification; public health and configuration/profile fingerprints passed.

## Deployment record — Board theme relevance and Android refresh (2026-11-14)

- Server revision `1ec292b` anchors query planning and pixel review to the full board theme and
  excludes stock-preview hosts. All four services run image
  `sha256:1fddbb0ced98836365df79fb1d785cad52b577d1ed2523801c2b650232e1eba8`,
  with zero restarts; public health and configuration/profile fingerprints passed.
- Backup `/root/compose/watchcraft-backups/20261114-board-theme-fix` retains online DB, source,
  configuration baselines and per-service rollback images/script. Isolated restored validation
  preserved all 74 baseline table counts and identity; media/board/Pinterest/activity and repeated
  startup passed. Final backend suite: 1,268 passed, 6 skipped.
- The actual Homelab board search found 29 candidates and safely captured 25 previews. Its real
  vision run and timeline were verified. Stricter theme re-review kept eight images visible and
  recoverably hid seven weak unsaved matches, preserving all image data and user-saved pins.
  Source URL, image fingerprint, board revision and idle lease were checked before applying review.
- Android `android-v0.1.9` / code 11 published from `1c20fbc`; signed CI tests/lint/build passed.
  Released APK checksum, package/version and original signing certificate independently verified.
  Physical-device/Obtainium acceptance remains tracked separately. Disposable restore copies removed;
  original online backups and rollback assets retained.
