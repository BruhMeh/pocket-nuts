package com.brumeh.ayaperf.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.annotation.StringRes
import com.brumeh.ayaperf.BuildConfig
import com.brumeh.ayaperf.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

enum class ShizukuState(@StringRes val labelRes: Int) {
    NOT_INSTALLED(R.string.shizuku_not_installed),
    NOT_RUNNING(R.string.shizuku_not_running),
    NO_PERMISSION(R.string.shizuku_no_permission),
    READY(R.string.shizuku_ready),
}

class ShizukuShell(private val context: Context) : PrivilegedShell {
    override val kind = BackendKind.SHIZUKU

    private val _state = MutableStateFlow(computeState())
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val bindMutex = Mutex()
    @Volatile private var service: IShellService? = null

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, ShellUserService::class.java.name),
    )
        .daemon(false)
        .processNameSuffix("shell")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = binder?.takeIf { it.pingBinder() }?.let(IShellService.Stub::asInterface)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    init {
        Shizuku.addBinderReceivedListenerSticky { refreshState() }
        Shizuku.addBinderDeadListener {
            service = null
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

    private suspend fun bind(): IShellService? = bindMutex.withLock {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { cont ->
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        connection.onServiceConnected(name, binder)
                        if (cont.isActive) cont.resume(service)
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        connection.onServiceDisconnected(name)
                    }
                }
                Shizuku.bindUserService(userServiceArgs, conn)
            }
        }
    }

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult {
        if (!isReady()) throw NoBackendException(Privilege.SHELL)
        val svc = bind() ?: return ShellResult(-1, "Shizuku: could not start the user service")
        val marker = CommandWrapper.newMarker()
        val raw = withContext(Dispatchers.IO) {
            runCatching { svc.exec(CommandWrapper.wrap(command, marker), timeoutMs) }
        }
        return raw.fold(
            onSuccess = { CommandWrapper.result(it, marker, timedOut = false) },
            onFailure = {
                service = null
                ShellResult(-1, "Shizuku: ${it.message}")
            },
        )
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val PERMISSION_REQUEST_CODE = 4210
    }
}
