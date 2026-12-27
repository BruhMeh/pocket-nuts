package com.brumeh.pocketnuts.ui

import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.CompositionLocalProvider
import com.brumeh.pocketnuts.ui.theme.NoFocusFill
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.brumeh.pocketnuts.R
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.TextStyle
import com.brumeh.pocketnuts.ui.theme.WarnColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Every control is at least this tall: buttons, chips, rows, rail items. */
val ControlHeight = 48.dp

/** Gap between the items of one group that take no focus or use the inset ring; 16 dp between groups. */
val Gap = 8.dp

/** Gap between two controls that draw the outside focus ring (chips, buttons, tiles): the halo never reaches the next one. */
val RingGap = 16.dp

/** A button's focus ring and its 48 dp floor (Material's default is 40). */
fun Modifier.control(radius: Int = 24): Modifier = focusRing(radius).heightIn(min = ControlHeight)

/**
 * A row inside a card: the whole row takes focus; the card's 16 dp padding leaves room for the ring.
 * The ring is the row's own: a button inside it (an info button) shows only its own.
 */
fun Modifier.rowFocus(): Modifier = focusRing(12, self = true)

/** A stadium chip, 48 dp tall, with the focus ring; selected, it shows the check in place of [leadingIcon]. */
@Composable
fun AppChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
) = RingChip(selected, onClick, modifier, leadingIcon) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }

/**
 * Focus never fills a chip (the ring shows it) and lifts an unselected chip's label to full
 * contrast; a selected chip always shows the check, so the fill is never the only cue.
 */
@Composable
private fun RingChip(selected: Boolean, onClick: () -> Unit, modifier: Modifier, icon: (@Composable () -> Unit)?, label: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    NoFocusFill {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = label,
            modifier = Modifier.focusRing(24).then(modifier).height(ControlHeight),
            leadingIcon = if (selected) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }) else icon,
            shape = CircleShape,
            colors = FilterChipDefaults.filterChipColors(
                labelColor = if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            interactionSource = source,
        )
    }
}

/** Two buttons go side by side only when the widest, on one line, fits half the row. */
fun sideBySide(widest: Float, rowWidth: Float, gap: Float): Boolean = 2 * widest + gap <= rowWidth

/**
 * [content] gets the width it is given and the widest one-line width of [probes], which are composed
 * and measured but never placed, shown, focused or read out: the real controls' own widths, padding
 * and font scale included, instead of an estimate.
 */
@Composable
internal fun WithWidest(probes: @Composable () -> Unit, content: @Composable (widest: Float, width: Float) -> Unit) =
    SubcomposeLayout(Modifier.fillMaxWidth()) { c ->
        val widest = subcompose("probes", probes).maxOfOrNull { it.maxIntrinsicWidth(ControlHeight.roundToPx()) } ?: 0
        val shown = subcompose("content") { content(widest.toFloat(), c.maxWidth.toFloat()) }.map { it.measure(c.copy(minHeight = 0)) }
        layout(shown.maxOfOrNull { it.width } ?: 0, shown.maxOfOrNull { it.height } ?: 0) { shown.forEach { it.place(0, 0) } }
    }

/** How many of [count] chips at least [minWidth] wide go in a row [width] wide, [gap] apart, the rows balanced. */
fun chipsPerRow(width: Float, count: Int, minWidth: Float, gap: Float): Int {
    val fit = ((width + gap) / (minWidth + gap)).toInt().coerceIn(1, count)
    val rows = (count + fit - 1) / fit
    return (count + rows - 1) / rows
}

/**
 * One choice out of a few, as equal-width chips. As many per row as fit at [minWidth] each, and
 * the rows balanced (four that fit three a row become two and two), so no label is cut.
 * [selectedFocus] goes on the selected chip, where focus starts (the item in use).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, minWidth: Dp = 104.dp, selectedFocus: FocusRequester? = null) {
    if (options.isEmpty()) return
    val density = LocalDensity.current
    // Any chip may be the selected one: every label is measured as a selected chip, check included.
    WithWidest({
        options.forEach { (_, label) ->
            FilterChip(
                true, {}, { Text(label, maxLines = 1) }, Modifier.clearAndSetSemantics { },
                enabled = false, leadingIcon = { Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }, shape = CircleShape,
            )
        }
    }) { widest, width ->
        val perRow = with(density) { chipsPerRow(width, options.size, maxOf(minWidth.toPx(), widest), RingGap.toPx()) }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(RingGap),
            verticalArrangement = Arrangement.spacedBy(RingGap),
            maxItemsInEachRow = perRow,
        ) {
            options.forEach { (value, label) ->
                val focus = if (selected == value && selectedFocus != null) Modifier.focusRequester(selectedFocus) else Modifier
                RingChip(selected == value, { onSelect(value) }, Modifier.weight(1f).then(focus), null) {
                    Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * Room at the end of every scrolling pane, as tall as the [HintBar] (one bodySmall line and its
 * 4 dp padding): the last card scrolls fully clear of the bar (Battery's Health card stayed under it
 * on the Micro Classic and the Block).
 */
val PaneEnd = 28.dp

/** The buttons that work on this screen, at its foot, as in the sibling apps. */
@Composable
fun HintBar(text: String) =
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)

/** A warning: always with its icon, so it never reads as the accent's "set" or "selected". */
@Composable
fun WarnLine(text: String, style: TextStyle = MaterialTheme.typography.bodySmall, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // On the first line of a long warning, not centred on the whole block.
        Icon(Icons.Rounded.WarningAmber, null, tint = WarnColor, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Text(text, style = style, color = WarnColor)
    }
}

/** Buttons that belong together: equal widths, two a row, a lone last one takes the whole row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ButtonGroup(perRow: Int = 2, content: @Composable FlowRowScope.() -> Unit) = FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(RingGap),
    verticalArrangement = Arrangement.spacedBy(RingGap),
    maxItemsInEachRow = perRow,
    content = content,
)

/**
 * One row of cards or tiles: [columns] cells of equal width, every one as tall as the tallest
 * ([cell] gets a modifier with weight and fillMaxHeight); a short last row keeps the column widths.
 * Rows measure intrinsic heights, so cells must not use subcomposition (BoxWithConstraints, lazy lists).
 */
@Composable
fun <T> CardRow(cells: List<T>, columns: Int, cell: @Composable (T, Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(RingGap)) {
        cells.forEach { cell(it, Modifier.weight(1f).fillMaxHeight()) }
        repeat(columns - cells.size) { Spacer(Modifier.weight(1f)) }
    }
}

/**
 * An in-place confirm for an action that loses something with no way back, instead of a dialog (a
 * second window, where the immersive bars flash and focus has to cross over). The button only
 * opens it ([ConfirmTrigger]); the action runs from [ConfirmBlock]. Kept in `remember`, so leaving
 * the section closes it.
 */
class Confirm {
    var open by mutableStateOf(false)
        private set
    /** Focus goes back to the button that asked once the block closes without acting, or when the action sets it (it stays). */
    internal var refocus = false
    val origin = FocusRequester()
    // The page holds the ring while the focused button leaves ([RingHold]): with no focus, Compose entered the page and
    // focused a control off screen, whose scroll moved the page (Tweaks: Reboot ended under the bottom edge).
    fun ask() { RingHold.take(); open = true }
    fun cancel() { RingHold.take(); open = false; refocus = true }
    fun confirm(action: () -> Unit) { RingHold.take(); open = false; action() }
}

/**
 * A tap on a confirm's action in its first [TOO_SOON_MS]: ignored, as the confirm can open under the finger that
 * opened it, and a double tap would confirm. Keys have [tooSoon] already.
 */
fun actionTooSoon(openedAt: Long, now: Long): Boolean = now - openedAt < TOO_SOON_MS

@Composable
fun rememberConfirm() = remember { Confirm() }

/** How many [ConfirmBlock]s are shown; while one is, the hint bar says B cancels. */
val openConfirms = mutableIntStateOf(0)

/** The button that opens [c]'s confirm; it never runs the action itself. [quiet]: a press does nothing (it keeps the focus). */
@Composable
fun ConfirmTrigger(c: Confirm, text: String, enabled: Boolean, modifier: Modifier = Modifier, quiet: Boolean = false) {
    OutlinedButton({ if (!quiet) c.ask() }, modifier.control().focusRequester(c.origin), enabled) { Text(text) }
    LaunchedEffect(Unit) { if (c.refocus) { c.refocus = false; c.origin.placeFocus() } }
}

/**
 * Whether an open confirm uses a D-pad key itself: a move to its other button, and Left/Right always (focus
 * never leaves it). Up/Down that found no button go on to the page, whose scroll rule shows the rest of a
 * long confirm; focus still stays (its exit is cancelled).
 */
fun confirmKeyUsed(dir: FocusDirection, moved: Boolean): Boolean =
    moved || dir == FocusDirection.Left || dir == FocusDirection.Right

/**
 * The question (amber), what is lost, then Cancel, focused, and the action in the error colour. B
 * cancels. Either button brings the question into view with it.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ConfirmBlock(c: Confirm, ask: String, detail: String, action: String, onConfirm: () -> Unit) {
    BackHandler { c.cancel() }
    val openedAt = remember { android.os.SystemClock.uptimeMillis() }
    val cancel = remember { FocusRequester() }
    val error = MaterialTheme.colorScheme.error
    val band = remember { FocusBand(everyControl = true) }
    val block = remember { BringIntoViewRequester() }
    val buttons = remember { BringIntoViewRequester() }
    val buttonsAt = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(block), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WarnLine(ask, MaterialTheme.typography.titleSmall, Modifier.bandStart(band))
        // In full: a narrow column (Debloat's 260 dp side on the DS) cut it after three lines.
        Text(detail, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(RingGap - 8.dp))
        val cancelText = stringResource(R.string.cancel)
        val density = LocalDensity.current
        // Side by side only when both labels fit one line; a two-line action label stacks them.
        WithWidest({
            listOf(cancelText, action).forEach { OutlinedButton({}, Modifier.clearAndSetSemantics { }, enabled = false) { Text(it, maxLines = 1) } }
        }) { widest, width ->
        val two = with(density) { sideBySide(widest, width, RingGap.toPx()) }
        // An open confirm keeps the focus in every direction: B or one of its buttons closes it. Left/Right are used
        // here; Up/Down with no button that way go on to the page, which scrolls a long confirm so it can be read.
        val focus = LocalFocusManager.current
        CompositionLocalProvider(LocalFocusBand provides band) { Box(
            Modifier
                .onKeyEvent { e ->
                    val dir = when (e.key) {
                        Key.DirectionUp -> FocusDirection.Up
                        Key.DirectionDown -> FocusDirection.Down
                        Key.DirectionLeft -> FocusDirection.Left
                        Key.DirectionRight -> FocusDirection.Right
                        else -> return@onKeyEvent false
                    }
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent true
                    confirmKeyUsed(dir, moved = focus.moveFocus(dir))
                }
                .focusProperties { exit = { if (RingHold.on) FocusRequester.Default else FocusRequester.Cancel } }
                .focusGroup()
                .bringIntoViewRequester(buttons)
                .onGloballyPositioned { buttonsAt[0] = it },
        ) { ButtonGroup(if (two) 2 else 1) {
            OutlinedButton(c::cancel, Modifier.control().weight(1f).focusRequester(cancel)) { Text(cancelText) }
            OutlinedButton(
                {
                    if (!actionTooSoon(openedAt, android.os.SystemClock.uptimeMillis())) {
                        c.confirm(onConfirm)
                    }
                },
                Modifier.control().weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
                border = BorderStroke(1.dp, error),
            ) { Text(action) }
        } } }
        }
    }
    LaunchedEffect(Unit) {
        cancel.placeFocus()
        // The whole block, question to buttons, after Cancel's own scroll: by touch Cancel takes no focus and nothing
        // scrolled it in, and by the pad the band stops at Cancel, which left a stacked Remove cut (wide, 260 dp column).
        repeat(2) { withFrameNanos { } }
        block.bringIntoView()
        // Taller than the page: the buttons win.
        val at = buttonsAt[0]?.takeIf { it.isAttached }
        if (at != null && at.boundsInWindow().height < at.size.height - 1) buttons.bringIntoView()
    }
    DisposableEffect(Unit) {
        openConfirms.intValue++
        onDispose {
            openConfirms.intValue--
            // Closed in place (either button or B): its focused button leaves, a second A must not act on what comes
            // next. Not when it leaves with its section (still open): the new page's own placing counts then.
            if (!c.open) FocusPlaced.now()
        }
    }
}
