package com.iacreationart.vibe.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder

object IrLoader {
    data class Ir(
        val frames: Int,
        val channels: Int,
        val sampleRate: Int,
        val samples: FloatArray,
    )

    fun parseWav(bytes: ByteArray): Ir? {
        if (bytes.size < 44) return null
        if (!(bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte())) {
            return null
        }
        if (!(bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() &&
                bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte())) {
            return null
        }
        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataStart = -1
        var dataLen = 0
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            var len = ((bytes[pos + 4].toInt() and 0xFF) or
                ((bytes[pos + 5].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 6].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 7].toInt() and 0xFF) shl 24))
            if (len < 0 || pos + 8 + len.toLong() > bytes.size) {
                len = bytes.size - pos - 8
                if (len < 0) break
            }
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    if (len >= 16) {
                        val b = ByteBuffer.wrap(bytes, body, len)
                            .order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = b.short.toInt() and 0xFFFF
                        channels = b.short.toInt() and 0xFFFF
                        sampleRate = b.int
                        b.short
                        b.short
                        b.short
                        bitsPerSample = b.short.toInt() and 0xFFFF
                        if (audioFormat == 0xFFFE && len >= 40) {
                            val sub = (bytes[body + 24].toInt() and 0xFF) or
                                ((bytes[body + 25].toInt() and 0xFF) shl 8)
                            audioFormat = sub
                        }
                    }
                }
                "data" -> {
                    dataStart = body
                    dataLen = len
                }
            }
            pos = body + len + (len and 1)
        }
        if (dataStart < 0 || channels <= 0 || sampleRate <= 0) return null
        val bytesPerSample = bitsPerSample / 8
        if (bytesPerSample <= 0) return null
        val frames = dataLen / (bytesPerSample * channels)
        if (frames <= 0) return null
        val samples = FloatArray(frames * channels)
        val b = ByteBuffer.wrap(bytes, dataStart, frames * bytesPerSample * channels)
            .order(ByteOrder.LITTLE_ENDIAN)
        when (audioFormat) {
            3 -> {
                if (bitsPerSample != 32) return null
                val f = b.asFloatBuffer()
                for (i in 0 until frames * channels) samples[i] = f.get(i)
            }
            1 -> when (bitsPerSample) {
                16 -> {
                    val s = b.asShortBuffer()
                    for (i in 0 until frames * channels) {
                        samples[i] = s.get(i) / 32768f
                    }
                }
                24 -> {
                    for (i in 0 until frames * channels) {
                        val b0 = b.get().toInt() and 0xFF
                        val b1 = b.get().toInt() and 0xFF
                        val b2 = b.get().toInt() and 0xFF
                        var v = b0 or (b1 shl 8) or (b2 shl 16)
                        if (v and 0x800000 != 0) v = v or (0xFF shl 24).toInt()
                        samples[i] = v / 8388608f
                    }
                }
                32 -> {
                    val ints = b.asIntBuffer()
                    for (i in 0 until frames * channels) {
                        samples[i] = ints.get(i) / 2147483648f
                    }
                }
                else -> return null
            }
            else -> return null
        }
        return Ir(frames, channels, sampleRate, samples)
    }
}
