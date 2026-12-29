package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.HealthStats
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellResult
import com.brumeh.pocketnuts.tdp.Watchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthWatchdogTest {
    @Test fun parsesThePocketAce() {
        val h = HealthStats.parse(
            """
            /sys/class/power_supply/battery/charge_full:6055000
            /sys/class/power_supply/battery/charge_full_design:6088000
            /sys/class/power_supply/battery/cycle_count:6
            /sys/class/power_supply/usb/online:1
            /sys/class/power_supply/usb/voltage_now:4784000
            /sys/class/power_supply/usb/current_now:450000
            /sys/devices/platform/soc/1d84000.ufshc/health_descriptor/life_time_estimation_a:0x01
            /sys/devices/platform/soc/1d84000.ufshc/health_descriptor/life_time_estimation_b:0x02
            /sys/devices/platform/soc/1d84000.ufshc/health_descriptor/eol_info:0x01
            """.trimIndent(),
        )
        assertEquals(99, h.capacityPct)
        assertEquals(6, h.cycles)
        assertEquals(2.15f, h.chargerWatts!!, 0.01f)
        assertEquals(2, h.storageLevel)
        assertEquals(1, h.storageEol)
    }

    @Test fun mediaTekDesignUnitAndChargerName() {
        // Pocket Micro Classic (MT8781): design in a tenth of the unit, charger not named usb.
        val h = HealthStats.parse(
            """
            /sys/class/power_supply/battery/charge_full:2946000
            /sys/class/power_supply/battery/charge_full_design:294000
            /sys/class/power_supply/mtk-master-charger/online:1
            /sys/class/power_supply/mtk-slave-charger/online:0
            """.trimIndent(),
        )
        assertEquals(2940, h.designMah)
        assertEquals(100, h.capacityPct)
        assertTrue(h.chargerOnline)
        assertNull(h.chargerVolts)
    }

    @Test fun twoCellPackShowsTheBoxCapacity() {
        // Pocket S2 Pro: 2 cells in series, 8.86 V full; the gauge counts mAh at pack voltage.
        val h = HealthStats.parse(
            """
            /sys/class/power_supply/battery/charge_full:5041000
            /sys/class/power_supply/battery/charge_full_design:5197000
            /sys/class/power_supply/battery/voltage_max:8859000
            """.trimIndent(),
        )
        assertEquals(10082, h.fullMah)
        assertEquals(10394, h.designMah)
        assertEquals(96, h.capacityPct)
        // A single cell (4.48 V) stays as reported.
        val one = HealthStats.parse("/sys/class/power_supply/battery/charge_full_design:5000000\n/sys/class/power_supply/battery/voltage_max:4480000")
        assertEquals(5000, one.designMah)
    }

    @Test fun unpluggedAndUnreportedAreNull() {
        val h = HealthStats.parse("/sys/class/power_supply/usb/online:0\n/sys/class/power_supply/usb/voltage_now:5000000\n/x/health_descriptor/life_time_estimation_a:0x00")
        assertNull(h.chargerVolts)
        assertNull(h.capacityPct)
        assertNull(h.storageLevel)
    }

    @Test fun watchdogWaitsForThePidThenRestores() {
        val cmd = Watchdog.command(1234, "echo 1 > /x")
        val b64 = java.util.Base64.getEncoder().encodeToString("echo 1 > /x".toByteArray())
        assertTrue(cmd, cmd.contains("while [ -d /proc/1234 ]"))
        assertTrue(cmd.contains("echo $b64 | base64 -d | sh"))
        // The name comes before the script, however long that is.
        val long = Watchdog.command(1234, "echo 1 > /x\n".repeat(400)).substringAfter("setsid ")
        assertTrue(long.length > 4096 && long.indexOf(Watchdog.NAME) in 0..200)
        assertFalse(Watchdog.command(1234, "").contains("setsid"))
        // Nothing inherited from the backend stays open, or its call waits for the watchdog to end.
        assertTrue((3..9).all { cmd.contains(" $it>&-") } && cmd.contains("</dev/null >/dev/null 2>&1"))
    }

    private val dir = java.nio.file.Files.createTempDirectory("watchdog").toFile()
    private val out = java.io.File(dir, "out")
    private val o = out.path.replace('\\', '/')

    /** A real sh with /proc; setsid is left out where it is missing. */
    private fun sh(command: String): ShellResult {
        val p = ProcessBuilder("sh", "-c", "command -v setsid >/dev/null || setsid() { \"\$@\"; }; $command").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        return ShellResult(p.waitFor(), text)
    }

    private fun needsProc() = org.junit.Assume.assumeTrue(
        "needs sh with /proc", runCatching { sh("grep -qz . /proc/\$\$/cmdline && echo yes").output.trim() == "yes" }.getOrDefault(false),
    )

    private fun spawn(command: String): Int = sh("$command </dev/null >/dev/null 2>&1 & echo \$!").output.trim().toInt()

    /** As versions up to 0.9.14 started it: the name after the script. */
    private fun old(app: Int, script: String) {
        val b64 = java.util.Base64.getEncoder().encodeToString(script.toByteArray())
        spawn("sh -c 'while [ -d /proc/$app ]; do sleep 2; done; echo $b64 | base64 -d | sh' ${Watchdog.NAME}")
    }

    private fun lines() = out.takeIf { it.exists() }?.readLines().orEmpty().map { it.trim() }

    /** However many an older version left, only the newest values are written, once; others' processes stay. */
    @Test fun aNewWatchdogEndsTheOldOnes() = kotlinx.coroutines.runBlocking {
        needsProc()
        val app = spawn("sleep 120")
        val others = listOf(
            spawn("sh -c 'while [ -d /proc/$app ]; do sleep 1; done; sleep 120' ${Watchdog.NAME}2"),
            spawn("sh -c 'while [ -d /proc/$app ]; do sleep 1; done; sleep 120' pockethelper_watchdog"),
            spawn("sh -c 'sleep 120; true' ${Watchdog.NAME}"),
        )
        try {
            old(app, "echo first >> $o\n" + "# padding\n".repeat(400))
            old(app, "echo second >> $o")
            val dog = Watchdog({ _, c, _ -> sh(c) }, app)
            dog.set("a", Privilege.SHELL, "echo third >> $o\n" + "# padding\n".repeat(400))
            assertTrue(dog.alive())
            dog.set("a", Privilege.SHELL, "echo newest >> $o\n" + "# padding\n".repeat(400))
            assertTrue(dog.alive())
            sh("kill $app")
            Thread.sleep(6_000)
            assertEquals(listOf("newest"), lines())
            others.forEach { assertTrue("$it", sh("[ -d /proc/$it ]").ok) }
        } finally {
            sh("kill $app ${others.joinToString(" ")}")
            dir.deleteRecursively()
        }
    }

    /** No answer is not "nobody there": looked again, and no watchdog is started (which ends the others) before it is known. */
    @Test fun aFailedLookIsNotTakenForNobody() = kotlinx.coroutines.runBlocking {
        val answers = ArrayDeque(listOf(ShellResult(1, ""), ShellResult(0, ""), ShellResult(0, "/proc/9\n${Watchdog.LOOKED}"), ShellResult(0, Watchdog.LOOKED)))
        val ran = mutableListOf<String>()
        val dog = Watchdog({ _, c, _ -> ran += c; answers.removeFirst() }, 1)
        assertEquals(true, dog.settle())
        assertEquals(4, ran.size)
        var access = false
        val late = Watchdog({ p, c, _ -> if (!access) throw com.brumeh.pocketnuts.shell.NoBackendException(p); ran += c; ShellResult(0, Watchdog.LOOKED) }, 1)
        ran.clear()
        assertNull(late.settle())
        late.set("a", Privilege.SHELL, "echo x")
        assertTrue(ran.isEmpty())
        access = true
        late.set("a", Privilege.SHELL, "echo x")
        assertTrue("$ran", ran.size == 2 && "setsid" !in ran[0] && "setsid" in ran[1])
        assertEquals(false, late.settle())
    }

    /** Looks that keep failing cost one round: then a watchdog starts all the same, and nothing waits again. */
    @Test fun aLookThatNeverWorksHoldsNothingUp() = kotlinx.coroutines.runBlocking {
        val ran = mutableListOf<String>()
        val dog = Watchdog({ _, c, _ -> ran += c; ShellResult(if (Watchdog.LOOKED in c) 1 else 0, "") }, 1, settleMs = 1_500)
        dog.set("a", Privilege.SHELL, "echo x")
        assertEquals(1, ran.count { "setsid" in it })
        assertTrue(ran.count { Watchdog.LOOKED in it } in 1..2)
        ran.clear()
        dog.set("a", Privilege.SHELL, "echo y")
        assertTrue("$ran", ran.size == 1 && "setsid" in ran[0])
    }

    /** The first write waits for the watchdogs of a process that is gone, and lets them hand back. */
    @Test fun anEarlierProcesssWatchdogFinishesFirst() = kotlinx.coroutines.runBlocking {
        needsProc()
        val dog = Watchdog({ _, c, _ -> sh(c) }, 1)
        assertEquals(false, dog.settle())
        old(99999999, "sleep 3; echo old >> $o")
        val next = Watchdog({ _, c, _ -> sh(c) }, 1)
        assertEquals(true, next.settle())
        assertEquals(listOf("old"), lines())
        // Looked for once per process.
        assertEquals(false, dog.settle())
        dir.deleteRecursively()
        Unit
    }
}
