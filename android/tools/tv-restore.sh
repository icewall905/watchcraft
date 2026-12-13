#!/usr/bin/env bash
# Re-enable packages disabled by tv-debloat.sh.
set -euo pipefail

usage() {
  cat <<'USAGE'
Usage: tv-restore.sh [options]
  (default)        dry run: list packages from the log that would be enabled
  --apply          actually run `pm enable`
  --all            every candidate in tv-debloat.sh (incl. cast) instead of the log
  -s SERIAL        adb serial (or ADB_SERIAL env); default: the single connected device
  --host IP[:PORT] `adb connect` first (default port 5555)
  -h, --help       this help
Env: LOG = log written by tv-debloat.sh (default ./tv-debloat.log)
USAGE
}

APPLY=0 ALL=0 SERIAL=${ADB_SERIAL:-} HOST=""
while (($#)); do
  case $1 in
    --apply) APPLY=1 ;;
    --all) ALL=1 ;;
    -s) SERIAL=${2:?-s needs a serial}; shift ;;
    --host) HOST=${2:?--host needs an address}; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
  shift
done

LOG=${LOG:-./tv-debloat.log}
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
if ((ALL)); then
  mapfile -t PKGS < <("$here/tv-debloat.sh" --print-candidates --with-cast)
else
  [[ -f $LOG ]] || { echo "no log at $LOG (use --all)" >&2; exit 1; }
  mapfile -t PKGS < <(cut -f2 "$LOG" | sort -u)
fi
((${#PKGS[@]})) || { echo "nothing to restore"; exit 0; }

if ! ((APPLY)); then
  printf 'would enable: %s\n' "${PKGS[@]}"
  echo "(dry run; use --apply to act)"
  exit 0
fi

command -v adb >/dev/null || { echo "adb not found" >&2; exit 1; }
if [[ -n $HOST ]]; then
  [[ $HOST == *:* ]] || HOST=$HOST:5555
  adb connect "$HOST"
  [[ -n $SERIAL ]] || SERIAL=$HOST
fi
ADB=(adb)
[[ -n $SERIAL ]] && ADB+=(-s "$SERIAL")

installed=$("${ADB[@]}" shell pm list packages | tr -d '\r' | sed 's/^package://')
for p in "${PKGS[@]}"; do
  if grep -qxF "$p" <<<"$installed"; then
    "${ADB[@]}" shell pm enable "$p" >/dev/null && echo "enabled $p"
  else
    echo "not installed: $p"
  fi
done
