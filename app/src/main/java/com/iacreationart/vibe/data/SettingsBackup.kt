package com.iacreationart.vibe.data

import android.content.Context
import android.util.Base64
import com.iacreationart.vibe.AudioPrefs
import com.iacreationart.vibe.ThemeMode
import com.iacreationart.vibe.ThemeState
import com.iacreationart.vibe.playback.ConvolverProcessor
import com.iacreationart.vibe.playback.ConvolverState
import com.iacreationart.vibe.playback.ParametricEqProcessor
import com.iacreationart.vibe.playback.ParametricEqState
import java.io.File
import kotlinx.serialization.json.Json

object SettingsBackup {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private const val CONVOLVER_IR_FILE = "convolver_ir.f32"
    private const val CONVOLVER_PREFS = "vibe_convolver"

    fun export(context: Context, playlists: List<Playlist>): String {
        val convPrefs = context.getSharedPreferences(CONVOLVER_PREFS, Context.MODE_PRIVATE)
        val irFrames = convPrefs.getInt("conv.irFrames", 0)
        val irChannels = convPrefs.getInt("conv.irChannels", 0)
        val irRate = convPrefs.getInt("conv.irRate", 0)
        val irBase64 = if (irFrames > 0 && irChannels > 0 && irRate > 0) {
            runCatching {
                val file = File(context.filesDir, CONVOLVER_IR_FILE)
                if (file.exists() && file.length() == irFrames.toLong() * irChannels * 4) {
                    Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                } else null
            }.getOrNull()
        } else null
        return json.encodeToString(
            BackupPayload.serializer(),
            BackupPayload(
                themeMode = ThemeState.mode.name,
                dynamicAccent = ThemeState.dynamicAccent,
                amoled = ThemeState.amoled,
                accentIndex = ThemeState.accentIndex,
                replayGain = AudioPrefs.isReplayGainEnabled(context),
                crossfadeSeconds = AudioPrefs.crossfadeSeconds(context),
                playlists = playlists,
                eqEnabled = ParametricEqState.enabled,
                eqDither = ParametricEqState.dither,
                eqCrossfeed = ParametricEqState.crossfeedEnabled,
                eqGains = ParametricEqState.gains.toList(),
                eqFreqs = ParametricEqState.freqs.toList(),
                eqQs = ParametricEqState.qs.toList(),
                bitPerfect = AudioPrefs.isBitPerfectEnabled(context),
                gapless = AudioPrefs.isGaplessEnabled(context),
                floatOutput = AudioPrefs.isFloatOutputEnabled(context),
                usbDac = AudioPrefs.isUsbDacEnabled(context),
                dsdDop = AudioPrefs.isDsdDopEnabled(context),
                convolverEnabled = ConvolverState.enabled,
                convolverWet = ConvolverState.wet,
                convolverIrName = ConvolverState.irName,
                convolverIrBase64 = irBase64,
                convolverIrFrames = irFrames,
                convolverIrChannels = irChannels,
                convolverIrRate = irRate,
            ),
        )
    }

    fun import(context: Context, text: String): BackupPayload? = runCatching {
        val payload = json.decodeFromString(BackupPayload.serializer(), text)
        ThemeState.setMode(
            context,
            runCatching { ThemeMode.valueOf(payload.themeMode) }.getOrDefault(ThemeMode.SYSTEM),
        )
        ThemeState.setDynamicAccent(context, payload.dynamicAccent)
        ThemeState.setAmoled(context, payload.amoled)
        ThemeState.setAccentIndex(context, payload.accentIndex)
        AudioPrefs.setReplayGainEnabled(context, payload.replayGain)
        AudioPrefs.setCrossfadeSeconds(context, payload.crossfadeSeconds)
        payload.bitPerfect?.let { AudioPrefs.setBitPerfectEnabled(context, it) }
        payload.gapless?.let { AudioPrefs.setGaplessEnabled(context, it) }
        payload.floatOutput?.let { AudioPrefs.setFloatOutputEnabled(context, it) }
        payload.usbDac?.let { AudioPrefs.setUsbDacEnabled(context, it) }
        payload.dsdDop?.let { AudioPrefs.setDsdDopEnabled(context, it) }
        if (payload.eqGains.isNotEmpty()) {
            ParametricEqProcessor.shared.restoreState(
                enabled = payload.eqEnabled ?: ParametricEqState.enabled,
                dither = payload.eqDither ?: ParametricEqState.dither,
                crossfeed = payload.eqCrossfeed ?: ParametricEqState.crossfeedEnabled,
                gains = payload.eqGains.toFloatArray(),
                freqs = payload.eqFreqs.toFloatArray(),
                qs = payload.eqQs.toFloatArray(),
            )
        }
        if (payload.convolverEnabled != null || payload.convolverWet != null) {
            ConvolverProcessor.shared.restoreState(
                context = context,
                enabled = payload.convolverEnabled,
                wet = payload.convolverWet,
                irName = payload.convolverIrName,
                irBase64 = payload.convolverIrBase64,
                irFrames = payload.convolverIrFrames,
                irChannels = payload.convolverIrChannels,
                irRate = payload.convolverIrRate,
            )
        }
        payload
    }.getOrNull()
}
