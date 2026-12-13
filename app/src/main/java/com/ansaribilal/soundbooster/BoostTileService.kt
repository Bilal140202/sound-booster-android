package com.ansaribilal.soundbooster

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** The quick settings tile: one tap on, one tap off, from anywhere. */
class BoostTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (BoostEngine.currentState().enabled) {
            BoostEngine.disable(this)
            BoostService.stop(this)
        } else {
            BoostService.start(this)
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val state = BoostEngine.currentState()
        tile.state = if (state.enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (state.enabled) "Boost +" + state.gainDb + " dB" else "Boost off"
        try {
            tile.updateTile()
        } catch (t: Throwable) {
            // The tile is going away; nothing to update.
        }
    }
}
