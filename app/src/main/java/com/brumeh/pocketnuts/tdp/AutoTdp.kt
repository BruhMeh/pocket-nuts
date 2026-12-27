package com.brumeh.pocketnuts.tdp

import kotlinx.serialization.Serializable

/** AutoTDP: holds a target FPS with the lowest clocks it can (cut slowly, give back fast). */

/** What one control cycle (~2 s) saw of the game in front. */
data class FrameSample(
    val fps: Double,
    val frames: Int,
    /** Frames shown more than 1.5 frame budgets after the previous one. */
    val late: Int,
    /** 1% low FPS: the slowest 1% of frames in the window, as a frame rate. */
    val low1: Double? = null,
    /** Frames per frame-time bucket of [AutoTdp.HIST_EDGES], for the overlay. */
    val hist: List<Int> = emptyList(),
)

/** One clock domain: a cpufreq policy or the GPU, by its node path. */
data class Domain(
    val path: String,
    /** Allowed values, fastest first; index 0 is the ceiling (the profile's caps). */
    val steps: List<String>,
    val isGpu: Boolean = false,
)

/**
 * How hard AutoTDP cuts. [okFps]/[badFps]: share of the target a window must reach to count as
 * smooth / below which it counts as a drop; [okLate]/[badLate]: late frames allowed, as (count,
 * share of frames), the larger wins; [busyPct]: a domain this loaded is never cut; [reprobeCycles]:
 * calm cycles before floors may go deeper; [cutAfter]: smooth cycles before the first cut.
 */
@Serializable
enum class AutoStyle(
    val okFps: Double,
    val badFps: Double,
    val okLate: Pair<Double, Double>,
    val badLate: Pair<Double, Double>,
    val busyPct: Int,
    val reprobeCycles: Int,
    val cutAfter: Int,
) {
    CONSERVATIVE(0.98, 0.97, 1.0 to 0.003, 3.0 to 0.008, 65, 16, 3),
    MODERATE(0.97, 0.96, 2.0 to 0.005, 4.0 to 0.012, 75, 8, 2),
    AGGRESSIVE(0.95, 0.92, 4.0 to 0.010, 8.0 to 0.025, 85, 4, 1),
}

enum class AutoAction { WAITING, HOLDING, CUT, REVERTED, RAISED }

/**
 * The controller's memory for the game in front. Levels are indexes into each [Domain.steps]:
 * 0 = no cut below the ceiling.
 */
data class AutoState(
    val levels: Map<String, Int> = emptyMap(),
    /** Deepest level that still held the target, per domain: never cut below it again. */
    val floors: Map<String, Int> = emptyMap(),
    val goodCycles: Int = 0,
    /** Domain cut recently, so a drop in the next cycles can be blamed on it. */
    val lastCut: String? = null,
    /** Cycles since [lastCut] was made. */
    val cutAge: Int = 0,
    /** Steps [lastCut] went down, all undone if it is blamed. */
    val lastCutSteps: Int = 1,
    /** Rendering cycles in a row without a drop, for re-probing the floors. */
    val calmCycles: Int = 0,
    val action: AutoAction = AutoAction.WAITING,
)

/**
 * What AutoTDP learned for one game, kept across reboots so it does not start from the ceiling
 * every time. Frequencies rather than step indexes, so it still applies if the profile's ceiling
 * changes; tied to the target it was learned for.
 */
@Serializable
data class Learned(
    val targetFps: Int,
    val levels: Map<String, Long>,
    val floors: Map<String, Long>,
)

object AutoTdp {
    /** Below this many frames per cycle the game is in a menu, loading or paused: hold. */
    const val MIN_FRAMES = 20

    /**
     * Every FPS bar below is the target times its share times this. The styles were tuned on
     * SurfaceFlinger's averageFPS, which reads about 4 % high (intervals cut to whole ms: a steady 60
     * read 62.5). FPS is now counted exactly ([windowSample]), so the bars move down by the same 4 % and
     * AutoTDP decides as it did; the overlay and Pocket Hinge show the true rate. One factor for every
     * target: replays at 30, 45, 60 and 90 differ from a per-target one by less than their own noise.
     */
    const val FPS_SCALE = 0.96

    /** [share] of [targetFps], as a bar to compare a measured FPS with (see [FPS_SCALE]). */
    private fun bar(targetFps: Int, share: Double) = targetFps * share * FPS_SCALE
    private const val RAISE_STEPS = 2

    /**
     * A cut domain this close to the busiest domain's load may be what holds the frames back, and
     * gets clocks back on a drop; less loaded ones do not. In The Knight Witch (ACE, DroidDeck)
     * the prime core, uncut at 97%, was the limit: giving steps back to the next busiest cut
     * domain, the GPU at 74% of 124 MHz, sent it to 680 MHz and floored it there for nothing.
     */
    private const val NEAR_PCT = 10

    /**
     * Below this load a domain is cut two steps at a time. The prime core sat at 7–14% in The
     * Knight Witch (DroidDeck, ACE) from 3360 down to 864 MHz with no FPS lost: one step per cycle
     * took most of a minute to get there.
     */
    private const val IDLE_PCT = 25

    /** At or above this load a floor is not re-probed: the domain has no headroom to give. */
    private const val PROBE_PCT = 65

    /** A hitch can show up a cycle after the cut that caused it (DMG, DuckStation). */
    private const val BLAME_CYCLES = 2

    /**
     * Calm cycles (~2.2 s each) before every floor may go one step deeper. A floor comes from one
     * heavy moment, and DQ8 on the ACE then stayed at those clocks for the rest of the session.
     */

    /**
     * Hot enough to never raise clocks, only hold or cut, when the kernel trips could not be read:
     * the model's throttling point ([ThermalZone.hotC]) is used instead, 95 °C on the SM8550,
     * SG8275 and SM8475 models measured, where the kernel starts throttling anyway. At 85 °C the ACE was
     * "hot" for 86% of a Knight Witch session (86–95 °C is its normal), and a prime-bound scene
     * stayed at 50–55 FPS for minutes with nothing given back.
     */
    const val HOT_C = 95f

    /** android.os.Process.FIRST_APPLICATION_UID, kept here so the parser stays plain Kotlin. */
    private const val FIRST_APP_UID = 10_000

    /**
     * One decision. [util] is each domain's load in % (busiest core of a CPU cluster, GPU busy).
     */
    fun next(
        state: AutoState,
        domains: List<Domain>,
        targetFps: Int,
        sample: FrameSample?,
        util: Map<String, Int>,
        hot: Boolean,
        style: AutoStyle = AutoStyle.MODERATE,
    ): AutoState {
        val levels = domains.associate { d -> d.path to (state.levels[d.path] ?: 0).coerceIn(0, d.steps.lastIndex) }
        // Too few frames: menu, loading or paused. Far more than the target: an emulator's own menu
        // over a paused game (ARMSX2 draws it at 60 while the game runs at 30). Neither is the load
        // the target was set for, so hold instead of cutting the game's clocks away.
        if (sample == null || sample.frames < MIN_FRAMES || sample.fps > targetFps * 1.3) {
            return state.copy(levels = levels, goodCycles = 0, lastCut = null, action = AutoAction.WAITING)
        }
        // Below the target with headroom everywhere: a cutscene, a video or a game capped under the
        // target, not the clocks. Giving clocks back or flooring them would cost power for nothing.
        // Not right after a cut, which may be what broke it.
        if (sample.fps < bar(targetFps, style.badFps) && state.lastCut == null && allIdle(domains, util)) {
            return state.copy(levels = levels, goodCycles = 0, action = AutoAction.HOLDING)
        }
        if (sample.fps < bar(targetFps, 0.9) && !hot && levels.values.any { it > 0 }) {
            // Well below the target (game resumed from a menu, a much heavier scene): half of the
            // cuts back at once, instead of two steps a cycle for half a minute of stutter.
            // The halved levels also become floors: the game just showed it needs that much (DQ8 in
            // ARMSX2 on the ACE fell to 20 FPS again each time the cuts went back to the bottom).
            // Only for the domains that may be the limit: halving them all kept the prime core at
            // half its cut for good after one scene change, at 7% load (The Knight Witch in
            // GameNative on the ACE, where the GPU was the one at 78%).
            val working = limiting(domains, levels, util).map { it.path }.toSet()
            if (working.isEmpty()) return state.copy(levels = levels, goodCycles = 0, lastCut = null, action = AutoAction.HOLDING)
            val halved = levels.mapValues { (path, lvl) -> if (path in working) lvl / 2 else lvl }
            return state.copy(
                levels = halved,
                floors = state.floors + halved.filter { (path, lvl) ->
                    path in working && lvl < (state.floors[path] ?: Int.MAX_VALUE)
                },
                goodCycles = 0,
                lastCut = null,
                calmCycles = 0,
                action = AutoAction.RAISED,
            )
        }
        // A couple of late frames per window show up even at full clocks; more is a visible hitch
        // (Crash Bandicoot in DuckStation, DMG: 1–2 at Gaming clocks, 4–7 at the bottom).
        val good = sample.fps >= bar(targetFps, style.okFps) &&
            sample.late <= maxOf(style.okLate.first, sample.frames * style.okLate.second)
        val bad = sample.fps < bar(targetFps, style.badFps) ||
            sample.late > maxOf(style.badLate.first, sample.frames * style.badLate.second)

        if (bad) return badCycle(state.copy(calmCycles = 0), domains, levels, util, hot)

        // Floors come from one heavy moment; after a calm stretch a floor allows one step more, two
        // on an idle domain. Not on a domain near its limit: re-probing the ACE's mid cores at 72–76%
        // load brought a hitch back every ~25 s (The Knight Witch, DroidDeck).
        val calm = state.calmCycles + 1
        val probe = calm >= style.reprobeCycles && state.floors.isNotEmpty()
        val floors = if (!probe) state.floors else state.floors.mapValues { (path, floor) ->
            val load = util[path] ?: 0
            floor + when {
                load < IDLE_PCT -> 2
                load < PROBE_PCT -> 1
                else -> 0
            }
        }
        val probed = state.copy(floors = floors, calmCycles = if (probe) 0 else calm)
        return calmCycle(probed, domains, levels, util, good, style)
    }

    private fun badCycle(
        state: AutoState,
        domains: List<Domain>,
        levels: Map<String, Int>,
        util: Map<String, Int>,
        hot: Boolean,
    ): AutoState {
        val blamed = state.lastCut
        if (blamed != null && blamed in levels) {
            // The cut we just made broke it: undo it and never go that deep again.
            val back = (levels.getValue(blamed) - state.lastCutSteps).coerceAtLeast(0)
            return state.copy(
                levels = levels + (blamed to back),
                floors = state.floors + (blamed to back),
                goodCycles = 0,
                lastCut = null,
                action = AutoAction.REVERTED,
            )
        }
        if (hot) return state.copy(levels = levels, goodCycles = 0, lastCut = null, action = AutoAction.HOLDING)
        // Heavier scene: give the busiest cut domain its clocks back, fast.
        val busiest = limiting(domains, levels, util).maxByOrNull { util[it.path] ?: 0 }
            ?: return state.copy(levels = levels, goodCycles = 0, lastCut = null, action = AutoAction.HOLDING)
        val up = (levels.getValue(busiest.path) - RAISE_STEPS).coerceAtLeast(0)
        // And remember it: cutting it right back is what made the controller oscillate.
        return state.copy(
            levels = levels + (busiest.path to up),
            floors = state.floors + (busiest.path to up),
            goodCycles = 0,
            lastCut = null,
            action = AutoAction.RAISED,
        )
    }

    /** Cut domains loaded about as much as the busiest domain, cut or not. */
    private fun limiting(domains: List<Domain>, levels: Map<String, Int>, util: Map<String, Int>): List<Domain> {
        val top = domains.maxOfOrNull { util[it.path] ?: 0 } ?: return emptyList()
        return domains.filter { levels.getValue(it.path) > 0 && (util[it.path] ?: 0) >= top - NEAR_PCT }
    }

    private fun calmCycle(
        state: AutoState,
        domains: List<Domain>,
        levels: Map<String, Int>,
        util: Map<String, Int>,
        good: Boolean,
        style: AutoStyle,
    ): AutoState {
        val streak = if (good) state.goodCycles + 1 else 0
        // While cuts keep working, go down one step per cycle; after anything else, wait for two.
        val needed = if (state.action == AutoAction.CUT) 1 else style.cutAfter
        val aged = state.cutAge + 1
        val stillBlamed = state.lastCut?.takeIf { aged < BLAME_CYCLES }
        if (streak < needed) {
            return state.copy(levels = levels, goodCycles = streak, lastCut = stillBlamed, cutAge = aged, action = AutoAction.HOLDING)
        }
        // Headroom: cut the least loaded domain that can still go down. Ties go to the last CPU
        // cluster (the prime core costs the most power), the GPU last.
        val candidate = domains
            .filter { d ->
                val lvl = levels.getValue(d.path)
                // A domain this busy has no headroom left: cutting it only trades FPS for hitches.
                lvl < d.steps.lastIndex && lvl < (state.floors[d.path] ?: Int.MAX_VALUE) &&
                    (util[d.path] ?: 0) < style.busyPct
            }
            .sortedWith(compareBy<Domain>({ util[it.path] ?: 0 }, { it.isGpu }).thenByDescending { domains.indexOf(it) })
            .firstOrNull()
            ?: return state.copy(levels = levels, goodCycles = streak, lastCut = stillBlamed, cutAge = aged, action = AutoAction.HOLDING)
        val from = levels.getValue(candidate.path)
        val steps = if ((util[candidate.path] ?: 0) < IDLE_PCT) 2 else 1
        val to = minOf(from + steps, candidate.steps.lastIndex, state.floors[candidate.path] ?: Int.MAX_VALUE)
        return state.copy(
            levels = levels + (candidate.path to to),
            goodCycles = 0,
            lastCut = candidate.path,
            cutAge = 0,
            lastCutSteps = to - from,
            action = AutoAction.CUT,
        )
    }

    /**
     * Domains under [ceiling] (node → value from [ClockPlan.target]): every real step at or below
     * it, fastest first.
     */
    fun domains(
        ceiling: Map<String, String>,
        cpuSteps: Map<String, List<Int>>,
        gpuFreqs: List<Long>,
    ): List<Domain> = ceiling.mapNotNull { (path, top) ->
        val max = top.toLongOrNull() ?: return@mapNotNull null
        if (path == ClockPlan.GPU_MAX_FREQ) {
            Domain(path, gpuFreqs.filter { it <= max }.map { it.toString() }.ifEmpty { listOf(top) }, isGpu = true)
        } else {
            val steps = cpuSteps[path].orEmpty().map { it.toLong() }.filter { it <= max }.sortedDescending()
            Domain(path, (listOf(max) + steps.filter { it < max }).map { it.toString() })
        }
    }

    /**
     * One cycle of a recorded session, replayed by AutoTdpReplayTest: the window's frames, then per
     * domain `key:level:floor:load%:ourMHz:effectiveMHz:currentMHz` for the clocks the window ran at
     * ([before]), and what [next] decided (`OFF` without AutoTDP).
     */
    fun traceLine(
        domains: List<Domain>,
        before: AutoState,
        next: AutoState?,
        targetFps: Int,
        sample: FrameSample?,
        util: Map<String, Int>,
        hot: Boolean,
        live: TelemetrySample,
        style: AutoStyle? = null,
    ): String = buildString {
        append("trace target=$targetFps")
        append(" fps=${sample?.fps ?: -1} frames=${sample?.frames ?: 0} late=${sample?.late ?: 0} low1=${sample?.low1 ?: -1}")
        append(" hot=${if (hot) 1 else 0} w=${live.watts ?: -1} t=${listOfNotNull(live.cpuTemp, live.gpuTemp).maxOrNull() ?: -1}")
        append(" skin=${live.skinTemp ?: -1} fan=${live.fanRpm ?: -1} act=${next?.action ?: "OFF"}")
        if (style != null) append(" style=$style")
        domains.forEach { d ->
            val lvl = (before.levels[d.path] ?: 0).coerceIn(0, d.steps.lastIndex)
            val ours = d.steps[lvl].toLong() / if (d.isGpu) 1_000_000 else 1_000
            val policy = Regex("""policy(\d+)""").find(d.path)?.groupValues?.get(1)?.toInt()
            val eff = if (d.isGpu) live.gpuCapMhz else live.cpuCapMhz[policy]
            val cur = if (d.isGpu) live.gpuMhz else live.cpuMhz[policy]
            append(" ${domainKey(d.path)}:$lvl:${before.floors[d.path] ?: -1}:${util[d.path] ?: 0}:$ours:${eff ?: -1}:${cur ?: -1}")
        }
    }

    /** A domain held below what the hardware can do by the system: [mhz] of [maxMhz]. */
    data class SystemLimit(val path: String, val mhz: Int, val maxMhz: Int)

    /**
     * The domain holding the frames back at a limit the system set (AyaSettings' mode, or heat),
     * when AutoTDP has nothing left to give: frames under the target, the busiest domain loaded and
     * not cut by AutoTDP, and its limit under the hardware's top clock. After a reboot the ACE came
     * back in AyaSettings' Gaming mode (prime core at 1593 of 2956 MHz) and a prime-bound game
     * stayed under its target with no reason shown.
     *
     * [systemMhz]: per domain, the lower of the system's limit and the effective one (heat).
     * [topMhz]: the hardware's top clock outside boost. A limit the profile itself sets is the
     * user's choice, not reported: [profileMhz] holds the profile's own caps, since the effective
     * limit read back includes our own write (an Economy GPU cap of 550 MHz read as the mode's).
     */
    fun systemLimit(
        domains: List<Domain>,
        levels: Map<String, Int>,
        util: Map<String, Int>,
        sample: FrameSample?,
        targetFps: Int,
        systemMhz: Map<String, Int>,
        topMhz: Map<String, Int>,
        profileMhz: Map<String, Int> = emptyMap(),
    ): SystemLimit? {
        if (sample == null || sample.frames < MIN_FRAMES || sample.fps >= bar(targetFps, 0.96)) return null
        val busiest = domains.maxByOrNull { util[it.path] ?: 0 } ?: return null
        if ((util[busiest.path] ?: 0) < LIMIT_PCT || (levels[busiest.path] ?: 0) > 0) return null
        val system = systemMhz[busiest.path] ?: return null
        val top = topMhz[busiest.path] ?: return null
        val ceiling = busiest.steps.first().toLong() / if (busiest.isGpu) 1_000_000 else 1_000
        if (ceiling < system * 0.98) return null
        profileMhz[busiest.path]?.let { if (system >= it * 0.97) return null }
        return SystemLimit(busiest.path, system, top).takeIf { system < top * 0.97 }
    }

    /** Load at which the busiest domain counts as the one holding the frames back. */
    private const val LIMIT_PCT = 85

    /** Cycles [shownLimit] looks back over. */
    const val LIMIT_WINDOW = 5

    /**
     * The limit to show, from [systemLimit] over the last [LIMIT_WINDOW] cycles (oldest first): the
     * latest one, once at least 2 of them had one. A limited game swings around its target (43–60
     * FPS in The Knight Witch on the ACE), so two misses in a row were rare and the warning never
     * showed.
     */
    fun shownLimit(recent: List<SystemLimit?>): SystemLimit? =
        recent.takeLast(LIMIT_WINDOW).filterNotNull().takeIf { it.size >= 2 }?.last()

    /**
     * Frames under the target with nothing cut: every clock is back at the profile's caps and the
     * game still wants more (too heavy for the device, or capped under the target).
     */
    fun outOfReach(domains: List<Domain>, levels: Map<String, Int>, sample: FrameSample?, targetFps: Int, util: Map<String, Int>): Boolean =
        sample != null && sample.frames >= MIN_FRAMES && sample.fps < bar(targetFps, 0.96) &&
            domains.isNotEmpty() && domains.all { (levels[it.path] ?: 0) == 0 } &&
            // Every domain idle is a capped game or a cutscene (see [next]): more clocks would not help.
            !allIdle(domains, util)

    /** Every domain read and with headroom; a domain without a load reading is not known to be idle. */
    private fun allIdle(domains: List<Domain>, util: Map<String, Int>) =
        domains.all { d -> util[d.path]?.let { it < PROBE_PCT } == true }

    /** Cycles [shownOutOfReach] looks back over, ~30 s: a heavy scene passes, a target out of reach does not. */
    const val REACH_WINDOW = 15

    /** Shown once [outOfReach] held in two thirds of the last [REACH_WINDOW] cycles. */
    fun shownOutOfReach(recent: List<Boolean>): Boolean =
        recent.takeLast(REACH_WINDOW).count { it } >= REACH_WINDOW * 2 / 3

    /**
     * The app draws at the screen's rate (within 5 %) and far above its target: [next] waits there for good, as it
     * would under an emulator's menu, and saves nothing (PokeDaisy at 120 on the Pocket DS, target 60). A menu at
     * 60 over a game on a faster screen does not match the screen's rate.
     */
    fun aboveTarget(fps: Double?, target: Int, screenHz: Double?): Boolean =
        fps != null && screenHz != null && screenHz > 0 && fps > target * 1.3 && kotlin.math.abs(fps - screenHz) <= 0.05 * screenHz

    /** Cycles of the last [REACH_WINDOW] that must be [aboveTarget] (about 30 s): a short menu ends before. */
    const val ABOVE_SHOWN = 13

    /** The FPS to show (median of the cycles above the target, rounded) once [ABOVE_SHOWN] of the last [REACH_WINDOW] were; else null. */
    fun shownAboveTarget(recent: List<Double?>): Int? {
        val hits = recent.takeLast(REACH_WINDOW).filterNotNull().sorted()
        if (hits.size < ABOVE_SHOWN) return null
        val mid = hits.size / 2
        return kotlin.math.round(if (hits.size % 2 == 1) hits[mid] else (hits[mid - 1] + hits[mid]) / 2).toInt()
    }

    /** The FPS targets a profile offers, up to the screen's top rate. */
    fun targetsUpTo(maxHz: Int): List<Int> = listOf(30, 40, 45, 60, 90, 120, 144, 165).filter { it <= maxHz }

    /**
     * The notice's two ways out for a game at [fps] over [target]: the lowest screen rate in target..1.3 × target below
     * [rateInUse] (null when none), and the target nearest [fps], never above the screen's top rate.
     */
    fun aboveChoices(target: Int, fps: Double, rates: List<Int>, rateInUse: Int): Pair<Int?, Int> {
        val hz = rates.filter { it >= target && it <= target * 1.3 && it < rateInUse }.minOrNull()
        val targets = targetsUpTo(rates.maxOrNull() ?: rateInUse).ifEmpty { listOf(target) }
        return hz to targets.minBy { kotlin.math.abs(it - fps) }
    }

    /** `cpu7` for policy 7's node, `gpu` for the GPU's: the names a recorded session uses. */
    fun domainKey(path: String): String =
        if (path == ClockPlan.GPU_MAX_FREQ) "gpu" else "cpu" + path.substringAfter("/policy").substringBefore('/')

    /**
     * Where what AutoTDP learned for [key] is kept under [style]: each mode learns its own floors,
     * so switching modes does not carry another mode's cuts over. The default mode keeps the plain
     * key that 0.6.0 used.
     */
    fun learnedKey(key: String, style: AutoStyle) = if (style == AutoStyle.MODERATE) key else "$key#$style"

    /** The levels and floors of [state] as frequencies, to save. */
    fun learn(domains: List<Domain>, state: AutoState, targetFps: Int): Learned {
        fun freqs(m: Map<String, Int>) = domains.mapNotNull { d ->
            m[d.path]?.let { d.path to d.steps[it.coerceIn(0, d.steps.lastIndex)].toLong() }
        }.toMap()
        return Learned(targetFps, freqs(state.levels), freqs(state.floors))
    }

    /**
     * Where to start a game again: one step above what it last ran at (a menu or a heavier first
     * scene then has some headroom), with its floors as they were. Nothing saved, or saved for
     * another target: from the ceiling.
     */
    fun resume(learned: Learned?, domains: List<Domain>, targetFps: Int): AutoState {
        if (learned == null || learned.targetFps != targetFps) return AutoState()
        // First step at or below a saved frequency; a ceiling now below it means index 0.
        fun index(d: Domain, hz: Long) = d.steps.indexOfFirst { it.toLong() <= hz }.takeIf { it >= 0 } ?: d.steps.lastIndex
        val levels = domains.mapNotNull { d -> learned.levels[d.path]?.let { d.path to (index(d, it) - 1).coerceAtLeast(0) } }.toMap()
        val floors = domains.mapNotNull { d -> learned.floors[d.path]?.let { d.path to index(d, it) } }.toMap()
        return AutoState(levels = levels, floors = floors)
    }

    /** Node → value of the current levels. */
    fun values(domains: List<Domain>, state: AutoState): Map<String, String> =
        domains.associate { d -> d.path to d.steps[(state.levels[d.path] ?: 0).coerceIn(0, d.steps.lastIndex)] }

    /**
     * The game's layer in `dumpsys SurfaceFlinger --timestats -dump`: average FPS and how many
     * frames came late, from its present-to-present histogram. A layer is the game's by its name
     * or by its owner [uid] (printed just before `layerName`): surfaces an app creates itself have
     * no package in the name (GameNative draws into `gndrm-scanout#…`).
     */
    fun parseTimestats(dump: String, pkg: String, targetFps: Int, uid: Int? = null): FrameSample? =
        timestatsLayer(dump, pkg, targetFps, uid)?.second

    /** [parseTimestats] with the matched layer's name, for `dumpsys SurfaceFlinger --latency <name>`. */
    fun timestatsLayer(dump: String, pkg: String, targetFps: Int, uid: Int? = null): Pair<String, FrameSample>? =
        timestatsCount(dump, pkg, uid)?.let { c ->
            val buckets = c.buckets.toList()
            c.name to FrameSample(c.avgFps, c.frames.toInt(), late(buckets, targetFps), low1(buckets), histogram(buckets))
        }

    /**
     * One layer's timestats as dumped: [frames] and the histogram ([buckets], ms -> frames) count since the
     * last clear; [avgFps] is SurfaceFlinger's own average, of intervals cut to whole milliseconds (a steady
     * 60 reads 62.5).
     */
    data class LayerCount(val name: String, val frames: Long, val avgFps: Double, val buckets: Map<Int, Int>)

    /** A [LayerCount] read at [atS], the read script's own clock (seconds). */
    data class TimedCount(val count: LayerCount, val atS: Double)

    /** The game's layer in the dump (see [parseTimestats]): the matching one with the most frames. */
    fun timestatsCount(dump: String, pkg: String, uid: Int? = null): LayerCount? = timestatsCounts(dump, pkg, uid).maxByOrNull { it.frames }

    /**
     * Every layer of the game in the dump (see [parseTimestats]): one per surface it has drawn on since the last clear.
     * SurfaceFlinger keeps a record of the layer per refresh rate and only the one in use grows: they are added up, as
     * one read paired with another record of the same name gave no window. The average is the largest record's.
     */
    fun timestatsCounts(dump: String, pkg: String, uid: Int? = null): List<LayerCount> {
        val parts = dump.split("layerName = ")
        // System uids own other layers too: only an app's own uid identifies its surfaces.
        val appUid = uid?.takeIf { it >= FIRST_APP_UID }?.toString()
        return parts.drop(1).filterIndexed { i, block ->
            val name = block.substringBefore('\n')
            name.contains("$pkg/") || name.contains("[$pkg") ||
                (appUid != null && Regex("""uid = (\d+)\s*$""").find(parts[i])?.groupValues?.get(1) == appUid)
        }
            .mapNotNull { block ->
                val frames = Regex("""totalFrames = (\d+)""").find(block)?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
                val fps = Regex("""averageFPS = ([\d.]+)""").find(block)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                val hist = block.substringAfter("present2present histogram is as below:\n", "").substringBefore('\n')
                val buckets = Regex("""(\d+)ms=(\d+)""").findAll(hist).associate { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                LayerCount(block.substringBefore('\n').trim(), frames, fps, buckets)
            }
            .groupBy { it.name }.values.map { same ->
                val buckets = same.flatMap { it.buckets.entries }.groupingBy { it.key }.fold(0) { sum, e -> sum + e.value }
                same.maxBy { it.frames }.copy(frames = same.sumOf { it.frames }, buckets = buckets)
            }
    }

    /**
     * Every layer of the game read at [atS], the read script's clock. [complete]: no layer can be
     * missing from it (read right after a clear, or the dump listed fewer layers than it may), so a layer
     * first seen later started from zero after [atS].
     */
    data class LayersRead(val layers: List<LayerCount>, val atS: Double, val complete: Boolean = false)

    /** Real layer records in a dump (not its "none" entries), to tell whether `-maxlayers`, which counts records, cut it. */
    fun layersListed(dump: String): Int = Regex("""layerName = (?!none\s)""").findAll(dump).count()

    /** One window of the game: the [layer] it drew on, the [sample], and [intervalFps] (see [intervalFps]). */
    data class Window(val layer: LayerCount, val sample: FrameSample, val intervalFps: Double?)

    /**
     * The game's window between two reads: from the layer that grew most since [prev]. Timestats keeps a
     * destroyed layer with its total until a clear, so the largest total can be a surface the game left
     * (a new #id after a resolution change, a loader window): the growth says which one draws now. A
     * layer first seen in [now] counts from zero when [prev] was complete; else it waits for its next
     * read, and while it is new and nothing else grew this is a new baseline (null), as are all the cases
     * of [windowSample].
     */
    fun window(prev: LayersRead?, now: LayersRead, targetFps: Int, maxGapS: Double): Window? {
        if (prev == null) return null
        val before = prev.layers.associateBy { it.name }
        fun base(c: LayerCount) = before[c.name] ?: if (prev.complete) LayerCount(c.name, 0, 0.0, emptyMap()) else null
        val best = now.layers.mapNotNull { c -> base(c)?.let { p -> Triple(c, p, c.frames - p.frames) } }
            .filter { it.third >= 0 }.maxByOrNull { it.third } ?: return null
        if (best.third == 0L && now.layers.any { base(it) == null }) return null
        val (c, p) = best
        val sample = windowSample(TimedCount(p, prev.atS), TimedCount(c, now.atS), targetFps, maxGapS) ?: return null
        return Window(c, sample, intervalFps(p, c))
    }

    /**
     * The rate the window's recorded intervals stand for: 1000 / their mean, each taken at its bucket's
     * middle (+0.5 ms: they are cut to whole ms). Against the counted rate it shows frames timestats
     * never counted (the DroidDeck Wayland layer); null without intervals in the window.
     */
    fun intervalFps(prev: LayerCount, now: LayerCount): Double? {
        val diff = now.buckets.mapNotNull { (ms, n) -> (n - (prev.buckets[ms] ?: 0)).takeIf { it > 0 }?.let { ms to it } }
        val total = diff.sumOf { it.second }
        if (total == 0) return null
        return 1000.0 * total / diff.sumOf { (ms, n) -> (ms + 0.5) * n }
    }

    /**
     * The window between two reads of the same layer's cumulative counts: frames over the read script's
     * own clock, exact (averageFPS reads ~4 % high, and a `-clear` every cycle lost the frames still
     * queued at that moment: 5.0 on the KPA, 2.0 on the Pocket S); late frames, 1% low and the
     * histogram from the bucket differences. Null starts a new baseline: no earlier read, another
     * layer, counts that went down (cleared, or
     * SurfaceFlinger restarted), or more than [maxGapS] since the earlier read (sleep, service restart).
     */
    fun windowSample(prev: TimedCount?, now: TimedCount, targetFps: Int, maxGapS: Double): FrameSample? {
        if (prev == null || prev.count.name != now.count.name) return null
        val dt = now.atS - prev.atS
        val frames = now.count.frames - prev.count.frames
        if (dt <= 0 || dt > maxGapS || frames < 0) return null
        val diff = now.count.buckets.mapValues { (ms, n) -> n - (prev.count.buckets[ms] ?: 0) }
        if (diff.values.any { it < 0 } || prev.count.buckets.keys.any { it !in now.count.buckets }) return null
        val buckets = diff.filterValues { it > 0 }.toList().sortedBy { it.first }
        return FrameSample(frames / dt, frames.toInt(), late(buckets, targetFps), low1(buckets), histogram(buckets))
    }

    /**
     * What a window shows and AutoTDP gets: nothing for a window without a frame (a paused game, or the
     * old app's frozen layer just after a switch), so the overlay shows "—", not 0, and AutoTDP holds
     * as under [MIN_FRAMES].
     */
    fun shown(window: FrameSample?): FrameSample? = window?.takeIf { it.frames > 0 }

    /** Frames in buckets more than 1.5 frame budgets long at [targetFps]. */
    private fun late(buckets: List<Pair<Int, Int>>, targetFps: Int) =
        buckets.filter { it.first > 1500.0 / targetFps }.sumOf { it.second }

    /** Actual present times (ns, oldest first) of `dumpsys SurfaceFlinger --latency <layer>`; pending rows skipped. */
    fun latencyPresents(dump: String): List<Long> =
        dump.lineSequence().mapNotNull { line ->
            val f = line.trim().split(Regex("\\s+"))
            f.getOrNull(1)?.takeIf { f.size == 3 }?.toLongOrNull()?.takeIf { it in 1 until Long.MAX_VALUE }
        }.sorted().toList()

    /**
     * Frames of one layer from `dumpsys SurfaceFlinger --latency <layer>`, presented after [sinceNs]
     * (the newest present of the previous read). SurfaceFlinger keeps only the last ~127 presents,
     * about 2.1 s at 60 FPS: when even the oldest is newer than [sinceNs] (or there is none), rows
     * were lost and FPS comes from the kept rows' own span, not from [sinceNs].
     */
    fun parseLatency(dump: String, sinceNs: Long?, targetFps: Int): FrameSample? {
        val rows = latencyPresents(dump)
        if (rows.isEmpty()) return null
        val wrapped = sinceNs == null || rows.first() > sinceNs
        val kept = if (wrapped) rows else listOf(sinceNs!!) + rows.filter { it > sinceNs }
        if (kept.size < 2) return null
        val intervals = kept.zipWithNext { a, b -> b - a }
        val fps = intervals.size * 1e9 / (kept.last() - kept.first())
        val buckets = intervals.groupingBy { (it / 1_000_000).toInt() }.eachCount().toList()
        val late = buckets.filter { it.first > 1500.0 / targetFps }.sumOf { it.second }
        return FrameSample(fps, if (wrapped) kept.size else intervals.size, late, low1(buckets), histogram(buckets))
    }

    /** Upper edges (ms) of the overlay's frame-time buckets; the last bucket holds everything slower. */
    val HIST_EDGES = listOf(8, 17, 25, 34, 50, 67)

    /** SurfaceFlinger's per-millisecond histogram folded into the [HIST_EDGES] buckets. */
    fun histogram(buckets: List<Pair<Int, Int>>): List<Int> {
        val out = IntArray(HIST_EDGES.size + 1)
        for ((ms, n) in buckets) out[HIST_EDGES.indexOfFirst { ms <= it }.let { if (it < 0) HIST_EDGES.size else it }] += n
        return out.toList()
    }

    /** First bucket whose frames are all late at [targetFps] (more than 1.5 frame budgets, as [FrameSample.late]). */
    fun histSlowFrom(targetFps: Int): Int =
        (listOf(0) + HIST_EDGES).indexOfFirst { it >= 1500.0 / targetFps }.let { if (it < 0) HIST_EDGES.size else it }

    /** Walks the histogram from the slowest bucket until 1% of the frames are covered. */
    private fun low1(buckets: List<Pair<Int, Int>>): Double? {
        val total = buckets.sumOf { it.second }
        if (total == 0) return null
        var seen = 0
        for ((ms, n) in buckets.sortedByDescending { it.first }) {
            seen += n
            if (seen * 100 >= total) return if (ms > 0) 1000.0 / ms else null
        }
        return null
    }

    /** Per-core busy jiffies from `/proc/stat` `cpuN` lines: core → (busy, total). */
    fun parseProcStat(lines: Sequence<String>): Map<Int, Pair<Long, Long>> =
        lines.mapNotNull { line ->
            val f = line.trim().split(Regex("\\s+"))
            val core = f.firstOrNull()?.takeIf { it.startsWith("cpu") && it.length > 3 }?.removePrefix("cpu")?.toIntOrNull()
                ?: return@mapNotNull null
            val v = f.drop(1).mapNotNull { it.toLongOrNull() }
            if (v.size < 5) return@mapNotNull null
            val idle = v[3] + v[4]
            core to ((v.sum() - idle) to v.sum())
        }.toMap()

    /** Load in % of each core between two `/proc/stat` readings. */
    fun coreLoad(before: Map<Int, Pair<Long, Long>>, now: Map<Int, Pair<Long, Long>>): Map<Int, Int> =
        now.mapNotNull { (core, n) ->
            val b = before[core] ?: return@mapNotNull null
            val total = n.second - b.second
            if (total <= 0) null else core to ((n.first - b.first) * 100 / total).toInt().coerceIn(0, 100)
        }.toMap()
}

/** The last [size] values for one game; another game starts empty, so one game's warning never shows on the next. */
class KeyedWindow<T>(private val size: Int) {
    private var key: String? = null
    private val values = ArrayDeque<T>()

    fun add(key: String?, value: T): List<T> {
        if (key != this.key) {
            values.clear()
            this.key = key
        }
        values.addLast(value)
        if (values.size > size) values.removeFirst()
        return values.toList()
    }
}
