package com.brumeh.pocketnuts.device

import android.content.Context

class DeviceRepository(private val context: Context) {

    val info: DeviceInfo = DeviceInfo.current()

    val catalog: DeviceCatalog by lazy {
        DeviceCatalog.parse(readAsset("devices/devices.json"))
    }

    /** The registered profile of this model, or null when it is not in the catalog. */
    val profile: DeviceProfile? by lazy { catalog.find(info) }

    /**
     * What the app works with: the model's profile, or the generic one for models nobody has
     * registered yet (conservative debloat, no device fixes; optimizations work everywhere).
     */
    val effectiveProfile: DeviceProfile by lazy { profile ?: generic(info) }

    val isGeneric: Boolean get() = profile == null

    fun debloatPreset(profile: DeviceProfile): CantaPreset? =
        profile.debloatPreset?.let { CantaPreset.parse(readAsset(it)) }

    private fun readAsset(path: String): String =
        context.assets.open(path).bufferedReader().use { it.readText() }

    companion object {
        const val GENERIC_ID = "generic"

        fun generic(info: DeviceInfo) = DeviceProfile(
            id = GENERIC_ID,
            name = info.model,
            match = DeviceMatch(),
            debloatPreset = "debloat/generic.json",
            fixes = emptyList(),
            confirmed = false,
        )
    }
}
