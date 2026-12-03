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
    var amoled by mutableStateOf(false)
        private set
    var accentIndex by mutableStateOf(0)
        private set

    private const val PREFS_NAME = "theme_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_DYNAMIC = "dynamic_accent"
    private const val KEY_AMOLED = "amoled"
    private const val KEY_ACCENT = "accent_index"

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        mode = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_MODE, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)
        dynamicAccent = prefs.getBoolean(KEY_DYNAMIC, true)
        amoled = prefs.getBoolean(KEY_AMOLED, false)
        accentIndex = prefs.getInt(KEY_ACCENT, 0)
    }

    fun setMode(context: Context, value: ThemeMode) {
        mode = value
        persist(context)
    }

    fun setDynamicAccent(context: Context, value: Boolean) {
        dynamicAccent = value
        persist(context)
    }

    fun setAmoled(context: Context, value: Boolean) {
        amoled = value
        persist(context)
    }

    fun setAccentIndex(context: Context, value: Int) {
        accentIndex = value
        persist(context)
    }

    private fun persist(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.name)
            .putBoolean(KEY_DYNAMIC, dynamicAccent)
            .putBoolean(KEY_AMOLED, amoled)
            .putInt(KEY_ACCENT, accentIndex)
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
    private const val KEY_CROSSFADE = "crossfade_seconds"
    private const val KEY_QUEUE = "persisted_queue"
    private const val KEY_RECENT = "recent_song_ids"
    private const val KEY_GAPLESS = "gapless_enabled"
    private const val KEY_BITPERFECT = "bitperfect_enabled"
    private val json = Json { ignoreUnknownKeys = true }

    fun crossfadeSeconds(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_CROSSFADE, 0)
            .coerceIn(0, 12)

    fun setCrossfadeSeconds(context: Context, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CROSSFADE, value.coerceIn(0, 12))
            .apply()
    }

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

    fun recordPlayedSong(context: Context, songId: Long) {
        if (songId <= 0L) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = recentSongIds(context).toMutableList()
        current.removeAll { it == songId }
        current.add(0, songId)
        prefs.edit()
            .putString(KEY_RECENT, current.take(12).joinToString(","))
            .apply()
    }

    fun recentSongIds(context: Context): List<Long> = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RECENT, null)
            ?.split(',')
            ?.mapNotNull { it.trim().toLongOrNull() }
            ?.filter { it > 0L }
            .orEmpty()
    }.getOrDefault(emptyList())

    fun isGaplessEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_GAPLESS, true)

    fun setGaplessEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GAPLESS, value)
            .apply()
    }

    fun isBitPerfectEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BITPERFECT, false)

    fun setBitPerfectEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BITPERFECT, value)
            .apply()
    }

    private const val KEY_SAFEAUDIO = "safe_audio_enabled"

    fun isSafeAudioMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SAFEAUDIO, false)

    fun setSafeAudioMode(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SAFEAUDIO, value)
            .apply()
    }

    private const val KEY_USBDAC = "usbdac_enabled"

    fun isUsbDacEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_USBDAC, false)

    fun setUsbDacEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_USBDAC, value)
            .apply()
    }

    private const val KEY_FLOATOUT = "float_output_enabled"

    fun isFloatOutputEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FLOATOUT, false)

    fun setFloatOutputEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FLOATOUT, value)
            .apply()
    }

    private const val KEY_DSDDOP = "dsd_dop_enabled"

    fun isDsdDopEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DSDDOP, false)

    fun setDsdDopEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DSDDOP, value)
            .apply()
    }
}

class VibeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeState.load(this)
    }
}
