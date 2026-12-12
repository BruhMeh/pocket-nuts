package com.brumeh.pocketnuts

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeftIntoRailTest {
    private val shown = Rect(64f, 48f, 640f, 427f) // the page beside the rail, under the top bar

    @Test fun aFarJumpGoesToTheRail() {
        // Micro Classic Home: from the hero link to Export, out of view at the page's left edge.
        assertTrue(leftGoesToRail(Rect(240f, 150f, 360f, 198f), Rect(80f, 900f, 200f, 948f), shown))
        // DS Home: from Report a bug to the Battery tile above it, both at the page's left edge.
        assertTrue(leftGoesToRail(Rect(80f, 330f, 340f, 378f), Rect(80f, 200f, 300f, 256f), shown))
    }

    @Test fun aNormalLeftStays() {
        // Same row: the chip to the left.
        assertFalse(leftGoesToRail(Rect(300f, 200f, 400f, 248f), Rect(180f, 200f, 290f, 248f), shown))
        // Performance: from the pane back to its list item, visible, further up and to the left.
        assertFalse(leftGoesToRail(Rect(260f, 300f, 600f, 348f), Rect(72f, 100f, 236f, 156f), shown))
    }
}
