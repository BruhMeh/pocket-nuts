package com.brumeh.pocketnuts.tdp

import com.brumeh.pocketnuts.shell.NoBackendException
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.PrivilegedShell
import com.brumeh.pocketnuts.shell.ShellManager
import com.brumeh.pocketnuts.shell.ShellResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Hands the fan, clocks, refresh rate and charging back if Pocket Nuts dies holding them (killed,
 * crashed, force-stopped), when onDestroy never runs: a shell process outside the app waits for
 * its pid to go and then runs the restore commands it was started with. Started again whenever
 * those change; stopped when nothing is held.
 */
class Watchdog(
    /** Runs a command, for at most the given ms. */
    private val exec: suspend (Privilege, String, Long) -> ShellResult,
    private val pid: Int,
    private val settleMs: Long = SETTLE_MS,
) {
    constructor(shell: ShellManager) : this({ p, c, ms -> shell.exec(p, c, ms) }, android.os.Process.myPid())

    private val lock = Mutex()
    private val parts = mutableMapOf<String, Pair<Privilege, String>>()

    /** What the live watchdog runs, and as whom; null = none running. */
    private var running: Pair<Privilege, String>? = null

    /** Whether an earlier process's watchdog was seen at work at this start; null = not looked yet. */
    private var earlier: Boolean? = null

    /**
     * Waits for the watchdogs of an earlier process (killed, or replaced by an update) to finish: they look
     * every 2 s and may restart AYANEO Home, and would undo what this process writes meanwhile. Not ended
     * instead: with nothing saved here, nobody else would hand back what they hold. True if there were any,
     * null without access: asked again at the next call. One round per process, whatever it found: a look that
     * keeps failing must not hold up the clocks and the charge limit for good.
     */
    suspend fun settle(): Boolean? = lock.withLock { settleLocked() }

    private suspend fun settleLocked(): Boolean? {
        earlier?.let { return it }
        var seen = false
        val end = System.nanoTime() + settleMs * 1_000_000
        while (System.nanoTime() < end) {
            val look = runCatching { exec(Privilege.SHELL, AT_WORK, LOOK_MS) }
            if (look.exceptionOrNull() is NoBackendException) return null
            // A look that failed or did not get to its end says nothing: the next one may tell.
            look.getOrNull()?.takeIf { it.ok && it.output.trim().endsWith(LOOKED) }?.let { r ->
                if (r.output.trim() == LOOKED) return seen.also { earlier = it }
                seen = true
            }
            delay(1_000)
        }
        return seen.also { earlier = it }
    }

    /** [script] restores [part] (null: nothing to restore); [privilege] is what it needs. */
    suspend fun set(part: String, privilege: Privilege, script: String?) = lock.withLock {
        if (script.isNullOrBlank()) parts.remove(part) else parts[part] = privilege to script
        // Starting one ends the others: they get their time first.
        settleLocked() ?: return@withLock
        val all = parts.values.joinToString("\n") { it.second }
        val priv = if (parts.values.any { it.first == Privilege.ROOT }) Privilege.ROOT else Privilege.SHELL
        val want = all.takeIf { it.isNotEmpty() }?.let { priv to it }
        if (want == running) return@withLock
        // A shell process cannot stop one running as root.
        running?.takeIf { it.first != priv }?.let { runCatching { exec(it.first, command(pid, ""), RUN_MS) } }
        val ok = runCatching { exec(want?.first ?: running!!.first, command(pid, all), RUN_MS).ok }.getOrDefault(false)
        if (ok) running = want
    }

    /** Whether one is really there: its start reports nothing, and something else can have stopped it. */
    suspend fun alive(): Boolean = lock.withLock {
        val priv = running?.first ?: return@withLock false
        val ok = runCatching { exec(priv, "sleep 0.2; ${find("$pid \\]")}; [ -n \"\$f\" ]", RUN_MS).ok }.getOrDefault(false)
        // The next set starts it again, even with the same script.
        if (!ok) running = null
        ok
    }

    companion object {
        /** An argument of every watchdog: before the script now, the last one in versions up to 0.9.14. */
        const val NAME = "pocketnuts_watchdog"

        /** How long an earlier watchdog gets to finish: a Home restart takes up to ~15 s. */
        private const val SETTLE_MS = 20_000L
        private const val LOOK_MS = 5_000L
        private const val RUN_MS = PrivilegedShell.DEFAULT_TIMEOUT_MS

        /**
         * `f`: the /proc cmdline files of our watchdogs, of any version, for the process [pid] starts with (a
         * pattern). One argument is exactly [NAME] and another starts with the wait, so neither another app's
         * helper nor the shell that runs this matches. Not pgrep -f: toybox's reads only the first ~2 KB of a
         * command line, and older versions have the name after the script. Two greps for all processes, not
         * a fork for each: it runs beside games.
         */
        private fun find(pid: String = "") =
            "f=\$(grep -lz '^while \\[ -d /proc/$pid' \$(grep -lz '^$NAME\$' /proc/[0-9]*/cmdline /dev/null 2>/dev/null) /dev/null 2>/dev/null)"

        /** The last line of a look that could tell. */
        internal const val LOOKED = "pocketnuts_looked"

        /**
         * Prints a line for each watchdog whose app is gone: it is about to run its script, or running it. Then
         * [LOOKED], unless some were found and none could be read.
         */
        // -a: without it toybox's grep says "Binary file matches" instead of the match; a PC's grep does not, so no test shows it.
        private val AT_WORK = "${find()}; n=; for p in \$(grep -ahoz '^while \\[ -d /proc/[0-9]*' \$f /dev/null 2>/dev/null | tr '\\0' '\\n'); do " +
            "case \$p in /proc/*/*) ;; /proc/*) n=1; [ -d \$p ] || echo \$p ;; esac; done; if [ -z \"\$f\" ] || [ -n \"\$n\" ]; then echo $LOOKED; fi"

        /**
         * Stops any watchdog, then starts one for [script] unless it is blank. setsid takes it out of
         * the backend's session (xsud kills a command's processes when its client exits). /proc, not
         * `kill -0`: uid shell cannot signal the app. Descriptors 3-9 are closed too: on the MICRO 2
         * the root daemon's call stayed open while the watchdog held one, so every start timed out
         * after 30 s and held up the clock writes queued behind it.
         */
        fun command(pid: Int, script: String): String {
            val stop = "${find()}; for x in \$f; do x=\${x#/proc/}; kill \${x%/cmdline} 2>/dev/null; done"
            if (script.isBlank()) return "$stop; true"
            val b64 = java.util.Base64.getEncoder().encodeToString(script.toByteArray())
            return "$stop; setsid sh -c 'eval \"\$1\"' $NAME 'while [ -d /proc/$pid ]; do sleep 2; done; " +
                "echo $b64 | base64 -d | sh' </dev/null >/dev/null 2>&1 3>&- 4>&- 5>&- 6>&- 7>&- 8>&- 9>&- &"
        }
    }
}
