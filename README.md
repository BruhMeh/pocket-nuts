<p align="center">
  <a href="https://github.com/BruhMeh/pocket-nuts/releases/latest"><img src="https://img.shields.io/github/v/release/BruhMeh/pocket-nuts?color=FF6A2B" alt="Latest release"></a>
  <a href="https://github.com/BruhMeh/pocket-nuts/releases"><img src="https://img.shields.io/github/downloads/BruhMeh/pocket-nuts/total?color=FF6A2B" alt="Downloads"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/BruhMeh/pocket-nuts" alt="License: GPL-3.0"></a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 11 or newer">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/BruhMeh/pocket-nuts"><img src="https://img.shields.io/badge/Obtainium-add_app-6E4FBF?logo=obtainium&amp;logoColor=white" alt="Add to Obtainium"></a>
  <a href="https://www.buymeacoffee.com/Brumeh"><img src="https://img.shields.io/badge/Buy_me_a_coffee-FFDD00?logo=buymeacoffee&amp;logoColor=black" alt="Buy Me A Coffee"></a>
</p>

<p align="center"><img src="docs/icon-512.png" width="128" alt="Pocket Nuts icon"></p>

<h1 align="center">Pocket Nuts</h1>
<p align="center"><b>N</b>ative <b>U</b>tility &amp; <b>T</b>uning <b>S</b>uite · <i>Pocket these nuts.</i></p>

Pocket Nuts debloats and tunes AYANEO and Konkr Android handhelds. It recognizes your model, loads
a debloat preset made for it, applies system optimizations for gaming and emulation, sets CPU and
GPU limits per game with an optional AutoTDP, and ships fixes for specific models. Every change can
be undone from the app.

**New here? Read the [user guide](docs/GUIDE.md).**

<p align="center"><img src="docs/screenshots/home-pocket-s.png" width="100%" alt="Home on a Pocket S: the device card says Recognized and Root, all features, with one tile per tool and what each has done, then Report a bug (public) and Send device report"></p>

> Unofficial community tool. Not affiliated with or endorsed by AYANEO or Konkr. It changes system
> settings and uninstalls system packages for your user: use it at your own risk.

## Features

- **Debloat:** a preset per model (Canta format). The apps without side effects go in one press;
  the ones with side effects are their own list, each saying what stops working; plus search and
  per-app restore. Packages are removed with `pm uninstall --user 0` and can be restored at any
  time. Packages the system or AYANEO's home needs are protected.
- **System optimization:** 18 items, each with its own on/off switch:
  - background restrictions for Google apps;
  - telemetry and error reports off;
  - phone and SMS services off on Wi-Fi-only devices;
  - automatic OTA off;
  - cached-app freezer and faster animations;
  - UI thread priority and no child process limit;
  - full AOT compilation for new apps;
  - DuraSpeed off on MediaTek models;
  - Qualcomm's memory power saver off on the Pocket ACE and Pocket S, so sleep does not take RAM away;
  - no screen wake when a charger is plugged in or unplugged.

  Plus, in Tweaks: **Warm tone** (Android's Night Light where it has one, or Pocket Nuts' own tint
  with a Quick Settings tile on the Pocket DMG, Pocket S and Pocket ACE), and color saturation,
  black level and contrast sliders (root) for IPS screens. On the Pocket DS they change both screens.

  Items that Android resets on reboot are re-applied: after the device is unlocked with xsu or
  root, or the first time you open the app after starting Shizuku.
- **Maintenance:** compile all apps (speed), trim storage, clear app caches.
- **Device fixes** (in Tweaks): Vsync fix for emulators that freeze at 0 FPS (Pocket S2, S2 Pro, Vert, Konkr
  Pocket FIT), hide the navigation bar (Pocket MICRO 2), reduce screen ghosting (Pocket Air Mini, Pocket S mini), finer
  volume steps for the wheel (Konkr Pocket Advance, with Shizuku).
- **Performance (xsu, AYANEO's root daemon on the Pocket MICRO 2, Shizuku on the Konkr Pocket Block and Pocket Micro Classic, or root):** CPU and GPU limits per
  game, switched automatically when the game in front changes:
  - presets Max, Gaming (AYANEO's own Gaming mode, read from the firmware where it has one),
    Balanced and Economy, or one slider per CPU cluster and for the GPU;
  - **AutoTDP:** holds an FPS target (30 up to the screen's refresh rate) with the lowest clocks it can, under the profile's
    limits, and gives clocks back on heavier scenes;
  - screen refresh rate per profile on high-refresh screens;
  - AutoTDP remembers what it learned per game, so the next session starts close to it;
  - fan per profile on models with AYANEO's game panel: Quiet, Balanced, Cool or Auto;
  - in-game overlay, mini (FPS), compact (one line) or full (every clock, load and temperature,
    frame-time chart, fan speed, 1% low, battery time left, play time), per game, placed anywhere
    with the D-pad or a drag; with Shizuku it shows FPS and temperatures;
  - "out of reach" and "mode limit" warnings when a game stays under its target;
  - Pocket DS: a live screen on the bottom display while a game runs on top;
  - quick panel over the game and Quick Settings tiles, usable with the D-pad;
  - live clocks, load, temperatures and battery draw;
  - follows AyaSettings mode changes instead of fighting them, and puts the clocks back when turned
    off, when the screen turns off (fan) and if the app is closed or crashes.
- **Charge limit:** stops charging at a set level, with an optional bypass; it also stops USB-C PD
  fast charging on the G3x Gen2 models, the Pocket Vert, S2 Pro and MICRO 2.
- **Battery health:** capacity against design, charge cycles, charger input and storage wear.
- **Automation:** Tasker, ES-DE, Daijisho and similar apps can switch clock control, the overlay and
  a profile's AutoTDP and fan with a token-protected intent (off by default).
- **Settings backup:** export the profiles, charge limit and optimizations to a file and import them
  after a reset or on another device; Import asks before it replaces anything.
- **Hardware view:** CPU and GPU clocks and the limits currently in place.
- **Standby:** screen-off battery use since the last charge (hours, deep sleep, % and mAh, days a
  full battery lasts), from Android's battery stats.
- **Guided first start:** shows the device it found and what works on it, sets up system access
  (Shizuku step by step, each step detected by itself) and suggests the first steps.
- **Shizuku setup:** installs the official Shizuku release (signature checked) and starts it
  with root when available.

<p align="center">
  <img src="docs/media/debloat-pocket-dmg.png" width="38%" alt="Debloat on a Pocket DMG: 5 apps left with no side effects, 84 of 89 already removed, and Remove 5 apps, then 20 with side effects and All 111 apps below">
  <img src="docs/screenshots/performance-pocket-s.png" width="59%" alt="Performance on a Pocket S: profiles for PPSSPP and RetroArch beside the one being edited, RetroArch on Balanced with AutoTDP holding 60 FPS">
</p>
<p align="center"><img src="docs/media/move-overlay.gif" width="640" alt="Move overlay: the quick panel opens over a homebrew game, Move overlay is pressed, the D-pad slides the overlay down onto the black bar and it snaps to the edge"></p>

On the Pocket DS, the bottom screen shows the game's FPS, clocks and quick controls while it runs on top:

<p align="center"><img src="docs/media/ds-live-pocket-ds.png" width="480" alt="Pocket DS with a homebrew game on the top screen and the live screen on the bottom one: 63 FPS, 1% low and late frames, the FPS of the last 2 minutes, each CPU cluster and the GPU with clock and load, temperatures, fan and battery"></p>

## Supported devices

| Device | Debloat preset | Performance | Fixes |
|---|---|---|---|
| AYANEO Pocket DMG | ✅ | ✅ | |
| AYANEO Pocket VERT | ✅ | ✅ | Vsync fix |
| AYANEO Pocket ACE | ✅ | ✅ | AYANEO's equalizer after a restart |
| AYANEO Pocket DS | ✅ | ✅ | |
| AYANEO Pocket S | ✅ | ✅ | AYANEO's equalizer after a restart |
| AYANEO Pocket S mini | ✅ | ✅ | Screen ghosting |
| AYANEO Pocket S2 Pro | ✅ | ✅ | Vsync fix, controller in short sleeps |
| AYANEO Pocket S2 | ✅ (not yet tested on a unit) | Not tested yet | Vsync fix, controller in short sleeps (not tested on a unit yet) |
| AYANEO Pocket EVO | ✅ | ✅ | |
| Konkr Pocket FIT | ✅ | ✅ | Vsync fix, controller in short sleeps, sending the button settings again (not tested on a unit yet) |
| Konkr Pocket FIT Elite | ✅ | ✅ | |
| AYANEO Pocket MICRO 2 | ✅ | ✅ | Hide navigation bar |
| AYANEO Pocket Micro | ✅ (not yet tested on a unit) | Not tested yet | Controller in short sleeps, AYANEO's equalizer after a restart |
| AYANEO Pocket Micro Classic | ✅ | ✅ with Shizuku | Controller in short sleeps, AYANEO's equalizer after a restart |
| AYANEO Pocket AIR | ✅ (not yet tested on a unit) | Not tested yet | |
| AYANEO Pocket Air Mini | ✅ | CPU limits with Shizuku | Screen ghosting |
| Konkr Pocket Advance | ✅ | CPU limits with Shizuku | |
| Konkr Pocket Block | ✅ | ✅ with Shizuku | |

Other models get a **generic profile**: all optimizations, plus a conservative debloat with only
packages that every preset removes. To add your model, see
[Help add your device](#help-add-your-device).

## Requirements

- Android 11 or newer.
- One way to run privileged commands. The app picks the first one available:
  1. **AYANEO root helper (xsu)**, built into most AYANEO firmwares. Nothing to set up.
  2. **Root** (Magisk or similar).
  3. **[Shizuku](https://shizuku.rikka.app/).** The app can install and start it for you.

Without any of them, the app can only show device information. **Performance** needs xsu or root:
with Shizuku only, Android does not let apps change CPU or GPU clocks. The Konkr Pocket Block and
the Pocket Micro Classic are the exception: their firmware has a root helper that Shizuku can use,
so Shizuku is enough there. On the
Pocket Air Mini and Konkr Pocket Advance, Shizuku gives CPU limits per game through the AYANEO mode
in use (no AutoTDP, GPU, fan or refresh rate).

## Install

1. Download `PocketNuts-<version>-release.apk` from
   [Releases](https://github.com/BruhMeh/pocket-nuts/releases) and install it.
2. To get updates automatically, add it to [Obtainium](https://github.com/ImranR98/Obtainium):
   with Obtainium installed, open
   [this link on the handheld](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/BruhMeh/pocket-nuts)
   and confirm. You can also add `https://github.com/BruhMeh/pocket-nuts` by hand.

   <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/BruhMeh/pocket-nuts"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="48"></a>

## FAQ

### What does Debloat do, and is it worth it?

It removes preinstalled apps that a gaming handheld does not use. On the Pocket DMG preset, most of
the 111 packages are phone services (mobile data, calls, carrier and SIM settings), extra Google
apps, printing, wallpapers and screen savers.

Each package is removed with `pm uninstall --user 0`: it is uninstalled for your user only, and the
original stays on the system partition. You can restore any package from the app, and a factory
reset brings them all back. Android deletes a removed app's data at the next reboot, so sync or back
up what you keep in it first, such as contacts saved only on the device.

With fewer apps, fewer processes start at boot and run in the background, which leaves more free
RAM and fewer wakeups in standby. The system also has fewer apps to compile and update. Debloat does
not raise FPS by itself. It is low risk because it can be undone, but if your device already runs
the way you want, you can skip it.

## Help add your device

If your model shows "Model not registered yet", send a device report. It has no personal data: no
serial number, accounts, Wi-Fi networks or installed apps (only which app is the home screen), and
no names of your files or folders. The issue it opens is public. There are three ways to make one:

- **In the app:** Home › **Report on GitHub (public)** opens the form filled in. When the report is
  too long for the link, the form gets its main parts and the full report is copied: paste it in the
  Device report field. **Send device report** shares it or saves it as a file instead.
- **On the handheld:** run [`device-report/collect_device_report.sh`](device-report) with
  AyaSettings › Device › Root Script.
- **From a PC over adb:** use the scripts in [`device-report/`](device-report).

Open an issue with the **Device report** form and attach the file. A Canta preset that already works on your device is also
welcome.

## Build

You need JDK 17 and the Android SDK (platform 35).

```sh
./gradlew testDebugUnitTest assembleDebug
```

Debug builds install next to release builds, as `com.brumeh.pocketnuts.debug`. Release builds are
signed only when a `keystore.properties` file exists at the repository root:

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## License

[GPL-3.0](LICENSE). AYANEO and Konkr are trademarks of their respective owners.

## Like my work?

Pocket Nuts is free and made in my spare time. If it made your handheld better, you can buy me a
coffee: it keeps new device profiles and features coming.

<p align="center">
  <a href="https://www.buymeacoffee.com/Brumeh" target="_blank"><img src="https://cdn.buymeacoffee.com/buttons/v2/default-violet.png" alt="Buy Me A Coffee" height="60" width="217"></a>
</p>

## Pocket Hardware

<p align="center"><img src="docs/pocket-hardware.svg" height="40" alt="Part of Pocket Hardware"></p>

Pocket Nuts is part of Pocket Hardware, free and open-source apps for AYANEO and Konkr handhelds:

- [Pocket Bolts](https://github.com/BruhMeh/pocket-bolts): emulators, set up for you
- [Pocket Hinge](https://github.com/BruhMeh/pocket-hinge): two screens, one device, for the Pocket DS
