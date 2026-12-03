package com.iacreationart.vibe.playback

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.iacreationart.vibe.AudioPrefs
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

object ParametricEqState {
    const val BAND_COUNT = 10
    val bandLabels = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    var enabled by mutableStateOf(false)
    var dither by mutableStateOf(false)
    var crossfeedEnabled by mutableStateOf(false)
    var gains by mutableStateOf(FloatArray(BAND_COUNT))
    var freqs by mutableStateOf(floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f))
    var qs by mutableStateOf(FloatArray(BAND_COUNT) { 1.1f })
}

class ParametricEqProcessor private constructor() : BaseAudioProcessor() {

    companion object {
        val shared = ParametricEqProcessor()

        val nativeAvailable: Boolean = runCatching {
            System.loadLibrary("vibe_dsp")
            true
        }.getOrDefault(false)

        private const val PREFS = "vibe_eq"
        private const val KEY_ENABLED = "peq.enabled"
        private const val KEY_DITHER = "peq.dither"
        private const val KEY_CROSSFEED = "peq.crossfeed"
        private const val KEY_GAINS = "peq.gains"
        private val DEFAULT_FREQS = floatArrayOf(
            31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f,
        )
        private const val DEFAULT_Q = 1.1f
        private const val KEY_FREQS = "peq.freqs"
        private const val KEY_QS = "peq.qs"
    }

    private var prefs: android.content.SharedPreferences? = null
    private var sampleRate = 0
    private var channelCount = 0
    private var filterState = FloatArray(0)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var convert24To32 = false

    @Volatile
    private var nativeHandle = 0L

    private fun ensureNative(): Long {
        if (!nativeAvailable) return 0L
        if (nativeHandle == 0L) {
            runCatching {
                nativeHandle = nativeCreate(ParametricEqState.BAND_COUNT)
                if (nativeHandle != 0L && sampleRate > 0) {
                    nativeSetCoefficients(
                        nativeHandle,
                        ParametricEqState.freqs,
                        ParametricEqState.gains,
                        ParametricEqState.qs,
                        sampleRate,
                    )
                }
            }.onFailure {
                nativeHandle = 0L
            }
        }
        return nativeHandle
    }

    private external fun nativeCreate(bandCount: Int): Long

    private external fun nativeSetCoefficients(
        handle: Long,
        freqs: FloatArray,
        gains: FloatArray,
        qs: FloatArray,
        sampleRate: Int,
    )

    private external fun nativeReset(handle: Long)

    private external fun nativeSetCrossfeed(
        handle: Long,
        enabled: Boolean,
        level: Float,
        sampleRate: Int,
    )

    private external fun nativeProcess(
        handle: Long,
        input: ByteBuffer,
        output: ByteBuffer,
        inPos: Int,
        outPos: Int,
        byteCount: Int,
        channels: Int,
        encoding: Int,
        dither: Boolean,
        metrics: FloatArray,
    ): Int

    @Volatile
    private var coeffs = Array(ParametricEqState.BAND_COUNT) { Biquad.flat() }

    @Volatile
    private var active = false

    @Volatile
    private var dspBroken = false

    fun init(context: Context) {
        appContext = context.applicationContext
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val p = prefs ?: return
        ParametricEqState.enabled = p.getBoolean(KEY_ENABLED, false)
        ParametricEqState.dither = p.getBoolean(KEY_DITHER, false)
        ParametricEqState.crossfeedEnabled = p.getBoolean(KEY_CROSSFEED, false)
        val saved = p.getString(KEY_GAINS, null)
            ?.split(",")
            ?.mapNotNull { it.toFloatOrNull() }
        if (saved != null && saved.size == ParametricEqState.BAND_COUNT) {
            ParametricEqState.gains = saved.toFloatArray()
        }
        val savedFreqs = p.getString(KEY_FREQS, null)
            ?.split(",")
            ?.mapNotNull { it.toFloatOrNull() }
        if (savedFreqs != null && savedFreqs.size == ParametricEqState.BAND_COUNT) {
            ParametricEqState.freqs = savedFreqs.toFloatArray()
        }
        val savedQs = p.getString(KEY_QS, null)
            ?.split(",")
            ?.mapNotNull { it.toFloatOrNull() }
        if (savedQs != null && savedQs.size == ParametricEqState.BAND_COUNT) {
            ParametricEqState.qs = savedQs.toFloatArray()
        }
        recompute()
    }

    fun setEnabled(value: Boolean) {
        ParametricEqState.enabled = value
        updateActive()
        prefs?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
    }

    fun setDither(value: Boolean) {
        ParametricEqState.dither = value
        prefs?.edit()?.putBoolean(KEY_DITHER, value)?.apply()
    }

    fun setCrossfeed(value: Boolean) {
        ParametricEqState.crossfeedEnabled = value
        prefs?.edit()?.putBoolean(KEY_CROSSFEED, value)?.apply()
        recompute()
    }

    fun setBandGain(band: Int, db: Float) {
        if (band !in 0 until ParametricEqState.BAND_COUNT) return
        val updated = ParametricEqState.gains.copyOf()
        updated[band] = db.coerceIn(-12f, 12f)
        ParametricEqState.gains = updated
        recompute()
        prefs?.edit()?.putString(KEY_GAINS, updated.joinToString(",") { "%.2f".format(it) })?.apply()
    }

    fun setBandFrequency(band: Int, hz: Float) {
        if (band !in 0 until ParametricEqState.BAND_COUNT) return
        val updated = ParametricEqState.freqs.copyOf()
        updated[band] = hz.coerceIn(20f, 20000f)
        ParametricEqState.freqs = updated
        recompute()
        prefs?.edit()?.putString(KEY_FREQS, updated.joinToString(",") { "%.1f".format(it) })?.apply()
    }

    fun setBandQ(band: Int, q: Float) {
        if (band !in 0 until ParametricEqState.BAND_COUNT) return
        val updated = ParametricEqState.qs.copyOf()
        updated[band] = q.coerceIn(0.4f, 4f)
        ParametricEqState.qs = updated
        recompute()
        prefs?.edit()?.putString(KEY_QS, updated.joinToString(",") { "%.2f".format(it) })?.apply()
    }

    fun applyPreset(presetGains: FloatArray) {
        if (presetGains.size != ParametricEqState.BAND_COUNT) return
        val updated = presetGains.copyOf()
        ParametricEqState.gains = updated
        recompute()
        prefs?.edit()?.putString(KEY_GAINS, updated.joinToString(",") { "%.2f".format(it) })?.apply()
    }

    fun applyAutoEq(filters: List<AutoEqParser.Filter>): Int {
        val count = filters.size.coerceAtMost(ParametricEqState.BAND_COUNT)
        if (count == 0) return 0
        val newFreqs = FloatArray(ParametricEqState.BAND_COUNT) { DEFAULT_FREQS[it] }
        val newGains = FloatArray(ParametricEqState.BAND_COUNT)
        val newQs = FloatArray(ParametricEqState.BAND_COUNT) { DEFAULT_Q }
        for (i in 0 until count) {
            val f = filters[i]
            newFreqs[i] = f.hz.coerceIn(20f, 20000f)
            newGains[i] = f.gainDb.coerceIn(-12f, 12f)
            newQs[i] = f.q.coerceIn(0.4f, 4f)
        }
        ParametricEqState.freqs = newFreqs
        ParametricEqState.gains = newGains
        ParametricEqState.qs = newQs
        ParametricEqState.enabled = true
        prefs?.edit()
            ?.putString(KEY_FREQS, newFreqs.joinToString(",") { "%.1f".format(it) })
            ?.putString(KEY_GAINS, newGains.joinToString(",") { "%.2f".format(it) })
            ?.putString(KEY_QS, newQs.joinToString(",") { "%.2f".format(it) })
            ?.putBoolean(KEY_ENABLED, true)
            ?.apply()
        recompute()
        return count
    }

    fun restoreState(
        enabled: Boolean,
        dither: Boolean,
        crossfeed: Boolean,
        gains: FloatArray,
        freqs: FloatArray,
        qs: FloatArray,
    ) {
        if (gains.size == ParametricEqState.BAND_COUNT &&
            freqs.size == ParametricEqState.BAND_COUNT &&
            qs.size == ParametricEqState.BAND_COUNT
        ) {
            ParametricEqState.freqs = FloatArray(ParametricEqState.BAND_COUNT) {
                freqs[it].coerceIn(20f, 20000f)
            }
            ParametricEqState.gains = FloatArray(ParametricEqState.BAND_COUNT) {
                gains[it].coerceIn(-12f, 12f)
            }
            ParametricEqState.qs = FloatArray(ParametricEqState.BAND_COUNT) {
                qs[it].coerceIn(0.4f, 4f)
            }
            prefs?.edit()
                ?.putString(KEY_FREQS, ParametricEqState.freqs.joinToString(",") { "%.1f".format(it) })
                ?.putString(KEY_GAINS, ParametricEqState.gains.joinToString(",") { "%.2f".format(it) })
                ?.putString(KEY_QS, ParametricEqState.qs.joinToString(",") { "%.2f".format(it) })
                ?.apply()
        }
        setEnabled(enabled)
        setDither(dither)
        setCrossfeed(crossfeed)
        recompute()
    }

    val crossfeedActive: Boolean
        get() = ParametricEqState.crossfeedEnabled && nativeAvailable

    val diagActive: Boolean
        get() = active

    val diagBroken: Boolean
        get() = dspBroken

    private fun updateActive() {
        active = !dspBroken &&
            ((ParametricEqState.enabled && coeffs.any { it.gainDb != 0f }) ||
                (ParametricEqState.crossfeedEnabled && nativeAvailable))
    }

    private fun recompute() {
        coeffs = if (sampleRate > 0) {
            Array(ParametricEqState.BAND_COUNT) { b ->
                peaking(
                    ParametricEqState.freqs[b],
                    ParametricEqState.gains[b],
                    ParametricEqState.qs[b],
                    sampleRate,
                )
            }
        } else {
            Array(ParametricEqState.BAND_COUNT) { Biquad.flat() }
        }
        if (nativeAvailable && sampleRate > 0) {
            runCatching {
                val h = ensureNative()
                if (h != 0L) {
                    nativeSetCoefficients(
                        h,
                        ParametricEqState.freqs,
                        ParametricEqState.gains,
                        ParametricEqState.qs,
                        sampleRate,
                    )
                    nativeSetCrossfeed(
                        h,
                        ParametricEqState.crossfeedEnabled,
                        0.3f,
                        sampleRate,
                    )
                }
            }
        }
        updateActive()
    }

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat,
    ): AudioProcessor.AudioFormat {
        val accepted = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT
        val wanted = !dspBroken &&
            ((ParametricEqState.enabled && ParametricEqState.gains.any { it != 0f }) ||
                (ParametricEqState.crossfeedEnabled && nativeAvailable))
        if (!accepted) {
            convert24To32 = false
            return AudioProcessor.AudioFormat.NOT_SET
        }
        convert24To32 = false
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        filterState = FloatArray(channelCount * ParametricEqState.BAND_COUNT * 4)
        if (nativeAvailable) {
            runCatching {
                val h = ensureNative()
                if (h != 0L) nativeReset(h)
            }
        }
        recompute()
        if (!wanted) {
            val bitPerfectWanted = runCatching {
                appContext?.let { AudioPrefs.isBitPerfectEnabled(it) } ?: false
            }.getOrDefault(false)
            convert24To32 = bitPerfectWanted &&
                Build.VERSION.SDK_INT >= 31 &&
                inputAudioFormat.encoding == C.ENCODING_PCM_24BIT
            if (convert24To32) {
                return AudioProcessor.AudioFormat(
                    inputAudioFormat.sampleRate,
                    inputAudioFormat.channelCount,
                    C.ENCODING_PCM_32BIT,
                )
            }
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) {
            replaceOutputBuffer(0)
            return
        }
        if (convert24To32) {
            convertPcm24To32(inputBuffer)
            return
        }
        updateActive()
        val outputBuffer = replaceOutputBuffer(remaining)
        val canProcess = active &&
            sampleRate > 0 &&
            channelCount > 0 &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_16BIT)
        if (canProcess) {
            try {
                var handled = false
                if (nativeAvailable) {
                    val h = ensureNative()
                    if (h != 0L) {
                        val metrics = FloatArray(2)
                        val rc = nativeProcess(
                            h,
                            inputBuffer,
                            outputBuffer,
                            inputBuffer.position(),
                            outputBuffer.position(),
                            remaining,
                            channelCount,
                            inputAudioFormat.encoding,
                            ParametricEqState.dither,
                            metrics,
                        )
                        if (rc == 0) {
                            handled = true
                            if (metrics[0] > 1.0e-3f && metrics[1] < 1.0e-6f) {
                                dspBroken = true
                                active = false
                                filterState = FloatArray(channelCount * ParametricEqState.BAND_COUNT * 4)
                                if (nativeHandle != 0L) {
                                    runCatching { nativeReset(nativeHandle) }
                                }
                            }
                        }
                    }
                }
                if (!handled) {
                    process(inputBuffer, outputBuffer, remaining)
                }
                outputBuffer.position(0)
                outputBuffer.limit(remaining)
                inputBuffer.position(inputBuffer.limit())
                return
            } catch (_: Throwable) {
                dspBroken = true
                active = false
                filterState = FloatArray(channelCount * ParametricEqState.BAND_COUNT * 4)
                if (nativeHandle != 0L) {
                    runCatching { nativeReset(nativeHandle) }
                }
            }
        }
        outputBuffer.clear()
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
        inputBuffer.position(inputBuffer.limit())
    }

    private fun convertPcm24To32(inputBuffer: ByteBuffer) {
        try {
            val channels = inputAudioFormat.channelCount
            if (channels <= 0) {
                replaceOutputBuffer(0)
                inputBuffer.position(inputBuffer.limit())
                return
            }
            val frames = inputBuffer.remaining() / (3 * channels)
            val outBytes = frames * 4 * channels
            val outputBuffer = replaceOutputBuffer(outBytes)
            val ints = outputBuffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            repeat(frames * channels) {
                val b0 = inputBuffer.get().toInt() and 0xFF
                val b1 = inputBuffer.get().toInt() and 0xFF
                val b2 = inputBuffer.get().toInt() and 0xFF
                val raw24 = b0 or (b1 shl 8) or (b2 shl 16)
                ints.put(i, raw24 shl 8)
                i++
            }
            outputBuffer.position(0)
            outputBuffer.limit(outBytes)
            inputBuffer.position(inputBuffer.limit())
        } catch (_: Throwable) {
            convert24To32 = false
            replaceOutputBuffer(0)
            inputBuffer.position(inputBuffer.limit())
        }
    }

    private fun process(inputBuffer: ByteBuffer, outputBuffer: ByteBuffer, remaining: Int) {
        var maxIn = 0f
        var maxOut = 0f
        if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            val inFloats = inputBuffer.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val outFloats = outputBuffer.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val n = inFloats.remaining()
            var i = 0
            while (i < n) {
                for (ch in 0 until channelCount) {
                    val x = inFloats.get(i)
                    val y = processSample(x, ch)
                    if (abs(x) > maxIn) maxIn = abs(x)
                    if (abs(y) > maxOut) maxOut = abs(y)
                    outFloats.put(i, y)
                    i++
                }
            }
        } else {
            val inShorts = inputBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val outShorts = outputBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val n = inShorts.remaining()
            var i = 0
            while (i < n) {
                for (ch in 0 until channelCount) {
                    val x = inShorts.get(i).toInt() / 32768f
                    var y = processSample(x, ch)
                    if (ParametricEqState.dither) {
                        y += tpdf()
                    }
                    y = y.coerceIn(-1f, 1f)
                    if (abs(x) > maxIn) maxIn = abs(x)
                    if (abs(y) > maxOut) maxOut = abs(y)
                    outShorts.put(i, (y * 32767f).toInt().toShort())
                    i++
                }
            }
        }
        if (maxIn > 1.0e-3f && maxOut < 1.0e-6f) {
            dspBroken = true
            active = false
        }
    }

    private fun tpdf(): Float =
        (Random.nextDouble() - Random.nextDouble()).toFloat() / 32768f

    private fun processSample(x: Float, channel: Int): Float {
        var y = x
        val base = channel * ParametricEqState.BAND_COUNT * 4
        for (b in 0 until ParametricEqState.BAND_COUNT) {
            val c = coeffs[b]
            y = c.process(y, filterState, base + b * 4)
        }
        return y
    }

    private fun peaking(f0: Float, gainDb: Float, q: Float, sr: Int): Biquad {
        if (gainDb == 0f) return Biquad.flat()
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f0 / sr
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw / (2.0 * q)
        val a0 = 1.0 + alpha / a
        val b0 = ((1.0 + alpha * a) / a0).toFloat()
        val b1 = ((-2.0 * cw) / a0).toFloat()
        val b2 = ((1.0 - alpha * a) / a0).toFloat()
        val a1 = ((-2.0 * cw) / a0).toFloat()
        val a2 = ((1.0 - alpha / a) / a0).toFloat()
        return Biquad(gainDb, b0, b1, b2, a1, a2)
    }

    private class Biquad(
        val gainDb: Float,
        private val b0: Float,
        private val b1: Float,
        private val b2: Float,
        private val a1: Float,
        private val a2: Float,
    ) {
        fun process(x: Float, state: FloatArray, off: Int): Float {
            val y = b0 * x + b1 * state[off] + b2 * state[off + 1] - a1 * state[off + 2] - a2 * state[off + 3]
            state[off + 1] = state[off]
            state[off] = x
            state[off + 3] = state[off + 2]
            state[off + 2] = y
            return y
        }

        companion object {
            fun flat() = Biquad(0f, 1f, 0f, 0f, 0f, 0f)
        }
    }
}
