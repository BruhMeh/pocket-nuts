package com.brumeh.pocketnuts.tdp

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.device.CpuPolicy

/** The overlay's text. Pure, so both modes can be checked without a window. */
object OverlayText {
    /** What AutoTDP did this cycle, in a word or two; [label] resolves the string resources. */
    private fun action(a: AutoAction?, label: (Int) -> String) = when (a) {
        AutoAction.CUT -> label(R.string.ov_cut)
        AutoAction.RAISED -> label(R.string.ov_raised)
        AutoAction.REVERTED -> label(R.string.ov_reverted)
        AutoAction.HOLDING -> label(R.string.ov_holding)
        AutoAction.WAITING -> label(R.string.ov_waiting)
        null -> null
    }

    private fun left(min: Int) = "%dh%02d".format(min / 60, min % 60)

    private fun fps(r: TdpRuntime) = r.fps?.let { "%.0f".format(it) } ?: "–"

    /** One line: FPS (and target), what AutoTDP is doing, draw, hottest of CPU/GPU. */
    fun compact(r: TdpRuntime, label: (Int) -> String): String {
        val t = r.live
        val hottest = listOfNotNull(t?.cpuTemp, t?.gpuTemp).maxOrNull()
        return listOfNotNull(
            "${fps(r)}${r.autoFps?.let { "/$it" } ?: ""} FPS",
            // Nothing AutoTDP does matters more than the system's limit holding the game back.
            when {
                r.systemLimit != null -> label(R.string.ov_system_limit)
                r.outOfReach -> label(R.string.ov_out_of_reach)
                else -> action(r.autoAction, label)
            },
            t?.watts?.let { "%.1f".format(it) + (r.powerLimit?.let { "/$it" } ?: "") + " W" },
            t?.batteryMinutes?.let(::left),
            hottest?.let { "%.0f°C".format(it) },
        ).joinToString(" · ")
    }

    /** Everything, for checking and tuning by hand. */
    fun full(r: TdpRuntime, cpu: List<CpuPolicy>, profile: String, label: (Int) -> String): String {
        val t = r.live
        val lines = mutableListOf<String>()
        lines += "FPS ${fps(r)}${r.autoFps?.let { " / $it" } ?: ""}" +
            (r.low1?.let { "   1%% %.0f".format(it) } ?: "") +
            (r.late?.let { "   ${label(R.string.ov_late)} $it" } ?: "")
        lines += "$profile · " + (action(r.autoAction, label)?.let { "AutoTDP: $it" } ?: label(R.string.ov_auto_off)) +
            (r.playedMs.takeIf { it >= 60_000 }?.let { " · ${left((it / 60_000).toInt())}" } ?: "")
        r.systemLimit?.let { lim ->
            val domain = cpu.firstOrNull { ClockPlan.cpuMaxPath(it.id) == lim.path }
                ?.let { p -> "CPU " + if (p.cpus.size > 1) "${p.cpus.first()}-${p.cpus.last()}" else p.cpus.joinToString() } ?: "GPU"
            lines += "${label(R.string.ov_system_limit_full)}: $domain ${lim.mhz}/${lim.maxMhz} MHz"
        }
        if (r.outOfReach) lines += label(R.string.ov_out_of_reach_full)
        cpu.forEach { p ->
            val cores = if (p.cpus.size > 1) "${p.cpus.first()}-${p.cpus.last()}" else p.cpus.joinToString()
            lines += "CPU %-4s %4d/%-4d MHz %3d%%".format(cores, t?.cpuMhz?.get(p.id) ?: 0, t?.cpuCapMhz?.get(p.id) ?: 0, r.cpuLoad[p.id] ?: 0)
        }
        if (t?.gpuMhz != null) lines += "GPU      %4d/%-4d MHz %3d%%".format(t.gpuMhz, t.gpuCapMhz ?: 0, t.gpuBusy ?: 0)
        lines += listOfNotNull(
            t?.cpuTemp?.let { "CPU %.0f°".format(it) },
            t?.gpuTemp?.let { "GPU %.0f°".format(it) },
            t?.skinTemp?.let { "skin %.0f°".format(it) },
            t?.fanRpm?.let { "${label(R.string.ov_fan)} $it rpm" },
        ).joinToString("  ")
        lines += t?.watts?.let { w -> "%.1f".format(w) + (r.powerLimit?.let { "/$it" } ?: "") + " W" + (t.batteryMinutes?.let { "  ·  ${left(it)} ${label(R.string.ov_left)}" } ?: "") }
            ?: label(R.string.ov_charging)
        return lines.joinToString("\n")
    }
}

/**
 * A small text window over every app (the game included). It never takes touches or focus, so the
 * game keeps all input. Needs "Display over other apps".
 */
class OverlayWindow(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var view: TextView? = null
    private var corner: OverlayCorner? = null

    fun show(text: String, mode: OverlayMode, at: OverlayCorner) {
        if (!Settings.canDrawOverlays(context)) return hide()
        val v = view ?: create().also { view = it }
        if (corner != at) {
            corner = at
            runCatching { wm.updateViewLayout(v, params(at)) }
        }
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (mode == OverlayMode.FULL) 11f else 13f)
        v.text = text
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        corner = null
    }

    private fun create(): TextView {
        val dp = context.resources.displayMetrics.density
        val v = TextView(context).apply {
            setTextColor(0xFFF2F2F4.toInt())
            typeface = Typeface.MONOSPACE
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply {
                // Window alpha is 0.8 (see params), so these alphas are raised to keep a 70 % panel and 40 % stroke.
                setColor(0xDF111214.toInt())
                cornerRadius = 10 * dp
                setStroke((1 * dp).toInt(), 0x80FF6A2B.toInt())
            }
        }
        corner = OverlayCorner.TOP_START
        wm.addView(v, params(OverlayCorner.TOP_START))
        return v
    }

    private fun params(at: OverlayCorner) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        // Android 12+ drops touches passing through an app overlay more opaque than 0.8; 12 does not clamp it.
        alpha = 0.8f
        val m = (8 * context.resources.displayMetrics.density).toInt()
        x = m
        y = m
        gravity = when (at) {
            OverlayCorner.TOP_START -> Gravity.TOP or Gravity.START
            OverlayCorner.TOP_END -> Gravity.TOP or Gravity.END
            OverlayCorner.BOTTOM_START -> Gravity.BOTTOM or Gravity.START
            OverlayCorner.BOTTOM_END -> Gravity.BOTTOM or Gravity.END
        }
    }
}
