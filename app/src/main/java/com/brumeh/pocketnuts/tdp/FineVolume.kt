package com.brumeh.pocketnuts.tdp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlin.math.abs

/**
 * More media volume steps without root (Konkr Pocket Advance, whose wheel moves 15 big steps): each
 * system step is split in [steps] with a digital gain on the global output, set by [VolumeHelper]
 * running through Shizuku. [VolumeKeyService] hands the volume keys (the wheel sends them) to
 * [press] before the system sees them, so the system index only moves when a whole step is crossed
 * and its volume panel stays away; the gain fills the gap, in even dB steps on the model's curve.
 *
 * Main thread only. [spawn] starts a process as Shizuku's uid; [onLevel] shows (position, top).
 */
class FineVolume(
    private val context: Context,
    private val spawn: (Array<String>) -> Process?,
    private val onLevel: (Int, Int) -> Unit,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var helper: Process? = null
    private var steps = 1
    /** Fine position, 0 … max × [steps]. */
    private var pos = 0
    /** The system index we set last, so our own change is not taken for someone else's. */
    private var expected = -1
    private var registered = false
    /** When our last press was handled (uptime ms), [NO_PRESS] after a press that went to the system. */
    private var pressedAt = NO_PRESS

    /** Turned on with 2 or more sub-steps. */
    val active: Boolean get() = registered

    /** Someone else moved the volume (a slider, an app): start again from that step. */
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getIntExtra(EXTRA_STREAM, -1) != AudioManager.STREAM_MUSIC) return
            val value = i.getIntExtra(EXTRA_VALUE, -1)
            // One change can be announced twice; a late one no longer matches the stream.
            if (value < 0 || value == expected || audio.getStreamVolume(AudioManager.STREAM_MUSIC) != value) return
            // AYANEO's key service (Konkr Pocket Advance) moves a whole step on the same press: ours goes back.
            if (keepOurs(pressedAt, SystemClock.uptimeMillis())) {
                expected = index(pos, steps)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, expected, 0)
                return
            }
            pos = value * steps
            expected = value
            applyGain()
        }
    }

    /** [n] sub-steps per system step; below 2 turns it off. */
    fun start(n: Int) {
        if (n < 2) return stop()
        if (registered && n == steps) return
        steps = n
        val idx = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        pos = idx * steps
        expected = idx
        applyGain()
        if (!registered) {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
    }

    fun stop() {
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        registered = false
        helper?.let { p -> runCatching { p.outputStream.close() }; runCatching { p.destroy() } }
        helper = null
    }

    /**
     * One volume key press ([delta] ±1). False when it cannot be done (Shizuku not running, a call):
     * the key then goes to the system as usual, so the wheel never goes dead.
     */
    fun press(delta: Int): Boolean {
        // A press the system gets: its change is not ours to undo (the wheel would go dead).
        pressedAt = NO_PRESS
        if (!registered || audio.mode != AudioManager.MODE_NORMAL) return false
        if ((helper ?: startHelper()) == null) return false
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        pos = move(pos, steps, delta, max)
        val idx = index(pos, steps)
        if (idx != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) {
            expected = idx
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0)
        }
        if (!applyGain()) return false
        pressedAt = SystemClock.uptimeMillis()
        onLevel(pos, max * steps)
        return true
    }

    private fun applyGain(): Boolean {
        val device = output()
        val db = gainDb(pos, steps) { audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, it, device) }
        // Not isAlive(): Shizuku's remote process throws there. A failed write restarts it next time.
        val p = helper ?: startHelper() ?: return false
        return runCatching { p.outputStream.write("$db\n".toByteArray()); p.outputStream.flush() }
            .onFailure { helper = null }
            .isSuccess
    }

    private fun startHelper(): Process? {
        val apk = context.applicationInfo.sourceDir
        val p = spawn(arrayOf("sh", "-c", "CLASSPATH='$apk' exec app_process /system/bin ${VolumeHelper::class.java.name}"))
        if (p == null) Log.w(TAG, "no Shizuku: volume keys left to the system")
        helper = p
        return p
    }

    /** The curve to follow: headphones when plugged in, else the speaker. */
    private fun output(): Int {
        val outs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.toSet()
        return HEADPHONES.firstOrNull { it in outs } ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }

    /** The service is in the list (or not wanted), taken out by a force-stop, or turned off by hand: see [missing]. */
    enum class Missing { NO, PUT_BACK, BY_HAND }

    companion object {
        private const val TAG = "PocketNutsVolume"
        private const val ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val FLOOR_DB = -60f
        const val NO_PRESS = Long.MIN_VALUE

        /** AYANEO's own write follows the press it answers within milliseconds; slow clicks are further apart. */
        const val OWN_WINDOW_MS = 500L

        /**
         * A volume change we did not make, [now] ms: false adopts it (a slider, an app); true keeps our position and
         * writes our index again, as it came within [OWN_WINDOW_MS] of our last press ([pressedAt], [NO_PRESS]: none).
         */
        fun keepOurs(pressedAt: Long, now: Long): Boolean = pressedAt != NO_PRESS && now - pressedAt in 0 until OWN_WINDOW_MS
        private val HEADPHONES = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        )

        /** System index for a fine position: the step at or above it. */
        fun index(pos: Int, steps: Int) = (pos + steps - 1) / steps

        fun move(pos: Int, steps: Int, delta: Int, max: Int) = (pos + delta).coerceIn(0, max * steps)

        /**
         * Gain under the system step, dB: even dB steps from the step below to this one, on the
         * device's own curve ([db] of an index), so each click sounds the same (loudness follows dB,
         * so even amplitude steps sound uneven). Under step 1 (silence below) the step 1 to 2 size is used.
         */
        fun gainDb(pos: Int, steps: Int, db: (Int) -> Float): Float {
            val idx = index(pos, steps)
            val k = pos - (idx - 1) * steps
            if (idx == 0 || k >= steps) return 0f
            val hi = db(idx)
            val span = if (idx == 1) db(2) - hi else hi - db(idx - 1)
            return maxOf(FLOOR_DB, -abs(span) * (steps - k) / steps)
        }

        /** `enabled_accessibility_services` with [svc] added or removed, the others kept. */
        fun services(current: String?, svc: String, on: Boolean): String {
            val others = current.orEmpty().takeIf { it != "null" }.orEmpty()
                .split(':').filter { it.isNotBlank() && !it.equals(svc, ignoreCase = true) }
            return (if (on) others + svc else others).joinToString(":")
        }

        /** [svc] is in an `enabled_accessibility_services` value. */
        fun listed(current: String?, svc: String): Boolean = current.orEmpty().split(':').any { it.equals(svc, ignoreCase = true) }

        /**
         * Whether [svc] is missing from the [current] list with the steps on, and why. It was [connected] last
         * (off by hand with the app alive clears that): then only a force-stop takes it out ([forceStopped]: how
         * the last process ended), a crash or an update leaves it listed. Else it was turned off by hand while
         * the crashed app was not running.
         */
        fun missing(steps: Int, connected: Boolean, forceStopped: Boolean, current: String?, svc: String): Missing = when {
            steps < 2 || !connected || listed(current, svc) -> Missing.NO
            forceStopped -> Missing.PUT_BACK
            else -> Missing.BY_HAND
        }
    }
}
