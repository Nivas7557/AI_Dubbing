// File: MultiTrackTimeline.kt
// Purpose: Interactive Jetpack Compose multi-track studio timeline combining real audio wave tracks,
// draggable/trimmable dialogue clips, an interactive pitch modulation envelope lane, playhead scrubbing,
// Snap toggle, zoom controls (Fit/2x/4x/8x), Mute/Solo/Volume controls, and clip inspector drawer.
package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.VideoMetadataInspector
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.formatTimestampMs
import com.example.media.TrackMixState
import com.example.ui.theme.StudioIcons
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private data class TimelineSpeakerTrack(
    val speakerId: String,
    val cues: List<DialogueSegmentEntity>,
    val colorSlot: Int
)

/**
 * Interactive DAW-style multi-track timeline showing Original Audio waveform, Clean BGM Stem
 * waveform, per-speaker draggable/trimmable dialogue clips, and a draggable Pitch Curve lane.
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
    waveforms: VideoMetadataInspector.TimelineWaveforms = VideoMetadataInspector.TimelineWaveforms(),
    isPlaying: Boolean = false,
    onUpdateSegmentTiming: ((Long, Long, Long) -> Unit)? = null,
    onUpdateSegmentPitch: ((Long, Float) -> Unit)? = null,
    onUpdateSegmentSpeed: ((Long, Float) -> Unit)? = null,
    onOpenCurveEditor: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val safeDurationMs = durationMs.coerceAtLeast(
        segments.maxOfOrNull { it.endMs }?.coerceAtLeast(2000L) ?: 5000L
    )
    var zoomFactor by remember { mutableFloatStateOf(1f) }
    var snapEnabled by remember { mutableStateOf(true) }
    var showTranscript by remember { mutableStateOf(true) }
    var expandedTrackKey by remember { mutableStateOf<String?>(null) }
    var selectedSegmentId by remember { mutableStateOf<Long?>(null) }
    var liveGestureLabel by remember { mutableStateOf<String?>(null) }
    val horizontalScroll = rememberScrollState()

    val frameMs = (1000f / videoFps.coerceIn(15f, 120f)).roundToLong().coerceAtLeast(16L)
    val snapStepMs = when {
        !snapEnabled -> 0L
        zoomFactor >= 4f -> frameMs
        else -> 100L
    }

    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary
    )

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

    val speakerColorMap = remember(speakerTracks) {
        speakerTracks.associate { it.speakerId to palette[it.colorSlot % palette.size] }
    }

    val selectedCue = remember(segments, selectedSegmentId) {
        segments.firstOrNull { it.id == selectedSegmentId }
    }

    val hasMixChanges = mixState.mutedTracks.isNotEmpty() ||
        mixState.soloTracks.isNotEmpty() ||
        mixState.trackVolumes.isNotEmpty()

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("multi_track_timeline_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            // Top header bar: Title + Timecode / Live gesture readout + Reset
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
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatTimestampMs(currentPositionMs)} / ${formatTimestampMs(safeDurationMs)} • ${videoFps.roundToInt()} FPS • ${segments.size} cue(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (liveGestureLabel != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = liveGestureLabel.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                } else if (hasMixChanges) {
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

            // Zoom + Snap toolbar
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                listOf(1f to "Fit", 2f to "2×", 4f to "4×", 8f to "8×").forEach { (zoomVal, label) ->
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
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                        )
                    }
                }
                Surface(
                    color = if (snapEnabled) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (snapEnabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable { snapEnabled = !snapEnabled }
                        .testTag("timeline_snap_toggle")
                ) {
                    Text(
                        text = if (snapEnabled) {
                            if (zoomFactor >= 4f) "Snap Frame" else "Snap 0.1s"
                        } else {
                            "Snap Off"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (snapEnabled) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (snapEnabled) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
                Surface(
                    color = if (showTranscript) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (showTranscript) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable { showTranscript = !showTranscript }
                        .testTag("timeline_transcript_toggle")
                ) {
                    Text(
                        text = if (showTranscript) "Transcript ON" else "Transcript OFF",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (showTranscript) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (showTranscript) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }

            // Main Pinned-Header + Scrollable-Lanes Matrix
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            ) {
                val laneViewportWidth = (maxWidth - TIMELINE_HEADER_WIDTH).coerceAtLeast(160.dp)
                val contentWidth = laneViewportWidth * zoomFactor
                val density = LocalDensity.current
                val contentWidthPx = with(density) { contentWidth.toPx() }.coerceAtLeast(1f)
                val playheadFraction = (currentPositionMs.toFloat() / safeDurationMs.toFloat()).coerceIn(0f, 1f)

                Row(modifier = Modifier.fillMaxWidth()) {
                    // Left pinned track headers column
                    Column(
                        modifier = Modifier
                            .width(TIMELINE_HEADER_WIDTH)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(TIMELINE_RULER_HEIGHT)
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
                            subtitle = if (waveforms.originalBars.isNotEmpty()) "Wave ready" else "Source audio",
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

                        if (segments.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            TrackHeaderCell(
                                title = "Pitch Mod",
                                subtitle = "Drag nodes ↕",
                                accent = MaterialTheme.colorScheme.tertiary,
                                trackKey = null,
                                laneHeight = TIMELINE_PITCH_LANE_HEIGHT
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
                                    .height(TIMELINE_RULER_HEIGHT)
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
                                val totalSec = (safeDurationMs / 1000f).coerceAtLeast(1f)
                                val majorStepSec = when {
                                    totalSec / zoomFactor > 60f -> 15
                                    totalSec / zoomFactor > 25f -> 5
                                    totalSec / zoomFactor > 10f -> 2
                                    else -> 1
                                }
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val minorSteps = if (zoomFactor >= 4f) 4 else 2
                                    var sec = 0
                                    while (sec <= totalSec.toInt() + 1) {
                                        val x = ((sec * 1000f) / safeDurationMs) * size.width
                                        if (x <= size.width) {
                                            val isMajor = sec % majorStepSec == 0
                                            drawLine(
                                                color = rulerTickColor.copy(alpha = if (isMajor) 0.78f else 0.30f),
                                                start = Offset(x, if (isMajor) size.height * 0.28f else size.height * 0.58f),
                                                end = Offset(x, size.height),
                                                strokeWidth = if (isMajor) 2f else 1f
                                            )
                                            if (zoomFactor >= 2f && sec < totalSec.toInt() + 1) {
                                                for (sub in 1 until minorSteps) {
                                                    val sx = (((sec + sub / minorSteps.toFloat()) * 1000f) / safeDurationMs) * size.width
                                                    if (sx <= size.width) {
                                                        drawLine(
                                                            color = rulerTickColor.copy(alpha = 0.20f),
                                                            start = Offset(sx, size.height * 0.72f),
                                                            end = Offset(sx, size.height),
                                                            strokeWidth = 1f
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        sec++
                                    }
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
                                    sec += majorStepSec
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            // Lane 1: Original Audio real waveform
                            StemWaveformLane(
                                label = "Original Audio",
                                active = mixState.effectiveGain(TrackMixState.ORIGINAL_TRACK_KEY) > 0.01f,
                                waveformBars = waveforms.originalBars,
                                playheadFraction = playheadFraction,
                                barColor = MaterialTheme.colorScheme.outline,
                                onTapFraction = { f -> onSeekTo((f * safeDurationMs).toLong()) }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                            // Lane 2: Isolated Clean BGM waveform
                            StemWaveformLane(
                                label = if (hasCleanBgm) "Isolated BGM Stem" else "BGM Stem (auto-isolates)",
                                active = hasCleanBgm && mixState.effectiveGain(TrackMixState.BGM_TRACK_KEY) > 0.01f,
                                waveformBars = waveforms.bgmBars,
                                playheadFraction = playheadFraction,
                                barColor = MaterialTheme.colorScheme.secondary,
                                onTapFraction = { f -> onSeekTo((f * safeDurationMs).toLong()) }
                            )

                            // Lanes 3+: Draggable/trimmable speaker dialogue clip lanes
                            speakerTracks.forEach { spkTrack ->
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                val laneColor = palette[spkTrack.colorSlot % palette.size]
                                val laneMuted = mixState.effectiveGain(spkTrack.speakerId) <= 0.01f
                                DraggableSpeakerLane(
                                    cues = spkTrack.cues,
                                    safeDurationMs = safeDurationMs,
                                    currentPositionMs = currentPositionMs,
                                    selectedSegmentId = selectedSegmentId,
                                    dubWaveformBars = waveforms.dubBars,
                                    contentWidth = contentWidth,
                                    contentWidthPx = contentWidthPx,
                                    snapStepMs = snapStepMs,
                                    laneColor = laneColor,
                                    laneMuted = laneMuted,
                                    onSeekTo = onSeekTo,
                                    onSelectCue = { cue ->
                                        selectedSegmentId = cue.id
                                        onCueClick(cue)
                                    },
                                    onLivePreview = { label -> liveGestureLabel = label },
                                    onCommitTiming = { id, ns, ne ->
                                        onUpdateSegmentTiming?.invoke(id, ns, ne)
                                    }
                                )
                            }

                            // Bottom Lane: Interactive Pitch Modulation Envelope Curve
                            if (segments.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                PitchEnvelopeLane(
                                    cues = segments,
                                    safeDurationMs = safeDurationMs,
                                    selectedSegmentId = selectedSegmentId,
                                    contentWidth = contentWidth,
                                    contentWidthPx = contentWidthPx,
                                    curveColor = MaterialTheme.colorScheme.tertiary,
                                    onSelectCue = { cue ->
                                        selectedSegmentId = cue.id
                                        onSeekTo(cue.startMs)
                                    },
                                    onLivePitchPreview = { label -> liveGestureLabel = label },
                                    onCommitPitch = { id, pitch ->
                                        onUpdateSegmentPitch?.invoke(id, pitch)
                                    }
                                )
                            }
                        }

                        // Playhead vertical line + triangle cap spanning all lanes
                        val totalLaneHeight = TIMELINE_RULER_HEIGHT +
                            (TIMELINE_LANE_HEIGHT * (2 + speakerTracks.size)) +
                            (if (segments.isNotEmpty()) TIMELINE_PITCH_LANE_HEIGHT else 0.dp) +
                            (speakerTracks.size + 3).dp
                        val playheadOffsetDp = (contentWidth * playheadFraction) - 6.dp
                        Box(
                            modifier = Modifier
                                .offset(x = playheadOffsetDp)
                                .width(12.dp)
                                .height(totalLaneHeight)
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val cx = size.width / 2f
                                val cap = Path().apply {
                                    moveTo(0f, 0f)
                                    lineTo(size.width, 0f)
                                    lineTo(cx, 12f)
                                    close()
                                }
                                drawPath(path = cap, color = playheadColor)
                                drawLine(
                                    color = playheadColor,
                                    start = Offset(cx, 10f),
                                    end = Offset(cx, size.height),
                                    strokeWidth = 3f
                                )
                            }
                        }
                    }
                }
            }

            // Expandable Volume slider drawer for whichever track header was tapped
            AnimatedVisibility(
                visible = expandedTrackKey != null,
                enter = fadeIn(spring()) + expandVertically(spring()),
                exit = fadeOut(spring()) + shrinkVertically(spring())
            ) {
                val key = expandedTrackKey ?: return@AnimatedVisibility
                val displayName = when (key) {
                    TrackMixState.ORIGINAL_TRACK_KEY -> "Original Audio"
                    TrackMixState.BGM_TRACK_KEY -> "Clean BGM Stem"
                    else -> key
                }
                val vol = mixState.trackVolumes[key] ?: 1.0f
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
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
                                fontWeight = FontWeight.Bold,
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

            // Precision Selected-Clip Timing, Pitch & Speed Inspector
            AnimatedVisibility(
                visible = selectedCue != null,
                enter = fadeIn(spring()) + expandVertically(spring()),
                exit = fadeOut(spring()) + shrinkVertically(spring())
            ) {
                val cue = selectedCue ?: return@AnimatedVisibility
                SelectedClipInspector(
                    cue = cue,
                    safeDurationMs = safeDurationMs,
                    onNudgeTiming = { ns, ne -> onUpdateSegmentTiming?.invoke(cue.id, ns, ne) },
                    onPitchChange = { p -> onUpdateSegmentPitch?.invoke(cue.id, p) },
                    onSpeedChange = { s -> onUpdateSegmentSpeed?.invoke(cue.id, s) },
                    onOpenCurveEditor = onOpenCurveEditor,
                    onClose = { selectedSegmentId = null }
                )
            }

            // Real-time Synchronized Transcript with live spoken-word karaoke highlighting
            if (segments.isNotEmpty()) {
                AnimatedVisibility(
                    visible = showTranscript,
                    enter = fadeIn(spring()) + expandVertically(spring()),
                    exit = fadeOut(spring()) + shrinkVertically(spring())
                ) {
                    SynchronizedTranscriptCard(
                        segments = segments,
                        currentPositionMs = currentPositionMs,
                        isPlaying = isPlaying,
                        onSeekTo = onSeekTo,
                        speakerColorMap = speakerColorMap,
                        initialExpanded = false
                    )
                }
            }

            if (speakerTracks.isEmpty()) {
                Text(
                    text = "Analyze or auto-detect cues first to unlock draggable dialogue clips & pitch modulation on the timeline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (selectedCue == null) {
                Text(
                    text = "Tip: Drag clips left/right to align timing, tap a clip to trim edges, or drag Pitch Mod nodes up/down.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
