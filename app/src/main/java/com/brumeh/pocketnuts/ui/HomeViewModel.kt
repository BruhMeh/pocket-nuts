package com.brumeh.pocketnuts.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.battery.notCharging
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.device.DeviceProfile
import com.brumeh.pocketnuts.shell.RootStarter
import com.brumeh.pocketnuts.debloat.DebloatRepository
import com.brumeh.pocketnuts.debloat.PkgState
import com.brumeh.pocketnuts.optimize.ItemStatus
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.BackendsStatus
import com.brumeh.pocketnuts.shell.ShizukuState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.net.Uri
import androidx.annotation.StringRes
import android.content.ClipData
import android.content.ClipboardManager
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.device.DeviceReport
import com.brumeh.pocketnuts.BuildConfig
import com.brumeh.pocketnuts.backup.OptimizationSettings
import com.brumeh.pocketnuts.backup.SettingsBackup
import com.brumeh.pocketnuts.backup.SettingsFile
import com.brumeh.pocketnuts.optimize.OptimizationCatalog
import com.brumeh.pocketnuts.tdp.ChargeIssue
import com.brumeh.pocketnuts.tdp.TdpService

data class HomeState(
    val info: DeviceInfo,
    val profile: DeviceProfile?,
    val debloatCount: Int? = null,
    val backends: BackendsStatus = BackendsStatus(),
    val loading: Boolean = true,
    val reportBusy: Boolean = false,
    /** Share intent of a freshly generated device report, consumed by the screen. */
    val reportIntent: Intent? = null,
    /** What the last report action did, shown under the report buttons. */
    @StringRes val reportMessage: Int? = null,
    /** Where the report action started, so its note shows there: the Help card, or the hero's button. */
    val reportInHelp: Boolean = true,
    /** GitHub issue form to open, consumed by the screen. */
    val issueUrl: String? = null,
    val tools: ToolStatus = ToolStatus(),
    /** Why the charge limit, when on, is not working; null = nothing known. */
    val chargeIssue: ChargeIssue? = null,
    /** Where the "start Shizuku as root" script was saved, shown after the user taps save. */
    val rootStarterPath: String? = null,
    /** Pocket Nuts can turn Wireless debugging on after a reboot (see HomeViewModel.prepareForReboots). */
    val rebootReady: Boolean = false,
    /** Settings backup: busy, and the last result to show. */
    val backupBusy: Boolean = false,
    val backupResult: BackupResult? = null,
    /** The settings file just read, waiting for the user's answer: nothing of it is in use yet. */
    val importAsk: SettingsFile? = null,
)
 {
    val canDebloat: Boolean get() = debloatCount != null && backends.hasShell
    val canOptimize: Boolean get() = backends.hasShell
    /** Root, or (Pocket Air Mini, Konkr Pocket Advance) Shizuku with CPU caps through AYANEO Home. */
    val canPerformance: Boolean get() = backends.hasRoot || (profile?.clocksViaAyaneoMode == true && backends.hasShell)
    val canBattery: Boolean get() = backends.hasShell

    /** This model's fixes, or the display settings (root). */
    val canDevice: Boolean get() = backends.hasShell && (profile?.fixes.orEmpty().isNotEmpty() || backends.hasRoot || profile?.volumeSteps == true)
}

/** [failedOptimizations]: imported optimizations this device could not apply. */
sealed interface BackupResult {
    data object Exported : BackupResult
    data class Imported(val otherModel: Boolean, val failedOptimizations: Int) : BackupResult
    data object NotSettings : BackupResult
    data object TooNew : BackupResult
    data object Failed : BackupResult
}

/** What each tool has done on this device, for the home screen; null until read. */
data class ToolStatus(
    val debloatRemoved: Int? = null,
    val optApplied: Int? = null,
    val optTotal: Int? = null,
    val fixesApplied: Int? = null,
    /** This model's fixes that can be used here: one can be off with a firmware it was not tested on. */
    val fixesTotal: Int? = null,
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val deps = app as PocketNutsApp

    private val _state = MutableStateFlow(
        HomeState(
            info = deps.devices.info,
            profile = deps.devices.profile,
            debloatCount = deps.devices.effectiveProfile
                .let { runCatching { deps.devices.debloatPreset(it) }.getOrNull() }
                // Only what this firmware ships (removed ones included): presets also list apps of sibling models.
                ?.apps?.count { a ->
                    @Suppress("DEPRECATION")
                    runCatching { app.packageManager.getApplicationInfo(a.packageName, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES) }.isSuccess
                },
            rebootReady = app.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED,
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

    private var askedShizuku = false

    /** [force]: the refresh button, which also asks GitHub for a new version right away and asks su again after a deny. */
    fun refresh(force: Boolean = false) {
        viewModelScope.launch { deps.updater.check(force) }
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val backends = deps.shell.refresh(askRoot = force)
            _state.update { it.copy(backends = backends, loading = false) }
            val issue = if (deps.tdp.settings.value.charge.enabled) deps.charge.issue()
            else if (deps.charge.notResumed && deps.notCharging()) ChargeIssue.NOT_RESUMED
            // "Limit off" would offer a limit the model does not have.
            else ChargeIssue.UNSUPPORTED.takeIf { it == deps.charge.issue() }
            _state.update { it.copy(chargeIssue = issue) }
            // Pocket MICRO 2: ask once per launch; Shizuku stops asking after "deny and don't ask again".
            if (backends.agentd && backends.shizuku == ShizukuState.NO_PERMISSION && !askedShizuku) {
                askedShizuku = true
                deps.shell.shizuku.requestPermission()
            }
            if (backends.hasShell) {
                // With Shizuku, the boot receiver had no access: this is the first chance after a reboot.
                runCatching { deps.optimizations.reapplyOncePerBoot() }.onFailure { android.util.Log.w("PocketNutsOpt", "re-apply failed", it) }
                // Turned off by a wake while there was no access (or while the app was force-stopped).
                runCatching { deps.optimizations.rearmTheaterMode() }
                // The AYANEO/Konkr button older versions switched off: once, the first time there is access.
                runCatching { deps.ayaMode?.repairButtonOnce() }
                // The volume steps' service, which a force-stop turns off.
                runCatching { com.brumeh.pocketnuts.tdp.VolumeKeyService.putBack(deps) }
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
            fixesTotal = fixes?.size,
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

    /** Pocket Nuts may write secure settings: it can turn Wireless debugging on after a reboot. */
    val canStartWirelessDebugging: Boolean
        get() = getApplication<Application>().checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * While Shizuku runs (uid shell), grants Pocket Nuts and Shizuku the right to write secure
     * settings, which Android otherwise only gives over adb. After a reboot Pocket Nuts can then
     * turn Wireless debugging on, and Shizuku versions with "Start on boot" can start by themselves.
     */
    fun prepareForReboots() {
        viewModelScope.launch {
            val own = getApplication<Application>().packageName
            runCatching {
                deps.shell.exec(
                    Privilege.SHELL,
                    "pm grant $own android.permission.WRITE_SECURE_SETTINGS; " +
                        "pm grant moe.shizuku.privileged.api android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; true",
                )
            }
            _state.update { it.copy(rebootReady = canStartWirelessDebugging) }
        }
    }

    /** After a reboot without root: Wireless debugging on, then Shizuku, where one tap starts it. */
    fun startWirelessDebugging() {
        runCatching {
            android.provider.Settings.Global.putInt(getApplication<Application>().contentResolver, "adb_wifi_enabled", 1)
        }
        openShizuku()
    }

    /** Remembers where the next report action starts (see [HomeState.reportInHelp]). */
    fun reportFrom(help: Boolean) = _state.update { it.copy(reportInHelp = help) }

    fun shareReport() {
        if (_state.value.reportBusy) return
        _state.update { it.copy(reportBusy = true, reportMessage = null) }
        viewModelScope.launch {
            val intent = runCatching {
                deps.deviceReport.shareIntent(deps.deviceReport.generate())
            }.getOrNull()
            _state.update { it.copy(reportBusy = false, reportIntent = intent) }
        }
    }

    fun reportShown() = _state.update { it.copy(reportIntent = null) }

    val reportName: String get() = deps.deviceReport.fileName

    /** For devices where the share sheet only offers Bluetooth: the file goes where the user picks. */
    fun saveReport(uri: Uri) {
        if (_state.value.reportBusy) return
        _state.update { it.copy(reportBusy = true, reportMessage = null) }
        viewModelScope.launch {
            val ok = runCatching {
                val report = deps.deviceReport.generate()
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(report.toByteArray()) }
                }
            }.isSuccess
            _state.update { it.copy(reportBusy = false, reportMessage = if (ok) R.string.report_saved else R.string.report_save_failed) }
        }
    }

    /**
     * Opens the GitHub form filled in with as much of the report as the link carries. When sections are
     * left out the whole report goes to the clipboard, and only once it really is there do the form's
     * field and the app say to paste it.
     */
    fun openIssue(bug: Boolean = false) {
        if (_state.value.reportBusy) return
        _state.update { it.copy(reportBusy = true, reportMessage = null) }
        viewModelScope.launch {
            val report = runCatching { deps.deviceReport.generate() }.getOrDefault("")
            val partial = deps.deviceReport.issueLink(report, bug, copied = false).leftOut.isNotEmpty()
            val copied = partial && report.isNotEmpty() && runCatching {
                getApplication<Application>().getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Pocket Nuts device report", report))
            }.isSuccess
            val url = deps.deviceReport.issueLink(report, bug, copied).url
            _state.update {
                it.copy(reportBusy = false, issueUrl = url, reportMessage = if (copied) R.string.report_in_clipboard else null)
            }
        }
    }

    fun issueShown() = _state.update { it.copy(issueUrl = null) }

    /** File name the export picker suggests. */
    val backupName: String get() = "pocket-nuts-${com.brumeh.pocketnuts.device.DeviceInfo.current().device}.json"

    fun exportSettings(uri: Uri) = backup {
        val opt = deps.optimizations
        val (warmTone, warmIntensity) = if (_state.value.backends.hasShell) opt.currentWarm() else opt.warmTone to opt.warmIntensity
        val file = SettingsFile(
            app = BuildConfig.VERSION_NAME,
            device = com.brumeh.pocketnuts.device.DeviceInfo.current().device,
            performance = deps.tdp.settings.value,
            pcGames = deps.tdp.pcGames.value.filterKeys { it in deps.tdp.settings.value.games },
            optimizations = OptimizationSettings(opt.wanted, opt.saturation, opt.blackLevel, opt.contrast, opt.reapplyAtBoot, warmTone, warmIntensity),
        )
        withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(SettingsBackup.encode(file).toByteArray()) }
        }
        BackupResult.Exported
    }

    /** Reads the file and asks ([HomeState.importAsk]): [replaceSettings] puts it in use, [dropImport] forgets it. */
    fun importSettings(uri: Uri) = backup {
        val from = cardLeft
        val text = withContext(Dispatchers.IO) {
            // A settings file is a few KB: anything far larger is not one.
            getApplication<Application>().contentResolver.openInputStream(uri)!!.use { input ->
                val buf = ByteArray(MAX_BACKUP_BYTES)
                var n = 0
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                String(buf, 0, n)
            }
        }
        when (val read = SettingsBackup.decode(text)) {
            SettingsBackup.Read.NotSettings -> BackupResult.NotSettings
            SettingsBackup.Read.TooNew -> BackupResult.TooNew
            is SettingsBackup.Read.Ok -> {
                if (cardLeft == from) _state.update { it.copy(importAsk = read.file) }
                null
            }
        }
    }

    fun dropImport() = _state.update { it.copy(importAsk = null) }

    /** How often the backup card was left: a file still being read then (a slow provider) asks nothing any more. */
    private var cardLeft = 0

    /** The backup card went away. Not at its first showing: a file picked before Android recreated the activity stays. */
    fun leaveImport() {
        cardLeft++
        dropImport()
    }

    fun replaceSettings() {
        val file = _state.value.importAsk ?: return
        dropImport()
        backup {
            val device = com.brumeh.pocketnuts.device.DeviceInfo.current().device
            val f = SettingsBackup.sanitize(file, device, OptimizationCatalog.items.map { it.id }.toSet(), deps.tdp.settings.value)
            deps.tdp.importSettings(f.performance, f.pcGames)
            val ctx = getApplication<Application>()
            if (f.performance.serviceNeeded) runCatching { TdpService.start(ctx) } else TdpService.stop(ctx)
            val o = f.optimizations
            val failed = if (_state.value.backends.hasShell) deps.optimizations.importSettings(o.wanted, o.saturation, o.blackLevel, o.contrast, o.reapplyAtBoot, o.warmTone, o.warmIntensity) else o.wanted.size
            refresh()
            BackupResult.Imported(otherModel = file.device != device, failedOptimizations = failed)
        }
    }

    /** [work]'s result is shown in the card; null shows none. */
    private fun backup(work: suspend () -> BackupResult?) {
        if (_state.value.backupBusy) return
        _state.update { it.copy(backupBusy = true, backupResult = null) }
        viewModelScope.launch {
            val result = runCatching { work() }.getOrDefault(BackupResult.Failed)
            _state.update { it.copy(backupBusy = false, backupResult = result) }
        }
    }

    private companion object {
        const val MAX_BACKUP_BYTES = 1_000_000
    }
}
