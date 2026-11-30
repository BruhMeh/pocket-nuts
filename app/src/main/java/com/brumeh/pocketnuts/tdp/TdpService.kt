package com.brumeh.pocketnuts.tdp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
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

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        if (loop == null) {
            loop = scope.launch {
                while (isActive) {
                    runCatching { repo.cycle() }
                    runCatching { withContext(Dispatchers.Main) { drawOverlay() } }
                    delay(PERIOD_MS)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun drawOverlay() {
        val s = repo.settings.value
        if (s.overlay == OverlayMode.OFF) return overlay.hide()
        val r = repo.runtime.value
        val text = if (s.overlay == OverlayMode.COMPACT) {
            OverlayText.compact(r, ::getString)
        } else {
            val profile = r.activeProfile?.let { pkg ->
                runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            } ?: getString(R.string.tdp_default)
            OverlayText.full(r, repo.hardware()?.cpu.orEmpty(), profile, ::getString)
        }
        overlay.show(text, s.overlay, s.overlayCorner)
    }

    override fun onDestroy() {
        overlay.hide()
        val running = loop
        loop = null
        // Outlives the service: stop the loop first, so it cannot write again after the restore.
        scope.launch {
            running?.cancelAndJoin()
            repo.restore()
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
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "tdp"
        private const val NOTIFICATION_ID = 1
        const val PERIOD_MS = 2_000L

        /** Lives as long as the process; the restore after a stop runs here. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, TdpService::class.java))

        fun stop(context: Context) = context.stopService(Intent(context, TdpService::class.java))
    }
}
