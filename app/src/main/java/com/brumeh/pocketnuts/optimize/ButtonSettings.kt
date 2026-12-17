package com.brumeh.pocketnuts.optimize

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Has AyaWindow send its saved button settings to the controller again. Setting the ABXY layout makes it
 * send the whole set, the Start/Select and Home/Turbo swaps included, so the layout it reports is set back
 * to itself. Its service takes this from any app; no root. Undocumented: a firmware can change it.
 */
object ButtonSettings {
    private const val TAG = "PocketNutsButtons"
    private const val PKG = "com.ayaneo.gamewindow"
    private const val SERVICE = "$PKG.utils.aidl.AyaAidlService"
    private const val SERVICE_API = "$PKG.AyaAidlInterface"
    private const val CALLBACK_API = "$PKG.AyaAidlCallback"
    private const val SEND = IBinder.FIRST_CALL_TRANSACTION
    private const val REGISTER = IBinder.FIRST_CALL_TRANSACTION + 1
    private const val ON_MESSAGE = IBinder.FIRST_CALL_TRANSACTION
    private const val TIMEOUT_MS = 5_000L

    /** `client:type:command:value`; the reply comes without the client. */
    internal const val READ = "pocketnuts:msg_type_controller:com_get_abxy_mode:"
    private const val SET = "pocketnuts:msg_type_controller:com_set_abxy_mode:"

    /** The command that sets what [reply] says is saved; null for any other message or a value we do not know. */
    internal fun setBack(reply: String?): String? =
        reply?.let { Regex("msg_type_controller:com_get_abxy_mode:(STANDARD|JAPAN)").matchEntire(it) }?.let { SET + it.groupValues[1] }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var waiting: CompletableDeferred<String>? = null

    /** The service [callback] is registered with. Kept: AyaWindow never drops one, and each adds one more reply. */
    private var registered: IBinder? = null

    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != ON_MESSAGE) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK_API)
            val message = data.readString()
            reply?.writeNoException()
            // Replies to other apps come here too.
            if (setBack(message) != null) waiting?.complete(message!!)
            else Log.i(TAG, "not used: $message")
            return true
        }
    }

    /** False when nothing was sent, or AyaWindow refused it. */
    suspend fun resend(context: Context): Boolean = lock.withLock {
        // In its own scope: a call AyaWindow never returns from cannot be cancelled, only left behind.
        val work = scope.async { runCatching { send(context.applicationContext) }.onFailure { Log.w(TAG, "not sent: $it") }.getOrDefault(false) }
        withTimeoutOrNull(TIMEOUT_MS) { work.await() } ?: false.also {
            work.cancel()
            Log.w(TAG, "no answer")
        }
    }

    private suspend fun CoroutineScope.send(context: Context): Boolean {
        val connected = CompletableDeferred<IBinder?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { connected.complete(service) }
            override fun onServiceDisconnected(name: ComponentName) = Unit
            override fun onNullBinding(name: ComponentName) { connected.complete(null) }
        }
        try {
            // No BIND_AUTO_CREATE: AyaWindow also drives the fan, so it is not started from here.
            if (!context.bindService(Intent().setClassName(PKG, SERVICE), connection, 0)) return false
            val service = connected.await() ?: return false
            val reply = CompletableDeferred<String>().also { waiting = it }
            if (registered != service) {
                call(service, REGISTER) { writeStrongBinder(callback) }
                registered = service
            }
            call(service, SEND) { writeString(READ) }
            val set = setBack(reply.await()) ?: return false
            ensureActive()
            call(service, SEND) { writeString(set) }
            return true
        } finally {
            waiting = null
            runCatching { context.unbindService(connection) }
        }
    }

    private fun call(service: IBinder, code: Int, write: Parcel.() -> Unit) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE_API)
            data.write()
            check(service.transact(code, data, reply, 0)) { "AyaWindow does not know call $code" }
            reply.readException()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
