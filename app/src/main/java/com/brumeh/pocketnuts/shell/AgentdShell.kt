package com.brumeh.pocketnuts.shell

import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.SocketTimeoutException

/**
 * AYANEO's root daemon on the Pocket MICRO 2 (`/system/bin/root_daemon`, "add for root shell" in its
 * init.rc): it takes one command per connection on the `agentd` socket, runs it with popen as root
 * (`u:r:root_daemon:s0`) and writes back stdout. No exit code, so [CommandWrapper] adds one.
 */
class AgentdShell(cacheDir: File) : PrivilegedShell {
    override val kind = BackendKind.AGENTD

    @Volatile private var ready: Boolean? = null
    private val scriptDir = File(cacheDir, "agentd")

    override suspend fun isReady(): Boolean {
        ready?.let { return it }
        if (!File(SOCKET).exists()) return false.also { ready = false }
        // Do not cache a failure: the daemon starts only after boot completes.
        val ok = runCatching { exec("id -u", 5_000) }.map { it.ok && it.output.trim() == "0" }.getOrDefault(false)
        if (ok) ready = true
        return ok
    }

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        // The daemon reads the command once into a 1 KB buffer: longer ones go through a file.
        var script: File? = null
        val toRun = if (command.length > MAX_INLINE) {
            scriptDir.mkdirs()
            script = File.createTempFile("cmd-", ".sh", scriptDir).apply { writeText(command) }
            "sh ${script.absolutePath}"
        } else {
            command
        }
        try {
            val marker = CommandWrapper.newMarker()
            val (raw, timedOut) = talk(CommandWrapper.wrap(toRun, marker), timeoutMs)
            CommandWrapper.result(raw, marker, timedOut)
        } finally {
            script?.delete()
        }
    }

    /** One connection: send the command, read until the daemon closes it. */
    private fun talk(command: String, timeoutMs: Long): Pair<String, Boolean> = LocalSocket().use { s ->
        s.connect(LocalSocketAddress(SOCKET, LocalSocketAddress.Namespace.FILESYSTEM))
        s.soTimeout = timeoutMs.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
        s.outputStream.write(command.toByteArray())
        s.outputStream.flush()
        val out = ByteArrayOutputStream()
        val timedOut = try {
            s.inputStream.copyTo(out)
            false
        } catch (_: SocketTimeoutException) {
            true
        }
        out.toString(Charsets.UTF_8.name()) to timedOut
    }

    companion object {
        const val SOCKET = "/dev/socket/agentd"

        /** Below the daemon's 1024-byte read, with room for [CommandWrapper]'s additions. */
        private const val MAX_INLINE = 900
    }
}
