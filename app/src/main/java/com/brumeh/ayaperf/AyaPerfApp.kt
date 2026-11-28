package com.brumeh.ayaperf

import android.app.Application
import com.brumeh.ayaperf.device.DeviceRepository
import com.brumeh.ayaperf.device.HardwareProbe
import com.brumeh.ayaperf.shell.ShellManager

/** Manual DI: one instance of each service for the whole app. */
class AyaPerfApp : Application() {
    lateinit var shell: ShellManager
        private set
    lateinit var devices: DeviceRepository
        private set
    lateinit var hardware: HardwareProbe
        private set

    override fun onCreate() {
        super.onCreate()
        shell = ShellManager(this)
        devices = DeviceRepository(this)
        hardware = HardwareProbe(shell)
    }
}
