package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.debloat.DebloatRules
import com.brumeh.pocketnuts.device.CantaPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GenericProfileTest {
    private val generic = CantaPreset.parse(File("src/main/assets/debloat/generic.json").readText())
        .apps.map { it.packageName }

    @Test fun genericPresetIsConservative() {
        assertTrue(generic.isNotEmpty())
        generic.forEach { pkg ->
            assertFalse("$pkg is protected", DebloatRules.isProtected(pkg, "com.brumeh.pocketnuts"))
            assertEquals("$pkg has side effects", null, DebloatRules.caution(pkg))
        }
    }

    @Test fun genericPresetOnlyHoldsPackagesEveryPresetRemovesOrSafeExtras() {
        val presets = File("src/main/assets/debloat").listFiles { f -> f.name != "generic.json" }!!
            .map { f -> CantaPreset.parse(f.readText()).apps.map { it.packageName }.toSet() }
        // Each generic package is removed by all presets but at most one.
        generic.forEach { pkg ->
            val missing = presets.count { pkg !in it }
            assertTrue("$pkg missing from $missing presets", missing <= 1)
        }
    }
}

/** AYANEO's Root Script runs a file one line at a time: every line must stand on its own. */
class CollectorScriptTest {
    private val lines = File("../device-report/collect_device_report.sh").readLines()
        .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }

    @Test fun everyLineIsSelfContained() {
        lines.forEach { l ->
            assertFalse("indented (block?): $l", l.startsWith(" ") || l.startsWith("\t"))
            if (Regex("\bfor\b").containsMatchIn(l) || Regex("\bwhile\b").containsMatchIn(l)) {
                assertTrue("loop not closed: $l", l.contains("done"))
            }
            if (Regex("(^|; )if ").containsMatchIn(l)) assertTrue("if not closed: $l", l.contains("fi"))
            assertFalse("line continuation: $l", l.endsWith("\\"))
        }
    }

    @Test fun writesOnlyToTheReportFile() {
        val out = "/sdcard/Download/pocketnuts_device_report.txt"
        val writes = lines.filter { it.contains(">") && !it.contains("2>/dev/null >") }
        assertTrue(lines.first().contains("> $out"))
        writes.flatMap { Regex(">>? (/\\S+)").findAll(it).map { m -> m.groupValues[1] }.toList() }
            .filter { it != "/dev/null" }
            .forEach { assertEquals(out, it) }
    }

    @Test fun memoryIsReadWithoutAProcessPerBlock() {
        val section = lines.dropWhile { "== memory ==" !in it }.drop(1).takeWhile { "== " !in it }
        assertEquals(3, section.size)
        // 128 blocks on the ACE: no loop over them, and a missing node only counts 0.
        section.forEach { assertFalse("loop: $it", Regex("""\b(for|while)\b""").containsMatchIn(it)) }
        Regex("""cat /\S+( 2>/dev/null)?""").findAll(section.joinToString("\n")).forEach { assertTrue(it.value, it.value.endsWith("2>/dev/null")) }
    }

    @Test fun collectsNothingPersonal() {
        val text = lines.joinToString("\n")
        listOf("ro.serialno", "getprop ro.boot.serialno", "dumpsys account", "list-networks", "list packages -3")
            .forEach { assertFalse("collects $it", text.contains(it)) }
    }
}

class IssueUrlTest {
    @Test fun shortReportGoesInTheLink() {
        val url = com.brumeh.pocketnuts.device.DeviceReport.issueUrl("KONKR Pocket Block", "model=Pocket Block\n== end ==")
        assertTrue(url.startsWith("https://github.com/BruhMeh/pocket-nuts/issues/new?template=device_report.yml"))
        assertTrue(url.contains("&model=KONKR%20Pocket%20Block"))
        assertTrue(url.contains("&report=%60%60%60%0Amodel%3DPocket%20Block"))
    }

    @Test fun bugFormCarriesModelVersionAndReport() {
        val url = com.brumeh.pocketnuts.device.DeviceReport.issueUrl("AYANEO Pocket S", "x\n== end ==", bugVersion = "0.9.4")
        assertTrue(url.startsWith("https://github.com/BruhMeh/pocket-nuts/issues/new?template=bug_report.yml"))
        assertTrue(url.contains("&model=AYANEO%20Pocket%20S") && url.contains("&version=0.9.4") && url.contains("&report="))
        assertFalse(url.contains("&title="))
    }

    @Test fun longReportLeavesOnlyTheModel() {
        val url = com.brumeh.pocketnuts.device.DeviceReport.issueUrl("X", "a".repeat(10_000))
        assertFalse(url.contains("&report="))
        assertTrue(url.length <= com.brumeh.pocketnuts.device.DeviceReport.MAX_ISSUE_URL)
    }
}
