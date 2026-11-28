package com.brumeh.ayaperf.device

import android.content.Context

class DeviceRepository(private val context: Context) {

    val info: DeviceInfo = DeviceInfo.current()

    val catalog: DeviceCatalog by lazy {
        DeviceCatalog.parse(readAsset("devices/devices.json"))
    }

    val profile: DeviceProfile? by lazy { catalog.find(info) }

    fun debloatPreset(profile: DeviceProfile): CantaPreset? =
        profile.debloatPreset?.let { CantaPreset.parse(readAsset(it)) }

    private fun readAsset(path: String): String =
        context.assets.open(path).bufferedReader().use { it.readText() }
}
