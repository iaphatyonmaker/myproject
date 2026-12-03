package com.iacreationart.vibe

import com.iacreationart.vibe.playback.UsbExclusivePolicy
import com.iacreationart.vibe.playback.UsbStreamAltInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class UsbExclusivePolicyTest {

    private fun alt(
        ifaceNum: Int = 1,
        altSetting: Int = 1,
        endpoint: Int = 0x01,
        maxPacket: Int = 0x0200,
        bitDepth: Int = 16,
        subslot: Int = 2,
        channels: Int = 2,
        isUac2: Boolean = true,
        dsdRaw: Boolean = false,
    ) = UsbStreamAltInfo(
        ifaceNum = ifaceNum,
        altSetting = altSetting,
        endpointAddress = endpoint,
        maxPacketSize = maxPacket,
        bitDepth = bitDepth,
        subslotBytes = subslot,
        channels = channels,
        isUac2 = isUac2,
        dsdRaw = dsdRaw,
    )

    @Test
    fun selectAltPrefersExactSubslot() {
        val alts = listOf(alt(subslot = 4, bitDepth = 32), alt(subslot = 2, bitDepth = 16))
        val picked = UsbExclusivePolicy.selectAlt(alts, channels = 2, inBytesPerSample = 2)
        assertEquals(2, picked?.subslotBytes)
    }

    @Test
    fun selectAltPrefersLargerOverTruncating() {
        val alts = listOf(alt(subslot = 4, bitDepth = 32), alt(subslot = 2, bitDepth = 16))
        val picked = UsbExclusivePolicy.selectAlt(alts, channels = 2, inBytesPerSample = 3)
        assertEquals(4, picked?.subslotBytes)
    }

    @Test
    fun selectAltRejectsTruncatingAndDsdAndWrongChannels() {
        assertNull(
            UsbExclusivePolicy.selectAlt(
                listOf(alt(subslot = 2)),
                channels = 2,
                inBytesPerSample = 3,
            ),
        )
        assertNull(
            UsbExclusivePolicy.selectAlt(
                listOf(alt(subslot = 3, dsdRaw = true)),
                channels = 2,
                inBytesPerSample = 3,
            ),
        )
        assertNull(
            UsbExclusivePolicy.selectAlt(
                listOf(alt(subslot = 3, channels = 4)),
                channels = 2,
                inBytesPerSample = 3,
            ),
        )
    }

    @Test
    fun selectAltAcceptsUnknownChannelsForStereo() {
        val picked = UsbExclusivePolicy.selectAlt(
            listOf(alt(subslot = 3, channels = 0)),
            channels = 2,
            inBytesPerSample = 3,
        )
        assertEquals(3, picked?.subslotBytes)
    }

    @Test
    fun rateSupported() {
        assertTrue(UsbExclusivePolicy.rateSupported(emptyList(), 44100))
        assertTrue(UsbExclusivePolicy.rateSupported(listOf(44100, 48000), 48000))
        assertFalse(UsbExclusivePolicy.rateSupported(listOf(44100, 48000), 96000))
    }

    @Test
    fun packetGeometryHighSpeed() {
        val (packetsPerMs, packetSize) = UsbExclusivePolicy.packetGeometry(
            frameOutBytes = 4,
            rate = 44100,
            maxPacketUnit = 200,
        )!!
        assertEquals(8, packetsPerMs)
        assertEquals(22, packetSize)
    }

    @Test
    fun packetGeometryRejectsImpossibleBandwidth() {
        assertNull(UsbExclusivePolicy.packetGeometry(frameOutBytes = 4, rate = 44100, maxPacketUnit = 10))
        assertNull(UsbExclusivePolicy.packetGeometry(frameOutBytes = 8, rate = 192000, maxPacketUnit = 100))
    }

    @Test
    fun packPcm16ToSubslot2IsIdentity() {
        val input = bytes(0x01, 0x80, 0xFF, 0x7F)
        val out = ByteBuffer.allocate(4)
        UsbExclusivePolicy.packPcm(wrap(input), out, frames = 2, channels = 1, inBytesPerSample = 2, subslot = 2)
        assertEquals(bytes(0x01, 0x80, 0xFF, 0x7F).toList(), outArray(out, 4).toList())
    }

    @Test
    fun packPcm16ToSubslot3ShiftsLeft() {
        val input = bytes(0x34, 0x12)
        val out = ByteBuffer.allocate(3)
        UsbExclusivePolicy.packPcm(wrap(input), out, frames = 1, channels = 1, inBytesPerSample = 2, subslot = 3)
        assertEquals(bytes(0x00, 0x34, 0x12).toList(), outArray(out, 3).toList())
    }

    @Test
    fun packPcm16ToSubslot4SignExtends() {
        val input = bytes(0x34, 0xF2)
        val out = ByteBuffer.allocate(4)
        UsbExclusivePolicy.packPcm(wrap(input), out, frames = 1, channels = 1, inBytesPerSample = 2, subslot = 4)
        assertEquals(
            bytes(0x34, 0xF2, 0xFF, 0xFF).toList(),
            outArray(out, 4).toList(),
        )
    }

    @Test
    fun packPcm24ToSubslot3IsIdentity() {
        val input = bytes(0x78, 0x56, 0x34)
        val out = ByteBuffer.allocate(3)
        UsbExclusivePolicy.packPcm(wrap(input), out, frames = 1, channels = 1, inBytesPerSample = 3, subslot = 3)
        assertEquals(bytes(0x78, 0x56, 0x34).toList(), outArray(out, 3).toList())
    }

    @Test
    fun packPcm24ToSubslot4SignExtends() {
        val input = bytes(0x78, 0x56, 0xF4)
        val out = ByteBuffer.allocate(4)
        UsbExclusivePolicy.packPcm(wrap(input), out, frames = 1, channels = 1, inBytesPerSample = 3, subslot = 4)
        assertEquals(
            bytes(0x78, 0x56, 0xF4, 0xFF).toList(),
            outArray(out, 4).toList(),
        )
    }

    @Test
    fun packPcmPositiveSamplesZeroExtend() {
        val input24 = bytes(0x78, 0x56, 0x34)
        val out24 = ByteBuffer.allocate(4)
        UsbExclusivePolicy.packPcm(wrap(input24), out24, 1, 1, 3, 4)
        assertEquals(
            bytes(0x78, 0x56, 0x34, 0x00).toList(),
            outArray(out24, 4).toList(),
        )
        val input16 = bytes(0x34, 0x12)
        val out16 = ByteBuffer.allocate(4)
        UsbExclusivePolicy.packPcm(wrap(input16), out16, 1, 1, 2, 4)
        assertEquals(
            bytes(0x34, 0x12, 0x00, 0x00).toList(),
            outArray(out16, 4).toList(),
        )
    }

    @Test
    fun packPcmWritesInterleavedChannels() {
        val input = bytes(0x01, 0x00, 0x02, 0x00)
        val out = ByteBuffer.allocate(6)
        UsbExclusivePolicy.packPcm(wrap(input), out, frames = 1, channels = 2, inBytesPerSample = 2, subslot = 3)
        assertEquals(
            bytes(0x00, 0x01, 0x00, 0x00, 0x02, 0x00).toList(),
            outArray(out, 6).toList(),
        )
    }

    @Test
    fun dsdClockRate() {
        assertEquals(176400, UsbExclusivePolicy.dsdClockRate(176400, 2))
        assertEquals(88200, UsbExclusivePolicy.dsdClockRate(176400, 4))
        assertEquals(176400, UsbExclusivePolicy.dsdClockRate(352800, 4))
        assertEquals(0, UsbExclusivePolicy.dsdClockRate(0, 2))
        assertEquals(0, UsbExclusivePolicy.dsdClockRate(176400, 0))
    }

    @Test
    fun revBits() {
        assertEquals(0x80.toByte(), UsbExclusivePolicy.revBits(0x01.toByte()))
        assertEquals(0x01.toByte(), UsbExclusivePolicy.revBits(0x80.toByte()))
        assertEquals(0xF0.toByte(), UsbExclusivePolicy.revBits(0x0F.toByte()))
        assertEquals(0x00.toByte(), UsbExclusivePolicy.revBits(0x00.toByte()))
        assertEquals(0xFF.toByte(), UsbExclusivePolicy.revBits(0xFF.toByte()))
    }

    @Test
    fun packDsdFromDopSubslot2() {
        val input = bytes(0x05, 0x01, 0x80)
        val out = ByteBuffer.allocate(2)
        UsbExclusivePolicy.packDsdFromDop(wrap(input), out, dsdFrames = 1, channels = 1, subslot = 2)
        assertEquals(
            bytes(0x80, 0x01).toList(),
            outArray(out, 2).toList(),
        )
    }

    @Test
    fun packDsdFromDopSubslot4PairsTwoSamples() {
        val input = bytes(0x05, 0x01, 0x80, 0xFA, 0x0F, 0xF0)
        val out = ByteBuffer.allocate(4)
        UsbExclusivePolicy.packDsdFromDop(wrap(input), out, dsdFrames = 1, channels = 1, subslot = 4)
        assertEquals(
            bytes(0x80, 0x01, 0xF0, 0x0F).toList(),
            outArray(out, 4).toList(),
        )
    }

    @Test
    fun packDsdFromDopStereoInterleaved() {
        val input = bytes(0x05, 0x01, 0x00, 0xFA, 0x80, 0x00)
        val out = ByteBuffer.allocate(4)
        UsbExclusivePolicy.packDsdFromDop(wrap(input), out, dsdFrames = 1, channels = 2, subslot = 2)
        assertEquals(
            bytes(0x80, 0x00, 0x01, 0x00).toList(),
            outArray(out, 4).toList(),
        )
    }

    @Test
    fun selectDsdAltPicksDsdRawPreferringSubslot2() {
        val picked = UsbExclusivePolicy.selectDsdAlt(
            listOf(
                alt(subslot = 3, dsdRaw = false),
                alt(subslot = 4, dsdRaw = true),
                alt(subslot = 2, dsdRaw = true),
            ),
            channels = 2,
        )
        assertEquals(2, picked?.subslotBytes)
        assertTrue(picked?.dsdRaw == true)
    }

    @Test
    fun selectDsdAltRejectsPcmAltsAndWrongChannels() {
        assertNull(
            UsbExclusivePolicy.selectDsdAlt(
                listOf(alt(subslot = 3, dsdRaw = false)),
                channels = 2,
            ),
        )
        assertNull(
            UsbExclusivePolicy.selectDsdAlt(
                listOf(alt(subslot = 2, dsdRaw = true, channels = 6)),
                channels = 2,
            ),
        )
    }

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun wrap(data: ByteArray): ByteBuffer = ByteBuffer.wrap(data)

    private fun outArray(buffer: ByteBuffer, size: Int): ByteArray {
        val array = ByteArray(size)
        buffer.flip()
        buffer.get(array)
        return array
    }
}
