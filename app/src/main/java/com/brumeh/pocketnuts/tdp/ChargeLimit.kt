package com.brumeh.pocketnuts.tdp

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
     * AYANEO's `ts_charger` supply on the G3x Gen2 (SG8275) models: writing 1 to its `online` stops all
     * charging, PD through the hl7139 too, and 0 resumes it; it always reads 1. Measured on a PD
     * charger on the ACE, DMG, Pocket S and S mini; the DS and EVO are assumed to match (same chip).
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
        ChargeBackend.TS -> "echo ${if (stop) 1 else 0} > $TS"
        ChargeBackend.AYANEO ->
            // AYANEO's service follows mode and battery, not status: mode 1 runs from the charger now;
            // mode 0 charges up to `battery` (S2 Pro), so releasing also lifts the limit to 100. Our stop
            // also sets status 1: release only then, or the limit set in AyaSettings is wiped each time
            // the service stops.
            if (stop) "settings put system ${AYA}_battery $limit; settings put system ${AYA}_mode 1; settings put system ${AYA}_status 1"
            else "[ \"\$(settings get system ${AYA}_status)\" = 1 ] && { settings put system ${AYA}_battery 100; " +
                "settings put system ${AYA}_mode 0; settings put system ${AYA}_status 0; }; true"
    }
}

/** Applies [ChargeSettings] as the battery level changes; driven by [TdpService]. */
class ChargeController(private val shell: ShellManager, private val watchdog: Watchdog) {
    private val lock = Mutex()
    private var detected = false
    private var backend: ChargeBackend? = null

    /** What was written last: null = nothing yet. */
    var stopped: Boolean? = null
        private set
    private var writtenLimit = 0

    /**
     * The limit did not take on this device: a write failed, or the level went on rising with
     * charging stopped. Shown on the Battery screen until the app restarts.
     */
    @Volatile var notHeld = false

    suspend fun backend(): ChargeBackend? {
        if (!detected) {
            val r = runCatching { shell.exec(Privilege.SHELL, ChargeLimit.DETECT) }.getOrNull() ?: return null
            backend = ChargeLimit.backend(r.output)
            detected = true
        }
        return backend
    }

    suspend fun update(level: Int, plugged: Boolean, s: ChargeSettings) = lock.withLock {
        val b = backend() ?: return@withLock
        val stop = plugged && ChargeLimit.shouldStop(level, s, stopped == true)
        if (stop == stopped && (!stop || s.limit == writtenLimit)) return@withLock
        val ok = runCatching { shell.exec(b.privilege, ChargeLimit.command(b, stop, s.limit)).ok }.getOrDefault(false)
        if (!ok) notHeld = true
        if (ok) {
            stopped = stop
            writtenLimit = s.limit
            // Killed with charging stopped, the device would never charge again until a reboot.
            watchdog.set("charge", b.privilege, if (stop) ChargeLimit.command(b, stop = false, s.limit) else null)
        }
    }

    /** Charging back to normal: the service is going away. */
    suspend fun release() = update(0, plugged = false, ChargeSettings())
}
