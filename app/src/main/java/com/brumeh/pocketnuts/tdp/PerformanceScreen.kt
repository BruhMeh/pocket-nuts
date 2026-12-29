package com.brumeh.pocketnuts.tdp

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import com.brumeh.pocketnuts.ui.placeFocus
import com.brumeh.pocketnuts.ui.PageLoading
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Switch
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.ui.LocalPageStart
import kotlinx.coroutines.launch
import com.brumeh.pocketnuts.ui.WarnLine
import com.brumeh.pocketnuts.ui.ConfirmBlock
import com.brumeh.pocketnuts.ui.ConfirmTrigger
import com.brumeh.pocketnuts.ui.rememberConfirm
import com.brumeh.pocketnuts.ui.Gap
import com.brumeh.pocketnuts.ui.RingGap
import com.brumeh.pocketnuts.ui.ButtonGroup
import com.brumeh.pocketnuts.ui.WithWidest
import com.brumeh.pocketnuts.ui.sideBySide
import androidx.compose.ui.platform.LocalDensity
import com.brumeh.pocketnuts.ui.AppChip
import com.brumeh.pocketnuts.ui.ChoiceChips
import com.brumeh.pocketnuts.ui.control
import com.brumeh.pocketnuts.ui.focusRing
import com.brumeh.pocketnuts.ui.startable
import com.brumeh.pocketnuts.ui.PaneEnd
import com.brumeh.pocketnuts.ui.BackArrow
import com.brumeh.pocketnuts.ui.dpadScrollKeys
import com.brumeh.pocketnuts.ui.Arrival
import com.brumeh.pocketnuts.ui.neighbourAfterRemoval
import com.brumeh.pocketnuts.ui.focusWhenThere
import com.brumeh.pocketnuts.ui.dpadScrollPane
import com.brumeh.pocketnuts.ui.rememberDpadScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.SliderDefaults
import com.brumeh.pocketnuts.ui.dpadSlider
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.brumeh.pocketnuts.ui.theme.OkColor
import com.brumeh.pocketnuts.ui.theme.NoFocusFill
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.device.CpuPolicy
import com.brumeh.pocketnuts.device.GpuInfo
import com.brumeh.pocketnuts.ui.SectionCard
import com.brumeh.pocketnuts.ui.StatusLine
import com.brumeh.pocketnuts.ui.topBarHeight
import com.brumeh.pocketnuts.ui.SwitchRow
import com.brumeh.pocketnuts.ui.theme.WarnColor
import kotlin.math.roundToInt

/** What the right pane shows: a profile (null = Default), the game picker, or one of the parts every game shares. */
internal sealed interface PerfItem {
    data class Profile(val key: String?) : PerfItem
    data object AddGame : PerfItem
    data object Overlay : PerfItem
    data object Live : PerfItem
    data object Rec : PerfItem
}

/** As a string, so the picked item survives rotation (rememberSaveable). */
internal fun PerfItem.code(): String = when (this) {
    is PerfItem.Profile -> "p:" + (key ?: "")
    PerfItem.AddGame -> "add"
    PerfItem.Overlay -> "overlay"
    PerfItem.Live -> "live"
    PerfItem.Rec -> "rec"
}

internal fun perfItem(code: String): PerfItem = when {
    code.startsWith("p:") -> PerfItem.Profile(code.removePrefix("p:").ifEmpty { null })
    code == "add" -> PerfItem.AddGame
    code == "overlay" -> PerfItem.Overlay
    code == "live" -> PerfItem.Live
    else -> PerfItem.Rec
}

/**
 * Master-detail, the rule both apps use: the profiles and the parts every game shares listed on
 * the left, the picked one on the right. Focus starts on the profile in use; A on a list item moves
 * focus into its pane, and Left from the pane returns to that item. Portrait: the list is the page,
 * A opens an item as its own page, B goes back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerformanceScreen(onBack: () -> Unit, vm: PerformanceViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    PageLoading(s.loading)
    LifecycleResumeEffect(Unit) {
        vm.startLive()
        vm.refreshOverlayAllowed()
        vm.loadSessions()
        onPauseOrDispose { vm.stopLive() }
    }
    val context = LocalContext.current
    LaunchedEffect(s.shareIntent) {
        s.shareIntent?.let { intent ->
            runCatching { context.startActivity(Intent.createChooser(intent, null)) }
            vm.shareShown()
        }
    }
    val inUse = s.runtime.activeProfile?.takeIf { s.runtime.running && it in s.settings.games }
    var picked by rememberSaveable { mutableStateOf(PerfItem.Profile(inUse).code()) }
    val item = perfItem(picked)
    // The profile edited by the view model follows the picked item.
    LaunchedEffect(picked) { (item as? PerfItem.Profile)?.let { vm.edit(it.key) } }

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight(),
                title = {
                    Column {
                        Text(stringResource(R.string.tool_performance))
                        if (!s.settings.enabled && !s.noRoot && !s.loading) {
                            Text(stringResource(R.string.tdp_control_off_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                navigationIcon = { BackArrow(onBack) },
                actions = { if (!s.noRoot && !s.loading) ClockSwitch(s, vm) },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val hw = s.hw
            when {
                s.loading -> Box(Modifier.padding(16.dp)) { Muted(stringResource(R.string.loading)) }
                s.noRoot || hw == null -> Box(Modifier.padding(16.dp)) { Muted(stringResource(R.string.tdp_no_root)) }
                else -> {
                    val tiles = remember { mutableMapOf<String, FocusRequester>() }
                    fun tile(code: String) = tiles.getOrPut(code) { FocusRequester() }
                    val enter = remember { FocusRequester() }
                    val scope = rememberCoroutineScope()
                    // A with the D-pad on a list item goes on into the pane, at its top: the pane's first control, not the
                    // one nearest the item's line. A tap only picks the item. Entered as a page arrives: a first control
                    // already whole on screen leaves the pane at its top (the focus margin scrolled the heading away, S2 Pro).
                    val enterPane = { Arrival.start(); scope.launch { enter.focusWhenThere() }; Unit }
                    val pane: @Composable (Modifier) -> Unit = { m ->
                        DetailPane(s, vm, hw, item, back = tile(picked), tile = ::tile, enter = enter, alone = maxWidth < maxHeight, modifier = m) { picked = it.code() }
                    }
                    if (maxWidth < maxHeight) {
                        var open by rememberSaveable { mutableStateOf(false) }
                        if (open) {
                            // Back to the item it was opened from, not to the profile in use.
                            BackHandler { open = false; scope.launch { tile(picked).focusWhenThere() } }
                            pane(Modifier.fillMaxSize())
                        } else {
                            MasterList(s, vm, picked, ::tile, start = PerfItem.Profile(inUse).code(), Modifier.fillMaxSize(), enterPane) {
                                picked = it
                                open = true
                            }
                        }
                    } else {
                        val listWidth = if (maxWidth >= 760.dp) 236.dp else 176.dp
                        // B in the pane goes back to its list item; from the list, B leaves the page.
                        var inPane by remember { mutableStateOf(false) }
                        BackHandler(enabled = inPane) { runCatching { tile(picked).requestFocus() } }
                        Row(Modifier.fillMaxSize()) {
                            MasterList(s, vm, picked, ::tile, start = PerfItem.Profile(inUse).code(), Modifier.width(listWidth).fillMaxHeight(), enterPane) { picked = it }
                            pane(Modifier.weight(1f).fillMaxHeight().onFocusChanged { inPane = it.hasFocus })
                        }
                    }
                }
            }
        }
    }
}

/** Clock control on the title line: the switch for every profile at once. */
@Composable
private fun ClockSwitch(s: PerformanceUiState, vm: PerformanceViewModel) {
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Row(
        Modifier
            .focusRing(24, inset = true)
            .heightIn(min = 48.dp)
            .toggleable(s.settings.enabled, role = Role.Switch) { on ->
                // Without it the service still runs, but its notification is hidden.
                if (on && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                vm.setEnabled(on)
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.tdp_control_title), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(12.dp))
        Switch(checked = s.settings.enabled, onCheckedChange = null)
    }
}

/** The left list: Default and each game profile, Add game, then what every game shares. */
@Composable
private fun MasterList(
    s: PerformanceUiState,
    vm: PerformanceViewModel,
    picked: String,
    tile: (String) -> FocusRequester,
    start: String,
    modifier: Modifier,
    enterPane: () -> Unit,
    onPick: (String) -> Unit,
) {
    // The page's first D-pad stop is the profile in use.
    val pageStart = LocalPageStart.current
    val first = tile(start)
    DisposableEffect(first) {
        pageStart.value = first
        onDispose { if (pageStart.value === first) pageStart.value = null }
    }
    val running = s.runtime.running
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(bottom = PaneEnd).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        profileOrder(s).forEach { key ->
            val code = PerfItem.Profile(key).code()
            val caps = s.settings.games[key] ?: s.settings.default
            val preset = vm.presetOf(s, caps)?.let { stringResource(presetLabel(it)) } ?: stringResource(R.string.tdp_preset_custom)
            val fan = caps.fan.takeIf { s.fanSupported && it != FanMode.AYANEO }?.let { "${stringResource(R.string.ov_fan)} ${stringResource(fanLabel(it))}" }
            ListTile(
                title = key?.let { s.labels[it] ?: it } ?: stringResource(R.string.tdp_default),
                summary = profileSummary(preset, caps.autoFps, fan),
                selected = picked == code,
                inUse = running && s.runtime.activeProfile == key,
                requester = tile(code),
                enterPane = enterPane,
            ) { onPick(code) }
        }
        ListTile(stringResource(R.string.tdp_add_game), null, picked == PerfItem.AddGame.code(), false, tile(PerfItem.AddGame.code()), enterPane) { onPick(PerfItem.AddGame.code()) }
        Text(
            stringResource(R.string.tdp_on_every_game).uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
        )
        val landscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
        val spot = s.settings.overlaySpot(landscape, vm.dualScreen)
        val where = if (spot.dx != 0f || spot.dy != 0f) stringResource(R.string.ov_custom_spot) else stringResource(anchorName(spot.anchor))
        val size = s.settings.overlayScale.takeIf { it != OverlaySize.DEFAULT }?.let { " · " + stringResource(R.string.ov_size_value, it) } ?: ""
        ListTile(
            stringResource(R.string.ov_title),
            stringResource(overlayLabel(s.settings.overlay)) + if (s.settings.overlay != OverlayMode.OFF) " · $where$size" else "",
            picked == PerfItem.Overlay.code(), false, tile(PerfItem.Overlay.code()), enterPane,
        ) { onPick(PerfItem.Overlay.code()) }
        ListTile(
            stringResource(R.string.tdp_live),
            s.live?.let { t -> listOfNotNull(t.cpuTemp?.let { "CPU ${temp(it)}" }, t.watts?.let { "%.1f W".format(it) }).joinToString(" · ") },
            picked == PerfItem.Live.code(), false, tile(PerfItem.Live.code()), enterPane,
        ) { onPick(PerfItem.Live.code()) }
        ListTile(
            stringResource(R.string.tdp_rec_auto),
            stringResource(if (s.settings.record) R.string.rec_on else R.string.rec_off) + " · " +
                stringResource(if (s.automationToken != null) R.string.rec_auto_on else R.string.rec_auto_off),
            picked == PerfItem.Rec.code(), false, tile(PerfItem.Rec.code()), enterPane,
        ) { onPick(PerfItem.Rec.code()) }
    }
}

/** The profiles in list order: Default, then the games by name. */
internal fun profileOrder(s: PerformanceUiState): List<String?> =
    listOf<String?>(null) + s.settings.games.keys.sortedBy { s.labels[it]?.lowercase() ?: it }

/** A profile in the list: its preset, the FPS AutoTDP holds and the fan mode it sets ("Max · 60 FPS · fan Cool"). */
internal fun profileSummary(preset: String, autoFps: Int?, fan: String?) =
    listOfNotNull(preset, autoFps?.let { "$it FPS" }, fan).joinToString(" · ")

/** A two-line list item, 56 dp: picked = the accent's dim fill; a green dot while the profile is in use. */
@Composable
private fun ListTile(title: String, summary: String?, selected: Boolean, inUse: Boolean, requester: FocusRequester, enterPane: () -> Unit, onClick: () -> Unit) {
    val inputMode = LocalInputModeManager.current
    NoFocusFill { Row(
        Modifier
            // Right opens this item's pane at its top, as A does (the page's own Right moves only along a row). The
            // pane on screen can be another item's: Left came back to that one, not to where Right was pressed.
            .onKeyEvent { e ->
                if (e.key != Key.DirectionRight) return@onKeyEvent false
                if (e.type == KeyEventType.KeyDown) { onClick(); enterPane() }
                true
            }
            .focusRing(12, inset = true)
            .startable(requester)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.small)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable {
                onClick()
                // A with the D-pad goes on into the pane; a tap only picks the item.
                if (inputMode.inputMode == InputMode.Keyboard) enterPane()
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // Two lines: the 176 dp list cut "Recording and automation" to one. The summary takes the lines it needs:
            // preset, FPS and fan are up to four there in Spanish and Portuguese.
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            summary?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (inUse) {
            val label = stringResource(R.string.tdp_in_use)
            Box(Modifier.padding(start = 8.dp).size(8.dp).background(OkColor, CircleShape).semantics { contentDescription = label })
        }
    } }
}

/** The right pane; Left from its left edge goes back to the list item it belongs to ([back]). */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DetailPane(
    s: PerformanceUiState,
    vm: PerformanceViewModel,
    hw: HardwareSnapshot,
    item: PerfItem,
    back: FocusRequester,
    tile: (String) -> FocusRequester,
    enter: FocusRequester,
    alone: Boolean,
    modifier: Modifier,
    onPick: (PerfItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberDpadScroll()
    var held by remember { mutableStateOf(false) }
    // Each item's page opens at its top, not where the one before was left scrolled.
    LaunchedEffect(item) { scroll.state.scrollTo(0) }
    // Picks [to] and puts focus on its list item once it is there (just added, or after a removal).
    fun pickAndFocus(to: PerfItem) {
        onPick(to)
        scope.launch { tile(to.code()).focusWhenThere() }
    }
    Box(
        modifier
            .focusRequester(enter)
            .focusProperties {
                exit = { dir ->
                    when {
                        dir == FocusDirection.Left -> back
                        // Live, one stop as tall as the pane: Up scrolls it to its top before leaving for the title line.
                        dir == FocusDirection.Up && item == PerfItem.Live && scroll.state.canScrollBackward -> FocusRequester.Cancel
                        else -> FocusRequester.Default
                    }
                }
            }
            .focusGroup()
            .dpadScrollKeys(scroll),
    ) {
        if (item == PerfItem.AddGame) {
            AddGamePane(s, vm) { pkg -> pickAndFocus(PerfItem.Profile(pkg)) }
            return@Box
        }
        Column(
            // Live has no control: the pane itself is the stop, so Up and Down scroll it. It draws no ring, so while all of
            // it is in view the ring stays on the list item, if that is there too (not [alone]). It never stops being one
            // while it has the focus, which would be lost. Not yet measured, maxValue is Int.MAX_VALUE.
            Modifier.fillMaxSize().dpadScrollPane(scroll).then(
                if (item != PerfItem.Live) Modifier
                else Modifier.onFocusChanged { held = it.isFocused }.focusable(alone || held || scroll.state.maxValue in 1 until Int.MAX_VALUE),
            )
                .verticalScroll(scroll.state).padding(bottom = PaneEnd).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (item) {
                // Keyed by the profile: an open confirm (Remove) must not carry over to the next one picked.
                is PerfItem.Profile -> key(item.key) {
                    // Read before the removal: the next profile in the list, else the one before (Default at least).
                    val after = neighbourAfterRemoval(profileOrder(s), item.key)
                    ProfilePane(s, vm, hw.cpu, hw.gpu, onNewProfile = { pickAndFocus(PerfItem.Profile(it)) }) {
                        // The removed game's tile is gone: focus goes to its neighbour instead of nowhere.
                        pickAndFocus(PerfItem.Profile(after))
                    }
                }
                PerfItem.Overlay -> {
                    OverlayCard(s, vm)
                    if (vm.dualScreen) BottomScreenCard(s, vm)
                }
                PerfItem.Live -> {
                    s.live?.let { LiveCard(s, hw.cpu) } ?: Muted(stringResource(R.string.loading))
                    ClockTables(hw)
                }
                PerfItem.Rec -> {
                    SessionsCard(s, vm)
                    AutomationCard(s, vm)
                }
                PerfItem.AddGame -> Unit
            }
        }
    }
}

/** The game picker, a list instead of a dialog: picking a game makes its profile and opens it. */
@Composable
private fun AddGamePane(s: PerformanceUiState, vm: PerformanceViewModel, onAdded: (String) -> Unit) {
    LaunchedEffect(Unit) { vm.loadApps() }
    val apps = s.apps?.filter { it.pkg !in s.settings.games }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + PaneEnd)) {
        item { Text(stringResource(R.string.tdp_pick_game), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp)) }
        if (apps == null) item { Muted(stringResource(R.string.loading)) }
        else items(apps, key = { it.pkg }) { a ->
            Column(
                Modifier.focusRing(12, inset = true).fillMaxWidth().heightIn(min = 56.dp).clickable {
                    vm.addGame(a.pkg)
                    onAdded(a.pkg)
                }.padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(a.label)
                Muted(a.pkg)
            }
        }
    }
}

/**
 * One profile: who it is for, its clock limits (preset chips, then each core folded under them),
 * what clock control is doing with it right now, AutoTDP, refresh rate, fan, and for a game its
 * overlay and removal.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfilePane(s: PerformanceUiState, vm: PerformanceViewModel, cpu: List<CpuPolicy>, gpu: GpuInfo?, onNewProfile: (String) -> Unit, onRemoved: () -> Unit) {
    val key = s.editing
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(key?.let { s.labels[it] ?: it } ?: stringResource(R.string.tdp_default), style = MaterialTheme.typography.titleMedium)
        Muted(stringResource(if (key == null) R.string.tdp_every_app else R.string.tdp_this_game))
    }
    Text(stringResource(R.string.tdp_profiles), style = MaterialTheme.typography.titleSmall)
    // Selected = the preset the sliders match; none while they match no preset. A chip of its own for that
    // would come and go under the slider being moved, and push it down a line.
    ChoiceChips(
        listOf(Preset.MAX, Preset.GAMING, Preset.BALANCED, Preset.ECONOMY).map { it to stringResource(presetLabel(it)) },
        vm.matchingPreset(s),
        vm::applyPreset,
    )
    val caps = s.editingCaps
    var each by rememberSaveable(key) { mutableStateOf(false) }
    val noLimit = stringResource(R.string.tdp_no_limit)
    val summary = cpu.joinToString(" / ") { p -> caps.cpu[p.id]?.let { "%.1f".format(it / 1_000_000.0) } ?: "–" } + " GHz" +
        (gpu?.frequencies?.let { f -> caps.gpuLevel?.let { " · GPU ${f[it] / 1_000_000}" } } ?: "")
    Row(
        // 16 dp below the preset chips (the pane's 12 dp + 4).
        Modifier.padding(top = RingGap - 12.dp).focusRing(12).fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small).clickable { each = !each }.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.tdp_adjust_each))
            Mono(if (caps.cpu.isEmpty() && caps.gpuLevel == null) noLimit else summary)
        }
        Icon(if (each) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (each) CoreSliders(s, vm, cpu, gpu)
    // What clock control does with this profile now, where it acts: only for the one in use.
    if (s.runtime.running && s.runtime.activeProfile == key) StatusLines(s) else LastSeen(s, key)
    val rates = displayRates()
    val refreshFocus = remember { FocusRequester() }
    val targetFocus = remember { FocusRequester() }
    if (!s.clocksOnly) AboveTarget(s, vm, key, rates, refreshFocus, targetFocus, onNewProfile)
    if (s.clocksOnly) {
        Muted(stringResource(R.string.tdp_via_ayaneo_mode))
    } else {
        // The refresh chips and the AutoTDP switch: 16 dp apart.
        Column(verticalArrangement = Arrangement.spacedBy(RingGap)) {
            if (rates.size > 1) RefreshRow(rates, caps.refreshHz, onSet = vm::setRefreshHz, focus = refreshFocus)
            // The power limit (watts/onWatts) is hidden: on the ACE it never acted above the game's draw and
            // cost FPS below it without saving power (2026-12 sessions). A lower FPS target saves more.
            AutoRow(rates.maxOrNull() ?: 60, caps.autoFps, caps.autoStyle, onSet = vm::setAutoFps, onStyle = vm::setAutoStyle, targetFocus = targetFocus)
        }
        if (s.fanSupported) {
            // The fan does not depend on AutoTDP: a line keeps it from reading as one of its options.
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            FanRow(caps.fan, custom = s.runtime.fanCustom, onSet = vm::setFan)
        }
    }
    if (key == null && s.settings.enabled) {
        // Every profile at once: it sits with the default one.
        SwitchRow(s.settings.chargerFree, vm::setChargerFree, modifier = Modifier.padding(top = RingGap - 12.dp)) {
            Text(stringResource(R.string.tdp_charger_free))
            Muted(stringResource(R.string.tdp_charger_free_desc))
        }
    }
    if (key != null) {
        OverlayRow(caps.overlay, onSet = vm::setProfileOverlay)
        val remove = rememberConfirm()
        if (remove.open) {
            ConfirmBlock(remove, stringResource(R.string.confirm_remove_profile_ask, s.labels[key] ?: key), stringResource(R.string.tdp_remove_text), stringResource(R.string.tdp_remove_profile)) {
                vm.removeGame(key)
                onRemoved()
            }
        } else {
            // 16 dp from the chips above (the pane's 12 dp + 4): their halo stays clear of the button.
            ConfirmTrigger(remove, stringResource(R.string.tdp_remove_profile), enabled = true, Modifier.padding(top = RingGap - 12.dp))
        }
    }
}

/** The per-core and GPU sliders, unfolded under the presets. */
@Composable
private fun CoreSliders(s: PerformanceUiState, vm: PerformanceViewModel, cpu: List<CpuPolicy>, gpu: GpuInfo?) {
    val caps = s.editingCaps
    val key = s.editing ?: ""
    cpu.forEachIndexed { index, p ->
        // Slider over the real OPPs, slowest left; the rightmost step means "no limit".
        val steps = p.available.ifEmpty { listOf(p.hwMax) }
        StepSlider(
            key = "$key/cpu${p.id}/${caps.cpu[p.id]}",
            label = stringResource(clusterName(index, cpu.size), cores(p)),
            count = steps.size,
            position = caps.cpu[p.id]?.let { steps.indexOf(it) }?.takeIf { it >= 0 } ?: steps.lastIndex,
            text = { i -> if (i == steps.lastIndex) stringResource(R.string.tdp_no_limit) else mhz(steps[i] / 1000) },
            onSet = { i -> vm.setCpuCap(p.id, steps[i].takeIf { i != steps.lastIndex }) },
        )
    }
    gpu?.frequencies?.takeIf { it.isNotEmpty() }?.let { freqs ->
        // KGSL level 0 is the fastest: flip it so faster is to the right like the CPU sliders.
        val last = freqs.lastIndex
        StepSlider(
            key = "$key/gpu/${caps.gpuLevel}",
            label = stringResource(R.string.tdp_gpu_label),
            count = freqs.size,
            position = last - (caps.gpuLevel ?: 0),
            text = { i -> if (i == last) stringResource(R.string.tdp_no_limit) else mhz((freqs[last - i] / 1_000_000).toInt()) },
            onSet = { i -> vm.setGpuLevel((last - i).takeIf { it != 0 }) },
        )
    }
}

/**
 * A profile not in use: what held its game back the last time it was played (the mode's limit, a
 * target out of reach). Opening Pocket Nuts puts Default in use, so these are the lines a player sees.
 */
@Composable
private fun LastSeen(s: PerformanceUiState, key: String?) {
    val games = s.settings.games.keys
    s.runtime.lastLimit?.takeIf { lastSeenBelongs(key, it.key, games) }?.let { last ->
        val cpu = s.hw?.cpu.orEmpty()
        val i = cpu.indexOfFirst { ClockPlan.cpuMaxPath(it.id) == last.limit.path }
        val name = if (i < 0) "GPU" else stringResource(clusterName(i, cpu.size), cores(cpu[i]))
        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(last.at).toString()
        Warn(stringResource(R.string.tdp_system_limit_last, last.label, ago, name, last.limit.mhz, last.limit.maxMhz))
    }
    s.runtime.lastReach?.takeIf { lastSeenBelongs(key, it.key, games) }?.let { r ->
        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(r.at).toString()
        Warn(stringResource(R.string.tdp_out_of_reach_last, r.label, ago, r.target))
    }
}

/**
 * The game draws at the screen's rate far above its target, so AutoTDP waits and saves nothing ([AutoTdp.aboveTarget]):
 * the two settings that fix it, in that game's profile (on Default for a game without one, which then gets its own).
 * Gone once either is changed. Display only: AutoTDP is not changed by it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboveTarget(
    s: PerformanceUiState,
    vm: PerformanceViewModel,
    key: String?,
    rates: List<Int>,
    refreshFocus: FocusRequester,
    targetFocus: FocusRequester,
    onNewProfile: (String) -> Unit,
) {
    // Before the returns: a choice hides the notice, and a scope created below them would leave with it, cancelling
    // the move of the ring to the chip just set before its first try (seen on the Pocket DS).
    val scope = rememberCoroutineScope()
    val games = s.settings.games.keys
    val now = s.runtime.aboveTarget
    val a = (now ?: s.runtime.lastAbove)?.takeIf { lastSeenBelongs(key, it.key, games) } ?: return
    val caps = s.settings.games[a.key] ?: s.settings.default
    if (!aboveStillApplies(a, caps)) return
    if (now != null) {
        Warn(stringResource(R.string.tdp_above_target, a.fps, a.target))
    } else {
        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(a.at).toString()
        Warn(stringResource(R.string.tdp_above_target_last, a.label, ago, a.fps, a.target))
    }
    val newProfile = key == null && a.key !in games
    if (newProfile) Muted(stringResource(R.string.tdp_above_new_profile, a.label))
    val (hz, target) = AutoTdp.aboveChoices(a.target, a.fps.toDouble(), rates, a.hz)
    fun choose(change: (ClockCaps) -> ClockCaps, chip: FocusRequester) {
        if (newProfile) {
            vm.addGame(a.key, change)
            onNewProfile(a.key)
        } else {
            vm.editCaps(change)
            // The notice goes with the change: the ring moves to the chip that now holds it.
            scope.launch { chip.focusWhenThere() }
        }
    }
    val screen = hz?.let { stringResource(R.string.tdp_above_screen, it) }
    val goal = stringResource(R.string.tdp_above_target_set, target)
    val density = LocalDensity.current
    WithWidest({ listOfNotNull(screen, goal).forEach { OutlinedButton({}, enabled = false) { Text(it, maxLines = 1) } } }) { widest, width ->
        val two = screen != null && with(density) { sideBySide(widest, width, RingGap.toPx()) }
        ButtonGroup(if (two) 2 else 1) {
            if (screen != null) OutlinedButton({ choose({ it.copy(refreshHz = hz) }, refreshFocus) }, Modifier.control().weight(1f)) { Text(screen) }
            OutlinedButton({ choose({ it.copy(autoFps = target) }, targetFocus) }, Modifier.control().weight(1f)) { Text(goal) }
        }
    }
    // No screen rate fits: the other way out is in the game itself.
    if (hz == null) Muted(stringResource(R.string.tdp_above_cap, a.target))
}

/** The notice still describes [caps]: same target, and the screen not lowered for the game since. */
internal fun aboveStillApplies(a: LastAbove, caps: ClockCaps): Boolean =
    caps.autoFps == a.target && (caps.refreshHz == null || caps.refreshHz >= a.hz)

/** A game's last warning shows on its own profile, or on Default when the game has none. */
internal fun lastSeenBelongs(profile: String?, game: String?, profiles: Set<String>): Boolean =
    game != null && (game == profile || (profile == null && game !in profiles))

/** AutoTDP's state and the limits holding the profile in use, under its clock limits where they act. */
@Composable
private fun StatusLines(s: PerformanceUiState) {
    if (s.runtime.chargerFree) Muted(stringResource(R.string.tdp_charger_free_now))
    s.runtime.autoFps?.let { target ->
        val action = stringResource(
            when (s.runtime.autoAction) {
                AutoAction.CUT -> R.string.tdp_auto_cut
                AutoAction.RAISED -> R.string.tdp_auto_raised
                AutoAction.REVERTED -> R.string.tdp_auto_reverted
                AutoAction.HOLDING -> R.string.tdp_auto_holding
                else -> R.string.tdp_auto_waiting
            },
        )
        val fps = s.runtime.fps?.let { "%.0f".format(it) } ?: "–"
        Mono(stringResource(R.string.tdp_auto_status, fps, target, action))
    }
    if (s.runtime.overrides > 0) Warn(stringResource(R.string.tdp_overrides, s.runtime.overrides))
    // Now (the game on the other screen of a Pocket DS), else the last time: here the game is not in front.
    val last = s.runtime.lastLimit
    (s.runtime.systemLimit ?: last?.limit)?.let { lim ->
        val cpu = s.hw?.cpu.orEmpty()
        val i = cpu.indexOfFirst { ClockPlan.cpuMaxPath(it.id) == lim.path }
        val name = if (i < 0) "GPU" else stringResource(clusterName(i, cpu.size), cores(cpu[i]))
        if (s.runtime.systemLimit != null || last == null) {
            Warn(stringResource(R.string.tdp_system_limit, name, lim.mhz, lim.maxMhz))
        } else {
            val ago = android.text.format.DateUtils.getRelativeTimeSpanString(last.at).toString()
            Warn(stringResource(R.string.tdp_system_limit_last, last.label, ago, name, lim.mhz, lim.maxMhz))
        }
    }
    if (s.runtime.outOfReach) s.runtime.autoFps?.let { Warn(stringResource(R.string.tdp_out_of_reach, it)) }
    val live = s.live
    // No kernel node tells whose cap it is (ours moves thermal_pwrlevel on the ACE, AyaSettings'
    // moves devfreq max_freq on the Vert): blame AyaSettings only below the cap we hold.
    val ours = s.runtime.gpuHeldMhz ?: s.hw?.gpu?.frequencies?.maxOrNull()?.let { (it / 1_000_000).toInt() }
    if (live?.gpuCapMhz != null && ours != null && live.gpuCapMhz < ours) {
        Warn(stringResource(R.string.tdp_aya_gpu_limit, live.gpuCapMhz))
    }
}

/** Each cluster's top, its limit now and governor, and the GPU's: the lines Home used to show. */
@Composable
private fun ClockTables(hw: HardwareSnapshot) {
    SectionCard(stringResource(R.string.section_hw)) {
        hw.cpu.forEach { p ->
            Text(
                stringResource(R.string.cpu_line, cores(p), mhz(p.hwMax / 1000), p.curMax?.let { mhz(it / 1000) } ?: "?", p.governor),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = if (p.isCapped) WarnColor else MaterialTheme.colorScheme.onSurface,
            )
        }
        hw.gpu?.let { g ->
            Text(
                stringResource(
                    R.string.gpu_line,
                    g.model,
                    g.frequencies.firstOrNull()?.let { mhz((it / 1_000_000).toInt()) } ?: "?",
                    g.maxClock?.let { mhz((it / 1_000_000).toInt()) } ?: "?",
                    g.capLevel?.toString() ?: "?",
                    (g.frequencies.size - 1).coerceAtLeast(0),
                ),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = if (g.isCapped) WarnColor else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (hw.cpu.any { it.isCapped } || hw.gpu?.isCapped == true) StatusLine(null, stringResource(R.string.hw_caps_active), small = true)
    }
}

private fun presetLabel(p: Preset) = when (p) {
    Preset.MAX -> R.string.tdp_preset_max
    Preset.GAMING -> R.string.tdp_preset_gaming
    Preset.BALANCED -> R.string.tdp_preset_balanced
    Preset.ECONOMY -> R.string.tdp_preset_economy
}

private fun overlayLabel(m: OverlayMode) = when (m) {
    OverlayMode.OFF -> R.string.ov_mode_off
    OverlayMode.MINI -> R.string.ov_mode_mini
    OverlayMode.COMPACT -> R.string.ov_mode_compact
    OverlayMode.FULL -> R.string.ov_mode_full
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverlayCard(s: PerformanceUiState, vm: PerformanceViewModel) {
    val context = LocalContext.current
    // Pocket DS: this card is the top screen's, the next one the bottom screen's.
    SectionCard(stringResource(if (vm.dualScreen) R.string.ov_top_screen else R.string.ov_title)) {
        Muted(stringResource(R.string.ov_desc))
        ChoiceChips(
            listOf(
                OverlayMode.OFF to R.string.ov_mode_off,
                OverlayMode.MINI to R.string.ov_mode_mini,
                OverlayMode.COMPACT to R.string.ov_mode_compact,
                OverlayMode.FULL to R.string.ov_mode_full,
            ).map { (mode, label) -> mode to stringResource(label) },
            s.settings.overlay,
            vm::setOverlay,
        )
        // A live preview of the picked level, drawn by the overlay's own view.
        if (s.settings.overlay != OverlayMode.OFF) {
            val profile = stringResource(R.string.tdp_default)
            val readout = ReadoutModel.build(s.runtime, s.settings.overlay, s.hw?.cpu.orEmpty(), profile, context::getString)
            Box(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small).padding(12.dp),
            ) {
                // At the chosen size, or smaller to stay inside the card.
                BoxWithConstraints {
                    val room = constraints.maxWidth
                    AndroidView({ ReadoutView(it) }, update = {
                        it.readout = readout
                        it.fitTo(s.settings.overlayScale / 100f, room, Int.MAX_VALUE / 2, 0)
                    })
                }
            }
            if (s.settings.overlay == OverlayMode.COMPACT) Muted(stringResource(R.string.ov_legend))
        }
        // A game of its own may show it with the global one off: the permission and position still apply.
        if (!s.settings.anyOverlay) return@SectionCard
        if (!s.overlayAllowed) {
            Warn(stringResource(R.string.ov_permission))
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }, modifier = Modifier.control()) { Text(stringResource(R.string.ov_permission_open)) }
        }
        val size = s.settings.overlayScale
        StepSlider(
            key = "overlayScale$size",
            label = stringResource(R.string.ov_size),
            count = (OverlaySize.MAX - OverlaySize.MIN) / OverlaySize.STEP + 1,
            position = (OverlaySize.clamp(size) - OverlaySize.MIN) / OverlaySize.STEP,
            text = { i -> stringResource(R.string.ov_size_value, OverlaySize.MIN + i * OverlaySize.STEP) },
            onSet = { i -> vm.setOverlayScale(OverlaySize.MIN + i * OverlaySize.STEP) },
            enabled = s.overlayAllowed,
            limitAtEnd = false,
        )
        // Only Full outgrows a screen (portrait); the slider keeps the chosen value.
        if (s.settings.overlay == OverlayMode.FULL) {
            val config = LocalConfiguration.current
            val readout = ReadoutModel.build(s.runtime, OverlayMode.FULL, s.hw?.cpu.orEmpty(), stringResource(R.string.tdp_default), context::getString)
            val shown = remember(readout, size, config.orientation) {
                val screen = context.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
                val view = ReadoutView(context).apply { this.readout = readout }
                (view.fitTo(size / 100f, screen.width(), screen.height(), OverlayWindow.margin(context)) * 100).roundToInt()
            }
            if (shown < size) Muted(stringResource(R.string.ov_size_fit, shown))
        }
        val landscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
        val spot = s.settings.overlaySpot(landscape, vm.dualScreen)
        val where = if (spot.dx != 0f || spot.dy != 0f) stringResource(R.string.ov_custom_spot) else stringResource(anchorName(spot.anchor))
        // The button under the text: beside it, a narrow card left the text a few words a line.
        Column(Modifier.padding(top = RingGap - Gap), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Text(stringResource(R.string.ov_position))
                Muted(stringResource(if (landscape) R.string.ov_position_land else R.string.ov_position_port, where))
            }
            // Over the game or the home screen: the app goes to the background first.
            OutlinedButton(onClick = {
                TdpService.move(context, waitMs = 1_500)
                (context as? android.app.Activity)?.moveTaskToBack(true)
            }, enabled = s.overlayAllowed, modifier = Modifier.control()) { Text(stringResource(R.string.ov_move)) }
        }
    }
}

/** Pocket DS: the live screen on the bottom display while a game runs on the top one. */
@Composable
private fun BottomScreenCard(s: PerformanceUiState, vm: PerformanceViewModel) {
    SectionCard(stringResource(R.string.ov_bottom_screen)) {
        val context = LocalContext.current
        // The bottom screen is Pocket Hinge's when it is installed: point there instead.
        if (remember { HingeApi.installed(context.packageManager) }) {
            Muted(stringResource(R.string.ds_hinge))
            TextButton(onClick = { openHinge(context) }, modifier = Modifier.control()) { Text(stringResource(R.string.ds_hinge_open)) }
            return@SectionCard
        }
        if (!s.overlayAllowed) Warn(stringResource(R.string.ov_permission))
        SwitchRow(s.settings.dsLiveScreen, vm::setDsLiveScreen, enabled = s.overlayAllowed) {
            Text(stringResource(R.string.ds_live_switch))
            Muted(stringResource(R.string.ds_live_desc))
        }
    }
}

internal fun anchorName(a: OverlayAnchor) = when (a) {
    OverlayAnchor.TOP_START -> R.string.ov_top_left
    OverlayAnchor.TOP_MIDDLE -> R.string.ov_top_middle
    OverlayAnchor.TOP_END -> R.string.ov_top_right
    OverlayAnchor.MIDDLE_START -> R.string.ov_left_middle
    OverlayAnchor.MIDDLE_END -> R.string.ov_right_middle
    OverlayAnchor.BOTTOM_START -> R.string.ov_bottom_left
    OverlayAnchor.BOTTOM_MIDDLE -> R.string.ov_bottom_middle
    OverlayAnchor.BOTTOM_END -> R.string.ov_bottom_right
}

/** Other apps (Tasker, a frontend) change settings with a broadcast or an intent carrying the token. */
@Composable
private fun AutomationCard(s: PerformanceUiState, vm: PerformanceViewModel) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    SectionCard(stringResource(R.string.auto_title)) {
        SwitchRow(s.automationToken != null, vm::setAutomation) {
            Text(stringResource(R.string.auto_switch))
            Muted(stringResource(R.string.auto_desc))
        }
        val token = s.automationToken ?: return@SectionCard
        Mono(stringResource(R.string.auto_token, token))
        TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(token)) }, modifier = Modifier.control()) { Text(stringResource(R.string.auto_copy)) }
        Muted(stringResource(R.string.auto_how))
        Mono("am broadcast -a ${Automation.ACTION} -p ${androidx.compose.ui.platform.LocalContext.current.packageName} --es token $token --es profile org.ppsspp.ppsspp --es fps 60 --es mode aggressive")
    }
}

/** Recorded play sessions, shared by the user to tune AutoTDP for models and games we cannot test. */
@Composable
private fun SessionsCard(s: PerformanceUiState, vm: PerformanceViewModel) {
    val context = LocalContext.current
    val record = remember { FocusRequester() }
    SectionCard(stringResource(R.string.rec_title)) {
        SwitchRow(s.settings.record, vm::setRecord, modifier = Modifier.focusRequester(record)) {
            Text(stringResource(R.string.rec_switch))
            Muted(stringResource(R.string.rec_desc))
        }
        if (s.sessions.isEmpty()) {
            if (s.settings.record) Muted(stringResource(R.string.rec_empty))
            return@SectionCard
        }
        s.sessions.take(10).forEach { rec ->
            val st = rec.stats
            // Each row's share button: 16 dp from the switch or the share button above.
            Row(Modifier.padding(top = RingGap - Gap), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(rec.label, style = MaterialTheme.typography.bodyMedium)
                    Muted(
                        listOfNotNull(
                            android.text.format.DateUtils.formatDateTime(
                                context,
                                rec.started,
                                android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or
                                    android.text.format.DateUtils.FORMAT_ABBREV_MONTH or android.text.format.DateUtils.FORMAT_NO_YEAR,
                            ),
                            "%d:%02d".format(st.seconds / 60, st.seconds % 60),
                            st.avgFps?.let { "%.0f FPS".format(it) },
                            st.avgWatts?.let { "%.1f W".format(it) },
                            st.maxTemp?.let { "%.0f °C".format(it) },
                        ).joinToString(" · "),
                    )
                }
                IconButton(onClick = { vm.shareSession(rec) }, modifier = Modifier.focusRing()) { Icon(Icons.Default.Share, stringResource(R.string.rec_share)) }
            }
        }
        Muted(stringResource(R.string.rec_privacy))
        val delete = rememberConfirm()
        if (delete.open) {
            // With the sessions goes everything below the switch in this card: focus moves to it first, not to Default.
            ConfirmBlock(delete, stringResource(R.string.rec_delete_ask), stringResource(R.string.rec_delete_detail), stringResource(R.string.rec_delete_action)) {
                record.placeFocus()
                vm.deleteSessions()
            }
        } else {
            ConfirmTrigger(delete, stringResource(R.string.rec_delete_all), enabled = true)
        }
    }
}

@Composable
private fun LiveCard(s: PerformanceUiState, cpu: List<CpuPolicy>) {
    val t = s.live ?: return
    SectionCard(stringResource(R.string.tdp_live)) {
        cpu.forEach { p ->
            Mono(stringResource(R.string.tdp_live_cpu, cores(p), t.cpuMhz[p.id] ?: 0, capPart(t.cpuCapMhz[p.id], " / ")))
        }
        if (t.gpuMhz != null) Mono(stringResource(R.string.tdp_live_gpu, t.gpuMhz, capPart(t.gpuCapMhz, " / "), t.gpuBusy ?: 0))
        Mono(stringResource(R.string.tdp_live_temps, temp(t.cpuTemp), temp(t.gpuTemp), temp(t.skinTemp)))
        Mono(t.watts?.let { stringResource(R.string.tdp_live_power, "%.1f".format(it)) } ?: stringResource(R.string.tdp_charging))
    }
}

/**
 * Refresh rates of every display, not just this app's: on the Pocket DS the app may sit on the
 * 60 Hz bottom screen while the game runs on the 165 Hz top one.
 */
@Composable
internal fun displayRates(): List<Int> =
    LocalContext.current.getSystemService(DisplayManager::class.java)?.displays.orEmpty()
        .flatMap { it.supportedModes.toList() }.map { it.refreshRate.roundToInt() }.distinct().sorted()

/** Screen refresh rate for the profile: lower it for 30/60 FPS games on a fast panel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RefreshRow(rates: List<Int>, refreshHz: Int?, onSet: (Int?) -> Unit, focus: FocusRequester? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.tdp_refresh_title))
        Muted(stringResource(R.string.tdp_refresh_desc))
        ChoiceChips(listOf(null to stringResource(R.string.tdp_default)) + rates.map { it to "$it Hz" }, refreshHz, onSet, selectedFocus = focus)
    }
}

/** Fan while the profile is active, through AyaWindow's Custom curve. */
@OptIn(ExperimentalLayoutApi::class)
internal fun fanLabel(m: FanMode) = when (m) {
    FanMode.AYANEO -> R.string.tdp_fan_ayaneo
    FanMode.QUIET -> R.string.tdp_fan_quiet
    FanMode.BALANCED -> R.string.tdp_fan_balanced
    FanMode.COOL -> R.string.tdp_fan_cool
    FanMode.AUTO -> R.string.tdp_fan_auto
}

@Composable
internal fun FanRow(fan: FanMode, custom: Boolean?, compact: Boolean = false, onSet: (FanMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.tdp_fan_title))
        val modes = listOf(
            FanMode.AYANEO to (fanLabel(FanMode.AYANEO) to R.string.tdp_fan_ayaneo_desc),
            FanMode.QUIET to (R.string.tdp_fan_quiet to R.string.tdp_fan_quiet_desc),
            FanMode.BALANCED to (R.string.tdp_fan_balanced to R.string.tdp_fan_balanced_desc),
            FanMode.COOL to (R.string.tdp_fan_cool to R.string.tdp_fan_cool_desc),
            FanMode.AUTO to (R.string.tdp_fan_auto to R.string.tdp_fan_auto_desc),
        )
        ChoiceChips(modes.map { (mode, text) -> mode to stringResource(text.first) }, fan, onSet)
        if (!compact) Muted(stringResource(modes.first { it.first == fan }.second.second))
        if (fan != FanMode.AYANEO && custom == false) Warn(stringResource(R.string.tdp_fan_custom))
    }
}

/** The overlay in this game only; Default follows the global setting. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverlayRow(overlay: OverlayMode?, compact: Boolean = false, onSet: (OverlayMode?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.ov_title))
        if (!compact) Muted(stringResource(R.string.tdp_overlay_desc))
        ChoiceChips(
            listOf(
                null to R.string.tdp_default,
                OverlayMode.OFF to R.string.ov_mode_off,
                OverlayMode.MINI to R.string.ov_mode_mini,
                OverlayMode.COMPACT to R.string.ov_mode_compact,
                OverlayMode.FULL to R.string.ov_mode_full,
            ).map { (mode, label) -> mode to stringResource(label) },
            overlay,
            onSet,
        )
    }
}

/** AutoTDP on/off and its FPS target; the sliders above become its ceiling. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutoRow(
    maxHz: Int,
    autoFps: Int?,
    style: AutoStyle,
    compact: Boolean = false,
    onSet: (Int?) -> Unit,
    onStyle: (AutoStyle) -> Unit,
    watts: Int? = null,
    onWatts: ((Int?) -> Unit)? = null,
    targetFocus: FocusRequester? = null,
) {
    // A target above what a panel can show is never reached: offer only what one can display.
    val targets = AutoTdp.targetsUpTo(maxHz)
    // The switch and the two chip rows draw the outside focus ring: 16 dp apart.
    Column(verticalArrangement = Arrangement.spacedBy(RingGap)) {
        SwitchRow(autoFps != null, { onSet(if (it) minOf(60, targets.last()) else null) }) {
            Text(stringResource(R.string.tdp_auto_title))
            if (!compact) Muted(stringResource(R.string.tdp_auto_desc))
        }
        if (autoFps != null) {
            ChoiceChips(targets.map { it to "$it FPS" }, autoFps, { onSet(it) }, minWidth = 88.dp, selectedFocus = targetFocus)
            ChoiceChips(
                listOf(
                    AutoStyle.CONSERVATIVE to R.string.tdp_style_smooth,
                    AutoStyle.MODERATE to R.string.tdp_style_balanced,
                    AutoStyle.AGGRESSIVE to R.string.tdp_style_aggressive,
                ).map { (s, label) -> s to stringResource(label) },
                style,
                onStyle,
            )
            if (!compact) Muted(
                stringResource(
                    when (style) {
                        AutoStyle.CONSERVATIVE -> R.string.tdp_style_smooth_desc
                        AutoStyle.MODERATE -> R.string.tdp_style_balanced_desc
                        AutoStyle.AGGRESSIVE -> R.string.tdp_style_aggressive_desc
                    },
                ),
            )
            if (onWatts != null && !compact) {
                // MIN..MAX W, then "No limit" at the end like the clock sliders.
                val count = ClockCaps.MAX_WATTS - ClockCaps.MIN_WATTS + 2
                val noLimit = stringResource(R.string.tdp_no_limit)
                StepSlider(
                    key = "watts$watts",
                    label = stringResource(R.string.tdp_power_limit),
                    count = count,
                    position = watts?.let { it - ClockCaps.MIN_WATTS } ?: (count - 1),
                    text = { p -> if (p == count - 1) noLimit else "${p + ClockCaps.MIN_WATTS} W" },
                    onSet = { p -> onWatts(if (p == count - 1) null else p + ClockCaps.MIN_WATTS) },
                )
                Muted(stringResource(R.string.tdp_power_limit_desc))
            }
        }
    }
}

@Composable
private fun StepSlider(
    key: String,
    label: String,
    count: Int,
    position: Int,
    text: @Composable (Int) -> String,
    onSet: (Int) -> Unit,
    enabled: Boolean = true,
    /** The last step is "No limit": the track goes neutral there. */
    limitAtEnd: Boolean = true,
) {
    var pos by remember(key) { mutableFloatStateOf(position.toFloat()) }
    Column {
        Row {
            Text(label, Modifier.weight(1f))
            Text(text(pos.roundToInt()), fontFamily = FontFamily.Monospace)
        }
        val range = 0f..(count - 1).coerceAtLeast(1).toFloat()
        // Five full orange bars with a dot per frequency step drowned the screen: the track is
        // neutral at "No limit" and orange only when a limit is set, and the dots are gone.
        val unlimited = limitAtEnd && pos.roundToInt() == count - 1
        val scheme = MaterialTheme.colorScheme
        Slider(
            value = pos,
            onValueChange = { pos = it },
            onValueChangeFinished = { onSet(pos.roundToInt()) },
            valueRange = range,
            enabled = enabled,
            steps = (count - 2).coerceAtLeast(0),
            colors = SliderDefaults.colors(
                activeTrackColor = if (unlimited) scheme.outlineVariant else scheme.primary,
                inactiveTrackColor = scheme.outlineVariant,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
            // Room for the focus ring, which is drawn outside the slider, under the label row.
            modifier = Modifier.padding(top = 8.dp).focusRing(12).dpadSlider(pos, range, 1f) { pos = it; onSet(it.roundToInt()) },
        )
    }
}

/** Three or more clusters have a clear efficiency/prime split; with fewer the cores are just numbered. */
private fun clusterName(index: Int, count: Int) = when {
    count < 3 -> R.string.tdp_cpu_label
    index == 0 -> R.string.tdp_cluster_efficiency
    index == count - 1 -> R.string.tdp_cluster_prime
    else -> R.string.tdp_cluster_performance
}

private fun cores(p: CpuPolicy) = if (p.cpus.size > 1) "${p.cpus.first()}-${p.cpus.last()}" else p.cpus.joinToString()

private fun mhz(v: Int) = "$v MHz"

private fun temp(c: Float?) = c?.let { "${it.roundToInt()} °C" } ?: "?"

@Composable
internal fun Muted(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

@Composable
internal fun Mono(text: String) = Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Warn(text: String) = WarnLine(text)
