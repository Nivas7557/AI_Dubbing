// File: MultiTrackTimelineLanes.kt
// Purpose: Modular Jetpack Compose lanes for the interactive multitrack timeline:
// real waveform tracks, draggable/trimmable dialogue clips, interactive pitch envelope lane,
// track header cells, and precision selected-clip inspector strip.
package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal val TIMELINE_HEADER_WIDTH: Dp = 124.dp
internal val TIMELINE_LANE_HEIGHT: Dp = 68.dp
internal val TIMELINE_PITCH_LANE_HEIGHT: Dp = 78.dp
internal val TIMELINE_RULER_HEIGHT: Dp = 32.dp

internal const val PITCH_MIN = 0.75f
internal const val PITCH_MAX = 1.35f

internal fun pitchRatioToSemitones(ratio: Float): Float =
    (12.0 * ln(ratio.coerceIn(0.5f, 2f).toDouble()) / ln(2.0)).toFloat()

internal fun snapTimeMs(rawMs: Long, snapStepMs: Long): Long {
    if (snapStepMs <= 0L) return rawMs
    return ((rawMs.toDouble() / snapStepMs).roundToLong()) * snapStepMs
}

@Composable
internal fun TrackHeaderCell(
    title: String,
    subtitle: String,
    accent: Color,
    trackKey: String?,
    laneHeight: Dp = TIMELINE_LANE_HEIGHT,
    mixState: TrackMixState? = null,
    isExpanded: Boolean = false,
    onSelectExpand: (() -> Unit)? = null,
    onToggleMute: (() -> Unit)? = null,
    onToggleSolo: (() -> Unit)? = null
) {
    val isMuted = trackKey != null && mixState != null && trackKey in mixState.mutedTracks
    val isSolo = trackKey != null && mixState != null && trackKey in mixState.soloTracks
    val safeTag = (trackKey ?: title).replace(Regex("[^a-zA-Z0-9_]"), "_").lowercase(Locale.US)

    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(laneHeight)
            .background(
                if (isExpanded) MaterialTheme.colorScheme.surfaceContainerHigh
                else Color.Transparent
            )
            .then(
                if (onSelectExpand != null) Modifier.clickable(onClick = onSelectExpand)
                else Modifier
            )
            .padding(start = 8.dp, end = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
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
            modifier = Modifier.padding(start = 8.dp)
        )
        if (onToggleMute != null && onToggleSolo != null) {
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
internal fun StemWaveformLane(
    label: String,
    active: Boolean,
    waveformBars: List<Float>,
    playheadFraction: Float,
    barColor: Color,
    onTapFraction: (Float) -> Unit
) {
    val activeColor = barColor.copy(alpha = if (active) 0.78f else 0.18f)
    val unplayedColor = barColor.copy(alpha = if (active) 0.36f else 0.12f)
    val guideColor = barColor.copy(alpha = if (active) 0.25f else 0.12f)

    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(TIMELINE_LANE_HEIGHT)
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
                .padding(horizontal = 2.dp, vertical = 10.dp)
        ) {
            val midY = size.height / 2f
            // Subtle center zero-crossing line
            drawLine(
                color = guideColor,
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1f
            )
            if (waveformBars.isNotEmpty()) {
                val barCount = waveformBars.size
                val step = size.width / barCount
                val barW = (step * 0.62f).coerceIn(2f, 8f)
                val playX = size.width * playheadFraction
                for (i in 0 until barCount) {
                    val x = i * step
                    val amp = waveformBars[i].coerceIn(0.06f, 1f)
                    val barH = size.height * amp
                    drawRoundRect(
                        color = if (x <= playX) activeColor else unplayedColor,
                        topLeft = Offset(x, midY - barH / 2f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            } else {
                // Pending state dashed baseline (no fake random peaks)
                drawLine(
                    color = guideColor,
                    start = Offset(0f, midY),
                    end = Offset(size.width, midY),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                )
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.88f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.padding(start = 6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 0.90f else 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
internal fun DraggableSpeakerLane(
    cues: List<DialogueSegmentEntity>,
    safeDurationMs: Long,
    currentPositionMs: Long,
    selectedSegmentId: Long?,
    dubWaveformBars: List<Float>,
    contentWidth: Dp,
    contentWidthPx: Float,
    snapStepMs: Long,
    laneColor: Color,
    laneMuted: Boolean,
    onSeekTo: (Long) -> Unit,
    onSelectCue: (DialogueSegmentEntity) -> Unit,
    onLivePreview: (String?) -> Unit,
    onCommitTiming: (Long, Long, Long) -> Unit
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(TIMELINE_LANE_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(safeDurationMs, contentWidthPx) {
                detectTapGestures { offset ->
                    val frac = (offset.x / contentWidthPx).coerceIn(0f, 1f)
                    onSeekTo((frac * safeDurationMs).toLong())
                }
            }
    ) {
        // Subtle vertical guide grid inside lane
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cols = 8
            val step = size.width / cols
            for (i in 1 until cols) {
                drawLine(
                    color = gridColor,
                    start = Offset(i * step, 0f),
                    end = Offset(i * step, size.height),
                    strokeWidth = 1f
                )
            }
        }

        cues.forEach { cue ->
            val isSelected = selectedSegmentId == cue.id
            var dragStartDeltaMs by remember(cue.id, cue.startMs) { mutableLongStateOf(0L) }
            var dragEndDeltaMs by remember(cue.id, cue.endMs) { mutableLongStateOf(0L) }

            val rawStart = (cue.startMs + dragStartDeltaMs).coerceIn(0L, (safeDurationMs - 250L).coerceAtLeast(0L))
            val rawEnd = (cue.endMs + dragEndDeltaMs).coerceIn(rawStart + 250L, safeDurationMs)
            val startFrac = (rawStart.toFloat() / safeDurationMs).coerceIn(0f, 1f)
            val endFrac = (rawEnd.toFloat() / safeDurationMs).coerceIn(startFrac + 0.015f, 1f)
            val xOffset = contentWidth * startFrac
            val clipWidth = (contentWidth * (endFrac - startFrac)).coerceAtLeast(44.dp)
            val isNow = currentPositionMs in rawStart..rawEnd
            val emo = EmotionTag.fromRaw(cue.emotion)

            // Slice real dubbed waveform bars matching this clip's span.
            val clipBars = remember(dubWaveformBars, rawStart, rawEnd, safeDurationMs) {
                if (dubWaveformBars.isEmpty()) emptyList()
                else {
                    val fromIdx = ((rawStart.toFloat() / safeDurationMs) * dubWaveformBars.size)
                        .toInt().coerceIn(0, dubWaveformBars.lastIndex)
                    val toIdx = ((rawEnd.toFloat() / safeDurationMs) * dubWaveformBars.size)
                        .toInt().coerceIn(fromIdx + 1, dubWaveformBars.size)
                    dubWaveformBars.subList(fromIdx, toIdx)
                }
            }

            val bgAlpha = when {
                laneMuted -> 0.14f
                isSelected -> 0.42f
                isNow -> 0.34f
                else -> 0.22f
            }
            val borderWidth = if (isSelected) 2.dp else if (isNow) 1.5.dp else 1.dp

            Surface(
                color = laneColor.copy(alpha = bgAlpha),
                border = BorderStroke(borderWidth, laneColor.copy(alpha = if (laneMuted) 0.32f else 0.90f)),
                shape = RoundedCornerShape(9.dp),
                modifier = Modifier
                    .offset(x = xOffset, y = 4.dp)
                    .width(clipWidth)
                    .height(TIMELINE_LANE_HEIGHT - 8.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .pointerInput(cue.id, cue.startMs, cue.endMs, safeDurationMs, contentWidthPx, snapStepMs) {
                        detectTapGestures {
                            onSelectCue(cue)
                            onSeekTo(cue.startMs)
                        }
                    }
                    .pointerInput(cue.id, cue.startMs, cue.endMs, safeDurationMs, contentWidthPx, snapStepMs) {
                        detectHorizontalDragGestures(
                            onDragStart = { onSelectCue(cue) },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val deltaMs = ((dragAmount / contentWidthPx) * safeDurationMs).roundToLong()
                                val proposedStart = cue.startMs + dragStartDeltaMs + deltaMs
                                val clipLen = (cue.endMs - cue.startMs).coerceAtLeast(250L)
                                val clampedStart = proposedStart.coerceIn(0L, (safeDurationMs - clipLen).coerceAtLeast(0L))
                                val snappedStart = snapTimeMs(clampedStart, snapStepMs)
                                    .coerceIn(0L, (safeDurationMs - clipLen).coerceAtLeast(0L))
                                dragStartDeltaMs = snappedStart - cue.startMs
                                dragEndDeltaMs = (snappedStart + clipLen) - cue.endMs
                                onLivePreview("${formatTimestampMs(snappedStart)} → ${formatTimestampMs(snappedStart + clipLen)}")
                            },
                            onDragEnd = {
                                val nextStart = (cue.startMs + dragStartDeltaMs).coerceIn(0L, (safeDurationMs - 250L).coerceAtLeast(0L))
                                val nextEnd = (cue.endMs + dragEndDeltaMs).coerceIn(nextStart + 250L, safeDurationMs)
                                dragStartDeltaMs = 0L
                                dragEndDeltaMs = 0L
                                onLivePreview(null)
                                onCommitTiming(cue.id, nextStart, nextEnd)
                            },
                            onDragCancel = {
                                dragStartDeltaMs = 0L
                                dragEndDeltaMs = 0L
                                onLivePreview(null)
                            }
                        )
                    }
                    .testTag("timeline_cue_${cue.orderIndex}")
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Subtle embedded dubbed waveform inside the clip body
                    if (clipBars.isNotEmpty()) {
                        Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 8.dp, horizontal = 4.dp)) {
                            val step = size.width / clipBars.size
                            val barW = (step * 0.58f).coerceIn(1.5f, 4f)
                            val midY = size.height / 2f
                            clipBars.forEachIndexed { idx, amp ->
                                val barH = size.height * amp.coerceIn(0.10f, 0.96f)
                                drawRoundRect(
                                    color = laneColor.copy(alpha = if (laneMuted) 0.14f else 0.34f),
                                    topLeft = Offset(idx * step, midY - barH / 2f),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(1f, 1f)
                                )
                            }
                        }
                    }

                    // Text + emotion + pitch readout
                    Column(
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = if (isSelected) 12.dp else 7.dp)
                    ) {
                        Text(
                            text = cue.dubbedText.ifBlank { cue.originalText }.ifBlank { "Cue ${cue.orderIndex + 1}" },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val pitchLabel = String.format(Locale.US, "%.2f×", cue.pitchScale)
                        Text(
                            text = "${emo.label} • $pitchLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = laneColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Left & right interactive trim handles when clip is selected
                    if (isSelected) {
                        TrimHandle(
                            alignment = Alignment.CenterStart,
                            accent = laneColor,
                            testTag = "timeline_trim_start_${cue.orderIndex}",
                            onDragDeltaPx = { dx ->
                                val deltaMs = ((dx / contentWidthPx) * safeDurationMs).roundToLong()
                                val nextStart = snapTimeMs(
                                    (cue.startMs + dragStartDeltaMs + deltaMs).coerceIn(0L, rawEnd - 250L),
                                    snapStepMs
                                ).coerceIn(0L, rawEnd - 250L)
                                dragStartDeltaMs = nextStart - cue.startMs
                                onLivePreview("Trim In: ${formatTimestampMs(nextStart)}")
                            },
                            onDragEnd = {
                                val nextStart = (cue.startMs + dragStartDeltaMs).coerceIn(0L, rawEnd - 250L)
                                dragStartDeltaMs = 0L
                                onLivePreview(null)
                                onCommitTiming(cue.id, nextStart, cue.endMs)
                            },
                            onDragCancel = {
                                dragStartDeltaMs = 0L
                                onLivePreview(null)
                            }
                        )
                        TrimHandle(
                            alignment = Alignment.CenterEnd,
                            accent = laneColor,
                            testTag = "timeline_trim_end_${cue.orderIndex}",
                            onDragDeltaPx = { dx ->
                                val deltaMs = ((dx / contentWidthPx) * safeDurationMs).roundToLong()
                                val nextEnd = snapTimeMs(
                                    (cue.endMs + dragEndDeltaMs + deltaMs).coerceIn(rawStart + 250L, safeDurationMs),
                                    snapStepMs
                                ).coerceIn(rawStart + 250L, safeDurationMs)
                                dragEndDeltaMs = nextEnd - cue.endMs
                                onLivePreview("Trim Out: ${formatTimestampMs(nextEnd)}")
                            },
                            onDragEnd = {
                                val nextEnd = (cue.endMs + dragEndDeltaMs).coerceIn(rawStart + 250L, safeDurationMs)
                                dragEndDeltaMs = 0L
                                onLivePreview(null)
                                onCommitTiming(cue.id, cue.startMs, nextEnd)
                            },
                            onDragCancel = {
                                dragEndDeltaMs = 0L
                                onLivePreview(null)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.TrimHandle(
    alignment: Alignment,
    accent: Color,
    testTag: String,
    onDragDeltaPx: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .align(alignment)
            .width(16.dp)
            .fillMaxHeight()
            .background(accent.copy(alpha = 0.85f))
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        onDragDeltaPx(dragAmount)
                    },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragCancel
                )
            }
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.onPrimary)
        )
    }
}

@Composable
internal fun PitchEnvelopeLane(
    cues: List<DialogueSegmentEntity>,
    safeDurationMs: Long,
    selectedSegmentId: Long?,
    contentWidth: Dp,
    contentWidthPx: Float,
    curveColor: Color,
    onSelectCue: (DialogueSegmentEntity) -> Unit,
    onLivePitchPreview: (String?) -> Unit,
    onCommitPitch: (Long, Float) -> Unit
) {
    val sorted = remember(cues) { cues.sortedBy { it.startMs } }
    val lineRefColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val fillStart = curveColor.copy(alpha = 0.28f)
    val fillEnd = curveColor.copy(alpha = 0.02f)

    // Store transient per-cue drag pitches locally so dragging feels instantaneous.
    val dragPitchOverrides = remember { androidx.compose.runtime.mutableStateMapOf<Long, Float>() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(TIMELINE_PITCH_LANE_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .testTag("timeline_pitch_lane")
    ) {
        // Curve + 1.00x unity reference line
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 10.dp)
        ) {
            val unityFrac = 1f - ((1.0f - PITCH_MIN) / (PITCH_MAX - PITCH_MIN))
            val unityY = size.height * unityFrac
            drawLine(
                color = lineRefColor,
                start = Offset(0f, unityY),
                end = Offset(size.width, unityY),
                strokeWidth = 1.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
            )

            if (sorted.isNotEmpty()) {
                val points = sorted.map { cue ->
                    val midMs = (cue.startMs + cue.endMs) / 2f
                    val x = (midMs / safeDurationMs).coerceIn(0f, 1f) * size.width
                    val p = (dragPitchOverrides[cue.id] ?: cue.pitchScale).coerceIn(PITCH_MIN, PITCH_MAX)
                    val yFrac = 1f - ((p - PITCH_MIN) / (PITCH_MAX - PITCH_MIN))
                    Offset(x, size.height * yFrac)
                }

                val curvePath = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        val prev = points[i - 1]
                        val curr = points[i]
                        val cx = (prev.x + curr.x) / 2f
                        cubicTo(cx, prev.y, cx, curr.y, curr.x, curr.y)
                    }
                }
                val areaPath = Path().apply {
                    addPath(curvePath)
                    lineTo(points.last().x, unityY)
                    lineTo(points.first().x, unityY)
                    close()
                }
                drawPath(
                    path = areaPath,
                    brush = Brush.verticalGradient(colors = listOf(fillStart, fillEnd))
                )
                drawPath(
                    path = curvePath,
                    color = curveColor,
                    style = Stroke(width = 3f, cap = StrokeCap.Round)
                )
            }
        }

        // Draggable pitch keyframe nodes per cue
        sorted.forEach { cue ->
            val midMs = (cue.startMs + cue.endMs) / 2f
            val xFrac = (midMs / safeDurationMs).coerceIn(0f, 1f)
            val pitchVal = (dragPitchOverrides[cue.id] ?: cue.pitchScale).coerceIn(PITCH_MIN, PITCH_MAX)
            val yFrac = 1f - ((pitchVal - PITCH_MIN) / (PITCH_MAX - PITCH_MIN))
            val isSelected = selectedSegmentId == cue.id
            val nodeX = (contentWidth * xFrac) - 24.dp
            val laneUsableHeight = TIMELINE_PITCH_LANE_HEIGHT - 20.dp
            val nodeY = 10.dp + (laneUsableHeight * yFrac) - 24.dp
            var startPitch by remember(cue.id) { mutableFloatStateOf(cue.pitchScale) }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset(x = nodeX, y = nodeY)
                    .size(48.dp)
                    .pointerInput(cue.id, cue.pitchScale) {
                        detectTapGestures { onSelectCue(cue) }
                    }
                    .pointerInput(cue.id, cue.pitchScale) {
                        detectDragGestures(
                            onDragStart = {
                                onSelectCue(cue)
                                startPitch = dragPitchOverrides[cue.id] ?: cue.pitchScale
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val current = dragPitchOverrides[cue.id] ?: startPitch
                                val deltaPitch = -(dragAmount.y / 140f) * (PITCH_MAX - PITCH_MIN)
                                val next = (current + deltaPitch).coerceIn(PITCH_MIN, PITCH_MAX)
                                dragPitchOverrides[cue.id] = next
                                val st = pitchRatioToSemitones(next)
                                val sign = if (st >= 0f) "+" else ""
                                onLivePitchPreview(
                                    String.format(Locale.US, "Pitch: %s%.1f st (%.2f×)", sign, st, next)
                                )
                            },
                            onDragEnd = {
                                val finalPitch = dragPitchOverrides.remove(cue.id) ?: cue.pitchScale
                                onLivePitchPreview(null)
                                onCommitPitch(cue.id, finalPitch)
                            },
                            onDragCancel = {
                                dragPitchOverrides.remove(cue.id)
                                onLivePitchPreview(null)
                            }
                        )
                    }
                    .semantics { contentDescription = "Adjust pitch for cue ${cue.orderIndex + 1}" }
                    .testTag("timeline_pitch_node_${cue.orderIndex}")
            ) {
                Surface(
                    color = if (isSelected) curveColor else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(if (isSelected) 2.dp else 1.5.dp, curveColor),
                    shape = CircleShape,
                    modifier = Modifier.size(if (isSelected) 16.dp else 12.dp)
                ) {}
            }
        }
    }
}

@Composable
internal fun SelectedClipInspector(
    cue: DialogueSegmentEntity,
    safeDurationMs: Long,
    onNudgeTiming: (Long, Long) -> Unit,
    onPitchChange: (Float) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onOpenCurveEditor: (() -> Unit)?,
    onClose: () -> Unit
) {
    val st = pitchRatioToSemitones(cue.pitchScale)
    val sign = if (st >= 0f) "+" else ""
    var sliderPitch by remember(cue.id, cue.pitchScale) { mutableFloatStateOf(cue.pitchScale) }
    var sliderSpeed by remember(cue.id, cue.speakingRate) { mutableFloatStateOf(cue.speakingRate) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("timeline_clip_inspector")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cue.dubbedText.ifBlank { cue.originalText }.ifBlank { "Cue #${cue.orderIndex + 1}" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val durSec = ((cue.endMs - cue.startMs).coerceAtLeast(0L)) / 1000f
                    Text(
                        text = String.format(
                            Locale.US,
                            "%s → %s (%.1fs) • %s",
                            formatTimestampMs(cue.startMs),
                            formatTimestampMs(cue.endMs),
                            durSec,
                            EmotionTag.fromRaw(cue.emotion).label
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                OutlinedButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Done", style = MaterialTheme.typography.labelSmall)
                }
            }

            // Timing nudge buttons (-100ms / +100ms)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(
                    onClick = {
                        val len = (cue.endMs - cue.startMs).coerceAtLeast(250L)
                        val ns = (cue.startMs - 100L).coerceAtLeast(0L)
                        onNudgeTiming(ns, (ns + len).coerceAtMost(safeDurationMs))
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("timeline_nudge_left")
                ) {
                    Text("◀ -100ms", style = MaterialTheme.typography.labelSmall)
                }
                FilledTonalButton(
                    onClick = {
                        val len = (cue.endMs - cue.startMs).coerceAtLeast(250L)
                        val ns = (cue.startMs + 100L).coerceAtMost((safeDurationMs - len).coerceAtLeast(0L))
                        onNudgeTiming(ns, (ns + len).coerceAtMost(safeDurationMs))
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("timeline_nudge_right")
                ) {
                    Text("+100ms ▶", style = MaterialTheme.typography.labelSmall)
                }
                if (onOpenCurveEditor != null) {
                    FilledTonalButton(
                        onClick = onOpenCurveEditor,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("timeline_open_curve_editor")
                    ) {
                        Icon(StudioIcons.ShowChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Curve", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Compact inline Pitch & Speed controls
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Pitch", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = String.format(Locale.US, "%s%.1fst", sign, pitchRatioToSemitones(sliderPitch)),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    Slider(
                        value = sliderPitch,
                        onValueChange = { sliderPitch = it },
                        onValueChangeFinished = { onPitchChange(sliderPitch) },
                        valueRange = PITCH_MIN..PITCH_MAX,
                        modifier = Modifier.testTag("timeline_inspector_pitch_slider")
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Speed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = String.format(Locale.US, "%.2f×", sliderSpeed),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Slider(
                        value = sliderSpeed,
                        onValueChange = { sliderSpeed = it },
                        onValueChangeFinished = { onSpeedChange(sliderSpeed) },
                        valueRange = 0.70f..1.45f,
                        modifier = Modifier.testTag("timeline_inspector_speed_slider")
                    )
                }
            }
        }
    }
}
