package com.brumeh.pocketnuts.shell

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.brumeh.pocketnuts.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.lang.reflect.Method

enum class ShizukuState(@StringRes val labelRes: Int) {
    NOT_INSTALLED(R.string.shizuku_not_installed),
    NOT_RUNNING(R.string.shizuku_not_running),
    NO_PERMISSION(R.string.shizuku_no_permission),
    READY(R.string.shizuku_ready),
}

/**
 * Runs commands through Shizuku's `newProcess`: the Shizuku server (uid shell, or root when it was
 * started as root) spawns `sh -c` and pipes it back to us.
 *
 * Why not a Shizuku user service: Shizuku 13.6 builds the caller's Application inside the service
 * process, and on the Konkr Pocket Advance (MediaTek, Android 12) LoadedApk.makeApplication throws
 * a NullPointerException, so the service never starts. `newProcess` is hidden in the API since
 * v13 but still served by the Shizuku server, so it is called by reflection.
 */
class ShizukuShell(private val context: Context) : PrivilegedShell {
    override val kind = BackendKind.SHIZUKU

    private val _state = MutableStateFlow(computeState())
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val newProcess: Method by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
    }

    init {
        Shizuku.addBinderReceivedListenerSticky { refreshState() }
        Shizuku.addBinderDeadListener {
            ytsuRoot = null
            refreshState()
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> refreshState() }
    }

    fun refreshState() {
        _state.value = computeState()
    }

    private fun computeState(): ShizukuState {
        val installed = runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        }.isSuccess
        if (!installed) return ShizukuState.NOT_INSTALLED
        if (!Shizuku.pingBinder()) return ShizukuState.NOT_RUNNING
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return if (granted) ShizukuState.READY else ShizukuState.NO_PERMISSION
    }

    /** Shows Shizuku's own permission dialog. */
    fun requestPermission() {
        if (Shizuku.pingBinder() && !Shizuku.shouldShowRequestPermissionRationale()) {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        }
    }

    override suspend fun isReady(): Boolean {
        refreshState()
        return _state.value == ShizukuState.READY
    }

    /**
     * Shizuku's commands run as root: the server was started as root (AYANEO's "start Shizuku as
     * root"), or the firmware ships `ytsu` (Konkr Pocket Block), AOSP's su renamed, which only lets
     * uid shell and root switch to root.
     */
    suspend fun isRoot(): Boolean {
        if (runCatching { Shizuku.pingBinder() && Shizuku.getUid() == 0 }.getOrDefault(false)) return true
        return hasYtsu()
    }

    private val ytsu = java.io.File(YTSU)
    @Volatile private var ytsuRoot: Boolean? = null

    /** On disk: ytsu can only be tried while Shizuku runs, and the way around it is shown while it does not. */
    private val prefs = context.getSharedPreferences("shell", Context.MODE_PRIVATE)

    /** The firmware ships `ytsu`, and it did not fail the last time it was tried: Shizuku is all that root needs. */
    val rootsByYtsu: Boolean get() = ytsu.exists() && !prefs.getBoolean(KEY_YTSU_FAILED, false)

    private suspend fun hasYtsu(): Boolean {
        ytsuRoot?.let { return it }
        if (!ytsu.exists() || !isReady()) return false
        val r = run(ytsuArgv("id -u"), 5_000)
        val root = r.output.trim() == "0"
        // A slow answer, or Shizuku stopping meanwhile, says nothing about ytsu.
        if (root || (!r.timedOut && isReady())) prefs.edit { putBoolean(KEY_YTSU_FAILED, !root) }
        return root.also { ytsuRoot = it }
    }

    /**
     * ytsu sets only the effective uid (real uid stays 2000) and grants no capabilities. Plain
     * `sh -c` then drops back to shell, so `-p` keeps euid 0: enough for root-owned files and for
     * binder calls checked by uid (SurfaceFlinger), not for files owned by system (cpufreq).
     */
    private fun ytsuArgv(script: String) = arrayOf(YTSU, "0", "sh", "-p", "-c", script)

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult {
        if (!isReady()) throw NoBackendException(Privilege.SHELL)
        val marker = CommandWrapper.newMarker()
        val wrapped = CommandWrapper.wrap(command, marker)
        val argv = if (hasYtsu()) ytsuArgv(wrapped) else arrayOf("sh", "-c", wrapped)
        val raw = run(argv, timeoutMs)
        return if (raw.exitCode == -1) raw else CommandWrapper.result(raw.output, marker, raw.timedOut)
    }

    /** A long-lived process as Shizuku's uid (shell, or root), stdin and stdout piped to us; null without Shizuku. */
    fun spawn(argv: Array<String>): Process? = runCatching {
        if (_state.value != ShizukuState.READY) return null
        newProcess.invoke(null, argv, null, null) as Process
    }.getOrNull()

    /** Spawns [argv] in the Shizuku server; exitCode -1 only when Shizuku itself failed. */
    private suspend fun run(argv: Array<String>, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        runCatching {
            val process = newProcess.invoke(null, argv, null, null) as Process
            val raw = ProcessRunner.run(process, timeoutMs)
            ShellResult(0, raw.stdout, raw.timedOut)
        }.getOrElse { e ->
            ShellResult(-1, "Shizuku: ${(e.cause ?: e).message}")
        }
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val YTSU = "/system/bin/ytsu"
        private const val KEY_YTSU_FAILED = "ytsu_failed"
        private const val PERMISSION_REQUEST_CODE = 4210
    }
}
