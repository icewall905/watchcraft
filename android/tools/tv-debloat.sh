#!/usr/bin/env bash
# Disable non-essential Google apps on a Chromecast with Google TV (no root, per-user disable).
set -euo pipefail

usage() {
  cat <<'USAGE'
Usage: tv-debloat.sh [options]
  (default)          dry run: show installed / enabled / action per candidate
  --apply            actually run `pm disable-user --user 0`
  --with-cast        also include the Cast receiver (com.google.android.apps.mediashell)
  --extra a,b        extra packages to disable (comma separated)
  -s SERIAL          adb serial (or ADB_SERIAL env); default: the single connected device
  --host IP[:PORT]   `adb connect` first (default port 5555)
  --print-candidates print the candidate list and exit (used by tv-restore.sh --all)
  --self-test        check candidates against the NEVER list, no adb; exit 0/1
  -h, --help         this help
Env: LOG = log of disabled packages (default ./tv-debloat.log, relative to cwd)
USAGE
}

# Safe, non-essential consumer apps / recommendation / feedback services.
CANDIDATES=(
  com.google.android.youtube.tv
  com.google.android.youtube.tvmusic
  com.google.android.youtube.tvkids
  com.google.android.videos
  com.google.android.play.games
  com.google.android.tvrecommendations
  com.google.android.leanbacklauncher.recommendations
  com.google.android.apps.tv.dreamx
  com.google.android.feedback
  com.google.android.tv.bugreportsender
  com.google.android.apps.tachyon
  com.google.android.apps.education.cast2class
  com.google.android.apps.tv.netoscope
  com.google.android.tv.remotecontrol.logging
  com.android.tv.feedbackconsent
  com.google.android.backdrop
)
# Uncertain: check `adb shell pm list packages` on the device before adding via --extra.
#   com.google.android.apps.tv.overlay
#   com.google.android.tv.assistant
#   com.google.android.apps.mediashell.* (Cast; use --with-cast for the main package)
#   com.google.android.apps.tv.launcherx.* companions
CAST_PKG=com.google.android.apps.mediashell

# Never disable anything matching these globs.
NEVER=(
  com.android.tv.settings
  com.google.android.tungsten.setupwraith
  com.google.android.tv.remote.service
  com.google.android.tvlauncher
  com.google.android.apps.tv.launcherx
  com.google.android.katniss
  com.android.vending
  com.google.android.gms
  com.google.android.gsf
  com.google.android.webview
  com.android.webview
  com.google.android.trichromelibrary
  com.android.packageinstaller
  com.google.android.packageinstaller
  '*bluetooth*'
  'com.android.providers.*'
  com.android.systemui
  android
  org.watchcraft.android
  'com.google.android.apps.tv.remote*'
  'com.google.android.inputmethod.*'
  'com.google.android.speech*'
  com.google.android.tts
  com.google.android.permissioncontroller
)

is_never() {
  local p=$1 pat
  for pat in "${NEVER[@]}"; do
    # shellcheck disable=SC2254
    case $p in $pat) return 0 ;; esac
  done
  return 1
}

APPLY=0 WITH_CAST=0 EXTRA="" SERIAL=${ADB_SERIAL:-} HOST="" MODE=run
while (($#)); do
  case $1 in
    --apply) APPLY=1 ;;
    --with-cast) WITH_CAST=1 ;;
    --extra) EXTRA=${2:?--extra needs a value}; shift ;;
    -s) SERIAL=${2:?-s needs a serial}; shift ;;
    --host) HOST=${2:?--host needs an address}; shift ;;
    --print-candidates) MODE=print ;;
    --self-test) MODE=selftest ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
  shift
done

LIST=("${CANDIDATES[@]}")
((WITH_CAST)) && LIST+=("$CAST_PKG")
if [[ -n $EXTRA ]]; then
  IFS=, read -r -a extras <<<"$EXTRA"
  for e in "${extras[@]}"; do [[ -n $e ]] && LIST+=("$e"); done
fi

if [[ $MODE == print ]]; then
  printf '%s\n' "${LIST[@]}"
  exit 0
fi

if [[ $MODE == selftest ]]; then
  rc=0
  for p in "${CANDIDATES[@]}" "$CAST_PKG"; do
    if is_never "$p"; then echo "FAIL: candidate $p matches NEVER list" >&2; rc=1; fi
  done
  # sanity: the guard itself must work
  for p in com.google.android.gms com.android.providers.media com.google.android.tv.bluetooth org.watchcraft.android; do
    is_never "$p" || { echo "FAIL: guard missed $p" >&2; rc=1; }
  done
  ((rc == 0)) && echo "self-test ok (${#CANDIDATES[@]} candidates + cast, ${#NEVER[@]} never patterns)"
  exit $rc
fi

# Abort before touching the device if anything is forbidden.
for p in "${LIST[@]}"; do
  if is_never "$p"; then echo "ERROR: $p is on the NEVER list, aborting" >&2; exit 1; fi
done

command -v adb >/dev/null || { echo "adb not found" >&2; exit 1; }
if [[ -n $HOST ]]; then
  [[ $HOST == *:* ]] || HOST=$HOST:5555
  adb connect "$HOST"
  [[ -n $SERIAL ]] || SERIAL=$HOST
fi
ADB=(adb)
[[ -n $SERIAL ]] && ADB+=(-s "$SERIAL")

LOG=${LOG:-./tv-debloat.log}
installed=$("${ADB[@]}" shell pm list packages | tr -d '\r' | sed 's/^package://')
disabled=$("${ADB[@]}" shell pm list packages -d | tr -d '\r' | sed 's/^package://')

printf '%-55s %-10s %-9s %s\n' PACKAGE INSTALLED ENABLED ACTION
for p in "${LIST[@]}"; do
  if ! grep -qxF "$p" <<<"$installed"; then
    printf '%-55s %-10s %-9s %s\n' "$p" no - skip; continue
  fi
  if grep -qxF "$p" <<<"$disabled"; then
    printf '%-55s %-10s %-9s %s\n' "$p" yes no "skip (already disabled)"; continue
  fi
  if ((APPLY)); then
    "${ADB[@]}" shell pm disable-user --user 0 "$p" >/dev/null
    printf '%s\t%s\n' "$(date -Is)" "$p" >>"$LOG"
    printf '%-55s %-10s %-9s %s\n' "$p" yes yes "DISABLED (logged to $LOG)"
  else
    printf '%-55s %-10s %-9s %s\n' "$p" yes yes "would disable"
  fi
done
((APPLY)) || echo "(dry run; use --apply to act)"

cat <<'MSG'

Manual settings still worth doing on the TV:
  - Settings -> Accounts & sign-in -> <account> -> Apps only mode
  - Settings -> Privacy -> Ads -> turn off ads personalisation
  - Settings -> Privacy -> Usage & diagnostics -> off
Undo with: tv-restore.sh --apply
MSG
