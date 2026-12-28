package com.brumeh.pocketnuts.optimize

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.tdp.openPocketNuts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Warm tone on or off at the last intensity. Enabled only where Android has no Night Light, and so
 * no tile of its own (see [OptimizationRepository.systemNightLight]).
 */
class WarmToneTile : TileService() {
    private val app get() = application as PocketNutsApp
    private val scope = MainScope()

    override fun onStartListening() = draw()

    private fun draw() {
        val tile = qsTile ?: return
        val repo = app.optimizations
        tile.state = if (repo.warmTone) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (repo.warmTone) "${repo.warmIntensity} %" else null
        tile.updateTile()
    }

    override fun onClick() {
        val repo = app.optimizations
        val on = !repo.warmTone
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                app.shell.refresh().hasRoot &&
                    // With a write running, from what was asked for last, not what is saved.
                    if (repo.panelRoute) repo.panelShown.value.let { repo.setWarm(!it.warm, it.warmIntensity) } else repo.setWarm(on, repo.warmIntensity)
            }
            draw()
            // No root yet (Shizuku stopped, root not granted): the app says why.
            if (!ok) openPocketNuts()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
