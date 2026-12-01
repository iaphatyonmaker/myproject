package com.iacreationart.vibe.playback

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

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
}

class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val equalizerManager = EqualizerManager.shared
    private val visualizerManager = VisualizerManager.shared
    private val parametricEqProcessor = ParametricEqProcessor.shared

    override fun onCreate() {
        super.onCreate()

        equalizerManager.init(this)
        parametricEqProcessor.init(this)

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return try {
                    DefaultAudioSink.Builder(context)
                        .setAudioProcessors(
                            arrayOf(parametricEqProcessor),
                        )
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
                }
                equalizerManager.attach(player.audioSessionId)
                attachVisualizer(player.audioSessionId)
            }

            override fun onPlayerError(error: PlaybackException) {
                PlayerUiState.error = error.errorCodeName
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

        mediaSession = MediaSession.Builder(this, player).build()
        updateWidget()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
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

    private fun updateWidget() {
        val player = mediaSession?.player ?: return
        PlayerUiState.title = player.mediaMetadata.title?.toString() ?: ""
        PlayerUiState.artist = player.mediaMetadata.artist?.toString() ?: ""
        PlayerUiState.playing = player.isPlaying
        VibeWidgetProvider.update(this)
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
