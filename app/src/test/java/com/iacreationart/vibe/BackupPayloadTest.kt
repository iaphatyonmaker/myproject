package com.iacreationart.vibe

import com.iacreationart.vibe.data.BackupPayload
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPayloadTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun roundTripWithDspFields() {
        val payload = BackupPayload(
            themeMode = "DARK",
            dynamicAccent = true,
            amoled = false,
            accentIndex = 2,
            replayGain = true,
            crossfadeSeconds = 4,
            playlists = emptyList(),
            eqEnabled = true,
            eqDither = false,
            eqCrossfeed = true,
            eqGains = listOf(1f, 2f, 0f, -3f, 0f, 0f, 4f, 0f, 0f, 0f),
            eqFreqs = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f),
            eqQs = listOf(1.1f, 0.7f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f),
            bitPerfect = true,
            gapless = true,
            floatOutput = false,
            usbDac = true,
            dsdDop = false,
            convolverEnabled = true,
            convolverWet = 0.35f,
            convolverIrName = "sala.wav",
            convolverIrBase64 = "AAAA",
            convolverIrFrames = 4800,
            convolverIrChannels = 2,
            convolverIrRate = 48000,
        )
        val text = json.encodeToString(BackupPayload.serializer(), payload)
        val back = json.decodeFromString(BackupPayload.serializer(), text)
        assertEquals(payload, back)
        assertTrue(back.eqEnabled == true)
        assertEquals(0.35f, back.convolverWet)
        assertEquals(10, back.eqGains.size)
    }

    @Test
    fun oldBackupWithoutDspStillParses() {
        val old = """
            {
              "themeMode": "SYSTEM",
              "dynamicAccent": false,
              "amoled": true,
              "accentIndex": 0,
              "replayGain": true,
              "crossfadeSeconds": 0,
              "playlists": []
            }
        """.trimIndent()
        val payload = json.decodeFromString(BackupPayload.serializer(), old)
        assertEquals("SYSTEM", payload.themeMode)
        assertNull(payload.eqEnabled)
        assertNull(payload.convolverEnabled)
        assertTrue(payload.eqGains.isEmpty())
        assertNull(payload.convolverIrBase64)
        assertFalse(payload.bitPerfect == true)
    }
}
