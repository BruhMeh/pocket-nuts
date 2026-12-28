package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.optimize.PanelColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PanelColorTest {
    /** The matrix of 68 words with only [set] not 0. */
    private fun words(vararg set: Pair<Int, Int>) = MutableList(68) { 0 }.also { w -> set.forEach { (i, v) -> w[i] = v } }

    private fun diagonal(r: Double, g: Double, b: Double, offset: Double = 0.0) =
        listOf(doubleArrayOf(offset, r, 0.0, 0.0), doubleArrayOf(offset, 0.0, g, 0.0), doubleArrayOf(offset, 0.0, 0.0, b))

    /** The words that changed the panel as expected when they were sent by hand. */
    @Test fun parcelWordsAreTheOnesThePanelTook() {
        // Tint 1 / 0.9 / 0.75.
        assertEquals(
            words(5 to 1072693248, 28 to -858993459, 29 to 1072483532, 53 to 1072168960),
            PanelColor.words(diagonal(1.0, .9, .75)),
        )
        // Offset 0.35, gain 0.65 on each channel.
        assertEquals(
            words(
                3 to 1079398400, 4 to -858993459, 5 to 1071959244, 25 to 1079398400, 28 to -858993459, 29 to 1071959244,
                47 to 1079398400, 52 to -858993459, 53 to 1071959244,
            ),
            PanelColor.words(diagonal(1 - .35, 1 - .35, 1 - .35, .35)),
        )
        // From the sliders' own values.
        assertEquals(
            words(3 to -1068507136, 5 to 1073217536, 25 to -1068507136, 29 to 1073217536, 47 to -1068507136, 53 to 1073217536),
            PanelColor.words(PanelColor(contrast = 1.5f).rows()),
        )
        assertEquals(
            words(
                4 to 1106383576, 5 to 1071867599, 6 to 474164389, 7 to 1071047403, 8 to -20615843, 9 to 1067613106,
                26 to 261134012, 27 to 1069233786, 28 to -1910401454, 29 to 1072394613, 30 to -20615843, 31 to 1067613106,
                48 to 261134012, 49 to 1069233786, 50 to 474164389, 51 to 1071047403, 52 to 804017878, 53 to 1071720379,
            ),
            PanelColor.words(PanelColor(saturation = .5f).rows()),
        )
    }

    /** Output of every channel for a grey input, clipped as the hardware does. */
    private fun PanelColor.grey(x: Double) = rows().map { (it[0] + (it[1] + it[2] + it[3]) * x).coerceIn(0.0, 1.0) }

    /** What SurfaceFlinger's matrix (linear light) makes of the same grey, gamma-coded. */
    private fun PanelColor.greyBefore(x: Double): List<Double> {
        val linear = if (x <= .04045) x / 12.92 else Math.pow((x + .055) / 1.055, 2.4)
        val w = if (warm) com.brumeh.pocketnuts.optimize.DisplayState.tint(com.brumeh.pocketnuts.optimize.DisplayState.kelvinFor(warmIntensity)) else null
        val m = OptimizationRepository.colorMatrixCmd(blackLevel, contrast, w).substringAfter("i32 1 ").split(" ").filter { it != "f" }.map { it.toDouble() }
        return (0..2).map { PanelColor.encoded((m[it * 5] * linear + m[12 + it]).coerceIn(0.0, 1.0)) }
    }

    @Test fun blackAndWhiteEndWhereTheOldMatrixPutThem() {
        for (c in listOf(
            PanelColor(blackLevel = .005f), PanelColor(blackLevel = .05f), PanelColor(blackLevel = .1f), PanelColor(contrast = 1.04f),
            PanelColor(contrast = 1.1f), PanelColor(warm = true, warmIntensity = 0), PanelColor(warm = true, warmIntensity = 100),
            PanelColor(blackLevel = .05f, contrast = 1.04f, warm = true),
        )) for (x in listOf(0.0, 1.0)) {
            c.grey(x).zip(c.greyBefore(x)).forEach { (new, old) -> assertEquals("$c at $x", old, new, .01) }
        }
        // The black level turns the same input black.
        for (level in listOf(.005f, .02f, .1f)) {
            val threshold = PanelColor.encoded(level.toDouble())
            assertEquals(0.0, PanelColor(blackLevel = level).grey(threshold)[0], 1e-9)
            assertTrue(PanelColor(blackLevel = level).grey(threshold + .01)[0] > 0)
        }
        // Mid-grey stays under contrast, and saturation leaves greys alone.
        assertEquals(.5, PanelColor(contrast = .9f).grey(.5)[0], 1e-9)
        PanelColor(saturation = 1.5f).grey(.3).forEach { assertEquals(.3, it, 1e-9) }
    }

    @Test fun allFourComposeInTheOldOrder() {
        val all = PanelColor(1.2f, .05f, 1.04f, warm = true, warmIntensity = 100)
        val tint = PanelColor(warm = true, warmIntensity = 100).rows()
        val c = PanelColor.encoded(.05f.toDouble())
        val rgb = listOf(.8, .5, .6)
        val luma = .2126 * rgb[0] + .7152 * rgb[1] + .0722 * rgb[2]
        all.rows().forEachIndexed { i, r ->
            val saturated = luma + (rgb[i] - luma) * 1.2f
            val expected = (((saturated - c) / (1 - c) - .5) * 1.04f + .5) * tint[i][1 + i]
            assertEquals(expected, r[0] + r[1] * rgb[0] + r[2] * rgb[1] + r[3] * rgb[2], 1e-9)
        }
    }

    @Test fun stockIsOffAndNotAnIdentityMatrix() {
        assertTrue(PanelColor().stock)
        assertFalse("i32 296" in PanelColor().script())
        assertEquals(PanelColor.words(diagonal(1.0, 1.0, 1.0)), PanelColor.words(PanelColor().rows()))
        for (c in listOf(PanelColor(saturation = .95f), PanelColor(blackLevel = .005f), PanelColor(contrast = .99f), PanelColor(warm = true, warmIntensity = 0))) assertFalse(c.stock)
    }

    /**
     * Runs a script against a stand-in for the display service that keeps what it is sent, as the real one does.
     * Returns the result and the matrix left on ("off" when none), and in [calls] the parcels it got.
     */
    private fun run(script: String, hashes: String = KNOWN, client: Int = 3, write: Int = 0, keeps: Boolean = true, before: String = "off"): Pair<String?, String> {
        assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("panel").toFile()
        val d = dir.path.replace('\\', '/')
        File(dir, "on").writeText(before)
        File(dir, "calls").writeText("")
        val f = File(dir, "run.sh")
        f.writeText(
            """
            md5sum() { [ ${'$'}# = 4 ] && for h in $hashes; do echo "${'$'}h  /vendor/x"; done; }
            vnd() {
              shift 3; set -- ${'$'}(echo "${'$'}*" | sed 's/i32 //g'); echo "${'$'}*" >> $d/calls
              case "${'$'}3 ${'$'}4" in
                "0 1") echo "Result: Parcel(00000000 00000008 0000000$client 00000000 '................')" ;;
                "103 0") echo off > $d/on; echo "Result: Parcel(00000000 00000000   '........')" ;;
                "103 1") shift 8; [ $write = 0 ] && ${if (keeps) "echo \"\$*\"" else "echo \"\$* 0\" | cut -d' ' -f2-"} > $d/on
                  echo "Result: Parcel(0000000$write 00000000   '........')" ;;
                "102 3") echo "Result: Parcel("
                  set -- 0 280 1 1 ${'$'}(cat $d/on); n=0
                  while [ ${'$'}# -gt 0 ]; do
                    printf '  0x%08x: %08x %08x %08x %08x '"'"': (a'"'"'0000'"'"'\n' ${'$'}n ${'$'}((${'$'}1 & 0xffffffff)) ${'$'}((${'$'}2 & 0xffffffff)) ${'$'}((${'$'}3 & 0xffffffff)) ${'$'}((${'$'}4 & 0xffffffff))
                    n=${'$'}((n + 16)); shift 4
                  done; echo ")" ;;
              esac
            }
            """.trimIndent() + "\n" + script.replace("/vendor/bin/vndservice", "vnd") + "\necho still here\n",
        )
        val out = ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        // `exit` ends the script's own subshell, not a session that stays open.
        assertTrue(out, out.trim().endsWith("still here"))
        calls = File(dir, "calls").readLines()
        val left = File(dir, "on").readText().trim()
        dir.deleteRecursively()
        return PanelColor.result(out) to left
    }

    private var calls = emptyList<String>()

    private val warm = PanelColor(1.2f, .05f, 1.04f, warm = true)

    @Test fun aKnownServiceGetsTheMatrixAndGivesItBack() {
        val sent = PanelColor.words(warm.rows()).joinToString(" ")
        assertEquals("ok" to sent, run(warm.script()))
        assertEquals(listOf("0 8 0 1", "0 296 103 1 3 0 0 1 $sent", "0 16 102 3 0 0"), calls)
        assertEquals("ok" to "off", run(PanelColor().script(), before = sent))
        assertEquals(listOf("0 8 0 1", "0 24 103 0 3 0 0 0"), calls)
        assertEquals("ok" to "off", run(PanelColor.CHECK_ONLY))
        assertEquals(listOf("0 8 0 1"), calls)
    }

    @Test fun anythingUnexpectedLeavesNoColorOn() {
        // Another build of one library, or none readable: not even a call.
        assertEquals("unknown" to "off", run(warm.script(), hashes = KNOWN.replace("20cee17b", "20cee17c")))
        assertEquals(emptyList<String>(), calls)
        assertEquals("unknown" to "off", run(warm.script(), hashes = ""))
        assertEquals("unknown" to "off", run(PanelColor.CHECK_ONLY, hashes = ""))
        // Another client id: registered, nothing written.
        assertEquals("unknown" to "off", run(warm.script(), client = 2))
        assertEquals(listOf("0 8 0 1"), calls)
        // Refused, or kept as something else: turned off.
        assertEquals("wrong" to "off", run(warm.script(), write = 7, before = "1 2 3"))
        assertEquals("wrong" to "off", run(warm.script(), keeps = false))
        assertEquals("0 24 103 0 3 0 0 0", calls.last())
        // The script never ran to its end.
        assertEquals(null, PanelColor.result(""))
    }

    private companion object {
        const val KNOWN = "20cee17b48030b8397764133e12e9ce7 e6dd85488b2ae7c8877e49b18871c3b3 49cd55a57955bea943e4913d30bf729e 3d73f3f9c1ec31502f457170080e089e"
    }
}
