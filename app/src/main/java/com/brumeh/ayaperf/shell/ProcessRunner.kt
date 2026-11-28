package com.brumeh.ayaperf.shell

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Blocking helper shared by the in-app backends and the Shizuku user service. */
object ProcessRunner {

    data class Raw(val stdout: String, val timedOut: Boolean)

    fun run(argv: List<String>, timeoutMs: Long): Raw {
        val process = ProcessBuilder(argv).redirectErrorStream(true).start()
        process.outputStream.close()
        val buffer = ByteArrayOutputStream()
        // Read on a separate thread so a chatty command cannot block on a full pipe.
        val reader = thread(name = "proc-reader", isDaemon = true) {
            process.inputStream.use { it.copyTo(buffer) }
        }
        val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) process.destroyForcibly()
        reader.join(2_000)
        val text = synchronized(buffer) { buffer.toString(Charsets.UTF_8.name()) }
        return Raw(text, timedOut = !finished)
    }
}
