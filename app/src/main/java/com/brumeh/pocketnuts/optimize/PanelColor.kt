package com.brumeh.pocketnuts.optimize

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Saturation, black level, contrast and warm tone as one matrix in the display hardware, set through the vendor's
 * display service. For [MODELS] whose composer accepts SurfaceFlinger's matrix (1015, 1022) and drops it before the
 * panel, which also keeps Night Light, color inversion and color correction from replacing this one. Every write
 * replaces the whole matrix, so the four always go together.
 */
data class PanelColor(
    val saturation: Float = 1f,
    val blackLevel: Float = 0f,
    val contrast: Float = 1f,
    val warm: Boolean = false,
    val warmIntensity: Int = DisplayState.DEFAULT_PERCENT,
) {
    /** For the disk; [parse] reads it. */
    internal fun format() = "$saturation $blackLevel $contrast $warm $warmIntensity"

    val stock: Boolean get() = saturation == 1f && blackLevel <= 0f && contrast == 1f && !warm

    /**
     * Per output channel: offset, then the share of R, G and B; 1 = full. Same order as the SurfaceFlinger path:
     * saturation, black level, contrast, tint. This hardware works on gamma-coded values where SurfaceFlinger works in
     * linear light, so the black level ([threshold]) and the tint are converted and the contrast pivots on 0.5.
     */
    internal fun rows(): List<DoubleArray> {
        val c = threshold(blackLevel.toDouble())
        val g = contrast.toDouble()
        val s = saturation.toDouble()
        val gain = g / (1 - c)
        val offset = 0.5 * (1 - g) - gain * c
        val tint = if (warm) DisplayState.tint(DisplayState.kelvinFor(warmIntensity)) else floatArrayOf(1f, 1f, 1f)
        return tint.mapIndexed { out, linear ->
            val t = linear.toDouble().pow(1 / 2.2)
            doubleArrayOf(t * offset) + LUMA.mapIndexed { i, w -> t * gain * (w * (1 - s) + if (i == out) s else 0.0) }
        }
    }

    /**
     * Writes it (at stock: turns the matrix off) and prints `panel=` with [OK], [UNKNOWN] (not the display software this
     * layout was read from: nothing written), [FAILED] (the check got no answer: nothing written), [REFUSED] (not
     * taken, or not read back: turned off), [WRONG] (read back whole and not as sent: turned off) or [LOST]
     * (what is on now is not known, the same as no result at all). On each of [screens], a value of [MODELS]: one that
     * fails turns all of them off.
     * In a subshell: `exit` must not end a shell session that stays open.
     */
    internal fun script(screens: String = "0"): String {
        val write = if (stock) "off && echo panel=$OK || echo panel=$LOST" else {
            val words = words(rows())
            val sent = words.joinToString(" ") { "%08x".format(it) }
            "put() { for d in $screens; do\n" +
                "g=; [ \"\$(call i32 296 i32 103 i32 1 i32 $CLIENT i32 0 i32 0 i32 1 ${words.joinToString(" ") { "i32 $it" }})\" = \"$TAKEN\" ] &&\n" +
                "g=\$(call i32 16 i32 102 i32 $CLIENT i32 0 i32 0)\n" +
                "[ \"\$g\" = \"00000000 00000118 00000001 00000001 $sent\" ] || return 1\ndone; }\n" +
                "put && { echo panel=$OK; exit; }\n" +
                "off || { echo panel=$LOST; exit; }\n" +
                "echo \"\$g\" | grep -qE '^00000000 00000118( [0-9a-f]{8}){70}\$' && echo panel=$WRONG || echo panel=$REFUSED"
        }
        return "(\n${check(screens)}\n$write\n)"
    }

    companion object {
        /**
         * Profile id to its screens, as the service numbers them: a call reaches one only. A model joins only after a
         * person saw the change on its panel.
         */
        val MODELS = mapOf("pocket_dmg" to "0", "pocket_s" to "0", "pocket_ds" to "0 3")

            .withOneScreen("pocket_ace")

        /** A model with screen 0 alone, whether [MODELS] names the screens or only the models. */
        private fun Map<String, String>.withOneScreen(id: String) = this + (id to "0")
        private fun Set<String>.withOneScreen(id: String) = this + id

        internal const val OK = "ok"
        internal const val UNKNOWN = "unknown"
        internal const val WRONG = "wrong"
        internal const val FAILED = "failed"
        internal const val REFUSED = "refused"
        internal const val LOST = "lost"

        private val LUMA = doubleArrayOf(.2126, .7152, .0722)

        /**
         * The gamma-coded level under which everything turns black, for a black level [c] in linear light. White stays,
         * and mid-grey ends where SurfaceFlinger's matrix puts it: [c] itself converted made the mid-tones much darker.
         * Mid-grey is [OptimizationRepository.MID_GREY] converted, not 0.5, so that 0 gives exactly 0.
         */
        internal fun threshold(c: Double): Double {
            val linear = OptimizationRepository.MID_GREY.toDouble()
            val m = encoded((linear - c) / (1 - c))
            return (encoded(linear) - m) / (1 - m)
        }

        /** sRGB's curve: a level in linear light as the gamma-coded value the hardware works on. */
        internal fun encoded(linear: Double): Double =
            if (linear <= 0.0031308) 12.92 * linear else 1.055 * linear.pow(1 / 2.4) - 0.055

        /** The service's 272 bytes as int32: flags, then per channel offset (255 = full), R, G, B and seven unused terms. */
        internal fun words(rows: List<DoubleArray>): List<Int> {
            val b = ByteBuffer.allocate(272).order(ByteOrder.LITTLE_ENDIAN).putLong(0)
            rows.forEach { r ->
                b.putDouble(r[0] * 255).putDouble(r[1]).putDouble(r[2]).putDouble(r[3])
                repeat(7) { b.putDouble(0.0) }
            }
            b.flip()
            return List(68) { b.getInt() }
        }

        /** The id the service gives its first kind of client; asking again returns the same one. */
        private const val CLIENT = 3

        /** Status 0 and no data: a write was taken. */
        private const val TAKEN = "00000000 00000000"

        /**
         * The layout belongs to these builds of the composer's libraries (md5, in this order), so any other is refused
         * before a call. A file that is not there or a whole answer that differs is another
         * build: a read that failed says nothing. `call` prints the reply's words alone, without the dump's offsets and
         * text column.
         */
        private fun check(screens: String) = "call() { echo \$(/vendor/bin/vndservice call display.qservice 24 i32 \$d \"\$@\" | sed \"s/[')].*//; s/.*Parcel(//; s/.*: //\"); }\n" +
            "off() { r=0; for d in $screens; do [ \"\$(call i32 24 i32 103 i32 0 i32 $CLIENT i32 0 i32 0 i32 0)\" = \"$TAKEN\" ] || r=1; done; return \$r; }\n" +
            "l=\"/vendor/lib64/libsdmcore.so /vendor/lib64/libsdm-color.so /vendor/lib64/libsdedrm.so " +
            "/vendor/bin/hw/vendor.qti.hardware.display.composer-service\"\n" +
            "for f in \$l; do [ -e \$f ] || { echo panel=$UNKNOWN; exit; }; done\n" +
            "h=\$(md5sum \$l | cut -c1-32 | tr '\\n' ' ')\n" +
            "[ \"\$h\" = \"20cee17b48030b8397764133e12e9ce7 e6dd85488b2ae7c8877e49b18871c3b3 49cd55a57955bea943e4913d30bf729e 3d73f3f9c1ec31502f457170080e089e \" ] ||\n" +
            "{ echo \"\$h\" | grep -qE '^([0-9a-f]{32} ){4}\$' && echo panel=$UNKNOWN || echo panel=$FAILED; exit; }\n" +
            "for d in $screens; do\n" +
            "k=\$(call i32 8 i32 0 i32 1)\n" +
            "[ \"\$k\" = \"00000000 00000008 0000000$CLIENT 00000000\" ] ||\n" +
            "{ echo \"\$k\" | grep -qE '^00000000 00000008 [0-9a-f]{8} [0-9a-f]{8}\$' && echo panel=$UNKNOWN || echo panel=$FAILED; exit; }\ndone"

        /** Only the check, nothing written. */
        internal fun checkOnly(screens: String = "0") = "(\n${check(screens)}\necho panel=$OK\n)"

        /** What [format] wrote. */
        internal fun parse(s: String): PanelColor? = runCatching {
            val (sat, black, contrast, warm, intensity) = s.split(" ")
            PanelColor(sat.toFloat(), black.toFloat(), contrast.toFloat(), warm.toBooleanStrict(), intensity.toInt())
        }.getOrNull()

        /** What a script printed, null when it did not run to its end. */
        internal fun result(output: String): String? = output.lines().lastOrNull { it.startsWith("panel=") }?.removePrefix("panel=")?.trim()
    }
}
