package com.iacreationart.vibe.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.iacreationart.vibe.R
import com.iacreationart.vibe.data.Song
import com.iacreationart.vibe.player.LibraryViewModel
import com.iacreationart.vibe.player.PlayerViewModel
import com.iacreationart.vibe.ui.components.SongRow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongListScreen(
    library: LibraryViewModel,
    player: PlayerViewModel,
    onBack: () -> Unit,
) {
    val pending = library.pendingList
    val playlist = pending?.playlistId?.let { id -> library.playlists.find { it.id == id } }
    val songs = if (playlist != null) {
        library.songsOfPlaylist(playlist)
    } else {
        pending?.songs ?: emptyList()
    }
    val editable = playlist != null
    val editablePlaylist = playlist

    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var exportSongs by remember { mutableStateOf<List<Song>?>(null) }

    val exportedMessage = stringResource(R.string.playlist_exported)
    val exportErrorMessage = stringResource(R.string.playlist_export_error)
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/x-mpegurl"),
    ) { uri ->
        val toExport = exportSongs
        exportSongs = null
        if (uri == null || toExport == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { output ->
                output.write(library.m3uFor(toExport).toByteArray(Charsets.UTF_8))
            } ?: error("no output stream")
            true
        }.getOrDefault(false)
        scope.launch {
            snackbar.showSnackbar(if (ok) exportedMessage else exportErrorMessage)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(pending?.title ?: "") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    if (editable) {
                        IconButton(onClick = {
                            exportSongs = songs
                            val safeName = (pending?.title ?: "playlist")
                                .replace(Regex("[^A-Za-z0-9 _-]"), "")
                                .ifBlank { "playlist" }
                            exportLauncher.launch("$safeName.m3u")
                        }) {
                            Icon(
                                Icons.Rounded.SaveAlt,
                                contentDescription = stringResource(R.string.export_playlist),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { player.play(songs, 0) }) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.play_all, songs.size),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = stringResource(R.string.play_all, songs.size),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                SongRow(
                    song = song,
                    onClick = { player.play(songs, index) },
                    trailingContent = if (editablePlaylist != null) {
                        {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        library.moveInPlaylist(editablePlaylist.id, index, index - 1)
                                    },
                                    enabled = index > 0,
                                ) {
                                    Icon(
                                        Icons.Rounded.ArrowUpward,
                                        contentDescription = stringResource(R.string.move_up),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        library.moveInPlaylist(editablePlaylist.id, index, index + 1)
                                    },
                                    enabled = index < songs.lastIndex,
                                ) {
                                    Icon(
                                        Icons.Rounded.ArrowDownward,
                                        contentDescription = stringResource(R.string.move_down),
                                    )
                                }
                                IconButton(
                                    onClick = { library.removeFromPlaylist(editablePlaylist.id, song.id) },
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.remove_from_playlist),
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}
