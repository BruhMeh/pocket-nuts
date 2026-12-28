package com.brumeh.pocketnuts.screens

import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.Assert.assertTrue
import org.junit.rules.TestName

/** Sections after Home with R1. */
const val DEBLOAT = 1
const val OPTIMIZE = 2
const val PERFORMANCE = 3
const val BATTERY = 4
const val TWEAKS = 5

/** Runs [test] on a [Handheld]; a failure carries a picture of the window and the keys pressed. */
fun screen(
    rule: ComposeTestRule, name: TestName, size: Size, lang: String, scale: Float,
    removed: Set<String> = emptySet(), prefs: (android.content.Context) -> Unit = {}, charge: Boolean = false,
    info: com.brumeh.pocketnuts.device.DeviceInfo = Handheld.DMG_INFO, test: Handheld.() -> Unit,
) = Handheld(rule, size, lang, scale, removed = removed, prefs = prefs, charge = charge, info = info).use {
    try {
        it.test()
    } catch (e: org.junit.AssumptionViolatedException) {
        throw e
    } catch (e: Throwable) {
        val file = java.io.File("build/screens/${name.methodName.replace(Regex("[^A-Za-z0-9.]+"), "-")}.png")
        it.picture(file)
        val at = it.keptAt?.let { s -> " (at $s, the first bad step)" }.orEmpty()
        throw AssertionError("${e.message}\nPicture: ${file.absolutePath}$at\nKeys:\n${it.path.joinToString("\n")}", e)
    }
}

/** The control focused on arrival is on the page, whole, and not the top bar's Refresh. */
fun Handheld.arrived() {
    val f = focused()
    assertTrue("arrival: $f", f != null && !f.rail && f.whole && f.label != text("refresh"))
}

/** Moves with the D-pad to the control whose text holds [control]. */
fun Handheld.goTo(control: String) {
    walk(control)
    assertTrue("not reached: $control, on screen ${page()}", focused()?.label?.contains(control) == true)
    // The app takes no A for 350 ms after it placed the focus (TOO_SOON_MS): a test is not faster than a hand.
    frames(400)
}

