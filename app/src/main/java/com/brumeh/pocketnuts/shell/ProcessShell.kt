package com.brumeh.pocketnuts.shell

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A backend that runs a local binary taking the whole command as one argument. */
abstract class ProcessShell : PrivilegedShell {

    protected abstract fun argv(wrappedCommand: String): List<String>

    @Volatile private var ready: Boolean? = null

    protected open fun binaryPresent(): Boolean = true

    override suspend fun isReady(): Boolean {
        ready?.let { return it }
        if (!binaryPresent()) return false.also { ready = false }
        // Do not cache a failure: the user may grant root later.
        val ok = runCatching { exec("id -u", 5_000) }
            .map { it.ok && it.output.trim() == "0" }
            .getOrDefault(false)
        if (ok) ready = true
        return ok
    }

    /** Longest command passed inline; longer ones go through a script file. Null = no limit. */
    protected open val maxInlineLength: Int? = null

    /** Where long commands are written; must be readable by the privileged side. */
    protected open val scriptDir: File? = null

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult =
        withContext(Dispatchers.IO) {
            val limit = maxInlineLength
            val dir = scriptDir
            var script: File? = null
            val toRun = if (limit != null && dir != null && command.length > limit) {
                dir.mkdirs()
                script = File.createTempFile("cmd-", ".sh", dir).apply { writeText(command) }
                "sh ${script.absolutePath}"
            } else {
                command
            }
            try {
                val marker = CommandWrapper.newMarker()
                val raw = ProcessRunner.run(argv(CommandWrapper.wrap(toRun, marker)), timeoutMs)
                CommandWrapper.result(raw.stdout, marker, raw.timedOut)
            } finally {
                script?.delete()
            }
        }
}

/**
 * AYANEO's root helper: `/product/bin/xsu "<cmd>"` forwards the command to the `xsud` daemon,
 * which runs it as root (`u:r:xsud:s0`). The daemon kills the command when the client exits, so
 * the call blocks until the command ends.
 */
class XsuShell(cacheDir: File) : ProcessShell() {
    override val kind = BackendKind.XSU
    override fun binaryPresent() = File(XSU_PATH).canExecute() && File(XSUD_SOCKET).exists()
    override fun argv(wrappedCommand: String) = listOf(XSU_PATH, wrappedCommand)

    /**
     * Long payloads crash xsud: a ~1.5 KB multi-line script made it abort (SIGABRT in
     * xsu_conn_handler, Pocket DMG 29/11/2026) and init restarted it, which also stops AyaWindow's
     * fan control for a moment. Earlier tests saw 2030–3000 bytes "return nothing", likely the
     * same crash. Anything longer than this goes through a script file.
     */
    override val maxInlineLength = 800
    override val scriptDir = File(cacheDir, "xsu")

    companion object {
        const val XSU_PATH = "/product/bin/xsu"
        const val XSUD_SOCKET = "/dev/socket/xsud"
    }
}

/** Magisk / KernelSU style `su`. Rare on these handhelds, but free to support. */
class RootShell : ProcessShell() {
    override val kind = BackendKind.ROOT
    override fun binaryPresent() =
        listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su")
            .any { File(it).exists() }

    override fun argv(wrappedCommand: String) = listOf("su", "-c", wrappedCommand)
}
