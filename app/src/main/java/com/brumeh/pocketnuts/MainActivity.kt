package com.brumeh.pocketnuts

import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.pocketnuts.debloat.DebloatScreen
import com.brumeh.pocketnuts.battery.BatteryScreen
import com.brumeh.pocketnuts.optimize.FixesScreen
import com.brumeh.pocketnuts.optimize.OptimizeScreen
import com.brumeh.pocketnuts.tdp.PerformanceScreen
import com.brumeh.pocketnuts.ui.HomeScreen
import com.brumeh.pocketnuts.ui.HomeState
import com.brumeh.pocketnuts.ui.HomeViewModel
import com.brumeh.pocketnuts.ui.OnboardingScreen
import com.brumeh.pocketnuts.ui.theme.PocketNutsTheme

enum class Screen { HOME, DEBLOAT, OPTIMIZE, PERFORMANCE, BATTERY, DEVICE, SETUP }

class MainActivity : ComponentActivity() {
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("ui", Context.MODE_PRIVATE)
        setContent {
            PocketNutsTheme {
                val home: HomeViewModel = viewModel()
                val hs by home.state.collectAsStateWithLifecycle()
                var screen by rememberSaveable {
                    mutableStateOf(if (prefs.getBoolean(KEY_ONBOARDED, false)) Screen.HOME else Screen.SETUP)
                }
                // Opened again from the home screen: straight to the access step.
                var setupAtAccess by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) { if (!hs.backends.checked) home.refresh() }
                val toHome = { screen = Screen.HOME }
                BackHandler(enabled = screen != Screen.HOME && screen != Screen.SETUP) { toHome() }

                val content: @Composable () -> Unit = {
                    when (screen) {
                        Screen.SETUP -> OnboardingScreen(
                            vm = home,
                            startAtAccess = setupAtAccess,
                            onFinish = { target ->
                                prefs.edit { putBoolean(KEY_ONBOARDED, true) }
                                screen = target
                            },
                        )
                        Screen.HOME -> HomeScreen(
                            onOpen = { target ->
                                setupAtAccess = target == Screen.SETUP
                                screen = target
                            },
                            vm = home,
                        )
                        Screen.DEBLOAT -> DebloatScreen(onBack = toHome)
                        Screen.OPTIMIZE -> OptimizeScreen(onBack = toHome)
                        Screen.BATTERY -> BatteryScreen(onBack = toHome)
                        Screen.DEVICE -> FixesScreen(onBack = toHome)
                        Screen.PERFORMANCE -> PerformanceScreen(onBack = toHome)
                    }
                }
                // Most of these handhelds are held sideways: there the sections stay one press away.
                val cfg = LocalConfiguration.current
                // Semantics only (invisible): exposes Modifier.testTag as a resource-id for uiautomator.
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                    if (screen != Screen.SETUP && cfg.screenWidthDp >= 600 && cfg.screenWidthDp > cfg.screenHeightDp) {
                        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            // With the D-pad, a section picked in the side bar takes the focus, so the
                            // next press acts on the screen instead of moving down the bar.
                            val focus = LocalFocusManager.current
                            val inputMode = LocalInputModeManager.current
                            var enter by remember { mutableStateOf(false) }
                            LaunchedEffect(screen, enter) {
                                if (enter) {
                                    delay(200)
                                    focus.moveFocus(FocusDirection.Right)
                                    enter = false
                                }
                            }
                            SideRail(screen, hs) {
                                screen = it
                                // Not Debloat: its first control is the search field, and focusing it pops the keyboard.
                                enter = inputMode.inputMode == InputMode.Keyboard && it != Screen.DEBLOAT
                            }
                            Box(Modifier.weight(1f)) { content() }
                        }
                    } else {
                        content()
                    }
                }
            }
        }
    }

    // Immersive, like the games around it: the 480 dp height is the scarce side on these screens,
    // and the status bar would flash each time focus moves between a game and this app.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val KEY_ONBOARDED = "onboarded"
    }
}

@Composable
private fun SideRail(current: Screen, hs: HomeState, onSelect: (Screen) -> Unit) {
    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        // Short screens (Pocket MICRO 2): no logo, and the items scroll instead of being cut off.
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        if (LocalConfiguration.current.screenHeightDp >= 480) {
            Spacer(Modifier.height(8.dp))
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(8.dp))
        }
        RailItem(Screen.HOME, current, Icons.Default.Home, R.string.nav_home, true, onSelect)
        RailItem(Screen.DEBLOAT, current, Icons.Default.DeleteSweep, R.string.tool_debloat, hs.canDebloat, onSelect)
        RailItem(Screen.OPTIMIZE, current, Icons.Default.Speed, R.string.nav_optimize, hs.canOptimize, onSelect)
        RailItem(Screen.PERFORMANCE, current, Icons.Default.Tune, R.string.tool_performance, hs.canPerformance, onSelect)
        RailItem(Screen.BATTERY, current, Icons.Default.BatteryChargingFull, R.string.nav_battery, hs.canBattery, onSelect)
        RailItem(Screen.DEVICE, current, Icons.Default.Build, R.string.nav_device, hs.canDevice, onSelect)
        }
    }
}

@Composable
private fun RailItem(
    target: Screen,
    current: Screen,
    icon: ImageVector,
    label: Int,
    enabled: Boolean,
    onSelect: (Screen) -> Unit,
) {
    NavigationRailItem(
        selected = current == target,
        onClick = { onSelect(target) },
        icon = { Icon(icon, null) },
        // Medium, not the scale's bold: "Performance" in bold filled the 80 dp rail edge to edge.
        label = { Text(stringResource(label), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1) },
        enabled = enabled,
    )
}
