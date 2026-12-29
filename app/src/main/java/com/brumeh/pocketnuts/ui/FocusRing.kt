@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.brumeh.pocketnuts.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Rect
import android.os.SystemClock
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.compositionLocalOf
import com.brumeh.pocketnuts.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** The outside ring, in dp: the ring 3–6 dp out, the halo 6–10 dp, the control grows at most 2 dp a side. */
object RingDp {
    const val RING = 3f
    const val RING_AT = 4.5f
    const val HALO = 4f
    const val HALO_AT = 8f
    const val GROW = 2f

    /** How far a focused control draws past its edge; [RingGap] between two ringed controls leaves 4 dp clear. */
    const val REACH = HALO_AT + HALO / 2 + GROW
}

/** A focused control's scale: 4 % at most, and at most [side] px on each side. */
fun focusScale(width: Float, side: Float): Float = 1f + minOf(0.04f, 2 * side / maxOf(1f, width))

/**
 * An accent ring 3 dp outside the control with a soft halo, and the control grows a little, the
 * same focus as the sibling apps in each one's accent. These handhelds are driven with a D-pad, and
 * Material's focus overlay is too faint to find; the gap keeps the ring apart from a filled accent
 * button. Drawn up to [RingDp.REACH] outside the bounds, so scrolling panes need 12 dp of side
 * padding. A focused control draws above its siblings (put this first in the chain, so the z-index
 * is the item's own). With [inset], for rows in a list and the side rail, a thinner ring sits 2 dp
 * inside the bounds, with no halo or growth, so it never reaches a neighbour.
 * Inside a [FocusBand] the control also brings the band's text into view when it gains focus.
 * With [self], only the control's own focus draws it, not a control inside it (a row's info button).
 */
fun Modifier.focusRing(radius: Int = 24, inset: Boolean = false, self: Boolean = false): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    // Follows the system animator scale, so "Remove animations" leaves only the ring.
    val grow by animateFloatAsState(if (focused && !inset) 1f else 0f, tween(120), label = "focus")
    val accent = MaterialTheme.colorScheme.primary
    val band = LocalFocusBand.current
    val key = remember { Any() }
    val scope = rememberCoroutineScope()
    val requester = remember { BringIntoViewRequester() }
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    if (band != null) DisposableEffect(band) {
        band.claim(key)
        onDispose { band.release(key) }
    }
    val controls = LocalPageControls.current
    val own = remember { FocusRequester() }
    if (controls != null) DisposableEffect(controls) {
        controls.add(key, own)
        onDispose { controls.remove(key) }
    }
    this
        .zIndex(if (focused) 1f else 0f)
        .onFocusChanged {
            val on = if (self) it.isFocused else it.hasFocus
            if (on && !focused && band != null && band.covers(key)) {
                // One frame later, after the focus move's own scroll has started.
                scope.launch { withFrameNanos { }; band.show(at[0], requester) }
            }
            focused = on
        }
        .then(if (band != null) Modifier.bringIntoViewRequester(requester) else Modifier)
        .then(if (controls != null) Modifier.focusRequester(own) else Modifier)
        .then(if (band != null || controls != null) Modifier.onGloballyPositioned { at[0] = it; controls?.placed(key, it) } else Modifier)
        .graphicsLayer { val s = 1f + (focusScale(size.width, RingDp.GROW.dp.toPx()) - 1f) * grow; scaleX = s; scaleY = s }
        .drawWithContent {
            drawContent()
            if (!focused) return@drawWithContent
            if (inset) {
                val w = 2.5.dp.toPx()
                val o = 2.dp.toPx() + w / 2
                drawRoundRect(accent, Offset(o, o), Size(size.width - 2 * o, size.height - 2 * o), CornerRadius(maxOf(0f, radius.dp.toPx() - o)), Stroke(w))
                return@drawWithContent
            }
            fun ring(o: Float, width: Float, color: Color) = drawRoundRect(
                color, Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(radius.dp.toPx() + o), Stroke(width),
            )
            ring(RingDp.HALO_AT.dp.toPx(), RingDp.HALO.dp.toPx(), accent.copy(alpha = 0.22f))
            ring(RingDp.RING_AT.dp.toPx(), RingDp.RING.dp.toPx(), accent)
        }
}

/**
 * Text that belongs to controls below it: a confirm's question ([everyControl]), a card's title (its
 * first control only). When such a control gains focus, the text and the control are brought into
 * view together, so the focus margin is kept around both and the text is never scrolled off.
 * Put [bandStart] on the text and provide the band with [LocalFocusBand] around the controls.
 */
class FocusBand(private val everyControl: Boolean) {
    internal val requester = BringIntoViewRequester()
    internal var start: LayoutCoordinates? = null
    /** Where the band ends when that is past the focused control ([bandEnd]): a confirm's last button. */
    internal var end: LayoutCoordinates? = null
    private var first: Any? = null

    /** Controls claim in composition order; the first one is the band's first control. */
    fun claim(key: Any) { if (first == null) first = key }
    fun release(key: Any) { if (first === key) first = null }
    fun covers(key: Any) = everyControl || first === key

    internal suspend fun show(control: LayoutCoordinates?, self: BringIntoViewRequester) {
        val s = start?.takeIf { it.isAttached } ?: return
        val c = control?.takeIf { it.isAttached } ?: return
        val e = end?.takeIf { it.isAttached } ?: c
        val w = s.size.width.toFloat()
        val bottom = maxOf(s.localBoundingBoxOf(c, clipBounds = false).bottom, s.localBoundingBoxOf(e, clipBounds = false).bottom)
        requester.bringIntoView(Rect(0f, 0f, w, maxOf(bottom, s.size.height.toFloat())))
        // Taller than the pane: the controls win, from the focused one to the band's end (a confirm's stacked buttons,
        // Portuguese at font 1.3 in the wide layout's narrow column).
        if (e !== c && e.isAttached && e.boundsInWindow().height < e.size.height - 1) {
            requester.bringIntoView(Rect(0f, s.localBoundingBoxOf(c, clipBounds = false).top, w, bottom))
            return
        }
        // shortcut: a band taller than the pane shows its text, then scrolls back to the control; measure the pane first if that shows up.
        if (c.isAttached && c.boundsInWindow().height < c.size.height - 1) self.bringIntoView()
    }
}

val LocalFocusBand = compositionLocalOf<FocusBand?> { null }

fun Modifier.bandStart(band: FocusBand): Modifier = bringIntoViewRequester(band.requester).onGloballyPositioned { band.start = it }

/** The band's last control, when the band reaches past the focused one (a confirm's action under Cancel). */
fun Modifier.bandEnd(band: FocusBand): Modifier = onGloballyPositioned { band.end = it }

/**
 * D-pad left/right move a Slider by one [step] and commit it at once. Material's Slider lets them
 * move focus to the next control instead, so without a touch screen no slider could be changed
 * (Pocket ACE). Left/right are kept even at either end, so a press never jumps out of the row.
 */
fun Modifier.dpadSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    onCommit: (Float) -> Unit,
): Modifier = onPreviewKeyEvent { e ->
    val dir = when (e.key) {
        Key.DirectionLeft -> -1
        Key.DirectionRight -> 1
        else -> return@onPreviewKeyEvent false
    }
    if (e.type == KeyEventType.KeyDown) onCommit((value + dir * step).coerceIn(range.start, range.endInclusive))
    true
}

/**
 * The control a screen wants the D-pad to start on (its main action), set by the screen while it is
 * shown; null starts on the page's first control. MainActivity focuses it when a section opens.
 */
val LocalPageStart = compositionLocalOf { mutableStateOf<FocusRequester?>(null) }

/**
 * Scrolling to a focused control keeps [margin] px of what is around it in view, so a card's title
 * shows with its first row. Less when the control and both margins do not fit.
 */
@OptIn(ExperimentalFoundationApi::class)
class FocusMarginSpec(private val margin: Float, private val ring: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        marginScroll(offset, size, containerSize, if (Arrival.now()) ring else margin)
}

/**
 * A page that just opened stays at its top when its first focus (and the card title brought in with
 * it) is already whole on screen, and otherwise scrolls only until it is, ring included: no more margin while it
 * arrives. Ends with the first key or after [MS].
 */
object Arrival {
    private const val MS = 600L
    @Volatile private var until = 0L
    fun start() { until = SystemClock.uptimeMillis() + MS }
    fun end() { until = 0L }
    fun now() = SystemClock.uptimeMillis() < until
}

/**
 * The focusable controls of the shown page (every [focusRing]) and where they are, so the first D-pad
 * press after a touch can focus one that is on screen instead of scrolling back to the page's start.
 */
class PageControls {
    private class Entry(val requester: FocusRequester) { var at: LayoutCoordinates? = null }
    private val entries = LinkedHashMap<Any, Entry>()
    private var start: Any? = null
    /** The control focused at the last Left press: the side menu's Right goes back to it. */
    private var left: Any? = null
    /** The control that had focus when a touch began: the first key after it keeps it while it is whole on screen. */
    private var touchedFrom: Any? = null
    /** Where each control a page can name as its start ([startable]) is, by its requester. */
    private val startsAt = HashMap<FocusRequester, LayoutCoordinates>()

    internal fun add(key: Any, requester: FocusRequester) { entries[key] = Entry(requester) }
    internal fun startPlaced(requester: FocusRequester, at: LayoutCoordinates) { startsAt[requester] = at }
    internal fun startGone(requester: FocusRequester) { startsAt.remove(requester) }
    internal fun remove(key: Any) {
        entries.remove(key)
        if (start === key) start = null
        if (left === key) left = null
        if (touchedFrom === key) touchedFrom = null
    }
    internal fun placed(key: Any, at: LayoutCoordinates) { entries[key]?.at = at }

    /**
     * Focuses the page's start ([requester]: a control, a group or the page) and notes which control took it.
     * True only when the start itself took it (or a control inside it): another control that holds focus,
     * such as the top bar's, says nothing about the start.
     */
    fun focusStart(requester: FocusRequester): Boolean {
        runCatching { requester.requestFocus() }
        if (!requester.holdsFocus()) return false
        // The control itself, not a row around it.
        start = focusedKey()
        return true
    }

    /** The control that has focus now, by its key; null when none of the page's controls has it. */
    private fun focusedKey(): Any? =
        entries.entries.firstOrNull { e -> e.value.requester.focusedNow() }?.key

    /** A touch began: notes the control that has focus. */
    fun noteTouch() { touchedFrom = focusedKey() }

    /** A Left press: notes the control it leaves from, in case it goes into the side menu. */
    fun noteLeft() { left = focusedKey() }

    /** The control the last Left press left from, while it is still on the page. */
    fun leftFrom(): FocusRequester? = left?.let { entries[it] }?.takeIf { it.at?.isAttached == true }?.requester

    /** [requester] is a start the page placed ([startable]) and still shows. */
    fun startShown(requester: FocusRequester): Boolean = startsAt[requester]?.isAttached == true

    /**
     * D-pad Right from the control at [from] (window px): the nearest control to its right on the same row
     * takes focus. False when there is none: then Right does nothing (Compose's own search picked a far
     * control instead, the top bar's Refresh or a switch that changes the clocks).
     */
    fun focusRightOnRow(from: Rect): Boolean {
        val list = entries.values.toList()
        val shown = list.map { e -> e.at?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero }
        return rightOnRow(from, shown).any { i ->
            runCatching { list[i].requester.requestFocus() }
            list[i].requester.holdsFocus()
        }
    }

    /** True when a control in the page's top [bar] (window px, from [page]'s top) has focus: Compose's own pick, not a start. */
    fun barFocused(page: Rect, bar: Float): Boolean = entries.values.any { e ->
        val at = e.at?.takeIf { it.isAttached } ?: return@any false
        at.boundsInWindow().bottom <= page.top + bar &&
            e.requester.focusedNow()
    }

    /**
     * After a touch: the control that had focus before it ([noteTouch]) if it is still whole inside [page]
     * (window px); else the page's start ([named], where it is known, else the last start focused) if that is
     * whole, else the topmost control that is, below the page's top [bar]. False when none takes focus. The
     * named start counts even when it never had focus: back by B in touch mode, Home's tile.
     */
    fun focusOnScreen(page: Rect, bar: Float, named: FocusRequester? = null): Boolean {
        val keys = entries.keys.toList()
        val namedAt = named?.let { startsAt[it] }?.takeIf { it.isAttached }
        val requesters = keys.map { entries.getValue(it).requester } + listOfNotNull(named.takeIf { namedAt != null })
        val coords = keys.map { k -> entries.getValue(k).at?.takeIf { it.isAttached } } + listOfNotNull(namedAt)
        val shown = coords.map { it?.boundsInWindow() ?: Rect.Zero }
        val full = coords.map { c -> c?.let { Size(it.size.width.toFloat(), it.size.height.toFloat()) } ?: Size(1f, 1f) }
        val first = if (namedAt != null) keys.size else keys.indexOf(start).takeIf { it >= 0 }
        val kept = keys.indexOf(touchedFrom)
        touchedFrom = null
        val order = onScreenOrder(shown, full, page, bar, first)
        return (order.filter { it == kept } + order.filter { it != kept }).any { i ->
            val r = requesters[i]
            runCatching { r.requestFocus() }
            r.holdsFocus()
        }
    }
}

/**
 * [focusRequester] for a control (or group) a page may name as its start: its place is noted too, so the
 * first key after a touch can tell whether the start is whole on screen before asking it for focus (a
 * focused control scrolls itself into view).
 */
fun Modifier.startable(requester: FocusRequester): Modifier = composed {
    val controls = LocalPageControls.current
    if (controls != null) DisposableEffect(controls, requester) { onDispose { controls.startGone(requester) } }
    focusRequester(requester).then(if (controls != null) Modifier.onGloballyPositioned { controls.startPlaced(requester, it) } else Modifier)
}

/**
 * True when this requester's control, or a control inside it (a group), has focus now. Compose sends
 * focus callbacks later, so a request's result is read from the focus state itself ([focusedNow]), and a
 * focused child can be saved only where one is inside.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun FocusRequester.holdsFocus(): Boolean =
    focusedNow() || runCatching { saveFocusedChild() }.getOrDefault(false)

/**
 * This requester's control itself has focus now. freeFocus() answers true on a focused control and false otherwise,
 * without changing it; captureFocus() then freeFocus() moved it through Captured and back, and each move pinned a lazy
 * list's row that was never let go (foundation 1.7.6): the row stayed composed and Down jumped to it.
 */
internal fun FocusRequester.focusedNow(): Boolean = runCatching { freeFocus() }.getOrDefault(false)

/**
 * Focuses this requester's control once it is composed (an item just added, a pane whose list is still
 * loading): tried each frame, for up to [frames], and never again once it, or a control inside it, took
 * focus: asking a group once more would pull back a key that already moved focus inside it. Marked as
 * the app's own placing ([FocusPlaced]): it follows an A (a list item into its pane, a game added).
 */
suspend fun FocusRequester.focusWhenThere(frames: Int = 30) {
    repeat(frames) {
        withFrameNanos { }
        runCatching { requestFocus() }
        if (holdsFocus()) { FocusPlaced.now(); return }
    }
}

/** Where focus goes when [removed] leaves [items]: the next item, else the previous one; null when none is left. */
fun <T> neighbourAfterRemoval(items: List<T>, removed: T): T? {
    val i = items.indexOf(removed)
    if (i < 0) return null
    return items.getOrNull(i + 1) ?: items.getOrNull(i - 1)
}

val LocalPageControls = compositionLocalOf<PageControls?> { null }

/**
 * The controls ([shown], window px, empty when not on screen) to the right of [from] on its row, nearest
 * first: they overlap it vertically and start at or past its right edge.
 */
fun rightOnRow(from: Rect, shown: List<Rect>): List<Int> =
    shown.indices.filter { i ->
        val r = shown[i]
        r.width > 0 && r.height > 0 && r.left >= from.right - 1 && r.top < from.bottom && r.bottom > from.top
    }.sortedWith(compareBy<Int>({ shown[it].left - from.right }, { kotlin.math.abs(shown[it].center.y - from.center.y) }))

/** True while the shown page is still loading its content: only then are D-pad keys held for its start. */
val LocalPageLoading = compositionLocalOf { mutableStateOf(false) }

/** Tells MainActivity the page is still [loading] (its start, or its content, is still to come). */
@Composable
fun PageLoading(loading: Boolean) {
    val state = LocalPageLoading.current
    DisposableEffect(state, loading) {
        state.value = loading
        onDispose { state.value = false }
    }
}

/**
 * Which controls are whole on screen, best first: [start] (the page's primary control), then top to
 * bottom and left to right. [shown] is each one's clipped bounds in the window and [full] its size;
 * whole means not clipped, inside [page], and reaching below the page's top [bar] (the top bar's own
 * buttons never count: they are always on screen and the page's content is wanted).
 */
fun onScreenOrder(shown: List<Rect>, full: List<Size>, page: Rect, bar: Float, start: Int?): List<Int> =
    shown.indices.filter { i ->
        val r = shown[i]
        r.width >= full[i].width - 1 && r.height >= full[i].height - 1 &&
            r.left >= page.left - 1 && r.right <= page.right + 1 && r.top >= page.top - 1 && r.bottom <= page.bottom + 1 &&
            r.bottom > page.top + bar
    }.sortedWith(compareBy<Int>({ it != start }, { shown[it].top }, { shown[it].left }))

/** How far to scroll so [offset]..[offset]+[size] shows with [margin] on both sides, as far as it fits. */
fun marginScroll(offset: Float, size: Float, containerSize: Float, margin: Float): Float {
    val m = margin.coerceAtMost(((containerSize - size) / 2).coerceAtLeast(0f))
    val before = offset - m
    val after = offset + size + m - containerSize
    return when {
        before < 0 -> before
        after > 0 -> minOf(after, before)
        else -> 0f
    }
}

/**
 * D-pad Down/Up with nothing focusable further that way scrolls the page by two thirds of its
 * height, focus staying where it is, so text and disabled controls below the last focus stop can be
 * read (the sibling app's rule). [dpadScrollKeys] goes on the page root, so the top bar's buttons
 * count too; [dpadScrollPane] on the scrolling column, which scrolls [state].
 */
class DpadScroll(val state: ScrollState) {
    internal var pane: LayoutCoordinates? = null
    internal var focused: LayoutCoordinates? = null
    /** The focus is inside the pane: a focused control elsewhere (the top bar's buttons) is not the pane's to check. */
    internal var inPane = false
}

/**
 * A, before it reaches the focused control: the panes on screen ([dpadScrollKeys]) each check theirs, and one that
 * scrolls its control back into view takes the press.
 */
object UnseenPress {
    internal val checks = mutableListOf<() -> Boolean>()

    /** True when [code] is a click that a pane took to bring its control back into view: nothing is pressed. */
    fun taken(code: Int): Boolean = code in CLICK_KEYS && checks.toList().any { it() }
}

@Composable
fun rememberDpadScroll(): DpadScroll = rememberScrollState().let { remember(it) { DpadScroll(it) } }

fun Modifier.dpadScrollPane(d: DpadScroll): Modifier = onGloballyPositioned { d.pane = it }.onFocusChanged { d.inPane = it.hasFocus }

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.dpadScrollKeys(d: DpadScroll): Modifier = composed {
    val scope = rememberCoroutineScope()
    val margin = with(LocalDensity.current) { 16.dp.toPx() }
    val ring = with(LocalDensity.current) { RingDp.REACH.dp.toPx() }
    // Down/Up at the last control scroll the pane and leave the focus where it was, maybe out of view: A must not
    // press it unseen (Battery's Limit charging turned on). A scrolls it back first; the next A presses.
    val check = remember(d) {
        {
            val pane = d.pane?.takeIf { it.isAttached }
            val f = d.focused?.takeIf { it.isAttached }
            if (!d.inPane || pane == null || f == null) false
            else {
                val r = pane.localBoundingBoxOf(f, clipBounds = false)
                aPressScroll(pane.size.height.toFloat(), r.top, r.bottom, ring, d.state.canScrollBackward, d.state.canScrollForward)
                    ?.let { by -> scope.launch { d.state.animateScrollBy(by) }; true } ?: false
            }
        }
    }
    DisposableEffect(check) {
        UnseenPress.checks += check
        onDispose { UnseenPress.checks -= check }
    }
    onFocusedBoundsChanged { d.focused = it }.onKeyEvent { e ->
        val down = e.key == Key.DirectionDown
        if (e.type != KeyEventType.KeyDown || (!down && e.key != Key.DirectionUp)) return@onKeyEvent false
        val before = d.focused
        val pane = d.pane ?: return@onKeyEvent false
        scope.launch {
            // The focus move runs after this handler: still on the same control a frame later, nothing was that way.
            withFrameNanos { }
            if (d.focused !== before || !pane.isAttached) return@launch
            val r = before?.takeIf { it.isAttached }?.let { pane.localBoundingBoxOf(it, clipBounds = false) }
            val by = dpadScrollStep(pane.size.height.toFloat(), r?.top, r?.bottom, down, margin)
            if (by > 0f) d.state.animateScrollBy((if (down) 1f else -1f) * by)
        }
        false
    }
}

/**
 * Whether A may press a focused control at [top]..[bottom] in a pane [height] tall (pane px): null when it is in
 * view, else how far to scroll it back first (with [margin] for the ring). In view: whole, 1 px over an edge
 * allowed; taller than the pane, while it covers at least half of the pane, else its top comes in. When the pane
 * cannot scroll that way ([canBack] up, [canForward] down), A presses: a control cut by the page's end could never be
 * used otherwise.
 */
fun aPressScroll(height: Float, top: Float, bottom: Float, margin: Float, canBack: Boolean = true, canForward: Boolean = true): Float? {
    val by = if (bottom - top > height) {
        if (minOf(bottom, height) - maxOf(top, 0f) >= height / 2) null else top
    } else when {
        top >= -1f && bottom <= height + 1f -> null
        top < -1f -> top - margin
        else -> bottom - height + margin
    }
    return by?.takeIf { (it < 0 && canBack) || (it > 0 && canForward) }
}

/**
 * How far one press scrolls a pane [height] tall: two thirds of it, also past the last focusable
 * control, so text below it (Battery's Health card) can be read; the scroll stops at the end. A
 * focused control scrolled out of view comes back with the next focus move.
 */
@Suppress("UNUSED_PARAMETER")
fun dpadScrollStep(height: Float, top: Float?, bottom: Float?, down: Boolean, margin: Float): Float = height * 2f / 3f

/**
 * A top bar's back arrow: tappable, but never a D-pad stop. B goes back on every screen (the hint bar
 * says so), and focus that loses its control fell on the arrow, where the next A left the page; in
 * landscape Left then reaches the rail instead.
 */
fun Modifier.backArrow(): Modifier = focusRing(inset = true).focusProperties { canFocus = false }

/** True where the side rail is shown (landscape): it and B go back, so no back arrow is drawn. */
val LocalRailShown = compositionLocalOf { false }

/** The top bar's back arrow, only without the rail (portrait). */
@Composable
fun BackArrow(onBack: () -> Unit) {
    if (LocalRailShown.current) return
    IconButton(onClick = onBack, modifier = Modifier.backArrow()) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
    }
}

/**
 * Keys that move focus or click. They are held while a page's start is placed: a pad's A arrives as
 * BUTTON_A first and Android makes its DPAD_CENTER fallback only when nothing used it, so A itself is
 * held (consumed, the fallback is never made). Only they take focus from where it was placed (a click
 * may open something). B, L1/R1, Select, triggers and stick clicks do neither.
 */
fun movesOrClicks(code: Int): Boolean = code in MOVE_KEYS || code in CLICK_KEYS

/**
 * Whether [code] is held while a page's start is placed ([placing], the rail closed). A click is held for the
 * whole placing, named start or not: a loaded page that names none (Battery with a charge limit) dropped the
 * hold while the placing still waited, and the second A of a double one clicked its first control. A move is
 * held only while the page loads or a start is named: on a loaded page with none, the first key answers.
 * Nothing is held once the loaded page's named start already has focus ([startFocused]): a second placing
 * that finds it there (the start named again) moves nothing, and held keys outlasted the ring by 0.7 s.
 */
fun heldWhilePlacing(code: Int, placing: Boolean, railOpen: Boolean, loading: Boolean, named: Boolean, startFocused: Boolean = false): Boolean =
    placing && !railOpen && !(startFocused && !loading) && (code in CLICK_KEYS || (code in MOVE_KEYS && (loading || named)))

private val MOVE_KEYS = setOf(
    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
    android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_TAB,
)
private val CLICK_KEYS = setOf(
    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_ENTER,
    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_SPACE,
)

/**
 * The second press of a double A: every event of a click key's press whose down ([downTime], uptime ms) comes
 * before the app last placed focus ([placedAt]), or less than [TOO_SOON_MS] after it, would click a control
 * nobody has seen yet (Limit charging, Apply all). Judged by the press's down for its repeats and its up too:
 * Compose clicks on an up alone, so the up of a press begun on the rail, or pressed while the main thread was
 * still composing the section, would click the page. A's DPAD_CENTER fallback, and the canceled up Android
 * sends for it once A's up is consumed, keep A's down time. Moves and B act at once.
 * A key with no down time (0: `KeyEvent(action, code)`, sent so by some on-screen keyboards) is not judged.
 */
fun tooSoon(code: Int, downTime: Long, placedAt: Long?): Boolean =
    code in CLICK_KEYS && downTime != 0L && placedAt != null && downTime - placedAt < TOO_SOON_MS

const val TOO_SOON_MS = 350L

/**
 * When the app itself last placed focus after something changed under a click (a section's start, a confirm
 * or notice opened in place, focus handed back when one closed): [tooSoon] measures from here. Not for the
 * user's own moves, nor the first key after a touch. One window has the keys at a time, so one value.
 */
object FocusPlaced {
    @Volatile var at: Long? = null
        private set

    fun now() {
        at = android.os.SystemClock.uptimeMillis()
        if (com.brumeh.pocketnuts.BuildConfig.DEBUG) android.util.Log.d("NutsKeys", "focus placed at=$at")
    }
}

/**
 * The page holds the ring for a moment while something closes in place: taken before its focused control leaves
 * (the report choices), so focus never passes through no control. In that gap the page's start took the
 * ring and Home scrolled to it, and the control that followed took it back from a page left part way. The control
 * that follows takes it from the page; if none has within a few frames, a control already on screen gets it.
 * Only the page with the side rail has one ([page] null otherwise: no hold).
 */
object RingHold {
    @Volatile internal var on = false
    internal var page: FocusRequester? = null
    internal var keys: () -> Boolean = { false }
    internal var onScreen: () -> Unit = {}
    internal var scope: CoroutineScope? = null

    fun take() {
        val p = page ?: return
        if (!keys()) return
        on = true
        runCatching { p.requestFocus() }
        if (!p.focusedItself()) { on = false; return }
        if (com.brumeh.pocketnuts.BuildConfig.DEBUG) android.util.Log.d("NutsKeys", "ring held by the page")
        scope?.launch {
            repeat(5) { withFrameNanos { } }
            if (page === p && p.focusedItself()) {
                if (com.brumeh.pocketnuts.BuildConfig.DEBUG) android.util.Log.d("NutsKeys", "no control took the ring: one on screen")
                onScreen()
            }
        }
    }
}

/** True when this requester's own control has focus (not one inside it): only that one can be captured. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun FocusRequester.focusedItself(): Boolean = focusedNow()

/** Asks this requester for focus as the app's own placing ([FocusPlaced]): once it holds it, a click key right after is dead. */
fun FocusRequester.placeFocus() {
    runCatching { requestFocus() }
    if (holdsFocus()) FocusPlaced.now()
}

/**
 * Whether a control disabled while its own work runs is owed the ring: it was ([owed], it just closed what stood in its
 * place), it had it as the work began ([busy], [focused]), and, once the work ends ([wasBusy]), only if it kept it.
 */
fun ringOwed(owed: Boolean, busy: Boolean, wasBusy: Boolean, focused: Boolean): Boolean = when {
    busy -> owed || focused
    wasBusy -> owed && focused
    else -> owed
}

/**
 * Whether a control owed the ring while its work runs ([owedHere]) is still enabled: until its holder has the ring
 * ([held]). Disabling it first dropped its focus, and in that gap Home placed its start (the window got focus back
 * from the file picker) and scrolled to it.
 */
fun busyEnabled(busy: Boolean, owedHere: Boolean, held: Boolean): Boolean = !busy || (owedHere && !held)

/** A control disabled while its own work runs that keeps the ring ([busyRing]): pass [enabled] and add [modifier]. */
class BusyRing internal constructor(val enabled: Boolean, val modifier: Modifier)

/**
 * Keeps the ring on a control that is disabled while [busy] (a disabled clickable drops its focus, and the next key
 * found nothing focused: Compose put the ring on a Home tile). While owed ([ringOwed]) an inert holder over it takes
 * the ring before the control is disabled, and gives it back to the control once it is enabled, both as placings, so
 * focus is never left without a control. Its [BusyRing.modifier] goes after [control], so the ring shows on it.
 */
@Composable
fun busyRing(busy: Boolean, owed: BooleanArray = remember { booleanArrayOf(false) }): BusyRing {
    val holder = remember { FocusRequester() }
    val control = remember { FocusRequester() }
    val focused = remember { booleanArrayOf(false) }
    val wasBusy = remember { booleanArrayOf(false) }
    var held by remember { mutableStateOf(false) }
    // Read before this composition's changes move the control's focus.
    owed[0] = ringOwed(owed[0], busy, wasBusy[0], focused[0])
    wasBusy[0] = busy
    val keys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val owedHere = owed[0] && keys
    LaunchedEffect(busy) {
        if (busy) {
            if (owedHere) { holder.placeFocus(); held = true }
        } else {
            if (owedHere) control.placeFocus()
            held = false
            owed[0] = false
        }
        if (com.brumeh.pocketnuts.BuildConfig.DEBUG && owedHere) android.util.Log.d("NutsKeys", "busy ring ${if (busy) "held" else "back"}")
    }
    // Should the holder, put around the focused control, not take the ring at once, it takes it once the control is disabled.
    // Itself, not through the control inside it (holdsFocus counts that too).
    LaunchedEffect(held) {
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
        val has = holder.focusedNow()
        if (held && owed[0] && !has) holder.placeFocus()
    }
    return BusyRing(
        busyEnabled(busy, owedHere, held),
        Modifier.onFocusChanged { focused[0] = it.hasFocus }.focusRequester(holder)
            .focusable(keys && (held || (busy && owed[0]))).focusRequester(control),
    )
}

/**
 * Runs [onLeave] when this control leaves holding focus (its card went with its own A): nothing else asks for the
 * ring then, and the next key found nothing focused.
 */
@Composable
fun Modifier.ringOnLeave(onLeave: () -> Unit): Modifier {
    val focused = remember { booleanArrayOf(false) }
    val leave by rememberUpdatedState(onLeave)
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) { onDispose { if (focused[0]) leave() } }
    // A control that leaves loses its focus just before it is disposed, in the same step: a loss counts only once that
    // step is over, so it is told from the ring having moved on before.
    val now = remember { booleanArrayOf(false) }
    return onFocusChanged {
        now[0] = it.hasFocus
        if (now[0]) focused[0] = true else scope.launch { focused[0] = now[0] }
    }
}

/**
 * Keeps the rest of a press whose first down never reached the window: Android spends the first D-pad
 * or A press after a touch on leaving touch mode, and that press's held repeats then moved focus or
 * pressed the control. A down with repeats, or an up, of a key whose first down was not seen is
 * swallowed.
 */
class PressTracker {
    private val down = mutableSetOf<Int>()

    /** The rest of this key's press (its repeats and its up) is swallowed: its down was consumed elsewhere. */
    fun forget(code: Int) { down -= code }

    /** True when the event belongs to an unseen press and must be consumed. */
    fun swallow(code: Int, action: Int, repeat: Int): Boolean = when (action) {
        android.view.KeyEvent.ACTION_DOWN -> if (repeat == 0) { down += code; false } else code !in down
        android.view.KeyEvent.ACTION_UP -> !down.remove(code)
        else -> false
    }
}
