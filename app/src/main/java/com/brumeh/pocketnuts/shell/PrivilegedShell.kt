package com.brumeh.pocketnuts.shell

/** What a command needs to run. */
enum class Privilege {
    /** uid shell is enough: pm, cmd appops, settings, device_config, dumpsys… */
    SHELL,

    /** Needs root: sysfs (cpufreq, kgsl), setprop of sys.* / persist.* … */
    ROOT,
}

enum class BackendKind(val label: String, val privilege: Privilege) {
    XSU("Ayaneo xsu", Privilege.ROOT),
    AGENTD("Ayaneo root daemon", Privilege.ROOT),
    ROOT("Root (su)", Privilege.ROOT),
    SHIZUKU("Shizuku", Privilege.SHELL),
}

data class ShellResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
) {
    val ok: Boolean get() = exitCode == 0 && !timedOut
}

class NoBackendException(val required: Privilege) :
    IllegalStateException("No backend available for privilege $required")

interface PrivilegedShell {
    val kind: BackendKind

    /** Checks that the backend can run commands right now (cheap, safe to call often). */
    suspend fun isReady(): Boolean

    suspend fun exec(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): ShellResult

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
    }
}
