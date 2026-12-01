@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.PlayerRepeatMode
import com.example.ui.components.AppTopBar
import com.example.ui.util.FormatUtils
import com.example.ui.viewmodel.PlayerViewModel

@Composable
fun AudioPlayerScreen(
    playerViewModel: PlayerViewModel,
    onBackClick: () -> Unit
) {
    val isPlaying by playerViewModel.isPlaying.collectAsStateWithLifecycle()
    val playbackState by playerViewModel.playbackState.collectAsStateWithLifecycle()
    val currentPosition by playerViewModel.currentPosition.collectAsStateWithLifecycle()
    val duration by playerViewModel.duration.collectAsStateWithLifecycle()
    val currentMedia by playerViewModel.currentMediaItem.collectAsStateWithLifecycle()
    val repeatMode by playerViewModel.repeatMode.collectAsStateWithLifecycle()
    val isShuffleEnabled by playerViewModel.isShuffleEnabled.collectAsStateWithLifecycle()
    val playbackSpeed by playerViewModel.playbackSpeed.collectAsStateWithLifecycle()
    val resumePromptPos by playerViewModel.resumePromptPosition.collectAsStateWithLifecycle()

    val context = androidx.compose.ui.platform.LocalContext.current
    val isAudioEnded = playbackState == androidx.media3.common.Player.STATE_ENDED || (duration > 0 && currentPosition >= duration - 800L)
    var isDraggingAudioSlider by remember { mutableStateOf(false) }
    var draggingAudioPos by remember { mutableFloatStateOf(0f) }

    var resolvedDurationMs by remember(currentMedia?.id, currentMedia?.durationMs) {
        androidx.compose.runtime.mutableLongStateOf(currentMedia?.durationMs?.takeIf { it > 0L } ?: com.example.ui.util.AudioMetadataUtils.getCachedDurationMs(currentMedia?.id ?: "") ?: 0L)
    }

    LaunchedEffect(currentMedia?.id, currentMedia?.durationMs) {
        val media = currentMedia
        if (media != null && resolvedDurationMs <= 0L) {
            resolvedDurationMs = com.example.ui.util.AudioMetadataUtils.getEffectiveDurationMs(context, media)
        }
    }

    val effectiveAudioDuration = if (duration > 0L) duration else resolvedDurationMs

    var showSpeedMenu by remember { mutableStateOf(false) }

    // Vinyl spinning rotation animation when playing
    val infiniteTransition = rememberInfiniteTransition(label = "disc_rotation")
    val rotationAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "angle"
    )

    BackHandler {
        onBackClick()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("audio_player_screen")
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            AppTopBar(
                title = stringResource(R.string.audio_player_title),
                onBackClick = onBackClick,
                isCloseAction = true,
                actions = {
                    // Playback speed selector
                    Box {
                        IconButton(
                            onClick = { showSpeedMenu = true },
                            modifier = Modifier.testTag("audio_speed_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = stringResource(R.string.player_speed),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        DropdownMenu(
                            expanded = showSpeedMenu,
                            onDismissRequest = { showSpeedMenu = false }
                        ) {
                            listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "${speed}x",
                                            fontWeight = if (playbackSpeed == speed) FontWeight.Bold else FontWeight.Normal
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
            )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            // Vinyl Disc Artwork with ambient glow
            Box(
                modifier = Modifier
                    .size(210.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.surfaceVariant,
                                MaterialTheme.colorScheme.surface
                            )
                        )
                    )
                    .rotate(if (isPlaying) rotationAngle else 0f),
                contentAlignment = Alignment.Center
            ) {
                // Outer vinyl grooves
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.85f),
                    modifier = Modifier.size(190.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        // Inner album label
                        Box(
                            modifier = Modifier
                                .size(75.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.GraphicEq else Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Track Titles & Artist
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = currentMedia?.title ?: "No Track Playing",
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = if (currentMedia?.artist?.isNotBlank() == true) currentMedia?.artist!! else stringResource(R.string.audio_unknown_artist),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                if (currentMedia?.album?.isNotBlank() == true) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = currentMedia?.album!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Scrubber Slider & Timers
            Column(modifier = Modifier.fillMaxWidth()) {
                val activeAudioDisplayPos = if (isDraggingAudioSlider) draggingAudioPos.toLong() else currentPosition
                val sliderValue = if (isDraggingAudioSlider) draggingAudioPos else (if (effectiveAudioDuration > 0) currentPosition.toFloat() else 0f)
                val maxSliderValue = if (effectiveAudioDuration > 0) effectiveAudioDuration.toFloat() else 1f

                Slider(
                    value = sliderValue.coerceIn(0f, maxSliderValue),
                    onValueChange = { newPos ->
                        isDraggingAudioSlider = true
                        draggingAudioPos = newPos
                    },
                    onValueChangeFinished = {
                        playerViewModel.seekTo(draggingAudioPos.toLong())
                        isDraggingAudioSlider = false
                    },
                    valueRange = 0f..maxSliderValue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("audio_seek_slider"),
                    thumb = {
                        // Sleek, modern 15dp circle thumb
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(2.dp, MaterialTheme.colorScheme.onPrimary, CircleShape)
                        )
                    },
                    track = { sliderState ->
                        SliderDefaults.Track(
                            sliderState = sliderState,
                            modifier = Modifier.height(3.5.dp),
                            colors = SliderDefaults.colors(
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            drawStopIndicator = null
                        )
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = FormatUtils.formatDuration(activeAudioDisplayPos),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = FormatUtils.formatDuration(effectiveAudioDuration),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Playback Buttons Controls - Lifted safely above navigation bars
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Shuffle toggle
                IconButton(
                    onClick = { playerViewModel.toggleShuffle() },
                    modifier = Modifier.testTag("audio_shuffle_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = stringResource(if (isShuffleEnabled) R.string.shuffle_mode_on else R.string.shuffle_mode_off),
                        tint = if (isShuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Previous track
                IconButton(
                    onClick = { playerViewModel.previousTrack() },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("audio_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(32.dp)
                    )
                }

                // Big Play / Pause / Replay FAB
                IconButton(
                    onClick = {
                        if (isAudioEnded) {
                            playerViewModel.replay()
                        } else {
                            playerViewModel.togglePlayPause()
                        }
                    },
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .testTag("audio_play_pause_button")
                ) {
                    Icon(
                        imageVector = when {
                            isAudioEnded -> Icons.Default.Replay
                            isPlaying -> Icons.Default.Pause
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = when {
                            isAudioEnded -> stringResource(R.string.player_replay)
                            isPlaying -> stringResource(R.string.action_pause)
                            else -> stringResource(R.string.action_play)
                        },
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(40.dp)
                    )
                }

                // Next track
                IconButton(
                    onClick = { playerViewModel.nextTrack() },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("audio_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(32.dp)
                    )
                }

                // Repeat Mode toggle
                IconButton(
                    onClick = { playerViewModel.toggleRepeat() },
                    modifier = Modifier.testTag("audio_repeat_button")
                ) {
                    Icon(
                        imageVector = when (repeatMode) {
                            PlayerRepeatMode.ONE -> Icons.Default.RepeatOne
                            else -> Icons.Default.Repeat
                        },
                        contentDescription = when (repeatMode) {
                            PlayerRepeatMode.OFF -> stringResource(R.string.repeat_mode_off)
                            PlayerRepeatMode.ONE -> stringResource(R.string.repeat_mode_one)
                            PlayerRepeatMode.ALL -> stringResource(R.string.repeat_mode_all)
                        },
                        tint = if (repeatMode != PlayerRepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    // Resume Playback Prompt Banner (if saved position exists)
    resumePromptPos?.let { pos ->
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.95f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp, start = 20.dp, end = 20.dp)
                .testTag("audio_resume_prompt_banner")
        ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.player_resume_prompt, FormatUtils.formatDuration(pos)),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { playerViewModel.resumeFromSavedPosition() },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("audio_resume_confirm_button")
                    ) {
                        Text(stringResource(R.string.player_resume_action), fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { playerViewModel.restartFromBeginning() },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("audio_resume_restart_button")
                    ) {
                        Text(stringResource(R.string.player_restart_action))
                    }
                    IconButton(
                        onClick = { playerViewModel.dismissResumePrompt() },
                        modifier = Modifier.size(28.dp).testTag("audio_resume_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.action_cancel),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
