package com.iacreationart.vibe.playback

import java.nio.ByteBuffer

class DsdDecoder(channels: Int, dsdRate: Int) {

    companion object {
        val available: Boolean =
            runCatching { System.loadLibrary("vibe_dsp"); true }.getOrDefault(false)
    }

    private var handle: Long = 0L

    init {
        if (available) {
            handle = runCatching { nativeCreate(channels, dsdRate) }.getOrDefault(0L)
        }
    }

    val isValid: Boolean
        get() = handle != 0L

    fun reset() {
        val h = handle
        if (h != 0L) runCatching { nativeReset(h) }
    }

    fun decodeDsfBlock(input: ByteBuffer, blockBytes: Int, output: ByteBuffer): Int {
        val h = handle
        if (h == 0L) return -1
        return runCatching { nativeDecodeDsfBlock(h, input, blockBytes, output) }.getOrDefault(-1)
    }

    fun decodeDff(input: ByteBuffer, byteCount: Int, output: ByteBuffer): Int {
        val h = handle
        if (h == 0L) return -1
        return runCatching { nativeDecodeDff(h, input, byteCount, output) }.getOrDefault(-1)
    }

    fun decodeDopDsfBlock(input: ByteBuffer, blockBytes: Int, output: ByteBuffer): Int {
        val h = handle
        if (h == 0L) return -1
        return runCatching { nativeDecodeDopDsfBlock(h, input, blockBytes, output) }.getOrDefault(-1)
    }

    fun decodeDopDff(input: ByteBuffer, byteCount: Int, output: ByteBuffer): Int {
        val h = handle
        if (h == 0L) return -1
        return runCatching { nativeDecodeDopDff(h, input, byteCount, output) }.getOrDefault(-1)
    }

    fun release() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            runCatching { nativeRelease(h) }
        }
    }

    private external fun nativeCreate(channels: Int, dsdRate: Int): Long
    private external fun nativeReset(handle: Long)
    private external fun nativeDecodeDsfBlock(
        handle: Long,
        input: ByteBuffer,
        blockBytes: Int,
        output: ByteBuffer,
    ): Int

    private external fun nativeDecodeDff(
        handle: Long,
        input: ByteBuffer,
        byteCount: Int,
        output: ByteBuffer,
    ): Int

    private external fun nativeDecodeDopDsfBlock(
        handle: Long,
        input: ByteBuffer,
        blockBytes: Int,
        output: ByteBuffer,
    ): Int

    private external fun nativeDecodeDopDff(
        handle: Long,
        input: ByteBuffer,
        byteCount: Int,
        output: ByteBuffer,
    ): Int

    private external fun nativeRelease(handle: Long)
}
