package com.iacreationart.vibe.data

import android.content.Context
import com.iacreationart.vibe.AudioPrefs
import com.iacreationart.vibe.ThemeMode
import com.iacreationart.vibe.ThemeState
import kotlinx.serialization.json.Json

object SettingsBackup {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun export(context: Context, playlists: List<Playlist>): String = json.encodeToString(
        BackupPayload.serializer(),
        BackupPayload(
            themeMode = ThemeState.mode.name,
            dynamicAccent = ThemeState.dynamicAccent,
            amoled = ThemeState.amoled,
            accentIndex = ThemeState.accentIndex,
            replayGain = AudioPrefs.isReplayGainEnabled(context),
            crossfadeSeconds = AudioPrefs.crossfadeSeconds(context),
            playlists = playlists,
        ),
    )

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
        payload
    }.getOrNull()
}
