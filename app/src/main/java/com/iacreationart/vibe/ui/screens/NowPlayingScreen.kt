package com.iacreationart.vibe.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.iacreationart.vibe.R
import com.iacreationart.vibe.ThemeState
import com.iacreationart.vibe.data.Lyrics
import com.iacreationart.vibe.data.albumArtUri
import com.iacreationart.vibe.playback.EqualizerManager
import com.iacreationart.vibe.playback.EqualizerState
import com.iacreationart.vibe.player.PlayerViewModel
import com.iacreationart.vibe.ui.components.formatDuration
import com.iacreationart.vibe.ui.theme.NeonViolet
import java.util.Locale

@Composable
fun NowPlayingScreen(
    player: PlayerViewModel,
    onBack: () -> Unit,
) {
    val song = player.currentSong
    val context = LocalContext.current
    var accent by remember { mutableStateOf<Color?>(null) }
    var showQueue by remember { mutableStateOf(false) }
    var showEqualizer by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }

    LaunchedEffect(song) {
        if (song != null) player.loadLyrics(song)
    }

    LaunchedEffect(song?.albumId) {
        if (song == null || !ThemeState.dynamicAccent || song.albumId <= 0) {
            accent = null
            return@LaunchedEffect
        }
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(albumArtUri(song.albumId))
                .allowHardware(false)
                .build()
            val drawable = (context.imageLoader.execute(request) as? SuccessResult)?.drawable
            val bitmap = drawable?.let { d ->
                if (d is android.graphics.drawable.BitmapDrawable) d.bitmap else null
            } ?: return@LaunchedEffect
            val palette = Palette.from(bitmap).generate()
            accent = Color(palette.getDominantColor(NeonViolet.hashCode()))
        }
    }

    val baseColor = MaterialTheme.colorScheme.background
    val topColor = accent
        ?.let { lerp(it, Color.Black, 0.45f) }
        ?: MaterialTheme.colorScheme.surfaceVariant
    val contentColor = Color.White

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(colors = listOf(topColor, baseColor)),
            ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Rounded.ArrowBack,
                        contentDescription = null,
                        tint = contentColor,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.now_playing),
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                )
            }

            Spacer(Modifier.weight(0.6f))

            if (showLyrics) {
                LyricsPanel(
                    lyrics = player.lyrics,
                    positionMs = player.positionMs,
                    modifier = Modifier
                        .fillMaxWidth(0.82f)
                        .aspectRatio(1f),
                )
            } else {
                Box(
                    Modifier
                        .fillMaxWidth(0.82f)
                        .aspectRatio(1f)
                        .shadow(32.dp, RoundedCornerShape(28.dp))
                        .clip(RoundedCornerShape(28.dp)),
                ) {
                    AsyncImage(
                        model = song?.albumId?.takeIf { it > 0 }?.let { albumArtUri(it) },
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            Text(
                text = song?.title ?: "",
                style = MaterialTheme.typography.titleLarge,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song?.artist?.ifBlank { song.album } ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(20.dp))

            var userSeeking by remember { mutableStateOf(false) }
            var dragValue by remember { mutableStateOf(0f) }
            val sliderValue = if (userSeeking) {
                dragValue
            } else if (player.durationMs > 0) {
                player.positionMs.toFloat() / player.durationMs
            } else {
                0f
            }

            Slider(
                value = sliderValue.coerceIn(0f, 1f),
                onValueChange = {
                    userSeeking = true
                    dragValue = it
                },
                onValueChangeFinished = {
                    player.seekTo((dragValue * player.durationMs).toLong())
                    userSeeking = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = contentColor,
                    activeTrackColor = contentColor,
                    inactiveTrackColor = contentColor.copy(alpha = 0.3f),
                ),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatDuration(player.positionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.7f),
                )
                Text(
                    text = formatDuration(player.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.7f),
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { player.setShuffle(!player.shuffleEnabled) }) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = stringResource(R.string.shuffle),
                        tint = if (player.shuffleEnabled) {
                            contentColor
                        } else {
                            contentColor.copy(alpha = 0.45f)
                        },
                    )
                }
                IconButton(onClick = { player.previous() }) {
                    Icon(
                        Icons.Rounded.SkipPrevious,
                        contentDescription = stringResource(R.string.previous),
                        tint = contentColor,
                        modifier = Modifier.size(40.dp),
                    )
                }
                IconButton(
                    onClick = { player.toggle() },
                    modifier = Modifier
                        .size(76.dp)
                        .background(Color.White.copy(alpha = 0.15f), RoundedCornerShape(50)),
                ) {
                    Icon(
                        imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.play_pause),
                        tint = contentColor,
                        modifier = Modifier.size(44.dp),
                    )
                }
                IconButton(onClick = { player.next() }) {
                    Icon(
                        Icons.Rounded.SkipNext,
                        contentDescription = stringResource(R.string.next),
                        tint = contentColor,
                        modifier = Modifier.size(40.dp),
                    )
                }
                IconButton(onClick = { player.cycleRepeat() }) {
                    Icon(
                        imageVector = if (player.repeatMode == Player.REPEAT_MODE_ONE) {
                            Icons.Rounded.RepeatOne
                        } else {
                            Icons.Rounded.Repeat
                        },
                        contentDescription = stringResource(R.string.repeat),
                        tint = if (player.repeatMode == Player.REPEAT_MODE_OFF) {
                            contentColor.copy(alpha = 0.45f)
                        } else {
                            contentColor
                        },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = { showEqualizer = true }) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = stringResource(R.string.equalizer),
                        tint = contentColor.copy(alpha = 0.8f),
                    )
                }
                IconButton(onClick = { showLyrics = !showLyrics }) {
                    Icon(
                        Icons.Rounded.Subtitles,
                        contentDescription = stringResource(R.string.lyrics),
                        tint = if (showLyrics) contentColor else contentColor.copy(alpha = 0.8f),
                    )
                }
                IconButton(onClick = { showQueue = true }) {
                    Icon(
                        Icons.Rounded.QueueMusic,
                        contentDescription = stringResource(R.string.queue),
                        tint = contentColor.copy(alpha = 0.8f),
                    )
                }
            }

            Spacer(Modifier.weight(0.4f))
        }
    }

    if (showQueue) {
        QueueSheet(player = player, onDismiss = { showQueue = false })
    }
    if (showEqualizer) {
        EqualizerSheet(onDismiss = { showEqualizer = false })
    }
}

@Composable
private fun LyricsPanel(
    lyrics: Lyrics?,
    positionMs: Long,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val activeIndex = remember(lyrics, positionMs) {
        if (lyrics?.synced == true) {
            lyrics.lines.indexOfLast { it.timeMs <= positionMs }
        } else {
            -1
        }
    }
    LaunchedEffect(activeIndex) {
        if (activeIndex >= 0) listState.animateScrollToItem(activeIndex)
    }

    Box(
        modifier
            .shadow(32.dp, RoundedCornerShape(28.dp))
            .clip(RoundedCornerShape(28.dp))
            .background(Color.Black.copy(alpha = 0.28f)),
    ) {
        if (lyrics == null) {
            Text(
                text = stringResource(R.string.no_lyrics),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 24.dp,
                    vertical = 120.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(lyrics.lines) { index, line ->
                    Text(
                        text = line.text,
                        style = if (index == activeIndex) {
                            MaterialTheme.typography.titleLarge
                        } else {
                            MaterialTheme.typography.bodyLarge
                        },
                        color = if (index == activeIndex) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = 0.45f)
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private fun lerp(start: Color, stop: Color, fraction: Float): Color = Color(
    red = start.red + (stop.red - start.red) * fraction,
    green = start.green + (stop.green - start.green) * fraction,
    blue = start.blue + (stop.blue - start.blue) * fraction,
    alpha = start.alpha + (stop.alpha - start.alpha) * fraction,
)

private fun formatDb(db: Float): String = String.format(Locale.US, "%+.1f dB", db)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(player: PlayerViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(
                text = stringResource(R.string.queue),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn {
                itemsIndexed(player.queue, key = { index, song -> "$index-${song.id}" }) { index, song ->
                    val isCurrent = index == player.currentIndex && player.currentSong != null
                    ListItem(
                        headlineContent = {
                            Text(
                                song.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        },
                        supportingContent = { Text(song.artist, maxLines = 1) },
                        modifier = Modifier.clickable {
                            player.playAtIndex(index)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EqualizerSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.equalizer),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (EqualizerState.available) {
                    Switch(
                        checked = EqualizerState.enabled,
                        onCheckedChange = { EqualizerManager.shared.setEnabled(it) },
                    )
                }
            }
            if (!EqualizerState.available) {
                Text(
                    text = stringResource(R.string.equalizer_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val labels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
                EqualizerState.bandDb.forEachIndexed { index, db ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = labels.getOrElse(index) { "$index" },
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.width(52.dp),
                        )
                        Slider(
                            value = db.coerceIn(EqualizerState.minDb, EqualizerState.maxDb),
                            onValueChange = { value ->
                                EqualizerManager.shared.setBandDb(index, value)
                            },
                            valueRange = EqualizerState.minDb..EqualizerState.maxDb,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = formatDb(db),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.width(72.dp),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.bass_boost),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Slider(
                    value = EqualizerState.bassPercent,
                    onValueChange = { EqualizerManager.shared.setBass(it) },
                    valueRange = 0f..100f,
                )
                Text(
                    text = stringResource(R.string.virtualizer),
                    style = MaterialTheme.typography.titleSmall,
                )
                Slider(
                    value = EqualizerState.virtualPercent,
                    onValueChange = { EqualizerManager.shared.setVirtual(it) },
                    valueRange = 0f..100f,
                )
            }
        }
    }
}
