#!/usr/bin/env bash
# Pocket Nuts onboarding end-to-end: drives the first-run flow by the Compose testTags
# (ob_continue, ob_access_action, ob_skip, ob_home) and screenshots each step. Use it to confirm
# onboarding still reaches the home screen on a model after UI changes.
#
# Usage: tools/qa/onboarding_e2e.sh --clear <adb-serial> [out-dir]
# Needs: adb and the app installed. Onboarding only shows on a first run, so --clear wipes the app's
# data first (pm clear): never on a device whose owner keeps settings in the app. Without --clear it
# stops before touching anything.
set -u
CLEAR=0; ARGS=()
for a in "$@"; do if [ "$a" = --clear ]; then CLEAR=1; else ARGS+=("$a"); fi; done
set -- ${ARGS[@]+"${ARGS[@]}"}
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL="*" 2>/dev/null || true
PKG=com.brumeh.pocketnuts
SERIAL="${1:?usage: onboarding_e2e.sh --clear <adb-serial> [out-dir]}"
OUT="${2:-./qa-shots}"; mkdir -p "$OUT"
A() { adb -s "$SERIAL" "$@"; }
shot() { A exec-out screencap -p > "$OUT/$1.png"; echo "  shot: $OUT/$1.png"; }
# Bounds of a resource-id, scrolling it into view with the D-pad (onboarding is D-pad friendly).
find_tag() {
  local tag="$1" i xml b
  for i in 0 1 2 3 4 5 6; do
    xml=$(A shell uiautomator dump /sdcard/pn_ui.xml >/dev/null 2>&1; A exec-out cat /sdcard/pn_ui.xml)
    b=$(echo "$xml" | grep -oE "resource-id=\"$tag\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | head -1)
    [ -n "$b" ] && { echo "$b"; return 0; }
    A shell input keyevent 20 >/dev/null 2>&1   # DPAD_DOWN to scroll
  done
  return 1
}
tap_tag() {
  local b x1 y1 x2 y2
  b=$(find_tag "$1") || { echo "  MISS: tag '$1' not found"; return 1; }
  x1=${b%%,*}; x1=${x1#[}; rest=${b#*,}; y1=${rest%%]*}
  x2=$(echo "$b" | grep -oE '\]\[[0-9]+' | grep -oE '[0-9]+'); r2=${b##*,}; y2=${r2%]}
  A shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 )) >/dev/null 2>&1
  echo "  tapped $1"; sleep 2; return 0
}

A get-state >/dev/null 2>&1 || { echo "Device $SERIAL not connected"; exit 2; }
if [ "$CLEAR" != 1 ]; then
  echo "Onboarding needs a first run: pass --clear to wipe $PKG's data on $SERIAL first (settings, profiles and everything else in the app go)."
  exit 2
fi
echo "== onboarding e2e on $(A shell getprop ro.product.model | tr -d '\r') =="
A shell pm clear "$PKG" >/dev/null 2>&1
A shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
A shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 5
shot 01-welcome
tap_tag ob_continue || { echo "onboarding stuck at welcome"; exit 1; }
shot 02-access
# Access step: no root -> Shizuku setup (ob_access_action/ob_skip); root -> straight to ready.
if find_tag ob_home >/dev/null 2>&1; then
  shot 03-ready
  tap_tag ob_home && echo "RESULT: reached home (root device)" || echo "RESULT: ready shown, home tap missed"
elif find_tag ob_skip >/dev/null 2>&1; then
  tap_tag ob_skip; shot 03-ready
  tap_tag ob_home && echo "RESULT: reached home via skip (no-root device)" || echo "RESULT: ready shown"
else
  echo "RESULT: at Shizuku setup step (expected on a no-root device)"
fi
