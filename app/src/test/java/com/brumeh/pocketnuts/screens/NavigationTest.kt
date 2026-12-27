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

    /** Right from the side menu goes back to the control the ring left from: the last one before the menu. */
    private fun Handheld.rightComesBack(section: Int, downs: Int) {
        if (section > 0) open(section)
        press(KeyEvent.KEYCODE_DPAD_DOWN, downs)
        // Left may pass other controls on the way (a column beside the list): the last of them is the one left.
        var was = focused()!!.label
        repeat(4) {
            if (focused()?.rail != true) {
                was = focused()!!.label
                press(KeyEvent.KEYCODE_DPAD_LEFT)
            }
        }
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
        // With the list in a pane of its own (WIDE, DS) the overview has no row that opens it.
        assumeTrue("no overview row opens the list beside it", !wide)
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

    /** The app list: opened by its overview row, or beside the overview (WIDE, DS), entered with Right. */
    private fun Handheld.openList() {
        open(DEBLOAT)
        if (wide) {
            repeat(3) { if (!inList()) press(KeyEvent.KEYCODE_DPAD_RIGHT) }
            assertTrue("Right from the overview does not reach the list beside it: ${focused()}", inList())
            return
        }
        goTo(text("debloat_all_title", Handheld.preset().size))
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    /** The focus is in the list: on a filter chip, the search icon or an app row. */
    private fun Handheld.inList() = onChip() || focused()?.label == text("debloat_search") || appRows().any { it.first.focused }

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
     * At least 3 whole rows without a warning. With a row that carries a two-line warning in view, 2 whole rows are the
     * accepted limit at any font: a third would cost the package line or the buttons. [bars] counts the picked apps' bar and
     * the search field: on the Block, the lowest screen, either one leaves 2, and 1 at the larger font; on the MICRO 2 both
     * at the larger font leave 1 and part of the next.
     */
    private fun Handheld.enoughRows(state: String, bars: Int) {
        val whole = wholeRows()
        val least = when {
            size == Size.BLOCK && bars > 0 -> if (scale > 1f) 1 else 2
            size == Size.MICRO && bars == 2 && scale > 1f -> 1
            else -> 3
        }
        val ok = (whole.size >= least && appRows().size >= 2) || (whole.size >= 2 && appRows().any { warned(it.second) })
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

    private val chips = listOf("filter_all_count", "filter_caution", "filter_safe", "filter_removed_count")

    private fun Handheld.isChip(s: Spot) = chips.any { s.label.startsWith(before(it)) }

    private fun Handheld.onChip(): Boolean = focused()?.let { isChip(it) } == true

    /**
     * Back to the filter chips by the list's own keys: Up from a row, Left from the search icon beside them, Down from
     * the top bar, Right from the overview beside the list. A walk would try Down first and go through every row.
     */
    private fun Handheld.toChips() {
        val bar = 64 * density()
        repeat(60) {
            if (onChip()) return
            val f = focused()
            press(when {
                f?.label == text("debloat_search") -> KeyEvent.KEYCODE_DPAD_LEFT
                f != null && f.full.bottom <= bar -> KeyEvent.KEYCODE_DPAD_DOWN
                f != null && wide && !inList() -> KeyEvent.KEYCODE_DPAD_RIGHT
                else -> KeyEvent.KEYCODE_DPAD_UP
            })
        }
        assertTrue("the filter chips are not reached: ${focused()}", onChip())
    }

    /**
     * Chooses the filter chip whose label starts with [chip]'s text, moving toward it on screen from chip to chip (one
     * a row on a narrow screen, two on a wide one); a move that leaves the chips goes back to them and tries again.
     */
    private fun Handheld.filter(chip: String) {
        val want = before(chip)
        toChips()
        repeat(12) {
            val f = focused() ?: return@repeat
            if (f.label.startsWith(want)) return@repeat
            val target = page().firstOrNull { it.label.startsWith(want) && isChip(it) }
            val key = when {
                target == null -> KeyEvent.KEYCODE_DPAD_DOWN
                target.full.center.y > f.full.bottom -> KeyEvent.KEYCODE_DPAD_DOWN
                target.full.center.y < f.full.top -> KeyEvent.KEYCODE_DPAD_UP
                target.full.center.x > f.full.center.x -> KeyEvent.KEYCODE_DPAD_RIGHT
                else -> KeyEvent.KEYCODE_DPAD_LEFT
            }
            press(key)
            if (!onChip()) toChips()
        }
        assertTrue("the $want chip is not reached: ${focused()}", focused()?.label?.startsWith(want) == true)
        frames(400)
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    /** The search icon, right of the chips. */
    private fun Handheld.openSearch() {
        toChips()
        // Beside the middle chips on a near-square screen: Right, else the next chip.
        val search = text("debloat_search")
        repeat(6) {
            if (focused()?.label != search) press(KeyEvent.KEYCODE_DPAD_RIGHT)
            if (focused()?.label != search) press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        assertEquals("Right from the chips", text("debloat_search"), focused()?.label)
        frames(400)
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
        // At the list's top the chips take the room by design (one a row in the longer labels): measured once Down
        // has scrolled them away.
        repeat(8) { if (page().any { isChip(it) && it.shown.height > 0 }) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        enoughRows("$picked picked, search ${if (search) "open" else "closed"}", bars = (if (picked > 0) 1 else 0) + (if (search) 1 else 0))
        if (picked > 0) buttonsReached()
    }

    @Test fun rowsNonePicked() = device { rows(0, search = false) }

    @Test fun rowsNonePickedSearch() = device { rows(0, search = true) }

    @Test fun rowsOnePicked() = device(removed = REMOVED) { rows(1, search = false) }

    @Test fun rowsOnePickedSearch() = device(removed = REMOVED) { rows(1, search = true) }

    @Test fun rowsManyPicked() = device(removed = REMOVED) { rows(4, search = false) }

    @Test fun rowsManyPickedSearch() = device(removed = REMOVED) { rows(4, search = true) }

    /**
     * Every row of the Side effects filter carries a two-line warning: at least 2 whole rows, and the buttons whole. On
     * the Block and the MICRO 2 at the larger font, 1 whole row is the accepted limit.
     */
    @Test fun rowsSideEffectsFilter() = device {
        openList()
        filter("filter_caution")
        pick(1)
        toRow()
        val whole = wholeRows()
        assertTrue("Side effects filter: ${whole.size} whole rows", whole.size >= (if ((size == Size.BLOCK || size == Size.MICRO) && scale > 1f) 1 else 2))
        buttonsReached()
    }

    /**
     * The narrow list page opens on its first app row, the filter already chosen by the row that opened it; Up from
     * there goes to the chip in use. With the list in a pane of its own, entering it lands on the chip in use.
     */
    @Test fun listOpensAtFirstRow() = device {
        val all = before("filter_all_count")
        if (wide) {
            // Beside the overview: Right goes to the row beside its button, Down from its last control to the chip in use.
            open(DEBLOAT)
            val listLeft = page().filter { isChip(it) }.minOfOrNull { it.full.left } ?: error("no filter chips beside the overview: ${page()}")
            val last = page().filter { it.clickable && it.enabled && it.full.right <= listLeft }.maxByOrNull { it.full.bottom } ?: error("no overview control: ${page()}")
            repeat(8) { if (focused()?.label != last.label) press(KeyEvent.KEYCODE_DPAD_DOWN) }
            assertEquals("the overview's last control", last.label, focused()?.label)
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            assertTrue("Down from the overview's last control: ${focused()}", focused()?.label?.startsWith(all) == true)
            return@device
        }
        openList()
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
        val remove = before("remove_selected")
        repeat(3) { if (focused()?.label?.startsWith(remove) != true) press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertTrue("Remove is not reached along the picked apps' buttons: ${focused()}", focused()?.label?.startsWith(remove) == true)
        frames(400)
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

    /** Down past the end of the list's first group, then back up to that group's first row; [look] after each press. */
    private fun Handheld.pastGroupAndBack(look: (String) -> Unit) {
        openList()
        toRow()
        val first = appRows().first { it.first.focused }.second.let { com.brumeh.pocketnuts.debloat.PkgGroup.of(it) }
        fun group() = appRows().firstOrNull { it.first.focused }?.second?.let { com.brumeh.pocketnuts.debloat.PkgGroup.of(it) }
        var downs = 0
        while (group() == first && downs < 150) { press(KeyEvent.KEYCODE_DPAD_DOWN); downs++; look("down $downs") }
        assertTrue("Down never leaves the first group: ${focused()}", group() != first)
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_DOWN); look("down") }
        val second = group()
        var ups = 0
        // Up to the second group's first row, where its title is sticky at the list's top, and one row past it.
        while (group() == second && ups < 20) { press(KeyEvent.KEYCODE_DPAD_UP); ups++; look("up $ups") }
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_UP); look("up") }
    }

    /** The group titles on screen now, as each is drawn: "Qualcomm · 38". */
    private fun Handheld.titles(): List<Triple<String, androidx.compose.ui.geometry.Rect, Boolean>> {
        val names = listOf("group_google", "group_qualcomm", "group_ayaneo", "group_android", "group_other").map { text(it) }
        return texts().filter { (words, r, _) -> r.height > 0 && names.any { words.startsWith("$it ·") } }
    }

    /** Walking down past a group's title and back up, the focused row is always whole. */
    @Test fun focusedRowWhole() = device {
        val cut = mutableListOf<String>()
        pastGroupAndBack { step ->
            val f = appRows().firstOrNull { it.first.focused }?.first
            if (f != null && !f.whole) {
                keepPicture(step)
                cut += "$step: $f"
            }
        }
        assertEquals(emptyList<String>(), cut)
    }

    /**
     * Walking down past a group's title and back up, nothing of the focused row is drawn over a sticky title: no ring
     * colour in the band the title's bar covers (its text and 8 dp above and below, the list's width).
     */
    @Test fun ringNeverOverGroupTitle() = device {
        val over = mutableListOf<String>()
        pastGroupAndBack { step ->
            val px = density()
            for ((words, r, _) in titles()) {
                val bar = androidx.compose.ui.geometry.Rect(r.left - 16 * px, r.top - 8 * px, window().width - 16 * px, r.bottom + 8 * px)
                if (accentIn(bar)) {
                    keepPicture(step)
                    over += "$step: ring over \"$words\" at $bar, focus ${focused()}"
                }
            }
        }
        assertEquals(emptyList<String>(), over)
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
