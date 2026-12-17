package com.brumeh.pocketnuts.tdp

import android.util.Log
import com.brumeh.pocketnuts.shell.NoBackendException
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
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
    /**
     * AyaWindow applies AYANEO's charge settings. While it is not running they are only written down: a stop
     * lets the battery charge on and a release leaves it without charging (S2 Pro). Started, it applies them.
     */
    private const val AYA_SERVICE = "pidof com.ayaneo.gamewindow >/dev/null || " +
        "am startservice -n com.ayaneo.gamewindow/.service.NotificationService >/dev/null 2>&1"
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

    fun command(b: ChargeBackend, stop: Boolean, limit: Int): String = when (b) {
        // restrict_cur 0 stops charging; 1 A is the stock value on every model measured.
        ChargeBackend.QCOM ->
            if (stop) "echo 0 > $Q/restrict_cur; echo 1 > $Q/restrict_chg"
            else "echo 0 > $Q/restrict_chg; echo 1000000 > $Q/restrict_cur"
        ChargeBackend.ONLINE -> "echo ${if (stop) 0 else 1} > $ONLINE"
        ChargeBackend.TS -> "echo ${if (stop) 1 else 0} > $TS && { [ ! -e $Q/restrict_chg ] || { ${command(ChargeBackend.QCOM, stop, limit)}; }; }"
        ChargeBackend.AYANEO ->
            // AYANEO's service follows mode and battery, not status: mode 1 runs from the charger now;
            // mode 0 charges up to `battery` (S2 Pro), so releasing also lifts the limit to 100. Our stop
            // also sets status 1: release only then, or the limit set in AyaSettings is wiped each time
            // the service stops.
            if (stop) "settings put system ${AYA}_battery $limit; settings put system ${AYA}_mode 1; settings put system ${AYA}_status 1; $AYA_SERVICE; true"
            else "[ \"\$(settings get system ${AYA}_status)\" = 1 ] && { settings put system ${AYA}_battery 100; " +
                "settings put system ${AYA}_mode 0; settings put system ${AYA}_status 0; $AYA_SERVICE; }; true"
    }

    /** The stop once more. AyaWindow only reacts to a setting that changes, so its mode goes through 0. */
    fun again(b: ChargeBackend, limit: Int): String =
        (if (b == ChargeBackend.AYANEO) "settings put system ${AYA}_mode 0; sleep 1; " else "") + command(b, stop = true, limit)
}

/**
 * Charging stopped at level [from]: whether the stop has to be written again. The firmware can undo it (a
 * charger renegotiating, for one) with no event to see, only the level going up.
 */
data class ChargeHold(val from: Int, val low: Int = from, val rewrites: Int = 0, val statusRewrites: Int = 0) {
    /** The battery can drain while held, so a rise counts from the lowest level. */
    fun at(level: Int) = if (level < low) ChargeHold(from, low = level) else this

    /**
     * The battery is still [charging] [sinceMs] after the last write. Only for AYANEO's setting, where the
     * status follows it (S2 Pro); a few tries, since it may not on every model.
     */
    fun stillCharging(charging: Boolean, sinceMs: Long) = charging && statusRewrites < MAX_STATUS_REWRITES && sinceMs >= SETTLE_MS

    /** Once for each % gained, [MAX_REWRITES] in all: a device that ignores the stop is not written to for ever. */
    fun undone(level: Int) = rewrites < MAX_REWRITES && level > low + rewrites

    /** Still rising with the stop written again. The charging status is no help (the ACE says "Charging" at 0 mA). */
    fun failed(level: Int) = level >= from + 2

    companion object {
        const val MAX_REWRITES = 5
        const val MAX_STATUS_REWRITES = 3
        /** The status can lag a write by most of a minute (S2 Pro, screen on), and AyaWindow may have to start. */
        const val SETTLE_MS = 60_000L
        /** µA either way (the sign differs per vendor): under it, a "charging" status is only lagging. */
        const val MIN_CURRENT = 50_000
    }
}

/** Why the charge limit the user turned on is not protecting the battery. */
enum class ChargeIssue { NO_ACCESS, NOT_HELD }

/** Applies [ChargeSettings] as the battery level changes; driven by [TdpService]. */
class ChargeController(private val shell: ShellManager, private val watchdog: Watchdog) {
    private val lock = Mutex()
    private var detected = false
    private var backend: ChargeBackend? = null

    /** What was written last: null = nothing yet. */
    var stopped: Boolean? = null
        private set
    private var writtenLimit = 0
    private var hold: ChargeHold? = null
    private var wroteAt = 0L

    /**
     * The limit did not take on this device: a write failed, or the level went on rising with
     * charging stopped. Shown on Home and the Battery screen until a later stop works.
     */
    @Volatile var notHeld = false
        private set

    /** What keeps the limit from working now, for Home; null = nothing known. */
    suspend fun issue(): ChargeIssue? {
        val b = backend()
        return when {
            b == null || !shell.status.value.supports(b.privilege) -> ChargeIssue.NO_ACCESS
            notHeld -> ChargeIssue.NOT_HELD
            else -> null
        }
    }

    suspend fun backend(): ChargeBackend? {
        if (!detected) {
            // A failed read is not "no switch": kept, it would turn the limit off until the app restarts.
            val r = runCatching { shell.exec(Privilege.SHELL, ChargeLimit.DETECT + "; true") }.getOrNull()?.takeIf { it.ok } ?: return null
            backend = ChargeLimit.backend(r.output)
            detected = true
        }
        return backend
    }

    /** [charging]: Android says so and current flows, see [ChargeHold.stillCharging]. */
    suspend fun update(level: Int, plugged: Boolean, s: ChargeSettings, charging: Boolean = false) = lock.withLock {
        val b = backend() ?: return@withLock
        val stop = plugged && ChargeLimit.shouldStop(level, s, stopped == true)
        val now = android.os.SystemClock.elapsedRealtime()
        // Seen not charging: the stop took, and a later "charging" is a new undo with its own tries.
        hold = hold?.at(level)?.let { if (charging) it else it.copy(statusRewrites = 0) }
        val byLevel = stop && hold?.undone(level) == true
        val byStatus = stop && b == ChargeBackend.AYANEO && hold?.stillCharging(charging, now - wroteAt) == true
        val undone = byLevel || byStatus
        if (stop && hold?.failed(level) == true) notHeld = true
        if (stop == stopped && !undone && (!stop || s.limit == writtenLimit)) return@withLock
        // Killed with charging stopped, the device would never charge again until a reboot. Set before the
        // stop: it replaces the one a killed process left, which would undo a stop written first.
        if (stop) watchdog.set("charge", b.privilege, ChargeLimit.command(b, stop = false, s.limit))
        val r = runCatching { shell.exec(b.privilege, if (undone) ChargeLimit.again(b, s.limit) else ChargeLimit.command(b, stop, s.limit)) }
        // No access yet (right after boot): tried again at the next battery broadcast, not a limit that failed.
        if (r.exceptionOrNull() is NoBackendException) return@withLock
        if (r.getOrNull()?.ok != true) {
            notHeld = true
            return@withLock
        }
        wroteAt = now
        hold = when {
            !stop -> null
            undone -> hold?.let { it.copy(rewrites = it.rewrites + (if (byLevel) 1 else 0), statusRewrites = it.statusRewrites + (if (byStatus) 1 else 0)) }
            else -> ChargeHold(level).also { notHeld = false }
        }
        if (undone) Log.i("PocketNutsCharge", "still charging at $level % (by ${if (byLevel) "level" else "status"}): stop written again")
        stopped = stop
        writtenLimit = s.limit
        if (!stop) watchdog.set("charge", b.privilege, null)
    }

    /** Charging back to normal: the service is going away. */
    suspend fun release() = update(0, plugged = false, ChargeSettings())
}
