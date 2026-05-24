package net.mahnamahna.balboachimes

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Fired by AlarmManager at each quarter-hour boundary. Decides what to play
 * for this particular minute, hands the sequence off to ChimePlayer, then
 * schedules the next alarm.
 *
 * Schedule:
 *   :00 -> top.wav, then ding.wav × N (N = hour on a 12-hour clock, 12 at noon/midnight)
 *   :15 -> quarter_past.wav
 *   :30 -> half_past.wav
 *   :45 -> quarter_till.wav
 */
class ChimeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_STOP) {
            ChimePlayer.stop()
            return
        }
        if (intent.action != ACTION_CHIME) return

        // goAsync lets us keep the receiver alive past onReceive() while
        // MediaPlayer runs. We MUST call finish() exactly once or the system
        // will eventually kill the process.
        val pending = goAsync()

        try {
            val settings = Settings(context.applicationContext)
            val now = LocalDateTime.now()
            Log.d(TAG, "Chime fired at $now")

            // Always reschedule the next one, regardless of whether we play.
            // Do it before play so we can't miss the next quarter if playback
            // takes a while or the process is killed.
            ChimeScheduler.scheduleNext(context)

            if (!settings.enabled) {
                Log.d(TAG, "Disabled; not playing")
                pending.finish(); return
            }
            if (settings.isInQuietHours(now.toLocalTime())) {
                Log.d(TAG, "In quiet hours; not playing")
                pending.finish(); return
            }
            if (!HomeWifi.shouldPlay(context, settings)) {
                Log.d(TAG, "Not on home Wi-Fi; not playing")
                pending.finish(); return
            }

            val sequence = sequenceFor(now.toLocalTime(), settings)
            if (sequence.isEmpty()) {
                // Either the user has all chimes for this minute turned off,
                // or AlarmManager woke us at an unscheduled minute (clock skew).
                Log.d(TAG, "No sequence for minute=${now.minute}; skipping")
                pending.finish(); return
            }

            ChimePlayer.playSequence(context, sequence, showNotification = true) {
                pending.finish()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Receiver error", t)
            pending.finish()
        }
    }

    /** Build the list of raw resource IDs to play for the given local time. */
    private fun sequenceFor(time: LocalTime, settings: Settings): List<Int> {
        // Round down to the scheduled minute we were woken for. Exact alarms
        // fire at-or-after their trigger, never early, so a late wake of a few
        // minutes lands just past its quarter; map it back. (:53..:59 can't
        // occur — it would require an early fire — so there's no wrap case.)
        val minute = when {
            time.minute < 8        -> 0
            time.minute < 23       -> 15
            time.minute < 38       -> 30
            else                   -> 45
        }

        return when (minute) {
            0 -> buildList {
                if (settings.playTop) add(R.raw.top)
                if (settings.playHourToll) {
                    // Convert 24-hour clock to 12-hour clock for tolling.
                    // 0 -> 12, 13 -> 1, ..., 23 -> 11.
                    val hour12 = ((time.hour + 11) % 12) + 1
                    repeat(hour12) { add(R.raw.ding) }
                }
            }
            15 -> if (settings.playQuarter) listOf(R.raw.quarter_past) else emptyList()
            30 -> if (settings.playHalf)    listOf(R.raw.half_past)    else emptyList()
            45 -> if (settings.playQuarter) listOf(R.raw.quarter_till) else emptyList()
            else -> emptyList()
        }
    }

    companion object {
        const val ACTION_CHIME = "net.mahnamahna.balboachimes.ACTION_CHIME"
        const val ACTION_STOP  = "net.mahnamahna.balboachimes.ACTION_STOP"
        private const val TAG = "ChimeReceiver"
    }
}
