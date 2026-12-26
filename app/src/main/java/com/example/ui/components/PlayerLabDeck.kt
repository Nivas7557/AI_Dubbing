// File: PlayerLabDeck.kt
// Purpose: Hosts the pinned 16:9 video preview deck (live captions, waveform scrub bar,
// Original/Dub+BGM/Dub Only monitor) and the Open-Source Offline Models reference card.
package com.example.ui.components

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.VoiceOverOff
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.domain.model.formatTimestampMs
import com.example.media.ActiveAudioTrack
import com.example.media.PlayerPlaybackState

/**
 * Frozen (non-scrolling) top studio preview deck with live subtitle overlay,
 * transport controls, waveform scrub bar, 3-way audio monitor toggle
 * (Original / Dub + BGM / Dub Only), and vocal-removal status pill.
 */
@OptIn(UnstableApi::class)
@Composable
fun FrozenVideoPreviewDeck(
    videoPlayer: ExoPlayer,
    playbackState: PlayerPlaybackState,
    activeSubtitleText: String?,
    isColabRemuxed: Boolean,
    isIsolatingBgm: Boolean,
    isStereoBgmIsolated: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectTrack: (ActiveAudioTrack) -> Unit,
    onReIsolateBgm: () -> Unit,
    modifier: Modifier = Modifier
) {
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
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                        .clickable { onTogglePlayPause() }
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                player = videoPlayer
                                useController = false
                            }
                        },
                        update = { view -> view.player = videoPlayer },
                        modifier = Modifier.fillMaxSize()
                    )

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
                                imageVector = Icons.Rounded.Replay5,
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
                                    Icons.Rounded.Pause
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
                                imageVector = Icons.Rounded.Forward5,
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
                                imageVector = Icons.Rounded.VoiceOverOff,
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
                                imageVector = Icons.Rounded.MusicNote,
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
                    imageVector = Icons.Rounded.AutoAwesome,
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
                name = "AI4Bharat IndicF5 (MIT)",
                note = "Best for Telugu 1:1 zero-shot cloning from 3–10s sample. Active in Option 2 GPU worker."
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
