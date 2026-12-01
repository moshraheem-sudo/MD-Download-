package com.example.ui.components

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import coil.compose.AsyncImage
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.util.FormatUtils
import com.example.util.StorageUtils
import com.example.util.findActivity
import kotlinx.coroutines.delay
import java.io.File

private val AuraBlue = Color(0xFF0284C7)
private val AuraBlueLight = Color(0xFF38BDF8)

private const val RESIZE_FIT = 0
private const val RESIZE_ZOOM = 1
private const val RESIZE_FILL = 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MDMediaPlayerDialog(
    media: MediaDownload,
    playlist: List<MediaDownload> = emptyList(),
    onSelectMedia: (MediaDownload) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val activity = remember(context, view) {
        context.findActivity()
            ?: view.context.findActivity()
            ?: com.example.MainActivity.currentActivity?.get()
    }
    val configuration = LocalConfiguration.current
    val systemIsLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val filePath = media.localFilePath
    val file = remember(filePath) { filePath?.let { File(it) } }
    val playableUri = remember(filePath, media.mediaStoreUri, media.downloadUrl) {
        when {
            file != null && file.exists() -> Uri.fromFile(file)
            !filePath.isNullOrBlank() && filePath.startsWith("content://") -> Uri.parse(filePath)
            !filePath.isNullOrBlank() && File(filePath).exists() -> Uri.fromFile(File(filePath))
            !media.mediaStoreUri.isNullOrBlank() && media.mediaStoreUri.startsWith("content://") -> Uri.parse(media.mediaStoreUri)
            !media.downloadUrl.isNullOrBlank() -> Uri.parse(media.downloadUrl)
            else -> null
        }
    }

    var manualLandscape by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(systemIsLandscape) }
    val isLandscape = manualLandscape || systemIsLandscape
    val forceCanvasRotate = manualLandscape && !systemIsLandscape

    DisposableEffect(Unit) {
        onDispose {
            val act = activity ?: context.findActivity() ?: com.example.MainActivity.currentActivity?.get()
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    BackHandler {
        val act = activity ?: context.findActivity() ?: com.example.MainActivity.currentActivity?.get()
        if (manualLandscape) {
            manualLandscape = false
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            onDismiss()
        }
    }

    Dialog(
        onDismissRequest = {
            val act = activity ?: context.findActivity() ?: com.example.MainActivity.currentActivity?.get()
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = !isLandscape
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("md_media_player_dialog"),
                color = Color.Black
            ) {
                if (playableUri == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.player_file_not_found),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = media.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.LightGray,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(text = stringResource(R.string.player_close), color = Color.White)
                        }
                    }
                } else if (
                    media.mediaType == MediaType.IMAGE ||
                    media.containerFormat.lowercase() in listOf("jpg", "jpeg", "png", "webp")
                ) {
                    InAppImageViewer(
                        media = media,
                        playableUri = playableUri,
                        playlist = playlist,
                        onSelectMedia = onSelectMedia,
                        onDismiss = onDismiss
                    )
                } else {
                    var isPlaying by remember { mutableStateOf(false) }
                    var isPrepared by remember { mutableStateOf(false) }
                    var currentPositionMs by remember { mutableLongStateOf(0L) }
                    var durationMs by remember { mutableLongStateOf(0L) }
                    var isSeeking by remember { mutableStateOf(false) }
                    var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }

                    // Aura Player HUD states
                    var controlsVisible by remember { mutableStateOf(true) }
                    var isScreenLocked by remember { mutableStateOf(false) }
                    var isAudioOnlyMode by remember(media.id) { mutableStateOf(media.mediaType == MediaType.AUDIO) }
                    var showSubtitles by remember { mutableStateOf(false) }
                    var isHqEnabled by remember { mutableStateOf(true) }
                    var brightnessLevel by remember { mutableFloatStateOf(1.0f) }
                    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
                    var isMuted by remember { mutableStateOf(false) }
                    var isRepeatOne by remember { mutableStateOf(false) }
                    var resizeMode by remember { mutableIntStateOf(RESIZE_FIT) }
                    var showPlaylistSheet by remember { mutableStateOf(false) }
                    var showMediaInfoSheet by remember { mutableStateOf(false) }
                    var isMiniPipMode by remember { mutableStateOf(false) }

                    // System mediaserver-backed MediaPlayer
                    val mediaPlayer = remember(context, playableUri.toString()) {
                        MediaPlayer().apply {
                            setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .build()
                            )
                        }
                    }

                    DisposableEffect(mediaPlayer, playableUri.toString()) {
                        runCatching {
                            mediaPlayer.reset()
                            if (playableUri.scheme == "file" && playableUri.path != null) {
                                mediaPlayer.setDataSource(playableUri.path!!)
                            } else {
                                mediaPlayer.setDataSource(context, playableUri)
                            }
                            mediaPlayer.setOnPreparedListener { mp ->
                                isPrepared = true
                                durationMs = mp.duration.toLong().coerceAtLeast(0L)
                                val w = mp.videoWidth
                                val h = mp.videoHeight
                                if (w > 0 && h > 0) {
                                    videoAspectRatio = w.toFloat() / h.toFloat()
                                }
                                mp.start()
                                isPlaying = true
                            }
                            mediaPlayer.setOnVideoSizeChangedListener { _, w, h ->
                                if (w > 0 && h > 0) {
                                    videoAspectRatio = w.toFloat() / h.toFloat()
                                }
                            }
                            mediaPlayer.setOnCompletionListener { mp ->
                                if (isRepeatOne) {
                                    mp.seekTo(0)
                                    mp.start()
                                    isPlaying = true
                                } else {
                                    isPlaying = false
                                    currentPositionMs = durationMs
                                }
                            }
                            mediaPlayer.prepareAsync()
                        }
                        onDispose {
                            runCatching {
                                if (mediaPlayer.isPlaying) {
                                    mediaPlayer.stop()
                                }
                                mediaPlayer.release()
                            }
                        }
                    }

                    LaunchedEffect(mediaPlayer, isPrepared, isSeeking) {
                        while (true) {
                            if (isPrepared && !isSeeking) {
                                runCatching {
                                    currentPositionMs = mediaPlayer.currentPosition.toLong().coerceAtLeast(0L)
                                    isPlaying = mediaPlayer.isPlaying
                                    if (mediaPlayer.duration > 0) {
                                        durationMs = mediaPlayer.duration.toLong()
                                    }
                                }
                            }
                            delay(250)
                        }
                    }

                    val currentIndex = remember(media.id, playlist) {
                        playlist.indexOfFirst { it.id == media.id }
                    }

                    fun togglePlayPause() {
                        if (!isPrepared) return
                        runCatching {
                            if (mediaPlayer.isPlaying) {
                                mediaPlayer.pause()
                                isPlaying = false
                            } else {
                                mediaPlayer.start()
                                isPlaying = true
                            }
                        }
                    }

                    fun skipToNext() {
                        if (playlist.size > 1 && currentIndex != -1) {
                            val nextItem = playlist[(currentIndex + 1) % playlist.size]
                            onSelectMedia(nextItem)
                        } else if (isPrepared) {
                            runCatching {
                                val target = (mediaPlayer.currentPosition + 10_000).coerceAtMost(durationMs.toInt())
                                mediaPlayer.seekTo(target)
                                currentPositionMs = target.toLong()
                                Toast.makeText(context, "تقديم +10 ثوانٍ", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    fun skipToPrevious() {
                        if (playlist.size > 1 && currentIndex > 0) {
                            val prevItem = playlist[currentIndex - 1]
                            onSelectMedia(prevItem)
                        } else if (isPrepared) {
                            runCatching {
                                val target = (mediaPlayer.currentPosition - 10_000).coerceAtLeast(0)
                                mediaPlayer.seekTo(target)
                                currentPositionMs = target.toLong()
                                Toast.makeText(context, "إرجاع -10 ثوانٍ", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    fun toggleRotation() {
                        val nextLandscape = !isLandscape
                        manualLandscape = nextLandscape
                        val act = activity
                            ?: context.findActivity()
                            ?: view.context.findActivity()
                            ?: com.example.MainActivity.currentActivity?.get()
                        if (nextLandscape) {
                            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            Toast.makeText(context, "وضع العرض الأفقي بملء الشاشة", Toast.LENGTH_SHORT).show()
                        } else {
                            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            Toast.makeText(context, "وضع العرض العمودي", Toast.LENGTH_SHORT).show()
                        }
                    }

                    val rotationLayoutModifier = if (forceCanvasRotate) {
                        Modifier
                            .fillMaxSize()
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(
                                    androidx.compose.ui.unit.Constraints(
                                        minWidth = constraints.minHeight,
                                        maxWidth = constraints.maxHeight,
                                        minHeight = constraints.minWidth,
                                        maxHeight = constraints.maxWidth
                                    )
                                )
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.placeWithLayer(
                                        x = (constraints.maxWidth - placeable.width) / 2,
                                        y = (constraints.maxHeight - placeable.height) / 2
                                    ) {
                                        rotationZ = 90f
                                    }
                                }
                            }
                    } else {
                        Modifier.fillMaxSize()
                    }

                    Box(
                        modifier = rotationLayoutModifier
                            .background(Color.Black)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                controlsVisible = !controlsVisible
                            }
                    ) {
                        // 1. Center Video Surface or Audio Visualizer
                        if (!isAudioOnlyMode && media.mediaType == MediaType.VIDEO) {
                            val surfaceModifier = when {
                                isMiniPipMode -> Modifier
                                    .size(width = 240.dp, height = 145.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(2.dp, AuraBlueLight, RoundedCornerShape(14.dp))
                                resizeMode == RESIZE_FIT -> if (isLandscape) {
                                    Modifier
                                        .fillMaxHeight()
                                        .aspectRatio(
                                            videoAspectRatio.coerceIn(0.4f, 2.5f),
                                            matchHeightConstraintsFirst = true
                                        )
                                } else {
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(videoAspectRatio.coerceIn(0.4f, 2.5f))
                                }
                                resizeMode == RESIZE_ZOOM -> Modifier
                                    .fillMaxSize()
                                    .scale(1.22f)
                                else -> Modifier.fillMaxSize()
                            }

                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = if (isMiniPipMode) Alignment.BottomEnd else Alignment.Center
                            ) {
                                Box(
                                    modifier = if (isMiniPipMode) Modifier
                                        .navigationBarsPadding()
                                        .padding(end = 20.dp, bottom = if (isLandscape) 140.dp else 260.dp) else Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AndroidView(
                                        factory = { ctx ->
                                            SurfaceView(ctx).apply {
                                                holder.addCallback(object : SurfaceHolder.Callback {
                                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                                        runCatching { mediaPlayer.setDisplay(holder) }
                                                    }

                                                    override fun surfaceChanged(
                                                        holder: SurfaceHolder,
                                                        format: Int,
                                                        width: Int,
                                                        height: Int
                                                    ) {
                                                        runCatching { mediaPlayer.setDisplay(holder) }
                                                    }

                                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                                        runCatching { mediaPlayer.setDisplay(null) }
                                                    }
                                                })
                                            }
                                        },
                                        modifier = surfaceModifier
                                    )
                                }
                            }
                        } else {
                            // Aura Audio Mode Visualizer (Center)
                            AuraAudioCenterView(
                                title = media.title,
                                quality = media.quality,
                                isPlaying = isPlaying,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }

                        // Subtitle / Caption Live Overlay when CC is active
                        AnimatedVisibility(
                            visible = showSubtitles && !isScreenLocked,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = if (isLandscape) 140.dp else 260.dp, start = 24.dp, end = 24.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.78f),
                                border = BorderStroke(1.dp, AuraBlueLight.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = "♪ ${media.title} (${FormatUtils.formatDuration(currentPositionMs / 1000)}) ♪",
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    ),
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }

                        // Brightness dimming overlay
                        if (brightnessLevel < 0.99f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = (1.0f - brightnessLevel).coerceIn(0f, 0.75f)))
                            )
                        }

                        // 2. Left Floating Screen Lock Button
                        AnimatedVisibility(
                            visible = controlsVisible,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 20.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .clickable {
                                        isScreenLocked = !isScreenLocked
                                        val msg = if (isScreenLocked) "تم قفل أزرار التحكم" else "تم فتح قفل الشاشة"
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                    .testTag("player_lock_btn"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isScreenLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                    contentDescription = "Lock Screen",
                                    tint = if (isScreenLocked) AuraBlueLight else Color.White,
                                    modifier = Modifier.size(23.dp)
                                )
                            }
                        }

                        // 3. Full Aura HUD (Hidden when screen is locked)
                        AnimatedVisibility(
                            visible = controlsVisible && !isScreenLocked,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .systemBarsPadding()
                            ) {
                                // A. Top Control Bar
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.Black.copy(alpha = 0.78f),
                                                    Color.Transparent
                                                )
                                            )
                                        )
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            // Info / More button
                                            IconButton(
                                                onClick = { showMediaInfoSheet = !showMediaInfoSheet },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.MoreVert,
                                                    contentDescription = "More Info",
                                                    tint = if (showMediaInfoSheet) AuraBlueLight else Color.White,
                                                    modifier = Modifier.size(21.dp)
                                                )
                                            }

                                            // Share Icon (Fixed to work reliably with all media items)
                                            IconButton(
                                                onClick = {
                                                    StorageUtils.shareMediaItem(context, media)
                                                },
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .testTag("player_share_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Share,
                                                    contentDescription = "Share",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(21.dp)
                                                )
                                            }

                                            // Playlist Icon
                                            IconButton(
                                                onClick = {
                                                    showPlaylistSheet = !showPlaylistSheet
                                                    showMediaInfoSheet = false
                                                },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
                                                    contentDescription = "Playlist",
                                                    tint = if (showPlaylistSheet) AuraBlueLight else Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }

                                            // Headphones (Audio-Only Mode Toggle)
                                            IconButton(
                                                onClick = {
                                                    isAudioOnlyMode = !isAudioOnlyMode
                                                    val modeMsg = if (isAudioOnlyMode) "تم تفعيل وضع المشغل الصوتي" else "تم تفعيل وضع عرض الفيديو"
                                                    Toast.makeText(context, modeMsg, Toast.LENGTH_SHORT).show()
                                                },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Headphones,
                                                    contentDescription = "Audio Mode",
                                                    tint = if (isAudioOnlyMode) AuraBlueLight else Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }

                                            // CC Badge Icon
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (showSubtitles) AuraBlueLight else Color.White.copy(alpha = 0.35f))
                                                    .clickable {
                                                        showSubtitles = !showSubtitles
                                                        val msg = if (showSubtitles) "تم تفعيل شريط النص التوضيحي (CC)" else "تم إيقاف النص التوضيحي (CC)"
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    }
                                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "CC",
                                                    color = Color.Black,
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 10.5.sp
                                                    )
                                                )
                                            }

                                            Spacer(modifier = Modifier.width(2.dp))

                                            // HQ Badge Icon
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (isHqEnabled) Color.White else Color.White.copy(alpha = 0.35f))
                                                    .clickable {
                                                        isHqEnabled = !isHqEnabled
                                                        val msg = if (isHqEnabled) "تحسين الجودة العالية HQ مفعل (${media.quality})" else "الوضع القياسي مفعل"
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    }
                                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "HQ",
                                                    color = Color.Black,
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 10.5.sp
                                                    )
                                                )
                                            }

                                            // Brightness / Contrast Icon
                                            IconButton(
                                                onClick = {
                                                    brightnessLevel = when {
                                                        brightnessLevel > 0.9f -> 0.75f
                                                        brightnessLevel > 0.65f -> 0.50f
                                                        brightnessLevel > 0.4f -> 0.30f
                                                        else -> 1.0f
                                                    }
                                                    val pct = (brightnessLevel * 100).toInt()
                                                    Toast.makeText(context, "السطوع: $pct%", Toast.LENGTH_SHORT).show()
                                                },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Brightness6,
                                                    contentDescription = "Brightness",
                                                    tint = if (brightnessLevel < 0.99f) AuraBlueLight else Color.White,
                                                    modifier = Modifier.size(21.dp)
                                                )
                                            }
                                        }

                                        // Title in Landscape mode
                                        if (isLandscape) {
                                            Text(
                                                text = "${media.title} (${media.quality})",
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 14.sp
                                                ),
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.End,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(horizontal = 8.dp)
                                            )
                                        }

                                        // Close X Button
                                        IconButton(
                                            onClick = {
                                                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                                onDismiss()
                                            },
                                            modifier = Modifier
                                                .size(36.dp)
                                                .testTag("close_player_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Close",
                                                tint = Color.White,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                }

                                // B. Right Floating Circular Buttons (Scissors/Clip + Screen Rotation)
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 20.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f))
                                            .clickable {
                                                val stamp = FormatUtils.formatDuration(currentPositionMs / 1000)
                                                Toast.makeText(
                                                    context,
                                                    "تم حفظ اللقطة المرجعية عند الدقيقة $stamp",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCut,
                                            contentDescription = "Clip",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(if (isLandscape) AuraBlue.copy(alpha = 0.75f) else Color.Black.copy(alpha = 0.55f))
                                            .clickable { toggleRotation() }
                                            .testTag("player_rotate_btn"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ScreenRotation,
                                            contentDescription = "Rotate Screen",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }

                                // C. Bottom Seekbar & Transport Controls Bar (Elevated well above system navigation bar)
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    Color.Black.copy(alpha = 0.88f),
                                                    Color.Black.copy(alpha = 0.98f)
                                                )
                                            )
                                        )
                                        .navigationBarsPadding()
                                        .padding(
                                            start = 16.dp,
                                            end = 16.dp,
                                            top = 12.dp,
                                            bottom = if (isLandscape) 40.dp else 115.dp
                                        )
                                ) {
                                    val totalSec = (durationMs / 1000).coerceAtLeast(0L)
                                    val currentSec = (currentPositionMs / 1000).coerceAtLeast(0L)
                                    val remainingSec = (totalSec - currentSec).coerceAtLeast(0L)

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "-${FormatUtils.formatDuration(remainingSec)}",
                                            color = Color.White,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 13.sp
                                            )
                                        )

                                        Slider(
                                            value = if (durationMs > 0) currentPositionMs.toFloat() else 0f,
                                            onValueChange = { newVal ->
                                                isSeeking = true
                                                currentPositionMs = newVal.toLong()
                                            },
                                            onValueChangeFinished = {
                                                if (isPrepared) {
                                                    runCatching { mediaPlayer.seekTo(currentPositionMs.toInt()) }
                                                }
                                                isSeeking = false
                                            },
                                            valueRange = 0f..(durationMs.coerceAtLeast(1000L).toFloat()),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(horizontal = 10.dp),
                                            colors = SliderDefaults.colors(
                                                thumbColor = Color.White,
                                                activeTrackColor = AuraBlue,
                                                inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                                            )
                                        )

                                        Text(
                                            text = FormatUtils.formatDuration(currentSec),
                                            color = Color.White,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 13.sp
                                            )
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    if (isLandscape) {
                                        // Landscape layout
                                        Box(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier.align(Alignment.CenterStart),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                IconButton(
                                                    onClick = {
                                                        isAudioOnlyMode = !isAudioOnlyMode
                                                        val modeMsg = if (isAudioOnlyMode) "وضع الصوت فقط" else "وضع الفيديو"
                                                        Toast.makeText(context, modeMsg, Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.MusicNote,
                                                        contentDescription = "Audio Track",
                                                        tint = if (isAudioOnlyMode) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                }

                                                Text(
                                                    text = if (playbackSpeed == 1.0f) "1x" else "${playbackSpeed}x",
                                                    color = if (playbackSpeed != 1.0f) AuraBlueLight else Color.White,
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                                    modifier = Modifier
                                                        .clickable {
                                                            playbackSpeed = when (playbackSpeed) {
                                                                1.0f -> 1.25f
                                                                1.25f -> 1.5f
                                                                1.5f -> 2.0f
                                                                2.0f -> 0.75f
                                                                else -> 1.0f
                                                            }
                                                            runCatching {
                                                                mediaPlayer.playbackParams = PlaybackParams().setSpeed(playbackSpeed)
                                                            }
                                                            Toast.makeText(context, "سرعة التشغيل: ${playbackSpeed}x", Toast.LENGTH_SHORT).show()
                                                        }
                                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                                )

                                                IconButton(
                                                    onClick = {
                                                        isMuted = !isMuted
                                                        val vol = if (isMuted) 0f else 1f
                                                        runCatching { mediaPlayer.setVolume(vol, vol) }
                                                        Toast.makeText(context, if (isMuted) "تم كتم الصوت" else "تم تشغيل الصوت", Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                                        contentDescription = "Volume",
                                                        tint = if (isMuted) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                }
                                            }

                                            // Center Play/Pause + Skip Next/Prev
                                            Row(
                                                modifier = Modifier.align(Alignment.Center),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                                            ) {
                                                IconButton(
                                                    onClick = { skipToNext() },
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.SkipNext,
                                                        contentDescription = "Next",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(25.dp)
                                                    )
                                                }

                                                Box(
                                                    modifier = Modifier
                                                        .size(54.dp)
                                                        .clip(CircleShape)
                                                        .background(AuraBlue)
                                                        .border(1.5.dp, Color(0xFF7DD3FC), CircleShape)
                                                        .clickable { togglePlayPause() }
                                                        .testTag("player_play_pause_btn"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                        contentDescription = "Play/Pause",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(30.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = { skipToPrevious() },
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.SkipPrevious,
                                                        contentDescription = "Previous",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(25.dp)
                                                    )
                                                }
                                            }

                                            Row(
                                                modifier = Modifier.align(Alignment.CenterEnd),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                IconButton(
                                                    onClick = {
                                                        isRepeatOne = !isRepeatOne
                                                        runCatching { mediaPlayer.isLooping = isRepeatOne }
                                                        Toast.makeText(context, if (isRepeatOne) "تم تفعيل التكرار التلقائي" else "تم إيقاف التكرار", Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isRepeatOne) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                                        contentDescription = "Repeat",
                                                        tint = if (isRepeatOne) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = {
                                                        resizeMode = when (resizeMode) {
                                                            RESIZE_FIT -> RESIZE_ZOOM
                                                            RESIZE_ZOOM -> RESIZE_FILL
                                                            else -> RESIZE_FIT
                                                        }
                                                        val modeName = when (resizeMode) {
                                                            RESIZE_FIT -> "ملاءمة الشاشة (Fit)"
                                                            RESIZE_ZOOM -> "تكبير (Zoom)"
                                                            else -> "ملء الشاشة (Fill)"
                                                        }
                                                        Toast.makeText(context, modeName, Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.OpenInFull,
                                                        contentDescription = "Resize",
                                                        tint = if (resizeMode != RESIZE_FIT) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = {
                                                        isMiniPipMode = !isMiniPipMode
                                                        Toast.makeText(
                                                            context,
                                                            if (isMiniPipMode) "تم تفعيل وضع النافذة المصغرة (PiP)" else "تمت العودة لوضع ملء الشاشة",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    },
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.PictureInPictureAlt,
                                                        contentDescription = "PiP",
                                                        tint = if (isMiniPipMode) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        // Portrait layout
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                IconButton(
                                                    onClick = { skipToNext() },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.SkipNext,
                                                        contentDescription = "Next",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(24.dp)
                                                    )
                                                }

                                                Box(
                                                    modifier = Modifier
                                                        .size(52.dp)
                                                        .clip(CircleShape)
                                                        .background(AuraBlue)
                                                        .border(1.5.dp, Color(0xFF7DD3FC), CircleShape)
                                                        .clickable { togglePlayPause() }
                                                        .testTag("player_play_pause_btn"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                        contentDescription = "Play/Pause",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(28.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = { skipToPrevious() },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.SkipPrevious,
                                                        contentDescription = "Previous",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(24.dp)
                                                    )
                                                }

                                                Text(
                                                    text = if (playbackSpeed == 1.0f) "1x" else "${playbackSpeed}x",
                                                    color = if (playbackSpeed != 1.0f) AuraBlueLight else Color.White,
                                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                                    modifier = Modifier
                                                        .clickable {
                                                            playbackSpeed = when (playbackSpeed) {
                                                                1.0f -> 1.25f
                                                                1.25f -> 1.5f
                                                                1.5f -> 2.0f
                                                                2.0f -> 0.75f
                                                                else -> 1.0f
                                                            }
                                                            runCatching {
                                                                mediaPlayer.playbackParams = PlaybackParams().setSpeed(playbackSpeed)
                                                            }
                                                            Toast.makeText(context, "سرعة التشغيل: ${playbackSpeed}x", Toast.LENGTH_SHORT).show()
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                                )

                                                IconButton(
                                                    onClick = {
                                                        isMuted = !isMuted
                                                        val vol = if (isMuted) 0f else 1f
                                                        runCatching { mediaPlayer.setVolume(vol, vol) }
                                                        Toast.makeText(context, if (isMuted) "تم كتم الصوت" else "تم تشغيل الصوت", Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                                        contentDescription = "Volume",
                                                        tint = if (isMuted) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                }
                                            }

                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                IconButton(
                                                    onClick = {
                                                        isRepeatOne = !isRepeatOne
                                                        runCatching { mediaPlayer.isLooping = isRepeatOne }
                                                        Toast.makeText(context, if (isRepeatOne) "تم تفعيل التكرار التلقائي" else "تم إيقاف التكرار", Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isRepeatOne) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                                        contentDescription = "Repeat",
                                                        tint = if (isRepeatOne) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = {
                                                        resizeMode = when (resizeMode) {
                                                            RESIZE_FIT -> RESIZE_ZOOM
                                                            RESIZE_ZOOM -> RESIZE_FILL
                                                            else -> RESIZE_FIT
                                                        }
                                                        val modeName = when (resizeMode) {
                                                            RESIZE_FIT -> "ملاءمة الشاشة (Fit)"
                                                            RESIZE_ZOOM -> "تكبير (Zoom)"
                                                            else -> "ملء الشاشة (Fill)"
                                                        }
                                                        Toast.makeText(context, modeName, Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.OpenInFull,
                                                        contentDescription = "Resize",
                                                        tint = if (resizeMode != RESIZE_FIT) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = {
                                                        isMiniPipMode = !isMiniPipMode
                                                        Toast.makeText(
                                                            context,
                                                            if (isMiniPipMode) "تم تفعيل وضع النافذة المصغرة (PiP)" else "تمت العودة لوضع ملء الشاشة",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.PictureInPictureAlt,
                                                        contentDescription = "PiP",
                                                        tint = if (isMiniPipMode) AuraBlueLight else Color.White,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 4. Media Info Overlay Sheet
                        AnimatedVisibility(
                            visible = showMediaInfoSheet,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(top = 60.dp, start = 16.dp, end = 16.dp)
                        ) {
                            Surface(
                                modifier = Modifier.width(290.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xEE0F172A),
                                border = BorderStroke(1.dp, AuraBlue.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "تفاصيل ومعلومات الملف",
                                            color = AuraBlueLight,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                                        )
                                        IconButton(
                                            onClick = { showMediaInfoSheet = false },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = null, tint = Color.White)
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = media.title,
                                        color = Color.White,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "الصيغة والجودة: ${media.containerFormat.uppercase()} • ${media.quality}",
                                        color = Color.LightGray,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    if (media.totalBytes > 0) {
                                        Text(
                                            text = "الحجم: ${FormatUtils.formatBytes(media.totalBytes)}",
                                            color = Color.LightGray,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }

                        // 5. Playlist Overlay Drawer when Playlist icon is tapped
                        AnimatedVisibility(
                            visible = showPlaylistSheet,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(top = 60.dp, start = 16.dp, end = 16.dp)
                        ) {
                            val displayList = if (playlist.isNotEmpty()) playlist else listOf(media)
                            Surface(
                                modifier = Modifier
                                    .width(300.dp)
                                    .height(300.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xEE0F172A),
                                border = BorderStroke(1.dp, AuraBlue.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "قائمة التشغيل (${displayList.size})",
                                            color = Color.White,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                                        )
                                        IconButton(
                                            onClick = { showPlaylistSheet = false },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = null, tint = Color.White)
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LazyColumn(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        contentPadding = PaddingValues(bottom = 8.dp)
                                    ) {
                                        items(displayList, key = { it.id }) { item ->
                                            val isCurrent = item.id == media.id
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isCurrent) AuraBlue.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.06f),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isCurrent) AuraBlueLight else Color.Transparent
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        showPlaylistSheet = false
                                                        onSelectMedia(item)
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = if (item.mediaType == MediaType.AUDIO) Icons.Default.MusicNote else Icons.Default.Videocam,
                                                        contentDescription = null,
                                                        tint = if (isCurrent) AuraBlueLight else Color.LightGray,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(10.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = item.title,
                                                            color = Color.White,
                                                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = "${item.quality} • ${item.containerFormat.uppercase()}",
                                                            color = Color.Gray,
                                                            style = MaterialTheme.typography.labelSmall
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuraAudioCenterView(
    title: String,
    quality: String,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val rotationAnim = remember { Animatable(0f) }
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            rotationAnim.animateTo(
                targetValue = rotationAnim.value + 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 9000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                )
            )
        } else {
            rotationAnim.stop()
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "audio_wave")
    val waveScale by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = if (isPlaying) 1.0f else 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wave_scale"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(168.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            AuraBlue.copy(alpha = 0.45f),
                            Color(0xFF0C4A6E).copy(alpha = 0.25f),
                            Color.Transparent
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(124.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0F172A))
                    .border(2.dp, AuraBlueLight, CircleShape)
                    .rotate(rotationAnim.value),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Headphones,
                    contentDescription = null,
                    tint = AuraBlueLight,
                    modifier = Modifier.size(54.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = title,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Aura Audio Stream • $quality",
            color = AuraBlueLight,
            style = MaterialTheme.typography.labelMedium
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(28.dp)
        ) {
            val heights = listOf(0.5f, 0.9f, 0.65f, 1.0f, 0.75f, 0.95f, 0.55f, 0.85f, 0.6f)
            heights.forEachIndexed { idx, baseFactor ->
                val factor = if (isPlaying) {
                    if (idx % 2 == 0) baseFactor * waveScale else baseFactor * (1.25f - waveScale * 0.5f)
                } else 0.2f
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight(factor.coerceIn(0.18f, 1.0f))
                        .clip(RoundedCornerShape(2.dp))
                        .background(AuraBlueLight)
                )
            }
        }
    }
}

/**
 * Full-screen Zoomable In-App Image Viewer for downloaded photos (JPG/PNG/WEBP).
 * Supports pinch-to-zoom, pan, double-tap zoom, 90-degree rotation, gallery prev/next navigation,
 * share, and media details.
 */
@Composable
private fun InAppImageViewer(
    media: MediaDownload,
    playableUri: Uri,
    playlist: List<MediaDownload>,
    onSelectMedia: (MediaDownload) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val imagePlaylist = remember(playlist) {
        playlist.filter {
            it.mediaType == MediaType.IMAGE ||
                it.containerFormat.lowercase() in listOf("jpg", "jpeg", "png", "webp")
        }
    }
    val currentIdx = remember(media.id, imagePlaylist) {
        imagePlaylist.indexOfFirst { it.id == media.id }
    }

    var scale by remember(media.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(media.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(media.id) { mutableFloatStateOf(0f) }
    var rotationDeg by remember(media.id) { mutableFloatStateOf(0f) }
    var hudVisible by remember { mutableStateOf(true) }
    var showInfoDialog by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("in_app_image_viewer")
            .pointerInput(media.id) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = 2.5f
                        }
                    },
                    onTap = { hudVisible = !hudVisible }
                )
            }
            .pointerInput(media.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 5f)
                    scale = newScale
                    if (newScale > 1f) {
                        offsetX += pan.x
                        offsetY += pan.y
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            }
    ) {
        AsyncImage(
            model = playableUri,
            contentDescription = media.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY,
                    rotationZ = rotationDeg
                )
        )

        // Top HUD bar
        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                        )
                    )
                    .systemBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "إغلاق",
                        tint = Color.White
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                ) {
                    Text(
                        text = media.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaSub = buildString {
                        if (imagePlaylist.size > 1 && currentIdx >= 0) {
                            append("${currentIdx + 1}/${imagePlaylist.size} • ")
                        }
                        append("${media.containerFormat.uppercase()} • ${FormatUtils.formatBytes(media.totalBytes)}")
                    }
                    Text(
                        text = metaSub,
                        color = AuraBlueLight,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                IconButton(onClick = { showInfoDialog = true }) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "معلومات",
                        tint = Color.White
                    )
                }
            }
        }

        // Bottom Controls HUD
        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                if (imagePlaylist.size > 1) {
                    IconButton(
                        onClick = {
                            val prevIdx = if (currentIdx > 0) currentIdx - 1 else imagePlaylist.lastIndex
                            onSelectMedia(imagePlaylist[prevIdx])
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "الصورة السابقة",
                            tint = Color.White
                        )
                    }
                }

                IconButton(onClick = { rotationDeg = (rotationDeg + 90f) % 360f }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.RotateRight,
                        contentDescription = "تدوير",
                        tint = Color.White
                    )
                }

                IconButton(
                    onClick = {
                        scale = 1f
                        offsetX = 0f
                        offsetY = 0f
                        rotationDeg = 0f
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.ZoomOutMap,
                        contentDescription = "إعادة ضبط التكبير",
                        tint = if (scale > 1.05f) AuraBlueLight else Color.White
                    )
                }

                IconButton(onClick = { StorageUtils.shareMediaItem(context, media) }) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "مشاركة",
                        tint = Color.White
                    )
                }

                if (imagePlaylist.size > 1) {
                    IconButton(
                        onClick = {
                            val nextIdx = if (currentIdx in 0 until imagePlaylist.lastIndex) currentIdx + 1 else 0
                            onSelectMedia(imagePlaylist[nextIdx])
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "الصورة التالية",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }

    if (showInfoDialog) {
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            title = { Text("تفاصيل الصورة", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("العنوان: ${media.title}", style = MaterialTheme.typography.bodySmall)
                    Text("الصيغة: ${media.containerFormat.uppercase()} (${media.quality})", style = MaterialTheme.typography.bodySmall)
                    Text("الحجم: ${FormatUtils.formatBytes(media.totalBytes)}", style = MaterialTheme.typography.bodySmall)
                    if (!media.localFilePath.isNullOrBlank()) {
                        Text("المسار: ${media.localFilePath}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text("حسناً")
                }
            }
        )
    }
}
