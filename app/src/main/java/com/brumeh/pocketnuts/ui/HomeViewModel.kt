package com.brumeh.pocketnuts.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.device.DeviceProfile
import com.brumeh.pocketnuts.shell.RootStarter
import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.debloat.DebloatRepository
import com.brumeh.pocketnuts.debloat.PkgState
import com.brumeh.pocketnuts.optimize.ItemStatus
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.BackendsStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val info: DeviceInfo,
    val profile: DeviceProfile?,
    val debloatCount: Int? = null,
    val backends: BackendsStatus = BackendsStatus(),
    val hardware: HardwareSnapshot? = null,
    val loading: Boolean = true,
    val reportBusy: Boolean = false,
    /** Share intent of a freshly generated device report, consumed by the screen. */
    val reportIntent: Intent? = null,
    val tools: ToolStatus = ToolStatus(),
    /** Where the "start Shizuku as root" script was saved, shown after the user taps save. */
    val rootStarterPath: String? = null,
) {
    val canDebloat: Boolean get() = debloatCount != null && backends.hasShell
    val canOptimize: Boolean get() = backends.hasShell
    val canPerformance: Boolean get() = backends.hasRoot
    val canBattery: Boolean get() = backends.hasShell

    /** This model's fixes, or the display settings (root). */
    val canDevice: Boolean get() = backends.hasShell && (profile?.fixes.orEmpty().isNotEmpty() || backends.hasRoot)
}

/** What each tool has done on this device, for the home screen; null until read. */
data class ToolStatus(
    val debloatRemoved: Int? = null,
    val optApplied: Int? = null,
    val optTotal: Int? = null,
    val fixesApplied: Int? = null,
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val deps = app as PocketNutsApp

    private val _state = MutableStateFlow(
        HomeState(
            info = deps.devices.info,
            profile = deps.devices.profile,
            debloatCount = deps.devices.effectiveProfile
                .let { runCatching { deps.devices.debloatPreset(it) }.getOrNull() }
                ?.apps?.size,
        ),
    )
    val state: StateFlow<HomeState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // The screen refreshes on resume; this only follows later Shizuku changes (service
            // started, permission granted), which arrive asynchronously.
            deps.shell.shizuku.state.drop(1).collect { refresh() }
        }
    }

    /** [force]: the refresh button, which also asks GitHub for a new version right away. */
    fun refresh(force: Boolean = false) {
        viewModelScope.launch { deps.updater.check(force) }
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val backends = deps.shell.refresh()
            val hw = if (backends.hasRoot) deps.hardware.read() else null
            _state.update { it.copy(backends = backends, hardware = hw, loading = false) }
            if (backends.hasShell) {
                // With Shizuku, the boot receiver had no access: this is the first chance after a reboot.
                runCatching { deps.optimizations.reapplyOncePerBoot() }.onFailure { android.util.Log.w("PocketNutsOpt", "re-apply failed", it) }
                _state.update { it.copy(tools = readTools()) }
            }
        }
    }

    /** Access only, cheap enough to poll while the user flips switches in Settings or Shizuku. */
    fun refreshAccess() {
        viewModelScope.launch {
            val backends = deps.shell.refresh()
            _state.update { it.copy(backends = backends) }
        }
    }

    private suspend fun readTools(): ToolStatus {
        val preset = runCatching { deps.devices.debloatPreset(deps.devices.effectiveProfile) }.getOrNull()
        val removed = preset?.let { p ->
            runCatching { DebloatRepository(getApplication(), deps.shell).load(p).count { it.state == PkgState.REMOVED } }.getOrNull()
        }
        val items = runCatching { deps.optimizations.status() }.getOrNull()?.filter { it.status != ItemStatus.UNAVAILABLE }
        val opts = items?.filter { !it.item.deviceFix }
        val fixes = items?.filter { it.item.deviceFix && it.item.id in _state.value.profile?.fixes.orEmpty() }
        return ToolStatus(
            debloatRemoved = removed,
            optApplied = opts?.count { it.status == ItemStatus.APPLIED },
            optTotal = opts?.size,
            fixesApplied = fixes?.count { it.status == ItemStatus.APPLIED },
        )
    }

    val tdpSettings = deps.tdp.settings

    val update = deps.updater.state

    fun installUpdate() {
        viewModelScope.launch { deps.updater.install() }
    }

    fun requestShizukuPermission() = deps.shell.shizuku.requestPermission()

    val shizukuSetup = deps.shizukuInstaller.state

    val shizukuAdbCommand: String? get() = deps.shizukuInstaller.adbCommand()

    fun installShizuku() {
        viewModelScope.launch {
            deps.shizukuInstaller.installLatest()
            refresh()
        }
    }

    fun startShizukuWithRoot() {
        viewModelScope.launch {
            deps.shizukuInstaller.startWithRoot()
            refresh()
        }
    }

    /** Writes the "start Shizuku as root" script to Downloads for AYANEO's Root Script. */
    fun saveRootStarter() {
        val cmd = deps.shizukuInstaller.starterCommand() ?: return
        val path = RootStarter.saveToDownloads(getApplication(), cmd)
        _state.update { it.copy(rootStarterPath = path) }
    }

    fun openShizuku() = deps.shizukuInstaller.openShizuku()

    fun shareReport() {
        if (_state.value.reportBusy) return
        _state.update { it.copy(reportBusy = true) }
        viewModelScope.launch {
            val intent = runCatching {
                deps.deviceReport.shareIntent(deps.deviceReport.generate())
            }.getOrNull()
            _state.update { it.copy(reportBusy = false, reportIntent = intent) }
        }
    }

    fun reportShown() = _state.update { it.copy(reportIntent = null) }
}
