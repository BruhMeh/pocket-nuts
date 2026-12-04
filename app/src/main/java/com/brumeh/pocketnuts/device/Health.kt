package com.brumeh.pocketnuts.device

import com.brumeh.pocketnuts.tdp.Telemetry

/**
 * Battery wear, the charger and storage wear, as the kernel reports them (uid shell can read
 * them, so Shizuku works). Null where a model does not report a value.
 */
data class HealthStats(
    val fullMah: Int? = null,
    val designMah: Int? = null,
    val cycles: Int? = null,
    /** Charger input now; null when unplugged. */
    val chargerVolts: Float? = null,
    val chargerAmps: Float? = null,
    /** UFS life_time_estimation, worst of A and B: 1 = 0–10% used … 10 = 90–100%, 11 = past its rated life. */
    val storageLevel: Int? = null,
    /** UFS pre-EOL (spare blocks): 1 normal, 2 warning (80% used), 3 urgent. */
    val storageEol: Int? = null,
) {
    /** Capacity left against the design, %. Over 100 on a new cell is what the gauge says. */
    val capacityPct: Int? get() = if (fullMah != null && designMah != null && designMah > 0) fullMah * 100 / designMah else null

    val chargerWatts: Float? get() = if (chargerVolts != null && chargerAmps != null) chargerVolts * chargerAmps else null

    companion object {
        private const val BAT = "/sys/class/power_supply/battery"
        private const val USB = "/sys/class/power_supply/usb"
        private const val UFS = "/sys/devices/platform/soc/*.ufshc/health_descriptor"

        const val COMMAND = "grep -H . $BAT/charge_full $BAT/charge_full_design $BAT/cycle_count $USB/online " +
            "$USB/voltage_now $USB/current_now $UFS/life_time_estimation_a $UFS/life_time_estimation_b $UFS/eol_info 2>/dev/null"

        fun parse(out: String): HealthStats {
            val v = Telemetry.grepLines(out).associate { (path, value) -> path.substringAfterLast('/') to value }
            fun mah(k: String) = v[k]?.toLongOrNull()?.takeIf { it > 0 }?.let { (it / 1000).toInt() }
            // "0x01"; 0 means not defined.
            fun hex(k: String) = v[k]?.removePrefix("0x")?.toIntOrNull(16)?.takeIf { it > 0 }
            val online = v["online"] == "1"
            return HealthStats(
                fullMah = mah("charge_full"),
                designMah = mah("charge_full_design"),
                cycles = v["cycle_count"]?.toIntOrNull()?.takeIf { it >= 0 },
                chargerVolts = if (online) v["voltage_now"]?.toLongOrNull()?.let { it / 1e6f } else null,
                chargerAmps = if (online) v["current_now"]?.toLongOrNull()?.let { kotlin.math.abs(it) / 1e6f } else null,
                storageLevel = listOfNotNull(hex("life_time_estimation_a"), hex("life_time_estimation_b")).maxOrNull(),
                storageEol = hex("eol_info"),
            )
        }
    }
}
