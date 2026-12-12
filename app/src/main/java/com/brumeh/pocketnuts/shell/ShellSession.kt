package com.brumeh.pocketnuts.shell

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One long-lived shell process that runs commands one after another over stdin. Each command is
 * wrapped with [CommandWrapper] and its output read up to the marker line. The process is started
 * again on the next command if it died, and killed when a command times out.
 */
class ShellSession(private val start: () -> Process) {
    private class Running(val process: Process, val lines: LinkedBlockingQueue<String>)

    private var running: Running? = null

    @Synchronized
    fun exec(command: String, timeoutMs: Long): ShellResult {
        val r = running?.takeIf { it.process.isAlive } ?: open().also { running = it }
        val marker = CommandWrapper.newMarker()
        // stdin from /dev/null: a command reading stdin would swallow the commands after it.
        val sent = runCatching {
            r.process.outputStream.apply {
                write("{ ${CommandWrapper.wrap(command, marker)}\n} </dev/null\n".toByteArray())
                flush()
            }
        }.isSuccess
        val out = StringBuilder()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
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
        // The shell ended (su denied, `exit`, killed): open a new one next time.
        close(r)
        return ShellResult(exitCode = -1, output = out.toString().trimEnd())
    }

    @Synchronized
    fun close() {
        running?.let(::close)
    }

    private fun open(): Running {
        val p = start()
        val q = LinkedBlockingQueue<String>()
        thread(name = "shell-session", isDaemon = true) {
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
