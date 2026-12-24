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
import android.view.WindowManager
import android.provider.Settings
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
import kotlinx.coroutines.withTimeoutOrNull

/** What a settings change asks of [TdpService], see [TdpService.change]. */
enum class ServiceChange { START, RESTORE, STOP, NONE }

/** Keeps the clock caps in place and follows the game in front, every [PERIOD_MS]. */
class TdpService : Service() {
    private val repo get() = (application as PocketNutsApp).tdp
    private var loop: Job? = null
    private val overlay by lazy { OverlayWindow(this) }
    private val power by lazy { getSystemService(PowerManager::class.java) }

    override fun onBind(intent: Intent?) = null

    private val app get() = application as PocketNutsApp
    private val dual get() = app.devices.profile?.form == com.brumeh.pocketnuts.device.DeviceForm.DUAL
    private var battery: Intent? = null
    private var warned: ChargeIssue? = null

    /** This service's turn at the charge limit, see [ChargeController.open]. */
    private var chargeTurn = 0

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SHUTDOWN) {
                // AYANEO's setting survives the reboot, and with Shizuku nothing could release it until it is started.
                val done = goAsync()
                val release = scope.launch { runCatching { app.charge.release(chargeTurn, shutdown = true) } }
                // Android waits 10 s for a receiver; a command that hangs takes longer.
                scope.launch { withTimeoutOrNull(8_000) { release.join() }; done.finish() }
                return
            }
            battery = intent
            scope.launch { applyCharge() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        alive = true
        chargeTurn = app.charge.open()
        // Sticky: delivers the current level right away.
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(Intent.ACTION_SHUTDOWN) })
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
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING &&
            getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) > ChargeHold.MIN_CURRENT
        if (!app.charge.update(chargeTurn, level, plugged, s, charging, idle = status == BatteryManager.BATTERY_STATUS_NOT_CHARGING)) return
        app.chargeHistory.add(
            level,
            "plugged=$plugged status=$status limit=${if (s.enabled) s.limit else "off"} bypass=${s.bypass} " +
                "stopped_at=${app.charge.stoppedAt} not_held=${app.charge.notHeld} not_resumed=${app.charge.notResumed}",
        )
        val issue = when {
            app.charge.notResumed -> ChargeIssue.NOT_RESUMED
            plugged && s.enabled && level >= s.limit && app.charge.notHeld -> ChargeIssue.NOT_HELD
            else -> null
        }
        if (issue == null) getSystemService(NotificationManager::class.java).cancel(WARN_ID)
        else if (issue != warned) warn(issue, s.limit)
        warned = issue
        // Broadcasts come with changes, and a device that does not charge again may have none.
        if (app.charge.checking && recheck?.isActive != true) recheck = scope.launch {
            delay(RECHECK_MS)
            recheck = null
            applyCharge()
        }
    }

    @Volatile private var recheck: Job? = null

    private suspend fun warn(issue: ChargeIssue, limit: Int) {
        val (title, text) = when {
            issue == ChargeIssue.NOT_RESUMED -> getString(R.string.charge_not_resumed_title) to getString(R.string.charge_not_resumed)
            // Only the QCOM switch is known to be ignored by PD chargers; elsewhere the write did not take.
            app.charge.backend() == ChargeBackend.QCOM -> getString(R.string.charge_fast_title) to getString(R.string.charge_fast_text, limit)
            else -> getString(R.string.charge_not_held_title) to getString(R.string.charge_not_held, limit)
        }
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
        if (intent?.action == ACTION_MOVE) {
            moveAsked = true
            scope.launch(Dispatchers.Main) {
                try {
                    delay(intent.getLongExtra(EXTRA_WAIT, 0))
                    startMove(intent.getStringExtra(EXTRA_GAME))
                } finally {
                    moveAsked = false
                }
            }
        }
        if (loop == null) {
            loop = scope.launch {
                var asleep = false
                var stopAsked = false
                while (isActive) {
                    val hinge = HingeWatch.active()
                    // Nothing needs it: Pocket Hinge stopped asking, or Android restarted it (sticky) after
                    // the process died while only Hinge kept it. Asked once; asked again if needed in between.
                    if (idle(repo.settings.value.serviceNeeded, hinge, moving != null || moveAsked)) {
                        if (!stopAsked) stop(this@TdpService)
                        stopAsked = true
                    } else {
                        stopAsked = false
                    }
                    // Screen off: let go of the fan and stop reading until it is back on. The charge
                    // limit keeps working, on battery broadcasts.
                    if (!power.isInteractive) {
                        // Its full-screen window would stay over the game through the wake.
                        runCatching { withContext(Dispatchers.Main) { moving?.end() } }
                        if (!asleep) {
                            asleep = true
                            runCatching { withContext(Dispatchers.Main) { live?.hide() } }
                            runCatching { withContext(Dispatchers.Main) { overlay.hide() } }
                            runCatching { repo.pause() }
                        }
                    } else {
                        asleep = false
                        // Running only for the charge limit: nothing to read every 2 s.
                        if (repo.settings.value.clocksOrOverlay || hinge) runCatching { repo.cycle() }
                        runCatching { withContext(Dispatchers.Main) { drawOverlay() } }
                        runCatching { updateLive() }
                    }
                    delay(PERIOD_MS)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun drawOverlay() {
        if (moving != null) return
        val s = repo.settings.value
        val r = repo.runtime.value
        val mode = s.overlayFor(r.activeProfile)
        if (mode == OverlayMode.OFF || r.onHome) return overlay.hide()
        val (readout, words) = readout(mode)
        // readout() may suspend (the hardware read): move mode can have opened meanwhile.
        if (moving != null) return
        overlay.show(readout, words, s, dual)
    }

    /** What the overlay draws at [mode], and the same in words for accessibility. */
    private suspend fun readout(mode: OverlayMode): Pair<Readout, String> {
        val r = repo.runtime.value
        val profile = r.activeProfile?.let { PcGames.label(packageManager, it, repo.pcGames.value) } ?: getString(R.string.tdp_default)
        val cpu = if (mode == OverlayMode.FULL) repo.hardware()?.cpu.orEmpty() else emptyList()
        val words = if (mode == OverlayMode.FULL) OverlayText.full(r, cpu, profile, ::getString) else OverlayText.compact(r, ::getString)
        return ReadoutModel.build(r, mode, cpu, profile, ::getString) to words
    }

    /** Pocket DS only: the live screen on the bottom display. */
    private val live: LiveScreenWindow? by lazy {
        if (!dual) null
        else LiveScreenWindow(this, repo) {
            // Hide: AYANEO's launcher is back until another game comes to the front.
            hiddenFor = repo.runtime.value.foreground
            live?.hide()
        }
    }
    private val history = FpsHistory()
    @Volatile private var hiddenFor: String? = null

    /**
     * Shows the live screen while the setting is on, a game is in front and the bottom display holds
     * only AYANEO's launcher; hides it when an app or a dual-screen emulator's bottom window is there,
     * and adds it again when AYANEO put its overlay above it.
     */
    private suspend fun updateLive() {
        val screen = live ?: return
        val s = repo.settings.value
        val r = repo.runtime.value
        history.add(r.foreground, r.fps, r.autoAction)
        if (hiddenFor != null && hiddenFor != r.foreground) hiddenFor = null
        val game = r.foreground?.takeIf { !r.onHome && it != packageName }
        // With Pocket Hinge installed the bottom screen is its own.
        var want = s.dsLiveScreen && game != null && hiddenFor == null && Settings.canDrawOverlays(this) && !HingeApi.installed(packageManager)
        var again = false
        val display = screen.displayId()
        if (want && display != null) {
            // Only while it could show: 37 ms on the DS.
            val windows = runCatching { app.shell.exec(app.shell.readPrivilege, BottomScreen.COMMAND) }.getOrNull()
                ?.takeIf { it.ok }?.let { BottomScreen.windows(it.output, display) }
            // Unread: better hidden than over an emulator's bottom screen.
            if (windows == null || BottomScreen.taken(windows, packageName)) want = false
            else again = screen.shown && BottomScreen.coveredByAyaneo(windows, packageName)
        } else {
            want = false
        }
        if (want) {
            screen.data.value = LiveData(r, s, history.samples, repo.hardware()?.cpu.orEmpty(), PcGames.label(packageManager, game!!, repo.pcGames.value))
        }
        withContext(Dispatchers.Main) {
            if (!want || again) screen.hide()
            if (want) screen.show()
        }
    }

    /** The move-mode window while it is open. */
    private var moving: MoveView? = null
    /** A Move asked for and not open yet: the service is kept for it. */
    @Volatile private var moveAsked = false

    /** Move mode over whatever is in front, launchers included; the overlay is hidden meanwhile. [game]: see [move]. */
    private suspend fun startMove(game: String?) {
        // A second Move while one is open: that one ends the service when it is done.
        if (moving != null) return
        if (!Settings.canDrawOverlays(this)) return stopIfIdle()
        val s = repo.settings.value
        val wm = getSystemService(WindowManager::class.java)
        val landscape = wm.currentWindowMetrics.bounds.let { it.width() > it.height() }
        val mode = moveLevel(s, game ?: repo.runtime.value.activeProfile)
        overlay.hide()
        val view = MoveView(this, readout(mode).first, s.overlaySpot(landscape, dual), overlayStart(dual), s.overlayScale) { spot, size ->
            moving?.let { runCatching { wm.removeView(it) } }
            moving = null
            if (spot != null) repo.update { it.withOverlayPosition(landscape, spot).copy(overlayScale = size ?: it.overlayScale) }
            stopIfIdle()
        }
        moving = view
        runCatching { wm.addView(view, MoveView.params()) }.onFailure {
            moving = null
            stopIfIdle()
        }
    }

    /** Started only for a Move (quick panel) that could not open: nothing else keeps the service. */
    private fun stopIfIdle() {
        if (!repo.settings.value.serviceNeeded) stopSelf()
    }

    override fun onDestroy() {
        alive = false
        overlay.hide()
        live?.hide()
        moving?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        moving = null
        runCatching { unregisterReceiver(batteryReceiver) }
        settingsJob?.cancel()
        recheck?.cancel()
        val running = loop
        loop = null
        // Outlives the service: stop the loop first, so it cannot write again after the restore.
        scope.launch {
            running?.cancelAndJoin()
            repo.restore()
            // A release that did not bring charging back is still to be read.
            if (app.charge.release(chargeTurn) && !app.charge.notResumed) app.getSystemService(NotificationManager::class.java).cancel(WARN_ID)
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
        private const val RECHECK_MS = 60_000L
        const val PERIOD_MS = 2_000L

        /** Lives as long as the process; the restore after a stop runs here. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Between onCreate and onDestroy: read by Pocket Hinge's `running`. */
        @Volatile var alive = false
            private set

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, TdpService::class.java))

        /**
         * Once the charge limit is released and seen to charge again; everything else is handed back now.
         * Not while Pocket Hinge shows the numbers: the loop stops the service once it stops asking.
         */
        fun stop(context: Context) {
            val app = context.applicationContext as PocketNutsApp
            if (!stopsNow(HingeWatch.active())) {
                // The loop keeps measuring for Hinge, but clocks and fan go back to the system now.
                scope.launch { runCatching { app.tdp.restore() } }
                return
            }
            val stop = { app.stopService(Intent(app, TdpService::class.java)) }
            if (!app.charge.pending) {
                stop()
                return
            }
            scope.launch {
                runCatching { app.tdp.restore() }
                withTimeoutOrNull(ChargeController.CHECK_MS) { while (app.charge.pending) delay(PERIOD_MS) }
                if (!app.tdp.settings.value.serviceNeeded) stop()
            }
        }

        /** [stop] ends the service, unless Pocket Hinge shows the numbers: then it only hands clocks and fan back. */
        fun stopsNow(hingeWatching: Boolean) = !hingeWatching

        /** Nothing keeps the service: no setting needs it, Hinge does not watch, no move mode open or asked. */
        fun idle(serviceNeeded: Boolean, hingeWatching: Boolean, moveMode: Boolean) = !serviceNeeded && !hingeWatching && !moveMode

        /**
         * What a settings change from [before] to [after] asks of the service. RESTORE: clock control
         * went off while the overlay or the charge limit keeps the service running, so only the
         * clocks and fan go back (nothing else hands them back until the service ends).
         */
        fun change(before: TdpSettings, after: TdpSettings) = when {
            before.enabled && !after.enabled && after.serviceNeeded -> ServiceChange.RESTORE
            after.serviceNeeded -> ServiceChange.START
            before.serviceNeeded -> ServiceChange.STOP
            else -> ServiceChange.NONE
        }

        /** Starts, restores or stops to match [change]. */
        fun follow(context: Context, before: TdpSettings, after: TdpSettings) {
            when (change(before, after)) {
                ServiceChange.START -> start(context)
                ServiceChange.RESTORE -> (context.applicationContext as PocketNutsApp).tdp.let { repo -> scope.launch { runCatching { repo.restore() } } }
                ServiceChange.STOP -> stop(context)
                ServiceChange.NONE -> Unit
            }
        }

        private const val ACTION_MOVE = "com.brumeh.pocketnuts.MOVE_OVERLAY"

        private const val EXTRA_GAME = "game"
        private const val EXTRA_WAIT = "wait"

        /**
         * Starts move mode for the overlay (the service starts too, if it was not running). [game]: whose level to
         * show, when the caller knows it (behind the quick panel the service may see no profile in use). [waitMs]:
         * time for the game to come back and draw first; move mode takes its focus, and without a frame it stays black.
         */
        fun move(context: Context, game: String? = null, waitMs: Long = 0) =
            ContextCompat.startForegroundService(
                context,
                Intent(context, TdpService::class.java).setAction(ACTION_MOVE).putExtra(EXTRA_GAME, game).putExtra(EXTRA_WAIT, waitMs),
            )

        /** The level move mode shows for [profile]: its own or the global one, Compact when that is off. */
        fun moveLevel(s: TdpSettings, profile: String?) = s.overlayFor(profile).takeIf { it != OverlayMode.OFF } ?: OverlayMode.COMPACT
    }
}
