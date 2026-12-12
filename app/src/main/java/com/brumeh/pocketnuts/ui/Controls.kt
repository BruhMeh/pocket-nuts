package com.brumeh.pocketnuts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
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
import androidx.compose.material.icons.filled.Warning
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

/** Gap between the items of one group; 16 dp between groups. */
val Gap = 8.dp

/** A button's focus ring and its 48 dp floor (Material's default is 40). */
fun Modifier.control(radius: Int = 24): Modifier = focusRing(radius).heightIn(min = ControlHeight)

/** A row inside a card: the whole row takes focus; the card's 16 dp padding leaves room for the ring. */
fun Modifier.rowFocus(): Modifier = focusRing(12)

/** A stadium chip, 48 dp tall, with the focus ring. */
@Composable
fun AppChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
) = FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    modifier = Modifier.focusRing(24).then(modifier).height(ControlHeight),
    leadingIcon = leadingIcon,
    shape = CircleShape,
)

/**
 * One choice out of a few, as equal-width chips. As many per row as fit at [minWidth] each, and
 * the rows balanced (four that fit three a row become two and two), so no label is cut.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, minWidth: Dp = 104.dp) {
    if (options.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fit = ((maxWidth + Gap) / (minWidth + Gap)).toInt().coerceIn(1, options.size)
        val rows = (options.size + fit - 1) / fit
        val perRow = (options.size + rows - 1) / rows
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Gap),
            verticalArrangement = Arrangement.spacedBy(Gap),
            maxItemsInEachRow = perRow,
        ) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    // The fill alone is a colour cue: the check says "chosen" too.
                    leadingIcon = if (selected == value) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }) else null,
                    label = {
                        Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    modifier = Modifier.focusRing(24).weight(1f).height(ControlHeight),
                    shape = CircleShape,
                )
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
fun WarnLine(text: String, style: TextStyle = MaterialTheme.typography.bodySmall) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Warning, null, tint = WarnColor, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Text(text, style = style, color = WarnColor)
    }
}

/** Buttons that belong together: equal widths, two a row, a lone last one takes the whole row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ButtonGroup(content: @Composable FlowRowScope.() -> Unit) = FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(Gap),
    verticalArrangement = Arrangement.spacedBy(Gap),
    maxItemsInEachRow = 2,
    content = content,
)

/**
 * One row of cards or tiles: [columns] cells of equal width, every one as tall as the tallest
 * ([cell] gets a modifier with weight and fillMaxHeight); a short last row keeps the column widths.
 * Rows measure intrinsic heights, so cells must not use subcomposition (BoxWithConstraints, lazy lists).
 */
@Composable
fun <T> CardRow(cells: List<T>, columns: Int, cell: @Composable (T, Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Gap)) {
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
    /** Focus goes back to the button that asked once the block closes without acting. */
    internal var refocus = false
    val origin = FocusRequester()
    fun ask() { open = true }
    fun cancel() { open = false; refocus = true }
    fun confirm(action: () -> Unit) { open = false; action() }
}

@Composable
fun rememberConfirm() = remember { Confirm() }

/** The button that opens [c]'s confirm; it never runs the action itself. */
@Composable
fun ConfirmTrigger(c: Confirm, text: String, enabled: Boolean, modifier: Modifier = Modifier) {
    OutlinedButton(c::ask, modifier.control().focusRequester(c.origin), enabled) { Text(text) }
    LaunchedEffect(Unit) { if (c.refocus) { c.refocus = false; runCatching { c.origin.requestFocus() } } }
}

/** The question (amber), what is lost (at most 3 lines), then Cancel, focused, and the action in the error colour. B cancels. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConfirmBlock(c: Confirm, ask: String, detail: String, action: String, onConfirm: () -> Unit) {
    BackHandler { c.cancel() }
    val cancel = remember { FocusRequester() }
    val error = MaterialTheme.colorScheme.error
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(ask, style = MaterialTheme.typography.titleSmall, color = WarnColor)
        // In full: a narrow column (Debloat's 260 dp side on the DS) cut it after three lines.
        Text(detail, style = MaterialTheme.typography.bodyMedium)
        ButtonGroup {
            OutlinedButton(c::cancel, Modifier.control().weight(1f).focusRequester(cancel)) { Text(stringResource(R.string.cancel)) }
            OutlinedButton(
                { c.confirm(onConfirm) },
                Modifier.control().weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
                border = BorderStroke(1.dp, error),
            ) { Text(action) }
        }
    }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
}
