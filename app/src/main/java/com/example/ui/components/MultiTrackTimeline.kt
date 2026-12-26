// File: MultiTrackTimeline.kt
// Purpose: Interactive Jetpack Compose multi-track studio timeline for managing Original Audio,
// Clean BGM Stem, and per-speaker dubbed voice tracks with real-time Mute, Solo, Volume & scrubbing.
package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.EmotionTag
import com.example.domain.model.formatTimestampMs
import com.example.media.TrackMixState
import com.example.ui.theme.StudioIcons
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

private val HEADER_WIDTH: Dp = 132.dp
private val LANE_HEIGHT: Dp = 74.dp
private val RULER_HEIGHT: Dp = 32.dp

private data class TimelineSpeakerTrack(
    val speakerId: String,
    val cues: List<DialogueSegmentEntity>,
    val colorSlot: Int
)

/**
 * Displays a scrollable, zoomable DAW-style multi-track timeline showing Original Audio,
 * Clean BGM Stem, and one lane per dubbed speaker with live Mute / Solo / Volume controls.
 */
@Composable
fun MultiTrackTimelineCard(
    durationMs: Long,
    currentPositionMs: Long,
    videoFps: Float,
    segments: List<DialogueSegmentEntity>,
    hasCleanBgm: Boolean,
    mixState: TrackMixState,
    onSeekTo: (Long) -> Unit,
    onToggleMute: (String) -> Unit,
    onToggleSolo: (String) -> Unit,
    onVolumeChange: (String, Float) -> Unit,
    onResetMix: () -> Unit,
    onCueClick: (DialogueSegmentEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDurationMs = durationMs.coerceAtLeast(
        segments.maxOfOrNull { it.endMs }?.coerceAtLeast(2000L) ?: 5000L
    )
    var zoomFactor by remember { mutableFloatStateOf(1f) }
    var expandedTrackKey by remember { mutableStateOf<String?>(null) }
    val horizontalScroll = rememberScrollState()

    val speakerTracks = remember(segments) {
        segments.groupBy { it.speakerId.ifBlank { "Speaker 1" } }
            .entries
            .mapIndexed { idx, (speaker, cues) ->
                TimelineSpeakerTrack(
                    speakerId = speaker,
                    cues = cues.sortedBy { it.startMs },
                    colorSlot = idx
                )
            }
    }

    val hasMixChanges = mixState.mutedTracks.isNotEmpty() ||
        mixState.soloTracks.isNotEmpty() ||
        mixState.trackVolumes.isNotEmpty()

    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.primaryContainer
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .fillMaxWidth()
            .testTag("multi_track_timeline_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            // Top header bar: Title + Timecode + Reset
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = StudioIcons.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Multi-Track Timeline",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatTimestampMs(currentPositionMs)} / ${formatTimestampMs(safeDurationMs)} • ${videoFps.roundToInt()} FPS • ${speakerTracks.size} voice track(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (hasMixChanges) {
                    FilledTonalButton(
                        onClick = onResetMix,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("timeline_reset_button")
                    ) {
                        Text("Reset", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Zoom selector chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Zoom",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                listOf(1f to "Fit", 2f to "2×", 4f to "4×").forEach { (zoomVal, label) ->
                    val selected = abs(zoomFactor - zoomVal) < 0.05f
                    Surface(
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(50))
                            .clickable { zoomFactor = zoomVal }
                            .testTag("timeline_zoom_${label.lowercase(Locale.US)}")
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "Tap track for vol",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            // Main Pinned-Header + Scrollable-Lanes Matrix
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            ) {
                val laneViewportWidth = (maxWidth - HEADER_WIDTH).coerceAtLeast(160.dp)
                val contentWidth = laneViewportWidth * zoomFactor
                val density = LocalDensity.current
                val contentWidthPx = with(density) { contentWidth.toPx() }.coerceAtLeast(1f)
                val playheadFraction = (currentPositionMs.toFloat() / safeDurationMs.toFloat()).coerceIn(0f, 1f)

                Row(modifier = Modifier.fillMaxWidth()) {
                    // Left pinned track headers column
                    Column(
                        modifier = Modifier
                            .width(HEADER_WIDTH)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(RULER_HEIGHT)
                                .padding(horizontal = 8.dp)
                        ) {
                            Text(
                                text = "TRACKS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        TrackHeaderCell(
                            title = "Original",
                            subtitle = "Source audio",
                            accent = MaterialTheme.colorScheme.outline,
                            trackKey = TrackMixState.ORIGINAL_TRACK_KEY,
                            mixState = mixState,
                            isExpanded = expandedTrackKey == TrackMixState.ORIGINAL_TRACK_KEY,
                            onSelectExpand = {
                                expandedTrackKey = if (expandedTrackKey == TrackMixState.ORIGINAL_TRACK_KEY) null else TrackMixState.ORIGINAL_TRACK_KEY
                            },
                            onToggleMute = { onToggleMute(TrackMixState.ORIGINAL_TRACK_KEY) },
                            onToggleSolo = { onToggleSolo(TrackMixState.ORIGINAL_TRACK_KEY) }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        TrackHeaderCell(
                            title = "Clean BGM",
                            subtitle = if (hasCleanBgm) "Stem ready" else "Pending",
                            accent = MaterialTheme.colorScheme.secondary,
                            trackKey = TrackMixState.BGM_TRACK_KEY,
                            mixState = mixState,
                            isExpanded = expandedTrackKey == TrackMixState.BGM_TRACK_KEY,
                            onSelectExpand = {
                                expandedTrackKey = if (expandedTrackKey == TrackMixState.BGM_TRACK_KEY) null else TrackMixState.BGM_TRACK_KEY
                            },
                            onToggleMute = { onToggleMute(TrackMixState.BGM_TRACK_KEY) },
                            onToggleSolo = { onToggleSolo(TrackMixState.BGM_TRACK_KEY) }
                        )

                        speakerTracks.forEach { spkTrack ->
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            val color = palette[spkTrack.colorSlot % palette.size]
                            TrackHeaderCell(
                                title = spkTrack.speakerId,
                                subtitle = "${spkTrack.cues.size} cue(s)",
                                accent = color,
                                trackKey = spkTrack.speakerId,
                                mixState = mixState,
                                isExpanded = expandedTrackKey == spkTrack.speakerId,
                                onSelectExpand = {
                                    expandedTrackKey = if (expandedTrackKey == spkTrack.speakerId) null else spkTrack.speakerId
                                },
                                onToggleMute = { onToggleMute(spkTrack.speakerId) },
                                onToggleSolo = { onToggleSolo(spkTrack.speakerId) }
                            )
                        }
                    }

                    // Right horizontally scrollable timeline lanes + playhead overlay
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(horizontalScroll)
                    ) {
                        val playheadColor = MaterialTheme.colorScheme.error
                        val rulerTickColor = MaterialTheme.colorScheme.onSurfaceVariant

                        Column(modifier = Modifier.width(contentWidth)) {
                            // Interactive Time Ruler (tap or drag to scrub playhead)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(RULER_HEIGHT)
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .pointerInput(safeDurationMs, contentWidthPx) {
                                        detectTapGestures { offset ->
                                            val frac = (offset.x / contentWidthPx).coerceIn(0f, 1f)
                                            onSeekTo((frac * safeDurationMs).toLong())
                                        }
                                    }
                                    .pointerInput(safeDurationMs, contentWidthPx) {
                                        detectHorizontalDragGestures { change, _ ->
                                            change.consume()
                                            val frac = (change.position.x / contentWidthPx).coerceIn(0f, 1f)
                                            onSeekTo((frac * safeDurationMs).toLong())
                                        }
                                    }
                                    .testTag("timeline_ruler_scrubber")
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val totalSec = (safeDurationMs / 1000f).coerceAtLeast(1f)
                                    val majorStepSec = when {
                                        totalSec / zoomFactor > 60f -> 15
                                        totalSec / zoomFactor > 25f -> 5
                                        totalSec / zoomFactor > 10f -> 2
                                        else -> 1
                                    }
                                    var sec = 0
                                    while (sec <= totalSec.toInt() + 1) {
                                        val x = ((sec * 1000f) / safeDurationMs) * size.width
                                        if (x <= size.width) {
                                            val isMajor = sec % majorStepSec == 0
                                            drawLine(
                                                color = rulerTickColor.copy(alpha = if (isMajor) 0.7f else 0.25f),
                                                start = Offset(x, if (isMajor) size.height * 0.3f else size.height * 0.6f),
                                                end = Offset(x, size.height),
                                                strokeWidth = if (isMajor) 2f else 1f
                                            )
                                        }
                                        sec++
                                    }
                                }
                                // Time labels across major ticks
                                val totalSec = (safeDurationMs / 1000f).coerceAtLeast(1f)
                                val labelStepSec = when {
                                    totalSec / zoomFactor > 60f -> 15
                                    totalSec / zoomFactor > 25f -> 5
                                    totalSec / zoomFactor > 10f -> 2
                                    else -> 1
                                }
                                var sec = 0
                                while (sec <= totalSec.toInt()) {
                                    val xDp = contentWidth * ((sec * 1000f) / safeDurationMs)
                                    Text(
                                        text = "${sec}s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.offset(x = xDp + 3.dp, y = 2.dp)
                                    )
                                    sec += labelStepSec
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            // Lane 1: Original Audio stem bar
                            StemWaveformLane(
                                label = "Original Video Audio",
                                active = mixState.effectiveGain(TrackMixState.ORIGINAL_TRACK_KEY) > 0.01f,
                                barColor = MaterialTheme.colorScheme.outline,
                                seed = 1,
                                onTapFraction = { f -> onSeekTo((f * safeDurationMs).toLong()) }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                            // Lane 2: Isolated Clean BGM stem bar
                            StemWaveformLane(
                                label = if (hasCleanBgm) "Isolated Piano / BGM Stem" else "BGM Stem (auto-isolates)",
                                active = hasCleanBgm && mixState.effectiveGain(TrackMixState.BGM_TRACK_KEY) > 0.01f,
                                barColor = MaterialTheme.colorScheme.secondary,
                                seed = 5,
                                onTapFraction = { f -> onSeekTo((f * safeDurationMs).toLong()) }
                            )

                            // Lanes 3+: Per-speaker dubbed cue blocks
                            speakerTracks.forEach { spkTrack ->
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                val laneColor = palette[spkTrack.colorSlot % palette.size]
                                val laneMuted = mixState.effectiveGain(spkTrack.speakerId) <= 0.01f
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(LANE_HEIGHT)
                                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                                        .pointerInput(safeDurationMs, contentWidthPx) {
                                            detectTapGestures { offset ->
                                                val frac = (offset.x / contentWidthPx).coerceIn(0f, 1f)
                                                onSeekTo((frac * safeDurationMs).toLong())
                                            }
                                        }
                                ) {
                                    spkTrack.cues.forEach { cue ->
                                        val startFrac = (cue.startMs.toFloat() / safeDurationMs).coerceIn(0f, 1f)
                                        val endFrac = (cue.endMs.toFloat() / safeDurationMs).coerceIn(startFrac + 0.02f, 1f)
                                        val xOffset = contentWidth * startFrac
                                        val clipWidth = (contentWidth * (endFrac - startFrac)).coerceAtLeast(36.dp)
                                        val isNow = currentPositionMs in cue.startMs..cue.endMs
                                        val emo = EmotionTag.fromRaw(cue.emotion)

                                        Surface(
                                            color = laneColor.copy(alpha = if (laneMuted) 0.16f else if (isNow) 0.38f else 0.24f),
                                            border = BorderStroke(
                                                width = if (isNow) 1.5.dp else 1.dp,
                                                color = if (isNow) laneColor else laneColor.copy(alpha = if (laneMuted) 0.35f else 0.72f)
                                            ),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .offset(x = xOffset, y = 4.dp)
                                                .width(clipWidth)
                                                .height(LANE_HEIGHT - 8.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onCueClick(cue) }
                                                .testTag("timeline_cue_${cue.orderIndex}")
                                        ) {
                                            Column(
                                                verticalArrangement = Arrangement.Center,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(horizontal = 6.dp)
                                            ) {
                                                Text(
                                                    text = cue.dubbedText.ifBlank { cue.originalText }.ifBlank { "Cue ${cue.orderIndex + 1}" },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = emo.label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = laneColor,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Vertical playhead line overlay spanning ruler + all lanes
                        val playheadOffsetDp = contentWidth * playheadFraction
                        Box(
                            modifier = Modifier
                                .offset(x = playheadOffsetDp)
                                .width(2.dp)
                                .height(RULER_HEIGHT + (LANE_HEIGHT * (2 + speakerTracks.size)) + (speakerTracks.size + 2).dp)
                                .background(playheadColor)
                        )
                    }
                }
            }

            // Expandable Volume slider drawer for whichever track header was tapped
            AnimatedVisibility(visible = expandedTrackKey != null) {
                val key = expandedTrackKey ?: return@AnimatedVisibility
                val displayName = when (key) {
                    TrackMixState.ORIGINAL_TRACK_KEY -> "Original Audio"
                    TrackMixState.BGM_TRACK_KEY -> "Clean BGM Stem"
                    else -> key
                }
                val vol = mixState.trackVolumes[key] ?: 1.0f
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "$displayName Volume",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${(vol * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = vol,
                            onValueChange = { onVolumeChange(key, it) },
                            valueRange = 0f..1f,
                            modifier = Modifier.testTag("timeline_volume_slider")
                        )
                    }
                }
            }

            if (speakerTracks.isEmpty()) {
                Text(
                    text = "Analyze or auto-detect cues first to populate dubbed voice tracks on the timeline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TrackHeaderCell(
    title: String,
    subtitle: String,
    accent: Color,
    trackKey: String,
    mixState: TrackMixState,
    isExpanded: Boolean,
    onSelectExpand: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSolo: () -> Unit
) {
    val isMuted = trackKey in mixState.mutedTracks
    val isSolo = trackKey in mixState.soloTracks
    val safeTag = trackKey.replace(Regex("[^a-zA-Z0-9_]"), "_").lowercase(Locale.US)

    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(LANE_HEIGHT)
            .background(
                if (isExpanded) MaterialTheme.colorScheme.surfaceContainerHigh
                else Color.Transparent
            )
            .clickable(onClick = onSelectExpand)
            .padding(start = 6.dp, end = 2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 7.dp)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start
        ) {
            MiniMixToggle(
                label = "M",
                active = isMuted,
                activeBg = MaterialTheme.colorScheme.errorContainer,
                activeFg = MaterialTheme.colorScheme.onErrorContainer,
                description = "Mute $title",
                testTag = "track_mute_$safeTag",
                onClick = onToggleMute
            )
            MiniMixToggle(
                label = "S",
                active = isSolo,
                activeBg = MaterialTheme.colorScheme.primaryContainer,
                activeFg = MaterialTheme.colorScheme.onPrimaryContainer,
                description = "Solo $title",
                testTag = "track_solo_$safeTag",
                onClick = onToggleSolo
            )
        }
    }
}

@Composable
private fun MiniMixToggle(
    label: String,
    active: Boolean,
    activeBg: Color,
    activeFg: Color,
    description: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        color = if (active) activeBg else MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(width = 24.dp, height = 22.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description }
            .testTag(testTag)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (active) activeFg else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StemWaveformLane(
    label: String,
    active: Boolean,
    barColor: Color,
    seed: Int,
    onTapFraction: (Float) -> Unit
) {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(LANE_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onTapFraction(frac)
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 10.dp)
        ) {
            val barCount = (size.width / 10f).toInt().coerceIn(24, 160)
            val step = size.width / barCount
            val barW = (step * 0.55f).coerceAtLeast(2f)
            val midY = size.height / 2f
            for (i in 0 until barCount) {
                val wave = abs(sin((i + seed * 3) * 0.43f) * 0.65f + sin((i + seed) * 0.17f) * 0.35f)
                val barH = (size.height * wave.coerceIn(0.16f, 0.96f))
                drawRoundRect(
                    color = barColor.copy(alpha = if (active) 0.42f else 0.14f),
                    topLeft = Offset(i * step, midY - barH / 2f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.padding(start = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 0.88f else 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
