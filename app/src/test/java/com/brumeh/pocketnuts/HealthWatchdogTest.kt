package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.HealthStats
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
        // The launching command must not contain the name pkill looks for, or it kills itself.
        assertFalse(cmd.contains(Watchdog.NAME))
        assertFalse(Watchdog.command(1234, "").contains("setsid"))
        // Nothing inherited from the backend stays open, or its call waits for the watchdog to end.
        assertTrue((3..9).all { cmd.contains(" $it>&-") } && cmd.contains("</dev/null >/dev/null 2>&1"))
    }
}
