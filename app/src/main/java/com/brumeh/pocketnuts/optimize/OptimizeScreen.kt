package com.brumeh.pocketnuts.optimize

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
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
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.brumeh.pocketnuts.tdp.ChargeBackend
import com.brumeh.pocketnuts.tdp.ChargeLimit
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.ui.SectionCard
import com.brumeh.pocketnuts.ui.theme.OkColor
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

    // Long jobs (AoT compile) die with the xsu client, so keep the screen on while they run.
    val view = LocalView.current
    DisposableEffect(s.maintenanceRunning) {
        view.keepScreenOn = s.maintenanceRunning != null
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (fixes) R.string.tool_fixes else R.string.tool_optimize)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (s.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    IconButton(onClick = vm::load, enabled = !s.anyRunning) {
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
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    s.noAccess -> Muted(stringResource(R.string.debloat_no_access))
                    s.loadFailed && s.items.isEmpty() -> Muted(stringResource(R.string.opt_load_failed))
                    s.items.isEmpty() -> Muted(stringResource(R.string.loading))
                    else -> {
                        SummaryCard(s, vm, fixes)
                        OptSection.entries.forEach { section ->
                            // What this device cannot use goes last, out of the way.
                            val items = s.items.filter { it.item.section == section }.sortedBy { it.status == ItemStatus.UNAVAILABLE }
                            if (items.isNotEmpty()) SectionCard(stringResource(section.labelRes)) {
                                items.forEachIndexed { i, item ->
                                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                                    ItemRow(item, busy = item.item.id in s.busy, failed = s.failedItem == item.item.id, enabled = !s.bulkRunning) {
                                        vm.toggle(item)
                                    }
                                }
                            }
                        }
                        if (!fixes && s.chargeBackend != null) ChargeCard(s, vm)
                        if (!fixes && s.hasRoot) DisplayCard(s, vm)
                        if (!fixes) MaintenanceCard(s, vm)
                    }
                }
            }
        }
    }

    // Back from Developer options (manual fixes) or anywhere else: re-read the device.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (!s.anyRunning && s.items.isNotEmpty()) vm.load() }

    s.guide?.let { (item, turnOn) ->
        val context = LocalContext.current
        val steps = if (turnOn) item.manualStepsOnRes else item.manualStepsOffRes
        AlertDialog(
            onDismissRequest = vm::dismissGuide,
            title = { Text(stringResource(item.titleRes)) },
            text = { steps?.let { Text(stringResource(it)) } },
            confirmButton = {
                Button(onClick = {
                    vm.dismissGuide()
                    item.manualSettingsAction?.let { action ->
                        // No NEW_TASK: it would join an existing Settings task, and Back would walk
                        // that task's history instead of returning here (seen on the PAM).
                        runCatching { context.startActivity(Intent(action)) }
                    }
                }) { Text(stringResource(R.string.fix_open_dev_options)) }
            },
            dismissButton = { TextButton(onClick = vm::dismissGuide) { Text(stringResource(R.string.cancel)) } },
        )
    }

    s.confirmMaintenance?.let { action ->
        AlertDialog(
            onDismissRequest = vm::dismissMaintenanceConfirm,
            title = { Text(stringResource(action.titleRes)) },
            text = { Text(stringResource(action.descRes)) },
            confirmButton = { Button(onClick = vm::runMaintenance) { Text(stringResource(R.string.maint_run)) } },
            dismissButton = { TextButton(onClick = vm::dismissMaintenanceConfirm) { Text(stringResource(R.string.cancel)) } },
        )
    }
    s.maintenanceResult?.let { (action, result) ->
        AlertDialog(
            onDismissRequest = vm::dismissMaintenanceResult,
            title = { Text(stringResource(action.titleRes)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (result.failed.isEmpty()) stringResource(R.string.result_ok, result.ok)
                        else stringResource(R.string.result_failures, result.ok, result.failed.size),
                    )
                    result.failed.take(10).forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = { Button(onClick = vm::dismissMaintenanceResult) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
private fun Muted(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryCard(s: OptimizeUiState, vm: OptimizeViewModel, fixes: Boolean) {
    SectionCard(stringResource(if (fixes) R.string.fix_summary else R.string.opt_summary, s.appliedCount, s.applicableCount)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.applyAll(true) }, enabled = !s.anyRunning) { Text(stringResource(R.string.opt_apply_all)) }
            OutlinedButton(onClick = { vm.applyAll(false) }, enabled = !s.anyRunning) { Text(stringResource(R.string.opt_undo_all)) }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = s.reapplyAtBoot, role = Role.Switch, onValueChange = vm::setReapplyAtBoot)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.opt_reapply_boot))
                Text(
                    stringResource(if (s.hasRoot) R.string.opt_reapply_boot_desc else R.string.opt_reapply_boot_no_root),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s.hasRoot) MaterialTheme.colorScheme.onSurfaceVariant else WarnColor,
                )
            }
            Switch(checked = s.reapplyAtBoot, onCheckedChange = null)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemRow(state: ItemState, busy: Boolean, failed: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val item = state.item
    val available = state.status != ItemStatus.UNAVAILABLE
    val checked = state.status == ItemStatus.APPLIED
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(
                value = checked,
                enabled = available && !busy && enabled,
                role = Role.Switch,
                onValueChange = { onToggle() },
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
            Text(
                stringResource(item.descRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusBadge(state.status)
                if (item.volatile) Badge(stringResource(R.string.opt_badge_volatile), MaterialTheme.colorScheme.secondary)
                if (item.needsReboot) Badge(stringResource(R.string.opt_badge_reboot), MaterialTheme.colorScheme.secondary)
                if (item.extra) Badge(stringResource(R.string.opt_badge_extra), MaterialTheme.colorScheme.primary)
                if (failed) Badge(stringResource(R.string.opt_badge_failed), MaterialTheme.colorScheme.error)
            }
        }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(52.dp, 32.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Switch(checked = checked, onCheckedChange = null, enabled = available && enabled)
        }
    }
}

@Composable
private fun StatusBadge(status: ItemStatus) {
    val (res, color) = when (status) {
        ItemStatus.APPLIED -> R.string.opt_status_applied to OkColor
        ItemStatus.PARTIAL -> R.string.opt_status_partial to WarnColor
        ItemStatus.NOT_APPLIED -> R.string.opt_status_not_applied to MaterialTheme.colorScheme.onSurfaceVariant
        ItemStatus.UNAVAILABLE -> R.string.opt_status_unavailable to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Badge(stringResource(res), color)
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
private fun ChargeCard(s: OptimizeUiState, vm: OptimizeViewModel) {
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val c = s.charge
    SectionCard(stringResource(R.string.charge_title)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.charge_limit_switch), Modifier.weight(1f))
            Switch(
                checked = c.enabled,
                onCheckedChange = { on ->
                    // The fast-charger warning is a notification.
                    if (on && Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    vm.setChargeLimit(on)
                },
            )
        }
        var level by remember(c.limit) { mutableFloatStateOf(c.limit.toFloat()) }
        Text(stringResource(R.string.charge_limit_value, level.roundToInt()), color = if (c.enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(
            value = level,
            onValueChange = { level = (it / 5).roundToInt() * 5f },
            onValueChangeFinished = { vm.setChargeLevel(level.roundToInt()) },
            valueRange = ChargeLimit.MIN.toFloat()..ChargeLimit.MAX.toFloat(),
            steps = (ChargeLimit.MAX - ChargeLimit.MIN) / 5 - 1,
            enabled = c.enabled,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.charge_bypass), Modifier.weight(1f))
            Switch(checked = c.bypass, onCheckedChange = vm::setBypass, enabled = c.enabled)
        }
        val limit = level.roundToInt()
        Text(
            if (c.bypass) stringResource(R.string.charge_bypass_desc, limit)
            else stringResource(R.string.charge_resume_desc, limit, limit - ChargeLimit.RESUME_GAP),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (s.chargeBackend == ChargeBackend.QCOM) {
            Text(stringResource(R.string.charge_fast_warning), style = MaterialTheme.typography.bodySmall, color = WarnColor)
        }
    }
}

@Composable
private fun DisplayCard(s: OptimizeUiState, vm: OptimizeViewModel) {
    SectionCard(stringResource(R.string.disp_title)) {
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
            valueRange = 1f..1.5f,
            steps = 9,
        )
        Text(
            stringResource(R.string.disp_saturation_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (s.saturation != 1f) TextButton(onClick = { vm.setSaturation(1f) }) { Text(stringResource(R.string.disp_reset)) }
    }
}

@Composable
private fun MaintenanceCard(s: OptimizeUiState, vm: OptimizeViewModel) {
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
            Text(stringResource(R.string.maint_keep_open), style = MaterialTheme.typography.bodySmall, color = WarnColor)
            OutlinedButton(onClick = vm::cancelMaintenance) { Text(stringResource(R.string.cancel)) }
            return@SectionCard
        }
        MaintenanceAction.entries.forEachIndexed { i, action ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(action.titleRes), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(action.descRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                OutlinedButton(onClick = { vm.askMaintenance(action) }, enabled = !s.anyRunning) {
                    Text(stringResource(R.string.maint_run))
                }
            }
        }
    }
}
