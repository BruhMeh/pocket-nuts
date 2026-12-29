package com.brumeh.pocketnuts.screens

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeTestRule
import com.brumeh.pocketnuts.MainActivity
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.device.DeviceRepository
import com.brumeh.pocketnuts.shell.ProcessShell
import com.brumeh.pocketnuts.shell.ShellResult
import com.brumeh.pocketnuts.shell.XsuShell
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.time.Duration

/** A window the app runs in, in dp, at that device's density. */
enum class Size(val w: Int, val h: Int, val dpi: Int, val land: Boolean = true) {
    DMG(551, 480, 360),
    BLOCK(548, 411, 280), // Konkr Pocket Block, 960x720: the tightest near-square one
    WIDE(853, 480, 360), // 16:9: Pocket S, S2 Pro
    PAM(640, 480, 320), // 4:3
    MICRO(640, 427, 240), // Micro Classic, MICRO 2 (its panel rotated), KPA
    VERT(545, 490, 470), // Pocket VERT, measured on the device: landscape, almost the DMG's shape
    PORTRAIT(427, 640, 240, land = false), // a MICRO 2 whose panel a game left unrotated: no side menu
    DS(880, 495, 466), // the DS's top screen, 2560x1440
}

/** The root shell of the device, without a device: remembers every command and answers the reads the app makes. */
@Implements(ProcessShell::class)
class FakeShell {
    @RealObject lateinit var real: ProcessShell

    @Implementation suspend fun isReady(): Boolean = on && real is XsuShell

    @Implementation suspend fun exec(command: String, timeoutMs: Long): ShellResult {
        commands += command
        if (takes > 0) kotlinx.coroutines.delay(takes)
        // Android's Night Light reads back the temperature written last.
        Regex("put secure night_display_color_temperature (\\d+)").find(command)?.let { k -> display = display.lines().mapIndexed { i, l -> if (i == 1) k.groupValues[1] else l }.joinToString("\n") }
        onPanel?.takeIf { "display.qservice" in command }?.let { return ShellResult(0, it(command)) }
        return ShellResult(if (fails?.let { it in command } == true) 1 else 0, answer(command))
    }

    companion object {
        var on = true
        /** The device can limit charging (Qualcomm's restrict_chg). */
        var charge = false
        /** Packages on the device and whether each is installed for the user. */
        var packages: Map<String, Boolean> = emptyMap()
        /** What the vendor display service's script answers. */
        var panel = "panel=ok"
        /** In its place, to act while a script runs or to answer each one in its own way. */
        var onPanel: (suspend (String) -> String)? = null
        /** The system's own display settings, as [com.brumeh.pocketnuts.optimize.DisplayState.COMMAND] reads them. */
        var display = ""
        /** Other answers, by a part of the command. */
        var answers: Map<String, String> = emptyMap()
        /** Commands holding this end with an error. */
        var fails: String? = null
        /** How long a command takes, in ms: at 0 it ends within a frame, before the screen can show it running. */
        var takes = 0L
        /** Looks that still see a watchdog of an earlier process at work. */
        var leftovers = 0
        val commands: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()

        fun answer(command: String): String = when {
            command.trim() == "id -u" -> "0"
            com.brumeh.pocketnuts.tdp.Watchdog.LOOKED in command -> (if (leftovers-- > 0) "/proc/99999999\n" else "") + com.brumeh.pocketnuts.tdp.Watchdog.LOOKED
            // The charge limit's detection: one switch found, or none.
            "restrict_chg" in command && "echo qcom" in command -> if (charge) "qcom" else ""
            // Debloat's one read: all packages, the installed ones, the disabled ones. (The optimizations' read lists packages too.)
            "pm list packages -u" in command && "cgroup.freeze" !in command -> listOf(
                packages.keys, packages.filterValues { it }.keys, emptySet(),
            ).joinToString("\n---AYA-SEP---\n") { set -> set.joinToString("\n") { "package:$it" } }
            "service call SurfaceFlinger" in command -> "Result: Parcel(NULL)"
            "display.qservice" in command -> panel
            command == com.brumeh.pocketnuts.optimize.DisplayState.COMMAND -> display
            else -> answers.entries.firstOrNull { it.key in command }?.value.orEmpty()
        }
    }
}

/**
 * One control or D-pad stop on screen. [whole]: nothing cuts it, neither its card, the list's edge nor the window.
 * [slider]: Left and Right change its value. [icon]: a control without text of its own (an icon button).
 * [tall]: taller than the page that scrolls it, so it is never whole on screen. [lazy]: a row of a lazy list.
 */
class Spot(
    val id: String, val label: String, val clickable: Boolean, val enabled: Boolean, val focused: Boolean, val rail: Boolean,
    val whole: Boolean, val shown: Rect, val full: Rect, val slider: Boolean = false, val icon: Boolean = false,
    val tall: Boolean = false, val lazy: Boolean = false,
) {
    fun named(id: String) = Spot(id, label, clickable, enabled, focused, rail, whole, shown, full, slider, icon, tall, lazy)

    override fun toString() = "$id [shown $shown of $full]"
}

/**
 * The real app (MainActivity, its view models, its key handling) in a window of [size], driven by key events only.
 * The app's two clocks, Compose's and Android's, move together one frame at a time, so a press has an exact time.
 * The device is a Pocket DMG with root; the window's shape is [size]'s.
 */
class Handheld(
    private val rule: ComposeTestRule, val size: Size, lang: String = "en", scale: Float = 1f,
    root: Boolean = true, removed: Set<String> = emptySet(), prefs: (android.content.Context) -> Unit = {}, charge: Boolean = false,
    info: DeviceInfo = DMG_INFO,
) : AutoCloseable {
    private val app get() = RuntimeEnvironment.getApplication()
    private val controller: org.robolectric.android.controller.ActivityController<MainActivity>
    val activity: MainActivity get() = controller.get()

    init {
        // No test reaches the network: every connection goes to a closed local port.
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI) = listOf(if (uri.host == "127.0.0.1") Proxy.NO_PROXY else Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)))
            override fun connectFailed(uri: URI, sa: SocketAddress, e: java.io.IOException) = Unit
        })
        // The app reads the model once per process, before a test starts: each test sets its own (a Pocket DMG unless it says).
        val held = DeviceInfo::class.java.getDeclaredField("current\$delegate").apply { isAccessible = true }.get(null)
        org.robolectric.util.ReflectionHelpers.setField(held, "_value", info)
        org.robolectric.util.ReflectionHelpers.setField(app as PocketNutsApp, "devices", DeviceRepository(app))
        // Each test's clock starts over: a time noted by the one before would lie ahead, and A would be taken as too soon.
        org.robolectric.util.ReflectionHelpers.setField(com.brumeh.pocketnuts.ui.FocusPlaced, "at", null)
        FakeShell.on = root
        FakeShell.charge = charge
        FakeShell.packages = preset().associateWith { it !in removed }
        FakeShell.answers = emptyMap()
        FakeShell.fails = null
        FakeShell.takes = 0
        FakeShell.leftovers = 0
        FakeShell.commands.clear()
        // Home counts the preset's apps this firmware ships through the package manager, removed ones included.
        FakeShell.packages.keys.forEach { pkg ->
            shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
                packageName = pkg
                applicationInfo = android.content.pm.ApplicationInfo().also { it.packageName = pkg; it.nonLocalizedLabel = pkg.substringAfterLast('.') }
            })
        }
        RuntimeEnvironment.setQualifiers("$lang-w${size.w}dp-h${size.h}dp-${if (size.land) "land" else "port"}-${size.dpi}dpi")
        RuntimeEnvironment.setFontScale(scale)
        app.getSharedPreferences("ui", 0).edit().putBoolean("onboarded", true).commit()
        app.getSharedPreferences("update", 0).edit().putLong("checked_at", Long.MAX_VALUE / 2).commit()
        prefs(app)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        // The handheld's own pad: with one, the app leaves touch mode by itself at start.
        val pad = org.robolectric.shadows.ShadowInputDevice.makeInputDeviceNamed("Pad")
        org.robolectric.util.ReflectionHelpers.setField(pad, "mId", PAD)
        org.robolectric.util.ReflectionHelpers.setField(pad, "mSources", InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_DPAD)
        shadowOf(app.getSystemService(android.hardware.input.InputManager::class.java)).addInputDevice(pad)
        rule.mainClock.autoAdvance = false
        // androidx keeps the first application it saw in a static: the next test's view models would live in the last test's app.
        org.robolectric.util.ReflectionHelpers.setStaticField(androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java, "_instance", null)
        controller = Robolectric.buildActivity(MainActivity::class.java)
        // Left open, the app would keep the next test waiting for it without end.
        try {
            controller.setup().windowFocusChanged(true)
            // Else every frame a view asks for moves Android's clock on its own, away from Compose's.
            org.robolectric.shadows.ShadowChoreographer.setPaused(true)
            org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(FRAME))
            until("the first page has focus") { focused() != null }
            settle()
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    /** The app goes to the background and comes back (another app in front a moment): what it reads on resume is read again. */
    fun resume() {
        controller.pause().resume()
        settle()
    }

    override fun close() {
        // Keep screen on (maintenance) makes Android's window start its resize thread; Robolectric's reset waits for it without end.
        org.robolectric.shadows.ShadowLooper.getAllLoopers().filter { it.thread.javaClass.simpleName == "BackdropFrameRenderer" }.forEach { it.quit() }
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        // Shared with tests that build no Handheld: a slow or failing shell must not reach them.
        FakeShell.takes = 0
        FakeShell.fails = null
        FakeShell.leftovers = 0
        // State written while closing: left pending, the next test waits for it without end.
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
    }

    fun text(name: String, vararg args: Any): String = activity.getString(activity.resources.getIdentifier(name, "string", activity.packageName).also { check(it != 0) { "no string $name" } }, *args)

    /** A string as written, its placeholders unfilled: for the part of a label before its number. */
    fun raw(name: String): String = activity.resources.getString(activity.resources.getIdentifier(name, "string", activity.packageName).also { check(it != 0) { "no string $name" } })

    fun plural(name: String, n: Int, vararg args: Any): String = activity.resources.getQuantityString(activity.resources.getIdentifier(name, "plurals", activity.packageName).also { check(it != 0) { "no plural $name" } }, n, *args)

    // --- time ---

    fun frame() {
        rule.mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FRAME))
    }

    fun frames(ms: Long) = repeat(((ms + FRAME - 1) / FRAME).toInt()) { frame() }

    /**
     * Until the screen has looked the same for [quiet] frames, give or take [STILL] px. Work on other threads gets a
     * little real time each frame.
     */
    fun settle(quiet: Int = 10) {
        var same = 0
        var last = emptyList<Spot>()
        repeat(300) {
            frame()
            Thread.sleep(1)
            val now = spots(named = false)
            if (still(last, now)) same++ else { same = 0; last = now }
            if (same >= quiet) return
        }
        error("the screen never settles: $last")
    }

    private fun still(a: List<Spot>, b: List<Spot>) = a.size == b.size && a.indices.all { i ->
        a[i].id == b[i].id && a[i].focused == b[i].focused && a[i].enabled == b[i].enabled &&
            kotlin.math.abs(a[i].shown.top - b[i].shown.top) <= STILL && kotlin.math.abs(a[i].shown.left - b[i].shown.left) <= STILL &&
            kotlin.math.abs(a[i].shown.bottom - b[i].shown.bottom) <= STILL
    }

    fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "never: $what. On screen: ${spots()}" }
            frame()
            Thread.sleep(2)
        }
    }

    /** The window's ViewRootImpl: Android's input stage and touch mode live there. */
    private fun viewRoot(): Any = org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity.window.decorView, "getViewRootImpl")

    // --- keys ---

    private val fallback = HashMap<Int, Long>()

    /**
     * What Android does with a pad key: the window gets it first; one it leaves unhandled comes back as its key map's
     * fallback (Generic.kcm), with the same down time. A press whose down was handled gets none on its release.
     */
    private fun send(action: Int, code: Int, downAt: Long) {
        val now = SystemClock.uptimeMillis()
        fun event(code: Int, flags: Int) = KeyEvent(downAt, now, action, code, 0, 0, PAD, 0, flags, InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_DPAD)
        // Android's input stage first: in touch mode a key leaves it, and a navigation key that only shows the focus ends there.
        val leaving = activity.window.decorView.isInTouchMode
        val consumed = org.robolectric.util.ReflectionHelpers.callInstanceMethod<Boolean>(
            viewRoot(), "checkForLeavingTouchModeAndConsume", org.robolectric.util.ReflectionHelpers.ClassParameter.from(KeyEvent::class.java, event(code, 0)),
        )
        if (leaving) path += "${name(code)} ${if (action == 0) "down" else "up"} leaves touch mode, consumed: $consumed"
        if (consumed) return
        val handled = activity.window.decorView.dispatchKeyEvent(event(code, 0))
        // An arrow nobody took with nothing focused: Android's input stage gives the window its default focus.
        if (!handled && action == KeyEvent.ACTION_DOWN && code in ARROWS && activity.window.decorView.findFocus() == null) {
            activity.window.decorView.restoreDefaultFocus()
        }
        val other = FALLBACK[code] ?: return
        if (action == KeyEvent.ACTION_DOWN) {
            if (handled) return
            fallback[code] = downAt
        } else if (fallback.remove(code) == null) return
        activity.window.decorView.dispatchKeyEvent(event(other, KeyEvent.FLAG_FALLBACK or if (handled) KeyEvent.FLAG_CANCELED else 0))
    }

    /** One press held [hold] ms, without waiting after it. */
    fun tap(code: Int, hold: Long = 60) {
        val at = SystemClock.uptimeMillis()
        send(KeyEvent.ACTION_DOWN, code, at)
        frames(hold)
        send(KeyEvent.ACTION_UP, code, at)
    }

    /** One press, and the screen settled after it. */
    fun press(code: Int, times: Int = 1) = repeat(times) {
        tap(code)
        settle()
        path += name(code) + " -> " + (focused()?.let { if (it.whole) it.id else "$it, cut" } ?: "nothing focused")
    }

    /** A finger on the control whose text starts with [label]: the window leaves key mode, as on the device. */
    fun touch(label: String) {
        val s = page().firstOrNull { it.label.startsWith(label) && it.clickable } ?: error("no control $label to touch: ${page()}")
        touchAt(s.shown.center.x, s.shown.center.y)
        path += "touch $label -> " + (focused()?.id ?: "nothing focused")
    }

    /** A tap at a point of the window, in px. */
    fun touchAt(x: Float, y: Float) = finger(listOf(Offset(x, y), Offset(x, y)))

    /** A finger put down at [fromY], moved to [toY] and lifted, at [x]: scrolls a page. */
    fun drag(x: Float, fromY: Float, toY: Float) = finger((0..10).map { Offset(x, fromY + (toY - fromY) * it / 10) })

    private fun finger(points: List<Offset>) {
        val view = activity.window.decorView
        // Android enters touch mode before a touch reaches the window; events sent to the view directly skip that.
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Boolean>(
            viewRoot(), "ensureTouchMode", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true),
        )
        val at = SystemClock.uptimeMillis()
        fun ev(a: Int, p: Offset) = android.view.MotionEvent.obtain(at, SystemClock.uptimeMillis(), a, p.x, p.y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        view.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, points.first()))
        for (p in points.drop(1)) { frame(); view.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, p)) }
        frames(48)
        view.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, points.last()))
        settle()
    }

    /** Every settled press and where the focus was after it, for a failure's message. */
    val path = mutableListOf<String>()

    /** The window as a picture, for a failure. */
    fun picture(file: File) {
        val bitmap = kept ?: draw()
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun draw(): android.graphics.Bitmap {
        val view = activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        return bitmap
    }

    private var kept: android.graphics.Bitmap? = null

    /**
     * Keeps the window as it is now for the failure's picture, once: a case that collects every bad step and fails at
     * the end shows its first one, not the screen it ended on.
     */
    fun keepPicture(step: String) {
        if (kept != null) return
        kept = draw()
        keptAt = step
    }

    /** The step whose picture was kept, if any. */
    var keptAt: String? = null
        private set

    /**
     * Whether the focus ring is drawn around [s]: the accent on each of its four sides, in a band across its edge (rows
     * and sliders draw it just inside, buttons just outside; sides beyond the window are not asked). A control filled
     * with the accent is asked only outside its edge, so its fill does not count as a ring.
     */
    /** The window's pixels now, read once: width, height, ARGB by row. */
    private class Shot(val w: Int, val h: Int, val px: IntArray) {
        /** Whether the accent (the ring's colour) is anywhere in the band, null for a band outside the window. */
        fun accentIn(x0: Float, y0: Float, x1: Float, y1: Float): Boolean? {
            val l = x0.toInt().coerceAtLeast(0); val r = x1.toInt().coerceAtMost(w - 1)
            val tp = y0.toInt().coerceAtLeast(0); val bt = y1.toInt().coerceAtMost(h - 1)
            if (l >= r || tp >= bt) return null
            for (y in tp..bt) for (x in l..r) {
                val c = px[y * w + x]
                if ((c shr 16 and 0xff) > 200 && (c shr 8 and 0xff) in 70..150 && (c and 0xff) < 90) return true
            }
            return false
        }
    }

    private fun shot(): Shot {
        val view = activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        val px = IntArray(view.width * view.height)
        bitmap.getPixels(px, 0, view.width, 0, 0, view.width, view.height)
        return Shot(view.width, view.height, px)
    }

    /** Whether the accent, the ring's colour, is drawn anywhere in [r]. */
    fun accentIn(r: Rect): Boolean = shot().accentIn(r.left, r.top, r.right, r.bottom) == true

    fun ringOn(s: Spot): Boolean {
        val pic = shot()
        val px = density()
        fun band(x0: Float, y0: Float, x1: Float, y1: Float): Boolean? = pic.accentIn(x0, y0, x1, y1)
        // Where the control is drawn now: a focused control grows a little.
        val f = s.shown
        // Filled: the accent across its middle, not only at one spot (a slider's thumb).
        val filled = listOf(0.25f, 0.5f, 0.75f).all { k -> val x = f.left + f.width * k; band(x - 2, f.center.y - 2, x + 2, f.center.y + 2) == true }
        val out = 8 * px
        val inn = if (filled) 0f else 8 * px
        val mid = Rect(f.left + f.width / 3, f.top + f.height / 3, f.right - f.width / 3, f.bottom - f.height / 3)
        val sides = listOfNotNull(band(f.left - out, mid.top, f.left + inn, mid.bottom), band(f.right - inn, mid.top, f.right + out, mid.bottom))
        // A control taller than its page shows no top and bottom edge at once: its sides carry the ring.
        if (s.tall) return sides.all { it }
        return (sides + listOfNotNull(band(mid.left, f.top - out, mid.right, f.top + inn), band(mid.left, f.bottom - inn, mid.right, f.bottom + out))).all { it }
    }

    // --- what is on screen ---

    /** Every window's tree as it is now. The rule's own finders wait for idle first, which moves the clock between two presses. */
    private fun roots(): List<SemanticsNode> {
        fun under(v: android.view.View): List<SemanticsNode> = when (v) {
            is androidx.compose.ui.platform.ViewRootForTest -> listOf(v.semanticsOwner.rootSemanticsNode)
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { under(v.getChildAt(it)) }
            else -> emptyList()
        }
        return android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap(::under)
    }

    /** The window in px. */
    fun window(): Rect = roots().first().let { Rect(0f, 0f, it.size.width.toFloat(), it.size.height.toFloat()) }

    fun density(): Float = roots().first().layoutInfo.density.density

    /**
     * Every control and D-pad stop in the tree now, in reading order. A control below the list's edge is there too, but
     * not whole. [named]: each one's id carries the texts beside it (a row's title); without, the id is its own words,
     * which is enough to tell whether the screen moved and much cheaper on a long page.
     */
    fun spots(named: Boolean = true): List<Spot> {
        val out = mutableListOf<Spot>()
        for (root in roots()) {
            val px = root.layoutInfo.density.density
            val win = Rect(0f, 0f, root.size.width.toFloat(), root.size.height.toFloat())
            // The text of each list item, to name its controls: other items come and go, so theirs would not do.
            val texts = mutableListOf<Triple<LayoutInfo, Offset, String>>()
            val found = mutableListOf<Pair<LayoutInfo?, Spot>>()
            fun visit(n: SemanticsNode, list: LayoutInfo?, view: Rect?, lazy: Boolean) {
                val c = n.config
                val words = (c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")).orEmpty()
                val slider = c.getOrNull(SemanticsActions.SetProgress) != null
                val clickable = c.getOrNull(SemanticsActions.OnClick) != null || slider
                val icon = c.getOrNull(SemanticsProperties.Text) == null
                val item = generateSequence(n.layoutInfo) { it.parentInfo }.firstOrNull { it.parentInfo === list && list != null }
                if (clickable || c.getOrNull(SemanticsProperties.Focused) != null) {
                    val shown = n.boundsInRoot.intersect(win)
                    // From its centre: the focus ring's growth moves the corner, and with it the text nearest to the control.
                    val half = Offset(n.size.width / 2f, n.size.height / 2f)
                    val centre = n.layoutInfo.coordinates.localToRoot(half)
                    val full = Rect(centre - half, centre + half)
                    // A control lower than 32 dp (the shortest the app draws, a switch) is a layout that ran out of room.
                    val whole = shown.width >= full.width - 1 && shown.height >= full.height - 1 && (!clickable || full.height >= 32 * px - 1)
                    // Taller than its page, leaving no room for the ring above and below it.
                    val tall = clickable && view != null && full.height > view.height - 16 * px
                    found += item to Spot(words, words, clickable, c.getOrNull(SemanticsProperties.Disabled) == null, c.getOrNull(SemanticsProperties.Focused) == true, size.land && n.positionInRoot.x < RAIL * px - 1, whole, shown, full, slider, icon, tall, lazy)
                }
                if (named && !clickable && words.isNotEmpty() && item != null) texts += Triple(item, n.positionInRoot, words)
                val scrolls = c.getOrNull(SemanticsActions.ScrollBy) != null
                val inner = if (scrolls) n.layoutInfo else list
                val innerView = if (scrolls) n.boundsInRoot else view
                val innerLazy = lazy || c.getOrNull(SemanticsActions.ScrollToIndex) != null
                n.children.forEach { visit(it, inner, innerView, innerLazy) }
            }
            visit(root, null, null, false)
            found.mapTo(out) { (item, s) ->
                val near = texts.filter { (i, at) -> i === item && at.x <= s.full.left + 8 * px && at.y < s.full.bottom }.sortedBy { (_, at) -> (at - s.full.topLeft).getDistanceSquared() }.take(2)
                if (!named || s.rail || near.isEmpty()) s else s.named("${near.sortedBy { it.second.y }.joinToString(" / ") { it.third }} > ${s.label}")
            }
        }
        return out
    }

    fun page() = spots().filter { !it.rail }

    fun focused() = spots().firstOrNull { it.focused }

    /** The hint bar's text: where it is drawn and whether its one line is cut. Null without one. */
    fun hint(): Pair<Rect, Boolean>? {
        fun find(n: SemanticsNode): SemanticsNode? =
            n.takeIf { n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("\u24B6") } == true } ?: n.children.firstNotNullOfOrNull(::find)
        val node = roots().firstNotNullOfOrNull(::find) ?: return null
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        return node.boundsInRoot to (layouts.firstOrNull()?.hasVisualOverflow == true)
    }

    /** Every text on screen now: its words, where it is drawn (cut by its list or the window) and whether it is whole. */
    fun texts(): List<Triple<String, Rect, Boolean>> {
        val out = mutableListOf<Triple<String, Rect, Boolean>>()
        for (root in roots()) {
            val win = Rect(0f, 0f, root.size.width.toFloat(), root.size.height.toFloat())
            fun visit(n: SemanticsNode) {
                n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.takeIf { it.isNotBlank() }?.let { words ->
                    val shown = n.boundsInRoot.intersect(win)
                    out += Triple(words, shown, shown.width >= n.size.width - 1 && shown.height >= n.size.height - 1)
                }
                n.children.forEach(::visit)
            }
            visit(root)
        }
        return out
    }

    /** The back gesture: Android's back, without a key. */
    fun back() {
        activity.onBackPressedDispatcher.onBackPressed()
        settle()
        path += "back gesture -> " + (focused()?.id ?: "nothing focused")
    }

    fun shows(text: String): Boolean {
        fun has(n: SemanticsNode): Boolean = n.config.getOrNull(SemanticsProperties.Text)?.any { text in it.text } == true || n.children.any(::has)
        return roots().any(::has)
    }

    // --- moves ---

    /** Opens the section [next] places after Home with R1. */
    fun open(next: Int) {
        press(KeyEvent.KEYCODE_BUTTON_R1, next)
        if (!size.land && focused() == null) {
            // Without the side menu (portrait) a page opened by R1 has nothing focused until a key.
            unfocusedAfterR1 = true
            press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        until("the page has focus") { focused()?.rail == false }
        settle()
    }

    /** A page opened by R1 had nothing focused. */
    var unfocusedAfterR1 = false

    /**
     * Walks the whole page with the D-pad: every direction from every stop, going back over known moves to the stops
     * with one still to try. A press that only scrolls is tried again until it no longer does. Stops early on the control
     * whose text holds [to].
     *
     * A long lazy list (Debloat's 111 apps) is not walked every way from every row: its first [FULL_ROWS] rows, the first
     * row after a group's title and its last row are; every other row only by Down, so each is still reached and seen
     * whole, but no row's Left, Right or Up is pressed again past the sample.
     */
    fun walk(to: String? = null, ring: Boolean = false): Walk {
        val w = Walk()
        val moves = HashMap<String, MutableMap<Int, String>>()
        var cur = focused() ?: error("nothing focused")
        var now = cur.id
        page().forEach(w::note)
        val listRows = HashSet<String>()
        val sampled = HashSet<String>()
        fun move(key: Int) {
            val from = now
            // Left and Right set a slider's value: not a way out of it.
            if (cur.slider && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                moves.getOrPut(from) { HashMap() }[key] = from
                return
            }
            val before = cur
            var f: Spot? = null
            while (true) {
                val was = spots(named = false)
                press(key)
                // One look at the screen per press: every control noted, the focused one taken from the same look.
                val seen = spots()
                seen.filter { !it.rail }.forEach { w.note(it, arrived = it.id != from) }
                f = seen.firstOrNull { it.focused }
                if (ring && f != null && f.clickable && !f.rail && (f.whole || f.tall) && !ringOn(f)) w.noRing += f.toString()
                if (f == null) { w.lost += "${name(key)} from $from"; press(KeyEvent.KEYCODE_DPAD_DOWN); f = focused(); break }
                if (f.rail) { press(KeyEvent.KEYCODE_DPAD_RIGHT); f = focused(); break }
                if (f.id != from || still(was, spots(named = false))) break
            }
            cur = f ?: error("nothing focused")
            now = cur.id
            moves.getOrPut(from) { HashMap() }[key] = now
            // Down onto a row with a gap above it: a group's title lies between, so this row starts a group.
            if (key == KeyEvent.KEYCODE_DPAD_DOWN && before.lazy && cur.lazy && cur.full.top - before.full.bottom > 16 * density()) sampled += now
        }
        repeat(400) {
            if (to != null && cur.label.contains(to)) return w
            var order = ARROWS
            if (cur.lazy && !cur.rail) {
                if (listRows.add(now) && listRows.size <= FULL_ROWS) sampled += now
                val down = moves[now]?.get(KeyEvent.KEYCODE_DPAD_DOWN)
                if (down == now) sampled += now // the last row
                if (now in sampled) {
                    // Its other ways first: once Down has gone on through the list, the way back up is long.
                    order = listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
                } else if (down != null) {
                    // Passed by Down: its other ways are those of the sampled rows.
                    listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP).forEach { moves.getOrPut(now) { HashMap() }.putIfAbsent(it, now) }
                }
            }
            val untried = order.firstOrNull { it !in moves[now].orEmpty() }
            if (untried != null) return@repeat move(untried)
            // The first step of the shortest known way to a stop with a direction left.
            val seen = hashSetOf(now)
            var edge = moves[now].orEmpty().map { it.key to it.value }.filter { seen.add(it.second) }
            while (edge.isNotEmpty()) {
                edge.firstOrNull { (_, stop) -> ARROWS.any { it !in moves[stop].orEmpty() } }?.let { return@repeat move(it.first) }
                edge = edge.flatMap { (first, stop) -> moves[stop].orEmpty().values.filter(seen::add).map { first to it } }
            }
            return w
        }
        error("the walk never ends")
    }

    private fun name(key: Int) = NAMES[key] ?: KeyEvent.keyCodeToString(key).removePrefix("KEYCODE_")

    companion object {
        const val FRAME = 16L
        const val PAD = 1
        const val RAIL = 64
        const val STILL = 2f
        /** Rows of a lazy list walked every way before the walk samples it: the Performance list has fewer. */
        const val FULL_ROWS = 10
        private val NAMES = mapOf(19 to "UP", 20 to "DOWN", 21 to "LEFT", 22 to "RIGHT", 96 to "A", 97 to "B", 102 to "L1", 103 to "R1")
        private val ARROWS = listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT)
        private val FALLBACK = mapOf(
            KeyEvent.KEYCODE_BUTTON_A to KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_BUTTON_B to KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_BUTTON_START to KeyEvent.KEYCODE_DPAD_CENTER,
        )

        val DMG_INFO = DeviceInfo("AYANEO", "AYANEO", "Pocket DMG", "PocketDMG", "AYANEO_PocketDMG", "SG8275", "13", 33, "test")
        /** The Konkr Pocket Advance: the only profile with volume steps. Its firmware calls itself AYANEO. */
        val KPA_INFO = DeviceInfo("AYANEO", "AYANEO", "Pocket Advance", "GT78-VN", "GT78-VN", "MT6785", "12", 33, "BW03_test")

        /** The DMG's debloat preset, as the app reads it. */
        fun preset(): List<String> = Regex("\"packageName\":\\s*\"([^\"]+)\"").findAll(
            RuntimeEnvironment.getApplication().assets.open("debloat/sg8275.json").bufferedReader().readText(),
        ).map { it.groupValues[1] }.toList()
    }
}

/** What a walk over a page saw. */
class Walk {
    private val all = LinkedHashMap<String, Spot>()
    private val whole = HashSet<String>()
    val stops = LinkedHashSet<String>()
    private val cutStops = LinkedHashSet<String>()
    /** Moves that left nothing focused. */
    val lost = mutableListOf<String>()
    /** Focused controls without the ring drawn around them. */
    val noRing = LinkedHashSet<String>()
    /** Controls taller than their page whose top, or bottom, has been in view. */
    private val topIn = HashSet<String>()
    private val bottomIn = HashSet<String>()

    /** [arrived]: false for the control the key was pressed on. Down past the last control scrolls the page and leaves it behind. */
    fun note(s: Spot, arrived: Boolean = true) {
        all[s.id] = s
        if (s.whole) whole += s.id
        if (s.tall) {
            if (s.shown.height > 0 && s.shown.top <= s.full.top + 1) topIn += s.id
            if (s.shown.height > 0 && s.shown.bottom >= s.full.bottom - 1) bottomIn += s.id
        }
        if (s.focused) { stops += s.id; if (arrived && !s.whole && !s.tall) cutStops += s.toString() }
    }

    /**
     * What is wrong with the page: a control that is missing, never whole on screen, or never focused though enabled.
     * One taller than its page can never be whole: its top and its bottom must each have been brought into view.
     */
    fun problems(expected: List<String>): List<String> =
        expected.filter { e -> all.values.none { it.clickable && it.label == e } }.map { "missing: $it" } +
            all.values.filter { it.clickable && it.enabled && !it.tall && it.id !in whole }.map { "never whole: $it" } +
            all.values.filter { it.clickable && it.enabled && it.tall && (it.id !in topIn || it.id !in bottomIn) }
                .map { "taller than its page, ${if (it.id !in topIn) "top" else "bottom"} never in view: $it" } +
            all.values.filter { it.clickable && it.enabled && it.id !in stops }.map { "not reached: $it" } +
            cutStops.map { "focused but cut: $it" } + lost.map { "focus lost: $it" } + noRing.map { "no ring: $it" }

    /** Every control the walk saw, as last seen. */
    fun seen(): Collection<Spot> = all.values
}
