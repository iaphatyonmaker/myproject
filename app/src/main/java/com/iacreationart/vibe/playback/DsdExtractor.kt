package com.iacreationart.vibe.playback

import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer

@androidx.annotation.OptIn(UnstableApi::class)
class DsdExtractor : Extractor {

    private class DsdSeekMap(
        private val durationUs: Long,
        private val dataStart: Long,
        private val groupBytes: Long,
        private val framesPerGroup: Int,
        private val pcmRate: Int,
    ) : SeekMap {
        override fun isSeekable(): Boolean = true

        override fun getDurationUs(): Long = durationUs

        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val group = timeUs * pcmRate / 1_000_000L / framesPerGroup
            val position = dataStart + group * groupBytes
            val time = group * framesPerGroup * 1_000_000L / pcmRate
            return SeekMap.SeekPoints(SeekPoint(time, position))
        }
    }

    private var output: ExtractorOutput? = null
    private var trackOutput: TrackOutput? = null

    private var isDsf = false
    private var invalid = false
    private var initialized = false
    private var prepared = false

    private var channels = 2
    private var dsdRate = 0
    private var pcmRate = 0
    private var decim = 1
    private var dataStart = 0L
    private var dataSize = 0L
    private var framesTotal = 0L
    private var groupBytesPerChannel = 0
    private var dopMode = false
    private var dsdBitsTotal = 0L
    private var outRate = 0

    private var framesPerGroup = 0
    private var expectedGroup = 0L
    private var framesEmitted = 0L
    private var ptsUs = 0L

    private var decoder: DsdDecoder? = null
    private var inBuffer: ByteBuffer? = null
    private var outBuffer: ByteBuffer? = null
    private var inBytes: ByteArray = ByteArray(0)
    private var pcmBytes: ByteArray = ByteArray(0)
    private val header = ByteArray(128)
    private val scratch = ByteArray(16)
    private val pba = ParsableByteArray()

    override fun sniff(input: ExtractorInput): Boolean {
        if (!DsdDecoder.available) return false
        return try {
            if (!input.peekFully(scratch, 0, 4, true)) return false
            val magic = String(scratch, 0, 4, Charsets.US_ASCII)
            magic == "DSD " || magic == "FRM8"
        } catch (_: IOException) {
            false
        }
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
        this.trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!initialized) {
            if (!parseHeader(input)) return Extractor.RESULT_END_OF_INPUT
            initialized = true
        }
        if (invalid) return Extractor.RESULT_END_OF_INPUT
        if (!prepared) {
            prepare()
            prepared = true
        }

        val groupBytes = groupBytesPerChannel.toLong() * channels
        val position = input.position
        if (position < dataStart) {
            seekPosition.position = dataStart
            return Extractor.RESULT_SEEK
        }
        val group = (position - dataStart) / groupBytes
        if (group != expectedGroup) {
            alignToGroup(group)
        }
        if (framesEmitted >= framesTotal) return Extractor.RESULT_END_OF_INPUT

        var toRead = groupBytes
        if (dataSize > 0) {
            val remaining = dataStart + dataSize - position
            if (remaining <= 0) return Extractor.RESULT_END_OF_INPUT
            if (remaining < toRead) toRead = remaining
        }
        if (toRead % channels != 0L) toRead -= toRead % channels
        if (dopMode && !isDsf && toRead % (2L * channels) != 0L) {
            toRead -= toRead % (2L * channels)
        }
        if (toRead <= 0) return Extractor.RESULT_END_OF_INPUT

        val n = toRead.toInt()
        val d = decoder ?: return Extractor.RESULT_END_OF_INPUT
        val frames = try {
            if (!input.readFully(inBytes, 0, n, true)) return Extractor.RESULT_END_OF_INPUT
            inBuffer!!.clear()
            outBuffer!!.clear()
            val decoded = if (dopMode) {
                if (isDsf) {
                    d.decodeDopDsfBlock(inBuffer!!, n / channels, outBuffer!!)
                } else {
                    d.decodeDopDff(inBuffer!!, n, outBuffer!!)
                }
            } else if (isDsf) {
                d.decodeDsfBlock(inBuffer!!, n / channels, outBuffer!!)
            } else {
                d.decodeDff(inBuffer!!, n, outBuffer!!)
            }
            if (decoded <= 0) return Extractor.RESULT_END_OF_INPUT
            decoded
        } catch (_: EOFException) {
            return Extractor.RESULT_END_OF_INPUT
        }

        val remainingFrames = (framesTotal - framesEmitted).coerceAtMost(frames.toLong()).toInt()
        if (remainingFrames <= 0) return Extractor.RESULT_END_OF_INPUT

        val sampleBytes = remainingFrames * channels * (if (dopMode) 3 else 2)
        outBuffer!!.position(0)
        outBuffer!!.limit(sampleBytes)
        outBuffer!!.get(pcmBytes, 0, sampleBytes)
        val to = trackOutput ?: return Extractor.RESULT_END_OF_INPUT
        pba.reset(pcmBytes, sampleBytes)
        to.sampleData(pba, sampleBytes)
        framesEmitted += remainingFrames
        ptsUs = framesEmitted * 1_000_000L / outRate
        to.sampleMetadata(ptsUs, C.BUFFER_FLAG_KEY_FRAME, sampleBytes, 0, null)
        expectedGroup = group + 1
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        if (dataStart <= 0) return
        val groupBytes = groupBytesPerChannel.toLong() * channels
        expectedGroup = if (position >= dataStart) (position - dataStart) / groupBytes else 0L
        alignToGroup(expectedGroup)
    }

    override fun release() {
        decoder?.release()
        decoder = null
    }

    private fun alignToGroup(group: Long) {
        expectedGroup = group
        framesEmitted = (group * framesPerGroup).toLong().coerceAtMost(framesTotal)
        ptsUs = framesEmitted * 1_000_000L / outRate
        decoder?.reset()
    }

    private fun prepare() {
        val d = DsdDecoder(channels, dsdRate)
        decoder = d
        if (!d.isValid) {
            invalid = true
            return
        }
        val track = trackOutput ?: run {
            invalid = true
            return
        }
        dopMode = DsdPlaybackState.dopEnabled && Build.VERSION.SDK_INT >= 31
        outRate = if (dopMode) dsdRate / 16 else pcmRate
        framesTotal = if (dsdBitsTotal == Long.MAX_VALUE) {
            Long.MAX_VALUE
        } else if (dopMode) {
            dsdBitsTotal / 16
        } else {
            dsdBitsTotal / decim
        }
        framesPerGroup = if (dopMode) groupBytesPerChannel / 2 else groupBytesPerChannel * 8 / decim
        if (framesPerGroup <= 0 || outRate <= 0) {
            invalid = true
            return
        }
        val outFrames = framesPerGroup * channels
        val bytesPerSample = if (dopMode) 3 else 2
        outBuffer = ByteBuffer.allocateDirect(outFrames * bytesPerSample)
        pcmBytes = ByteArray(outFrames * bytesPerSample)
        track.format(
            Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setPcmEncoding(if (dopMode) C.ENCODING_PCM_24BIT else C.ENCODING_PCM_16BIT)
                .setSampleRate(outRate)
                .setChannelCount(channels)
                .setCodecs("DSD")
                .setAverageBitrate(dsdRate * channels)
                .build(),
        )
        output?.seekMap(
            DsdSeekMap(
                if (framesTotal == Long.MAX_VALUE) {
                    C.TIME_UNSET
                } else {
                    framesTotal * 1_000_000L / outRate
                },
                dataStart,
                groupBytesPerChannel.toLong() * channels,
                framesPerGroup,
                outRate,
            ),
        )
        output?.endTracks()
    }

    private fun computeRates() {
        decim = dsdRate / pcmRate
    }

    private fun parseHeader(input: ExtractorInput): Boolean {
        return try {
            if (!input.readFully(header, 0, 4, true)) return false
            val magic = String(header, 0, 4, Charsets.US_ASCII)
            if (magic == "FRM8") {
                isDsf = false
                parseDff(input)
            } else if (magic == "DSD ") {
                isDsf = true
                parseDsf(input)
            } else {
                false
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun finishHeader(): Boolean {
        if (channels < 1 || channels > 8) return false
        if (dsdRate % 176400 != 0) return false
        var r = dsdRate / 8
        while (r > 176400) r /= 2
        pcmRate = r
        if (pcmRate <= 0) return false
        if (groupBytesPerChannel <= 0) return false
        computeRates()
        inBuffer = ByteBuffer.allocateDirect(groupBytesPerChannel * channels)
        inBytes = ByteArray(groupBytesPerChannel * channels)
        return true
    }

    private fun parseDsf(input: ExtractorInput): Boolean {
        if (!input.readFully(header, 4, 88, true)) return false
        if (String(header, 28, 4, Charsets.US_ASCII) != "fmt ") return false
        if (String(header, 80, 4, Charsets.US_ASCII) != "data") return false
        channels = readLeInt(header, 52)
        dsdRate = readLeInt(header, 56)
        val bitsPerSample = readLeInt(header, 60)
        val sampleCount = readLeLong(header, 64)
        val blockSize = readLeInt(header, 72)
        dataSize = readLeLong(header, 84)
        if (bitsPerSample != 8) return false
        if (blockSize != 4096) return false
        groupBytesPerChannel = 4096
        dataStart = 92L
        if (!finishHeader()) return false
        dsdBitsTotal = sampleCount
        return true
    }

    private fun parseDff(input: ExtractorInput): Boolean {
        if (!input.readFully(header, 4, 12, true)) return false
        if (String(header, 12, 4, Charsets.US_ASCII) != "DSD ") return false
        var foundRate = false
        var foundChannels = false
        var compressionOk = false
        var dataSeen = false
        while (true) {
            if (!input.readFully(scratch, 0, 12, true)) return false
            val id = String(scratch, 0, 4, Charsets.US_ASCII)
            val size = readBeLong(scratch, 4)
            when (id) {
                "PROP" -> {
                    if (size < 4 || size > 1 shl 20) return false
                    val prop = ByteArray(size.toInt())
                    if (!input.readFully(prop, 0, prop.size, true)) return false
                    if (String(prop, 0, 4, Charsets.US_ASCII) != "SND ") return false
                    var off = 4
                    while (off + 12 <= prop.size) {
                        val subId = String(prop, off, 4, Charsets.US_ASCII)
                        val subSize = readBeLong(prop, off + 4)
                        val dataOff = off + 12
                        if (dataOff + subSize > prop.size) return false
                        when (subId) {
                            "FS  " -> {
                                if (subSize < 4) return false
                                dsdRate = readBeInt(prop, dataOff)
                                foundRate = true
                            }
                            "CHAN" -> {
                                if (subSize < 2) return false
                                channels = ((prop[dataOff].toInt() and 0xFF) shl 8) or
                                    (prop[dataOff + 1].toInt() and 0xFF)
                                foundChannels = true
                            }
                            "CMPR" -> {
                                if (subSize < 4) return false
                                compressionOk =
                                    String(prop, dataOff, 4, Charsets.US_ASCII) == "DSD "
                            }
                        }
                        off = dataOff + subSize.toInt()
                        if (subSize % 2 == 1L) off += 1
                    }
                }
                "DSD " -> {
                    dataSeen = true
                    dataStart = input.position
                    dataSize = size
                    break
                }
                else -> {
                    if (size < 0 || size > 1 shl 30) return false
                    var left = size
                    while (left > 0) {
                        val step = if (left > 1 shl 20) 1 shl 20 else left
                        if (!input.skipFully(step.toInt(), true)) return false
                        left -= step
                    }
                }
            }
            if (input.position > 1 shl 26) return false
        }
        if (!dataSeen || !foundRate || !foundChannels || !compressionOk) return false
        groupBytesPerChannel = 4096
        if (!finishHeader()) return false
        val bytesPerChannel = if (dataSize > 0) dataSize / channels else -1L
        dsdBitsTotal = if (bytesPerChannel > 0) bytesPerChannel * 8 else Long.MAX_VALUE
        return true
    }

    private fun readLeInt(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readLeLong(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    private fun readBeInt(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun readBeLong(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }
}
