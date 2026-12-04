package com.brumeh.pocketnuts.tdp

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** Fan per profile. AYANEO leaves it to AyaWindow; the others set AyaWindow's Custom curve. */
@Serializable
enum class FanMode { AYANEO, QUIET, BALANCED, COOL, AUTO }

/**
 * What Pocket Nuts holds in AyaWindow's custom curve file, kept on disk: the file outlives a killed
 * service and a reboot, so the user's own curve must too.
 */
@Serializable
data class FanState(
    /** The user's own curve before ours; null = there was no file (AyaWindow's built-in Custom). */
    val baseline: String? = null,
    /** Our curve in the file now; null = Pocket Nuts holds nothing. */
    val written: String? = null,
)

/**
 * AyaWindow (`com.ayaneo.gamewindow`) drives the fan: about every 2 s it looks the CPU temperature
 * up in a `speed%,°C|…` table and writes the PWM through xsud. In its Custom mode the table is
 * [CURVE_FILE], read again on every run, so writing that file moves the fan within seconds and
 * nothing fights it (Pocket ACE and S2 Pro). Writing the PWM node instead is undone at its next run.
 * AyaWindow converts percentages to each model's PWM (inverted on the ACE, not on the S2 Pro).
 */
object FanPlan {
    const val CURVE_FILE = "/sdcard/.aya/aya_fan_mode_config_v4.conf"
    const val AYAWINDOW = "com.ayaneo.gamewindow"
    const val AYAWINDOW_PREFS = "/data/data/$AYAWINDOW/shared_prefs/${AYAWINDOW}_preferences.xml"

    /** AyaWindow's `fanMode` for Custom, the only mode that reads [CURVE_FILE]. */
    const val AYAWINDOW_CUSTOM = 4

    /** Auto holds the hottest CPU/GPU reading about here. */
    const val AUTO_TARGET_C = 75f
    const val AUTO_START = 30

    /** One step of [autoSpeed]: the curve file changes seldom, and the fan does not hunt by 1%. */
    private const val AUTO_STEP = 5

    /** The curve for [mode], `speed%,°C` pairs coolest first; null leaves the fan to AyaWindow. */
    fun curve(mode: FanMode, autoSpeed: Int = AUTO_START): String? = when (mode) {
        FanMode.AYANEO -> null
        FanMode.QUIET -> "5,55|15,70|30,80|60,88|100,95"
        FanMode.BALANCED -> "10,45|25,60|40,70|60,80|85,88|100,95"
        FanMode.COOL -> "30,40|50,55|70,65|90,75|100,85"
        // Flat at the chosen speed, and still full at the hot end if Pocket Nuts stops.
        FanMode.AUTO -> autoSpeed.coerceIn(0, 100).let { "$it,40|$it,85|100,92" }
    }

    /**
     * Auto's next speed (%) from [prev] and the hottest reading: up fast when above the target,
     * down one step while well under it, held in between, so the fan is as quiet as the heat allows.
     */
    fun autoSpeed(prev: Int, tempC: Float?): Int {
        if (tempC == null) return prev
        val over = tempC - AUTO_TARGET_C
        val next = when {
            over > 0 -> prev + (over * 2).roundToInt().coerceIn(AUTO_STEP, 4 * AUTO_STEP)
            over < -AUTO_STEP -> prev - AUTO_STEP
            else -> prev
        }
        return (next.coerceIn(0, 100) + AUTO_STEP / 2) / AUTO_STEP * AUTO_STEP
    }

    /** A change to [CURVE_FILE]: [curve], or null to remove the file. */
    data class Write(val curve: String?)

    /**
     * One cycle. [current] is the file now (null = absent), [want] the profile's curve (null =
     * AYANEO). A file that is not what we wrote was changed by the user (AyaSettings' curve
     * editor): it becomes their curve, handed back when we let go.
     */
    fun step(state: FanState, current: String?, want: String?): Pair<FanState, Write?> {
        val held = state.written != null
        val baseline = if (!held || current != state.written) current else state.baseline
        return when {
            want != null -> FanState(baseline, want) to Write(want).takeIf { current != want }
            held -> FanState() to Write(baseline).takeIf { current != baseline }
            else -> state to null
        }
    }

    /** What to write when control stops. */
    fun release(state: FanState): Write? = if (state.written != null) Write(state.baseline) else null

    fun writeScript(w: Write) =
        if (w.curve == null) "rm -f $CURVE_FILE" else "printf '%s' '${w.curve}' > $CURVE_FILE"

    /** Lines of the cycle's read: the curve file, and AyaWindow's fan mode when readable (root). */
    const val READ_SCRIPT =
        "printf 'fan|'; cat $CURVE_FILE 2>/dev/null || printf -; echo; " +
            "grep -o 'name=\"fanMode\" value=\"[0-9]*' $AYAWINDOW_PREFS 2>/dev/null | sed 's/.*\"/fanmode|/'"

    /** [READ_SCRIPT]'s result, or null when it was not part of the cycle's read. */
    fun parse(output: String): Read? {
        val line = output.lineSequence().firstOrNull { it.startsWith("fan|") } ?: return null
        val curve = line.removePrefix("fan|").trim().takeIf { it.isNotEmpty() && it != "-" }
        val mode = output.lineSequence().firstOrNull { it.startsWith("fanmode|") }?.removePrefix("fanmode|")?.trim()?.toIntOrNull()
        return Read(curve, mode)
    }

    /** [curve] null = no file; [ayaWindowMode] null = not readable. */
    data class Read(val curve: String?, val ayaWindowMode: Int?)
}
