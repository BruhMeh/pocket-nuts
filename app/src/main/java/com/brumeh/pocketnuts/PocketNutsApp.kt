package com.brumeh.pocketnuts

import kotlinx.coroutines.launch
import android.app.Application
import com.brumeh.pocketnuts.device.DeviceReport
import com.brumeh.pocketnuts.device.DeviceRepository
import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.optimize.MaintenanceRepository
import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.shell.ShellManager
import com.brumeh.pocketnuts.shell.ShizukuInstaller
import com.brumeh.pocketnuts.tdp.ChargeController
import com.brumeh.pocketnuts.tdp.ChargeHistory
import com.brumeh.pocketnuts.tdp.Watchdog
import com.brumeh.pocketnuts.tdp.TdpRepository
import com.brumeh.pocketnuts.tdp.TdpService
import com.brumeh.pocketnuts.tdp.Telemetry
import com.brumeh.pocketnuts.update.AppUpdater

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
    lateinit var tdp: TdpRepository
        private set

    /** CPU caps through AYANEO's mode file (models without root that have it), else null. */
    var ayaMode: com.brumeh.pocketnuts.tdp.AyaModeClocks? = null
        private set
    lateinit var telemetry: Telemetry
        private set
    lateinit var charge: ChargeController
        private set
    val chargeHistory = ChargeHistory()
    lateinit var updater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        shell = ShellManager(this)
        devices = DeviceRepository(this)
        hardware = HardwareProbe(shell)
        optimizations = OptimizationRepository(this, shell, profileId = devices.profile?.id)
        maintenance = MaintenanceRepository(shell)
        shizukuInstaller = ShizukuInstaller(this, shell)
        deviceReport = DeviceReport(this, shell, devices) {
            DeviceReport.chargeState(charge.backend(), tdp.settings.value.charge, charge.stoppedAt, charge.notHeld, charge.notResumed, chargeHistory.text())
        }
        telemetry = Telemetry(shell)
        val watchdog = Watchdog(shell)
        // Before anything else touches its prefs: the repair below reads what earlier versions left.
        ayaMode = devices.profile?.takeIf { it.clocksViaAyaneoMode }?.let { com.brumeh.pocketnuts.tdp.AyaModeClocks(this, shell, watchdog) }
        tdp = TdpRepository(this, shell, hardware, telemetry, watchdog, devices.profile?.presets?.get("gaming"), ayaMode)
        // AYANEO's accessibility service older versions switched off with Home's restarts: once. Called
        // without access too, so a fresh install is marked done before its own caps write the evidence;
        // with evidence and no shell yet, Home's refresh tries again when access comes.
        ayaMode?.let { a ->
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching { a.repairButtonOnce() }
            }
        }
        // The volume steps' service, which a force-stop turns off; Home's refresh tries again when access comes.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { com.brumeh.pocketnuts.tdp.VolumeKeyService.putBack(this@PocketNutsApp) }
        }
        val held = getSharedPreferences("charge", MODE_PRIVATE)
        // Versions before this did not keep it: with the limit on, a stop found could be one of theirs.
        if (!held.contains("stopped_at")) held.edit().putInt("stopped_at", tdp.settings.value.charge.run { if (enabled) limit else 0 }).commit()
        // commit: it has to be on disk before charging stops.
        charge = ChargeController(shell, watchdog, held.getInt("stopped_at", 0)) { held.edit().putInt("stopped_at", it).commit() }
        updater = AppUpdater(this, shell)
        // Our Warm tone tile only where Android has no Night Light tile of its own.
        val warmTile = android.content.ComponentName(this, com.brumeh.pocketnuts.optimize.WarmToneTile::class.java)
        if (!optimizations.systemNightLight && packageManager.getComponentEnabledSetting(warmTile) != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            packageManager.setComponentEnabledSetting(warmTile, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP)
        }
        // A content-triggered job does not survive a reboot or an update: set it up again.
        com.brumeh.pocketnuts.optimize.DisplayMatrixJob.schedule(this)
        com.brumeh.pocketnuts.optimize.ChargerWakeJob.onAppStart(this)
        // Nor does the matrix always survive the process being killed (force-stop, update).
        if (optimizations.ownsMatrix) restoreDisplay()
        // Process restarted (crash, update) with clock control on: the service puts it back.
        // Refused when the app is in the background; BootReceiver covers the boot.
        if (tdp.settings.value.serviceNeeded) runCatching { TdpService.start(this) }
        // A refresh-rate pin left by a process that died: put back and cleared unless a service owns it by then.
        if (tdp.refreshHeldHz() != null) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                kotlinx.coroutines.delay(STALE_PIN_WAIT_MS)
                if (shell.refresh().hasRoot) runCatching { tdp.releaseStaleRefresh() }
            }
        }
    }

    internal fun restoreDisplay() {
        // Asked now: a retry that started this process cannot have ended yet, and it goes on with its own series.
        val retrying = optimizations.panelNightLight && com.brumeh.pocketnuts.optimize.DisplayMatrixJob.retrying(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            // After what the boot puts back, which has 9 s; if it ran out of time this is what writes the color.
            if (optimizations.colorWaitsForBoot) kotlinx.coroutines.delay(BOOT_COLOR_WAIT_MS)
            val ok = shell.refresh().hasRoot && runCatching { optimizations.restoreMatrixOnStart() }.getOrDefault(false)
            // Root can come a few seconds after boot.
            if (!ok && optimizations.panelNightLight && !retrying && !com.brumeh.pocketnuts.optimize.DisplayMatrixJob.retrying(this@PocketNutsApp)) {
                com.brumeh.pocketnuts.optimize.DisplayMatrixJob.retry(this@PocketNutsApp, 1)
            }
        }
    }

    companion object {
        /** Time for a service started at boot or by the app to take the pin over before a stale one is released. */
        private const val STALE_PIN_WAIT_MS = 15_000L
        private const val BOOT_COLOR_WAIT_MS = 15_000L
    }
}
