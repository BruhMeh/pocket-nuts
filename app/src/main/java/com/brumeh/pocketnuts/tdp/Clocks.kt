package com.brumeh.pocketnuts.tdp

import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.device.PresetSpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** Upper clock limits. A domain that is not listed is left to the system (AyaSettings mode). */
@Serializable
data class ClockCaps(
    /** cpufreq policy id → `scaling_max_freq` in kHz, always one of the policy's real OPPs. */
    val cpu: Map<Int, Int> = emptyMap(),
    /** Index in the GPU frequency table (0 = fastest). */
    val gpuLevel: Int? = null,
    /** AutoTDP target: the caps above become the ceiling it works under. Null = fixed caps. */
    val autoFps: Int? = null,
    /** How hard AutoTDP cuts under [autoFps]. */
    val autoStyle: AutoStyle = AutoStyle.MODERATE,
    /** Screen refresh rate while this profile is active (Hz). Null = the user's own setting. */
    val refreshHz: Int? = null,
    /** Overlay in this game. Null = the global setting (Performance › Overlay). */
    val overlay: OverlayMode? = null,
    /** Fan while this profile is active (through AyaWindow's Custom curve). */
    val fan: FanMode = FanMode.AYANEO,
    /** AutoTDP's power limit on battery, W: over it, clocks are not given back. Null = none. */
    val watts: Int? = null,
) {
    companion object {
        const val MIN_WATTS = 4
        const val MAX_WATTS = 20
    }
}

/** Default caps plus one set per game (package name). */
@Serializable
data class TdpSettings(
    val enabled: Boolean = false,
    val default: ClockCaps = ClockCaps(),
    val games: Map<String, ClockCaps> = emptyMap(),
    val overlay: OverlayMode = OverlayMode.OFF,
    /** The corner of files and settings from before the free position; the default spot until one is set. */
    val overlayCorner: OverlayCorner = OverlayCorner.TOP_START,
    /** Where the overlay sits, set in move mode, one per orientation; null = [overlayCorner]. */
    val overlayLandscape: OverlayPosition? = null,
    val overlayPortrait: OverlayPosition? = null,
    /** The overlay's size for every level, percent ([OverlaySize]). */
    val overlayScale: Int = OverlaySize.DEFAULT,
    val charge: ChargeSettings = ChargeSettings(),
    /** Session recording: every cycle with a game in front goes to a file, for tuning AutoTDP. */
    val record: Boolean = false,
    /** On the charger, clock limits and AutoTDP are off for every profile (fan, overlay, refresh stay). */
    val chargerFree: Boolean = false,
    /** Sub-steps per media volume step (see [FineVolume], Konkr Pocket Advance); below 2 = off. */
    val fineVolume: Int = 0,
    /** Pocket DS: the live screen on the bottom display while a game runs on the top one. */
    val dsLiveScreen: Boolean = false,
) {
    fun capsFor(pkg: String?): ClockCaps = games[pkg] ?: default

    /** Overlay with [profile] in front: the game's own setting, else the global one. */
    fun overlayFor(profile: String?): OverlayMode = games[profile]?.overlay ?: overlay

    fun overlayPosition(landscape: Boolean): OverlayPosition =
        (if (landscape) overlayLandscape else overlayPortrait) ?: OverlayPosition(overlayCorner.anchor)

    fun withOverlayPosition(landscape: Boolean, p: OverlayPosition): TdpSettings =
        if (landscape) copy(overlayLandscape = p) else copy(overlayPortrait = p)

    /** The overlay shows in some game, or in all of them. */
    val anyOverlay: Boolean get() = overlay != OverlayMode.OFF || games.values.any { it.overlay.let { m -> m != null && m != OverlayMode.OFF } }

    /** The service runs for clock control, the overlay, or both. */
    val serviceNeeded: Boolean get() = enabled || anyOverlay || charge.enabled || record || dsLiveScreen

    /** Clock control or the overlay: the 2 s loop has work. */
    val clocksOrOverlay: Boolean get() = enabled || anyOverlay || record || dsLiveScreen

    /** [profile]'s caps as they apply now: with [chargerFree] on the charger, no clock limit and no AutoTDP. */
    fun effectiveCaps(profile: String?, plugged: Boolean): ClockCaps =
        capsFor(profile).let { if (chargerFree && plugged) it.copy(cpu = emptyMap(), gpuLevel = null, autoFps = null) else it }

    /** [caps] stored for [profile], or as the default caps when it has none. */
    fun withCaps(profile: String?, caps: ClockCaps): TdpSettings =
        if (profile != null && profile in games) copy(games = games + (profile to caps)) else copy(default = caps)

    /**
     * Quick Settings tile: the overlay's next level in [profile] (the game in front), Off → Mini →
     * Compact → Full → Off. A game with a profile gets its own level, so the others are left alone;
     * without a profile the global level moves.
     */
    fun nextOverlay(profile: String?): TdpSettings {
        val levels = OverlayMode.entries
        val next = levels[(overlayFor(profile).ordinal + 1) % levels.size]
        val caps = games[profile] ?: return copy(overlay = next)
        return withCaps(profile, caps.copy(overlay = next))
    }

    /** Quick Settings tile: [profile]'s AutoTDP mode, Smooth → Balanced → Aggressive → Smooth. */
    fun nextAutoStyle(profile: String?): TdpSettings {
        val caps = capsFor(profile)
        val styles = AutoStyle.entries
        return withCaps(profile, caps.copy(autoStyle = styles[(caps.autoStyle.ordinal + 1) % styles.size]))
    }
}

@Serializable
enum class OverlayMode { OFF, MINI, COMPACT, FULL }

@Serializable
enum class OverlayCorner(val anchor: OverlayAnchor) {
    TOP_START(OverlayAnchor.TOP_START),
    TOP_END(OverlayAnchor.TOP_END),
    BOTTOM_START(OverlayAnchor.BOTTOM_START),
    BOTTOM_END(OverlayAnchor.BOTTOM_END),
}

/** The corners and edge middles the overlay snaps to; [x] and [y] are 0 (left, top) to 1 (right, bottom). */
@Serializable
enum class OverlayAnchor(val x: Float, val y: Float) {
    TOP_START(0f, 0f), TOP_MIDDLE(0.5f, 0f), TOP_END(1f, 0f),
    MIDDLE_START(0f, 0.5f), MIDDLE_END(1f, 0.5f),
    BOTTOM_START(0f, 1f), BOTTOM_MIDDLE(0.5f, 1f), BOTTOM_END(1f, 1f),
}

/**
 * The overlay's spot: the nearest anchor plus an offset in fractions of the screen, so it survives a
 * resolution or density change; at an anchor the offsets are 0. A level change keeps the anchored
 * edge: at the top right, Full grows left and down.
 */
@Serializable
data class OverlayPosition(val anchor: OverlayAnchor = OverlayAnchor.TOP_START, val dx: Float = 0f, val dy: Float = 0f) {
    /** Offsets from outside (a settings file) kept on the screen. */
    fun clamped() = copy(dx = dx.coerceIn(-1f, 1f), dy = dy.coerceIn(-1f, 1f))
}

/** Pixels ↔ [OverlayPosition], for a [w]×[h] overlay on a [screenW]×[screenH] screen, [margin] from the edges. */
object OverlayPlace {
    fun topLeft(p: OverlayPosition, screenW: Int, screenH: Int, w: Int, h: Int, margin: Int): Pair<Int, Int> {
        val x = margin + p.anchor.x * (screenW - w - 2 * margin) + p.dx * screenW
        val y = margin + p.anchor.y * (screenH - h - 2 * margin) + p.dy * screenH
        return inside(x.roundToInt(), screenW, w, margin) to inside(y.roundToInt(), screenH, h, margin)
    }

    /** [v] kept inside the margins, so a custom spot stays there when the overlay grows; on the screen when it cannot. */
    fun inside(v: Int, screen: Int, size: Int, margin: Int): Int {
        val m = margin.coerceAtMost(((screen - size) / 2).coerceAtLeast(0))
        return v.coerceIn(m, (screen - size - m).coerceAtLeast(m))
    }

    /** The spot for a top-left corner at [x], [y]: the nearest anchor, and exactly on it within [snap] px. */
    fun position(x: Int, y: Int, screenW: Int, screenH: Int, w: Int, h: Int, margin: Int, snap: Int): OverlayPosition {
        val at = OverlayAnchor.entries.associateWith { topLeft(OverlayPosition(it), screenW, screenH, w, h, margin) }
        val (anchor, xy) = at.entries.minBy { (_, p) -> (p.first - x).toLong().let { it * it } + (p.second - y).toLong().let { it * it } }
        val ox = x - xy.first
        val oy = y - xy.second
        if (ox * ox + oy * oy <= snap * snap) return OverlayPosition(anchor)
        return OverlayPosition(anchor, ox.toFloat() / screenW, oy.toFloat() / screenH)
    }
}

/**
 * What the control loop remembers between cycles, kept on disk so a killed service can still
 * hand the clocks back.
 */
@Serializable
data class ControlState(
    /** Node → the system's own value (AyaSettings mode), followed when the system raises it. */
    val system: Map<String, String> = emptyMap(),
    /** Node → the cap Pocket Nuts holds there right now. */
    val ours: Map<String, String> = emptyMap(),
    /** CPU governor last seen: AyaSettings switches it with its modes. */
    val governor: String? = null,
)

/** Result of one control cycle. */
data class Step(
    val writes: Map<String, String>,
    val state: ControlState,
    /** Nodes we capped that something raised (AyaWindow, a mode switch): re-asserted. */
    val overridden: Set<String>,
)

/**
 * MAX sets nothing; BALANCED and ECONOMY are fractions of each domain's top; GAMING copies the
 * model's AYANEO "Gaming" mode when it is known (read from AYANEO's file, else measured in
 * devices.json), else sits between Balanced and Max.
 */
enum class Preset(val fraction: Double?) { MAX(null), GAMING(0.9), BALANCED(0.8), ECONOMY(0.6) }

object ClockPlan {
    const val CPUFREQ = "/sys/devices/system/cpu/cpufreq"

    /**
     * The GPU's devfreq user limit, in Hz. Not KGSL `max_pwrlevel`: on the Pocket ACE (kernel 5.15)
     * writing it changed nothing, while `devfreq/max_freq` moved the effective max at once.
     */
    const val GPU_MAX_FREQ = "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq"

    fun cpuMaxPath(policy: Int) = "$CPUFREQ/policy$policy/scaling_max_freq"

    /**
     * MediaTek's hard CPU limit, `<cluster> <kHz>` (-1 lifts it), clusters in policy order. Root-owned,
     * while a system process makes cpufreq 0664 system:system after boot on the Konkr Pocket Block,
     * which root without capabilities (ytsu) cannot write.
     */
    const val PPM_MAX = "/proc/ppm/policy/hard_userlimit_max_cpu_freq"

    /**
     * `echo` per node. A CPU node that refuses the write falls back to [PPM_MAX]; the system's own
     * value lifts the PPM limit instead of pinning it there.
     */
    fun writeScript(writes: Map<String, String>, system: Map<String, String>, policies: List<Int>): String =
        writes.entries.joinToString("\n") { (path, value) ->
            val echo = "echo $value > $path"
            val cluster = policyOf(path)?.let { policies.sorted().indexOf(it) }?.takeIf { it >= 0 }
                ?: return@joinToString echo
            "$echo || echo $cluster ${if (value == system[path]) "-1" else value} > $PPM_MAX"
        }

    /** Every node Pocket Nuts may write on this device. */
    fun nodes(hw: HardwareSnapshot): List<String> =
        hw.cpu.map { cpuMaxPath(it.id) } + listOfNotNull(GPU_MAX_FREQ.takeIf { hw.gpu != null })

    /**
     * The system's values when control starts. CPU: what the nodes read (AyaSettings writes its
     * own `scaling_max_freq`). GPU: the top step, because `devfreq/max_freq` reads the limit already
     * lowered by AyaSettings' thermal level, and writing that back would keep the GPU capped after
     * the user picks a faster mode.
     *
     * A CPU node that reads the top regular step while boost steps sit above it is taken at its
     * boost top: that reading is a momentary limit (Pocket S2 Pro: the prime read 3052800 instead of
     * 3302400), and keeping it would leave the core below the system after a release. The model's
     * Gaming mode is the exception when it sets exactly that step (Pocket DMG: 2707200 on policy3).
     * shortcut: where AYANEO's mode file cannot be read, a mode other than Gaming that sets exactly that
     * step is released one boost bin higher; with the file, [sanitized] puts the mode's value here.
     */
    fun initialState(hw: HardwareSnapshot, current: Map<String, String>, gaming: PresetSpec? = null): ControlState {
        val boostTop = hw.cpu.mapNotNull { p ->
            val path = cpuMaxPath(p.id)
            val top = p.available.maxOrNull() ?: return@mapNotNull null
            val now = current[path]?.toIntOrNull()
            (path to p.hwMax.toString()).takeIf { now == top && top < p.hwMax && gaming?.cpu?.get(p.id) != now }
        }.toMap()
        val gpu = hw.gpu?.frequencies?.firstOrNull()?.let { mapOf(GPU_MAX_FREQ to it.toString()) }.orEmpty()
        return ControlState(system = current + boostTop + gpu)
    }

    /**
     * Node → value for [caps]; an unset domain gets the system's value. Caps only lower: a CPU cap
     * above the system's own limit is clamped to it.
     */
    fun target(caps: ClockCaps, system: Map<String, String>, gpuFreqs: List<Long>): Map<String, String> =
        system.mapValues { (path, sys) ->
            when (path) {
                GPU_MAX_FREQ -> caps.gpuLevel?.let { gpuFreqs.getOrNull(it) }?.toString() ?: sys
                else -> caps.cpu[policyOf(path)]
                    ?.let { minOf(it.toLong(), sys.toLongOrNull() ?: Long.MAX_VALUE) }?.toString() ?: sys
            }
        }

    /**
     * One control cycle. The system (AyaSettings/AyaWindow modes) is followed, never fought:
     * - A node read *above* the system's value was raised by the system: that is its new value
     *   (and our cap, if any, is put back on top). A node above our cap but still under the
     *   system's value is only re-asserted: something holds it up (Pocket MICRO 2: 1075 MHz on the
     *   prime under a lower AutoTDP cap), and taking that as the system's value made clock control
     *   off and Max write our own cap back.
     * - A *lower* reading is never taken as the system's value: heat lowers `scaling_max_freq` too,
     *   and following it ratcheted the ceiling down for good while AutoTDP held and released nodes
     *   (Pocket ACE: the prime stuck at 1593 of 3360 MHz, the game at 22 FPS "at full clocks").
     * - A slower AyaSettings mode is recognised by its governor (Eco powersave, Balanced walt,
     *   Gaming/Max performance): when it changes, every CPU node takes its new reading, which is
     *   what AyaSettings just wrote (it rewrites all of them, over our caps too).
     * - A node in [mode] (the mode file's values, already in [state]) has its system value from there: no
     *   reading changes it, not even a higher one (3360000 written by an older version stayed for good).
     * - When a cap goes away, the node goes back to the system's value.
     * - The GPU's system value stays the top step: its reading includes AyaSettings' thermal level,
     *   which applies on its own.
     *
     * shortcut: without the mode file, Max → Gaming keeps the governor, so that slower switch is not seen;
     * turning clock control off and on picks up the new values.
     * shortcut: likewise, without the file, a same-governor switch to a mode under the system's value but above our cap is
     * not learned while the cap is held (only re-asserted), so clock control off gives back the previous
     * mode's value; follow such writes if a model shows one.
     */
    fun step(
        caps: ClockCaps,
        state: ControlState,
        current: Map<String, String>,
        gpuFreqs: List<Long>,
        governor: String? = null,
        mode: Map<String, String> = emptyMap(),
    ): Step {
        val held = state.ours
        val overridden = held.filter { (path, cap) -> current[path]?.let { num(it) > num(cap) } == true }.keys
        val modeSwitched = governor != null && state.governor != null && governor != state.governor
        val system = state.system.mapValues { (path, sys) ->
            val now = current[path]
            when {
                now == null || path == GPU_MAX_FREQ || path in mode -> sys
                num(now) > num(sys) -> now
                modeSwitched -> now
                else -> sys
            }
        }
        val writes = mutableMapOf<String, String>()
        val ours = mutableMapOf<String, String>()
        target(caps, system, gpuFreqs).forEach { (path, want) ->
            val now = current[path] ?: return@forEach
            when {
                want != system[path] -> {
                    ours[path] = want
                    if (num(now) > num(want) || (held[path] != want && now != want)) writes[path] = want
                }
                path in held && now != system[path] -> writes[path] = system.getValue(path)
            }
        }
        return Step(writes, ControlState(system, ours, governor ?: state.governor), overridden)
    }

    /**
     * What to write when control stops: every node we hold goes back to the system's value, or to its value
     * in [floor], the mode in force. With a known floor every CPU node gets it too, held or not: a write that applied
     * but reported a failure (a timed-out call through AYANEO's root daemon) is not in [ControlState.ours].
     */
    fun release(state: ControlState, floor: Map<String, String> = emptyMap()): Map<String, String> {
        val held = state.ours.keys.associateWith { floor[it] ?: state.system.getValue(it) }
        return held + floor.filterKeys { it in state.system }
    }

    /**
     * The system's own CPU limits, from a source other than what the nodes read: the
     * current mode in AYANEO's mode file ([modeCpus], cpu → kHz). On a model without a mode file, the
     * hardware top while the governor is AyaSettings' Gaming/Max one (`performance`). Empty otherwise:
     * a model with the file that could not be read (its Gaming mode can sit under the top, Pocket DMG
     * 2707200 on policy3), or a slower mode known only from the nodes.
     */
    fun floor(hw: HardwareSnapshot, modeCpus: Map<Int, Int>?, governor: String?, hasModeFile: Boolean): Map<String, String> = hw.cpu.mapNotNull { p ->
        // A value the cluster cannot have (0, MHz) says nothing: written as root it would pin the cores at their lowest.
        val f = if (modeCpus != null) p.cpus.firstNotNullOfOrNull { modeCpus[it] }?.takeIf { it > 0 && it in p.hwMin..p.hwMax }
        else p.hwMax.takeIf { !hasModeFile && governor?.trim() == "performance" }
        f?.let { cpuMaxPath(p.id) to it.toString() }
    }.toMap()

    /**
     * [state] with the system values of [floor]. A saved value can be one of our own caps (builds before
     * this rule followed a node held above our cap), the boost top over a mode that ends below it (Pocket
     * DMG: Max sets 2956800 of 3360000), or the mode before this one: no reading would ever heal those. A
     * corrected node counts as held at its old value, so the next [step] writes it even with no cap (Max).
     */
    fun sanitized(state: ControlState, floor: Map<String, String>): ControlState {
        val system = state.system.mapValues { (path, v) -> floor[path] ?: v }
        val corrected = system.filter { (path, v) -> num(v) != num(state.system.getValue(path)) }.keys
        if (corrected.isEmpty()) return state
        return state.copy(system = system, ours = corrected.associateWith { state.system.getValue(it) } + state.ours)
    }

    /** After a write that reported a failure: it may still have applied, so its nodes stay held. */
    fun afterFailedWrite(before: ControlState, next: ControlState): ControlState =
        next.copy(ours = before.ours + next.ours)

    /**
     * Caps of a preset. MAX sets nothing. BALANCED/ECONOMY put each domain at the fastest real step
     * not above the fraction of its top. GAMING uses the model's AYANEO spec, or its fraction.
     */
    fun preset(hw: HardwareSnapshot, preset: Preset, gaming: PresetSpec? = null): ClockCaps {
        if (preset == Preset.GAMING && gaming != null) {
            val spec = gaming
            return ClockCaps(
                cpu = spec.cpu.filterKeys { id -> hw.cpu.any { it.id == id } },
                gpuLevel = spec.gpuMhz?.let { mhz ->
                    hw.gpu?.frequencies?.indexOfFirst { it <= mhz * 1_000_000L }?.takeIf { it >= 0 }
                },
            )
        }
        val f = preset.fraction ?: return ClockCaps()
        return ClockCaps(
            cpu = hw.cpu.associate { p ->
                p.id to (p.available.filter { it <= p.hwMax * f }.maxOrNull() ?: p.available.minOrNull() ?: p.hwMax)
            },
            gpuLevel = hw.gpu?.frequencies?.let { freqs ->
                val top = freqs.firstOrNull() ?: return@let null
                freqs.indexOfFirst { it <= top * f }.takeIf { it >= 0 } ?: freqs.lastIndex
            },
        )
    }

    private fun num(v: String) = v.trim().toLongOrNull() ?: 0L

    private fun policyOf(path: String): Int? =
        path.substringAfter("$CPUFREQ/policy", "").substringBefore('/').toIntOrNull()

    /** Package in front of each display, focused display first, from the `fg|` lines. */
    fun inFront(output: String): List<String> =
        output.lineSequence().filter { it.startsWith("fg|") }.mapNotNull(::parseForeground).distinct().toList()

    /**
     * Packages in picture-in-picture, from the `pip|` lines (`* Task{` and `* Hist` lines after a
     * `mode=pinned`): the top activity of each visible pinned task. A PiP app is paused, so it is
     * never the resumed one [inFront] reads, though it still runs.
     */
    fun inPip(output: String): List<String> {
        var pinned = false
        return output.lineSequence().filter { it.startsWith("pip|") }.mapNotNull { line ->
            if ("Task{" in line) {
                pinned = "mode=pinned" in line && "visible=true" in line
                null
            } else if (pinned) {
                pinned = false
                parseForeground(line)
            } else null
        }.distinct().toList()
    }

    /** Pocket Nuts or Pocket Hinge (release or .debug), or a launcher ([launcher]). */
    fun quiet(pkg: String, own: String, launcher: (String) -> Boolean) =
        pkg.removeSuffix(".debug") == own.removeSuffix(".debug") || pkg in HingeApi.PACKAGES || launcher(pkg)

    /** The app [active] would follow before any profile counts, probed for a PC game; [host] already runs one. */
    fun followed(front: List<String>, host: String?, quiet: (String) -> Boolean): String? =
        front.firstOrNull { it == host || !quiet(it) } ?: front.firstOrNull()

    /** What the cycle follows: [key] for frames, /live and sessions; [profile] the key whose caps apply, null = Default. */
    data class Active(val key: String?, val profile: String?)

    /**
     * [front]: apps in front, focused screen first, then those in PiP. [quiet]: Pocket Nuts, launchers and
     * Pocket Hinge, which count only when nothing else is in front. The first app with a profile wins;
     * none: the first app, with Default (a game without a profile never takes another screen's).
     * [pcKey]: the PC game's `pkg/exe` key, tried before its package; that host is never quiet (a
     * frontend that declares HOME can run the game in its own package).
     */
    fun active(front: List<String>, pcKey: String?, profiles: Set<String>, quiet: (String) -> Boolean): Active {
        val host = pcKey?.let { PcGames.split(it).first }
        val apps = front.filter { it == host || !quiet(it) }.ifEmpty { front }
        val keys = apps.flatMap { if (pcKey != null && it == host) listOf(pcKey, it) else listOf(it) }
        val profile = keys.firstOrNull { it in profiles }
        return Active(profile ?: keys.firstOrNull(), profile)
    }

    /**
     * The app under the quick panel: the first activity in the window stack (`* Hist  #0:` lines,
     * top first; one space on Android 11) that is not Pocket Nuts. None when that is one of [skip]
     * (the launcher): apps further down are in the background.
     */
    fun appBehind(output: String, own: String, skip: Set<String>): String? =
        output.lineSequence().filter { it.trimStart().startsWith("* Hist") }.mapNotNull(::parseForeground)
            .firstOrNull { it != own }?.takeIf { it !in skip }

    /** `topResumedActivity=ActivityRecord{6959961 u0 com.ayaneo.home/.ui.main.MainActivity} t227}`. */
    fun parseForeground(line: String): String? =
        Regex("""\{\S+ u\d+ ([\w.]+)/""").find(line)?.groupValues?.get(1)
}

/**
 * The current AYANEO mode's CPU limits for [ClockPlan.floor], read from its mode file again whenever
 * the mode's index, the file's time (its table edited) or the governor changes. Old values are dropped first, so a failed read leaves no
 * floor rather than the previous mode's (Max values over a slower mode).
 */
class ModeTracker {
    var cpus: Map<Int, Int>? = null
        private set
    private var key: String? = null

    /** Whether the file must be read for [index] and [time] (see [AyaMode.INDEX_SCRIPT]) and [governor]. */
    fun stale(index: String?, governor: String?, time: String? = null): Boolean {
        val known = !index.isNullOrEmpty() && index != AyaMode.NO_MODE_FILE && index != "unknown"
        if (known && key == key(index, governor, time)) return false
        cpus = null
        key = null
        return known
    }

    /** The values read for [index], [governor] and [time]; null (a failed read) keeps no floor. */
    fun read(index: String?, governor: String?, values: Map<Int, Int>?, time: String? = null) {
        if (values == null) return
        cpus = values
        key = key(index, governor, time)
    }

    fun floor(hw: HardwareSnapshot, index: String?, governor: String?): Map<String, String> =
        ClockPlan.floor(hw, cpus, governor, hasModeFile = index != AyaMode.NO_MODE_FILE)

    private fun key(index: String?, governor: String?, time: String?) = "$index|${governor?.trim()}|$time"
}

/**
 * Orders clock writes against a stop: [stop] waits for a write in progress, and a cycle that started
 * before it ([epoch] taken at its start) writes nothing after it. Without this a loop cycle could
 * write its cap after clock control was turned off, leaving the device capped.
 */
class ControlGate {
    @PublishedApi internal val lock = Mutex()
    @PublishedApi @Volatile internal var current = 0

    val epoch: Int get() = current

    /** Runs [block] unless a stop came after [epoch]; null when it did. */
    suspend inline fun <T> write(epoch: Int, block: () -> T): T? =
        lock.withLock { if (epoch != current) null else block() }

    suspend inline fun <T> stop(block: () -> T): T = lock.withLock {
        current++
        block()
    }
}

/**
 * The apps in front, held for [GRACE_MS] after an app leaves: a share sheet, a permission dialog or
 * a quick menu over a game for a few seconds keeps the game's profile, AutoTDP state and session.
 * A launcher or Pocket Nuts ([settled]) is never held, in either direction: a game started from it
 * takes over at once, and going home releases the game at once.
 */
class FrontGrace {
    private var kept: List<String> = emptyList()
    private var awaySince: Long? = null

    /**
     * [settled]: home screens and Pocket Nuts, never held. [launchable]: an app with a launcher
     * activity, which takes over at once when it comes to the front (a switch from recents); dialogs,
     * the share sheet and AYANEO's side panel have none and keep the hold.
     */
    fun apply(seen: List<String>, now: Long, launchable: (String) -> Boolean = { false }, settled: (String) -> Boolean): List<String> {
        // An app left the front; a reorder (the DS moves focus between its screens) is not leaving.
        val home = seen.isNotEmpty() && seen.all(settled)
        val switched = seen.any { it !in kept && launchable(it) }
        if (!home && !switched && !kept.filterNot(settled).all { it in seen }) {
            val since = awaySince ?: now.also { awaySince = it }
            if (now - since < GRACE_MS) return kept
        }
        kept = seen
        awaySince = null
        return seen
    }

    companion object {
        const val GRACE_MS = 5_000L
    }
}
