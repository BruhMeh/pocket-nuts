package com.brumeh.pocketnuts.tdp

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.device.CpuPolicy
import com.brumeh.pocketnuts.ui.theme.OkColor
import com.brumeh.pocketnuts.ui.theme.PocketNutsTheme
import com.brumeh.pocketnuts.ui.theme.WarnColor
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date

/** One window on a display, from `dumpsys window windows`: who owns it. */
data class DisplayWindow(val pkg: String, val uid: Int?)

/**
 * Who has the Pocket DS's bottom screen. Our live screen covers it, and a dual-screen emulator's
 * bottom window (melonDS) sits under AYANEO's launcher overlay, so the window list decides.
 */
object BottomScreen {
    const val COMMAND = "dumpsys window windows"

    /** The windows on [display], top first. */
    fun windows(dump: String, display: Int): List<DisplayWindow> =
        dump.split(Regex("""\n\s*Window #\d+ """)).drop(1).mapNotNull { block ->
            val d = Regex("""mDisplayId=(\d+)""").find(block)?.groupValues?.get(1)?.toIntOrNull()
            val pkg = Regex("""package=(\S+)""").find(block)?.groupValues?.get(1) ?: return@mapNotNull null
            if (d != display) return@mapNotNull null
            DisplayWindow(pkg, Regex("""mOwnerUid=(\d+)""").find(block)?.groupValues?.get(1)?.toIntOrNull())
        }

    /** Something other than AYANEO, the system or us is on it: an emulator's bottom screen, an app. */
    fun taken(windows: List<DisplayWindow>, own: String): Boolean = windows.any { w ->
        w.pkg != own && !w.pkg.startsWith("com.ayaneo.") && w.pkg != "android" && w.pkg != "com.android.systemui" &&
            (w.uid ?: Int.MAX_VALUE) >= 10_000
    }

    /** AYANEO added its overlay again above ours: ours has to be added again to be on top. */
    fun coveredByAyaneo(windows: List<DisplayWindow>, own: String): Boolean {
        val ours = windows.indexOfFirst { it.pkg == own }
        return ours > 0 && windows.subList(0, ours).any { it.pkg == "com.ayaneo.home" }
    }
}

/** The FPS of the last [SIZE] control cycles (2 minutes) of one game, with what AutoTDP did. */
class FpsHistory {
    data class Sample(val fps: Double, val action: AutoAction?)

    private var key: String? = null
    private val ring = ArrayDeque<Sample>()
    val samples: List<Sample> get() = ring.toList()

    fun add(game: String?, fps: Double?, action: AutoAction?) {
        if (game != key) {
            ring.clear()
            key = game
        }
        if (fps == null) return
        ring.addLast(Sample(fps, action))
        if (ring.size > SIZE) ring.removeFirst()
    }

    companion object {
        const val SIZE = 60
    }
}

/** What the live screen shows; filled by the service each cycle. */
data class LiveData(
    val runtime: TdpRuntime = TdpRuntime(),
    val settings: TdpSettings = TdpSettings(),
    val history: List<FpsHistory.Sample> = emptyList(),
    val cpu: List<CpuPolicy> = emptyList(),
    val game: String = "",
)

/**
 * The live screen on the Pocket DS's bottom display: a touchable window that never takes focus, so
 * the controller stays on the game on the top screen (spike NUTS-043), opaque over AYANEO's
 * launcher. The service shows and hides it ([LiveScreenWindow.show], [LiveScreenWindow.hide]).
 */
class LiveScreenWindow(
    private val context: Context,
    private val repo: TdpRepository,
    private val onHide: () -> Unit,
) {
    val data = MutableStateFlow(LiveData())
    private var view: ComposeView? = null
    private var owner: WindowOwner? = null
    private var wm: WindowManager? = null

    val shown: Boolean get() = view != null

    /** The display the live screen goes on: the first that is not the default one. */
    fun displayId(): Int? = context.getSystemService(DisplayManager::class.java)?.displays
        ?.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }?.displayId

    fun show() {
        if (view != null) return
        val display = context.getSystemService(DisplayManager::class.java)?.displays
            ?.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY } ?: return
        val windowContext = context.createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        val manager = windowContext.getSystemService(WindowManager::class.java)
        val o = WindowOwner().also { it.start() }
        val v = ComposeView(windowContext).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { PocketNutsTheme { LiveScreen(data, repo, onHide) } }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Touchable, never focusable: a tap leaves the pad on the game (spike: focus stayed on display 0).
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE,
        ).apply { title = "PocketNutsLive" }
        if (runCatching { manager.addView(v, params) }.isFailure) {
            o.stop()
            return
        }
        view = v
        owner = o
        wm = manager
    }

    fun hide() {
        view?.let { v -> runCatching { wm?.removeView(v) } }
        owner?.stop()
        view = null
        owner = null
        wm = null
    }
}

/** A lifecycle for a Compose view in a service window, which has no activity to provide one. */
private class WindowOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    fun start() {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun stop() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

@Composable
private fun LiveScreen(data: MutableStateFlow<LiveData>, repo: TdpRepository, onHide: () -> Unit) {
    val d by data.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    // A Surface gives the text its colour: MaterialTheme alone leaves LocalContentColor black, and in this
    // window (no Scaffold) titles, the FPS figure and the tab labels were near-black on the dark panels.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Box(Modifier.weight(1f)) {
            if (tab == 0) LiveTab(d) else ControlsTab(d, repo)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TabButton(stringResource(R.string.ds_tab_live), tab == 0, Modifier.weight(1f)) { tab = 0 }
            TabButton(stringResource(R.string.ds_tab_controls), tab == 1, Modifier.weight(1f)) { tab = 1 }
            TabButton(stringResource(R.string.ds_hide), false, Modifier.weight(1f), onHide)
        }
    }
    }
}

@Composable
private fun TabButton(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private val Tabular = TextStyle(fontFeatureSettings = "tnum")

@Composable
private fun LiveTab(d: LiveData) {
    val r = d.runtime
    val t = r.live
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.game, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1)
            val battery = context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
            val profile = r.activeProfile?.let { d.game } ?: stringResource(R.string.tdp_default)
            val style = r.autoFps?.let { stringResource(styleName(d.settings.capsFor(r.activeProfile).autoStyle)) } ?: "–"
            Text(
                stringResource(R.string.ds_status, profile, style, battery, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())),
                style = MaterialTheme.typography.bodySmall.merge(Tabular),
                color = muted,
            )
        }
        r.systemLimit?.let { lim ->
            Text("● " + stringResource(R.string.ov_system_limit_full) + ": ${lim.mhz}/${lim.maxMhz} MHz", color = Color(ReadoutView.RED), style = MaterialTheme.typography.bodyMedium)
        } ?: r.autoFps?.takeIf { r.outOfReach }?.let {
            Text("● " + stringResource(R.string.tdp_out_of_reach, it), color = WarnColor, style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(r.fps?.let { "%.0f".format(it) } ?: "–", style = TextStyle(fontSize = 64.sp, fontWeight = FontWeight.Bold).merge(Tabular))
                    Text(shownTarget(r)?.let { " / $it FPS" } ?: " FPS", color = muted, modifier = Modifier.padding(bottom = 12.dp))
                }
                Text(
                    stringResource(R.string.ds_low_late, r.low1?.let { "%.0f".format(it) } ?: "–", r.late?.toString() ?: "–"),
                    style = MaterialTheme.typography.bodySmall.merge(Tabular),
                    color = muted,
                )
                if (d.history.isEmpty()) Text(stringResource(R.string.ds_collecting), color = muted, modifier = Modifier.height(96.dp))
                else FpsLine(d.history, r.autoFps, Modifier.fillMaxWidth().height(96.dp))
                Text(stringResource(R.string.ds_fps_history), style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Tile(stringResource(R.string.ds_tile_cpu)) {
                    d.cpu.forEach { p ->
                        val now = t?.cpuMhz?.get(p.id) ?: 0
                        val cap = t?.cpuCapMhz?.get(p.id) ?: 0
                        ClockBar("${cores(p)}", now, cap, p.hwMax / 1000, r.cpuLoad[p.id])
                    }
                }
                t?.gpuMhz?.let { mhz -> Tile(stringResource(R.string.ds_tile_gpu)) { ClockBar("", mhz, t.gpuCapMhz ?: 0, maxOf(t.gpuCapMhz ?: mhz, mhz), t.gpuBusy) } }
                Tile(stringResource(R.string.ds_tile_temp)) {
                    Text(
                        listOfNotNull(t?.cpuTemp?.let { "CPU %.0f°".format(it) }, t?.gpuTemp?.let { "GPU %.0f°".format(it) }, t?.skinTemp?.let { "skin %.0f°".format(it) }, t?.fanRpm?.let { "fan $it" })
                            .joinToString("  "),
                        style = MaterialTheme.typography.bodyMedium.merge(Tabular),
                    )
                }
                Tile(stringResource(R.string.ds_tile_battery)) {
                    Text(
                        t?.watts?.let { w -> "%.1f W".format(w) + (t.batteryMinutes?.let { "  ·  " + context.getString(R.string.ds_time_left, "%dh%02d".format(it / 60, it % 60)) } ?: "") }
                            ?: stringResource(R.string.ov_charging),
                        style = MaterialTheme.typography.bodyMedium.merge(Tabular),
                    )
                }
            }
        }
    }
}

@Composable
private fun Tile(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

/** MHz as a bar against the top clock, the cap as a tick, then MHz and load. */
@Composable
private fun ClockBar(label: String, mhz: Int, cap: Int, top: Int, load: Int?) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val fill = MaterialTheme.colorScheme.onSurface
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.weight(1f).height(8.dp)) {
            val y = size.height / 2
            drawLine(track, Offset(0f, y), Offset(size.width, y), size.height)
            if (top > 0) {
                drawLine(fill, Offset(0f, y), Offset(size.width * (mhz.toFloat() / top).coerceIn(0f, 1f), y), size.height)
                if (cap in 1 until top) {
                    val x = size.width * cap / top
                    drawLine(WarnColor, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                }
            }
        }
        Text("$mhz" + (load?.let { "  $it%" } ?: ""), style = MaterialTheme.typography.bodySmall.merge(Tabular))
    }
}

/** The FPS of the last cycles as a line, the target dashed, ▼/▲ under the cycles AutoTDP cut or raised. */
@Composable
private fun FpsLine(history: List<FpsHistory.Sample>, target: Int?, modifier: Modifier) {
    val line = MaterialTheme.colorScheme.onSurface
    val dash = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        val top = (listOfNotNull(target?.toDouble()) + history.map { it.fps }).maxOrNull()?.times(1.1)?.coerceAtLeast(1.0) ?: return@Canvas
        val marks = 10.dp.toPx()
        val h = size.height - marks
        fun x(i: Int) = size.width * i / (FpsHistory.SIZE - 1)
        fun y(f: Double) = (h * (1 - f / top)).toFloat()
        target?.let { drawLine(dash, Offset(0f, y(it.toDouble())), Offset(size.width, y(it.toDouble())), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))) }
        val path = Path()
        history.forEachIndexed { i, s -> if (i == 0) path.moveTo(x(i), y(s.fps)) else path.lineTo(x(i), y(s.fps)) }
        drawPath(path, line, style = Stroke(2.dp.toPx()))
        history.forEachIndexed { i, s ->
            val down = s.action == AutoAction.CUT
            if (!down && s.action != AutoAction.RAISED) return@forEachIndexed
            val cx = x(i)
            val tri = Path().apply {
                if (down) { moveTo(cx - 4f, h + 2f); lineTo(cx + 4f, h + 2f); lineTo(cx, marks + h - 2f) }
                else { moveTo(cx - 4f, marks + h - 2f); lineTo(cx + 4f, marks + h - 2f); lineTo(cx, h + 2f) }
                close()
            }
            drawPath(tri, if (down) dash else OkColor)
        }
    }
}

/** The quick panel's rows, by touch; changes go to the game's profile (made from Default on the first one). */
@Composable
private fun ControlsTab(d: LiveData, repo: TdpRepository) {
    val key = d.runtime.activeProfile ?: d.runtime.foreground
    val caps = d.settings.capsFor(key?.takeIf { it in d.settings.games })
    fun edit(transform: (ClockCaps) -> ClockCaps) = repo.update { s ->
        if (key == null) s.copy(default = transform(s.default))
        else s.copy(games = s.games + (key to transform(s.games[key] ?: s.default)))
    }
    Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.ds_controls_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!d.settings.enabled) {
            Text(stringResource(R.string.ds_ctl_off_reason), style = MaterialTheme.typography.bodySmall, color = WarnColor)
        } else {
            AutoRow(displayRates().maxOrNull() ?: 60, caps.autoFps, caps.autoStyle, compact = true, onSet = { fps -> edit { it.copy(autoFps = fps) } }, onStyle = { style -> edit { it.copy(autoStyle = style) } })
            if (repo.fanDriver != null) FanRow(caps.fan, d.runtime.fanCustom, compact = true) { mode -> edit { it.copy(fan = mode) } }
        }
        if (key != null) OverlayRow(caps.overlay, compact = true) { mode -> edit { it.copy(overlay = mode) } }
    }
}

private fun styleName(s: AutoStyle) = when (s) {
    AutoStyle.CONSERVATIVE -> R.string.tdp_style_smooth
    AutoStyle.MODERATE -> R.string.tdp_style_balanced
    AutoStyle.AGGRESSIVE -> R.string.tdp_style_aggressive
}

private fun cores(p: CpuPolicy) = if (p.cpus.size > 1) "${p.cpus.first()}-${p.cpus.last()}" else p.cpus.joinToString()
