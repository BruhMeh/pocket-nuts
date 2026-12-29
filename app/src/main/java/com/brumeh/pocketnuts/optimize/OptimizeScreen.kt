package com.brumeh.pocketnuts.optimize

import com.brumeh.pocketnuts.ui.placeFocus
import com.brumeh.pocketnuts.ui.PageLoading
import com.brumeh.pocketnuts.ui.RingGap
import com.brumeh.pocketnuts.ui.Gap
import com.brumeh.pocketnuts.ui.WarnLine
import com.brumeh.pocketnuts.ui.FocusBand
import com.brumeh.pocketnuts.ui.LocalFocusBand
import com.brumeh.pocketnuts.ui.bandEnd
import com.brumeh.pocketnuts.ui.bandStart
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import com.brumeh.pocketnuts.ui.rememberConfirm
import com.brumeh.pocketnuts.ui.ConfirmTrigger
import com.brumeh.pocketnuts.ui.ConfirmBlock
import com.brumeh.pocketnuts.ui.StatusLine
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.brumeh.pocketnuts.ui.ButtonGroup
import com.brumeh.pocketnuts.ui.ChoiceChips
import com.brumeh.pocketnuts.ui.rowFocus
import com.brumeh.pocketnuts.ui.control
import com.brumeh.pocketnuts.ui.dpadSlider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import com.brumeh.pocketnuts.ui.LocalPageStart
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.runtime.setValue
import androidx.compose.material3.Slider
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.content.Intent
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.ui.SectionCard
import com.brumeh.pocketnuts.ui.topBarHeight
import com.brumeh.pocketnuts.ui.focusRing
import com.brumeh.pocketnuts.ui.startable
import com.brumeh.pocketnuts.ui.PaneEnd
import com.brumeh.pocketnuts.ui.BackArrow
import com.brumeh.pocketnuts.ui.dpadScrollKeys
import com.brumeh.pocketnuts.ui.dpadScrollPane
import com.brumeh.pocketnuts.ui.rememberDpadScroll
import com.brumeh.pocketnuts.ui.SwitchRow
import com.brumeh.pocketnuts.ui.theme.WarnColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptimizeScreen(onBack: () -> Unit, vm: OptimizeViewModel = viewModel()) = OptimizeContent(onBack, vm, fixes = false)

@Composable
fun FixesScreen(onBack: () -> Unit, vm: FixesViewModel = viewModel()) = OptimizeContent(onBack, vm, fixes = true)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptimizeContent(onBack: () -> Unit, vm: OptimizeViewModel, fixes: Boolean) {
    val s by vm.state.collectAsStateWithLifecycle()
    // As long as "Loading…" shows.
    PageLoading(!s.noAccess && !s.loadFailed && s.items.isEmpty() && (s.loading || !fixes))
    // The D-pad starts on Apply all, not on the top bar's refresh.
    val applyAll = remember { FocusRequester() }
    val pageStart = LocalPageStart.current
    val hasSummary = !s.noAccess && s.items.isNotEmpty()
    // Tweaks without fixes (DS, DMG) has no Apply all: its first control, not the top bar's refresh.
    val buttonsStart = remember { FocusRequester() }
    val volumeStart = remember { FocusRequester() }
    val displayStart = remember { FocusRequester() }
    val start = when {
        hasSummary -> applyAll
        !fixes || s.noAccess || s.loading -> null
        s.resendButtons -> buttonsStart
        s.volumeSteps -> volumeStart
        s.warmUsable -> displayStart
        else -> null
    }
    DisposableEffect(start) {
        pageStart.value = start
        onDispose { pageStart.value = null }
    }

    // Long jobs (AoT compile) die with the xsu client, so keep the screen on while they run.
    val view = LocalView.current
    DisposableEffect(s.maintenanceRunning) {
        view.keepScreenOn = s.maintenanceRunning != null
        onDispose { view.keepScreenOn = false }
    }

    val scroll = rememberDpadScroll()
    Scaffold(
        modifier = Modifier.dpadScrollKeys(scroll),
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight(),
                title = { Text(stringResource(if (fixes) R.string.tool_device else R.string.tool_optimize)) },
                navigationIcon = { BackArrow(onBack) },
                actions = {
                    if (s.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    IconButton(onClick = { if (!s.anyRunning) vm.load() }, modifier = Modifier.focusRing(inset = true)) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.refresh))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 900.dp)
                    .fillMaxWidth()
                    .dpadScrollPane(scroll).verticalScroll(scroll.state).padding(bottom = PaneEnd)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    s.noAccess -> Muted(stringResource(R.string.hero_access_none))
                    s.loadFailed && s.items.isEmpty() -> Muted(stringResource(R.string.opt_load_failed))
                    // The Device screen can have no fixes for this model, only the display card.
                    s.items.isEmpty() && (s.loading || !fixes) -> Muted(stringResource(R.string.loading))
                    else -> {
                        if (s.items.isNotEmpty()) SummaryCard(s, vm, fixes, applyAll)
                        OptSection.entries.forEach { section ->
                            val items = s.items.filter { it.item.section == section }
                            if (items.isNotEmpty()) SectionCard(stringResource(section.labelRes)) {
                                items.forEachIndexed { i, item ->
                                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                                    val row = remember(item.item.id) { FocusRequester() }
                                    ItemRow(
                                        item, busy = item.item.id in s.busy, failed = s.failedItem == item.item.id, enabled = !s.bulkRunning,
                                        pending = item.item.id in s.pending, row = row,
                                    ) { vm.toggle(item) }
                                    if (s.rowOffer(item.item.id)) RebootOffer(s, vm, line = null, back = row, scroll = true)
                                    s.guide?.takeIf { it.first == item.item }?.let { (it, turnOn) -> GuideSteps(it, turnOn, vm::dismissGuide) }
                                }
                            }
                        }
                        if (fixes && s.resendButtons) ButtonsCard(s, vm, buttonsStart)
                        if (fixes && s.volumeSteps) VolumeCard(s, vm, volumeStart)
                        if (fixes) DisplayCard(s, vm, displayStart)
                        // Below Display: at the top it was three lines to scroll past on every visit.
                        if (fixes && s.dualScreen) SectionCard(stringResource(R.string.ds_screens_title)) { Muted(stringResource(R.string.ds_screens_desc)) }
                        if (!fixes) MaintenanceCard(s, vm, scroll.state)
                    }
                }
            }
        }
    }

    // Back from Developer options (manual fixes) or anywhere else: re-read the device.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (!s.anyRunning && s.items.isNotEmpty()) vm.load() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.readVolumeService() }
    // Leaving the page, or the app, cancels a reboot still waiting.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.leave() }
    DisposableEffect(Unit) { onDispose { vm.leave() } }

}

@Composable
private fun Muted(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryCard(s: OptimizeUiState, vm: OptimizeViewModel, fixes: Boolean, applyAll: FocusRequester) {
    SectionCard(pluralStringResource(if (fixes) R.plurals.fix_summary else R.plurals.opt_summary, s.applicableCount, s.appliedCount, s.applicableCount)) {
        ButtonGroup {
            // Kept enabled while running (focus stays on them); a press then does nothing.
            Button(modifier = Modifier.control().weight(1f).startable(applyAll), onClick = { if (!s.anyRunning) vm.applyAll(true) }) { Text(stringResource(R.string.opt_apply_all)) }
            OutlinedButton(modifier = Modifier.control().weight(1f), onClick = { if (!s.anyRunning) vm.applyAll(false) }) { Text(stringResource(R.string.opt_undo_all)) }
        }
        // Undo all could not turn the display's matrix off; Tweaks says it on its Display card.
        if (!fixes && s.displayFailed) StatusLine(false, stringResource(R.string.disp_failed), small = true)
        if (s.rebootOffer) RebootOffer(s, vm, pluralStringResource(R.plurals.reboot_pending, s.pending.size, s.pending.size), back = applyAll, scroll = s.lastBulk)
        SwitchRow(s.reapplyAtBoot, vm::setReapplyAtBoot, modifier = Modifier.padding(top = RingGap - Gap)) {
            Text(stringResource(R.string.opt_reapply_boot))
            Text(
                stringResource(if (s.hasRoot) R.string.opt_reapply_boot_desc else R.string.opt_reapply_boot_no_root),
                style = MaterialTheme.typography.bodySmall,
                color = if (s.hasRoot) MaterialTheme.colorScheme.onSurfaceVariant else WarnColor,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemRow(state: ItemState, busy: Boolean, failed: Boolean, enabled: Boolean, pending: Boolean, row: FocusRequester, onToggle: () -> Unit) {
    val item = state.item
    val available = state.status != ItemStatus.UNAVAILABLE
    val checked = state.status == ItemStatus.APPLIED
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val info = remember { FocusRequester() }
    var onInfo by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(
        Modifier
            // Before the row's own focus: it also gets the keys of its info button.
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val dir = when (e.key) {
                    Key.DirectionRight -> FocusDirection.Right
                    Key.DirectionLeft -> FocusDirection.Left
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> return@onKeyEvent false
                }
                when (infoStep(dir, onInfo, rowFocusable = available, hasInfo = item.moreRes != null)) {
                    InfoStep.INFO -> runCatching { info.requestFocus() }.isSuccess
                    InfoStep.ROW -> runCatching { row.requestFocus() }.isSuccess
                    // Unhandled after all: Compose moves from the row, and the page's scroll rule still sees it.
                    InfoStep.ROW_THEN_MOVE -> runCatching { row.requestFocus() }.isSuccess && focus.moveFocus(dir)
                    InfoStep.NONE -> false
                }
            }
            .rowFocus()
            .focusRequester(row)
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(
                value = checked,
                // Not disabled while busy: a focused control that turns disabled loses the focus, and it
                // fell on the top bar's back arrow, where the next A left the page.
                enabled = available,
                role = Role.Switch,
                onValueChange = { if (!busy && enabled) onToggle() },
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(item.titleRes),
                style = MaterialTheme.typography.titleSmall,
                color = if (available) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // What the user gets, in full (at most two lines on the DMG); how it works behind the info button.
            Text(
                stringResource(item.descRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (expanded) item.moreRes?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // The switch already says on or off: only what needs attention gets a label.
            val partial = state.status == ItemStatus.PARTIAL
            // Blue only as a warning beforehand: once applied (and rebooted) it asks for nothing.
            val warnReboot = item.needsReboot && !checked && !pending
            if (partial || warnReboot || failed) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (partial) Badge(stringResource(R.string.opt_status_partial), WarnColor)
                    if (warnReboot) Badge(stringResource(R.string.opt_badge_reboot), MaterialTheme.colorScheme.secondary)
                    if (failed) Badge(stringResource(R.string.opt_badge_failed), MaterialTheme.colorScheme.error)
                }
            }
            if (pending) WarnLine(stringResource(R.string.reboot_row))
        }
        if (item.moreRes != null) IconButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.focusRing().focusRequester(info).onFocusChanged { onInfo = it.isFocused },
        ) {
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Outlined.Info,
                stringResource(if (expanded) R.string.opt_less else R.string.opt_more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.size(52.dp, 32.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Switch(checked = checked, onCheckedChange = null, enabled = available && enabled)
        }
    }
}

/**
 * Reboot, under the item changed last or in the top card after [line]. [scroll]: it appeared beside the control used. It only opens the question in place, Cancel
 * focused; Reboot now in it reboots (after the wait) and focus stays on Reboot. Shows only once the change ended,
 * and scrolls the page only when it is not whole on screen. Without access, how to reboot by hand instead, and
 * focus goes back to [back], the control it acted for.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RebootOffer(s: OptimizeUiState, vm: OptimizeViewModel, line: String?, back: FocusRequester, scroll: Boolean) {
    val ask = rememberConfirm()
    // The wait and its outcome show where Reboot now was chosen, not in the other place too.
    var asked by remember { mutableStateOf(false) }
    val bring = remember { BringIntoViewRequester() }
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val byHand = stringResource(R.string.reboot_by_hand)
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(bring), verticalArrangement = Arrangement.spacedBy(Gap)) {
        if (line != null && !ask.open) WarnLine(line)
        when {
            ask.open -> {
                val context = LocalContext.current
                val lock = remember { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true }
                val extra = when {
                    s.shizukuOnly && lock -> stringResource(R.string.reboot_note_both)
                    s.shizukuOnly -> stringResource(R.string.reboot_note_shizuku)
                    lock -> stringResource(R.string.reboot_note_pin)
                    else -> null
                }
                val detail = stringResource(R.string.reboot_detail) + (extra?.let { " $it" } ?: "")
                ConfirmBlock(ask, stringResource(R.string.reboot_ask), detail, stringResource(R.string.reboot_now)) {
                    // Reboot stays: focus goes back to it.
                    ask.refocus = true; asked = true; vm.reboot()
                }
            }
            asked && s.rebootByHand -> Text(byHand, style = small, color = muted)
            else -> {
                if (asked && s.rebootFailed) StatusLine(false, stringResource(R.string.reboot_failed) + "\n" + byHand, small = true)
                if (asked && s.rebooting) Text(stringResource(R.string.reboot_waiting), style = small, color = muted)
                ConfirmTrigger(ask, stringResource(R.string.reboot), enabled = true, Modifier.fillMaxWidth(), quiet = s.rebooting)
            }
        }
    }
    // Only the offer beside the control just used ([scroll]): the top card's, appearing in the same frame as a row's,
    // raced it and could take the page to the top (DMG). Opening its own question brings it into view anyway.
    LaunchedEffect(Unit) { if (scroll) bring.bringIntoView() }
    LaunchedEffect(asked && s.rebootByHand) { if (asked && s.rebootByHand) back.placeFocus() }
}

/** Where a D-pad key on an optimization row goes in place of Compose's search, which never enters a focused row. */
enum class InfoStep { INFO, ROW, ROW_THEN_MOVE, NONE }

/**
 * Right on the row reaches its info button; on the button, Left goes back to the row and Up/Down move
 * from the row, as if it had stayed there. Right on the button is left to the page, which moves only along
 * the row (nothing there: no move). A row that cannot take focus (unavailable) leaves its button to Compose.
 */
fun infoStep(dir: FocusDirection, onInfo: Boolean, rowFocusable: Boolean, hasInfo: Boolean): InfoStep = when {
    !hasInfo -> InfoStep.NONE
    !onInfo -> if (dir == FocusDirection.Right && rowFocusable) InfoStep.INFO else InfoStep.NONE
    !rowFocusable -> InfoStep.NONE
    dir == FocusDirection.Left -> InfoStep.ROW
    dir == FocusDirection.Right -> InfoStep.NONE
    else -> InfoStep.ROW_THEN_MOVE
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ButtonsCard(s: OptimizeUiState, vm: OptimizeViewModel, start: FocusRequester) {
    SectionCard(stringResource(R.string.btn_title)) {
        Text(stringResource(R.string.btn_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(modifier = Modifier.control().startable(start), onClick = vm::resendButtons) { Text(stringResource(R.string.btn_send)) }
        s.buttonsSent?.let { StatusLine(it, stringResource(if (it) R.string.btn_sent else R.string.btn_failed), small = true) }
    }
}

@Composable
private fun VolumeCard(s: OptimizeUiState, vm: OptimizeViewModel, start: FocusRequester) {
    SectionCard(stringResource(R.string.vol_title)) {
        Text(stringResource(R.string.vol_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.startable(start).focusGroup()) {
        ChoiceChips(
            listOf(0, 2, 3, 4).map { n -> n to if (n == 0) stringResource(R.string.vol_off) else stringResource(R.string.vol_steps, 15 * n) },
            if (s.fineVolume < 2) 0 else s.fineVolume,
            vm::setFineVolume,
        )
        }
        // Turned off in Android's settings: the chosen chip stays, and pressing it turns the service back on.
        if (s.fineVolume >= 2 && !s.volumeServiceOn) {
            WarnLine(stringResource(R.string.vol_service_off, stringResource(R.string.vol_service_label), 15 * s.fineVolume))
        }
    }
}

/**
 * A slider track that is all grey at the stock value and otherwise fills from the stock value to
 * the setting (from the centre for saturation and contrast), without step dots: full orange bars at
 * stock read as something already turned up.
 */
@Composable
private fun StockTrack(value: Float, range: ClosedFloatingPointRange<Float>, stock: Float) {
    val scheme = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        fun x(v: Float) = size.width * ((v - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
        val y = size.height / 2
        drawLine(scheme.outlineVariant, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
        if (value != stock) drawLine(scheme.primary, Offset(x(stock), y), Offset(x(value), y), size.height, StrokeCap.Round)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DisplayCard(s: OptimizeUiState, vm: OptimizeViewModel, start: FocusRequester) {
    SectionCard(stringResource(R.string.disp_title)) {
        // First: the one changed at night; the others are set once.
        WarmTone(s, vm, start)
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
        val root = s.hasRoot && !s.panelBlocked
        // "Back to stock" goes away once it has acted: focus goes back to the slider it reset, not to the top.
        val keys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
        val satSlider = remember { FocusRequester() }
        val blackSlider = remember { FocusRequester() }
        val contrastSlider = remember { FocusRequester() }
        fun reset(slider: FocusRequester, set: () -> Unit) { if (keys) slider.placeFocus(); set() }
        // Without root and Android's Night Light, the one line above the switch already says it.
        if (!root && s.warmUsable) WarnLine(stringResource(R.string.disp_needs_root))
        // Follows the finger; applied when it lets go.
        var v by remember(s.saturation) { mutableFloatStateOf(s.saturation) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.disp_saturation), Modifier.weight(1f))
            Text("%.2f×".format(v), fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = v,
            onValueChange = { v = (it * 20).roundToInt() / 20f },
            onValueChangeFinished = { vm.setSaturation(v) },
            valueRange = 0.5f..1.5f,
            steps = 19,
            track = { StockTrack(v, 0.5f..1.5f, stock = 1f) },
            enabled = root,
            modifier = Modifier.focusRing(12).focusRequester(satSlider).dpadSlider(v, 0.5f..1.5f, 0.05f) {
                v = (it * 20).roundToInt() / 20f
                vm.setSaturation(v)
            },
        )
        DescWithMore(R.string.disp_saturation_desc, R.string.disp_saturation_more)
        if (root && s.saturation != 1f) TextButton(onClick = { reset(satSlider) { vm.setSaturation(1f) } }, modifier = Modifier.padding(top = RingGap - Gap).control()) { Text(stringResource(R.string.disp_reset)) }

        var b by remember(s.blackLevel) { mutableFloatStateOf(s.blackLevel) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.disp_black_level), Modifier.weight(1f))
            Text("%.1f%%".format(b * 100), fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = b,
            onValueChange = { b = (it * 200).roundToInt() / 200f },
            onValueChangeFinished = { vm.setBlackLevel(b) },
            valueRange = 0f..BLACK_LEVEL_MAX,
            steps = 19,
            track = { StockTrack(b, 0f..BLACK_LEVEL_MAX, stock = 0f) },
            enabled = root,
            modifier = Modifier.focusRing(12).focusRequester(blackSlider).dpadSlider(b, 0f..BLACK_LEVEL_MAX, 0.005f) {
                b = (it * 200).roundToInt() / 200f
                vm.setBlackLevel(b)
            },
        )
        DescWithMore(R.string.disp_black_level_desc, s.blackLevelMore)
        if (root && s.blackLevel != 0f) TextButton(onClick = { reset(blackSlider) { vm.setBlackLevel(0f) } }, modifier = Modifier.padding(top = RingGap - Gap).control()) { Text(stringResource(R.string.disp_reset)) }

        var g by remember(s.contrast) { mutableFloatStateOf(s.contrast) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.disp_contrast), Modifier.weight(1f))
            Text("%.2f×".format(g), fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = g,
            onValueChange = { g = (it * 100).roundToInt() / 100f },
            onValueChangeFinished = { vm.setContrast(g) },
            valueRange = CONTRAST_MIN..CONTRAST_MAX,
            steps = 19,
            track = { StockTrack(g, CONTRAST_MIN..CONTRAST_MAX, stock = 1f) },
            enabled = root,
            modifier = Modifier.focusRing(12).focusRequester(contrastSlider).dpadSlider(g, CONTRAST_MIN..CONTRAST_MAX, 0.01f) {
                g = (it * 100).roundToInt() / 100f
                vm.setContrast(g)
            },
        )
        DescWithMore(R.string.disp_contrast_desc, R.string.disp_contrast_more)
        if (root && s.contrast != 1f) TextButton(onClick = { reset(contrastSlider) { vm.setContrast(1f) } }, modifier = Modifier.padding(top = RingGap - Gap).control()) { Text(stringResource(R.string.disp_reset)) }
        if (s.displayFailed && !s.panelBlocked) StatusLine(false, stringResource(R.string.disp_failed), small = true)
        if (root && !s.panelRoute && s.display?.colorOverride == true) WarnLine(stringResource(R.string.warm_inversion))
    }
}

/**
 * Drives Android's Night Light where the model has it (its schedule and tile keep working), else
 * Pocket Nuts' own tint in the root matrix.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WarmTone(s: OptimizeUiState, vm: OptimizeViewModel, start: FocusRequester) {
    val usable = s.warmUsable
    // One reason for the whole card: all its controls share the matrix this display service takes.
    if (!usable) WarnLine(stringResource(if (s.panelBlocked) R.string.disp_unknown_firmware else R.string.warm_needs_root))
    // Stays enabled during the fade: a focused control that turns disabled drops the focus.
    SwitchRow(
        checked = s.warmTone,
        onCheckedChange = { vm.setWarm(it) },
        enabled = usable,
        modifier = if (usable) Modifier.startable(start) else Modifier,
        busy = s.warmFading,
    ) {
        Text(stringResource(R.string.warm_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.warm_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (usable && s.warmTone) {
        if (!s.warmIntensitySettable) WarnLine(stringResource(R.string.warm_intensity_needs_root))
        var p by remember(s.warmIntensity) { mutableFloatStateOf(s.warmIntensity.toFloat()) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.warm_intensity), Modifier.weight(1f))
            Text("%d %%".format(p.roundToInt()), fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = p,
            onValueChange = { p = it.roundToInt().toFloat() },
            onValueChangeFinished = { vm.setWarm(true, p.roundToInt()) },
            valueRange = 0f..100f,
            enabled = !s.warmFading && s.warmIntensitySettable,
            track = { WarmTrack() },
            modifier = Modifier.focusRing(12).dpadSlider(p, 0f..100f, 5f) {
                p = it.roundToInt().toFloat()
                vm.setWarm(true, p.roundToInt())
            },
        )
    }
    if (!usable) return
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (!s.systemNightLight) {
        Text(stringResource(R.string.warm_own), style = small, color = muted)
        return
    }
    Text(stringResource(R.string.warm_system), style = small, color = muted)
    val context = LocalContext.current
    val d = s.display
    val schedule = when (d?.autoMode) {
        1 -> {
            // Ms since midnight, shown in the user's 12/24 h format.
            val fmt = android.text.format.DateFormat.getTimeFormat(context).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            stringResource(R.string.warm_schedule_custom, fmt.format(java.util.Date(d.startMs.toLong())), fmt.format(java.util.Date(d.endMs.toLong())))
        }
        2 -> stringResource(R.string.warm_schedule_sun)
        else -> stringResource(R.string.warm_schedule_none)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.warm_schedule), style = MaterialTheme.typography.titleSmall)
            Text(schedule, style = small, color = muted)
        }
        OutlinedButton(
            onClick = { runCatching { context.startActivity(Intent(ACTION_NIGHT_DISPLAY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
            modifier = Modifier.control(),
        ) { Text(stringResource(R.string.warm_open_system)) }
    }
}

/** `Settings.ACTION_NIGHT_DISPLAY_SETTINGS`. */
private const val ACTION_NIGHT_DISPLAY = "android.settings.NIGHT_DISPLAY_SETTINGS"

/** The intensity track shows the colour it makes, from 0 % to 100 %, instead of the accent. */
@Composable
private fun WarmTrack() {
    val brush = androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFFFDAB8), Color(0xFFFFB875)))
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val y = size.height / 2
        drawLine(brush, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
    }
}

/** A slider's short line with its longer text behind the info button, as on the optimization rows. */
@Composable
private fun DescWithMore(desc: Int, more: Int) {
    var expanded by remember { mutableStateOf(false) }
    // Its info button sits 16 dp under the slider.
    Row(Modifier.padding(top = RingGap - Gap), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(desc), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(onClick = { expanded = !expanded }, modifier = Modifier.focusRing()) {
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Outlined.Info,
                stringResource(if (expanded) R.string.opt_less else R.string.opt_more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (expanded) Text(stringResource(more), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** How to do a fix by hand when the app cannot (Developer options), in place under its row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuideSteps(item: OptimizationItem, turnOn: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val open = remember { FocusRequester() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (turnOn) item.manualStepsOnRes else item.manualStepsOffRes)?.let { WarnLine(stringResource(it)) }
        ButtonGroup {
            Button(modifier = Modifier.control().weight(1f).focusRequester(open), onClick = {
                onDone()
                item.manualSettingsAction?.let { action ->
                    // No NEW_TASK: it would join an existing Settings task, and Back would walk
                    // that task's history instead of returning here (seen on the PAM).
                    runCatching { context.startActivity(Intent(action)) }
                }
            }) { Text(stringResource(R.string.fix_open_dev_options)) }
            OutlinedButton(onClick = onDone, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.cancel)) }
        }
    }
    LaunchedEffect(item) { open.placeFocus() }
}

@Composable
private fun MaintenanceCard(s: OptimizeUiState, vm: OptimizeViewModel, scroll: ScrollState) {
    // The control with the ring leaves as a run starts or ends, and Android focuses the page's first one in its place
    // for a moment: the scroll to that one is stopped, or it would go on with the ring already placed here.
    // Not by touch, where no control takes the ring and the scroll is the finger's.
    // At the highest priority: when that first one also starts its card, a second scroll brings the card's title in a
    // frame later, and at the same priority it interrupted the stop, so this ended before the ring was placed.
    val input = LocalInputModeManager.current
    suspend fun FocusRequester.takeRing() {
        withFrameNanos { }
        if (input.inputMode == InputMode.Keyboard) scroll.stopScroll(MutatePriority.PreventUserInput)
        placeFocus()
    }
    // The action started with the ring on it: its Run button takes the ring back when the work ends, unless the ring
    // was moved off Cancel meanwhile.
    var back by remember { mutableStateOf<MaintenanceAction?>(null) }
    SectionCard(stringResource(R.string.opt_section_maintenance)) {
        val running = s.maintenanceRunning
        if (running != null) {
            val p = s.maintenanceProgress
            Text(stringResource(running.titleRes), style = MaterialTheme.typography.titleSmall)
            if (p != null && p.total > 1) {
                LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.maint_progress, p.done, p.total, p.current.orEmpty()),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            WarnLine(stringResource(R.string.maint_keep_open))
            // The Run button that had the focus is gone: focus goes to Cancel, not to the top bar.
            val cancel = remember { FocusRequester() }
            val onCancel = remember { booleanArrayOf(false) }
            OutlinedButton(modifier = Modifier.control().focusRequester(cancel).onFocusChanged {
                if (it.isFocused) back = running else if (onCancel[0] && vm.state.value.maintenanceRunning != null) back = null
                onCancel[0] = it.isFocused
            }, onClick = vm::cancelMaintenance) { Text(stringResource(R.string.cancel)) }
            LaunchedEffect(running) { cancel.takeRing() }
            return@SectionCard
        }
        // The last run's outcome, until the section is left.
        DisposableEffect(Unit) { onDispose { vm.dismissMaintenanceResult() } }
        val clear = rememberConfirm()
        MaintenanceAction.entries.forEachIndexed { i, action ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            val result = s.maintenanceResult?.takeIf { it.first == action }?.second
            // The Run button brings its result into view with it.
            val band = remember { FocusBand(everyControl = true) }
            val run = remember { FocusRequester() }
            Row(Modifier.bandStart(band).fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(action.titleRes), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(action.descRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                CompositionLocalProvider(LocalFocusBand provides if (result != null) band else LocalFocusBand.current) {
                    // Clearing caches has no way back; the others only cost time.
                    if (action != MaintenanceAction.TRIM_CACHES) {
                        OutlinedButton(modifier = Modifier.control().focusRequester(run), onClick = { back = action; vm.runMaintenance(action) }, enabled = !s.anyRunning) {
                            Text(stringResource(R.string.maint_run))
                        }
                    } else if (!clear.open) ConfirmTrigger(clear, stringResource(R.string.maint_run), enabled = !s.anyRunning, Modifier.focusRequester(run))
                }
            }
            LaunchedEffect(back, s.maintenanceResult) {
                if (back == action && vm.state.value.maintenanceRunning == null) {
                    run.takeRing()
                    back = null
                }
            }
            if (result != null) {
                val outcome = when {
                    result.failed.isNotEmpty() -> stringResource(R.string.result_failures, result.ok, result.failed.size)
                    // One command, not a count of apps.
                    action != MaintenanceAction.COMPILE_SPEED -> stringResource(R.string.maint_done)
                    else -> stringResource(R.string.result_ok, result.ok)
                }
                // In view with the button: the outcome and the first error. Ten of them are taller than a small screen.
                Column(Modifier.bandEnd(band), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusLine(result.failed.isEmpty(), "${stringResource(action.titleRes)}: $outcome", small = true)
                    result.failed.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
                result.failed.drop(1).take(9).forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
            if (action == MaintenanceAction.TRIM_CACHES && clear.open) {
                ConfirmBlock(
                    clear,
                    stringResource(R.string.maint_caches_ask),
                    stringResource(R.string.maint_caches_desc),
                    stringResource(R.string.maint_caches_action),
                ) { back = action; vm.runMaintenance(action) }
            }
        }
    }
}
