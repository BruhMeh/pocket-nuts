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
}
