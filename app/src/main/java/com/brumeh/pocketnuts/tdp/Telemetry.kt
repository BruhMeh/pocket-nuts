package com.brumeh.pocketnuts.tdp

import com.brumeh.pocketnuts.shell.Privilege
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
    /**
     * devfreq `max_freq`, the cap Pocket Nuts writes. `max_gpuclk` below it means AyaSettings' GPU
     * Limit or heat (`thermal_pwrlevel` can't tell: our own cap moves it too, Pocket ACE 29/11/2026).
     */
    val gpuDevfreqMhz: Int? = null,
    val cpuTemp: Float? = null,
    val gpuTemp: Float? = null,
    val skinTemp: Float? = null,
    /** Battery draw; null while charging, when the reading is the charger's. */
    val watts: Float? = null,
)

/** A thermal zone worth reading, found once from all the zones' `type`. */
data class ThermalZone(val type: String, val tempPath: String)

/**
 * Reads everything with one `grep -H . <files>`: a process per file costs 25–60 ms while a game
 * runs (Pocket ACE, 104 thermal zones took ~3 s with a `cat` each).
 */
class Telemetry(private val shell: ShellManager) {
    @Volatile private var zones: List<ThermalZone>? = null

    suspend fun zones(): List<ThermalZone> = zones ?: run {
        val r = runCatching { shell.exec(Privilege.ROOT, "grep -H . $ZONE_TYPES", timeoutMs = 10_000) }.getOrNull()
        parseZones(r?.output.orEmpty()).also { if (r?.ok == true) zones = it }
    }

    suspend fun read(): TelemetrySample? {
        val z = zones()
        val r = runCatching { shell.exec(Privilege.ROOT, script(z), timeoutMs = 10_000) }.getOrNull() ?: return null
        return if (r.output.isNotBlank()) parse(r.output, z) else null
    }

    companion object {
        private const val CPUFREQ = "/sys/devices/system/cpu/cpufreq"
        private const val GPU = "/sys/class/kgsl/kgsl-3d0"
        private const val BAT = "/sys/class/power_supply/battery"
        private const val ZONE_TYPES = "/sys/class/thermal/thermal_zone*/type"

        /** CPU, GPU and skin zones; everything else (modem, camera, charger…) is skipped. */
        fun parseZones(output: String): List<ThermalZone> {
            val all = grepLines(output).mapNotNull { (path, type) ->
                if (!path.endsWith("/type")) null else ThermalZone(type, path.removeSuffix("/type") + "/temp")
            }
            return all.filter { it.type.startsWith("cpu") || it.type.startsWith("gpu") } +
                listOfNotNull(all.firstOrNull { it.type.startsWith("skin") })
        }

        /** Shell globs expand without a process; `2>/dev/null` hides nodes a kernel lacks. */
        fun script(zones: List<ThermalZone>): String = buildString {
            append("grep -H . $CPUFREQ/policy*/scaling_cur_freq $CPUFREQ/policy*/scaling_max_freq")
            append(" $GPU/gpuclk $GPU/max_gpuclk $GPU/gpu_busy_percentage $GPU/devfreq/max_freq")
            append(" $BAT/status $BAT/current_now $BAT/voltage_now")
            zones.forEach { append(' ').append(it.tempPath) }
            append(" 2>/dev/null")
        }

        fun parse(output: String, zones: List<ThermalZone>): TelemetrySample {
            val types = zones.associate { it.tempPath to it.type }
            val cpu = mutableMapOf<Int, Int>()
            val cap = mutableMapOf<Int, Int>()
            val cpuTemps = mutableListOf<Float>()
            val gpuTemps = mutableListOf<Float>()
            var skin: Float? = null
            var s = TelemetrySample()
            var status: String? = null
            var ua: Long? = null
            var uv: Long? = null
            grepLines(output).forEach { (path, v) ->
                val policy = Regex("""policy(\d+)/""").find(path)?.groupValues?.get(1)?.toIntOrNull()
                when {
                    policy != null && path.endsWith("scaling_cur_freq") -> v.toIntOrNull()?.let { cpu[policy] = it / 1000 }
                    policy != null && path.endsWith("scaling_max_freq") -> v.toIntOrNull()?.let { cap[policy] = it / 1000 }
                    path == "$GPU/gpuclk" -> s = s.copy(gpuMhz = v.toLongOrNull()?.let { (it / 1_000_000).toInt() })
                    path == "$GPU/max_gpuclk" -> s = s.copy(gpuCapMhz = v.toLongOrNull()?.let { (it / 1_000_000).toInt() })
                    // "12 %" on Qualcomm kernels.
                    path == "$GPU/gpu_busy_percentage" -> s = s.copy(gpuBusy = v.filter(Char::isDigit).toIntOrNull())
                    path == "$GPU/devfreq/max_freq" -> s = s.copy(gpuDevfreqMhz = v.toLongOrNull()?.let { (it / 1_000_000).toInt() })
                    path == "$BAT/status" -> status = v
                    path == "$BAT/current_now" -> ua = v.toLongOrNull()
                    path == "$BAT/voltage_now" -> uv = v.toLongOrNull()
                    path in types -> {
                        val c = v.toFloatOrNull()?.div(1000f)?.takeIf { it in 1f..150f } ?: return@forEach
                        val type = types.getValue(path)
                        when {
                            type.startsWith("cpu") -> cpuTemps += c
                            type.startsWith("gpu") -> gpuTemps += c
                            type.startsWith("skin") -> skin = c
                        }
                    }
                }
            }
            val a = ua
            val v = uv
            // The sign of current_now differs between vendors.
            val watts = if (status != "Charging" && a != null && v != null) abs(a) / 1e6f * (v / 1e6f) else null
            return s.copy(
                cpuMhz = cpu,
                cpuCapMhz = cap,
                cpuTemp = cpuTemps.maxOrNull(),
                gpuTemp = gpuTemps.maxOrNull(),
                skinTemp = skin,
                watts = watts,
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
