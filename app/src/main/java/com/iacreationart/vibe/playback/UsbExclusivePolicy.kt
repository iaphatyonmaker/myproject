package com.iacreationart.vibe.playback

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil

object UsbExclusivePolicy {

    fun selectAlt(
        alts: List<UsbStreamAltInfo>,
        channels: Int,
        inBytesPerSample: Int,
    ): UsbStreamAltInfo? {
        if (channels <= 0 || inBytesPerSample < 2) return null
        val eligible = alts.filter {
            !it.dsdRaw && it.endpointAddress != 0 && it.subslotBytes >= inBytesPerSample
        }
        val channelMatch = eligible.filter {
            it.channels == channels || (it.channels <= 0 && channels == 2)
        }
        return channelMatch.minByOrNull { abs(it.subslotBytes - inBytesPerSample) * 10 + it.subslotBytes }
    }

    fun rateSupported(dacRates: List<Int>, rate: Int): Boolean {
        if (dacRates.isEmpty()) return true
        return rate in dacRates
    }

    fun packetGeometry(frameOutBytes: Int, rate: Int, maxPacketUnit: Int): Pair<Int, Int>? {
        val bytesPerMs = rate * frameOutBytes / 1000
        if (bytesPerMs <= 0) return null
        var packetsPerMs = 8
        var packetSize = ceil(bytesPerMs / 8.0).toInt()
        if (packetSize > maxPacketUnit) {
            packetsPerMs = 1
            packetSize = bytesPerMs
            if (packetSize > 1023 || packetSize > maxPacketUnit) return null
        }
        return Pair(packetsPerMs, packetSize)
    }

    fun packPcm(
        input: ByteBuffer,
        out: ByteBuffer,
        frames: Int,
        channels: Int,
        inBytesPerSample: Int,
        subslot: Int,
    ) {
        require(subslot >= inBytesPerSample) { "subslot $subslot < entrada $inBytesPerSample" }
        var remaining = frames * channels
        while (remaining > 0) {
            remaining--
            when (inBytesPerSample) {
                2 -> {
                    val b0 = input.get()
                    val b1 = input.get()
                    when (subslot) {
                        2 -> {
                            out.put(b0)
                            out.put(b1)
                        }
                        3 -> {
                            out.put(0)
                            out.put(b0)
                            out.put(b1)
                        }
                        else -> {
                            val sign = signByte(b1)
                            out.put(b0)
                            out.put(b1)
                            out.put(sign)
                            out.put(sign)
                        }
                    }
                }
                else -> {
                    val b0 = input.get()
                    val b1 = input.get()
                    val b2 = input.get()
                    when (subslot) {
                        3 -> {
                            out.put(b0)
                            out.put(b1)
                            out.put(b2)
                        }
                        else -> {
                            out.put(b0)
                            out.put(b1)
                            out.put(b2)
                            out.put(signByte(b2))
                        }
                    }
                }
            }
        }
    }

    private fun signByte(b: Byte): Byte = if (b < 0) 0xFF.toByte() else 0x00
}
