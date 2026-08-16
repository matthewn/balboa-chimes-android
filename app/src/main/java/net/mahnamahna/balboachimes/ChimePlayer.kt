package net.mahnamahna.balboachimes

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.PowerManager
import android.util.Log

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
 * During a phone or VoIP call the chime is played at a much lower gain
 * ([IN_CALL_VOLUME]): at full volume it drowns out the other party in
 * earphones. The call check is a snapshot taken when the sequence starts, so a
 * call that begins mid-chime won't dim the clips already queued.
 *
 * We hold a partial wake lock so the device doesn't doze mid-sequence.
 *
 * Only one sequence runs at a time: starting a new one cancels any in-flight
 * playback first. Callers can also cancel explicitly via [stop].
 *
 * The "playing" notification and process lifetime are owned by [ChimeService],
 * which is the only caller of [playSequence].
 */
object ChimePlayer {
    private const val TAG = "ChimePlayer"
    // Ceiling for the wake lock backing a single chime sequence. The longest
    // sequence is the noon/midnight strike (top + 12 dings ≈ 35s with our
    // current clips); 90s leaves comfortable headroom for slower devices and
    // any future re-recording without risking a Doze-induced cutoff.
    private const val WAKELOCK_TIMEOUT_MS = 90_000L

    // Linear gain applied to each clip while a call is in progress. Low enough
    // to sit well under a voice in earphones, loud enough to still be heard.
    private const val IN_CALL_VOLUME = 0.12f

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
     * @param onDone Invoked on the main thread after the last clip finishes or
     *               if playback is skipped/aborted. [ChimeService] uses it to
     *               tear down its foreground notification and stop itself.
     */
    fun playSequence(
        context: Context,
        resIds: List<Int>,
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

        // MODE_IN_CALL covers cellular calls; MODE_IN_COMMUNICATION covers VoIP
        // (Zoom, Meet, WhatsApp, ...). Neither requires a permission to read.
        val inCall = audio.mode == AudioManager.MODE_IN_CALL ||
            audio.mode == AudioManager.MODE_IN_COMMUNICATION
        if (inCall) Log.d(TAG, "Call in progress; chiming at reduced volume")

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
                if (inCall) mp.setVolume(IN_CALL_VOLUME, IN_CALL_VOLUME)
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

        activePlayers.addAll(players)
        val finish: () -> Unit = {
            if (wl.isHeld) wl.release()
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
}
