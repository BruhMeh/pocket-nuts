package com.brumeh.pocketnuts.device

import kotlinx.serialization.SerialName
import com.brumeh.pocketnuts.R
import androidx.annotation.DrawableRes
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

@Serializable
data class DeviceMatch(
    /** `ro.product.model`: needed when the device/product names are generic (Micro 2 is "kona"). */
    val model: List<String> = emptyList(),
    val device: List<String> = emptyList(),
    val product: List<String> = emptyList(),
    /**
     * Prefixes of `ro.build.display.id`, required when set. The Konkr Pocket Advance and the
     * Pocket Air Mini both report device/model/product "GT78-VN" (same MediaTek base); only the
     * firmware name tells them apart: "BW03_…" vs "MP40AY2-…".
     */
    val build: List<String> = emptyList(),
)

@Serializable
data class DeviceProfile(
    val id: String,
    val name: String,
    val match: DeviceMatch,
    /** Asset path of a Canta-format preset. */
    val debloatPreset: String? = null,
    /** Ids of the device-specific fixes (screen fix, nav bar…). */
    val fixes: List<String> = emptyList(),
    /** Clock presets measured from the model's own AYANEO modes, by name ("gaming"). */
    val presets: Map<String, PresetSpec> = emptyMap(),
    /** Body shape, for the drawing on the home and welcome screens; guessed when missing. */
    val form: DeviceForm? = null,
    /** No root: CPU caps go through AYANEO Home's own mode file (see AyaModeClocks). */
    val clocksViaAyaneoMode: Boolean = false,
    /** Volume steps (wheel or keys) split with Shizuku: see FineVolume. */
    val volumeSteps: Boolean = false,
    /** The controller can lose the button swaps set in AyaSettings: see ButtonSettings. */
    val resendButtons: Boolean = false,
)

@Serializable
enum class DeviceForm(@DrawableRes val drawing: Int) {
    @SerialName("vertical") VERTICAL(R.drawable.device_vertical),
    @SerialName("wide") WIDE(R.drawable.device_wide),
    @SerialName("square") SQUARE(R.drawable.device_square),
    @SerialName("dual") DUAL(R.drawable.device_dual),
    ;

    companion object {
        /**
         * Unknown models. Panels are often mounted rotated (the S2 reports 1440x2560), so only the
         * long/short ratio counts, and a vertical body cannot be told from the panel alone.
         */
        fun guess(displays: Int, longSide: Int, shortSide: Int): DeviceForm = when {
            displays > 1 -> DUAL
            shortSide > 0 && longSide >= 1.7 * shortSide -> WIDE
            else -> SQUARE
        }
    }
}

/** CPU caps (policy id → kHz) and GPU cap in MHz, as AyaSettings sets them in one of its modes. */
@Serializable
data class PresetSpec(
    val cpu: Map<Int, Int> = emptyMap(),
    val gpuMhz: Int? = null,
)

@Serializable
data class DeviceCatalog(
    val version: Int,
    val profiles: List<DeviceProfile>,
) {
    /**
     * A profile matches on its model, `ro.product.device` or `ro.product.name` (case-insensitive)
     * and, when it lists build prefixes, on one of them too. The most specific match wins: a build
     * prefix beats none, then model > device > product.
     */
    fun find(info: DeviceInfo): DeviceProfile? =
        profiles.mapNotNull { p -> score(p.match, info)?.let { p to it } }.maxByOrNull { it.second }?.first

    private fun score(m: DeviceMatch, info: DeviceInfo): Int? {
        if (m.build.isNotEmpty() && m.build.none { info.buildDisplay.startsWith(it, ignoreCase = true) }) return null
        val identity = when {
            m.model.any { it.equals(info.model, ignoreCase = true) } -> 3
            m.device.any { it.equals(info.device, ignoreCase = true) } -> 2
            m.product.any { it.equals(info.product, ignoreCase = true) } -> 1
            else -> return null
        }
        return identity + if (m.build.isNotEmpty()) 10 else 0
    }

    companion object {
        fun parse(text: String): DeviceCatalog = json.decodeFromString(serializer(), text)
    }
}

/**
 * The JSON exported by Canta, the format of the debloat presets. Two shapes exist: older exports
 * list `{"packageName": "…"}` objects, newer ones plain strings (the KPA preset); both are accepted.
 */
data class CantaPreset(
    val name: String,
    val description: String = "",
    val createdDate: Long = 0,
    val version: String = "1.0",
    val apps: List<CantaApp>,
) {
    companion object {
        fun parse(text: String): CantaPreset {
            val root = json.parseToJsonElement(text).jsonObject
            val apps = root["apps"]?.jsonArray.orEmpty().mapNotNull { e ->
                when (e) {
                    is JsonPrimitive -> e.contentOrNull
                    is JsonObject -> e["packageName"]?.jsonPrimitive?.contentOrNull
                    else -> null
                }
            }
            return CantaPreset(
                name = root["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                description = root["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                createdDate = root["createdDate"]?.jsonPrimitive?.longOrNull ?: 0,
                version = root["version"]?.jsonPrimitive?.contentOrNull ?: "1.0",
                apps = apps.map(::CantaApp),
            )
        }
    }
}

data class CantaApp(val packageName: String)

internal val json = Json { ignoreUnknownKeys = true }
