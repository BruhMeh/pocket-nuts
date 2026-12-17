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
import java.util.concurrent.atomic.AtomicInteger

@Serializable
data class ChargeSettings(
    val enabled: Boolean = false,
    /** Battery %, 50–90. */
    val limit: Int = 80,
    /** Hold the battery at the limit and run from the charger, instead of letting it drop [ChargeLimit.RESUME_GAP] %. */
    val bypass: Boolean = false,
)

/** How this model stops charging while the charger keeps powering it. */
enum class ChargeBackend(val privilege: Privilege, val trickles: Boolean = false) {
    /**
     * Qualcomm `qcom-battery` restrict. Ignored while the hl7139 charge pump runs (ACE on PD/PPS). It lets a
     * little current through, see [ChargeLimit.STOP_CURRENT].
     */
    QCOM(Privilege.ROOT, trickles = true),

    /** The battery's `online` switch (Vert): stops fast charging too. */
    ONLINE(Privilege.ROOT),

    /**
     * AYANEO's `ts_charger` supply on the G3x Gen2 (SG8275) models: writing 1 to its `online` stops PD
     * charging through the hl7139, and 0 resumes it; it always reads 1. Measured on a PD charger on the
     * ACE, DMG, DS, Pocket S and S mini; the EVO is assumed to match (same chip). A plain 5 V source goes
     * on charging past it (DS: +87 mA stopped or not), and there the [QCOM] restrict works: both are written.
     * Other chips with the node (the Vert) are not assumed.
     */
    TS(Privilege.ROOT, trickles = true),

    /** AYANEO's own bypass setting, applied by its firmware (Pocket MICRO 2, S2 Pro). */
    AYANEO(Privilege.SHELL),
}

object ChargeLimit {
    const val RESUME_GAP = 5
    const val MIN = 50
    const val MAX = 90

    /**
     * µA the restrict still lets into the battery. With 0 the ACE (89 %, 5 V) stopped, but did not charge again
     * after the release until a reboot; with this it gained 32 mA and went back to 380 mA when released.
     */
    const val STOP_CURRENT = 100_000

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
        // Neither switch stops it alone (ACE); 1 A is the stock value on every model measured.
        ChargeBackend.QCOM ->
            if (stop) each("echo $STOP_CURRENT > $Q/restrict_cur", "echo 1 > $Q/restrict_chg")
            else each("echo 0 > $Q/restrict_chg", "echo 1000000 > $Q/restrict_cur")
        ChargeBackend.ONLINE -> "echo ${if (stop) 0 else 1} > $ONLINE"
        ChargeBackend.TS -> each(
            "echo ${if (stop) 1 else 0} > $TS",
            // A subshell: its own count of failures must not clear the one above.
            "[ ! -e $Q/restrict_chg ] || ( ${command(ChargeBackend.QCOM, stop, limit)} )",
        )
        ChargeBackend.AYANEO ->
            // AyaWindow follows mode and battery: mode 1 runs from the charger now; mode 0 charges up to `battery`
            // (S2 Pro), so releasing also lifts the limit to 100. Status says nothing about whose stop it is:
            // AyaWindow sets it to 1 for a limit set in AyaSettings too, and back to 0. The controller keeps that;
            // here a release only checks that neither value was changed by someone else since.
            if (stop) "settings put system ${AYA}_status 1 && settings put system ${AYA}_battery $limit && " +
                "settings put system ${AYA}_mode 1 && { $AYA_SERVICE; }"
            else "if [ \"\$(settings get system ${AYA}_mode)\" = 1 ] || [ \"\$(settings get system ${AYA}_battery)\" = $limit ]; then " +
                each("settings put system ${AYA}_battery 100", "settings put system ${AYA}_mode 0", "settings put system ${AYA}_status 0") +
                "; fi && { $AYA_SERVICE; }"
    }

    /** The stop once more. AyaWindow only reacts to a setting that changes, so its mode goes through 0. */
    fun again(b: ChargeBackend, limit: Int): String =
        (if (b == ChargeBackend.AYANEO) "settings put system ${AYA}_mode 0; sleep 1; " else "") + command(b, stop = true, limit)
}

/**
 * Charging stopped at level [from]: whether the stop has to be written again. The firmware can undo it (a
 * charger renegotiating, for one) with no event to see, only the battery charging on. Both counts are for the
 * whole hold: a device that ignores the stop, or goes back and forth, is not written to for ever.
 * [lowAt]: when the level got to [low].
 */
data class ChargeHold(val from: Int, val lowAt: Long, val low: Int = from, val rewrites: Int = 0, val statusRewrites: Int = 0) {
    /**
     * The battery can drain while held, so a rise counts from the lowest level since the last write. Where the
     * stop [trickles], a slow rise is the stop working: neither undone nor failed. A stop undone after a long
     * hold passes for one as well, for its first 1 %.
     */
    fun at(level: Int, now: Long, trickles: Boolean): ChargeHold = when {
        level < low -> copy(low = level, lowAt = now)
        trickles && level > low && now - lowAt >= SLOW_MS * (level - low) ->
            copy(from = maxOf(from, minOf(level, from + level - low)), low = level, lowAt = now)
        else -> this
    }

    fun undone(level: Int) = rewrites < MAX_REWRITES && level > low

    /** [level]: what made it rise, or null when the battery status did. */
    fun rewritten(level: Int?, now: Long) =
        if (level != null) copy(low = level, lowAt = now, rewrites = rewrites + 1) else copy(statusRewrites = statusRewrites + 1)

    /** Still [charging] once the last write had time to take. Only for AYANEO's setting, where the status follows it (S2 Pro). */
    fun stillCharging(charging: Boolean, sinceMs: Long) = charging && sinceMs >= SETTLE_MS
    val statusTriesLeft: Boolean get() = statusRewrites < MAX_STATUS_REWRITES

    /** Still rising with the stop written again. The charging status is no help (the ACE says "Charging" at 0 mA). */
    fun failed(level: Int) = level >= from + 2

    companion object {
        const val MAX_REWRITES = 5
        const val MAX_STATUS_REWRITES = 3
        /**
         * A rise of 1 % in this time or more is the trickle: 180 mA into 6000 mAh. [ChargeLimit.STOP_CURRENT] takes
         * 36 min or more, a 5 V port charging freely about 10 (ACE, screen off).
         */
        const val SLOW_MS = 20 * 60_000L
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
enum class ChargeIssue {
    NO_ACCESS, UNSUPPORTED, NOT_HELD,

    /** Released, and the device does not charge again: no more stops until the charger is unplugged. */
    NOT_RESUMED,
}

/**
 * Applies [ChargeSettings] as the battery level changes; driven by [TdpService]. In doubt, the device
 * charges: after any try at a stop, whatever it reported, charging is released again until a release works.
 *
 * [exec] runs a command ([NoBackendException] without access). [guard] sets what a process outside the app
 * runs if the app dies (null: nothing) and says whether it is in place. [held] is what [save] last kept: the
 * limit of a stop of ours not known to be released, 0 for none. Any other stop found is someone else's.
 */
class ChargeController(
    private val exec: suspend (Privilege, String) -> ShellResult,
    private val guard: suspend (Privilege, String?) -> Boolean,
    private val supports: (Privilege) -> Boolean,
    held: Int,
    private val save: (Int) -> Unit,
    private val now: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val log: (String) -> Unit = { Log.i("PocketNutsCharge", it) },
) {
    constructor(shell: ShellManager, watchdog: Watchdog, held: Int, save: (Int) -> Unit) : this(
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
        held = held,
        save = save,
    )

    private val lock = Mutex()
    private var detected = false
    private var backend: ChargeBackend? = null

    /** Charging is stopped, as far as the last write that worked says. */
    private var stopped = false
    /** The limit of the last stop tried, until a release works: charging may be stopped, by us. 0 = not by us. */
    @Volatile private var ours = held
        set(v) {
            if (v != field) save(v)
            field = v
        }
    private var hold: ChargeHold? = null
    private var wroteAt = 0L
    private var releaseTriedAt = 0L
    /** Stops that failed since the charger was plugged in: after a few it charges on, instead of going back and forth. */
    private var failures = 0

    /** When charging was last released with the charger in, until it is seen to charge again; null = nothing to check. */
    @Volatile private var releasedAt: Long? = null
    /** Since when Android has said "not charging" after that release. */
    private var idleSince = 0L

    /** The last release did not bring charging back, see [ChargeIssue.NOT_RESUMED]. */
    @Volatile var notResumed = false
        private set

    /** The limit of a stop of ours not known to be released, 0 = none. */
    val stoppedAt: Int get() = ours

    /** A stop to release, or a release to check: the service has to stay for it. */
    val pending: Boolean get() = ours != 0 || checking
    val checking: Boolean get() = releasedAt != null

    /** The service in charge; one that is gone cannot stop charging after its own release. */
    private val owner = AtomicInteger()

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
            notResumed -> ChargeIssue.NOT_RESUMED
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
    fun open(): Int {
        releasedAt = null
        notResumed = false
        return owner.incrementAndGet()
    }

    /**
     * [charging]: Android says so and current flows into the battery, see [ChargeHold.stillCharging].
     * [idle]: Android says "not charging", which is neither full nor draining. False when the service [by] is no longer in charge.
     */
    suspend fun update(by: Int, level: Int, plugged: Boolean, s: ChargeSettings, charging: Boolean = false, idle: Boolean = false): Boolean = lock.withLock {
        if (owner.get() == by) {
            if (!plugged) notResumed = false
            apply(by, level, plugged, s, charging)
            checkRelease(level, plugged, charging, idle)
        }
        owner.get() == by
    }

    private suspend fun apply(by: Int, level: Int, plugged: Boolean, s: ChargeSettings, charging: Boolean) {
        val b = backend() ?: return
        if (!plugged || !s.enabled) failures = 0
        if (!plugged || !ChargeLimit.shouldStop(level, s, stopped)) {
            if (ours == 0 || writeRelease(b)) notHeld = false
            return
        }
        hold = hold?.at(level, now(), b.trickles)
        val byLevel = hold?.undone(level) == true
        val still = b == ChargeBackend.AYANEO && hold?.stillCharging(charging, now() - wroteAt) == true
        val byStatus = still && hold?.statusTriesLeft == true
        if (hold?.failed(level) == true || (still && !byStatus)) notHeld = true
        val again = stopped && (byLevel || byStatus)
        // A limit moved while stopped, and still stopped by it, has nothing to write: no switch depends on it.
        if (stopped && !again) return
        if (!again && (failures >= MAX_FAILURES || notResumed)) {
            // No more stops, but one that was cut short and not released yet still has to be.
            if (ours != 0 && now() - releaseTriedAt >= RELEASE_AGAIN_MS) writeRelease(b)
            return
        }
        writeStop(by, b, s.limit, again, level, byLevel)
    }

    private suspend fun writeStop(by: Int, b: ChargeBackend, limit: Int, again: Boolean, level: Int, byLevel: Boolean) {
        // No access (right after boot, Shizuku not started) is not a stop that failed: tried at the next broadcast.
        if (runCatching { exec(b.privilege, "true") }.exceptionOrNull() is NoBackendException) return
        // Before the stop: killed with charging stopped, the device would not charge until a reboot. It also
        // replaces the one a killed process left, which would undo a stop written first.
        val guarded = runCatching { guard(b.privilege, ChargeLimit.command(b, stop = false, limit)) }.getOrDefault(false)
        if (guarded) ours = limit
        // Released meanwhile (shutdown does not wait for long): nothing more is stopped. Read after `ours` is set,
        // which a release reads after taking over, so one of the two always sees the other.
        if (owner.get() != by) return
        val ok = guarded && runCatching {
            exec(b.privilege, if (again) ChargeLimit.again(b, limit) else ChargeLimit.command(b, stop = true, limit)).ok
        }.getOrDefault(false)
        if (!ok || owner.get() != by) {
            if (!ok) {
                failures++
                notHeld = true
            }
            stopped = false
            if (ours != 0) writeRelease(b)
            return
        }
        wroteAt = now()
        if (again) log("still charging at $level % (by ${if (byLevel) "level" else "status"}): stop written again")
        else notHeld = false
        hold = if (again) hold?.rewritten(level.takeIf { byLevel }, now()) else hold ?: ChargeHold(level, now())
        stopped = true
        releasedAt = null
    }

    /**
     * A release that was written is not one that worked: the ACE stayed "not charging" until a reboot. Given up
     * after [CHECK_MS], when the status says neither (a weak charger under load, say).
     */
    private fun checkRelease(level: Int, plugged: Boolean, charging: Boolean, idle: Boolean) {
        val since = releasedAt ?: return
        val t = now()
        if (!idle) idleSince = t
        when {
            // Right after the write both still tell of the stop, which lets a little through.
            !plugged || level >= NEARLY_FULL || (charging && t - since >= ChargeHold.SETTLE_MS) -> releasedAt = null
            t - idleSince >= IDLE_MS -> {
                log("charging released at $level %, but it did not start again")
                notResumed = true
                releasedAt = null
            }
            t - since >= CHECK_MS -> releasedAt = null
        }
    }

    /** False: tried again at a later battery broadcast, and the process outside the app stays to do it. */
    private suspend fun writeRelease(b: ChargeBackend): Boolean {
        releaseTriedAt = now()
        val r = runCatching { exec(b.privilege, ChargeLimit.command(b, stop = false, ours)).ok }
        if (r.getOrNull() != true) {
            // Without access there is nothing to say at every broadcast.
            if (r.exceptionOrNull() !is NoBackendException) log("charging not released, will try again")
            return false
        }
        stopped = false
        // Before `ours`: [pending] has no gap between the two.
        idleSince = now()
        releasedAt = now()
        ours = 0
        hold = null
        runCatching { guard(b.privilege, null) }
        return true
    }

    /**
     * Charging back to normal: the service is going away, or the device is ([shutdown]), where a write under
     * way is not waited for long. False when another service is in charge by now, so nothing was done.
     */
    suspend fun release(by: Int, shutdown: Boolean = false): Boolean {
        // First: a write waiting its turn gives up when it sees this.
        if (!owner.compareAndSet(by, by + 1)) return false
        val locked = if (shutdown) lockSoon() else { lock.lock(); true }
        try {
            if (owner.get() != by + 1) return false
            notHeld = false
            releasedAt = null
            if (ours == 0) return true
            val b = backend() ?: return true
            if (!writeRelease(b)) {
                delay(RETRY_MS)
                writeRelease(b)
            }
            // Nobody is left to check it.
            releasedAt = null
            return true
        } finally {
            if (locked) lock.unlock()
        }
    }

    private suspend fun lockSoon(): Boolean {
        repeat(20) {
            if (lock.tryLock()) return true
            delay(LOCK_WAIT_MS / 20)
        }
        return false
    }

    companion object {
        private const val MAX_FAILURES = 3
        private const val RETRY_MS = 1_000L
        private const val RELEASE_AGAIN_MS = 60_000L
        private const val LOCK_WAIT_MS = 2_000L
        /** From here up the charger may stop by itself. */
        private const val NEARLY_FULL = 95
        private const val IDLE_MS = 3 * 60_000L
        /** How long a release is checked at most. */
        const val CHECK_MS = 10 * 60_000L
    }
}
