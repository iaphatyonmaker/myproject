package com.iacreationart.vibe

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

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

class VibeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeState.load(this)
    }
}
