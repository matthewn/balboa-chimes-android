package net.mahnamahna.balboachimes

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
        renderTile(Settings(applicationContext).enabled)
    }

    override fun onClick() {
        super.onClick()
        val settings = Settings(applicationContext)
        settings.enabled = !settings.enabled
        ChimeScheduler.scheduleNext(applicationContext)
        renderTile(settings.enabled)
    }

    private fun renderTile(enabled: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
