#!/usr/bin/env bash
# Pocket Nuts device smoke/regression test. Run before each major release on every handheld.
# Checks, over adb, that a build installs, the model is recognized with the right profile, the
# debloat count matches the preset, and nothing crashes on launch.
#
# Usage: tools/qa/smoke_test.sh [--clear] <adb-serial> [path-to-release.apk]
# Needs: adb, python3 (or python). It installs over the installed build (its data is kept) and reads;
# it does not debloat or change settings. --clear wipes the app's data first (pm clear), so the first
# screen is a fresh install's: never on a device whose owner keeps settings in the app.
set -u
CLEAR=0; ARGS=()
for a in "$@"; do if [ "$a" = --clear ]; then CLEAR=1; else ARGS+=("$a"); fi; done
set -- ${ARGS[@]+"${ARGS[@]}"}
# Git Bash on Windows: don't rewrite device paths like /sdcard; convert local paths for adb/python.
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL="*" 2>/dev/null || true
if command -v cygpath >/dev/null 2>&1; then NATIVE(){ cygpath -m "$1"; }; else NATIVE(){ echo "$1"; }; fi
PY=python3; command -v python3 >/dev/null 2>&1 || PY=python
PKG=com.brumeh.pocketnuts
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SERIAL="${1:?usage: smoke_test.sh [--clear] <adb-serial> [apk]}"
APK="${2:-$(ls -t "$ROOT"/app/build/outputs/apk/release/*.apk 2>/dev/null | head -1)}"
A() { adb -s "$SERIAL" "$@"; }
pass=0; fail=0
ok() { echo "  PASS: $1"; pass=$((pass+1)); }
no() { echo "  FAIL: $1"; fail=$((fail+1)); }
dump() { A shell uiautomator dump /sdcard/pn_ui.xml >/dev/null 2>&1; A exec-out cat /sdcard/pn_ui.xml; }

[ -f "$APK" ] || { echo "No APK. Build with: ./gradlew assembleRelease"; exit 2; }
A get-state >/dev/null 2>&1 || { echo "Device $SERIAL not connected"; exit 2; }

MODEL=$(A shell getprop ro.product.model | tr -d '\r')
DEVICE=$(A shell getprop ro.product.device | tr -d '\r')
PRODUCT=$(A shell getprop ro.product.name | tr -d '\r')
BUILD=$(A shell getprop ro.build.display.id | tr -d '\r')
echo "== $MODEL ($DEVICE) =="

# Expected profile + preset from devices.json (strip any CR the Windows python adds).
INFO=$("$PY" - "$(NATIVE "$ROOT/app/src/main/assets/devices/devices.json")" "$DEVICE" "$PRODUCT" "$MODEL" "$BUILD" <<'PY' | tr -d '\r'
import json,sys
cat=json.load(open(sys.argv[1],encoding="utf-8")); dev,prod,model,build=sys.argv[2:6]
best=("","","")
for p in cat["profiles"]:
    m=p.get("match",{})
    # Same rule as the app: build prefixes, when set, must match (the Pocket Air Mini and the Konkr Pocket Advance share an identity).
    if m.get("build") and not any(build.lower().startswith(b.lower()) for b in m["build"]): continue
    if model in m.get("model",[]) or dev in m.get("device",[]) or prod in m.get("product",[]):
        best=(p["id"], p.get("debloatPreset",""), p.get("name","")); break
print((best[0] or "GENERIC") + "|" + (best[1] or "debloat/generic.json") + "|" + best[2])
PY
)
IFS='|' read -r PROFILE PRESET NAME <<< "$INFO"
echo "  profile=$PROFILE preset=$PRESET"

# Expected picked count = preset packages present on this device.
TMPF="${TMPDIR:-/tmp}/pn_pkgs.$$"
A shell 'pm list packages -u' | sed 's/package://' | tr -d '\r' | sort > "$TMPF"
EXPECT=$("$PY" - "$(NATIVE "$ROOT/app/src/main/assets/$PRESET")" "$(NATIVE "$TMPF")" <<'PY' | tr -d '\r'
import json,sys
apps={a["packageName"] if isinstance(a,dict) else a for a in json.load(open(sys.argv[1],encoding="utf-8"))["apps"]}
have=set(open(sys.argv[2]).read().split())
print(len(apps&have))
PY
)
rm -f "$TMPF"

# A prompt on the device (Google Play Protect's scan question) blocks `adb install` forever: time it out.
T=""; command -v timeout >/dev/null 2>&1 && T="timeout ${INSTALL_TIMEOUT:-180}"
inst() { INST=$($T adb -s "$SERIAL" install -r "$(NATIVE "$APK")" 2>&1); RC=$?; }
HAD=$(A shell pm list packages "$PKG" | tr -d '\r' | grep -cx "package:$PKG")
inst; [ $RC -ne 124 ] && ! echo "$INST" | grep -q Success && inst
if [ $RC -eq 124 ]; then
  no "APK install timed out after ${INSTALL_TIMEOUT:-180} s: answer the prompt on the device (often Google Play Protect) and run again"
  echo "== $MODEL: $pass passed, $fail failed =="; exit 1
fi
echo "$INST" | grep -q Success && ok "APK installs" || no "APK installs ($INST)"
A logcat -c 2>/dev/null
if [ "$CLEAR" = 1 ]; then
  A shell pm clear "$PKG" >/dev/null 2>&1
elif [ "$HAD" != 0 ]; then
  echo "  NOTE: $PKG was installed: its data is kept, the checks see its current screens (--clear for a fresh start)"
fi
A shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 6
UI=$(dump)
# The app shows the profile name (the Konkr models report a code like GT78-VN as their model).
echo "$UI" | grep -qF -e "$MODEL" -e "${NAME:-$MODEL}" && ok "model shown on first screen" || no "model shown ($MODEL / $NAME)"
if [ "$PROFILE" = "GENERIC" ]; then
  echo "$UI" | grep -qiE "generic|not recognized" && ok "generic profile shown" || no "generic profile shown"
else
  echo "$UI" | grep -qi "settings made for this model" && ok "recognized as a known model" || no "recognized"
fi
# The "N apps picked" line sits below the fold on short screens: scroll with the D-pad to reveal it.
SHOWN=""
for _ in 1 2 3 4; do
  SHOWN=$(dump | grep -oE '[0-9]+ apps picked' | grep -oE '[0-9]+' | head -1)
  [ -n "$SHOWN" ] && break
  A shell input keyevent 20 >/dev/null 2>&1
done
[ "${SHOWN:-x}" = "$EXPECT" ] && ok "debloat count $SHOWN matches preset ($EXPECT)" || no "debloat count: shown=${SHOWN:-none} expected=$EXPECT"
sleep 2
CRASH=$(A logcat -d 2>/dev/null | grep -iE "FATAL EXCEPTION|ANR in $PKG" | head -1)
[ -z "$CRASH" ] && ok "no crash in logcat" || no "crash: $CRASH"

echo "== $MODEL: $pass passed, $fail failed =="
exit $((fail>0))
