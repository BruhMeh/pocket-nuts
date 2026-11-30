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
    /** Qualcomm `qcom-battery` restrict (ACE, Vert, S2 Pro). USB-C PD fast charging bypasses it. */
    QCOM(Privilege.ROOT),

    /** AYANEO's own bypass setting, applied by its kernel driver (Pocket MICRO 2). */
    AYANEO(Privilege.SHELL),
}

object ChargeLimit {
    const val RESUME_GAP = 5
    const val MIN = 50
    const val MAX = 90

    private const val Q = "/sys/class/qcom-battery"
    private const val AYA = "ayaneo/share/bypass_power_supply"
    const val DETECT = "ls $Q/restrict_chg /sys/class/seevision/bypass/bypass_enable 2>/dev/null"

    /** AYANEO's own bypass first: the Micro 2 has both, and that one needs no root. */
    fun backend(ls: String): ChargeBackend? = when {
        "bypass_enable" in ls -> ChargeBackend.AYANEO
        "restrict_chg" in ls -> ChargeBackend.QCOM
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
        ChargeBackend.AYANEO ->
            // AYANEO's service follows mode, not status: mode 1 turns bypass on, mode 0 off.
            if (stop) "settings put system ${AYA}_battery $limit; settings put system ${AYA}_mode 1; settings put system ${AYA}_status 1"
            else "settings put system ${AYA}_mode 0; settings put system ${AYA}_status 0"
    }
}

/** Applies [ChargeSettings] as the battery level changes; driven by [TdpService]. */
class ChargeController(private val shell: ShellManager) {
    private val lock = Mutex()
    private var detected = false
    private var backend: ChargeBackend? = null

    /** What was written last: null = nothing yet. */
    var stopped: Boolean? = null
        private set
    private var writtenLimit = 0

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
        if (ok) {
            stopped = stop
            writtenLimit = s.limit
        }
    }

    /** Charging back to normal: the service is going away. */
    suspend fun release() = update(0, plugged = false, ChargeSettings())
}
