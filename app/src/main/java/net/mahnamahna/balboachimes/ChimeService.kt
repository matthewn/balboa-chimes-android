package net.mahnamahna.balboachimes

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that owns the lifetime of a single chime sequence.
 *
 * Scheduled chimes fire from a BroadcastReceiver, whose process is only
 * protected for ~10 seconds. The longest sequence (the noon/midnight strike,
 * top + 12 dings ≈ 35s) outlives that window, so without a foreground service
 * the system could reclaim the process mid-playback — clipping the audio and
 * orphaning the "playing" notification because the cleanup never ran. Running
 * playback inside a foreground service keeps the process alive for the whole
 * sequence and tears the notification down deterministically when it ends.
 *
 * The service posts the "Balboa Chimes — playing" notification (with a Stop
 * action) as its foreground notification, hands the actual audio to
 * [ChimePlayer], and stops itself when playback finishes or is stopped. Both
 * scheduled fires and the in-app test button start it via [start].
 */
class ChimeService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sequence = intent?.getIntArrayExtra(EXTRA_SEQUENCE)?.toList()
        if (sequence.isNullOrEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }

        ChimePlayer.playSequence(this, sequence) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        // Drop the v1 channel from system settings so it doesn't show up as
        // an unused legacy entry.
        nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_channel_desc)
            // Keep it actually silent even though the importance is DEFAULT —
            // DEFAULT just gets us out of the shade's "Silent" group; we
            // still don't want a sound or buzz.
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): android.app.Notification {
        val stopIntent = Intent(this, ChimeReceiver::class.java).apply {
            action = ChimeReceiver.ACTION_STOP
        }
        val stopPi = PendingIntent.getBroadcast(
            this, REQUEST_CODE_STOP, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_chime)
            .setContentTitle(getString(R.string.notification_playing_title))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(R.drawable.ic_chime, getString(R.string.notification_stop), stopPi)
            .build()
    }

    companion object {
        // Bumped from "balboa_chime_playback" to lift the channel out of the
        // shade's "Silent notifications" group: that grouping is driven by
        // IMPORTANCE_LOW, and channel importance can only be changed via a new
        // channel ID (or by the user in system settings). The old channel is
        // proactively deleted in ensureNotificationChannel.
        private const val CHANNEL_ID = "balboa_chime_playback_v2"
        private const val LEGACY_CHANNEL_ID = "balboa_chime_playback"
        private const val NOTIFICATION_ID = 4242
        private const val REQUEST_CODE_STOP = 1002
        private const val EXTRA_SEQUENCE = "sequence"

        /** Start playback of [sequence] (raw resource IDs) in the foreground service. */
        fun start(context: Context, sequence: List<Int>) {
            val intent = Intent(context, ChimeService::class.java)
                .putExtra(EXTRA_SEQUENCE, sequence.toIntArray())
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
