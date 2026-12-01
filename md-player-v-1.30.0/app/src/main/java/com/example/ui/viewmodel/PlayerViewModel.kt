package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.view.Window
import android.view.WindowManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.AspectRatioMode
import com.example.data.model.MediaItemEntity
import com.example.data.model.MediaTrack
import com.example.data.model.PlayerRepeatMode
import com.example.data.repository.MediaRepository
import com.example.playback.PlayerManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    val playerManager = PlayerManager.getInstance(application)
    private val repository = MediaRepository(application)
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    // Player state forwards
    val isPlaying = playerManager.isPlaying
    val playbackState = playerManager.playbackState
    val currentPosition = playerManager.currentPosition
    val duration = playerManager.duration
    val bufferedPosition = playerManager.bufferedPosition
    val currentMediaItem = playerManager.currentMediaItem
    val playlist = playerManager.playlist
    val playbackSpeed = playerManager.playbackSpeed
    val aspectRatioMode = playerManager.aspectRatioMode
    val repeatMode = playerManager.repeatMode
    val isShuffleEnabled = playerManager.isShuffleEnabled
    val videoTracks = playerManager.videoTracks
    val audioTracks = playerManager.audioTracks
    val subtitleTracks = playerManager.subtitleTracks
    val errorMessage = playerManager.errorMessage
    val isMuted = playerManager.isMuted
    val volumeBoostPercent = playerManager.volumeBoostPercent
    val abRepeatPointA = playerManager.abRepeatPointA
    val abRepeatPointB = playerManager.abRepeatPointB
    val isAbRepeatActive = playerManager.isAbRepeatActive

    // Screenshot feedback trigger
    private val _screenshotEvent = MutableStateFlow(false)
    val screenshotEvent: StateFlow<Boolean> = _screenshotEvent.asStateFlow()

    // UI overlays & gestures
    private val _areControlsVisible = MutableStateFlow(true)
    val areControlsVisible: StateFlow<Boolean> = _areControlsVisible.asStateFlow()

    private val _isControlsLocked = MutableStateFlow(false)
    val isControlsLocked: StateFlow<Boolean> = _isControlsLocked.asStateFlow()

    private val _volumeGesturePercent = MutableStateFlow<Int?>(null)
    val volumeGesturePercent: StateFlow<Int?> = _volumeGesturePercent.asStateFlow()

    private val _brightnessGesturePercent = MutableStateFlow<Int?>(null)
    val brightnessGesturePercent: StateFlow<Int?> = _brightnessGesturePercent.asStateFlow()

    private val _currentBrightnessFloat = MutableStateFlow(0.5f)
    val currentBrightnessFloat: StateFlow<Float> = _currentBrightnessFloat.asStateFlow()

    private var volumeAccumulator: Float = -1f
    private var brightnessAccumulator: Float = -1f

    private val _seekGestureDeltaMs = MutableStateFlow<Long?>(null)
    val seekGestureDeltaMs: StateFlow<Long?> = _seekGestureDeltaMs.asStateFlow()

    // Resume prompt state (e.g. "Resume from 04:12?")
    private val _resumePromptPosition = MutableStateFlow<Long?>(null)
    val resumePromptPosition: StateFlow<Long?> = _resumePromptPosition.asStateFlow()

    private var autoHideControlsJob: Job? = null
    private var hideGestureIndicatorJob: Job? = null

    init {
        playerManager.onPositionUpdateListener = { mediaId, pos, dur ->
            viewModelScope.launch {
                repository.saveProgress(mediaId, pos, dur)
            }
        }
        scheduleControlsAutoHide()
    }

    fun playMediaWithResumeCheck(item: MediaItemEntity) {
        viewModelScope.launch {
            val savedProgress = repository.getProgressForMedia(item.id)
            if (savedProgress != null && savedProgress.positionMs > 2000L && savedProgress.positionMs < (savedProgress.durationMs - 5000L)) {
                _resumePromptPosition.value = savedProgress.positionMs
                playerManager.playMedia(item, 0L)
            } else {
                _resumePromptPosition.value = null
                playerManager.playMedia(item, 0L)
            }
        }
    }

    fun resumeFromSavedPosition() {
        val resumePos = _resumePromptPosition.value ?: return
        playerManager.seekTo(resumePos)
        _resumePromptPosition.value = null
    }

    fun restartFromBeginning() {
        playerManager.seekTo(0L)
        _resumePromptPosition.value = null
    }

    fun dismissResumePrompt() {
        _resumePromptPosition.value = null
    }

    fun stopAndDismiss() {
        playerManager.stop()
        _resumePromptPosition.value = null
    }

    fun toggleControlsVisibility() {
        _areControlsVisible.value = !_areControlsVisible.value
        if (_areControlsVisible.value) {
            scheduleControlsAutoHide()
        }
    }

    fun showControls() {
        _areControlsVisible.value = true
        scheduleControlsAutoHide()
    }

    fun toggleLockControls() {
        _isControlsLocked.value = !_isControlsLocked.value
        _areControlsVisible.value = true
        scheduleControlsAutoHide()
    }

    private fun scheduleControlsAutoHide() {
        autoHideControlsJob?.cancel()
        autoHideControlsJob = viewModelScope.launch {
            delay(5000L)
            if (playerManager.isPlaying.value) {
                _areControlsVisible.value = false
            }
        }
    }

    // Gesture Handlers
    fun onVolumeGesture(deltaNormalized: Float) {
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val currentBoost = playerManager.volumeBoostPercent.value

        if (volumeAccumulator < 0f) {
            volumeAccumulator = if (currentBoost > 0) {
                maxVolume.toFloat() + (currentBoost / 100f) * maxVolume.toFloat()
            } else {
                currentVolume.toFloat()
            }
        }
        val maxScale = maxVolume.toFloat() * 2f // Up to 200%
        volumeAccumulator = (volumeAccumulator + deltaNormalized * maxVolume * 1.5f).coerceIn(0f, maxScale)

        if (volumeAccumulator <= maxVolume.toFloat()) {
            val targetVolume = volumeAccumulator.toInt().coerceIn(0, maxVolume)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
            playerManager.setVolumeBoost(0)
            val percent = if (maxVolume > 0) {
                ((volumeAccumulator / maxVolume.toFloat()) * 100f).toInt().coerceIn(0, 100)
            } else 0
            _volumeGesturePercent.value = percent
        } else {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVolume, 0)
            val boostRatio = (volumeAccumulator - maxVolume.toFloat()) / maxVolume.toFloat()
            val boostPercent = (boostRatio * 100f).toInt().coerceIn(1, 100)
            playerManager.setVolumeBoost(boostPercent)
            _volumeGesturePercent.value = 100 + boostPercent
        }
        triggerIndicatorDismiss()
    }

    fun onBrightnessGesture(window: Window?, deltaNormalized: Float) {
        window?.let {
            val layoutParams = it.attributes
            var currentBrightness = layoutParams.screenBrightness
            if (currentBrightness < 0f) {
                currentBrightness = _currentBrightnessFloat.value
            }
            if (brightnessAccumulator < 0f) {
                brightnessAccumulator = currentBrightness
            }
            // Smooth, balanced high-response gesture factor (1.35x)
            brightnessAccumulator = (brightnessAccumulator + deltaNormalized * 1.35f).coerceIn(0.01f, 1.0f)
            layoutParams.screenBrightness = brightnessAccumulator
            it.attributes = layoutParams

            val percent = (brightnessAccumulator * 100f).toInt().coerceIn(1, 100)
            _brightnessGesturePercent.value = percent
            _currentBrightnessFloat.value = brightnessAccumulator
            triggerIndicatorDismiss()
        }
    }

    fun setBrightness(window: Window?, floatValue: Float) {
        window?.let {
            val layoutParams = it.attributes
            val clamped = floatValue.coerceIn(0.01f, 1.0f)
            brightnessAccumulator = clamped
            layoutParams.screenBrightness = clamped
            it.attributes = layoutParams

            val percent = (clamped * 100f).toInt().coerceIn(1, 100)
            _brightnessGesturePercent.value = percent
            _currentBrightnessFloat.value = clamped
            triggerIndicatorDismiss()
        }
    }

    fun onGestureEnded() {
        volumeAccumulator = -1f
        brightnessAccumulator = -1f
    }

    fun onSeekGestureDelta(deltaMs: Long) {
        _seekGestureDeltaMs.value = deltaMs
    }

    fun onSeekGestureCommit(deltaMs: Long) {
        playerManager.seekBy(deltaMs)
        _seekGestureDeltaMs.value = null
        scheduleControlsAutoHide()
    }

    private fun triggerIndicatorDismiss() {
        hideGestureIndicatorJob?.cancel()
        hideGestureIndicatorJob = viewModelScope.launch {
            delay(1200L)
            _volumeGesturePercent.value = null
            _brightnessGesturePercent.value = null
        }
    }

    fun selectTrack(track: MediaTrack) {
        playerManager.selectTrack(track)
    }

    fun disableSubtitles() {
        playerManager.disableSubtitleTrack()
    }

    fun enableSubtitles() {
        playerManager.enableSubtitleTrack()
    }

    fun addExternalSubtitle(uri: Uri, label: String = "External Subtitle") {
        playerManager.addExternalSubtitle(uri, label = label)
    }

    fun setAspectRatio(mode: AspectRatioMode) {
        playerManager.setAspectRatioMode(mode)
    }

    fun setAspectRatioMode(mode: AspectRatioMode) {
        playerManager.setAspectRatioMode(mode)
    }

    fun setSpeed(speed: Float) {
        playerManager.setPlaybackSpeed(speed)
    }

    fun play() = playerManager.play()
    fun pause() = playerManager.pause()
    fun replay() {
        playerManager.replay()
        _areControlsVisible.value = true
        scheduleControlsAutoHide()
    }
    fun togglePlayPause() = playerManager.togglePlayPause()
    fun seekTo(positionMs: Long) = playerManager.seekTo(positionMs)
    fun seekBy(deltaMs: Long) = playerManager.seekBy(deltaMs)
    fun nextTrack() = playerManager.nextTrack()
    fun previousTrack() = playerManager.previousTrack()
    fun toggleRepeat() = playerManager.toggleRepeatMode()
    fun toggleShuffle() = playerManager.toggleShuffle()
    fun toggleMute() = playerManager.toggleMute()

    // Volume Boost (up to 200%)
    fun setVolumeBoost(boostPercent: Int) = playerManager.setVolumeBoost(boostPercent)

    // A-B Repeat Loop
    fun setAbRepeatPointA(posMs: Long? = null) = playerManager.setAbRepeatPointA(posMs)
    fun setAbRepeatPointB(posMs: Long? = null) = playerManager.setAbRepeatPointB(posMs)
    fun toggleAbRepeatStep() = playerManager.toggleAbRepeatStep()
    fun clearAbRepeat() = playerManager.clearAbRepeat()
    fun toggleAbRepeatActive() = playerManager.toggleAbRepeatActive()

    fun triggerScreenshot() {
        viewModelScope.launch {
            _screenshotEvent.value = true
            delay(1500L)
            _screenshotEvent.value = false
        }
    }

    fun retry() = playerManager.retry()

    fun importAndRecoverCurrentMedia(onComplete: (Boolean) -> Unit = {}) {
        val current = currentMediaItem.value ?: return
        viewModelScope.launch {
            try {
                val uri = Uri.parse(current.uriString)
                val newItem = repository.addExternalMedia(
                    uri = uri,
                    title = current.title,
                    isVideo = current.isVideo,
                    mimeType = current.mimeType
                )
                playerManager.playMedia(newItem, 0L)
                onComplete(true)
            } catch (_: Exception) {
                onComplete(false)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        playerManager.release()
    }
}
