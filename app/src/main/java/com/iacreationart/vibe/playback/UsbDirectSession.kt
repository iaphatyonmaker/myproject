package com.iacreationart.vibe.playback

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin

object UsbDirectSession {

    val available: Boolean =
        runCatching { System.loadLibrary("vibe_dsp"); true }.getOrDefault(false)

    private const val PACKETS_PER_URB = 64
    private const val NUM_URBS = 16
    private const val TEST_TONE_HZ = 440f
    private const val TEST_TONE_SECONDS = 2.5f
    private const val TEST_TONE_LEVEL = 0.25f

    private external fun nativeUsbOpen(
        fd: Int,
        endpoint: Int,
        packetSize: Int,
        packetsPerUrb: Int,
        numUrbs: Int,
    ): Long

    private external fun nativeUsbWrite(handle: Long, buffer: ByteBuffer, len: Int): Int

    private external fun nativeUsbBuffered(handle: Long): Int

    private external fun nativeUsbStop(handle: Long)

    fun playTestTone(context: Context) {
        val app = context.applicationContext
        Thread {
            runCatching { playTestToneInternal(app) }
                .onFailure {
                    toast(app, "USB exclusivo: ${it.message ?: "error"}")
                }
        }.start()
    }

    private fun toast(context: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
        }
    }

    private fun playTestToneInternal(context: Context) {
        if (!available) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "NDK"))
            return
        }
        val info = UsbDacController.probe(context)
        if (info == null) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_no_dac))
            return
        }
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
        val device = manager?.deviceList?.values?.firstOrNull {
            it.vendorId == info.vendorId && it.productId == info.productId
        }
        if (manager == null || device == null) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_no_dac))
            return
        }
        if (!manager.hasPermission(device)) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_permiso))
            return
        }
        val alt = chooseAlt(info)
        if (alt == null) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "sin alt PCM"))
            return
        }
        val rate = chooseRate(info, alt)
        val channels = if (alt.channels > 0) alt.channels else info.maxChannels.coerceAtLeast(2)
        val subslot = alt.subslotBytes.coerceIn(2, 4)
        val frameBytes = channels * subslot
        val bytesPerMs = rate * frameBytes / 1000
        var packetsPerMs = 8
        var packetSize = ceil(bytesPerMs / 8.0).toInt()
        val unit = (alt.maxPacketSize and 0x7FF) * (1 + ((alt.maxPacketSize shr 11) and 0x3))
        if (packetSize > unit) {
            packetsPerMs = 1
            packetSize = bytesPerMs
            if (packetSize > 1023 || packetSize > unit) {
                toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "ancho de banda"))
                return
            }
        }
        val connection = manager.openDevice(device)
        if (connection == null) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "openDevice"))
            return
        }
        try {
            val iface = (0 until device.interfaceCount)
                .map { device.getInterface(it) }
                .firstOrNull { it.id == alt.ifaceNum && it.alternateSetting == alt.altSetting }
                ?: (0 until device.interfaceCount)
                    .map { device.getInterface(it) }
                    .firstOrNull { it.id == alt.ifaceNum }
            if (iface == null) {
                toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "interfaz"))
                return
            }
            if (!connection.claimInterface(iface, true)) {
                toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "claim"))
                return
            }
            try {
                connection.controlTransfer(0x01, 0x0B, alt.altSetting, alt.ifaceNum, null, 0, 2000)
                setSampleRate(connection, info, alt, rate)
                val handle = nativeUsbOpen(
                    connection.fileDescriptor,
                    alt.endpointAddress,
                    packetSize,
                    PACKETS_PER_URB * packetsPerMs / 8,
                    NUM_URBS,
                )
                if (handle == 0L) {
                    toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "URBs"))
                    return
                }
                try {
                    streamTestTone(handle, rate, channels, subslot, packetsPerMs)
                    toast(
                        context,
                        context.getString(
                            com.iacreationart.vibe.R.string.usb_direct_ok,
                            "${rate / 1000}kHz ${alt.bitDepth}bit",
                        ),
                    )
                } finally {
                    nativeUsbStop(handle)
                }
            } finally {
                runCatching { connection.releaseInterface(iface) }
            }
        } finally {
            runCatching { connection.close() }
        }
    }

    private fun chooseAlt(info: UsbDacInfo): UsbStreamAltInfo? {
        val candidates = info.streamAlts
            .filter { it.bitDepth >= 16 && it.endpointAddress != 0 && !it.dsdRaw }
            .sortedBy { it.bitDepth }
        return candidates.firstOrNull() ?: info.streamAlts.firstOrNull {
            it.endpointAddress != 0 && !it.dsdRaw
        }
    }

    private fun chooseRate(info: UsbDacInfo, alt: UsbStreamAltInfo): Int {
        val rates = (if (alt.isUac2) info.sampleRates else altRates(info, alt))
            .ifEmpty { info.sampleRates }
        val preferred = intArrayOf(44100, 48000)
        for (rate in preferred) {
            if (rates.isEmpty() || rate in rates) return rate
        }
        return rates.filter { it >= 44100 }.minOrNull() ?: rates.minOrNull() ?: 48000
    }

    private fun altRates(info: UsbDacInfo, alt: UsbStreamAltInfo): List<Int> {
        return if (alt.isUac2) emptyList() else info.sampleRates
    }

    private fun setSampleRate(
        connection: android.hardware.usb.UsbDeviceConnection,
        info: UsbDacInfo,
        alt: UsbStreamAltInfo,
        rate: Int,
    ) {
        runCatching {
            if (info.uacVersion >= 200 && info.clockId >= 0) {
                val buf = byteArrayOf(
                    (rate and 0xFF).toByte(),
                    ((rate shr 8) and 0xFF).toByte(),
                    ((rate shr 16) and 0xFF).toByte(),
                    ((rate shr 24) and 0xFF).toByte(),
                )
                connection.controlTransfer(
                    0x21,
                    0x01,
                    (0x01 shl 8) or 0,
                    (info.clockId shl 8) or info.controlInterfaceNum,
                    buf,
                    4,
                    2000,
                )
            } else {
                val buf = byteArrayOf(
                    (rate and 0xFF).toByte(),
                    ((rate shr 8) and 0xFF).toByte(),
                    ((rate shr 16) and 0xFF).toByte(),
                )
                connection.controlTransfer(
                    0x22,
                    0x01,
                    0x0100,
                    alt.endpointAddress,
                    buf,
                    3,
                    2000,
                )
            }
        }
    }

    private fun streamTestTone(handle: Long, rate: Int, channels: Int, subslot: Int, packetsPerMs: Int) {
        val totalFrames = (rate * TEST_TONE_SECONDS).toInt()
        val framesPerChunk = 8192
        val chunkBytes = framesPerChunk * channels * subslot
        val buffer = ByteBuffer.allocateDirect(chunkBytes).order(ByteOrder.LITTLE_ENDIAN)
        var frame = 0
        while (frame < totalFrames) {
            val count = minOf(framesPerChunk, totalFrames - frame)
            buffer.clear()
            for (i in 0 until count) {
                val phase = 2.0 * PI * TEST_TONE_HZ * ((frame + i).toDouble() / rate)
                val sample = (sin(phase) * TEST_TONE_LEVEL * 8388607.0).toInt()
                repeat(channels) {
                    writeSample(buffer, sample, subslot)
                }
            }
            buffer.flip()
            var written = 0
            while (written < buffer.limit()) {
                val rc = nativeUsbWrite(handle, buffer, buffer.limit() - written)
                if (rc <= 0) return
                written += rc
            }
            frame += count
        }
        val drainMs = (PACKETS_PER_URB * NUM_URBS / packetsPerMs).toLong()
        Thread.sleep(drainMs + 100)
    }

    private fun writeSample(buffer: ByteBuffer, sample24: Int, subslot: Int) {
        when (subslot) {
            2 -> {
                val s = (sample24 shr 8).coerceIn(-32768, 32767)
                buffer.put((s and 0xFF).toByte())
                buffer.put(((s shr 8) and 0xFF).toByte())
            }
            3 -> {
                buffer.put((sample24 and 0xFF).toByte())
                buffer.put(((sample24 shr 8) and 0xFF).toByte())
                buffer.put(((sample24 shr 16) and 0xFF).toByte())
            }
            else -> {
                val s = sample24 shl 8
                buffer.put((s and 0xFF).toByte())
                buffer.put(((s shr 8) and 0xFF).toByte())
                buffer.put(((s shr 16) and 0xFF).toByte())
                buffer.put(((s shr 24) and 0xFF).toByte())
            }
        }
    }
}
