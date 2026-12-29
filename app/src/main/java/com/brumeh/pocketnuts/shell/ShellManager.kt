package com.brumeh.pocketnuts.shell

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BackendsStatus(
    val xsu: Boolean = false,
    /** AYANEO's root daemon socket (Pocket MICRO 2). */
    val agentd: Boolean = false,
    /** The firmware has AYANEO's root daemon but it stopped; it only starts again after a reboot. */
    val agentdStopped: Boolean = false,
    val root: Boolean = false,
    val shizuku: ShizukuState = ShizukuState.NOT_INSTALLED,
    /** Shizuku was started as root, so it grants ROOT-level commands too. */
    val shizukuRoot: Boolean = false,
    /** Shizuku is all that root needs here: see [ShizukuShell.rootsByYtsu]. */
    val ytsu: Boolean = false,
    val checked: Boolean = false,
) {
    val hasRoot: Boolean get() = xsu || agentd || root || shizukuRoot
    val hasShell: Boolean get() = hasRoot || shizuku == ShizukuState.READY

    fun supports(privilege: Privilege): Boolean = when (privilege) {
        Privilege.ROOT -> hasRoot
        Privilege.SHELL -> hasShell
    }
}

/**
 * Picks the backend for each command. Root backends (xsu first, then su) are preferred for
 * everything because they survive reboots; Shizuku covers SHELL-level commands when there is no root.
 */
class ShellManager(context: Context) {
    val xsu = XsuShell(context.cacheDir)
    val agentd = AgentdShell(context.applicationContext)
    val root = RootShell()
    val shizuku = ShizukuShell(context.applicationContext)

    private val _status = MutableStateFlow(BackendsStatus())
    val status: StateFlow<BackendsStatus> = _status.asStateFlow()

    /**
     * For reads uid shell can do too: root when there is root, else Shizuku. Not AYANEO's root daemon
     * when Shizuku runs: it returns at most 1023 bytes, and SurfaceFlinger may not write to it.
     */
    val readPrivilege: Privilege get() = _status.value.let { s ->
        // Not keyed on s.agentd: a slow probe can mark it unavailable while shellFor still picks it.
        if (s.hasRoot && !(s.shizuku == ShizukuState.READY && !s.xsu && !s.root)) Privilege.ROOT else Privilege.SHELL
    }

    /** [askRoot]: ask su again after it was denied; only for the user's explicit refresh. */
    suspend fun refresh(askRoot: Boolean = false): BackendsStatus {
        if (askRoot) root.forget()
        val x = xsu.isReady()
        val a = !x && agentd.isReady()
        val s = BackendsStatus(
            xsu = x,
            agentd = a,
            agentdStopped = !x && !a && agentd.present(),
            // Only probe su without AYANEO's root, so Magisk does not pop a prompt for nothing.
            root = if (x || a) false else root.isReady(),
            shizuku = run {
                shizuku.refreshState()
                shizuku.state.value
            },
            shizukuRoot = shizuku.isReady() && shizuku.isRoot(),
            // After isRoot, which tries it.
            ytsu = shizuku.rootsByYtsu,
            checked = true,
        )
        _status.value = s
        return s
    }

    suspend fun shellFor(privilege: Privilege): PrivilegedShell? {
        if (xsu.isReady()) return xsu
        // Same 1023-byte limit: SHELL work (frame counts, reports) goes to Shizuku when it runs.
        if (agentd.isReady()) return if (privilege == Privilege.SHELL && shizuku.isReady()) shizuku else agentd
        if (root.isReady()) return root
        // A root-started Shizuku (AYANEO's option) covers ROOT work too.
        if (shizuku.isReady() && (privilege == Privilege.SHELL || shizuku.isRoot())) return shizuku
        return null
    }

    suspend fun exec(
        privilege: Privilege,
        command: String,
        timeoutMs: Long = PrivilegedShell.DEFAULT_TIMEOUT_MS,
    ): ShellResult {
        val shell = shellFor(privilege) ?: throw NoBackendException(privilege)
        val result = shell.exec(command, timeoutMs)
        if (!result.ok) {
            Log.w(
                TAG,
                "${shell.kind} rc=${result.exitCode} timedOut=${result.timedOut} " +
                    "cmd=${command.take(120).replace('\n', ' ')} out=${result.output.take(500)}",
            )
        }
        return result
    }

    companion object {
        private const val TAG = "PocketNutsShell"
    }
}
