package net.mahnamahna.balboachimes

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Plays a sequence of audio clips back-to-back. We tag the stream as
 * USAGE_NOTIFICATION so it (a) routes to the active output device only —
 * earbuds when connected, instead of also leaking out the speaker the way
 * USAGE_NOTIFICATION_RINGTONE does — and (b) mixes over any currently
 * playing media (e.g. music) rather than being suppressed by it.
 *
 * We don't request audio focus: the chime is brief and we'd rather play
 * alongside music than duck or pause it.
 *
 * Ringer-mode gating is done manually so we still respect the device's
 * normal / vibrate / silent setting:
 *
 *   - RINGER_MODE_NORMAL  -> play
 *   - RINGER_MODE_VIBRATE -> skip (we don't want to vibrate or play)
 *   - RINGER_MODE_SILENT  -> skip
 *
 * Playback is gapless: every clip in the sequence is prepared up front, then
 * chained via MediaPlayer.setNextMediaPlayer so the audio framework hands off
 * between players at the buffer boundary without tearing down the audio
 * session. This avoids the audible drop-out (especially over Bluetooth) that
 * happens when each clip opens and closes its own session.
 *
 * We hold a partial wake lock so the device doesn't doze mid-sequence.
 *
 * Only one sequence runs at a time: starting a new one cancels any in-flight
 * playback first. Callers can also cancel explicitly via [stop].
 *
 * When [playSequence] is invoked with `showNotification = true`, a silent
 * (no-sound, no-vibrate) notification with a "Stop chimes" action is posted
 * for the lifetime of the sequence so the user can silence playback without
 * opening the app. Both scheduled chimes and the in-app test button pass
 * true — the test exercises the same notification path on purpose, so a
 * user can verify the Stop-chimes affordance without waiting for a real fire.
 */
object ChimePlayer {
    private const val TAG = "ChimePlayer"
    // Ceiling for the wake lock backing a single chime sequence. The longest
    // sequence is the noon/midnight strike (top + 12 dings ≈ 35s with our
    // current clips); 90s leaves comfortable headroom for slower devices and
    // any future re-recording without risking a Doze-induced cutoff.
    private const val WAKELOCK_TIMEOUT_MS = 90_000L

    // Bumped from "balboa_chime_playback" to lift the channel out of the
    // shade's "Silent notifications" group: that grouping is driven by
    // IMPORTANCE_LOW, and channel importance can only be changed via a new
    // channel ID (or by the user in system settings). The old channel is
    // proactively deleted in ensureNotificationChannel.
    private const val CHANNEL_ID = "balboa_chime_playback_v2"
    private const val LEGACY_CHANNEL_ID = "balboa_chime_playback"
    private const val NOTIFICATION_ID = 4242
    private const val REQUEST_CODE_STOP = 1002

    private val activePlayers = mutableListOf<MediaPlayer>()
    private var activeFinish: (() -> Unit)? = null

    fun isPlaying(): Boolean = activeFinish != null

    /**
     * Cancel any in-flight sequence. Safe to call when nothing is playing.
     * If a sequence was in flight, its onDone callback fires exactly once.
     */
    fun stop() {
        val finish = activeFinish ?: return
        activeFinish = null
        for (p in activePlayers) {
            try { p.stop() } catch (_: Throwable) {}
            try { p.release() } catch (_: Throwable) {}
        }
        activePlayers.clear()
        finish()
    }

    /**
     * @param resIds Raw resource IDs to play in order (e.g. [R.raw.top, R.raw.ding, R.raw.ding, R.raw.ding]).
     * @param showNotification Post a "Balboa Chimes" notification with a Stop
     *                         action for the duration of the sequence. Both
     *                         scheduled chimes and the in-app test currently
     *                         pass true.
     * @param onDone Invoked on the main thread after the last clip finishes or
     *               if playback is skipped/aborted. Use it to release any
     *               broadcast wake lock the caller holds.
     */
    fun playSequence(
        context: Context,
        resIds: List<Int>,
        showNotification: Boolean,
        onDone: () -> Unit
    ) {
        if (isPlaying()) stop()
        if (resIds.isEmpty()) { onDone(); return }

        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            Log.d(TAG, "Ringer mode ${audio.ringerMode}; skipping chime")
            onDone()
            return
        }

        // Keep the CPU awake for the duration of the sequence.
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "carillon:playback"
        ).apply { setReferenceCounted(false); acquire(WAKELOCK_TIMEOUT_MS) }

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Prepare every clip up front. If any prep fails, bail cleanly.
        val players = mutableListOf<MediaPlayer>()
        try {
            for (resId in resIds) {
                val mp = MediaPlayer()
                mp.setAudioAttributes(attrs)
                val afd = context.resources.openRawResourceFd(resId)
                    ?: throw IllegalStateException("Missing raw resource $resId")
                afd.use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                mp.prepare()                       // local raw, sync prepare is fine
                players.add(mp)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to prepare clips", t)
            for (p in players) { try { p.release() } catch (_: Throwable) {} }
            if (wl.isHeld) wl.release()
            onDone()
            return
        }

        // Chain so the framework hands off between clips with no session drop.
        for (i in 0 until players.size - 1) {
            players[i].setNextMediaPlayer(players[i + 1])
        }

        if (showNotification) postPlayingNotification(context.applicationContext)

        activePlayers.addAll(players)
        val appContext = context.applicationContext
        val finish: () -> Unit = {
            if (wl.isHeld) wl.release()
            if (showNotification) cancelPlayingNotification(appContext)
            activeFinish = null
            onDone()
        }
        activeFinish = finish

        players.forEachIndexed { i, p ->
            p.setOnCompletionListener { mp ->
                try { mp.release() } catch (_: Throwable) {}
                activePlayers.remove(mp)
                if (i == players.lastIndex && activeFinish === finish) {
                    finish()
                }
            }
            p.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                if (activeFinish === finish) stop()
                true
            }
        }

        players[0].start()
    }

    private fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        // Drop the v1 channel from system settings so it doesn't show up as
        // an unused legacy entry.
        nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_desc)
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

    private fun postPlayingNotification(context: Context) {
        ensureNotificationChannel(context)
        val stopIntent = Intent(context, ChimeReceiver::class.java).apply {
            action = ChimeReceiver.ACTION_STOP
        }
        val stopPi = PendingIntent.getBroadcast(
            context, REQUEST_CODE_STOP, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_chime)
            .setContentTitle(context.getString(R.string.notification_playing_title))
            .setOngoing(true)
            // DEFAULT priority keeps the notification in the main group on
            // pre-Oreo devices; on Oreo+ the channel importance governs.
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(R.drawable.ic_chime, context.getString(R.string.notification_stop), stopPi)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notif)
        } catch (se: SecurityException) {
            // POST_NOTIFICATIONS denied on Android 13+. Playback still works;
            // user just doesn't get the silence-it shortcut.
            Log.w(TAG, "Notification post denied", se)
        }
    }

    private fun cancelPlayingNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
