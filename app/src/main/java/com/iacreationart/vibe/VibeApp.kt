package com.iacreationart.vibe

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ThemeMode { SYSTEM, LIGHT, DARK }

object ThemeState {
    var mode by mutableStateOf(ThemeMode.SYSTEM)
        private set
    var dynamicAccent by mutableStateOf(true)
        private set

    private const val PREFS_NAME = "theme_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_DYNAMIC = "dynamic_accent"

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        mode = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_MODE, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)
        dynamicAccent = prefs.getBoolean(KEY_DYNAMIC, true)
    }

    fun setMode(context: Context, value: ThemeMode) {
        mode = value
        persist(context)
    }

    fun setDynamicAccent(context: Context, value: Boolean) {
        dynamicAccent = value
        persist(context)
    }

    private fun persist(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.name)
            .putBoolean(KEY_DYNAMIC, dynamicAccent)
            .apply()
    }
}

@Serializable
data class SavedQueue(
    val ids: List<Long>,
    val index: Int,
    val positionMs: Long,
)

object AudioPrefs {
    private const val PREFS_NAME = "audio_prefs"
    private const val KEY_REPLAYGAIN = "replaygain_enabled"
    private const val KEY_QUEUE = "persisted_queue"
    private val json = Json { ignoreUnknownKeys = true }

    fun isReplayGainEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_REPLAYGAIN, false)

    fun setReplayGainEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_REPLAYGAIN, value)
            .apply()
    }

    fun saveQueue(context: Context, ids: List<Long>, index: Int, positionMs: Long) {
        if (ids.isEmpty()) return
        runCatching {
            val encoded = json.encodeToString(
                SavedQueue.serializer(),
                SavedQueue(ids = ids, index = index, positionMs = positionMs),
            )
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_QUEUE, encoded)
                .apply()
        }
    }

    fun loadQueue(context: Context): SavedQueue? = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_QUEUE, null)
            ?.let { json.decodeFromString(SavedQueue.serializer(), it) }
    }.getOrNull()
}

class VibeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeState.load(this)
    }
}
