package com.iacreationart.vibe.playback

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.util.Log

data class UsbStreamAltInfo(
    val ifaceNum: Int,
    val altSetting: Int,
    val endpointAddress: Int,
    val maxPacketSize: Int,
    val bitDepth: Int,
    val subslotBytes: Int,
    val channels: Int,
    val isUac2: Boolean,
    val dsdRaw: Boolean,
    val fbEndpoint: Int = 0,
    val fbMaxPacket: Int = 0,
)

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
    val clockId: Int,
    val controlInterfaceNum: Int,
    val streamAlts: List<UsbStreamAltInfo> = emptyList(),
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
    private const val DESC_TYPE_CONFIGURATION = 0x02
    private const val DESC_TYPE_INTERFACE = 0x04
    private const val DESC_TYPE_ENDPOINT = 0x05
    private const val DESC_TYPE_CS_INTERFACE = 0x24
    private const val CLASS_AUDIO = 0x01
    private const val SUBCLASS_CONTROL = 0x01
    private const val SUBCLASS_STREAMING = 0x02
    private const val SUBTYPE_AC_HEADER = 0x01
    private const val SUBTYPE_AS_GENERAL = 0x01
    private const val SUBTYPE_FORMAT_TYPE = 0x02
    private const val SUBTYPE_INPUT_TERMINAL = 0x02
    private const val SUBTYPE_CLOCK_SOURCE = 0x0A
    private const val CS_SAM_FREQ_CONTROL = 0x01
    private const val REQUEST_CUR = 0x01
    private const val REQUEST_RANGE = 0x02
    private const val UAC2_RAW_DATA_BIT = 1L shl 31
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
        val connection: UsbDeviceConnection =
            if (manager.hasPermission(device)) manager.openDevice(device) ?: return null
            else return null
        try {
            val raw = connection.rawDescriptors ?: return null
            val parsed = parseRawDescriptors(raw)
            if (parsed == null || parsed.maxBitDepth == 0) return null

            var rates = parsed.uac1Rates
            var currentRate = 0
            if (parsed.uacVersion >= 200 && parsed.clockId >= 0) {
                rates = queryUac2Rates(connection, parsed.clockId, parsed.controlInterfaceNum)
                    .ifEmpty { rates }
                currentRate = queryUac2CurrentRate(connection, parsed.clockId, parsed.controlInterfaceNum)
            }
            rates = rates.filter { it > 0 }.distinct().sorted()
            return UsbDacInfo(
                name = device.productName
                    ?: String.format("%04x:%04x", device.vendorId, device.productId),
                vendorId = device.vendorId,
                productId = device.productId,
                uacVersion = parsed.uacVersion,
                maxBitDepth = parsed.maxBitDepth,
                maxChannels = parsed.maxChannels,
                sampleRates = rates,
                currentRate = currentRate,
                dsdRawSupported = parsed.dsdRaw,
                clockId = parsed.clockId,
                controlInterfaceNum = parsed.controlInterfaceNum,
                streamAlts = parsed.streamAlts,
            )
        } finally {
            runCatching { connection.close() }
        }
    }

    private fun isAudioDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_AUDIO) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_AUDIO) return true
        }
        return false
    }

    private class Parsed(
        var uacVersion: Int = 0,
        var maxBitDepth: Int = 0,
        var maxChannels: Int = 0,
        var dsdRaw: Boolean = false,
        var clockId: Int = -1,
        var controlInterfaceNum: Int = 0,
        var uac1Rates: List<Int> = emptyList(),
        var streamAlts: List<UsbStreamAltInfo> = emptyList(),
    )

    private class StreamAlt {
        var ifaceNum = 0
        var altSetting = 0
        var isUac2 = false
        var formatTag = 0L
        var bitDepth = 0
        var subslotBytes = 0
        var channels = 0
        var rates = mutableListOf<Int>()
        var hasIsoOut = false
        var endpointAddress = 0
        var maxPacketSize = 0
        var fbEndpoint = 0
        var fbMaxPacket = 0
    }

    private fun parseRawDescriptors(raw: ByteArray): Parsed? {
        if (raw.size < 20) return null
        val parsed = Parsed()
        val streamAlts = mutableListOf<StreamAlt>()
        var ifaceClass = 0
        var ifaceSubclass = 0
        var ifaceNum = 0
        var currentAlt: StreamAlt? = null
        var currentIfaceIso = false
        var pendingAltNum = 0
        var pendingEndpoint = 0
        var pendingMaxPacket = 0
        var pendingFbEndpoint = 0
        var pendingFbMaxPacket = 0
        val controlCs = mutableListOf<ByteArray>()

        var i = 0
        if ((raw[i].toInt() and 0xFF) == 0x12) i += 18
        var sawConfiguration = false
        while (i + 2 <= raw.size) {
            val len = raw[i].toInt() and 0xFF
            if (len < 2 || i + len > raw.size) break
            val type = raw[i + 1].toInt() and 0xFF
            when (type) {
                DESC_TYPE_CONFIGURATION -> {
                    if (sawConfiguration) break
                    sawConfiguration = true
                }
                DESC_TYPE_INTERFACE -> {
                    ifaceClass = raw[i + 5].toInt() and 0xFF
                    ifaceSubclass = raw[i + 6].toInt() and 0xFF
                    ifaceNum = raw[i + 2].toInt() and 0xFF
                    val altNum = raw[i + 3].toInt() and 0xFF
                    currentAlt = null
                    currentIfaceIso = false
                    pendingFbEndpoint = 0
                    pendingFbMaxPacket = 0
                    if (ifaceClass == CLASS_AUDIO && ifaceSubclass == SUBCLASS_STREAMING) {
                        pendingAltNum = altNum
                    }
                    if (ifaceClass == CLASS_AUDIO && ifaceSubclass == SUBCLASS_CONTROL) {
                        parsed.controlInterfaceNum = ifaceNum
                    }
                }
                DESC_TYPE_ENDPOINT -> {
                    val attributes = raw[i + 3].toInt() and 0xFF
                    val address = raw[i + 2].toInt() and 0xFF
                    val maxPacket = (raw[i + 4].toInt() and 0xFF) or
                        ((raw[i + 5].toInt() and 0xFF) shl 8)
                    val isIso = (attributes and 0x03) == 0x01
                    val isOut = (address and 0x80) == 0
                    if (isIso && isOut) {
                        currentIfaceIso = true
                        pendingEndpoint = address
                        pendingMaxPacket = maxPacket
                        currentAlt?.hasIsoOut = true
                        if (currentAlt?.endpointAddress == 0) {
                            currentAlt?.endpointAddress = address
                            currentAlt?.maxPacketSize = maxPacket
                        }
                    } else if (isIso && !isOut && (attributes and 0x0F) == 0x01) {
                        pendingFbEndpoint = address
                        pendingFbMaxPacket = maxPacket
                        currentAlt?.fbEndpoint = address
                        currentAlt?.fbMaxPacket = maxPacket
                    }
                }
                DESC_TYPE_CS_INTERFACE -> {
                    if (ifaceClass != CLASS_AUDIO) {
                        i += len
                        continue
                    }
                    val block = raw.copyOfRange(i, i + len)
                    when (ifaceSubclass) {
                        SUBCLASS_CONTROL -> controlCs.add(block)
                        SUBCLASS_STREAMING -> {
                            val alt = currentAlt ?: StreamAlt().also {
                                it.ifaceNum = ifaceNum
                                it.altSetting = pendingAltNum
                                it.hasIsoOut = currentIfaceIso
                                it.endpointAddress = pendingEndpoint
                                it.maxPacketSize = pendingMaxPacket
                                it.fbEndpoint = pendingFbEndpoint
                                it.fbMaxPacket = pendingFbMaxPacket
                                currentAlt = it
                                streamAlts.add(it)
                            }
                            applyStreamDescriptor(alt, block)
                        }
                    }
                }
            }
            i += len
        }
        if (controlCs.isNotEmpty()) {
            applyControlDescriptors(controlCs, parsed)
        }
        val altInfos = mutableListOf<UsbStreamAltInfo>()
        for (alt in streamAlts) {
            if (!alt.hasIsoOut) continue
            if (alt.bitDepth > parsed.maxBitDepth) parsed.maxBitDepth = alt.bitDepth
            if (alt.channels > parsed.maxChannels) parsed.maxChannels = alt.channels
            val raw = alt.isUac2 && (alt.formatTag and UAC2_RAW_DATA_BIT) != 0L
            if (raw) parsed.dsdRaw = true
            if (!alt.isUac2) parsed.uac1Rates = (parsed.uac1Rates + alt.rates).distinct()
            altInfos.add(
                UsbStreamAltInfo(
                    ifaceNum = alt.ifaceNum,
                    altSetting = alt.altSetting,
                    endpointAddress = alt.endpointAddress,
                    maxPacketSize = alt.maxPacketSize,
                    bitDepth = alt.bitDepth,
                    subslotBytes = if (alt.subslotBytes > 0) alt.subslotBytes else alt.bitDepth / 8,
                    channels = alt.channels,
                    isUac2 = alt.isUac2,
                    dsdRaw = raw,
                    fbEndpoint = alt.fbEndpoint,
                    fbMaxPacket = alt.fbMaxPacket,
                ),
            )
        }
        parsed.streamAlts = altInfos
        return parsed
    }

    private fun applyStreamDescriptor(alt: StreamAlt, block: ByteArray) {
        val subtype = block[2].toInt() and 0xFF
        val bLength = block[0].toInt() and 0xFF
        when (subtype) {
            SUBTYPE_AS_GENERAL -> {
                if (bLength >= 16) {
                    alt.isUac2 = true
                    alt.formatTag = readLe(block, 9, 4).toLong() and 0xFFFFFFFFL
                } else if (bLength >= 7) {
                    alt.isUac2 = false
                    alt.formatTag = readLe(block, 5, 2).toLong()
                }
            }
            SUBTYPE_FORMAT_TYPE -> {
                if (alt.isUac2) {
                    if (bLength >= 6) {
                        alt.subslotBytes = block[4].toInt() and 0xFF
                        alt.bitDepth = block[5].toInt() and 0xFF
                    }
                } else {
                    val formatType = block[3].toInt() and 0xFF
                    if (formatType != 0x01 || bLength < 8) return
                    alt.channels = block[4].toInt() and 0xFF
                    alt.subslotBytes = block[5].toInt() and 0xFF
                    alt.bitDepth = block[6].toInt() and 0xFF
                    val rateCount = block[7].toInt() and 0xFF
                    if (rateCount == 0) {
                        if (bLength >= 14) {
                            val min = readLe(block, 8, 3)
                            val max = readLe(block, 11, 3)
                            alt.rates.addAll(standardRatesInRange(min, max))
                        }
                    } else {
                        var at = 8
                        repeat(rateCount) {
                            if (at + 3 > bLength) return@repeat
                            alt.rates.add(readLe(block, at, 3))
                            at += 3
                        }
                    }
                }
            }
        }
    }

    private fun applyControlDescriptors(blocks: List<ByteArray>, parsed: Parsed) {
        val channelCandidates = mutableListOf<Int>()
        for (block in blocks) {
            val subtype = block[2].toInt() and 0xFF
            val bLength = block[0].toInt() and 0xFF
            when (subtype) {
                SUBTYPE_AC_HEADER -> {
                    if (bLength >= 5 && parsed.uacVersion == 0) {
                        parsed.uacVersion = ((block[4].toInt() and 0xFF) shl 8) or
                            (block[3].toInt() and 0xFF)
                    }
                }
                SUBTYPE_INPUT_TERMINAL -> {
                    val at = if (bLength == 12) 7 else if (bLength == 17) 8 else continue
                    channelCandidates.add(block[at].toInt() and 0xFF)
                }
                SUBTYPE_CLOCK_SOURCE -> {
                    if (bLength >= 6 && parsed.clockId < 0) {
                        parsed.clockId = block[3].toInt() and 0xFF
                    }
                }
            }
        }
        for (channels in channelCandidates) {
            if (channels > parsed.maxChannels) parsed.maxChannels = channels
        }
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
        val buf = ByteArray(2 + 16 * 12)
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
