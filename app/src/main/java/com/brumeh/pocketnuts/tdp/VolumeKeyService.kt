package com.brumeh.pocketnuts.tdp

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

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
    }
}
