package com.brumeh.pocketnuts.shell

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A backend that runs a local binary taking the whole command as one argument. */
abstract class ProcessShell : PrivilegedShell {

    protected abstract fun argv(wrappedCommand: String): List<String>

    @Volatile private var ready: Boolean? = null

    protected open fun binaryPresent(): Boolean = true

    /** How long the first `id -u` may take. */
    protected open val probeTimeoutMs = 5_000L

    /**
     * Keep a refused probe (it answered without uid 0) until [forget]; a timeout is never kept. Off by
     * default: the user may grant root later, and right after boot some firmware still blocks xsu
     * until it relaxes SELinux a few seconds after unlock.
     */
    protected open val rememberFailure = false

    // One probe at a time: the app opening refreshes twice at once, which showed su's prompt twice.
    private val probeLock = Mutex()

    override suspend fun isReady(): Boolean {
        ready?.let { return it }
        if (!binaryPresent()) return false
        return probeLock.withLock {
            ready?.let { return@withLock it }
            val r = runCatching { exec("id -u", probeTimeoutMs) }.getOrNull()
            val ok = r != null && r.ok && r.output.trim() == "0"
            if (ok || (rememberFailure && r != null && !r.timedOut)) ready = ok
            ok
        }
    }

    /** Probe again on the next [isReady] after a remembered failure. */
    fun forget() {
        if (ready == false) ready = null
    }

    /** Root was refused after it worked (revoked): stop asking until [forget]. */
    protected fun refused() {
        if (rememberFailure) ready = false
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
     * xsu_conn_handler, Pocket DMG) and init restarted it, which also stops AyaWindow's fan control
     * for a moment. Anything longer than this goes through a script file.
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
    // Magisk 30 puts su in the first PATH dir (/product/bin); /debug_ramdisk may not be visible to
    // apps, so the fixed list alone could miss it.
    override fun binaryPresent() =
        (System.getenv("PATH").orEmpty().split(':').filter { it.isNotEmpty() } + listOf("/sbin", "/debug_ramdisk"))
            .any { File(it, "su").exists() }

    override fun argv(wrappedCommand: String) = listOf("su", "-c", wrappedCommand)

    // Magisk shows a toast for every su call, granted or denied: one su for all commands.
    private val session = ShellSession({ ProcessBuilder("su").redirectErrorStream(true).start() }, ::refused)

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult =
        withContext(Dispatchers.IO) { session.exec(command, timeoutMs) }

    // The first call blocks on Magisk's grant prompt, which can take longer than 5 s to answer.
    override val probeTimeoutMs = 15_000L

    // Each su call after a deny shows Magisk's "denied" toast, and each one before an answer a prompt.
    override val rememberFailure = true
}
