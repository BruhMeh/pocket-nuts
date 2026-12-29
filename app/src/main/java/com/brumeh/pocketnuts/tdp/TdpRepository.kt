package com.brumeh.pocketnuts.tdp

import android.content.Context
import android.os.Build
import com.brumeh.pocketnuts.device.DeviceInfo
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.brumeh.pocketnuts.BuildConfig
import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.device.CpuPolicy
import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.device.PresetSpec
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** What the control loop did last. */
data class TdpRuntime(
    val running: Boolean = false,
    val foreground: String? = null,
    /** Package whose profile is applied, or null for the default caps. */
    val activeProfile: String? = null,
    /** Times something raised a clock above our cap since the service started. */
    val overrides: Int = 0,
    /** AutoTDP running for the app in front: its target, the FPS it saw, what it did. */
    val autoFps: Int? = null,
    val fps: Double? = null,
    val autoAction: AutoAction? = null,
    /** GPU cap Pocket Nuts holds now, MHz; null when it holds none. */
    val gpuHeldMhz: Int? = null,
    /** For the overlay (read while it or AutoTDP is on): late frames, live readings, load. */
    val late: Int? = null,
    val low1: Double? = null,
    val live: TelemetrySample? = null,
    /** The last window's frames per frame-time bucket ([AutoTdp.HIST_EDGES]). */
    val hist: List<Int> = emptyList(),
    /** policy id → load of its busiest core, %. */
    val cpuLoad: Map<Int, Int> = emptyMap(),
    /** AutoTDP is held back by the system's limit (AyaSettings' mode or heat) on this domain. */
    val systemLimit: AutoTdp.SystemLimit? = null,
    /** The last time that happened, kept for the Performance screen: the game is no longer in front there. */
    val lastLimit: LastLimit? = null,
    /** The game stays under the target with every clock at the profile's caps, see [AutoTdp.shownOutOfReach]. */
    val outOfReach: Boolean = false,
    /** The last time that happened, kept for the Performance screen, where the game is no longer in front. */
    val lastReach: LastReach? = null,
    /** The game in front draws at the screen's rate far above its target, see [AutoTdp.shownAboveTarget]. */
    val aboveTarget: LastAbove? = null,
    /** The last time that happened, kept for the game's profile until a full window passes without it. */
    val lastAbove: LastAbove? = null,
    /** AyaWindow's fan is in Custom, which a fan mode needs; null = not known (not read, or no root). */
    val fanCustom: Boolean? = null,
    /** On the charger with "no limits on the charger": clocks and AutoTDP are left to the system. */
    val chargerFree: Boolean = false,
    /** Only the launcher or Pocket Nuts is in front: the overlay hides. */
    val onHome: Boolean = false,
    /** Time the app in front has been played (screen on), ms. */
    val playedMs: Long = 0,
    /** AutoTDP's power limit for the game in front, W. */
    val powerLimit: Int? = null,
    /** When this was read (epoch ms); 0 = not yet. */
    val at: Long = 0,
)

/** The system's limit held [label] back on [limit]'s domain, at [at] (epoch ms). */
data class LastLimit(val label: String, val limit: AutoTdp.SystemLimit, val at: Long, val key: String? = null)

/** [label] ([key]) stayed under its [target] with every clock at its profile's caps, at [at] (epoch ms). */
data class LastReach(val label: String, val key: String, val target: Int, val at: Long)

/** [label] ([key]) showed [fps] FPS at the screen's [hz] Hz, above its [target], at [at] (epoch ms). */
data class LastAbove(val label: String, val key: String, val fps: Int, val target: Int, val hz: Int, val at: Long)

/** The notice of a game drawing at the screen's rate far above its target ([AutoTdp.aboveTarget]), across cycles. */
class AboveWatch {
    private val window = KeyedWindow<Double?>(AutoTdp.REACH_WINDOW)

    /** The record kept for the game's profile until a full window of that game passes without the case. */
    var last: LastAbove? = null
        private set

    /**
     * One cycle of the game [key] ([fps] when AutoTDP runs, [target] and [refreshHz] its profile's, [screenHz] measured):
     * the record while the case holds now, else null.
     */
    fun cycle(key: String?, fps: Double?, target: Int?, refreshHz: Int?, screenHz: Double?, now: Long, label: (String) -> String): LastAbove? {
        // Per the profile's target and refresh rate too: readings from before either choice would build a new record
        // that matches the choice, keeping the notice up. Not per the measured rate, which may flip during play.
        val recent = window.add(key?.let { "$it|$target|$refreshHz" }, fps?.takeIf { target != null && AutoTdp.aboveTarget(it, target, screenHz) })
        val shown = AutoTdp.shownAboveTarget(recent)
        val above = if (shown != null && key != null && target != null && screenHz != null) {
            LastAbove(label(key), key, shown, target, kotlin.math.round(screenHz).toInt(), now)
        } else null
        last = when {
            above != null -> above
            // A full window of that game without it: the stored line goes.
            last?.let { it.key == key && recent.size >= AutoTdp.REACH_WINDOW && recent.all { v -> v == null } } == true -> null
            else -> last
        }
        return above
    }
}

/**
 * Per-game clock caps. Writes need root (xsu or su): uid shell
 * cannot touch cpufreq or KGSL.
 */
class TdpRepository(
    context: Context,
    private val shell: ShellManager,
    private val probe: HardwareProbe,
    private val telemetry: Telemetry,
    private val watchdog: Watchdog,
    /** The model's AYANEO Gaming mode as measured in devices.json, if it was. */
    measuredGaming: PresetSpec? = null,
    /** Pocket Air Mini, Konkr Pocket Advance: CPU caps through AYANEO Home when there is no root. */
    private val ayaMode: AyaModeClocks? = null,
) {
    private val prefs = context.getSharedPreferences("tdp", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private val packages = context.packageManager
    private val ownPackage = context.packageName
    private val appContext = context.applicationContext

    /** Recorded play sessions (Performance › Session recording). */
    val sessions = SessionRecorder(context)
    private val json = Json { ignoreUnknownKeys = true }

    private val _settings = MutableStateFlow(
        prefs.getString(KEY_SETTINGS, null)
            ?.let { runCatching { json.decodeFromString(TdpSettings.serializer(), it) }.getOrNull() }
            ?: TdpSettings(),
    )
    val settings: StateFlow<TdpSettings> = _settings.asStateFlow()

    private val _runtime = MutableStateFlow(TdpRuntime())
    val runtime: StateFlow<TdpRuntime> = _runtime.asStateFlow()

    /** Clock tables, read once: they never change at runtime. */
    private var hw: HardwareSnapshot? = null
    private var hwBy: Privilege? = null

    /** No root, but CPU caps can go through AYANEO Home's mode file: no AutoTDP, GPU, fan or refresh rate then. */
    val clocksViaAyaneoMode: Boolean
        get() = ayaMode != null && shell.status.value.let { !it.hasRoot && it.hasShell }

    /** Without root the tables are read as shell (some nodes missing), and again once root shows up. */
    suspend fun hardware(): HardwareSnapshot? {
        val p = shell.readPrivilege
        if (hw == null || (p == Privilege.ROOT && hwBy != p)) probe.read(p)?.let { hw = it; hwBy = p }
        return hw
    }

    /** "Display over other apps": one app op with root or Shizuku; otherwise the user allows it in Settings. */
    suspend fun grantOverlay(): Boolean {
        if (!Settings.canDrawOverlays(appContext)) {
            runCatching { shell.exec(Privilege.SHELL, "appops set $ownPackage SYSTEM_ALERT_WINDOW allow") }
        }
        return Settings.canDrawOverlays(appContext)
    }

    fun update(transform: (TdpSettings) -> TdpSettings) {
        val s = _settings.updateAndGet(transform)
        prefs.edit { putString(KEY_SETTINGS, json.encodeToString(TdpSettings.serializer(), s)) }
    }

    /**
     * Survives a killed service, so the clocks can still be handed back; dropped after a reboot
     * (sysfs resets anyway) and when control stops.
     */
    private var state: ControlState
        get() = prefs.getString(KEY_STATE, null)
            ?.takeIf { prefs.getInt(KEY_STATE_BOOT, -1) == bootCount() }
            ?.let { runCatching { json.decodeFromString(ControlState.serializer(), it) }.getOrNull() }
            ?: ControlState()
        set(v) = prefs.edit {
            putString(KEY_STATE, json.encodeToString(ControlState.serializer(), v))
            putInt(KEY_STATE_BOOT, bootCount())
        }

    private fun bootCount(): Int = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0)

    /** One control step: find the game in front, apply its caps, follow or re-assert raises. */
    suspend fun cycle() {
        val epoch = gate.epoch
        // Started at boot or from a tile, nothing has checked the backends yet; check again now and
        // then while control waits for root (Shizuku can be restarted as root later).
        val b = shell.status.value
        if (!b.checked || (!b.hasRoot && _settings.value.enabled && --rootCheckIn <= 0)) {
            runCatching { shell.refresh() }
            rootCheckIn = ROOT_CHECK_EVERY
        }
        val hw = hardware() ?: return
        gate.write(epoch) { settle() } ?: return
        val nodes = ClockPlan.nodes(hw)
        val zones = if (readsTelemetry(_settings.value, HingeWatch.active())) telemetry.zones() else null
        // A ps costs ~70 ms with a game running (ACE): look for a Windows game every few cycles, and
        // right after the app the cycle follows changes.
        val probe = probeIn <= 0 || lastFollowed != pcGameFor
        // Reads only: as shell without root, so the overlay works with Shizuku too.
        val r = shell.exec(shell.readPrivilege, readScript(nodes, zones, probe, fanDriver.takeIf { fanInUse || _settings.value.record }, _settings.value.enabled, latencyLayer?.takeIf { latencyAsk }), timeoutMs = 10_000)
        if (!r.ok) return
        // One app in front per display, focused one first, then any app in picture-in-picture (it still
        // runs). On the Pocket DS the game keeps running on the top screen while the bottom one has focus,
        // so a game with a profile wins over focus. The quick panel covers the game: it keeps the game's
        // profile, not Pocket Nuts'. A dialog or menu over the game for a few seconds keeps it too (see FrontGrace).
        val seen = (ClockPlan.inFront(r.output) + ClockPlan.inPip(r.output)).distinct()
        val inFront = if (holdProfile && lastInFront.isNotEmpty()) lastInFront
        else frontGrace.apply(seen, android.os.SystemClock.elapsedRealtime(), ::launchable, ::ownOrHome)
        lastInFront = inFront
        val onHome = inFront.all(::ownOrHome)
        val read = Telemetry.grepLines(r.output).toMap()
        val current = read.filterKeys { it in nodes }
        val governor = read[governorPath(hw)]

        val settings = _settings.value
        // The app the choice would follow (a game above Hinge or the home on the DS), probed for a Windows game.
        val followed = ClockPlan.followed(inFront, pcGameFor.takeIf { pcGame != null }, ::quiet)
        lastFollowed = followed
        if (probe) {
            pcGame = followed?.let(::uidOf)?.let { PcGames.parse(r.output, it) }
            pcGameFor = followed
            probeIn = PROBE_EVERY
        } else {
            probeIn--
        }
        // A Windows game inside GameNative, DroidDeck or Winlator has a key of its own.
        val game = pcGame?.takeIf { followed != null && followed == pcGameFor }?.let { g ->
            PcGames.key(followed!!, g).also { rememberPcGame(it, g.title) }
        }
        // The key (profile, learning, sessions, /live) and the package in front (frames are read by package).
        val (key, profile) = ClockPlan.active(inFront, game, settings.games.keys, ::quiet)
        val fg = key?.let { PcGames.split(it).first }
        val floor = if (settings.enabled) modeFloor(hw, governor, r.output) else emptyMap()
        val before = ClockPlan.sanitized(state.takeIf { it.system.isNotEmpty() } ?: ClockPlan.initialState(hw, current, resolveGaming()), floor)
        val caps = settings.effectiveCaps(profile, plugged)
        // Shared by AutoTDP and the overlay.
        val frames = zones?.let { z ->
            val stat = AutoTdp.parseProcStat(r.output.lineSequence().filter { it.startsWith("cpu") })
            val load = AutoTdp.coreLoad(lastStat, stat)
            lastStat = stat
            val latency = r.output.substringAfter(LAT_BEGIN, "").substringBefore(LAT_END).takeIf { LAT_BEGIN in r.output }
            fun stamp(tag: String) = Regex("""$tag([\d.]+)""").find(r.output)?.groupValues?.get(1)?.toDoubleOrNull()
            Frames(r.output.substringAfter(TS_BEGIN, "").substringBefore(TS_END), load, Telemetry.parse(r.output, z), latency, stamp(TS_TIME), stamp(TS_CLEARED))
        }
        // AutoTDP switched on: one clear, so the game's layer is among the dump's busiest ones.
        if (caps.autoFps != null && !autoWasOn) tsClear = true
        autoWasOn = caps.autoFps != null
        val sample = frames?.let { f -> fg?.let { gameSample(f, it, caps.autoFps ?: 60) } }
        // Cleared after this cycle's dump: the next read counts every layer from zero at that stamp.
        frames?.clearedAtS?.let { lastRead = AutoTdp.LayersRead(emptyList(), it, complete = true) }
        cyclesSinceClear = if (frames?.clearedAtS != null) 0 else cyclesSinceClear + 1
        // Clocks, fan and refresh rate are written as root; a backup from a rooted model can carry this on.
        val viaMode = clocksViaAyaneoMode
        val control = settings.enabled && (shell.status.value.hasRoot || viaMode)
        if (control && viaMode) {
            val cpu = hw.cpu.flatMap { p -> caps.cpu[p.id]?.let { f -> p.cpus.map { it to f } }.orEmpty() }.toMap()
            gate.write(epoch) { ayaMode!!.apply(cpu, homeInFront = AyaModeClocks.HOME in inFront) } ?: return
        }
        val auto = if (!control || viaMode || frames == null) null else caps.autoFps?.takeIf { fg != null }?.let { autoCaps(hw, caps, before, fg!!, key!!, it, frames, sample) }
        // The overlay alone: no clock is touched.
        val step = if (control && !viaMode) ClockPlan.step(auto?.caps ?: caps, before, current, hw.gpu?.frequencies.orEmpty(), governor, floor.takeIf { modeTracker.cpus != null }.orEmpty()) else null
        if (step != null) {
            // Clock control turned off since this cycle began: its writes would land after the restore.
            val wrote = gate.write(epoch) {
                if (step.writes.isNotEmpty() && !shell.exec(Privilege.ROOT, writeScript(step.writes, step.state.system)).ok) {
                    state = ClockPlan.afterFailedWrite(before, step.state)
                    false
                } else {
                    if (step.state != before) state = step.state
                    applyRefresh(caps.refreshHz)
                    true
                }
            } ?: return
            if (!wrote) {
                gate.write(epoch) { guard() }
                return
            }
            if (step.overridden.isNotEmpty()) Log.i(TAG, "re-asserted caps raised by someone else: ${step.overridden}")
        }
        val fan = if (control && !viaMode) gate.write(epoch) { FanPlan.parse(r.output)?.let { applyFan(caps.fan, it, frames?.live) } } else null
        // A limited game swings around its target (43–60 FPS in The Knight Witch on the ACE), so
        // consecutive misses are rare: count them over the last few cycles.
        val limit = AutoTdp.shownLimit(recentLimits.add(key, auto?.limit))
        // While the grace holds a game that left the front, its out-of-reach is not carried onto the next one.
        val reach = recentReach.add(key?.takeIf { fg in seen }, auto?.outOfReach == true)
        val now = System.currentTimeMillis()
        // Play time: a trip to the launcher keeps it, another game starts over; a gap (screen off) does not count.
        val tick = android.os.SystemClock.elapsedRealtime()
        if (!onHome) {
            if (key != playedKey) playedMs = 0 else playedMs += (tick - lastTick).coerceIn(0, MAX_TICK_MS)
            playedKey = key
        }
        lastTick = tick
        lastLimit = when {
            limit != null && key != null -> LastLimit(PcGames.label(packages, key, _pcGames.value), limit, now, key)
            // Stale once the mode was raised (the advice was followed) or after a while.
            lastLimit?.let { l -> l.limit.path in auto?.atTop.orEmpty() || now - l.at > LAST_LIMIT_MS } == true -> null
            else -> lastLimit
        }
        val outOfReach = limit == null && AutoTdp.shownOutOfReach(reach)
        // Display only: AutoTDP itself keeps waiting (shortcut: the main display's rate; a game on the Pocket DS's
        // bottom screen is measured against the top one, read the game's display if that case shows up).
        val above = aboveWatch.cycle(key?.takeIf { fg in seen }, sample?.fps?.takeIf { auto != null }, caps.autoFps, caps.refreshHz, screenHz(), now) {
            PcGames.label(packages, it, _pcGames.value)
        }
        val lastAbove = aboveWatch.last
        lastReach = when {
            outOfReach && key != null && caps.autoFps != null -> LastReach(PcGames.label(packages, key, _pcGames.value), key, caps.autoFps, now)
            lastReach?.let { now - it.at > LAST_LIMIT_MS } == true -> null
            else -> lastReach
        }
        _runtime.update {
            it.copy(
                running = control,
                foreground = key,
                activeProfile = profile,
                overrides = it.overrides + (step?.overridden?.size ?: 0),
                autoFps = auto?.let { caps.autoFps },
                powerLimit = auto?.let { caps.watts },
                fps = sample?.fps,
                autoAction = auto?.action,
                gpuHeldMhz = step?.state?.ours?.get(ClockPlan.GPU_MAX_FREQ)?.toLongOrNull()?.let { (it / 1_000_000).toInt() },
                late = sample?.late,
                low1 = sample?.low1,
                hist = sample?.hist.orEmpty(),
                live = frames?.live,
                cpuLoad = frames?.let { f -> hw.cpu.associate { p -> p.id to (p.cpus.maxOfOrNull { f.load[it] ?: 0 } ?: 0) } }.orEmpty(),
                systemLimit = limit,
                lastLimit = lastLimit,
                // The mode's limit says more: it names what holds the game back.
                outOfReach = outOfReach,
                lastReach = lastReach,
                aboveTarget = above,
                lastAbove = lastAbove,
                fanCustom = fan?.ayaWindowMode?.let { m -> m == FanPlan.CUSTOM_MODE },
                chargerFree = settings.chargerFree && plugged,
                onHome = onHome,
                playedMs = playedMs,
                at = now,
            )
        }
        // Only cycles where the app in front draws: a launcher or a paused game adds nothing.
        if (settings.record && fg != null && fg != ownPackage && frames != null && (sample?.frames ?: 0) > 0) {
            val trace = auto?.trace ?: view(hw, caps, before, frames).let { v ->
                AutoTdp.traceLine(v.domains, AutoState(), null, caps.autoFps ?: 60, sample, v.util, v.hot, frames.live)
            }
            runCatching { sessions.append(key!!, trace) { sessionHeader(key, hw, before.system, governor, caps.fan.takeIf { control && !viaMode }, fan?.ayaWindowMode) } }
                .onFailure { Log.w(TAG, "session recording failed", it) }
        }
        // A stop since this cycle began already set the watchdog for the restore: leave it.
        gate.write(epoch) { guard() }
    }

    private var settled = false

    /**
     * Before this process's first read or write: the watchdogs the last one left have finished, and what it held is
     * handed back as last saved. Several could be left, and an older one that ended last put back older values
     * (the fan's would be taken for the user's new curve). Right after an update they may be gone before the first look.
     */
    private suspend fun settle() {
        if (settled) return
        // Screen off at the start: no cycle has looked for access or read the clocks yet.
        if (!shell.status.value.checked) runCatching { shell.refresh() }
        runCatching { hardware() }
        val updated = runCatching { packages.getPackageInfo(ownPackage, 0).lastUpdateTime }.getOrDefault(0)
        val left = (watchdog.settle() ?: return) || System.currentTimeMillis() - updated in 0..UPDATED_MS
        settled = true
        if (left) handBack().takeIf { it.isNotEmpty() }?.let { runCatching { shell.exec(Privilege.ROOT, it.joinToString("\n")) } }
    }

    /** The nodes we hold, the fan curve and the refresh rate back. */
    private fun handBack(): List<String> {
        val clocks = state.let { s -> ClockPlan.release(s, lastFloor).takeIf { it.isNotEmpty() }?.let { writeScript(it, s.system) } }
        val fan = fanDriver?.let { d -> FanPlan.release(fanState)?.let { FanPlan.writeScript(d, it) } }
        val refresh = prefs.getString(KEY_REFRESH_ORIGINAL, null)?.let(::refreshBack)
        return listOfNotNull(clocks, fan, refresh)
    }

    /** What [watchdog] runs if the app dies now. */
    private suspend fun guard() {
        val rooted = handBack()
        // AYANEO's mode file sets its own part (AyaModeClocks): it changes inside an apply, not only per cycle.
        watchdog.set("tdp", if (rooted.isEmpty()) Privilege.SHELL else Privilege.ROOT, rooted.joinToString("\n"))
    }

    /** First lines of a recorded session: what it ran on, and the clock tables to replay it with. */
    private fun sessionHeader(
        key: String,
        hw: HardwareSnapshot,
        system: Map<String, String>,
        governor: String?,
        fan: FanMode?,
        ayaneoFanMode: Int?,
    ) = buildString {
        fun clean(s: String) = s.trim().replace(Regex("""\s+"""), "_")
        appendLine("# Pocket Nuts session v1")
        appendLine("# app=${BuildConfig.VERSION_NAME} model=${clean(DeviceInfo.current().model)} device=${clean(DeviceInfo.current().device)} android=${Build.VERSION.SDK_INT} build=${clean(DeviceInfo.current().buildDisplay)}")
        appendLine("# game=$key")
        _pcGames.value[key]?.let { appendLine("# title=$it") }
        appendLine("# governor=${governor?.trim() ?: "?"}")
        // Pocket Nuts' fan mode (none = not controlling it) and the AYANEO app's fanMode (4 = Custom, ? = unread).
        if (fanDriver != null) appendLine("# fan=${fan?.name?.lowercase() ?: "none"} ayaneo_fan_mode=${ayaneoFanMode ?: "?"}")
        appendLine("# ceiling " + system.entries.joinToString(" ") { (path, v) -> "${AutoTdp.domainKey(path)}=${v.trim()}" })
        appendLine(
            "# steps " + hw.cpu.joinToString(" ") { "cpu${it.id}=${it.available.joinToString(",")}" } +
                (hw.gpu?.let { " gpu=${it.frequencies.joinToString(",")}" } ?: ""),
        )
        appendLine("# per cycle: at target fps frames late low1 hot w t skin fan act, then key:level:floor:load%:ourMHz:effectiveMHz:currentMHz per domain")
    }

    /** The clock domains under [caps] and each one's load this cycle, as AutoTDP sees them. */
    private class View(val domains: List<Domain>, val policies: Map<String, CpuPolicy>, val util: Map<String, Int>, val hot: Boolean)

    private fun view(hw: HardwareSnapshot, caps: ClockCaps, before: ControlState, frames: Frames): View {
        val gpuFreqs = hw.gpu?.frequencies.orEmpty()
        val policies = hw.cpu.associateBy { ClockPlan.cpuMaxPath(it.id) }
        val ceiling = ClockPlan.target(caps, before.system, gpuFreqs)
        val domains = AutoTdp.domains(ceiling, policies.mapValues { it.value.available }, gpuFreqs)
        val live = frames.live
        // A domain without a reading is left out, not read as 0 %: AutoTDP must not take it for idle.
        val util = domains.mapNotNull { d ->
            (if (d.isGpu) live.gpuBusy else policies[d.path]?.cpus?.mapNotNull { frames.load[it] }?.maxOrNull())?.let { d.path to it }
        }.toMap()
        return View(domains, policies, util, live.hot)
    }

    /**
     * One cycle's SurfaceFlinger dump, per-core load and live readings; [latency]: the game layer's
     * `--latency` rows when they were asked for; [atS]: the read script's clock next to the dump, seconds;
     * [clearedAtS]: the same clock when the script cleared timestats after the dump, if it did.
     */
    private class Frames(
        val timestats: String,
        val load: Map<Int, Int>,
        val live: TelemetrySample,
        val latency: String?,
        val atS: Double?,
        val clearedAtS: Double?,
    )

    /**
     * Timestats drops most frames of some layers (DroidDeck's Wayland game layer: ~14 % counted)
     * while `--latency` lists every present. [latencyLayer]: the game's layer, from the last window
     * timestats counted in full; [latencyAsk]: read its `--latency` next cycle, as this window was
     * undercounted; [latencySince]: newest present of the last `--latency` read.
     */
    private var latencyPkg: String? = null
    private var latencyLayer: String? = null
    private var latencySince: Long? = null
    private var latencyAsk = false

    /**
     * Timestats is read without `-clear` (each clear lost the frames still queued) and counted as the
     * difference from the previous read ([lastRead], every layer of the game). [tsClear]: clear once
     * before the next dump: at a game change, when AutoTDP starts, when none of the game's layers is in
     * the dump any more, or when none grew for a while ([stillCycles]): the counters only grow and
     * `-maxlayers` keeps the busiest. [clearedForMissing]: the missing case only once. The clear runs
     * after the dump, so no window is lost, and not within 2 cycles of the last one ([cyclesSinceClear]).
     */
    private var lastRead: AutoTdp.LayersRead? = null
    private var tsClear = false
    private var cyclesSinceClear = Int.MAX_VALUE / 2
    private var clearedForMissing = false

    /**
     * Windows in a row where none of the game's layers in the dump grew: dead layers with big totals
     * may fill `-maxlayers` while the live one is left out. Cleared once at 2 ([clearedForStill]), not
     * again until a layer grows, or a paused game would clear every cycle.
     */
    private var stillCycles = 0
    private var clearedForStill = false
    private var autoWasOn = false

    /** The game's frames this window: timestats, or its layer's `--latency` rows when timestats undercounted it. */
    private fun gameSample(f: Frames, pkg: String, targetFps: Int): FrameSample? {
        val latency = f.latency.takeIf { pkg == latencyPkg }
        if (pkg != latencyPkg) {
            latencyPkg = pkg
            latencyLayer = null
            latencySince = null
            lastRead = null
            stillCycles = 0
            clearedForStill = false
            tsClear = true
        }
        val layers = AutoTdp.timestatsCounts(f.timestats, pkg, uidOf(pkg))
        val now = f.atS?.let { AutoTdp.LayersRead(layers, it, complete = AutoTdp.layersListed(f.timestats) < MAX_LAYERS) }
        val win = now?.let { AutoTdp.window(lastRead, it, targetFps, MAX_GAP_S) }
        val ts = win?.sample
        if (layers.isEmpty() && lastRead?.layers?.isNotEmpty() == true && !clearedForMissing) {
            tsClear = true
            clearedForMissing = true
        }
        if (layers.isNotEmpty()) clearedForMissing = false
        if (ts != null) {
            if (ts.frames > 0) { stillCycles = 0; clearedForStill = false } else stillCycles++
            if (stillCycles >= 2 && !clearedForStill) {
                tsClear = true
                clearedForStill = true
            }
        }
        lastRead = now
        // A first window after a new baseline has no count yet: leave the --latency decision as it was.
        if (layers.isNotEmpty() && ts == null) return null
        // Fewer frames counted than the window's own intervals stand for: timestats dropped some.
        val full = win != null && (win.intervalFps == null || ts!!.fps >= COUNTED * win.intervalFps)
        var lat: FrameSample? = null
        if (latency != null) {
            val presents = AutoTdp.latencyPresents(latency)
            // Nothing listed: the layer was recreated under a new #id, learn it again.
            if (presents.isEmpty()) latencyLayer = null
            lat = AutoTdp.parseLatency(latency, latencySince, targetFps)
            latencySince = presents.lastOrNull()
        }
        if (full && win!!.layer.name != latencyLayer) {
            latencyLayer = win.layer.name
            latencySince = null
        }
        latencyAsk = !full && latencyLayer != null
        if (lat != null && (ts == null || ts.fps < COUNTED * lat.fps)) return lat
        return AutoTdp.shown(ts)
    }

    /** AutoTDP state per game, for this run of the service (floors learned while playing). */
    private val autoStates = mutableMapOf<String, AutoState>()

    /** The same, kept on disk: a game picks up where it was after a reboot or a service restart. */
    private var learned: Map<String, Learned> = prefs.getString(KEY_LEARNED, null)
        ?.let { runCatching { json.decodeFromString(learnedSerializer, it) }.getOrNull() }
        ?: emptyMap()

    private fun saveLearned(pkg: String, l: Learned) {
        learned = learned + (pkg to l)
        prefs.edit { putString(KEY_LEARNED, json.encodeToString(learnedSerializer, learned)) }
    }

    /** A removed profile takes what was learned with it. */
    fun forgetLearned(pkg: String) {
        learned = learned.filterKeys { it != pkg && !it.startsWith("$pkg#") }
        prefs.edit { putString(KEY_LEARNED, json.encodeToString(learnedSerializer, learned)) }
    }
    private var lastStat: Map<Int, Pair<Long, Long>> = emptyMap()

    /** The Windows game [pcGameFor] ran at the last look, and cycles until the next look. */
    private var pcGame: PcGames.PcGame? = null
    private var pcGameFor: String? = null
    private var lastFollowed: String? = null
    private var probeIn = 0
    private var rootCheckIn = 0

    /** The system's limit over the last cycles, see [AutoTdp.shownLimit]. */
    private val recentLimits = KeyedWindow<AutoTdp.SystemLimit?>(AutoTdp.LIMIT_WINDOW)
    private var lastLimit: LastLimit? = null
    private var lastReach: LastReach? = null
    private val recentReach = KeyedWindow<Boolean>(AutoTdp.REACH_WINDOW)
    private val aboveWatch = AboveWatch()

    /** The main display's refresh rate now. */
    private fun screenHz(): Double? = runCatching {
        appContext.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate?.toDouble()
    }.getOrNull()

    private val _pcGames = MutableStateFlow(
        prefs.getString(KEY_PC_GAMES, null)
            ?.let { runCatching { json.decodeFromString(titlesSerializer, it) }.getOrNull() }
            ?: emptyMap(),
    )

    /** Windows games seen inside an app: key → title, for profiles and sessions. */
    val pcGames: StateFlow<Map<String, String>> = _pcGames.asStateFlow()

    /**
     * Settings from an imported file. Control stops first, so no clock or fan curve is left held
     * under the old profiles; the service starts again if the new settings need it.
     */
    suspend fun importSettings(s: TdpSettings, titles: Map<String, String>) {
        restore()
        update { s }
        val all = _pcGames.updateAndGet { it + titles }
        prefs.edit { putString(KEY_PC_GAMES, json.encodeToString(titlesSerializer, all)) }
    }

    private fun rememberPcGame(key: String, title: String) {
        if (_pcGames.value[key] == title) return
        val all = _pcGames.updateAndGet { it + (key to title) }
        prefs.edit { putString(KEY_PC_GAMES, json.encodeToString(titlesSerializer, all)) }
    }

    /** Package → uid, to find the layers a game draws into under its own names. */
    private val uids = mutableMapOf<String, Int?>()

    private fun uidOf(pkg: String): Int? = uids.getOrPut(pkg) { runCatching { packages.getPackageUid(pkg, 0) }.getOrNull() }

    /** The caps AutoTDP picks this cycle, the frames it based that on, and the cycle as a trace line. */
    /** [atTop]: domains whose system limit is the hardware's top clock (no mode holding them). */
    private class AutoResult(
        val caps: ClockCaps,
        val sample: FrameSample?,
        val trace: String,
        val limit: AutoTdp.SystemLimit?,
        val atTop: Set<String>,
        val action: AutoAction,
        val outOfReach: Boolean,
    )

    /** Battery draw, smoothed over a few cycles: one reading swings with each frame's load. */
    private var draw: Float? = null

    private fun autoCaps(
        hw: HardwareSnapshot,
        caps: ClockCaps,
        before: ControlState,
        pkg: String,
        key: String,
        targetFps: Int,
        frames: Frames,
        sample: FrameSample?,
    ): AutoResult {
        val v = view(hw, caps, before, frames)
        val style = caps.autoStyle
        val lk = AutoTdp.learnedKey(key, style)
        val was = autoStates[lk] ?: AutoTdp.resume(learned[lk], v.domains, targetFps)
        // Over the power limit, clocks are held like when hot: frames can drop, the draw does not climb.
        val w = frames.live.watts
        draw = if (w == null) null else draw?.let { it * 0.6f + w * 0.4f } ?: w
        val overBudget = caps.watts != null && (draw ?: 0f) > caps.watts
        val next = AutoTdp.next(was, v.domains, targetFps, sample, v.util, v.hot || overBudget, style)
        autoStates[lk] = next
        if (next.levels != was.levels || next.floors != was.floors) {
            saveLearned(lk, AutoTdp.learn(v.domains, next, targetFps))
        }
        if (next.action != AutoAction.HOLDING && next.action != AutoAction.WAITING) {
            Log.i(TAG, "auto $pkg fps=${sample?.fps} late=${sample?.late} ${next.action} levels=${next.levels} util=${v.util}")
        }
        val values = AutoTdp.values(v.domains, next)
        val gpuFreqs = hw.gpu?.frequencies.orEmpty()
        val picked = ClockCaps(
            cpu = values.filterKeys { it in v.policies }.map { (path, f) -> v.policies.getValue(path).id to f.toInt() }.toMap(),
            gpuLevel = values[ClockPlan.GPU_MAX_FREQ]?.toLongOrNull()?.let { gpuFreqs.indexOf(it) }?.takeIf { it >= 0 },
        )
        val trace = AutoTdp.traceLine(v.domains, was, next, targetFps, sample, v.util, v.hot, frames.live, style)
        val live = frames.live
        val systemMhz = v.domains.associate { d ->
            val sys = before.system[d.path]?.trim()?.toLongOrNull()?.let { it / if (d.isGpu) 1_000_000 else 1_000 }?.toInt()
            val eff = if (d.isGpu) live.gpuCapMhz else live.cpuCapMhz[v.policies[d.path]?.id]
            d.path to listOfNotNull(sys, eff).minOrNull()
        }.filterValues { it != null }.mapValues { it.value!! }
        val topMhz = v.policies.mapValues { (_, p) -> (p.available.maxOrNull() ?: p.hwMax) / 1_000 } +
            listOfNotNull(gpuFreqs.firstOrNull()?.let { ClockPlan.GPU_MAX_FREQ to (it / 1_000_000).toInt() })
        val profileMhz = v.policies.mapNotNull { (path, p) -> caps.cpu[p.id]?.let { path to it / 1_000 } }.toMap() +
            listOfNotNull(caps.gpuLevel?.let { gpuFreqs.getOrNull(it) }?.let { ClockPlan.GPU_MAX_FREQ to (it / 1_000_000).toInt() })
        val limit = AutoTdp.systemLimit(v.domains, was.levels, v.util, sample, targetFps, systemMhz, topMhz, profileMhz)
        val atTop = systemMhz.filter { (path, mhz) -> topMhz[path]?.let { mhz >= it * 0.97 } == true }.keys
        val outOfReach = limit == null && AutoTdp.outOfReach(v.domains, was.levels, sample, targetFps, v.util)
        return AutoResult(picked, sample, trace, limit, atTop, next.action, outOfReach)
    }

    /**
     * Hands every node we hold back to the system's value. Waits for a cycle's write in progress, and
     * no cycle that began before writes after it (see [ControlGate]).
     */
    suspend fun restore() = gate.stop {
        settle()
        ayaMode?.apply(emptyMap(), homeInFront = false)
        releaseFan()
        val s = state
        val floor = hardware()?.let { hw -> currentFloor(hw) }.orEmpty()
        val writes = ClockPlan.release(s, floor)
        // MediaTek's hard limit gets -1 only where the value is the system's own; a floor above it is written as is.
        val ok = writes.isEmpty() || shell.exec(Privilege.ROOT, writeScript(writes, s.system)).ok
        if (ok) prefs.edit { remove(KEY_STATE) }
        stopTimestats()
        autoStates.clear()
        applyRefresh(null)
        _runtime.value = TdpRuntime()
        guard()
    }

    private val gate = ControlGate()

    /** The floor for the governor and AYANEO mode read now; empty when they cannot be read. */
    private suspend fun currentFloor(hw: HardwareSnapshot): Map<String, String>? {
        val r = runCatching {
            shell.exec(shell.readPrivilege, "sed 's/^/gov|/' ${governorPath(hw)} 2>/dev/null\n${AyaMode.INDEX_SCRIPT}")
        }.getOrNull()?.takeIf { it.ok } ?: return null
        val governor = r.output.lineSequence().firstOrNull { it.startsWith("gov|") }?.removePrefix("gov|")
        return modeFloor(hw, governor, r.output)
    }

    /**
     * Screen off: the fan goes back to the user's curve, so a warm device winds down on its own, and
     * SurfaceFlinger stops keeping stats. Clock caps stay (nothing runs to hold back). The next
     * [cycle] takes both back.
     */
    suspend fun pause() {
        gate.write(gate.epoch) { settle() }
        releaseFan()
        stopTimestats()
        // The first cycle after waking has no load to compare with; AutoTDP holds on its few frames.
        lastStat = emptyMap()
        guard()
    }

    private suspend fun releaseFan() {
        val driver = fanDriver
        if (driver != null) FanPlan.release(fanState)?.let { w -> if (shell.exec(Privilege.ROOT, FanPlan.writeScript(driver, w)).ok) fanState = FanState() }
        autoFan = FanPlan.AUTO_START
    }

    private suspend fun stopTimestats() {
        if (timestatsOn) runCatching { shell.exec(Privilege.SHELL, "dumpsys SurfaceFlinger --timestats -disable") }
        timestatsOn = false
    }

    /** Refresh rate set by the active profile; -1 = not known yet this run (forces a first check). */
    private var refreshApplied: Int? = -1

    /**
     * Pins the screen to [hz] (`peak_refresh_rate` and `min_refresh_rate`, all displays) or puts the
     * user's own values back. Those are saved on disk with the pinned rate before each write ("peak|min|hz",
     * committed), so a crash or a reboot in between still restores them, and Pocket Hinge reads the pin
     * from there ([refreshHeldHz]). The saved value goes only once the restore succeeded.
     */
    private suspend fun applyRefresh(hz: Int?) {
        if (hz == refreshApplied) return
        val saved = prefs.getString(KEY_REFRESH_ORIGINAL, null)
        val script = if (hz != null) {
            val (peak, min) = if (saved != null) {
                (saved.split('|') + "null").take(2)
            } else {
                val r = shell.exec(Privilege.ROOT, "settings get system peak_refresh_rate; settings get system min_refresh_rate")
                if (!r.ok) return
                (r.output.lines().map { it.trim() }.filter { it.isNotEmpty() } + listOf("null", "null")).take(2)
            }
            val pin = refreshSaved(peak, min, hz)
            if (pin != saved) prefs.edit(commit = true) { putString(KEY_REFRESH_ORIGINAL, pin) }
            "settings put system peak_refresh_rate $hz; settings put system min_refresh_rate $hz"
        } else {
            if (saved == null) {
                refreshApplied = null
                return
            }
            refreshBack(saved)
        }
        if (!shell.exec(Privilege.ROOT, script).ok) return
        if (hz == null) prefs.edit(commit = true) { remove(KEY_REFRESH_ORIGINAL) }
        refreshApplied = hz
    }

    /** The rate Pocket Nuts holds the screen at, from disk: null none, 0 held at an unknown rate (saved before 0.9.12). */
    fun refreshHeldHz(): Int? = heldHz(prefs.getString(KEY_REFRESH_ORIGINAL, null))

    /**
     * A pin left on disk by a process that died (force-stop, crash; the watchdog may already have put the
     * rate back) with no service coming back to own it: the user's rate back, then the pin cleared, so
     * Pocket Hinge is not blocked. Skipped while the service runs or once a cycle of this process set the rate.
     */
    suspend fun releaseStaleRefresh() {
        gate.write(gate.epoch) {
            if (TdpService.alive || refreshApplied != -1) return@write
            settle()
            val saved = prefs.getString(KEY_REFRESH_ORIGINAL, null) ?: return@write
            if (shell.exec(Privilege.ROOT, refreshBack(saved)).ok) prefs.edit(commit = true) { remove(KEY_REFRESH_ORIGINAL) }
        }
    }

    /** The user's refresh rate back, from what [applyRefresh] saved ("peak|min|hz"; older "peak|min"). */
    private fun refreshBack(saved: String): String {
        val (peak, min) = (saved.split('|') + "null").take(2)
        return "${restoreSetting("peak_refresh_rate", peak)}; ${restoreSetting("min_refresh_rate", min)}"
    }

    private fun restoreSetting(name: String, value: String) =
        if (value == "null" || value.isBlank()) "settings delete system $name" else "settings put system $name $value"

    private fun writeScript(writes: Map<String, String>, system: Map<String, String>) =
        ClockPlan.writeScript(writes, system, hw?.cpu?.map { it.id }.orEmpty())

    /** SurfaceFlinger keeps per-layer stats only while asked to; switched off when control stops. */
    private var timestatsOn = false

    /** AyaSettings switches the governor with its modes; the first policy is enough to see it. */
    private fun governorPath(hw: HardwareSnapshot) = "${ClockPlan.CPUFREQ}/policy${hw.cpu.first().id}/scaling_governor"

    /** Token other apps must send with an automation command; null = automation off. */
    var automationToken: String?
        get() = prefs.getString(KEY_AUTOMATION, null)
        private set(v) = prefs.edit { if (v == null) remove(KEY_AUTOMATION) else putString(KEY_AUTOMATION, v) }

    /** Turns automation on with a fresh token, or off. */
    fun setAutomation(on: Boolean) {
        automationToken = if (on) java.security.SecureRandom().let { r -> (1..12).joinToString("") { "%02x".format(r.nextInt(256)) } } else null
    }

    /** The app under the quick panel when the service has not seen one (control and overlay off). */
    suspend fun appBehind(skip: Set<String>): String? = runCatching {
        ClockPlan.appBehind(shell.exec(Privilege.SHELL, "dumpsys activity activities | grep -E 'Hist +#'").output, ownPackage, skip)
    }.getOrNull()

    private var playedKey: String? = null
    private var playedMs = 0L
    private var lastTick = 0L

    /** Pocket Nuts (either of its debug and release builds) or a home screen. */
    private fun ownOrHome(pkg: String) = pkg.removeSuffix(".debug") == ownPackage.removeSuffix(".debug") || pkg in homes

    /** Pocket Nuts, launchers and Pocket Hinge: they give the active profile only when nothing else is in front. */
    private fun quiet(pkg: String) = ClockPlan.quiet(pkg, ownPackage) { it in homes || launcher(it) }

    /**
     * Any app declaring a HOME or SECONDARY_HOME activity, default or not, plus AYANEO's home; asked once
     * per package, so a frontend installed later counts without a restart. Settings counts too (its
     * FallbackHome), on purpose: a game behind Settings stays the one followed.
     */
    private val launchers = mutableMapOf<String, Boolean>()
    private fun launcher(pkg: String) = pkg == AyaModeClocks.HOME || launchers.getOrPut(pkg) {
        listOf(android.content.Intent.CATEGORY_HOME, android.content.Intent.CATEGORY_SECONDARY_HOME).any { c ->
            runCatching { packages.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(c).setPackage(pkg), 0).isNotEmpty() }.getOrDefault(false)
        }
    }

    /** Packages with a launcher activity (QUERY_ALL_PACKAGES makes them visible), asked once each. */
    private val launchables = mutableMapOf<String, Boolean>()
    private fun launchable(pkg: String) = launchables.getOrPut(pkg) { runCatching { packages.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false) }

    /**
     * The launchers in use (the DS has one per screen): no overlay over them. The default ones only:
     * Settings declares a fallback launcher too.
     */
    private val homes: Set<String> by lazy {
        listOf(android.content.Intent.CATEGORY_HOME, android.content.Intent.CATEGORY_SECONDARY_HOME).mapNotNull { c ->
            runCatching { packages.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(c), 0) }
                .getOrNull()?.activityInfo?.packageName
        }.toSet()
    }

    /**
     * The model's AYANEO Gaming mode, one spec for the Performance screen's preset and the boost
     * check in [cycle]: mode 3 of this unit's mode file (its firmware's values), else devices.json;
     * null falls back to [Preset.GAMING]'s fraction. See [resolveGaming].
     */
    val gaming: PresetSpec? get() = gamingSpec.value
    private val gamingSpec = ReadOnce(measuredGaming)

    /** Reads the mode file once a shell can (see [gaming]); a failed read is tried again next time. */
    suspend fun resolveGaming(): PresetSpec? = gamingSpec.get {
        if (!shell.status.value.hasShell) null
        else runCatching { shell.exec(shell.readPrivilege, AyaMode.READ_NEWEST) }.mapCatching { r ->
            check(r.ok) { r.output }
            AyaMode.gamingSpec(r.output)
        }
    }

    /** The current AYANEO mode's CPU limits (see [ClockPlan.floor]). */
    private val modeTracker = ModeTracker()
    /** The last floor, for the watchdog's restore script. */
    private var lastFloor: Map<String, String> = emptyMap()

    /** [output]: this cycle's read, with what [AyaMode.INDEX_SCRIPT] printed. */
    private suspend fun modeFloor(hw: HardwareSnapshot, governor: String?, output: String): Map<String, String> {
        val index = AyaMode.index(output)
        val time = AyaMode.time(output)
        if (modeTracker.stale(index, governor, time)) {
            val r = runCatching { shell.exec(shell.readPrivilege, AyaMode.READ_NEWEST) }.getOrNull()
            modeTracker.read(index, governor, r?.takeIf { it.ok }?.let { AyaMode.currentCpus(it.output) }, time)
        }
        return modeTracker.floor(hw, index, governor).also { lastFloor = it }
    }

    /** Set while the quick panel is in front (see [cycle]). */
    @Volatile var holdProfile = false
    private var lastInFront: List<String> = emptyList()
    private val frontGrace = FrontGrace()

    /** Charger connected, from the service's battery broadcasts. */
    @Volatile var plugged = false

    /** Fan curve Pocket Nuts holds in AyaWindow's file; survives the service like [state]. */
    private var fanState: FanState
        get() = prefs.getString(KEY_FAN, null)?.let { runCatching { json.decodeFromString(FanState.serializer(), it) }.getOrNull() } ?: FanState()
        set(v) = prefs.edit { putString(KEY_FAN, json.encodeToString(FanState.serializer(), v)) }

    /** Auto's current speed, %. */
    private var autoFan = FanPlan.AUTO_START

    private fun profiles() = _settings.value.let { s -> s.games.values + s.default }
    /** The AYANEO app that drives the fan here, or null: no fan modes. */
    val fanDriver: FanDriver? by lazy { FanPlan.driver { pkg -> runCatching { packages.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false) } }

    private val fanInUse get() = profiles().any { it.fan != FanMode.AYANEO } || fanState.written != null

    /** Puts [mode]'s curve in AyaWindow's file, or hands the user's back. */
    private suspend fun applyFan(mode: FanMode, read: FanPlan.Read, live: TelemetrySample?): FanPlan.Read {
        if (mode == FanMode.AUTO) autoFan = FanPlan.autoSpeed(autoFan, live?.let { listOfNotNull(it.cpuTemp, it.gpuTemp).maxOrNull() })
        val driver = fanDriver ?: return read
        val before = fanState
        val (next, write) = FanPlan.step(before, read.curve, FanPlan.curve(mode, autoFan))
        if (write != null && !shell.exec(Privilege.ROOT, FanPlan.writeScript(driver, write)).ok) return read
        if (next != before) fanState = next
        return read
    }


    /**
     * Few processes per cycle: each one costs 25–60 ms while a game runs (Pocket ACE), and a `cat`
     * per node made a cycle take ~8 s instead of ~2.
     */
    private fun readScript(nodes: List<String>, zones: List<ThermalZone>?, probe: Boolean, fan: FanDriver?, mode: Boolean, latency: String?) = buildString {
        // Android 11 has no topResumedActivity line: its ResumedActivity is the one in front.
        appendLine("a=\"\$(dumpsys activity activities)\"; { echo \"\$a\" | grep topResumedActivity || echo \"\$a\" | grep -E '^ *ResumedActivity:'; } | sed 's/^/fg|/'")
        // Picture-in-picture: the pinned task's line and the activity lines after it (Android 11 prints ~20 task fields first).
        // Only with one there: the extra greps over the dump cost ~15 ms a cycle (S2 Pro).
        appendLine("case \"\$a\" in *mode=pinned*) echo \"\$a\" | grep -A60 'mode=pinned' | grep -F -e '* Task{' -e '* Hist' | sed 's/^/pip|/';; esac")
        if (probe) appendLine(PcGames.SCRIPT)
        appendLine("grep -H . ${nodes.joinToString(" ")} ${hw?.let(::governorPath).orEmpty()} 2>/dev/null")
        if (fan != null) appendLine(FanPlan.readScript(fan))
        // Clock control: which AYANEO mode is on, for the release floor.
        if (mode) appendLine(AyaMode.INDEX_SCRIPT)
        if (zones != null) {
            if (!timestatsOn) appendLine("dumpsys SurfaceFlinger --timestats -enable >/dev/null")
            // Counts grow from here; cleared only when the game's layer could drop out of the busiest ones.
            val clear = !timestatsOn || (tsClear && cyclesSinceClear >= 2)
            timestatsOn = true
            if (clear) tsClear = false
            // The window's clock, from this script (an app-side stamp is ~30 ms noisy); mksh has EPOCHREALTIME.
            val now = "${'$'}{EPOCHREALTIME:-${'$'}(date +%s.%N)}"
            appendLine("echo $TS_BEGIN; echo \"$TS_TIME$now\"")
            appendLine("dumpsys SurfaceFlinger --timestats -dump -maxlayers $MAX_LAYERS")
            appendLine("echo $TS_END")
            // After the dump, so this cycle's window still counts; the next one counts from this stamp.
            if (clear) appendLine("echo \"$TS_CLEARED$now\"; dumpsys SurfaceFlinger --timestats -clear >/dev/null")
            // Only in windows timestats undercounted (see gameSample): one more process.
            if (latency != null) appendLine("echo $LAT_BEGIN; dumpsys SurfaceFlinger --latency '${latency.replace("'", "'\\''")}'; echo $LAT_END")
            appendLine("grep '^cpu[0-9]' /proc/stat")
            appendLine(Telemetry.script(zones))
        }
        // As shell some nodes are unreadable (thermal zones on the Air Mini): use what was read.
        appendLine("true")
    }

    companion object {
        /** FPS, temperatures, watts and clocks are read for AutoTDP, the fan's Auto, the overlay, recording and Pocket Hinge. */
        fun readsTelemetry(s: TdpSettings, hingeWatching: Boolean) =
            hingeWatching || s.anyOverlay || s.record || (s.games.values + s.default).any { it.autoFps != null || it.fan == FanMode.AUTO }

        private const val TAG = "PocketNutsTdp"

        /** An update ends the app, and its watchdogs run within seconds. */
        private const val UPDATED_MS = 60_000L
        private const val KEY_SETTINGS = "settings"
        private const val KEY_STATE = "control_state"
        private const val KEY_STATE_BOOT = "control_state_boot"
        private const val KEY_REFRESH_ORIGINAL = "refresh_original"

        /** What [applyRefresh] saves: the user's peak and min rates and the rate pinned. */
        internal fun refreshSaved(peak: String, min: String, hz: Int) = "$peak|$min|$hz"

        /** The pinned rate in a saved value: null nothing saved, 0 a value from before the rate was saved. */
        internal fun heldHz(saved: String?): Int? = saved?.let { it.split('|').getOrNull(2)?.toIntOrNull() ?: 0 }
        private const val KEY_LEARNED = "auto_learned"
        private const val KEY_FAN = "fan_state"
        private const val KEY_AUTOMATION = "automation_token"
        private const val KEY_PC_GAMES = "pc_games"
        private const val PROBE_EVERY = 5
        private const val ROOT_CHECK_EVERY = 30
        private const val LAST_LIMIT_MS = 30 * 60_000L
        /** Longer between two cycles: the device slept. */
        private const val MAX_TICK_MS = 10_000L
        private val titlesSerializer = MapSerializer(String.serializer(), String.serializer())
        private val learnedSerializer = MapSerializer(String.serializer(), Learned.serializer())
        private const val TS_BEGIN = "__ts_begin__"
        private const val TS_END = "__ts_end__"
        private const val TS_TIME = "__ts_time__="
        private const val TS_CLEARED = "__ts_cleared__="
        /** Layers per dump; fewer listed means none was left out. */
        private const val MAX_LAYERS = 8
        /** Longer than this between two reads (sleep, service restart): a new baseline. */
        private const val MAX_GAP_S = 2.5 * TdpService.PERIOD_MS / 1000.0
        private const val LAT_BEGIN = "__lat_begin__"
        private const val LAT_END = "__lat_end__"
        /** Share of a window's frames timestats must count to be trusted over `--latency`. */
        private const val COUNTED = 0.75
    }
}
