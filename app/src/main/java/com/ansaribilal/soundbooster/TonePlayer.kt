package com.ansaribilal.soundbooster

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/**
 * A generated tone played through this app's own AudioTrack, so an effect can be attached to a
 * session we own and heard directly.
 *
 * The tone carries content from 60 Hz to 8 kHz so a gain change is audible on a phone speaker as
 * well as on headphones.
 */
class TonePlayer(private val audioManager: AudioManager) {

    private var track: AudioTrack? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    var sessionId: Int = 0
        private set

    val isPlaying: Boolean
        get() = running

    fun start(): Int {
        stop()
        sessionId = audioManager.generateAudioSessionId()
        val sampleRate = 44100
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = if (minBuffer > 0) minBuffer * 2 else 16384
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val created = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setSessionId(sessionId)
            .build()
        track = created
        created.setVolume(0.85f)
        created.play()
        running = true

        val thread = Thread {
            val block = ShortArray(1024)
            val tones = doubleArrayOf(60.0, 120.0, 250.0, 1000.0, 3000.0, 8000.0)
            val gains = doubleArrayOf(0.26, 0.20, 0.17, 0.13, 0.09, 0.05)
            val phase = DoubleArray(tones.size)
            var written = 0L
            while (running) {
                for (i in block.indices) {
                    val position = written + i
                    val onBeat = (position / (sampleRate / 2)) % 2L == 0L
                    val envelope = if (onBeat) 1.0 else 0.7
                    var value = 0.0
                    for (k in tones.indices) {
                        phase[k] += 2.0 * Math.PI * tones[k] / sampleRate
                        if (phase[k] > 2.0 * Math.PI) phase[k] -= 2.0 * Math.PI
                        value += gains[k] * Math.sin(phase[k])
                    }
                    block[i] = (value * envelope * 11000.0).toInt().coerceIn(-32768, 32767).toShort()
                }
                written += block.size
                if (!running) break
                try {
                    created.write(block, 0, block.size)
                } catch (t: Throwable) {
                    break
                }
            }
        }
        thread.isDaemon = true
        worker = thread
        thread.start()
        return sessionId
    }

    fun stop() {
        running = false
        val current = track
        track = null
        if (current != null) {
            try {
                current.stop()
            } catch (t: Throwable) {
                // The track may already have stopped itself.
            }
            try {
                current.release()
            } catch (t: Throwable) {
                // Nothing useful to do with a failed release.
            }
        }
        val thread = worker
        worker = null
        if (thread != null) {
            try {
                thread.join(400)
            } catch (t: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}
