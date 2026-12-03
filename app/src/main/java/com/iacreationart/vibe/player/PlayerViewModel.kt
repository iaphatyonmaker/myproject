package com.iacreationart.vibe.player

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.iacreationart.vibe.AudioPrefs
import com.iacreationart.vibe.data.Lyrics
import com.iacreationart.vibe.data.LyricsRepository
import com.iacreationart.vibe.data.ReplayGainReader
import com.iacreationart.vibe.data.Song
import com.iacreationart.vibe.data.albumArtUri
import com.iacreationart.vibe.data.playbackUri
import com.iacreationart.vibe.playback.PlaybackService
import com.iacreationart.vibe.playback.UsbDirectSession
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun Song.toMediaItem(): MediaItem {
    val builder = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(playbackUri)
    if (cueStartMs > 0 || cueEndMs > 0) {
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(cueStartMs.coerceAtLeast(0L))
        if (cueEndMs > cueStartMs) {
            clipping.setEndPositionMs(cueEndMs)
        }
        builder.setClippingConfiguration(clipping.build())
    }
    return builder
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(albumArtUri(albumId))
                .build()
        )
        .build()
}

class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    var queue by mutableStateOf<List<Song>>(emptyList())
        private set
    var currentSong by mutableStateOf<Song?>(null)
        private set
    var currentIndex by mutableStateOf(0)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableStateOf(0L)
        private set
    var durationMs by mutableStateOf(0L)
        private set
    var shuffleEnabled by mutableStateOf(false)
        private set
    var repeatMode by mutableStateOf(Player.REPEAT_MODE_OFF)
        private set
    var lyrics by mutableStateOf<Lyrics?>(null)
        private set
    var playbackSpeed by mutableStateOf(1f)
        private set
    var playbackPitch by mutableStateOf(1f)
        private set
    var sleepTimerEndAt by mutableStateOf<Long?>(null)
        private set

    private val lyricsCache = HashMap<Long, Lyrics?>()
    private val replayGainCache = HashMap<Long, Float?>()
    var replayGainEnabled by mutableStateOf(false)
        private set
    var gaplessEnabled by mutableStateOf(true)
        private set
    var bitPerfectEnabled by mutableStateOf(false)
        private set
    var safeAudioEnabled by mutableStateOf(false)
        private set
    var usbDacEnabled by mutableStateOf(false)
        private set
    var floatOutputEnabled by mutableStateOf(false)
        private set
    var dsdDopEnabled by mutableStateOf(false)
        private set
    private var currentGainDb: Float? = null
    private var fadeJob: Job? = null
    private var queueRestored = false
    private var lastQueuePersistAt = 0L
    var crossfadeSeconds by mutableStateOf(0)
        private set
    private var crossfadeArmed = false

    private var tickerJob: Job? = null
    private var sleepJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            restartTicker()
            if (playing && fadeJob?.isActive != true) applyTargetVolume()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val c = controller ?: return
            durationMs = if (playbackState == Player.STATE_READY) c.duration.coerceAtLeast(0) else 0L
            positionMs = c.currentPosition.coerceAtLeast(0)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val c = controller ?: return
            currentIndex = c.currentMediaItemIndex
            currentSong = queue.getOrNull(c.currentMediaItemIndex)
            lyrics = null
            positionMs = 0L
            crossfadeArmed = false
            fadeInAfterTransition(c)
            loadReplayGain(currentSong)
            persistQueue()
            currentSong?.let { AudioPrefs.recordPlayedSong(getApplication(), it.id) }
        }

        override fun onShuffleModeEnabledChanged(enabled: Boolean) {
            shuffleEnabled = enabled
        }

        override fun onRepeatModeChanged(mode: Int) {
            repeatMode = mode
        }
    }

    private val disconnectListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (this@PlayerViewModel.controller === controller) {
                this@PlayerViewModel.controller = null
            }
            scheduleReconnect()
        }
    }

    private var reconnectAttempts = 0
    private var disposed = false

    init {
        connectController()
    }

    private fun connectController() {
        if (disposed) return
        val app = getApplication<Application>()
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token)
            .setListener(disconnectListener)
            .buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull()
            if (c == null) {
                scheduleReconnect()
                return@addListener
            }
            controller = c
            reconnectAttempts = 0
            c.addListener(playerListener)
            replayGainEnabled = AudioPrefs.isReplayGainEnabled(app)
            gaplessEnabled = AudioPrefs.isGaplessEnabled(app)
            bitPerfectEnabled = AudioPrefs.isBitPerfectEnabled(app)
            safeAudioEnabled = AudioPrefs.isSafeAudioMode(app)
            usbDacEnabled = AudioPrefs.isUsbDacEnabled(app)
            floatOutputEnabled = AudioPrefs.isFloatOutputEnabled(app)
            dsdDopEnabled = AudioPrefs.isDsdDopEnabled(app)
            crossfadeSeconds = AudioPrefs.crossfadeSeconds(app)
            syncFromController()
            applyTargetVolume()
        }, ContextCompat.getMainExecutor(app))
        controllerFuture = future
    }

    private fun scheduleReconnect() {
        if (disposed || reconnectAttempts >= 6) return
        reconnectAttempts++
        viewModelScope.launch {
            delay(600L * reconnectAttempts)
            connectController()
        }
    }

    fun syncFromController() {
        val c = controller ?: return
        isPlaying = c.isPlaying
        shuffleEnabled = c.shuffleModeEnabled
        repeatMode = c.repeatMode
        playbackSpeed = c.playbackParameters.speed
        playbackPitch = c.playbackParameters.pitch
        durationMs = if (c.playbackState == Player.STATE_READY) c.duration.coerceAtLeast(0) else 0L
        positionMs = c.currentPosition.coerceAtLeast(0)
        currentIndex = c.currentMediaItemIndex
        currentSong = queue.getOrNull(c.currentMediaItemIndex)
        restartTicker()
        loadReplayGain(currentSong)
    }

    fun reloadAudioSettings() {
        val app = getApplication<Application>()
        replayGainEnabled = AudioPrefs.isReplayGainEnabled(app)
        gaplessEnabled = AudioPrefs.isGaplessEnabled(app)
        bitPerfectEnabled = AudioPrefs.isBitPerfectEnabled(app)
        safeAudioEnabled = AudioPrefs.isSafeAudioMode(app)
        usbDacEnabled = AudioPrefs.isUsbDacEnabled(app)
        floatOutputEnabled = AudioPrefs.isFloatOutputEnabled(app)
        dsdDopEnabled = AudioPrefs.isDsdDopEnabled(app)
        crossfadeSeconds = AudioPrefs.crossfadeSeconds(app)
        currentGainDb = null
        fadeJob?.cancel()
        applyTargetVolume()
    }

    fun setCrossfade(seconds: Int) {
        crossfadeSeconds = seconds.coerceIn(0, 12)
        AudioPrefs.setCrossfadeSeconds(getApplication(), crossfadeSeconds)
        if (crossfadeSeconds <= 0) {
            crossfadeArmed = false
            fadeJob?.cancel()
            applyTargetVolume()
        } else if (gaplessEnabled) {
            gaplessEnabled = false
            AudioPrefs.setGaplessEnabled(getApplication(), false)
        }
    }

    private fun maybeCrossfade() {
        val seconds = crossfadeSeconds
        if (seconds <= 0 || crossfadeArmed) return
        val c = controller ?: return
        if (!c.isPlaying || c.mediaItemCount < 2) return
        val duration = c.duration
        if (duration <= 0L) return
        val window = seconds * 1000L
        val remaining = duration - c.currentPosition
        if (remaining in 1..window) {
            crossfadeArmed = true
            fadeJob?.cancel()
            fadeJob = viewModelScope.launch {
                val target = targetVolume()
                val steps = 10
                val stepDelay = (window * 0.6f / steps).toLong().coerceAtLeast(20L)
                for (step in steps downTo 1) {
                    if (!c.isPlaying) {
                        c.volume = target
                        return@launch
                    }
                    c.volume = target * (step / steps.toFloat())
                    delay(stepDelay)
                }
                if (c.isPlaying) c.seekToNextMediaItem() else c.volume = target
            }
        }
    }

    private fun fadeInAfterTransition(c: Player) {
        if (crossfadeSeconds <= 0) return
        fadeJob?.cancel()
        fadeJob = viewModelScope.launch {
            val target = targetVolume()
            c.volume = 0f
            val steps = 6
            for (step in 1..steps) {
                c.volume = target * (step / steps.toFloat())
                delay(30)
            }
            c.volume = target
        }
    }

    fun enableReplayGain(enabled: Boolean) {
        replayGainEnabled = enabled
        AudioPrefs.setReplayGainEnabled(getApplication(), enabled)
        if (!enabled) {
            currentGainDb = null
        }
        fadeJob?.cancel()
        loadReplayGain(currentSong)
    }

    fun enableGapless(enabled: Boolean) {
        gaplessEnabled = enabled
        AudioPrefs.setGaplessEnabled(getApplication(), enabled)
        if (enabled && crossfadeSeconds > 0) {
            crossfadeSeconds = 0
            AudioPrefs.setCrossfadeSeconds(getApplication(), 0)
            crossfadeArmed = false
            fadeJob?.cancel()
            applyTargetVolume()
        }
    }

    fun enableBitPerfect(enabled: Boolean) {
        bitPerfectEnabled = enabled
        AudioPrefs.setBitPerfectEnabled(getApplication(), enabled)
        applyTargetVolume()
    }

    fun enableSafeAudio(enabled: Boolean) {
        safeAudioEnabled = enabled
        AudioPrefs.setSafeAudioMode(getApplication(), enabled)
    }

    fun enableUsbDac(enabled: Boolean) {
        usbDacEnabled = enabled
        AudioPrefs.setUsbDacEnabled(getApplication(), enabled)
    }

    fun enableFloatOutput(enabled: Boolean) {
        floatOutputEnabled = enabled
        AudioPrefs.setFloatOutputEnabled(getApplication(), enabled)
    }

    fun enableDsdDop(enabled: Boolean) {
        dsdDopEnabled = enabled
        AudioPrefs.setDsdDopEnabled(getApplication(), enabled)
    }

    fun testUsbDirect() {
        UsbDirectSession.playTestTone(getApplication())
    }

    private fun targetVolume(): Float {
        if (!replayGainEnabled || bitPerfectEnabled) return 1f
        val db = currentGainDb ?: return 1f
        return 10f.pow(db / 20f).coerceIn(0f, 1f)
    }

    private fun applyTargetVolume() {
        controller?.volume = targetVolume()
    }

    private fun loadReplayGain(song: Song?) {
        currentGainDb = if (song != null && replayGainEnabled) replayGainCache[song.id] else null
        fadeJob?.cancel()
        applyTargetVolume()
        if (song == null || !replayGainEnabled || replayGainCache.containsKey(song.id)) return
        viewModelScope.launch(Dispatchers.IO) {
            val db = runCatching { ReplayGainReader.trackGainDb(song) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (replayGainCache.size > 500) replayGainCache.clear()
                replayGainCache[song.id] = db
                if (currentSong?.id == song.id) {
                    currentGainDb = db
                    applyTargetVolume()
                }
            }
        }
    }

    private fun restartTicker() {
        tickerJob?.cancel()
        tickerJob = if (isPlaying) {
            viewModelScope.launch {
                while (isActive) {
                    positionMs = controller?.currentPosition?.coerceAtLeast(0) ?: 0L
                    persistQueueThrottled()
                    maybeCrossfade()
                    val c = controller
                    if (c != null && fadeJob?.isActive != true) {
                        val t = targetVolume()
                        if (kotlin.math.abs(c.volume - t) > 1.0e-4f) c.volume = t
                    }
                    delay(250)
                }
            }
        } else {
            null
        }
    }

    private fun persistQueueThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastQueuePersistAt < 2000L) return
        persistQueue()
    }

    private fun persistQueue() {
        val c = controller ?: return
        lastQueuePersistAt = System.currentTimeMillis()
        val ids = queue.map { it.id }
        if (ids.any { it <= 0L }) return
        AudioPrefs.saveQueue(
            getApplication(),
            ids = ids,
            index = c.currentMediaItemIndex,
            positionMs = c.currentPosition.coerceAtLeast(0L),
        )
    }

    fun restorePersistedQueue(songs: List<Song>) {
        if (queueRestored || queue.isNotEmpty() || songs.isEmpty()) return
        val c = controller ?: return
        val saved = AudioPrefs.loadQueue(getApplication()) ?: return
        queueRestored = true
        val byId = songs.associateBy { it.id }
        val restored = saved.ids.mapNotNull { byId[it] }
        if (restored.isEmpty()) return
        val index = saved.index.coerceIn(0, restored.lastIndex)
        queue = restored
        c.setMediaItems(restored.map { it.toMediaItem() }, index, saved.positionMs.coerceAtLeast(0L))
        c.prepare()
        currentIndex = index
        currentSong = restored.getOrNull(index)
        positionMs = saved.positionMs.coerceAtLeast(0L)
        durationMs = 0L
        loadReplayGain(currentSong)
    }

    fun loadLyrics(song: Song) {
        if (lyricsCache.containsKey(song.id)) {
            lyrics = lyricsCache[song.id]
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = runCatching {
                LyricsRepository.loadExtended(getApplication(), song)
            }.getOrNull()
            withContext(Dispatchers.Main) {
                lyricsCache[song.id] = loaded
                if (currentSong?.id == song.id) lyrics = loaded
            }
        }
    }

    fun play(songs: List<Song>, index: Int) {
        val c = controller ?: return
        if (songs.isEmpty()) return
        queue = songs
        lyrics = null
        val clamped = index.coerceIn(0, songs.lastIndex)
        c.setMediaItems(songs.map { it.toMediaItem() }, clamped, 0L)
        c.prepare()
        c.play()
        currentSong = songs[clamped]
        loadReplayGain(currentSong)
        persistQueue()
    }

    fun addToQueue(song: Song) {
        val c = controller ?: return
        c.addMediaItem(song.toMediaItem())
        queue = queue + song
        persistQueue()
    }

    fun playExternal(context: Context, uri: Uri) {
        val c = controller ?: return
        var title = uri.lastPathSegment ?: "Audio"
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && cursor.moveToFirst()) {
                    title = cursor.getString(nameIdx) ?: title
                }
            }
        }
        val song = Song(
            id = -1L,
            title = title,
            artist = "",
            album = "",
            albumId = -1L,
            artistId = -1L,
            durationMs = 0L,
            track = 0,
            year = 0,
            folder = "",
            sizeBytes = 0L,
            mimeType = "",
            externalUri = uri.toString(),
        )
        queue = listOf(song)
        currentSong = song
        c.setMediaItem(song.toMediaItem())
        c.prepare()
        c.play()
    }

    fun moveInQueue(from: Int, to: Int) {
        val c = controller ?: return
        if (from !in queue.indices || to !in queue.indices || from == to) return
        c.moveMediaItem(from, to)
        val updated = queue.toMutableList()
        val item = updated.removeAt(from)
        updated.add(to, item)
        queue = updated
        currentIndex = c.currentMediaItemIndex
        currentSong = queue.getOrNull(c.currentMediaItemIndex)
        persistQueue()
    }

    fun removeFromQueue(index: Int) {
        val c = controller ?: return
        if (index !in queue.indices) return
        c.removeMediaItem(index)
        val updated = queue.toMutableList()
        updated.removeAt(index)
        queue = updated
        currentIndex = c.currentMediaItemIndex
        currentSong = queue.getOrNull(c.currentMediaItemIndex)
        persistQueue()
        if (c.mediaItemCount == 0) {
            currentSong = null
            positionMs = 0L
            durationMs = 0L
        }
    }

    fun playAtIndex(index: Int) {
        val c = controller ?: return
        c.seekTo(index, 0L)
        c.prepare()
        c.play()
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) fadeOutAndPause(c) else fadeInAndPlay(c)
    }

    private fun fadeOutAndPause(c: Player) {
        fadeJob?.cancel()
        fadeJob = viewModelScope.launch {
            val target = targetVolume()
            val steps = 6
            for (step in steps downTo 1) {
                c.volume = target * (step / steps.toFloat())
                delay(20)
            }
            c.pause()
            c.volume = 0f
        }
    }

    private fun fadeInAndPlay(c: Player) {
        fadeJob?.cancel()
        c.play()
        fadeJob = viewModelScope.launch {
            val target = targetVolume()
            val steps = 6
            for (step in 1..steps) {
                c.volume = target * (step / steps.toFloat())
                delay(20)
            }
            c.volume = target
        }
    }

    fun next() {
        controller?.seekToNextMediaItem()
    }

    fun previous() {
        controller?.seekToPreviousMediaItem()
    }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms)
        positionMs = ms
    }

    fun setShuffle(enabled: Boolean) {
        controller?.shuffleModeEnabled = enabled
        shuffleEnabled = enabled
    }

    fun setPlaybackParams(speed: Float, pitch: Float) {
        val c = controller ?: return
        val clampedSpeed = speed.coerceIn(0.5f, 2f)
        val clampedPitch = pitch.coerceIn(0.5f, 2f)
        c.setPlaybackParameters(PlaybackParameters(clampedSpeed, clampedPitch))
        playbackSpeed = clampedSpeed
        playbackPitch = clampedPitch
    }

    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        if (minutes <= 0) {
            sleepTimerEndAt = null
            return
        }
        sleepTimerEndAt = System.currentTimeMillis() + minutes * 60_000L
        sleepJob = viewModelScope.launch {
            while (isActive) {
                val end = sleepTimerEndAt ?: break
                val remaining = end - System.currentTimeMillis()
                if (remaining <= 0) {
                    controller?.pause()
                    sleepTimerEndAt = null
                    break
                }
                delay(1000)
            }
        }
    }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        repeatMode = c.repeatMode
    }

    override fun onCleared() {
        disposed = true
        val future = controllerFuture
        if (future != null) {
            runCatching {
                controller?.removeListener(playerListener)
                MediaController.releaseFuture(future)
            }
        }
        super.onCleared()
    }
}
