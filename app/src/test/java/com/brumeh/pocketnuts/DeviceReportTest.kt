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

    private val gpu get() = lines.dropWhile { "== gpu ==" !in it }.drop(1).takeWhile { "== " !in it }

    /** The MediaTek clock line as the app runs it, on a /proc of our own under [root]. */
    private fun gpufreq(root: File): List<String> {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        val line = gpu.single { "gpufreq_opp_dump" in it }.substringBeforeLast(" >> ").replace("/proc/", root.path.replace('\\', '/') + "/proc/")
        val f = File.createTempFile("gpu", ".sh").apply { writeText(line + "\n") }
        return ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readLines().also { f.delete() }
    }

    @Test fun gpuReadsTheMediaTekClockFilesOnlyWhereTheyAre() {
        // kgsl, mali folders, the MediaTek files: nothing else, nothing written.
        assertEquals(3, gpu.size)
        val text = gpu.joinToString("\n")
        listOf("echo 0 >", "echo 1 >", "> /proc", "gpufreq_opp_freq").forEach { assertFalse("writes: $it", it in text) }
        val root = java.nio.file.Files.createTempDirectory("gpu").toFile()
        // Snapdragon: no folder, no line, as in 0.9.14.
        assertEquals(emptyList<String>(), gpufreq(root))
        // Pocket Air Mini without root: the folder is listed, the files are closed (QA, 2026-12-27).
        File(root, "proc/gpufreq").mkdirs()
        assertEquals(listOf("gpufreq/gpufreq_opp_dump=not readable", "gpufreq/gpufreq_var_dump=not readable"), gpufreq(root))
        // Empty, and a read that fails (a folder stands in for SELinux's denial).
        File(root, "proc/gpufreq/gpufreq_opp_dump").writeText("")
        File(root, "proc/gpufreq/gpufreq_var_dump").mkdirs()
        assertEquals(listOf("gpufreq/gpufreq_opp_dump=not readable", "gpufreq/gpufreq_var_dump=not readable"), gpufreq(root))
        root.deleteRecursively()
    }

    @Test fun gpuKeepsTheFileTextOnOneLineAndCutsALongDump() {
        val root = java.nio.file.Files.createTempDirectory("gpu").toFile()
        // Shape of a MediaTek dump; no real one read yet (needs a rooted MediaTek unit).
        val opp = (0 until 200).joinToString("") { "[$it] freq = ${886000 - it * 2000}, volt = 75000, vsram = 75000\n" }
        File(root, "proc/gpufreq").mkdirs()
        File(root, "proc/gpufreq/gpufreq_opp_dump").writeText(opp)
        File(root, "proc/gpufreq/gpufreq_var_dump").writeText("g_cur_opp_freq = 886000\n== not a section\n")
        File(root, "proc/gpufreqv2").mkdirs()
        File(root, "proc/gpufreqv2/gpufreq_status").writeText("[GPU] Freq: 886000\n")
        val out = gpufreq(root)
        assertEquals(3, out.size)
        assertEquals("gpufreq/gpufreq_opp_dump=" + opp.take(2048).replace('\n', ';'), out[0])
        assertTrue(out[0].length < 2100)
        // A line of the file never starts a line of the report, so it cannot open a section.
        assertEquals("gpufreq/gpufreq_var_dump=g_cur_opp_freq = 886000;== not a section;", out[1])
        assertEquals("gpufreqv2/gpufreq_status=[GPU] Freq: 886000;", out[2])
        root.deleteRecursively()
    }

    /** The section's lines as the app runs them, with the commands they read answered by [stubs]. */
    private fun ayaButton(stubs: String): List<String> {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        val section = lines.dropWhile { "== aya_button ==" !in it }.drop(1).takeWhile { "== " !in it }
        val f = File.createTempFile("button", ".sh").apply { writeText(stubs + "\n" + section.joinToString("\n") { it.substringBeforeLast(" >> ") } + "\n") }
        return ProcessBuilder("sh", f.path).directory(f.parentFile).redirectErrorStream(true).start().inputStream.bufferedReader().readLines().map { it.trim() }.also { f.delete(); File(f.parentFile, "tick").delete() }
    }

    @Test fun ayaButtonSaysBoundCrashedAndNamesNoOtherApp() {
        val out = ayaButton(
            """
            settings() { echo 1; }
            sleep() { echo x >> tick; }
            pidof() { case "${'$'}1" in com.ayaneo.gamewindow) echo 17467;; com.ayaneo.home) echo 5989;; esac; }
            cut() { case "${'$'}*" in */proc/17467/*) [ -e tick ] && echo "R 300 12" || echo "R 200 12";; */proc/*) return 1;; *) command cut "${'$'}@";; esac; }
            cmd() { echo priority=0; echo org.example.launcher/.Home; }
            dumpsys() { case "${'$'}1" in accessibility) cat <<'E'
                 Bound services:{Service[label=Some, Reader, feedbackType[FEEDBACK_GENERIC], capabilities=32, requestA11yBtn=false],
                                 Service[label=AYAWindow, feedbackType[FEEDBACK_GENERIC], capabilities=9, requestA11yBtn=false],
                                 Service[label=Passos de volume do Pocket Nuts, feedbackType[], capabilities=8]}
                 Enabled services:{{com.ayaneo.gamewindow/com.ayaneo.gamewindow.service.WindowKeyEventService}, {org.example.reader/org.example.reader.Service}}
                 Binding services:{}
                 Crashed services:{{com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService}, {org.example.reader/org.example.reader.Service}}
                 Client list info:{
            E
            ;; window) cat <<'E'
              Window #0 Window{e2e404f u0 My Game (USA)}:
                mOwnerUid=10082 showForAllUsers=true package=org.example.game appop=NONE
                isOnScreen=true
                isVisible=true
              Window #1 Window{5549044 u0 com.ayaneo.gamewindow/com.ayaneo.gamewindow.Panel}:
                mOwnerUid=1000 showForAllUsers=true package=com.ayaneo.gamewindow appop=NONE
                mAttrs={(0,0)(wrapxfill) gr=END CENTER_VERTICAL sim={adjust=pan} ty=ACCESSIBILITY_OVERLAY fmt=TRANSLUCENT
                isOnScreen=true
                isVisible=false
              Window #2 Window{61841f2 u0 My Game (USA)}:
                mOwnerUid=1000 showForAllUsers=true package=com.ayaneo.home appop=NONE
                isOnScreen=false
                isVisible=false
            E
            ;; power) echo '  mWakefulness=Awake'; echo '  mWakefulness=Asleep'
            ;; display) echo '  DisplayDeviceInfo{"Built-in Screen": uniqueId="local:1", 1080 x 1920, state ON, committedState ON, type INTERNAL}'
                echo '  DisplayDeviceInfo{"Built-in Screen": uniqueId="local:2", 1080 x 1920, state OFF, type INTERNAL}'
            ;; activity) echo '    topResumedActivity=ActivityRecord{6959961 u0 org.example.game/.Main} t227}'
            ;; esac; }
            ps() { cat <<'E'
              PID S     ELAPSED     TIME NAME
             1873 S  1-01:47:28 00:00:00 com.ayaneo.update
            17467 R    02:39:27 00:09:09 com.ayaneo.gamewindow
            18000 S    00:01:27 00:00:09 org.example.game
            19000 S    00:00:27 00:00:02 com.brumeh.pocketnuts
            E
            }
            logcat() { cat <<'E'
            01-02 00:12:14.100 I/am_kill (  915): [0,5473,org.example.game,900,empty]
            01-02 19:19:47.716 I/am_anr  (  915): [0,5989,com.ayaneo.home,552124101,Input dispatching timed out (My Game, a window)]
            01-02 19:19:49.060 I/am_kill (  915): [0,5989,com.ayaneo.home,-700,bg anr]
            01-02 19:19:50.060 I/am_kill (  915): [0,5990,com.ayaneo.home,0,depends on provider org.example.game/.Data in dying proc org.example.game]
            01-02 19:20:49.060 I/am_crash(  915): [6001,0,com.ayaneo.home,552124101,java.lang.IllegalStateException,/storage/x/My Game.iso,A.java,3]
            E
            }
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                "accessibility_state=bound: (other); AYAWindow; Passos de volume do Pocket Nuts; binding: crashed: com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService; (other);",
                "accessibility_enabled=1",
                "process com.ayaneo.gamewindow pid=17467 state=R age=02:39:27 cpu=00:09:09",
                "process com.brumeh.pocketnuts pid=19000 state=S age=00:00:27 cpu=00:00:02",
                "main_thread com.ayaneo.gamewindow R 200 12 -> R 300 12",
                "main_thread com.ayaneo.home not readable -> not readable",
                "window com.ayaneo.gamewindow/com.ayaneo.gamewindow.Panel (0,0)(wrapxfill) ty=ACCESSIBILITY_OVERLAY isOnScreen=true isVisible=false",
                "window (other) isOnScreen=false isVisible=false",
                "windows_read=3",
                "mWakefulness=Awake displays=ON OFF",
                "home_in_front=no home=org.example.launcher",
                "events_since=01-02 00:12:14",
                "01-02 19:19:47.716 am_anr com.ayaneo.home pid=5989 Input dispatching timed out",
                "01-02 19:19:49.060 am_kill com.ayaneo.home pid=5989 bg anr",
                "01-02 19:19:50.060 am_kill com.ayaneo.home pid=5990 depends on provider",
                "01-02 19:20:49.060 am_crash com.ayaneo.home pid=6001 java.lang.IllegalStateException",
            ),
            out,
        )
    }

    @Test fun ayaButtonSaysWhenItCouldNotBeRead() = assertEquals(
        listOf("accessibility_state=not read", "accessibility_enabled=", "windows_read=0", "displays=", "home_in_front=not read home=", "events_since="),
        ayaButton("settings() { :; }; dumpsys() { :; }; ps() { :; }; logcat() { :; }; pidof() { :; }; cmd() { :; }; sleep() { :; }"),
    )

    @Test fun theHomeAppInFrontIsSaidWithoutTheActivity() {
        for (top in listOf("    topResumedActivity=ActivityRecord{1 u0 org.example.launcher/.Home} t2}", "  ResumedActivity: ActivityRecord{1 u0 org.example.launcher/.Home t2}")) {
            val out = ayaButton("settings() { :; }; dumpsys() { [ \"${'$'}1\" = activity ] && echo '$top'; }; ps() { :; }; logcat() { :; }; pidof() { :; }; cmd() { echo org.example.launcher/.Home; }; sleep() { :; }")
            assertTrue(out.toString(), "home_in_front=yes home=org.example.launcher" in out)
        }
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

class ReportVersionTest {
    @Test fun versionIsUnderTheFirstLineAlsoWhenLimited() {
        assertEquals("# Report v1\npocket_nuts=1.2.3 (4)\ndate=x\n", DeviceReport.withVersion("# Report v1\ndate=x\n", "1.2.3 (4)"))
        assertEquals("# Report v1 (limited: no root)\npocket_nuts=1.2.3 (4)\n== identity ==\n",
            DeviceReport.withVersion("# Report v1 (limited: no root)\n== identity ==\n", "1.2.3 (4)"))
    }
}

class IssueUrlTest {
    private fun link(model: String, report: String, bug: String? = null, copied: Boolean = false) =
        com.brumeh.pocketnuts.device.DeviceReport.issueLink(model, report, bug, copied)

    @Test fun shortReportGoesInTheLink() {
        val l = link("KONKR Pocket Block", "# Pocket Nuts device report v1\n== identity ==\nmodel=Pocket Block\n== end ==\n")
        assertTrue(l.url.startsWith("https://github.com/BruhMeh/pocket-nuts/issues/new?template=device_report.yml"))
        assertTrue(l.url.contains("&model=KONKR%20Pocket%20Block"))
        assertTrue(l.url.contains("&report=%60%60%60%0A%23%20Pocket%20Nuts%20device%20report%20v1%0A%3D%3D%20identity%20%3D%3D%0Amodel%3DPocket%20Block"))
        assertEquals(emptyList<String>(), l.leftOut)
    }

    @Test fun bugFormCarriesModelVersionAndReport() {
        val l = link("AYANEO Pocket S", "x\n== identity ==\na=1\n== end ==", bug = "0.9.4")
        assertTrue(l.url.startsWith("https://github.com/BruhMeh/pocket-nuts/issues/new?template=bug_report.yml"))
        assertTrue(l.url.contains("&model=AYANEO%20Pocket%20S") && l.url.contains("&version=0.9.4") && l.url.contains("&report="))
        assertFalse(l.url.contains("&title="))
    }

    /** A made-up report shaped like real ones (12-18 thousand characters encoded, mostly package lists). */
    private val synthetic: String = buildString {
        appendLine("# Pocket Nuts device report v1")
        appendLine("date=2026-12-20 18:02")
        appendLine("runner=2000 u:r:shell:s0")
        appendLine("== identity ==")
        listOf("model" to "Test Handheld X1", "device" to "testx1", "name" to "testx1_global", "brand" to "Example", "manufacturer" to "Example",
            "board.platform" to "kalama", "soc.manufacturer" to "QTI", "soc.model" to "SM8550", "hardware" to "qcom",
            "build.display.id" to "TESTX1_1.0.0_20261201", "build.version.release" to "13", "build.version.sdk" to "33",
            "build.fingerprint" to "Example/testx1_global/testx1:13/TQ3A.230901.001/20261201:user/release-keys",
            "vendor.build.fingerprint" to "Example/testx1_global/testx1:13/TQ3A.230901.001/20261201:user/release-keys",
        ).forEach { (k, v) -> appendLine("ro.product.$k=$v") }
        appendLine("== system ==")
        appendLine("kernel=5.15.94-android13-8-o-gabcdef123456\nselinux=Enforcing\ncgroup_freezer=yes\ntelephony_feature=0\nnoril=yes\nxsu=yes xsud_socket=yes\nsu=\nmyroot_service=0")
        appendLine("== display ==")
        appendLine("wm_size=Physical size: 1080x1920 wm_density=Physical density: 400\nrefresh_rates=fps=60.0 fps=90.0 fps=120.0 \nnavigation_mode=2")
        repeat(8) { appendLine("[ ] com.android.internal.display.cutout.emulation.variant$it") }
        appendLine("== cpu ==")
        listOf("0" to "0 1 2", "3" to "3 4 5 6", "7" to "7").forEach { (p, c) ->
            appendLine("policy$p cpus=$c gov=walt hw=307200-3187200 cur_max=3187200 avail=" + (1..24).joinToString(" ") { (307200 + it * 120000).toString() })
        }
        appendLine("== gpu ==")
        appendLine("kgsl_model=Adreno740v2 kgsl_freqs=680000000 615000000 550000000 475000000 401000000 348000000 295000000 220000000 kgsl_max=680000000")
        appendLine("mali= devfreq=3d00000.qcom,kgsl-3d0 soc:qcom,cpu-cpu-llcc-bw soc:qcom,cpu-llcc-ddr-bw")
        appendLine("== memory ==")
        appendLine("blocks=96 offline=0 movable=32 block_size_hex=8000000\nMemTotal: 15782360 kB MemAvailable: 9123456 kB SwapFree: 4194300 kB uptime_s=86400")
        appendLine("pasr_enabled=true pasr_hal=running pasr_app: on_device=1 installed=0 disabled=0")
        appendLine("== charge ==")
        repeat(6) { appendLine("/sys/class/power_supply/node$it/online exists=yes value=1") }
        appendLine("battery: AC powered: false;USB powered: true;status: 2;level: 77;voltage: 4210;temperature: 310;")
        appendLine("== controller ==")
        appendLine("yt_usb_switch_status=null peripheral_power=no")
        appendLine("input_devices=bus=0x0000 Virtual; bus=0x0019 gpio-keys; bus=0x0003 Example Controller; bus=0x0005 (bluetooth);")
        repeat(14) { appendLine("pin /soc/pinctrl@f000000/usb-handle-en5v-gpio-$it phandle=0000009$it pins=gpio2$it level=output-high") }
        repeat(10) { appendLine("gpiochip${289 + it * 12} label=chip$it base=${289 + it * 12} ngpio=12 phandle=000000c$it") }
        appendLine("== apps ==")
        appendLine("shizuku=versionName=13.5.4\ncom.ayaneo.home versionName=2.1.0\ndefault_ime=com.android.inputmethod.latin/.LatinIME")
        appendLine("default_home=com.ayaneo.home/.ui.main.MainActivity\naccessibility_services=com.brumeh.pocketnuts/.tdp.VolumeKeyService (user app) ")
        appendLine("== system_packages_installed ==")
        repeat(240) { appendLine("com.vendor.example.package$it") }
        appendLine("== system_packages_removed_for_user ==")
        repeat(10) { appendLine("com.vendor.removed$it") }
        appendLine("== system_packages_disabled ==")
        repeat(20) { appendLine("com.vendor.disabled$it") }
        appendLine("== end ==")
        appendLine("== app_log ==")
        appendLine("log_since=12-20 17:40:01.123")
        repeat(12) { appendLine("12-20 17:5$it:00.000 W/PocketNutsTdp( 1234): cycle took 3100 ms") }
        appendLine("== app_charge ==")
        appendLine("backend=SEEVISION limit=on at=80 bypass=false stopped_at=80 not_held=false not_resumed=false")
    }

    @Test fun aLongReportIsCutByWholeSectionsWithIdentityInside() {
        val max = com.brumeh.pocketnuts.device.DeviceReport.MAX_ISSUE_URL
        // Too long for the link as a whole, like every real report.
        assertTrue(java.net.URLEncoder.encode(synthetic, "UTF-8").length > 2 * max)
        for (bug in listOf(null, "0.9.12")) for (copied in listOf(false, true)) {
            val l = link("Example Test Handheld X1", synthetic, bug, copied)
            assertTrue(l.url.length <= max)
            val text = java.net.URLDecoder.decode(l.url.substringAfter("&report="), "UTF-8")
            assertTrue(text, "== identity ==\nro.product.model=Test Handheld X1" in text)
            // Never a package list, and every section either whole or absent.
            assertFalse("== system_packages" in text)
            for ((name, part) in com.brumeh.pocketnuts.device.DeviceReport.sections(synthetic).second) {
                if (part.substringAfter('\n').isBlank()) continue
                assertEquals(name, "== $name ==" in text, name !in l.leftOut)
                if (name !in l.leftOut) assertTrue(name, part.trimEnd() in text)
            }
            assertTrue("system_packages_installed" in l.leftOut)
            // The note only when the report was copied.
            assertEquals(copied, text.startsWith(com.brumeh.pocketnuts.device.DeviceReport.CLIPBOARD_NOTE + "\n```"))
        }
        // A bug report puts the app's own log before the hardware tables.
        val bugText = java.net.URLDecoder.decode(link("X", synthetic, "0.9.12", true).url.substringAfter("&report="), "UTF-8")
        assertTrue(bugText.indexOf("== app_log ==") in 0 until bugText.indexOf("== display ==").let { if (it < 0) Int.MAX_VALUE else it })
    }

    @Test fun reportWithoutRoomLeavesOnlyTheForm() {
        val l = link("X", "== identity ==\n" + "a".repeat(10_000) + "\n")
        assertFalse(l.url.contains("&report="))
        assertTrue(l.url.length <= com.brumeh.pocketnuts.device.DeviceReport.MAX_ISSUE_URL)
        assertEquals(listOf("identity"), l.leftOut)
    }

    @Test fun userPathsAndFileNamesAreHidden() {
        val hide = com.brumeh.pocketnuts.device.DeviceReport.Companion::hidePaths
        assertEquals("java.io.FileNotFoundException: /storage/emulated/0/…: open failed",
            hide("java.io.FileNotFoundException: /storage/emulated/0/ROMs/My Game (USA).iso: open failed"))
        assertEquals("at /storage/<card>/…", hide("at /storage/1A2B-3C4D/Games/Secret Name.zip"))
        assertEquals("/sdcard/Android/data/org.ppsspp.ppsspp/…", hide("/sdcard/Android/data/org.ppsspp.ppsspp/files/memstick/SAVE.bin"))
        assertEquals("content://com.android.externalstorage.documents/tree/<card>%3A…",
            hide("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3APrivate%2FFolder"))
        // System paths stay.
        assertEquals("/sys/class/power_supply/battery/online exists=yes", hide("/sys/class/power_supply/battery/online exists=yes"))
    }
}
