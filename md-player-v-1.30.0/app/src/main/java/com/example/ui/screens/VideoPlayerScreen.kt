@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.media3.common.util.UnstableApi::class
)

package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeUp
import com.example.ui.util.ShareUtils
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.AspectRatioMode
import com.example.data.model.MediaItemEntity
import com.example.data.model.PlayerRepeatMode
import com.example.ui.components.InAppWebPlayer
import com.example.ui.components.MediaInfoBottomSheet
import com.example.ui.components.TracksSelectorBottomSheet
import com.example.ui.util.FormatUtils
import com.example.ui.util.WebVideoUtils
import com.example.ui.viewmodel.PlayerViewModel

private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
fun VideoPlayerScreen(
    playerViewModel: PlayerViewModel,
    allVideos: List<MediaItemEntity> = emptyList(),
    isInPipMode: Boolean = false,
    onBackClick: () -> Unit,
    onEnterPip: () -> Unit,
    onSwitchToAudioMode: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    val isPlaying by playerViewModel.isPlaying.collectAsStateWithLifecycle()
    val playbackState by playerViewModel.playbackState.collectAsStateWithLifecycle()
    val currentPosition by playerViewModel.currentPosition.collectAsStateWithLifecycle()
    val duration by playerViewModel.duration.collectAsStateWithLifecycle()
    val currentMedia by playerViewModel.currentMediaItem.collectAsStateWithLifecycle()
    val playbackSpeed by playerViewModel.playbackSpeed.collectAsStateWithLifecycle()
    val aspectRatioMode by playerViewModel.aspectRatioMode.collectAsStateWithLifecycle()
    val areControlsVisible by playerViewModel.areControlsVisible.collectAsStateWithLifecycle()
    val isControlsLocked by playerViewModel.isControlsLocked.collectAsStateWithLifecycle()
    val isMuted by playerViewModel.isMuted.collectAsStateWithLifecycle()
    val screenshotEvent by playerViewModel.screenshotEvent.collectAsStateWithLifecycle()

    val volumePercent by playerViewModel.volumeGesturePercent.collectAsStateWithLifecycle()
    val brightnessPercent by playerViewModel.brightnessGesturePercent.collectAsStateWithLifecycle()
    val currentBrightnessFloat by playerViewModel.currentBrightnessFloat.collectAsStateWithLifecycle()
    val seekDeltaMs by playerViewModel.seekGestureDeltaMs.collectAsStateWithLifecycle()
    val resumePromptPos by playerViewModel.resumePromptPosition.collectAsStateWithLifecycle()
    val errorMessage by playerViewModel.errorMessage.collectAsStateWithLifecycle()

    val subtitleTracks by playerViewModel.subtitleTracks.collectAsStateWithLifecycle()
    val audioTracks by playerViewModel.audioTracks.collectAsStateWithLifecycle()
    val videoTracks by playerViewModel.videoTracks.collectAsStateWithLifecycle()

    val volumeBoostPercent by playerViewModel.volumeBoostPercent.collectAsStateWithLifecycle()
    val abRepeatPointA by playerViewModel.abRepeatPointA.collectAsStateWithLifecycle()
    val abRepeatPointB by playerViewModel.abRepeatPointB.collectAsStateWithLifecycle()
    val isAbRepeatActive by playerViewModel.isAbRepeatActive.collectAsStateWithLifecycle()
    var showVolumeBoostDialog by remember { mutableStateOf(false) }
    var abRepeatHudText by remember { mutableStateOf<String?>(null) }

    val isEnded = playbackState == Player.STATE_ENDED || (duration > 0 && currentPosition >= duration - 800L)

    val configuration = LocalConfiguration.current
    val isFullscreen = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Dialog sheets
    var showTracksSheet by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showPlaylistQueueSheet by remember { mutableStateOf(false) }
    var showFileInfoSheet by remember { mutableStateOf(false) }

    var forceWebPlayer by remember(currentMedia?.id) { mutableStateOf(false) }
    val isWebVideo = remember(currentMedia?.uriString) {
        WebVideoUtils.isWebPageUrl(currentMedia?.uriString)
    }

    // External Subtitle Picker SAF launcher
    val subtitleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            playerViewModel.addExternalSubtitle(it, label = it.lastPathSegment ?: "External Subtitle")
        }
    }

    var rotationHudText by remember { mutableStateOf<String?>(null) }
    var aspectRatioHudText by remember { mutableStateOf<String?>(null) }
    var repeatHudText by remember { mutableStateOf<String?>(null) }
    val repeatMode by playerViewModel.repeatMode.collectAsStateWithLifecycle()

    LaunchedEffect(rotationHudText) {
        if (rotationHudText != null) {
            delay(1500L)
            rotationHudText = null
        }
    }

    LaunchedEffect(aspectRatioHudText) {
        if (aspectRatioHudText != null) {
            delay(1500L)
            aspectRatioHudText = null
        }
    }

    LaunchedEffect(repeatHudText) {
        if (repeatHudText != null) {
            delay(1500L)
            repeatHudText = null
        }
    }

    LaunchedEffect(abRepeatHudText) {
        if (abRepeatHudText != null) {
            delay(1500L)
            abRepeatHudText = null
        }
    }

    // Keep screen on while playing video and enable full 360° sensor orientation
    DisposableEffect(Unit) {
        val window = activity?.window
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    // Back handler
    BackHandler {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onBackClick()
    }

    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptic = LocalHapticFeedback.current

    // In-Player Quick Gestures State: Pinch-to-Zoom (up to 400%) & 2X Speed on Hold
    var zoomScale by remember { mutableFloatStateOf(1.0f) }
    var panOffsetX by remember { mutableFloatStateOf(0f) }
    var panOffsetY by remember { mutableFloatStateOf(0f) }
    var isPinching by remember { mutableStateOf(false) }

    var isSpeedBoostActive by remember { mutableStateOf(false) }
    var originalPlaybackSpeed by remember { mutableFloatStateOf(1.0f) }

    // Reset zoom and speed boost when active media changes
    LaunchedEffect(currentMedia?.uriString) {
        zoomScale = 1.0f
        panOffsetX = 0f
        panOffsetY = 0f
        isSpeedBoostActive = false
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("video_player_screen")
    ) {
        val screenWidthPx = constraints.maxWidth.toFloat()
        val screenHeightPx = constraints.maxHeight.toFloat()

        // Dynamic ambient video frame background extracted from playing video content
        if (!currentMedia?.uriString.isNullOrEmpty()) {
            val videoUri = currentMedia?.uriString ?: ""
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(videoUri)
                    .decoderFactory(VideoFrameDecoder.Factory())
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(36.dp)
                    .alpha(0.55f)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.5f),
                                Color.Black.copy(alpha = 0.2f),
                                Color.Black.copy(alpha = 0.65f)
                            )
                        )
                    )
            )
        }

        // 1. Video Surface Container with Hardware-Accelerated Pinch-to-Zoom & Pan (up to 400%)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = panOffsetX
                    translationY = panOffsetY
                }
        ) {
            if (isWebVideo || forceWebPlayer) {
                InAppWebPlayer(
                    url = currentMedia?.uriString ?: "",
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            player = playerViewModel.playerManager.getPlayer()
                            resizeMode = when (aspectRatioMode) {
                                AspectRatioMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                AspectRatioMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                AspectRatioMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                AspectRatioMode.FIXED_16_9 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                                AspectRatioMode.FIXED_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
                            }
                        }
                    },
                    update = { playerView ->
                        playerView.player = playerViewModel.playerManager.getPlayer()
                        playerView.resizeMode = when (aspectRatioMode) {
                            AspectRatioMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                            AspectRatioMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                            AspectRatioMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            AspectRatioMode.FIXED_16_9 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                            AspectRatioMode.FIXED_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
                        }
                    }
                )
            }
        }

        // Powerful Balanced Dynamic Video Surface Luminance Overlay
        val activeBrightness = currentBrightnessFloat
        if (activeBrightness < 0.5f) {
            // Smooth OLED/Night dimming overlay when below 50%
            val dimAlpha = ((0.5f - activeBrightness) * 1.5f).coerceIn(0f, 0.78f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha))
            )
        } else if (activeBrightness > 0.5f) {
            // Vivid contrast & brightness boost overlay when above 50%
            val boostAlpha = ((activeBrightness - 0.5f) * 0.28f).coerceIn(0f, 0.14f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = boostAlpha))
            )
        }

        // =========================================================================
        // PIP MODE: Show ONLY a solitary clean expand button (زر تكبير)
        // =========================================================================
        if (isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable {
                        activity?.let { act ->
                            val intent = android.content.Intent(act, com.example.MainActivity::class.java).apply {
                                flags = android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            }
                            act.startActivity(intent)
                        }
                    }
            ) {
                IconButton(
                    onClick = {
                        activity?.let { act ->
                            val intent = android.content.Intent(act, com.example.MainActivity::class.java).apply {
                                flags = android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            }
                            act.startActivity(intent)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.7f))
                        .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                        .testTag("pip_expand_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenInFull,
                        contentDescription = stringResource(R.string.player_pip_expand),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        } else {
            // =====================================================================
            // FULL PLAYER MODE: Gestures, Controls, Overlays with Safe Insets
            // =====================================================================

            // Double Tap Seek State
            var leftDoubleTapSec by remember { mutableIntStateOf(0) }
            var rightDoubleTapSec by remember { mutableIntStateOf(0) }
            var showLeftDoubleTap by remember { mutableStateOf(false) }
            var showRightDoubleTap by remember { mutableStateOf(false) }

            LaunchedEffect(leftDoubleTapSec) {
                if (leftDoubleTapSec > 0) {
                    showLeftDoubleTap = true
                    delay(750L)
                    showLeftDoubleTap = false
                    leftDoubleTapSec = 0
                }
            }

            LaunchedEffect(rightDoubleTapSec) {
                if (rightDoubleTapSec > 0) {
                    showRightDoubleTap = true
                    delay(750L)
                    showRightDoubleTap = false
                    rightDoubleTapSec = 0
                }
            }

            // Slider Dragging State
            var isDraggingSlider by remember { mutableStateOf(false) }
            var draggingSliderPos by remember { mutableFloatStateOf(0f) }

            // 2. Gesture Detector Layer
            var dragAccumulatorX by remember { mutableFloatStateOf(0f) }
            var isHorizontalSeekDrag by remember { mutableStateOf(false) }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // 2a. Two-finger Pinch to Zoom & Pan Detector (up to 400%)
                    .pointerInput(isControlsLocked) {
                        if (isControlsLocked) return@pointerInput
                        awaitEachGesture {
                            do {
                                val event = awaitPointerEvent()
                                val pressedPointers = event.changes.filter { it.pressed }
                                if (pressedPointers.size >= 2) {
                                    isPinching = true
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()

                                    val newScale = (zoomScale * zoomChange).coerceIn(1.0f, 4.0f)
                                    val maxPanX = (screenWidthPx * (newScale - 1f)) / 2f
                                    val maxPanY = (screenHeightPx * (newScale - 1f)) / 2f

                                    zoomScale = newScale
                                    if (newScale > 1.05f) {
                                        panOffsetX = (panOffsetX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                        panOffsetY = (panOffsetY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                    } else {
                                        panOffsetX = 0f
                                        panOffsetY = 0f
                                    }
                                    event.changes.forEach { it.consume() }
                                } else {
                                    if (isPinching) {
                                        isPinching = false
                                        if (zoomScale <= 1.05f) {
                                            zoomScale = 1.0f
                                            panOffsetX = 0f
                                            panOffsetY = 0f
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            isPinching = false
                            if (zoomScale <= 1.05f) {
                                zoomScale = 1.0f
                                panOffsetX = 0f
                                panOffsetY = 0f
                            }
                        }
                    }
                    // 2b. Tap, Double-Tap & Hold to 2X Speed Detector (like YouTube)
                    .pointerInput(isControlsLocked, isPlaying, zoomScale) {
                        detectTapGestures(
                            onPress = {
                                if (isControlsLocked || !isPlaying) return@detectTapGestures
                                val currentSpeed = playerViewModel.playbackSpeed.value
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (isSpeedBoostActive) {
                                        isSpeedBoostActive = false
                                        playerViewModel.setSpeed(originalPlaybackSpeed)
                                    }
                                }
                            },
                            onLongPress = {
                                if (!isControlsLocked && isPlaying) {
                                    originalPlaybackSpeed = playerViewModel.playbackSpeed.value
                                    isSpeedBoostActive = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    playerViewModel.setSpeed(2.0f)
                                }
                            },
                            onTap = {
                                if (!isSpeedBoostActive) {
                                    playerViewModel.toggleControlsVisibility()
                                }
                            },
                            onDoubleTap = { offset ->
                                if (!isControlsLocked) {
                                    if (zoomScale > 1.05f) {
                                        // Double tap resets zoom smoothly back to 100%
                                        zoomScale = 1.0f
                                        panOffsetX = 0f
                                        panOffsetY = 0f
                                    } else {
                                        val tapIsEndSide = if (isRtl) (offset.x < screenWidthPx * 0.45f) else (offset.x > screenWidthPx * 0.55f)
                                        val tapIsStartSide = if (isRtl) (offset.x > screenWidthPx * 0.55f) else (offset.x < screenWidthPx * 0.45f)

                                        if (tapIsEndSide) {
                                            // Fast Forward 10s (towards end of video)
                                            if (isRtl) {
                                                leftDoubleTapSec += 10
                                                showRightDoubleTap = false
                                                rightDoubleTapSec = 0
                                            } else {
                                                rightDoubleTapSec += 10
                                                showLeftDoubleTap = false
                                                leftDoubleTapSec = 0
                                            }
                                            playerViewModel.seekBy(10000L)
                                        } else if (tapIsStartSide) {
                                            // Rewind 10s (towards start of video)
                                            if (isRtl) {
                                                rightDoubleTapSec += 10
                                                showLeftDoubleTap = false
                                                leftDoubleTapSec = 0
                                            } else {
                                                leftDoubleTapSec += 10
                                                showRightDoubleTap = false
                                                rightDoubleTapSec = 0
                                            }
                                            playerViewModel.seekBy(-10000L)
                                        } else {
                                            playerViewModel.togglePlayPause()
                                        }
                                    }
                                }
                            }
                        )
                    }
                    // 2c. Drag Gestures (Brightness, Volume, Horizontal Seek, Pan when zoomed)
                    .pointerInput(isControlsLocked, zoomScale) {
                        if (isControlsLocked) return@pointerInput
                        detectDragGestures(
                            onDragStart = {
                                dragAccumulatorX = 0f
                                isHorizontalSeekDrag = false
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                if (zoomScale > 1.15f) {
                                    // When zoomed in, 1-finger dragging pans across zoomed details effortlessly
                                    val maxPanX = (screenWidthPx * (zoomScale - 1f)) / 2f
                                    val maxPanY = (screenHeightPx * (zoomScale - 1f)) / 2f
                                    panOffsetX = (panOffsetX + dragAmount.x).coerceIn(-maxPanX, maxPanX)
                                    panOffsetY = (panOffsetY + dragAmount.y).coerceIn(-maxPanY, maxPanY)
                                } else {
                                    val absX = kotlin.math.abs(dragAmount.x)
                                    val absY = kotlin.math.abs(dragAmount.y)

                                    if (!isHorizontalSeekDrag && absX > absY * 1.5f && absX > 10f) {
                                        isHorizontalSeekDrag = true
                                    }

                                    if (isHorizontalSeekDrag) {
                                        val effectiveDragX = if (isRtl) -dragAmount.x else dragAmount.x
                                        dragAccumulatorX += effectiveDragX
                                        val seekDelta = (dragAccumulatorX * 150).toLong()
                                        playerViewModel.onSeekGestureDelta(seekDelta)
                                    } else {
                                        val touchX = change.position.x
                                        val deltaNormalized = -dragAmount.y / (screenHeightPx * 0.75f)

                                        if (touchX < screenWidthPx / 2f) {
                                            // Left side: Brightness
                                            playerViewModel.onBrightnessGesture(activity?.window, deltaNormalized)
                                        } else {
                                            // Right side: Volume
                                            playerViewModel.onVolumeGesture(deltaNormalized)
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (isHorizontalSeekDrag && seekDeltaMs != null) {
                                    playerViewModel.onSeekGestureCommit(seekDeltaMs ?: 0L)
                                }
                                playerViewModel.onGestureEnded()
                                dragAccumulatorX = 0f
                                isHorizontalSeekDrag = false
                            },
                            onDragCancel = {
                                playerViewModel.onGestureEnded()
                                dragAccumulatorX = 0f
                                isHorizontalSeekDrag = false
                            }
                        )
                    }
            )

            // 3. Gesture HUD Feedback Overlays (Vertical Volume/Brightness Bars & Seek & Double Tap & 2X & Zoom)
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                // 2X Speed Boost HUD (YouTube Style Pill at Top Center)
                AnimatedVisibility(
                    visible = isSpeedBoostActive,
                    enter = fadeIn(tween(150)) + slideInVertically(initialOffsetY = { -it / 2 }),
                    exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { -it / 2 }),
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .align(Alignment.TopCenter)
                        .padding(top = 18.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(24.dp),
                        border = androidx.compose.foundation.BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)),
                        shadowElevation = 8.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FastForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "2X",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = stringResource(R.string.player_speed_2x_hold),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // Pinch-to-Zoom Percentage HUD with 1-Tap Reset Button (up to 400%)
                AnimatedVisibility(
                    visible = (zoomScale > 1.05f || isPinching) && !isSpeedBoostActive,
                    enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.9f),
                    exit = fadeOut(tween(200)),
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .align(Alignment.TopCenter)
                        .padding(top = 18.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(24.dp),
                        border = androidx.compose.foundation.BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                        shadowElevation = 8.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInFull,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.player_zoom_percent, (zoomScale * 100).roundToInt()),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            // 1-Tap Reset Button to 100%
                            Surface(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        zoomScale = 1.0f
                                        panOffsetX = 0f
                                        panOffsetY = 0f
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "100%",
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.player_zoom_reset),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                // Brightness bar overlay (Left side of screen)
                brightnessPercent?.let { bright ->
                    VerticalGestureHud(
                        icon = Icons.Default.BrightnessMedium,
                        percent = bright,
                        label = "الإضاءة",
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                            .align(Alignment.CenterStart)
                            .padding(start = 28.dp)
                    )
                }

                // Volume bar overlay (Right side of screen) - Supports up to 200% with Volume Boost!
                volumePercent?.let { vol ->
                    val isBoost = vol > 100
                    VerticalGestureHud(
                        icon = if (vol == 0) Icons.Default.VolumeMute else Icons.Default.VolumeUp,
                        percent = vol,
                        maxPercent = 200,
                        isBoostActive = isBoost,
                        label = if (isBoost) stringResource(R.string.player_volume_booster) else "الصوت",
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                            .align(Alignment.CenterEnd)
                            .padding(end = 28.dp)
                    )
                }

                // Double Tap Left Feedback Overlay (-10s / -20s)
                AnimatedVisibility(
                    visible = showLeftDoubleTap,
                    enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.85f),
                    exit = fadeOut(tween(250)),
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                        .align(Alignment.CenterStart)
                        .padding(start = 32.dp)
                ) {
                    DoubleTapSeekBadge(isForward = false, seconds = leftDoubleTapSec)
                }

                // Double Tap Right Feedback Overlay (+10s / +20s)
                AnimatedVisibility(
                    visible = showRightDoubleTap,
                    enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.85f),
                    exit = fadeOut(tween(250)),
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                        .align(Alignment.CenterEnd)
                        .padding(end = 32.dp)
                ) {
                    DoubleTapSeekBadge(isForward = true, seconds = rightDoubleTapSec)
                }

                // Horizontal Seek HUD Badge (Center of screen)
                seekDeltaMs?.let { delta ->
                    val sign = if (delta >= 0) "+" else ""
                    val deltaSec = delta / 1000
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        HudBadge(
                            icon = if (delta >= 0) Icons.Default.FastForward else Icons.Default.FastRewind,
                            text = "$sign${deltaSec}s"
                        )
                    }
                }

                // Buffering Spinner
                if (playbackState == Player.STATE_BUFFERING) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(54.dp)
                        )
                    }
                }

                // Screenshot Feedback Flash
                if (screenshotEvent) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.8f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .align(Alignment.TopCenter)
                            .padding(top = 20.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.ContentCut, contentDescription = null, tint = Color.White)
                            Text(
                                text = stringResource(R.string.player_screenshot_saved),
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Rotation HUD Toast
                rotationHudText?.let { txt ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        HudBadge(
                            icon = Icons.Default.ScreenRotation,
                            text = txt
                        )
                    }
                }

                // Aspect Ratio / Zoom HUD Toast
                aspectRatioHudText?.let { txt ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        HudBadge(
                            icon = Icons.Default.OpenInFull,
                            text = txt
                        )
                    }
                }

                // Repeat Mode HUD Toast
                repeatHudText?.let { txt ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        HudBadge(
                            icon = if (repeatMode == PlayerRepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            text = txt
                        )
                    }
                }

                // A-B Repeat Mode HUD Toast
                abRepeatHudText?.let { txt ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        HudBadge(
                            icon = Icons.Default.Repeat,
                            text = txt
                        )
                    }
                }

                // Playback Error with 1-Tap Auto-Recovery & Troubleshooting
                errorMessage?.let { err ->
                    Surface(
                        color = Color.Black.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(20.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "عذراً، حدثت مشكلة في تشغيل الفيديو",
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = err,
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(18.dp))

                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Button(
                                    onClick = {
                                        playerViewModel.importAndRecoverCurrentMedia()
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("استيراد وحل مشكلة التشغيل تلقائياً", fontWeight = FontWeight.Bold)
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { playerViewModel.retry() },
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("إعادة المحاولة", color = Color.White)
                                    }
                                    if (currentMedia?.uriString?.startsWith("http") == true) {
                                        OutlinedButton(
                                            onClick = { forceWebPlayer = true },
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("مشغل الويب المباشر", color = Color.White)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // =========================================================================
            // 4. FLOATING SIDE CONTROLS (Left side & Right side with Insets against Navigation Bars)
            // =========================================================================

            // Left Floating Column: Screenshot / Cut button & Screen Orientation Rotation button
            AnimatedVisibility(
                visible = areControlsVisible && !isControlsLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                    .align(Alignment.CenterStart)
                    .padding(start = 24.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Screenshot button
                    IconButton(
                        onClick = { playerViewModel.triggerScreenshot() },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .testTag("screenshot_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCut,
                            contentDescription = stringResource(R.string.player_screenshot),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    // Automatic / Manual Sensor Rotation Button
                    IconButton(
                        onClick = {
                            val cur = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            when (cur) {
                                ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR -> {
                                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    rotationHudText = "وضع التدوير: أفقي (حساس)"
                                }
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> {
                                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                    rotationHudText = "وضع التدوير: رأسي (حساس)"
                                }
                                else -> {
                                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                                    rotationHudText = "وضع التدوير: تلقائي كامل 360°"
                                }
                            }
                        },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .testTag("orientation_rotate_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenRotation,
                            contentDescription = stringResource(R.string.player_rotate_orientation),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Right Floating Column: Mute/Unmute & Lock button
            Box(
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
                    .align(Alignment.CenterEnd)
                    .padding(end = 24.dp)
            ) {
                if (isControlsLocked) {
                    // When locked: ONLY solitary unlock padlock button is visible on the right side (auto-hides after 5s)
                    AnimatedVisibility(
                        visible = areControlsVisible,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        IconButton(
                            onClick = { playerViewModel.toggleLockControls() },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.65f))
                                .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                                .testTag("unlock_controls_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = stringResource(R.string.player_unlock_controls),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                } else {
                    AnimatedVisibility(
                        visible = areControlsVisible,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        // Padlock Button (Locks touch controls)
                        IconButton(
                            onClick = { playerViewModel.toggleLockControls() },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                                .testTag("lock_controls_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.LockOpen,
                                contentDescription = stringResource(R.string.player_lock_controls),
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // =========================================================================
            // 5. TOP & BOTTOM BARS (Safe Insets against Navigation & Status Bars)
            // =========================================================================
            AnimatedVisibility(
                visible = areControlsVisible && !isControlsLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.8f),
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.85f)
                                )
                            )
                        ),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {

                    // ----------------------------------------------------
                    // TOP BAR: Safe insets with statusBars & displayCutout & navigationBars
                    // ----------------------------------------------------
                    Row(
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                onBackClick()
                            },
                            modifier = Modifier.testTag("player_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Text(
                            text = currentMedia?.title ?: "Video Player",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )

                        // Brightness Boost Toggle Button
                        IconButton(
                            onClick = {
                                val nextBrightness = when {
                                    currentBrightnessFloat < 0.5f -> 0.75f
                                    currentBrightnessFloat < 0.85f -> 1.0f
                                    else -> 0.3f
                                }
                                playerViewModel.setBrightness(activity?.window, nextBrightness)
                            },
                            modifier = Modifier.testTag("brightness_toggle_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.BrightnessMedium,
                                contentDescription = "الإضاءة",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        // HDR / Video Quality Button
                        IconButton(
                            onClick = { showTracksSheet = true },
                            modifier = Modifier.testTag("hdr_quality_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.HighQuality,
                                contentDescription = stringResource(R.string.player_quality_hdr),
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        // CC / Subtitles Button
                        IconButton(
                            onClick = { showTracksSheet = true },
                            modifier = Modifier.testTag("subtitles_cc_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ClosedCaption,
                                contentDescription = stringResource(R.string.player_subtitles),
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        // Headphone Button (Listen as audio / background mode)
                        IconButton(
                            onClick = onSwitchToAudioMode,
                            modifier = Modifier.testTag("listen_audio_mode_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Headphones,
                                contentDescription = stringResource(R.string.player_listen_mode),
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        // Playlist / Queue Episodes Button
                        IconButton(
                            onClick = { showPlaylistQueueSheet = true },
                            modifier = Modifier.testTag("playlist_queue_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FormatListBulleted,
                                contentDescription = stringResource(R.string.player_playlist_queue),
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        // Share Video Button
                        IconButton(
                            onClick = {
                                currentMedia?.let { ShareUtils.shareMediaItem(context, it) }
                            },
                            modifier = Modifier.testTag("player_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = stringResource(R.string.action_share),
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        // 3 Vertical Dots Overflow Menu
                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier.testTag("more_options_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_share)) },
                                    leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                    onClick = {
                                        showMoreMenu = false
                                        currentMedia?.let { ShareUtils.shareMediaItem(context, it) }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.file_info_title)) },
                                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                    onClick = {
                                        showMoreMenu = false
                                        showFileInfoSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.player_volume_booster) + if (volumeBoostPercent > 0) " (${100 + volumeBoostPercent}%)" else ""
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.VolumeUp,
                                            contentDescription = null,
                                            tint = if (volumeBoostPercent > 0) Color(0xFFFF9800) else Color.Unspecified
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        showVolumeBoostDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_audio_tracks)) },
                                    onClick = {
                                        showMoreMenu = false
                                        showTracksSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_load_external_sub)) },
                                    onClick = {
                                        showMoreMenu = false
                                        subtitleFilePicker.launch(arrayOf("*/*"))
                                    }
                                )
                            }
                        }
                    }

                    // ----------------------------------------------------
                    // BOTTOM BAR: Safe insets with safeDrawing + elevated padding to clear navigation bar buttons
                    // Scrubber + PiP + Aspect Ratio + Speed + Prev + Next + Play/Pause/Replay
                    // ----------------------------------------------------
                    Column(
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 22.dp)
                    ) {
                        // A-B Repeat Active Loop Controller Bar
                        if (abRepeatPointA != null || abRepeatPointB != null) {
                            Surface(
                                color = Color.Black.copy(alpha = 0.85f),
                                shape = RoundedCornerShape(20.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isAbRepeatActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.8f) else Color(0xFFFFB74D).copy(alpha = 0.7f)
                                ),
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .padding(bottom = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Point A badge/button
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.clickable {
                                            abRepeatPointA?.let { playerViewModel.seekTo(it) }
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text("[A]", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                            Text(
                                                text = FormatUtils.formatDuration(abRepeatPointA ?: 0L),
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }

                                    // Loop connector icon
                                    Icon(
                                        imageVector = Icons.Default.Repeat,
                                        contentDescription = null,
                                        tint = if (isAbRepeatActive) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.5f),
                                        modifier = Modifier.size(16.dp).clickable { playerViewModel.toggleAbRepeatActive() }
                                    )

                                    // Point B badge/button
                                    if (abRepeatPointB != null) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.clickable {
                                                abRepeatPointB?.let { playerViewModel.seekTo(it) }
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text("[B]", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                                Text(
                                                    text = FormatUtils.formatDuration(abRepeatPointB ?: 0L),
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    } else {
                                        // Button to set Point B now!
                                        Surface(
                                            color = Color(0xFFFFB74D).copy(alpha = 0.25f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.clickable {
                                                playerViewModel.setAbRepeatPointB()
                                                abRepeatHudText = "تم تفعيل تكرار المقطع [A ➔ B] 🔁"
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text("[B]", color = Color(0xFFFFB74D), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                                Text(
                                                    text = stringResource(R.string.player_ab_repeat_set_b),
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }

                                    // Clear button (✕)
                                    IconButton(
                                        onClick = {
                                            playerViewModel.clearAbRepeat()
                                            abRepeatHudText = "تم إلغاء تكرار A-B"
                                        },
                                        modifier = Modifier.size(20.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.player_ab_repeat_clear),
                                            tint = Color.White.copy(alpha = 0.7f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Scrubber row with elapsed time at start, remaining time at end
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val activeDisplayPos = if (isDraggingSlider) draggingSliderPos.toLong() else currentPosition

                            // Start side: Elapsed Time e.g. 00:18
                            Text(
                                text = FormatUtils.formatDuration(activeDisplayPos),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(end = 8.dp)
                            )

                            // Center: Seek Scrubber Slider with smooth live dragging and sleek slim track
                            val sliderValue = if (isDraggingSlider) draggingSliderPos else (if (duration > 0) currentPosition.toFloat() else 0f)
                            val maxSliderValue = if (duration > 0) duration.toFloat() else 1f

                            Slider(
                                value = sliderValue.coerceIn(0f, maxSliderValue),
                                onValueChange = { newPos ->
                                    isDraggingSlider = true
                                    draggingSliderPos = newPos
                                },
                                onValueChangeFinished = {
                                    playerViewModel.seekTo(draggingSliderPos.toLong())
                                    isDraggingSlider = false
                                },
                                valueRange = 0f..maxSliderValue,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("player_seek_slider"),
                                thumb = {
                                    // Sleek, refined, highly responsive circle thumb with subtle glow
                                    Box(
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    )
                                },
                                track = { sliderState ->
                                    SliderDefaults.Track(
                                        sliderState = sliderState,
                                        modifier = Modifier.height(3.5.dp),
                                        colors = SliderDefaults.colors(
                                            activeTrackColor = MaterialTheme.colorScheme.primary,
                                            inactiveTrackColor = Color.White.copy(alpha = 0.35f)
                                        ),
                                        drawStopIndicator = null
                                    )
                                }
                            )

                            // End side: Remaining Time with minus sign e.g. -02:39:19
                            Text(
                                text = FormatUtils.formatRemainingTime(activeDisplayPos, duration),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        // Bottom Row: Distributed tools on both sides in fullscreen, and clustered tools + spacious play/pause in portrait
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val isLargeScreen = maxWidth >= 500.dp || isFullscreen

                            val speedText = when {
                                playbackSpeed == 1.0f -> "1x"
                                playbackSpeed == 0.5f -> "0.5x"
                                playbackSpeed == 0.75f -> "0.75x"
                                playbackSpeed == 1.25f -> "1.25x"
                                playbackSpeed == 1.5f -> "1.5x"
                                playbackSpeed == 2.0f -> "2x"
                                playbackSpeed % 1.0f == 0f -> "${playbackSpeed.toInt()}x"
                                else -> "${playbackSpeed}x"
                            }

                            // Left Tools: PiP | Aspect Ratio | Repeat Mode
                            @Composable
                            fun LeftToolsCluster(btnSize: Dp, iconSize: Dp, spacing: Dp) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(spacing)
                                ) {
                                    // Picture-in-Picture
                                    IconButton(
                                        onClick = onEnterPip,
                                        modifier = Modifier.size(btnSize).testTag("pip_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PictureInPictureAlt,
                                            contentDescription = stringResource(R.string.player_pip),
                                            tint = Color.White,
                                            modifier = Modifier.size(iconSize)
                                        )
                                    }

                                    // Aspect Ratio (<->)
                                    IconButton(
                                        onClick = {
                                            val nextMode = when (aspectRatioMode) {
                                                AspectRatioMode.FIT -> AspectRatioMode.FILL
                                                AspectRatioMode.FILL -> AspectRatioMode.ZOOM
                                                AspectRatioMode.ZOOM -> AspectRatioMode.FIXED_16_9
                                                AspectRatioMode.FIXED_16_9 -> AspectRatioMode.FIXED_4_3
                                                AspectRatioMode.FIXED_4_3 -> AspectRatioMode.FIT
                                            }
                                            playerViewModel.setAspectRatio(nextMode)
                                            aspectRatioHudText = when (nextMode) {
                                                AspectRatioMode.FIT -> "وضع العرض: احتواء الشاشة"
                                                AspectRatioMode.FILL -> "وضع العرض: تكبير وتعبئة الجوانب"
                                                AspectRatioMode.ZOOM -> "وضع العرض: تكبير زوم"
                                                AspectRatioMode.FIXED_16_9 -> "وضع العرض: أبعاد 16:9"
                                                AspectRatioMode.FIXED_4_3 -> "وضع العرض: أبعاد 4:3"
                                            }
                                        },
                                        modifier = Modifier.size(btnSize).testTag("aspect_ratio_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.OpenInFull,
                                            contentDescription = stringResource(R.string.player_aspect_ratio),
                                            tint = Color.White,
                                            modifier = Modifier.size(iconSize)
                                        )
                                    }

                                    // Repeat Mode button (🔂 / 🔁 / OFF)
                                    IconButton(
                                        onClick = {
                                            playerViewModel.toggleRepeat()
                                            repeatHudText = when (playerViewModel.repeatMode.value) {
                                                PlayerRepeatMode.OFF -> "التكرار: إيقاف"
                                                PlayerRepeatMode.ONE -> "التكرار: تكرار الفيديو الحالي 🔂"
                                                PlayerRepeatMode.ALL -> "التكرار: تكرار جميع الفيديوهات 🔁"
                                            }
                                        },
                                        modifier = Modifier.size(btnSize).testTag("video_repeat_button")
                                    ) {
                                        Icon(
                                            imageVector = when (repeatMode) {
                                                PlayerRepeatMode.ONE -> Icons.Default.RepeatOne
                                                else -> Icons.Default.Repeat
                                            },
                                            contentDescription = "Repeat",
                                            tint = if (repeatMode != PlayerRepeatMode.OFF) MaterialTheme.colorScheme.primary else Color.White,
                                            modifier = Modifier.size(iconSize)
                                        )
                                    }
                                }
                            }

                            // Volume Booster Button
                            @Composable
                            fun VolumeBoosterButton(btnSize: Dp, iconSize: Dp) {
                                IconButton(
                                    onClick = { showVolumeBoostDialog = true },
                                    modifier = Modifier.size(btnSize).testTag("volume_booster_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.VolumeUp,
                                            contentDescription = stringResource(R.string.player_volume_booster),
                                            tint = if (volumeBoostPercent > 0) Color(0xFFFF9800) else Color.White,
                                            modifier = Modifier.size(iconSize)
                                        )
                                        if (volumeBoostPercent > 0) {
                                            Surface(
                                                color = Color(0xFFFF9800),
                                                shape = RoundedCornerShape(2.dp),
                                                modifier = Modifier.align(Alignment.TopEnd)
                                            ) {
                                                Text(
                                                    text = "+${volumeBoostPercent}%",
                                                    fontSize = 5.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = Color.Black,
                                                    modifier = Modifier.padding(horizontal = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Speed Button - Icon-style button without square box container
                            @Composable
                            fun SpeedButton(btnSize: Dp, compact: Boolean = false) {
                                Box {
                                    IconButton(
                                        onClick = { showSpeedMenu = true },
                                        modifier = Modifier.size(btnSize).testTag("speed_button")
                                    ) {
                                        Text(
                                            text = speedText,
                                            color = if (playbackSpeed != 1.0f) MaterialTheme.colorScheme.primary else Color.White,
                                            fontSize = if (compact) 11.5.sp else 12.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    DropdownMenu(
                                        expanded = showSpeedMenu,
                                        onDismissRequest = { showSpeedMenu = false }
                                    ) {
                                        listOf(
                                            0.5f to "0.5x",
                                            0.75f to "0.75x",
                                            1.0f to "1.0x (سرعة طبيعية)",
                                            1.25f to "1.25x",
                                            1.5f to "1.5x",
                                            2.0f to "2.0x"
                                        ).forEach { (speed, label) ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        label,
                                                        fontWeight = if (playbackSpeed == speed) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (playbackSpeed == speed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                    )
                                                },
                                                onClick = {
                                                    playerViewModel.setSpeed(speed)
                                                    showSpeedMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // Playback Center Cluster: Previous | Big Play/Pause/Replay | Next
                            @Composable
                            fun PlaybackCluster(prevNextSize: Dp, playPauseSize: Dp, iconPlaySize: Dp, spacing: Dp) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(spacing)
                                ) {
                                    IconButton(
                                        onClick = { playerViewModel.previousTrack() },
                                        modifier = Modifier.size(prevNextSize).testTag("previous_video_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipPrevious,
                                            contentDescription = "Previous",
                                            tint = Color.White.copy(alpha = 0.9f),
                                            modifier = Modifier.size(prevNextSize * 0.6f)
                                        )
                                    }

                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        border = androidx.compose.foundation.BorderStroke(1.5.dp, Color.White.copy(alpha = 0.6f)),
                                        shadowElevation = 6.dp,
                                        modifier = Modifier
                                            .size(playPauseSize)
                                            .clip(CircleShape)
                                            .clickable {
                                                if (isEnded) playerViewModel.replay() else playerViewModel.togglePlayPause()
                                            }
                                            .testTag("play_pause_circle_button")
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = when {
                                                    isEnded -> Icons.Default.Replay
                                                    isPlaying -> Icons.Default.Pause
                                                    else -> Icons.Default.PlayArrow
                                                },
                                                contentDescription = when {
                                                    isEnded -> stringResource(R.string.player_replay)
                                                    isPlaying -> stringResource(R.string.action_pause)
                                                    else -> stringResource(R.string.action_play)
                                                },
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(iconPlaySize)
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = { playerViewModel.nextTrack() },
                                        modifier = Modifier.size(prevNextSize).testTag("next_video_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipNext,
                                            contentDescription = "Next",
                                            tint = Color.White.copy(alpha = 0.9f),
                                            modifier = Modifier.size(prevNextSize * 0.6f)
                                        )
                                    }
                                }
                            }

                            if (isLargeScreen) {
                                // Fullscreen / Large Screen:
                                // Tools distributed on BOTH sides of the centered play button!
                                // Left: PiP, Aspect, Repeat
                                // Center: Previous, Play/Pause, Next
                                // Right: Volume Booster, Speed, Tracks Sheet
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    // Left side tools
                                    Box(modifier = Modifier.align(Alignment.CenterStart)) {
                                        LeftToolsCluster(btnSize = 36.dp, iconSize = 21.dp, spacing = 8.dp)
                                    }

                                    // Centered Playback controls
                                    Box(modifier = Modifier.align(Alignment.Center)) {
                                        PlaybackCluster(
                                            prevNextSize = 40.dp,
                                            playPauseSize = 54.dp,
                                            iconPlaySize = 32.dp,
                                            spacing = 10.dp
                                        )
                                    }

                                    // Right side tools (distributed symmetrically on the opposite side)
                                    Row(
                                        modifier = Modifier.align(Alignment.CenterEnd),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        VolumeBoosterButton(btnSize = 36.dp, iconSize = 21.dp)
                                        SpeedButton(btnSize = 36.dp)
                                        IconButton(
                                            onClick = { showTracksSheet = true },
                                            modifier = Modifier.size(36.dp).testTag("fullscreen_tracks_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Audiotrack,
                                                contentDescription = stringResource(R.string.player_audio_tracks),
                                                tint = Color.White,
                                                modifier = Modifier.size(21.dp)
                                            )
                                        }
                                    }
                                }
                            } else {
                                // Compact / Portrait Screen:
                                // Left side: PiP, Aspect Ratio, Repeat (elegantly spaced)
                                // Right side: Volume & Speed pulled smoothly towards Previous, Play/Pause, and Next!
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    // Left tools: PiP, Aspect, Repeat
                                    LeftToolsCluster(btnSize = 30.dp, iconSize = 18.dp, spacing = 4.dp)

                                    // Right side: Volume and Speed pulled towards playback controls
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        VolumeBoosterButton(btnSize = 30.dp, iconSize = 18.dp)
                                        SpeedButton(btnSize = 30.dp, compact = true)
                                        PlaybackCluster(
                                            prevNextSize = 30.dp,
                                            playPauseSize = 48.dp,
                                            iconPlaySize = 28.dp,
                                            spacing = 4.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 6. Resume Playback Prompt Banner (if saved position exists)
            resumePromptPos?.let { pos ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.95f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 90.dp, start = 20.dp, end = 20.dp)
                        .testTag("resume_prompt_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.player_resume_prompt, FormatUtils.formatDuration(pos)),
                                style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            IconButton(
                                onClick = { playerViewModel.dismissResumePrompt() },
                                modifier = Modifier
                                    .size(24.dp)
                                    .testTag("resume_dismiss_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_cancel),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { playerViewModel.resumeFromSavedPosition() },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("resume_confirm_button")
                            ) {
                                Text(stringResource(R.string.player_resume_action), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { playerViewModel.restartFromBeginning() },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("resume_restart_button")
                            ) {
                                Text(stringResource(R.string.player_restart_action), fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }

            // 7. Tracks & Subtitles Modal Bottom Sheet
            if (showTracksSheet) {
                TracksSelectorBottomSheet(
                    subtitleTracks = subtitleTracks,
                    audioTracks = audioTracks,
                    videoTracks = videoTracks,
                    onSelectTrack = { track -> playerViewModel.selectTrack(track) },
                    onDisableSubtitles = { playerViewModel.disableSubtitles() },
                    onLoadExternalSubtitleClick = {
                        subtitleFilePicker.launch(arrayOf("*/*"))
                    },
                    onDismiss = { showTracksSheet = false }
                )
            }

            // 8. Playlist / Video Queue Episodes Bottom Sheet
            if (showPlaylistQueueSheet) {
                val sheetState = rememberModalBottomSheetState()
                ModalBottomSheet(
                    onDismissRequest = { showPlaylistQueueSheet = false },
                    sheetState = sheetState
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.player_playlist_queue),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        if (allVideos.isEmpty()) {
                            Text(
                                text = stringResource(R.string.player_no_queue_videos),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp)
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(260.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(allVideos) { video ->
                                    val isCurrent = video.id == currentMedia?.id
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                playerViewModel.playMediaWithResumeCheck(video)
                                                showPlaylistQueueSheet = false
                                            },
                                        color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isCurrent && isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = null,
                                                tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = video.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = FormatUtils.formatDuration(video.durationMs),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }
            }

            // 9. File Info Modal Sheet
            if (showFileInfoSheet && currentMedia != null) {
                MediaInfoBottomSheet(
                    item = currentMedia!!,
                    onDismiss = { showFileInfoSheet = false }
                )
            }

            // 10. Volume Booster Dialog (up to 200%)
            if (showVolumeBoostDialog) {
                VolumeBoostDialog(
                    currentBoost = volumeBoostPercent,
                    onBoostChange = { playerViewModel.setVolumeBoost(it) },
                    onDismiss = { showVolumeBoostDialog = false }
                )
            }
        }
    }
}

@Composable
private fun HudBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Surface(
        color = Color.Black.copy(alpha = 0.75f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.padding(16.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            Text(
                text = text,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}

/**
 * Vertical Gesture HUD for Volume & Brightness.
 * Displays an icon at top, a vertical fill bar representing actual percentage,
 * and the exact numeric value (e.g. "80%", up to "200%" for Volume Boost) and label below it.
 */
@Composable
private fun VerticalGestureHud(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    percent: Int,
    label: String,
    modifier: Modifier = Modifier,
    maxPercent: Int = 100,
    isBoostActive: Boolean = false
) {
    Surface(
        color = Color.Black.copy(alpha = 0.82f),
        shape = RoundedCornerShape(22.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.2.dp,
            if (isBoostActive) Color(0xFFFF9800).copy(alpha = 0.8f) else Color.White.copy(alpha = 0.25f)
        ),
        shadowElevation = 8.dp,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 14.dp)
                .width(48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isBoostActive) Color(0xFFFF9800) else Color.White,
                modifier = Modifier.size(24.dp)
            )

            // Vertical progress track
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .height(110.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.BottomCenter
            ) {
                val fraction = (percent.toFloat() / maxPercent.toFloat()).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(fraction)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            Brush.verticalGradient(
                                colors = if (isBoostActive) {
                                    listOf(Color(0xFFFF3D00), Color(0xFFFF9800), Color(0xFFFFEB3B))
                                } else {
                                    listOf(MaterialTheme.colorScheme.primary, Color(0xFF38BDF8))
                                }
                            )
                        )
                )
            }

            // Exact percentage number
            Text(
                text = "$percent%",
                color = if (isBoostActive) Color(0xFFFF9800) else Color.White,
                fontWeight = FontWeight.ExtraBold,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp)
            )

            // Label (e.g. الصوت / معزز الصوت / الإضاءة)
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                maxLines = 1
            )
        }
    }
}

/**
 * Volume Booster Dialog (Up to 200%)
 */
@Composable
private fun VolumeBoostDialog(
    currentBoost: Int,
    onBoostChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VolumeUp,
                    contentDescription = null,
                    tint = Color(0xFFFF9800)
                )
                Text(
                    text = stringResource(R.string.player_volume_booster),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "رفع مستوى الصوت حتى 200% للمقاطع ذات الصوت المسجل الضعيف.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Current total volume badge
                val totalPercent = 100 + currentBoost
                Surface(
                    color = if (currentBoost > 0) Color(0xFFFF9800).copy(alpha = 0.15f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("مستوى الصوت الفعلي:", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "$totalPercent%",
                            fontWeight = FontWeight.ExtraBold,
                            color = if (currentBoost > 0) Color(0xFFFF9800) else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }

                // Slider 100% to 200%
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("100% (عادي)", style = MaterialTheme.typography.labelSmall)
                        Text("200% (أقصى تعزيز)", style = MaterialTheme.typography.labelSmall)
                    }
                    Slider(
                        value = currentBoost.toFloat(),
                        onValueChange = { onBoostChange(it.toInt()) },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFFF9800),
                            activeTrackColor = Color(0xFFFF9800)
                        )
                    )
                }

                // Presets Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0 to "100%", 25 to "125%", 50 to "150%", 75 to "175%", 100 to "200%").forEach { (boost, label) ->
                        val isSelected = currentBoost == boost
                        Surface(
                            color = if (isSelected) Color(0xFFFF9800) else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onBoostChange(boost) }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(vertical = 8.dp)
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("تم")
            }
        }
    )
}

/**
 * Double-Tap Feedback Badge showing +10s / -10s with sleek animated styling.
 */
@Composable
private fun DoubleTapSeekBadge(isForward: Boolean, seconds: Int) {
    Surface(
        color = Color.Black.copy(alpha = 0.78f),
        shape = CircleShape,
        border = androidx.compose.foundation.BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)),
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Icon(
                imageVector = if (isForward) Icons.Default.FastForward else Icons.Default.FastRewind,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "${if (isForward) "+" else "-"}${seconds}s",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp)
            )
        }
    }
}
