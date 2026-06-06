package net.mahnamahna.balboachimes

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log

/**
 * Reads the SSID of the currently-connected Wi-Fi network and decides whether
 * the device is "at home" per the user's configured SSID.
 *
 * On Android 14+ reading the connected SSID requires ACCESS_FINE_LOCATION at
 * runtime — without it, the system returns "<unknown ssid>" even when
 * NEARBY_WIFI_DEVICES is granted. For [shouldPlay] called from ChimeReceiver
 * (background, no foreground activity), ACCESS_BACKGROUND_LOCATION is
 * additionally required; without it the background read returns the same
 * sentinel and every scheduled chime is silently skipped. MainActivity owns
 * the runtime-permission staircase that requests both.
 *
 * Implementation note: the two Android Wi-Fi APIs that look equivalent are
 * not. ConnectivityManager.getNetworkCapabilities(...).transportInfo returns
 * a permanently-redacted WifiInfo (SSID, BSSID, MAC, NetId all blanked)
 * regardless of granted permissions — getting unredacted info that way
 * requires a NetworkCallback registered with FLAG_INCLUDE_LOCATION_INFO. The
 * deprecated WifiManager.getConnectionInfo() honors fine-location directly
 * and returns the real SSID, so that's what we use.
 */
object HomeWifi {
    private const val TAG = "HomeWifi"
    private const val UNKNOWN_SSID = "<unknown ssid>"

    /**
     * SSID of the active Wi-Fi network, or null if the device isn't on Wi-Fi
     * or we lack permission to read it.
     */
    fun currentSsid(context: Context): String? {
        return try {
            val wm = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
            @Suppress("DEPRECATION")
            cleanSsid(wm.connectionInfo?.ssid)
        } catch (t: Throwable) {
            Log.w(TAG, "SSID read failed", t)
            null
        }
    }

    private fun cleanSsid(raw: String?): String? {
        if (raw == null) return null
        // WifiInfo wraps ASCII SSIDs in literal double quotes.
        val ssid = raw.trim('"')
        return if (ssid.isEmpty() || ssid == UNKNOWN_SSID) null else ssid
    }

    /**
     * Whether the receiver should play given the current Wi-Fi state.
     *
     * Returns true when [Settings.onlyAtHome] is off (no gating), or when the
     * toggle is on and the device is connected to a Wi-Fi network whose SSID
     * matches [Settings.homeSsid] exactly. Returns false otherwise — including
     * when the SSID can't be read (permission missing, off Wi-Fi, etc.).
     */
    fun shouldPlay(context: Context, settings: Settings): Boolean {
        if (!settings.onlyAtHome) return true
        val target = settings.homeSsid.takeIf { it.isNotBlank() } ?: return false
        return currentSsid(context) == target
    }

    /**
     * Whether the "home Wi-Fi only" mode can actually function right now:
     * Android 13+, all three SSID-read permissions granted (the same set
     * MainActivity's staircase requests), and a configured SSID. The QS tile
     * uses this to decide whether to offer HOME_ONLY in its cycle — offering a
     * mode that would silently never chime is a footgun.
     */
    fun homeGatingUsable(context: Context, settings: Settings): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val required = arrayOf(
            Manifest.permission.NEARBY_WIFI_DEVICES,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION
        )
        if (required.any {
                context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }) return false
        return settings.homeSsid.isNotBlank()
    }
}
