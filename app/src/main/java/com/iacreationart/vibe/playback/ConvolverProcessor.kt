package com.iacreationart.vibe.playback

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

object ConvolverState {
    var enabled by mutableStateOf(false)
    var wet by mutableStateOf(1.0f)
    var irName by mutableStateOf("")
    var hasIr by mutableStateOf(false)
}

class ConvolverProcessor private constructor() : BaseAudioProcessor() {

    companion object {
        val shared = ConvolverProcessor()

        val nativeAvailable: Boolean = runCatching {
            System.loadLibrary("vibe_dsp")
            true
        }.getOrDefault(false)

        private const val PREFS = "vibe_convolver"
        private const val KEY_ENABLED = "conv.enabled"
        private const val KEY_WET = "conv.wet"
        private const val KEY_IR_NAME = "conv.irName"
        private const val KEY_IR_FRAMES = "conv.irFrames"
        private const val KEY_IR_CHANNELS = "conv.irChannels"
        private const val KEY_IR_RATE = "conv.irRate"
        private const val IR_FILE = "convolver_ir.f32"
    }

    private var prefs: android.content.SharedPreferences? = null
    private var sampleRate = 0
    private var channelCount = 0

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var nativeHandle = 0L

    @Volatile
    private var dspBroken = false

    @Volatile
    private var convActive = false

    val diagActive: Boolean
        get() = convActive

    val diagBroken: Boolean
        get() = dspBroken

    @Volatile
    private var irSamples: FloatArray? = null
    private var irFrames = 0
    private var irChannels = 0
    private var irRate = 0

    private fun ensureNative(): Long {
        if (!nativeAvailable) return 0L
        if (nativeHandle == 0L) {
            runCatching {
                nativeHandle = nativeCreate()
            }.onFailure {
                nativeHandle = 0L
            }
        }
        return nativeHandle
    }

    private fun configureNativeNow(): Boolean {
        val samples = irSamples ?: return false
        if (sampleRate <= 0 || channelCount <= 0) return false
        val h = ensureNative()
        if (h == 0L) return false
        return runCatching {
            nativeConfigure(
                h,
                samples,
                irFrames,
                irChannels,
                irRate,
                sampleRate,
                channelCount,
                ConvolverState.wet,
            ) == 0
        }.getOrDefault(false)
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val p = prefs ?: return
        ConvolverState.enabled = p.getBoolean(KEY_ENABLED, false)
        ConvolverState.wet = p.getFloat(KEY_WET, 1.0f).coerceIn(0f, 1f)
        ConvolverState.irName = p.getString(KEY_IR_NAME, "") ?: ""
        val frames = p.getInt(KEY_IR_FRAMES, 0)
        val channels = p.getInt(KEY_IR_CHANNELS, 0)
        val rate = p.getInt(KEY_IR_RATE, 0)
        if (frames > 0 && channels > 0 && rate > 0) {
            runCatching {
                val file = File(context.applicationContext.filesDir, IR_FILE)
                if (file.exists() && file.length() == frames.toLong() * channels * 4) {
                    val bytes = file.readBytes()
                    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    val samples = FloatArray(frames * channels)
                    buf.asFloatBuffer().get(samples)
                    irSamples = samples
                    irFrames = frames
                    irChannels = channels
                    irRate = rate
                    ConvolverState.hasIr = true
                }
            }
        }
    }

    fun setEnabled(value: Boolean) {
        ConvolverState.enabled = value
        prefs?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
    }

    fun setWet(value: Float) {
        val wet = value.coerceIn(0f, 1f)
        ConvolverState.wet = wet
        prefs?.edit()?.putFloat(KEY_WET, wet)?.apply()
        val h = ensureNative()
        if (h != 0L) {
            runCatching { nativeSetMix(h, wet) }
        }
    }

    fun loadIr(name: String, bytes: ByteArray): Boolean {
        val ir = runCatching { IrLoader.parseWav(bytes) }.getOrNull() ?: return false
        irSamples = ir.samples
        irFrames = ir.frames
        irChannels = ir.channels
        irRate = ir.sampleRate
        ConvolverState.irName = name
        ConvolverState.hasIr = true
        val ctx = appContext
        if (ctx != null) {
            runCatching {
                val file = File(ctx.filesDir, IR_FILE)
                val out = ByteBuffer.allocate(ir.samples.size * 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                out.asFloatBuffer().put(ir.samples)
                file.writeBytes(out.array())
            }
            prefs?.edit()
                ?.putString(KEY_IR_NAME, name)
                ?.putInt(KEY_IR_FRAMES, irFrames)
                ?.putInt(KEY_IR_CHANNELS, irChannels)
                ?.putInt(KEY_IR_RATE, irRate)
                ?.apply()
        }
        dspBroken = false
        if (sampleRate > 0 && !configureNativeNow()) {
            dspBroken = true
        }
        return true
    }

    fun restoreState(
        context: Context,
        enabled: Boolean?,
        wet: Float?,
        irName: String?,
        irBase64: String?,
        frames: Int,
        channels: Int,
        rate: Int,
    ) {
        init(context)
        val p = prefs ?: return
        wet?.let { setWet(it.coerceIn(0f, 1f)) }
        if (irBase64 != null && frames > 0 && channels > 0 && rate > 0) {
            val ok = runCatching {
                val bytes = android.util.Base64.decode(irBase64, android.util.Base64.NO_WRAP)
                if (bytes.size != frames * channels * 4) return@runCatching false
                val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val samples = FloatArray(frames * channels)
                buf.asFloatBuffer().get(samples)
                irSamples = samples
                this.irFrames = frames
                irChannels = channels
                irRate = rate
                File(context.filesDir, IR_FILE).writeBytes(bytes)
                ConvolverState.irName = irName ?: ""
                ConvolverState.hasIr = true
                p.edit()
                    .putString(KEY_IR_NAME, ConvolverState.irName)
                    .putInt(KEY_IR_FRAMES, frames)
                    .putInt(KEY_IR_CHANNELS, channels)
                    .putInt(KEY_IR_RATE, rate)
                    .apply()
                dspBroken = false
                if (sampleRate > 0 && !configureNativeNow()) {
                    dspBroken = true
                }
                true
            }.getOrDefault(false)
            if (!ok) return
        }
        enabled?.let { setEnabled(it) }
    }

    fun clearIr() {
        irSamples = null
        irFrames = 0
        irChannels = 0
        irRate = 0
        ConvolverState.hasIr = false
        ConvolverState.irName = ""
        ConvolverState.enabled = false
        val ctx = appContext
        if (ctx != null) {
            runCatching { File(ctx.filesDir, IR_FILE).delete() }
        }
        prefs?.edit()
            ?.remove(KEY_IR_NAME)
            ?.remove(KEY_IR_FRAMES)
            ?.remove(KEY_IR_CHANNELS)
            ?.remove(KEY_IR_RATE)
            ?.putBoolean(KEY_ENABLED, false)
            ?.apply()
    }

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat,
    ): AudioProcessor.AudioFormat {
        val accepted = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!accepted) {
            convActive = false
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        val wanted = nativeAvailable && !dspBroken && ConvolverState.hasIr
        if (!wanted || !configureNativeNow()) {
            convActive = false
            return inputAudioFormat
        }
        convActive = ConvolverState.enabled
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) {
            replaceOutputBuffer(0)
            return
        }
        val enabledNow = ConvolverState.enabled
        if (convActive && !enabledNow) {
            emitPendingAndPassthrough(inputBuffer)
            convActive = false
            return
        }
        if (!convActive && enabledNow) {
            runCatching {
                val h = ensureNative()
                if (h != 0L) nativeReset(h)
            }
            convActive = true
        }
        val outputBuffer = replaceOutputBuffer(remaining)
        val canProcess = !dspBroken &&
            convActive &&
            sampleRate > 0 &&
            channelCount > 0 &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_16BIT)
        if (canProcess) {
            try {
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
                        metrics,
                    )
                    if (rc == 0) {
                        if (ConvolverState.wet > 0f && metrics[0] > 1.0e-3f && metrics[1] < 1.0e-6f) {
                            dspBroken = true
                        }
                        outputBuffer.position(0)
                        outputBuffer.limit(remaining)
                        inputBuffer.position(inputBuffer.limit())
                        return
                    }
                }
            } catch (_: Throwable) {
                dspBroken = true
            }
        }
        outputBuffer.clear()
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
        inputBuffer.position(inputBuffer.limit())
    }

    override fun onQueueEndOfStream() {
        if (!isActive || dspBroken || !convActive || sampleRate <= 0 || channelCount <= 0) return
        try {
            val h = ensureNative()
            if (h == 0L) return
            val pending = nativePending(h)
            if (pending <= 0) return
            val smpBytes = if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) 4 else 2
            val bytes = pending * channelCount * smpBytes
            val outputBuffer = replaceOutputBuffer(bytes)
            val emitted = nativeDrain(h, outputBuffer, 0, channelCount, inputAudioFormat.encoding)
            if (emitted > 0) {
                outputBuffer.position(0)
                outputBuffer.limit(emitted)
            } else {
                outputBuffer.position(0)
                outputBuffer.limit(0)
            }
        } catch (_: Throwable) {
            dspBroken = true
        }
    }

    override fun onFlush() {
        if (nativeHandle != 0L) {
            runCatching { nativeReset(nativeHandle) }
        }
        convActive = false
    }

    private fun emitPendingAndPassthrough(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        val encoding = inputAudioFormat.encoding
        val smpBytes = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        var extra = 0
        if (!dspBroken && sampleRate > 0 && channelCount > 0) {
            extra = runCatching {
                val h = ensureNative()
                if (h == 0L) 0 else nativePendingReal(h)
            }.getOrDefault(0).coerceAtMost(2048) * channelCount * smpBytes
        }
        val outputBuffer = replaceOutputBuffer(remaining + extra)
        var emitted = 0
        if (extra > 0) {
            emitted = runCatching {
                val h = ensureNative()
                if (h == 0L) 0 else nativeTakePending(h, outputBuffer, 0, extra, channelCount, encoding)
            }.getOrDefault(0)
        }
        outputBuffer.position(emitted.coerceIn(0, remaining + extra))
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
        inputBuffer.position(inputBuffer.limit())
    }

    private external fun nativeCreate(): Long

    private external fun nativeConfigure(
        handle: Long,
        ir: FloatArray,
        irFrames: Int,
        irChannels: Int,
        irRate: Int,
        sampleRate: Int,
        channels: Int,
        wet: Float,
    ): Int

    private external fun nativeSetMix(handle: Long, wet: Float)

    private external fun nativeReset(handle: Long)

    private external fun nativeProcess(
        handle: Long,
        input: ByteBuffer,
        output: ByteBuffer,
        inPos: Int,
        outPos: Int,
        byteCount: Int,
        channels: Int,
        encoding: Int,
        metrics: FloatArray,
    ): Int

    private external fun nativePending(handle: Long): Int

    private external fun nativeDrain(
        handle: Long,
        output: ByteBuffer,
        outPos: Int,
        channels: Int,
        encoding: Int,
    ): Int

    private external fun nativePendingReal(handle: Long): Int

    private external fun nativeTakePending(
        handle: Long,
        output: ByteBuffer,
        outPos: Int,
        capacityBytes: Int,
        channels: Int,
        encoding: Int,
    ): Int

    private external fun nativeRelease(handle: Long)
}
