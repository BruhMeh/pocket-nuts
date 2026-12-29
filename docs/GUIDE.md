# Pocket Nuts user guide

How to use each part of the app, from the first start to AutoTDP. Names in **bold** are what the
app shows on screen. The app is in English, Portuguese or Spanish, following your system language.

## 1. First start: system access

The first time you open it, Pocket Nuts shows which device it found and what it can do there, sets
up system access with you, and suggests the first steps. You can skip any of it and come back later.

<p align="center"><img src="media/welcome-pocket-s.png" width="640" alt="First start on a Pocket S: We found your device, Recognized, and what Pocket Nuts can do on it: remove bloatware, optimize the system, CPU and GPU limits per game"></p>

Pocket Nuts changes system settings, so it needs one of three ways to run privileged commands. The
device card on the home screen says which one it uses:

| Access | What it is | What you need to do |
|---|---|---|
| **Ayaneo xsu (root)** | A root helper built into most AYANEO firmwares | Nothing. It only comes up after you unlock the device once after a reboot. |
| **Ayaneo root daemon (root)** | AYANEO's root service on the Pocket MICRO 2 | Nothing. FPS, session recording and full device reports also need Shizuku running, with permission for Pocket Nuts: the app asks, and Home › System access can start Shizuku with root. |
| **Root (su)** | Magisk or similar | Allow Pocket Nuts when the root prompt shows up. All its root commands share one su session, so Magisk shows its toast once, not on every command. If you deny it, Pocket Nuts asks again only when it starts or when you tap refresh on the home screen. |
| **Shizuku** | An app that runs commands with adb rights | See below. |
| **Shizuku with root** | Konkr Pocket Block and Pocket Micro Classic: their firmware has a root helper that Shizuku can use | Set up Shizuku (below). The device card then shows root. |

With xsu, the root daemon or root, every feature works. With Shizuku only, everything works except **Performance**
(Android does not let apps change CPU or GPU clocks without root). The **overlay** still works with
Shizuku: turn it on with the Overlay tile or for one game in the quick panel. On models that hide
the thermal sensors from Shizuku (Pocket Air Mini, Konkr Pocket Advance), the temperatures come from
Android's thermal service instead.

**Setting up Shizuku** (devices without AYANEO root, such as the Konkr Pocket Advance and Pocket Air
Mini): the first start walks you through five steps, and each one is checked by itself,
so you just follow the screen:

1. **Install Shizuku**: the app downloads the official release and checks its signature. It needs
   internet; the first time, Android asks to allow installs from Pocket Nuts (Settings, Allow from
   this source, go back, Install).
2. **Turn on Developer options**: in About, tap Build number 7 times.
3. **Turn on Wireless debugging**, in Developer options.
4. **Pair and start Shizuku**: in Shizuku tap Pairing, then in Wireless debugging tap Pair device
   with pairing code and type the code in the Shizuku notification. Then tap Start in Shizuku. If
   Shizuku keeps searching, turn Wireless debugging off and on again.
5. **Allow Pocket Nuts** in the window that opens.

<p align="center"><img src="media/access-shizuku-kpa.png" width="480" alt="Give Pocket Nuts system access on a Konkr Pocket Advance: step 3 of 5, Turn on Wireless debugging, with Open Developer options and Checking automatically"></p>

Shizuku stops when the device reboots: open Shizuku and tap Start again. Until then the home screen
shows a **System access** card with **Set up access step by step**. With a PC, you can also start
it with the adb command that card shows.

To make that quicker: while Shizuku runs, tap **Prepare** in the **After a reboot** card on the
Home screen. After the next reboot, **Turn on Wireless debugging and open Shizuku** switches
Wireless debugging on for you (Wi-Fi must be on); then tap Start in Shizuku. The first time on each
Wi-Fi network, Android also asks to allow wireless debugging there; tick **Always allow on this
network** to skip it next time. Shizuku versions
that offer **Start on boot** also get the permission that option needs, so turn it on in Shizuku
to have it start by itself.

## 2. Home screen

Every screen works with the controller: the D-pad moves between controls (the focused one has an
orange ring), **A** selects, **B** goes back, **L1**/**R1** move between sections, and left/right
move a slider one step at a time. The bar at the bottom shows these buttons, and the first D-pad
press on a page lands on its main button. Confirmations open in place, on the button you pressed.

<p align="center">
  <img src="screenshots/home-pocket-s.png" height="320" alt="Home on a Pocket S: the device card says Recognized and Root, all features, with one tile per tool and what each has done, then Report a bug (public) and Send device report">
  <img src="media/home-pocket-dmg.png" height="320" alt="The same Home on the near-square Pocket DMG: the tiles go in two columns beside the icon rail; Clock control on with 3 game profiles">
</p>

- **Your device:** the model Pocket Nuts found, on top. **Recognized** means it has a debloat list
  and fixes made for it; the other labels say which system access it uses and the chip. If your
  model is not registered, the app uses a generic profile; please send a report with **Share
  device report** (see section 9).
- **Update:** when a newer Pocket Nuts is on GitHub, a card says so. **Update** downloads it and
  installs it over this one, keeping your settings; the app closes and opens again by itself. The
  first time Android asks to confirm; later updates install without asking (Android 12+). With
  Shizuku or root, Pocket Nuts also allows itself to install apps, so the update does not stop at
  Android's "Install unknown apps" screen. Google Play Protect may show "App scan recommended":
  choose **Scan app**, wait a few seconds, and the update goes on. Pocket Nuts only
  installs a newer version signed like the one you have. **What's new** opens the release notes.
  The app looks for updates at most every 6 hours; the refresh button looks right away.
- **Tools:** one tile per tool (Debloat, System optimization, Performance, Battery, Tweaks and
  Settings backup), each with what it has done so far. With the device held sideways they also stay
  in a bar on the left on every screen.
- **Help:** **Report a bug (public)** and **Send device report**, with **Report on GitHub (public)** inside it (see section 9).
- **CPU and GPU:** the clocks and the limits in place right now. A warning shows when something
  holds them below the maximum (AyaSettings' mode, AyaWindow's underclock or Pocket Nuts itself).
- **Standby:** how the battery did with the screen off since the last charge, from Android's own
  battery stats: hours with the screen off, how much of that was deep sleep, % and mAh used, and
  how many days a full battery would last in standby. Needs Shizuku, xsu or root. Use it to compare
  before and after a debloat or an optimization: charge to full, unplug and check after a night.
- **Health** (Battery screen): the battery's capacity left against its design and its charge
  cycles, what the charger gives right now (volts, amps, watts), and storage wear with the state of
  its spare blocks, as the kernel reports them. A dash means this model does not report that value.
  Models with two cells in series (Pocket S2 Pro, Konkr Pocket FIT and FIT Elite) show mAh like
  the box, twice what their battery gauge reports; the percentage is the same either way.
  Needs Shizuku, xsu or root.
- **Settings backup:** **Export** saves your performance profiles (clock limits, AutoTDP, fan,
  overlay, refresh rate), the charge limit and the optimizations you turned on to a `.json` file
  where you choose (Downloads by default), with the Display settings. **Import** puts them back, for
  example after a factory reset or on a new device. It asks first, because it replaces your profiles
  and your performance, overlay, battery and display settings: to keep them, cancel and export them.
  After **Replace**, Pocket Nuts hands the clocks back, starts again with the imported profiles and
  applies the file's optimizations that are not on yet. A file from another model brings its AutoTDP,
  fan, overlay and refresh settings, but not its clock limits: the Default profile and the games in
  the file keep the limits they have on this device.
  Debloat is not in the file: use the debloat list for your model.

## 3. Debloat

Removes preinstalled apps your handheld does not use, such as phone services and Google extras,
from a list made for your model. Fewer apps run in the background; it does not raise FPS by itself.

<p align="center"><img src="media/debloat-pocket-dmg.png" height="320" alt="Debloat on a Pocket DMG: 5 apps left with no side effects, 84 of 89 already removed, and Remove 5 apps, then 20 with side effects and All 111 apps below"></p>

1. Open **Debloat**. The first card has the apps with **no side effects**: **Remove N apps** removes
   all of them at once, after a confirm in place.
2. **With side effects** lists the others. Each one says what stops working (for example captive
   portal login, contacts, printing), so remove only the ones you do not need.
3. **All N apps** has the whole list, to pick apps one by one, restore them or search by name or
   package. Each app shows its state: **Installed**, **Removed** or not on this device.
4. A reboot afterwards is recommended.

The apps stay on the system partition: they are uninstalled for your user only. Bring one back from
the list, or all of them with **Restore all**. **Android deletes a removed app's data at the next
reboot**: contacts and events saved only on the device are lost if you remove their storage and
reboot, so back them up or sync them first. Packages the system
or AYANEO's home needs are protected and cannot be selected. **Digital Wellbeing** is one of them:
**Disable unneeded apps** in System optimization turns it off without removing it.

## 4. System optimization

Each item is a switch you can turn on and off. The labels under each item tell you more:

- **Resets on reboot:** Android undoes it on reboot; Pocket Nuts re-applies it after you unlock the
  device, as long as **Re-apply after reboot** is on (with xsu or root; with Shizuku, open the app
  after each reboot).
- **Needs reboot:** it only takes effect after a reboot. After you change one, the page says so and shows
  a **Reboot** button; it asks first, and waits up to 15 seconds so Android saves the change. Leaving the page
  cancels the wait.
- **Extra:** extras for gaming handhelds.
- **Not available:** this device or this access cannot use it (for example phone services on a
  device with a modem).

**Turn off DuraSpeed** (MediaTek models such as the Konkr Pocket Advance and Pocket Air Mini):
DuraSpeed stops background apps to speed up the app in front, and can also stop sync apps and
sleep managers during long sessions or standby. Undo turns it back on.

**Keep all RAM after sleep** (Pocket ACE, Pocket S): Qualcomm's memory power saver turns off blocks
of memory while the device sleeps and does not turn them back on, so less RAM is free for games
until a reboot (3 of 16 GB on a Pocket S). This switch turns that power saver off; restart afterwards.

<p align="center"><img src="media/keep-ram-pocket-s.png" width="800" alt="System optimization on a Pocket S: Keep all RAM after sleep is on"></p>

**No wake on the charger:** plugging in or unplugging a charger no longer turns the screen on, which
helps with a cover over the screen. The power button and the fingerprint still wake the device.
It uses Android's theater mode, so alarms and calls no longer turn the screen on by themselves, and
other wake keys stop working. Works with Shizuku.

**Apply all** turns on everything available except **No wake on the charger**, **Undo all** turns
everything off. Undo returns each
setting to the value it had before Pocket Nuts changed it, or to the stock value.

**Display** (in **Tweaks**). Saturation, black level and contrast need xsu or root and come back
after a restart while **Re-apply after reboot** is on. **Back to stock**, under a slider you moved,
undoes that one only.

<p align="center"><img src="media/warm-tone-pocket-s.png" width="800" alt="Tweaks, Display on a Pocket S: Warm tone on at 83% intensity; Android has no Night Light on this model, so Pocket Nuts draws it. Color saturation and black level below"></p>


- **Warm tone:** less blue light, easier on the eyes at night: one switch and an **Intensity**
  slider. Where Android has Night Light, it drives Night Light, so its schedule and its Quick
  Settings tile keep working, and **Open Night Light** goes to Android's own page; without root,
  set the intensity there. On the Pocket DMG, Pocket S and Pocket ACE, which have no Night Light,
  Pocket Nuts draws the tint itself (needs root) and adds a **Warm tone** Quick Settings tile. It has
  no schedule there yet, and comes back after a restart like the sliders below.
- **Color saturation** from 0.50 to 1.50 (1.00 is stock): softer colors below 1, stronger above,
  mostly useful on IPS screens.
- **Black level** from 0 to 10%: turns near-black tones into black, for deeper shadows on IPS
  screens. True black on the panel does not get darker, and high values hide detail in dark scenes;
  2 to 5% is a good start. It comes back by itself a few seconds after Night Light changes. While
  Extra dim, color inversion or color correction is on, that replaces it, and it comes back once you
  turn that off.
- **Contrast** from 0.90 to 1.10 (1.00 is stock): stretches the tones around mid-grey. Above 1,
  shadows get darker and highlights brighter; small steps go a long way, so 1.02 to 1.05 is a good
  start, and higher values hide detail in dark scenes. Below 1 softens the image. It works together
  with the black level and behaves the same way with Night Light, Extra dim and color inversion.

On the **Pocket DMG, Pocket S, Pocket DS and Pocket ACE** these four controls work in another way:

- Up to version 0.9.14 they changed nothing on the screen. If you had moved them, the values you
  saved start to show after the update. Put back the ones you do not want.
- Android's color inversion and color correction do not replace them.
- On the Pocket DS they change both screens. Its warm tone is Android's Night Light, with its
  schedule and tile, but Pocket Nuts draws the color, so it needs root there. It follows a change
  made in Android after a few seconds, and comes back after a restart even with **Re-apply after
  reboot** off.
- **Undo all**, in System optimization, also puts the three sliders back to stock and turns Pocket
  Nuts' own warm tone off. On the Pocket DS it leaves Night Light as it is. On other models Undo all
  does not touch Display.
- If a firmware has display software Pocket Nuts does not know, the controls are off and the page
  says so.

**Maintenance** (bottom of the screen):

- **Compile all apps (speed):** takes several minutes; keep the screen on. At the end it frees the
  space the compiled code of debloated apps takes (Android compiles them too); they stay uninstalled.
- **Trim storage:** runs fstrim on the internal storage.
- **Clear all app caches:** also deletes AyaWindow recordings that are still being processed.

## 5. Device fixes

In **Tweaks**, only the fixes for your model. The Pocket S2's come from a device report; no unit was
tested yet:

- **Hide the navigation bar** (Pocket MICRO 2): switches to gesture navigation, which draws no bar.
- **Reduce screen ghosting** (Pocket Air Mini, Pocket S mini): turns on "Disable HW overlays". On the
  S mini Pocket Nuts switches it with root and turns it on again after a reboot; there it also stops
  OpenGL games waiting for vsync, which can tear a little; restart a game that is already open.
  The Air Mini does not let apps change it, so Pocket Nuts opens Developer options and shows you
  which switch to tap; there it resets on reboot.
- **Vsync fix** (Pocket S2, S2 Pro, Vert, Konkr Pocket FIT): with vsync off, some emulators (Dolphin, AetherSX2/ARMSX2/NetherSX2,
  Vita3K, Azahar, RPCSX) freeze at 0 FPS after a few minutes. While one of them is in front, Pocket
  Nuts watches for that freeze and quickly opens and closes the notification shade, which gets the
  game running again. You may see the shade blink. A paused game is left alone. Needs xsu or root,
  and starts again after a reboot when "Re-apply after reboot" is on.
- **Keep the controller on in short sleeps** (Pocket Micro, Micro Classic, S2, S2 Pro, Konkr Pocket FIT): the
  system turns the built-in controller off when the screen goes off, so after waking it takes a few
  seconds to come back, and games and frontends see it disconnect and reconnect. With this on, the
  controller stays connected for the first 10 minutes of sleep (on the Micro and Micro Classic it
  restarts once just after the screen goes off; on the S2 Pro and FIT it usually does not); after that it turns off as usual and comes back when you wake the device. While it stays
  on, sleep drains several times more: about 2% of battery per hour on the S2 Pro and 4–5% on the Micro
  Classic, instead of under 1%; not measured on the other models. The 10 minutes can run over, by up to
  about 10 more, because the device only checks the time when it wakes up briefly. It starts again after a reboot
  when "Re-apply after reboot" is on.
  - Pocket Micro, Micro Classic: it only acts while GamePad Mode (quick settings) is on.
  - Pocket S2, S2 Pro, Konkr Pocket FIT: needs xsu or root; without it, the fix is not listed. Pocket Nuts
    looks up the controller's power pin in the firmware and only lists the fix when every check
    matches.
- **Keep AYANEO's equalizer after a restart** (Pocket ACE, Pocket S, Pocket Micro, Pocket Micro Classic):
  AYANEO's app resets your equalizer and turns its effect on about 20 seconds after every restart. With this
  on, it keeps the switch and the bands you set there. It works with Shizuku and only shows with the AyaWindow
  versions that do it (1.5.58 to 1.5.66); once on, it stays listed so you can turn it off. Not tested on a
  Pocket Micro yet.
- **Send button settings to the controller again** (Konkr Pocket FIT): for when the Start/Select or
  Home/Turbo swap set in AyaSettings stops working, for example after charging or sleep. It asks
  AYANEO's own service for what is saved and has it sent to the controller again; no setting changes.
  If the service does not answer as expected, nothing is sent and the screen says so.
- **Two screens** (Pocket DS): why an app can open on the wrong screen, and how to bring it to the
  top one (see section 8).
- **Volume steps** (Konkr Pocket Advance): its wheel moves the volume in 15 big steps. Pick 30, 45
  or 60 steps and each click moves a smaller, even step, with Pocket Nuts' own volume bar at the top
  of the screen. It needs Shizuku running: Pocket Nuts turns on its accessibility service ("Pocket
  Nuts volume steps", which only receives the volume keys and reads nothing on screen) and holds a
  sound effect on the output through Shizuku. While Shizuku is not running (after a reboot until
  you start it), the wheel works as usual. **Standard** turns it all off.
  If you force-stop Pocket Nuts, Android turns that service off; it comes back when you open the app,
  unless you turned it off yourself in Android's settings. While it is off there, Tweaks says so:
  pick the same number of steps again to turn it back on.

## 6. Performance: CPU and GPU limits per game

Needs xsu or root. Open **Performance** from the home screen.

**Pocket Air Mini and Konkr Pocket Advance with Shizuku:** CPU limits per game work without root.
Pocket Nuts writes them into the AYANEO mode in use and restarts the AYANEO app in the background
(about half a second; the game stays in front, and button mapping and the fan come back by
themselves), then puts your AyaSettings values back in place. The limits change when you open or
leave a game, not while the AYANEO launcher, AYANEO Settings or AYASpace is in front. AutoTDP, GPU
limits, fan modes and the refresh rate need root there.

### How the limits work

Your AYANEO firmware already limits clocks through the AyaSettings mode (Eco, Balanced, Gaming,
Max) and AyaWindow. Pocket Nuts adds its own limits **under** them: for each part of the chip the
**lowest** limit wins. Pocket Nuts can only lower clocks, never raise them above AyaSettings.

**Recommended setup:** set **AyaSettings › Performance › Max** and turn off AyaWindow's underclock
for your games, then set every limit in Pocket Nuts. One tool decides, and nothing fights.

With the screen off Pocket Nuts hands the fan back to your own curve, so a warm device cools down by
itself, and stops reading until the screen comes back on. The charge limit keeps working.

If Pocket Nuts is closed without stopping clock control (forced to stop, crashed, updated), a small
root or Shizuku process it leaves behind puts the clocks, fan curve, refresh rate and charging back
within a few seconds.

### Setting it up

<p align="center"><img src="screenshots/performance-pocket-s.png" width="800" alt="Performance on a Pocket S: profiles for PPSSPP and RetroArch beside the one being edited, RetroArch on Balanced with AutoTDP holding 60 FPS"></p>

1. Turn on **Clock control**. A notification stays while it runs; allow notifications when asked.
2. The profiles are listed beside the one you edit. The **Default** profile applies to every app
   without its own profile.
3. Tap **Add game** and pick a game or emulator to give it its own profile. PC games in GameNative,
   DroidDeck or Winlator are listed on their own at the top, such as **The Knight Witch
   (DroidDeck)**, once they have run with Clock control, the overlay or session recording on.
   Each one gets its own profile instead of sharing the emulator's.
4. For each profile, choose a preset or move the sliders:
   - **Max:** no limit from Pocket Nuts; the clocks follow AyaSettings.
   - **Gaming:** the same clocks as AYANEO's own Gaming mode, read from the firmware on models
     that have one; elsewhere about 90% of each cluster and of the GPU.
   - **Balanced:** about 80% of each cluster and of the GPU.
   - **Economy:** about 60%.
   - **Sliders:** one per CPU cluster and one for the GPU, on the chip's real frequency steps. The
     rightmost step is **No limit**. They fold away under the presets; AutoTDP is on the same
     screen.
5. **Screen refresh rate** (only on screens with more than one rate, such as the Pocket DS top
   screen): pin the screen to a rate while this profile is active. A game at 30 or 60 FPS does not
   need 120 Hz, and a lower rate saves battery. **Default** keeps your system setting, which comes
   back when the game leaves or control is turned off.
6. **Fan** (models with AYANEO's game panel, AyaWindow): how loud the fan gets while this
   profile is active.
   - **AYANEO:** the fan follows AyaWindow, as without Pocket Nuts. This is the default.
   - **Quiet:** slow until it gets hot. The device runs warmer.
   - **Balanced:** speeds up steadily with temperature.
   - **Cool:** fast early. The coolest and the loudest.
   - **Auto:** Pocket Nuts sets the speed to hold about 75 °C with the least noise. The fan stops
     while CPU and GPU stay under 70 °C, so a game without clock limits can keep it running; lower
     limits or AutoTDP let it slow down.

   These modes change AyaWindow's **Custom** fan curve, so set the fan to **Custom** in AyaWindow
   once; the profile shows a warning when it is not. If Pocket Nuts stops, the last curve stays and
   still speeds the fan up to full when hot. Turning **Clock control** off, or a profile on
   **AYANEO**, puts your own Custom curve back. A curve you edit in AyaSettings while a mode is
   active becomes the one that comes back.
7. Remove a game's profile with **Remove this profile**.

**No limits on the charger:** while the handheld is plugged in, clock limits and AutoTDP are off
for every profile, for full speed when power does not matter; they come back as soon as you unplug.
Fan, overlay and refresh rate keep following the profile.

Pocket Nuts checks the app in front every 2 seconds and switches profiles on its own. **Active
now** shows which profile is applied. When you turn **Clock control** off
or lift a limit, the CPU goes back to what AYANEO's current mode sets, and the GPU to no limit from
Pocket Nuts. After a reboot, control comes back by itself once you unlock the device.

**Live** shows each cluster's clock and limit, GPU clock and load, temperatures and battery draw
(only while not charging, since the reading on the charger is the charger's).

**Examples**, with AyaSettings in Max:

| Profile | Setting | Result |
|---|---|---|
| Default | Max | Home, browser, other apps: AyaSettings Max |
| PPSSPP | Gaming | While PPSSPP is in front: same clocks as AYANEO Gaming |
| RetroArch | Balanced | While RetroArch is in front: about 80% |

## 7. AutoTDP

AutoTDP holds an FPS target with the lowest clocks it can, to save battery and heat. It works per
profile, under that profile's limits: Gaming plus AutoTDP at 60 means "hold 60 FPS, never above
AYANEO Gaming".

1. Open a game's profile and turn on **AutoTDP**.
2. Pick the target. The choices go up to your screen's refresh rate (30, 40, 45 and 60 on a 60 Hz
   panel). **Use the FPS the game really runs at:** 30 for many PS2 and PS1 games, 60 for most
   others. The target belongs to the app, so in an emulator that runs games at both rates (ARMSX2:
   Dragon Quest VIII at 30, Dark Cloud at 60), change it when you switch games. With a target above what the game can reach, AutoTDP keeps clocks high for
   nothing; with a target below it, the game runs slower than it should.
3. Pick the mode:
   - **Smooth:** holds the target most strictly and cuts the least. For games where every hitch
     shows, at the cost of more battery and heat.
   - **Balanced** (default): cuts where there is room and gives clocks back at the first hitches.
   - **Aggressive:** cuts the deepest and accepts the odd late frame, for the most battery and the
     least heat.

   In 55 minutes of The Knight Witch on the Pocket ACE replayed under each mode, the average FPS
   was about the same (59.4, 59.3 and 59.2): most drops there come from the game itself. What
   changed was the clocks, with the GPU held on average at 55%, 41% and 31% of its top, and late
   frames went from 6.2 to 7.4 per 2 seconds. Each mode learns its own cuts per game.

   To save battery, lower the FPS target: AutoTDP then cuts the clocks to that rate.
4. Play. The status line under **Active now** shows what AutoTDP is doing:

| Status | Meaning |
|---|---|
| **waiting for the game (menu or loading)** | Few frames, or far more than the target (an emulator menu over a paused game): it holds. |
| **holding** | On target, keeping the clocks. |
| **lowered a clock** | It had headroom and cut one step. |
| **undid the last cut** | The last cut caused hitches: it went back and will not cut that deep again for now. |
| **raised clocks for a heavier scene** | FPS dropped: it gave clocks back to the part holding the frames back (half of its cut at once on a big drop). |

If the game stays under the target with every clock already at the profile's top, the overlay
shows **out of reach**: lower the target, or raise the profile's limits.

If the game stays under the target while the part holding it back is already at the limit of
**AyaSettings' mode** (or of heat), AutoTDP has nothing left to give. The overlay shows **mode
limit**, and the Performance screen says which game, which part and at what clock, for 30 minutes
or until the mode is raised. The last of these warnings also stays on the game's profile. A limit
the profile set itself is not reported as a mode limit. After a reboot AyaSettings may
come back in Gaming mode, which on the Pocket ACE holds the prime core at 1593 of 2956 MHz: set
**AyaSettings › Performance › Max** for more FPS.

What to expect:

- It goes down one step at a time, so the first minute or two of a game run at higher clocks.
- It keeps the clocks in cutscenes, menus and games capped below the target, and a share sheet,
  dialog or quick menu over the game does not switch its profile or split the recorded session.
- It remembers what it learned per game, also after a reboot, and next time starts one step above
  it. PC games inside GameNative, DroidDeck or Winlator are remembered one by one, not per emulator. Changing the FPS target starts fresh; removing the profile forgets it.
- After a heavy scene it keeps clocks higher for a while, then tries lower again every ~20 seconds
  of calm play.
- It never raises clocks while the chip is very hot (95 °C, where the kernel starts throttling it).
- If a game drops frames even with AutoTDP off or the profile at Max, that is the game or emulator's
  limit on your device; AutoTDP cannot add performance above the maximum.

If a game runs as fast as the screen, far above its target, AutoTDP waits and saves nothing. After
about 30 seconds the game's profile says so and offers up to two ways out: a lower screen rate for
that game, where the screen has one that fits, or a higher target.

### Overlay

To see AutoTDP at work over the game, pick a level in the **Overlay** card on the Performance
screen:

- **Mini:** the FPS only.
- **Compact:** one line with FPS and target, what AutoTDP is doing, battery draw, battery time left
  and the hottest temperature.
- **Full:** for tuning by hand: FPS, 1% low and late frames, a chart of the frame times of the last
  2 seconds, the profile in use, every CPU cluster's clock, cap and load, the GPU, temperatures, fan
  speed, battery draw and time left.

<p align="center">
  <img src="media/overlay-mini.png" width="49%" alt="Mini overlay over a homebrew game: only the FPS, 60, in the top-left corner">
  <img src="media/overlay-compact.png" width="49%" alt="Compact overlay over a homebrew game: 60 FPS against the 60 target, AutoTDP state, battery draw and temperature on one line">
</p>
<p align="center"><img src="media/overlay-full.png" width="800" alt="Full overlay over a homebrew game: 60 FPS, 1% low, the frame-time chart, the profile and what AutoTDP does, then each CPU cluster and the GPU with clock, cap and load, temperatures, battery draw, time left and fan speed"></p>

Battery draw and time left show only on battery: while charging the reading is the charger's. FPS
is the average of the last 2 seconds, so it takes a moment to follow a menu or a scene change. It
counts the frames the game showed in that time, so a game held at 60 reads 60 (up to 0.9.12 it read
62.5); the same number goes to recordings and to Pocket Hinge.

It hides on the launcher and inside Pocket Nuts, and comes back over the next game. **Full** also
shows how long the game in front has been played (screen-on time; a trip to the launcher keeps it).
**Size** (70 to 130 %) makes every level smaller or larger; in **Move overlay**, L1 and R1 change
it over the game. On a screen too small for the chosen size, Full draws at the largest size that fits.

The overlay starts at the top left; on the Pocket DS, at the bottom right of the top screen.
**Position** picks a corner or the middle of an edge. **Move overlay** (in the Performance screen
or the quick panel) lets you drag it, or move it with the D-pad: **A** keeps the new spot, **B**
cancels and **Y** puts it back in its corner. Turning the screen off keeps the spot it is in, as
when it is left alone for 30 seconds. It snaps to the corners and edges, and the spot is
kept apart for landscape and portrait. Taps under it reach the game. It works with **Clock
control** off too (then nothing is limited, it only shows). With root or Shizuku the "Display over
other apps" permission is granted by itself; otherwise **Open settings** and allow it.

<p align="center"><img src="media/move-overlay.gif" width="640" alt="Move overlay: the quick panel opens over a homebrew game, Move overlay is pressed, the D-pad slides the overlay down onto the black bar and it snaps to the edge"></p>

Each game profile has its own **Overlay** row: **Default** follows the Overlay card, or pick
**Off**, **Mini**, **Compact** or **Full** for that game only, for example the overlay on in one
game and hidden everywhere else.

### Pocket DS live screen

On the Pocket DS the bottom screen can show FPS, clocks and quick controls while you play: see
section 8.

### Quick Settings tiles

These tiles change things without leaving the game. Add them by editing the Quick Settings panel
(the pencil icon):

- **Overlay:** steps the overlay in the game in front through Off, Mini, Compact and Full, and says
  which game. In a game with a profile only that game changes. With no profile in front (or on the
  lock screen) it changes the overlay for all games.
- **AutoTDP:** switches the mode of the game in front: Smooth, Balanced, Aggressive. It is greyed
  out until that profile (or the default one) has an FPS target and Clock control is on.
- **Quick panel:** opens a small window over the game with its AutoTDP target and mode, fan and
  overlay. A game without a profile gets one, from the default profile, on its first change. It
  works with the D-pad, **L1** and **R1** jump between its sections and **B** closes it. It also
  has **Move overlay**. The same panel opens from **Quick panel** in Pocket Nuts' notification.
- **Warm tone** (Pocket DMG, Pocket S and Pocket ACE): turns Pocket Nuts' warm tone on and off (see section 4).
  On models with Night Light, the Pocket DS too, use Android's own tile.

<p align="center"><img src="media/quick-panel.png" width="640" alt="The quick panel over a homebrew game in RetroArch: 60 FPS now, AutoTDP on with the 60 FPS target and the Balanced mode"></p>

### Automation

Turn on **Allow other apps to change settings** at the bottom of the Performance screen to let
Tasker, a frontend (ES-DE, Daijisho) or a script change settings, for example a lower AutoTDP target
when a light emulator starts. It is off by default, and every command must carry the **token**
shown there; turning the switch off and on makes a new one.

Send a broadcast to `com.brumeh.pocketnuts` (or start an activity) with the action
`com.brumeh.pocketnuts.action.SET` and string extras:

| Extra | Values |
|---|---|
| `token` | the token (required) |
| `control` | `true` / `false`: Clock control on or off |
| `overlay` | `off` / `mini` / `compact` / `full` |
| `profile` | a package name, such as `org.ppsspp.ppsspp`; without it, the Default profile. A profile that does not exist yet starts from Default |
| `fps` | AutoTDP target for the profile; `0` turns AutoTDP off |
| `mode` | `smooth` / `balanced` / `aggressive` |
| `fan` | `ayaneo` / `quiet` / `balanced` / `cool` / `auto` |

From a PC over adb: `adb shell am broadcast -a com.brumeh.pocketnuts.action.SET -p com.brumeh.pocketnuts --es token <token> --es profile org.ppsspp.ppsspp --es fps 60 --es mode aggressive`

### Session recording

To help tune AutoTDP for your model and your games, turn on **Record play sessions** at the bottom
of the Performance screen and play as usual. Every 2 seconds while a game draws, it saves the FPS,
late frames, each CPU cluster's and the GPU's load and clock, temperatures, fan speed and battery
draw, and what AutoTDP decided. It works with AutoTDP off too.

Each game session becomes one entry (a minute without frames, or another app in front, starts a
new one) with its length, average FPS, battery draw and top temperature. **Share** sends the file;
attach it to a GitHub issue (the **AutoTDP session** form asks for the rest) or post it on Discord
with the game and the emulator you used. A
session holds the model, its Android build and the game's package name; nothing else, and it stays
on the device until you share it. Battery draw is only recorded off the charger, so play unplugged
if you can. The 30 most recent sessions are kept.

## 8. Two screens (Pocket DS)

The Pocket DS has a large top screen and a small touch screen below it. Pocket Nuts can use the
bottom one while you play on the top one.

### Live screen while playing

Turn on **Live screen while playing** in Performance › **Overlay** (the **Bottom screen** card),
or in the quick panel. While a game runs on the top screen and AYANEO's launcher is on the bottom
one, the bottom screen shows two tabs:

- **Live:** the game's FPS with its 1% low and late frames, the FPS of the last 2 minutes (▼ where
  AutoTDP lowered a clock, ▲ where it raised one), each CPU cluster and the GPU with clock and
  load, temperatures and fan speed, and the battery.
- **Controls:** the game's AutoTDP target and mode, fan and overlay, by touch. Changes are saved to
  the game's profile. With **Clock control** off, only the overlay is there.

**Hide** puts it away. Games that use the bottom screen themselves keep it: the live screen steps
aside for them. The overlay on the top screen (section 7) works at the same time, if you want both.

With **Pocket Hinge** (the Pocket DS app) installed, the bottom screen is Hinge's: it shows Pocket
Nuts' live numbers and controls, and the Bottom screen card has **Open Pocket Hinge** instead of the
switch.

<p align="center"><img src="media/ds-screens-setting.png" width="800" alt="Performance on the Pocket DS, Overlay: Top screen picks the overlay level over the game, Bottom screen has the Live screen while playing switch"></p>
<p align="center">
  <img src="media/ds-live-pocket-ds.png" width="49%" alt="Pocket DS with a homebrew game on the top screen and the live screen on the bottom one: 63 FPS, 1% low and late frames, the FPS of the last 2 minutes, each CPU cluster and the GPU with clock and load, temperatures, fan and battery">
  <img src="media/ds-controls-pocket-ds.png" width="49%" alt="Pocket DS with the Controls tab on the bottom screen: AutoTDP switch, fan modes and overlay levels for the game on top">
</p>
<p align="center"><img src="media/ds-live-screen.gif" width="560" alt="Pocket DS: the bottom screen switches from Live to Controls (AutoTDP, fan and overlay buttons) and back, by touch, while the game keeps running on top"></p>

### An app opened on the wrong screen

An app opens on the screen it was started from. Started from AYANEO's bottom launcher, it stays on
the bottom screen until you close it (recent apps) and start it again from the top screen.
**Tweaks** › **Two screens** says the same on the device.

### Refresh rate

The top screen runs at up to 165 Hz. A game at 30 or 60 FPS does not need that: a game profile can
pin the top screen to a lower rate while it plays (section 6, **Screen refresh rate**).

## 9. Help add your device

If your model shows the generic profile, or to report a bug, send a device report. It contains no
personal data (no serial number, accounts, Wi-Fi networks or installed apps, only which app is the
home screen). If something stopped working, make the report while it is broken, before a restart: it
says how long the device has been on and whether AYANEO's side panel button has what it needs. With
Shizuku, xsu or root it also has Pocket Nuts' own recent crashes and warnings, without the commands and output
that could name a game.

- In the app, on the home screen (for a model Pocket Nuts does not know yet, the main button under
  the device): **Report on GitHub (public)** opens the form already filled in, and **Send device
  report** shares the file or saves it instead. **Report a bug (public)** opens the bug form with the
  model, version and report filled in: describe what happened and submit. A report is longer than a
  link can carry: the form gets its main parts (the app's own log first for a bug), the full report
  is copied, and the field's first line says to paste it there. Issues on GitHub are public; the
  report never names your files or folders.
- Without the app: see [device-report/README.md](../device-report/README.md).

Open an issue on GitHub with the **Device report** form and attach the file.

## 10. Troubleshooting

| Problem | What to do |
|---|---|
| **Performance** is greyed out | Needs xsu or root. On the Konkr Pocket Block, Pocket Micro Classic, Konkr Pocket Advance and Pocket Air Mini, Shizuku is enough. With xsu, unlock the device once after a reboot and tap refresh. |
| GPU never goes above a certain clock | AyaSettings' **GPU Limit** for the current mode. Set AyaSettings to Max. |
| **Another tool raised the clocks N times** | AyaWindow's underclock or an AyaSettings mode change is writing the same clocks. Turn off the underclock for that game. |
| After switching AyaSettings from Max to Gaming while a profile limits the clocks, they stay higher | Where Pocket Nuts can read AYANEO's mode it follows the switch by itself. Where it cannot, turn **Clock control** off and on. |
| Pocket DMG in AYANEO's Max mode, perhaps the Pocket VERT too: the fastest core still goes above the mode's limit | Up to version 0.9.14, turning **Clock control** off or lifting a limit left it there. If you had turned it off before the update, turn **Clock control** on and off once. |
| **Root (su)** stays unavailable after you denied Magisk | Allow Pocket Nuts in Magisk's Superuser list, then tap refresh on the home screen. |
| Shizuku stopped working | It stops on every reboot; start it again from the home screen. |
| The launcher still shows the old app icon after an update | The AYANEO launcher keeps icons until it restarts: reboot the device. |
| An optimization shows **Partially applied** after a while | Android moved some apps back to their usual background state. Tap it again, or leave **Re-apply after reboot** on. |
