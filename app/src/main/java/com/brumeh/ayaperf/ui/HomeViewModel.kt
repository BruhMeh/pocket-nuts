package com.brumeh.ayaperf.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.ayaperf.AyaPerfApp
import com.brumeh.ayaperf.device.DeviceInfo
import com.brumeh.ayaperf.device.DeviceProfile
import com.brumeh.ayaperf.device.HardwareSnapshot
import com.brumeh.ayaperf.shell.BackendsStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val info: DeviceInfo,
    val profile: DeviceProfile?,
    val debloatCount: Int? = null,
    val backends: BackendsStatus = BackendsStatus(),
    val hardware: HardwareSnapshot? = null,
    val loading: Boolean = true,
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val deps = app as AyaPerfApp

    private val _state = MutableStateFlow(
        HomeState(
            info = deps.devices.info,
            profile = deps.devices.profile,
            debloatCount = deps.devices.profile
                ?.let { runCatching { deps.devices.debloatPreset(it) }.getOrNull() }
                ?.apps?.size,
        ),
    )
    val state: StateFlow<HomeState> = _state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            // Shizuku state changes (service started, permission granted) arrive asynchronously.
            deps.shell.shizuku.state.collect { refresh() }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val backends = deps.shell.refresh()
            val hw = if (backends.hasRoot) deps.hardware.read() else null
            _state.update { it.copy(backends = backends, hardware = hw, loading = false) }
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
}
