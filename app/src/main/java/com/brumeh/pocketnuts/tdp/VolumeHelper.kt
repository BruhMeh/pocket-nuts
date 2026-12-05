package com.brumeh.pocketnuts.tdp

import android.media.audiofx.DynamicsProcessing
import androidx.annotation.Keep

/**
 * Started through Shizuku with app_process, as uid shell: AudioFlinger only lets a holder of
 * MODIFY_DEFAULT_AUDIO_EFFECTS (shell has it, apps cannot) put an effect on the global output.
 * Holds a DynamicsProcessing there and sets its input gain to each number read from stdin (dB);
 * the effect goes away when stdin closes (the app stopped it or died).
 */
@Keep
object VolumeHelper {
    @Keep
    @JvmStatic
    fun main(args: Array<String>) {
        val effect = try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, false, 0, false, 0, false,
            ).build()
            DynamicsProcessing(0, 0, config).apply { enabled = true }
        } catch (e: Throwable) {
            println("error ${e.message}")
            return
        }
        println("ready")
        System.`in`.bufferedReader().forEachLine { line ->
            line.trim().toFloatOrNull()?.let { runCatching { effect.setInputGainAllChannelsTo(it) } }
        }
        runCatching { effect.release() }
    }
}
