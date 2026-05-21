package net.mahnamahna.balboachimes

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Reschedules the next chime after reboot, app update, or any change to the
 * system clock / time zone. AlarmManager forgets everything across reboots,
 * so without this the app would go silent until the user opens it again.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.d("BootReceiver", "Received ${intent.action}; rescheduling")
        ChimeScheduler.scheduleNext(context)
    }
}
