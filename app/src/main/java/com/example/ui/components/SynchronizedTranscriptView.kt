// File: SynchronizedTranscriptView.kt
// Purpose: Real-time synchronized transcript text view highlighting actively spoken words karaoke-style
// in sync with audio playback position, with word-level tap-to-seek, Dubbed/Original language toggle,
// speaker color badges, emotion tags, and auto-scrolling conversation bubbles.
package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.EmotionTag
import com.example.domain.model.formatTimestampMs
import com.example.ui.theme.StudioIcons
import kotlin.math.roundToLong

data class TimedTranscriptWord(
    val wordIndex: Int,
    val word: String,
    val startMs: Long,
    val endMs: Long,
    val segmentId: Long,
    val speakerId: String,
    val emotion: String,
    val isDubbed: Boolean
)

enum class WordPlaybackState {
    UPCOMING,
    ACTIVE,
    SPOKEN
}

/**
 * Computes proportional word intervals across a dialogue segment's duration,
 * weighting longer words so playback highlights words with realistic cadence.
 */
fun computeSegmentTimedWords(
    segment: DialogueSegmentEntity,
    useDubbedText: Boolean = true
): List<TimedTranscriptWord> {
    val rawText = if (useDubbedText) {
        segment.dubbedText.ifBlank { segment.originalText }
    } else {
        segment.originalText.ifBlank { segment.dubbedText }
    }
    val words = rawText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()

    val totalMs = (segment.endMs - segment.startMs).coerceAtLeast(100L)
    val weights = words.map { w ->
        val clean = w.replace(Regex("[^\\p{L}\\p{Nd}]"), "")
        clean.length.coerceIn(2, 14).toFloat()
    }
    val sumWeights = weights.sum().coerceAtLeast(1f)
    var accumulatedMs = segment.startMs

    return words.mapIndexed { idx, word ->
        val wordDuration = ((weights[idx] / sumWeights) * totalMs).roundToLong().coerceAtLeast(60L)
        val wordStart = accumulatedMs
        val wordEnd = if (idx == words.lastIndex) segment.endMs else (accumulatedMs + wordDuration)
        accumulatedMs = wordEnd
        TimedTranscriptWord(
            wordIndex = idx,
            word = word,
            startMs = wordStart,
            endMs = wordEnd,
            segmentId = segment.id,
            speakerId = segment.speakerId,
            emotion = segment.emotion,
            isDubbed = useDubbedText
        )
    }
}

/**
 * Standalone or embedded Synchronized Transcript Card with word-level karaoke-style highlighting,
 * language toggle (Dubbed vs Original), speaker lane badges, and tap-to-seek.
 */
@Composable
fun SynchronizedTranscriptCard(
    segments: List<DialogueSegmentEntity>,
    currentPositionMs: Long,
    isPlaying: Boolean,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
    initialExpanded: Boolean = true,
    speakerColorMap: Map<String, Color> = emptyMap()
) {
    var showDubbed by rememberSaveable { mutableStateOf(true) }
    var autoScrollEnabled by rememberSaveable { mutableStateOf(true) }
    var isExpanded by rememberSaveable { mutableStateOf(initialExpanded) }

    val timedSegments = remember(segments, showDubbed) {
        segments.map { seg ->
            seg to computeSegmentTimedWords(seg, useDubbedText = showDubbed)
        }
    }

    val activeSegmentIndex = remember(segments, currentPositionMs) {
        segments.indexOfFirst { currentPositionMs in it.startMs..it.endMs }
    }

    val activeWord = remember(timedSegments, currentPositionMs) {
        timedSegments.firstNotNullOfOrNull { (_, words) ->
            words.firstOrNull { currentPositionMs in it.startMs..it.endMs }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("synchronized_transcript_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            // Header: Title + Language Switcher + Auto-scroll toggle + Expand button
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
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = CircleShape,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = StudioIcons.Subtitles,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "Synchronized Transcript",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (activeWord != null) {
                                "Speaking: \"${activeWord.word}\" • ${formatTimestampMs(currentPositionMs)}"
                            } else {
                                "Tap any word to jump audio"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (activeWord != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = showDubbed,
                        onClick = { showDubbed = !showDubbed },
                        label = { Text(if (showDubbed) "Dubbed" else "Original") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("transcript_language_toggle")
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { isExpanded = !isExpanded }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("transcript_expand_toggle")
                    ) {
                        Text(
                            text = if (isExpanded) "Collapse" else "Expand",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Compact Active Word Ticker Bar (visible always, especially helpful when collapsed)
            ActiveWordTickerStrip(
                activeWord = activeWord,
                currentPositionMs = currentPositionMs,
                onSeekTo = onSeekTo
            )

            // Full Expandable Conversation Bubbles
            AnimatedVisibility(
                visible = isExpanded,
                enter = fadeIn(spring()) + expandVertically(spring()),
                exit = fadeOut(spring()) + shrinkVertically(spring())
            ) {
                TranscriptListSection(
                    timedSegments = timedSegments,
                    currentPositionMs = currentPositionMs,
                    activeSegmentIndex = activeSegmentIndex,
                    autoScrollEnabled = autoScrollEnabled,
                    isPlaying = isPlaying,
                    speakerColorMap = speakerColorMap,
                    onSeekTo = onSeekTo,
                    onToggleAutoScroll = { autoScrollEnabled = !autoScrollEnabled }
                )
            }
        }
    }
}

@Composable
private fun ActiveWordTickerStrip(
    activeWord: TimedTranscriptWord?,
    currentPositionMs: Long,
    onSeekTo: (Long) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (activeWord != null) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (activeWord != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        )
                )
                Text(
                    text = if (activeWord != null) {
                        "${activeWord.speakerId}: \"${activeWord.word}\""
                    } else {
                        "Pause or play audio to follow transcript words"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (activeWord != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (activeWord != null) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (activeWord != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable { onSeekTo(activeWord.startMs) }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = formatTimestampMs(activeWord.startMs),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun TranscriptListSection(
    timedSegments: List<Pair<DialogueSegmentEntity, List<TimedTranscriptWord>>>,
    currentPositionMs: Long,
    activeSegmentIndex: Int,
    autoScrollEnabled: Boolean,
    isPlaying: Boolean,
    speakerColorMap: Map<String, Color>,
    onSeekTo: (Long) -> Unit,
    onToggleAutoScroll: () -> Unit
) {
    val listState = rememberLazyListState()

    // Smooth auto-scroll following the actively spoken cue during playback
    LaunchedEffect(activeSegmentIndex, isPlaying, autoScrollEnabled) {
        if (autoScrollEnabled && isPlaying && activeSegmentIndex in timedSegments.indices) {
            listState.animateScrollToItem(activeSegmentIndex)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "${timedSegments.size} cues synchronized • Tap word to jump",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                color = if (autoScrollEnabled) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onToggleAutoScroll)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (autoScrollEnabled) "Auto-Scroll ON" else "Auto-Scroll OFF",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (autoScrollEnabled) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 280.dp)
        ) {
            itemsIndexed(timedSegments, key = { _, pair -> pair.first.id }) { index, (segment, words) ->
                val isCueActive = currentPositionMs in segment.startMs..segment.endMs
                val speakerColor = speakerColorMap[segment.speakerId] ?: MaterialTheme.colorScheme.primary

                TranscriptSegmentBubble(
                    segment = segment,
                    words = words,
                    isCueActive = isCueActive,
                    speakerColor = speakerColor,
                    currentPositionMs = currentPositionMs,
                    onSeekTo = onSeekTo
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscriptSegmentBubble(
    segment: DialogueSegmentEntity,
    words: List<TimedTranscriptWord>,
    isCueActive: Boolean,
    speakerColor: Color,
    currentPositionMs: Long,
    onSeekTo: (Long) -> Unit
) {
    val emo = EmotionTag.fromRaw(segment.emotion)
    val cardBg = if (isCueActive) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val cardBorder = if (isCueActive) {
        BorderStroke(1.5.dp, speakerColor)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }

    Surface(
        color = cardBg,
        border = cardBorder,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transcript_bubble_${segment.orderIndex}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            // Speaker tag + Time range + Emotion badge
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(12.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(speakerColor)
                    )
                    Text(
                        text = segment.speakerId,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = speakerColor
                    )
                    Text(
                        text = "• ${emo.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable { onSeekTo(segment.startMs) }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${formatTimestampMs(segment.startMs)} → ${formatTimestampMs(segment.endMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Word-level karaoke tokens wrapped via FlowRow
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                words.forEach { timedWord ->
                    val state = when {
                        currentPositionMs in timedWord.startMs..timedWord.endMs -> WordPlaybackState.ACTIVE
                        currentPositionMs > timedWord.endMs -> WordPlaybackState.SPOKEN
                        else -> WordPlaybackState.UPCOMING
                    }
                    KaraokeWordToken(
                        timedWord = timedWord,
                        state = state,
                        speakerAccent = speakerColor,
                        onClick = { onSeekTo(timedWord.startMs) }
                    )
                }
            }
        }
    }
}

@Composable
private fun KaraokeWordToken(
    timedWord: TimedTranscriptWord,
    state: WordPlaybackState,
    speakerAccent: Color,
    onClick: () -> Unit
) {
    val targetBg = when (state) {
        WordPlaybackState.ACTIVE -> MaterialTheme.colorScheme.primaryContainer
        WordPlaybackState.SPOKEN -> Color.Transparent
        WordPlaybackState.UPCOMING -> Color.Transparent
    }
    val animatedBg by animateColorAsState(targetValue = targetBg, label = "karaoke_word_bg")

    val textColor = when (state) {
        WordPlaybackState.ACTIVE -> MaterialTheme.colorScheme.onPrimaryContainer
        WordPlaybackState.SPOKEN -> MaterialTheme.colorScheme.onSurface
        WordPlaybackState.UPCOMING -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    }

    val border = when (state) {
        WordPlaybackState.ACTIVE -> BorderStroke(1.dp, speakerAccent)
        else -> null
    }

    Surface(
        color = animatedBg,
        border = border,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .semantics { contentDescription = "Word ${timedWord.word} at ${formatTimestampMs(timedWord.startMs)}" }
            .testTag("transcript_word_${timedWord.segmentId}_${timedWord.wordIndex}")
    ) {
        Text(
            text = timedWord.word,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = when (state) {
                WordPlaybackState.ACTIVE -> FontWeight.Bold
                WordPlaybackState.SPOKEN -> FontWeight.Medium
                WordPlaybackState.UPCOMING -> FontWeight.Normal
            },
            color = textColor
        )
    }
}
