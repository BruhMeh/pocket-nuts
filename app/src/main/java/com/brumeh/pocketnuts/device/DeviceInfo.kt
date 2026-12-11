package com.brumeh.pocketnuts.device

import android.os.Build

/** What the device says about itself (no privilege needed). */
data class DeviceInfo(
    val manufacturer: String,
    val brand: String,
    val model: String,
    /** `ro.product.device`, e.g. `PocketDMG`. The main key for matching a profile. */
    val device: String,
    /** `ro.product.name`, e.g. `AYANEO_PocketDMG`. */
    val product: String,
    /** `ro.soc.model`, e.g. `SG8275`. */
    val soc: String,
    val androidRelease: String,
    val sdk: Int,
    val buildDisplay: String,
) {
    val isAyaneoFamily: Boolean
        get() = listOf(manufacturer, brand).any {
            it.equals("AYANEO", ignoreCase = true) || it.equals("KONKR", ignoreCase = true)
        }

    /** Text the user can copy to ask for support of an unknown model. */
    fun supportReport(): String = buildString {
        appendLine("manufacturer=$manufacturer")
        appendLine("brand=$brand")
        appendLine("model=$model")
        appendLine("device=$device")
        appendLine("product=$product")
        appendLine("soc=$soc")
        appendLine("android=$androidRelease (sdk $sdk)")
        append("build=$buildDisplay")
    }

    companion object {
        /**
         * Build.SOC_MODEL exists from Android 12; the Pocket Air Mini runs Android 11. The Pocket
         * S2 Pro leaves ro.soc.model empty, so fall back to the board platform, shown as its chip
         * when known (`pineapple` is SM8650) rather than a codename on the Home screen.
         */
        private fun socModel(): String =
            prop("ro.soc.model", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else systemProperty("ro.soc.model"))
                .takeUnless { it.isBlank() || it == Build.UNKNOWN }
                ?: systemProperty("ro.board.platform").let { PLATFORM_CHIPS[it] ?: it }

        /** Qualcomm board platform → chip, for models that leave ro.soc.model empty. */
        private val PLATFORM_CHIPS = mapOf("pineapple" to "SM8650", "kalama" to "SM8550", "taro" to "SM8475", "kona" to "SM8250")

        @Suppress("PrivateApi")
        private fun systemProperty(name: String): String = runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, name) as String
        }.getOrDefault("")

        /**
         * AYANEO's Device Spoofing hooks Java SystemProperties, and so Build.*, in every app: the
         * model, brand, chip and Android version read as the phone it imitates. The native
         * `getprop` is not hooked and any app may run it, so its values come first.
         */
        private val nativeProps: Map<String, String> by lazy {
            runCatching {
                parseGetprop(ProcessBuilder("getprop").redirectErrorStream(true).start().inputStream.bufferedReader().readText())
            }.getOrDefault(emptyMap())
        }

        private val GETPROP_LINE = Regex("""^\[([^\]]+)\]: \[(.*)\]$""")

        /** `getprop` output (`[name]: [value]` per line) as a map. */
        internal fun parseGetprop(text: String): Map<String, String> =
            text.lineSequence().mapNotNull { GETPROP_LINE.matchEntire(it.trimEnd())?.destructured }
                .associate { (k, v) -> k to v }

        private fun prop(name: String, fallback: String) = nativeProps[name]?.takeIf { it.isNotBlank() } ?: fallback

        private val current: DeviceInfo by lazy {
            DeviceInfo(
                manufacturer = prop("ro.product.manufacturer", Build.MANUFACTURER),
                brand = prop("ro.product.brand", Build.BRAND),
                model = prop("ro.product.model", Build.MODEL),
                device = prop("ro.product.device", Build.DEVICE),
                product = prop("ro.product.name", Build.PRODUCT),
                soc = socModel(),
                androidRelease = prop("ro.build.version.release", Build.VERSION.RELEASE),
                sdk = Build.VERSION.SDK_INT,
                buildDisplay = prop("ro.build.display.id", Build.DISPLAY),
            )
        }

        fun current(): DeviceInfo = current
    }
}
