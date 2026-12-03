package com.iacreationart.vibe.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import com.iacreationart.vibe.AudioPrefs
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object UsbExclusiveSink {

    private const val PROBE_TTL_MS = 1500L

    @Volatile
    private var cachedProbe: Pair<UsbDirectSession.UsbProbe, Long>? = null

    fun wrap(delegate: AudioSink, context: Context): AudioSink {
        val handler = Handler(delegate, context.applicationContext)
        return Proxy.newProxyInstance(
            AudioSink::class.java.classLoader,
            arrayOf(AudioSink::class.java),
            handler,
        ) as AudioSink
    }

    private fun probeCached(app: Context): UsbDirectSession.UsbProbe? {
        val now = System.currentTimeMillis()
        cachedProbe?.let { (probe, at) ->
            if (now - at < PROBE_TTL_MS) return probe
        }
        val probe = UsbDirectSession.probeDac(app)
        cachedProbe = probe?.let { Pair(it, now) }
        return probe
    }

    private class SinkSession(
        val opened: UsbDirectSession.OpenedStream,
        val inBytesPerSample: Int,
        val isDsd: Boolean,
    ) {
        val frameInBytes: Int = opened.channels * if (isDsd) {
            if (opened.subslotBytes == 2) 3 else 6
        } else {
            inBytesPerSample
        }
        val chunkFrames: Int = maxOf(1, (256 * 1024) / opened.frameOutBytes)
        val pack: ByteBuffer =
            ByteBuffer.allocateDirect(chunkFrames * opened.frameOutBytes)
                .order(ByteOrder.LITTLE_ENDIAN)
        @Volatile var eos: Boolean = false
        var lastPtsUs: Long = 0L
        var havePts: Boolean = false
        var lastReturnedUs: Long = 0L

        fun write(input: ByteBuffer): Boolean {
            val total = input.remaining()
            if (total == 0) return true
            if (total % frameInBytes != 0) return false
            val totalFrames = total / frameInBytes
            var done = 0
            while (done < totalFrames) {
                val n = minOf(chunkFrames, totalFrames - done)
                pack.clear()
                if (isDsd) {
                    UsbExclusivePolicy.packDsdFromDop(
                        input,
                        pack,
                        n,
                        opened.channels,
                        opened.subslotBytes,
                    )
                } else {
                    UsbExclusivePolicy.packPcm(
                        input,
                        pack,
                        n,
                        opened.channels,
                        inBytesPerSample,
                        opened.subslotBytes,
                    )
                }
                val bytes = n * opened.frameOutBytes
                pack.flip()
                val rc = UsbDirectSession.nativeUsbWrite(opened.handle, pack, bytes)
                if (rc != bytes) return false
                done += n
            }
            return input.remaining() == 0
        }

        fun positionUs(): Long {
            val pending = UsbDirectSession.nativeUsbPending(opened.handle)
            if (!havePts) return lastReturnedUs
            val pendingUs = if (opened.rate > 0) {
                pending * 1_000_000L / (opened.rate.toLong() * opened.frameOutBytes)
            } else {
                0L
            }
            val pos = (lastPtsUs - pendingUs).coerceAtLeast(0L)
            lastReturnedUs = maxOf(lastReturnedUs, pos)
            return lastReturnedUs
        }
    }

    private class Handler(private val delegate: AudioSink, private val app: Context) :
        InvocationHandler {

        private val lock = Any()
        private var session: SinkSession? = null
        private var playbackParameters: PlaybackParameters = PlaybackParameters.DEFAULT
        private var lastFormat: Format? = null

        override fun invoke(proxy: Any?, method: Method, args: Array<Any?>?): Any? {
            return when (method.name) {
                "toString" -> "UsbExclusiveSink(delegate=${delegate.javaClass.simpleName})"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                "configure" -> onConfigure(method, args)
                "handleBuffer" -> onHandleBuffer(method, args)
                "handleDiscontinuity" -> onDiscontinuity(method, args)
                "play" -> onPlayPause(method, args, false)
                "pause" -> onPlayPause(method, args, true)
                "flush" -> onFlush(method, args)
                "reset" -> onReset(method, args)
                "isEnded" -> onIsEnded(method, args)
                "hasPendingData" -> onHasPendingData(method, args)
                "getCurrentPositionUs", "getCurrentOffsetUs" -> onPosition(method, args)
                "signalEndOfStream", "playToEndOfStream" -> onEndOfStream(method, args)
                "setPlaybackParameters" -> onSetPlaybackParameters(method, args)
                "getPlaybackParameters" -> onGetPlaybackParameters(method, args)
                else -> forward(method, args)
            }
        }

        private fun forward(method: Method, args: Array<Any?>?): Any? {
            return if (args == null) {
                method.invoke(delegate)
            } else {
                method.invoke(delegate, *args)
            }
        }

        private fun tryOpen(format: Format): SinkSession? {
            if (!UsbDirectSession.available) return null
            if (!AudioPrefs.isBitPerfectEnabled(app)) return null
            val eqActive = ParametricEqState.enabled && ParametricEqState.gains.any { it != 0f }
            if (eqActive || ParametricEqState.crossfeedEnabled || ConvolverState.enabled) return null
            if (AudioPrefs.crossfadeSeconds(app) > 0) return null
            val inBytes = when (format.pcmEncoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_24BIT -> 3
                else -> return null
            }
            val rate = format.sampleRate
            val channels = format.channelCount
            if (rate <= 0 || channels <= 0) return null

            val isDoP = format.codecs?.contains("DSD", ignoreCase = true) == true

            val probe = probeCached(app) ?: return null

            var streamRate = rate
            var silenceValue = 0
            var dsdMode = false
            var alt = if (isDoP) {
                UsbExclusivePolicy.selectDsdAlt(probe.info.streamAlts, channels)?.let { dsdAlt ->
                    val clock = UsbExclusivePolicy.dsdClockRate(rate, dsdAlt.subslotBytes)
                    if (clock > 0 && UsbExclusivePolicy.rateSupported(probe.info.sampleRates, clock)) {
                        streamRate = clock
                        silenceValue = 0x69
                        dsdMode = true
                        dsdAlt
                    } else {
                        null
                    }
                }
            } else {
                null
            }
            if (alt == null) {
                alt = UsbExclusivePolicy.selectAlt(probe.info.streamAlts, channels, inBytes)
                    ?: return null
            }
            if (!UsbExclusivePolicy.rateSupported(probe.info.sampleRates, streamRate)) return null

            synchronized(lock) {
                session?.let { current ->
                    if (current.opened.rate == streamRate &&
                        current.opened.channels == channels &&
                        current.inBytesPerSample == inBytes &&
                        current.isDsd == dsdMode
                    ) {
                        return current
                    }
                    UsbDirectSession.closeStream(current.opened)
                    session = null
                }
            }

            val opened = UsbDirectSession.openStream(app, probe, alt, streamRate, silenceValue, showToast = false)
                ?: return null
            val created = SinkSession(opened, inBytes, dsdMode)
            synchronized(lock) {
                session?.let { stale -> UsbDirectSession.closeStream(stale.opened) }
                session = created
            }
            AudioFormatState.offloadActive = false
            AudioFormatState.outputRate = streamRate
            AudioFormatState.outputEncoding = format.pcmEncoding
            return created
        }

        private fun onConfigure(method: Method, args: Array<Any?>?): Any? {
            val format = args?.firstOrNull() as? Format
            if (format != null) {
                lastFormat = format
                if (tryOpen(format) != null) {
                    return if (method.returnType == Void.TYPE) null else forward(method, args)
                }
            }
            return forward(method, args)
        }

        private fun onHandleBuffer(method: Method, args: Array<Any?>?): Any? {
            val current = session
            val buffer = args?.getOrNull(0) as? ByteBuffer
            if (current == null || buffer == null) return forward(method, args)
            val pts = (args.getOrNull(1) as? Long) ?: 0L
            val ok = synchronized(lock) {
                val live = session
                if (live !== current) {
                    true
                } else {
                    val written = current.write(buffer)
                    if (written) {
                        current.lastPtsUs = pts
                        current.havePts = true
                    }
                    written
                }
            }
            if (ok) return true
            synchronized(lock) {
                session?.let { UsbDirectSession.closeStream(it.opened) }
                session = null
            }
            cachedProbe = null
            throw AudioSink.WriteException(
                PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                lastFormat ?: Format.Builder().build(),
                true,
            )
        }

        private fun onDiscontinuity(method: Method, args: Array<Any?>?): Any? {
            val current = session ?: return forward(method, args)
            synchronized(lock) {
                if (session === current) {
                    UsbDirectSession.nativeUsbFlush(current.opened.handle)
                    current.lastReturnedUs = 0L
                    current.havePts = false
                }
            }
            return if (method.returnType == Void.TYPE) null else forward(method, args)
        }

        private fun onPlayPause(method: Method, args: Array<Any?>?, paused: Boolean): Any? {
            val current = session
            if (current != null) {
                synchronized(lock) {
                    if (session === current) {
                        UsbDirectSession.nativeUsbPause(current.opened.handle, paused)
                    }
                }
            }
            return forward(method, args)
        }

        private fun onFlush(method: Method, args: Array<Any?>?): Any? {
            val current = session
            if (current != null) {
                synchronized(lock) {
                    if (session === current) {
                        UsbDirectSession.nativeUsbFlush(current.opened.handle)
                        current.lastReturnedUs = 0L
                    }
                }
            }
            return forward(method, args)
        }

        private fun onReset(method: Method, args: Array<Any?>?): Any? {
            synchronized(lock) {
                session?.let { UsbDirectSession.closeStream(it.opened) }
                session = null
            }
            return forward(method, args)
        }

        private fun onIsEnded(method: Method, args: Array<Any?>?): Any? {
            val current = session ?: return forward(method, args)
            if (!current.eos) return false
            return UsbDirectSession.nativeUsbPending(current.opened.handle) <= 0
        }

        private fun onHasPendingData(method: Method, args: Array<Any?>?): Any? {
            val current = session ?: return forward(method, args)
            return UsbDirectSession.nativeUsbPending(current.opened.handle) > 0
        }

        private fun onPosition(method: Method, args: Array<Any?>?): Any? {
            val current = session ?: return forward(method, args)
            return current.positionUs()
        }

        private fun onEndOfStream(method: Method, args: Array<Any?>?): Any? {
            val current = session
            if (current != null) {
                synchronized(lock) {
                    if (session === current) current.eos = true
                }
                return if (method.returnType == Void.TYPE) null else forward(method, args)
            }
            return forward(method, args)
        }

        private fun onSetPlaybackParameters(method: Method, args: Array<Any?>?): Any? {
            val current = session ?: return forward(method, args)
            val params = args?.getOrNull(0) as? PlaybackParameters
            if (params != null) playbackParameters = params
            return if (method.returnType == Void.TYPE) null else forward(method, args)
        }

        private fun onGetPlaybackParameters(method: Method, args: Array<Any?>?): Any? {
            return if (session != null) playbackParameters else forward(method, args)
        }
    }
}
