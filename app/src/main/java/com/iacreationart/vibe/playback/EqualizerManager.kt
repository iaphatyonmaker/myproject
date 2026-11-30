package com.iacreationart.vibe.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object EqualizerState {
    var available by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
    var bandDb by mutableStateOf(floatArrayOf())
    var minDb by mutableStateOf(-15f)
        private set
    var maxDb by mutableStateOf(15f)
        private set
    var bassPercent by mutableStateOf(0f)
    var virtualPercent by mutableStateOf(0f)
}

class EqualizerManager {

    companion object {
        val shared by lazy { EqualizerManager() }
    }

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null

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
            EqualizerState.enabled = eq.enabled
            EqualizerState.available = bands > 0
        } catch (_: Throwable) {
            equalizer = null
            EqualizerState.available = false
        }
        try {
            bassBoost = BassBoost(0, sessionId).also {
                EqualizerState.bassPercent = it.roundedStrength / 10f
            }
        } catch (_: Throwable) {
            bassBoost = null
        }
        try {
            virtualizer = Virtualizer(0, sessionId).also {
                EqualizerState.virtualPercent = it.roundedStrength / 10f
            }
        } catch (_: Throwable) {
            virtualizer = null
        }
    }

    fun setEnabled(value: Boolean) {
        try {
            equalizer?.setEnabled(value)
            EqualizerState.enabled = equalizer?.enabled ?: value
        } catch (_: Throwable) {
        }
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
    }

    fun setBass(percent: Float) {
        try {
            bassBoost?.setStrength((percent * 10).toInt().toShort())
        } catch (_: Throwable) {
        }
        EqualizerState.bassPercent = percent
    }

    fun setVirtual(percent: Float) {
        try {
            virtualizer?.setStrength((percent * 10).toInt().toShort())
        } catch (_: Throwable) {
        }
        EqualizerState.virtualPercent = percent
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
