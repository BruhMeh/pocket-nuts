package com.brumeh.ayaperf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.brumeh.ayaperf.debloat.DebloatScreen
import com.brumeh.ayaperf.optimize.FixesScreen
import com.brumeh.ayaperf.optimize.OptimizeScreen
import com.brumeh.ayaperf.ui.HomeScreen
import com.brumeh.ayaperf.ui.theme.AyaPerfTheme

enum class Screen { HOME, DEBLOAT, OPTIMIZE, FIXES }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AyaPerfTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }
                when (screen) {
                    Screen.HOME -> HomeScreen(onOpen = { screen = it })
                    Screen.DEBLOAT -> DebloatScreen(onBack = { screen = Screen.HOME })
                    Screen.OPTIMIZE -> OptimizeScreen(onBack = { screen = Screen.HOME })
                    Screen.FIXES -> FixesScreen(onBack = { screen = Screen.HOME })
                }
            }
        }
    }
}
