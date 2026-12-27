package com.brumeh.pocketnuts.tdp

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.shell.Privilege
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Gets the volume keys (the Konkr Pocket Advance's wheel sends them) before the system, for
 * [FineVolume]; shows its own small bar, since the system's panel would show the coarse step.
 * Pocket Nuts turns it on through Shizuku when volume steps are picked, and off with Standard.
 */
class VolumeKeyService : AccessibilityService() {
    private val app get() = application as PocketNutsApp
    private val scope = MainScope()
    private var settings: Job? = null
    private var fine: FineVolume? = null
    /** Key codes whose down press we took, so their up is taken too. */
    private val taken = mutableSetOf<Int>()
    private var bar: LinearLayout? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hide = Runnable { removeBar() }

    override fun onServiceConnected() {
        connected(this, true)
        val f = FineVolume(this, { argv -> app.shell.shizuku.spawn(argv) }, ::showBar)
        fine = f
        settings = scope.launch { app.tdp.settings.collect { runCatching { f.start(it.fineVolume) } } }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val delta = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> return false
        }
        val f = fine?.takeIf { it.active } ?: return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> runCatching { f.press(delta) }.getOrDefault(false).also { if (it) taken += event.keyCode }
            KeyEvent.ACTION_UP -> taken.remove(event.keyCode)
            else -> false
        }
    }

    private fun showBar(pos: Int, top: Int) {
        val view = bar ?: buildBar().also { v ->
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (24 * resources.displayMetrics.density).toInt()
            }
            runCatching { getSystemService(WindowManager::class.java).addView(v, lp) }.onFailure { return }
            bar = v
        }
        (view.getChildAt(0) as TextView).text = getString(R.string.vol_bar, pos, top)
        (view.getChildAt(1) as ProgressBar).apply { max = top; progress = pos }
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, BAR_MS)
    }

    private fun buildBar(): LinearLayout {
        val d = resources.displayMetrics.density
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            background = GradientDrawable().apply { cornerRadius = 16 * d; setColor(0xE6202124.toInt()) }
            addView(TextView(context).apply { setTextColor(0xFFFFFFFF.toInt()); textSize = 14f })
            addView(
                ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal),
                LinearLayout.LayoutParams((200 * d).toInt(), (8 * d).toInt()).apply { topMargin = (8 * d).toInt() },
            )
        }
    }

    private fun removeBar() {
        bar?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        bar = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /** Taken out of the list with the app alive: off by hand (a force-stop kills the process first), so it stays off. */
    override fun onUnbind(intent: Intent?): Boolean {
        if (name(this) !in listed(this).orEmpty().split(':')) connected(this, false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        settings?.cancel()
        fine?.stop()
        handler.removeCallbacks(hide)
        removeBar()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val BAR_MS = 1_500L
        private const val KEY_CONNECTED = "connected"

        private fun name(context: Context) = "${context.packageName}/${VolumeKeyService::class.java.name}"
        private fun listed(context: Context): String? =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        private fun prefs(context: Context) = context.getSharedPreferences("volume_keys", Context.MODE_PRIVATE)
        // commit: a force-stop can come right after.
        private fun connected(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_CONNECTED, on).commit()

        /** This service is in Android's accessibility list now (it may have been turned off there by hand). */
        fun isOn(context: Context): Boolean = FineVolume.listed(listed(context), name(context))

        /** This service on or off in the accessibility list, the others kept; not while a Home restart edits it. */
        suspend fun turn(app: PocketNutsApp, on: Boolean) = (app.ayaMode?.lock ?: Mutex()).withLock {
            val now = app.shell.exec(Privilege.SHELL, "settings get secure enabled_accessibility_services")
            // Not read: writing would drop everyone else's.
            if (!now.ok) return@withLock
            val list = FineVolume.services(now.output.trim(), name(app), on)
            app.shell.exec(
                Privilege.SHELL,
                "settings put secure enabled_accessibility_services '$list'" + if (on) "; settings put secure accessibility_enabled 1" else "",
            )
        }

        /** Back in the list after a force-stop took it out, see [FineVolume.missing]; without a shell yet, at the next call. */
        suspend fun putBack(app: PocketNutsApp) {
            val last = app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()
            val stopped = last?.reason == ApplicationExitInfo.REASON_USER_REQUESTED
            val connected = prefs(app).getBoolean(KEY_CONNECTED, false)
            when (FineVolume.missing(app.tdp.settings.value.fineVolume, connected, stopped, listed(app), name(app))) {
                FineVolume.Missing.NO -> Unit
                // Kept: a later force-stop does not bring it back.
                FineVolume.Missing.BY_HAND -> connected(app, false)
                FineVolume.Missing.PUT_BACK -> if (app.shell.status.value.hasShell || app.shell.refresh().hasShell) turn(app, on = true)
            }
        }
    }
}
