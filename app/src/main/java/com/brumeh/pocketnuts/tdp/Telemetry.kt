package com.brumeh.pocketnuts.tdp

import com.brumeh.pocketnuts.shell.ShellManager
import kotlin.math.abs

/** One live reading. Temperatures in °C, clocks in MHz. */
data class TelemetrySample(
    /** policy id → current MHz. */
    val cpuMhz: Map<Int, Int> = emptyMap(),
    /** policy id → effective cap in MHz (ours, thermal or another tool's, whichever is lowest). */
    val cpuCapMhz: Map<Int, Int> = emptyMap(),
    val gpuMhz: Int? = null,
    val gpuCapMhz: Int? = null,
    val gpuBusy: Int? = null,
    /** KGSL thermal_pwrlevel: AyaSettings' GPU Limit and the thermal framework set it. */
    val gpuThermalLevel: Int? = null,
    val cpuTemp: Float? = null,
    val gpuTemp: Float? = null,
    val skinTemp: Float? = null,
    /** Battery draw; null while charging, when the reading is the charger's. */
    val watts: Float? = null,
    /** Minutes left at the current draw; null while charging. */
    val batteryMinutes: Int? = null,
    val fanRpm: Int? = null,
    /** A CPU or GPU zone is at the model's throttling point (see [ThermalZone.hotC]). */
    val hot: Boolean = false,
)

/**
 * A thermal zone worth reading, found once from all the zones' `type`. [hotC]: the model's
 * throttling point from the kernel trips (see [Telemetry.withTrips]); null when unread (then
 * [AutoTdp.HOT_C]).
 */
data class ThermalZone(val type: String, val tempPath: String, val hotC: Float? = null)

/**
 * Reads everything with one `grep -H . <files>`: a process per file costs 25–60 ms while a game
 * runs (Pocket ACE, 104 thermal zones took ~3 s with a `cat` each).
 */
class Telemetry(private val shell: ShellManager) {
    @Volatile private var zones: List<ThermalZone>? = null

    suspend fun zones(): List<ThermalZone> = zones ?: run {
        val r = runCatching { shell.exec(shell.readPrivilege, "grep -H . $ZONE_TYPES", timeoutMs = 10_000) }.getOrNull()
        val found = parseZones(r?.output.orEmpty())
        // Trips differ per model (MediaTek, SM8250); read them instead of assuming Snapdragon's 95 °C.
        val dirs = found.filter { it.type.startsWith("cpu") || it.type.startsWith("gpu") }.map { it.tempPath.removeSuffix("/temp") }
        val trips = runCatching {
            shell.exec(shell.readPrivilege, "grep -H . " + dirs.joinToString(" ") { "$it/trip_point_*_type $it/trip_point_*_temp" } + " 2>/dev/null", timeoutMs = 10_000)
        }.getOrNull()
        // Cached even when none are readable (MediaTek as shell): then the thermal service is read.
        withTrips(found, trips?.output.orEmpty()).also { if (r != null) zones = it }
    }

    suspend fun read(): TelemetrySample? {
        val z = zones()
        val r = runCatching { shell.exec(shell.readPrivilege, script(z), timeoutMs = 10_000) }.getOrNull() ?: return null
        return if (r.output.isNotBlank()) parse(r.output, z) else null
    }

    companion object {
        private const val CPUFREQ = "/sys/devices/system/cpu/cpufreq"
        private const val GPU = "/sys/class/kgsl/kgsl-3d0"
        private const val BAT = "/sys/class/power_supply/battery"
        private const val FAN = "/sys/class/hwmon/hwmon*/fan1_input"
        private const val ZONE_TYPES = "/sys/class/thermal/thermal_zone*/type"

        /**
         * Without readable CPU zones (MediaTek as uid shell: Pocket Air Mini, Konkr Pocket Advance),
         * Android's thermal service still reports the HAL's CPU, GPU and skin readings to shell.
         */
        private const val THERMAL_HAL = "dumpsys thermalservice | sed -n '/Current temperatures from HAL/,/Current cooling/p'"
        private val HAL_TEMP = Regex("""Temperature\{mValue=([0-9.]+), mType=(\d+)""")

        /** CPU, GPU and skin zones; everything else (modem, camera, charger…) is skipped. */
        fun parseZones(output: String): List<ThermalZone> {
            val all = grepLines(output).mapNotNull { (path, type) ->
                if (!path.endsWith("/type")) null else ThermalZone(type, path.removeSuffix("/type") + "/temp")
            }
            return all.filter { it.type.startsWith("cpu") || it.type.startsWith("gpu") } +
                listOfNotNull(all.firstOrNull { it.type.startsWith("skin") })
        }

        /**
         * The model's throttling point, from `grep -H` of the CPU and GPU zones' `trip_point_*`
         * files: each zone's lowest passive (or hot) trip, then the value most zones share. A single
         * zone's trip is not reliable: the vendor's thermal service moves some of them as a
         * notification threshold (Pocket Vert: 70 °C with 55 °C of hysteresis on one CPU zone, 70 °C
         * on a GPU zone whose GPU cooling is bound to its 95 °C trip). 95 °C on the ACE, S2 Pro, DS
         * and Vert.
         */
        fun withTrips(zones: List<ThermalZone>, output: String): List<ThermalZone> {
            val trips = grepLines(output).groupBy({ (path, _) -> path.substringBefore("/trip_point_") }) { (path, v) ->
                path.substringAfter("/trip_point_") to v
            }
            val lowest = trips.values.mapNotNull { list ->
                val t = list.toMap()
                t.filter { (k, v) -> k.endsWith("_type") && (v == "passive" || v == "hot") }.keys
                    .mapNotNull { k -> t[k.removeSuffix("_type") + "_temp"]?.toFloatOrNull()?.div(1000f) }
                    // Outside this range a trip is a placeholder (125 °C on every Snapdragon zone is the cap).
                    .filter { it in 50f..120f }
                    .minOrNull()
            }
            // Most common; on a tie the cooler one.
            val hot = lowest.groupingBy { it }.eachCount().entries
                .maxWithOrNull(compareBy<Map.Entry<Float, Int>> { it.value }.thenByDescending { it.key })?.key
            return zones.map { z -> if (z.type.startsWith("skin")) z else z.copy(hotC = hot) }
        }

        /** Shell globs expand without a process; `2>/dev/null` hides nodes a kernel lacks. */
        fun script(zones: List<ThermalZone>): String = buildString {
            append("grep -H . $CPUFREQ/policy*/scaling_cur_freq $CPUFREQ/policy*/scaling_max_freq")
            append(" $GPU/gpuclk $GPU/max_gpuclk $GPU/gpu_busy_percentage $GPU/thermal_pwrlevel")
            append(" $BAT/status $BAT/current_now $BAT/voltage_now $BAT/charge_counter $FAN")
            zones.forEach { append(' ').append(it.tempPath) }
            append(" 2>/dev/null")
            if (zones.none { it.type.startsWith("cpu") }) append("\n$THERMAL_HAL")
        }

        fun parse(output: String, zones: List<ThermalZone>): TelemetrySample {
            val types = zones.associate { it.tempPath to it.type }
            val hotAt = zones.associate { it.tempPath to (it.hotC ?: AutoTdp.HOT_C) }
            var hot = false
            val cpu = mutableMapOf<Int, Int>()
            val cap = mutableMapOf<Int, Int>()
            val cpuTemps = mutableListOf<Float>()
            val gpuTemps = mutableListOf<Float>()
            var skin: Float? = null
            var s = TelemetrySample()
            var status: String? = null
            var ua: Long? = null
            var uv: Long? = null
            var uah: Long? = null
            grepLines(output).forEach { (path, v) ->
                val policy = Regex("""policy(\d+)/""").find(path)?.groupValues?.get(1)?.toIntOrNull()
                when {
                    policy != null && path.endsWith("scaling_cur_freq") -> v.toIntOrNull()?.let { cpu[policy] = it / 1000 }
                    policy != null && path.endsWith("scaling_max_freq") -> v.toIntOrNull()?.let { cap[policy] = it / 1000 }
                    path == "$GPU/gpuclk" -> s = s.copy(gpuMhz = v.toLongOrNull()?.let { (it / 1_000_000).toInt() })
                    path == "$GPU/max_gpuclk" -> s = s.copy(gpuCapMhz = v.toLongOrNull()?.let { (it / 1_000_000).toInt() })
                    // "12 %" on Qualcomm kernels.
                    path == "$GPU/gpu_busy_percentage" -> s = s.copy(gpuBusy = v.filter(Char::isDigit).toIntOrNull())
                    path == "$GPU/thermal_pwrlevel" -> s = s.copy(gpuThermalLevel = v.toIntOrNull())
                    path == "$BAT/status" -> status = v
                    path == "$BAT/current_now" -> ua = v.toLongOrNull()
                    path == "$BAT/voltage_now" -> uv = v.toLongOrNull()
                    path == "$BAT/charge_counter" -> uah = v.toLongOrNull()
                    path.endsWith("/fan1_input") -> s = s.copy(fanRpm = v.toIntOrNull())
                    path in types -> {
                        val c = v.toFloatOrNull()?.div(1000f)?.takeIf { it in 1f..150f } ?: return@forEach
                        val type = types.getValue(path)
                        if (!type.startsWith("skin") && c >= hotAt.getValue(path)) hot = true
                        when {
                            type.startsWith("cpu") -> cpuTemps += c
                            type.startsWith("gpu") -> gpuTemps += c
                            type.startsWith("skin") -> skin = c
                        }
                    }
                }
            }
            // Thermal HAL types: 0 CPU, 1 GPU, 3 skin. Only used when no zone was read.
            if (cpuTemps.isEmpty()) HAL_TEMP.findAll(output).forEach { m ->
                val c = m.groupValues[1].toFloatOrNull()?.takeIf { it in 1f..150f } ?: return@forEach
                when (m.groupValues[2]) {
                    "0" -> cpuTemps += c
                    "1" -> gpuTemps += c
                    "3" -> skin = skin ?: c
                }
                if (m.groupValues[2] != "3" && c >= AutoTdp.HOT_C) hot = true
            }
            val a = ua
            val v = uv
            // The sign of current_now differs between vendors.
            val discharging = status != "Charging" && a != null && a != 0L
            val watts = if (discharging && v != null) abs(a!!) / 1e6f * (v / 1e6f) else null
            val minutes = if (discharging) uah?.let { (it * 60 / abs(a!!)).toInt() } else null
            return s.copy(
                cpuMhz = cpu,
                cpuCapMhz = cap,
                cpuTemp = cpuTemps.maxOrNull(),
                gpuTemp = gpuTemps.maxOrNull(),
                skinTemp = skin,
                watts = watts,
                batteryMinutes = minutes,
                hot = hot,
            )
        }

        /** `grep -H` lines: `path:value`. sysfs paths have no ':'. */
        fun grepLines(output: String): List<Pair<String, String>> =
            output.lineSequence().mapNotNull { line ->
                val i = line.indexOf(':')
                if (i <= 0 || !line.startsWith("/")) null else line.substring(0, i) to line.substring(i + 1).trim()
            }.toList()
    }
}
