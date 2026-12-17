package com.brumeh.pocketnuts.tdp

import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Hands the fan, clocks, refresh rate and charging back if Pocket Nuts dies holding them (killed,
 * crashed, force-stopped), when onDestroy never runs: a shell process outside the app waits for
 * its pid to go and then runs the restore commands it was started with. Started again whenever
 * those change; stopped when nothing is held.
 */
class Watchdog(private val shell: ShellManager, private val pid: Int = android.os.Process.myPid()) {
    private val lock = Mutex()
    private val parts = mutableMapOf<String, Pair<Privilege, String>>()

    /** What the live watchdog runs, and as whom; null = none running. */
    private var running: Pair<Privilege, String>? = null

    /** [script] restores [part] (null: nothing to restore); [privilege] is what it needs. */
    suspend fun set(part: String, privilege: Privilege, script: String?) = lock.withLock {
        if (script.isNullOrBlank()) parts.remove(part) else parts[part] = privilege to script
        val all = parts.values.joinToString("\n") { it.second }
        val priv = if (parts.values.any { it.first == Privilege.ROOT }) Privilege.ROOT else Privilege.SHELL
        val want = all.takeIf { it.isNotEmpty() }?.let { priv to it }
        if (want == running) return@withLock
        // A shell process cannot stop one running as root.
        running?.takeIf { it.first != priv }?.let { runCatching { shell.exec(it.first, command(pid, "")) } }
        val ok = runCatching { shell.exec(want?.first ?: running!!.first, command(pid, all)).ok }.getOrDefault(false)
        if (ok) running = want
    }

    /** Whether one is really there: its start reports nothing, and something else can have stopped it. */
    suspend fun alive(): Boolean = lock.withLock {
        val priv = running?.first ?: return@withLock false
        val ok = runCatching { shell.exec(priv, "sleep 0.2; n=${NAME.dropLast(3)}; pgrep -f \${n}dog >/dev/null").ok }.getOrDefault(false)
        // The next set starts it again, even with the same script.
        if (!ok) running = null
        ok
    }

    companion object {
        /** The watchdog's last argument, which pkill finds it by. */
        const val NAME = "pocketnuts_watchdog"

        /**
         * Stops any watchdog, then starts one for [script] unless it is blank. setsid takes it out of
         * the backend's session (xsud kills a command's processes when its client exits). /proc, not
         * `kill -0`: uid shell cannot signal the app. The name is split in the launching command, or
         * pkill would match that command's own shell. Descriptors 3-9 are closed too: on the MICRO 2
         * the root daemon's call stayed open while the watchdog held one, so every start timed out
         * after 30 s and held up the clock writes queued behind it.
         */
        fun command(pid: Int, script: String): String {
            val stop = "n=${NAME.dropLast(3)}; pkill -f \${n}dog 2>/dev/null"
            if (script.isBlank()) return "$stop; true"
            val b64 = java.util.Base64.getEncoder().encodeToString(script.toByteArray())
            return "$stop; setsid sh -c 'while [ -d /proc/$pid ]; do sleep 2; done; " +
                "echo $b64 | base64 -d | sh' \${n}dog </dev/null >/dev/null 2>&1 3>&- 4>&- 5>&- 6>&- 7>&- 8>&- 9>&- &"
        }
    }
}
