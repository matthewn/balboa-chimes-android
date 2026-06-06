package net.mahnamahna.balboachimes

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile that cycles the chime mode on tap:
 *
 *     Off → On → Home Wi-Fi only → Off
 *
 * Android tiles have no real tri-state (only ACTIVE / INACTIVE / UNAVAILABLE),
 * so both "on" modes render ACTIVE and are distinguished by icon and, on API
 * 29+, subtitle — the same idiom the system Internet/Location tiles use.
 *
 * HOME_ONLY is dropped from the cycle when it can't function (pre-13, missing
 * location permissions, or no configured SSID); see [HomeWifi.homeGatingUsable].
 * If the user already left the tile in HOME_ONLY via the app and then revoked a
 * permission, it still renders honestly and the next tap falls through to Off.
 *
 * onStartListening fires when the QS drawer opens, which is enough to refresh —
 * there's a brief flicker of the stale cached state on first render, but
 * TileService.requestListeningState() does not prevent it (verified).
 */
class ChimesTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        renderTile(Settings(applicationContext).chimeMode)
    }

    override fun onClick() {
        super.onClick()
        val settings = Settings(applicationContext)
        val homeUsable = HomeWifi.homeGatingUsable(applicationContext, settings)
        settings.chimeMode = nextMode(settings.chimeMode, homeUsable)
        ChimeScheduler.scheduleNext(applicationContext)
        renderTile(settings.chimeMode)
    }

    private fun nextMode(current: ChimeMode, homeUsable: Boolean): ChimeMode = when (current) {
        ChimeMode.OFF -> ChimeMode.ON
        ChimeMode.ON -> if (homeUsable) ChimeMode.HOME_ONLY else ChimeMode.OFF
        ChimeMode.HOME_ONLY -> ChimeMode.OFF
    }

    private fun renderTile(mode: ChimeMode) {
        val tile = qsTile ?: return
        tile.state = if (mode == ChimeMode.OFF) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        val iconRes = when (mode) {
            ChimeMode.OFF -> R.drawable.ic_tile_off
            ChimeMode.ON -> R.drawable.ic_chime
            ChimeMode.HOME_ONLY -> R.drawable.ic_tile_home
        }
        tile.icon = Icon.createWithResource(this, iconRes)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(
                when (mode) {
                    ChimeMode.OFF -> R.string.tile_subtitle_off
                    ChimeMode.ON -> R.string.tile_subtitle_on
                    ChimeMode.HOME_ONLY -> R.string.tile_subtitle_home
                }
            )
        }
        tile.updateTile()
    }
}
