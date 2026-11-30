package com.iacreationart.vibe.data

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@kotlinx.serialization.Serializable
data class Playlist(
    val id: String,
    val name: String,
    val songIds: List<Long> = emptyList(),
)

class PlaylistStore(context: Context) {

    private val file = File(context.filesDir, "playlists.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): List<Playlist> = runCatching {
        if (file.exists()) json.decodeFromString(ListSerializer(Playlist.serializer()), file.readText())
        else emptyList()
    }.getOrDefault(emptyList())

    fun save(playlists: List<Playlist>) {
        runCatching {
            file.writeText(json.encodeToString(ListSerializer(Playlist.serializer()), playlists))
        }
    }
}
