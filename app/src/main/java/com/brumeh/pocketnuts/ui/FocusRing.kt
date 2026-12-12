package com.brumeh.pocketnuts.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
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

/**
 * An accent ring 3 dp outside the control with a soft halo, and the control grows a little, the
 * same focus as the sibling apps in each one's accent. These handhelds are driven with a D-pad, and
 * Material's focus overlay is too faint to find; the gap keeps the ring apart from a filled accent
 * button. Drawn outside the bounds, so scrolling containers need a few dp of padding. A focused
 * control draws above its siblings (put this first in the chain, so the z-index is the item's own).
 * With [inset], for rows in a list and the side rail, a thinner ring sits 2 dp inside the bounds,
 * with no halo or growth, so it never reaches a neighbour.
 */
fun Modifier.focusRing(radius: Int = 24, inset: Boolean = false): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    // Follows the system animator scale, so "Remove animations" leaves only the ring.
    val grow by animateFloatAsState(if (focused && !inset) 1f else 0f, tween(120), label = "focus")
    val accent = MaterialTheme.colorScheme.primary
    this
        .zIndex(if (focused) 1f else 0f)
        .onFocusChanged { focused = it.hasFocus }
        // At most 4 % and at most 4 dp a side: a wide card must not outgrow the list's padding.
        .graphicsLayer { val s = 1f + minOf(0.04f, 8.dp.toPx() / maxOf(1f, size.width)) * grow; scaleX = s; scaleY = s }
        .drawWithContent {
            drawContent()
            if (!focused) return@drawWithContent
            if (inset) {
                val w = 2.5.dp.toPx()
                val o = 2.dp.toPx() + w / 2
                drawRoundRect(accent, Offset(o, o), Size(size.width - 2 * o, size.height - 2 * o), CornerRadius(maxOf(0f, radius.dp.toPx() - o)), Stroke(w))
                return@drawWithContent
            }
            val stroke = 3.dp.toPx()
            val out = 3.dp.toPx() + stroke / 2
            val corner = CornerRadius(radius.dp.toPx() + out)
            fun ring(o: Float, width: Float, color: Color) = drawRoundRect(
                color, Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), corner, Stroke(width),
            )
            ring(out + stroke, stroke * 2, accent.copy(alpha = 0.22f))
            ring(out, stroke, accent)
        }
}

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
class FocusMarginSpec(private val margin: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        marginScroll(offset, size, containerSize, margin)
}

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
}

@Composable
fun rememberDpadScroll(): DpadScroll = rememberScrollState().let { remember(it) { DpadScroll(it) } }

fun Modifier.dpadScrollPane(d: DpadScroll): Modifier = onGloballyPositioned { d.pane = it }

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.dpadScrollKeys(d: DpadScroll): Modifier = composed {
    val scope = rememberCoroutineScope()
    val margin = with(LocalDensity.current) { 16.dp.toPx() }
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
