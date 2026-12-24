package com.brumeh.pocketnuts.tdp

import com.brumeh.pocketnuts.ui.PressTracker
import com.brumeh.pocketnuts.ui.control
import com.brumeh.pocketnuts.ui.RingGap
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.service.quicksettings.Tile
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.brumeh.pocketnuts.MainActivity
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.ui.SwitchRow
import com.brumeh.pocketnuts.ui.theme.PocketNutsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
                    // Opened from a tile, the app may not have checked root yet: AutoTDP and the fan need it.
                    (application as PocketNutsApp).shell.let { if (!it.status.value.checked) runCatching { it.refresh() } }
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

    /**
     * L1/R1 jump between sections, as the bumpers switch tabs in other handheld panels. Taken here,
     * not in Compose: when the panel opens nothing has focus yet, and Compose sends a key only
     * through the focused node's parents.
     */
    private val presses = PressTracker()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (presses.swallow(event.keyCode, event.action, event.repeatCount)) return true
        // Start has no action here: unhandled, its DPAD_CENTER fallback clicked the focused control.
        // Consumed (down and up); opened by a touch it only shows the focus, like the D-pad.
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_START) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && window.decorView.isInTouchMode) {
                findViewById<ViewGroup>(android.R.id.content).getChildAt(0)?.requestFocusFromTouch()
            }
            return true
        }
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_R1 -> 1
            KeyEvent.KEYCODE_BUTTON_L1 -> -1
            else -> return super.dispatchKeyEvent(event)
        }
        val shown = sections.keys.sorted()
        if (event.action == KeyEvent.ACTION_DOWN && shown.isNotEmpty()) {
            // Read before leaving touch mode, which focuses the first section on its own.
            val i = shown.indexOf(focused)
            // Opened by a touch (the tile), the window is in touch mode, where nothing takes focus:
            // leave it, as the D-pad does.
            if (window.decorView.isInTouchMode) findViewById<ViewGroup>(android.R.id.content).getChildAt(0)?.requestFocusFromTouch()
            sections[shown[(if (i < 0) 0 else i + step).mod(shown.size)]]?.requestFocus()
        }
        return true
    }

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
        fun edit(transform: (ClockCaps) -> ClockCaps) {
            repo.update { s ->
                if (key == null) s.copy(default = transform(s.default))
                else s.copy(games = s.games + (key to transform(s.games[key] ?: s.default)))
            }
            // Nothing may have needed the service yet (an overlay picked here is the first thing).
            val now = repo.settings.value
            if (now.serviceNeeded) lifecycleScope.launch {
                if (now.overlayFor(key) != OverlayMode.OFF) withContext(Dispatchers.IO) { repo.grantOverlay() }
                runCatching { TdpService.start(this@QuickPanelActivity) }
            }
        }
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val name = key?.let { PcGames.label(packageManager, it, repo.pcGames.value) } ?: stringResource(R.string.tdp_default)
                Text(name, style = MaterialTheme.typography.titleLarge)
                if (key != null && key !in settings.games) Muted(stringResource(R.string.panel_new_profile))
                // Without root only the overlay works: AutoTDP and the fan write as root.
                val root = (application as PocketNutsApp).shell.status.collectAsStateWithLifecycle().value.hasRoot
                if (root && !settings.enabled) Muted(stringResource(R.string.panel_control_off))
                runtime.fps?.let { fps -> Mono(stringResource(R.string.panel_fps, "%.0f".format(fps))) }
                if (root) Section(0) {
                    AutoRow(
                        displayRates().maxOrNull() ?: 60,
                        caps.autoFps,
                        caps.autoStyle,
                        compact = true,
                        onSet = { fps -> edit { it.copy(autoFps = fps) } },
                        onStyle = { style -> edit { it.copy(autoStyle = style) } },
                    )
                }
                if (root && repo.fanDriver != null) Section(1) { FanRow(caps.fan, runtime.fanCustom, compact = true) { mode -> edit { it.copy(fan = mode) } } }
                if (key != null) Section(2) {
                    Column(verticalArrangement = Arrangement.spacedBy(RingGap)) {
                        OverlayRow(caps.overlay, compact = true) { mode -> edit { it.copy(overlay = mode) } }
                        // The panel closes and move mode starts over the game.
                        OutlinedButton(onClick = {
                            TdpService.move(this@QuickPanelActivity, game = key)
                            finish()
                        }, modifier = Modifier.control().fillMaxWidth()) { Text(stringResource(R.string.ov_move)) }
                    }
                }
                // Pocket Hinge owns the bottom screen when installed.
                if ((application as PocketNutsApp).devices.profile?.form == com.brumeh.pocketnuts.device.DeviceForm.DUAL &&
                    !remember { HingeApi.installed(packageManager) }
                ) {
                    // 16 dp under Move overlay (the panel's 12 dp + 4), as the Open app row below.
                    SwitchRow(settings.dsLiveScreen, modifier = Modifier.padding(top = RingGap - 12.dp), onCheckedChange = { on ->
                        repo.update { it.copy(dsLiveScreen = on) }
                        if (on) runCatching { TdpService.start(this@QuickPanelActivity) }
                    }) { Text(stringResource(R.string.ds_live_switch)) }
                }
                Section(3) {
                Row(Modifier.padding(top = RingGap - 12.dp), horizontalArrangement = Arrangement.spacedBy(RingGap)) {
                    TextButton(onClick = {
                        startActivity(Intent(this@QuickPanelActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    }, modifier = Modifier.control()) { Text(stringResource(R.string.panel_open_app)) }
                    TextButton(onClick = ::finish, modifier = Modifier.control()) { Text(stringResource(R.string.panel_close)) }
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
