package net.mahnamahna.balboachimes

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile that mirrors the master "Play chimes" toggle. Tapping
 * the tile flips [Settings.enabled] and re-schedules (or cancels) the next
 * alarm — the same actions MainActivity's master switch performs.
 *
 * Two-way sync with the in-app switch:
 *   - onStartListening reads the current setting each time the tile becomes
 *     visible (drawer pulldown), so any in-app changes are reflected.
 *   - MainActivity calls [requestTileUpdate] after it toggles the master,
 *     which asks the system to call onStartListening here.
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

    companion object {
        /** Ask the system to refresh our tile so it picks up an external change. */
        fun requestTileUpdate(context: Context) {
            try {
                requestListeningState(
                    context,
                    ComponentName(context, ChimesTileService::class.java)
                )
            } catch (_: Throwable) {
                // Tile not added to QS panel, or system denied — benign.
            }
        }
    }
}
