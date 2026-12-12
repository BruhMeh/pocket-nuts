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
