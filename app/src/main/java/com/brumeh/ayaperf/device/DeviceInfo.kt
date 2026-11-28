package com.brumeh.ayaperf.device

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
        fun current() = DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            model = Build.MODEL,
            device = Build.DEVICE,
            product = Build.PRODUCT,
            soc = Build.SOC_MODEL,
            androidRelease = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            buildDisplay = Build.DISPLAY,
        )
    }
}
