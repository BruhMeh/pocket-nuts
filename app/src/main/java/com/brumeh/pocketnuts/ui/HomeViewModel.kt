package com.brumeh.pocketnuts.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.device.DeviceProfile
import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.device.StandbyStats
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
    val standby: StandbyStats? = null,
    val loading: Boolean = true,
    val reportBusy: Boolean = false,
    /** Share intent of a freshly generated device report, consumed by the screen. */
    val reportIntent: Intent? = null,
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

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val backends = deps.shell.refresh()
            val hw = if (backends.hasRoot) deps.hardware.read() else null
            val standby = if (backends.hasShell) {
                runCatching { StandbyStats.parse(deps.shell.exec(Privilege.SHELL, StandbyStats.COMMAND).output) }.getOrNull()
            } else null
            _state.update { it.copy(backends = backends, hardware = hw, standby = standby, loading = false) }
        }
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
