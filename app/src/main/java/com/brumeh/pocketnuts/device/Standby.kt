package com.brumeh.pocketnuts.device

/**
 * Battery use with the screen off since the last charge, as Android's own battery stats count it.
 * No service of ours has to run: `dumpsys batterystats` keeps it across the whole
 * discharge (uid shell is enough, so Shizuku works).
 */
data class StandbyStats(
    val offHours: Double,
    /** Screen-off time the CPU was awake; the rest is deep sleep. */
    val awakeHours: Double,
    val drainPct: Int,
    /** Single-cell mAh, like Battery › Health (see [HealthStats.cells]). */
    val drainMah: Int,
    val capacityMah: Int,
) {
    val deepSleepPct: Int get() = (100 * (1 - awakeHours / offHours)).toInt().coerceIn(0, 100)
    val pctPerHour: Double get() = drainPct / offHours
    val avgMa: Int? get() = drainMah.takeIf { it > 0 }?.let { (it / offHours).toInt() }

    /** Days a full battery lasts in standby at this rate; null while the drop is too small to tell. */
    val standbyDays: Double? get() = if (drainPct < MIN_PCT) null else 100 / pctPerHour / 24

    companion object {
        // `-c`, not `--checkin`: that one first prints (and deletes) the copy saved for Google's
        // checkin, an older period (seen on the Air Mini).
        const val COMMAND = "dumpsys batterystats -c | grep -E '^[0-9]+,0,l,(bt|dc),'; " +
            "echo vmax=\$(cat /sys/class/power_supply/battery/voltage_max 2>/dev/null)"
        private const val MIN_PCT = 2

        /**
         * `bt`: start count, battery realtime/uptime, total realtime/uptime, start clock, screen-off
         * realtime/uptime (ms), capacity (mAh)… `dc`: low/high discharge, screen on %, screen off %,
         * total mAh, screen-off mAh… (AOSP BatteryStats.dumpCheckin). Null below one hour off.
         */
        fun parse(out: String): StandbyStats? {
            fun line(tag: String) = out.lineSequence()
                .firstOrNull { it.contains(",l,$tag,") }
                ?.substringAfter(",l,$tag,")?.split(',')?.map { it.trim().toLongOrNull() }
            val bt = line("bt") ?: return null
            val dc = line("dc") ?: return null
            val offMs = bt.getOrNull(6) ?: return null
            val awakeMs = bt.getOrNull(7) ?: return null
            if (offMs < 3_600_000) return null
            val cells = HealthStats.cells(out.lineSequence().firstOrNull { it.startsWith("vmax=") }?.removePrefix("vmax=")?.trim()?.toLongOrNull())
            return StandbyStats(
                offHours = offMs / 3_600_000.0,
                awakeHours = awakeMs / 3_600_000.0,
                drainPct = dc.getOrNull(3)?.toInt() ?: return null,
                drainMah = (dc.getOrNull(5)?.toInt() ?: 0) * cells,
                capacityMah = (bt.getOrNull(8)?.toInt() ?: 0) * cells,
            )
        }
    }
}
