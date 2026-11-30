package com.iacreationart.vibe.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.iacreationart.vibe.R
import com.iacreationart.vibe.ThemeMode
import com.iacreationart.vibe.ThemeState
import com.iacreationart.vibe.data.Song
import com.iacreationart.vibe.player.LibraryViewModel
import com.iacreationart.vibe.player.PendingList
import com.iacreationart.vibe.player.PlayerViewModel
import com.iacreationart.vibe.ui.components.CoverImage
import com.iacreationart.vibe.ui.components.EmptyState
import com.iacreationart.vibe.ui.components.SongRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    library: LibraryViewModel,
    player: PlayerViewModel,
    onOpenList: () -> Unit,
    onOpenNowPlaying: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var songForSheet by remember { mutableStateOf<Song?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var searchActive by rememberSaveable { mutableStateOf(false) }

    val tabs = listOf(
        stringResource(R.string.tab_songs),
        stringResource(R.string.tab_albums),
        stringResource(R.string.tab_artists),
        stringResource(R.string.tab_folders),
        stringResource(R.string.tab_playlists),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    IconButton(onClick = {
                        searchActive = !searchActive
                        if (!searchActive) library.setQuery("")
                    }) {
                        Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.search))
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.settings))
                    }
                    SettingsMenu(
                        expanded = showSettings,
                        onDismiss = { showSettings = false },
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            if (tab == 4 && !searchActive) {
                FloatingActionButton(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.new_playlist))
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (searchActive) {
                OutlinedTextField(
                    value = library.query,
                    onValueChange = { library.setQuery(it) },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { library.setQuery("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = null)
                        }
                    },
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (library.query.isNotBlank()) {
                SearchResults(library = library, onOpenList = onOpenList, player = player)
            } else {
                if (!searchActive) {
                    TabRow(selectedTabIndex = tab) {
                        tabs.forEachIndexed { index, title ->
                            Tab(
                                selected = tab == index,
                                onClick = { tab = index },
                                text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
                when (tab) {
                    0 -> SongsTab(library, player, onMore = { songForSheet = it })
                    1 -> AlbumsTab(library, onOpenList = onOpenList)
                    2 -> ArtistsTab(library, onOpenList = onOpenList)
                    3 -> FoldersTab(library, onOpenList = onOpenList)
                    4 -> PlaylistsTab(library, onOpenList = onOpenList)
                }
            }
        }
    }

    songForSheet?.let { song ->
        AddToPlaylistSheet(
            library = library,
            song = song,
            onDismiss = { songForSheet = null },
            onRequestCreate = {
                songForSheet = null
                showCreateDialog = true
            },
        )
    }

    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name ->
                library.createPlaylist(name)
                showCreateDialog = false
            },
        )
    }
}

@Composable
private fun SearchResults(
    library: LibraryViewModel,
    player: PlayerViewModel,
    onOpenList: () -> Unit,
) {
    val q = library.query.trim()
    val songMatches = library.filteredSongs
    val albumMatches = library.albums.filter { it.name.contains(q, ignoreCase = true) }
    val artistMatches = library.artists.filter { it.name.contains(q, ignoreCase = true) }

    if (songMatches.isEmpty() && albumMatches.isEmpty() && artistMatches.isEmpty()) {
        EmptyState(stringResource(R.string.search_no_results), Modifier.fillMaxSize())
        return
    }

    LazyColumn(Modifier.fillMaxSize()) {
        if (songMatches.isNotEmpty()) {
            item(key = "header-songs") { SectionHeader(stringResource(R.string.tab_songs)) }
            itemsIndexed(songMatches, key = { _, song -> "song-${song.id}" }) { index, song ->
                SongRow(
                    song = song,
                    onClick = { player.play(songMatches, index) },
                )
            }
        }
        if (albumMatches.isNotEmpty()) {
            item(key = "header-albums") { SectionHeader(stringResource(R.string.tab_albums)) }
            items(albumMatches, key = { "album-${it.id}" }) { album ->
                ListItem(
                    headlineContent = {
                        Text(album.name.ifBlank { stringResource(R.string.unknown_album) })
                    },
                    supportingContent = {
                        Text(album.artist.ifBlank { stringResource(R.string.unknown_artist) })
                    },
                    leadingContent = { Icon(Icons.Rounded.Album, contentDescription = null) },
                    modifier = Modifier.clickable {
                        library.pendingList = PendingList(
                            title = album.name.ifBlank { stringResource(R.string.unknown_album) },
                            songs = album.songs,
                        )
                        onOpenList()
                    },
                )
            }
        }
        if (artistMatches.isNotEmpty()) {
            item(key = "header-artists") { SectionHeader(stringResource(R.string.tab_artists)) }
            items(artistMatches, key = { "artist-${it.id}" }) { artist ->
                ListItem(
                    headlineContent = {
                        Text(artist.name.ifBlank { stringResource(R.string.unknown_artist) })
                    },
                    supportingContent = {
                        Text(stringResource(R.string.songs_count, artist.songs.size))
                    },
                    leadingContent = { Icon(Icons.Rounded.Person, contentDescription = null) },
                    modifier = Modifier.clickable {
                        library.pendingList = PendingList(
                            title = artist.name.ifBlank { stringResource(R.string.unknown_artist) },
                            songs = artist.songs,
                        )
                        onOpenList()
                    },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun SettingsMenu(expanded: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.theme_system)) },
            onClick = {
                ThemeState.setMode(context, ThemeMode.SYSTEM)
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.theme_light)) },
            onClick = {
                ThemeState.setMode(context, ThemeMode.LIGHT)
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.theme_dark)) },
            onClick = {
                ThemeState.setMode(context, ThemeMode.DARK)
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.dynamic_accent)) },
            onClick = {
                ThemeState.setDynamicAccent(context, !ThemeState.dynamicAccent)
            },
            trailingIcon = {
                Switch(
                    checked = ThemeState.dynamicAccent,
                    onCheckedChange = { ThemeState.setDynamicAccent(context, it) },
                )
            },
        )
    }
}

@Composable
private fun SongsTab(
    library: LibraryViewModel,
    player: PlayerViewModel,
    onMore: (Song) -> Unit,
) {
    if (library.songs.isEmpty()) {
        EmptyState(stringResource(R.string.empty_library), Modifier.fillMaxSize())
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(library.songs, key = { it.id }) { song ->
            SongRow(
                song = song,
                onClick = { player.play(library.songs, library.songs.indexOf(song)) },
                onMore = { onMore(song) },
            )
        }
    }
}

@Composable
private fun AlbumsTab(
    library: LibraryViewModel,
    onOpenList: () -> Unit,
) {
    if (library.albums.isEmpty()) {
        EmptyState(stringResource(R.string.empty_library), Modifier.fillMaxSize())
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(library.albums, key = { it.id }) { album ->
            Column(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        library.pendingList = PendingList(
                            title = album.name.ifBlank { stringResource(R.string.unknown_album) },
                            songs = album.songs,
                        )
                        onOpenList()
                    },
            ) {
                CoverImage(
                    albumId = album.id,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                    cornerRadius = 16,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = album.name.ifBlank { stringResource(R.string.unknown_album) },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = album.artist.ifBlank { stringResource(R.string.unknown_artist) },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ArtistsTab(
    library: LibraryViewModel,
    onOpenList: () -> Unit,
) {
    if (library.artists.isEmpty()) {
        EmptyState(stringResource(R.string.empty_library), Modifier.fillMaxSize())
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(library.artists, key = { it.id }) { artist ->
            ListItem(
                headlineContent = { Text(artist.name.ifBlank { stringResource(R.string.unknown_artist) }) },
                supportingContent = {
                    Text(stringResource(R.string.songs_count, artist.songs.size))
                },
                leadingContent = {
                    Icon(Icons.Rounded.Person, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    library.pendingList = PendingList(
                        title = artist.name.ifBlank { stringResource(R.string.unknown_artist) },
                        songs = artist.songs,
                    )
                    onOpenList()
                },
            )
        }
    }
}

@Composable
private fun FoldersTab(
    library: LibraryViewModel,
    onOpenList: () -> Unit,
) {
    if (library.folders.isEmpty()) {
        EmptyState(stringResource(R.string.empty_library), Modifier.fillMaxSize())
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(library.folders, key = { it.path }) { folder ->
            ListItem(
                headlineContent = { Text(folder.name) },
                supportingContent = {
                    Text(stringResource(R.string.songs_count, folder.songs.size))
                },
                leadingContent = {
                    Icon(Icons.Rounded.Folder, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    library.pendingList = PendingList(
                        title = folder.name,
                        songs = folder.songs,
                    )
                    onOpenList()
                },
            )
        }
    }
}

@Composable
private fun PlaylistsTab(
    library: LibraryViewModel,
    onOpenList: () -> Unit,
) {
    if (library.playlists.isEmpty()) {
        EmptyState(stringResource(R.string.empty_library), Modifier.fillMaxSize())
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(library.playlists, key = { it.id }) { playlist ->
            val playlistSongs = library.songsOfPlaylist(playlist)
            ListItem(
                headlineContent = { Text(playlist.name) },
                supportingContent = {
                    Text(stringResource(R.string.songs_count, playlistSongs.size))
                },
                leadingContent = {
                    Icon(Icons.Rounded.QueueMusic, contentDescription = null)
                },
                trailingContent = {
                    IconButton(onClick = { library.deletePlaylist(playlist.id) }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.delete))
                    }
                },
                modifier = Modifier.clickable {
                    library.pendingList = PendingList(
                        title = playlist.name,
                        songs = playlistSongs,
                    )
                    onOpenList()
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToPlaylistSheet(
    library: LibraryViewModel,
    song: Song,
    onDismiss: () -> Unit,
    onRequestCreate: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(
                text = stringResource(R.string.add_to_playlist),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            library.playlists.forEach { playlist ->
                ListItem(
                    headlineContent = { Text(playlist.name) },
                    leadingContent = { Icon(Icons.Rounded.QueueMusic, contentDescription = null) },
                    modifier = Modifier.clickable {
                        library.addToPlaylist(playlist.id, song.id)
                        onDismiss()
                    },
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.new_playlist)) },
                leadingContent = { Icon(Icons.Rounded.Add, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onRequestCreate),
            )
        }
    }
}

@Composable
private fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_playlist)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.playlist_name_hint)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name) }) {
                Text(stringResource(R.string.create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
