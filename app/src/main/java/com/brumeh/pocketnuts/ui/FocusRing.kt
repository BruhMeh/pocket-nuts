package com.brumeh.pocketnuts.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * A light outline while focused. These handhelds are driven with a D-pad, and Material's focus
 * overlay on a filled or outlined button is too faint to find. Not the accent: next to a filled
 * accent button an accent ring only made the button look taller.
 */
fun Modifier.focusRing(radius: Int = 24): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.hasFocus }
        .border(3.dp, if (focused) MaterialTheme.colorScheme.onSurface else Color.Transparent, RoundedCornerShape(radius.dp))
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
