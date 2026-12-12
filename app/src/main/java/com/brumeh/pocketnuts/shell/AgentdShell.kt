package com.brumeh.pocketnuts.shell

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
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
    /**
     * One command at a time: the daemon runs them in turn anyway, and overlapping calls through the
     * service got each other's output (the Debloat read came back with the clock loop's).
     */
    private val serial = Mutex()
    @Volatile private var root: IBinder? = null
    @Volatile private var ready = false
    private var connection: ServiceConnection? = null
    private val dir = File(context.cacheDir, "agentd")
    private val calls = Executors.newCachedThreadPool()
    /** Cleared once the daemon could not write the output file (see [AgentdSpool]), tried again after [SPOOL_RETRY_MS]. */
    @Volatile private var spool = true
    @Volatile private var spoolOffAt = 0L
    @Volatile private var swept = false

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
        // Off for good, every longer read came back cut for the rest of the process (Tweaks, the 2 s clock read).
        if (!spool && SystemClock.elapsedRealtime() - spoolOffAt > SPOOL_RETRY_MS) spool = true
        serial.withLock {
        if (spool && !swept) {
            swept = true
            call(binder, AgentdSpool.SWEEP, 5_000)
        }
        try {
            val (result, spoolWorks) = AgentdSpool.exec(toRun, AgentdSpool.path(CommandWrapper.newMarker()), timeoutMs, spool) { cmd, t ->
                call(binder, cmd, t)
            }
            if (spool && !spoolWorks) {
                spoolOffAt = SystemClock.elapsedRealtime()
                Log.w(TAG, "output spool off: the daemon could not write ${AgentdSpool.DIR}")
            }
            spool = spoolWorks
            // The call goes on in the service; the script is left for it.
            if (result.timedOut) script = null
            result
        } finally {
            script?.delete()
        }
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
        private const val SPOOL_RETRY_MS = 5 * 60_000L
        private const val TAG = "PocketNutsShell"

        /** Below the daemon's 1024-byte read, with room for [AgentdSpool] and [CommandWrapper]'s additions. */
        const val MAX_INLINE = 600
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

    const val DIR = "/data/local/tmp"

    /** In [DIR]: the daemon writes it and reads it back; the app never opens it. */
    fun path(marker: String) = "$DIR/pocketnuts-" + marker.filter(Char::isLetterOrDigit).takeLast(16) + ".out"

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

    /** Files left by an earlier process (a timed-out command keeps writing its own): older than 10 minutes. */
    const val SWEEP = "find /data/local/tmp -maxdepth 1 -name 'pocketnuts-*.out' -mmin +10 -delete 2>/dev/null; true"

    /**
     * Runs [command] through [call] (one daemon call: command, timeout), spooled to [out] while
     * [spool]. Returns the result and whether spooling still works. A first reply with a size line
     * that is not its first line may mean the daemon could not write the file: then the redirect
     * failed, so the command did not run, and it runs once the plain way (output up to 1023 bytes, as
     * before), as will later commands. Only a failed write test says so: a stray reply (seen on the
     * MICRO 2 after long Debloat runs) turned spooling off and cut every later read; then this one
     * call fails and spooling stays on.
     */
    fun exec(command: String, out: String, timeoutMs: Long, spool: Boolean, call: (String, Long) -> ShellResult): Pair<ShellResult, Boolean> {
        if (!spool) return call(command, timeoutMs) to false
        val first = call(run(command, out), timeoutMs)
        if (first.timedOut) return first to true
        val (size, inline) = head(first.output) ?: return if (first.output.lineSequence().any { it.startsWith("n=") }) {
            // A size line, but not ours as the first line: test whether the daemon can write the file.
            if (canWrite(out, call)) ShellResult(-1, first.output) to true else call(command, timeoutMs) to false
        } else {
            // The daemon or its service failed before running anything: nothing says spooling is the cause.
            first to true
        }
        val joined = inline ?: buildString {
            for (i in 0 until chunks(size)) {
                val piece = call(chunk(out, i), CHUNK_TIMEOUT_MS)
                if (!piece.ok) {
                    call("rm -f $out", CHUNK_TIMEOUT_MS)
                    return ShellResult(-1, "AYANEO root service: output lost after $length bytes") to true
                }
                append(unchunk(piece.output))
            }
            call("rm -f $out", CHUNK_TIMEOUT_MS)
        }
        // Another command's output (another app's call through the same service) is not this file's size.
        if (!matches(joined, size)) {
            // This command's own file was never read: it would stay in /data/local/tmp until the next sweep.
            call("rm -f $out", CHUNK_TIMEOUT_MS)
            return ShellResult(-1, "AYANEO root service: the reply was not this command's") to true
        }
        return first.copy(output = joined.removeSuffix("\n")) to true
    }

    /**
     * Whether [text] read back can be the [size]-byte file: up to one final newline fewer (taken off
     * with the wrapper's), and one byte fewer per line where CommandWrapper folded `\r\n`.
     */
    fun matches(text: String, size: Int): Boolean {
        val bytes = text.toByteArray().size
        return bytes <= size && bytes >= size - 1 - text.count { it == '\n' }
    }

    private const val CHUNK_TIMEOUT_MS = 10_000L

    private fun canWrite(out: String, call: (String, Long) -> ShellResult): Boolean =
        call("echo ok > $out && cat $out; rm -f $out", CHUNK_TIMEOUT_MS).let { it.ok && it.output.trim() == "ok" }

    /** Piece [i] of [out]; the trailing dot keeps a newline at its end from being trimmed with the wrapper's. */
    fun chunk(out: String, i: Int) = "dd if=$out bs=$CHUNK skip=$i count=1 2>/dev/null; echo ."

    // shortcut: pieces are joined as text, so a multi-byte character split at a piece boundary is garbled; outputs read this way are ASCII (pm, sysfs).
    fun unchunk(output: String) = output.removeSuffix(".")
}
