package net.mahnamahna.balboachimes

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalTime

/**
 * Tri-state view the Quick Settings tile cycles through, derived from the two
 * independent booleans [Settings.enabled] and [Settings.onlyAtHome]:
 *   - OFF       — master off
 *   - ON        — master on, chime everywhere
 *   - HOME_ONLY — master on, gated on home Wi-Fi
 */
enum class ChimeMode { OFF, ON, HOME_ONLY }

/**
 * Thin wrapper around SharedPreferences for the app's persistent state:
 *   - enabled: master on/off
 *   - quietStart / quietEnd / quietEnabled: the no-chime window (stored as
 *     minutes-since-midnight) and whether it's honored
 *   - playTop / playHourToll / playHalf / playQuarter: which clips are armed
 *   - onlyAtHome / homeSsid: gate playback on being connected to a specific
 *     Wi-Fi network
 *
 * Quiet hours can wrap around midnight (e.g. 22:00 to 07:00); [isInQuietHours]
 * handles both wrapping and non-wrapping ranges.
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /**
     * Tri-state mode over [enabled] + [onlyAtHome]. The getter is total over
     * every combination; the setter writes both booleans so the in-app toggles
     * stay consistent. Setting OFF leaves [onlyAtHome] untouched so a later ON
     * cycle is deterministic via the explicit modes rather than a stale gate.
     */
    var chimeMode: ChimeMode
        get() = when {
            !enabled   -> ChimeMode.OFF
            onlyAtHome -> ChimeMode.HOME_ONLY
            else       -> ChimeMode.ON
        }
        set(value) = when (value) {
            ChimeMode.OFF       -> { enabled = false }
            ChimeMode.ON        -> { enabled = true; onlyAtHome = false }
            ChimeMode.HOME_ONLY -> { enabled = true; onlyAtHome = true }
        }

    /** Minutes since midnight, 0..1439. */
    var quietStartMin: Int
        get() = prefs.getInt(KEY_QUIET_START, 22 * 60)   // default 22:00
        set(value) = prefs.edit().putInt(KEY_QUIET_START, value).apply()

    var quietEndMin: Int
        get() = prefs.getInt(KEY_QUIET_END, 7 * 60)      // default 07:00
        set(value) = prefs.edit().putInt(KEY_QUIET_END, value).apply()

    var quietEnabled: Boolean
        get() = prefs.getBoolean(KEY_QUIET_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_QUIET_ENABLED, value).apply()

    /** Play `top.wav` at the top of the hour. */
    var playTop: Boolean
        get() = prefs.getBoolean(KEY_PLAY_TOP, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAY_TOP, value).apply()

    /** Toll the hour with `ding.wav` × N at the top of the hour. */
    var playHourToll: Boolean
        get() = prefs.getBoolean(KEY_PLAY_HOUR_TOLL, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAY_HOUR_TOLL, value).apply()

    /** Play `half_past.wav` at :30. */
    var playHalf: Boolean
        get() = prefs.getBoolean(KEY_PLAY_HALF, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAY_HALF, value).apply()

    /** Play `quarter_past.wav` at :15 and `quarter_till.wav` at :45. */
    var playQuarter: Boolean
        get() = prefs.getBoolean(KEY_PLAY_QUARTER, true)
        set(value) = prefs.edit().putBoolean(KEY_PLAY_QUARTER, value).apply()

    /** Only chime when currently connected to a Wi-Fi network named [homeSsid]. */
    var onlyAtHome: Boolean
        get() = prefs.getBoolean(KEY_ONLY_AT_HOME, false)
        set(value) = prefs.edit().putBoolean(KEY_ONLY_AT_HOME, value).apply()

    /** Wi-Fi SSID consulted when [onlyAtHome] is true. */
    var homeSsid: String
        get() = prefs.getString(KEY_HOME_SSID, DEFAULT_HOME_SSID) ?: DEFAULT_HOME_SSID
        set(value) = prefs.edit().putString(KEY_HOME_SSID, value).apply()

    fun registerChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /** Is the given time inside the quiet window? */
    fun isInQuietHours(now: LocalTime): Boolean {
        if (!quietEnabled) return false
        val nowMin = now.hour * 60 + now.minute
        val start = quietStartMin
        val end = quietEndMin
        return if (start == end) {
            false                              // empty range
        } else if (start < end) {
            nowMin in start until end          // same-day range
        } else {
            nowMin >= start || nowMin < end    // wraps midnight
        }
    }

    companion object {
        private const val PREFS = "carillon_prefs"
        const val KEY_ENABLED = "enabled"
        private const val KEY_QUIET_START = "quiet_start_min"
        private const val KEY_QUIET_END = "quiet_end_min"
        private const val KEY_QUIET_ENABLED = "quiet_enabled"
        private const val KEY_PLAY_TOP = "play_top"
        private const val KEY_PLAY_HOUR_TOLL = "play_hour_toll"
        private const val KEY_PLAY_HALF = "play_half"
        private const val KEY_PLAY_QUARTER = "play_quarter"
        private const val KEY_ONLY_AT_HOME = "only_at_home"
        private const val KEY_HOME_SSID = "home_ssid"
        const val DEFAULT_HOME_SSID = "my-home-network"
    }
}
