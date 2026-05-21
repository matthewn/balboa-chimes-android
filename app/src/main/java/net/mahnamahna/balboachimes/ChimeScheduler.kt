package net.mahnamahna.balboachimes

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Owns the AlarmManager interaction. The pattern is:
 *
 *   schedule next quarter -> AlarmManager fires ChimeReceiver
 *                         -> ChimeReceiver plays the chime
 *                         -> ChimeReceiver calls schedule() again
 *
 * We always schedule exactly one alarm at a time. This is cheaper than
 * scheduling four-per-hour up front and means we naturally pick up any
 * settings changes (toggle, quiet hours) at every fire.
 */
object ChimeScheduler {
    private const val TAG = "ChimeScheduler"
    const val REQUEST_CODE = 1001

    /**
     * Schedule the next chime, or cancel if disabled.
     * Safe to call repeatedly; replaces any previously scheduled alarm.
     */
    fun scheduleNext(context: Context) {
        val settings = Settings(context.applicationContext)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(context)

        if (!settings.enabled) {
            Log.d(TAG, "Chimes disabled; cancelling any pending alarm")
            alarmManager.cancel(pi)
            return
        }

        val nextFire = nextQuarterHour(LocalDateTime.now())
        val triggerAtMillis = nextFire.atZone(ZoneId.systemDefault())
            .toInstant().toEpochMilli()

        Log.d(TAG, "Next chime at $nextFire")

        // setExactAndAllowWhileIdle wakes through Doze without surfacing the
        // system "next alarm" icon on the lock screen the way setAlarmClock
        // does. Trade-off: marginally less aggressive scheduling guarantees
        // under heavy Doze, which is fine for a clock-chime that re-arms on
        // every fire and on boot/timezone changes.
        try {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, triggerAtMillis, pi
            )
        } catch (se: SecurityException) {
            Log.w(TAG, "Exact alarm denied; falling back to inexact", se)
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, triggerAtMillis, pi
            )
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent(context))
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ChimeReceiver::class.java).apply {
            action = ChimeReceiver.ACTION_CHIME
        }
        return PendingIntent.getBroadcast(
            context, REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Returns the next :00, :15, :30, or :45 strictly after `from`.
     * If `from` is already exactly on a quarter, we advance to the next one.
     */
    fun nextQuarterHour(from: LocalDateTime): LocalDateTime {
        // Truncate to the start of the current minute first, then jump.
        val base = from.withSecond(0).withNano(0)
        val currentQuarter = (base.minute / 15) * 15
        val candidate = base.withMinute(currentQuarter)
        // Advance by 15 min from the quarter at-or-before `from`.
        var next = candidate.plusMinutes(15)
        // If for some reason next is still in the past (clock skew, etc.), push forward.
        while (!next.isAfter(from)) next = next.plusMinutes(15)
        return next
    }

    /**
     * Returns the next quarter-hour boundary after [from] that would actually
     * play a chime — one whose minute has at least one armed per-clip toggle
     * and that is not inside the quiet-hours window. Returns null if no such
     * quarter exists in the next two days (e.g. all clips off, or a quiet
     * window covering all 24 hours).
     */
    fun nextScheduledChime(from: LocalDateTime, settings: Settings): LocalDateTime? {
        var t = nextQuarterHour(from)
        val horizon = from.plusDays(2)
        while (t.isBefore(horizon)) {
            val playableMinute = when (t.minute) {
                0  -> settings.playTop || settings.playHourToll
                15 -> settings.playQuarter
                30 -> settings.playHalf
                45 -> settings.playQuarter
                else -> false
            }
            if (playableMinute && !settings.isInQuietHours(t.toLocalTime())) {
                return t
            }
            t = t.plusMinutes(15)
        }
        return null
    }
}
