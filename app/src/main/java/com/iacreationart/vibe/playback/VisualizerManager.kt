package com.iacreationart.vibe.playback

import android.media.audiofx.Visualizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.sqrt

object AudioSessionState {
    var sessionId by mutableStateOf(0)
}

object VisualizerState {
    const val BAR_COUNT = 56
    var magnitudes by mutableStateOf(FloatArray(BAR_COUNT))
        private set
    var running by mutableStateOf(false)
        private set
    var bassEnergy by mutableStateOf(0f)
        private set
    var rmsLevel by mutableStateOf(0f)
        internal set

    internal fun publish(values: FloatArray, active: Boolean, bass: Float = 0f, rms: Float = 0f) {
        magnitudes = values
        running = active
        bassEnergy = bass
        rmsLevel = rms
    }
}

class VisualizerManager private constructor() {

    companion object {
        val shared = VisualizerManager()
        private const val DECAY = 0.76f
        private const val NORMALIZATION = 96.0
        private const val BASS_BARS = 8
        private const val BASS_DECAY = 0.82f
        private const val RMS_DECAY = 0.88f
    }

    private var visualizer: Visualizer? = null
    private var previous = FloatArray(VisualizerState.BAR_COUNT)
    private var previousBass = 0f
    private var previousRms = 0f

    fun start(audioSessionId: Int) {
        stop()
        if (audioSessionId <= 0) return
        previousBass = 0f
        previousRms = 0f
        val viz = try {
            Visualizer(audioSessionId)
        } catch (_: Throwable) {
            VisualizerState.publish(FloatArray(VisualizerState.BAR_COUNT), false)
            return
        }
        val rate = runCatching { Visualizer.getMaxCaptureRate() }
            .getOrElse { 20_000 }
        try {
            viz.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int,
                    ) {
                        if (waveform == null || waveform.isEmpty()) return
                        publishRms(waveform)
                    }

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int,
                    ) {
                        if (fft == null || fft.size < 4) return
                        publish(fft)
                    }
                },
                rate,
                true,
                true,
            )
            viz.enabled = true
            visualizer = viz
        } catch (_: Throwable) {
            runCatching { viz.release() }
            visualizer = null
            VisualizerState.publish(FloatArray(VisualizerState.BAR_COUNT), false)
        }
    }

    fun stop() {
        visualizer?.let { viz ->
            runCatching { viz.enabled = false }
            runCatching { viz.release() }
        }
        visualizer = null
        previous = FloatArray(VisualizerState.BAR_COUNT)
        previousBass = 0f
        previousRms = 0f
        VisualizerState.publish(FloatArray(VisualizerState.BAR_COUNT), false)
    }

    private fun publishRms(waveform: ByteArray) {
        var sum = 0.0
        for (b in waveform) {
            val v = (b.toInt() - 128) / 128.0
            sum += v * v
        }
        val rms = sqrt(sum / waveform.size).toFloat()
        val smoothed = maxOf(rms, previousRms * RMS_DECAY)
        previousRms = smoothed
        VisualizerState.rmsLevel = smoothed
    }

    private fun publish(fft: ByteArray) {
        val bins = fft.size / 2 - 1
        if (bins <= 0) return
        val bars = VisualizerState.BAR_COUNT
        val usable = bins * 3 / 4
        val out = FloatArray(bars)
        for (bar in 0 until bars) {
            val from = bar * usable / bars
            val to = ((bar + 1) * usable / bars).coerceAtLeast(from + 1).coerceAtMost(bins)
            var sum = 0.0
            for (bin in from until to) {
                val real = fft[bin * 2].toDouble()
                val imag = fft[bin * 2 + 1].toDouble()
                sum += sqrt(real * real + imag * imag)
            }
            val avg = sum / (to - from)
            out[bar] = (avg / NORMALIZATION).coerceIn(0.0, 1.0).toFloat()
        }
        val smoothed = FloatArray(bars) { i -> maxOf(out[i], previous[i] * DECAY) }
        previous = smoothed
        var bassSum = 0.0
        for (i in 0 until BASS_BARS.coerceAtMost(bars)) bassSum += smoothed[i]
        val bass = (bassSum / BASS_BARS).toFloat()
        val thump = maxOf(bass, previousBass * BASS_DECAY)
        previousBass = thump
        VisualizerState.publish(smoothed, true, thump)
    }
}
