package com.brumeh.pocketnuts.tdp

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brumeh.pocketnuts.MainActivity
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.ui.theme.PocketNutsTheme

/**
 * A small window over the game: the AutoTDP target and mode, fan and overlay of the game in
 * front, changed without leaving it. Opened from its Quick Settings tile or the notification, so
 * no Accessibility service is needed; the D-pad works in it and B closes it.
 */
class QuickPanelActivity : ComponentActivity() {
    private val repo get() = (application as PocketNutsApp).tdp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The game, read before this window comes to the front and the next cycle sees Pocket Nuts.
        val key = savedInstanceState?.getString(KEY) ?: repo.runtime.value.let { r -> r.activeProfile ?: r.foreground }
            ?.takeIf { it != packageName }
        intent.putExtra(KEY, key)
        setContent {
            PocketNutsTheme {
                // The service was not running, so it does not know the game: ask the window stack.
                var game by rememberSaveable { mutableStateOf(key) }
                var looked by rememberSaveable { mutableStateOf(key != null) }
                LaunchedEffect(Unit) {
                    if (!looked) {
                        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                            ?.activityInfo?.packageName
                        game = repo.appBehind(setOfNotNull(home))
                        intent.putExtra(KEY, game)
                        looked = true
                    }
                }
                if (looked) Panel(game)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY, intent.getStringExtra(KEY))
    }

    // The game keeps its profile while this window covers it.
    override fun onResume() {
        super.onResume()
        repo.holdProfile = true
    }

    override fun onPause() {
        repo.holdProfile = false
        super.onPause()
    }

    /** Sections on screen (index → requester) and the one holding focus, for L1/R1. */
    private val sections = mutableMapOf<Int, FocusRequester>()
    private var focused = -1

    @Composable
    private fun Section(index: Int, content: @Composable () -> Unit) {
        val requester = remember { FocusRequester() }
        DisposableEffect(index) {
            sections[index] = requester
            onDispose { sections.remove(index) }
        }
        Column(Modifier.focusRequester(requester).onFocusChanged { if (it.hasFocus) focused = index }.focusGroup()) { content() }
    }

    @Composable
    private fun Panel(key: String?) {
        val settings by repo.settings.collectAsStateWithLifecycle()
        val runtime by repo.runtime.collectAsStateWithLifecycle()
        val caps = settings.capsFor(key?.takeIf { it in settings.games })
        // A game without a profile gets one, from the default caps, on its first change.
        fun edit(transform: (ClockCaps) -> ClockCaps) = repo.update { s ->
            if (key == null) s.copy(default = transform(s.default))
            else s.copy(games = s.games + (key to transform(s.games[key] ?: s.default)))
        }
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)
                    // L1/R1 jump between sections, as the bumpers switch tabs in other handheld panels.
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val step = when (e.key) {
                            Key.ButtonR1 -> 1
                            Key.ButtonL1 -> -1
                            else -> return@onPreviewKeyEvent false
                        }
                        val shown = sections.keys.sorted()
                        val i = shown.indexOf(focused)
                        shown.getOrNull((if (i < 0) 0 else i + step).mod(shown.size))?.let { sections[it]?.requestFocus() }
                        true
                    },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val name = key?.let { PcGames.label(packageManager, it, repo.pcGames.value) } ?: stringResource(R.string.tdp_default)
                Text(name, style = MaterialTheme.typography.titleLarge)
                if (key != null && key !in settings.games) Muted(stringResource(R.string.panel_new_profile))
                if (!settings.enabled) Muted(stringResource(R.string.panel_control_off))
                runtime.fps?.let { fps -> Mono(stringResource(R.string.panel_fps, "%.0f".format(fps))) }
                Section(0) {
                    AutoRow(
                        displayRates().maxOrNull() ?: 60,
                        caps.autoFps,
                        caps.autoStyle,
                        compact = true,
                        onSet = { fps -> edit { it.copy(autoFps = fps) } },
                        onStyle = { style -> edit { it.copy(autoStyle = style) } },
                    )
                }
                if (repo.fanDriver != null) Section(1) { FanRow(caps.fan, runtime.fanCustom, compact = true) { mode -> edit { it.copy(fan = mode) } } }
                if (key != null) Section(2) { OverlayRow(caps.overlay, compact = true) { mode -> edit { it.copy(overlay = mode) } } }
                Section(3) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        startActivity(Intent(this@QuickPanelActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    }) { Text(stringResource(R.string.panel_open_app)) }
                    TextButton(onClick = ::finish) { Text(stringResource(R.string.panel_close)) }
                }
                }
            }
        }
    }

    companion object {
        private const val KEY = "game"

        fun intent(context: Context): Intent =
            Intent(context, QuickPanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        fun pendingIntent(context: Context): PendingIntent =
            PendingIntent.getActivity(context, 1, intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** Opens the quick panel over the game in front. */
class QuickPanelTile : GameTile() {
    override fun draw(tile: Tile) {
        tile.state = Tile.STATE_INACTIVE
        tile.subtitle = profileLabel()
    }

    override fun onClick() {
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(QuickPanelActivity.pendingIntent(this))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(QuickPanelActivity.intent(this))
        }
    }
}
