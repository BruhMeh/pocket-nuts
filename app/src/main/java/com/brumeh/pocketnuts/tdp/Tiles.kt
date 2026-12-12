package com.brumeh.pocketnuts.tdp

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.brumeh.pocketnuts.MainActivity
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A Quick Settings tile that acts on the game in front, changed without leaving it. */
abstract class GameTile : TileService() {
    protected val repo get() = (application as PocketNutsApp).tdp
    protected val scope = MainScope()
    private var listening: Job? = null

    /** The game profile in use. Only known while the service's 2 s loop runs; else the default. */
    protected val profile: String?
        get() = repo.runtime.value.activeProfile.takeIf { repo.settings.value.clocksOrOverlay }

    protected abstract fun draw(tile: Tile)

    override fun onStartListening() {
        listening = scope.launch {
            combine(repo.settings, repo.runtime) { s, r -> s to r.activeProfile }.distinctUntilChanged().collect {
                val tile = qsTile ?: return@collect
                draw(tile)
                tile.updateTile()
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** "The Knight Witch (DroidDeck)", or "All games" without a profile. */
    protected fun profileLabel(): String =
        profile?.let { PcGames.label(packageManager, it, repo.pcGames.value) } ?: getString(R.string.tile_all_games)

}

/** Opens Pocket Nuts and closes the Quick Settings panel. */
fun TileService.openPocketNuts() {
    val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= 34) {
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}

/** The overlay's next level (Off, Mini, Compact, Full) in the game in front, or everywhere without a profile. */
class OverlayTile : GameTile() {
    override fun draw(tile: Tile) {
        tile.state = if (repo.settings.value.overlayFor(profile) != OverlayMode.OFF) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = profileLabel()
    }

    override fun onClick() {
        val p = profile
        repo.update { it.nextOverlay(p) }
        val show = repo.settings.value.overlayFor(p) != OverlayMode.OFF
        scope.launch {
            val allowed = !show || withContext(Dispatchers.IO) { repo.grantOverlay() }
            val s = repo.settings.value
            // Started from a tile tap: allowed while "Display over other apps" is granted.
            val started = runCatching { if (s.serviceNeeded) TdpService.start(this@OverlayTile) else TdpService.stop(this@OverlayTile) }.isSuccess
            // The app's Performance screen asks for the permission.
            if (!allowed || !started) openPocketNuts()
        }
    }
}

/** AutoTDP's mode for the game in front: Smooth → Balanced → Aggressive. */
class AutoTdpTile : GameTile() {
    override fun draw(tile: Tile) {
        val s = repo.settings.value
        val caps = s.capsFor(profile)
        val on = s.enabled && caps.autoFps != null
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
        tile.subtitle = if (!on) {
            getString(R.string.tile_auto_off)
        } else {
            val style = when (caps.autoStyle) {
                AutoStyle.CONSERVATIVE -> R.string.tdp_style_smooth
                AutoStyle.MODERATE -> R.string.tdp_style_balanced
                AutoStyle.AGGRESSIVE -> R.string.tdp_style_aggressive
            }
            getString(style) + " · " + profileLabel()
        }
    }

    override fun onClick() {
        val p = profile
        repo.update { it.nextAutoStyle(p) }
    }
}
