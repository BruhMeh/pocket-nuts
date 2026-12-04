package com.brumeh.pocketnuts.device

import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager

data class CpuPolicy(
    val id: Int,
    val cpus: List<Int>,
    val governor: String,
    /** kHz */
    val hwMin: Int,
    val hwMax: Int,
    val curMin: Int?,
    val curMax: Int?,
    val available: List<Int>,
) {
    /** True when something (AyaWindow, perf HAL…) is holding the cluster below its hardware max. */
    val isCapped: Boolean get() = curMax != null && curMax < hwMax
}

data class GpuInfo(
    val model: String,
    /** Hz, fastest first (index = KGSL power level). */
    val frequencies: List<Long>,
    val maxClock: Long?,
    val maxPwrLevel: Int?,
    val minPwrLevel: Int?,
) {
    /**
     * AyaWindow and AyaSettings' GPU Limit cap the GPU through `max_gpuclk` and leave
     * `max_pwrlevel` at 0 (seen on DMG, Vert and S2 Pro, where Balanced mode holds 903 of
     * 1050 MHz), so both are checked.
     */
    val isCapped: Boolean
        get() = (maxPwrLevel != null && maxPwrLevel > 0) ||
            (maxClock != null && frequencies.isNotEmpty() && maxClock < frequencies.first())

    /** Power level matching the current clock cap (0 = fastest), or null if it is not in the table. */
    val capLevel: Int? get() = frequencies.indexOf(maxClock).takeIf { it >= 0 }
}

data class HardwareSnapshot(val cpu: List<CpuPolicy>, val gpu: GpuInfo?)

/**
 * Reads the clock domains. Complete with root: `scaling_max_freq` is not readable by shell on the
 * DMG and the KGSL power levels are root-only. As shell (no root) the rest is there, for the overlay.
 */
class HardwareProbe(private val shell: ShellManager) {

    suspend fun read(privilege: Privilege = Privilege.ROOT): HardwareSnapshot? {
        val r = runCatching { shell.exec(privilege, SCRIPT) }.getOrNull() ?: return null
        if (!r.ok) return null
        return parse(r.output)
    }

    companion object {
        // One line per domain, fields separated by '|', so a single round trip reads everything.
        internal val SCRIPT = """
            for p in /sys/devices/system/cpu/cpufreq/policy*; do
              echo "cpu|id=${'$'}{p##*policy}|cpus=${'$'}(cat ${'$'}p/related_cpus)|gov=${'$'}(cat ${'$'}p/scaling_governor)|hwmin=${'$'}(cat ${'$'}p/cpuinfo_min_freq)|hwmax=${'$'}(cat ${'$'}p/cpuinfo_max_freq)|curmin=${'$'}(cat ${'$'}p/scaling_min_freq)|curmax=${'$'}(cat ${'$'}p/scaling_max_freq)|avail=${'$'}(cat ${'$'}p/scaling_available_frequencies 2>/dev/null)"
            done
            g=/sys/class/kgsl/kgsl-3d0
            if [ -d ${'$'}g ]; then
              echo "gpu|model=${'$'}(cat ${'$'}g/gpu_model)|freqs=${'$'}(cat ${'$'}g/gpu_available_frequencies)|max=${'$'}(cat ${'$'}g/max_gpuclk)|maxlvl=${'$'}(cat ${'$'}g/max_pwrlevel)|minlvl=${'$'}(cat ${'$'}g/min_pwrlevel)"
            fi
        """.trimIndent()

        fun parse(output: String): HardwareSnapshot {
            val cpu = mutableListOf<CpuPolicy>()
            var gpu: GpuInfo? = null
            output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                val parts = line.split('|')
                val f = parts.drop(1).associate { kv ->
                    val i = kv.indexOf('=')
                    if (i < 0) kv to "" else kv.substring(0, i) to kv.substring(i + 1).trim()
                }
                when (parts.first()) {
                    "cpu" -> {
                        val id = f["id"]?.toIntOrNull() ?: return@forEach
                        cpu += CpuPolicy(
                            id = id,
                            cpus = f["cpus"].ints(),
                            governor = f["gov"].orEmpty(),
                            hwMin = f["hwmin"]?.toIntOrNull() ?: 0,
                            hwMax = f["hwmax"]?.toIntOrNull() ?: 0,
                            curMin = f["curmin"]?.toIntOrNull(),
                            curMax = f["curmax"]?.toIntOrNull(),
                            available = f["avail"].ints().sorted(),
                        )
                    }
                    "gpu" -> gpu = GpuInfo(
                        model = f["model"].orEmpty(),
                        frequencies = f["freqs"].orEmpty().split(' ').mapNotNull { it.toLongOrNull() }
                            .sortedDescending(),
                        maxClock = f["max"]?.toLongOrNull(),
                        maxPwrLevel = f["maxlvl"]?.toIntOrNull(),
                        minPwrLevel = f["minlvl"]?.toIntOrNull(),
                    )
                }
            }
            return HardwareSnapshot(cpu.sortedBy { it.id }, gpu)
        }

        private fun String?.ints(): List<Int> =
            orEmpty().split(' ').mapNotNull { it.trim().toIntOrNull() }
    }
}
