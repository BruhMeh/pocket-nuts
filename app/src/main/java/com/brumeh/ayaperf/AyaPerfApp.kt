package com.brumeh.ayaperf

import android.app.Application
import com.brumeh.ayaperf.device.DeviceReport
import com.brumeh.ayaperf.device.DeviceRepository
import com.brumeh.ayaperf.device.HardwareProbe
import com.brumeh.ayaperf.optimize.MaintenanceRepository
import com.brumeh.ayaperf.optimize.OptimizationRepository
import com.brumeh.ayaperf.shell.ShellManager
import com.brumeh.ayaperf.shell.ShizukuInstaller

/** Manual DI: one instance of each service for the whole app. */
class AyaPerfApp : Application() {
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
