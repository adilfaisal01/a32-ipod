#!/usr/bin/env bash
# FILE: ipodify.sh — one command to turn a fresh phone into a music-only Pod
# Usage: ipodify.sh [--dry-run] [--debloat] [--serial SERIAL]
#   --dry-run   print every adb command without running it
#   --debloat   also run debloat/a32_debloat.sh apply (Galaxy A32 SM-A325F list ONLY!)
#   --serial    target device serial (default: $A32_SERIAL, or the single attached device)
set -euo pipefail

APP="$(cd "$(dirname "$0")" && pwd)"

usage() {
  cat <<'EOF' >&2
Usage: ipodify.sh [--dry-run] [--debloat] [--serial SERIAL]

Turns a connected Android phone into a music-only Pod:
  * disables the package verifier (required so adb install does not hang after debloat)
  * pre-confirms immersive mode
  * sets com.adil.pod/.MainActivity as the home activity
  * turns Do Not Disturb on
  * sets all animation scales to 0
  * optionally runs debloat/a32_debloat.sh apply

WARNING: --debloat uses a Galaxy A32 (SM-A325F, One UI 5.1) specific package list.
         Running it on another phone will remove packages listed for that model anyway.
         It is reversible with: debloat/a32_debloat.sh restore-all
EOF
  exit 1
}

DRY=0
DEBLOAT=0
SERIAL="${A32_SERIAL:-}"
while [ $# -gt 0 ]; do
  case "$1" in
    --dry-run) DRY=1; shift ;;
    --debloat) DEBLOAT=1; shift ;;
    --serial)
      [ $# -ge 2 ] || usage
      SERIAL="$2"; shift 2 ;;
    -h|--help) usage ;;
    *) echo "ipodify.sh: unknown option $1" >&2; usage ;;
  esac
done

if [ -z "$SERIAL" ]; then
  mapfile -t DEVICES < <(adb devices | awk 'NR>1 && $2=="device" {print $1}')
  if [ "${#DEVICES[@]}" -eq 0 ]; then
    if [ "$DRY" -eq 1 ]; then
      SERIAL="<serial>"
    else
      echo "ipodify.sh: no device found (connect USB or set --serial / A32_SERIAL)" >&2
      exit 1
    fi
  elif [ "${#DEVICES[@]}" -gt 1 ] && [ "$DRY" -eq 0 ]; then
    echo "ipodify.sh: multiple devices attached; pass --serial SERIAL" >&2
    printf '  %s\n' "${DEVICES[@]}" >&2
    exit 1
  else
    SERIAL="${DEVICES[0]}"
  fi
fi

run() {
  if [ "$DRY" -eq 1 ]; then
    printf 'adb -s %s shell %s\n' "$SERIAL" "$*"
  else
    adb -s "$SERIAL" shell "$@"
  fi
}

if [ "$DRY" -eq 1 ]; then
  echo "DRY RUN — no commands will be executed"
else
  adb -s "$SERIAL" get-state >/dev/null 2>&1 \
    || { echo "ipodify.sh: device '$SERIAL' is not available (adb -s $SERIAL get-state)" >&2; exit 1; }
fi

echo "==> Package verifier off (adb install must not hang after debloat)"
run settings put global verifier_verify_adb_installs 0
run settings put global package_verifier_enable 0

echo "==> Pre-confirm immersive mode"
run settings put secure immersive_mode_confirmations confirmed

echo "==> Set Pod as the home activity"
run cmd package set-home-activity com.adil.pod/.MainActivity

echo "==> Do Not Disturb on"
if [ "$DRY" -eq 1 ]; then
  echo "adb -s $SERIAL shell cmd notification set_dnd on"
else
  adb -s "$SERIAL" shell cmd notification set_dnd on 2>/dev/null \
    || adb -s "$SERIAL" shell settings put global zen_mode 1
fi

echo "==> Animation scales to 0"
run settings put global window_animation_scale 0
run settings put global transition_animation_scale 0
run settings put global animator_duration_scale 0

if [ "$DEBLOAT" -eq 1 ]; then
  echo "WARNING: debloat/a32_debloat.sh uses a Galaxy A32 (SM-A325F / One UI 5.1) package list."
  echo "         Only use --debloat on that model; restore with debloat/a32_debloat.sh restore-all"
  if [ "$DRY" -eq 1 ]; then
    printf 'A32_SERIAL=%s %s/debloat/a32_debloat.sh apply\n' "$SERIAL" "$APP"
  else
    A32_SERIAL="$SERIAL" "$APP/debloat/a32_debloat.sh" apply
  fi
fi

if [ "$DRY" -eq 1 ]; then
  echo "Dry run complete; re-run without --dry-run to apply."
else
  echo "Done. Reboot the phone if the home activity does not appear immediately."
fi
