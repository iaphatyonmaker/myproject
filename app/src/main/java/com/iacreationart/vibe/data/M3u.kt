package com.iacreationart.vibe.data

import kotlinx.serialization.Serializable

object M3uWriter {

    fun write(songs: List<Song>): String {
        val builder = StringBuilder("#EXTM3U\n")
        songs.forEach { song ->
            builder.append("#EXTINF:")
                .append(song.durationMs / 1000)
                .append(',')
                .append(song.artist.ifBlank { song.album.ifBlank { song.title } })
                .append(" - ")
                .append(song.title)
                .append('\n')
            val location = song.path.ifBlank { song.externalUri ?: "" }
            if (location.isNotBlank()) {
                builder.append(location).append('\n')
            }
        }
        return builder.toString()
    }
}

@Serializable
data class BackupPayload(
    val themeMode: String,
    val dynamicAccent: Boolean,
    val amoled: Boolean,
    val accentIndex: Int,
    val replayGain: Boolean,
    val crossfadeSeconds: Int,
    val playlists: List<Playlist> = emptyList(),
    val eqEnabled: Boolean? = null,
    val eqDither: Boolean? = null,
    val eqCrossfeed: Boolean? = null,
    val eqGains: List<Float> = emptyList(),
    val eqFreqs: List<Float> = emptyList(),
    val eqQs: List<Float> = emptyList(),
    val bitPerfect: Boolean? = null,
    val gapless: Boolean? = null,
    val floatOutput: Boolean? = null,
    val usbDac: Boolean? = null,
    val dsdDop: Boolean? = null,
    val convolverEnabled: Boolean? = null,
    val convolverWet: Float? = null,
    val convolverIrName: String? = null,
    val convolverIrBase64: String? = null,
    val convolverIrFrames: Int = 0,
    val convolverIrChannels: Int = 0,
    val convolverIrRate: Int = 0,
)
