package com.brumeh.pocketnuts.device

import com.brumeh.pocketnuts.tdp.Telemetry
import kotlin.math.roundToInt

/**
 * Battery wear, the charger and storage wear, as the kernel reports them (uid shell can read
 * them, so Shizuku works). Null where a model does not report a value.
 */
data class HealthStats(
    /** In single-cell mAh, like the box: a 2-cell pack's gauge reports half (Pocket S2 Pro: 5197 for 10000). */
    val fullMah: Int? = null,
    val designMah: Int? = null,
    val cycles: Int? = null,
    /** A charger is plugged in (some models report no voltage or current for it). */
    val chargerOnline: Boolean = false,
    /** Charger input now; null when unplugged or not reported. */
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
        private const val PSY = "/sys/class/power_supply"
        private const val USB = "$PSY/usb"
        // ufshc on Qualcomm, ufshci on MediaTek; eMMC models do not let uid shell read theirs.
        private const val UFS = "/sys/devices/platform/soc/*.ufshc*/health_descriptor"

        const val COMMAND = "grep -H . $BAT/charge_full $BAT/charge_full_design $BAT/cycle_count $BAT/voltage_max $PSY/*/online " +
            "$USB/voltage_now $USB/current_now $UFS/life_time_estimation_a $UFS/life_time_estimation_b $UFS/eol_info 2>/dev/null"

        /**
         * Cells in series from the battery's full voltage, µV (Pocket S2 Pro, Konkr Pocket FIT and FIT
         * Elite: two, 8.8 V). Their gauge counts mAh at pack voltage, so the figure on the box is that
         * times the cell count.
         */
        fun cells(voltageMaxUv: Long?): Int =
            voltageMaxUv?.takeIf { it > 5_000_000 }?.let { (it / 4_400_000.0).roundToInt().coerceIn(1, 4) } ?: 1

        fun parse(out: String): HealthStats {
            val lines = Telemetry.grepLines(out)
            val v = lines.associate { (path, value) -> path.substringAfterLast('/') to value }
            fun mah(k: String) = v[k]?.toLongOrNull()?.takeIf { it > 0 }?.let { (it / 1000).toInt() }
            val full = mah("charge_full")
            // MediaTek gauges report the design a tenth of the unit (Micro Classic: 294000 for a
            // 2946 mAh cell); no cell holds five times its design.
            val design = mah("charge_full_design")?.let { d -> if (full != null && full > d * 5) d * 10 else d }
            val cells = cells(v["voltage_max"]?.toLongOrNull())
            // "0x01"; 0 means not defined.
            fun hex(k: String) = v[k]?.removePrefix("0x")?.toIntOrNull(16)?.takeIf { it > 0 }
            // usb on Qualcomm; charger or mtk-master-charger on MediaTek.
            val online = lines.any { (path, value) -> path.endsWith("/online") && "/battery/" !in path && value == "1" }
            val usbOnline = lines.any { (path, value) -> path == "$USB/online" && value == "1" }
            return HealthStats(
                fullMah = full?.times(cells),
                designMah = design?.times(cells),
                cycles = v["cycle_count"]?.toIntOrNull()?.takeIf { it >= 0 },
                chargerOnline = online,
                chargerVolts = if (usbOnline) v["voltage_now"]?.toLongOrNull()?.let { it / 1e6f } else null,
                chargerAmps = if (usbOnline) v["current_now"]?.toLongOrNull()?.let { kotlin.math.abs(it) / 1e6f } else null,
                storageLevel = listOfNotNull(hex("life_time_estimation_a"), hex("life_time_estimation_b")).maxOrNull(),
                storageEol = hex("eol_info"),
            )
        }
    }
}
