// File: PitchCurveEditor.kt
// Purpose: Interactive word-by-word pitch/speed/loudness curve editor drawn over real audio
// waveforms, plus the NeuralEngineTuningCard for timber warmth, air, breath, and diffusion steps.
package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.EmotionTag
import com.example.domain.model.NeuralEngineTuning
import com.example.domain.model.NeuralTuningPreset
import com.example.domain.model.SegmentWaveformData
import com.example.domain.model.WordContourShape
import com.example.domain.model.WordInflectionEffect
import com.example.domain.model.WordInflectionPoint
import com.example.domain.model.buildDefaultWordInflections
import com.example.domain.model.decodeWordInflections
import com.example.domain.model.formatTimestampMs
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN_WORD_PITCH = 0.70f
private const val MAX_WORD_PITCH = 1.35f
private const val MIN_WORD_SPEED = 0.65f
private const val MAX_WORD_SPEED = 1.45f

@Composable
fun WordPitchCurveEditorCard(
    segments: List<DialogueSegmentEntity>,
    segmentWaveforms: Map<Long, SegmentWaveformData>,
    activePositionMs: Long,
    isPlaying: Boolean,
    isBusy: Boolean,
    onRequestWaveform: (DialogueSegmentEntity) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSelectCueSeek: (Long) -> Unit,
    onSaveCurve: (segmentId: Long, points: List<WordInflectionPoint>, reRender: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    if (segments.isEmpty()) return

    var selectedSegmentId by remember(segments.first().id) {
        mutableStateOf(segments.first().id)
    }

    val selectedIndex = segments.indexOfFirst { it.id == selectedSegmentId }.let { idx ->
        if (idx >= 0) idx else 0
    }
    val selectedSegment = segments[selectedIndex]
    val waveformData = segmentWaveforms[selectedSegment.id]

    LaunchedEffect(selectedSegment.id, waveformData == null) {
        if (waveformData == null) {
            onRequestWaveform(selectedSegment)
        }
    }

    var editablePoints by remember(
        selectedSegment.id,
        selectedSegment.dubbedText,
        selectedSegment.inflectionCurveJson
    ) {
        mutableStateOf(
            decodeWordInflections(
                json = selectedSegment.inflectionCurveJson,
                fallbackText = selectedSegment.dubbedText,
                fallbackEmotion = EmotionTag.fromRaw(selectedSegment.emotion),
                fallbackPitch = selectedSegment.pitchScale,
                fallbackEnergy = selectedSegment.energyLevel,
                fallbackSpeed = selectedSegment.speakingRate
            )
        )
    }

    var selectedWordIndex by remember(selectedSegment.id) { mutableIntStateOf(0) }
    var hasUnsavedEdits by remember(selectedSegment.id, selectedSegment.inflectionCurveJson) {
        mutableStateOf(false)
    }
    var canvasScrubMode by remember { mutableStateOf(false) }
    var showOriginalRefWave by remember { mutableStateOf(false) }

    LaunchedEffect(editablePoints.size) {
        if (editablePoints.isNotEmpty() && selectedWordIndex !in editablePoints.indices) {
            selectedWordIndex = 0
        }
    }

    val activePlayheadSeg = segments.firstOrNull { activePositionMs in it.startMs..it.endMs }
    val segDurMs = (selectedSegment.endMs - selectedSegment.startMs).coerceAtLeast(1L)
    val playheadFrac = if (activePositionMs in selectedSegment.startMs..selectedSegment.endMs) {
        ((activePositionMs - selectedSegment.startMs).toFloat() / segDurMs.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            // Header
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
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Word & Sub-Word Pitch/Speed Curve",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Drag start/end inside any word • Linear, Exponential, S-Curve, Punch->Drop",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    color = if (hasUnsavedEdits) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = if (hasUnsavedEdits) "Edited" else "Cue ${selectedIndex + 1}/${segments.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasUnsavedEdits) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Cue selector pills
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                segments.forEachIndexed { idx, seg ->
                    val isSelected = seg.id == selectedSegment.id
                    val isPlayingCue = activePlayheadSeg?.id == seg.id
                    val previewWord = seg.dubbedText.trim().split(Regex("\\s+")).take(3).joinToString(" ")
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            selectedSegmentId = seg.id
                            onSelectCueSeek(seg.startMs)
                        },
                        label = {
                            Text(
                                text = "${idx + 1}. ${formatTimestampMs(seg.startMs)} • $previewWord",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        leadingIcon = if (isPlayingCue) {
                            {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        } else null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("curve_cue_chip_$idx")
                    )
                }
            }

            if (editablePoints.isEmpty()) {
                Text(
                    text = "This dialogue cue has no words to edit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                // Interactive Sub-Word Pitch, Speed & Loudness Envelope Canvas
                val primaryColor = MaterialTheme.colorScheme.primary
                val secondaryColor = MaterialTheme.colorScheme.secondary
                val tertiaryColor = MaterialTheme.colorScheme.tertiary
                val errorColor = MaterialTheme.colorScheme.error
                val outlineColor = MaterialTheme.colorScheme.outlineVariant
                val surfaceDark = MaterialTheme.colorScheme.surfaceContainerLowest

                Surface(
                    color = surfaceDark,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, outlineColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp)
                    ) {
                        val minColumnDp = 76.dp
                        val computedWidth = maxOf(maxWidth, minColumnDp * editablePoints.size)
                        val scrollState = rememberScrollState()

                        Column(
                            modifier = Modifier
                                .horizontalScroll(scrollState)
                                .width(computedWidth)
                        ) {
                            // Interactive Waveform & Curve Toolbar
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (playheadFrac == null) {
                                                onSelectCueSeek(selectedSegment.startMs)
                                            }
                                            onTogglePlayPause()
                                        },
                                        modifier = Modifier.testTag("curve_play_cue_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying && playheadFrac != null) {
                                                StudioIcons.Pause
                                            } else {
                                                Icons.Rounded.PlayArrow
                                            },
                                            contentDescription = "Audition cue waveform",
                                            tint = primaryColor
                                        )
                                    }
                                    FilterChip(
                                        selected = canvasScrubMode,
                                        onClick = { canvasScrubMode = !canvasScrubMode },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = StudioIcons.TouchApp,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = if (canvasScrubMode) "Scrubbing Audio" else "Edit Curve",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        },
                                        modifier = Modifier.testTag("waveform_scrub_mode_chip")
                                    )
                                }

                                if (waveformData?.hasDubAudio == true && waveformData.referenceBars.isNotEmpty()) {
                                    FilterChip(
                                        selected = showOriginalRefWave,
                                        onClick = { showOriginalRefWave = !showOriginalRefWave },
                                        label = {
                                            Text(
                                                text = if (showOriginalRefWave) "Original Voice" else "Dubbed Voice",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        },
                                        modifier = Modifier.testTag("waveform_source_toggle_chip")
                                    )
                                } else {
                                    Text(
                                        text = when {
                                            waveformData == null -> "Loading waveform..."
                                            waveformData.hasDubAudio -> "Dub Waveform"
                                            waveformData.primaryBars.isNotEmpty() -> "Actor Speech Wave"
                                            else -> "No audio wave"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(end = 6.dp)
                                    )
                                }
                            }

                            // Legend bar inside canvas header
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                            ) {
                                CurveLegendDot("Pitch Ramp", primaryColor)
                                CurveLegendDot("Loudness", secondaryColor)
                                CurveLegendDot("Speed", tertiaryColor)
                                CurveLegendDot("Speech Wave", primaryColor.copy(alpha = 0.45f))
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(186.dp)
                                    .pointerInput(selectedSegment.id, editablePoints.size, canvasScrubMode) {
                                        val count = editablePoints.size
                                        if (count == 0) return@pointerInput
                                        val topPad = 18.dp.toPx()
                                        val bottomPad = 18.dp.toPx()
                                        val usableH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                                        val colW = size.width.toFloat() / count

                                        fun xToWordIdx(x: Float): Int =
                                            (x / colW).toInt().coerceIn(0, count - 1)

                                        fun isRightHalfInCol(x: Float, idx: Int): Boolean {
                                            val localX = (x - idx * colW) / colW
                                            return localX > 0.52f
                                        }

                                        fun yToPitch(y: Float): Float {
                                            val norm = 1f - ((y - topPad) / usableH).coerceIn(0f, 1f)
                                            return (MIN_WORD_PITCH + norm * (MAX_WORD_PITCH - MIN_WORD_PITCH))
                                                .coerceIn(MIN_WORD_PITCH, MAX_WORD_PITCH)
                                        }

                                        detectTapGestures { offset ->
                                            val idx = xToWordIdx(offset.x)
                                            selectedWordIndex = idx
                                            if (canvasScrubMode) {
                                                val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                                val seekMs = selectedSegment.startMs + (frac * segDurMs).toLong()
                                                onSelectCueSeek(seekMs)
                                            } else {
                                                val tappedPitch = yToPitch(offset.y)
                                                val editTail = isRightHalfInCol(offset.x, idx)
                                                editablePoints = editablePoints.mapIndexed { i, pt ->
                                                    if (i != idx) pt
                                                    else if (editTail && pt.contourShape != WordContourShape.STEADY) {
                                                        pt.copy(endPitchMultiplier = tappedPitch)
                                                    } else if (pt.contourShape == WordContourShape.STEADY) {
                                                        pt.copy(pitchMultiplier = tappedPitch, endPitchMultiplier = tappedPitch)
                                                    } else {
                                                        pt.copy(pitchMultiplier = tappedPitch)
                                                    }
                                                }
                                                hasUnsavedEdits = true
                                            }
                                        }
                                    }
                                    .pointerInput(selectedSegment.id, editablePoints.size, canvasScrubMode) {
                                        val count = editablePoints.size
                                        if (count == 0) return@pointerInput
                                        val topPad = 18.dp.toPx()
                                        val bottomPad = 18.dp.toPx()
                                        val usableH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                                        val colW = size.width.toFloat() / count
                                        var draggingIdx = -1
                                        var draggingTail = false

                                        fun yToPitch(y: Float): Float {
                                            val norm = 1f - ((y - topPad) / usableH).coerceIn(0f, 1f)
                                            return (MIN_WORD_PITCH + norm * (MAX_WORD_PITCH - MIN_WORD_PITCH))
                                                .coerceIn(MIN_WORD_PITCH, MAX_WORD_PITCH)
                                        }

                                        detectDragGestures(
                                            onDragStart = { startOffset ->
                                                draggingIdx = (startOffset.x / colW).toInt().coerceIn(0, count - 1)
                                                draggingTail = ((startOffset.x - draggingIdx * colW) / colW) > 0.52f
                                                selectedWordIndex = draggingIdx
                                                if (canvasScrubMode) {
                                                    val frac = (startOffset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                                    onSelectCueSeek(selectedSegment.startMs + (frac * segDurMs).toLong())
                                                }
                                            },
                                            onDragEnd = { draggingIdx = -1 },
                                            onDragCancel = { draggingIdx = -1 },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                if (canvasScrubMode) {
                                                    val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                                    val idx = (change.position.x / colW).toInt().coerceIn(0, count - 1)
                                                    selectedWordIndex = idx
                                                    onSelectCueSeek(selectedSegment.startMs + (frac * segDurMs).toLong())
                                                } else if (draggingIdx in editablePoints.indices) {
                                                    val newPitch = yToPitch(change.position.y)
                                                    editablePoints = editablePoints.mapIndexed { i, pt ->
                                                        if (i != draggingIdx) pt
                                                        else if (draggingTail && pt.contourShape != WordContourShape.STEADY) {
                                                            pt.copy(endPitchMultiplier = newPitch)
                                                        } else if (pt.contourShape == WordContourShape.STEADY) {
                                                            pt.copy(pitchMultiplier = newPitch, endPitchMultiplier = newPitch)
                                                        } else {
                                                            pt.copy(pitchMultiplier = newPitch)
                                                        }
                                                    }
                                                    hasUnsavedEdits = true
                                                }
                                            }
                                        )
                                    }
                                    .testTag("pitch_curve_canvas")
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val count = editablePoints.size
                                    if (count == 0) return@Canvas

                                    val topPad = 18.dp.toPx()
                                    val bottomPad = 18.dp.toPx()
                                    val usableH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                                    val colW = size.width / count

                                    fun pitchToY(p: Float): Float {
                                        val norm = ((p - MIN_WORD_PITCH) / (MAX_WORD_PITCH - MIN_WORD_PITCH)).coerceIn(0f, 1f)
                                        return topPad + (1f - norm) * usableH
                                    }

                                    fun loudnessToY(l: Float): Float {
                                        val norm = ((l - 0.20f) / 0.80f).coerceIn(0f, 1f)
                                        return topPad + (1f - norm) * usableH
                                    }

                                    fun speedToY(s: Float): Float {
                                        val norm = ((s - MIN_WORD_SPEED) / (MAX_WORD_SPEED - MIN_WORD_SPEED)).coerceIn(0f, 1f)
                                        return topPad + (1f - norm) * usableH
                                    }

                                    // 1. Visual Audio Waveform Background (Syllable Amplitude Silhouette)
                                    val waveCenterY = topPad + usableH * 0.52f
                                    val maxWaveHalfH = usableH * 0.44f
                                    val refBars = waveformData?.referenceBars.orEmpty()
                                    val activeBars = if (showOriginalRefWave && refBars.isNotEmpty()) {
                                        refBars
                                    } else {
                                        waveformData?.primaryBars.orEmpty()
                                    }

                                    // Faint original reference ghost bars behind dubbed speech so lip-syllable alignment is clear
                                    if (!showOriginalRefWave && waveformData?.hasDubAudio == true && refBars.isNotEmpty()) {
                                        val refStep = size.width / refBars.size.coerceAtLeast(1)
                                        val refW = (refStep * 0.62f).coerceAtLeast(1.5f)
                                        refBars.forEachIndexed { bIdx, amp ->
                                            val h = (amp * maxWaveHalfH * 2f).coerceAtLeast(3.dp.toPx())
                                            val x = bIdx * refStep + (refStep - refW) * 0.5f
                                            drawRoundRect(
                                                color = outlineColor.copy(alpha = 0.24f),
                                                topLeft = Offset(x, waveCenterY - h * 0.5f),
                                                size = Size(refW, h),
                                                cornerRadius = CornerRadius(refW * 0.5f, refW * 0.5f)
                                            )
                                        }
                                    }

                                    if (activeBars.isNotEmpty()) {
                                        val step = size.width / activeBars.size.coerceAtLeast(1)
                                        val barW = (step * 0.62f).coerceAtLeast(2f)
                                        activeBars.forEachIndexed { bIdx, amp ->
                                            val x = bIdx * step + (step - barW) * 0.5f
                                            val barNormX = (bIdx + 0.5f) / activeBars.size
                                            val isPastPlayhead = playheadFrac != null && barNormX <= playheadFrac
                                            val h = (amp * maxWaveHalfH * 2f).coerceAtLeast(4.dp.toPx())
                                            val barColor = if (showOriginalRefWave) {
                                                secondaryColor.copy(alpha = if (isPastPlayhead) 0.48f else 0.25f)
                                            } else {
                                                primaryColor.copy(alpha = if (isPastPlayhead) 0.46f else 0.22f)
                                            }
                                            drawRoundRect(
                                                color = barColor,
                                                topLeft = Offset(x, waveCenterY - h * 0.5f),
                                                size = Size(barW, h),
                                                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                                            )
                                        }
                                    }

                                    // 2. Horizontal reference lines (1.35x, 1.00x, 0.70x)
                                    val dashGrid = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                                    listOf(1.35f, 1.0f, 0.70f).forEach { refPitch ->
                                        val y = pitchToY(refPitch)
                                        drawLine(
                                            color = if (abs(refPitch - 1.0f) < 0.01f) {
                                                outlineColor.copy(alpha = 0.85f)
                                            } else {
                                                outlineColor.copy(alpha = 0.40f)
                                            },
                                            start = Offset(0f, y),
                                            end = Offset(size.width, y),
                                            strokeWidth = if (abs(refPitch - 1.0f) < 0.01f) 1.5.dp.toPx() else 1.dp.toPx(),
                                            pathEffect = if (abs(refPitch - 1.0f) < 0.01f) null else dashGrid
                                        )
                                    }

                                    // Vertical column boundaries & active highlight
                                    editablePoints.forEachIndexed { idx, _ ->
                                        val colCenter = colW * (idx + 0.5f)
                                        drawLine(
                                            color = if (idx == selectedWordIndex) {
                                                primaryColor.copy(alpha = 0.36f)
                                            } else {
                                                outlineColor.copy(alpha = 0.22f)
                                            },
                                            start = Offset(colCenter, topPad),
                                            end = Offset(colCenter, size.height - bottomPad),
                                            strokeWidth = if (idx == selectedWordIndex) 2.dp.toPx() else 1.dp.toPx(),
                                            pathEffect = dashGrid
                                        )
                                    }

                                    // Build sampled sub-word curves (8 samples per word so Linear/Exp/S-Curve/AttackDrop draw accurately!)
                                    val pitchPath = Path()
                                    val fillPath = Path()
                                    val loudPath = Path()
                                    val speedPath = Path()
                                    var firstPt = true
                                    var firstX = 0f
                                    var lastX = 0f

                                    editablePoints.forEachIndexed { idx, pt ->
                                        val xStart = colW * (idx + 0.16f)
                                        val xEnd = colW * (idx + 0.84f)
                                        val steps = 8
                                        for (s in 0..steps) {
                                            val t = s.toFloat() / steps
                                            val u = pt.contourShape.eval(t)
                                            val x = xStart + (xEnd - xStart) * t
                                            val pVal = pt.pitchMultiplier * (1f - u) + pt.endPitchMultiplier * u
                                            val lVal = pt.loudness * (1f - u) + pt.endLoudness * u
                                            val sVal = pt.startSpeed * (1f - u) + pt.endSpeed * u

                                            val yP = pitchToY(pVal)
                                            val yL = loudnessToY(lVal)
                                            val yS = speedToY(sVal)

                                            if (firstPt) {
                                                firstX = x
                                                pitchPath.moveTo(x, yP)
                                                fillPath.moveTo(x, yP)
                                                loudPath.moveTo(x, yL)
                                                speedPath.moveTo(x, yS)
                                                firstPt = false
                                            } else {
                                                pitchPath.lineTo(x, yP)
                                                fillPath.lineTo(x, yP)
                                                loudPath.lineTo(x, yL)
                                                speedPath.lineTo(x, yS)
                                            }
                                            lastX = x
                                        }
                                    }

                                    if (!firstPt) {
                                        fillPath.lineTo(lastX, size.height - bottomPad)
                                        fillPath.lineTo(firstX, size.height - bottomPad)
                                        fillPath.close()

                                        drawPath(
                                            path = fillPath,
                                            brush = Brush.verticalGradient(
                                                colors = listOf(
                                                    primaryColor.copy(alpha = 0.22f),
                                                    Color.Transparent
                                                ),
                                                startY = topPad,
                                                endY = size.height - bottomPad
                                            )
                                        )
                                        drawPath(
                                            path = loudPath,
                                            color = secondaryColor.copy(alpha = 0.80f),
                                            style = Stroke(
                                                width = 2.dp.toPx(),
                                                cap = StrokeCap.Round,
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f)
                                            )
                                        )
                                        drawPath(
                                            path = speedPath,
                                            color = tertiaryColor.copy(alpha = 0.74f),
                                            style = Stroke(
                                                width = 1.8.dp.toPx(),
                                                cap = StrokeCap.Round,
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f), 0f)
                                            )
                                        )
                                        drawPath(
                                            path = pitchPath,
                                            color = primaryColor,
                                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                                        )
                                    }

                                    // Start & Tail nodes per word
                                    editablePoints.forEachIndexed { idx, pt ->
                                        val isSelected = idx == selectedWordIndex
                                        val startCenter = Offset(colW * (idx + 0.16f), pitchToY(pt.pitchMultiplier))
                                        val endCenter = Offset(colW * (idx + 0.84f), pitchToY(pt.endPitchMultiplier))
                                        val startColor = effectNodeColor(pt.effect, primaryColor, secondaryColor, tertiaryColor, errorColor)
                                        val endColor = effectNodeColor(pt.endEffect, primaryColor, secondaryColor, tertiaryColor, errorColor)

                                        if (pt.effect == WordInflectionEffect.FEAR_TREMOR) {
                                            drawCircle(
                                                color = errorColor.copy(alpha = 0.30f),
                                                radius = 14.dp.toPx(),
                                                center = startCenter,
                                                style = Stroke(
                                                    width = 2.dp.toPx(),
                                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f)
                                                )
                                            )
                                        }

                                        if (isSelected) {
                                            drawCircle(color = startColor.copy(alpha = 0.25f), radius = 15.dp.toPx(), center = startCenter)
                                        }
                                        drawCircle(color = surfaceDark, radius = if (isSelected) 8.dp.toPx() else 6.5.dp.toPx(), center = startCenter)
                                        drawCircle(color = startColor, radius = if (isSelected) 6.dp.toPx() else 5.dp.toPx(), center = startCenter)

                                        if (pt.contourShape != WordContourShape.STEADY) {
                                            if (isSelected) {
                                                drawCircle(color = endColor.copy(alpha = 0.25f), radius = 13.dp.toPx(), center = endCenter)
                                            }
                                            drawCircle(color = surfaceDark, radius = 6.dp.toPx(), center = endCenter)
                                            drawCircle(color = endColor, radius = 4.5.dp.toPx(), center = endCenter)
                                        }
                                    }

                                    // 3. Interactive Live Playhead Cursor over Waveform
                                    if (playheadFrac != null) {
                                        val px = (playheadFrac * size.width).coerceIn(2f, size.width - 2f)
                                        drawLine(
                                            color = secondaryColor,
                                            start = Offset(px, 4.dp.toPx()),
                                            end = Offset(px, size.height - 4.dp.toPx()),
                                            strokeWidth = 2.5.dp.toPx(),
                                            cap = StrokeCap.Round
                                        )
                                        drawCircle(
                                            color = secondaryColor,
                                            radius = 5.dp.toPx(),
                                            center = Offset(px, 8.dp.toPx())
                                        )
                                    }
                                }
                            }

                            // Interactive Syllable Waveform Scrub Bar right under the graph
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .padding(horizontal = 8.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
                                    .pointerInput(selectedSegment.id) {
                                        detectTapGestures { offset ->
                                            val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                            onSelectCueSeek(selectedSegment.startMs + (frac * segDurMs).toLong())
                                        }
                                    }
                                    .pointerInput(selectedSegment.id) {
                                        detectDragGestures { change, _ ->
                                            change.consume()
                                            val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                            onSelectCueSeek(selectedSegment.startMs + (frac * segDurMs).toLong())
                                        }
                                    }
                                    .testTag("waveform_scrub_strip")
                            ) {
                                val scrubFrac = playheadFrac ?: 0f
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp)
                                ) {
                                    Text(
                                        text = "Scrub Waveform: ${formatTimestampMs(selectedSegment.startMs + (scrubFrac * segDurMs).toLong())}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = secondaryColor
                                    )
                                    Text(
                                        text = "${formatTimestampMs(selectedSegment.startMs)} -> ${formatTimestampMs(selectedSegment.endMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            // Word Column Strip aligned directly below nodes
                            Row(modifier = Modifier.fillMaxWidth()) {
                                editablePoints.forEachIndexed { idx, pt ->
                                    val isSelected = idx == selectedWordIndex
                                    val badgeColor = effectNodeColor(
                                        effect = pt.effect,
                                        primary = primaryColor,
                                        secondary = secondaryColor,
                                        tertiary = tertiaryColor,
                                        error = errorColor
                                    )
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (isSelected) primaryColor.copy(alpha = 0.14f) else Color.Transparent
                                            )
                                            .clickable { selectedWordIndex = idx }
                                            .padding(horizontal = 4.dp, vertical = 6.dp)
                                            .testTag("curve_word_tab_$idx")
                                    ) {
                                        Text(
                                            text = pt.word,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) primaryColor else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                        Text(
                                            text = if (pt.contourShape == WordContourShape.STEADY) {
                                                "${String.format(Locale.US, "%.2fx", pt.pitchMultiplier)} • ${String.format(Locale.US, "%.1fx", pt.startSpeed)}sp"
                                            } else {
                                                "${pt.contourShape.label} • ${String.format(Locale.US, "%.1fx->%.1fx", pt.startSpeed, pt.endSpeed)}"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Selected Word Sub-Curve & Speed Ramp Inspector
                val activePoint = editablePoints.getOrNull(selectedWordIndex)
                if (activePoint != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Word ${selectedWordIndex + 1}: \"${activePoint.word}\"",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = activePoint.contourShape.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            // Sub-Word Contour Shape selector (Steady, Linear, Exponential, S-Curve, Punch->Drop, Slow->Surge)
                            Text(
                                text = "Intra-Word Ramp Shape (${activePoint.contourShape.hint})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                WordContourShape.entries.forEach { shape ->
                                    FilterChip(
                                        selected = activePoint.contourShape == shape,
                                        onClick = {
                                            editablePoints = editablePoints.mapIndexed { i, pt ->
                                                if (i != selectedWordIndex) pt
                                                else when (shape) {
                                                    WordContourShape.ATTACK_DROP -> pt.copy(
                                                        contourShape = shape,
                                                        effect = WordInflectionEffect.LOUD_PEAK,
                                                        endEffect = WordInflectionEffect.SLOW_HEAVY,
                                                        pitchMultiplier = maxOf(pt.pitchMultiplier, 1.18f),
                                                        endPitchMultiplier = 0.86f,
                                                        loudness = 0.96f,
                                                        endLoudness = 0.48f,
                                                        startSpeed = 1.28f,
                                                        endSpeed = 0.74f
                                                    )
                                                    WordContourShape.RISE_SWELL -> pt.copy(
                                                        contourShape = shape,
                                                        effect = WordInflectionEffect.SLOW_HEAVY,
                                                        endEffect = WordInflectionEffect.LOUD_PEAK,
                                                        pitchMultiplier = 0.88f,
                                                        endPitchMultiplier = 1.22f,
                                                        loudness = 0.50f,
                                                        endLoudness = 0.98f,
                                                        startSpeed = 0.76f,
                                                        endSpeed = 1.24f
                                                    )
                                                    WordContourShape.STEADY -> pt.copy(
                                                        contourShape = shape,
                                                        endPitchMultiplier = pt.pitchMultiplier,
                                                        endLoudness = pt.loudness,
                                                        endSpeed = pt.startSpeed,
                                                        endEffect = pt.effect
                                                    )
                                                    else -> pt.copy(contourShape = shape)
                                                }
                                            }
                                            hasUnsavedEdits = true
                                        },
                                        label = { Text(shape.label, style = MaterialTheme.typography.labelSmall) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer
                                        ),
                                        modifier = Modifier.testTag("word_shape_${shape.name}")
                                    )
                                }
                            }

                            // 1st Syllable / Start Delivery Mode
                            Text(
                                text = if (activePoint.contourShape == WordContourShape.STEADY) {
                                    "Word Delivery Mode"
                                } else {
                                    "1st Syllable / Start Delivery Mode"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                WordInflectionEffect.entries.forEach { effect ->
                                    FilterChip(
                                        selected = activePoint.effect == effect,
                                        onClick = {
                                            val updatedPt = applyDefaultShapeForEffect(activePoint, effect, isTail = false)
                                            editablePoints = editablePoints.mapIndexed { i, pt ->
                                                if (i == selectedWordIndex) updatedPt else pt
                                            }
                                            hasUnsavedEdits = true
                                        },
                                        label = { Text(effect.label, style = MaterialTheme.typography.labelSmall) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier.testTag("word_effect_${effect.name}")
                                    )
                                }
                            }

                            WordParamSlider(
                                label = if (activePoint.contourShape == WordContourShape.STEADY) "Word Pitch" else "Start Pitch",
                                valueLabel = String.format(Locale.US, "%.2fx", activePoint.pitchMultiplier),
                                value = activePoint.pitchMultiplier,
                                range = MIN_WORD_PITCH..MAX_WORD_PITCH,
                                tag = "word_pitch_slider",
                                onValueChange = { nextPitch ->
                                    editablePoints = editablePoints.mapIndexed { i, pt ->
                                        if (i != selectedWordIndex) pt
                                        else if (pt.contourShape == WordContourShape.STEADY) {
                                            pt.copy(pitchMultiplier = nextPitch, endPitchMultiplier = nextPitch)
                                        } else {
                                            pt.copy(pitchMultiplier = nextPitch)
                                        }
                                    }
                                    hasUnsavedEdits = true
                                }
                            )

                            WordParamSlider(
                                label = if (activePoint.contourShape == WordContourShape.STEADY) "Word Loudness" else "Start Loudness",
                                valueLabel = "${(activePoint.loudness * 100).roundToInt()}%",
                                value = activePoint.loudness,
                                range = 0.20f..1.00f,
                                tag = "word_loudness_slider",
                                onValueChange = { nextLoud ->
                                    editablePoints = editablePoints.mapIndexed { i, pt ->
                                        if (i != selectedWordIndex) pt
                                        else if (pt.contourShape == WordContourShape.STEADY) {
                                            pt.copy(loudness = nextLoud, endLoudness = nextLoud)
                                        } else {
                                            pt.copy(loudness = nextLoud)
                                        }
                                    }
                                    hasUnsavedEdits = true
                                }
                            )

                            WordParamSlider(
                                label = if (activePoint.contourShape == WordContourShape.STEADY) "Word Speed" else "1st Syllable Speed",
                                valueLabel = String.format(Locale.US, "%.2fx", activePoint.startSpeed),
                                value = activePoint.startSpeed,
                                range = MIN_WORD_SPEED..MAX_WORD_SPEED,
                                tag = "word_start_speed_slider",
                                onValueChange = { nextSpd ->
                                    editablePoints = editablePoints.mapIndexed { i, pt ->
                                        if (i != selectedWordIndex) pt
                                        else if (pt.contourShape == WordContourShape.STEADY) {
                                            pt.copy(startSpeed = nextSpd, endSpeed = nextSpd)
                                        } else {
                                            pt.copy(startSpeed = nextSpd)
                                        }
                                    }
                                    hasUnsavedEdits = true
                                }
                            )

                            // Tail / 2nd Half Controls when sub-word curve is active
                            if (activePoint.contourShape != WordContourShape.STEADY) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Text(
                                    text = "2nd Half / Tail Delivery Mode",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                ) {
                                    WordInflectionEffect.entries.forEach { effect ->
                                        FilterChip(
                                            selected = activePoint.endEffect == effect,
                                            onClick = {
                                                val updatedPt = applyDefaultShapeForEffect(activePoint, effect, isTail = true)
                                                editablePoints = editablePoints.mapIndexed { i, pt ->
                                                    if (i == selectedWordIndex) updatedPt else pt
                                                }
                                                hasUnsavedEdits = true
                                            },
                                            label = { Text(effect.label, style = MaterialTheme.typography.labelSmall) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer
                                            ),
                                            modifier = Modifier.testTag("word_end_effect_${effect.name}")
                                        )
                                    }
                                }

                                WordParamSlider(
                                    label = "Tail Pitch",
                                    valueLabel = String.format(Locale.US, "%.2fx", activePoint.endPitchMultiplier),
                                    value = activePoint.endPitchMultiplier,
                                    range = MIN_WORD_PITCH..MAX_WORD_PITCH,
                                    tag = "word_end_pitch_slider",
                                    onValueChange = { nextPitch ->
                                        editablePoints = editablePoints.mapIndexed { i, pt ->
                                            if (i == selectedWordIndex) pt.copy(endPitchMultiplier = nextPitch) else pt
                                        }
                                        hasUnsavedEdits = true
                                    }
                                )

                                WordParamSlider(
                                    label = "Tail Loudness / Drop",
                                    valueLabel = "${(activePoint.endLoudness * 100).roundToInt()}%",
                                    value = activePoint.endLoudness,
                                    range = 0.20f..1.00f,
                                    tag = "word_end_loudness_slider",
                                    onValueChange = { nextLoud ->
                                        editablePoints = editablePoints.mapIndexed { i, pt ->
                                            if (i == selectedWordIndex) pt.copy(endLoudness = nextLoud) else pt
                                        }
                                        hasUnsavedEdits = true
                                    }
                                )

                                WordParamSlider(
                                    label = "2nd Half / Tail Speed",
                                    valueLabel = String.format(Locale.US, "%.2fx", activePoint.endSpeed),
                                    value = activePoint.endSpeed,
                                    range = MIN_WORD_SPEED..MAX_WORD_SPEED,
                                    tag = "word_end_speed_slider",
                                    onValueChange = { nextSpd ->
                                        editablePoints = editablePoints.mapIndexed { i, pt ->
                                            if (i == selectedWordIndex) pt.copy(endSpeed = nextSpd) else pt
                                        }
                                        hasUnsavedEdits = true
                                    }
                                )
                            }
                        }
                    }
                }

                // Quick Cinematic Beat & Curve Presets
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    TextButton(
                        onClick = {
                            editablePoints = applyShoutToFearWhisperArc(editablePoints)
                            hasUnsavedEdits = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("preset_shout_to_whisper")
                    ) {
                        Text("Shout -> Fear Whisper", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = {
                            editablePoints = applyExponentialSurgeArc(editablePoints)
                            hasUnsavedEdits = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("preset_exponential_surge")
                    ) {
                        Text("Exponential Surge", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = {
                            editablePoints = applyPunchThenSlowDropCue(editablePoints)
                            hasUnsavedEdits = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("preset_punch_slow_drop")
                    ) {
                        Text("1st Fast Loud -> 2nd Slow", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = {
                            editablePoints = buildDefaultWordInflections(
                                text = selectedSegment.dubbedText,
                                emotion = EmotionTag.NEUTRAL,
                                basePitch = 1.0f,
                                baseEnergy = 0.80f,
                                baseSpeed = 1.0f
                            )
                            hasUnsavedEdits = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("preset_reset_curve")
                    ) {
                        Text("Reset Flat", style = MaterialTheme.typography.labelMedium)
                    }
                }

                // Save / Re-Render Actions
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = {
                            onSaveCurve(selectedSegment.id, editablePoints, false)
                            hasUnsavedEdits = false
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_word_curve_button")
                    ) {
                        Icon(StudioIcons.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Curve")
                    }

                    Button(
                        onClick = {
                            onSaveCurve(selectedSegment.id, editablePoints, true)
                            hasUnsavedEdits = false
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("save_rerender_word_curve_button")
                    ) {
                        Icon(StudioIcons.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save & Re-Render")
                    }
                }
            }
        }
    }
}

@Composable
fun NeuralEngineTuningCard(
    tuning: NeuralEngineTuning,
    isColabMode: Boolean,
    isBusy: Boolean,
    onUpdateTuning: (NeuralEngineTuning) -> Unit,
    onApplyPreset: (NeuralTuningPreset) -> Unit,
    onReRenderWithTuning: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
                Column {
                    Text(
                        text = "Neural Engine Timber Fine-Tuning",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Match natural speaker warmth, vocal breath & anti-robotic formant lock",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Preset chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                NeuralTuningPreset.entries.forEach { preset ->
                    val isMatched = abs(tuning.timbreWarmth - preset.tuning.timbreWarmth) < 0.02f &&
                        abs(tuning.airPresence - preset.tuning.airPresence) < 0.02f &&
                        abs(tuning.breathTexture - preset.tuning.breathTexture) < 0.02f &&
                        abs(tuning.prosodyStrength - preset.tuning.prosodyStrength) < 0.02f
                    FilterChip(
                        selected = isMatched,
                        onClick = { onApplyPreset(preset) },
                        label = { Text(preset.displayName, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ),
                        modifier = Modifier.testTag("neural_preset_${preset.name}")
                    )
                }
            }

            WordParamSlider(
                label = "Speaker Timber Warmth",
                valueLabel = "${(tuning.timbreWarmth * 100).roundToInt()}%",
                value = tuning.timbreWarmth,
                range = 0f..1f,
                liveHint = if (tuning.timbreWarmth > 0.55f) "Fuller, richer voice body" else "Lighter, cleaner tone",
                guide = ControlGuideInfo(
                    title = "Speaker Timber Warmth",
                    summary = "Adds rich lower-mid body so the dubbed voice sounds warm and natural like a studio mic.",
                    lowLabel = "Lighter / thinner voice",
                    highLabel = "Warm / full cinema body",
                    proTip = "45%–65% helps reduce robotic flatness."
                ),
                tag = "tuning_warmth_slider",
                onValueChange = { onUpdateTuning(tuning.copy(timbreWarmth = it)) }
            )

            WordParamSlider(
                label = "Vocal Air & Presence",
                valueLabel = "${(tuning.airPresence * 100).roundToInt()}%",
                value = tuning.airPresence,
                range = 0f..1f,
                liveHint = if (tuning.airPresence > 0.55f) "Crisp words that cut through music" else "Softer high frequencies",
                guide = ControlGuideInfo(
                    title = "Vocal Air & Presence",
                    summary = "Sharpens crisp high frequencies so speech stays easy to understand over loud BGM.",
                    lowLabel = "Softer, mellow voice",
                    highLabel = "Bright, crisp studio presence",
                    proTip = "Increase when background music masks dialogue."
                ),
                tag = "tuning_air_slider",
                onValueChange = { onUpdateTuning(tuning.copy(airPresence = it)) }
            )

            WordParamSlider(
                label = "Breath & Whisper Texture",
                valueLabel = "${(tuning.breathTexture * 100).roundToInt()}%",
                value = tuning.breathTexture,
                range = 0f..1f,
                liveHint = if (tuning.breathTexture > 0.25f) "Intimate breathy air added" else "Solid clean projection",
                guide = ControlGuideInfo(
                    title = "Breath & Whisper Texture",
                    summary = "Blends subtle natural breathiness so dialogue doesn't sound overly synthetic.",
                    lowLabel = "Clean, firm projection",
                    highLabel = "Soft, intimate breathy texture",
                    proTip = "Try 15%–30% for emotional close-up scenes."
                ),
                tag = "tuning_breath_slider",
                onValueChange = { onUpdateTuning(tuning.copy(breathTexture = it)) }
            )

            WordParamSlider(
                label = "Inflection Curve Strength",
                valueLabel = "${(tuning.prosodyStrength * 100).roundToInt()}%",
                value = tuning.prosodyStrength,
                range = 0f..1.5f,
                liveHint = when {
                    tuning.prosodyStrength < 0.7f -> "Flatter, calmer delivery"
                    tuning.prosodyStrength > 1.15f -> "Strong emotional highs & lows"
                    else -> "Balanced natural acting"
                },
                guide = ControlGuideInfo(
                    title = "Inflection Curve Strength",
                    summary = "Controls how strongly your word-by-word pitch curve (from Tone tab) shapes the voice.",
                    lowLabel = "Subtle / flatter reading",
                    highLabel = "Very expressive dramatic acting",
                    proTip = "Raise above 100% if curves in Tone tab feel too mild."
                ),
                tag = "tuning_prosody_slider",
                onValueChange = { onUpdateTuning(tuning.copy(prosodyStrength = it)) }
            )

            WordParamSlider(
                label = "Anti-Robotic Formant Lock",
                valueLabel = "${(tuning.formantPreserve * 100).roundToInt()}%",
                value = tuning.formantPreserve,
                range = 0f..1f,
                liveHint = if (tuning.formantPreserve > 0.6f) "Protects natural human throat shape" else "Allows stronger chipmunk/giant shift",
                guide = ControlGuideInfo(
                    title = "Anti-Robotic Formant Lock",
                    summary = "Keeps the speaker's natural throat resonance stable when pitch shifts up or down.",
                    lowLabel = "Pitch shifts sound cartoon-like",
                    highLabel = "Natural human voice quality",
                    proTip = "Keep around 70%–95% for realistic dubbing."
                ),
                tag = "tuning_formant_slider",
                onValueChange = { onUpdateTuning(tuning.copy(formantPreserve = it)) }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Seed-VC Colab Neural Cloner Refinement
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Text(
                        text = if (isColabMode) {
                            "Colab Seed-VC 1:1 Clone Parameters (Active)"
                        } else {
                            "Colab Seed-VC 1:1 Clone Parameters"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isColabMode) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )

                    WordParamSlider(
                        label = "Clone Diffusion Steps (Detail vs Speed)",
                        valueLabel = "${tuning.cloneDiffusionSteps} steps",
                        value = tuning.cloneDiffusionSteps.toFloat(),
                        range = 15f..50f,
                        liveHint = when {
                            tuning.cloneDiffusionSteps <= 22 -> "Fast render, basic voice texture"
                            tuning.cloneDiffusionSteps >= 38 -> "Slowest render, highest voice detail"
                            else -> "Balanced speed & clone quality"
                        },
                        guide = ControlGuideInfo(
                            title = "Clone Diffusion Steps",
                            summary = "Used by Colab/GPU Seed-VC cloning to control how many refinement passes generate the cloned voice.",
                            lowLabel = "15–20: faster GPU render",
                            highLabel = "35–50: crisper voice match",
                            proTip = "25–30 steps is the best everyday balance."
                        ),
                        tag = "tuning_diffusion_slider",
                        onValueChange = {
                            onUpdateTuning(tuning.copy(cloneDiffusionSteps = it.roundToInt()))
                        }
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "F0 Pitch Contour Lock",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Preserves speaker inflection rise/fall during voice cloning",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = tuning.f0Conditioning,
                            onCheckedChange = { onUpdateTuning(tuning.copy(f0Conditioning = it)) },
                            modifier = Modifier.testTag("tuning_f0_lock_switch")
                        )
                    }
                }
            }

            Button(
                onClick = onReRenderWithTuning,
                enabled = !isBusy,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("apply_neural_tuning_button")
            ) {
                Icon(StudioIcons.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Apply Timber & Re-Render Dub")
            }
        }
    }
}

@Composable
private fun WordParamSlider(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    liveHint: String? = null,
    guide: ControlGuideInfo? = null,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (guide != null) {
                    InteractiveControlHelpButton(
                        guide = guide,
                        testTag = "${tag}_help"
                    )
                }
            }
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (!liveHint.isNullOrBlank()) {
            Text(
                text = liveHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun CurveLegendDot(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun effectNodeColor(
    effect: WordInflectionEffect,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    error: Color
): Color = when (effect) {
    WordInflectionEffect.LOUD_PEAK -> tertiary
    WordInflectionEffect.FEAR_TREMOR -> error
    WordInflectionEffect.WHISPER_DROP -> primary
    WordInflectionEffect.SLOW_HEAVY -> secondary
    WordInflectionEffect.NATURAL -> primary
}

private fun applyDefaultShapeForEffect(
    point: WordInflectionPoint,
    effect: WordInflectionEffect,
    isTail: Boolean
): WordInflectionPoint {
    val pitch = when (effect) {
        WordInflectionEffect.LOUD_PEAK -> 1.18f
        WordInflectionEffect.FEAR_TREMOR -> 1.04f
        WordInflectionEffect.WHISPER_DROP -> 0.92f
        WordInflectionEffect.SLOW_HEAVY -> 0.85f
        WordInflectionEffect.NATURAL -> 1.00f
    }
    val loud = when (effect) {
        WordInflectionEffect.LOUD_PEAK -> 0.96f
        WordInflectionEffect.FEAR_TREMOR -> 0.62f
        WordInflectionEffect.WHISPER_DROP -> 0.38f
        WordInflectionEffect.SLOW_HEAVY -> 0.84f
        WordInflectionEffect.NATURAL -> 0.80f
    }
    val spd = when (effect) {
        WordInflectionEffect.LOUD_PEAK -> 1.12f
        WordInflectionEffect.FEAR_TREMOR -> 0.92f
        WordInflectionEffect.WHISPER_DROP -> 0.84f
        WordInflectionEffect.SLOW_HEAVY -> 0.78f
        WordInflectionEffect.NATURAL -> 1.00f
    }
    return if (isTail) {
        point.copy(
            endEffect = effect,
            endPitchMultiplier = pitch,
            endLoudness = loud,
            endSpeed = spd
        )
    } else if (point.contourShape == WordContourShape.STEADY) {
        point.copy(
            effect = effect,
            endEffect = effect,
            pitchMultiplier = pitch,
            endPitchMultiplier = pitch,
            loudness = loud,
            endLoudness = loud,
            startSpeed = spd,
            endSpeed = spd
        )
    } else {
        point.copy(
            effect = effect,
            pitchMultiplier = pitch,
            loudness = loud,
            startSpeed = spd
        )
    }
}

private fun applyShoutToFearWhisperArc(points: List<WordInflectionPoint>): List<WordInflectionPoint> {
    if (points.isEmpty()) return points
    if (points.size == 1) {
        return listOf(
            points[0].copy(
                contourShape = WordContourShape.ATTACK_DROP,
                effect = WordInflectionEffect.LOUD_PEAK,
                endEffect = WordInflectionEffect.WHISPER_DROP,
                pitchMultiplier = 1.22f,
                endPitchMultiplier = 0.88f,
                loudness = 0.98f,
                endLoudness = 0.38f,
                startSpeed = 1.25f,
                endSpeed = 0.74f
            )
        )
    }
    val split = (points.size / 3).coerceAtLeast(1)
    return points.mapIndexed { idx, pt ->
        when {
            idx < split -> pt.copy(
                contourShape = WordContourShape.ATTACK_DROP,
                effect = WordInflectionEffect.LOUD_PEAK,
                endEffect = WordInflectionEffect.LOUD_PEAK,
                pitchMultiplier = 1.22f,
                endPitchMultiplier = 1.12f,
                loudness = 0.98f,
                endLoudness = 0.86f,
                startSpeed = 1.22f,
                endSpeed = 1.02f
            )
            idx == points.lastIndex -> pt.copy(
                contourShape = WordContourShape.LINEAR,
                effect = WordInflectionEffect.FEAR_TREMOR,
                endEffect = WordInflectionEffect.WHISPER_DROP,
                pitchMultiplier = 0.98f,
                endPitchMultiplier = 0.86f,
                loudness = 0.56f,
                endLoudness = 0.34f,
                startSpeed = 0.88f,
                endSpeed = 0.74f
            )
            else -> pt.copy(
                contourShape = WordContourShape.S_CURVE,
                effect = WordInflectionEffect.FEAR_TREMOR,
                endEffect = WordInflectionEffect.FEAR_TREMOR,
                pitchMultiplier = 1.04f,
                endPitchMultiplier = 0.96f,
                loudness = 0.62f,
                endLoudness = 0.50f,
                startSpeed = 0.92f,
                endSpeed = 0.82f
            )
        }
    }
}

private fun applyExponentialSurgeArc(points: List<WordInflectionPoint>): List<WordInflectionPoint> {
    if (points.isEmpty()) return points
    val denom = (points.size - 1).coerceAtLeast(1).toFloat()
    return points.mapIndexed { idx, pt ->
        val t0 = idx / (denom + 1f)
        val t1 = (idx + 1f) / (denom + 1f)
        val e0 = t0 * t0
        val e1 = t1 * t1
        pt.copy(
            contourShape = WordContourShape.EXPONENTIAL,
            pitchMultiplier = (0.84f + e0 * 0.42f).coerceIn(MIN_WORD_PITCH, MAX_WORD_PITCH),
            endPitchMultiplier = (0.84f + e1 * 0.42f).coerceIn(MIN_WORD_PITCH, MAX_WORD_PITCH),
            loudness = (0.45f + e0 * 0.52f).coerceIn(0.20f, 1.0f),
            endLoudness = (0.45f + e1 * 0.52f).coerceIn(0.20f, 1.0f),
            startSpeed = (0.78f + e0 * 0.46f).coerceIn(MIN_WORD_SPEED, MAX_WORD_SPEED),
            endSpeed = (0.78f + e1 * 0.46f).coerceIn(MIN_WORD_SPEED, MAX_WORD_SPEED),
            effect = if (e0 > 0.55f) WordInflectionEffect.LOUD_PEAK else WordInflectionEffect.SLOW_HEAVY,
            endEffect = if (e1 > 0.55f) WordInflectionEffect.LOUD_PEAK else WordInflectionEffect.NATURAL
        )
    }
}

private fun applyPunchThenSlowDropCue(points: List<WordInflectionPoint>): List<WordInflectionPoint> {
    return points.map { pt ->
        pt.copy(
            contourShape = WordContourShape.ATTACK_DROP,
            effect = WordInflectionEffect.LOUD_PEAK,
            endEffect = WordInflectionEffect.SLOW_HEAVY,
            pitchMultiplier = 1.20f,
            endPitchMultiplier = 0.85f,
            loudness = 0.96f,
            endLoudness = 0.46f,
            startSpeed = 1.32f,
            endSpeed = 0.72f
        )
    }
}
