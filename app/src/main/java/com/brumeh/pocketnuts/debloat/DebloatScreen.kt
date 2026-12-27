package com.brumeh.pocketnuts.debloat

import com.brumeh.pocketnuts.ui.placeFocus
import com.brumeh.pocketnuts.ui.PageLoading
import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.LayoutCoordinates
import com.brumeh.pocketnuts.ui.LocalPageControls
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import com.brumeh.pocketnuts.ui.Confirm
import com.brumeh.pocketnuts.ui.marginScroll
import com.brumeh.pocketnuts.ui.focusWhenThere
import kotlinx.coroutines.launch
import androidx.annotation.PluralsRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.Button
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.ui.ButtonGroup
import com.brumeh.pocketnuts.ui.ChoiceChips
import com.brumeh.pocketnuts.ui.RingGap
import com.brumeh.pocketnuts.ui.ConfirmBlock
import com.brumeh.pocketnuts.ui.ConfirmTrigger
import com.brumeh.pocketnuts.ui.LocalPageStart
import com.brumeh.pocketnuts.ui.StatusLine
import com.brumeh.pocketnuts.ui.WarnLine
import com.brumeh.pocketnuts.ui.control
import com.brumeh.pocketnuts.ui.focusRing
import com.brumeh.pocketnuts.ui.startable
import com.brumeh.pocketnuts.ui.PaneEnd
import com.brumeh.pocketnuts.ui.BackArrow
import com.brumeh.pocketnuts.ui.rememberConfirm
import com.brumeh.pocketnuts.ui.theme.HeroTint
import com.brumeh.pocketnuts.ui.theme.OkColor
import com.brumeh.pocketnuts.ui.topBarHeight

/**
 * Debloat: a short intro, then one recommended action (the preset's apps without side effects,
 * removed with one press, nothing to confirm since each can be restored here), then the apps with
 * side effects as their own choice and the full list. Wide screens show the list beside the card;
 * narrow ones open it as a page (B goes back).
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun DebloatScreen(onBack: () -> Unit, vm: DebloatViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    PageLoading(s.loading && s.entries.isEmpty())
    // Back on this screen (Optimization may have disabled some apps): re-read the device.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (s.running == null && s.entries.isNotEmpty()) vm.load() }

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight(),
                title = { Text(stringResource(R.string.debloat_title)) },
                navigationIcon = { BackArrow(onBack) },
                actions = {
                    IconButton(onClick = vm::load, enabled = !s.loading && s.running == null, modifier = Modifier.focusRing(inset = true)) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.refresh))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                s.loading && s.entries.isEmpty() -> CenterText(stringResource(R.string.loading), progress = true)
                s.noAccess -> CenterText(stringResource(R.string.debloat_no_access))
                s.loadFailed -> CenterText(stringResource(R.string.debloat_load_failed))
                s.entries.isEmpty() -> CenterText(stringResource(R.string.tool_debloat_none))
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    // Side by side only with room for a 260 dp column and a list (Pocket S, not the DMG).
                    val wide = maxWidth >= 660.dp && maxWidth >= maxHeight * 0.85f
                    var listOpen by rememberSaveable { mutableStateOf(false) }
                    // The row that opened the list (narrow): B back puts focus on it again.
                    var opened by rememberSaveable { mutableStateOf<DebloatFilter?>(null) }
                    val list = remember { FocusRequester() }
                    // Beside the overview: how the list takes focus from it ([ListPane] sets it).
                    val enterList = remember { arrayOfNulls<() -> Boolean>(1) }
                    // Everything removed: the list is the page's start (wide), not the card's Restore all.
                    val allRemoved = s.safe.isNotEmpty() && s.safeToRemove.isEmpty()
                    val pageStart = LocalPageStart.current
                    DisposableEffect(wide, allRemoved) {
                        if (wide && allRemoved) pageStart.value = list
                        onDispose { if (pageStart.value === list) pageStart.value = null }
                    }
                    when {
                        wide -> Row(Modifier.fillMaxSize()) {
                            // Down from the card (nothing below it in this column) goes into the list beside it.
                            val focus = LocalFocusManager.current
                            Column(
                                Modifier.width(260.dp).fillMaxHeight()
                                    // A focus exit only runs when a move finds a target outside: below the card
                                    // it finds none (DS), so Down goes into the list when nothing moved.
                                    .onKeyEvent { e ->
                                        if (e.key != Key.DirectionDown || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                                        if (!focus.moveFocus(FocusDirection.Down)) enterList[0]?.invoke()
                                        true
                                    }
                                    .focusGroup()
                                    .verticalScroll(rememberScrollState()).padding(bottom = PaneEnd).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) { Overview(s, vm, rows = false) {} }
                            ListPane(s, vm, Modifier.weight(1f), list, takeFocus = enterList)
                        }
                        listOpen -> {
                            BackHandler { listOpen = false }
                            // The list is the page now, opened by a row that already chose the filter: its start is the
                            // first app row, the chips just above it; with no app in the filter, the chip in use.
                            val entry = remember { FocusRequester() }
                            val firstRow = remember { FocusRequester() }
                            val hasRow = s.visible.any { it.actionable }
                            DisposableEffect(entry, hasRow) {
                                val start = if (hasRow) firstRow else entry
                                pageStart.value = start
                                onDispose { if (pageStart.value === start) pageStart.value = null }
                            }
                            ListPane(s, vm, Modifier.fillMaxSize(), entry, firstRow = firstRow.takeIf { hasRow })
                        }
                        else -> Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = PaneEnd).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Overview(s, vm, rows = true, back = opened) { f ->
                                vm.setFilter(f)
                                opened = f
                                listOpen = true
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenterText(text: String, progress: Boolean = false) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (progress) CircularProgressIndicator()
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The intro, the recommended card and (narrow screens) the rows that open the list. */
@Composable
private fun Overview(s: DebloatUiState, vm: DebloatViewModel, rows: Boolean, back: DebloatFilter? = null, onOpen: (DebloatFilter) -> Unit) {
    var more by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.Top) {
        // The 260 dp side column (wide) shows the first sentence only: the whole intro took 9 lines there.
        Text(stringResource(if (rows) R.string.debloat_intro else R.string.debloat_intro_short), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(onClick = { more = !more }, modifier = Modifier.focusRing()) {
            Icon(
                if (more) Icons.Default.ExpandLess else Icons.Outlined.Info,
                stringResource(if (more) R.string.opt_less else R.string.opt_more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (more) {
        val detail = stringResource(R.string.confirm_remove_text)
        Text(if (rows) detail else stringResource(R.string.debloat_intro_rest) + "\n\n" + detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SafeCard(s, vm)
    if (rows) {
        val caution = remember { FocusRequester() }
        if (s.cautionCount > 0) {
            NavRow(stringResource(R.string.debloat_caution_title, s.cautionCount), stringResource(R.string.debloat_caution_sub), Modifier.startable(caution)) { onOpen(DebloatFilter.CAUTION) }
        }
        // Back from the list: the row that opened it is the page's start. Everything removed: "All N apps",
        // not the card's Restore all. Named after the card's, so it wins.
        val all = remember { FocusRequester() }
        val pageStart = LocalPageStart.current
        val allRemoved = s.safe.isNotEmpty() && s.safeToRemove.isEmpty()
        val start = when (overviewStart(back, s.cautionCount > 0, allRemoved)) {
            DebloatFilter.CAUTION -> caution
            DebloatFilter.ALL -> all
            else -> null
        }
        DisposableEffect(start) {
            if (start != null) pageStart.value = start
            onDispose { if (start != null && pageStart.value === start) pageStart.value = null }
        }
        // 16 dp under the caution row (the column's 12 dp + 4).
        NavRow(stringResource(R.string.debloat_all_title, s.entries.size), stringResource(R.string.debloat_all_sub), Modifier.padding(top = RingGap - 12.dp).startable(all)) { onOpen(DebloatFilter.ALL) }
    }
}

/**
 * The narrow overview's start row, if it names one: the row that opened the list ([back]) when coming
 * back from it (caution only while that row is shown), else "All N apps" once everything is removed;
 * null leaves the start to the card's button.
 */
internal fun overviewStart(back: DebloatFilter?, cautionShown: Boolean, allRemoved: Boolean): DebloatFilter? = when {
    back == DebloatFilter.CAUTION && cautionShown -> DebloatFilter.CAUTION
    back != null || allRemoved -> DebloatFilter.ALL
    else -> null
}

/** The one recommended action: remove the preset's apps without side effects, or restore them all once removed. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun SafeCard(s: DebloatUiState, vm: DebloatViewModel) {
    val total = s.safe.size
    if (total == 0) return
    val left = s.safeToRemove.size
    val allRemoved = left == 0
    // The page's first D-pad stop is this card's button while something is left to remove.
    val start = remember { FocusRequester() }
    val pageStart = LocalPageStart.current
    DisposableEffect(start, allRemoved) {
        if (!allRemoved) pageStart.value = start
        onDispose { if (pageStart.value === start) pageStart.value = null }
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = HeroTint)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (allRemoved) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CheckCircle, null, tint = OkColor, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(pluralStringResource(R.plurals.debloat_safe_all, total, total), style = MaterialTheme.typography.titleMedium)
                }
            } else if (s.safeToRestore.isNotEmpty()) {
                // Some already removed: count what is left, or "90 apps" over "Remove 6 apps" reads like a mismatch.
                Text(pluralStringResource(R.plurals.debloat_safe_left, left, left), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.debloat_safe_left_sub, s.safeToRestore.size, total), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.debloat_safe_title, total), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.debloat_safe_sub, s.device), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Both mass actions ask in place: the button is the page's first focus, and one stray A on it
            // restored 90 apps on the Pocket S.
            val ask = rememberConfirm()
            var asked by remember { mutableStateOf(false) }
            if (ask.open) {
                SideEffect { asked = true }
                if (allRemoved) {
                    ConfirmBlock(ask, pluralStringResource(R.plurals.debloat_restore_ask, s.safeToRestore.size, s.safeToRestore.size), stringResource(R.string.debloat_restore_detail), stringResource(R.string.debloat_restore_all), vm::restoreSafe)
                } else {
                    ConfirmBlock(ask, pluralStringResource(R.plurals.debloat_remove_ask, left, left), stringResource(R.string.debloat_remove_detail), pluralStringResource(R.plurals.debloat_safe_do, left, left), vm::removeSafe)
                }
            } else {
                // One button that changes its job (Remove → Restore all) and stays enabled while running: a
                // focused control that is disabled or replaced loses the focus, which fell on the top bar.
                val outline = MaterialTheme.colorScheme.outline
                val inView = remember { BringIntoViewRequester() }
                var focused by remember { mutableStateOf(false) }
                Column(Modifier.bringIntoViewRequester(inView), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { if (s.running == null) ask.ask() },
                        modifier = Modifier.control().fillMaxWidth().startable(start).onFocusChanged { focused = it.isFocused },
                        colors = if (allRemoved) ButtonDefaults.outlinedButtonColors() else ButtonDefaults.buttonColors(),
                        border = if (allRemoved) BorderStroke(1.dp, outline) else null,
                    ) {
                        Text(if (allRemoved) stringResource(R.string.debloat_restore_all) else pluralStringResource(R.plurals.debloat_safe_do, left, left))
                    }
                    // Under the button, so the progress lines do not push it down out of view.
                    if (s.from == DebloatFrom.CARD) Outcome(s, done = R.plurals.debloat_safe_done)
                }
                // Back from the confirm (Cancel or the action): focus on the button again, not lost.
                LaunchedEffect(Unit) {
                    if (asked) {
                        asked = false
                        start.placeFocus()
                    }
                }
                // Focus stays on the button while the card shrinks (confirm closed) and the outcome grows, but
                // nothing scrolls it back: it sat under the hint bar on the Pocket S after a mass action.
                LaunchedEffect(allRemoved, s.running, s.progress, s.results) {
                    withFrameNanos { }
                    if (focused) inView.bringIntoView()
                }
            }
        }
    }
}

/** Progress, then the result as a state line, where the operation started. */
@Composable
private fun Outcome(s: DebloatUiState, @PluralsRes done: Int? = null) {
    s.progress?.let { (n, total) ->
        LinearProgressIndicator(progress = { if (total == 0) 0f else n.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        Text(
            stringResource(if (s.running == DebloatOp.RESTORE) R.string.debloat_restore_progress else R.string.debloat_safe_progress, n, total),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val results = s.results ?: return
    val failed = results.filterNot { it.success }
    val ok = results.size - failed.size
    if (failed.isEmpty()) {
        StatusLine(true, if (done != null && s.safeToRemove.isEmpty()) pluralStringResource(done, ok, ok) else stringResource(R.string.result_ok, ok), small = true)
    } else {
        StatusLine(false, stringResource(R.string.result_failures, ok, failed.size), small = true)
        failed.take(2).forEach {
            Text("${it.packageName}: ${it.message}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun NavRow(title: String, sub: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .focusRing(12)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The full list: filter chips with a search icon as its first item (they scroll away with the rows), the packages,
 * and the picked apps' actions. [firstRow] (the narrow page): the list opens past the chips, on its first app row.
 * While the side effects question is open it takes the place of all of it.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ListPane(
    s: DebloatUiState,
    vm: DebloatViewModel,
    modifier: Modifier,
    entry: FocusRequester = remember { FocusRequester() },
    firstRow: FocusRequester? = null,
    /** Set to the way the list takes focus from beside it: the filter in use while it is composed, else a row in view. */
    takeFocus: Array<(() -> Boolean)?>? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val searchIcon = remember { FocusRequester() }
    val ask = rememberConfirm()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = if (firstRow != null) 1 else 0)
    // The first app row: the narrow page's start, and where Down from the search field goes (past the chips).
    val top = firstRow ?: remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    if (ask.open && s.toRemoveWithCaution > 0) {
        CautionQuestion(s, vm, ask, modifier)
        return
    }
    // The chips scroll with the rows: scrolled far, their item is not composed and the chip in use cannot take focus.
    val chipsComposed = remember { mutableStateOf(false) }
    val chipShown = s.filter != DebloatFilter.CAUTION || s.cautionCount > 0
    val controls = LocalPageControls.current
    val paneAt = remember { arrayOfNulls<LayoutCoordinates>(1) }
    takeFocus?.set(0) {
        if (chipsComposed.value && chipShown) runCatching { entry.requestFocus() }.isSuccess
        else paneAt[0]?.takeIf { it.isAttached }?.boundsInWindow()?.let { controls?.focusOnScreen(it, 0f) } == true
    }
    Column(modifier.onGloballyPositioned { paneAt[0] = it }) {
        if (searching) {
            SearchField(query, { query = it }, toList = { runCatching { top.requestFocus() }.isSuccess }) {
                searching = false
                query = ""
                // The icon is in the list's first item, maybe scrolled away and not composed: back to the top first.
                scope.launch { listState.scrollToItem(0); searchIcon.focusWhenThere() }
            }
        }
        // Down reaches the bar only past the last row (126 on the MICRO 2): Right from any row goes there.
        val bar = remember { FocusRequester() }
        PackageList(s, query, vm::toggle, Modifier.weight(1f), toBar = bar.takeIf { s.selected.isNotEmpty() }, listState, top) {
            val filters = listOf(
                DebloatFilter.ALL to R.string.filter_all_count,
                DebloatFilter.CAUTION to R.string.filter_caution,
                DebloatFilter.SAFE to R.string.filter_safe,
                DebloatFilter.REMOVED to R.string.filter_removed_count,
            ).filter { (f, _) -> f != DebloatFilter.CAUTION || s.cautionCount > 0 }
            // Focus coming into the chips lands on the filter in use ([entry] is on its chip). Only while that chip
            // is shown: a requester attached to nothing would throw.
            val shown = filters.any { it.first == s.filter }
            DisposableEffect(Unit) {
                chipsComposed.value = true
                onDispose { chipsComposed.value = false }
            }
            Row(
                // Up from the rows goes to that chip too, not to the search icon beside it.
                Modifier
                    .focusProperties { if (shown) enter = { dir -> if (dir == FocusDirection.Up) entry else FocusRequester.Default } }
                    .focusGroup()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RingGap),
            ) {
                Box(Modifier.weight(1f).focusProperties { if (shown) enter = { entry } }.focusGroup()) {
                    ChoiceChips(
                        filters.map { (f, label) -> f to stringResource(label, s.count(f)) },
                        s.filter,
                        vm::setFilter,
                        minWidth = 120.dp,
                        selectedFocus = entry.takeIf { shown },
                    )
                }
                IconButton(
                    onClick = {
                        searching = true
                        // The field is pinned above: the list starts past the chips.
                        scope.launch { listState.scrollToItem(1) }
                    },
                    modifier = Modifier.focusRing().focusRequester(searchIcon),
                ) {
                    Icon(Icons.Default.Search, stringResource(R.string.debloat_search))
                }
            }
        }
        PickedBar(s, vm, bar, ask, line = !searching)
    }
}

/**
 * The side effects question in the list's place: the confirm, then the picked apps that have a side effect, each
 * with its warning, and a line for the rest. Up/Down that no button takes scroll the apps; focus stays on the buttons.
 */
@Composable
private fun CautionQuestion(s: DebloatUiState, vm: DebloatViewModel, ask: Confirm, modifier: Modifier) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val warned = s.entries.filter { it.packageName in s.selected && it.actionable && it.state.canRemove && it.cautionRes != null }
    val rest = s.toRemove.size - warned.size
    val fade = MaterialTheme.colorScheme.background
    Column(
        modifier
            .onKeyEvent { e ->
                val dir = when (e.key) {
                    Key.DirectionDown -> 1
                    Key.DirectionUp -> -1
                    else -> return@onKeyEvent false
                }
                if (e.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(dir * scroll.viewportSize.toFloat()) }
                true
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConfirmBlock(
            ask,
            pluralStringResource(R.plurals.confirm_caution_ask, warned.size, warned.size),
            stringResource(R.string.confirm_caution_detail),
            stringResource(R.string.remove_selected, s.toRemove.size),
            vm::removePicked,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    // A 32 dp fade at the foot while more is below.
                    if (scroll.canScrollForward) {
                        val h = 32.dp.toPx()
                        drawRect(Brush.verticalGradient(listOf(Color.Transparent, fade), startY = size.height - h, endY = size.height), Offset(0f, size.height - h))
                    }
                }
                .verticalScroll(scroll)
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            warned.forEach { e ->
                Column {
                    Text(rowTitle(e), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    e.cautionRes?.let { WarnLine(stringResource(it)) }
                }
            }
            if (rest > 0) Text(pluralStringResource(R.plurals.confirm_caution_more, rest, rest), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Scrolling to a focused row brings it whole into the part below the sticky group title ([header] px), with no
 * margin: the title is the context above a row, and the app's margin pulled the chips back over the first row and
 * left rows under the title on small screens. Rows draw their ring inside.
 */
@OptIn(ExperimentalFoundationApi::class)
private class BelowHeader(private val header: () -> Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        marginScroll(offset - header(), size, containerSize - header(), 0f)
}

/** No real name (none, or a class name such as ...OnDevicePersonalizationApplication): a short name instead. */
private fun rowTitle(e: DebloatEntry): String = e.label?.takeUnless { ' ' !in it && '.' in it } ?: shortPackageName(e.packageName)

/** Opened by the search icon: focused at once, so the keyboard comes up; B closes both and goes back to the icon. */
@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, toList: () -> Boolean, onClose: () -> Unit) {
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    BackHandler(onBack = onClose)
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .focusRequester(field)
            // A single-line field keeps Up and Down for its cursor: leave it, as from any control.
            .onPreviewKeyEvent { e ->
                e.type == KeyEventType.KeyDown && when (e.key) {
                    Key.DirectionDown -> toList() || focus.moveFocus(FocusDirection.Down)
                    Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                    else -> false
                }
            },
        singleLine = true,
        shape = RoundedCornerShape(24.dp),
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { IconButton(onClick = onClose, modifier = Modifier.focusRing()) { Icon(Icons.Default.Close, stringResource(R.string.debloat_search_clear)) } },
        placeholder = { Text(stringResource(R.string.debloat_search)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { if (!toList()) focus.moveFocus(FocusDirection.Down) }),
    )
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PackageList(
    s: DebloatUiState,
    query: String,
    onToggle: (String) -> Unit,
    modifier: Modifier,
    toBar: FocusRequester?,
    state: LazyListState,
    firstRow: FocusRequester,
    top: @Composable () -> Unit,
) {
    val q = query.trim()
    val groups = s.visible
        .filter { q.isEmpty() || it.packageName.contains(q, ignoreCase = true) || it.label?.contains(q, ignoreCase = true) == true }
        .groupBy { it.group }
    val first = groups.values.flatten().firstOrNull { it.actionable }?.packageName
    val header = remember { mutableFloatStateOf(0f) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember { BelowHeader { header.floatValue } }) {
        LazyColumn(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(bottom = PaneEnd)) {
            item(key = "chips") { top() }
            groups.forEach { (group, entries) ->
                stickyHeader(key = "h-${group.name}") {
                    // Above the rows: a focused row draws over its neighbours, and must not over the title.
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.zIndex(2f).fillMaxWidth().onSizeChanged { header.floatValue = it.height.toFloat() }) {
                        Text(
                            "${stringResource(group.labelRes)} · ${entries.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                items(entries, key = { it.packageName }) { e ->
                    PackageRow(e, checked = e.packageName in s.selected, onToggle = { onToggle(e.packageName) }, toBar = toBar,
                        start = firstRow.takeIf { e.packageName == first })
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                }
            }
            if (groups.isEmpty()) item(key = "empty") {
                Text(
                    stringResource(R.string.debloat_no_match),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                )
            }
        }
    }
}

@Composable
private fun PackageRow(e: DebloatEntry, checked: Boolean, onToggle: () -> Unit, toBar: FocusRequester?, start: FocusRequester? = null) {
    Row(
        Modifier
            .then(if (start != null) Modifier.startable(start) else Modifier)
            .onKeyEvent { k ->
                if (toBar == null || k.key != Key.DirectionRight || k.type != KeyEventType.KeyDown) return@onKeyEvent false
                runCatching { toBar.requestFocus() }.isSuccess
            }
            // Full-width rows with no side padding: the ring goes inside.
            .focusRing(4, inset = true)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            // toggleable makes the whole row focusable, so it works with the D-pad.
            .toggleable(value = checked, enabled = e.actionable, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = e.actionable)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            // A short name as the title when there is no real one, and the package below: every row has the same shape.
            Text(
                rowTitle(e),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (e.actionable) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                e.packageName,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            e.cautionRes?.let { WarnLine(stringResource(it)) }
        }
        Spacer(Modifier.width(8.dp))
        StateIcon(e)
    }
}

/** State as an icon, read out by its name: installed, removed, protected, disabled, not on this firmware. */
@Composable
private fun StateIcon(e: DebloatEntry) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val (icon, tint, label) = when {
        e.protected -> Triple(Icons.Default.Lock, muted, stringResource(R.string.state_protected))
        e.state == PkgState.REMOVED -> Triple(Icons.Default.CheckCircle, OkColor, stringResource(e.state.labelRes))
        e.state == PkgState.DISABLED -> Triple(Icons.Outlined.Block, muted, stringResource(e.state.labelRes))
        e.state == PkgState.ABSENT -> Triple(Icons.Outlined.RemoveCircleOutline, muted, stringResource(e.state.labelRes))
        else -> Triple(Icons.Outlined.Circle, muted, stringResource(e.state.labelRes))
    }
    Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp))
}

/** Only while something is picked: how many, Restore and Remove; apps with side effects ask in place first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickedBar(s: DebloatUiState, vm: DebloatViewModel, entry: FocusRequester, ask: Confirm, line: Boolean) {
    val running = s.running != null && s.from == DebloatFrom.LIST
    if (s.selected.isEmpty() && !running && !(s.from == DebloatFrom.LIST && s.results != null)) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth().startable(entry).focusGroup().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (s.from == DebloatFrom.LIST) Outcome(s)
            if (s.selected.isEmpty()) return@Column
            // Left out while searching, and when it would take two lines (largest font): the counts are on the buttons.
            val picked = pluralStringResource(R.plurals.debloat_picked, s.selected.size, s.selected.size)
            var oneLine by remember(picked) { mutableStateOf(true) }
            if (line && oneLine) Text(picked, color = MaterialTheme.colorScheme.onSurfaceVariant, onTextLayout = { if (it.lineCount > 1) oneLine = false })
            ButtonGroup {
                OutlinedButton(
                    modifier = Modifier.control().weight(1f),
                    onClick = vm::restorePicked,
                    enabled = s.toRestore.isNotEmpty() && s.running == null,
                ) { Text(stringResource(R.string.restore_selected, s.toRestore.size)) }
                // Restoring brings them back: only removing an app with a side effect asks.
                if (s.toRemoveWithCaution > 0) {
                    ConfirmTrigger(ask, stringResource(R.string.remove_selected, s.toRemove.size), enabled = s.toRemove.isNotEmpty() && s.running == null, modifier = Modifier.weight(1f))
                } else {
                    Button(
                        modifier = Modifier.control().weight(1f),
                        onClick = vm::removePicked,
                        enabled = s.toRemove.isNotEmpty() && s.running == null,
                    ) { Text(stringResource(R.string.remove_selected, s.toRemove.size)) }
                }
            }
        }
    }
}

/** `com.google.android.overlay.gmsconfig.asi` → `overlay.gmsconfig.asi`: the vendor prefix says nothing. */
internal fun shortPackageName(pkg: String): String =
    listOf("com.google.android.", "com.android.", "com.qualcomm.", "com.qti.", "android.", "com.")
        .firstOrNull { pkg.startsWith(it) && pkg.length > it.length }?.let { pkg.removePrefix(it) } ?: pkg
