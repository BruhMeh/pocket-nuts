package com.brumeh.pocketnuts.battery

import com.brumeh.pocketnuts.ui.PageLoading
import com.brumeh.pocketnuts.ui.LocalPageStart
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.brumeh.pocketnuts.ui.RingGap
import com.brumeh.pocketnuts.ui.Gap
import com.brumeh.pocketnuts.ui.WarnLine
import com.brumeh.pocketnuts.ui.focusRing
import com.brumeh.pocketnuts.ui.startable
import com.brumeh.pocketnuts.ui.PaneEnd
import com.brumeh.pocketnuts.ui.BackArrow
import com.brumeh.pocketnuts.ui.dpadScrollKeys
import com.brumeh.pocketnuts.ui.dpadScrollPane
import com.brumeh.pocketnuts.ui.rememberDpadScroll
import com.brumeh.pocketnuts.ui.dpadSlider
import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.device.HealthStats
import com.brumeh.pocketnuts.device.StandbyStats
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.tdp.ChargeBackend
import com.brumeh.pocketnuts.tdp.ChargeLimit
import com.brumeh.pocketnuts.tdp.ChargeSettings
import com.brumeh.pocketnuts.tdp.TdpService
import com.brumeh.pocketnuts.ui.SectionCard
import com.brumeh.pocketnuts.ui.topBarHeight
import com.brumeh.pocketnuts.ui.SwitchRow
import com.brumeh.pocketnuts.ui.theme.WarnColor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class BatteryUiState(
    val loading: Boolean = true,
    val hasShell: Boolean = false,
    val charge: ChargeSettings = ChargeSettings(),
    /** How this model limits charging, when this access can use it; null hides the card. */
    val chargeBackend: ChargeBackend? = null,
    /** See [com.brumeh.pocketnuts.tdp.ChargeController.notHeld]. */
    val chargeNotHeld: Boolean = false,
    /** See [com.brumeh.pocketnuts.tdp.ChargeController.notResumed]. */
    val chargeNotResumed: Boolean = false,
    val standby: StandbyStats? = null,
    val health: HealthStats? = null,
)

/** With the limit off nothing follows the charger any more, so what was found then is checked again with this. */
internal fun Context.notCharging() = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_NOT_CHARGING

class BatteryViewModel(app: Application) : AndroidViewModel(app) {
    private val deps = app as PocketNutsApp
    private val _state = MutableStateFlow(BatteryUiState())
    val state: StateFlow<BatteryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { deps.tdp.settings.collect { s -> _state.update { it.copy(charge = s.charge) } } }
    }

    fun load() {
        viewModelScope.launch {
            val backends = deps.shell.refresh()
            val charge = deps.charge.backend()?.takeIf { it.privilege == Privilege.SHELL || backends.hasRoot }
            val standby = if (backends.hasShell) {
                runCatching { StandbyStats.parse(deps.shell.exec(Privilege.SHELL, StandbyStats.COMMAND).output) }.getOrNull()
            } else null
            val health = if (backends.hasShell) {
                runCatching { HealthStats.parse(deps.shell.exec(Privilege.SHELL, HealthStats.COMMAND).output) }.getOrNull()
            } else null
            _state.update { it.copy(loading = false, hasShell = backends.hasShell, chargeBackend = charge, chargeNotHeld = deps.charge.notHeld, chargeNotResumed = deps.charge.notResumed && deps.notCharging(), standby = standby, health = health) }
        }
    }

    fun setChargeLimit(on: Boolean) {
        deps.tdp.update { it.copy(charge = it.charge.copy(enabled = on, bypass = it.charge.bypass && on)) }
        val ctx = getApplication<Application>()
        if (on) TdpService.start(ctx) else if (!deps.tdp.settings.value.serviceNeeded) TdpService.stop(ctx)
    }

    fun setChargeLevel(limit: Int) = deps.tdp.update { it.copy(charge = it.charge.copy(limit = limit)) }

    fun setBypass(on: Boolean) = deps.tdp.update { it.copy(charge = it.charge.copy(bypass = on && it.charge.enabled)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatteryScreen(onBack: () -> Unit, vm: BatteryViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    PageLoading(s.loading)
    LifecycleResumeEffect(Unit) {
        vm.load()
        onPauseOrDispose { }
    }
    val scroll = rememberDpadScroll()
    // Without a charge limit (Micro Classic, Block) nothing here takes focus, so no key reached the
    // D-pad scroll: then the pane itself is the focus stop, and the page's start: the first key was
    // spent on finding it.
    val paneStop = !s.loading && s.chargeBackend == null
    val pane = remember { FocusRequester() }
    val pageStart = LocalPageStart.current
    if (paneStop) DisposableEffect(pane) {
        pageStart.value = pane
        onDispose { if (pageStart.value === pane) pageStart.value = null }
    }
    Scaffold(
        modifier = Modifier.dpadScrollKeys(scroll),
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight(),
                title = { Text(stringResource(R.string.tool_battery)) },
                navigationIcon = { BackArrow(onBack) },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 900.dp).fillMaxWidth().dpadScrollPane(scroll)
                    .then(if (paneStop) Modifier.startable(pane).focusable() else Modifier)
                    .verticalScroll(scroll.state).padding(bottom = PaneEnd).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (s.chargeBackend != null) ChargeCard(s, vm)
                else if (!s.loading) SectionCard(stringResource(R.string.charge_title)) { Muted(stringResource(R.string.charge_unsupported)) }
                StandbyCard(s)
                HealthCard(s)
            }
        }
    }
}

@Composable
private fun Muted(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ChargeCard(s: BatteryUiState, vm: BatteryViewModel) {
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val c = s.charge
    SectionCard(stringResource(R.string.charge_title)) {
        SwitchRow(
            checked = c.enabled,
            onCheckedChange = { on ->
                // The fast-charger warning is a notification.
                if (on && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                vm.setChargeLimit(on)
            },
        ) { Text(stringResource(R.string.charge_limit_switch)) }
        var level by remember(c.limit) { mutableFloatStateOf(c.limit.toFloat()) }
        // Label left, value right in monospace, like every other slider.
        val tint = if (c.enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant
        Row {
            Text(stringResource(R.string.charge_limit_label), Modifier.weight(1f), color = tint)
            Text("${level.roundToInt()}%", fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = tint)
        }
        Slider(
            value = level,
            onValueChange = { level = (it / 5).roundToInt() * 5f },
            onValueChangeFinished = { vm.setChargeLevel(level.roundToInt()) },
            valueRange = ChargeLimit.MIN.toFloat()..ChargeLimit.MAX.toFloat(),
            steps = (ChargeLimit.MAX - ChargeLimit.MIN) / 5 - 1,
            enabled = c.enabled,
            modifier = Modifier.focusRing(12).dpadSlider(level, ChargeLimit.MIN.toFloat()..ChargeLimit.MAX.toFloat(), 5f) {
                level = it
                vm.setChargeLevel(it.roundToInt())
            },
        )
        SwitchRow(c.bypass, vm::setBypass, enabled = c.enabled, modifier = Modifier.padding(top = RingGap - Gap)) { Text(stringResource(R.string.charge_bypass), color = tint) }
        val limit = level.roundToInt()
        Text(
            if (c.bypass) stringResource(R.string.charge_bypass_desc, limit)
            else stringResource(R.string.charge_resume_desc, limit, limit - ChargeLimit.RESUME_GAP),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (s.chargeBackend == ChargeBackend.QCOM) {
            WarnLine(stringResource(R.string.charge_fast_warning))
        }
        if (s.chargeNotResumed) WarnLine(stringResource(R.string.charge_not_resumed))
        else if (s.chargeNotHeld && s.chargeBackend != ChargeBackend.QCOM) {
            WarnLine(stringResource(R.string.charge_not_held, limit))
        }
    }
}

/** Screen-off battery use since the last charge (Android's battery stats). */
@Composable
private fun StandbyCard(state: BatteryUiState) {
    SectionCard(stringResource(R.string.section_standby)) {
        val s = state.standby
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        when {
            !state.hasShell && !state.loading -> Text(stringResource(R.string.standby_needs_shell), color = muted)
            s == null -> Text(stringResource(if (state.loading) R.string.loading else R.string.standby_no_data), color = muted)
            else -> {
                val mono = MaterialTheme.typography.bodySmall
                Text(stringResource(R.string.standby_off, "%.1f".format(s.offHours), s.deepSleepPct), fontFamily = FontFamily.Monospace, style = mono)
                Text(
                    stringResource(R.string.standby_used, s.drainPct, s.drainMah, "%.2f".format(s.pctPerHour), s.avgMa?.toString() ?: "–"),
                    fontFamily = FontFamily.Monospace,
                    style = mono,
                )
                s.standbyDays?.let { Text(stringResource(R.string.standby_estimate, "%.1f".format(it)), fontFamily = FontFamily.Monospace, style = mono) }
                Text(stringResource(R.string.standby_since_charge), color = muted, style = mono)
            }
        }
    }
}

/** Battery wear, the charger now and storage wear, from the kernel. */
@Composable
private fun HealthCard(state: BatteryUiState) {
    SectionCard(stringResource(R.string.health_title)) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        val h = state.health
        when {
            !state.hasShell && !state.loading -> Text(stringResource(R.string.standby_needs_shell), color = muted)
            h == null -> Text(stringResource(if (state.loading) R.string.loading else R.string.health_no_data), color = muted)
            else -> {
                val mono = MaterialTheme.typography.bodySmall
                @Composable fun line(text: String) = Text(text, fontFamily = FontFamily.Monospace, style = mono)
                fun or(v: Any?) = v?.toString() ?: "–"
                line(stringResource(R.string.health_battery, or(h.fullMah), or(h.designMah), h.capacityPct?.let { "$it%" } ?: "–", or(h.cycles)))
                line(
                    if (!h.chargerOnline) stringResource(R.string.health_no_charger)
                    else if (h.chargerVolts == null) stringResource(R.string.health_charger_on)
                    else stringResource(R.string.health_charger, "%.1f".format(h.chargerVolts), h.chargerAmps?.let { "%.2f".format(it) } ?: "–", h.chargerWatts?.let { "%.1f".format(it) } ?: "–"),
                )
                val wear = h.storageLevel?.let { if (it > 10) ">100%" else "${(it - 1) * 10}–${it * 10}%" } ?: "–"
                val eol = when (h.storageEol) {
                    1 -> stringResource(R.string.health_eol_normal)
                    2 -> stringResource(R.string.health_eol_warning)
                    3 -> stringResource(R.string.health_eol_urgent)
                    else -> "–"
                }
                line(stringResource(R.string.health_storage, wear, eol))
                Text(stringResource(R.string.health_source), color = muted, style = mono)
            }
        }
    }
}
