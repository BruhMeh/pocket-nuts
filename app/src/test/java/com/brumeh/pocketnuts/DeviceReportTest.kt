package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.debloat.DebloatRules
import com.brumeh.pocketnuts.device.CantaPreset
import com.brumeh.pocketnuts.device.DeviceReport
import com.brumeh.pocketnuts.tdp.ChargeBackend
import com.brumeh.pocketnuts.tdp.ChargeHistory
import com.brumeh.pocketnuts.tdp.ChargeLimit
import com.brumeh.pocketnuts.tdp.ChargeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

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

    @Test fun chargeIsOnlyReadAndQuietWhenANodeIsMissing() {
        val section = lines.dropWhile { "== charge ==" !in it }.drop(1).takeWhile { "== " !in it }
        assertEquals(4, section.size)
        val text = section.joinToString("\n")
        listOf("settings put", "echo 0 >", "echo 1 >", "am start").forEach { assertFalse("writes: $it", it in text) }
        Regex("""(cat|settings get|dumpsys) [^|)]+""").findAll(text).forEach { assertTrue(it.value, it.value.trim().endsWith("2>/dev/null")) }
        // Every setting and node the app detects or uses, so a new one is not left out of the report.
        val used = ChargeBackend.entries.flatMap { b -> listOf(true, false).map { ChargeLimit.command(b, it, 80) } } + ChargeLimit.DETECT
        Regex("""/sys/class/[\w/-]+|ayaneo/share/\w+""").findAll(used.joinToString("\n")).map { it.value }.toSet()
            .forEach { assertTrue("not in the report: $it", it in text) }
    }

    private val controller get() = lines.dropWhile { "== controller ==" !in it }.drop(1).takeWhile { "== " !in it }

    @Test fun controllerIsOnlyReadAndQuietWhenANodeIsMissing() {
        assertEquals(4, controller.size)
        val text = controller.joinToString("\n")
        listOf("settings put", "echo 0 >", "echo 1 >", "export", "/value", "/direction").forEach { assertFalse("touches a pin: $it", it in text) }
        Regex("""(cat|od|ls|find|settings get) [^|)]+""").findAll(text).forEach { assertTrue(it.value, it.value.trim().endsWith("2>/dev/null")) }
    }

    @Test fun controllerSaysWhichPinsTheChargerDrives() {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        val root = java.nio.file.Files.createTempDirectory("ctrl").toFile()
        val r = root.path.replace('\\', '/')
        // As the app runs it: without the report file, and here on a tree of our own.
        fun run(): List<String> {
            val f = File.createTempFile("ctrl", ".sh").apply {
                writeText("settings() { echo null; }\n" + controller.joinToString("\n") {
                    it.substringBeforeLast(" >> ").replace("/sys/firmware/devicetree/base", "$r/dt").replace("/sys/class/gpio", "$r/gpio")
                } + "\n")
            }
            return ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readLines().map { it.trim() }.also { f.delete() }
        }
        // A model with none of it: one line, no errors.
        assertEquals(listOf("yt_usb_switch_status=null peripheral_power=no"), run())

        fun put(name: String, text: String) = File(root, name).apply { parentFile!!.mkdirs(); writeText(text, Charsets.ISO_8859_1) }
        fun h(v: Int) = "\u0000\u0000\u0005" + v.toChar()
        put("dt/soc/qcom,pmic_glink/qcom,battery_charger/pinctrl-names", "default\u0000sleep\u0000")
        put("dt/soc/qcom,pmic_glink/qcom,battery_charger/pinctrl-0", h(0x93) + h(0x94))
        put("dt/soc/qcom,pmic_glink/qcom,battery_charger/pinctrl-1", h(0x97))
        val pin = "dt/soc/pinctrl@f000000/usb-handle-en5v-gpio-default"
        put("$pin/phandle", h(0x94)); put("$pin/mux/pins", "gpio28\u0000"); put("$pin/config/pins", "gpio28\u0000"); put("$pin/config/output-high", "")
        put("dt/soc/pinctrl@f000000/unrelated/phandle", h(0x11))
        put("gpio/gpiochip301/label", "f000000.pinctrl\n"); put("gpio/gpiochip301/base", "301\n"); put("gpio/gpiochip301/ngpio", "211\n")
        put("gpio/gpiochip301/device/of_node/phandle", h(0xc5))
        assertEquals(
            listOf(
                "yt_usb_switch_status=null peripheral_power=no",
                "charger /soc/qcom,pmic_glink/qcom,battery_charger names=default sleep  pinctrl-0= 93050000 94050000  pinctrl-1= 97050000",
                "pin /soc/pinctrl@f000000/usb-handle-en5v-gpio-default phandle=94050000 pins=gpio28 gpio28  level=output-high",
                "gpiochip301 label=f000000.pinctrl base=301 ngpio=211 phandle=c5050000",
            ),
            run(),
        )
        root.deleteRecursively()
    }

    @Test fun collectsNothingPersonal() {
        val text = lines.joinToString("\n")
        listOf("ro.serialno", "getprop ro.boot.serialno", "dumpsys account", "list-networks", "list packages -3")
            .forEach { assertFalse("collects $it", text.contains(it)) }
    }
}

class ChargeReportTest {
    @Test fun saysWhatTheLimitUsesAndDid() {
        var t = LocalDateTime.of(2026, 1, 2, 3, 4, 5)
        val h = ChargeHistory { t }
        h.add(79, "stopped_at=0")
        t = t.plusMinutes(1)
        h.add(80, "stopped_at=0") // Nothing changed but the level.
        h.add(80, "stopped_at=80")
        val s = DeviceReport.chargeState(ChargeBackend.AYANEO, ChargeSettings(enabled = true, limit = 80), 80, notHeld = true, notResumed = false, history = h.text())
        assertEquals(
            """
            == app_charge ==
            backend=AYANEO limit=on at=80 bypass=false stopped_at=80 not_held=true not_resumed=false
            01-02 03:04:05 level=79 stopped_at=0
            01-02 03:05:05 level=80 stopped_at=80
            """.trimIndent(),
            s,
        )
        assertEquals(2, DeviceReport.chargeState(null, ChargeSettings(), 0, false, false, "").lines().size)
    }

    @Test fun historyKeepsTheLastChanges() {
        val h = ChargeHistory()
        repeat(100) { h.add(50, "n=$it") }
        assertEquals(ChargeHistory.MAX, h.text().lines().size)
        assertTrue(h.text().endsWith("n=99"))
    }

    @Test fun aFailedCommandLeavesNoOutputInTheReport() {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        assertTrue(DeviceReport.LOG_FILTER in DeviceReport.appLog("x"))
        val log = File.createTempFile("applog", ".txt").apply {
            writeText(
                "01-02 03:04:05.678 W/PocketNutsShell( 12): ROOT rc=1 timedOut=false cmd=dumpsys x out=first com.game.one\n" +
                    "01-02 03:04:05.678 W/PocketNutsShell( 12): topResumedActivity com.game.two\n" +
                    "01-02 03:04:06.000 W/PocketNutsShell( 12): output spool off: the daemon could not write /x\n" +
                    "01-02 03:04:07.000 I/PocketNutsCharge( 12): stop at 80\n",
            )
        }
        val f = File.createTempFile("applog", ".sh").apply { writeText("${DeviceReport.LOG_FILTER} < '${log.path.replace('\\', '/')}'\n") }
        val out = ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
        log.delete(); f.delete()
        assertEquals(
            """
            01-02 03:04:05.678 W/PocketNutsShell( 12): ROOT rc=1 timedOut=false
            01-02 03:04:06.000 W/PocketNutsShell( 12): output spool off: the daemon could not write /x
            01-02 03:04:07.000 I/PocketNutsCharge( 12): stop at 80
            """.trimIndent(),
            out,
        )
    }

    @Test fun appLogHasTheChargeLimitsLines() = assertTrue("PocketNutsCharge:I" in DeviceReport.appLog("x"))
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
