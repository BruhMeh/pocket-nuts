@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.brumeh.pocketnuts.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import android.view.ViewTreeObserver
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.focusable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.Screen
import com.brumeh.pocketnuts.optimize.OptimizationCatalog
import com.brumeh.pocketnuts.shell.ShizukuSetupState
import com.brumeh.pocketnuts.shell.ShizukuState
import com.brumeh.pocketnuts.ui.theme.HeroTint
import com.brumeh.pocketnuts.ui.theme.OkColor
import com.brumeh.pocketnuts.ui.theme.WarnColor
import kotlinx.coroutines.delay

private enum class Step { WELCOME, ACCESS, READY }

private const val KEY_STEP = "onboarding_step"

/**
 * First run, kept simple for people new to all this: which device it is, system access (Shizuku
 * one step at a time, each one detected on its own), then the recommended first steps.
 */
@Composable
fun OnboardingScreen(vm: HomeViewModel, startAtAccess: Boolean, onFinish: (Screen) -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // On disk, not just in saved state: while the user is in Settings or Shizuku, low-memory
    // handhelds (DuraSpeed on the Konkr Pocket Advance) kill the app and it would start over.
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var step by rememberSaveable {
        mutableStateOf(if (startAtAccess) Step.ACCESS else Step.entries.getOrElse(prefs.getInt(KEY_STEP, 0)) { Step.WELCOME })
    }
    LaunchedEffect(step) { prefs.edit { putInt(KEY_STEP, step.ordinal) } }
    LaunchedEffect(s.reportIntent) {
        s.reportIntent?.let { intent ->
            runCatching { context.startActivity(Intent.createChooser(intent, null)) }
            vm.reportShown()
        }
    }
    // Back from Settings, Shizuku or the installer.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshAccess() }

    // Each step starts at its title, not where the previous one was scrolled to.
    val scroll = rememberScrollState()
    // Each step starts on its primary control, so the first A goes on: Welcome's Continue, which stays on
    // screen at the bottom, the Access step's action (it only exists once access is checked, so the step
    // also asks for it then), Ready's Home. Left to Android, focus went to the last button, the page down.
    val top = remember { FocusRequester() }
    val next = remember { FocusRequester() }
    val home = remember { FocusRequester() }
    val action = remember { FocusRequester() }
    val start = when (step) {
        Step.WELCOME -> next
        Step.READY -> home
        Step.ACCESS -> action
    }
    val inputMode = LocalInputModeManager.current
    val focusIn = remember { booleanArrayOf(false) }
    val dotsFocused = remember { booleanArrayOf(false) }
    LaunchedEffect(step) {
        if (inputMode.inputMode == InputMode.Keyboard) start.placeFocus()
        scroll.scrollTo(0)
    }
    // The app opens in touch mode, where a focus request is dropped: focus on the first D-pad press.
    val view = LocalView.current
    DisposableEffect(view, start) {
        // Not only without focus: Compose's own first focus lands on the invisible step dots. Asked again a
        // frame later and when the window gets focus: on Android 12 (Konkr Pocket Block) the first request
        // came before the window had focus and was dropped, so only the second key placed it.
        val place = { runCatching { start.requestFocus() } }
        // Nothing focused yet, or only the step dots: a retry must not undo a key that already moved focus on.
        val unplaced = { !focusIn[0] || dotsFocused[0] }
        val listener = ViewTreeObserver.OnTouchModeChangeListener { touch ->
            if (!touch) {
                place()
                view.post { if (unplaced()) place() }
            }
        }
        val windowFocus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused && !view.isInTouchMode) view.post { if (unplaced()) place() }
        }
        view.viewTreeObserver.addOnTouchModeChangeListener(listener)
        view.viewTreeObserver.addOnWindowFocusChangeListener(windowFocus)
        onDispose {
            view.viewTreeObserver.removeOnTouchModeChangeListener(listener)
            view.viewTreeObserver.removeOnWindowFocusChangeListener(windowFocus)
        }
    }

    Scaffold(
        Modifier.onFocusChanged { focusIn[0] = it.hasFocus },
        bottomBar = {
            if (step == Step.WELCOME) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), contentAlignment = Alignment.CenterEnd) {
                    Button(onClick = { step = Step.ACCESS }, modifier = Modifier.control().focusRequester(next).testTag("ob_continue")) {
                        Text(stringResource(R.string.ob_continue))
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 1100.dp).fillMaxWidth().verticalScroll(scroll).padding(bottom = PaneEnd).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // Read out when it takes the focus, instead of an empty stop.
                val dots = stringResource(R.string.ob_step_of, step.ordinal + 1, Step.entries.size)
                Box(Modifier.focusRequester(top).onFocusChanged { dotsFocused[0] = it.isFocused }.focusable().semantics { contentDescription = dots }) { StepDots(step.ordinal) }
                when (step) {
                    Step.WELCOME -> Welcome(s, vm, rememberReportSaver(vm))
                    Step.ACCESS -> Access(s, vm, action, onDone = { step = Step.READY })
                    Step.READY -> Ready(s, home, onFinish)
                }
            }
        }
    }
}

@Composable
private fun StepDots(current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            Box(
                Modifier
                    .height(10.dp)
                    .width(if (i == current) 28.dp else 10.dp)
                    .background(
                        if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        CircleShape,
                    ),
            )
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Welcome(s: HomeState, vm: HomeViewModel, onSave: () -> Unit) {
    val p = s.profile
    BoxWithConstraints {
        val wide = maxWidth >= 720.dp
        // About 480 dp tall: the drawing beside the name, so "Continue" is not two screens down.
        val short = !wide && LocalConfiguration.current.screenHeightDp < 520
        val device: @Composable () -> Unit = {
            val pill: @Composable () -> Unit = {
                Pill(
                    stringResource(if (p != null) R.string.ob_recognized else R.string.ob_generic),
                    if (p != null) OkColor else WarnColor,
                    if (p != null) Icons.Default.CheckCircle else Icons.Default.Warning,
                )
            }
            val texts: @Composable () -> Unit = {
                Text(
                    stringResource(if (p != null) R.string.ob_found else R.string.ob_not_listed).uppercase(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    p?.name ?: s.info.model,
                    style = if (short) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Medium,
                    textAlign = if (short) TextAlign.Start else TextAlign.Center,
                )
                if (!short) pill()
            }
            if (short) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    DeviceDrawing(p, Modifier.size(width = 160.dp, height = 100.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { texts() }
                }
                // Beside the drawing it wrapped to two lines (DMG); under it the line is wide enough.
                pill()
            } else {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DeviceDrawing(p, Modifier.size(width = 240.dp, height = 150.dp))
                    texts()
                }
            }
        }
        val features: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Panel {
                    Text(stringResource(R.string.ob_can_do), style = MaterialTheme.typography.titleMedium)
                    s.debloatCount?.let {
                        Feature(
                            true,
                            stringResource(R.string.ob_debloat),
                            stringResource(if (p != null) R.string.ob_debloat_sub else R.string.ob_debloat_generic, it),
                        )
                    }
                    Feature(true, stringResource(R.string.ob_optimize), stringResource(R.string.ob_optimize_sub))
                    p?.fixes.orEmpty().mapNotNull { OptimizationCatalog.byId(it) }.forEach {
                        Feature(true, stringResource(it.titleRes), stringResource(R.string.ob_fix_sub))
                    }
                    if (s.backends.checked) {
                        val viaMode = !s.backends.hasRoot && p?.clocksViaAyaneoMode == true
                        Feature(
                            s.backends.hasRoot || viaMode,
                            stringResource(R.string.ob_limits),
                            stringResource(
                                when {
                                    s.backends.hasRoot -> R.string.ob_limits_sub
                                    viaMode -> R.string.ob_limits_shizuku
                                    else -> R.string.ob_limits_no_root
                                },
                            ),
                        )
                    }
                }
                if (p == null) {
                    Panel(tint = HeroTint) {
                        Text(stringResource(R.string.ob_help_title), style = MaterialTheme.typography.titleMedium)
                        Muted(stringResource(R.string.ob_help_sub))
                        ButtonGroup {
                            OutlinedButton(onClick = vm::openIssue, enabled = !s.reportBusy, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.open_issue)) }
                            OutlinedButton(onClick = vm::shareReport, enabled = !s.reportBusy, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.share_report)) }
                            OutlinedButton(onClick = onSave, enabled = !s.reportBusy, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.save_report)) }
                        }
                        ReportStatus(s, vm)
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(if (short) 16.dp else 24.dp)) {
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { device() }
                    Box(Modifier.weight(1f)) { features() }
                }
            } else {
                device()
                features()
            }
        }
    }
}

@Composable
private fun Access(s: HomeState, vm: HomeViewModel, action: FocusRequester, onDone: () -> Unit) {
    val b = s.backends
    val inputMode = LocalInputModeManager.current
    // The action appears with the check: it takes the first focus then, a frame after it is composed.
    LaunchedEffect(b.checked) {
        if (b.checked && inputMode.inputMode == InputMode.Keyboard) { withFrameNanos { }; action.placeFocus() }
    }
    // Root (xsu or su) or a ready Shizuku: nothing to set up.
    LaunchedEffect(b.checked, b.hasShell) { if (b.checked && b.hasShell) onDone() }
    val context = LocalContext.current
    val setup by vm.shizukuSetup.collectAsStateWithLifecycle()
    // The Settings switches and Shizuku change outside the app: look again every second and a half.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            vm.refreshAccess()
            tick++
        }
    }
    val developer = remember(tick) { globalOn(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) }
    val wireless = remember(tick) { globalOn(context, "adb_wifi_enabled") }

    val installed = b.shizuku != ShizukuState.NOT_INSTALLED
    val running = b.shizuku == ShizukuState.NO_PERMISSION || b.shizuku == ShizukuState.READY
    val done = listOf(installed, developer || running, wireless || running, running, b.shizuku == ShizukuState.READY)
    val current = done.indexOfFirst { !it }.takeIf { it >= 0 } ?: done.lastIndex

    Text(stringResource(R.string.ob_access_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
    Muted(stringResource(R.string.ob_access_sub))
    if (s.backends.agentdStopped) WarnLine(stringResource(R.string.agentd_stopped), MaterialTheme.typography.bodyMedium)
    if (!b.checked) {
        CircularProgressIndicator()
        return
    }
    val titles = listOf(
        R.string.ob_s1_title, R.string.ob_s2_title, R.string.ob_s3_title, R.string.ob_s4_title, R.string.ob_s5_title,
    )
    BoxWithConstraints {
        val wide = maxWidth >= 720.dp
        val list: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                titles.forEachIndexed { i, t -> StepRow(i + 1, stringResource(t), done[i], i == current) }
            }
        }
        val detail: @Composable () -> Unit = {
            Panel {
                Text(
                    stringResource(R.string.ob_step_of, current + 1, titles.size).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(stringResource(titles[current]), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(
                        listOf(R.string.ob_s1_how, R.string.ob_s2_how, R.string.ob_s3_how, R.string.ob_s4_how, R.string.ob_s5_how)[current],
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (current == 0) InstallProgress(setup)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val busy = current == 0 && (setup is ShizukuSetupState.Downloading || setup is ShizukuSetupState.Installing)
                    val ring = busyRing(busy)
                    Button(
                        onClick = {
                            if (!busy) when (current) {
                                0 -> vm.installShizuku()
                                1 -> open(context, Settings.ACTION_DEVICE_INFO_SETTINGS)
                                2 -> open(context, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                3 -> vm.openShizuku()
                                else -> vm.requestShizukuPermission()
                            }
                        },
                        enabled = ring.enabled,
                        modifier = Modifier.control().focusRequester(action).then(ring.modifier).testTag("ob_access_action"),
                    ) {
                        Text(
                            stringResource(
                                listOf(R.string.ob_s1_do, R.string.ob_s2_do, R.string.ob_s3_do, R.string.ob_s4_do, R.string.ob_s5_do)[current],
                            ),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Muted(stringResource(R.string.ob_checking))
                    }
                }
            }
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Box(Modifier.weight(0.8f)) { list() }
                Box(Modifier.weight(1.2f)) { detail() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                detail()
                list()
            }
        }
    }
    // AYANEO/Konkr with no app root: offer the root-Shizuku path. Not where the steps above already give root.
    if (s.info.isAyaneoFamily && !s.backends.hasRoot && !s.backends.ytsu) {
        Panel(tint = HeroTint) {
            Text(stringResource(R.string.ob_rootsz_title), style = MaterialTheme.typography.titleMedium)
            Muted(stringResource(R.string.ob_rootsz_sub))
            val saved = s.rootStarterPath
            if (saved == null) {
                Button(
                    onClick = vm::saveRootStarter,
                    enabled = s.backends.shizuku != ShizukuState.NOT_INSTALLED,
                    modifier = Modifier.control().testTag("ob_rootsz_save"),
                ) { Text(stringResource(R.string.ob_rootsz_save)) }
                if (s.backends.shizuku == ShizukuState.NOT_INSTALLED) Muted(stringResource(R.string.ob_rootsz_need_shizuku))
            } else {
                Text(stringResource(R.string.ob_rootsz_steps, saved), style = MaterialTheme.typography.bodyLarge)
                ButtonGroup {
                    OutlinedButton(onClick = vm::openShizuku, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.shizuku_open)) }
                    Button(onClick = vm::requestShizukuPermission, modifier = Modifier.control().weight(1f)) { Text(stringResource(R.string.ob_s5_do)) }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RingGap), verticalAlignment = Alignment.CenterVertically) {
        // The text wraps, not the button: on a small screen it squeezed the button and touched its ring.
        Box(Modifier.weight(1f)) { Muted(stringResource(R.string.ob_root_hint)) }
        TextButton(onClick = onDone, modifier = Modifier.control().testTag("ob_skip")) { Text(stringResource(R.string.ob_skip)) }
    }
}

@Composable
private fun InstallProgress(setup: ShizukuSetupState) {
    when (setup) {
        is ShizukuSetupState.Downloading -> {
            val p = setup.progress
            if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        ShizukuSetupState.Installing -> Muted(stringResource(R.string.shizuku_installing))
        ShizukuSetupState.WaitingForUser -> Muted(stringResource(R.string.shizuku_waiting_user))
        is ShizukuSetupState.Failed -> Text(
            if (setup.offline) stringResource(R.string.ob_s1_offline) else stringResource(R.string.shizuku_failed, setup.reason),
            color = if (setup.offline) WarnColor else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        else -> Unit
    }
}

@Composable
private fun StepRow(n: Int, title: String, done: Boolean, current: Boolean) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (current) HeroTint else Color.Transparent, shape)
            .border(2.dp, if (current) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(30.dp)
                .background(
                    when {
                        done -> OkColor.copy(alpha = 0.18f)
                        current -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(Icons.Default.Check, null, tint = OkColor, modifier = Modifier.size(18.dp))
            else Text("$n", color = if (current) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (current) FontWeight.Medium else FontWeight.Normal,
            color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Ready(s: HomeState, home: FocusRequester, onFinish: (Screen) -> Unit) {
    val b = s.backends
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(
            if (b.hasShell) Icons.Default.Check else Icons.Default.Warning,
            null,
            tint = if (b.hasShell) OkColor else WarnColor,
            modifier = Modifier
                .size(52.dp)
                .background((if (b.hasShell) OkColor else WarnColor).copy(alpha = 0.16f), CircleShape)
                .padding(12.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(if (b.hasShell) R.string.ob_ready_title else R.string.ob_limited_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
            )
            Muted(
                stringResource(
                    when {
                        b.hasRoot -> R.string.ob_ready_root
                        b.hasShell -> R.string.ob_ready_shizuku
                        else -> R.string.ob_limited_sub
                    },
                ),
            )
        }
    }
    if (b.hasShell) {
        Text(stringResource(R.string.ob_first_steps), style = MaterialTheme.typography.titleMedium)
        BoxWithConstraints {
            val wide = maxWidth >= 720.dp
            val cards = buildList<@Composable (Modifier) -> Unit> {
                if (s.canDebloat) add { m -> FirstStep(m, Icons.Default.DeleteSweep, R.string.ob_debloat, R.string.ob_rec_debloat) { onFinish(Screen.DEBLOAT) } }
                add { m -> FirstStep(m, Icons.Default.Speed, R.string.ob_optimize, R.string.ob_rec_optimize) { onFinish(Screen.OPTIMIZE) } }
                if (s.profile?.fixes.orEmpty().isNotEmpty() && s.canDevice) add { m -> FirstStep(m, Icons.Default.Build, R.string.tool_fixes, R.string.ob_rec_fixes) { onFinish(Screen.DEVICE) } }
                if (s.canPerformance) add { m -> FirstStep(m, Icons.Default.Tune, R.string.tool_performance, R.string.ob_rec_performance) { onFinish(Screen.PERFORMANCE) } }
            }
            if (wide) {
                Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { cards.forEach { it(Modifier.fillMaxWidth()) } }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        // The text takes what the button leaves: before, a long one squeezed the button's label.
        Box(Modifier.weight(1f)) { Muted(stringResource(R.string.ob_later)) }
        Button(onClick = { onFinish(Screen.HOME) }, modifier = Modifier.control().focusRequester(home).testTag("ob_home")) { Text(stringResource(R.string.ob_home)) }
    }
}

@Composable
private fun FirstStep(modifier: Modifier, icon: ImageVector, title: Int, sub: Int, onOpen: () -> Unit) {
    Card(
        modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Muted(stringResource(sub))
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onOpen, modifier = Modifier.control()) { Text(stringResource(R.string.ob_open)) }
        }
    }
}

@Composable
private fun Feature(ok: Boolean, title: String, sub: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            if (ok) Icons.Default.Check else Icons.Default.Close,
            null,
            tint = if (ok) OkColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (ok) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
            Muted(sub)
        }
    }
}

@Composable
private fun Pill(text: String, color: Color, icon: ImageVector) {
    Row(
        Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Text(text, color = color, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Panel(tint: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = tint),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
    }
}

@Composable
private fun Muted(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

private fun globalOn(context: Context, name: String) =
    runCatching { Settings.Global.getInt(context.contentResolver, name, 0) == 1 }.getOrDefault(false)

private fun open(context: Context, action: String) {
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

