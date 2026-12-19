# Device QA scripts

Smoke and end-to-end checks to run on each supported handheld before a major release. They drive a
connected device over `adb` and only install the build and read state; they do not debloat or change
settings.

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
tools/qa/onboarding_e2e.sh <adb-serial> [out-dir]
```
Clears the app and drives the first-run flow by its Compose test tags (`ob_continue`,
`ob_access_action`, `ob_skip`, `ob_home`), scrolling with the D-pad, and saves a screenshot of each
step to `out-dir` (default `./qa-shots`). Confirms onboarding still reaches the home screen.

## Before a major release
1. `./gradlew testDebugUnitTest` (host unit tests).
2. `./gradlew assembleRelease`.
3. For each connected handheld: `smoke_test.sh <serial>`, then `onboarding_e2e.sh <serial>`.
4. Spot-check Performance, the overlay, and the charge limit on at least one Qualcomm and one
   MediaTek model.

Serials come from `adb devices`. The scripts never hard-code a serial or any personal data.
