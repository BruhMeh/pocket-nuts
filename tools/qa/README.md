# Device QA scripts

Smoke and end-to-end checks to run on each supported handheld before a major release. They drive a
connected device over `adb`; they do not debloat or change settings. `smoke_test.sh` installs the
build and reads state, keeping the app's data unless you pass `--clear`. `onboarding_e2e.sh` needs a
first run, so it only runs with `--clear`, which wipes the app's data: never use `--clear` on a device
whose owner keeps settings in the app.

Requirements: `adb` on PATH, `python3`, and a release APK (`./gradlew assembleRelease`).

## smoke_test.sh
```
tools/qa/smoke_test.sh [--clear] <adb-serial> [path-to-release.apk]
```
Installs the build over the installed one, keeping its data, then checks: the model shows on the first screen, it is recognized with the
profile from `devices.json`, the "N apps picked" count matches the model's debloat preset (packages
present on the device), and there is no crash in logcat. Exits non-zero if any check fails. `--clear` wipes the app's data
first (`pm clear`) so the checks see a fresh install; do not use it on a device whose owner keeps
settings in the app.

## onboarding_e2e.sh
```
tools/qa/onboarding_e2e.sh --clear <adb-serial> [out-dir]
```
Wipes the app's data (`pm clear`, which is what `--clear` agrees to; without it the script stops
before touching the device) and drives the first-run flow by its Compose test tags (`ob_continue`,
`ob_access_action`, `ob_skip`, `ob_home`), scrolling with the D-pad, and saves a screenshot of each
step to `out-dir` (default `./qa-shots`). Confirms onboarding still reaches the home screen.

## nav_profiles.py
```
tools/qa/nav_profiles.py <adb-serial> <debug.apk> (--holds LIST --as NAME | --no-holds) [--game PKG] [--cases base,next]
tools/qa/nav_profiles.py --self-test
```
One command for D-pad navigation and game profiles. It installs the debug build beside the release app (refused if
the debug build is already there), seeds its settings (a profile for a light app that plays the game), runs the
checks, removes the debug build and compares packages and settings with what it found; a difference is a failure.
Checks read data, not pictures: the focused control and its text from a screen dump, the active profile from the
build's own `/live` row, the md5 of the release app's settings files (root only). A failed check runs once more by
itself and is marked UNSTABLE if the second result differs. Summary on stdout (at most 20 lines), full log and the
dumps and screenshots of failures in `--out` (default `./qa-out`). `--cases next` runs only targets the current
release does not meet yet. Needs a landscape handheld, awake and unlocked, with root or Shizuku. Never opens the
release app; it opens Settings and the game app and closes them.

## Before a major release
1. `./gradlew testDebugUnitTest` (host unit tests).
2. `./gradlew assembleRelease`.
3. For each connected handheld: `smoke_test.sh <serial>`, then `onboarding_e2e.sh --clear <serial>` (wipes the app's data: test devices only).
4. Spot-check Performance, the overlay, and the charge limit on at least one Qualcomm and one
   MediaTek model.

Serials come from `adb devices`. The scripts never hard-code a serial or any personal data.
