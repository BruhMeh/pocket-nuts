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
            (if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else systemProperty("ro.soc.model"))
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

        fun current() = DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            model = Build.MODEL,
            device = Build.DEVICE,
            product = Build.PRODUCT,
            soc = socModel(),
            androidRelease = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            buildDisplay = Build.DISPLAY,
        )
    }
}
