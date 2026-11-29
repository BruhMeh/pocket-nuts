package com.brumeh.pocketnuts

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.brumeh.pocketnuts.debloat.DebloatScreen
import com.brumeh.pocketnuts.optimize.FixesScreen
import com.brumeh.pocketnuts.optimize.OptimizeScreen
import com.brumeh.pocketnuts.tdp.PerformanceScreen
import com.brumeh.pocketnuts.ui.HomeScreen
import com.brumeh.pocketnuts.ui.theme.PocketNutsTheme

enum class Screen { HOME, DEBLOAT, OPTIMIZE, FIXES, PERFORMANCE }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PocketNutsTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }
                when (screen) {
                    Screen.HOME -> HomeScreen(onOpen = { screen = it })
                    Screen.DEBLOAT -> DebloatScreen(onBack = { screen = Screen.HOME })
                    Screen.OPTIMIZE -> OptimizeScreen(onBack = { screen = Screen.HOME })
                    Screen.FIXES -> FixesScreen(onBack = { screen = Screen.HOME })
                    Screen.PERFORMANCE -> PerformanceScreen(onBack = { screen = Screen.HOME })
                }
            }
        }
    }
}
