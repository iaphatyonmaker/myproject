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

    fun selectDsdAlt(alts: List<UsbStreamAltInfo>, channels: Int): UsbStreamAltInfo? {
        if (channels <= 0) return null
        val eligible = alts.filter { it.dsdRaw && it.endpointAddress != 0 }
        val channelMatch = eligible.filter {
            it.channels == channels || (it.channels <= 0 && channels == 2)
        }
        return channelMatch.minByOrNull { abs(it.subslotBytes - 2) * 10 + it.subslotBytes }
    }

    fun dsdClockRate(dopSampleRate: Int, subslot: Int): Int {
        if (dopSampleRate <= 0 || subslot <= 0) return 0
        val rate = dopSampleRate * 2 / subslot
        return if (rate > 0) rate else 0
    }

    fun revBits(b: Byte): Byte {
        val v = b.toInt() and 0xFF
        val r = ((v and 0xF0) ushr 4) or ((v and 0x0F) shl 4)
        val r2 = ((r and 0xCC) ushr 2) or ((r and 0x33) shl 2)
        val r3 = ((r2 and 0xAA) ushr 1) or ((r2 and 0x55) shl 1)
        return r3.toByte()
    }

    fun packDsdFromDop(
        input: ByteBuffer,
        out: ByteBuffer,
        dsdFrames: Int,
        channels: Int,
        subslot: Int,
    ) {
        require(subslot == 2 || subslot == 4) { "subslot DSD no soportado: $subslot" }
        var remaining = dsdFrames * channels
        while (remaining > 0) {
            remaining--
            if (subslot == 2) {
                input.get()
                out.put(revBits(input.get()))
                out.put(revBits(input.get()))
            } else {
                input.get()
                out.put(revBits(input.get()))
                out.put(revBits(input.get()))
                input.get()
                out.put(revBits(input.get()))
                out.put(revBits(input.get()))
            }
        }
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
