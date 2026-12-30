// File: PlayerLabDeck.kt
// Purpose: Hosts the pinned original-ratio video preview deck (live captions, maximize button,
// waveform scrub bar, Original/Dub+BGM/Dub Only monitor), the fullscreen theater preview dialog,
// and the Open-Source Offline Models reference card.
package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.domain.model.formatTimestampMs
import com.example.media.ActiveAudioTrack
import com.example.media.PlayerPlaybackState
import com.example.ui.theme.StudioIcons
import kotlin.math.abs

private fun resolveEffectiveAspectRatio(
    liveRatio: Float,
    fallbackWidth: Int,
    fallbackHeight: Int
): Float {
    if (liveRatio.isFinite() && liveRatio > 0.1f) {
        return liveRatio.coerceIn(0.35f, 3.0f)
    }
    if (fallbackWidth > 0 && fallbackHeight > 0) {
        return (fallbackWidth.toFloat() / fallbackHeight.toFloat()).coerceIn(0.35f, 3.0f)
    }
    return 16f / 9f
}

private fun formatAspectRatioLabel(ratio: Float): String {
    val presets = listOf(
        16f / 9f to "16:9",
        9f / 16f to "9:16",
        4f / 3f to "4:3",
        3f / 4f to "3:4",
        1f to "1:1",
        4f / 5f to "4:5",
        5f / 4f to "5:4",
        21f / 9f to "21:9",
        9f / 21f to "9:21"
    )
    val nearest = presets.minByOrNull { abs(it.first - ratio) }
    if (nearest != null && abs(nearest.first - ratio) <= 0.08f) {
        return nearest.second
    }
    return String.format(java.util.Locale.US, "%.2f:1", ratio)
}

/**
 * Frozen (non-scrolling) top studio preview deck preserving the video's exact original
 * aspect ratio (`RESIZE_MODE_FIT`), with a maximize button for fullscreen preview,
 * live subtitle overlay, transport controls, waveform scrub bar, 3-way audio monitor toggle
 * (Original / Dub + BGM / Dub Only), and vocal-removal status pill.
 */
@OptIn(UnstableApi::class)
@Composable
fun FrozenVideoPreviewDeck(
    videoPlayer: ExoPlayer,
    playbackState: PlayerPlaybackState,
    fallbackVideoWidth: Int,
    fallbackVideoHeight: Int,
    isFullscreenOpen: Boolean,
    activeSubtitleText: String?,
    isColabRemuxed: Boolean,
    isIsolatingBgm: Boolean,
    isStereoBgmIsolated: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectTrack: (ActiveAudioTrack) -> Unit,
    onReIsolateBgm: () -> Unit,
    onMaximize: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveRatio = resolveEffectiveAspectRatio(
        liveRatio = playbackState.videoAspectRatio,
        fallbackWidth = fallbackVideoWidth,
        fallbackHeight = fallbackVideoHeight
    )
    val ratioLabel = formatAspectRatioLabel(effectiveRatio)

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Card(
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = CardDefaults.cardColors(containerColor = Color.Black),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                // Keep exact original aspect ratio while capping extreme vertical heights in inline mode.
                val containerRatio = if (effectiveRatio < 1f) {
                    effectiveRatio.coerceAtLeast(0.75f)
                } else {
                    effectiveRatio
                }
                BoxWithConstraints(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 300.dp)
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                        .background(Color.Black)
                        .clickable { onTogglePlayPause() }
                ) {
                    val naturalHeight = maxWidth / containerRatio
                    val frameModifier = if (naturalHeight > maxHeight) {
                        Modifier
                            .height(maxHeight)
                            .aspectRatio(effectiveRatio, matchHeightConstraintsFirst = true)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(effectiveRatio)
                    }

                    if (!isFullscreenOpen) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(naturalHeight.coerceIn(160.dp, maxHeight))
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    PlayerView(ctx).apply {
                                        player = videoPlayer
                                        useController = false
                                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                                    }
                                },
                                update = { view ->
                                    view.player = videoPlayer
                                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                },
                                modifier = frameModifier
                            )
                        }
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(naturalHeight.coerceIn(160.dp, maxHeight))
                                .background(Color.Black)
                        ) {
                            Text(
                                text = "Preview maximized",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.65f)
                            )
                        }
                    }

                    // Top-left original aspect ratio badge
                    Surface(
                        color = Color.Black.copy(alpha = 0.62f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = ratioLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }

                    // Top-right Maximize / Fullscreen button (48dp touch target)
                    IconButton(
                        onClick = onMaximize,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .testTag("maximize_preview_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color.Black.copy(alpha = 0.62f), CircleShape)
                        ) {
                            Icon(
                                imageVector = StudioIcons.Fullscreen,
                                contentDescription = "Maximize video preview",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.48f))
                                .clickable { onSkipBy(-5_000L) }
                                .testTag("skip_back_5s_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.Replay5,
                                contentDescription = "Back 5 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
                                .clickable { onTogglePlayPause() }
                                .testTag("play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) {
                                    StudioIcons.Pause
                                } else {
                                    Icons.Rounded.PlayArrow
                                },
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.48f))
                                .clickable { onSkipBy(5_000L) }
                                .testTag("skip_forward_5s_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.Forward5,
                                contentDescription = "Forward 5 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // Live synced subtitle overlay inside bottom of video frame
                    if (!activeSubtitleText.isNullOrBlank()) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = activeSubtitleText,
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // Compact waveform + scrub bar docked directly beneath video
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = formatTimestampMs(playbackState.currentPositionMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        AudioWaveformVisualizer(
                            isPlaying = playbackState.isPlaying,
                            activeColor = when (playbackState.activeTrack) {
                                ActiveAudioTrack.ORIGINAL -> MaterialTheme.colorScheme.secondary
                                ActiveAudioTrack.AI_DUBBED -> MaterialTheme.colorScheme.primary
                                ActiveAudioTrack.DUB_ONLY -> MaterialTheme.colorScheme.tertiary
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(18.dp)
                        )
                        Text(
                            text = formatTimestampMs(playbackState.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val maxDur = playbackState.durationMs.coerceAtLeast(1000L).toFloat()
                    Slider(
                        value = playbackState.currentPositionMs.toFloat().coerceIn(0f, maxDur),
                        onValueChange = { onSeekTo(it.toLong()) },
                        valueRange = 0f..maxDur,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .testTag("player_seek_slider")
                    )
                }
            }
        }

        // 3-Way Studio Monitor Toggle: Original | Dub + BGM | Dub Only
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = playbackState.activeTrack == ActiveAudioTrack.ORIGINAL,
                onClick = { onSelectTrack(ActiveAudioTrack.ORIGINAL) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                modifier = Modifier.testTag("track_toggle_original")
            ) {
                Text("Original", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            SegmentedButton(
                selected = playbackState.activeTrack == ActiveAudioTrack.AI_DUBBED,
                onClick = { onSelectTrack(ActiveAudioTrack.AI_DUBBED) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                enabled = playbackState.hasDubTrack,
                modifier = Modifier.testTag("track_toggle_dubbed")
            ) {
                Text("Dub+BGM", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            SegmentedButton(
                selected = playbackState.activeTrack == ActiveAudioTrack.DUB_ONLY,
                onClick = { onSelectTrack(ActiveAudioTrack.DUB_ONLY) },
                shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                enabled = playbackState.hasDubTrack && !isColabRemuxed,
                modifier = Modifier.testTag("track_toggle_dub_only")
            ) {
                Text("Dub Only", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }

        // Slim Vocal-Removal Status Strip
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    when {
                        isColabRemuxed -> {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Demucs GPU stem active — original voice stripped",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        isIsolatingBgm -> {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Removing original voice & isolating clean BGM...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        playbackState.hasCleanBgm -> {
                            Icon(
                                imageVector = StudioIcons.VoiceOverOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isStereoBgmIsolated) {
                                    "Original voice muted · Clean stereo BGM ready"
                                } else {
                                    "Original voice muted · Mono vocal-band BGM active"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = StudioIcons.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Dub preview mutes original video audio",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (!isColabRemuxed && !isIsolatingBgm) {
                    IconButton(
                        onClick = onReIsolateBgm,
                        modifier = Modifier.testTag("reisolate_bgm_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Re-isolate clean BGM",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }
            }
        }
    }
}

/**
 * Edge-to-edge maximized video preview preserving the exact original video aspect ratio
 * with tap-to-toggle transport controls, live subtitles, scrub bar, and audio monitor switch.
 */
@OptIn(UnstableApi::class)
@Composable
fun FullscreenVideoPreviewDialog(
    title: String,
    videoPlayer: ExoPlayer,
    playbackState: PlayerPlaybackState,
    fallbackVideoWidth: Int,
    fallbackVideoHeight: Int,
    activeSubtitleText: String?,
    isColabRemuxed: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectTrack: (ActiveAudioTrack) -> Unit,
    onDismiss: () -> Unit
) {
    val effectiveRatio = resolveEffectiveAspectRatio(
        liveRatio = playbackState.videoAspectRatio,
        fallbackWidth = fallbackVideoWidth,
        fallbackHeight = fallbackVideoHeight
    )
    val ratioLabel = formatAspectRatioLabel(effectiveRatio)
    var controlsVisible by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { controlsVisible = !controlsVisible }
        ) {
            // Exact original aspect ratio fullscreen PlayerView
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = videoPlayer
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                    }
                },
                update = { view ->
                    view.player = videoPlayer
                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                },
                modifier = Modifier.fillMaxSize()
            )

            // Synced subtitle overlay always visible above controls (or near bottom if controls hidden)
            if (!activeSubtitleText.isNullOrBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.76f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(
                            start = 20.dp,
                            end = 20.dp,
                            bottom = if (controlsVisible) 152.dp else 28.dp
                        )
                ) {
                    Text(
                        text = activeSubtitleText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.72f),
                                    Color.Transparent,
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.85f)
                                )
                            )
                        )
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                ) {
                    // Top bar: Ratio pill + Title + Minimize button
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = ratioLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("minimize_preview_button")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(Color.White.copy(alpha = 0.16f), CircleShape)
                            ) {
                                Icon(
                                    imageVector = StudioIcons.FullscreenExit,
                                    contentDescription = "Minimize video preview",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    // Center transport controls
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.56f))
                                .clickable { onSkipBy(-5_000L) }
                                .testTag("fullscreen_skip_back_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.Replay5,
                                contentDescription = "Back 5 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.92f))
                                .clickable { onTogglePlayPause() }
                                .testTag("fullscreen_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) {
                                    StudioIcons.Pause
                                } else {
                                    Icons.Rounded.PlayArrow
                                },
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.56f))
                                .clickable { onSkipBy(5_000L) }
                                .testTag("fullscreen_skip_forward_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.Forward5,
                                contentDescription = "Forward 5 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    // Bottom scrub bar + 3-way audio monitor toggle
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = formatTimestampMs(playbackState.currentPositionMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            val maxDur = playbackState.durationMs.coerceAtLeast(1000L).toFloat()
                            Slider(
                                value = playbackState.currentPositionMs.toFloat().coerceIn(0f, maxDur),
                                onValueChange = { onSeekTo(it.toLong()) },
                                valueRange = 0f..maxDur,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(32.dp)
                                    .testTag("fullscreen_seek_slider")
                            )
                            Text(
                                text = formatTimestampMs(playbackState.durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.85f)
                            )
                        }

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = playbackState.activeTrack == ActiveAudioTrack.ORIGINAL,
                                onClick = { onSelectTrack(ActiveAudioTrack.ORIGINAL) },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                            ) {
                                Text("Original", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                            SegmentedButton(
                                selected = playbackState.activeTrack == ActiveAudioTrack.AI_DUBBED,
                                onClick = { onSelectTrack(ActiveAudioTrack.AI_DUBBED) },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                                enabled = playbackState.hasDubTrack
                            ) {
                                Text("Dub+BGM", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                            SegmentedButton(
                                selected = playbackState.activeTrack == ActiveAudioTrack.DUB_ONLY,
                                onClick = { onSelectTrack(ActiveAudioTrack.DUB_ONLY) },
                                shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                                enabled = playbackState.hasDubTrack && !isColabRemuxed
                            ) {
                                Text("Dub Only", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Informative guide highlighting open-source, unlimited, one-time-download
 * offline voice models suitable for Telugu/Indic & global dubbing.
 */
@Composable
fun OpenSourceOfflineModelsCard(
    onOpenModelManager: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Open-Source Offline Models (No API Limits)",
                    style = MaterialTheme.typography.titleSmall
                )
            }
            OfflineModelRow(
                name = "VoxDub Minor Offline Engine (0 MB)",
                note = "Built-in zero-quota Android Neural TTS + continuous pitch/formant/vibrato modulation."
            )
            OfflineModelRow(
                name = "Piper TTS Telugu ONNX (Maya / Padmavathi / Venkatesh)",
                note = "Verified one-time HuggingFace downloads (31–63 MB) with zero API limits."
            )
            OfflineModelRow(
                name = "Qwen3-TTS 1.7B Telugu / IndicF5 + Seed-VC + MuseTalk v1.5 (Free GPU)",
                note = "Cross-lingual actor voice clone (x-vector + te2dev), smart timing & ~80% T4 lip-sync."
            )
            OfflineModelRow(
                name = "Custom AI Engine (One-Time URL / File)",
                note = "Download any HTTPS .onnx/.tflite/.bin/.gguf model or import from phone storage."
            )
            if (onOpenModelManager != null) {
                FilledTonalButton(
                    onClick = onOpenModelManager,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("open_model_downloader_button")
                ) {
                    Text("Open Model Downloader & Settings")
                }
            }
        }
    }
}

@Composable
private fun OfflineModelRow(name: String, note: String) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
