# Changelog

## 0.9.15

- **AYANEO Pocket S2** (not the Pro) gets its own profile, made from a device report: the S2 Pro's
  debloat preset and device fixes. Not tested on a unit yet.
- **AutoTDP**: when a game runs at the screen's rate, far above its target, AutoTDP waits and saves nothing.
  The game's profile now says so and offers two ways out: a lower screen rate or a higher target.
- **Debloat**: AYANEO's home no longer closes after a Debloat. The three packages it asks
  for (carrier settings, cell broadcasts and Digital Wellbeing) now stay installed. If you removed
  them with an older version, it can still close after a restart: pick them in Debloat's app list and
  press Restore.
- **Debloat** now says that Android deletes a removed app's data at the next reboot; it used to say the data
  was kept. This includes contacts and events saved only on the device.
- **Debloat on small screens**: more of the app list fits, and Restore and Remove no longer disappear
  while you search. The side effects question shows the picked apps that have one.
- **Display**: black level and contrast come back by themselves after you turn colour inversion or colour
  correction off.
- **Display**: On the Pocket DMG, Pocket S, Pocket DS and Pocket ACE, warm tone, black level, contrast and
  saturation now change the screen. If you had already moved them, the saved values start to show.
- **Konkr Pocket Advance**: Tweaks says when the volume steps service is off in Android's accessibility
  settings. Picking the same number turns it back on.
- **Live and overlay**: where the clock limit cannot be read, they show the clock alone instead of "0 MHz".
- **Confirmations** opened by touch or with the controller come into view with both buttons whole.
- **Controller**: Right from the side menu goes back to the control you left. In Performance, B goes back to
  the profile you opened, and a second B leaves the page on wide screens. The first D-pad press after a
  touch keeps the focus where it was if you can still see it.
- **Controller**: A no longer presses a control that has scrolled off the screen, such as Limit charging on
  Battery. The first A brings it back into view and the next one presses it.
- **Device report**: it includes the GPU clock on MediaTek models, or says it cannot be read.
- **Settings backup**: Import asks before it replaces your settings. A file from another model no longer
  removes this device's clock limits.
- **Setup and Home**: the Konkr Pocket Block and Pocket Micro Classic no longer offer the root script, which
  they do not need. Install Shizuku keeps its progress on the screen.
- **Send device report** shows all its choices, and the controller reaches every card in Live.
- **Pocket DMG, Pocket VERT**: turning clock control off or lifting a limit now puts the fastest core back at the limit
  of AYANEO's mode, also if you changed it in AYANEO's app. On the DMG in Max mode it stayed above it (3.36 instead of
  2.96 GHz).
- **If Pocket Nuts closes or is updated** while it holds clocks, fan, refresh rate or charging, an older helper of its own
  could put old values back. Only the newest one runs now, and after an update Pocket Nuts waits for the
  old ones to finish.
- **Maintenance**: each action shows its result under its own button.
- **Performance**: at the normal text size, moving a core slider no longer pushes the page down. The overlay's Move
  button has its own line.
- **System optimization**: Disable phone and SMS services no longer says "Failed" when one of its apps was
  already removed.
- **Without system access**, every closed section on Home gives the same reason, and the button hints show L1/R1 only
  when another section opens. With Shizuku stopped, Home starts at the button that starts it.
- **Setup**: the last page's button keeps its text on one line.

## 0.9.14

- **Optimizations that need a reboot**: after you change one, the page says it takes effect after a reboot and
  offers a Reboot button, which asks first. The "Needs reboot" label shows only on items that are not on yet.
- **Device report**: it says which Pocket Nuts made it, how long the device has been on, and whether
  AYANEO's side panel button has what it needs.
- **Konkr Pocket Advance**: volume steps come back when you open Pocket Nuts after a force-stop,
  unless you turned the service off yourself.
- **Konkr Pocket Advance**: the wheel's small volume steps are no longer mixed with the whole steps of
  AYANEO's own service. AYANEO's volume bar still shows next to ours.
- **AutoTDP and FPS** no longer stop when the screen's refresh rate changes during a game, for
  example when it goes to picture-in-picture on the Pocket DS.
- **Overlay**: Move in the quick panel shows the level the game uses, not always Compact.
- **Pocket DS**: the overlay starts at the bottom right of the top screen, where it no longer covers page
  titles. If you moved it, it stays where you put it.
- **Home**: Battery says when the model has no charge limit, also with the limit off.
- **Texts**: the bypass charging switch is translated in Portuguese and Spanish, and texts that were
  cut or wrong in Performance and Debloat are fixed.
- **Controller**: Start no longer presses the focused control, in the app and in the quick panel.
  After a touch, the first D-pad, A or Start press only shows where focus is, also when the button is
  held, and after scrolling by touch it picks a control you can see instead of jumping back to the top.
  A quick second A right after a section, a confirmation or a choice opens no longer presses its first
  control before you see it (it could turn on Limit charging, run Apply all or share the device report).
- **Controller**: the info button of each optimization and fix row can be reached with Right.
- **Controller**: focus lands where you expect: Home opens at its top on the first tile (it could open
  scrolled, with the tile cut off, on the first start after an update); the Access step of the setup
  starts on its button; in Performance, A on a list item starts at the top of its page, a game you add
  gets the focus, and removing a game or deleting the sessions keeps focus nearby; in Tweaks, Back to
  stock returns focus to its slider; B from a section opened on Home returns to the tile that opened it,
  and B on the access setup opened from Home goes back to Home instead of closing the app.
- **Controller**: an open confirmation keeps the focus until you choose or press B. Right from Cancel
  could land on the Clock control switch, where the next A changed the clocks. Elsewhere, Right moves
  only along its row; on an item of the Performance list it opens that item.
- **Controller**: on Battery without a charge limit (Pocket Micro Classic, Konkr Pocket Block), the first
  D-pad press now scrolls the page or opens the side menu instead of doing nothing.
- **Profiles**: a game without a profile now runs on Default instead of taking the profile of AYANEO
  Home, a launcher, Pocket Hinge or Pocket Nuts on the other screen, and its FPS is read for the game.
  A game in picture-in-picture keeps its profile while a launcher is in front. A Windows game keeps its
  own profile on the Pocket DS while the other screen has focus.

## 0.9.13

- **Pocket Air Mini, Konkr Pocket Advance**: if Pocket Nuts was closed or crashed while it changed the
  CPU limits, its limits could stay in your own AYANEO mode, even with Clock control off. Your values
  now go back right away, or at the next start at the latest.
- **Pocket Air Mini, Konkr Pocket Advance**: after Pocket Nuts was stopped or crashed with a CPU limit
  in force (the limit is then handed back), the next start with the same profile did not set it again,
  so the CPU ran at your own mode until the profile changed. The same could happen when Clock control
  was turned off and on again quickly. Pocket Nuts now checks the clocks for a few seconds after it
  starts and after each change, and sets the limit again when it is not in force.
- **Pocket Air Mini, Konkr Pocket Advance**: changing the CPU limits restarts AYANEO Home, and
  Android then switched off AYANEO's accessibility service, so the AYANEO/Konkr button no longer
  opened the side panel outside AYANEO's launcher. Pocket Nuts now switches that service off before
  each restart and back on right after, without touching the others, and only if it was on before;
  on Android 11 this also keeps Android from leaving it listed but not running. Where an earlier
  version had already switched it off, Pocket Nuts turns it on again once, and leaves it alone if
  you turn it off afterwards.
- **Updates in the app**: without "Display over other apps", Android 10 and later keep Pocket Nuts
  from opening itself after an update. It now opens through root or Shizuku when one of them runs,
  and otherwise shows a notification to tap.
- **FPS** in the overlay, recordings and Pocket Hinge is now the frames counted over the measured
  time: a game held at 60 reads 60, not 62.5, and no frames are lost between readings. AutoTDP
  decides as before: its thresholds follow the corrected reading.

## 0.9.12

- **Reports on GitHub**: the issue form now opens with the report's main parts filled in (model,
  system, display, CPU and GPU first; for a bug, the app's own log right after the system), where
  before a real report never fit and the form opened empty. The full report is copied and the field
  says to paste it. For a model Pocket Nuts does not know yet, **Report on GitHub (public)** is the
  main button. The buttons say the issue is public, and the report never names your files or folders.
- **Device report**: also lists the accessibility services that are on (other apps' only counted),
  the home screen app, and the input devices (Bluetooth ones without their name).
- **Spanish**: Pocket Nuts is now also in Spanish, following the system language or the per-app
  language setting (Android 13 and later).
- **Pocket DS with Pocket Hinge**: Pocket Hinge can see when a game profile holds the screen's
  refresh rate, so the two apps no longer undo each other's rate (it could end at 60 Hz instead of
  120); needs Pocket Hinge 0.9.6 or newer. A rate left held by a Pocket Nuts that was stopped or
  crashed is put back the next time it starts.
- **Updates in the app**: Pocket Nuts opens again after it updates itself, if it is allowed to display
  over other apps (the overlay needs the same permission). Without it, Android keeps the app closed,
  and you open it yourself.
- **About**: Pocket Nuts is part of Pocket Hardware, with buttons that open Pocket Bolts and Pocket
  Hinge on GitHub; the notice also names Konkr.

## 0.9.11

- **Connectivity engine** (Qualcomm models): on some models Qualcomm's CNE shares its process with a
  certificate service that stayed installed. Removing only CNE made that process crash in a loop on
  Wi-Fi changes, until Android offered a factory reset (seen on a Pocket S mini).
  - Without root the item is no longer offered there. If CNE was already removed, switching the item
    off puts it back.
  - With root on the Pocket S, S2 Pro and S mini, it removes both. Nothing is stopped while the device
    runs: the shared process ends at the next reboot, and the item reads as applied only after Android
    has saved the change. GPS may take longer to find a position (the service provides the
    certificates for its assistance download).

## 0.9.10

- **Pocket S mini**: Device fixes lists "Reduce screen ghosting". With root it turns on "Disable HW
  overlays" itself and again after every reboot, and stops OpenGL games waiting for vsync
  (`vendor.debug.egl.swapinterval` 0, read by the Adreno driver), which looked best on that panel.
  A game already open needs a restart to pick it up; some tearing is possible.

## 0.9.9

- **AutoTDP frame count**: when SurfaceFlinger's per-layer stats miss most of a game's frames (seen
  with DroidDeck's Wayland games), AutoTDP, the overlay and recordings count them from the layer's
  presented frames instead. Before, such a game at 30 FPS could read as waiting or as smooth.
- **Keep the controller on in short sleeps** (Pocket S2 Pro, Konkr Pocket FIT): the controller's
  power is put back the moment the screen turns off, so most sleeps no longer end with the controller
  reconnecting (and games showing it as removed and added). Before, it came back too late and the
  controller restarted at every screen off.
- **Background fixes** (VSync kick, Keep the controller on in short sleeps): checking whether the
  fix is running could, rarely, leave a process spinning at full CPU (heat and battery drain) when
  the fix's loop ended at the same moment.

## 0.9.8

- **Pocket DS**: with Pocket Hinge installed, it shows Pocket Nuts' live numbers and controls on the
  bottom screen; only Pocket Hinge, by its signing certificate, can read or change them.
- **D-pad focus**: the halo around a focused control is narrower and no longer touches the next
  chip or button, which now sit further apart. A focused chip is no longer tinted, so it cannot be
  mistaken for the selected one, which always shows a check. Moving to a confirm's buttons or to a
  card's first control keeps the question or the card's title on screen.
- **Confirms** show their question with the warning icon, and the hint bar says that B cancels
  while one is open.
- **Automation**: `control=false` handed the clocks back only when nothing else kept Pocket Nuts
  running; with the overlay or the charge limit on, the limits stayed until the service stopped.
- **Overlay size**: a Size setting (70 to 130 %) for every level, under the preview in Performance ›
  Overlay; L1 and R1 change it in Move overlay. Where Full would not fit (portrait), it draws at the
  largest size that fits and Performance says so.
- **Move overlay** ends when the screen turns off and keeps the spot it is in. Before, it stayed
  through the wake and covered the game for up to 30 seconds.

## 0.9.7

- **Charge limit** holds on more models and chargers:
  - Pocket ACE, Pocket DS and other G3x Gen 2 models went on charging from a plain 5 V source, such
    as a PC port. Charging now drops to a trickle that keeps the level about where it is.
  - Where the limit goes through AYANEO's own setting (Pocket S2 Pro), it works again when
    AYANEO's background app was not running, and a limit set in AyaSettings is no longer cleared
    when Pocket Nuts opens.
  - If the battery goes on charging, the limit is applied again. Home, the Battery screen and a
    notification say when it does not hold, or when charging did not start again afterwards.
  - The limit and the clock control start when the app is opened, also when Android had refused
    them in the background.
- **No wake on the charger** stays on: Android turned it off each time the power button woke the
  device.
- **Keep AYANEO's equalizer after a restart** (Tweaks; Pocket ACE, Pocket S, Pocket Micro and Micro
  Classic): AYANEO's app reset it about 20 seconds after every restart. Not tested on a Pocket Micro yet.
- **Keep the controller on in short sleeps** (Tweaks) also on the Pocket S2 Pro and Konkr Pocket FIT,
  with xsu or root: the controller stays connected for the first 10 minutes of sleep. Not tested on a
  Pocket FIT yet. On the Pocket Micro Classic with Shizuku it failed to turn on; now it does.
- **Send button settings to the controller again** (Tweaks, Konkr Pocket FIT): for when the
  Start/Select or Home/Turbo swap stops working after charging or sleep. Not confirmed on a
  Pocket FIT yet.
- The device report includes the memory state (RAM blocks offline, free RAM and swap) and the charging
  state: how the model stops charging, the battery and the charger, and what the charge limit did. It
  also says what powers the built-in controller, to find out why its sleep fix is not listed on a model.
- The app's report no longer carries the output of commands that failed, which could name the app in front.

## 0.9.6

<p align="center">
  <img src="docs/screenshots/home-pocket-s.png" width="49%" alt="The new Home on a Pocket S: one tile per tool with its state">
  <img src="docs/media/overlay-compact.png" width="49%" alt="The redrawn overlay at the Compact level over a homebrew game: FPS against the target, AutoTDP state, battery draw and temperature">
</p>

- Pocket MICRO 2 without Shizuku: Debloat, Tweaks and the clock loop work through AYANEO's root
  service, and clock changes apply within about a second.
- With Magisk, root commands share one su session, so Magisk no longer shows a "granted" or "denied"
  toast every few seconds; after a denial Pocket Nuts asks again only when it starts or on Refresh.
- **New look, made for the controller.** Every screen has a hint bar (A, B, L1/R1), L1/R1 move
  between sections, and the first press of the D-pad lands on the main button of the page.
  Buttons and chips are 48 dp, landscape uses an icon rail, the app runs full screen, and
  confirmations open in place instead of in a dialog. New fonts (Chakra Petch and Inter).
- **Home** is a dashboard: one tile per tool with its state, and a Help card with Report a bug and
  Send device report. The "Device" section is now **Tweaks**.
- **Debloat** says what it does, and removes the apps without side effects in one press (with a
  confirm in place). Apps with side effects are their own list, each saying what stops working.
- **Performance** lists the profiles beside the one you edit; AutoTDP is on the first screen and
  the per-core sliders fold away. A game's last "out of reach" or "mode limit" warning stays on
  its profile.
- **Gaming preset on every model**, read from the firmware's own Gaming mode where it has one.
- **Overlay** redrawn: Mini (FPS only), Compact and Full, with a frame-time chart in Full. A move
  mode (quick panel or Performance) lets you drag it or move it with the D-pad; it snaps to the
  corners and edges and remembers a spot per orientation. Taps under it reach the game on Android 12.
- **Target out of reach** warning when the game stays under the FPS target with every clock at the
  profile's top. A cap the profile set itself is no longer reported as the AyaSettings mode limit.
- **Pocket DS:** an optional live screen on the bottom display (FPS, clocks, temperatures and quick
  controls) while a game runs on top; it steps aside for games that use the bottom screen. Tweaks
  explains why an app can open on the wrong screen.
- **Warm tone** in Tweaks › Display: one switch and intensity for less blue light. Where Android has
  Night Light it drives it (its schedule and tile keep working; without root the intensity is set
  in Android's Night Light page); on the Pocket DMG and Pocket S Pocket Nuts draws the tint itself
  (root) and adds a Quick Settings tile. The Display card now shows with Shizuku too.
- **Keep all RAM after sleep** (System optimization): Qualcomm's memory power saver turned off
  blocks of RAM on screen-off and never gave them back until a reboot (3 of 16 GB on a Pocket S).
  It is now its own item, and it removes the saver for your user so it no longer starts.
- Settings backup format v2 (overlay level and position); v1 files still import.
- Black level and contrast come back after Night Light or Extra dim change, and after the app is
  restarted or updated.
- After a reboot on models whose firmware allows root only a few seconds after unlock (Pocket DMG),
  display and system settings are re-applied again, and Refresh finds root without restarting the app.
- AutoTDP keeps the clocks in cutscenes, menus and capped games, and a share sheet, dialog or quick
  menu over a game no longer switches its profile or splits the recorded session.
- Always-running Qualcomm services that the optimizations turn off (memory power saver, phone and
  data services) are now removed for your user, since a disabled one still started at boot.
  Optimizations you had on carry over.

## 0.9.5

- The model is recognized with AYANEO's Device Spoofing on. The spoof changes what apps read as
  the model and chip, so Pocket Nuts now reads them from the system's own `getprop`, which it
  leaves alone.
- Pocket MICRO 2: Home no longer offers to start Shizuku with root. Plain Shizuku is all the
  app needs there, and a Shizuku started through AYANEO's root service may not get frame counts.

## 0.9.4

- **Report a bug** on the Home screen: opens the GitHub bug form with the model, app version and
  device report filled in (a report too long for the link is copied to paste instead).
- Charge limit: when charging goes on past the limit after it was stopped, or the command fails,
  the notification and the Battery screen now say the system did not take it, instead of blaming a
  fast charger. The fast-charger warning stays on the models where PD chargers ignore the limit.
- Display: saturation, black level and contrast now check that SurfaceFlinger took the change, and
  say so when it did not, instead of failing silently.
- Device report: the full report failed on models where root runs without capabilities (Pocket
  Micro, Konkr Pocket Block), which cannot write the temporary file it used. It now needs no file.
- Pocket MICRO 2: AYANEO's root service returns at most 1 KB of output, which cut off the frame
  counts, so sessions were not recorded and the overlay and AutoTDP had no FPS. Reads and shell-level
  work now go through Shizuku when it runs. The app asks for Shizuku permission on this model, and
  Home › System access says why and can start Shizuku with root.
- Opening the device fixes screen puts back the black level and contrast after Night Light, color
  correction or color inversion replaced them.

## 0.9.3

- New model: **AYANEO Pocket Micro**, with the Micro Classic's debloat preset (same chip and
  firmware family). Not tested on a unit yet.
- New device fix on the Pocket Micro and Micro Classic: **Keep the controller on in short sleeps**.
  The system turns the built-in controller off at screen off, so it reconnected a few seconds after
  waking. The fix keeps it connected for the first 10 minutes of sleep, then lets it turn off.
  Off by default: while the controller stays on, sleep drains about 4–5% of battery per hour.
- Device report: a limited report now says why the full one was not possible (Shizuku not
  running, no permission, or the report command failed).

## 0.9.2

- Session recordings: the header now has the fan mode of Pocket Nuts and of the AYANEO game
  panel, so a recording shows whether Auto was driving the fan.
- Fan Auto: the description says when the fan stops (CPU and GPU under 70 °C) and why a game
  without clock limits can keep it running.
- Performance: a line now separates the Fan row from AutoTDP; the two work independently.
- Fixed: on the Konkr Pocket Block, commands that need root ran as shell. The display color
  settings (saturation, black level, contrast) now work there through Shizuku.
- Fixed: CPU limits on the Konkr Pocket Block stopped working some time after boot, when the
  system locks the CPU frequency files. On MediaTek chips the app now falls back to the chip's
  own CPU limit when those files refuse the write.

## 0.9.1

- New model: **AYANEO Pocket AIR** (Dimensity 1200), with a debloat preset built from the other
  MediaTek presets. Root through Magisk works there; CPU limits and AutoTDP are not tested yet,
  and its Mali GPU has no GPU limit in the app.
- New in the README: a short FAQ on what Debloat does and whether it is worth it.
- Fixed: root through Magisk could be missed on models without AYANEO's root helper. Magisk 30
  puts `su` in `/product/bin`, which the app did not check; it now looks in every folder of the
  system PATH.
- Root through Magisk: the first check now waits up to 15 s for Magisk's grant prompt instead of
  5 s, so a slow answer to the prompt no longer leaves the app without root.

## 0.9.0

- New model: **Konkr Pocket Block**, with its debloat preset. Performance works there through the
  root helper built into its firmware, together with Shizuku.
- Pocket Micro Classic: the same firmware root helper is there too, so plain Shizuku (Wireless
  debugging) now gives every feature; starting Shizuku as root through Root Script is no longer
  needed.
- Pocket Air Mini and Konkr Pocket Advance: **CPU limits per game with Shizuku**, without root,
  through the AYANEO mode in use. AYANEO's app restarts in the background when the profile changes
  (about half a second, never while it is in front) and your AyaSettings values stay as they were.
  AutoTDP, GPU limits, the fan and the refresh rate still need root there.
- Konkr Pocket Advance: **Volume steps** (Device tab, with Shizuku). The wheel's 15 big steps can be
  split into 30, 45 or 60 even steps, with Pocket Nuts' own volume bar; an accessibility service
  gets the wheel first, and a sound effect on the output fills in between the system's steps.
- **No wake on the charger** (System optimization): plugging in or unplugging a charger no longer
  turns the screen on; the power button and the fingerprint still wake it. Alarms and calls no
  longer turn the screen on by themselves, so **Apply all** leaves it out. Works with Shizuku.
- **Black level** and **Contrast** (Device › Display, root): black level turns near-black tones into
  black, for deeper shadows on IPS screens such as the Pocket Vert; contrast (0.90 to 1.10) works
  around mid-grey together with it. Both are applied in the display hardware.
- Color saturation now goes down to 0.50, for softer colors.
- Device report: **Open on GitHub** opens the Device report form already filled in, and **Save as a
  file** keeps a copy. On a fresh device the share sheet could only offer Bluetooth, so there was no
  way to send it.
- Pocket MICRO 2: system access went missing after a reboot (SELinux let only AYANEO's own apps reach
  its root service) and after an in-app update (closing Pocket Nuts in the middle of a command
  stopped that service until a reboot). Pocket Nuts now goes through AYANEO's own device service,
  like AYANEO Home does. If the root service already stopped, the app says to restart the device.
- Battery › Health and Standby: on models with two cells in series (Pocket S2 Pro, Konkr Pocket
  FIT and FIT Elite) the mAh now match the box. The gauge reports them at pack voltage, half the
  figure; percentages were already right.

## 0.8.0

- **Quick panel**: a small window over the game with its AutoTDP target and mode, fan and overlay,
  opened from a new Quick Settings tile or from Pocket Nuts' notification. It works with the D-pad,
  B closes it, and the game keeps its profile while it is open.
- Quick panel: **L1** and **R1** jump between sections, also right after it opens from a tap.
- If Pocket Nuts is closed while holding clocks, a fan curve, the refresh rate or a stopped charge
  (forced to stop, crashed, updated), a root or Shizuku process puts them back within seconds.
- With the screen off, the fan goes back to your own curve and Pocket Nuts stops reading until the
  screen is back on; the fan profile returns on wake. Clock limits and the charge limit stay.
- G3x Gen2 models (Pocket ACE, DMG, DS, EVO, S, S mini): the charge limit now stops USB-C PD fast
  charging too, through AYANEO's charger switch. Before, a PD charger kept charging past the limit.
- Pocket MICRO 2: every feature without setup (clock limits, AutoTDP, fan, charge limit), through
  AYANEO's root daemon built into its firmware. Shizuku is no longer needed there.
- **Battery › Health:** battery capacity against design and charge cycles, charger input, and
  storage wear. On MediaTek models (Micro Classic, Air Mini) it reads the design capacity and the
  charger correctly.
- Quick Settings tiles: **Overlay** shows or hides the overlay in the game in front, and
  **AutoTDP** switches that game's mode (Smooth, Balanced, Aggressive) without leaving it.
- Overlay per game: each game profile can show the overlay (Compact or Full), hide it, or follow
  the global setting. The tile changes only the game in front.
- Overlay: hidden on the launcher and inside Pocket Nuts; **Full** shows the play time of the game
  in front.
- The overlay works with Shizuku too (no root): from the Overlay tile or the quick panel. The quick
  panel shows only what works without root. On the Pocket Air Mini and Konkr Pocket Advance
  the temperatures come from Android's thermal service.
- Fan per profile, on models with AYANEO's game panel (AyaWindow): **Quiet**, **Balanced**,
  **Cool** or **Auto** (holds about 75 °C with the least noise), or **AYANEO** to leave it as is.
  Pocket Nuts sets AyaWindow's Custom fan curve, so AyaWindow must be in Custom; your own curve
  comes back when control stops or the profile is on AYANEO. Works with root or Shizuku-as-root.
- **Automation** (Performance › Automation, off by default): Tasker, ES-DE, Daijisho and similar
  apps can turn clock control or the overlay on and off, and set a profile's AutoTDP target, mode
  and fan, with a broadcast or an activity intent that carries the token shown in the app.
- Settings backup on the Home screen: export the performance profiles, charge limit and turned-on
  optimizations to a file, and import them after a reset or on another device. A file from another
  model leaves out its clock limits, which only fit the model that made them.
- **No limits on the charger** (Performance › Clock control): while plugged in, clock limits and
  AutoTDP are off for every profile, and they come back when you unplug. Fan, overlay and refresh
  rate still follow the profile.
- AutoTDP's "hot" point (where it stops giving clocks back) now comes from the model's kernel
  thermal trips instead of a fixed 95 °C: the throttling point most CPU and GPU sensors share. It is
  95 °C on the Pocket ACE, S2 Pro, DS and Vert; models whose trips cannot be read keep 95 °C.
- Without root, restarting Shizuku after a reboot is quicker: while Shizuku runs, **After a
  reboot › Prepare** on the Home screen lets Pocket Nuts turn Wireless debugging on by itself
  later (then tap Start in Shizuku), and gives Shizuku what its "Start on boot" option needs.
- New model: Konkr Pocket FIT (G3 Gen 3), with the Pocket S2 Pro's debloat preset, Gaming preset
  and Vsync fix (same chip and clock tables).
- Vsync fix now on the Pocket Vert too: its emulators freeze at 0 FPS with vsync off the same way.
- Gaming preset for the Pocket S (AYANEO's Gaming mode, measured).
- Controller: sliders (clock limits, charge limit, saturation) now move with D-pad left and right
  instead of losing focus, and the focused chip, switch, slider or button is tinted in the accent
  color so it can be found without touching the screen.
- Picking a clock preset on a profile now keeps everything that is not a clock limit (AutoTDP,
  refresh rate, overlay).
- Updating from the Home screen no longer stops at Android's "Install unknown apps" screen the first
  time: with Shizuku or root, Pocket Nuts allows its own installs before handing the update to the
  installer, as it already does for the overlay.
- The device report includes Pocket Nuts' own recent crashes and warnings, to help find bugs.
- GitHub issue forms for bug reports, device reports and recorded AutoTDP sessions.
- Interface cleanup:
  - **Performance:** clock sliders are neutral at "No limit" and orange only when a limit is set,
    without a dot per step. The Clock control card shows what is active first, and "No limits on
    the charger" only while control is on. Session recording and automation fold away at the
    bottom.
  - **Text:** card titles stand out from the rows in them. Shorter help texts, and plain language
    instead of system property names in the optimizations.
  - **Battery:** the slider has the same label and value layout as the others.
  - **Home:** the S2 Pro shows its chip (SM8650) instead of a codename.
  - **Debloat:** apps without a name show a short name with the package below.
  - **Controller:** a screen picked in the side bar takes the focus.
  - **Quick panel:** fits without scrolling.
- Fixed: the quick panel named the wrong app (a background app, or none on Android 11), and picking
  an overlay there did not show it until the app was opened.
- Fixed: on Android 11 (Pocket Air Mini) the overlay and AutoTDP did not see the game in front.
- Fixed: on models with AYANEO's own charge limit (MICRO 2, S2 Pro), Pocket Nuts set that limit to
  100% whenever its service stopped, even with its own charge limit off.
- Fixed: turning clock control off could leave a core slower than before, when a momentary limit
  was in place as control started (Pocket S2 Pro prime core: 3052 instead of 3302 MHz).
- Fixed: the warning about clocks raised by something else blamed only AyaWindow; on MediaTek
  models it is usually the system's own power manager.

## 0.7.0

- AutoTDP modes, per profile: **Smooth** holds the target most strictly and cuts the least,
  **Balanced** is the behavior so far and stays the default, **Aggressive** cuts the deepest and
  accepts the odd late frame. Replaying 55 minutes of The Knight Witch on the Pocket ACE: about
  the same average FPS in all three (59.4, 59.3, 59.2), the GPU held on average at 55%, 41% and 31%
  of its top, late frames from 6.2 to 7.4 per 2 s. Each mode learns its own cuts per game.
- PC games in GameNative, DroidDeck and Winlator are told apart: each one gets its own profile,
  its own AutoTDP learning and its own recorded sessions, instead of all sharing the emulator's.
  Pocket Nuts finds the game's Windows process (`TheKnightWitch.exe`) every few seconds, and lists
  the games it has seen at the top of **Add game** (The Knight Witch (DroidDeck)).
- AutoTDP says when the game is under its target because AyaSettings' mode (or heat) holds the part
  that limits it, with nothing left for AutoTDP to give: the overlay shows "mode limit", and the
  Performance screen names the game, the part and its clock, still for 30 minutes after the game
  leaves the front. After a reboot the Pocket ACE comes back in
  AyaSettings' Gaming mode, with the prime core at 1593 of 2956 MHz.

## 0.6.0

- Fixed: the overlay and AutoTDP read the wrong FPS (1–2) for PC games in GameNative and DroidDeck.
  They draw into a surface named without the app's package (`gndrm-scanout`,
  `droiddeck_wayland_game`); it is now matched by the app's uid. AutoTDP never cut clocks there
  before, since it saw too few frames.
- AutoTDP cuts deeper, mostly on the prime core: a domain at under 25% load goes down two steps at a
  time; a big FPS drop gives clocks back only to the domains doing the work (an idle prime core kept
  half of its cut for the rest of the session before); idle floors are re-probed two steps at a time.
- AutoTDP no longer re-probes a domain near its limit (65% load or more), which brought a short
  hitch back every ~25 s.
- AutoTDP gives clocks back up to 95 °C (the kernel's own first throttling point) instead of
  85 °C. The Pocket ACE runs games at 86–95 °C, so FPS drops were never recovered there.
- AutoTDP gives clocks back only to the domain holding the frames back: with the prime core at its
  top as the limit, the GPU was raised and kept at 680 MHz for nothing. Replaying a 23-minute
  session of The Knight Witch (ACE): half the late frames of 0.5.0, GPU held at 36% of its top
  instead of 62%.
- **Session recording** (Performance): while a game runs, saves FPS, late frames, each domain's
  load and clock, temperatures, fan and battery draw every 2 seconds, with or without AutoTDP. Each
  session shows its length, average FPS, draw and top temperature, and can be shared as a file to
  help tune AutoTDP for more models and games: a shared session replays in the unit tests as is.
- **Update** card on the Home screen when a newer Pocket Nuts is on GitHub: one tap downloads and
  installs it over the current one, keeping the settings, and reopens the app. Only a newer
  version signed like the installed one is accepted. After the first update, Android 12+ installs
  the next ones without asking.
- After an update, clock control, the overlay and the charge limit start again by themselves; before,
  they waited for the app to be opened.
- Compile all apps (speed) now frees the compiled code of debloated apps afterwards (about 440 MB
  on the Pocket ACE, 570 MB on the S2 Pro), and "Compile new apps fully" no longer makes Android's
  background job compile them at speed. Debloated apps stay uninstalled either way.

## 0.5.0

- Debloat presets are named by chip (SG8275, SM8475, SM8650, SM8250, SM8750P, MT6785) instead of by
  model; the DMG and DS presets were the same list and are now one.
- Profiles for the AYANEO Pocket S and Pocket S mini (SG8275 debloat preset) and the Pocket Micro
  Classic (new MT8781 preset).
- A root-started Shizuku now unlocks the root-only features (Performance, charge limit) on AYANEO
  models with no app root (Pocket MICRO 2, Micro Classic). Onboarding offers it: it saves a one-line
  starter to Downloads to run in AYANEO's Root Script, then you allow Pocket Nuts in Shizuku.
- New **Battery** tab (charge limit, bypass charging, and the standby card from the home screen) and
  **Device** tab (this model's fixes and the display settings).
- System optimization is shorter: items this model cannot use are hidden, each description is one
  line with an info button for the rest, and only labels that need attention remain (partially
  applied, needs reboot).
- Charge limit: stop charging at 50–90%, and only charge again 5% under the
  limit; or bypass charging, which holds the battery at the limit and runs the device from the
  charger. Pocket MICRO 2 and S2 Pro: through AYANEO's own charge setting, with Shizuku. Pocket
  VERT: with root, fast charging included. Pocket ACE, DMG, DS, S and S mini: with root; USB-C PD
  fast chargers that use the fast-charge chip ignore it (ACE, DMG, DS, S; not the S mini), and a
  notification says so.
- Fixed: the app changed the screen orientation when it opened on models with auto-rotate on
  (Pocket Micro Classic); it now keeps the launcher's orientation.

## 0.4.1

- Overlay: fan speed, battery time left at the current draw, and the 1% low FPS in Full mode.
- Color saturation slider (root), in System optimization: stronger colors on IPS screens, re-applied
  after a reboot.

## 0.4.0

- AutoTDP remembers what it learned per game (clocks and floors) across reboots and service
  restarts, and starts one step above it, instead of from the profile's limits every time. Changing
  the FPS target starts fresh; removing the profile forgets it.
- In-game overlay, in Performance: Compact (FPS, what AutoTDP is doing, watts, temperature in one
  line) or Full (every cluster's clock, cap and load, GPU, temperatures, late frames), in any corner.
  It works with clock control off too. With root or Shizuku the "display over other apps"
  permission is granted by itself.

## 0.3.0

- Standby card on the home screen: screen-off hours, deep sleep, battery used and days a full
  battery lasts in standby, since the last charge (Android's battery stats, Shizuku is enough).
- Turn off DuraSpeed (MediaTek: Konkr Pocket Advance, Pocket Air Mini), in System optimization.
- The Gaming preset button is now just "Gaming".
- New layout: the device first on the home screen, each tool with its state, a side bar with the
  tools when the device is held sideways, and two columns on wide screens.
- First-start guide: device, system access (Shizuku in five steps, each one detected by itself)
  and recommended first steps. It picks up where it was if Android closes the app meanwhile, and
  says plainly when there is no internet to download Shizuku.
- Fixed: with Shizuku, optimizations that Android resets on reboot were never re-applied (at boot
  there is no access yet). They are now re-applied the first time the app has access after a
  reboot.
- Performance: the preset the limits match is highlighted (or Custom), CPU clusters have names, a
  dot marks the profile in use, removing a profile asks first.
- Debloat: search, and the header scrolls away with the list.
- The device card and the welcome screen show a drawing of the model's shape: vertical (DMG, VERT),
  wide 16:9 (S2 Pro, ACE, EVO, Konkr Pocket FIT Elite), squarer 4:3/3:2 (Air Mini, KPA, MICRO 2) or dual screen
  (DS). Unknown models get a guess from their screens.
- Notification icon: a one-color nut with the ring and bolt (it was a plain white hexagon). The
  same shape is the launcher icon's monochrome layer for Android 13+ themed icons.

## 0.2.3

- Profiles for the Pocket EVO (DMG debloat preset) and Konkr Pocket FIT Elite (S2 Pro debloat preset
  plus the Android 15/16 packages of the KPFE preset), from device reports.
- The "GPU held by AyaSettings" warning no longer shows for Pocket Nuts' own GPU limit
  (Pocket ACE), and still shows when AyaSettings holds the GPU (Pocket Vert).

## 0.2.2

- Screen refresh rate per profile (screens with more than one rate): pin it while a game is in
  front, the user's own setting comes back when it leaves or control stops.
- Vsync fix (Pocket S2 Pro): emulators that freeze at 0 FPS with vsync off get going again on
  their own (a quick blink of the notification shade).

## 0.2.1

- AutoTDP only offers FPS targets a screen can show (30/40/45/60 on a 60 Hz panel, up to 165 on
  the Pocket DS top screen).
- Dual screens (Pocket DS): the game's profile stays on while the other screen has focus.
- Device report lists every refresh rate.
- Gaming (AYANEO) preset for the Pocket S2 Pro.

## 0.2.0

- **Performance screen** (needs AYANEO xsu or root): CPU and GPU limits per game, applied by a
  background service that follows the game in front and puts the clocks back when turned off.
  - Presets Max, Gaming (AYANEO's Gaming mode measured on the DMG, DS and ACE), Balanced and
    Economy, plus one slider per CPU cluster and for the GPU.
  - Live clocks, load, temperatures and battery draw.
  - Follows AyaSettings/AyaWindow mode changes instead of fighting them, never raises a clock above
    the system's value, and comes back by itself after a reboot.
- **AutoTDP** per profile: holds a 30/40/45/60/90/120 FPS target with the lowest clocks it can,
  under the profile's limits. Cuts one step at a time, undoes a cut that causes hitches, gives
  clocks back fast on heavier scenes, holds in menus and loading screens, and re-probes its floors
  after calm stretches. Tuned on the DMG (DuckStation) and the ACE (ARMSX2).
- "Apply all" in System optimization also keeps already-applied items re-applied after reboots.
- New icon: a hex nut with a lightning bolt.
- Fixes: Shizuku is only started with root when it carries Rikka's signature; undo returns to the
  stock value for items that were applied before Pocket Nuts; long xsu commands no longer crash the
  xsud daemon.
- User guide: docs/GUIDE.md.

## 0.1.0 (first public release)

- Device recognition with profiles for the Pocket DMG, VERT, ACE, DS, S2 Pro, MICRO 2, Air Mini
  and Konkr Pocket Advance, plus a generic profile for other models.
- Debloat with a preset per device, protected packages and side-effect warnings.
- 15 system optimizations, re-applied after reboot when Android resets them.
- Maintenance: compile all apps, trim storage, clear caches.
- Device fixes: hide the navigation bar (MICRO 2), screen ghosting (Air Mini).
- Privileged backends: AYANEO xsu, root, and Shizuku, with in-app Shizuku install and start.
- Device report for unregistered models (in the app, through Root Script, or over adb).
- English and Portuguese.
