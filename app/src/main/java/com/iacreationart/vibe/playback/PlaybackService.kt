package com.iacreationart.vibe.playback

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.common.MediaMetadata
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.iacreationart.vibe.AudioPrefs
import com.iacreationart.vibe.R
import com.iacreationart.vibe.data.MediaRepository
import com.iacreationart.vibe.data.Song
import com.iacreationart.vibe.player.toMediaItem
import java.util.concurrent.Callable
import java.util.concurrent.Executors

object AudioFormatState {
    var codec by mutableStateOf("")
    var sampleRate by mutableStateOf(0)
    var bitrate by mutableStateOf(0)
}

object PlayerUiState {
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var playing by mutableStateOf(false)
    var error by mutableStateOf("")
    var artworkUri by mutableStateOf("")
}

class PlaybackService : MediaLibraryService() {

    companion object {
        private const val ROOT_ID = "vibe_root"
        private const val SONGS_ID = "vibe_songs"
        private const val ACTION_TOGGLE_SHUFFLE = "com.iacreationart.vibe.TOGGLE_SHUFFLE"
        private const val ACTION_CYCLE_REPEAT = "com.iacreationart.vibe.CYCLE_REPEAT"
        private val RECOVERABLE_CODES = setOf(
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        )
        private const val MAX_RECOVERY_ATTEMPTS = 3
    }

    private var recoveryAttempts = 0

    private var mediaSession: MediaLibraryService.MediaLibrarySession? = null
    private val equalizerManager = EqualizerManager.shared
    private val visualizerManager = VisualizerManager.shared
    private val parametricEqProcessor = ParametricEqProcessor.shared

    override fun onCreate() {
        super.onCreate()

        equalizerManager.init(this)
        parametricEqProcessor.init(this)

        val renderersFactory = object : DefaultRenderersFactory(this) {
            @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return try {
                    val processors = if (AudioPrefs.isGaplessEnabled(context)) {
                        arrayOf(parametricEqProcessor)
                    } else {
                        arrayOf(parametricEqProcessor, SilenceSkippingAudioProcessor())
                    }
                    DefaultAudioSink.Builder(context)
                        .setAudioProcessors(processors)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .build()
                } catch (_: Throwable) {
                    super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
                        ?: DefaultAudioSink.Builder().build()
                }
            }
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    PlayerUiState.error = ""
                    recoveryAttempts = 0
                }
                equalizerManager.attach(player.audioSessionId)
                attachVisualizer(player.audioSessionId)
            }

            override fun onPlayerError(error: PlaybackException) {
                val causeMessage = error.cause?.message ?: ""
                PlayerUiState.error = if (causeMessage.isBlank()) {
                    error.errorCodeName
                } else {
                    "${error.errorCodeName} — $causeMessage"
                }
                Log.e("VibePlayback", "Error ${error.errorCodeName}", error.cause ?: error)
                val player = mediaSession?.player
                if (player != null &&
                    error.errorCode in RECOVERABLE_CODES &&
                    recoveryAttempts < MAX_RECOVERY_ATTEMPTS
                ) {
                    recoveryAttempts++
                    val position = player.currentPosition.coerceAtLeast(0L)
                    runCatching {
                        player.prepare()
                        player.seekTo(position)
                        player.play()
                    }
                    return
                }
                try {
                    Toast.makeText(
                        this@PlaybackService,
                        "Error de reproducción: ${error.errorCodeName}",
                        Toast.LENGTH_LONG,
                    ).show()
                } catch (_: Throwable) {
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                updateWidget()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateWidget()
            }
        })

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format) {
                AudioFormatState.codec = format.sampleMimeType ?: ""
                AudioFormatState.sampleRate = format.sampleRate
                AudioFormatState.bitrate = format.bitrate
            }
        })

        equalizerManager.attach(player.audioSessionId)
        attachVisualizer(player.audioSessionId)

        mediaSession = MediaLibraryService.MediaLibrarySession.Builder(this, player, libraryCallback)
            .build()
        updateWidget()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibraryService.MediaLibrarySession? =
        mediaSession

    private fun attachVisualizer(sessionId: Int) {
        AudioSessionState.sessionId = sessionId
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            visualizerManager.start(sessionId)
        } else {
            visualizerManager.stop()
        }
    }

    private fun shuffleButton(): CommandButton =
        CommandButton.Builder()
            .setDisplayName(getString(R.string.shuffle))
            .setIconResId(R.drawable.ic_widget_shuffle)
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
            .build()

    private fun repeatButton(): CommandButton =
        CommandButton.Builder()
            .setDisplayName(getString(R.string.repeat))
            .setIconResId(R.drawable.ic_widget_repeat)
            .setSessionCommand(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
            .build()

    private fun updateWidget() {
        val player = mediaSession?.player ?: return
        PlayerUiState.title = player.mediaMetadata.title?.toString() ?: ""
        PlayerUiState.artist = player.mediaMetadata.artist?.toString() ?: ""
        PlayerUiState.playing = player.isPlaying
        PlayerUiState.artworkUri = player.mediaMetadata.artworkUri?.toString() ?: ""
        VibeWidgetProvider.update(this)
    }


    private val libraryCallback = object : MediaLibraryService.MediaLibrarySession.Callback {

        private val libraryExecutor = Executors.newSingleThreadExecutor()

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            if (!session.isMediaNotificationController(controller)) {
                return super.onConnect(session, controller)
            }
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setCustomLayout(ImmutableList.of(shuffleButton(), repeatButton()))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val player = session.player
            when (customCommand.customAction) {
                ACTION_TOGGLE_SHUFFLE -> {
                    player.shuffleModeEnabled = !player.shuffleModeEnabled
                }
                ACTION_CYCLE_REPEAT -> {
                    player.repeatMode = when (player.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                }
            }
            updateWidget()
            if (session is MediaLibraryService.MediaLibrarySession) {
                runCatching {
                    session.setCustomLayout(controller, ImmutableList.of(shuffleButton(), repeatButton()))
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        private fun loadSongs(): List<Song> =
            runCatching { MediaRepository.loadSongs(this@PlaybackService) }.getOrDefault(emptyList())

        private fun songsNode(): MediaItem =
            MediaItem.Builder()
                .setMediaId(SONGS_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(getString(R.string.tab_songs))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build(),
                )
                .build()

        override fun onGetLibraryRoot(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(getString(R.string.app_name))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build(),
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetItem(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = loadSongs().firstOrNull { it.id.toString() == mediaId }?.toMediaItem()
            return if (item != null) {
                Futures.immediateFuture(LibraryResult.ofItem(item, null))
            } else {
                Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            }
        }

        override fun onGetChildren(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            return Futures.submit(
                Callable {
                    if (parentId == ROOT_ID) {
                        LibraryResult.ofItemList(ImmutableList.of(songsNode()), params)
                    } else if (parentId == SONGS_ID) {
                        LibraryResult.ofItemList(ImmutableList.copyOf(loadSongs().map { it.toMediaItem() }), params)
                    } else {
                        LibraryResult.ofError<ImmutableList<MediaItem>>(LibraryResult.RESULT_ERROR_BAD_VALUE)
                    }
                },
                libraryExecutor,
            )
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            return Futures.submit(
                Callable {
                    val byId = loadSongs().associateBy { it.id.toString() }
                    mediaItems.mapNotNull { item ->
                        byId[item.mediaId]?.toMediaItem() ?: item.takeIf { it.localConfiguration != null }
                    }
                },
                libraryExecutor,
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val player = mediaSession?.player
        when (intent?.action) {
            VibeWidgetProvider.ACTION_TOGGLE -> player?.let { if (it.isPlaying) it.pause() else it.play() }
            VibeWidgetProvider.ACTION_NEXT -> player?.seekToNextMediaItem()
            VibeWidgetProvider.ACTION_PREV -> player?.seekToPreviousMediaItem()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        equalizerManager.detach()
        visualizerManager.stop()
        super.onDestroy()
    }
}
