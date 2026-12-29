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
        // Mid-grey stays under contrast, and saturation leaves greys alone.
        assertEquals(.5, PanelColor(contrast = .9f).grey(.5)[0], 1e-9)
        PanelColor(saturation = 1.5f).grey(.3).forEach { assertEquals(.3, it, 1e-9) }
    }

    @Test fun blackLevelKeepsWhiteAndTheOldMidGrey() {
        fun out(level: Float, grey: Int) = PanelColor(blackLevel = level).grey(grey / 255.0)[0] * 255
        // Level, input and output of 255.
        for ((level, x, y) in listOf(
            Triple(.05f, 127, 115), Triple(.05f, 64, 46), Triple(.05f, 22, 0), Triple(.05f, 255, 255),
            Triple(.1f, 127, 99), Triple(.1f, 45, 0), Triple(.1f, 255, 255),
        )) assertEquals("$level: $x", y.toDouble(), out(level, x), .5)
        assertTrue(out(.05f, 23) > 0 && out(.1f, 46) > 0)
        assertEquals(.087, PanelColor.threshold(.05), .0005)
        assertEquals(.179, PanelColor.threshold(.1), .0005)
        // Every step of the slider: mid-grey as the old matrix leaves it, and no jump from stock.
        assertEquals(0.0, PanelColor.threshold(0.0), 0.0)
        var last = 0.0
        for (step in 1..20) {
            val c = PanelColor(blackLevel = step / 200f)
            assertEquals("$c", c.greyBefore(127 / 255.0)[0] * 255, c.grey(127 / 255.0)[0] * 255, 1.0)
            val k = PanelColor.threshold(step / 200.0)
            assertTrue("$step: $last to $k", k > last && k - last < .012)
            last = k
        }
    }

    @Test fun allFourComposeInTheOldOrder() {
        val all = PanelColor(1.2f, .05f, 1.04f, warm = true, warmIntensity = 100)
        val tint = PanelColor(warm = true, warmIntensity = 100).rows()
        val c = PanelColor.threshold(.05f.toDouble())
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
     * [good]: a screen that answers as it should whatever the other does.
     * Returns the result and the matrix left on ("off" when none; the bottom screen's in [bottom]), and in [calls] the parcels it got.
     */
    private fun run(script: String, hashes: String = KNOWN, client: String = "00000000 00000008 00000003 00000000", write: Int = 0, off: Int = 0, keeps: Boolean = true, reads: Boolean = true, missing: String? = null, before: String = "off", good: Int = -1): Pair<String?, String> {
        assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("panel").toFile()
        val d = dir.path.replace('\\', '/')
        File(dir, "on0").writeText(before)
        File(dir, "on3").writeText(before)
        File(dir, "calls").writeText("")
        // The libraries the script looks at.
        Regex("/vendor/(lib64|bin/hw)/[^\\s\"]+").findAll(script).map { it.value }.filter { missing == null || missing !in it }
            .forEach { File(dir, it).apply { parentFile!!.mkdirs(); writeText("") } }
        val f = File(dir, "run.sh")
        f.writeText(
            """
            md5sum() { [ ${'$'}# = 4 ] && for h in $hashes; do echo "${'$'}h  /vendor/x"; done; }
            vnd() {
              shift 3; set -- ${'$'}(echo "${'$'}*" | sed 's/i32 //g'); echo "${'$'}*" >> $d/calls
              on=$d/on${'$'}1; client="$client"; write=$write; off=$off; keeps=$keeps
              [ ${'$'}1 = $good ] && { client="00000000 00000008 00000003 00000000"; write=0; off=0; keeps=true; }
              case "${'$'}3 ${'$'}4" in
                "0 1") echo "Result: Parcel(${'$'}client '................')" ;;
                "103 0") [ ${'$'}off = 0 ] && echo off > ${'$'}on; echo "Result: Parcel(0000000${'$'}off 00000000   '........')" ;;
                "103 1") shift 8; [ ${'$'}write = 0 ] && if ${'$'}keeps; then echo "${'$'}*"; else echo "${'$'}* 0" | cut -d' ' -f2-; fi > ${'$'}on
                  echo "Result: Parcel(0000000${'$'}write 00000000   '........')" ;;
                "102 3") echo "Result: Parcel(${if (reads) "" else "NULL)"}"; ${if (reads) "" else "return"}
                  set -- 0 280 1 1 ${'$'}(cat ${'$'}on); n=0
                  while [ ${'$'}# -gt 0 ]; do
                    printf '  0x%08x: %08x %08x %08x %08x '"'"': (a'"'"'0000'"'"'\n' ${'$'}n ${'$'}((${'$'}1 & 0xffffffff)) ${'$'}((${'$'}2 & 0xffffffff)) ${'$'}((${'$'}3 & 0xffffffff)) ${'$'}((${'$'}4 & 0xffffffff))
                    n=${'$'}((n + 16)); shift 4
                  done; echo ")" ;;
              esac
            }
            """.trimIndent() + "\n" + script.replace("/vendor/bin/vndservice", "vnd").replace("/vendor/", "$d/vendor/") + "\necho still here\n",
        )
        val out = ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        // `exit` ends the script's own subshell, not a session that stays open.
        assertTrue(out, out.trim().endsWith("still here"))
        calls = File(dir, "calls").readLines()
        val left = File(dir, "on0").readText().trim()
        bottom = File(dir, "on3").readText().trim()
        dir.deleteRecursively()
        return PanelColor.result(out) to left
    }

    private var calls = emptyList<String>()
    private var bottom = ""

    private val warm = PanelColor(1.2f, .05f, 1.04f, warm = true)

    @Test fun aKnownServiceGetsTheMatrixAndGivesItBack() {
        val sent = PanelColor.words(warm.rows()).joinToString(" ")
        assertEquals("ok" to sent, run(warm.script()))
        assertEquals(listOf("0 8 0 1", "0 296 103 1 3 0 0 1 $sent", "0 16 102 3 0 0"), calls)
        assertEquals("ok" to "off", run(PanelColor().script(), before = sent))
        assertEquals(listOf("0 8 0 1", "0 24 103 0 3 0 0 0"), calls)
        assertEquals("ok" to "off", run(PanelColor.checkOnly()))
        assertEquals(listOf("0 8 0 1"), calls)
    }

    /** Each starts with another matrix of ours on. */
    @Test fun aServiceNotKnownIsToldFromOneThatDoesNotAnswer() {
        val on = PanelColor.words(PanelColor(contrast = 1.04f).rows()).joinToString(" ")
        // Another build of one library: not even a call. Another client id: registered, nothing written.
        assertEquals("unknown" to on, run(warm.script(), hashes = KNOWN.replace("20cee17b", "20cee17c"), before = on))
        assertEquals(emptyList<String>(), calls)
        assertEquals("unknown" to on, run(warm.script(), client = "00000000 00000008 00000002 00000000", before = on))
        assertEquals(listOf("0 8 0 1"), calls)
        // One of the files is not there: another build too, though only three hashes come.
        for (file in listOf("libsdmcore", "libsdm-color", "libsdedrm", "composer-service"))
            assertEquals(file, "unknown" to on, run(warm.script(), hashes = KNOWN.substringBeforeLast(" "), missing = file, before = on))
        assertEquals(emptyList<String>(), calls)
        // Hashes not read, or not all; no answer, an error or an empty one: nothing written, and nothing learned.
        for (hashes in listOf("", KNOWN.substringBeforeLast(" "), KNOWN.replace("20cee17b", "zzzzzzzz"))) {
            assertEquals(hashes, "failed" to on, run(warm.script(), hashes = hashes, before = on))
            assertEquals("failed" to on, run(PanelColor.checkOnly(), hashes = hashes, before = on))
        }
        for (client in listOf("NULL)", "Error: 0xffffffffffffffe0 \\\"Broken pipe\\\")", "00000007 00000000")) {
            assertEquals(client, "failed" to on, run(warm.script(), client = client, before = on))
            assertEquals(client, "failed" to on, run(PanelColor().script(), client = client, before = on))
        }
    }

    @Test fun aMatrixNotKeptAsSentIsTurnedOff() {
        // Refused, or taken and not read back: nothing learned about the layout, and off.
        assertEquals("refused" to "off", run(warm.script(), write = 7, before = "1 2 3"))
        assertEquals("refused" to "off", run(warm.script(), reads = false))
        assertEquals("lost" to "1 2 3", run(warm.script(), write = 7, off = 7, before = "1 2 3"))
        assertEquals("wrong" to "off", run(warm.script(), keeps = false))
        assertEquals("0 24 103 0 3 0 0 0", calls.last())
        // Not turned off either: the color left on is not one the app chose.
        assertEquals("lost", run(warm.script(), keeps = false, off = 7).first)
        assertEquals("lost" to "1 2 3", run(PanelColor().script(), off = 7, before = "1 2 3"))
        // The script never ran to its end.
        assertEquals(null, PanelColor.result(""))
    }

    /** Each screen gets its own calls; whichever fails, both end the same. */
    @Test fun twoScreensGetTheSameMatrixOrNone() {
        val both = "0 3"
        val sent = PanelColor.words(warm.rows()).joinToString(" ")
        assertEquals("ok" to sent, run(warm.script(both)))
        assertEquals(sent, bottom)
        assertEquals(listOf("0 8 0 1", "3 8 0 1") + listOf(0, 3).flatMap { listOf("$it 296 103 1 3 0 0 1 $sent", "$it 16 102 3 0 0") }, calls)
        assertEquals("ok" to "off", run(PanelColor().script(both), before = sent))
        assertEquals("off", bottom)
        for ((good, bad) in listOf(0 to 3, 3 to 0)) {
            // Not known, or no answer: neither is written.
            assertEquals("unknown" to "1 2 3", run(warm.script(both), client = "00000000 00000008 00000002 00000000", before = "1 2 3", good = good))
            assertEquals("1 2 3", bottom)
            assertEquals("failed" to "1 2 3", run(warm.script(both), client = "NULL)", before = "1 2 3", good = good))
            assertEquals("1 2 3", bottom)
            // Not taken, or not kept: both off.
            assertEquals("$bad", ("refused" to "off") to "off", run(warm.script(both), write = 7, before = "1 2 3", good = good) to bottom)
            assertEquals("$bad", ("wrong" to "off") to "off", run(warm.script(both), keeps = false, good = good) to bottom)
            // One does not turn off: not known what is on, and the other is still turned off.
            val left = run(PanelColor().script(both), off = 7, before = "1 2 3", good = good)
            assertEquals("lost", left.first)
            assertEquals("$bad", "off", if (good == 0) left.second else bottom)
        }
    }

    /** A reply of the real service to command 102, after the tint 1 / 0.9 / 0.75. */
    @Test fun readsTheRealServicesReply() {
        assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val f = File.createTempFile("reply", ".sh")
        val call = PanelColor.checkOnly().lines().single { it.startsWith("call()") }.replace("/vendor/bin/vndservice", "vnd")
        f.writeText("d=0\nvnd() { cat <<'EOF'\n$REPLY\nEOF\n}\n$call\ncall i32 16 i32 102 i32 3 i32 0 i32 0\n")
        val out = ProcessBuilder("sh", f.path.replace('\\', '/')).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
        f.delete()
        val sent = PanelColor.words(diagonal(1.0, .9, .75)).joinToString(" ") { "%08x".format(it) }
        assertEquals("00000000 00000118 00000001 00000001 $sent", out)
    }

    private companion object {
        val REPLY = """
            Result: Parcel(
              0x00000000: 00000000 00000118 00000001 00000001 '................'
              0x00000010: 00000000 00000000 00000000 00000000 '................'
              0x00000020: 00000000 3ff00000 00000000 00000000 '.......?........'
              0x00000030: 00000000 00000000 00000000 00000000 '................'
              0x00000040: 00000000 00000000 00000000 00000000 '................'
              0x00000050: 00000000 00000000 00000000 00000000 '................'
              0x00000060: 00000000 00000000 00000000 00000000 '................'
              0x00000070: 00000000 00000000 00000000 00000000 '................'
              0x00000080: cccccccd 3feccccc 00000000 00000000 '.......?........'
              0x00000090: 00000000 00000000 00000000 00000000 '................'
              0x000000a0: 00000000 00000000 00000000 00000000 '................'
              0x000000b0: 00000000 00000000 00000000 00000000 '................'
              0x000000c0: 00000000 00000000 00000000 00000000 '................'
              0x000000d0: 00000000 00000000 00000000 00000000 '................'
              0x000000e0: 00000000 3fe80000 00000000 00000000 '.......?........'
              0x000000f0: 00000000 00000000 00000000 00000000 '................'
              0x00000100: 00000000 00000000 00000000 00000000 '................'
              0x00000110: 00000000 00000000 00000000 00000000 '................')
        """.trimIndent()

        const val KNOWN = "20cee17b48030b8397764133e12e9ce7 e6dd85488b2ae7c8877e49b18871c3b3 49cd55a57955bea943e4913d30bf729e 3d73f3f9c1ec31502f457170080e089e"
    }
}
