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

## Before a major release
1. `./gradlew testDebugUnitTest` (host unit tests).
2. `./gradlew assembleRelease`.
3. For each connected handheld: `smoke_test.sh <serial>`, then `onboarding_e2e.sh --clear <serial>` (wipes the app's data: test devices only).
4. Spot-check Performance, the overlay, and the charge limit on at least one Qualcomm and one
   MediaTek model.

Serials come from `adb devices`. The scripts never hard-code a serial or any personal data.
