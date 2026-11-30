package com.brumeh.pocketnuts.optimize

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.tdp.ChargeBackend
import com.brumeh.pocketnuts.tdp.ChargeLimit
import com.brumeh.pocketnuts.tdp.ChargeSettings
import com.brumeh.pocketnuts.tdp.TdpService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OptimizeUiState(
    val loading: Boolean = true,
    val noAccess: Boolean = false,
    val loadFailed: Boolean = false,
    val items: List<ItemState> = emptyList(),
    /** Item ids being applied/undone right now. */
    val busy: Set<String> = emptySet(),
    val bulkRunning: Boolean = false,
    val hasRoot: Boolean = false,
    val saturation: Float = 1f,
    val charge: ChargeSettings = ChargeSettings(),
    /** How this model limits charging, when this access can use it; null hides the card. */
    val chargeBackend: ChargeBackend? = null,
    val reapplyAtBoot: Boolean = true,
    val maintenanceRunning: MaintenanceAction? = null,
    val maintenanceProgress: MaintenanceProgress? = null,
    val maintenanceResult: Pair<MaintenanceAction, MaintenanceResult>? = null,
    val confirmMaintenance: MaintenanceAction? = null,
    val failedItem: String? = null,
    /** The app could not change this item: walk the user through doing it (item, turn on?). */
    val guide: Pair<OptimizationItem, Boolean>? = null,
) {
    val appliedCount: Int get() = items.count { it.status == ItemStatus.APPLIED }
    val applicableCount: Int get() = items.count { it.status != ItemStatus.UNAVAILABLE }
    val anyRunning: Boolean get() = busy.isNotEmpty() || bulkRunning || maintenanceRunning != null
}

open class OptimizeViewModel(app: Application) : AndroidViewModel(app) {
    /** True on the "Device fixes" screen: only this model's fixes, no maintenance. */
    protected open val fixesMode: Boolean get() = false
    private val deps = app as PocketNutsApp
    private val repo = deps.optimizations
    private val maintenance = deps.maintenance

    private val _state = MutableStateFlow(OptimizeUiState(reapplyAtBoot = repo.reapplyAtBoot, saturation = repo.saturation))
    val state: StateFlow<OptimizeUiState> = _state.asStateFlow()

    private var maintenanceJob: Job? = null

    init {
        load()
        viewModelScope.launch { deps.tdp.settings.collect { s -> _state.update { it.copy(charge = s.charge) } } }
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, loadFailed = false) }
            val backends = deps.shell.refresh()
            if (!backends.hasShell) {
                _state.update { it.copy(loading = false, noAccess = true) }
                return@launch
            }
            val items = runCatching { visible(repo.status()) }.getOrNull()
            val charge = deps.charge.backend()?.takeIf { it.privilege == Privilege.SHELL || backends.hasRoot }
            _state.update {
                it.copy(
                    loading = false,
                    noAccess = false,
                    loadFailed = items == null,
                    items = items ?: it.items,
                    hasRoot = backends.hasRoot,
                    chargeBackend = charge,
                )
            }
        }
    }

    fun setChargeLimit(on: Boolean) {
        deps.tdp.update { it.copy(charge = it.charge.copy(enabled = on, bypass = it.charge.bypass && on)) }
        val ctx = getApplication<Application>()
        if (on) TdpService.start(ctx) else if (!deps.tdp.settings.value.serviceNeeded) TdpService.stop(ctx)
    }

    fun setChargeLevel(limit: Int) = deps.tdp.update { it.copy(charge = it.charge.copy(limit = limit)) }

    fun setBypass(on: Boolean) = deps.tdp.update { it.copy(charge = it.charge.copy(bypass = on && it.charge.enabled)) }

    fun setSaturation(v: Float) {
        _state.update { it.copy(saturation = v) }
        viewModelScope.launch {
            if (!repo.setSaturation(v)) _state.update { it.copy(saturation = repo.saturation) }
        }
    }

    private fun visible(all: List<ItemState>): List<ItemState> {
        val fixes = deps.devices.profile?.fixes.orEmpty()
        return if (fixesMode) all.filter { it.item.deviceFix && it.item.id in fixes }
        else all.filter { !it.item.deviceFix }
    }

    private suspend fun refreshItems() {
        runCatching { visible(repo.status()) }.getOrNull()?.let { items -> _state.update { it.copy(items = items) } }
    }

    fun toggle(state: ItemState) {
        val id = state.item.id
        if (id in _state.value.busy) return
        val turnOn = state.status != ItemStatus.APPLIED
        _state.update { it.copy(busy = it.busy + id, failedItem = null) }
        viewModelScope.launch {
            val ok = runCatching { if (turnOn) repo.apply(state.item) else repo.undo(state.item) }.getOrDefault(false)
            refreshItems()
            val manual = !ok && state.item.manualSettingsAction != null
            _state.update {
                it.copy(
                    busy = it.busy - id,
                    failedItem = if (ok || manual) null else id,
                    guide = if (manual) state.item to turnOn else it.guide,
                )
            }
        }
    }

    fun dismissGuide() = _state.update { it.copy(guide = null) }

    fun applyAll(apply: Boolean) {
        _state.update { it.copy(bulkRunning = true, failedItem = null) }
        viewModelScope.launch {
            val available = _state.value.items.filter { it.status != ItemStatus.UNAVAILABLE }
            // Already applied: no command, but re-apply it after reboots.
            if (apply) available.filter { it.status == ItemStatus.APPLIED }.forEach { repo.want(it.item) }
            available
                .filter { if (apply) it.status != ItemStatus.APPLIED else it.status != ItemStatus.NOT_APPLIED }
                .forEach { s ->
                    _state.update { it.copy(busy = it.busy + s.item.id) }
                    runCatching { if (apply) repo.apply(s.item) else repo.undo(s.item) }
                    _state.update { it.copy(busy = it.busy - s.item.id) }
                }
            refreshItems()
            _state.update { it.copy(bulkRunning = false) }
        }
    }

    fun setReapplyAtBoot(on: Boolean) {
        repo.reapplyAtBoot = on
        _state.update { it.copy(reapplyAtBoot = on) }
    }

    fun askMaintenance(action: MaintenanceAction) = _state.update { it.copy(confirmMaintenance = action) }

    fun dismissMaintenanceConfirm() = _state.update { it.copy(confirmMaintenance = null) }

    fun dismissMaintenanceResult() = _state.update { it.copy(maintenanceResult = null) }

    fun runMaintenance() {
        val action = _state.value.confirmMaintenance ?: return
        _state.update { it.copy(confirmMaintenance = null, maintenanceRunning = action, maintenanceProgress = null) }
        maintenanceJob = viewModelScope.launch {
            val result = runCatching {
                maintenance.run(action) { p -> _state.update { it.copy(maintenanceProgress = p) } }
            }.getOrElse { e -> MaintenanceResult(0, listOf(e.message ?: e.toString())) }
            _state.update {
                it.copy(maintenanceRunning = null, maintenanceProgress = null, maintenanceResult = action to result)
            }
        }
    }

    fun cancelMaintenance() {
        maintenanceJob?.cancel()
        _state.update { it.copy(maintenanceRunning = null, maintenanceProgress = null) }
    }
}

class FixesViewModel(app: Application) : OptimizeViewModel(app) {
    override val fixesMode: Boolean get() = true
}
