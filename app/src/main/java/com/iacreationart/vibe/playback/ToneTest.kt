package com.iacreationart.vibe.playback

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

object ToneTest {
    @Volatile
    private var running = false

    fun play(context: Context) {
        if (running) return
        running = true
        thread(name = "vibe-tone-test") {
            val rate = 44100
            val seconds = 2
            val samples = rate * seconds
            val buf = ShortArray(samples * 2)
            for (i in 0 until samples) {
                val v = (sin(2.0 * PI * 440.0 * i / rate) * 12000.0).toInt().toShort()
                buf[2 * i] = v
                buf[2 * i + 1] = v
            }
            @Suppress("DEPRECATION")
            val track = AudioTrack(
                AudioManager.STREAM_MUSIC,
                rate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
                buf.size * 2,
                AudioTrack.MODE_STATIC,
            )
            try {
                track.write(buf, 0, buf.size)
                track.play()
                Thread.sleep((seconds + 1) * 1000L)
            } catch (_: Throwable) {
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
                running = false
            }
        }
    }
}
