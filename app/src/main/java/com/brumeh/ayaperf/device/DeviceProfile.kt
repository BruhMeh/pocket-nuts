package com.brumeh.ayaperf.device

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
    /** False while the match keys were not seen on a real device. */
    val confirmed: Boolean = false,
)

@Serializable
data class DeviceCatalog(
    val version: Int,
    val profiles: List<DeviceProfile>,
) {
    /** Model first (most specific), then `ro.product.device`, then `ro.product.name`, ignoring case. */
    fun find(info: DeviceInfo): DeviceProfile? =
        profiles.firstOrNull { p -> p.match.model.any { it.equals(info.model, ignoreCase = true) } }
            ?: profiles.firstOrNull { p -> p.match.device.any { it.equals(info.device, ignoreCase = true) } }
            ?: profiles.firstOrNull { p -> p.match.product.any { it.equals(info.product, ignoreCase = true) } }

    companion object {
        fun parse(text: String): DeviceCatalog = json.decodeFromString(serializer(), text)
    }
}

/**
 * The JSON exported by Canta (and used by the presets in Ayaneo Handheld Scripts). Two shapes
 * exist: older exports list `{"packageName": "…"}` objects, newer ones plain strings (the KPA
 * preset); both are accepted.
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
