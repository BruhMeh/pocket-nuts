package com.brumeh.pocketnuts.debloat

import com.brumeh.pocketnuts.ui.Gap
import com.brumeh.pocketnuts.ui.ChoiceChips
import com.brumeh.pocketnuts.ui.control
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.focusable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.ui.focusRing
import com.brumeh.pocketnuts.ui.topBarHeight
import com.brumeh.pocketnuts.ui.theme.OkColor
import com.brumeh.pocketnuts.ui.theme.WarnColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebloatScreen(onBack: () -> Unit, vm: DebloatViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    // Back on this screen (Optimization may have disabled some apps): re-read the device.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (s.running == null && s.entries.isNotEmpty()) vm.load() }

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight(),
                title = { Text(stringResource(R.string.debloat_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.focusRing(inset = true)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = vm::load, enabled = !s.loading && s.running == null, modifier = Modifier.focusRing(inset = true)) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.refresh))
                    }
                },
            )
        },
        bottomBar = { if (s.entries.isNotEmpty()) ActionBar(s, vm) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
                when {
                    s.loading && s.entries.isEmpty() -> CenterText(stringResource(R.string.loading), progress = true)
                    s.noAccess -> CenterText(stringResource(R.string.debloat_no_access))
                    s.loadFailed -> CenterText(stringResource(R.string.debloat_load_failed))
                    s.entries.isEmpty() -> CenterText(stringResource(R.string.tool_debloat_none))
                    else -> {
                        var query by rememberSaveable { mutableStateOf("") }
                        // The header scrolls away with the list: on a short screen the list is what matters.
                        PackageList(s, query, vm::toggle) { Header(s, vm, query) { query = it } }
                    }
                }
            }
        }
    }

    s.pendingConfirm?.let { op -> ConfirmDialog(op, s, vm) }
    s.running?.let { op -> RunningDialog(op) }
    s.results?.let { ResultsDialog(it, vm::dismissResults) }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(s: DebloatUiState, vm: DebloatViewModel, query: String, onQuery: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // showKeyboardOnFocus = false did not stop Gboard on D-pad focus (Pocket S), so the D-pad never
        // focuses the field itself: it stops on this box, and A hands focus to the field, which opens
        // the keyboard. A tap focuses the field directly.
        var editing by remember { mutableStateOf(false) }
        val field = remember { FocusRequester() }
        val inputMode = LocalInputModeManager.current
        Box(
            Modifier
                .focusRing(24)
                .onKeyEvent { e ->
                    val press = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.ButtonA
                    if (e.type == KeyEventType.KeyUp && press) {
                        editing = true
                        runCatching { field.requestFocus() }
                    }
                    press
                }
                .focusable(),
        ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(field)
                .focusProperties { canFocus = editing || inputMode.inputMode == InputMode.Touch }
                .onFocusChanged { if (!it.isFocused) editing = false }
                // A single-line field keeps Up and Down for its cursor: leave it, as from any control.
                .onPreviewKeyEvent { e ->
                    e.type == KeyEventType.KeyDown && when (e.key) {
                        Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                        Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                        else -> false
                    }
                },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            leadingIcon = { Icon(Icons.Default.Search, null) },
            // Clearing by keyboard is slow with a controller.
            trailingIcon = if (query.isEmpty()) null else {
                { IconButton(onClick = { onQuery("") }, modifier = Modifier.focusRing()) { Icon(Icons.Default.Close, stringResource(R.string.debloat_search_clear)) } }
            },
            placeholder = { Text(stringResource(R.string.debloat_search)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        }
        Text(
            stringResource(R.string.debloat_summary, s.removedCount, s.entries.size, s.absentCount),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ChoiceChips(
            DebloatFilter.entries.map { f ->
                f to stringResource(
                    when (f) {
                        DebloatFilter.ALL -> R.string.filter_all
                        DebloatFilter.INSTALLED -> R.string.filter_installed
                        DebloatFilter.REMOVED -> R.string.filter_removed
                    },
                )
            },
            s.filter,
            vm::setFilter,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            TextButton(onClick = { vm.selectAll { it.state.canRemove } }, modifier = Modifier.control()) {
                Text(stringResource(R.string.select_all_installed))
            }
            TextButton(onClick = { vm.selectAll { it.state.canRestore } }, modifier = Modifier.control()) {
                Text(stringResource(R.string.select_all_removed))
            }
            TextButton(onClick = vm::clearSelection, enabled = s.selected.isNotEmpty(), modifier = Modifier.control()) {
                Text(stringResource(R.string.clear_selection))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PackageList(s: DebloatUiState, query: String, onToggle: (String) -> Unit, header: @Composable () -> Unit) {
    val q = query.trim()
    val groups = s.visible
        .filter { q.isEmpty() || it.packageName.contains(q, ignoreCase = true) || it.label?.contains(q, ignoreCase = true) == true }
        .groupBy { it.group }
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "header") { header() }
        groups.forEach { (group, entries) ->
            stickyHeader(key = "h-${group.name}") {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${stringResource(group.labelRes)} · ${entries.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            items(entries, key = { it.packageName }) { e ->
                PackageRow(e, checked = e.packageName in s.selected, onToggle = { onToggle(e.packageName) })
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

@Composable
private fun PackageRow(e: DebloatEntry, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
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
            // No real name (none, or a class name such as ...OnDevicePersonalizationApplication):
            // a short name as the title and the package below, so every row has the same shape.
            val named = e.label?.takeUnless { ' ' !in it && '.' in it }
            Text(
                named ?: shortPackageName(e.packageName),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (e.actionable) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            run {
                Text(
                    e.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            e.cautionRes?.let { res ->
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 2.dp)) {
                    Icon(Icons.Default.Warning, null, tint = WarnColor, modifier = Modifier.size(14.dp).padding(top = 2.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(res), style = MaterialTheme.typography.bodySmall, color = WarnColor)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        StateBadge(e)
    }
}

@Composable
private fun StateBadge(e: DebloatEntry) {
    // Still installed is the usual state, not a warning: an empty circle, read out by its name.
    if (!e.protected && e.state == PkgState.INSTALLED) {
        Icon(Icons.Outlined.Circle, stringResource(e.state.labelRes), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        return
    }
    val (text, color) = when {
        e.protected -> stringResource(R.string.state_protected) to MaterialTheme.colorScheme.secondary
        e.state == PkgState.DISABLED -> stringResource(e.state.labelRes) to WarnColor
        e.state == PkgState.REMOVED -> stringResource(e.state.labelRes) to OkColor
        else -> stringResource(e.state.labelRes) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun ActionBar(s: DebloatUiState, vm: DebloatViewModel) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        ) {
            OutlinedButton(
                modifier = Modifier.control(),
                onClick = { vm.ask(DebloatOp.RESTORE) },
                enabled = s.toRestore.isNotEmpty() && s.running == null,
            ) { Text(stringResource(R.string.restore_selected, s.toRestore.size)) }
            Button(
                modifier = Modifier.control(),
                onClick = { vm.ask(DebloatOp.REMOVE) },
                enabled = s.toRemove.isNotEmpty() && s.running == null,
            ) { Text(stringResource(R.string.remove_selected, s.toRemove.size)) }
        }
    }
}

@Composable
private fun ConfirmDialog(op: DebloatOp, s: DebloatUiState, vm: DebloatViewModel) {
    val count = if (op == DebloatOp.REMOVE) s.toRemove.size else s.toRestore.size
    AlertDialog(
        onDismissRequest = vm::dismissConfirm,
        title = {
            Text(
                pluralStringResource(
                    if (op == DebloatOp.REMOVE) R.plurals.confirm_remove_title else R.plurals.confirm_restore_title,
                    count,
                    count,
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (op == DebloatOp.REMOVE) R.string.confirm_remove_text else R.string.confirm_restore_text))
                val risky = if (op == DebloatOp.REMOVE) s.toRemoveWithCaution else 0
                if (risky > 0) Text(stringResource(R.string.confirm_remove_cautions, risky), color = WarnColor)
            }
        },
        confirmButton = { Button(modifier = Modifier.control(), onClick = vm::confirm) { Text(stringResource(R.string.confirm)) } },
        dismissButton = { TextButton(onClick = vm::dismissConfirm, modifier = Modifier.control()) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun RunningDialog(op: DebloatOp) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Spacer(Modifier.width(16.dp))
                Text(stringResource(if (op == DebloatOp.REMOVE) R.string.working_remove else R.string.working_restore))
            }
        },
    )
}

@Composable
private fun ResultsDialog(results: List<OpResult>, onDismiss: () -> Unit) {
    val failed = results.filterNot { it.success }
    val ok = results.size - failed.size
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.result_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (failed.isEmpty()) stringResource(R.string.result_ok, ok)
                    else stringResource(R.string.result_failures, ok, failed.size),
                )
                failed.take(15).forEach {
                    Text(
                        "${it.packageName}: ${it.message}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = { Button(modifier = Modifier.control(), onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/** `com.google.android.overlay.gmsconfig.asi` → `overlay.gmsconfig.asi`: the vendor prefix says nothing. */
internal fun shortPackageName(pkg: String): String =
    listOf("com.google.android.", "com.android.", "com.qualcomm.", "com.qti.", "android.", "com.")
        .firstOrNull { pkg.startsWith(it) && pkg.length > it.length }?.let { pkg.removePrefix(it) } ?: pkg
