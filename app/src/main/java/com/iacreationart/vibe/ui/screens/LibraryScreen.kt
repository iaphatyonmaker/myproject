package com.iacreationart.vibe.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.iacreationart.vibe.R
import com.iacreationart.vibe.ThemeMode
import com.iacreationart.vibe.ThemeState
import com.iacreationart.vibe.data.Artist
import com.iacreationart.vibe.data.Folder
import com.iacreationart.vibe.data.SettingsBackup
import com.iacreationart.vibe.data.TagEditor
import com.iacreationart.vibe.data.Song
import com.iacreationart.vibe.data.playbackUri
import com.iacreationart.vibe.player.LibraryViewModel
import com.iacreationart.vibe.player.PendingList
import com.iacreationart.vibe.player.PlayerViewModel
import com.iacreationart.vibe.ui.components.CoverImage
import com.iacreationart.vibe.ui.components.EmptyState
import com.iacreationart.vibe.ui.components.SongRow
import com.iacreationart.vibe.ui.theme.AccentChoices
import com.iacreationart.vibe.ui.theme.accentColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var editTagsSong by remember { mutableStateOf<Song?>(null) }
    var pendingTags by remember { mutableStateOf(PendingTagEdit("", "", "", "")) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val saveTagsNow: (Song, String, String, String, String) -> Unit = { song, title, artist, album, genre ->
        scope.launch(Dispatchers.IO) {
            val result = TagEditor.save(context, song, title, artist, album, genre)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    context.getString(if (result.isSuccess) R.string.tags_saved else R.string.tags_error),
                    Toast.LENGTH_SHORT,
                ).show()
                if (result.isSuccess) library.refresh()
            }
        }
    }

    val restoreTagsNow: (Song) -> Unit = { song ->
        scope.launch(Dispatchers.IO) {
            val result = TagEditor.restore(context, song)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    context.getString(if (result.isSuccess) R.string.tags_restored else R.string.tags_error),
                    Toast.LENGTH_SHORT,
                ).show()
                if (result.isSuccess) library.refresh()
            }
        }
    }

    val writeRequestLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val song = editTagsSong
        val tags = pendingTags
        editTagsSong = null
        if (result.resultCode == Activity.RESULT_OK && song != null) {
            saveTagsNow(song, tags.title, tags.artist, tags.album, tags.genre)
        } else {
            Toast.makeText(context, context.getString(R.string.write_access_denied), Toast.LENGTH_SHORT).show()
        }
    }

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val song = editTagsSong
        val tags = pendingTags
        editTagsSong = null
        if (granted && song != null) {
            saveTagsNow(song, tags.title, tags.artist, tags.album, tags.genre)
        } else {
            Toast.makeText(context, context.getString(R.string.write_access_denied), Toast.LENGTH_SHORT).show()
        }
    }

    val requestSaveTags: (Song, String, String, String, String) -> Unit = { song, title, artist, album, genre ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pendingTags = PendingTagEdit(title, artist, album, genre)
            editTagsSong = song
            runCatching {
                val pendingIntent = MediaStore.createWriteRequest(context.contentResolver, listOf(song.playbackUri))
                writeRequestLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
            }.onFailure {
                editTagsSong = null
                Toast.makeText(context, context.getString(R.string.tags_error), Toast.LENGTH_SHORT).show()
            }
        } else {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                saveTagsNow(song, title, artist, album, genre)
            } else {
                pendingTags = PendingTagEdit(title, artist, album, genre)
                editTagsSong = song
                writePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    val tabs = listOf(
        Icons.Rounded.MusicNote to stringResource(R.string.tab_songs),
        Icons.Rounded.Album to stringResource(R.string.tab_albums),
        Icons.Rounded.Person to stringResource(R.string.tab_artists),
        Icons.Rounded.Folder to stringResource(R.string.tab_folders),
        Icons.Rounded.Category to stringResource(R.string.tab_genres),
        Icons.Rounded.QueueMusic to stringResource(R.string.tab_playlists),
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
                        if (!searchActive) library.query = ""
                    }) {
                        Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.search))
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.settings))
                    }
                    SettingsMenu(
                        expanded = showSettings,
                        onDismiss = { showSettings = false },
                        player = player,
                        library = library,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            if (tab == 5 && !searchActive) {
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
                    onValueChange = { library.query = it },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { library.query = "" }) {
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
                        tabs.forEachIndexed { index, (icon, label) ->
                            Tab(
                                selected = tab == index,
                                onClick = { tab = index },
                                icon = { Icon(icon, contentDescription = label) },
                            )
                        }
                    }
                }
                when (tab) {
                    0 -> SongsTab(library, player, onMore = { songForSheet = it })
                    1 -> AlbumsTab(library, onOpenList = onOpenList)
                    2 -> ArtistsTab(library, onOpenList = onOpenList)
                    3 -> FoldersTab(library, onOpenList = onOpenList)
                    4 -> GenresTab(library, onOpenList = onOpenList)
                    5 -> PlaylistsTab(library, onOpenList = onOpenList)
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
            onEditTags = {
                songForSheet = null
                editTagsSong = it
            },
        )
    }

    editTagsSong?.let { song ->
        val currentGenre = library.genres
            .firstOrNull { genre -> genre.songs.any { it.id == song.id } }
            ?.name
            .orEmpty()
        EditTagsDialog(
            song = song,
            initialGenre = currentGenre,
            onDismiss = { editTagsSong = null },
            onSave = { title, artist, album, genre ->
                editTagsSong = null
                requestSaveTags(song, title, artist, album, genre)
            },
            onRestore = {
                editTagsSong = null
                restoreTagsNow(song)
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
                val albumTitle = album.name.ifBlank { stringResource(R.string.unknown_album) }
                val albumArtist = album.artist.ifBlank { stringResource(R.string.unknown_artist) }
                ListItem(
                    headlineContent = { Text(albumTitle) },
                    supportingContent = { Text(albumArtist) },
                    leadingContent = { Icon(Icons.Rounded.MusicNote, contentDescription = null) },
                    modifier = Modifier.clickable {
                        library.pendingList = PendingList(title = albumTitle, songs = album.songs)
                        onOpenList()
                    },
                )
            }
        }
        if (artistMatches.isNotEmpty()) {
            item(key = "header-artists") { SectionHeader(stringResource(R.string.tab_artists)) }
            items(artistMatches, key = { "artist-${it.id}" }) { artist ->
                val artistName = artist.name.ifBlank { stringResource(R.string.unknown_artist) }
                ListItem(
                    headlineContent = { Text(artistName) },
                    supportingContent = {
                        Text(stringResource(R.string.songs_count, artist.songs.size))
                    },
                    leadingContent = { Icon(Icons.Rounded.Person, contentDescription = null) },
                    modifier = Modifier.clickable {
                        library.pendingList = PendingList(title = artistName, songs = artist.songs)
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
private fun SettingsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    player: PlayerViewModel,
    library: LibraryViewModel,
) {
    val context = LocalContext.current
    val crossfadeSteps = listOf(0, 2, 4, 6, 8, 12)

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(
                        SettingsBackup.export(context, library.playlists).toByteArray(Charsets.UTF_8),
                    )
                }
            }
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val payload = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    SettingsBackup.import(context, input.readBytes().toString(Charsets.UTF_8))
                }
            }.getOrNull()
            payload?.let {
                library.importPlaylists(it.playlists)
                player.reloadAudioSettings()
            }
        }
    }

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
            text = { Text(stringResource(R.string.amoled_pure)) },
            onClick = { ThemeState.setAmoled(context, !ThemeState.amoled) },
            trailingIcon = {
                Switch(
                    checked = ThemeState.amoled,
                    onCheckedChange = { ThemeState.setAmoled(context, it) },
                )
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
        DropdownMenuItem(
            text = { Text(stringResource(R.string.accent_color)) },
            onClick = {
                ThemeState.setAccentIndex(context, (ThemeState.accentIndex + 1) % AccentChoices.size)
            },
            trailingIcon = {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(accentColor(ThemeState.accentIndex)),
                )
            },
        )
        DropdownMenuItem(
            text = {
                Text(
                    if (player.crossfadeSeconds <= 0) {
                        stringResource(R.string.crossfade_off)
                    } else {
                        stringResource(R.string.crossfade_seconds, player.crossfadeSeconds)
                    },
                )
            },
            onClick = {
                val next = crossfadeSteps[(crossfadeSteps.indexOf(player.crossfadeSeconds) + 1)
                    .mod(crossfadeSteps.size)]
                player.setCrossfade(next)
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.replaygain)) },
            onClick = { player.enableReplayGain(!player.replayGainEnabled) },
            trailingIcon = {
                Switch(
                    checked = player.replayGainEnabled,
                    onCheckedChange = { player.enableReplayGain(it) },
                )
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.gapless)) },
            onClick = { player.enableGapless(!player.gaplessEnabled) },
            trailingIcon = {
                Switch(
                    checked = player.gaplessEnabled,
                    onCheckedChange = { player.enableGapless(it) },
                )
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.bitperfect)) },
            onClick = { player.enableBitPerfect(!player.bitPerfectEnabled) },
            trailingIcon = {
                Switch(
                    checked = player.bitPerfectEnabled,
                    onCheckedChange = { player.enableBitPerfect(it) },
                )
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.usbdac)) },
            onClick = { player.enableUsbDac(!player.usbDacEnabled) },
            trailingIcon = {
                Switch(
                    checked = player.usbDacEnabled,
                    onCheckedChange = { player.enableUsbDac(it) },
                )
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.float_output)) },
            onClick = { player.enableFloatOutput(!player.floatOutputEnabled) },
            trailingIcon = {
                Switch(
                    checked = player.floatOutputEnabled,
                    onCheckedChange = { player.enableFloatOutput(it) },
                )
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.dsd_dop)) },
            onClick = { player.enableDsdDop(!player.dsdDopEnabled) },
            trailingIcon = {
                Switch(
                    checked = player.dsdDopEnabled,
                    onCheckedChange = { player.enableDsdDop(it) },
                )
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.safe_audio)) },
            onClick = { player.enableSafeAudio(!player.safeAudioEnabled) },
            trailingIcon = {
                Switch(
                    checked = player.safeAudioEnabled,
                    onCheckedChange = { player.enableSafeAudio(it) },
                )
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.audio_diag)) },
            onClick = {
                onDismiss()
                val text = runCatching {
                    context.getFileStreamPath("audio_diag.txt")
                        ?.takeIf { it.exists() }
                        ?.readText()
                        ?.takeLast(6000)
                }.getOrNull().orEmpty().ifEmpty { "Sin datos" }
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(Intent.createChooser(send, null))
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.tone_test)) },
            onClick = {
                onDismiss()
                com.iacreationart.vibe.playback.ToneTest.play(context)
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.usb_direct_test)) },
            onClick = {
                onDismiss()
                player.testUsbDirect()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.backup_settings)) },
            onClick = {
                backupLauncher.launch("vibe-music-backup.json")
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.restore_settings)) },
            onClick = {
                restoreLauncher.launch(arrayOf("application/json"))
                onDismiss()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
    var yearFilter by rememberSaveable { mutableStateOf(0) }
    var genreFilter by rememberSaveable { mutableStateOf("") }
    val years = library.songs
        .map { it.year }
        .filter { it > 0 }
        .distinct()
        .sortedDescending()
        .take(8)
    val genreNames = library.genres.map { it.name }.sortedBy { it.lowercase() }
    val genreSongIds = library.genres
        .firstOrNull { it.name == genreFilter }
        ?.songs
        ?.map { it.id }
        ?.toSet()
    val shown = library.songs.filter { song ->
        (yearFilter == 0 || song.year == yearFilter) &&
            (genreSongIds?.contains(song.id) ?: (genreFilter.isEmpty()))
    }
    Column(Modifier.fillMaxSize()) {
        if (years.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = yearFilter == 0,
                    onClick = { yearFilter = 0 },
                    label = { Text(stringResource(R.string.filter_all)) },
                )
                years.forEach { year ->
                    FilterChip(
                        selected = yearFilter == year,
                        onClick = { yearFilter = if (yearFilter == year) 0 else year },
                        label = { Text(year.toString()) },
                    )
                }
            }
        }
        if (genreNames.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = genreFilter.isEmpty(),
                    onClick = { genreFilter = "" },
                    label = { Text(stringResource(R.string.filter_all)) },
                )
                genreNames.forEach { genre ->
                    FilterChip(
                        selected = genreFilter == genre,
                        onClick = { genreFilter = if (genreFilter == genre) "" else genre },
                        label = { Text(genre) },
                    )
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (yearFilter == 0 && library.recentSongs.isNotEmpty()) {
                item(key = "recent-header") {
                    SectionHeader(stringResource(R.string.recently_played))
                }
                item(key = "recent-row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(library.recentSongs, key = { "recent-${it.id}" }) { song ->
                            Box(
                                Modifier
                                    .size(72.dp)
                                    .clickable {
                                        player.play(library.recentSongs, library.recentSongs.indexOf(song))
                                    },
                            ) {
                                CoverImage(albumId = song.albumId, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
            items(shown, key = { it.id }) { song ->
                SongRow(
                    song = song,
                    onClick = { player.play(shown, shown.indexOf(song)) },
                    onMore = { onMore(song) },
                )
            }
            if (shown.isEmpty()) {
                item(key = "no-results") {
                    Text(
                        stringResource(R.string.filter_no_results),
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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
            val albumTitle = album.name.ifBlank { stringResource(R.string.unknown_album) }
            val albumArtist = album.artist.ifBlank { stringResource(R.string.unknown_artist) }
            Column(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        library.pendingList = PendingList(
                            title = albumTitle,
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
                    text = albumTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = albumArtist,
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
    val openArtist = remember { mutableStateOf<Artist?>(null) }
    val artist = openArtist.value
    if (artist == null) {
        if (library.artists.isEmpty()) {
            EmptyState(stringResource(R.string.empty_library), Modifier.fillMaxSize())
            return
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(library.artists, key = { it.id }) { item ->
                val artistName = item.name.ifBlank { stringResource(R.string.unknown_artist) }
                ListItem(
                    headlineContent = { Text(artistName) },
                    supportingContent = {
                        Text(stringResource(R.string.songs_count, item.songs.size))
                    },
                    leadingContent = {
                        Icon(Icons.Rounded.Person, contentDescription = null)
                    },
                    trailingContent = {
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                    },
                    modifier = Modifier.clickable { openArtist.value = item },
                )
            }
        }
    } else {
        val albums = artist.songs
            .groupBy { it.albumId }
            .map { (albumId, list) ->
                Triple(albumId, list.first().album.ifBlank { "" }, list.sortedBy { it.track })
            }
            .sortedBy { it.second.lowercase() }
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconButton(onClick = { openArtist.value = null }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                }
                Text(
                    text = artist.name.ifBlank { stringResource(R.string.unknown_artist) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(albums, key = { it.first }) { (albumId, albumName, albumSongs) ->
                    val displayAlbumName = albumName.ifBlank { stringResource(R.string.unknown_album) }
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                library.pendingList = PendingList(
                                    title = displayAlbumName,
                                    songs = albumSongs,
                                )
                                onOpenList()
                            },
                    ) {
                        CoverImage(
                            albumId = albumId,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f),
                            cornerRadius = 16,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = displayAlbumName,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.songs_count, albumSongs.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

private fun childFolders(all: List<Folder>, path: String): List<Folder> {
    val prefix = if (path.isEmpty()) "" else "$path/"
    val candidates = all.filter { it.path != path && it.path.startsWith(prefix) }
    return candidates.filter { c ->
        candidates.none { o -> o.path != c.path && c.path.startsWith("${o.path}/") }
    }.sortedBy { it.name.lowercase() }
}

private fun folderSubtreeSongs(all: List<Folder>, path: String): Int {
    val prefix = if (path.isEmpty()) "" else "$path/"
    return all.filter { it.path == path || it.path.startsWith(prefix) }.sumOf { it.songs.size }
}

private fun parentFolderPath(all: List<Folder>, path: String): String {
    return all.map { it.path }
        .filter { path.startsWith("$it/") }
        .maxByOrNull { it.length } ?: ""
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
    val openPath = remember { mutableStateOf("") }
    val all = library.folders
    val current = all.firstOrNull { it.path == openPath.value }
    LazyColumn(Modifier.fillMaxSize()) {
        if (openPath.value.isNotEmpty()) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IconButton(onClick = { openPath.value = parentFolderPath(all, openPath.value) }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                    }
                    Text(
                        text = current?.name ?: openPath.value.substringAfterLast('/'),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        current?.let { folder ->
            if (folder.songs.isNotEmpty()) {
                item {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.songs_count, folder.songs.size))
                        },
                        leadingContent = {
                            Icon(Icons.Rounded.MusicNote, contentDescription = null)
                        },
                        modifier = Modifier.clickable {
                            library.pendingList = PendingList(title = folder.name, songs = folder.songs)
                            onOpenList()
                        },
                    )
                }
            }
        }
        items(childFolders(all, openPath.value), key = { it.path }) { folder ->
            ListItem(
                headlineContent = { Text(folder.name) },
                supportingContent = {
                    Text(stringResource(R.string.songs_count, folderSubtreeSongs(all, folder.path)))
                },
                leadingContent = {
                    Icon(Icons.Rounded.Folder, contentDescription = null)
                },
                trailingContent = {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                },
                modifier = Modifier.clickable { openPath.value = folder.path },
            )
        }
    }
}

@Composable
private fun GenresTab(
    library: LibraryViewModel,
    onOpenList: () -> Unit,
) {
    if (library.genres.isEmpty()) {
        EmptyState(stringResource(R.string.empty_library), Modifier.fillMaxSize())
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(library.genres, key = { it.name }) { genre ->
            ListItem(
                headlineContent = { Text(genre.name) },
                supportingContent = {
                    Text(stringResource(R.string.songs_count, genre.songs.size))
                },
                leadingContent = {
                    Icon(Icons.Rounded.Category, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    library.pendingList = PendingList(title = genre.name, songs = genre.songs)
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
                        playlistId = playlist.id,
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
    onEditTags: (Song) -> Unit,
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
            ListItem(
                headlineContent = { Text(stringResource(R.string.edit_tags)) },
                leadingContent = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                modifier = Modifier.clickable { onEditTags(song) },
            )
        }
    }
}

@Composable
private fun EditTagsDialog(
    song: Song,
    initialGenre: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
    onRestore: () -> Unit,
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(song.title) }
    var artist by remember { mutableStateOf(song.artist) }
    var album by remember { mutableStateOf(song.album) }
    var genre by remember { mutableStateOf(initialGenre) }
    val canRestore = remember(song.id) { TagEditor.hasBackup(context, song.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_tags)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.tag_title)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text(stringResource(R.string.tag_artist)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    label = { Text(stringResource(R.string.tag_album)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = { Text(stringResource(R.string.tag_genre)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title.trim(), artist.trim(), album.trim(), genre.trim()) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (canRestore) {
                    TextButton(onClick = onRestore) {
                        Text(stringResource(R.string.restore_tags))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

private data class PendingTagEdit(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
)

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
