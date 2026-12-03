package com.iacreationart.vibe.playback

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.audio.AudioProcessor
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

object AudioFormatState {
    var codec by mutableStateOf("")
    var sampleRate by mutableStateOf(0)
    var bitrate by mutableStateOf(0)
    var outputDevice by mutableStateOf("")
    var offloadActive by mutableStateOf(false)
    var floatActive by mutableStateOf(false)
    var dopActive by mutableStateOf(false)
    var outputRate by mutableStateOf(0)
    var outputEncoding by mutableStateOf(0)
    var usbDacInfo by mutableStateOf("")
}

object DsdPlaybackState {
    var dopEnabled by mutableStateOf(false)
}

object PlayerUiState {
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var playing by mutableStateOf(false)
    var error by mutableStateOf("")
    var artworkUri by mutableStateOf("")
    var progressMs by mutableStateOf(0)
    var durationMs by mutableStateOf(0)
}

class PlaybackService : MediaLibraryService() {

    companion object {
        private const val ROOT_ID = "vibe_root"
        private const val SONGS_ID = "vibe_songs"
        private const val ACTION_TOGGLE_SHUFFLE = "com.iacreationart.vibe.TOGGLE_SHUFFLE"
        private const val ACTION_CYCLE_REPEAT = "com.iacreationart.vibe.CYCLE_REPEAT"
        private const val ACTION_USB_PERMISSION = "com.iacreationart.vibe.USB_PERMISSION"
        private val RECOVERABLE_CODES = setOf(
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        )
        private const val MAX_RECOVERY_ATTEMPTS = 3
        private const val DOUBLE_TAP_MS = 650L
    }

    private var recoveryAttempts = 0
    private var lastToggleAt = 0L
    private var lastToggleKey = 0

    private var player: ExoPlayer? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var dspObserverJob: Job? = null
    private var rebuildDebounceJob: Job? = null
    private var lastDspKey: Triple<Boolean, Boolean, Boolean>? = null
    private var rebuilding = false
    private var dspSuppressed = false
    private var silenceWatchdogJob: Job? = null

    private val widgetTickHandler = Handler(Looper.getMainLooper())
    private val widgetTickRunnable = Runnable { updateWidget() }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
                maybeRequestUsbPermission()
            }
            probeUsbDac()
        }
    }

    private val usbProbeExecutor = Executors.newSingleThreadExecutor()
    private val probeLock = Any()
    private var lastProbeAt = 0L

    private fun probeUsbDac() {
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(probeLock) {
            if (now - lastProbeAt < 500) return
            lastProbeAt = now
        }
        usbProbeExecutor.execute {
            val info = UsbDacController.probe(this@PlaybackService)
            AudioFormatState.usbDacInfo = info?.summary ?: ""
        }
    }

    private fun maybeRequestUsbPermission() {
        if (Build.VERSION.SDK_INT < 23 || !AudioPrefs.isUsbDacEnabled(this)) return
        val manager = getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
        for (device in manager.deviceList.values) {
            if (!isAudioUsbDevice(device) || manager.hasPermission(device)) continue
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
            val pendingIntent = PendingIntent.getBroadcast(this, 0, intent, flags)
            runCatching { manager.requestPermission(device, pendingIntent) }
        }
    }

    private fun isAudioUsbDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_AUDIO) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_AUDIO) return true
        }
        return false
    }

    private var mediaSession: MediaLibraryService.MediaLibrarySession? = null

    private fun outputRouteName(): String {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "?"
        val types = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.isSink }
            .joinToString("+") { dev ->
                when (dev.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bt"
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bt-sco"
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    -> "jack"
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY,
                    -> "usb"
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
                    else -> "t${dev.type}"
                }
            }
        return if (types.isEmpty()) "none" else types
    }

    private fun diagAppend(line: String) {
        runCatching {
            val f = File(filesDir, "audio_diag.txt")
            if (f.length() > 200_000L) f.delete()
            val p = mediaSession?.player
            val prefs = "safe=${AudioPrefs.isSafeAudioMode(this)} bit=${AudioPrefs.isBitPerfectEnabled(this)} " +
                "float=${AudioPrefs.isFloatOutputEnabled(this)} gap=${AudioPrefs.isGaplessEnabled(this)} " +
                "usb=${AudioPrefs.isUsbDacEnabled(this)} dop=${AudioPrefs.isDsdDopEnabled(this)} " +
                "cf=${AudioPrefs.crossfadeSeconds(this)} " +
                "eq=${ParametricEqState.enabled}/" +
                "${ParametricEqState.gains.count { it != 0f }}b " +
                "cfw=${ParametricEqState.crossfeedEnabled} " +
                "eqAct=${parametricEqProcessor.diagActive} eqBrk=${parametricEqProcessor.diagBroken} " +
                "conv=${ConvolverState.enabled} hasIr=${ConvolverState.hasIr} " +
                "wet=${ConvolverState.wet} convAct=${convolverProcessor.diagActive} convBrk=${convolverProcessor.diagBroken} " +
                "spd=${p?.playbackParameters?.speed ?: 1f} pitch=${p?.playbackParameters?.pitch ?: 1f} " +
                "vol=${p?.volume ?: 1f} out=${outputRouteName()}"
            val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            f.appendText("$ts $prefs | $line\n")
        }
    }
    private val equalizerManager = EqualizerManager.shared
    private val visualizerManager = VisualizerManager.shared
    private val parametricEqProcessor = ParametricEqProcessor.shared
    private val convolverProcessor = ConvolverProcessor.shared

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        equalizerManager.init(this)
        parametricEqProcessor.init(this)
        convolverProcessor.init(this)
        DsdPlaybackState.dopEnabled = AudioPrefs.isDsdDopEnabled(this) && Build.VERSION.SDK_INT >= 31

        val renderersFactory = object : DefaultRenderersFactory(this) {
            @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                if (AudioPrefs.isSafeAudioMode(context)) {
                    return super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
                        ?: DefaultAudioSink.Builder(context).build()
                }
                return try {
                    val dspNeeded = !dspSuppressed &&
                        ((ParametricEqState.enabled && ParametricEqState.gains.any { it != 0f }) ||
                            ParametricEqState.crossfeedEnabled ||
                            (ConvolverState.enabled && ConvolverState.hasIr))
                    val processors: Array<AudioProcessor> = if (dspNeeded) {
                        if (AudioPrefs.isGaplessEnabled(context)) {
                            arrayOf(parametricEqProcessor, convolverProcessor)
                        } else {
                            arrayOf(parametricEqProcessor, convolverProcessor, SilenceSkippingAudioProcessor())
                        }
                    } else if (AudioPrefs.isGaplessEnabled(context)) {
                        arrayOf()
                    } else {
                        arrayOf(SilenceSkippingAudioProcessor())
                    }
                    val eqActive = ParametricEqState.enabled &&
                        ParametricEqState.gains.any { it != 0f }
                    val crossfadeActive = AudioPrefs.crossfadeSeconds(context) > 0
                    val crossfeedActive = ParametricEqState.crossfeedEnabled
                    val bitPerfectWanted = AudioPrefs.isBitPerfectEnabled(context)
                    val purePathWanted =
                        bitPerfectWanted && !eqActive && !crossfadeActive && !crossfeedActive &&
                        !ConvolverState.enabled
                    val exclusiveCapable = purePathWanted && UsbDirectSession.available
                    val dacConnected = exclusiveCapable && UsbDacController.probe(context) != null
                    val sink = DefaultAudioSink.Builder(context)
                        .setAudioProcessors(processors)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .build()
                    if (purePathWanted && !dacConnected && Build.VERSION.SDK_INT >= 29) {
                        sink.setOffloadMode(AudioSink.OFFLOAD_MODE_ENABLED_GAPLESS_REQUIRED)
                    }
                    if (exclusiveCapable) {
                        UsbExclusiveSink.wrap(sink, applicationContext)
                    } else {
                        sink
                    }
                } catch (_: Throwable) {
                    super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
                        ?: DefaultAudioSink.Builder().build()
                }
            }
        }

        if (AudioPrefs.isFloatOutputEnabled(this) && !AudioPrefs.isSafeAudioMode(this)) {
            runCatching { renderersFactory.setEnableAudioFloatOutput(true) }
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val extractorsFactory = ExtractorsFactory {
            if (AudioPrefs.isSafeAudioMode(this@PlaybackService)) {
                DefaultExtractorsFactory().createExtractors()
            } else {
                arrayOf<Extractor>(DsdExtractor()) + DefaultExtractorsFactory().createExtractors()
            }
        }

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this, extractorsFactory))
            .build()
        this.player = player

        if (AudioPrefs.isBitPerfectEnabled(this) &&
            !AudioPrefs.isSafeAudioMode(this) &&
            AudioPrefs.crossfadeSeconds(this) <= 0 &&
            !ParametricEqState.crossfeedEnabled &&
            !(ParametricEqState.enabled && ParametricEqState.gains.any { it != 0f })
        ) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setAudioOffloadPreferences(
                    TrackSelectionParameters.AudioOffloadPreferences.Builder()
                        .setAudioOffloadMode(
                            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED,
                        )
                        .setIsGaplessSupportRequired(true)
                        .build(),
                )
                .build()
        }

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    PlayerUiState.error = ""
                    recoveryAttempts = 0
                }
                if (!AudioPrefs.isSafeAudioMode(this@PlaybackService)) {
                    equalizerManager.attach(player.audioSessionId)
                }
                attachVisualizer(player.audioSessionId)
            }

            override fun onPlayerError(error: PlaybackException) {
                diagAppend("PLAYER_ERROR code=${error.errorCode}")
                val floatRelated = error.errorCode ==
                    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                if (floatRelated && AudioPrefs.isFloatOutputEnabled(this@PlaybackService)) {
                    AudioPrefs.setFloatOutputEnabled(this@PlaybackService, false)
                    Log.w("VibePlayback", "Salida float desactivada automaticamente; reiniciando servicio")
                    Toast.makeText(
                        this@PlaybackService,
                        "Float 32 no soportado por el DAC: desactivado automaticamente",
                        Toast.LENGTH_LONG,
                    ).show()
                    runCatching { mediaSession?.player?.stop() }
                    stopSelf()
                    return
                }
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

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                updateWidget()
            }
        })

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format) {
                AudioFormatState.codec = if (format.codecs?.contains("DSD", ignoreCase = true) == true) {
                    "DSD"
                } else {
                    format.sampleMimeType ?: ""
                }
                AudioFormatState.sampleRate = format.sampleRate
                AudioFormatState.bitrate = format.bitrate
                AudioFormatState.floatActive = format.pcmEncoding == C.ENCODING_PCM_FLOAT
                AudioFormatState.dopActive = format.pcmEncoding == C.ENCODING_PCM_24BIT &&
                    format.codecs?.contains("DSD", ignoreCase = true) == true
                diagAppend(
                    "IN rate=${format.sampleRate} ch=${format.channelCount} " +
                        "enc=0x${format.pcmEncoding.toString(16)} mime=${format.sampleMimeType} " +
                        "codec=${format.codecs}",
                )
            }

            @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig,
            ) {
                AudioFormatState.offloadActive = audioTrackConfig.offload
                AudioFormatState.outputRate = audioTrackConfig.sampleRate
                AudioFormatState.outputEncoding = audioTrackConfig.encoding
                diagAppend(
                    "TRACK rate=${audioTrackConfig.sampleRate} " +
                        "enc=0x${audioTrackConfig.encoding.toString(16)} offload=${audioTrackConfig.offload}",
                )
            }

            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long,
            ) {
                diagAppend("UNDERRUN buffer=$bufferSize ms=$bufferSizeMs sinceFeed=$elapsedSinceLastFeedMs")
            }

            override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                diagAppend("SINK_ERROR ${audioSinkError.message}")
            }

            override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
                diagAppend("CODEC_ERROR ${audioCodecError.message}")
            }

            override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
                diagAppend(
                    "OUT skipped=${decoderCounters.skippedInputBufferCount} " +
                        "dropped=${decoderCounters.droppedBufferCount} " +
                        "maxConsec=${decoderCounters.maxConsecutiveDroppedBufferCount}",
                )
            }
        })

        if (Build.VERSION.SDK_INT >= 23) {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.registerAudioDeviceCallback(
                object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                        updateOutputDevice()
                        maybeRequestUsbPermission()
                    }

                    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                        updateOutputDevice()
                    }
                },
                null,
            )
        }
        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(
                usbReceiver,
                usbFilter,
                Context.RECEIVER_NOT_EXPORTED,
            )
        } else {
            registerReceiver(usbReceiver, usbFilter)
        }
        maybeRequestUsbPermission()
        updateOutputDevice()

        if (!AudioPrefs.isSafeAudioMode(this)) {
            equalizerManager.attach(player.audioSessionId)
        }
        attachVisualizer(player.audioSessionId)

        mediaSession = MediaLibraryService.MediaLibrarySession.Builder(this, player, libraryCallback)
            .build()
        updateWidget()
        observeDspState()
    }

    private fun observeDspState() {
        dspObserverJob?.cancel()
        dspObserverJob = serviceScope.launch {
            snapshotFlow {
                Triple(
                    ParametricEqState.enabled && ParametricEqState.gains.any { it != 0f },
                    ParametricEqState.crossfeedEnabled,
                    ConvolverState.enabled && ConvolverState.hasIr,
                )
            }.collect { key ->
                val previous = lastDspKey
                lastDspKey = key
                if (previous != null && previous != key && !rebuilding) {
                    dspSuppressed = false
                    rebuildDebounceJob?.cancel()
                    rebuildDebounceJob = serviceScope.launch {
                        delay(500)
                        rebuildPlayer()
                    }
                }
            }
        }
    }

    private fun rebuildPlayer() {
        if (rebuilding) return
        val old = mediaSession?.player ?: return
        rebuilding = true
        try {
            val items = (0 until old.mediaItemCount).map { old.getMediaItemAt(it) }
            val index = old.currentMediaItemIndex
            val position = old.currentPosition
            val playWhenReady = old.playWhenReady
            val shuffle = old.shuffleModeEnabled
            val repeat = old.repeatMode
            val params = old.playbackParameters

            diagAppend("REBUILD dsp=$lastDspKey items=${items.size} idx=$index pos=$position playing=$playWhenReady")

            runCatching { unregisterReceiver(usbReceiver) }
            widgetTickHandler.removeCallbacksAndMessages(null)
            rebuildDebounceJob?.cancel()
            mediaSession?.run {
                player.release()
                release()
            }
            mediaSession = null
            player = null
            recoveryAttempts = 0

            onCreate()

            val newPlayer = player ?: return
            if (items.isNotEmpty()) {
                newPlayer.setMediaItems(items, index, position)
                newPlayer.prepare()
            }
            newPlayer.shuffleModeEnabled = shuffle
            newPlayer.repeatMode = repeat
            newPlayer.setPlaybackParameters(params)
            newPlayer.playWhenReady = playWhenReady
            updateWidget()
            if (playWhenReady && !dspSuppressed) {
                armSilenceWatchdog()
            }
        } finally {
            rebuilding = false
        }
    }

    private fun armSilenceWatchdog() {
        silenceWatchdogJob?.cancel()
        silenceWatchdogJob = serviceScope.launch {
            delay(3000)
            var maxRms = 0f
            repeat(4) {
                val current = player ?: return@launch
                if (!current.isPlaying) return@launch
                if (!VisualizerState.running) return@launch
                if (VisualizerState.rmsLevel > maxRms) maxRms = VisualizerState.rmsLevel
                delay(1000)
            }
            val current = player ?: return@launch
            if (current.isPlaying && VisualizerState.running && maxRms < 0.001f) {
                diagAppend("WATCHDOG silencio detectado con DSP activo -> suprimiendo DSP")
                dspSuppressed = true
                silenceWatchdogJob = null
                rebuildPlayer()
                runCatching {
                    Toast.makeText(
                        applicationContext,
                        getString(R.string.dsp_auto_disabled),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibraryService.MediaLibrarySession? =
        mediaSession

    private fun updateOutputDevice() {
        if (Build.VERSION.SDK_INT < 23) {
            AudioFormatState.outputDevice = getString(R.string.out_speaker)
            return
        }
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: arrayOf()
        val device = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        } ?: devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        } ?: devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        } ?: devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
        AudioFormatState.outputDevice = when {
            device == null -> ""
            device.type == AudioDeviceInfo.TYPE_USB_DEVICE || device.type == AudioDeviceInfo.TYPE_USB_HEADSET -> {
                val dacName = device.productName?.takeIf { it.isNotBlank() }
                probeUsbDac()
                if (dacName != null) {
                    "${getString(R.string.out_usb)} · $dacName"
                } else {
                    getString(R.string.out_usb)
                }
            }
            device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ->
                getString(R.string.out_wired)
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> getString(R.string.out_bluetooth)
            else -> getString(R.string.out_speaker)
        }
    }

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
        PlayerUiState.progressMs = player.currentPosition.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        PlayerUiState.durationMs = if (player.duration == C.TIME_UNSET) {
            0
        } else {
            player.duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        }
        VibeWidgetProvider.update(this)
        widgetTickHandler.removeCallbacks(widgetTickRunnable)
        if (player.isPlaying) {
            widgetTickHandler.postDelayed(widgetTickRunnable, 1000)
        }
    }


    private val libraryCallback = object : MediaLibraryService.MediaLibrarySession.Callback {

        private val libraryExecutor = Executors.newSingleThreadExecutor()

        override fun onMediaButtonEvent(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val event = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
            }
            if (event != null && event.action == KeyEvent.ACTION_DOWN && isToggleKey(event.keyCode)) {
                val now = SystemClock.elapsedRealtime()
                if (event.keyCode == lastToggleKey && now - lastToggleAt < DOUBLE_TAP_MS) {
                    lastToggleAt = now
                    session.player.seekToNextMediaItem()
                    session.player.play()
                    return true
                }
                lastToggleAt = now
                lastToggleKey = event.keyCode
            }
            return super.onMediaButtonEvent(session, controller, intent)
        }

        private fun isToggleKey(keyCode: Int): Boolean =
            keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_HEADSETHOOK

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
        widgetTickHandler.removeCallbacksAndMessages(null)
        dspObserverJob?.cancel()
        rebuildDebounceJob?.cancel()
        silenceWatchdogJob?.cancel()
        serviceScope.cancel()
        runCatching { unregisterReceiver(usbReceiver) }
        runCatching { usbProbeExecutor.shutdownNow() }
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        equalizerManager.detach()
        visualizerManager.stop()
        super.onDestroy()
    }
}
