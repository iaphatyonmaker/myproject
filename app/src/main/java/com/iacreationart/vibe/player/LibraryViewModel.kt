package com.iacreationart.vibe.player

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.iacreationart.vibe.AudioPrefs
import com.iacreationart.vibe.data.Album
import com.iacreationart.vibe.data.Artist
import com.iacreationart.vibe.data.Folder
import com.iacreationart.vibe.data.Genre
import com.iacreationart.vibe.data.MediaRepository
import com.iacreationart.vibe.data.M3uWriter
import com.iacreationart.vibe.data.Playlist
import com.iacreationart.vibe.data.PlaylistStore
import com.iacreationart.vibe.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class PendingList(
    val title: String,
    val songs: List<Song>,
    val playlistId: String? = null,
)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val playlistStore = PlaylistStore(app)

    var songs by mutableStateOf<List<Song>>(emptyList())
        private set
    var genres by mutableStateOf<List<Genre>>(emptyList())
        private set
    var playlists by mutableStateOf<List<Playlist>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var pendingList by mutableStateOf<PendingList?>(null)
    var query by mutableStateOf("")

    val filteredSongs: List<Song>
        get() {
            val q = query.trim()
            if (q.isEmpty()) return songs
            return songs.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.artist.contains(q, ignoreCase = true) ||
                    it.album.contains(q, ignoreCase = true)
            }
        }

    fun refresh() {
        if (loading) return
        loading = true
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = MediaRepository.loadSongs(getApplication())
            val loadedGenres = MediaRepository.loadGenres(getApplication(), loaded)
            withContext(Dispatchers.Main) {
                songs = loaded
                genres = loadedGenres
                loading = false
            }
        }
    }

    fun loadPlaylists() {
        playlists = playlistStore.load()
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        playlists = playlists + Playlist(UUID.randomUUID().toString(), name.trim())
        playlistStore.save(playlists)
    }

    fun addToPlaylist(playlistId: String, songId: Long) {
        playlists = playlists.map { playlist ->
            if (playlist.id == playlistId && songId !in playlist.songIds) {
                playlist.copy(songIds = playlist.songIds + songId)
            } else {
                playlist
            }
        }
        playlistStore.save(playlists)
    }

    fun deletePlaylist(playlistId: String) {
        playlists = playlists.filterNot { it.id == playlistId }
        playlistStore.save(playlists)
    }

    fun removeFromPlaylist(playlistId: String, songId: Long) {
        playlists = playlists.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(songIds = playlist.songIds - songId)
            } else {
                playlist
            }
        }
        playlistStore.save(playlists)
    }

    fun moveInPlaylist(playlistId: String, fromIndex: Int, toIndex: Int) {
        playlists = playlists.map { playlist ->
            if (playlist.id == playlistId) {
                val ids = playlist.songIds.toMutableList()
                if (fromIndex in ids.indices && toIndex in ids.indices && fromIndex != toIndex) {
                    val item = ids.removeAt(fromIndex)
                    ids.add(toIndex, item)
                }
                playlist.copy(songIds = ids)
            } else {
                playlist
            }
        }
        playlistStore.save(playlists)
    }

    fun m3uFor(songs: List<Song>): String = M3uWriter.write(songs)

    val recentSongs: List<Song>
        get() {
            val byId = songs.associateBy { it.id }
            return AudioPrefs.recentSongIds(getApplication()).mapNotNull { byId[it] }
        }

    fun songsOfPlaylist(playlist: Playlist): List<Song> {
        val byId = songs.associateBy { it.id }
        return playlist.songIds.mapNotNull { byId[it] }
    }

    fun importPlaylists(list: List<Playlist>) {
        playlists = list
        playlistStore.save(playlists)
    }

    val albums: List<Album>
        get() = songs
            .groupBy { it.albumId }
            .map { (albumId, list) ->
                Album(
                    id = albumId,
                    name = list.first().album.ifBlank { "" },
                    artist = list.first().artist,
                    songs = list.sortedBy { it.track },
                )
            }
            .sortedWith(compareBy({ it.name.lowercase() }))

    val artists: List<Artist>
        get() = songs
            .groupBy { it.artistId }
            .map { (artistId, list) ->
                Artist(
                    id = artistId,
                    name = list.first().artist,
                    songs = list.sortedBy { it.title.lowercase() },
                )
            }
            .sortedWith(compareBy({ it.name.lowercase() }))

    val folders: List<Folder>
        get() = songs
            .groupBy { it.folder }
            .map { (path, list) ->
                Folder(
                    path = path,
                    name = path.substringAfterLast('/', path),
                    songs = list.sortedBy { it.title.lowercase() },
                )
            }
            .sortedWith(compareBy({ it.name.lowercase() }))
}
