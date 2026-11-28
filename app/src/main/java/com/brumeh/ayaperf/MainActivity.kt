package com.brumeh.ayaperf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.brumeh.ayaperf.ui.HomeScreen
import com.brumeh.ayaperf.ui.theme.AyaPerfTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AyaPerfTheme {
                HomeScreen()
            }
        }
    }
}
