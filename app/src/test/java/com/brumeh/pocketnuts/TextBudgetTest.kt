package com.brumeh.pocketnuts

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Optimize and Tweaks rows say what the user gets in at most two lines on the narrowest screen, the
 * DMG (about 300 dp of text beside the info button and the switch), shown in full; how it works
 * stays in the `*_more` text behind the info button. The app's own font, wrapped greedily at word
 * boundaries as Compose wraps it. 1 unit = 1 dp (sp at font scale 1).
 */
class TextBudgetTest {
    private val res = File("src/main/res")

    // java.awt is in the test JVM but not on the Android unit-test compile classpath: reached by reflection.
    private val fontClass = Class.forName("java.awt.Font")
    private val frcClass = Class.forName("java.awt.font.FontRenderContext")
    private val frc = frcClass.getConstructor(Class.forName("java.awt.geom.AffineTransform"), java.lang.Boolean.TYPE, java.lang.Boolean.TYPE).newInstance(null, true, true)
    private val bounds = fontClass.getMethod("getStringBounds", String::class.java, frcClass)

    /** bodySmall: Inter 14 sp, 0.4 sp tracking (Material's default for it). */
    private val small = fontClass.getMethod("deriveFont", java.lang.Float.TYPE).invoke(
        fontClass.getMethod("createFont", Integer.TYPE, File::class.java).invoke(null, 0, File(res, "font/inter.ttf")),
        14f,
    )
    private val tracking = 0.4f

    /** bodyMedium, a confirm's detail: Inter 16 sp, 0.25 sp tracking. */
    private val body = fontClass.getMethod("deriveFont", java.lang.Float.TYPE).invoke(
        fontClass.getMethod("createFont", Integer.TYPE, File::class.java).invoke(null, 0, File(res, "font/inter.ttf")),
        16f,
    )

    private fun strings(dir: String): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(File(res, "$dir/strings.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\\"", "\"").replace("\\'", "'").replace("&amp;", "&") }

    private fun width(s: String, font: Any = small, track: Float = tracking): Float {
        val r = bounds.invoke(font, s, frc)
        return (r.javaClass.getMethod("getWidth").invoke(r) as Double).toFloat() + track * s.length
    }

    private fun lines(text: String, max: Float, font: Any = small, track: Float = tracking): Int {
        var n = 1
        var line = ""
        for (word in text.split(' ')) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (line.isNotEmpty() && width(next, font, track) > max) { n++; line = word } else line = next
        }
        return n
    }

    /**
     * A confirm's detail is shown in full and written to fit 3 lines on the DMG (551 x 480 dp):
     * about 279 dp of text in Performance's detail pane beside the 176 dp list, 423 dp in a card of
     * Debloat and Optimize.
     */
    @Test fun confirmDetailsFitThreeLinesOnTheDmg() {
        val widths = mapOf(
            "tdp_remove_text" to 279f, "rec_delete_detail" to 279f,
            "debloat_restore_detail" to 423f, "debloat_remove_detail" to 423f, "confirm_caution_detail" to 423f,
            "maint_caches_desc" to 423f,
        )
        val over = mutableListOf<String>()
        for (dir in listOf("values", "values-pt", "values-es")) {
            val t = strings(dir)
            for ((key, w) in widths) {
                val n = lines(t.getValue(key), w, body, 0.25f)
                if (n > 3) over += "$dir/$key: $n lines at $w dp"
            }
        }
        assertEquals("Over budget:\n" + over.joinToString("\n"), emptyList<String>(), over)
    }

    @Test fun moveHintKeepsItsGapsAndSizesDoNotSplit() {
        for (dir in listOf("values", "values-pt", "values-es")) {
            val t = strings(dir)
            // MoveView wraps the hint at em spaces; aapt would fold repeated plain spaces into one.
            assertEquals(dir, 5, t.getValue("ov_move_hint").split("\\u2003").size)
            // "130 %" must not break between the number and the sign.
            for (key in listOf("ov_size_value", "ov_size_fit")) assertEquals("$dir $key", true, t.getValue(key).contains("%1\$d\\u00A0%%"))
            // The hint bars' runs of spaces survive aapt only inside a quoted value.
            for (key in listOf("hint_bar", "hint_bar_confirm")) {
                val bar = t.getValue(key)
                assertEquals("$dir $key", true, bar.startsWith("\"") && bar.endsWith("\"") && bar.split("    ").size == 3)
            }
        }
    }

    /**
     * Performance's top bar on the DMG: the line under the title starts at 81 dp (rail and margin) and ends at the
     * Clock control switch (its label in labelLarge, 16 sp SemiBold, and 92 dp of switch and paddings).
     */
    @Test fun clocksOffLineFitsBesideItsSwitchOnTheDmg() {
        for (dir in listOf("values", "values-pt", "values-es")) {
            val t = strings(dir)
            val room = 551f - 81f - 92f - width(t.getValue("tdp_control_title"), body, 0.1f) * 1.06f
            val w = width(t.getValue("tdp_control_off_line"))
            assertEquals("$dir: ${w.toInt()} dp of ${room.toInt()}", true, w <= room)
        }
    }

    /** Recording's summary in Performance's list on the DMG: 136 dp of text, no in-use dot. */
    @Test fun recordingSummaryFitsTwoLines() {
        for (dir in listOf("values", "values-pt", "values-es")) {
            val t = strings(dir)
            for (rec in listOf("rec_on", "rec_off")) for (auto in listOf("rec_auto_on", "rec_auto_off")) {
                val s = "${t.getValue(rec)} · ${t.getValue(auto)}"
                assertEquals("$dir: $s", true, lines(s, 136f) <= 2)
            }
        }
    }

    @Test fun wrapsLikeTheRow() {
        assertEquals(1, lines("Fewer background jobs.", 300f))
        assertEquals(3, lines("one two three", width("three")))
    }

    @Test fun rowDescriptionsFitTwoLinesOnTheDmg() {
        val over = mutableListOf<String>()
        for (dir in listOf("values", "values-pt", "values-es")) {
            for ((key, text) in strings(dir)) {
                if (!(key.startsWith("opt_") || key.startsWith("fix_")) || !key.endsWith("_desc")) continue
                val n = lines(text.replace("%1\$d", "35").replace("%1\$s", "Pocket DMG"), 300f)
                if (n > 2) over += "$dir/$key: $n lines: $text"
            }
        }
        assertEquals("Over budget:\n" + over.joinToString("\n"), emptyList<String>(), over)
    }

    /**
     * Performance's profile list is 176 dp on the DMG: 120 dp of text once the column (8 dp), the item
     * (12 dp) and the in-use dot (16 dp) are taken. Compose breaks a word longer than that inside it
     * ("Predeterminad / o" in Spanish), so no single word of a title or summary shown there may be.
     * Titles are titleSmall (14 sp, medium): 4 % wider than the regular face measured here.
     */

    /** titleSmall in this app: Inter SemiBold 16 sp; measured on the regular face, +6 % for the weight. */
    private val title = fontClass.getMethod("deriveFont", java.lang.Float.TYPE).invoke(
        fontClass.getMethod("createFont", Integer.TYPE, File::class.java).invoke(null, 0, File(res, "font/inter.ttf")),
        16f,
    )

    /**
     * Performance's profile list is 176 dp on the DMG: 120 dp of text once the column (8 dp), the item
     * (12 dp) and the in-use dot (16 dp) are taken. Compose breaks a word longer than that inside it
     * ("Predeterminad / o" in Spanish on the DMG: 120 and 130 dp by this measure), so no single word of a
     * title or summary shown there may be.
     */
    @Test fun profileListWordsFitTheDmgColumn() {
        val titles = listOf("tdp_default", "tdp_add_game", "ov_title", "tdp_live", "tdp_rec_auto")
        val summaries = listOf(
            "tdp_preset_max", "tdp_preset_gaming", "tdp_preset_balanced", "tdp_preset_economy", "tdp_preset_custom",
            "ov_fan", "tdp_fan_auto", "tdp_fan_ayaneo", "tdp_fan_balanced", "tdp_fan_cool", "tdp_fan_quiet",
            "ov_mode_off", "ov_mode_mini", "ov_mode_compact", "ov_mode_full", "ov_custom_spot",
            "ov_top_left", "ov_top_middle", "ov_top_right", "ov_left_middle", "ov_right_middle",
            "ov_bottom_left", "ov_bottom_middle", "ov_bottom_right", "ov_top_screen", "ov_bottom_screen",
            "rec_on", "rec_off", "rec_auto_on", "rec_auto_off",
        )
        fun words(text: String) = text.replace(Regex("%\\d\\$[sd]|%%"), "").split(' ', '\u00A0').filter { it.isNotBlank() }
        val over = mutableListOf<String>()
        for (dir in listOf("values", "values-pt", "values-es")) {
            val t = strings(dir)
            for (key in titles + summaries) {
                for (word in words(t[key] ?: continue)) {
                    val w = if (key in titles) width(word, title, 0.1f) * 1.06f else width(word)
                    if (w > 120f) over += "$dir/$key: \"$word\" ${w.toInt()} dp"
                }
            }
        }
        assertEquals("Words wider than the column:\n" + over.joinToString("\n"), emptyList<String>(), over)
        // The measure itself: the break QA saw.
        assertEquals(true, width("Predeterminado", title, 0.1f) * 1.06f > 120f && width("Predeterminad", title, 0.1f) * 1.06f <= 120f)
    }
}
