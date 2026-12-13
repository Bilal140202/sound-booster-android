package com.ansaribilal.soundbooster

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

/**
 * A loud, compressed clip bundled with the app, played on its own audio session.
 *
 * A sine tone proves the effect runs; it cannot show whether a boost is audible on real material,
 * because a tone has headroom and a TikTok does not. This clip is mastered loud and dense on
 * purpose, so an A/B against it is the same test as his real case.
 */
class ClipPlayer(private val context: Context) {

    private var player: MediaPlayer? = null

    var sessionId: Int = 0
        private set

    val isPlaying: Boolean
        get() = try {
            player?.isPlaying == true
        } catch (t: Throwable) {
            false
        }

    fun start(): Int {
        stop()
        val afd = context.resources.openRawResourceFd(R.raw.loud_clip)
        val created = MediaPlayer()
        try {
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            created.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            created.isLooping = true
            created.prepare()
            created.start()
        } finally {
            afd.close()
        }
        player = created
        sessionId = created.audioSessionId
        return sessionId
    }

    fun stop() {
        val current = player
        player = null
        if (current != null) {
            try {
                current.stop()
            } catch (t: Throwable) {
                // A player that never started throws on stop; releasing is what matters.
            }
            try {
                current.release()
            } catch (t: Throwable) {
                // Nothing useful to do with a failed release.
            }
        }
    }
}
