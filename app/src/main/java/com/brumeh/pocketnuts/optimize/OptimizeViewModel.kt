package com.brumeh.pocketnuts.optimize

import com.brumeh.pocketnuts.device.DeviceForm
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.BuildConfig
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.brumeh.pocketnuts.shell.Privilege
import android.provider.Settings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class OptimizeUiState(
    /** The last display change was refused or not run: root does not reach SurfaceFlinger here. */
    val displayFailed: Boolean = false,
    /** The display controls bypass the system's matrix here, see [PanelColor]; [panelBlocked]: its service is not the known one. */
    val panelRoute: Boolean = false,
    val panelBlocked: Boolean = false,
    val loading: Boolean = true,
    val noAccess: Boolean = false,
    val loadFailed: Boolean = false,
    val items: List<ItemState> = emptyList(),
    /** Item ids being applied/undone right now. */
    val busy: Set<String> = emptySet(),
    val bulkRunning: Boolean = false,
    val hasRoot: Boolean = false,
    val saturation: Float = 1f,
    val blackLevel: Float = 0f,
    val contrast: Float = 1f,
    /** Android has its own Night Light here, which the warm tone drives; else Pocket Nuts draws it (root). */
    val systemNightLight: Boolean = false,
    val warmTone: Boolean = false,
    val warmIntensity: Int = DisplayState.DEFAULT_PERCENT,
    /** Android's 3 s Night Light fade is running: nothing is written until it ends. */
    val warmFading: Boolean = false,
    /** False without root where Android has Night Light: it ignores a new temperature from the shell. */
    val warmIntensitySettable: Boolean = true,
    /** Night Light's schedule and whether inversion or color correction is on, read while the card is open. */
    val display: DisplayState? = null,
    /** Sub-steps per media volume step, 0 = off; [volumeSteps]: this model offers it. */
    val fineVolume: Int = 0,
    /** Pocket Nuts' volume service is in Android's accessibility list ([fineVolume] does nothing while it is not). */
    val volumeServiceOn: Boolean = true,
    val volumeSteps: Boolean = false,
    /** This model offers "send button settings again"; [buttonsSent]: how the last one went. */
    val resendButtons: Boolean = false,
    val buttonsSending: Boolean = false,
    val buttonsSent: Boolean? = null,
    /** Two screens (Pocket DS): the Device tab says which screen an app opens on. */
    val dualScreen: Boolean = false,
    val reapplyAtBoot: Boolean = true,
    val maintenanceRunning: MaintenanceAction? = null,
    val maintenanceProgress: MaintenanceProgress? = null,
    val maintenanceResult: Pair<MaintenanceAction, MaintenanceResult>? = null,
    val failedItem: String? = null,
    /** The app could not change this item: walk the user through doing it (item, turn on?). */
    val guide: Pair<OptimizationItem, Boolean>? = null,
    /** Reboot-only items changed in this boot and not back to what they were, see [RebootPending]. */
    val pending: Set<String> = emptySet(),
    /** The item the user changed last in this visit: its row gets the Reboot button. */
    val lastChanged: String? = null,
    /** The last change was Apply all or Undo all: the top card's offer is the one beside the control used. */
    val lastBulk: Boolean = false,
    /** Reboot now was chosen: waiting for the changes to be written, then rebooting. */
    val rebooting: Boolean = false,
    /** It ran and the device is still on. */
    val rebootFailed: Boolean = false,
    /** No access any more: rebooting by hand is the only way. */
    val rebootByHand: Boolean = false,
    /** Shizuku without root: it stops with a reboot (the question says so). */
    val shizukuOnly: Boolean = false,
) {
    val appliedCount: Int get() = items.count { it.status == ItemStatus.APPLIED }
    val applicableCount: Int get() = items.count { it.status != ItemStatus.UNAVAILABLE }
    val anyRunning: Boolean get() = busy.isNotEmpty() || bulkRunning || maintenanceRunning != null

    /**
     * A Reboot button shows: something waits for a reboot, nothing is being applied, and the connectivity
     * engine's two packages are not left half removed (a reboot then can crash-loop the device).
     */
    val rebootOffer: Boolean get() = pending.isNotEmpty() && !anyRunning &&
        items.none { s -> s.item.tweaks.any { it is QtiDataServicesTweak && QtiDataServicesTweak.halfGone(s.values[it.key]) } }

    val blackLevelMore: Int get() = if (panelRoute) R.string.disp_black_level_more_panel else R.string.disp_black_level_more

    /** Android's Night Light needs no root, but where [panelRoute] only our own matrix shows its tint. */
    val warmUsable: Boolean get() = (systemNightLight && !panelRoute) || (hasRoot && !panelBlocked)

    /** The row's own button: only for the last item changed, and not when it failed. */
    fun rowOffer(id: String): Boolean = rebootOffer && lastChanged == id && id in pending && failedItem != id
}

open class OptimizeViewModel(app: Application) : AndroidViewModel(app) {
    /** True on the "Device fixes" screen: only this model's fixes, no maintenance. */
    protected open val fixesMode: Boolean get() = false
    private val deps = app as PocketNutsApp
    private val repo = deps.optimizations
    private val maintenance = deps.maintenance

    private val _state = MutableStateFlow(
        OptimizeUiState(
            reapplyAtBoot = repo.reapplyAtBoot, saturation = repo.saturation, blackLevel = repo.blackLevel, contrast = repo.contrast,
            panelRoute = repo.panelRoute, systemNightLight = repo.systemNightLight, warmTone = repo.warmTone, warmIntensity = repo.warmIntensity,
        ),
    )
    val state: StateFlow<OptimizeUiState> = _state.asStateFlow()

    private var maintenanceJob: Job? = null

    /** Android's Night Light schedule and tile change it on their own: the card follows while open. */
    private val displayObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (!_state.value.warmFading) viewModelScope.launch { readDisplay() }
        }
    }

    init {
        if (fixesMode) DisplayState.KEYS.forEach {
            app.contentResolver.registerContentObserver(Settings.Secure.getUriFor(it), false, displayObserver)
        }
        if (repo.panelRoute) {
            viewModelScope.launch { repo.panelBlocked.collect { b -> _state.update { it.copy(panelBlocked = b) } } }
            // Whoever changes them: this page, Undo all on any page, the tile.
            viewModelScope.launch {
                repo.panelShown.collect { c -> _state.update { it.with(c) } }
            }
        }
        load()
        val profile = deps.devices.profile
        _state.update { it.copy(volumeSteps = profile?.volumeSteps == true, dualScreen = profile?.form == DeviceForm.DUAL) }
        // Debug builds: also on the S2 Pro, which has the same service.
        val resend = profile?.resendButtons == true || (BuildConfig.DEBUG && profile?.id == "pocket_s2_pro")
        _state.update { it.copy(resendButtons = resend) }
        viewModelScope.launch { deps.tdp.settings.collect { s -> _state.update { it.copy(fineVolume = s.fineVolume) } } }
        readVolumeService()
    }

    /** Read again on resume: the person may come back from Android's accessibility settings. */
    fun readVolumeService() = _state.update { it.copy(volumeServiceOn = com.brumeh.pocketnuts.tdp.VolumeKeyService.isOn(getApplication())) }

    /** Runs in Pocket Nuts' accessibility service (it gets the keys first), turned on or off here. */
    fun setFineVolume(n: Int) {
        deps.tdp.update { it.copy(fineVolume = n) }
        viewModelScope.launch {
            runCatching { com.brumeh.pocketnuts.tdp.VolumeKeyService.turn(deps, on = n > 1) }
            readVolumeService()
        }
    }

    fun resendButtons() {
        if (_state.value.buttonsSending) return
        _state.update { it.copy(buttonsSending = true, buttonsSent = null) }
        viewModelScope.launch {
            val ok = ButtonSettings.resend(getApplication())
            _state.update { it.copy(buttonsSending = false, buttonsSent = ok) }
        }
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, loadFailed = false) }
            val backends = deps.shell.refresh()
            if (!backends.hasShell) {
                _state.update { it.copy(loading = false, noAccess = true) }
                return@launch
            }
            // The Display card lives here: undo a Night Light toggle that replaced its matrix.
            if (fixesMode && backends.hasRoot) repo.reapplyColorMatrix()
            if (fixesMode && backends.hasRoot) repo.checkPanel()
            if (fixesMode) readDisplay()
            val items = runCatching { visible(repo.status()) }.getOrNull()
            _state.update {
                it.copy(
                    loading = false,
                    noAccess = false,
                    loadFailed = items == null,
                    items = items ?: it.items,
                    pending = items?.let { i -> RebootPending.pending(repo.rebootBase(), i) } ?: it.pending,
                    hasRoot = backends.hasRoot,
                    shizukuOnly = !backends.hasRoot,
                    warmIntensitySettable = repo.canSetWarmIntensity,
                )
            }
        }
    }

    fun setSaturation(v: Float) {
        _state.update { it.copy(saturation = v) }
        viewModelScope.launch {
            val ok = repo.setSaturation(v)
            if (repo.panelRoute) panelWritten(ok) else _state.update { it.copy(saturation = repo.saturation, displayFailed = !ok) }
        }
    }

    private fun OptimizeUiState.with(c: PanelColor) = copy(
        saturation = c.saturation, blackLevel = c.blackLevel, contrast = c.contrast,
        warmTone = if (systemNightLight) warmTone else c.warm,
        warmIntensity = if (systemNightLight) warmIntensity else c.warmIntensity,
    )

    /**
     * With a newer change on its way, how this one went does not matter. The values are read here too: one that failed
     * before the page heard of it ends where [OptimizationRepository.panelShown] was, which says nothing.
     */
    private fun panelWritten(ok: Boolean) {
        if (!repo.panelBusy) _state.update { it.with(repo.panelShown.value).copy(displayFailed = !ok) }
    }

    fun setContrast(v: Float) {
        _state.update { it.copy(contrast = v) }
        viewModelScope.launch {
            val ok = repo.setContrast(v)
            if (repo.panelRoute) panelWritten(ok) else _state.update { it.copy(contrast = repo.contrast, displayFailed = !ok) }
        }
    }

    private suspend fun readDisplay() {
        val d = repo.displayState()
        if (d != null && repo.systemNightLight) repo.rememberWarm(d.nightLight, DisplayState.percentFor(d.kelvin))
        _state.update {
            if (repo.warmBusy) it.copy(display = d ?: it.display)
            else it.copy(display = d ?: it.display, warmTone = repo.warmTone, warmIntensity = repo.warmIntensity)
        }
    }

    /** Turning Android's Night Light on or off fades over 3 s, rewriting the matrix: no write meanwhile. */
    fun setWarm(on: Boolean, intensity: Int = _state.value.warmIntensity) {
        val s = _state.value
        if (s.warmFading) return
        val fade = s.systemNightLight && on != s.warmTone
        _state.update { it.copy(warmTone = on, warmIntensity = intensity, warmFading = fade) }
        viewModelScope.launch {
            val ok = repo.setWarm(on, intensity)
            // Our own tint: no fade, and nothing of Android's to read back.
            if (repo.panelRoute && !repo.systemNightLight) return@launch panelWritten(ok)
            // Nothing written, no fade to wait for.
            if (fade && ok) delay(FADE_MS)
            // Where the panel draws it, another control's write can have failed since the press: that stays said.
            _state.update { it.copy(warmFading = false, displayFailed = if (repo.warmBusy) it.displayFailed else !ok || (repo.panelNightLight && it.displayFailed && !s.displayFailed)) }
            readDisplay()
        }
    }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(displayObserver)
    }

    fun setBlackLevel(v: Float) {
        _state.update { it.copy(blackLevel = v) }
        viewModelScope.launch {
            val ok = repo.setBlackLevel(v)
            if (repo.panelRoute) panelWritten(ok) else _state.update { it.copy(blackLevel = repo.blackLevel, displayFailed = !ok) }
        }
    }

    private fun visible(all: List<ItemState>): List<ItemState> {
        val fixes = deps.devices.profile?.fixes.orEmpty()
        // What this model or this access cannot use is left out, not listed as unavailable.
        val usable = all.filter { it.status != ItemStatus.UNAVAILABLE }
        return if (fixesMode) usable.filter { it.item.deviceFix && it.item.id in fixes }
        else usable.filter { !it.item.deviceFix }
    }

    private suspend fun refreshItems() {
        runCatching { visible(repo.status()) }.getOrNull()?.let { items -> _state.update { it.copy(items = items, pending = RebootPending.pending(repo.rebootBase(), items)) } }
    }

    /** The user's own change: it shows the row's offer, and what was before is kept for [RebootPending] (in the job). */
    private fun noteChange(s: ItemState) {
        _state.update { it.copy(lastChanged = s.item.id, lastBulk = false, rebootFailed = false, rebootByHand = false) }
    }

    private fun changed() { repo.lastChangeAt = SystemClock.elapsedRealtime() }

    private var rebootJob: Job? = null

    /** Reboot now: Android's own clean shutdown, once the last change has had time to be written. */
    fun reboot() {
        if (rebootJob?.isActive == true) return
        _state.update { it.copy(rebooting = true, rebootFailed = false) }
        rebootJob = viewModelScope.launch {
            if (!deps.shell.refresh().hasShell) {
                _state.update { it.copy(rebooting = false, rebootByHand = true) }
                return@launch
            }
            RebootPending.rebootWhenSettled(repo.lastChangeAt, SystemClock.elapsedRealtime()) {
                // A shell cut by the shutdown is not a refusal; a non-zero exit is.
                runCatching { deps.shell.exec(Privilege.SHELL, "svc power reboot").ok }.getOrDefault(true)
            }
            _state.update { it.copy(rebooting = false, rebootFailed = true) }
        }
    }

    /** Leaving the page (another section, or the app) cancels a reboot still waiting, so it never hits a game. */
    fun leave() {
        rebootJob?.cancel()
        _state.update { it.copy(rebooting = false, lastChanged = null, lastBulk = false) }
    }

    fun toggle(state: ItemState) {
        val id = state.item.id
        if (id in _state.value.busy || _state.value.rebooting) return
        val turnOn = state.status != ItemStatus.APPLIED
        noteChange(state)
        _state.update { it.copy(busy = it.busy + id, failedItem = null) }
        viewModelScope.launch {
            repo.noteChange(state.item, state.status)
            val ok = runCatching { if (turnOn) repo.apply(state.item) else repo.undo(state.item) }.getOrDefault(false)
            changed()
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
        if (_state.value.rebooting) return
        _state.update { it.copy(bulkRunning = true, failedItem = null, lastChanged = null, lastBulk = true, rebootFailed = false, rebootByHand = false, displayFailed = it.displayFailed && !it.panelRoute) }
        viewModelScope.launch {
            val available = _state.value.items.filter { it.status != ItemStatus.UNAVAILABLE && (!apply || it.item.inApplyAll) }
            // Already applied: no command, but re-apply it after reboots.
            if (apply) available.filter { it.status == ItemStatus.APPLIED }.forEach { repo.want(it.item) }
            available
                .filter { if (apply) it.status != ItemStatus.APPLIED else it.status != ItemStatus.NOT_APPLIED }
                .forEach { s ->
                    repo.noteChange(s.item, s.status)
                    _state.update { it.copy(busy = it.busy + s.item.id) }
                    runCatching { if (apply) repo.apply(s.item) else repo.undo(s.item) }
                    _state.update { it.copy(busy = it.busy - s.item.id) }
                }
            if (!apply && !repo.panelToStock()) _state.update { it.copy(displayFailed = true) }
            changed()
            refreshItems()
            _state.update { it.copy(bulkRunning = false) }
        }
    }

    fun setReapplyAtBoot(on: Boolean) {
        repo.reapplyAtBoot = on
        _state.update { it.copy(reapplyAtBoot = on) }
    }

    fun dismissMaintenanceResult() = _state.update { it.copy(maintenanceResult = null) }

    fun runMaintenance(action: MaintenanceAction) {
        if (_state.value.rebooting) return
        _state.update { it.copy(maintenanceRunning = action, maintenanceProgress = null, maintenanceResult = null) }
        maintenanceJob = viewModelScope.launch {
            val result = runCatching {
                maintenance.run(action) { p -> if (isActive) _state.update { it.copy(maintenanceProgress = p) } }
            }.getOrElse { e -> MaintenanceResult(0, listOf(e.message ?: e.toString())) }
            // Cancelled: [cancelMaintenance] cleared it, and another action may be running by now.
            if (!isActive) return@launch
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

/** Android's Night Light fade, plus a little. */
private const val FADE_MS = 3_200L

class FixesViewModel(app: Application) : OptimizeViewModel(app) {
    override val fixesMode: Boolean get() = true
}
