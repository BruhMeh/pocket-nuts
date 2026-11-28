package com.brumeh.ayaperf.shell

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BackendsStatus(
    val xsu: Boolean = false,
    val root: Boolean = false,
    val shizuku: ShizukuState = ShizukuState.NOT_INSTALLED,
    val checked: Boolean = false,
) {
    val hasRoot: Boolean get() = xsu || root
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
    val xsu = XsuShell()
    val root = RootShell()
    val shizuku = ShizukuShell(context.applicationContext)

    private val _status = MutableStateFlow(BackendsStatus())
    val status: StateFlow<BackendsStatus> = _status.asStateFlow()

    suspend fun refresh(): BackendsStatus {
        val s = BackendsStatus(
            xsu = xsu.isReady(),
            // Only probe su when there is no xsu, so Magisk does not pop a prompt for nothing.
            root = if (xsu.isReady()) false else root.isReady(),
            shizuku = run {
                shizuku.refreshState()
                shizuku.state.value
            },
            checked = true,
        )
        _status.value = s
        return s
    }

    suspend fun shellFor(privilege: Privilege): PrivilegedShell? {
        if (xsu.isReady()) return xsu
        if (root.isReady()) return root
        if (privilege == Privilege.SHELL && shizuku.isReady()) return shizuku
        return null
    }

    suspend fun exec(
        privilege: Privilege,
        command: String,
        timeoutMs: Long = PrivilegedShell.DEFAULT_TIMEOUT_MS,
    ): ShellResult {
        val shell = shellFor(privilege) ?: throw NoBackendException(privilege)
        return shell.exec(command, timeoutMs)
    }
}
