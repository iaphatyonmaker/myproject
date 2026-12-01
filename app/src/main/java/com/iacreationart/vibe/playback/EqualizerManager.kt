package com.iacreationart.vibe.playback

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object EqualizerState {
    var available by mutableStateOf(false)
    var enabled by mutableStateOf(false)
    var bandDb by mutableStateOf(floatArrayOf())
    var minDb by mutableStateOf(-15f)
    var maxDb by mutableStateOf(15f)
    var bassPercent by mutableStateOf(0f)
    var virtualPercent by mutableStateOf(0f)
}

class EqualizerManager {

    companion object {
        val shared by lazy { EqualizerManager() }
        private const val PREFS = "vibe_eq"
        private const val KEY_ENABLED = "eq.enabled"
        private const val KEY_BANDS = "eq.bands"
        private const val KEY_BASS = "eq.bass"
        private const val KEY_VIRTUAL = "eq.virtual"
    }

    private var prefs: android.content.SharedPreferences? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    fun attach(sessionId: Int) {
        if (sessionId <= 0) return
        detach()
        try {
            val eq = Equalizer(0, sessionId)
            equalizer = eq
            val range = eq.bandLevelRange
            EqualizerState.minDb = range[0] / 100f
            EqualizerState.maxDb = range[1] / 100f
            val bands = eq.numberOfBands.toInt()
            EqualizerState.bandDb = FloatArray(bands) { i ->
                eq.getBandLevel(i.toShort()) / 100f
            }
            EqualizerState.available = bands > 0
            restore(eq, bands)
        } catch (_: Throwable) {
            equalizer = null
            EqualizerState.available = false
        }
        try {
            bassBoost = BassBoost(0, sessionId)
        } catch (_: Throwable) {
            bassBoost = null
        }
        try {
            virtualizer = Virtualizer(0, sessionId)
        } catch (_: Throwable) {
            virtualizer = null
        }
        restoreBoosts()
    }

    private fun restore(eq: Equalizer, bands: Int) {
        val p = prefs ?: return
        val savedBands = p.getString(KEY_BANDS, null)
            ?.split(",")
            ?.mapNotNull { it.toFloatOrNull() }
        if (savedBands != null && savedBands.size == bands) {
            for (i in 0 until bands) {
                try {
                    eq.setBandLevel(i.toShort(), (savedBands[i] * 100).toInt().toShort())
                } catch (_: Throwable) {
                }
            }
            EqualizerState.bandDb = savedBands.toFloatArray()
        }
        val savedEnabled = p.getBoolean(KEY_ENABLED, false)
        try {
            eq.setEnabled(savedEnabled)
            EqualizerState.enabled = eq.enabled
        } catch (_: Throwable) {
        }
    }

    private fun restoreBoosts() {
        val p = prefs ?: return
        bassBoost?.let {
            val saved = p.getFloat(KEY_BASS, 0f)
            try {
                it.setStrength((saved * 10).toInt().toShort())
            } catch (_: Throwable) {
            }
            EqualizerState.bassPercent = saved
        }
        virtualizer?.let {
            val saved = p.getFloat(KEY_VIRTUAL, 0f)
            try {
                it.setStrength((saved * 10).toInt().toShort())
            } catch (_: Throwable) {
            }
            EqualizerState.virtualPercent = saved
        }
    }

    private fun persistBands() {
        prefs?.edit()
            ?.putString(KEY_BANDS, EqualizerState.bandDb.joinToString(",") { "${"%.1f".format(it)}" })
            ?.putBoolean(KEY_ENABLED, EqualizerState.enabled)
            ?.apply()
    }

    fun setEnabled(value: Boolean) {
        try {
            equalizer?.setEnabled(value)
            EqualizerState.enabled = equalizer?.enabled ?: value
        } catch (_: Throwable) {
        }
        prefs?.edit()?.putBoolean(KEY_ENABLED, EqualizerState.enabled)?.apply()
    }

    fun setBandDb(band: Int, db: Float) {
        val eq = equalizer ?: return
        try {
            eq.setBandLevel(band.toShort(), (db * 100).toInt().toShort())
        } catch (_: Throwable) {
        }
        val updated = EqualizerState.bandDb.copyOf()
        if (band in updated.indices) updated[band] = db
        EqualizerState.bandDb = updated
        persistBands()
    }

    fun setBass(percent: Float) {
        try {
            bassBoost?.setStrength((percent * 10).toInt().toShort())
        } catch (_: Throwable) {
        }
        EqualizerState.bassPercent = percent
        prefs?.edit()?.putFloat(KEY_BASS, percent)?.apply()
    }

    fun setVirtual(percent: Float) {
        try {
            virtualizer?.setStrength((percent * 10).toInt().toShort())
        } catch (_: Throwable) {
        }
        EqualizerState.virtualPercent = percent
        prefs?.edit()?.putFloat(KEY_VIRTUAL, percent)?.apply()
    }

    fun detach() {
        runCatching { equalizer?.enabled = false }
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        EqualizerState.available = false
        EqualizerState.bandDb = floatArrayOf()
    }
}
