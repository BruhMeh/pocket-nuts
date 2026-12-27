package com.brumeh.pocketnuts.tdp

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.content.res.ResourcesCompat
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.device.CpuPolicy

/**
 * The FPS target, only while AutoTDP acts on it: waiting or off, "121/60" in a 120 FPS menu read like a
 * broken target.
 */
internal fun shownTarget(r: TdpRuntime): Int? = r.autoFps?.takeIf { r.autoAction != null && r.autoAction != AutoAction.WAITING }

/**
 * A clock's limit after its value, "/2016", or nothing when the limit could not be read (null or 0:
 * scaling_max_freq is closed without root on the Konkr Pocket Advance), so the clock shows alone.
 */
fun capPart(cap: Int?, sep: String = "/"): String = cap?.takeIf { it > 0 }?.let { "$sep$it" } ?: ""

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
            "${fps(r)}${shownTarget(r)?.let { "/$it" } ?: ""} FPS",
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
        lines += "FPS ${fps(r)}${shownTarget(r)?.let { " / $it" } ?: ""}" +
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
            lines += "CPU %-4s %4d%-5s MHz %3d%%".format(cores, t?.cpuMhz?.get(p.id) ?: 0, capPart(t?.cpuCapMhz?.get(p.id)), r.cpuLoad[p.id] ?: 0)
        }
        if (t?.gpuMhz != null) lines += "GPU      %4d%-5s MHz %3d%%".format(t.gpuMhz, capPart(t.gpuCapMhz), t.gpuBusy ?: 0)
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

/** A warning the overlay marks with a coloured dot: red, the system's mode or heat; amber, the target is out of reach. */
enum class OvWarn { SYSTEM, REACH }

/** A run of text in the overlay: the big FPS, a value, a small grey unit, or a thin rule between groups; [end] right-aligns it in a grid cell. */
data class Span(val text: String, val kind: Kind = Kind.VALUE, val warn: OvWarn? = null, val end: Boolean = false) {
    enum class Kind { BIG, VALUE, UNIT, RULE }
}

/**
 * One line of the overlay, or the frame-time bars ([hist], buckets from [slowFrom] on drawn as late). In a
 * [grid] line each span is a cell, its column as wide as the widest cell of the column's grid lines.
 */
data class Line(val spans: List<Span> = emptyList(), val hist: List<Int>? = null, val slowFrom: Int = Int.MAX_VALUE, val grid: Boolean = false)

/** What the overlay draws at one level: a left column, Full's right column and its full-width warning line. */
data class Readout(val level: OverlayMode, val left: List<Line>, val right: List<Line> = emptyList(), val footer: Line? = null)

/** The overlay's layout model, built from the control loop's state. Pure, like [OverlayText]. */
object ReadoutModel {
    /** AutoTDP's action as one glyph, for Compact (the legend under the preview names them). */
    fun glyph(a: AutoAction?) = when (a) {
        AutoAction.HOLDING -> "="
        AutoAction.CUT -> "▼"
        AutoAction.RAISED -> "▲"
        AutoAction.REVERTED -> "↺"
        AutoAction.WAITING -> "‖"
        null -> null
    }

    fun warn(r: TdpRuntime) = when {
        r.systemLimit != null -> OvWarn.SYSTEM
        r.outOfReach -> OvWarn.REACH
        else -> null
    }

    private fun fps(r: TdpRuntime) = r.fps?.let { "%.0f".format(it) } ?: "–"

    fun build(r: TdpRuntime, level: OverlayMode, cpu: List<CpuPolicy>, profile: String, label: (Int) -> String): Readout {
        val t = r.live
        val w = warn(r)
        val dot = w?.let { Span("●", warn = it) }
        return when (level) {
            OverlayMode.OFF, OverlayMode.MINI -> Readout(OverlayMode.MINI, listOf(Line(listOfNotNull(Span(fps(r), Span.Kind.BIG), dot))))
            OverlayMode.COMPACT -> {
                val auto = r.autoFps != null
                val groups = listOfNotNull(
                    listOfNotNull(Span(fps(r), Span.Kind.BIG), shownTarget(r)?.let { Span("/$it", Span.Kind.UNIT) }),
                    when {
                        w == OvWarn.SYSTEM -> listOf(dot!!, Span(label(R.string.ov_system_limit), warn = w))
                        w == OvWarn.REACH -> listOf(dot!!, Span(label(R.string.ov_out_of_reach), warn = w))
                        auto -> glyph(r.autoAction)?.let { listOf(Span(it)) }
                        else -> null
                    },
                    t?.watts?.let { listOf(Span("%.1f".format(it)), Span("W", Span.Kind.UNIT)) },
                    listOfNotNull(t?.cpuTemp, t?.gpuTemp).maxOrNull()?.let { listOf(Span("%.0f".format(it)), Span("°", Span.Kind.UNIT)) },
                )
                Readout(OverlayMode.COMPACT, listOf(Line(groups.flatMapIndexed { i, g -> if (i == 0) g else listOf(Span("", Span.Kind.RULE)) + g })))
            }
            OverlayMode.FULL -> full(r, cpu, profile, label, w, dot)
        }
    }

    private fun full(r: TdpRuntime, cpu: List<CpuPolicy>, profile: String, label: (Int) -> String, w: OvWarn?, dot: Span?): Readout {
        val t = r.live
        fun unit(s: String) = Span(s, Span.Kind.UNIT)
        val left = listOfNotNull(
            Line(listOf(Span(fps(r), Span.Kind.BIG), unit((shownTarget(r)?.let { " / $it" } ?: "") + " FPS"))),
            Line(listOfNotNull(r.low1?.let { Span("1%% %.0f".format(it)) }, r.late?.let { unit(" · ${label(R.string.ov_late)} $it") })).takeIf { it.spans.isNotEmpty() },
            // A few frames make two specks, not a shape: only from MIN_HIST_FRAMES on.
            r.hist.takeIf { it.sum() >= MIN_HIST_FRAMES }?.let { Line(hist = it, slowFrom = AutoTdp.histSlowFrom(r.autoFps ?: 60)) },
            r.hist.takeIf { it.sum() >= MIN_HIST_FRAMES }?.let { Line(listOf(unit(label(R.string.ov_hist)))) },
            Line(listOf(Span(profile), unit(" · " + (actionWord(r.autoAction, label) ?: label(R.string.ov_auto_off))))),
        )
        // label · MHz · /cap · load, in columns so "1228 /1228" and "614 /614" line up.
        // An unread limit leaves its cell empty, so the load stays in its column.
        fun clock(name: String, mhz: Int, cap: Int?, load: Int) =
            Line(listOf(unit(name), Span("$mhz", end = true), unit(capPart(cap)), Span("$load%", end = true)), grid = true)
        val right = cpu.map { p ->
            clock("CPU ${cores(p)}", t?.cpuMhz?.get(p.id) ?: 0, t?.cpuCapMhz?.get(p.id), r.cpuLoad[p.id] ?: 0)
        } + listOfNotNull(
            t?.gpuMhz?.let { clock("GPU", it, t.gpuCapMhz, t.gpuBusy ?: 0) },
            Line(listOfNotNull(
                t?.cpuTemp?.let { listOf(Span("%.0f°".format(it)), unit(" CPU ")) },
                t?.gpuTemp?.let { listOf(Span("%.0f°".format(it)), unit(" GPU ")) },
                t?.skinTemp?.let { listOf(Span("%.0f°".format(it)), unit(" skin")) },
            ).flatten()).takeIf { it.spans.isNotEmpty() },
            Line(listOfNotNull(
                t?.watts?.let { Span("%.1f W".format(it) + (r.powerLimit?.let { l -> " /$l" } ?: "")) } ?: unit(label(R.string.ov_charging)),
                t?.batteryMinutes?.let { unit(" · %dh%02d".format(it / 60, it % 60)) },
                t?.fanRpm?.let { unit(" · ${label(R.string.ov_fan)} $it") },
            )),
        )
        val footer = when (w) {
            OvWarn.SYSTEM -> r.systemLimit!!.let { lim ->
                val domain = cpu.firstOrNull { ClockPlan.cpuMaxPath(it.id) == lim.path }?.let { "CPU ${cores(it)}" } ?: "GPU"
                Line(listOf(dot!!, Span(" ${label(R.string.ov_system_limit_full)}: $domain ${lim.mhz}/${lim.maxMhz} MHz")))
            }
            OvWarn.REACH -> Line(listOf(dot!!, Span(" " + label(R.string.ov_out_of_reach_full))))
            null -> null
        }
        return Readout(OverlayMode.FULL, left, right, footer)
    }

    /** Frames in the histogram's window before it is drawn. */
    const val MIN_HIST_FRAMES = 20

    private fun cores(p: CpuPolicy) = if (p.cpus.size > 1) "${p.cpus.first()}-${p.cpus.last()}" else p.cpus.joinToString()

    private fun actionWord(a: AutoAction?, label: (Int) -> String) = when (a) {
        AutoAction.CUT -> label(R.string.ov_cut)
        AutoAction.RAISED -> label(R.string.ov_raised)
        AutoAction.REVERTED -> label(R.string.ov_reverted)
        AutoAction.HOLDING -> label(R.string.ov_holding)
        AutoAction.WAITING -> label(R.string.ov_waiting)
        null -> null
    }
}

/** The overlay's Size setting, in percent: one value for every level. Pure, like [OverlayText]. */
object OverlaySize {
    const val MIN = 70
    const val MAX = 130
    const val STEP = 10
    const val DEFAULT = 100
    /** Grey labels (11 sp at 100 %) never go under this: at 70 % they would be about 1 mm tall. */
    const val MIN_UNIT_SP = 9f

    /** A stored or imported value: inside the range, on the nearest step. */
    fun clamp(percent: Int) = (percent.coerceIn(MIN, MAX) - MIN + STEP / 2) / STEP * STEP + MIN

    /** One step smaller ([by] -1) or larger (+1). */
    fun step(percent: Int, by: Int) = clamp(clamp(percent) + by * STEP)

    fun unitSp(scale: Float) = maxOf(11f * scale, MIN_UNIT_SP)

    /**
     * The scale to draw at: [asked], or the largest under it at which the overlay, [w]×[h] px at [asked],
     * fits [screenW]×[screenH] inside [margin] on every side. Not rounded to a step.
     */
    fun fit(asked: Float, w: Int, h: Int, screenW: Int, screenH: Int, margin: Int): Float =
        asked * minOf(1f, (screenW - 2 * margin).toFloat() / w.coerceAtLeast(1), (screenH - 2 * margin).toFloat() / h.coerceAtLeast(1))
}

/**
 * Draws a [Readout]: Inter with tabular digits so numbers don't jitter, the FPS big, units small
 * and grey, on a solid dark panel without a border (state is never in the accent colour).
 */
class ReadoutView(context: Context) : View(context) {
    var readout: Readout = Readout(OverlayMode.MINI, listOf(Line(listOf(Span("–", Span.Kind.BIG)))))
        set(v) {
            if (v == field) return
            field = v
            requestLayout()
            invalidate()
        }

    /** Size, 1 = 100 %: every dp and sp value is multiplied by it. */
    var scale = 1f
        set(v) {
            if (v == field) return
            field = v
            restyle()
            requestLayout()
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val dp get() = density * scale
    private val inter = ResourcesCompat.getFont(context, R.font.inter) ?: Typeface.DEFAULT
    private fun paint(sp: Float, weight: Int, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
        typeface = Typeface.create(inter, weight, false)
        fontFeatureSettings = "tnum"
        this.color = color
    }
    private val value = paint(13f, 600, TEXT)
    private val unit = paint(11f, 400, MUTED)
    private val bigMini = paint(20f, 700, TEXT)
    private val bigCompact = paint(17f, 700, TEXT)
    private val bigFull = paint(18f, 700, TEXT)
    private val rule = Paint().apply { color = 0x33FFFFFF; strokeWidth = dp }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PANEL }

    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private fun restyle() {
        value.textSize = sp(13f * scale)
        unit.textSize = sp(OverlaySize.unitSp(scale))
        bigMini.textSize = sp(20f * scale)
        bigCompact.textSize = sp(17f * scale)
        bigFull.textSize = sp(18f * scale)
        rule.strokeWidth = dp
    }

    /** Sets [scale] to [asked], or to the largest that fits the screen ([OverlaySize.fit]), and measures; returns it. */
    fun fitTo(asked: Float, screenW: Int, screenH: Int, margin: Int): Float {
        scale = asked
        // Twice: the grey labels' floor makes the size not quite proportional to the scale.
        repeat(2) {
            measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            scale = OverlaySize.fit(scale, measuredWidth, measuredHeight, screenW, screenH, margin)
        }
        measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        return scale
    }

    private fun big() = when (readout.level) {
        OverlayMode.FULL -> bigFull
        OverlayMode.COMPACT -> bigCompact
        else -> bigMini
    }

    private fun paintOf(s: Span): Paint {
        val p = when (s.kind) {
            Span.Kind.BIG -> big()
            Span.Kind.UNIT -> unit
            else -> value
        }
        val c = when (s.warn) {
            OvWarn.SYSTEM -> RED
            OvWarn.REACH -> AMBER
            null -> null
        }
        return if (c == null) p else Paint(p).apply { color = c }
    }

    private val ruleGap get() = 6 * dp

    private fun width(s: Span) = if (s.kind == Span.Kind.RULE) 2 * ruleGap + dp else paintOf(s).measureText(s.text)

    private val cellGap get() = 6 * dp

    /** Each grid column's width: its widest cell over the grid lines of [lines]. */
    private fun grid(lines: List<Line>): FloatArray {
        val g = lines.filter { it.grid }
        val n = g.maxOfOrNull { it.spans.size } ?: 0
        return FloatArray(n) { c -> g.maxOf { l -> l.spans.getOrNull(c)?.let { width(it) } ?: 0f } }
    }

    private fun width(l: Line, cols: FloatArray = FloatArray(0)) = when {
        l.hist != null -> histW(l.hist.size)
        l.grid -> cols.sum() + cellGap * maxOf(0, cols.size - 1)
        else -> l.spans.sumOf { width(it).toDouble() }.toFloat()
    }

    // Full is the dense level: its lines get 1.3x their text size (13 sp values on 17 sp lines).
    private fun height(l: Line) = when {
        l.hist != null -> HIST_H * dp + 2 * dp
        readout.level == OverlayMode.FULL -> (l.spans.maxOfOrNull { paintOf(it).textSize } ?: value.textSize) * 1.3f
        else -> l.spans.maxOfOrNull { paintOf(it).fontSpacing } ?: value.fontSpacing
    }

    private fun histW(n: Int) = (n * BAR_W + maxOf(0, n - 1) * BAR_GAP) * dp

    private fun column(lines: List<Line>): Pair<Float, Float> {
        val cols = grid(lines)
        return (lines.maxOfOrNull { width(it, cols) } ?: 0f) to lines.sumOf { height(it).toDouble() }.toFloat()
    }

    private val padH get() = (if (readout.level == OverlayMode.FULL) 12 else 10) * dp
    private val padV get() = (if (readout.level == OverlayMode.FULL) 10 else 4) * dp
    private val colGap get() = 14 * dp

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val (lw, lh) = column(readout.left)
        val (rw, rh) = column(readout.right)
        val footer = readout.footer
        val body = lw + if (readout.right.isEmpty()) 0f else colGap + rw
        val w = maxOf(body, footer?.let { width(it) } ?: 0f) + 2 * padH
        val h = maxOf(lh, rh) + (footer?.let { height(it) + 6 * dp } ?: 0f) + 2 * padV
        setMeasuredDimension(w.toInt() + 1, h.toInt() + 1)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 10 * dp, 10 * dp, panel)
        val (lw, lh) = column(readout.left)
        val (_, rh) = column(readout.right)
        drawColumn(canvas, readout.left, padH, padV)
        if (readout.right.isNotEmpty()) drawColumn(canvas, readout.right, padH + lw + colGap, padV)
        readout.footer?.let { drawColumn(canvas, listOf(it), padH, padV + maxOf(lh, rh) + 6 * dp) }
    }

    private fun drawColumn(canvas: Canvas, lines: List<Line>, x0: Float, y0: Float) {
        val cols = grid(lines)
        var y = y0
        for (l in lines) {
            val h = height(l)
            l.hist?.let { drawHist(canvas, it, l.slowFrom, x0, y, h) }
            // One baseline per line, so the big FPS and its small unit sit on it together.
            val ascent = l.spans.maxOfOrNull { -paintOf(it).fontMetrics.ascent } ?: 0f
            val base = y + (h - (l.spans.maxOfOrNull { paintOf(it).fontMetrics.let { m -> m.descent - m.ascent } } ?: 0f)) / 2 + ascent
            var x = x0
            for ((c, s) in l.spans.withIndex()) {
                val cell = if (l.grid) cols.getOrElse(c) { width(s) } else width(s)
                if (s.kind == Span.Kind.RULE) {
                    canvas.drawLine(x + ruleGap, y + h * 0.2f, x + ruleGap, y + h * 0.8f, rule)
                } else {
                    canvas.drawText(s.text, if (s.end) x + cell - width(s) else x, base, paintOf(s))
                }
                x += cell + if (l.grid) cellGap else 0f
            }
            y += h
        }
    }

    /** Bars scaled to the tallest bucket, a non-empty one at least 3 dp, on a 1 dp baseline. */
    private fun drawHist(canvas: Canvas, hist: List<Int>, slowFrom: Int, x0: Float, y: Float, h: Float) {
        val top = hist.maxOrNull()?.takeIf { it > 0 } ?: return
        val bottom = y + h - dp
        canvas.drawRect(x0, bottom, x0 + histW(hist.size), bottom + dp, rule)
        hist.forEachIndexed { i, n ->
            if (n == 0) return@forEachIndexed
            val bh = maxOf(3 * dp, HIST_H * dp * n / top)
            bar.color = if (i >= slowFrom) AMBER else MUTED
            val x = x0 + i * (BAR_W + BAR_GAP) * dp
            canvas.drawRect(x, bottom - bh, x + BAR_W * dp, bottom, bar)
        }
    }

    companion object {
        /**
         * Opaque #111214: the window's 0.8 alpha (the most that still lets touches through on Android 12+)
         * is all the see-through left; at 0xDF the game's own text read through the panel.
         */
        const val PANEL = 0xFF111214.toInt()
        private const val BAR_W = 6
        private const val BAR_GAP = 2
        private const val HIST_H = 22
        const val TEXT = 0xFFF2F2F4.toInt()
        const val MUTED = 0xFFB4B5BC.toInt()
        const val RED = 0xFFFF6B6B.toInt()
        const val AMBER = 0xFFFFC857.toInt()
    }
}

/** Where the overlay starts: top left; bottom right on a [dual] screen model, clear of Pocket Hinge's rail and title. */
internal fun overlayStart(dual: Boolean) = OverlayPosition(if (dual) OverlayAnchor.BOTTOM_END else OverlayAnchor.TOP_START)

/**
 * Where the overlay sits on this model: the saved spot or old corner, else [overlayStart]. The start is not
 * saved, so a backup made on a dual screen model does not move the overlay on another one.
 */
internal fun TdpSettings.overlaySpot(landscape: Boolean, dual: Boolean): OverlayPosition {
    val saved = (if (landscape) overlayLandscape else overlayPortrait) != null || overlayCorner != OverlayCorner.TOP_START
    return if (saved) overlayPosition(landscape) else overlayStart(dual)
}

/**
 * The overlay window over every app (the game included). It never takes touches or focus, so the
 * game keeps all input; it moves only in [MoveView]'s move mode. Needs "Display over other apps".
 */
class OverlayWindow(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var view: ReadoutView? = null
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // Android 12+ drops touches passing through an app overlay more opaque than 0.8; 12 does not clamp it.
        alpha = 0.8f
    }

    fun show(readout: Readout, description: String, settings: TdpSettings, dual: Boolean) {
        if (!Settings.canDrawOverlays(context)) return hide()
        val v = view ?: ReadoutView(context).also {
            view = it
            runCatching { wm.addView(it, params) }
        }
        v.readout = readout
        v.contentDescription = description
        val screen = wm.currentWindowMetrics.bounds
        v.fitTo(settings.overlayScale / 100f, screen.width(), screen.height(), margin(context))
        val landscape = screen.width() > screen.height()
        val (x, y) = OverlayPlace.topLeft(
            settings.overlaySpot(landscape, dual), screen.width(), screen.height(), v.measuredWidth, v.measuredHeight, margin(context),
        )
        if (x != params.x || y != params.y) {
            params.x = x
            params.y = y
            runCatching { wm.updateViewLayout(v, params) }
        }
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    companion object {
        fun margin(context: Context) = (12 * context.resources.displayMetrics.density).toInt()
    }
}

/**
 * Move mode: a full-screen window that, unlike the overlay, takes touches and keys. It dims the
 * screen, shows the anchors and the overlay with a ring; drag or D-pad moves it (8 dp a press,
 * 24 dp held), released within 24 dp of an anchor it snaps there; L1/R1 make it a size step smaller or
 * larger. A, 30 s without input or [end] saves the spot and size, B drops both, Y goes to [corner], where
 * the overlay starts on this model (the size stays). [onDone] gets the new spot and size, or nulls for none.
 */
@SuppressLint("ViewConstructor")
class MoveView(
    context: Context,
    readout: Readout,
    private val start: OverlayPosition,
    private val corner: OverlayPosition,
    startSize: Int,
    private val onDone: (OverlayPosition?, Int?) -> Unit,
) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density
    private val margin = OverlayWindow.margin(context)
    private val snap = (24 * dp).toInt()
    private val item = ReadoutView(context).apply { this.readout = readout }
    private var x0 = 0
    private var y0 = 0
    private var placed = false
    private var done = false
    private val hint = context.getString(R.string.ov_move_hint)
    private var size = OverlaySize.clamp(startSize)
    /** Until when the size chip shows (uptime ms). */
    private var chipUntil = 0L

    private val scrim = Paint().apply { color = 0x73000000 }
    private val guide = Paint().apply { color = 0x4DFFFFFF; strokeWidth = dp; pathEffect = DashPathEffect(floatArrayOf(4 * dp, 4 * dp), 0f) }
    private val anchor = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
    private val near = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF6A2B.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF6A2B.toInt(); style = Paint.Style.STROKE; strokeWidth = 3 * dp }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6111214.toInt() }
    private val hintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ReadoutView.TEXT
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        typeface = ResourcesCompat.getFont(context, R.font.inter)
    }
    private val timeout = Runnable { end() }

    init {
        setWillNotDraw(false)
        isFocusable = true
        isFocusableInTouchMode = true
        addView(item, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
        poke()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(timeout)
        super.onDetachedFromWindow()
    }

    private fun poke() {
        removeCallbacks(timeout)
        postDelayed(timeout, TIMEOUT_MS)
    }

    private fun spot() = OverlayPlace.position(x0, y0, width, height, item.measuredWidth, item.measuredHeight, margin, snap)

    private fun moveTo(p: OverlayPosition) {
        val (x, y) = OverlayPlace.topLeft(p, width, height, item.measuredWidth, item.measuredHeight, margin)
        moveTo(x, y)
    }

    private fun moveTo(x: Int, y: Int) {
        x0 = OverlayPlace.inside(x, width, item.measuredWidth, margin)
        y0 = OverlayPlace.inside(y, height, item.measuredHeight, margin)
        item.x = x0.toFloat()
        item.y = y0.toFloat()
        invalidate()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (!placed && width > 0) {
            placed = true
            item.fitTo(size / 100f, width, height, margin)
            moveTo(start)
        }
    }

    private var dragX = 0f
    private var dragY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        poke()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragX = e.rawX; dragY = e.rawY }
            MotionEvent.ACTION_MOVE -> {
                moveTo(x0 + (e.rawX - dragX).toInt(), y0 + (e.rawY - dragY).toInt())
                dragX = e.rawX
                dragY = e.rawY
            }
            MotionEvent.ACTION_UP -> moveTo(spot())
        }
        return true
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        poke()
        if (e.action != KeyEvent.ACTION_DOWN) return true
        val step = ((if (e.repeatCount > 0) 24 else 8) * dp).toInt()
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> moveTo(x0 - step, y0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveTo(x0 + step, y0)
            KeyEvent.KEYCODE_DPAD_UP -> moveTo(x0, y0 - step)
            KeyEvent.KEYCODE_DPAD_DOWN -> moveTo(x0, y0 + step)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> finish(spot())
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> finish(null)
            KeyEvent.KEYCODE_BUTTON_Y -> moveTo(corner)
            KeyEvent.KEYCODE_BUTTON_L1 -> resize(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> resize(1)
        }
        return true
    }

    /** One size step, in place: the spot (anchor and offset) stays, so a corner stays a corner. */
    private fun resize(by: Int) {
        if (!placed) return
        val p = spot()
        size = OverlaySize.step(size, by)
        item.fitTo(size / 100f, width, height, margin)
        moveTo(p)
        chipUntil = SystemClock.uptimeMillis() + CHIP_MS
        postDelayed(::invalidate, CHIP_MS)
    }

    /** Ends it as the timeout does; before the first layout there is no spot of its own to save. */
    fun end() = finish(if (placed) spot() else null)

    private fun finish(p: OverlayPosition?) {
        if (done) return
        done = true
        onDone(p, p?.let { size })
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, scrim)
        canvas.drawLine(w / 2, 0f, w / 2, h, guide)
        canvas.drawLine(0f, h / 2, w, h / 2, guide)
        val iw = item.measuredWidth
        val ih = item.measuredHeight
        val nearest = spot().takeIf { it.dx == 0f && it.dy == 0f }?.anchor
        for (a in OverlayAnchor.entries) {
            // The point of the overlay that sits on this anchor (its matching corner or edge middle).
            val (ax, ay) = OverlayPlace.topLeft(OverlayPosition(a), width, height, iw, ih, margin)
            val cx = ax + a.x * iw
            val cy = ay + a.y * ih
            if (a == nearest) canvas.drawCircle(cx, cy, 5 * dp, near) else canvas.drawCircle(cx, cy, 4 * dp, anchor)
        }
        // Wraps between its parts rather than being cut on a narrow (portrait) screen.
        val lines = wrap(hint.split(GAP), w - 64 * dp)
        val tw = lines.maxOf { hintText.measureText(it) }
        val lh = hintText.fontSpacing
        val ph = 36 * dp - lh + lh * lines.size
        val box = RectF(w / 2 - tw / 2 - 16 * dp, h - ph - 16 * dp, w / 2 + tw / 2 + 16 * dp, h - 16 * dp)
        canvas.drawRoundRect(box, minOf(ph / 2, 18 * dp), minOf(ph / 2, 18 * dp), pill)
        val top = box.centerY() - lh * lines.size / 2
        lines.forEachIndexed { i, l ->
            canvas.drawText(l, w / 2 - tw / 2, top + lh * i + lh / 2 - (hintText.descent() + hintText.ascent()) / 2, hintText)
        }
    }

    private fun wrap(parts: List<String>, max: Float): List<String> {
        val out = mutableListOf<String>()
        for (part in parts) {
            val joined = out.lastOrNull()?.let { it + GAP + part }
            if (joined != null && hintText.measureText(joined) <= max) out[out.lastIndex] = joined else out += part
        }
        return out
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val r = RectF(x0 - 3 * dp, y0 - 3 * dp, x0 + item.measuredWidth + 3 * dp, y0 + item.measuredHeight + 3 * dp)
        canvas.drawRoundRect(r, 13 * dp, 13 * dp, ring)
        if (SystemClock.uptimeMillis() < chipUntil) {
            val text = context.getString(R.string.ov_size_value, size)
            val cw = hintText.measureText(text) + 20 * dp
            val ch = 28 * dp
            // Under the overlay, or over it when there is no room below.
            val below = r.bottom + 8 * dp + ch <= height
            val cy = if (below) r.bottom + 8 * dp else r.top - 8 * dp - ch
            val cx = (r.centerX() - cw / 2).coerceIn(0f, (width - cw).coerceAtLeast(0f))
            val chip = RectF(cx, cy, cx + cw, cy + ch)
            canvas.drawRoundRect(chip, ch / 2, ch / 2, pill)
            canvas.drawText(text, cx + 10 * dp, chip.centerY() - (hintText.descent() + hintText.ascent()) / 2, hintText)
        }
    }

    companion object {
        private const val TIMEOUT_MS = 30_000L
        private const val CHIP_MS = 1_000L
        /** What separates the hint's parts in the string resource: an em space, which aapt keeps (it folds repeated spaces). */
        private const val GAP = "\u2003"

        fun params() = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
    }
}
