package com.iacreationart.vibe

import com.iacreationart.vibe.data.BackupPayload
import com.iacreationart.vibe.data.M3uWriter
import com.iacreationart.vibe.data.Playlist
import com.iacreationart.vibe.data.Song
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uAndBackupTest {

    private fun song(
        id: Long,
        title: String,
        artist: String = "",
        album: String = "",
        path: String = "",
        externalUri: String? = null,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        albumId = 1L,
        artistId = 1L,
        durationMs = 65_000L,
        track = 1,
        year = 2024,
        folder = "/music",
        path = path,
        sizeBytes = 0L,
        mimeType = "audio/mpeg",
        externalUri = externalUri,
    )

    @Test
    fun m3uWritesHeaderAndEntries() {
        val m3u = M3uWriter.write(
            listOf(
                song(1, "Canción", artist = "Artista", path = "/music/cancion.mp3"),
                song(2, "Externa", externalUri = "content://media/external/2"),
            ),
        )
        assertTrue(m3u.startsWith("#EXTM3U"))
        assertTrue(m3u.contains("#EXTINF:65,Artista - Canción"))
        assertTrue(m3u.contains("/music/cancion.mp3"))
        assertTrue(m3u.contains("content://media/external/2"))
    }

    @Test
    fun m3uFallsBackToTitleWhenNoArtistOrAlbum() {
        val m3u = M3uWriter.write(listOf(song(1, "Solo")))
        assertTrue(m3u.contains("#EXTINF:65,Solo - Solo"))
    }

    @Test
    fun backupPayloadRoundTrips() {
        val payload = BackupPayload(
            themeMode = "DARK",
            dynamicAccent = false,
            amoled = true,
            accentIndex = 3,
            replayGain = true,
            crossfadeSeconds = 6,
            playlists = listOf(Playlist(id = "p1", name = "Favoritas", songIds = listOf(1L, 2L))),
        )
        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(BackupPayload.serializer(), payload)
        val decoded = json.decodeFromString(BackupPayload.serializer(), encoded)
        assertEquals(payload, decoded)
    }

    @Test
    fun savedQueueRoundTrips() {
        val json = Json { ignoreUnknownKeys = true }
        val queue = SavedQueue(ids = listOf(4L, 7L, 9L), index = 1, positionMs = 42_000L)
        val encoded = json.encodeToString(SavedQueue.serializer(), queue)
        val decoded = json.decodeFromString(SavedQueue.serializer(), encoded)
        assertEquals(queue, decoded)
    }
}
