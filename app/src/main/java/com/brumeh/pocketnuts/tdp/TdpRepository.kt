package com.brumeh.pocketnuts.tdp

import android.content.Context
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.device.HardwareSnapshot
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
    /** policy id → load of its busiest core, %. */
    val cpuLoad: Map<Int, Int> = emptyMap(),
)

/**
 * Per-game clock caps. Writes need root (xsu or su): uid shell
 * cannot touch cpufreq or KGSL.
 */
class TdpRepository(
    context: Context,
    private val shell: ShellManager,
    private val probe: HardwareProbe,
    private val telemetry: Telemetry,
) {
    private val prefs = context.getSharedPreferences("tdp", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private val packages = context.packageManager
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

    suspend fun hardware(): HardwareSnapshot? = hw ?: probe.read()?.also { hw = it }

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
        val hw = hardware() ?: return
        val nodes = ClockPlan.nodes(hw)
        val zones = if (anyAuto || _settings.value.overlay != OverlayMode.OFF) telemetry.zones() else null
        val r = shell.exec(Privilege.ROOT, readScript(nodes, zones), timeoutMs = 10_000)
        if (!r.ok) return
        // One app in front per display, focused one first. On the Pocket DS the game keeps running on
        // the top screen while the bottom one has focus, so a game with a profile wins over focus.
        val inFront = ClockPlan.inFront(r.output)
        val read = Telemetry.grepLines(r.output).toMap()
        val current = read.filterKeys { it in nodes }
        val governor = read[governorPath(hw)]

        val settings = _settings.value
        val profile = inFront.firstOrNull { it in settings.games }
        val fg = profile ?: inFront.firstOrNull()
        val before = state.takeIf { it.system.isNotEmpty() } ?: ClockPlan.initialState(hw, current)
        val caps = settings.capsFor(profile)
        // Shared by AutoTDP and the overlay.
        val frames = zones?.let { z ->
            val stat = AutoTdp.parseProcStat(r.output.lineSequence().filter { it.startsWith("cpu") })
            val load = AutoTdp.coreLoad(lastStat, stat)
            lastStat = stat
            Frames(r.output.substringAfter(TS_BEGIN, "").substringBefore(TS_END), load, Telemetry.parse(r.output, z))
        }
        val control = settings.enabled
        val auto = if (!control || frames == null) null else caps.autoFps?.takeIf { fg != null }?.let { autoCaps(hw, caps, before, fg!!, it, frames) }
        // The overlay alone: no clock is touched.
        val step = if (control) ClockPlan.step(auto?.first ?: caps, before, current, hw.gpu?.frequencies.orEmpty(), governor) else null
        if (step != null) {
            if (step.writes.isNotEmpty() && !shell.exec(Privilege.ROOT, writeScript(step.writes)).ok) return
            if (step.overridden.isNotEmpty()) Log.i(TAG, "re-asserted caps raised by someone else: ${step.overridden}")
            if (step.state != before) state = step.state
            applyRefresh(caps.refreshHz)
        }
        val sample = auto?.second ?: frames?.let { f -> fg?.let { AutoTdp.parseTimestats(f.timestats, it, caps.autoFps ?: 60, uidOf(it)) } }
        _runtime.update {
            it.copy(
                running = control,
                foreground = fg,
                activeProfile = profile,
                overrides = it.overrides + (step?.overridden?.size ?: 0),
                autoFps = auto?.let { caps.autoFps },
                fps = sample?.fps,
                autoAction = auto?.let { autoStates[fg]?.action },
                gpuHeldMhz = step?.state?.ours?.get(ClockPlan.GPU_MAX_FREQ)?.toLongOrNull()?.let { (it / 1_000_000).toInt() },
                late = sample?.late,
                low1 = sample?.low1,
                live = frames?.live,
                cpuLoad = frames?.let { f -> hw.cpu.associate { p -> p.id to (p.cpus.maxOfOrNull { f.load[it] ?: 0 } ?: 0) } }.orEmpty(),
            )
        }
    }

    /** One cycle's SurfaceFlinger dump, per-core load and live readings. */
    private class Frames(val timestats: String, val load: Map<Int, Int>, val live: TelemetrySample)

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
        learned = learned - pkg
        prefs.edit { putString(KEY_LEARNED, json.encodeToString(learnedSerializer, learned)) }
    }
    private var lastStat: Map<Int, Pair<Long, Long>> = emptyMap()

    /** Package → uid, to find the layers a game draws into under its own names. */
    private val uids = mutableMapOf<String, Int?>()

    private fun uidOf(pkg: String): Int? = uids.getOrPut(pkg) { runCatching { packages.getPackageUid(pkg, 0) }.getOrNull() }

    /** The caps AutoTDP picks this cycle for [pkg], and the frames it based that on. */
    private fun autoCaps(
        hw: HardwareSnapshot,
        caps: ClockCaps,
        before: ControlState,
        pkg: String,
        targetFps: Int,
        frames: Frames,
    ): Pair<ClockCaps, FrameSample?> {
        val gpuFreqs = hw.gpu?.frequencies.orEmpty()
        val policies = hw.cpu.associateBy { ClockPlan.cpuMaxPath(it.id) }
        val ceiling = ClockPlan.target(caps, before.system, gpuFreqs)
        val domains = AutoTdp.domains(ceiling, policies.mapValues { it.value.available }, gpuFreqs)

        val sample = AutoTdp.parseTimestats(frames.timestats, pkg, targetFps, uidOf(pkg))
        val load = frames.load
        val live = frames.live
        val util = domains.associate { d ->
            d.path to if (d.isGpu) live.gpuBusy ?: 0
            else policies[d.path]?.cpus?.maxOfOrNull { load[it] ?: 0 } ?: 0
        }
        val hot = listOfNotNull(live.cpuTemp, live.gpuTemp).any { it >= AutoTdp.HOT_C }

        val before = autoStates[pkg] ?: AutoTdp.resume(learned[pkg], domains, targetFps)
        val next = AutoTdp.next(before, domains, targetFps, sample, util, hot)
        autoStates[pkg] = next
        if (next.levels != before.levels || next.floors != before.floors) {
            saveLearned(pkg, AutoTdp.learn(domains, next, targetFps))
        }
        if (next.action != AutoAction.HOLDING && next.action != AutoAction.WAITING) {
            Log.i(TAG, "auto $pkg fps=${sample?.fps} late=${sample?.late} ${next.action} levels=${next.levels} util=$util")
        }
        // Every cycle, for replaying a play session (`adb logcat -s PocketNutsTdp:D`): the window's
        // frames, each domain's load and the clocks it ran at, what was decided.
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, AutoTdp.traceLine(domains, before, next, targetFps, sample, util, hot, live))
        val values = AutoTdp.values(domains, next)
        val picked = ClockCaps(
            cpu = values.filterKeys { it in policies }.map { (path, v) -> policies.getValue(path).id to v.toInt() }.toMap(),
            gpuLevel = values[ClockPlan.GPU_MAX_FREQ]?.toLongOrNull()?.let { gpuFreqs.indexOf(it) }?.takeIf { it >= 0 },
        )
        return picked to sample
    }

    /** Hands every node we hold back to the system's value. */
    suspend fun restore() {
        val writes = ClockPlan.release(state)
        val ok = writes.isEmpty() || shell.exec(Privilege.ROOT, writeScript(writes)).ok
        if (ok) prefs.edit { remove(KEY_STATE) }
        if (timestatsOn) runCatching { shell.exec(Privilege.SHELL, "dumpsys SurfaceFlinger --timestats -disable") }
        timestatsOn = false
        autoStates.clear()
        applyRefresh(null)
        _runtime.value = TdpRuntime()
    }

    /** Refresh rate set by the active profile; -1 = not known yet this run (forces a first check). */
    private var refreshApplied: Int? = -1

    /**
     * Pins the screen to [hz] (`peak_refresh_rate` and `min_refresh_rate`, all displays) or puts the
     * user's own values back. Those are saved on disk before the first change, so a crash or a reboot
     * in between still restores them.
     */
    private suspend fun applyRefresh(hz: Int?) {
        if (hz == refreshApplied) return
        val saved = prefs.getString(KEY_REFRESH_ORIGINAL, null)
        val script = if (hz != null) {
            if (saved == null) {
                val r = shell.exec(Privilege.ROOT, "settings get system peak_refresh_rate; settings get system min_refresh_rate")
                val (peak, min) = r.output.lines().map { it.trim() }.filter { it.isNotEmpty() } + listOf("null", "null")
                if (!r.ok) return
                prefs.edit { putString(KEY_REFRESH_ORIGINAL, "$peak|$min") }
            }
            "settings put system peak_refresh_rate $hz; settings put system min_refresh_rate $hz"
        } else {
            if (saved == null) {
                refreshApplied = null
                return
            }
            val (peak, min) = saved.split('|')
            "${restoreSetting("peak_refresh_rate", peak)}; ${restoreSetting("min_refresh_rate", min)}"
        }
        if (!shell.exec(Privilege.ROOT, script).ok) return
        if (hz == null) prefs.edit { remove(KEY_REFRESH_ORIGINAL) }
        refreshApplied = hz
    }

    private fun restoreSetting(name: String, value: String) =
        if (value == "null" || value.isBlank()) "settings delete system $name" else "settings put system $name $value"

    private fun writeScript(writes: Map<String, String>) =
        writes.entries.joinToString("\n") { (path, value) -> "echo $value > $path" }

    /** SurfaceFlinger keeps per-layer stats only while asked to; switched off when control stops. */
    private var timestatsOn = false

    /** AyaSettings switches the governor with its modes; the first policy is enough to see it. */
    private fun governorPath(hw: HardwareSnapshot) = "${ClockPlan.CPUFREQ}/policy${hw.cpu.first().id}/scaling_governor"

    private val anyAuto get() = _settings.value.let { s -> (s.games.values + s.default).any { it.autoFps != null } }

    /**
     * Few processes per cycle: each one costs 25–60 ms while a game runs (Pocket ACE), and a `cat`
     * per node made a cycle take ~8 s instead of ~2.
     */
    private fun readScript(nodes: List<String>, zones: List<ThermalZone>?) = buildString {
        appendLine("dumpsys activity activities | grep topResumedActivity | sed 's/^/fg|/'")
        appendLine("grep -H . ${nodes.joinToString(" ")} ${hw?.let(::governorPath).orEmpty()} 2>/dev/null")
        if (zones != null) {
            if (!timestatsOn) appendLine("dumpsys SurfaceFlinger --timestats -enable >/dev/null")
            timestatsOn = true
            // Frames since the last cycle, then cleared for the next window.
            appendLine("echo $TS_BEGIN")
            appendLine("dumpsys SurfaceFlinger --timestats -dump -clear -maxlayers 4")
            appendLine("echo $TS_END")
            appendLine("grep '^cpu[0-9]' /proc/stat")
            appendLine(Telemetry.script(zones))
        }
    }

    companion object {
        private const val TAG = "PocketNutsTdp"
        private const val KEY_SETTINGS = "settings"
        private const val KEY_STATE = "control_state"
        private const val KEY_STATE_BOOT = "control_state_boot"
        private const val KEY_REFRESH_ORIGINAL = "refresh_original"
        private const val KEY_LEARNED = "auto_learned"
        private val learnedSerializer = MapSerializer(String.serializer(), Learned.serializer())
        private const val TS_BEGIN = "__ts_begin__"
        private const val TS_END = "__ts_end__"
    }
}
