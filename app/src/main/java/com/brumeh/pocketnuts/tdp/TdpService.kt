package com.brumeh.pocketnuts.tdp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.brumeh.pocketnuts.MainActivity
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the clock caps in place and follows the game in front, every [PERIOD_MS]. */
class TdpService : Service() {
    private val repo get() = (application as PocketNutsApp).tdp
    private var loop: Job? = null
    private val overlay by lazy { OverlayWindow(this) }
    private val power by lazy { getSystemService(PowerManager::class.java) }

    override fun onBind(intent: Intent?) = null

    private val app get() = application as PocketNutsApp
    private var battery: Intent? = null
    private var warned = false
    /** Level when charging was stopped, to see whether it keeps rising anyway. */
    private var stopLevel: Int? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            battery = intent
            scope.launch { applyCharge() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Sticky: delivers the current level right away.
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        // Slider or switch moved: apply now, not at the next level change.
        settingsJob = scope.launch { repo.settings.collect { applyCharge() } }
    }

    private var settingsJob: Job? = null

    private suspend fun applyCharge() {
        val i = battery ?: return
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0) return
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        repo.plugged = plugged
        val s = repo.settings.value.charge
        app.charge.update(level, plugged, s)
        // The level keeps rising with charging stopped: a fast (PD) charger ignores it. The status is
        // no help (the ACE says "Charging" at 0 mA) and the sign of the current differs per vendor.
        val held = plugged && app.charge.stopped == true
        stopLevel = if (held) stopLevel ?: level else null
        if (held && level >= stopLevel!! + 2) {
            app.charge.notHeld = true
            if (!warned) warnFastCharger(s.limit, fastCharger = app.charge.backend() == ChargeBackend.QCOM)
        }
        if (!held) {
            warned = false
            getSystemService(NotificationManager::class.java).cancel(WARN_ID)
        }
    }

    /** Only the QCOM switch is known to be ignored by PD chargers; elsewhere the write did not take. */
    private fun warnFastCharger(limit: Int, fastCharger: Boolean) {
        val title = getString(if (fastCharger) R.string.charge_fast_title else R.string.charge_not_held_title)
        val text = if (fastCharger) getString(R.string.charge_fast_text, limit) else getString(R.string.charge_not_held, limit)
        warned = true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(WARN_CHANNEL, getString(R.string.charge_channel), NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(
            WARN_ID,
            NotificationCompat.Builder(this, WARN_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .build(),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        if (loop == null) {
            loop = scope.launch {
                var asleep = false
                while (isActive) {
                    // Screen off: let go of the fan and stop reading until it is back on. The charge
                    // limit keeps working, on battery broadcasts.
                    if (!power.isInteractive) {
                        if (!asleep) {
                            asleep = true
                            runCatching { withContext(Dispatchers.Main) { overlay.hide() } }
                            runCatching { repo.pause() }
                        }
                    } else {
                        asleep = false
                        // Running only for the charge limit: nothing to read every 2 s.
                        if (repo.settings.value.clocksOrOverlay) runCatching { repo.cycle() }
                        runCatching { withContext(Dispatchers.Main) { drawOverlay() } }
                    }
                    delay(PERIOD_MS)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun drawOverlay() {
        val s = repo.settings.value
        val r = repo.runtime.value
        val mode = s.overlayFor(r.activeProfile)
        if (mode == OverlayMode.OFF || r.onHome) return overlay.hide()
        val text = if (mode == OverlayMode.COMPACT) {
            OverlayText.compact(r, ::getString)
        } else {
            val profile = r.activeProfile?.let { PcGames.label(packageManager, it, repo.pcGames.value) }
                ?: getString(R.string.tdp_default)
            OverlayText.full(r, repo.hardware()?.cpu.orEmpty(), profile, ::getString)
        }
        overlay.show(text, mode, s.overlayCorner)
    }

    override fun onDestroy() {
        overlay.hide()
        runCatching { unregisterReceiver(batteryReceiver) }
        settingsJob?.cancel()
        val running = loop
        loop = null
        // Outlives the service: stop the loop first, so it cannot write again after the restore.
        scope.launch {
            running?.cancelAndJoin()
            repo.restore()
            app.charge.release()
        }
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.tdp_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.tdp_notification_title))
            .setContentText(getString(R.string.tdp_notification_text))
            .setContentIntent(open)
            .addAction(0, getString(R.string.panel_title), QuickPanelActivity.pendingIntent(this))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "tdp"
        private const val NOTIFICATION_ID = 1
        private const val WARN_ID = 2
        private const val WARN_CHANNEL = "charge"
        const val PERIOD_MS = 2_000L

        /** Lives as long as the process; the restore after a stop runs here. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, TdpService::class.java))

        fun stop(context: Context) = context.stopService(Intent(context, TdpService::class.java))
    }
}
