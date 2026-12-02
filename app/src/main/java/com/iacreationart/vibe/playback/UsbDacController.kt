package com.iacreationart.vibe.playback

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log

data class UsbDacInfo(
    val name: String,
    val vendorId: Int,
    val productId: Int,
    val uacVersion: Int,
    val maxBitDepth: Int,
    val maxChannels: Int,
    val sampleRates: List<Int>,
    val currentRate: Int,
    val dsdRawSupported: Boolean,
) {
    val summary: String
        get() {
            val parts = mutableListOf<String>()
            if (maxBitDepth > 0) parts.add("${maxBitDepth}bit")
            val shownRate = currentRate.takeIf { it > 0 } ?: sampleRates.maxOrNull() ?: 0
            if (shownRate > 0) parts.add("${shownRate / 1000}k")
            if (dsdRawSupported) parts.add("DSD")
            return parts.joinToString("·")
        }
}

object UsbDacController {

    private const val TAG = "VibeUsbDac"
    private const val DESC_TYPE_CS_INTERFACE = 0x24
    private const val SUBTYPE_AC_HEADER = 0x01
    private const val SUBTYPE_AS_GENERAL = 0x01
    private const val SUBTYPE_FORMAT_TYPE = 0x02
    private const val SUBTYPE_INPUT_TERMINAL = 0x02
    private const val SUBTYPE_CLOCK_SOURCE = 0x0A
    private const val CS_SAM_FREQ_CONTROL = 0x01
    private const val REQUEST_CUR = 0x01
    private const val REQUEST_RANGE = 0x02
    private val COMMON_RATES = intArrayOf(
        44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000, 705600, 768000,
    )

    fun probe(context: Context): UsbDacInfo? {
        return runCatching { probeInternal(context) }
            .onFailure { Log.w(TAG, "probe fallo", it) }
            .getOrNull()
    }

    private fun probeInternal(context: Context): UsbDacInfo? {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val device = manager.deviceList.values.firstOrNull { isAudioDevice(it) } ?: return null
        var uacVersion = 0
        var maxBitDepth = 0
        var maxChannels = 0
        val uac1Rates = mutableSetOf<Int>()
        var dsdRaw = false
        var clockId = -1
        var clockInterfaceNum = -1

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            when (iface.interfaceSubclass) {
                0x01 -> {
                    val extras = iface.extras ?: continue
                    uacVersion = uacVersion.takeIf { it != 0 }
                        ?: parseBcdAdc(extras)
                    for (channels in parseInputTerminalChannels(extras)) {
                        if (channels > maxChannels) maxChannels = channels
                    }
                    if (uacVersion >= 200) {
                        val clock = parseClockSourceId(extras)
                        if (clock >= 0 && clockId < 0) {
                            clockId = clock
                            clockInterfaceNum = iface.id
                        }
                    }
                }
                0x02 -> {
                    val extras = iface.extras ?: continue
                    if (!hasIsoOutEndpoint(iface)) continue
                    val general = parseAsGeneral(extras) ?: continue
                    if (general.isUac2 && general.rawDataBit) dsdRaw = true
                    val format = parseFormatType(extras, general.isUac2) ?: continue
                    if (format.bitDepth > maxBitDepth) maxBitDepth = format.bitDepth
                    if (format.channels > maxChannels) maxChannels = format.channels
                    uac1Rates.addAll(format.rates)
                }
            }
        }
        if (maxBitDepth == 0) return null

        var rates = uac1Rates.toList()
        var currentRate = 0
        val connection: UsbDeviceConnection? =
            if (manager.hasPermission(device)) manager.openDevice(device) else null
        if (connection != null) {
            try {
                if (uacVersion >= 200 && clockId >= 0) {
                    rates = queryUac2Rates(connection, clockId, clockInterfaceNum)
                        .ifEmpty { rates }
                    currentRate = queryUac2CurrentRate(connection, clockId, clockInterfaceNum)
                }
            } finally {
                runCatching { connection.close() }
            }
        }
        rates = rates.filter { it > 0 }.distinct().sorted()
        return UsbDacInfo(
            name = device.productName ?: String.format("%04x:%04x", device.vendorId, device.productId),
            vendorId = device.vendorId,
            productId = device.productId,
            uacVersion = uacVersion,
            maxBitDepth = maxBitDepth,
            maxChannels = maxChannels,
            sampleRates = rates,
            currentRate = currentRate,
            dsdRawSupported = dsdRaw,
        )
    }

    private fun isAudioDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_AUDIO) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_AUDIO) return true
        }
        return false
    }

    private fun hasIsoOutEndpoint(iface: UsbInterface): Boolean {
        for (e in 0 until iface.endpointCount) {
            val ep: UsbEndpoint = iface.getEndpoint(e)
            val isIso = ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC
            val isOut = (ep.direction and UsbConstants.USB_ENDPOINT_DIR_MASK) == 0
            if (isIso && isOut) return true
        }
        return false
    }

    private fun descriptors(bytes: ByteArray): List<IntArray> {
        val result = mutableListOf<IntArray>()
        var i = 0
        while (i + 2 < bytes.size) {
            val len = bytes[i].toInt() and 0xFF
            if (len < 3 || i + len > bytes.size) break
            val type = bytes[i + 1].toInt() and 0xFF
            val subtype = bytes[i + 2].toInt() and 0xFF
            if (type == DESC_TYPE_CS_INTERFACE) result.add(intArrayOf(i, len, subtype))
            i += len
        }
        return result
    }

    private fun parseBcdAdc(extras: ByteArray): Int {
        for ((off, len, subtype) in descriptors(extras)) {
            if (subtype != SUBTYPE_AC_HEADER || len < 5) continue
            return ((extras[off + 4].toInt() and 0xFF) shl 8) or (extras[off + 3].toInt() and 0xFF)
        }
        return 0
    }

    private fun parseInputTerminalChannels(extras: ByteArray): List<Int> {
        val channels = mutableListOf<Int>()
        for ((off, len, subtype) in descriptors(extras)) {
            if (subtype != SUBTYPE_INPUT_TERMINAL) continue
            val bLength = extras[off].toInt() and 0xFF
            val at = if (bLength == 12) off + 7 else if (bLength == 17) off + 8 else continue
            channels.add(extras[at].toInt() and 0xFF)
        }
        return channels
    }

    private fun parseClockSourceId(extras: ByteArray): Int {
        for ((off, len, subtype) in descriptors(extras)) {
            if (subtype != SUBTYPE_CLOCK_SOURCE || len < 6) continue
            return extras[off + 3].toInt() and 0xFF
        }
        return -1
    }

    private class AsGeneral(val isUac2: Boolean, val formatTag: Long)

    private val AsGeneral.rawDataBit: Boolean
        get() = isUac2 && (formatTag and 0x80000000L) != 0L

    private fun parseAsGeneral(extras: ByteArray): AsGeneral? {
        for ((off, len, subtype) in descriptors(extras)) {
            if (subtype != SUBTYPE_AS_GENERAL) continue
            return if (len >= 16) {
                val tag = readLe(extras, off + 9, 4)
                AsGeneral(isUac2 = true, formatTag = tag)
            } else if (len >= 7) {
                val tag = readLe(extras, off + 5, 2).toLong()
                AsGeneral(isUac2 = false, formatTag = tag)
            } else {
                continue
            }
        }
        return null
    }

    private class FormatInfo(val bitDepth: Int, val channels: Int, val rates: List<Int>)

    private fun parseFormatType(extras: ByteArray, isUac2: Boolean): FormatInfo? {
        for ((off, len, subtype) in descriptors(extras)) {
            if (subtype != SUBTYPE_FORMAT_TYPE) continue
            val bLength = extras[off].toInt() and 0xFF
            if (isUac2) {
                if (bLength < 6) continue
                val bitDepth = extras[off + 5].toInt() and 0xFF
                return FormatInfo(bitDepth, 0, emptyList())
            }
            val formatType = extras[off + 3].toInt() and 0xFF
            if (formatType != 0x01 || bLength < 8) continue
            val channels = extras[off + 4].toInt() and 0xFF
            val bitDepth = extras[off + 6].toInt() and 0xFF
            val rateCount = extras[off + 7].toInt() and 0xFF
            val rates = mutableListOf<Int>()
            if (rateCount == 0) {
                if (bLength >= 14) {
                    val min = readLe(extras, off + 8, 3)
                    val max = readLe(extras, off + 11, 3)
                    rates.addAll(standardRatesInRange(min, max))
                }
            } else {
                var at = off + 8
                repeat(rateCount) {
                    if (at + 3 > bLength + off) return@repeat
                    rates.add(readLe(extras, at, 3))
                    at += 3
                }
            }
            return FormatInfo(bitDepth, channels, rates)
        }
        return null
    }

    private fun standardRatesInRange(min: Int, max: Int): List<Int> {
        if (min <= 0 || max < min) return emptyList()
        return COMMON_RATES.filter { it in min..max }
    }

    private fun readLe(bytes: ByteArray, off: Int, size: Int): Int {
        var value = 0
        for (i in 0 until size) {
            if (off + i >= bytes.size) return value
            value = value or ((bytes[off + i].toInt() and 0xFF) shl (8 * i))
        }
        return value
    }

    private fun queryUac2Rates(
        connection: UsbDeviceConnection,
        clockId: Int,
        interfaceNum: Int,
    ): List<Int> {
        val buf = ByteArray(2 + 8 * 12)
        val size = runCatching {
            connection.controlTransfer(
                0xA1,
                REQUEST_RANGE,
                (CS_SAM_FREQ_CONTROL shl 8) or 0,
                (clockId shl 8) or interfaceNum,
                buf,
                buf.size,
                2000,
            )
        }.getOrDefault(-1)
        if (size < 2) return emptyList()
        val subRanges = readLe(buf, 0, 2)
        val rates = mutableListOf<Int>()
        for (i in 0 until subRanges) {
            val base = 2 + i * 12
            if (base + 12 > size) break
            val min = readLe(buf, base, 4)
            val max = readLe(buf, base + 4, 4)
            rates.addAll(standardRatesInRange(min, max))
        }
        return rates
    }

    private fun queryUac2CurrentRate(
        connection: UsbDeviceConnection,
        clockId: Int,
        interfaceNum: Int,
    ): Int {
        val buf = ByteArray(4)
        val size = runCatching {
            connection.controlTransfer(
                0xA1,
                REQUEST_CUR,
                (CS_SAM_FREQ_CONTROL shl 8) or 0,
                (clockId shl 8) or interfaceNum,
                buf,
                4,
                2000,
            )
        }.getOrDefault(-1)
        if (size < 4) return 0
        return readLe(buf, 0, 4)
    }
}
