package com.brumeh.pocketnuts.shell

import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

/** Blocking helper shared by the local backends and the Shizuku remote process. */
object ProcessRunner {

    data class Raw(val stdout: String, val timedOut: Boolean)

    fun run(argv: List<String>, timeoutMs: Long): Raw =
        run(ProcessBuilder(argv).redirectErrorStream(true).start(), timeoutMs)

    /**
     * Reads stdout and drains stderr on separate threads so a chatty command cannot block on a full
     * pipe. Commands are wrapped with `2>&1`, so stderr is normally empty.
     */
    fun run(process: Process, timeoutMs: Long): Raw {
        runCatching { process.outputStream.close() }
        val buffer = ByteArrayOutputStream()
        val reader = thread(name = "proc-out", isDaemon = true) {
            runCatching { process.inputStream.use { it.copyTo(buffer) } }
        }
        val drain = thread(name = "proc-err", isDaemon = true) {
            runCatching { process.errorStream.use { it.copyTo(ByteArrayOutputStream()) } }
        }
        // Plain waitFor() on a thread: Shizuku's remote process throws "process hasn't exited" from
        // exitValue(), which breaks the polling done by Process.waitFor(timeout, unit).
        var finished = false
        val waiter = thread(name = "proc-wait", isDaemon = true) {
            runCatching { process.waitFor() }
            finished = true
        }
        waiter.join(timeoutMs)
        if (!finished) runCatching { process.destroy() }
        reader.join(2_000)
        drain.join(500)
        return Raw(buffer.toString(Charsets.UTF_8.name()), timedOut = !finished)
    }
}
