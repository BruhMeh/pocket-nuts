package com.brumeh.pocketnuts.tdp

import android.util.Log
import com.brumeh.pocketnuts.shell.NoBackendException
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import com.brumeh.pocketnuts.shell.ShellResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
data class ChargeSettings(
    val enabled: Boolean = false,
    /** Battery %, 50–90. */
    val limit: Int = 80,
    /** Hold the battery at the limit and run from the charger, instead of letting it drop [ChargeLimit.RESUME_GAP] %. */
    val bypass: Boolean = false,
)

/** How this model stops charging while the charger keeps powering it. */
enum class ChargeBackend(val privilege: Privilege) {
    /** Qualcomm `qcom-battery` restrict (ACE, Pocket S, S mini). Ignored while the hl7139 charge pump runs (ACE on PD/PPS). */
    QCOM(Privilege.ROOT),

    /** The battery's `online` switch (Vert): stops fast charging too. */
    ONLINE(Privilege.ROOT),

    /**
     * AYANEO's `ts_charger` supply on the G3x Gen2 (SG8275) models: writing 1 to its `online` stops PD
     * charging through the hl7139, and 0 resumes it; it always reads 1. Measured on a PD charger on the
     * ACE, DMG, DS, Pocket S and S mini; the EVO is assumed to match (same chip). A plain 5 V source goes
     * on charging past it (DS: +87 mA stopped or not), and there the [QCOM] restrict works: both are written.
     * Other chips with the node (the Vert) are not assumed.
     */
    TS(Privilege.ROOT),

    /** AYANEO's own bypass setting, applied by its firmware (Pocket MICRO 2, S2 Pro). */
    AYANEO(Privilege.SHELL),
}

object ChargeLimit {
    const val RESUME_GAP = 5
    const val MIN = 50
    const val MAX = 90

    private const val Q = "/sys/class/qcom-battery"
    private const val AYA = "ayaneo/share/bypass_power_supply"
    private const val AYA_PKG = "com.ayaneo.gamewindow"
    /**
     * AyaWindow applies AYANEO's charge settings. While it is not running they are only written down: a stop
     * lets the battery charge on and a release leaves it without charging (S2 Pro). Started, it applies them.
     * Fails when it cannot be started; a model without the package (merged into AYANEO Home) has nothing to start.
     */
    private const val AYA_SERVICE = "if pm path $AYA_PKG >/dev/null 2>&1; then pidof $AYA_PKG >/dev/null || " +
        "{ am startservice -n $AYA_PKG/.service.NotificationService >/dev/null 2>&1; sleep 1; pidof $AYA_PKG >/dev/null; }; fi"
    private const val ONLINE = "/sys/class/power_supply/battery/online"
    private const val TS = "/sys/class/power_supply/ts_charger/online"
    /** Prints "aya" where AYANEO's own charge setting exists (MICRO 2, S2 Pro); "online", "ts" and "qcom" for the switches. */
    const val DETECT = "[ \"\$(settings get system ${AYA}_status)\" != null ] && echo aya; " +
        "[ -e /sys/class/seevision/bypass/bypass_enable ] && echo aya; [ -e $ONLINE ] && echo online; [ -e $TS ] && [ \"\$(getprop ro.soc.model)\" = SG8275 ] && echo ts; [ -e $Q/restrict_chg ] && echo qcom"

    /** AYANEO's own setting first (no root, its firmware applies it), then the switch that also stops fast charging. */
    fun backend(out: String): ChargeBackend? = when {
        "aya" in out -> ChargeBackend.AYANEO
        "online" in out -> ChargeBackend.ONLINE
        "ts" in out.lines() -> ChargeBackend.TS
        "qcom" in out -> ChargeBackend.QCOM
        else -> null
    }

    /** Whether charging should be stopped now; [stopped] is what was decided last time. */
    fun shouldStop(level: Int, s: ChargeSettings, stopped: Boolean): Boolean = when {
        !s.enabled -> false
        s.bypass -> level >= s.limit
        // Without bypass the battery drops to RESUME_GAP below the limit before charging again.
        stopped -> level > s.limit - RESUME_GAP
        else -> level >= s.limit
    }

    /** Every write is tried, whatever happened to the others; fails when any did. */
    private fun each(vararg writes: String) = writes.joinToString("; ", "cr=0; ", "; [ \$cr = 0 ]") { "{ $it; } || cr=1" }

    fun command(b: ChargeBackend, stop: Boolean, limit: Int): String = when (b) {
        // restrict_cur 0 stops charging; 1 A is the stock value on every model measured.
        ChargeBackend.QCOM ->
            if (stop) each("echo 0 > $Q/restrict_cur", "echo 1 > $Q/restrict_chg")
            else each("echo 0 > $Q/restrict_chg", "echo 1000000 > $Q/restrict_cur")
        ChargeBackend.ONLINE -> "echo ${if (stop) 0 else 1} > $ONLINE"
        ChargeBackend.TS -> each(
            "echo ${if (stop) 1 else 0} > $TS",
            // A subshell: its own count of failures must not clear the one above.
            "[ ! -e $Q/restrict_chg ] || ( ${command(ChargeBackend.QCOM, stop, limit)} )",
        )
        ChargeBackend.AYANEO ->
            // AYANEO's service follows mode and battery, not status: mode 1 runs from the charger now;
            // mode 0 charges up to `battery` (S2 Pro), so releasing also lifts the limit to 100. Status 1 marks the
            // stop as ours: release only then, or the limit set in AyaSettings is wiped each time the service stops.
            // It is the first written and the last cleared, so a stop or release cut short can still be released.
            if (stop) "settings put system ${AYA}_status 1 && settings put system ${AYA}_battery $limit && " +
                "settings put system ${AYA}_mode 1 && { $AYA_SERVICE; }"
            else "if [ \"\$(settings get system ${AYA}_status)\" = 1 ]; then settings put system ${AYA}_battery 100; " +
                "settings put system ${AYA}_mode 0; { $AYA_SERVICE; } && settings put system ${AYA}_status 0; fi"
    }

    /** The stop once more. AyaWindow only reacts to a setting that changes, so its mode goes through 0. */
    fun again(b: ChargeBackend, limit: Int): String =
        (if (b == ChargeBackend.AYANEO) "settings put system ${AYA}_mode 0; sleep 1; " else "") + command(b, stop = true, limit)
}

/**
 * Charging stopped at level [from]: whether the stop has to be written again. The firmware can undo it (a
 * charger renegotiating, for one) with no event to see, only the battery charging on. Both counts are for the
 * whole hold: a device that ignores the stop, or goes back and forth, is not written to for ever.
 */
data class ChargeHold(val from: Int, val low: Int = from, val rewrites: Int = 0, val statusRewrites: Int = 0) {
    /** The battery can drain while held, so a rise counts from the lowest level since the last write. */
    fun at(level: Int) = if (level < low) copy(low = level) else this

    fun undone(level: Int) = rewrites < MAX_REWRITES && level > low

    /** [level]: what made it rise, or null when the battery status did. */
    fun rewritten(level: Int?) = if (level != null) copy(low = level, rewrites = rewrites + 1) else copy(statusRewrites = statusRewrites + 1)

    /** Still [charging] once the last write had time to take. Only for AYANEO's setting, where the status follows it (S2 Pro). */
    fun stillCharging(charging: Boolean, sinceMs: Long) = charging && sinceMs >= SETTLE_MS
    val statusTriesLeft: Boolean get() = statusRewrites < MAX_STATUS_REWRITES

    /** Still rising with the stop written again. The charging status is no help (the ACE says "Charging" at 0 mA). */
    fun failed(level: Int) = level >= from + 2

    companion object {
        const val MAX_REWRITES = 5
        const val MAX_STATUS_REWRITES = 3
        /** The status can lag a write by most of a minute (S2 Pro, screen on), and AyaWindow may have to start. */
        const val SETTLE_MS = 60_000L
        /**
         * µA into the battery: under it, a "charging" status is only lagging. Positive is charging (Android's rule,
         * S2 Pro, Pocket DS); a model with the sign the other way round still has the level to go by.
         */
        const val MIN_CURRENT = 50_000
    }
}

/** Why the charge limit the user turned on is not protecting the battery. */
enum class ChargeIssue { NO_ACCESS, UNSUPPORTED, NOT_HELD }

/**
 * Applies [ChargeSettings] as the battery level changes; driven by [TdpService]. In doubt, the device
 * charges: after any try at a stop, whatever it reported, charging is released again until a release works.
 *
 * [exec] runs a command ([NoBackendException] without access). [guard] sets what a process outside the app
 * runs if the app dies (null: nothing) and says whether it is in place.
 */
class ChargeController(
    private val exec: suspend (Privilege, String) -> ShellResult,
    private val guard: suspend (Privilege, String?) -> Boolean,
    private val supports: (Privilege) -> Boolean,
    private val now: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val log: (String) -> Unit = { Log.i("PocketNutsCharge", it) },
) {
    constructor(shell: ShellManager, watchdog: Watchdog) : this(
        exec = { p, c -> shell.exec(p, c) },
        guard = { p, c ->
            watchdog.set("charge", p, c)
            var there = c == null || watchdog.alive()
            if (!there) {
                // Something else stopped it: alive() forgot it, so setting it again starts one.
                watchdog.set("charge", p, c)
                there = watchdog.alive()
            }
            there
        },
        supports = { shell.status.value.supports(it) },
    )

    private val lock = Mutex()
    private var detected = false
    private var backend: ChargeBackend? = null

    /** Charging is stopped, as far as the last write that worked says. */
    private var stopped = false
    /** A stop was tried, or a process before this one could have left one: release before calling it charging. */
    private var mayBeStopped = true
    private var writtenLimit = 0
    private var hold: ChargeHold? = null
    private var wroteAt = 0L
    /** Stops that failed since the charger was plugged in: after a few it charges on, instead of going back and forth. */
    private var failures = 0

    /** The service in charge; one that is gone cannot stop charging after its own release. */
    private var owner = 0

    /**
     * The limit did not take on this device: a stop failed, or the battery went on charging with it
     * written. Shown on Home and the Battery screen until charging is back to normal or a later stop works.
     */
    @Volatile var notHeld = false
        private set

    /** What keeps the limit from working now, for Home; null = nothing known. */
    suspend fun issue(): ChargeIssue? {
        val b = backend()
        return when {
            b == null && detected -> ChargeIssue.UNSUPPORTED
            b == null || !supports(b.privilege) -> ChargeIssue.NO_ACCESS
            notHeld -> ChargeIssue.NOT_HELD
            else -> null
        }
    }

    suspend fun backend(): ChargeBackend? {
        if (!detected) {
            // A failed read is not "no switch": kept, it would turn the limit off until the app restarts.
            val r = runCatching { exec(Privilege.SHELL, ChargeLimit.DETECT + "; true") }.getOrNull()?.takeIf { it.ok } ?: return null
            backend = ChargeLimit.backend(r.output)
            detected = true
        }
        return backend
    }

    /** A service takes over; its number goes with every [update] and its [release]. */
    suspend fun open(): Int = lock.withLock { ++owner }

    /** [charging]: Android says so and current flows into the battery, see [ChargeHold.stillCharging]. */
    suspend fun update(by: Int, level: Int, plugged: Boolean, s: ChargeSettings, charging: Boolean = false) = lock.withLock {
        if (by != owner) return@withLock
        val b = backend() ?: return@withLock
        if (!plugged || s.limit != writtenLimit) failures = 0
        if (!plugged || !ChargeLimit.shouldStop(level, s, stopped)) {
            if (!mayBeStopped || writeRelease(b)) notHeld = false
            return@withLock
        }
        hold = hold?.at(level)
        val byLevel = hold?.undone(level) == true
        val still = b == ChargeBackend.AYANEO && hold?.stillCharging(charging, now() - wroteAt) == true
        val byStatus = still && hold?.statusTriesLeft == true
        if (hold?.failed(level) == true || (still && !byStatus)) notHeld = true
        val again = stopped && (byLevel || byStatus)
        if (stopped && !again && s.limit == writtenLimit) return@withLock
        if (!again && failures >= MAX_FAILURES) return@withLock
        writeStop(b, s.limit, again, level, byLevel)
    }

    private suspend fun writeStop(b: ChargeBackend, limit: Int, again: Boolean, level: Int, byLevel: Boolean) {
        // No access (right after boot, Shizuku not started) is not a stop that failed: tried at the next broadcast.
        if (runCatching { exec(b.privilege, "true") }.exceptionOrNull() is NoBackendException) return
        // Before the stop: killed with charging stopped, the device would not charge until a reboot. It also
        // replaces the one a killed process left, which would undo a stop written first.
        val guarded = runCatching { guard(b.privilege, ChargeLimit.command(b, stop = false, limit)) }.getOrDefault(false)
        val ok = guarded && runCatching {
            mayBeStopped = true
            exec(b.privilege, if (again) ChargeLimit.again(b, limit) else ChargeLimit.command(b, stop = true, limit)).ok
        }.getOrDefault(false)
        writtenLimit = limit
        if (!ok) {
            failures++
            notHeld = true
            if (mayBeStopped) writeRelease(b)
            return
        }
        wroteAt = now()
        if (again) log("still charging at $level % (by ${if (byLevel) "level" else "status"}): stop written again")
        else notHeld = false
        hold = if (again) hold?.rewritten(level.takeIf { byLevel }) else ChargeHold(level)
        stopped = true
    }

    /** False: tried again at the next battery broadcast, and the process outside the app stays to do it. */
    private suspend fun writeRelease(b: ChargeBackend): Boolean {
        val ok = runCatching { exec(b.privilege, ChargeLimit.command(b, stop = false, writtenLimit)).ok }.getOrDefault(false)
        if (!ok) {
            log("charging not released, will try again")
            return false
        }
        stopped = false
        mayBeStopped = false
        hold = null
        runCatching { guard(b.privilege, null) }
        return true
    }

    /** Charging back to normal: the service is going away, or the device is shutting down. */
    suspend fun release(by: Int) = lock.withLock {
        if (by != owner) return@withLock
        owner++
        val b = backend() ?: return@withLock
        if (mayBeStopped && !writeRelease(b)) {
            delay(RETRY_MS)
            writeRelease(b)
        }
    }

    private companion object {
        const val MAX_FAILURES = 3
        const val RETRY_MS = 1_000L
    }
}
