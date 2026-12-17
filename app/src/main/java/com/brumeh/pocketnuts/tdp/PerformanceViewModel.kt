package com.brumeh.pocketnuts.tdp

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.HardwareSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppEntry(val pkg: String, val label: String)

data class PerformanceUiState(
    val loading: Boolean = true,
    val noRoot: Boolean = false,
    val hw: HardwareSnapshot? = null,
    val settings: TdpSettings = TdpSettings(),
    val runtime: TdpRuntime = TdpRuntime(),
    val live: TelemetrySample? = null,
    /** Profile being edited: null = default caps, else a package. */
    val editing: String? = null,
    /** Launchable apps, loaded when the picker opens. */
    val apps: List<AppEntry>? = null,
    val labels: Map<String, String> = emptyMap(),
    /** "Display over other apps" granted, for the overlay. */
    val overlayAllowed: Boolean = false,
    /** Recorded sessions, newest first. */
    val sessions: List<RecordedSession> = emptyList(),
    /** Share intent of a session, consumed by the screen. */
    val shareIntent: Intent? = null,
    /** AyaWindow is installed: it drives the fan, and fan modes go through it. */
    val fanSupported: Boolean = false,
    /** Automation token, null while automation is off. */
    val automationToken: String? = null,
    /** CPU caps through AYANEO Home (no root): no AutoTDP, fan or refresh rate. */
    val clocksOnly: Boolean = false,
) {
    val editingCaps: ClockCaps get() = editing?.let { settings.games[it] } ?: settings.default
}

/** [started]: when it began (epoch ms), from the file name. */
data class RecordedSession(val file: java.io.File, val label: String, val stats: SessionStats, val started: Long)

class PerformanceViewModel(app: Application) : AndroidViewModel(app) {
    private val deps = app as PocketNutsApp
    private val repo = deps.tdp

    private val _state = MutableStateFlow(PerformanceUiState(fanSupported = repo.fanDriver != null, automationToken = repo.automationToken))
    val state: StateFlow<PerformanceUiState> = _state.asStateFlow()

    private var live: Job? = null

    init {
        viewModelScope.launch {
            val backends = deps.shell.refresh()
            repo.resolveGaming()
            val hw = if (backends.hasRoot || repo.clocksViaAyaneoMode) repo.hardware() else null
            _state.update { it.copy(loading = false, noRoot = hw == null, hw = hw, clocksOnly = repo.clocksViaAyaneoMode) }
        }
        viewModelScope.launch { repo.settings.collect { s -> _state.update { it.copy(settings = s, labels = labels(s)) } } }
        viewModelScope.launch { repo.runtime.collect { r -> _state.update { it.copy(runtime = r) } } }
    }

    /** Live readings while the screen is visible. */
    fun startLive() {
        if (live?.isActive == true) return
        live = viewModelScope.launch {
            while (isActive) {
                deps.telemetry.read()?.let { t -> _state.update { it.copy(live = t) } }
                delay(TdpService.PERIOD_MS)
            }
        }
    }

    fun stopLive() {
        live?.cancel()
    }

    fun setEnabled(on: Boolean) {
        repo.update { it.copy(enabled = on) }
        val ctx = getApplication<Application>()
        when {
            on -> TdpService.start(ctx)
            // The overlay or the charge limit keeps the service running: only hand the clocks back.
            repo.settings.value.serviceNeeded -> viewModelScope.launch { repo.restore() }
            else -> TdpService.stop(ctx)
        }
    }

    fun setOverlay(mode: OverlayMode) {
        repo.update { it.copy(overlay = mode) }
        overlayChanged()
    }

    fun setOverlayScale(percent: Int) = repo.update { it.copy(overlayScale = OverlaySize.clamp(percent)) }

    /** The edited game's own overlay; null follows the global one. */
    fun setProfileOverlay(mode: OverlayMode?) {
        editCaps { it.copy(overlay = mode) }
        overlayChanged()
    }

    private fun overlayChanged() {
        val ctx = getApplication<Application>()
        if (!repo.settings.value.anyOverlay) {
            if (!repo.settings.value.serviceNeeded) TdpService.stop(ctx)
            return
        }
        viewModelScope.launch {
            repo.grantOverlay()
            refreshOverlayAllowed()
            TdpService.start(ctx)
        }
    }

    fun setAutomation(on: Boolean) {
        repo.setAutomation(on)
        _state.update { it.copy(automationToken = repo.automationToken) }
    }

    fun setChargerFree(on: Boolean) = repo.update { it.copy(chargerFree = on) }

    fun setRecord(on: Boolean) {
        repo.update { it.copy(record = on) }
        val ctx = getApplication<Application>()
        if (on) TdpService.start(ctx) else if (!repo.settings.value.serviceNeeded) TdpService.stop(ctx)
    }

    fun loadSessions() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                repo.sessions.sessions().mapNotNull { f ->
                    val stats = SessionStats.of(f.readText())
                    // The one being recorded may still be a few seconds of something else.
                    if (stats.renderCycles < SessionRecorder.MIN_LINES) return@mapNotNull null
                    val started = runCatching {
                        java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).parse(f.name.take(15))!!.time
                    }.getOrDefault(f.lastModified())
                    val name = stats.game?.let { g ->
                        label(getApplication<Application>().packageManager, g, repo.pcGames.value + listOfNotNull(stats.title?.let { g to it }))
                    }
                    RecordedSession(f, name ?: f.name, stats, started)
                }
            }
            _state.update { it.copy(sessions = list) }
        }
    }

    fun shareSession(s: RecordedSession) =
        _state.update { it.copy(shareIntent = repo.sessions.shareIntent(s.file, com.brumeh.pocketnuts.device.DeviceInfo.current().model)) }

    fun shareShown() = _state.update { it.copy(shareIntent = null) }

    fun deleteSessions() {
        viewModelScope.launch(Dispatchers.IO) { repo.sessions.deleteAll() }
        _state.update { it.copy(sessions = emptyList()) }
    }

    fun refreshOverlayAllowed() = _state.update { it.copy(overlayAllowed = Settings.canDrawOverlays(getApplication())) }

    fun edit(pkg: String?) = _state.update { it.copy(editing = pkg) }

    fun setCpuCap(policy: Int, khz: Int?) = editCaps { c ->
        c.copy(cpu = if (khz == null) c.cpu - policy else c.cpu + (policy to khz))
    }

    fun setGpuLevel(level: Int?) = editCaps { it.copy(gpuLevel = level) }

    fun setAutoFps(fps: Int?) = editCaps { it.copy(autoFps = fps) }

    fun setAutoStyle(style: AutoStyle) = editCaps { it.copy(autoStyle = style) }

    fun setWatts(watts: Int?) = editCaps { it.copy(watts = watts) }

    fun setRefreshHz(hz: Int?) = editCaps { it.copy(refreshHz = hz) }

    fun setFan(mode: FanMode) = editCaps { it.copy(fan = mode) }

    /** Pocket DS: the bottom display can show the live screen. */
    val dualScreen = deps.devices.profile?.form == com.brumeh.pocketnuts.device.DeviceForm.DUAL

    fun setDsLiveScreen(on: Boolean) {
        repo.update { it.copy(dsLiveScreen = on) }
        val ctx = getApplication<Application>()
        if (on) TdpService.start(ctx) else if (!repo.settings.value.serviceNeeded) TdpService.stop(ctx)
    }

    /** The Gaming preset's spec, shared with the control loop (see [TdpRepository.gaming]). */
    val gaming get() = repo.gaming

    /** The preset the edited profile's clock limits match, or null when the sliders were moved (custom). */
    fun matchingPreset(s: PerformanceUiState): Preset? = presetOf(s, s.editingCaps)

    /** The preset [caps]' clock limits match, or null (custom). */
    fun presetOf(s: PerformanceUiState, caps: ClockCaps): Preset? {
        val hw = s.hw ?: return null
        return Preset.entries.firstOrNull { p ->
            ClockPlan.preset(hw, p, gaming).let { it.cpu == caps.cpu && it.gpuLevel == caps.gpuLevel }
        }
    }

    fun applyPreset(preset: Preset) {
        val hw = _state.value.hw ?: return
        // Only the clock limits: AutoTDP, refresh rate and overlay stay.
        editCaps { ClockPlan.preset(hw, preset, gaming).let { p -> it.copy(cpu = p.cpu, gpuLevel = p.gpuLevel) } }
    }

    fun addGame(pkg: String) {
        // A new game starts from the default caps.
        repo.update { it.copy(games = it.games + (pkg to it.default)) }
        edit(pkg)
    }

    fun removeGame(pkg: String) {
        repo.update { it.copy(games = it.games - pkg) }
        repo.forgetLearned(pkg)
        edit(null)
    }

    fun loadApps() {
        if (_state.value.apps != null) return
        viewModelScope.launch {
            val apps = withContext(Dispatchers.Default) {
                val pm = getApplication<Application>().packageManager
                val own = getApplication<Application>().packageName
                // Windows games seen inside GameNative, DroidDeck or Winlator first: they are not apps.
                val pcGames = repo.pcGames.value.keys.map { AppEntry(it, label(pm, it)) }.sortedBy { it.label.lowercase() }
                pcGames + pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.activityInfo.packageName }
                    .distinct()
                    .filter { it != own }
                    .map { AppEntry(it, label(pm, it)) }
                    .sortedBy { it.label.lowercase() }
            }
            _state.update { it.copy(apps = apps) }
        }
    }

    private fun editCaps(transform: (ClockCaps) -> ClockCaps) {
        val pkg = _state.value.editing
        repo.update { s ->
            if (pkg == null) s.copy(default = transform(s.default))
            else s.copy(games = s.games + (pkg to transform(s.games[pkg] ?: s.default)))
        }
    }

    private fun labels(s: TdpSettings): Map<String, String> {
        val pm = getApplication<Application>().packageManager
        return s.games.keys.associateWith { label(pm, it) }
    }

    /** An app's label, or "The Knight Witch (DroidDeck)" for a Windows game inside one. */
    private fun label(pm: PackageManager, key: String, titles: Map<String, String> = repo.pcGames.value): String =
        PcGames.label(pm, key, titles)
}
