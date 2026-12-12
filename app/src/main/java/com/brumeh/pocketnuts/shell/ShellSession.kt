package com.brumeh.pocketnuts.shell

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One long-lived shell process that runs commands one after another over stdin. Each command runs
 * in a subshell, so `cd`, `set -e`, `exec` or `exit` do not carry over, and its output is read up
 * to an exit-code marker. The process is started again on the next command if it died, and killed
 * when a command times out. [onRefused] is called when a newly started shell ends before running
 * anything (su denied).
 */
class ShellSession(private val start: () -> Process, private val onRefused: () -> Unit = {}) {
    private class Running(val process: Process, val lines: LinkedBlockingQueue<String>)

    private var running: Running? = null

    // Commands run one at a time: a long one (a debloat) holds up the clock loop until it ends.
    @Synchronized
    fun exec(command: String, timeoutMs: Long): ShellResult {
        val reused = running?.takeIf { it.process.isAlive }
        val r = reused ?: open().also { running = it }
        val marker = CommandWrapper.newMarker()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        // stdin from /dev/null: a command reading stdin would swallow the commands after it.
        val payload = "( $command\n) </dev/null 2>&1; __aya_rc=\$?; echo; echo $marker\$__aya_rc\n".toByteArray()
        // A shell waiting on su's prompt does not read stdin, so a write can block: keep it under the timeout.
        var sent = false
        val writer = thread(name = "shell-session-in", isDaemon = true) {
            sent = runCatching { r.process.outputStream.apply { write(payload); flush() } }.isSuccess
        }
        writer.join(timeoutMs)
        if (writer.isAlive) {
            close(r)
            return ShellResult(exitCode = -1, output = "", timedOut = true)
        }
        val out = StringBuilder()
        while (sent) {
            val left = deadline - System.nanoTime()
            val line = if (left > 0) r.lines.poll(left, TimeUnit.NANOSECONDS) else null
            if (line == null) {
                close(r)
                return CommandWrapper.result(out.toString(), marker, timedOut = true)
            }
            if (line === EOF) break
            out.append(line).append('\n')
            if (line.startsWith(marker)) return CommandWrapper.result(out.toString(), marker, timedOut = false)
        }
        // The shell ended: open a new one next time. A new one that ended at once was refused.
        close(r)
        if (reused == null) onRefused()
        return ShellResult(exitCode = -1, output = out.toString().trimEnd())
    }

    @Synchronized
    fun close() {
        running?.let(::close)
    }

    private fun open(): Running {
        val p = start()
        val q = LinkedBlockingQueue<String>()
        thread(name = "shell-session-out", isDaemon = true) {
            runCatching { p.inputStream.bufferedReader().forEachLine { q.put(it) } }
            q.put(EOF)
        }
        return Running(p, q)
    }

    private fun close(r: Running) {
        runCatching { r.process.outputStream.close() }
        runCatching { r.process.destroy() }
        if (running === r) running = null
    }

    private companion object {
        /** Put by the reader when the output ends; compared by identity. */
        val EOF = String(charArrayOf('\u0000'))
    }
}
