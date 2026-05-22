package net.mahnamahna.balboachimes

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile that mirrors the master "Play chimes" setting.
 * onStartListening fires when the QS drawer opens, which is enough — there's
 * a brief flicker showing the stale cached state on first render, but
 * TileService.requestListeningState() does not prevent it (verified).
 */
class ChimesTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        renderTile()
    }

    override fun onClick() {
        super.onClick()
        val settings = Settings(applicationContext)
        val newState = !settings.enabled
        settings.enabled = newState
        if (newState) ChimeScheduler.scheduleNext(applicationContext)
        else ChimeScheduler.cancel(applicationContext)
        renderTile()
    }

    private fun renderTile() {
        val tile = qsTile ?: return
        val enabled = Settings(applicationContext).enabled
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_chime)
        tile.label = getString(R.string.tile_label)
        tile.contentDescription = getString(R.string.tile_label)
        tile.updateTile()
    }
}
