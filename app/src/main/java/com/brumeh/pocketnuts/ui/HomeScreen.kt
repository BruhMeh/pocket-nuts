@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.brumeh.pocketnuts.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.brumeh.pocketnuts.BuildConfig
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.tdp.ChargeIssue
import com.brumeh.pocketnuts.tdp.TdpSettings
import com.brumeh.pocketnuts.Screen
import com.brumeh.pocketnuts.device.CpuPolicy
import com.brumeh.pocketnuts.device.GpuInfo
import com.brumeh.pocketnuts.shell.ShizukuState
import com.brumeh.pocketnuts.ui.theme.HeroTint
import com.brumeh.pocketnuts.ui.theme.NoFocusFill
import androidx.compose.runtime.CompositionLocalProvider
import com.brumeh.pocketnuts.ui.theme.OkColor
import com.brumeh.pocketnuts.ui.theme.WarnColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (Screen) -> Unit, back: Screen? = null, vm: HomeViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val setup by vm.shizukuSetup.collectAsStateWithLifecycle()
    // The page's first focus (homeStart): the access guide without access, else a tile ([back]: the one that opened the section B left). Home opens unscrolled (DS: the hero was cut).
    val start = remember { FocusRequester() }
    // A card that went with its own A (reboot prepared, Shizuku granted) took the ring with it: back to the start, as a placing.
    var startAgain by remember { mutableStateOf(false) }
    LaunchedEffect(startAgain) { if (startAgain) { start.focusWhenThere(); startAgain = false } }
    // Until the device is read, the tiles and the access card (where the start is) are not final.
    PageLoading(!state.backends.checked)
    val pageStart = LocalPageStart.current
    DisposableEffect(start) {
        pageStart.value = start
        onDispose { if (pageStart.value === start) pageStart.value = null }
    }

    val context = LocalContext.current
    LaunchedEffect(state.reportIntent) {
        state.reportIntent?.let { intent ->
            runCatching { context.startActivity(Intent.createChooser(intent, null)) }
            vm.reportShown()
        }
    }

    // Back from the system installer, Shizuku or Settings: re-read what is available.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    val scroll = rememberDpadScroll()
    Scaffold(
        modifier = Modifier.dpadScrollKeys(scroll),
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight(),
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    if (state.loading) {
                        CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    }
                    IconButton(onClick = { vm.refresh(force = true) }, modifier = Modifier.focusRing(inset = true)) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            val tdp by vm.tdpSettings.collectAsStateWithLifecycle()
            // Three tiles a row on the Pocket S, two on near-square screens.
            val columns = if (maxWidth >= 700.dp) 3 else 2
            Column(
                Modifier
                    .widthIn(max = 900.dp)
                    .fillMaxWidth()
                    .dpadScrollPane(scroll).verticalScroll(scroll.state).padding(bottom = PaneEnd)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val saver = rememberReportSaver(vm)
                // Each place's own actions, so the result note shows where the user is when they come back.
                fun actions(help: Boolean) = SendActions(
                    { vm.reportFrom(help); vm.shareReport() }, { vm.reportFrom(help); saver() }, { vm.reportFrom(help); vm.openIssue() },
                )
                val send = actions(help = true)
                DeviceHero(state, actions(help = false))
                ReportStatus(state, vm)
                val update by vm.update.collectAsStateWithLifecycle()
                UpdateCard(update, onInstall = vm::installUpdate)
                // The hero already says which access works; the card is only for setting it up
                // (also after a reboot, when Shizuku has stopped).
                // Shizuku without root runs now: prepare the restart after the next reboot.
                val rebootCard = state.backends.shizuku == ShizukuState.READY && !state.backends.hasRoot && !state.rebootReady
                if (rebootCard) {
                    SectionCard(stringResource(R.string.reboot_title)) {
                        Muted(stringResource(R.string.reboot_desc))
                        Button(modifier = Modifier.control().ringOnLeave { startAgain = true }, onClick = vm::prepareForReboots) { Text(stringResource(R.string.reboot_prepare)) }
                    }
                }
                // Pocket MICRO 2: AYANEO's root works, but FPS and reports need Shizuku too.
                val agentdNeedsShizuku = state.backends.agentd && state.backends.shizuku != ShizukuState.READY
                val backendsCard = state.backends.checked && (!state.backends.hasShell || agentdNeedsShizuku)
                if (backendsCard) {
                    BackendsCard(state, start, onGrantShizuku = vm::requestShizukuPermission, onGuide = { onOpen(Screen.SETUP) }, onGranted = { startAgain = true }) {
                        ShizukuSetup(state, setup, vm, start, onStarted = { startAgain = true })
                    }
                }
                var backup by rememberSaveable { mutableStateOf(false) }
                var startFocused by remember { mutableStateOf(false) }
                // The first tile row fits on every screen: with it focused, Home shows from the top (a cold start
                // on the DS left the hero half scrolled away). Again when the page's height changes meanwhile: a card
                // above the tiles that shows while the device is read pushed the focused tile down, the pane followed
                // it, and when the card went the tile was left cut at the top (first start after an install or update).
                // Not with a card between the hero and the tiles (the access card on the MICRO 2 without Shizuku): the
                // tile is then not near the top, and the top left it off screen.
                val cardsAbove = update != UpdateState.None || rebootCard || backendsCard
                var scrollTop by remember { mutableStateOf(false) }
                LaunchedEffect(startFocused, scrollTop, scroll.state.maxValue) { if (startFocused && scrollTop) scroll.state.animateScrollTo(0) }
                ToolTiles(
                    state, tdp, columns = columns, cardsAbove = cardsAbove, start = start, onOpen = onOpen, back = back, backupOpen = backup,
                    onStartFocused = { startFocused = it }, onScrollTop = { scrollTop = it },
                ) { backup = !backup }
                if (backup) BackupCard(state, vm)
                HelpCard(state, vm, send)
                AboutCard()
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

/** Opens the GitHub form when one is ready, and under the hero the result of an action started there. */
@Composable
internal fun ReportStatus(state: HomeState, vm: HomeViewModel) {
    val context = LocalContext.current
    LaunchedEffect(state.issueUrl) {
        state.issueUrl?.let { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } }
        vm.issueShown()
    }
    if (!state.reportInHelp) ReportNote(state)
}

/**
 * The last report action's result, kept until the next one: after Report on GitHub the user comes back
 * from the browser to where they tapped, so it shows there (the note says the report is on the clipboard).
 */
@Composable
private fun ReportNote(state: HomeState) {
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
        val ask = rememberConfirm()
        val back = remember { booleanArrayOf(false) }
        LaunchedEffect(state.importAsk) { if (state.importAsk != null) ask.ask() }
        // Cancelled, or the card left with the question open: the file is forgotten.
        LaunchedEffect(ask.open) { if (!ask.open) vm.dropImport() }
        DisposableEffect(Unit) { onDispose { vm.leaveImport() } }
        if (ask.open) {
            ConfirmBlock(ask, stringResource(R.string.backup_replace_ask), stringResource(R.string.backup_replace_detail), stringResource(R.string.backup_replace)) {
                ask.refocus = true
                vm.replaceSettings()
            }
            return@SectionCard
        }
        // Closed either way, the ring goes back to Import, also while the file is put in use.
        if (ask.refocus) { ask.refocus = false; back[0] = true }
        val exportRing = busyRing(state.backupBusy)
        val importRing = busyRing(state.backupBusy, back)
        ButtonGroup {
            OutlinedButton(modifier = Modifier.control().weight(1f).then(exportRing.modifier), onClick = { if (!state.backupBusy) export.launch(vm.backupName) }, enabled = exportRing.enabled) {
                Text(stringResource(R.string.backup_export))
            }
            OutlinedButton(modifier = Modifier.control().weight(1f).then(importRing.modifier), onClick = { if (!state.backupBusy) import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, enabled = importRing.enabled) {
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
        val installRing = busyRing(busy)
        ButtonGroup {
            Button(modifier = Modifier.control().weight(1f).then(installRing.modifier), onClick = onInstall, enabled = installRing.enabled) { Text(stringResource(R.string.update_install)) }
            OutlinedButton(modifier = Modifier.control().weight(1f), onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page))) }
            }) { Text(stringResource(R.string.update_notes)) }
        }
    }
}

/**
 * Most handhelds held sideways are at most 480 dp tall, where the 64 dp bar took a seventh of
 * the screen and the side rail already names it: 48 dp there, still room for 48 dp icon buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun topBarHeight() =
    if (LocalConfiguration.current.screenHeightDp < 520) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight

/** The card every screen groups its content in. Its first control brings the title into view with it. */
@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    val band = remember { FocusBand(everyControl = false) }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.bandStart(band), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            CompositionLocalProvider(LocalFocusBand provides band, content = content)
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
    modifier: Modifier = Modifier,
    /** Shows a progress ring in place of the switch, keeping the row (and its focus) in place. */
    busy: Boolean = false,
    label: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier
            .rowFocus()
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), content = label)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(52.dp, 32.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

/** The three ways to send the device report (share, save as a file, open on GitHub). */
private class SendActions(val share: () -> Unit, val save: () -> Unit, val github: () -> Unit)

/** The device first, so it is plain whether Pocket Nuts knows this model: one row, no links. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceHero(state: HomeState, send: SendActions) {
    val p = state.profile
    val b = state.backends
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Row(
            Modifier
                .background(Brush.horizontalGradient(listOf(HeroTint, MaterialTheme.colorScheme.surfaceContainer)))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Under 520 dp tall (DMG, MICRO 2) the drawing made the hero three rows tall and pushed the tiles down.
            if (LocalConfiguration.current.screenHeightDp >= 520) DeviceDrawing(p, Modifier.size(width = 96.dp, height = 70.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(p?.name ?: state.info.model, style = MaterialTheme.typography.headlineSmall)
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
                if (b.checked && b.agentdStopped) WarnLine(stringResource(R.string.agentd_stopped))
                // An unknown model: the report is what adds it. One tap opens the GitHub form filled in;
                // sharing or saving the file stays second.
                if (p == null) {
                    Muted(stringResource(R.string.share_report_hint))
                    val issueRing = busyRing(state.reportBusy)
                    Button(onClick = send.github, enabled = issueRing.enabled, modifier = Modifier.control().then(issueRing.modifier)) { Text(stringResource(R.string.open_issue)) }
                    SendReport(state, send, github = false)
                }
            }
        }
    }
}

/**
 * Send device report: the button, then in place where to send it ([github]: GitHub among them). Any of them or B closes
 * them and the ring goes back to the button, as a placing: their focused button left and nothing else asked for it (a
 * second A opened a Home tile). The choices come into view together: opened near the page's end, their last ones
 * were below it. While the report is made the disabled button keeps it ([busyRing]).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun SendReport(state: HomeState, send: SendActions, modifier: Modifier = Modifier, github: Boolean = true) {
    var asking by remember { mutableStateOf(false) }
    val back = remember { booleanArrayOf(false) }
    // The page takes the ring before the focused choice leaves ([RingHold]); the button takes it from there.
    fun close() { RingHold.take(); asking = false; back[0] = true; FocusPlaced.now() }
    if (!asking) {
        val ring = busyRing(state.reportBusy, back)
        OutlinedButton(onClick = { if (!state.reportBusy) { RingHold.take(); asking = true } }, enabled = ring.enabled, modifier = modifier.control().then(ring.modifier)) { Text(stringResource(R.string.send_report)) }
        return
    }
    androidx.activity.compose.BackHandler { close() }
    val first = remember { FocusRequester() }
    val choices = remember { BringIntoViewRequester() }
    Box(Modifier.bringIntoViewRequester(choices)) { ButtonGroup {
        OutlinedButton(onClick = { close(); send.share() }, enabled = !state.reportBusy, modifier = Modifier.control().weight(1f).focusRequester(first)) { Text(stringResource(R.string.share_report)) }
        OutlinedButton(onClick = { close(); send.save() }, enabled = !state.reportBusy, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.save_report)) }
        if (github) OutlinedButton(onClick = { close(); send.github() }, enabled = !state.reportBusy, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.open_issue)) }
        OutlinedButton(onClick = { close() }, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.cancel)) }
    } }
    LaunchedEffect(Unit) { first.placeFocus(); withFrameNanos { }; choices.bringIntoView() }
}

/** Report a bug and Send device report, the links the hero carried on every visit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HelpCard(state: HomeState, vm: HomeViewModel, send: SendActions) {
    SectionCard(stringResource(R.string.help_title)) {
        val bugRing = busyRing(state.reportBusy)
        ButtonGroup {
            OutlinedButton(onClick = { if (!state.reportBusy) { vm.reportFrom(true); vm.openIssue(bug = true) } }, enabled = bugRing.enabled, modifier = Modifier.control().weight(1f).then(bugRing.modifier)) {
                Text(stringResource(R.string.report_bug))
            }
            SendReport(state, send, Modifier.weight(1f))
        }
        if (state.reportBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        if (state.reportInHelp) ReportNote(state)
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
    start: FocusRequester,
    onGrantShizuku: () -> Unit,
    onGuide: () -> Unit,
    onGranted: () -> Unit,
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
        val roots = @Composable {
            StatusLine(b.xsu, stringResource(R.string.xsu_status, if (b.xsu) available else unavailable))
            if (b.agentd) StatusLine(true, stringResource(R.string.agentd_status, available))
            if (!b.xsu && !b.agentd) StatusLine(b.root, stringResource(R.string.root_status, if (b.root) available else unavailable))
        }
        val stopped = b.shizukuStopped
        // Starting it is all that is left to do: the ways to do that come first.
        if (!stopped) roots()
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
            Button(modifier = Modifier.control().ringOnLeave(onGranted), onClick = onGrantShizuku) { Text(stringResource(R.string.grant_shizuku)) }
        }
        setup()
        // 16 dp under the Install Shizuku button when that is above it.
        // Without access it is the page's primary control and its first focus (homeStart), unless Shizuku only has to be
        // started: then the button that does it is ([ShizukuSetup]).
        if (stopped) {
            OutlinedButton(modifier = Modifier.padding(top = RingGap - Gap).control(), onClick = onGuide) { Text(stringResource(R.string.access_guide)) }
            roots()
            return@SectionCard
        }
        if (!b.hasShell) Button(modifier = Modifier.padding(top = RingGap - Gap).control().startable(start), onClick = onGuide) { Text(stringResource(R.string.access_guide)) }
        val summary = when {
            b.hasRoot -> R.string.access_full
            b.hasShell -> R.string.access_shell
            else -> R.string.access_none
        }
        Text(stringResource(summary), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Installed, and all that is missing for access is to start it. */
private val com.brumeh.pocketnuts.shell.BackendsStatus.shizukuStopped get() = !hasShell && shizuku == ShizukuState.NOT_RUNNING

/**
 * Install and start Shizuku from the app. Shown when Shizuku is needed (no root backend), or when
 * it is installed but stopped and root can start it. While it only has to be started, the button that helps most is
 * the page's first focus ([start]) and the one filled button; [onStarted]: it, or
 * Install Shizuku, left with the ring on it.
 */
@Composable
private fun ShizukuSetup(state: HomeState, setup: ShizukuSetupState, vm: HomeViewModel, start: FocusRequester, onStarted: () -> Unit) {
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
            val ring = busyRing(busy)
            Button(modifier = Modifier.control().then(ring.modifier).ringOnLeave(onStarted), onClick = { if (!busy) vm.installShizuku() }, enabled = ring.enabled) { Text(stringResource(R.string.shizuku_install)) }
        }
        ShizukuState.NOT_RUNNING -> {
            // Not with AYANEO's root daemon: plain Shizuku is all it needs there, and a Shizuku started
            // through it runs in the daemon's SELinux domain, which SurfaceFlinger may not write to.
            if (b.hasRoot && !b.agentd) {
                val ring = busyRing(busy)
                Button(modifier = Modifier.control().then(ring.modifier), onClick = { if (!busy) vm.startShizukuWithRoot() }, enabled = ring.enabled) {
                    Text(stringResource(R.string.shizuku_start_root))
                }
            } else {
                val stopped = b.shizukuStopped
                val wireless = vm.canStartWirelessDebugging
                val first = if (stopped) Modifier.startable(start).ringOnLeave(onStarted) else Modifier
                if (wireless) {
                    Button(modifier = Modifier.control().then(first), onClick = vm::startWirelessDebugging) { Text(stringResource(R.string.reboot_start)) }
                    Muted(stringResource(R.string.reboot_start_hint))
                }
                Muted(stringResource(R.string.shizuku_start_hint))
                vm.shizukuAdbCommand?.let { cmd ->
                    Text(cmd, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                ButtonGroup {
                    if (stopped && wireless) OutlinedButton(modifier = Modifier.control().weight(1f), onClick = vm::openShizuku) { Text(stringResource(R.string.shizuku_open)) }
                    else Button(modifier = Modifier.control().weight(1f).then(if (wireless) Modifier else first), onClick = vm::openShizuku) { Text(stringResource(R.string.shizuku_open)) }
                    vm.shizukuAdbCommand?.let { cmd ->
                        OutlinedButton(modifier = Modifier.control().weight(1f), onClick = { clipboard.setText(AnnotatedString(cmd)) }) {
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

/** How far a tool's job is done, as the icon at its tile's right edge. */
internal enum class Mark { DONE, PARTLY, OFF, NONE }

private class Tool(val icon: ImageVector, val title: String, val state: String, val mark: Mark, val onClick: (() -> Unit)?, val opens: Screen? = null)

internal fun mark(done: Int?, total: Int?) = when {
    done == null || total == null || total == 0 -> Mark.NONE
    done >= total -> Mark.DONE
    done > 0 -> Mark.PARTLY
    else -> Mark.OFF
}

/** On is only "done" while the limit works. Charging that did not come back matters with the limit off too. */
internal fun chargeMark(enabled: Boolean, issue: ChargeIssue?) = when {
    issue == ChargeIssue.NOT_RESUMED -> Mark.PARTLY
    !enabled || issue == ChargeIssue.NO_ACCESS || issue == ChargeIssue.UNSUPPORTED -> Mark.OFF
    issue != null -> Mark.PARTLY
    else -> Mark.DONE
}

/** The tools as equal-height tiles: name, state line, state icon. A tool without access is disabled with its reason. */
@Composable
private fun ToolTiles(
    state: HomeState, tdp: TdpSettings, columns: Int, cardsAbove: Boolean, start: FocusRequester, onOpen: (Screen) -> Unit, back: Screen?,
    backupOpen: Boolean, onStartFocused: (Boolean) -> Unit, onScrollTop: (Boolean) -> Unit, onBackup: () -> Unit,
) {
    val t = state.tools
    val charge = tdp.charge
    val fixes = t.fixesTotal ?: state.profile?.fixes.orEmpty().size
    val tools = listOf(
        Tool(
            Icons.Default.DeleteSweep,
            stringResource(R.string.tool_debloat),
            when {
                state.debloatCount == null -> stringResource(R.string.tool_debloat_none)
                t.debloatRemoved != null -> stringResource(R.string.tool_debloat_status, t.debloatRemoved, state.debloatCount)
                else -> stringResource(R.string.tool_debloat_sub, state.debloatCount)
            },
            mark(t.debloatRemoved, state.debloatCount),
            if (state.canDebloat) ({ onOpen(Screen.DEBLOAT) }) else null,
            Screen.DEBLOAT,
        ),
        Tool(
            Icons.Default.Speed,
            stringResource(R.string.tool_optimize),
            if (t.optApplied != null && t.optTotal != null) stringResource(R.string.tool_optimize_status, t.optApplied, t.optTotal)
            else stringResource(R.string.tool_optimize_sub),
            mark(t.optApplied, t.optTotal),
            if (state.canOptimize) ({ onOpen(Screen.OPTIMIZE) }) else null,
            Screen.OPTIMIZE,
        ),
        Tool(
            Icons.Default.Tune,
            stringResource(R.string.tool_performance),
            when {
                state.backends.checked && !state.canPerformance -> stringResource(R.string.tool_performance_no_root)
                tdp.enabled -> pluralStringResource(R.plurals.tool_performance_on, tdp.games.size, tdp.games.size)
                else -> pluralStringResource(R.plurals.tool_performance_off, tdp.games.size, tdp.games.size)
            },
            if (!state.canPerformance) Mark.NONE else if (tdp.enabled) Mark.DONE else Mark.OFF,
            if (state.canPerformance) ({ onOpen(Screen.PERFORMANCE) }) else null,
            Screen.PERFORMANCE,
        ),
        Tool(
            Icons.Default.BatteryChargingFull,
            stringResource(R.string.tool_battery),
            when {
                state.chargeIssue == ChargeIssue.NOT_RESUMED -> stringResource(R.string.charge_not_resumed_title)
                state.chargeIssue == ChargeIssue.UNSUPPORTED -> stringResource(R.string.tool_battery_unsupported)
                !charge.enabled -> stringResource(R.string.tool_battery_off)
                state.chargeIssue == ChargeIssue.NO_ACCESS -> stringResource(R.string.tool_battery_no_access)
                state.chargeIssue == ChargeIssue.NOT_HELD -> stringResource(R.string.charge_not_held_title)
                charge.bypass -> stringResource(R.string.tool_battery_bypass, charge.limit)
                else -> stringResource(R.string.tool_battery_on, charge.limit)
            },
            chargeMark(charge.enabled, state.chargeIssue),
            if (state.canBattery) ({ onOpen(Screen.BATTERY) }) else null,
            Screen.BATTERY,
        ),
        Tool(
            Icons.Default.Build,
            stringResource(R.string.tool_device),
            when {
                fixes == 0 && state.backends.hasRoot -> stringResource(R.string.tool_device_display)
                fixes == 0 && state.profile?.volumeSteps == true -> stringResource(R.string.tool_device_volume)
                fixes == 0 -> stringResource(R.string.tool_fixes_none)
                t.fixesApplied != null -> stringResource(R.string.tool_fixes_status, t.fixesApplied, fixes)
                else -> stringResource(R.string.tool_fixes_count, fixes)
            },
            mark(t.fixesApplied, fixes),
            if (state.canDevice) ({ onOpen(Screen.DEVICE) }) else null,
            Screen.DEVICE,
        ),
        Tool(Icons.Default.Save, stringResource(R.string.backup_title), stringResource(R.string.backup_short), Mark.NONE, onBackup),
    ).map {
        // Without any access that is what every closed tool lacks first; a preset that does not exist and charging that
        // did not come back are said all the same. Not known until access is checked.
        val own = (it.opens == Screen.DEBLOAT && state.debloatCount == null) || (it.opens == Screen.BATTERY && state.chargeIssue == ChargeIssue.NOT_RESUMED)
        if (!state.backends.checked || state.backends.hasShell || it.onClick != null || own) it else Tool(it.icon, it.title, stringResource(R.string.hero_access_none), Mark.NONE, null, it.opens)
    }
    val choice = homeStart(state.backends.hasShell, tools.map { it.onClick != null }, columns, cardsAbove, tools.indexOfFirst { it.opens != null && it.opens == back }.takeIf { it >= 0 })
    val first = choice.tile?.let { tools[it] }
    // Read again on each change (a card above the tiles going away), not only when the tile's focus changes.
    SideEffect { onScrollTop(choice.scrollTop) }
    Column(verticalArrangement = Arrangement.spacedBy(RingGap)) {
        tools.chunked(columns).forEach { row ->
            CardRow(row, columns) { tool, m ->
                val tm = if (tool === first) m.startable(start).onFocusChanged {
                    onStartFocused(it.isFocused)
                    if (BuildConfig.DEBUG && it.isFocused) android.util.Log.d("NutsKeys", "home start focused at=${android.os.SystemClock.uptimeMillis()}")
                } else m
                ToolTile(tool, tm, selected = tool.onClick == onBackup && backupOpen)
            }
        }
    }
}

/** Home's first focus: [tile], an index into the tools, or null for the access card's button; [scrollTop] keeps Home at its top while it has focus. */
internal data class HomeStart(val tile: Int?, val scrollTop: Boolean)

/**
 * Without access the page's primary control is in the access card above the tiles (the guide to
 * set it up, or the way to start a stopped Shizuku), not the one tile that still opens (Settings backup, the last). With access, the first tile
 * that opens; Home is held at its top for it only when it is near the top: in the first row, with no
 * card ([cardsAbove]: update, reboot, access) between the hero and the tiles. [back]: the tile that opened
 * the section B came back from, while it still opens.
 */
internal fun homeStart(hasShell: Boolean, opens: List<Boolean>, columns: Int, cardsAbove: Boolean = false, back: Int? = null): HomeStart {
    if (!hasShell) return HomeStart(null, false)
    val i = back?.takeIf { opens.getOrNull(it) == true } ?: opens.indexOfFirst { it }
    return if (i < 0) HomeStart(null, false) else HomeStart(i, i < columns && !cardsAbove)
}

@Composable
private fun ToolTile(tool: Tool, modifier: Modifier, selected: Boolean) {
    val enabled = tool.onClick != null
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Closed: dimmed as in the side menu, but for the line that says why.
    val name = if (enabled) MaterialTheme.colorScheme.onSurface else muted.copy(alpha = 0.38f)
    NoFocusFill { Row(
        modifier
            .focusRing(16)
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(enabled = enabled) { tool.onClick?.invoke() }
            .heightIn(min = 56.dp)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(tool.icon, null, tint = name)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(tool.title, style = MaterialTheme.typography.titleSmall, color = name)
            Text(tool.state, style = MaterialTheme.typography.bodySmall, color = muted)
        }
        when (tool.mark) {
            Mark.DONE -> Icon(Icons.Default.CheckCircle, null, tint = OkColor, modifier = Modifier.size(20.dp))
            Mark.PARTLY -> Icon(Icons.Default.Contrast, null, tint = muted, modifier = Modifier.size(20.dp))
            Mark.OFF -> Icon(Icons.Outlined.Circle, null, tint = muted, modifier = Modifier.size(20.dp))
            Mark.NONE -> Unit
        }
    } }
}


@Composable
fun StatusLine(ok: Boolean?, text: String, small: Boolean = false) {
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
                Text(stringResource(R.string.about_family), style = MaterialTheme.typography.bodySmall)
            }
        }
        // The other two apps of the set, opened like the source link.
        ButtonGroup {
            for ((name, url) in listOf("Pocket Bolts" to R.string.bolts_url, "Pocket Hinge" to R.string.hinge_url)) {
                val link = stringResource(url)
                OutlinedButton(modifier = Modifier.control().weight(1f), onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                }) { Text(name) }
            }
        }
        Text(
            stringResource(R.string.about_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(modifier = Modifier.control(), onClick = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repo))) }
        }) { Text(stringResource(R.string.about_source)) }
    }
}
