package com.brumeh.pocketnuts.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.brumeh.pocketnuts.shell.ShizukuSetupState
import com.brumeh.pocketnuts.update.UpdateState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.LaunchedEffect
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.brumeh.pocketnuts.BuildConfig
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.tdp.TdpSettings
import com.brumeh.pocketnuts.Screen
import com.brumeh.pocketnuts.device.CpuPolicy
import com.brumeh.pocketnuts.device.GpuInfo
import com.brumeh.pocketnuts.shell.ShizukuState
import com.brumeh.pocketnuts.ui.theme.HeroTint
import com.brumeh.pocketnuts.ui.theme.OkColor
import com.brumeh.pocketnuts.ui.theme.WarnColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (Screen) -> Unit, vm: HomeViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val setup by vm.shizukuSetup.collectAsStateWithLifecycle()

    val context = LocalContext.current
    LaunchedEffect(state.reportIntent) {
        state.reportIntent?.let { intent ->
            runCatching { context.startActivity(Intent.createChooser(intent, null)) }
            vm.reportShown()
        }
    }

    // Back from the system installer, Shizuku or Settings: re-read what is available.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight(),
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    if (state.loading) {
                        CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    }
                    IconButton(onClick = { vm.refresh(force = true) }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            val twoColumns = maxWidth >= 840.dp
            val tdp by vm.tdpSettings.collectAsStateWithLifecycle()
            Column(
                Modifier
                    .widthIn(max = if (twoColumns) 1200.dp else 760.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DeviceHero(state, onShareReport = vm::shareReport, onSaveReport = rememberReportSaver(vm), onOpenIssue = { vm.openIssue() }, onReportBug = { vm.openIssue(bug = true) })
                ReportStatus(state, vm)
                val update by vm.update.collectAsStateWithLifecycle()
                UpdateCard(update, onInstall = vm::installUpdate)
                // The hero already says which access works; the card is only for setting it up
                // (also after a reboot, when Shizuku has stopped).
                val access: @Composable () -> Unit = {
                    // Shizuku without root runs now: prepare the restart after the next reboot.
                    if (state.backends.shizuku == ShizukuState.READY && !state.backends.hasRoot && !state.rebootReady) {
                        SectionCard(stringResource(R.string.reboot_title)) {
                            Muted(stringResource(R.string.reboot_desc))
                            Button(modifier = Modifier.focusRing(), onClick = vm::prepareForReboots) { Text(stringResource(R.string.reboot_prepare)) }
                        }
                    }
                    // Pocket MICRO 2: AYANEO's root works, but FPS and reports need Shizuku too.
                    val agentdNeedsShizuku = state.backends.agentd && state.backends.shizuku != ShizukuState.READY
                    if (state.backends.checked && (!state.backends.hasShell || agentdNeedsShizuku)) {
                        BackendsCard(state, onGrantShizuku = vm::requestShizukuPermission, onGuide = { onOpen(Screen.SETUP) }) {
                            ShizukuSetup(state, setup, vm)
                        }
                    }
                }
                val tools: @Composable () -> Unit = { ToolsCard(state, tdp, onOpen) }
                if (twoColumns) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            access()
                            tools()
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            HardwareCard(state)
                            BackupCard(state, vm)
                            AboutCard()
                        }
                    }
                } else {
                    access()
                    tools()
                    HardwareCard(state)
                    BackupCard(state, vm)
                    AboutCard()
                }
            }
        }
    }
}

/** Opens the file picker for the device report: a fresh device may have no app to share it with. */
@Composable
internal fun rememberReportSaver(vm: HomeViewModel): () -> Unit {
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri -> uri?.let(vm::saveReport) }
    return { launcher.launch(vm.reportName) }
}

/** The last report action's result, and opening the GitHub form when one is ready. */
@Composable
internal fun ReportStatus(state: HomeState, vm: HomeViewModel) {
    val context = LocalContext.current
    LaunchedEffect(state.issueUrl) {
        state.issueUrl?.let { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } }
        vm.issueShown()
    }
    val msg = state.reportMessage ?: return
    Text(
        stringResource(msg),
        style = MaterialTheme.typography.bodySmall,
        color = if (msg == R.string.report_save_failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Settings to a file and back: for a factory reset, a new device, or sharing profiles. */
@Composable
private fun BackupCard(state: HomeState, vm: HomeViewModel) {
    val export = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(vm::exportSettings) }
    val import = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importSettings) }
    SectionCard(stringResource(R.string.backup_title)) {
        Text(stringResource(R.string.backup_desc), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.focusRing(), onClick = { export.launch(vm.backupName) }, enabled = !state.backupBusy) {
                Text(stringResource(R.string.backup_export))
            }
            OutlinedButton(modifier = Modifier.focusRing(), onClick = { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, enabled = !state.backupBusy) {
                Text(stringResource(R.string.backup_import))
            }
        }
        val r = state.backupResult ?: return@SectionCard
        val text = when (r) {
            BackupResult.Exported -> stringResource(R.string.backup_exported)
            is BackupResult.Imported -> listOfNotNull(
                stringResource(R.string.backup_imported),
                stringResource(R.string.backup_imported_other).takeIf { r.otherModel },
                stringResource(R.string.backup_opt_failed, r.failedOptimizations).takeIf { r.failedOptimizations > 0 },
            ).joinToString(" ")
            BackupResult.NotSettings -> stringResource(R.string.backup_not_settings)
            BackupResult.TooNew -> stringResource(R.string.backup_too_new)
            BackupResult.Failed -> stringResource(R.string.backup_failed)
        }
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

/** A newer Pocket Nuts on GitHub: one tap downloads it and installs it in place. */
@Composable
private fun UpdateCard(update: UpdateState, onInstall: () -> Unit) {
    val release = when (update) {
        UpdateState.None -> return
        is UpdateState.Available -> update.release
        is UpdateState.Downloading -> update.release
        is UpdateState.Installing -> update.release
        is UpdateState.Failed -> update.release
    }
    val context = LocalContext.current
    SectionCard(stringResource(R.string.update_title, release.version)) {
        when (update) {
            is UpdateState.Downloading -> {
                val p = update.progress
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Muted(stringResource(R.string.update_downloading))
            }
            is UpdateState.Installing -> Muted(stringResource(R.string.update_installing))
            is UpdateState.Failed -> Text(
                when {
                    update.offline -> stringResource(R.string.ob_s1_offline)
                    update.rejected -> stringResource(R.string.update_rejected)
                    else -> stringResource(R.string.update_failed, update.reason)
                },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            else -> Muted(stringResource(R.string.update_desc, BuildConfig.VERSION_NAME))
        }
        val busy = update is UpdateState.Downloading || update is UpdateState.Installing
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(modifier = Modifier.focusRing(), onClick = onInstall, enabled = !busy) { Text(stringResource(R.string.update_install)) }
            OutlinedButton(modifier = Modifier.focusRing(), onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page))) }
            }) { Text(stringResource(R.string.update_notes)) }
        }
    }
}

/**
 * Most handhelds held sideways are under 480 dp tall, where the 64 dp bar took a sixth of the
 * screen and the side rail already names it: 48 dp there, still room for 48 dp icon buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun topBarHeight() =
    if (LocalConfiguration.current.screenHeightDp < 480) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight

/** The card every screen groups its content in. */
@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

/**
 * A switch and its label as one control: the whole row toggles, takes the D-pad focus and is read
 * with its label. A bare Switch beside a Text was a small unlabeled target.
 */
@Composable
fun SwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    label: @Composable ColumnScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), content = label)
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** The device first, so it is plain whether Pocket Nuts knows this model. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceHero(state: HomeState, onShareReport: () -> Unit, onSaveReport: () -> Unit, onOpenIssue: () -> Unit, onReportBug: () -> Unit) {
    val p = state.profile
    val b = state.backends
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Row(
            Modifier
                .background(Brush.horizontalGradient(listOf(HeroTint, MaterialTheme.colorScheme.surfaceContainer)))
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            DeviceDrawing(p, Modifier.size(width = 120.dp, height = 88.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.hero_label).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(p?.name ?: state.info.model, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (p != null) {
                        Chip(stringResource(R.string.hero_recognized), OkColor, Icons.Default.CheckCircle)
                    } else {
                        Chip(
                            stringResource(if (state.info.isAyaneoFamily) R.string.hero_unknown else R.string.device_not_ayaneo),
                            WarnColor,
                            Icons.Default.Warning,
                        )
                    }
                    if (b.checked) {
                        Chip(
                            stringResource(
                                when {
                                    b.hasRoot -> R.string.hero_access_root
                                    b.hasShell && p?.clocksViaAyaneoMode == true -> R.string.hero_access_shizuku_cpu
                                    b.hasShell -> R.string.hero_access_shizuku
                                    else -> R.string.hero_access_none
                                },
                            ),
                            if (b.hasShell) MaterialTheme.colorScheme.onSurfaceVariant else WarnColor,
                        )
                    }
                    Chip("${state.info.soc} · Android ${state.info.androidRelease}", MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (b.checked && b.agentdStopped) Text(stringResource(R.string.agentd_stopped), style = MaterialTheme.typography.bodySmall, color = WarnColor)
                if (p == null) Muted(stringResource(R.string.share_report_hint))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.Center) {
                    TextButton(onClick = onShareReport, enabled = !state.reportBusy, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.share_report))
                    }
                    TextButton(onClick = onSaveReport, enabled = !state.reportBusy, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.save_report))
                    }
                    TextButton(onClick = onOpenIssue, enabled = !state.reportBusy, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.open_issue))
                    }
                    TextButton(onClick = onReportBug, enabled = !state.reportBusy, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.report_bug))
                    }
                    if (state.reportBusy) CircularProgressIndicator(Modifier.align(Alignment.CenterVertically).size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, color: Color, icon: ImageVector? = null) {
    Row(
        Modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon?.let { Icon(it, null, tint = color, modifier = Modifier.size(16.dp)) }
        // A step under the buttons (labelLarge): at 16 sp the status chips wrapped beside the drawing.
        Text(text, style = MaterialTheme.typography.labelMedium, color = color)
    }
}


@Composable
private fun BackendsCard(
    state: HomeState,
    onGrantShizuku: () -> Unit,
    onGuide: () -> Unit,
    setup: @Composable () -> Unit,
) {
    val b = state.backends
    SectionCard(stringResource(R.string.section_access)) {
        if (!b.checked) {
            Text(stringResource(R.string.checking), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val available = stringResource(R.string.available)
        val unavailable = stringResource(R.string.unavailable)
        StatusLine(b.xsu, stringResource(R.string.xsu_status, if (b.xsu) available else unavailable))
        if (b.agentd) StatusLine(true, stringResource(R.string.agentd_status, available))
        if (!b.xsu && !b.agentd) StatusLine(b.root, stringResource(R.string.root_status, if (b.root) available else unavailable))
        StatusLine(
            when (b.shizuku) {
                ShizukuState.READY -> true
                ShizukuState.NOT_INSTALLED -> false
                else -> null
            },
            stringResource(R.string.shizuku_status, stringResource(b.shizuku.labelRes)),
        )
        // With root (xsu/su) the app never uses Shizuku, so do not ask for it. AYANEO's root daemon
        // cuts output at 1 KB: FPS, sessions and reports need Shizuku next to it.
        if (b.agentd && b.shizuku != ShizukuState.READY) Muted(stringResource(R.string.shizuku_for_agentd))
        if (b.shizuku == ShizukuState.NO_PERMISSION && (!b.hasRoot || b.agentd)) {
            Button(modifier = Modifier.focusRing(), onClick = onGrantShizuku) { Text(stringResource(R.string.grant_shizuku)) }
        }
        setup()
        if (!b.hasShell) Button(modifier = Modifier.focusRing(), onClick = onGuide) { Text(stringResource(R.string.access_guide)) }
        val summary = when {
            b.hasRoot -> R.string.access_full
            b.hasShell -> R.string.access_shell
            else -> R.string.access_none
        }
        Text(stringResource(summary), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Install and start Shizuku from the app. Shown when Shizuku is needed (no root backend), or when
 * it is installed but stopped and root can start it.
 */
@Composable
private fun ShizukuSetup(state: HomeState, setup: ShizukuSetupState, vm: HomeViewModel) {
    val b = state.backends
    if (!b.checked) return
    val clipboard = LocalClipboardManager.current
    val busy = setup is ShizukuSetupState.Downloading || setup is ShizukuSetupState.Installing ||
        setup is ShizukuSetupState.Starting
    when (setup) {
        is ShizukuSetupState.Downloading -> {
            val p = setup.progress
            if (p != null) {
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                Muted(stringResource(R.string.shizuku_downloading, (p * 100).toInt()))
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Muted(stringResource(R.string.shizuku_downloading_indeterminate))
            }
        }
        ShizukuSetupState.Installing -> Muted(stringResource(R.string.shizuku_installing))
        ShizukuSetupState.Starting -> Muted(stringResource(R.string.shizuku_starting))
        ShizukuSetupState.WaitingForUser ->
            if (b.shizuku == ShizukuState.NOT_INSTALLED) Muted(stringResource(R.string.shizuku_waiting_user))
        is ShizukuSetupState.Failed -> Text(
            if (setup.offline) stringResource(R.string.ob_s1_offline) else stringResource(R.string.shizuku_failed, setup.reason),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        ShizukuSetupState.Idle -> Unit
    }
    when (b.shizuku) {
        ShizukuState.NOT_INSTALLED -> if (!b.hasRoot || b.agentd) {
            Muted(stringResource(R.string.shizuku_install_desc))
            Button(modifier = Modifier.focusRing(), onClick = vm::installShizuku, enabled = !busy) { Text(stringResource(R.string.shizuku_install)) }
        }
        ShizukuState.NOT_RUNNING -> {
            // Not with AYANEO's root daemon: plain Shizuku is all it needs there, and a Shizuku started
            // through it runs in the daemon's SELinux domain, which SurfaceFlinger may not write to.
            if (b.hasRoot && !b.agentd) {
                Button(modifier = Modifier.focusRing(), onClick = vm::startShizukuWithRoot, enabled = !busy) {
                    Text(stringResource(R.string.shizuku_start_root))
                }
            } else {
                if (vm.canStartWirelessDebugging) {
                    Button(modifier = Modifier.focusRing(), onClick = vm::startWirelessDebugging) { Text(stringResource(R.string.reboot_start)) }
                    Muted(stringResource(R.string.reboot_start_hint))
                }
                Muted(stringResource(R.string.shizuku_start_hint))
                vm.shizukuAdbCommand?.let { cmd ->
                    Text(cmd, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(modifier = Modifier.focusRing(), onClick = vm::openShizuku) { Text(stringResource(R.string.shizuku_open)) }
                    vm.shizukuAdbCommand?.let { cmd ->
                        OutlinedButton(modifier = Modifier.focusRing(), onClick = { clipboard.setText(AnnotatedString(cmd)) }) {
                            Text(stringResource(R.string.shizuku_copy_cmd))
                        }
                    }
                }
                Muted(stringResource(R.string.shizuku_reboot_hint))
            }
        }
        else -> Unit
    }
}

@Composable
private fun Muted(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

@Composable
private fun ToolsCard(state: HomeState, tdp: TdpSettings, onOpen: (Screen) -> Unit) {
    val t = state.tools
    val clockControl = tdp.enabled
    val gameProfiles = tdp.games.size
    SectionCard(stringResource(R.string.section_tools)) {
        ToolRow(
            Icons.Default.DeleteSweep,
            stringResource(R.string.tool_debloat),
            when {
                state.debloatCount == null -> stringResource(R.string.tool_debloat_none)
                t.debloatRemoved != null -> stringResource(R.string.tool_debloat_status, t.debloatRemoved, state.debloatCount)
                else -> stringResource(R.string.tool_debloat_sub, state.debloatCount)
            },
            onClick = if (state.canDebloat) {
                { onOpen(Screen.DEBLOAT) }
            } else null,
        )
        ToolRow(
            Icons.Default.Speed,
            stringResource(R.string.tool_optimize),
            if (t.optApplied != null && t.optTotal != null) stringResource(R.string.tool_optimize_status, t.optApplied, t.optTotal)
            else stringResource(R.string.tool_optimize_sub),
            onClick = if (state.canOptimize) {
                { onOpen(Screen.OPTIMIZE) }
            } else null,
        )
        ToolRow(
            Icons.Default.Tune,
            stringResource(R.string.tool_performance),
            when {
                !state.canPerformance -> stringResource(R.string.tool_performance_no_root)
                clockControl -> stringResource(R.string.tool_performance_on, gameProfiles)
                else -> stringResource(R.string.tool_performance_off, gameProfiles)
            },
            onClick = if (state.canPerformance) {
                { onOpen(Screen.PERFORMANCE) }
            } else null,
        )
        val charge = tdp.charge
        ToolRow(
            Icons.Default.BatteryChargingFull,
            stringResource(R.string.tool_battery),
            when {
                !charge.enabled -> stringResource(R.string.tool_battery_off)
                charge.bypass -> stringResource(R.string.tool_battery_bypass, charge.limit)
                else -> stringResource(R.string.tool_battery_on, charge.limit)
            },
            onClick = if (state.canBattery) {
                { onOpen(Screen.BATTERY) }
            } else null,
        )
        val fixes = state.profile?.fixes.orEmpty()
        ToolRow(
            Icons.Default.Build,
            stringResource(R.string.tool_device),
            when {
                fixes.isEmpty() && state.backends.hasRoot -> stringResource(R.string.tool_device_display)
                fixes.isEmpty() && state.profile?.volumeSteps == true -> stringResource(R.string.tool_device_volume)
                fixes.isEmpty() -> stringResource(R.string.tool_fixes_none)
                t.fixesApplied != null -> stringResource(R.string.tool_fixes_status, t.fixesApplied, fixes.size)
                else -> stringResource(R.string.tool_fixes_count, fixes.size)
            },
            onClick = if (state.canDevice) {
                { onOpen(Screen.DEVICE) }
            } else null,
        )
    }
}

/** A null [onClick] renders the row disabled (and not focusable). */
@Composable
private fun ToolRow(icon: ImageVector, title: String, subtitle: String, onClick: (() -> Unit)?) {
    val enabled = onClick != null
    val focus = remember { MutableInteractionSource() }
    val focused by focus.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            // Played with a D-pad: the focused row needs more than the default faint overlay.
            .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, interactionSource = focus, indication = LocalIndication.current) { onClick?.invoke() }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (enabled) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
    }
}

@Composable
private fun HardwareCard(state: HomeState) {
    SectionCard(stringResource(R.string.section_hw)) {
        val hw = state.hardware
        when {
            !state.backends.hasRoot && state.backends.checked ->
                Text(stringResource(R.string.hw_needs_root), color = MaterialTheme.colorScheme.onSurfaceVariant)
            hw == null ->
                Text(
                    stringResource(if (state.loading) R.string.loading else R.string.hw_failed),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            else -> {
                hw.cpu.forEach { CpuRow(it) }
                hw.gpu?.let { GpuRow(it) }
                if (hw.cpu.any { it.isCapped } || hw.gpu?.isCapped == true) {
                    // Same size as the clock lines it explains.
                    StatusLine(null, stringResource(R.string.hw_caps_active), small = true)
                }
            }
        }
    }
}

@Composable
private fun CpuRow(p: CpuPolicy) {
    val cores = if (p.cpus.size > 1) "${p.cpus.first()}-${p.cpus.last()}" else p.cpus.joinToString()
    Text(
        stringResource(R.string.cpu_line, cores, mhz(p.hwMax), p.curMax?.let { mhz(it) } ?: "?", p.governor),
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        color = if (p.isCapped) WarnColor else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun GpuRow(g: GpuInfo) {
    val top = g.frequencies.firstOrNull()?.let { "${it / 1_000_000} MHz" } ?: "?"
    val cap = g.maxClock?.let { "${it / 1_000_000} MHz" } ?: "?"
    Text(
        stringResource(
            R.string.gpu_line,
            g.model,
            top,
            cap,
            g.capLevel?.toString() ?: "?",
            (g.frequencies.size - 1).coerceAtLeast(0),
        ),
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        color = if (g.isCapped) WarnColor else MaterialTheme.colorScheme.onSurface,
    )
}

private fun mhz(khz: Int) = "${khz / 1000} MHz"

@Composable
private fun StatusLine(ok: Boolean?, text: String, small: Boolean = false) {
    val (icon, tint) = when (ok) {
        true -> Icons.Default.CheckCircle to OkColor
        false -> Icons.Default.Cancel to MaterialTheme.colorScheme.error
        null -> Icons.Default.Warning to WarnColor
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(if (small) 16.dp else 18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = if (small) MaterialTheme.typography.bodySmall else LocalTextStyle.current)
    }
}

@Composable
private fun AboutCard() {
    val context = LocalContext.current
    val repo = stringResource(R.string.repo_url)
    SectionCard(stringResource(R.string.section_about)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)),
            )
            Column {
                Text(
                    stringResource(R.string.about_name_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(stringResource(R.string.about_expansion), style = MaterialTheme.typography.bodySmall)
                Text(
                    stringResource(R.string.about_slogan),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            stringResource(R.string.about_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(modifier = Modifier.focusRing(), onClick = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repo))) }
        }) { Text(stringResource(R.string.about_source)) }
    }
}
