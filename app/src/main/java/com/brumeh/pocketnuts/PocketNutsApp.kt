package com.brumeh.pocketnuts

import android.app.Application
import com.brumeh.pocketnuts.device.DeviceReport
import com.brumeh.pocketnuts.device.DeviceRepository
import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.optimize.MaintenanceRepository
import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.shell.ShellManager
import com.brumeh.pocketnuts.shell.ShizukuInstaller

/** Manual DI: one instance of each service for the whole app. */
class PocketNutsApp : Application() {
    lateinit var shell: ShellManager
        private set
    lateinit var devices: DeviceRepository
        private set
    lateinit var hardware: HardwareProbe
        private set
    lateinit var optimizations: OptimizationRepository
        private set
    lateinit var maintenance: MaintenanceRepository
        private set
    lateinit var shizukuInstaller: ShizukuInstaller
        private set
    lateinit var deviceReport: DeviceReport
        private set

    override fun onCreate() {
        super.onCreate()
        shell = ShellManager(this)
        devices = DeviceRepository(this)
        hardware = HardwareProbe(shell)
        optimizations = OptimizationRepository(this, shell)
        maintenance = MaintenanceRepository(shell)
        shizukuInstaller = ShizukuInstaller(this, shell)
        deviceReport = DeviceReport(this, shell, devices)
    }
}
