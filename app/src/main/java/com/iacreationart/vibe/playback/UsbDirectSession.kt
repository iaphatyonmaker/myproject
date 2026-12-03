package com.iacreationart.vibe.playback

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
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

    internal const val PACKETS_PER_URB = 64
    private const val NUM_URBS = 16
    private const val TEST_TONE_HZ = 440f
    private const val TEST_TONE_SECONDS = 2.5f
    private const val TEST_TONE_LEVEL = 0.25f

    private val streamLock = Any()
    private var streamOpen = false

    internal external fun nativeUsbOpen(
        fd: Int,
        endpoint: Int,
        packetSize: Int,
        packetsPerUrb: Int,
        numUrbs: Int,
        silenceValue: Int,
        fbEndpoint: Int,
        fbPacketSize: Int,
        fbMaxPacket: Int,
        frameOutBytes: Int,
        freqNominal: Int,
    ): Long

    internal external fun nativeUsbWrite(handle: Long, buffer: ByteBuffer, len: Int): Int

    internal external fun nativeUsbBuffered(handle: Long): Int

    internal external fun nativeUsbPending(handle: Long): Int

    internal external fun nativeUsbPause(handle: Long, pause: Boolean)

    internal external fun nativeUsbFlush(handle: Long)

    internal external fun nativeUsbStop(handle: Long)

    internal class UsbProbe(
        val manager: UsbManager,
        val info: UsbDacInfo,
        val device: UsbDevice,
    )

    internal data class OpenedStream(
        val handle: Long,
        val connection: UsbDeviceConnection,
        val iface: UsbInterface,
        val rate: Int,
        val channels: Int,
        val subslotBytes: Int,
        val packetsPerMs: Int,
        val packetSize: Int,
        val packetsPerUrb: Int,
        val numUrbs: Int,
    ) {
        val frameOutBytes: Int = channels * subslotBytes
    }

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

    internal fun probeDac(context: Context): UsbProbe? {
        val info = UsbDacController.probe(context) ?: return null
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val device = manager.deviceList.values.firstOrNull {
            it.vendorId == info.vendorId && it.productId == info.productId
        } ?: return null
        if (!manager.hasPermission(device)) return null
        return UsbProbe(manager, info, device)
    }

    internal fun openStream(
        context: Context,
        probe: UsbProbe,
        alt: UsbStreamAltInfo,
        rate: Int,
        silenceValue: Int,
        showToast: Boolean,
    ): OpenedStream? {
        synchronized(streamLock) {
            if (streamOpen) {
                if (showToast) toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "sesión activa"))
                return null
            }
            val channels = if (alt.channels > 0) alt.channels else probe.info.maxChannels.coerceAtLeast(2)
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
                    if (showToast) toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "ancho de banda"))
                    return null
                }
            }
            val connection = probe.manager.openDevice(probe.device)
            if (connection == null) {
                if (showToast) toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "openDevice"))
                return null
            }
            var iface: UsbInterface? = null
            try {
                iface = (0 until probe.device.interfaceCount)
                    .map { probe.device.getInterface(it) }
                    .firstOrNull { it.id == alt.ifaceNum && it.alternateSetting == alt.altSetting }
                    ?: (0 until probe.device.interfaceCount)
                        .map { probe.device.getInterface(it) }
                        .firstOrNull { it.id == alt.ifaceNum }
                if (iface == null) {
                    if (showToast) toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "interfaz"))
                    return null
                }
                if (!connection.claimInterface(iface, true)) {
                    if (showToast) toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "claim"))
                    return null
                }
                connection.controlTransfer(0x01, 0x0B, alt.altSetting, alt.ifaceNum, null, 0, 2000)
                setSampleRate(connection, probe.info, alt, rate)
                val fbEndpoint = alt.fbEndpoint
                val fbPacketSize = if (fbEndpoint != 0) {
                    if ((alt.fbMaxPacket and 0x7FF) >= 4) 4 else 3
                } else 0
                val freqNominal = if (packetsPerMs == 8) {
                    (((rate.toLong() shl 10) + 62) / 125).toInt()
                } else {
                    (((rate.toLong() shl 13) + 62) / 125).toInt()
                }
                val handle = nativeUsbOpen(
                    connection.fileDescriptor,
                    alt.endpointAddress,
                    packetSize,
                    PACKETS_PER_URB * packetsPerMs / 8,
                    NUM_URBS,
                    silenceValue,
                    fbEndpoint,
                    fbPacketSize,
                    alt.fbMaxPacket,
                    frameBytes,
                    freqNominal,
                )
                if (handle == 0L) {
                    if (showToast) toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "URBs"))
                    runCatching { connection.releaseInterface(iface) }
                    runCatching { connection.close() }
                    return null
                }
                streamOpen = true
                return OpenedStream(
                    handle = handle,
                    connection = connection,
                    iface = iface,
                    rate = rate,
                    channels = channels,
                    subslotBytes = subslot,
                    packetsPerMs = packetsPerMs,
                    packetSize = packetSize,
                    packetsPerUrb = PACKETS_PER_URB * packetsPerMs / 8,
                    numUrbs = NUM_URBS,
                )
            } catch (t: Throwable) {
                if (showToast) toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, t.message ?: "error"))
                runCatching { iface?.let { connection.releaseInterface(it) } }
                runCatching { connection.close() }
                return null
            }
        }
    }

    internal fun closeStream(stream: OpenedStream) {
        synchronized(streamLock) {
            runCatching { nativeUsbStop(stream.handle) }
            runCatching { stream.connection.releaseInterface(stream.iface) }
            runCatching { stream.connection.close() }
            streamOpen = false
        }
    }

    private fun playTestToneInternal(context: Context) {
        if (!available) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "NDK"))
            return
        }
        val probe = probeDac(context)
        if (probe == null) {
            val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            val hasUnpermittedDac = manager?.deviceList?.values?.any { isAudioDevice(it) } == true
            if (hasUnpermittedDac) {
                toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_permiso))
            } else {
                toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_no_dac))
            }
            return
        }
        val alt = chooseAlt(probe.info)
        if (alt == null) {
            toast(context, context.getString(com.iacreationart.vibe.R.string.usb_direct_error, "sin alt PCM"))
            return
        }
        val rate = chooseRate(probe.info, alt)
        val opened = openStream(context, probe, alt, rate, silenceValue = 0, showToast = true) ?: return
        try {
            streamTestTone(opened)
            toast(
                context,
                context.getString(
                    com.iacreationart.vibe.R.string.usb_direct_ok,
                    "${rate / 1000}kHz ${alt.bitDepth}bit",
                ),
            )
        } finally {
            closeStream(opened)
        }
    }

    private fun isAudioDevice(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_AUDIO) return true
        }
        return false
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
        val rates = info.sampleRates
        val preferred = intArrayOf(44100, 48000)
        for (rate in preferred) {
            if (rates.isEmpty() || rate in rates) return rate
        }
        return rates.filter { it >= 44100 }.minOrNull() ?: rates.minOrNull() ?: 48000
    }

    private fun setSampleRate(
        connection: UsbDeviceConnection,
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

    private fun streamTestTone(opened: OpenedStream) {
        val totalFrames = (opened.rate * TEST_TONE_SECONDS).toInt()
        val framesPerChunk = 8192
        val chunkBytes = framesPerChunk * opened.frameOutBytes
        val buffer = ByteBuffer.allocateDirect(chunkBytes).order(ByteOrder.LITTLE_ENDIAN)
        var frame = 0
        while (frame < totalFrames) {
            val count = minOf(framesPerChunk, totalFrames - frame)
            buffer.clear()
            for (i in 0 until count) {
                val phase = 2.0 * PI * TEST_TONE_HZ * ((frame + i).toDouble() / opened.rate)
                val sample = (sin(phase) * TEST_TONE_LEVEL * 8388607.0).toInt()
                repeat(opened.channels) {
                    writeSample(buffer, sample, opened.subslotBytes)
                }
            }
            buffer.flip()
            var written = 0
            while (written < buffer.limit()) {
                val rc = nativeUsbWrite(opened.handle, buffer, buffer.limit() - written)
                if (rc <= 0) return
                written += rc
            }
            frame += count
        }
        val drainMs = (PACKETS_PER_URB * NUM_URBS / opened.packetsPerMs).toLong()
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
