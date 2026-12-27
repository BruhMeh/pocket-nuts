package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.debloat.DebloatRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Focus after the side menu, after B and after a touch; a confirm opened by touch; Debloat's app list on small screens. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavigationTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()
    @get:Rule val defects = DefectRule()

    private val landscape get() = size.land

    /**
     * In portrait (a MICRO 2 whose panel a game left unrotated) only the cases of that layout run: there the app has no
     * side menu, and a page opened by R1 gets no focus (ControlsTest.pagesHaveFocus), which every other case would trip
     * over first.
     */
    private fun device(removed: Set<String> = emptySet(), game: Boolean = false, portrait: Boolean = false, test: Handheld.() -> Unit) {
        assumeTrue("a landscape case", landscape || portrait)
        screen(rule, name, size, lang, scale, removed, prefs = { if (game) withGame(it) }, test = test)
    }

    /** A game with its own profile: PPSSPP. */
    private fun withGame(app: android.content.Context) {
        shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = GAME
            applicationInfo = android.content.pm.ApplicationInfo().also { it.packageName = GAME; it.nonLocalizedLabel = "PPSSPP" }
        })
        // The app read its settings before the test began: through its own repository.
        (app as com.brumeh.pocketnuts.PocketNutsApp).tdp.update { it.copy(games = mapOf(GAME to com.brumeh.pocketnuts.tdp.ClockCaps())) }
    }

    // --- Right from the side menu goes back to the control the focus came from ---

    private fun Handheld.rightComesBack(section: Int, downs: Int) {
        if (section > 0) open(section)
        press(KeyEvent.KEYCODE_DPAD_DOWN, downs)
        val was = focused()!!.label
        repeat(4) { if (focused()?.rail != true) press(KeyEvent.KEYCODE_DPAD_LEFT) }
        assertTrue("Left never reaches the side menu: ${focused()}", focused()?.rail == true)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("Right from the side menu", was, focused()?.label)
    }

    @Test fun rightComesBackHome() = device { rightComesBack(0, 2) }

    @Test fun rightComesBackDebloat() = device { rightComesBack(DEBLOAT, 2) }

    @Test fun rightComesBackOptimize() = device { rightComesBack(OPTIMIZE, 3) }

    @Test fun rightComesBackPerformance() = device { rightComesBack(PERFORMANCE, 0) }

    @Test fun rightComesBackTweaks() = device { rightComesBack(TWEAKS, 2) }

    // --- B from a page opened by a list row goes back to that row ---

    private fun Handheld.backToDebloatRow(row: String) {
        open(DEBLOAT)
        goTo(row)
        val asked = focused()!!.label
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("A did not open the list: ${focused()}", focused()?.label != asked)
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertEquals("B from the list", asked, focused()?.label)
    }

    @Test fun backToRowAllApps() = device { backToDebloatRow(text("debloat_all_title", Handheld.preset().size)) }

    @Test fun backToRowSideEffects() = device { backToDebloatRow(text("debloat_caution_title", 0).filter { !it.isDigit() }.trim()) }

    /** Two columns: B in the pane goes back to the row, a second B leaves the page. */
    @Test fun backToRowTwoColumns() = device(game = true) {
        assumeTrue("one column in portrait", landscape)
        open(PERFORMANCE)
        goTo("PPSSPP")
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("A did not go into the pane: ${focused()}", focused()?.label?.startsWith("PPSSPP") == false)
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue("B from the pane: ${focused()}", focused()?.label?.startsWith("PPSSPP") == true)
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue("a second B stays on the page", shows(text("debloat_title")) || focused()?.label?.startsWith(text("tool_debloat")) == true)
    }

    /** One column: B from the profile's page goes back to its row, not to the profile in use. */
    @Test fun backToRowOneColumn() = device(game = true, portrait = true) {
        assumeTrue("two columns in landscape", !landscape)
        open(PERFORMANCE)
        goTo("PPSSPP")
        press(KeyEvent.KEYCODE_BUTTON_A)
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue("B from the profile: ${focused()}", focused()?.label?.startsWith("PPSSPP") == true)
    }

    // --- after a touch, the first D-pad press ---

    /** The focused control is on screen: a touch elsewhere and a D-pad press leave the focus on it. */
    @Test fun touchThenPadKeepsVisible() = device {
        open(OPTIMIZE)
        press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        val was = focused()!!
        // On the page's title: no control there.
        touchAt(window().width * 0.4f, 30 * density())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("after a touch and a press", was.label, focused()?.label)
    }

    /**
     * The focused control was scrolled away by touch: the press goes to the page's primary control if it is on screen,
     * else to a control that is, else to the page's top: a whole control of the page, never the top bar.
     */
    @Test fun touchThenPadOffScreen() = device {
        open(OPTIMIZE)
        val start = focused()!!.label
        press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        val was = focused()!!.label
        val x = window().width * 0.6f
        repeat(3) { drag(x, window().height * 0.8f, window().height * 0.2f) }
        assertTrue("the drag did not scroll it away", page().first { it.label == was }.shown.height < 1f)
        val startShown = page().any { it.label == start && it.whole }
        val anyShown = page().any { it.clickable && it.whole }
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val f = focused()
        assertTrue("after the press, not a whole control of the page: $f", f != null && f.whole && !f.rail && f.label != text("refresh") && f.label != was)
        when {
            startShown -> assertEquals("the primary control is on screen", start, f!!.label)
            !anyShown -> assertEquals("nothing on screen: the page's top", start, f!!.label)
        }
    }

    // --- a confirm opened by touch near the bottom ---

    /** Remove this profile, touched where the D-pad left it: both buttons whole without scrolling. */
    @Defect("the buttons stay under the bottom edge")
    @Test fun confirmByTouch() = device(game = true) {
        open(PERFORMANCE)
        goTo("PPSSPP")
        press(KeyEvent.KEYCODE_BUTTON_A)
        goTo(text("tdp_remove_profile"))
        touch(text("tdp_remove_profile"))
        val buttons = page().filter { it.label == text("cancel") || it.label == text("tdp_remove_profile") }
        assertEquals("the confirm's buttons: ${page()}", 2, buttons.size)
        assertTrue("a button is not whole: $buttons", buttons.all { it.whole })
    }

    // --- Debloat's app list ---
    // The list on small screens: whole rows, the picked apps' buttons and the side effects question in view.

    /** The list has a column of its own (the overview beside it) when its pane is this wide. */
    private val wide get() = (if (landscape) size.w - Handheld.RAIL else size.w) >= 660

    private fun Handheld.openList() {
        open(DEBLOAT)
        goTo(text("debloat_all_title", Handheld.preset().size))
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    /** The label of a list control before its number: a filter chip, Restore, Remove. */
    private fun Handheld.before(name: String) = raw(name).substringBefore("%").trim()

    /** The app rows on screen now, with their packages. */
    private fun Handheld.appRows(): List<Pair<Spot, String>> = page().mapNotNull { s ->
        if (!s.clickable) null else Handheld.preset().firstOrNull { it in s.label.split(' ') }?.let { s to it }
    }

    /** Whole app rows now; a row whose app has a side effect carries a warning of about two lines. */
    private fun Handheld.wholeRows() = appRows().filter { it.first.whole }

    private fun warned(pkg: String) = DebloatRules.caution(pkg) != null

    /**
     * At least 3 whole rows. At the larger font, with rows that carry a two-line warning in view, 2 whole rows are
     * the accepted limit: a third would cost the package line or the buttons.
     */
    private fun Handheld.enoughRows(state: String) {
        val whole = wholeRows()
        val ok = whole.size >= 3 || (scale > 1f && whole.size >= 2 && appRows().any { warned(it.second) })
        assertTrue("$state: ${whole.size} whole app rows: ${whole.map { it.second }}", ok)
    }

    /** Down until an app row has the focus. */
    private fun Handheld.toRow() {
        repeat(8) { if (appRows().none { it.first.focused }) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("Down never reaches an app row: ${focused()}", appRows().any { it.first.focused })
    }

    /** Picks [n] rows with A from the focused one down; returns their packages. */
    private fun Handheld.pick(n: Int): List<String> {
        toRow()
        // The list opens with the focus placed on its first row: no A for 350 ms after that (TOO_SOON_MS).
        frames(400)
        val picked = mutableListOf<String>()
        repeat(n) {
            appRows().firstOrNull { it.first.focused }?.let { picked += it.second }
            press(KeyEvent.KEYCODE_BUTTON_A)
            press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        return picked
    }

    /** Up from a row to the chips and the search icon, the list's first item (a walk from a row tries every row first). */
    private fun Handheld.upToChips() {
        val chips = listOf("filter_all_count", "filter_caution", "filter_safe", "filter_removed_count").map { before(it) } + text("debloat_search")
        repeat(40) { if (chips.none { c -> focused()?.label?.startsWith(c) == true }) press(KeyEvent.KEYCODE_DPAD_UP) }
    }

    /** Chooses the filter chip whose label starts with [chip]'s text. */
    private fun Handheld.filter(chip: String) {
        upToChips()
        goTo(before(chip))
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    private fun Handheld.openSearch() {
        upToChips()
        // The icon sits right of the chips, beside the middle ones on a near-square screen: Right, else the next chip.
        val search = text("debloat_search")
        repeat(6) {
            if (focused()?.label?.startsWith(search) != true) press(KeyEvent.KEYCODE_DPAD_RIGHT)
            if (focused()?.label?.startsWith(search) != true) press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        goTo(search)
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    /** Right from an app row goes to the picked apps' buttons; Restore and Remove are both whole. */
    private fun Handheld.buttonsReached() {
        toRow()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        val restore = before("restore_selected")
        val remove = before("remove_selected")
        assertTrue("Right from a row: ${focused()}", focused()?.label?.let { it.startsWith(restore) || it.startsWith(remove) } == true)
        for (b in listOf(restore, remove)) {
            val s = page().firstOrNull { it.label.startsWith(b) }
            assertTrue("$b not whole: $s", s != null && s.whole)
        }
    }

    private fun Handheld.rows(picked: Int, search: Boolean) {
        openList()
        if (picked > 0) pick(picked)
        if (search) openSearch()
        toRow()
        enoughRows("$picked picked, search ${if (search) "open" else "closed"}")
        if (picked > 0) buttonsReached()
    }

    @Test fun rowsNonePicked() = device { rows(0, search = false) }

    @Defect("on the Konkr Block (548x377) fewer than 3 whole rows with the picked apps' bar or the search open")
    @Test fun rowsNonePickedSearch() = device { rows(0, search = true) }

    @Defect("on the Konkr Block (548x377) fewer than 3 whole rows with the picked apps' bar or the search open")
    @Test fun rowsOnePicked() = device(removed = REMOVED) { rows(1, search = false) }

    @Defect("on the Konkr Block (548x377) fewer than 3 whole rows with the picked apps' bar or the search open")
    @Test fun rowsOnePickedSearch() = device(removed = REMOVED) { rows(1, search = true) }

    @Defect("on the Konkr Block (548x377) fewer than 3 whole rows with the picked apps' bar or the search open")
    @Test fun rowsManyPicked() = device(removed = REMOVED) { rows(4, search = false) }

    @Defect("on the Konkr Block (548x377) fewer than 3 whole rows with the picked apps' bar or the search open")
    @Test fun rowsManyPickedSearch() = device(removed = REMOVED) { rows(4, search = true) }

    /** Every row of the Side effects filter carries a two-line warning: at least 2 whole rows, and the buttons whole. */
    @Test fun rowsSideEffectsFilter() = device {
        openList()
        filter("filter_caution")
        pick(1)
        toRow()
        val whole = wholeRows()
        assertTrue("Side effects filter: ${whole.size} whole rows", whole.size >= 2)
        buttonsReached()
    }

    /**
     * The narrow list page opens on its first app row, the filter already chosen by the row that opened it; Up from
     * there goes to the chip in use. With the list in a pane of its own, entering it lands on the chip in use.
     */
    @Test fun listOpensAtFirstRow() = device {
        openList()
        val all = before("filter_all_count")
        if (wide) {
            assertTrue("entering the list: ${focused()}", focused()?.label?.startsWith(all) == true)
            return@device
        }
        val f = focused()
        assertTrue("the list opens on: $f", appRows().any { it.first.focused && it.first.whole })
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("Up from the first row: ${focused()}", focused()?.label?.startsWith(all) == true)
    }

    /** Two apps with side effects and one without picked: the question that Remove opens. */
    private fun Handheld.askQuestion(): String {
        openList()
        filter("filter_caution")
        val warnedPicked = pick(2)
        filter("filter_safe")
        pick(1)
        toRow()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        goTo(before("remove_selected"))
        press(KeyEvent.KEYCODE_BUTTON_A)
        return warnedPicked.first()
    }

    /** A, once the app takes it again: it takes no A for 350 ms after it placed the focus (TOO_SOON_MS). */
    private fun Handheld.slowA() {
        frames(400)
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    private fun Handheld.closedOnRemove(how: String) =
        assertTrue("closed by $how: ${focused()}", focused()?.label?.startsWith(before("remove_selected")) == true && !shows(text("confirm_caution_detail")))

    /**
     * The question and both its buttons whole, the first picked app with a side effect whole beside them; Up and Down
     * scroll the rest and leave the focus on the buttons; B, Cancel and the back gesture close it with the ring on Remove.
     */
    @Test fun sideEffectsQuestion() = device {
        val first = askQuestion()
        val ask = texts().firstOrNull { it.first == plural("confirm_caution_ask", 2, 2) || it.first == plural("confirm_caution_ask", 3, 3) }
        assertTrue("the question is not whole: $ask", ask != null && ask.third)
        val remove = before("remove_selected")
        val buttons = page().filter { it.label == text("cancel") || it.label.startsWith(remove) }
        assertEquals("the question's buttons: ${page()}", 2, buttons.size)
        assertTrue("a button is not whole: $buttons", buttons.all { it.whole })
        assertEquals(text("cancel"), focused()?.label)
        val name = first.substringAfterLast('.')
        assertTrue("the first picked app with a side effect ($name) is not whole beside the question",
            texts().any { (words, _, whole) -> whole && words.split(' ').contains(name) })
        for (key in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP)) {
            press(key, 2)
            assertTrue("${if (key == KeyEvent.KEYCODE_DPAD_UP) "Up" else "Down"} left the buttons: ${focused()}", focused()?.let { it.label == text("cancel") || it.label.startsWith(remove) } == true)
        }
        press(KeyEvent.KEYCODE_BUTTON_B)
        closedOnRemove("B")
        slowA()
        assertEquals("the question again", text("cancel"), focused()?.label)
        slowA()
        closedOnRemove("Cancel")
        slowA()
        back()
        closedOnRemove("the back gesture")
        assertTrue("an app was removed: ${FakeShell.commands.filter { "pm uninstall" in it }}", FakeShell.commands.none { "pm uninstall" in it })
    }

    /** Walking down past a group's title and back up: the focused row is whole and never drawn over the sticky title. */
    @Test fun rowNeverUnderGroupTitle() = device {
        openList()
        toRow()
        val titles = listOf("group_google", "group_qualcomm", "group_ayaneo", "group_android", "group_other").map { text(it) }.toSet()
        val bad = mutableListOf<String>()
        fun look(step: String) {
            val f = appRows().firstOrNull { it.first.focused }?.first ?: return
            // More than the ring's growth: a row drawn over a title covers it.
            val under = texts().filter { it.first in titles && it.second.intersect(f.shown).let { r -> r.width > 0 && r.height > 4 * density() } }
            if (!f.whole || under.isNotEmpty()) bad += "$step: $f under ${under.map { it.first }}"
        }
        repeat(14) { press(KeyEvent.KEYCODE_DPAD_DOWN); look("down ${it + 1}") }
        repeat(14) { press(KeyEvent.KEYCODE_DPAD_UP); look("up ${it + 1}") }
        assertEquals(emptyList<String>(), bad)
    }

    companion object {
        const val GAME = "org.ppsspp.ppsspp"
        /** Two apps of the preset already removed, so Restore has something to do. */
        val REMOVED get() = Handheld.preset().take(2).toSet()

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} x{2}")
        fun windows() = Screens.windows("DMG en 1.0,BLOCK en 1.0,PORTRAIT en 1.0")
    }
}
