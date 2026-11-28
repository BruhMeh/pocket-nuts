package com.brumeh.ayaperf.device

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DeviceMatch(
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
    /** Matches by `ro.product.device` first, then by `ro.product.name`, ignoring case. */
    fun find(info: DeviceInfo): DeviceProfile? =
        profiles.firstOrNull { p -> p.match.device.any { it.equals(info.device, ignoreCase = true) } }
            ?: profiles.firstOrNull { p -> p.match.product.any { it.equals(info.product, ignoreCase = true) } }

    companion object {
        fun parse(text: String): DeviceCatalog = json.decodeFromString(serializer(), text)
    }
}

/** The JSON format exported by Canta (and used by the presets in Ayaneo Handheld Scripts). */
@Serializable
data class CantaPreset(
    val name: String,
    val description: String = "",
    val createdDate: Long = 0,
    val version: String = "1.0",
    val apps: List<CantaApp>,
) {
    companion object {
        fun parse(text: String): CantaPreset = json.decodeFromString(serializer(), text)
    }
}

@Serializable
data class CantaApp(val packageName: String)

internal val json = Json { ignoreUnknownKeys = true }
