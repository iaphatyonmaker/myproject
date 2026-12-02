package com.iacreationart.vibe

import com.iacreationart.vibe.playback.IrLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

class IrLoaderTest {

    private fun wavBytes(
        channels: Int,
        sampleRate: Int,
        bits: Int,
        format: Int,
        samples: ShortArray,
    ): ByteArray {
        val dataBytes = samples.size * 2
        val out = ByteArrayOutputStream()
        val add: (ByteArray) -> Unit = { out.write(it) }
        val le = { v: Int, n: Int ->
            val b = ByteArray(n)
            for (i in 0 until n) b[i] = ((v shr (8 * i)) and 0xFF).toByte()
            b
        }
        add("RIFF".toByteArray())
        add(le(36 + dataBytes, 4))
        add("WAVE".toByteArray())
        add("fmt ".toByteArray())
        add(le(16, 4))
        add(le(format, 2))
        add(le(channels, 2))
        add(le(sampleRate, 4))
        add(le(sampleRate * channels * 2, 4))
        add(le(channels * 2, 2))
        add(le(bits, 2))
        add("data".toByteArray())
        add(le(dataBytes, 4))
        val sb = ByteArray(samples.size * 2)
        ByteBuffer.wrap(sb).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples)
        add(sb)
        return out.toByteArray()
    }

    @Test
    fun parsesPcm16Stereo() {
        val bytes = wavBytes(
            channels = 2,
            sampleRate = 44100,
            bits = 16,
            format = 1,
            samples = shortArrayOf(0, 16384, -16384, 32767, -32768, 1000),
        )
        val ir = IrLoader.parseWav(bytes)
        assertNotNull(ir)
        ir!!
        assertEquals(3, ir.frames)
        assertEquals(2, ir.channels)
        assertEquals(44100, ir.sampleRate)
        assertEquals(6, ir.samples.size)
        assertEquals(0f, ir.samples[0], 1e-6f)
        assertEquals(0.5f, ir.samples[1], 1e-3f)
        assertEquals(-0.5f, ir.samples[2], 1e-3f)
        assertEquals(0.999969f, ir.samples[3], 1e-4f)
        assertEquals(-1f, ir.samples[4], 1e-6f)
        assertEquals(1000, (ir.samples[5] * 32768f).roundToInt())
    }

    @Test
    fun parsesMono16() {
        val bytes = wavBytes(1, 48000, 16, 1, shortArrayOf(8192, -8192))
        val ir = IrLoader.parseWav(bytes)
        assertNotNull(ir)
        ir!!
        assertEquals(2, ir.frames)
        assertEquals(1, ir.channels)
        assertEquals(0.25f, ir.samples[0], 1e-3f)
        assertEquals(-0.25f, ir.samples[1], 1e-3f)
    }

    @Test
    fun rejectsGarbage() {
        assertNull(IrLoader.parseWav(ByteArray(10)))
        assertNull(IrLoader.parseWav("not a wav".toByteArray()))
        val wav = wavBytes(1, 48000, 16, 1, shortArrayOf(100))
        assertNull(IrLoader.parseWav(wav.copyOfRange(0, 20)))
    }

    @Test
    fun parsesExtensibleFloat() {
        val samples = floatArrayOf(0.25f, -0.25f)
        val dataBytes = samples.size * 4
        val out = ByteArrayOutputStream()
        val le = { v: Int, n: Int ->
            val b = ByteArray(n)
            for (i in 0 until n) b[i] = ((v shr (8 * i)) and 0xFF).toByte()
            b
        }
        out.write("RIFF".toByteArray())
        out.write(le(36 + 24 + dataBytes, 4))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(le(40, 4))
        out.write(le(0xFFFE, 2))
        out.write(le(1, 2))
        out.write(le(48000, 4))
        out.write(le(48000 * 4, 4))
        out.write(le(4, 2))
        out.write(le(32, 2))
        out.write(le(22, 2))
        out.write(le(0, 2))
        out.write(le(0, 4))
        out.write(le(0x0010000 or (1 shl 16), 4))
        out.write(le(0x0000, 2))
        out.write(byteArrayOf(3, 0, 0, 0, 0, 0, 0x10.toByte(), 0, 0x80.toByte(), 0, 0, 0xAA.toByte(), 0, 0x38.toByte(), 0x9B.toByte(), 0x71.toByte()))
        out.write("data".toByteArray())
        out.write(le(dataBytes, 4))
        val fb = ByteArray(dataBytes)
        ByteBuffer.wrap(fb).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(samples)
        out.write(fb)
        val ir = IrLoader.parseWav(out.toByteArray())
        assertNotNull(ir)
        ir!!
        assertEquals(2, ir.frames)
        assertEquals(1, ir.channels)
        assertEquals(0.25f, ir.samples[0], 1e-6f)
        assertEquals(-0.25f, ir.samples[1], 1e-6f)
    }
}
