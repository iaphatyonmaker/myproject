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

    internal fun publish(values: FloatArray, active: Boolean) {
        magnitudes = values
        running = active
    }
}

class VisualizerManager private constructor() {

    companion object {
        val shared = VisualizerManager()
        private const val DECAY = 0.76f
        private const val NORMALIZATION = 96.0
    }

    private var visualizer: Visualizer? = null
    private var previous = FloatArray(VisualizerState.BAR_COUNT)

    fun start(audioSessionId: Int) {
        stop()
        if (audioSessionId <= 0) return
        val viz = try {
            Visualizer(audioSessionId)
        } catch (_: Throwable) {
            VisualizerState.publish(FloatArray(VisualizerState.BAR_COUNT), false)
            return
        }
        val rate = runCatching { Visualizer.getMaxCaptureRate() / 2 }
            .getOrElse { 10_000 }
        try {
            viz.setCaptureRate(rate)
            viz.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int,
                    ) = Unit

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
                false,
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
        VisualizerState.publish(FloatArray(VisualizerState.BAR_COUNT), false)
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
        VisualizerState.publish(smoothed, true)
    }
}
