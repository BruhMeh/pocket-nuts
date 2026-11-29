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
    /** KGSL thermal_pwrlevel: AyaSettings' GPU Limit and the thermal framework set it. */
    val gpuThermalLevel: Int? = null,
    val cpuTemp: Float? = null,
    val gpuTemp: Float? = null,
    val skinTemp: Float? = null,
    /** Battery draw; null while charging, when the reading is the charger's. */
    val watts: Float? = null,
)

class Telemetry(private val shell: ShellManager) {

    suspend fun read(): TelemetrySample? {
        val r = runCatching { shell.exec(Privilege.ROOT, SCRIPT, timeoutMs = 10_000) }.getOrNull() ?: return null
        return if (r.ok) parse(r.output) else null
    }

    companion object {
        internal val SCRIPT = """
            for p in /sys/devices/system/cpu/cpufreq/policy*; do echo "cpu|${'$'}{p##*policy}|${'$'}(cat ${'$'}p/scaling_cur_freq)|${'$'}(cat ${'$'}p/scaling_max_freq)"; done
            g=/sys/class/kgsl/kgsl-3d0
            [ -d ${'$'}g ] && echo "gpu|${'$'}(cat ${'$'}g/gpuclk)|${'$'}(cat ${'$'}g/max_gpuclk)|${'$'}(cat ${'$'}g/gpu_busy_percentage)|${'$'}(cat ${'$'}g/thermal_pwrlevel)"
            b=/sys/class/power_supply/battery
            echo "bat|${'$'}(cat ${'$'}b/status)|${'$'}(cat ${'$'}b/current_now)|${'$'}(cat ${'$'}b/voltage_now)"
            for z in /sys/class/thermal/thermal_zone*; do echo "tz|${'$'}(cat ${'$'}z/type)|${'$'}(cat ${'$'}z/temp)"; done
        """.trimIndent()

        fun parse(output: String): TelemetrySample {
            val cpu = mutableMapOf<Int, Int>()
            val cap = mutableMapOf<Int, Int>()
            var s = TelemetrySample()
            val cpuTemps = mutableListOf<Float>()
            val gpuTemps = mutableListOf<Float>()
            var skin: Float? = null
            output.lineSequence().map { it.trim().split('|') }.forEach { f ->
                when (f.first()) {
                    "cpu" -> f.getOrNull(1)?.toIntOrNull()?.let { id ->
                        f.getOrNull(2)?.toIntOrNull()?.let { cpu[id] = it / 1000 }
                        f.getOrNull(3)?.toIntOrNull()?.let { cap[id] = it / 1000 }
                    }
                    "gpu" -> s = s.copy(
                        gpuMhz = f.getOrNull(1)?.toLongOrNull()?.let { (it / 1_000_000).toInt() },
                        gpuCapMhz = f.getOrNull(2)?.toLongOrNull()?.let { (it / 1_000_000).toInt() },
                        // "12 %" on Qualcomm kernels.
                        gpuBusy = f.getOrNull(3)?.filter(Char::isDigit)?.toIntOrNull(),
                        gpuThermalLevel = f.getOrNull(4)?.toIntOrNull(),
                    )
                    "bat" -> {
                        val ua = f.getOrNull(2)?.toLongOrNull()
                        val uv = f.getOrNull(3)?.toLongOrNull()
                        if (f.getOrNull(1) != "Charging" && ua != null && uv != null) {
                            // The sign of current_now differs between vendors.
                            s = s.copy(watts = abs(ua) / 1e6f * (uv / 1e6f))
                        }
                    }
                    "tz" -> {
                        val type = f.getOrNull(1).orEmpty()
                        val c = f.getOrNull(2)?.toFloatOrNull()?.div(1000f)?.takeIf { it in 1f..150f } ?: return@forEach
                        when {
                            type.startsWith("cpu") -> cpuTemps += c
                            type.startsWith("gpu") -> gpuTemps += c
                            type.startsWith("skin") && skin == null -> skin = c
                        }
                    }
                }
            }
            return s.copy(
                cpuMhz = cpu,
                cpuCapMhz = cap,
                cpuTemp = cpuTemps.maxOrNull(),
                gpuTemp = gpuTemps.maxOrNull(),
                skinTemp = skin,
            )
        }
    }
}
