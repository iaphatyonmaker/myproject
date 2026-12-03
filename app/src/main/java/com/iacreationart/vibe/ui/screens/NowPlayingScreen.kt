package com.iacreationart.vibe.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.iacreationart.vibe.R
import com.iacreationart.vibe.data.Lyrics
import com.iacreationart.vibe.data.albumArtUri
import com.iacreationart.vibe.playback.AudioFormatState
import com.iacreationart.vibe.playback.AudioSessionState
import com.iacreationart.vibe.playback.AutoEqParser
import com.iacreationart.vibe.playback.ConvolverProcessor
import com.iacreationart.vibe.playback.ConvolverState
import com.iacreationart.vibe.playback.EqualizerManager
import com.iacreationart.vibe.playback.EqualizerState
import com.iacreationart.vibe.playback.ParametricEqProcessor
import com.iacreationart.vibe.playback.ParametricEqState
import com.iacreationart.vibe.playback.VisualizerManager
import com.iacreationart.vibe.playback.VisualizerState
import com.iacreationart.vibe.player.PlayerViewModel
import com.iacreationart.vibe.ui.components.formatDuration
import com.iacreationart.vibe.ui.theme.NeonCyan
import com.iacreationart.vibe.ui.theme.RoyalBlue
import com.iacreationart.vibe.ui.theme.VividYellow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

private enum class PlayerPanel { QUEUE, LYRICS, EQ, VISUALS, TEMPO, SLEEP }

@Composable
fun NowPlayingScreen(
    player: PlayerViewModel,
    onBack: () -> Unit,
) {
    val song = player.currentSong
    var panel by remember { mutableStateOf<PlayerPanel?>(null) }

    LaunchedEffect(song) {
        if (song != null) player.loadLyrics(song)
    }

    val baseColor = MaterialTheme.colorScheme.background
    val accentColor = RoyalBlue
    val highlightColor = VividYellow
    val contentColor = Color.White

    Box(Modifier.fillMaxSize()) {
        AuroraBackground(modifier = Modifier.fillMaxSize(), baseColor = baseColor)
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 8.dp),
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
                    text = stringResource(R.string.now_playing).uppercase(Locale.getDefault()),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor.copy(alpha = 0.7f),
                )
            }

            Spacer(Modifier.height(8.dp))

            val density = LocalDensity.current
            val swipeThresholdPx = with(density) { 96.dp.toPx() }
            val scope = rememberCoroutineScope()
            val haptic = LocalHapticFeedback.current
            val dragX = remember { Animatable(0f) }
            val dragY = remember { Animatable(0f) }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable {
                        panel = if (panel == PlayerPanel.LYRICS) null else PlayerPanel.LYRICS
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                scope.launch { dragX.snapTo(dragX.value + amount) }
                            },
                            onDragEnd = {
                                val dragged = dragX.value
                                when {
                                    dragged < -swipeThresholdPx -> {
                                        player.next()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    dragged > swipeThresholdPx -> {
                                        player.previous()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                }
                                scope.launch {
                                    dragX.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    dragX.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { change, amount ->
                                change.consume()
                                scope.launch {
                                    dragY.snapTo((dragY.value + amount).coerceAtLeast(0f))
                                }
                            },
                            onDragEnd = {
                                if (dragY.value > swipeThresholdPx) onBack()
                                scope.launch {
                                    dragY.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(0.97f)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            translationX = dragX.value
                            translationY = dragY.value
                        }
                        .drawBehind {
                            val glow = VisualizerState.bassEnergy
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(
                                        RoyalBlue.copy(alpha = 0.3f + glow * 0.4f),
                                        Color.Transparent,
                                    ),
                                ),
                                radius = size.maxDimension / 2f,
                                center = center,
                            )
                        },
                )
                if (panel == PlayerPanel.LYRICS) {
                    LyricsPanel(
                        lyrics = player.lyrics,
                        positionMs = player.positionMs,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                AnimatedContent(
                    targetState = song?.id,
                    transitionSpec = {
                        (fadeIn(tween(280)) + slideInVertically(tween(280)) { it / 12 }) togetherWith
                            fadeOut(tween(280))
                    },
                    label = "art",
                ) { _ ->
                    val borderTransition = rememberInfiniteTransition(label = "borderPulse")
                    val borderPhase = borderTransition.animateFloat(
                        initialValue = 0f,
                        targetValue = (2 * PI).toFloat(),
                        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
                        label = "borderPhase",
                    )
                    Box(
                        Modifier
                            .fillMaxWidth(0.97f)
                            .aspectRatio(1f)
                            .graphicsLayer {
                                val thump = 1f + VisualizerState.bassEnergy * 0.06f
                                scaleX = thump
                                scaleY = thump
                                translationX = dragX.value
                                translationY = dragY.value
                                rotationY = (dragX.value / 30f).coerceIn(-12f, 12f)
                                rotationX = (-dragY.value / 30f).coerceIn(-12f, 12f)
                                cameraDistance = with(density) { 14.dp.toPx() }
                                val drift = (kotlin.math.abs(dragX.value) + dragY.value) / 500f
                                alpha = 1f - drift.coerceIn(0f, 0.55f)
                            }
                            .drawBehind {
                                val beat = VisualizerState.bassEnergy
                                val swap = (cos(borderPhase.value) + 1f) / 2f
                                val strokeAlpha = 0.55f + beat * 0.45f
                                val c1 = lerp(RoyalBlue, VividYellow, swap)
                                val c2 = lerp(VividYellow, RoyalBlue, swap)
                                drawRoundRect(
                                    brush = Brush.sweepGradient(
                                        listOf(
                                            c1.copy(alpha = strokeAlpha),
                                            c2.copy(alpha = strokeAlpha * 0.7f),
                                            NeonCyan.copy(alpha = strokeAlpha * 0.55f),
                                            c1.copy(alpha = strokeAlpha),
                                        ),
                                    ),
                                    cornerRadius = CornerRadius(36.dp.toPx()),
                                    style = Stroke(width = 2.5.dp.toPx()),
                                )
                            }
                            .clip(RoundedCornerShape(36.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        AsyncImage(
                            model = song?.albumId?.takeIf { it > 0 }?.let { albumArtUri(it) },
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.radialGradient(
                                        colorStops = arrayOf(
                                            0f to Color.Transparent,
                                            0.7f to Color.Transparent,
                                            1f to baseColor.copy(alpha = 0.55f),
                                        ),
                                    ),
                                ),
                        )
                    }
                }
                }
            }

            Spacer(Modifier.height(16.dp))

            AnimatedContent(
                targetState = song?.id,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
                label = "trackTitle",
            ) { _ ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
                }
            }

            Spacer(Modifier.height(12.dp))

            AudioFormatBadge(contentColor)

            Spacer(Modifier.height(8.dp))

            SeekBar(
                positionMs = player.positionMs,
                durationMs = player.durationMs,
                onSeek = { player.seekTo(it) },
                accentColor = accentColor,
                contentColor = contentColor,
            )

            Spacer(Modifier.height(6.dp))

            TransportRow(
                player = player,
                contentColor = contentColor,
                accentColor = accentColor,
                highlightColor = highlightColor,
                lyricsActive = panel == PlayerPanel.LYRICS,
                queueActive = panel == PlayerPanel.QUEUE,
                onToggleLyrics = {
                    panel = if (panel == PlayerPanel.LYRICS) null else PlayerPanel.LYRICS
                },
                onToggleQueue = {
                    panel = if (panel == PlayerPanel.QUEUE) null else PlayerPanel.QUEUE
                },
            )

            Spacer(Modifier.height(6.dp))

            val showBottomPanel = panel != null && panel != PlayerPanel.LYRICS
            val panelHeight by animateDpAsState(
                targetValue = if (showBottomPanel) 215.dp else 0.dp,
                animationSpec = tween(280),
                label = "panelHeight",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(panelHeight)
                    .clipToBounds(),
            ) {
                if (showBottomPanel) {
                    PanelHost(
                        panel = panel ?: PlayerPanel.QUEUE,
                        player = player,
                        accentColor = accentColor,
                        highlightColor = highlightColor,
                        contentColor = contentColor,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            PanelTabs(
                selected = panel,
                onSelect = { target -> panel = if (panel == target) null else target },
                accentColor = accentColor,
                highlightColor = highlightColor,
                contentColor = contentColor,
            )

            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

@Composable
private fun AudioFormatBadge(contentColor: Color) {
    val codec = AudioFormatState.codec
    val sampleRate = AudioFormatState.sampleRate
    val bitrate = AudioFormatState.bitrate
    val outputDevice = AudioFormatState.outputDevice
    val offload = AudioFormatState.offloadActive
    val floatOut = AudioFormatState.floatActive
    val dopActive = AudioFormatState.dopActive
    val outputRate = AudioFormatState.outputRate
    val outputEncoding = AudioFormatState.outputEncoding
    val usbDacInfo = AudioFormatState.usbDacInfo
    if (codec.isEmpty() || sampleRate <= 0) return
    val parts = mutableListOf(codecLabel(codec))
    parts.add(String.format(Locale.US, "%.1f kHz", sampleRate / 1000f))
    if (bitrate > 0) parts.add("${bitrate / 1000} kbps")
    if (outputDevice.isNotBlank()) parts.add(outputDevice)
    if (usbDacInfo.isNotBlank()) parts.add(usbDacInfo)
    if (offload) parts.add("BIT-PERFECT")
    if (floatOut) parts.add("FLOAT 32")
    if (dopActive) parts.add("DSD NATIVO")
    if (outputRate > 0) {
        if (outputRate == sampleRate) {
            parts.add("DAC BLOQUEADO")
        } else {
            parts.add(String.format(Locale.US, "DAC %.1f kHz", outputRate / 1000f))
        }
    }
    if (outputEncoding == C.ENCODING_PCM_32BIT) parts.add("32 BIT")
    Text(
        text = parts.joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = contentColor.copy(alpha = 0.5f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun codecLabel(mime: String): String = when {
    mime.contains("flac", ignoreCase = true) -> "FLAC"
    mime.contains("mpeg", ignoreCase = true) -> "MP3"
    mime.contains("alac", ignoreCase = true) -> "ALAC"
    mime.contains("aac", ignoreCase = true) -> "AAC"
    mime.contains("opus", ignoreCase = true) -> "OPUS"
    mime.contains("ogg", ignoreCase = true) -> "VORBIS"
    mime.contains("wav", ignoreCase = true) -> "WAV"
    mime.contains("dsd", ignoreCase = true) -> "DSD"
    mime.contains("amr", ignoreCase = true) -> "AMR"
    mime.contains("ac3", ignoreCase = true) -> "AC3"
    else -> mime.substringAfter('/', mime).uppercase(Locale.US)
}

@Composable
private fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    accentColor: Color,
    contentColor: Color,
) {
    var userSeeking by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }
    val targetValue = if (userSeeking) {
        dragValue
    } else if (durationMs > 0) {
        positionMs.toFloat() / durationMs
    } else {
        0f
    }
    val animatedValue by animateFloatAsState(
        targetValue = targetValue.coerceIn(0f, 1f),
        animationSpec = if (userSeeking) snap() else tween(230, easing = LinearEasing),
        label = "seekProgress",
    )

    Box(
        Modifier
            .fillMaxWidth()
            .height(30.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (durationMs > 0) {
                        onSeek((offset.x / size.width * durationMs).toLong())
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        userSeeking = true
                        dragValue = (change.position.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        onSeek((dragValue * durationMs).toLong())
                        userSeeking = false
                    },
                    onDragCancel = {
                        userSeeking = false
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val trackHeight = 5.dp.toPx()
            val y = size.height / 2f - trackHeight / 2f
            val radius = trackHeight / 2f
            drawRoundRect(
                color = contentColor.copy(alpha = 0.18f),
                topLeft = Offset(0f, y),
                size = Size(size.width, trackHeight),
                cornerRadius = CornerRadius(radius, radius),
            )
            val fillWidth = animatedValue.coerceIn(0f, 1f) * size.width
            if (fillWidth > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(accentColor, VividYellow),
                        startX = 0f,
                        endX = fillWidth,
                    ),
                    topLeft = Offset(0f, y),
                    size = Size(fillWidth, trackHeight),
                    cornerRadius = CornerRadius(radius, radius),
                )
            }
            val thumbX = fillWidth.coerceAtLeast(radius)
            drawCircle(
                color = VividYellow.copy(alpha = if (userSeeking) 0.28f else 0.16f),
                radius = if (userSeeking) 13.dp.toPx() else 9.dp.toPx(),
                center = Offset(thumbX, size.height / 2f),
            )
            drawCircle(
                color = VividYellow,
                radius = 6.dp.toPx(),
                center = Offset(thumbX, size.height / 2f),
            )
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = formatDuration(positionMs),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor.copy(alpha = 0.7f),
        )
        Text(
            text = formatDuration(durationMs),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor.copy(alpha = 0.7f),
        )
    }
}

@Composable
private fun TransportRow(
    player: PlayerViewModel,
    contentColor: Color,
    accentColor: Color,
    highlightColor: Color,
    lyricsActive: Boolean,
    queueActive: Boolean,
    onToggleLyrics: () -> Unit,
    onToggleQueue: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val pulse by animateFloatAsState(
        targetValue = 1f + VisualizerState.bassEnergy * 0.14f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = 900f,
        ),
        label = "playPulse",
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { player.setShuffle(!player.shuffleEnabled) }) {
            Icon(
                Icons.Rounded.Shuffle,
                contentDescription = stringResource(R.string.shuffle),
                tint = if (player.shuffleEnabled) highlightColor else contentColor.copy(alpha = 0.45f),
                modifier = Modifier.size(24.dp),
            )
        }
        IconButton(onClick = { player.previous() }) {
            Icon(
                Icons.Rounded.SkipPrevious,
                contentDescription = stringResource(R.string.previous),
                tint = contentColor,
                modifier = Modifier.size(36.dp),
            )
        }
        IconButton(onClick = onToggleLyrics, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.Subtitles,
                contentDescription = stringResource(R.string.lyrics),
                tint = if (lyricsActive) highlightColor else contentColor.copy(alpha = 0.5f),
                modifier = Modifier.size(22.dp),
            )
        }
        AnimatedContent(
            targetState = player.isPlaying,
            transitionSpec = {
                (fadeIn(tween(140)) + scaleIn(initialScale = 0.6f)) togetherWith
                    (fadeOut(tween(140)) + scaleOut(targetScale = 0.6f))
            },
            label = "playPause",
        ) { playing ->
            IconButton(
                onClick = {
                    player.toggle()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                modifier = Modifier
                    .size(64.dp)
                    .graphicsLayer {
                        scaleX = pulse
                        scaleY = pulse
                    }
                    .drawBehind {
                        val glow = VisualizerState.bassEnergy
                        if (glow > 0.02f) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(
                                        VividYellow.copy(alpha = 0.4f * glow),
                                        Color.Transparent,
                                    ),
                                ),
                                radius = size.maxDimension * (1.05f + glow * 0.6f),
                                center = center,
                            )
                        }
                    }
                    .background(accentColor, RoundedCornerShape(50)),
            ) {
                Icon(
                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.play_pause),
                    tint = Color.White,
                    modifier = Modifier.size(38.dp),
                )
            }
        }
        IconButton(onClick = onToggleQueue, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.QueueMusic,
                contentDescription = stringResource(R.string.queue),
                tint = if (queueActive) highlightColor else contentColor.copy(alpha = 0.5f),
                modifier = Modifier.size(22.dp),
            )
        }
        IconButton(onClick = { player.next() }) {
            Icon(
                Icons.Rounded.SkipNext,
                contentDescription = stringResource(R.string.next),
                tint = contentColor,
                modifier = Modifier.size(36.dp),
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
                    highlightColor
                },
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun PanelTabs(
    selected: PlayerPanel?,
    onSelect: (PlayerPanel) -> Unit,
    accentColor: Color,
    highlightColor: Color,
    contentColor: Color,
) {
    val tabs = listOf(
        PlayerPanel.EQ to stringResource(R.string.equalizer),
        PlayerPanel.VISUALS to stringResource(R.string.tab_visuals),
        PlayerPanel.TEMPO to stringResource(R.string.tab_tempo),
        PlayerPanel.SLEEP to stringResource(R.string.tab_sleep),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tabs.forEach { (target, label) ->
            val active = target == selected
            val tabBg by animateColorAsState(
                targetValue = if (active) accentColor.copy(alpha = 0.22f) else Color.Transparent,
                animationSpec = tween(220),
                label = "tabBg",
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(tabBg)
                    .clickable { onSelect(target) }
                    .padding(horizontal = 18.dp, vertical = 5.dp),
            ) {
                Icon(
                    imageVector = when (target) {
                        PlayerPanel.QUEUE -> Icons.Rounded.QueueMusic
                        PlayerPanel.LYRICS -> Icons.Rounded.Subtitles
                        PlayerPanel.EQ -> Icons.Rounded.GraphicEq
                        PlayerPanel.VISUALS -> Icons.Rounded.BarChart
                        PlayerPanel.TEMPO -> Icons.Rounded.Speed
                        PlayerPanel.SLEEP -> Icons.Rounded.Bedtime
                    },
                    contentDescription = label,
                    tint = if (active) highlightColor else contentColor.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) contentColor else contentColor.copy(alpha = 0.55f),
                )
            }
        }
    }
}

@Composable
private fun PanelHost(
    panel: PlayerPanel,
    player: PlayerViewModel,
    accentColor: Color,
    highlightColor: Color,
    contentColor: Color,
) {
    AnimatedContent(
        targetState = panel,
        transitionSpec = {
            val forward = targetState.ordinal >= initialState.ordinal
            val enter = slideInHorizontally(tween(260)) { if (forward) it / 5 else -it / 5 } +
                fadeIn(tween(260))
            val exit = slideOutHorizontally(tween(260)) { if (forward) -it / 5 else it / 5 } +
                fadeOut(tween(260))
            enter togetherWith exit
        },
        label = "panel",
        modifier = Modifier
            .fillMaxWidth()
            .height(215.dp),
    ) { target ->
        when (target) {
            PlayerPanel.QUEUE -> QueuePanel(player, contentColor, accentColor, highlightColor)
            PlayerPanel.LYRICS -> Unit
            PlayerPanel.EQ -> EqualizerPanel(contentColor, accentColor, highlightColor)
            PlayerPanel.VISUALS -> VisualsPanel(player, accentColor, highlightColor, contentColor)
            PlayerPanel.TEMPO -> TempoPanel(player, accentColor, highlightColor, contentColor)
            PlayerPanel.SLEEP -> SleepPanel(player, accentColor, highlightColor, contentColor)
        }
    }
}

@Composable
private fun QueuePanel(
    player: PlayerViewModel,
    contentColor: Color,
    accentColor: Color,
    highlightColor: Color,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(player.queue, key = { index, song -> "$index-${song.id}" }) { index, song ->
            val isCurrent = index == player.currentIndex && player.currentSong != null
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { player.playAtIndex(index) }
                    .background(if (isCurrent) accentColor.copy(alpha = 0.2f) else Color.Transparent)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isCurrent) accentColor else contentColor.copy(alpha = 0.45f),
                    modifier = Modifier.width(30.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isCurrent) highlightColor else contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = song.artist.ifBlank { song.album },
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isCurrent) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = highlightColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
                if (index > 0) {
                    IconButton(onClick = { player.moveInQueue(index, index - 1) }, modifier = Modifier.size(26.dp)) {
                        Icon(
                            Icons.Rounded.KeyboardArrowUp,
                            contentDescription = null,
                            tint = contentColor.copy(alpha = 0.55f),
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
                if (index < player.queue.lastIndex) {
                    IconButton(onClick = { player.moveInQueue(index, index + 1) }, modifier = Modifier.size(26.dp)) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = contentColor.copy(alpha = 0.55f),
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
                IconButton(onClick = { player.removeFromQueue(index) }, modifier = Modifier.size(26.dp)) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = null,
                        tint = contentColor.copy(alpha = 0.55f),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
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
    var followLyrics by remember { mutableStateOf(true) }
    var programmaticScroll by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                if (!programmaticScroll) followLyrics = false
            } else if (!followLyrics) {
                delay(3500)
                followLyrics = true
            }
        }
    }
    LaunchedEffect(activeIndex, lyrics) {
        if (activeIndex < 0 || !followLyrics) return@LaunchedEffect
        val viewportHeight = listState.layoutInfo.viewportSize.height
        if (viewportHeight <= 0) return@LaunchedEffect
        val itemSize = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == activeIndex }?.size
        programmaticScroll = true
        try {
            if (itemSize != null) {
                listState.animateScrollToItem(activeIndex, -(viewportHeight - itemSize) / 2)
            } else {
                listState.scrollToItem(activeIndex)
            }
        } finally {
            programmaticScroll = false
        }
    }

    BoxWithConstraints(modifier) {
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
                    vertical = maxHeight * 0.4f,
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                itemsIndexed(lyrics.lines) { index, line ->
                    val active = index == activeIndex
                    val scale by animateFloatAsState(
                        targetValue = if (active) 1f else 0.92f,
                        animationSpec = tween(220),
                        label = "lyricScale",
                    )
                    Text(
                        text = line.text,
                        style = (if (active) {
                            MaterialTheme.typography.titleLarge
                        } else {
                            MaterialTheme.typography.bodyLarge
                        }).copy(
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.65f),
                                blurRadius = 14f,
                            ),
                        ),
                        color = if (active) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = 0.42f)
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun EqualizerPanel(
    contentColor: Color,
    accentColor: Color,
    highlightColor: Color,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
    ) {
        val context = LocalContext.current
        val autoEqLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()?.use { it.readText() }
                    val filters = text?.let { AutoEqParser.parse(it) } ?: emptyList()
                    val applied = ParametricEqProcessor.shared.applyAutoEq(filters)
                    android.widget.Toast.makeText(
                        context,
                        if (applied > 0) context.getString(R.string.autoeq_applied, applied)
                        else context.getString(R.string.autoeq_error),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }.onFailure {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.autoeq_error),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        val irLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    val name = uri.lastPathSegment ?: "ir.wav"
                    val ok = bytes != null && ConvolverProcessor.shared.loadIr(name, bytes)
                    if (ok) {
                        android.widget.Toast.makeText(
                            context,
                            context.getString(R.string.convolver_ir_loaded, name),
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        android.widget.Toast.makeText(
                            context,
                            context.getString(R.string.convolver_ir_error),
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                }.onFailure {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.convolver_ir_error),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.equalizer),
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = ParametricEqState.enabled,
                onCheckedChange = { ParametricEqProcessor.shared.setEnabled(it) },
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.crossfeed),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = ParametricEqState.crossfeedEnabled,
                onCheckedChange = { ParametricEqProcessor.shared.setCrossfeed(it) },
            )
        }
        var selectedBand by remember { mutableStateOf(0) }
        val presets = listOf(
            stringResource(R.string.preset_flat) to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            stringResource(R.string.preset_rock) to floatArrayOf(5f, 4f, 2f, 0f, -1f, 0f, 2f, 4f, 5f, 5f),
            stringResource(R.string.preset_pop) to floatArrayOf(2f, 1f, 0f, -1f, 0f, 2f, 3f, 4f, 3f, 1f),
            stringResource(R.string.preset_jazz) to floatArrayOf(3f, 2f, 1f, 2f, -1f, -1f, 0f, 1f, 3f, 4f),
            stringResource(R.string.preset_vocal) to floatArrayOf(-2f, -2f, -1f, 1f, 3f, 4f, 4f, 3f, 1f, 0f),
            stringResource(R.string.preset_bass) to floatArrayOf(7f, 6f, 5f, 3f, 1f, 0f, 0f, 0f, 0f, 0f),
            stringResource(R.string.preset_electronic) to floatArrayOf(5f, 4f, 1f, 0f, -2f, 1f, 0f, 2f, 4f, 5f),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { (name, presetGains) ->
                Text(
                    text = name,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.18f))
                        .clickable { ParametricEqProcessor.shared.applyPreset(presetGains) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.autoeq_import),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.18f))
                    .clickable {
                        autoEqLauncher.launch(arrayOf("text/*", "application/octet-stream"))
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ParametricEqState.bandLabels.forEachIndexed { index, label ->
                FilterChip(
                    selected = index == selectedBand,
                    onClick = { selectedBand = index },
                    label = { Text(label) },
                )
            }
        }
        ParametricEqState.gains.forEachIndexed { index, db ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = ParametricEqState.bandLabels.getOrElse(index) { "$index" },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (index == selectedBand) highlightColor else contentColor.copy(alpha = 0.7f),
                    modifier = Modifier.width(44.dp),
                )
                Slider(
                    value = db.coerceIn(-12f, 12f),
                    onValueChange = { value ->
                        ParametricEqProcessor.shared.setBandGain(index, value)
                    },
                    valueRange = -12f..12f,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = highlightColor,
                        activeTrackColor = accentColor,
                        inactiveTrackColor = contentColor.copy(alpha = 0.25f),
                    ),
                )
                Text(
                    text = formatDb(db),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.7f),
                    modifier = Modifier.width(66.dp),
                )
            }
        }
        val bandFreq = ParametricEqState.freqs.getOrElse(selectedBand) { 1000f }
        val freqT = (ln((bandFreq.coerceAtLeast(20f) / 20.0)) / ln(1000.0)).toFloat().coerceIn(0f, 1f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.eq_freq),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.7f),
                modifier = Modifier.width(44.dp),
            )
            Slider(
                value = freqT,
                onValueChange = { t ->
                    val hz = (20.0 * 1000.0.pow(t.toDouble())).toFloat()
                    ParametricEqProcessor.shared.setBandFrequency(selectedBand, hz)
                },
                valueRange = 0f..1f,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp),
                colors = SliderDefaults.colors(
                    thumbColor = highlightColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = contentColor.copy(alpha = 0.25f),
                ),
            )
            Text(
                text = formatHz(bandFreq),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.7f),
                modifier = Modifier.width(66.dp),
            )
        }
        val bandQ = ParametricEqState.qs.getOrElse(selectedBand) { 1.1f }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.eq_q),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.7f),
                modifier = Modifier.width(44.dp),
            )
            Slider(
                value = bandQ,
                onValueChange = { ParametricEqProcessor.shared.setBandQ(selectedBand, it) },
                valueRange = 0.4f..4f,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp),
                colors = SliderDefaults.colors(
                    thumbColor = highlightColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = contentColor.copy(alpha = 0.25f),
                ),
            )
            Text(
                text = String.format(Locale.US, "%.1f", bandQ),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.7f),
                modifier = Modifier.width(66.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.eq_dither),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.7f),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = ParametricEqState.dither,
                onCheckedChange = { ParametricEqProcessor.shared.setDither(it) },
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.convolver),
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = ConvolverState.enabled,
                onCheckedChange = { ConvolverProcessor.shared.setEnabled(it) },
            )
        }
        if (ConvolverState.hasIr) {
            Text(
                text = stringResource(R.string.convolver_ir_loaded, ConvolverState.irName),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.7f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.convolver_wet),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.7f),
                    modifier = Modifier.width(110.dp),
                )
                Slider(
                    value = ConvolverState.wet,
                    onValueChange = { ConvolverProcessor.shared.setWet(it) },
                    valueRange = 0f..1f,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = highlightColor,
                        activeTrackColor = accentColor,
                        inactiveTrackColor = contentColor.copy(alpha = 0.25f),
                    ),
                )
                Text(
                    text = String.format(Locale.US, "%d%%", (ConvolverState.wet * 100).toInt()),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.7f),
                    modifier = Modifier.width(48.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.convolver_load_ir),
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.18f))
                    .clickable {
                        irLauncher.launch(arrayOf("audio/*", "application/octet-stream"))
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
            if (ConvolverState.hasIr) {
                Text(
                    text = stringResource(R.string.convolver_clear),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(contentColor.copy(alpha = 0.12f))
                        .clickable { ConvolverProcessor.shared.clearIr() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.bass_boost),
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
        )
        Slider(
            value = EqualizerState.bassPercent,
            onValueChange = { EqualizerManager.shared.setBass(it) },
            valueRange = 0f..100f,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White.copy(alpha = 0.85f),
                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
            ),
        )
        Text(
            text = stringResource(R.string.virtualizer),
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
        )
        Slider(
            value = EqualizerState.virtualPercent,
            onValueChange = { EqualizerManager.shared.setVirtual(it) },
            valueRange = 0f..100f,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White.copy(alpha = 0.85f),
                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
            ),
        )
    }
}

@Composable
private fun VisualsPanel(
    player: PlayerViewModel,
    accentColor: Color,
    highlightColor: Color,
    contentColor: Color,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { ok ->
        granted = ok
        if (ok) VisualizerManager.shared.start(AudioSessionState.sessionId)
    }

    if (!granted) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.visualizer_permission_body),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                ),
            ) {
                Text(stringResource(R.string.visualizer_allow))
            }
        }
        return
    }

    var mode by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = mode == 0,
                onClick = { mode = 0 },
                label = { Text(stringResource(R.string.visuals_mode_spectrum)) },
            )
            Spacer(Modifier.width(10.dp))
            FilterChip(
                selected = mode == 1,
                onClick = { mode = 1 },
                label = { Text(stringResource(R.string.visuals_mode_rms)) },
            )
        }
        if (mode == 0) {
            SpectrumCanvas(
                isPlaying = player.isPlaying,
                accentColor = accentColor,
                highlightColor = highlightColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        } else {
            RmsGauge(
                isPlaying = player.isPlaying,
                accentColor = accentColor,
                highlightColor = highlightColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun TempoPanel(
    player: PlayerViewModel,
    accentColor: Color,
    highlightColor: Color,
    contentColor: Color,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.tab_tempo),
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.tempo_reset),
                style = MaterialTheme.typography.labelLarge,
                color = if (player.playbackSpeed != 1f || player.playbackPitch != 1f) {
                    highlightColor
                } else {
                    contentColor.copy(alpha = 0.4f)
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { player.setPlaybackParams(1f, 1f) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.tempo_speed),
                style = MaterialTheme.typography.labelMedium,
                color = contentColor.copy(alpha = 0.75f),
                modifier = Modifier.width(76.dp),
            )
            Text(
                text = String.format(Locale.US, "%.2f×", player.playbackSpeed),
                style = MaterialTheme.typography.labelMedium,
                color = highlightColor,
            )
        }
        Slider(
            value = player.playbackSpeed,
            onValueChange = { player.setPlaybackParams(it, player.playbackPitch) },
            valueRange = 0.5f..2f,
            colors = SliderDefaults.colors(
                thumbColor = highlightColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = contentColor.copy(alpha = 0.25f),
            ),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.tempo_pitch),
                style = MaterialTheme.typography.labelMedium,
                color = contentColor.copy(alpha = 0.75f),
                modifier = Modifier.width(76.dp),
            )
            Text(
                text = String.format(Locale.US, "%.2f×", player.playbackPitch),
                style = MaterialTheme.typography.labelMedium,
                color = highlightColor,
            )
        }
        Slider(
            value = player.playbackPitch,
            onValueChange = { player.setPlaybackParams(player.playbackSpeed, it) },
            valueRange = 0.5f..2f,
            colors = SliderDefaults.colors(
                thumbColor = highlightColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = contentColor.copy(alpha = 0.25f),
            ),
        )
    }
}

@Composable
private fun SleepPanel(
    player: PlayerViewModel,
    accentColor: Color,
    highlightColor: Color,
    contentColor: Color,
) {
    val options = listOf(0, 15, 30, 45, 60, 90)
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(player.sleepTimerEndAt) {
        while (player.sleepTimerEndAt != null) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = stringResource(R.string.tab_sleep),
            style = MaterialTheme.typography.titleSmall,
            color = contentColor,
        )
        Spacer(Modifier.height(10.dp))
        val endAt = player.sleepTimerEndAt
        if (endAt != null) {
            val remainingMs = (endAt - now).coerceAtLeast(0)
            Text(
                text = stringResource(
                    R.string.sleep_remaining,
                    formatDuration(remainingMs),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = highlightColor,
            )
        } else {
            Text(
                text = stringResource(R.string.sleep_off),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor.copy(alpha = 0.55f),
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { minutes ->
                FilterChip(
                    selected = minutes == 0 && endAt == null,
                    onClick = { player.setSleepTimer(minutes) },
                    label = {
                        Text(
                            if (minutes == 0) {
                                stringResource(R.string.sleep_off)
                            } else {
                                stringResource(R.string.sleep_minutes, minutes)
                            },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun RmsGauge(
    isPlaying: Boolean,
    accentColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    val idleTransition = rememberInfiniteTransition(label = "idleRms")
    val idlePhase by idleTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "idleRmsPhase",
    )
    val level = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            val target = if (VisualizerState.running) {
                VisualizerState.rmsLevel.coerceIn(0f, 1f)
            } else if (isPlaying) {
                (0.3f + 0.18f * sin(idlePhase)).coerceIn(0.05f, 0.5f)
            } else {
                0.02f
            }
            val current = level.value
            val next = if (target > current) {
                current + (target - current) * 0.45f
            } else {
                current + (target - current) * 0.88f
            }
            level.snapTo(next)
        }
    }
    Canvas(modifier) {
        val barHeight = 22.dp.toPx()
        val y = size.height / 2f - barHeight / 2f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.12f),
            topLeft = Offset(0f, y),
            size = Size(size.width, barHeight),
            cornerRadius = CornerRadius(barHeight / 2f, barHeight / 2f),
        )
        val fillWidth = (level.value.coerceIn(0f, 1f) * size.width).coerceAtLeast(barHeight)
        val brush = Brush.horizontalGradient(
            colors = listOf(highlightColor, accentColor),
            startX = 0f,
            endX = size.width,
        )
        drawRoundRect(
            brush = brush,
            topLeft = Offset(0f, y),
            size = Size(fillWidth, barHeight),
            cornerRadius = CornerRadius(barHeight / 2f, barHeight / 2f),
        )
    }
}

@Composable
private fun SpectrumCanvas(
    isPlaying: Boolean,
    accentColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    val idleTransition = rememberInfiniteTransition(label = "idle")
    val idlePhase by idleTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Restart),
        label = "idlePhase",
    )
    val display = remember { Array(VisualizerState.BAR_COUNT) { Animatable(0.04f) } }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            val magnitudes = VisualizerState.magnitudes
            for (i in 0 until VisualizerState.BAR_COUNT) {
                val target = if (VisualizerState.running) {
                    magnitudes.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                } else if (isPlaying) {
                    (0.28f + 0.2f * sin(idlePhase + i * 0.55f)).coerceIn(0.05f, 0.5f)
                } else {
                    0.04f
                }
                val current = display[i].value
                val next = if (target > current) {
                    current + (target - current) * 0.5f
                } else {
                    current + (target - current) * 0.84f
                }
                display[i].snapTo(next)
            }
        }
    }
    Canvas(modifier) {
        val bars = VisualizerState.BAR_COUNT
        val gap = 2.dp.toPx()
        val barWidth = (size.width - gap * (bars - 1)) / bars
        val brush = Brush.verticalGradient(
            colors = listOf(highlightColor, accentColor),
            startY = 0f,
            endY = size.height,
        )
        for (i in 0 until bars) {
            val value = display[i].value
            val barHeight = (value.coerceIn(0f, 1f) * size.height).coerceAtLeast(2.dp.toPx())
            drawRoundRect(
                brush = brush,
                topLeft = Offset(i * (barWidth + gap), size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 3f, barWidth / 3f),
            )
        }
    }
}

@Composable
private fun AuroraBackground(modifier: Modifier = Modifier, baseColor: Color) {
    val transition = rememberInfiniteTransition(label = "aurora")
    val phase1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "auroraPhase1",
    )
    val phase2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(13000, easing = LinearEasing), RepeatMode.Restart),
        label = "auroraPhase2",
    )
    Canvas(modifier) {
        drawRect(baseColor)
        fun blob(centerX: Float, centerY: Float, radius: Float, color: Color) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color, Color.Transparent),
                    center = Offset(centerX, centerY),
                    radius = radius,
                ),
                radius = radius,
                center = Offset(centerX, centerY),
            )
        }
        val w = size.width
        val h = size.height
        blob(
            w * (0.3f + 0.12f * sin(phase1)),
            h * (0.22f + 0.06f * cos(phase1)),
            w * 0.55f,
            RoyalBlue.copy(alpha = 0.30f),
        )
        blob(
            w * (0.75f + 0.1f * sin(phase2 + 1.5f)),
            h * (0.42f + 0.08f * cos(phase2)),
            w * 0.5f,
            VividYellow.copy(alpha = 0.14f),
        )
        blob(
            w * (0.5f + 0.14f * sin(phase1 * 0.7f + 2.5f)),
            h * (0.82f + 0.05f * sin(phase2)),
            w * 0.6f,
            NeonCyan.copy(alpha = 0.12f),
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, baseColor.copy(alpha = 0.55f)),
                startY = h * 0.55f,
                endY = h,
            ),
        )
    }
}

private fun formatDb(db: Float): String = String.format(Locale.US, "%+.1f dB", db)

private fun formatHz(hz: Float): String =
    if (hz >= 1000f) {
        String.format(Locale.US, "%.2f kHz", hz / 1000f)
    } else {
        String.format(Locale.US, "%.0f Hz", hz)
    }
