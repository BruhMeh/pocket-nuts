package com.brumeh.pocketnuts.shell

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume

/**
 * AYANEO's root daemon on the Pocket MICRO 2 (`/system/bin/root_daemon` on the `agentd` socket, runs
 * each command as root), reached the way AYANEO Home reaches it: through the exported
 * `com.seevision.devicesdk` service, whose "root" service (`IRootCommandManager.sendCommand`) writes
 * the command to the socket and returns its stdout.
 *
 * Why not the socket itself: right after boot the MICRO 2 runs SELinux Enforcing and only system apps
 * may connect, and the daemon dies (until a reboot) when its caller hangs up mid-command, as Pocket
 * Nuts did when an in-app update killed it. Through the service, the caller is a system app that
 * stays alive.
 */
class AgentdShell(private val context: Context) : PrivilegedShell {
    override val kind = BackendKind.AGENTD

    private val lock = Mutex()
    @Volatile private var root: IBinder? = null
    @Volatile private var ready = false
    private var connection: ServiceConnection? = null
    private val dir = File(context.cacheDir, "agentd")
    private val calls = Executors.newCachedThreadPool()

    /** The firmware ships AYANEO's root service (whether or not it is running). */
    fun present(): Boolean = File(SOCKET_BINARY).exists() &&
        runCatching { context.packageManager.getPackageInfo(SDK_PACKAGE, 0) }.isSuccess

    override suspend fun isReady(): Boolean {
        if (ready && root?.isBinderAlive == true) return true
        if (!present()) return false
        // Do not cache a failure: the daemon starts only after boot completes.
        ready = runCatching { exec("id -u", 5_000) }.map { it.ok && it.output.trim() == "0" }.getOrDefault(false)
        return ready
    }

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        val binder = rootBinder() ?: return@withContext ShellResult(-1, "AYANEO root service unavailable")
        // The daemon reads the command once into a 1 KB buffer: longer ones go through a file.
        var script: File? = null
        val toRun = if (command.length > MAX_INLINE) {
            dir.mkdirs()
            script = File.createTempFile("cmd-", ".sh", dir).apply { writeText(command) }
            "sh ${script.absolutePath}"
        } else {
            command
        }
        // It also returns at most 1023 bytes of output, so the output goes to a file read back in pieces.
        val out = AgentdSpool.path(CommandWrapper.newMarker())
        try {
            val first = call(binder, AgentdSpool.run(toRun, out), timeoutMs)
            // The call goes on in the service; the script is left for it.
            if (first.timedOut) script = null
            val (size, inline) = AgentdSpool.head(first.output) ?: return@withContext first
            val text = inline ?: buildString {
                for (i in 0 until AgentdSpool.chunks(size)) {
                    val piece = call(binder, AgentdSpool.chunk(out, i), CHUNK_TIMEOUT_MS)
                    if (!piece.ok) return@withContext ShellResult(-1, "AYANEO root service: output lost after ${length} bytes")
                    append(AgentdSpool.unchunk(piece.output))
                }
                call(binder, "rm -f $out", CHUNK_TIMEOUT_MS)
            }.removeSuffix("\n")
            first.copy(output = text)
        } finally {
            script?.delete()
        }
    }

    /** One daemon call, its exit code read from [CommandWrapper]'s marker. */
    private fun call(binder: IBinder, command: String, timeoutMs: Long): ShellResult {
        val marker = CommandWrapper.newMarker()
        val call = calls.submit<String> { sendCommand(binder, CommandWrapper.wrap(command, marker)) }
        return try {
            CommandWrapper.result(call.get(timeoutMs, TimeUnit.MILLISECONDS), marker, timedOut = false)
        } catch (_: TimeoutException) {
            ShellResult(-1, "", timedOut = true)
        } catch (e: Exception) {
            root = null
            ShellResult(-1, "AYANEO root service: ${(e.cause ?: e).message}")
        }
    }

    private fun sendCommand(binder: IBinder, command: String): String {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(ROOT_DESCRIPTOR)
            data.writeString(command)
            binder.transact(TRANSACTION_SEND_COMMAND, data, reply, 0)
            reply.readException()
            return reply.readString().orEmpty()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    /** Binds the service once and asks it for its "root" service. */
    private suspend fun rootBinder(): IBinder? = lock.withLock {
        root?.takeIf { it.isBinderAlive }?.let { return it }
        connection?.let { runCatching { context.unbindService(it) } }
        connection = null
        val manager = withTimeoutOrNull(BIND_TIMEOUT_MS) {
            suspendCancellableCoroutine<IBinder?> { cont ->
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        if (cont.isActive) cont.resume(service)
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        root = null
                    }

                    override fun onNullBinding(name: ComponentName?) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
                connection = conn
                val bound = runCatching {
                    context.bindService(Intent(SDK_ACTION).setPackage(SDK_PACKAGE), conn, Context.BIND_AUTO_CREATE)
                }.getOrDefault(false)
                if (!bound && cont.isActive) cont.resume(null)
            }
        } ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        root = try {
            data.writeInterfaceToken(MANAGER_DESCRIPTOR)
            data.writeString("root")
            manager.transact(TRANSACTION_FIND_SERVICE, data, reply, 0)
            reply.readException()
            reply.readStrongBinder()
        } catch (_: Exception) {
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
        root
    }

    companion object {
        private const val SOCKET_BINARY = "/system/bin/root_daemon"
        private const val SDK_PACKAGE = "com.seevision.devicesdk"
        private const val SDK_ACTION = "com.seevision.intent.action.DEVICE_SERVIE_MAIN"
        private const val MANAGER_DESCRIPTOR = "com.seevision.devicesdk.IDevicesServiceManager"
        private const val ROOT_DESCRIPTOR = "com.seevision.devicesdk.IRootCommandManager"
        private const val TRANSACTION_FIND_SERVICE = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val TRANSACTION_SEND_COMMAND = IBinder.FIRST_CALL_TRANSACTION
        private const val BIND_TIMEOUT_MS = 5_000L

        /** Below the daemon's 1024-byte read, with room for [AgentdSpool] and [CommandWrapper]'s additions. */
        const val MAX_INLINE = 600
        private const val CHUNK_TIMEOUT_MS = 10_000L
    }
}

/**
 * Output longer than the root daemon returns (1023 bytes): the command writes it to a file, the
 * same call prints its size and, when it fits, the output itself; longer output is read back in
 * [CHUNK]-byte pieces. Pure, so the scripts can be checked without a device.
 */
object AgentdSpool {
    /** Fits a daemon reply with the marker, `n=` line and sentinel around it. */
    const val CHUNK = 900

    /** In /data/local/tmp: the daemon writes it and reads it back; the app never opens it. */
    fun path(marker: String) = "/data/local/tmp/pocketnuts-" + marker.filter(Char::isLetterOrDigit).takeLast(16) + ".out"

    /** Runs [command] into [out], prints `n=<size>` and, up to [CHUNK] bytes, the output; keeps the command's exit code. */
    fun run(command: String, out: String) =
        "__o=$out; { $command\n} > \$__o 2>&1; __r=\$?; __n=\$(wc -c < \$__o); echo n=\$__n; " +
            "if [ \$__n -le $CHUNK ]; then cat \$__o; rm -f \$__o; fi; (exit \$__r)"

    /** The size and, when it was printed, the output; null when the reply is not [run]'s. */
    fun head(output: String): Pair<Int, String?>? {
        val first = output.substringBefore('\n')
        val size = first.removePrefix("n=").takeIf { first.startsWith("n=") }?.trim()?.toIntOrNull() ?: return null
        return size to if (size <= CHUNK) output.substringAfter('\n', "") else null
    }

    fun chunks(size: Int) = (size + CHUNK - 1) / CHUNK

    /** Piece [i] of [out]; the trailing dot keeps a newline at its end from being trimmed with the wrapper's. */
    fun chunk(out: String, i: Int) = "dd if=$out bs=$CHUNK skip=$i count=1 2>/dev/null; echo ."

    // shortcut: pieces are joined as text, so a multi-byte character split at a piece boundary is garbled; outputs read this way are ASCII (pm, sysfs).
    fun unchunk(output: String) = output.removeSuffix(".")
}
