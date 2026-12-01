package com.example.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import com.example.MainActivity
import com.example.data.model.AspectRatioMode
import com.example.data.model.MediaItemEntity
import com.example.data.model.MediaTrack
import com.example.data.model.PlayerRepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlayerManager(private val context: Context) {

    private val trackSelector = DefaultTrackSelector(context)
    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var progressJob: Job? = null

    companion object {
        @Volatile
        private var instance: PlayerManager? = null

        fun getInstance(context: Context): PlayerManager {
            return instance ?: synchronized(this) {
                instance ?: PlayerManager(context.applicationContext).also { instance = it }
            }
        }
    }

    // Playback state flows
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackState = MutableStateFlow(Player.STATE_IDLE)
    val playbackState: StateFlow<Int> = _playbackState.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _bufferedPosition = MutableStateFlow(0L)
    val bufferedPosition: StateFlow<Long> = _bufferedPosition.asStateFlow()

    private val _currentMediaItem = MutableStateFlow<MediaItemEntity?>(null)
    val currentMediaItem: StateFlow<MediaItemEntity?> = _currentMediaItem.asStateFlow()

    private val _playlist = MutableStateFlow<List<MediaItemEntity>>(emptyList())
    val playlist: StateFlow<List<MediaItemEntity>> = _playlist.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _aspectRatioMode = MutableStateFlow(AspectRatioMode.FIT)
    val aspectRatioMode: StateFlow<AspectRatioMode> = _aspectRatioMode.asStateFlow()

    private val _repeatMode = MutableStateFlow(PlayerRepeatMode.OFF)
    val repeatMode: StateFlow<PlayerRepeatMode> = _repeatMode.asStateFlow()

    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _videoTracks = MutableStateFlow<List<MediaTrack>>(emptyList())
    val videoTracks: StateFlow<List<MediaTrack>> = _videoTracks.asStateFlow()

    private val _audioTracks = MutableStateFlow<List<MediaTrack>>(emptyList())
    val audioTracks: StateFlow<List<MediaTrack>> = _audioTracks.asStateFlow()

    private val _subtitleTracks = MutableStateFlow<List<MediaTrack>>(emptyList())
    val subtitleTracks: StateFlow<List<MediaTrack>> = _subtitleTracks.asStateFlow()

    private val _videoWidth = MutableStateFlow(16)
    val videoWidth: StateFlow<Int> = _videoWidth.asStateFlow()

    private val _videoHeight = MutableStateFlow(9)
    val videoHeight: StateFlow<Int> = _videoHeight.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    // Volume Booster State (0% to 100% boost above device max, representing up to 200% volume)
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var currentAudioSessionId: Int = 0
    private val _volumeBoostPercent = MutableStateFlow(0)
    val volumeBoostPercent: StateFlow<Int> = _volumeBoostPercent.asStateFlow()

    // A-B Repeat Loop State
    private val _abRepeatPointA = MutableStateFlow<Long?>(null)
    val abRepeatPointA: StateFlow<Long?> = _abRepeatPointA.asStateFlow()

    private val _abRepeatPointB = MutableStateFlow<Long?>(null)
    val abRepeatPointB: StateFlow<Long?> = _abRepeatPointB.asStateFlow()

    private val _isAbRepeatActive = MutableStateFlow(false)
    val isAbRepeatActive: StateFlow<Boolean> = _isAbRepeatActive.asStateFlow()

    // Listener callback for position saving
    var onPositionUpdateListener: ((mediaId: String, positionMs: Long, durationMs: Long) -> Unit)? = null

    init {
        initializePlayer()
    }

    fun getPlayer(): ExoPlayer {
        if (exoPlayer == null) {
            initializePlayer()
        }
        return exoPlayer!!
    }

    fun getMediaSession(): MediaSession? {
        val player = getPlayer()
        if (mediaSession == null) {
            val sessionActivityIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            mediaSession = MediaSession.Builder(context, player)
                .setSessionActivity(sessionActivityIntent)
                .build()
        }
        return mediaSession
    }

    private fun initializePlayer() {
        val renderersFactory = DefaultRenderersFactory(context.applicationContext)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 1_000,
                /* bufferForPlaybackAfterRebufferMs = */ 2_000
            )
            .build()

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 14; AuraPlayer) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setAllowCrossProtocolRedirects(true)
            .setKeepPostFor302Redirects(true)
            .setDefaultRequestProperties(
                mapOf(
                    "Accept" to "*/*",
                    "Accept-Encoding" to "identity"
                )
            )

        val dataSourceFactory = DefaultDataSource.Factory(context.applicationContext, httpDataSourceFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        exoPlayer = ExoPlayer.Builder(context.applicationContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setLoadControl(loadControl)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        _isPlaying.value = playing
                        if (playing) startProgressTracking() else stopProgressTracking()
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        _playbackState.value = state
                        if (state == Player.STATE_READY) {
                            _duration.value = exoPlayer?.duration?.coerceAtLeast(0L) ?: 0L
                            _errorMessage.value = null
                            applyVolumeBoost()
                        } else if (state == Player.STATE_ENDED) {
                            _isPlaying.value = false
                            // Notify completion
                            _currentMediaItem.value?.let { item ->
                                onPositionUpdateListener?.invoke(item.id, exoPlayer?.duration ?: 0L, exoPlayer?.duration ?: 0L)
                            }
                        }
                    }

                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            _videoWidth.value = videoSize.width
                            _videoHeight.value = videoSize.height
                        }
                    }

                    override fun onTracksChanged(tracks: Tracks) {
                        updateAvailableTracks(tracks)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        android.util.Log.e("ExoPlayerError", "Player Error: ${error.errorCodeName} - ${error.message}", error)
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(
                                context,
                                "خطأ في المشغل [${error.errorCodeName}]: ${error.message}",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                        val cause = error.cause
                        val rawMsg = error.message ?: ""
                        val userFriendlyMessage = when {
                            cause is HttpDataSource.InvalidResponseCodeException && cause.responseCode == 403 -> {
                                "تعذر الوصول للملف (403): الرابط انتهت صلاحيته أو مقيد من المصدر"
                            }
                            cause is HttpDataSource.InvalidResponseCodeException && cause.responseCode == 404 -> {
                                "الملف غير موجود على الخادم (404)"
                            }
                            cause is HttpDataSource.HttpDataSourceException -> {
                                "خطأ في الاتصال بالشبكة أثناء تحميل الوسائط"
                            }
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> {
                                "تعذر الاتصال بالخادم، يرجى التحقق من اتصال الإنترنت"
                            }
                            error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND || rawMsg.contains("FileNotFoundException", ignoreCase = true) -> {
                                "الملف المحلي غير موجود أو تعذر استخراج نسخته من تطبيق المشاركة"
                            }
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION || rawMsg.contains("SecurityException", ignoreCase = true) -> {
                                "انتهت صلاحية مؤقتة للوصول إلى هذا الفيديو من التطبيق المشارك"
                            }
                            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED -> {
                                "تنسيق الفيديو غير مدعوم أو أن ترميز الملف تالف"
                            }
                            else -> "تعذر تشغيل هذا الفيديو. قد يكون الملف تالفاً أو أن صلاحية مشاركته مؤقتة وانتهت."
                        }
                        _errorMessage.value = userFriendlyMessage
                        _isPlaying.value = false
                    }
                })
            }
    }

    fun playMedia(item: MediaItemEntity, startPositionMs: Long = 0L) {
        clearAbRepeat()
        val player = getPlayer()
        _currentMediaItem.value = item
        _playlist.value = listOf(item)
        _errorMessage.value = null

        val mediaMetadata = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist(item.artist.ifBlank { if (item.isVideo) "Video" else "Audio" })
            .setAlbumTitle(item.album)
            .build()

        val mediaItemBuilder = MediaItem.Builder()
            .setUri(item.uri)
            .setMediaId(item.id)
            .setMediaMetadata(mediaMetadata)

        val uriStr = item.uriString
        if (uriStr.contains(".m3u8", ignoreCase = true) || item.mimeType == "application/x-mpegURL") {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else if (uriStr.contains(".mpd", ignoreCase = true) || item.mimeType == "application/dash+xml") {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        } else if (item.mimeType.isNotBlank() && item.mimeType != "video/*" && item.mimeType != "audio/*") {
            mediaItemBuilder.setMimeType(item.mimeType)
        }

        player.setMediaItem(mediaItemBuilder.build(), startPositionMs)
        player.prepare()
        player.play()
    }

    fun playPlaylist(items: List<MediaItemEntity>, startIndex: Int = 0, startPositionMs: Long = 0L) {
        if (items.isEmpty()) return
        val player = getPlayer()
        _playlist.value = items
        val selectedItem = items.getOrElse(startIndex) { items.first() }
        _currentMediaItem.value = selectedItem
        _errorMessage.value = null

        val mediaItems = items.map { item ->
            val metadata = MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(item.artist)
                .setAlbumTitle(item.album)
                .build()
            MediaItem.Builder()
                .setUri(item.uri)
                .setMediaId(item.id)
                .setMediaMetadata(metadata)
                .build()
        }

        player.setMediaItems(mediaItems, startIndex, startPositionMs)
        player.prepare()
        player.play()
    }

    fun replay() {
        val player = getPlayer()
        _errorMessage.value = null
        _currentPosition.value = 0L
        player.seekTo(0L)
        player.prepare()
        player.play()
        _isPlaying.value = true
    }

    fun play() {
        val player = getPlayer()
        if (player.playbackState == Player.STATE_ENDED || (_duration.value > 0 && _currentPosition.value >= _duration.value - 800L)) {
            replay()
            return
        }
        player.prepare()
        player.play()
    }

    fun pause() {
        getPlayer().pause()
        saveCurrentProgress()
    }

    fun stop() {
        saveCurrentProgress()
        progressJob?.cancel()
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        _isPlaying.value = false
        _playbackState.value = Player.STATE_IDLE
        _currentMediaItem.value = null
        _playlist.value = emptyList()
        _currentPosition.value = 0L
        _duration.value = 0L
        _errorMessage.value = null
    }

    fun togglePlayPause() {
        val player = getPlayer()
        if (player.playbackState == Player.STATE_ENDED || (_duration.value > 0 && _currentPosition.value >= _duration.value - 800L)) {
            replay()
        } else if (isPlaying.value) {
            pause()
        } else {
            play()
        }
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceIn(0L, _duration.value.coerceAtLeast(0L))
        getPlayer().seekTo(target)
        _currentPosition.value = target
        saveCurrentProgress()
    }

    fun seekBy(deltaMs: Long) {
        val newPos = (_currentPosition.value + deltaMs).coerceIn(0L, _duration.value.coerceAtLeast(0L))
        seekTo(newPos)
    }

    fun nextTrack() {
        val player = getPlayer()
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            val nextIndex = player.currentMediaItemIndex
            _playlist.value.getOrNull(nextIndex)?.let { _currentMediaItem.value = it }
        }
    }

    fun previousTrack() {
        val player = getPlayer()
        if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
            val prevIndex = player.currentMediaItemIndex
            _playlist.value.getOrNull(prevIndex)?.let { _currentMediaItem.value = it }
        } else {
            seekTo(0L)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clampedSpeed = speed.coerceIn(0.25f, 3.0f)
        _playbackSpeed.value = clampedSpeed
        getPlayer().playbackParameters = PlaybackParameters(clampedSpeed)
    }

    fun setAspectRatioMode(mode: AspectRatioMode) {
        _aspectRatioMode.value = mode
    }

    fun toggleRepeatMode() {
        val player = getPlayer()
        val next = when (_repeatMode.value) {
            PlayerRepeatMode.OFF -> {
                player.repeatMode = Player.REPEAT_MODE_ALL
                PlayerRepeatMode.ALL
            }
            PlayerRepeatMode.ALL -> {
                player.repeatMode = Player.REPEAT_MODE_ONE
                PlayerRepeatMode.ONE
            }
            PlayerRepeatMode.ONE -> {
                player.repeatMode = Player.REPEAT_MODE_OFF
                PlayerRepeatMode.OFF
            }
        }
        _repeatMode.value = next
    }

    fun toggleShuffle() {
        val player = getPlayer()
        val next = !_isShuffleEnabled.value
        player.shuffleModeEnabled = next
        _isShuffleEnabled.value = next
    }

    fun toggleMute() {
        val player = getPlayer()
        val currentlyMuted = _isMuted.value
        if (currentlyMuted) {
            player.volume = 1f
            _isMuted.value = false
        } else {
            player.volume = 0f
            _isMuted.value = true
        }
    }

    fun retry() {
        _errorMessage.value = null
        getPlayer().prepare()
        getPlayer().play()
    }

    private fun startProgressTracking() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                exoPlayer?.let { player ->
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    _currentPosition.value = pos
                    _bufferedPosition.value = player.bufferedPosition.coerceAtLeast(0L)
                    _duration.value = player.duration.coerceAtLeast(0L)

                    // A-B Repeat Loop Check: Loop back smoothly to A when B is reached
                    val a = _abRepeatPointA.value
                    val b = _abRepeatPointB.value
                    if (_isAbRepeatActive.value && a != null && b != null && b > a) {
                        if (pos >= b) {
                            player.seekTo(a)
                        }
                    }
                }
                delay(100L)
            }
        }
    }

    // Volume Booster (up to 200%)
    fun setVolumeBoost(boostPercent: Int) {
        val clamped = boostPercent.coerceIn(0, 100)
        _volumeBoostPercent.value = clamped
        applyVolumeBoost(clamped)
    }

    private fun applyVolumeBoost(boostPercent: Int = _volumeBoostPercent.value) {
        try {
            val player = exoPlayer ?: return
            val sessionId = player.audioSessionId
            if (sessionId <= 0) return

            if (loudnessEnhancer == null || currentAudioSessionId != sessionId) {
                try {
                    loudnessEnhancer?.release()
                } catch (_: Exception) {}
                loudnessEnhancer = LoudnessEnhancer(sessionId)
                currentAudioSessionId = sessionId
            }
            if (boostPercent > 0) {
                // Scale 1..100 boost% -> 100mB .. 2000mB (+20 dB boost)
                val targetGainMb = (boostPercent * 20).coerceIn(0, 2500)
                loudnessEnhancer?.setTargetGain(targetGainMb)
                loudnessEnhancer?.enabled = true
            } else {
                loudnessEnhancer?.enabled = false
            }
        } catch (e: Exception) {
            android.util.Log.w("PlayerManager", "LoudnessEnhancer error: ${e.message}")
        }
    }

    // A-B Repeat Loop Methods
    fun setAbRepeatPointA(posMs: Long? = null) {
        val target = posMs ?: (exoPlayer?.currentPosition ?: 0L).coerceAtLeast(0L)
        _abRepeatPointA.value = target
        val currentB = _abRepeatPointB.value
        if (currentB != null && currentB <= target) {
            _abRepeatPointB.value = null
            _isAbRepeatActive.value = false
        } else if (currentB != null) {
            _isAbRepeatActive.value = true
        }
    }

    fun setAbRepeatPointB(posMs: Long? = null) {
        val target = posMs ?: (exoPlayer?.currentPosition ?: 0L).coerceAtLeast(0L)
        val currentA = _abRepeatPointA.value ?: 0L
        val effectiveB = if (target > currentA) target else currentA + 1000L
        _abRepeatPointA.value = currentA
        _abRepeatPointB.value = effectiveB
        _isAbRepeatActive.value = true
    }

    fun toggleAbRepeatStep() {
        val a = _abRepeatPointA.value
        val b = _abRepeatPointB.value
        if (a == null) {
            setAbRepeatPointA()
        } else if (b == null) {
            setAbRepeatPointB()
        } else {
            clearAbRepeat()
        }
    }

    fun clearAbRepeat() {
        _abRepeatPointA.value = null
        _abRepeatPointB.value = null
        _isAbRepeatActive.value = false
    }

    fun toggleAbRepeatActive() {
        if (_abRepeatPointA.value != null && _abRepeatPointB.value != null) {
            _isAbRepeatActive.value = !_isAbRepeatActive.value
        }
    }

    private fun stopProgressTracking() {
        progressJob?.cancel()
        exoPlayer?.let { player ->
            _currentPosition.value = player.currentPosition.coerceAtLeast(0L)
            _bufferedPosition.value = player.bufferedPosition.coerceAtLeast(0L)
        }
    }

    private fun saveCurrentProgress() {
        _currentMediaItem.value?.let { item ->
            val pos = exoPlayer?.currentPosition ?: 0L
            val dur = exoPlayer?.duration ?: 0L
            onPositionUpdateListener?.invoke(item.id, pos, dur)
        }
    }

    /**
     * Extracts and populates selectable video, audio, and subtitle tracks from Media3.
     */
    private fun updateAvailableTracks(tracks: Tracks) {
        val vTracks = mutableListOf<MediaTrack>()
        val aTracks = mutableListOf<MediaTrack>()
        val sTracks = mutableListOf<MediaTrack>()

        for ((groupIndex, group) in tracks.groups.withIndex()) {
            val trackType = group.type
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                val isSelected = group.isTrackSelected(trackIndex)
                val lang = format.language
                val isArabic = java.util.Locale.getDefault().language.startsWith("ar")
                val fallbackTrackName = when (trackType) {
                    C.TRACK_TYPE_AUDIO -> if (isArabic) "المسار الصوتي ${trackIndex + 1}" else "Audio Track ${trackIndex + 1}"
                    C.TRACK_TYPE_TEXT -> if (isArabic) "ملف ترجمة ${trackIndex + 1}" else "Subtitle ${trackIndex + 1}"
                    C.TRACK_TYPE_VIDEO -> if (format.width > 0) "${format.width}x${format.height}" else if (isArabic) "فيديو ${trackIndex + 1}" else "Video ${trackIndex + 1}"
                    else -> if (isArabic) "مسار ${trackIndex + 1}" else "Track ${trackIndex + 1}"
                }
                var trackName = format.label ?: format.language?.uppercase() ?: fallbackTrackName
                if (isArabic) {
                    trackName = trackName
                        .replace("audio track", "المسار الصوتي", ignoreCase = true)
                        .replace("audiotrack", "المسار الصوتي", ignoreCase = true)
                        .replace("audio", "صوت", ignoreCase = true)
                        .replace("track", "مسار", ignoreCase = true)
                }

                val mediaTrack = MediaTrack(
                    id = format.id ?: "${groupIndex}_$trackIndex",
                    name = trackName,
                    language = lang,
                    isSelected = isSelected,
                    groupIndex = groupIndex,
                    trackIndex = trackIndex
                )

                when (trackType) {
                    C.TRACK_TYPE_VIDEO -> vTracks.add(mediaTrack)
                    C.TRACK_TYPE_AUDIO -> aTracks.add(mediaTrack)
                    C.TRACK_TYPE_TEXT -> sTracks.add(mediaTrack)
                }
            }
        }

        _videoTracks.value = vTracks
        _audioTracks.value = aTracks
        _subtitleTracks.value = sTracks
    }

    fun selectTrack(track: MediaTrack) {
        val player = getPlayer()
        val currentTracks = player.currentTracks
        if (track.groupIndex < currentTracks.groups.size) {
            val group = currentTracks.groups[track.groupIndex]
            val override = TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex)
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setOverrideForType(override)
                .build()
        }
    }

    fun disableSubtitleTrack() {
        val player = getPlayer()
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    fun enableSubtitleTrack() {
        val player = getPlayer()
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
    }

    /**
     * Adds external subtitle (e.g. from user SAF file picker) to currently playing media.
     */
    fun addExternalSubtitle(uri: Uri, mimeType: String = MimeTypes.APPLICATION_SUBRIP, label: String = "External Subtitle") {
        val currentItem = _currentMediaItem.value ?: return
        val currentPos = exoPlayer?.currentPosition ?: 0L

        val subtitleConfig = MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mimeType)
            .setLanguage("und")
            .setLabel(label)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()

        val newMediaItem = MediaItem.Builder()
            .setUri(currentItem.uri)
            .setMediaId(currentItem.id)
            .setSubtitleConfigurations(listOf(subtitleConfig))
            .build()

        getPlayer().setMediaItem(newMediaItem, currentPos)
        getPlayer().prepare()
        getPlayer().play()
    }

    fun release() {
        saveCurrentProgress()
        progressJob?.cancel()
        try {
            loudnessEnhancer?.enabled = false
            loudnessEnhancer?.release()
            loudnessEnhancer = null
        } catch (_: Exception) {}
        mediaSession?.release()
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
    }
}
