// File: TimelineFrameMapper.kt
// Purpose: Snaps dialogue cue timestamps to exact video frame boundaries and computes
// monotonic, non-overlapping PCM sample windows plus natural text budgets per frame slot.
package com.example.audio

import com.example.data.local.DialogueSegmentEntity
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

// Exact frame-aligned synthesis window for one dialogue cue.
data class FrameAlignedCueSlot(
    val index: Int,
    val segment: DialogueSegmentEntity,
    val startFrame: Long,
    val endFrame: Long,
    val frameCount: Long,
    val slotStartSample: Int,
    val slotEndSample: Int,
    val availableEndSample: Int,
    val targetDurationMs: Long,
    val availableDurationMs: Long
)

// Maps variable-FPS video durations cleanly onto exact audio sample positions.
object TimelineFrameMapper {

    // Sanitizes frame rates (e.g., 23.976, 24, 29.97, 30, 60) to avoid division by zero.
    fun normalizeFps(rawFps: Float): Double {
        return if (rawFps.isFinite() && rawFps in 10f..120f) rawFps.toDouble() else 30.0
    }

    // Snaps any millisecond timestamp to the nearest exact video frame boundary.
    fun snapMsToFrameIndex(ms: Long, fps: Double): Long {
        if (ms <= 0L) return 0L
        return ((ms / 1000.0) * fps).roundToLong().coerceAtLeast(0L)
    }

    // Converts a video frame index into an exact mono PCM sample index.
    fun frameToSampleIndex(frameIndex: Long, fps: Double, sampleRate: Int): Int {
        if (frameIndex <= 0L) return 0
        return ((frameIndex.toDouble() / fps) * sampleRate).roundToLong().coerceAtLeast(0L).toInt()
    }

    // Builds strictly monotonic frame-snapped slots covering every cue without overlap or cut-off.
    fun mapSegmentsToFrames(
        segments: List<DialogueSegmentEntity>,
        videoFps: Float,
        totalDurationMs: Long,
        sampleRate: Int,
        lipOffsetMs: Int,
        breathGapMs: Int = 40
    ): List<FrameAlignedCueSlot> {
        if (segments.isEmpty()) return emptyList()

        val fps = normalizeFps(videoFps)
        val totalFrames = maxOf(
            1L,
            ceil((totalDurationMs.coerceAtLeast(1000L) / 1000.0) * fps).toLong()
        )
        val totalSamples = frameToSampleIndex(totalFrames, fps, sampleRate)
            .coerceAtLeast((sampleRate * 1.0).toInt())
        val breathGapFrames = maxOf(1L, ((breathGapMs / 1000.0) * fps).roundToLong())
        val breathGapSamples = frameToSampleIndex(breathGapFrames, fps, sampleRate)
        val minCueFrames = maxOf(2L, floor(fps * 0.28).toLong()) // >= ~280ms per frame slot

        // First pass: snap raw start/end timestamps to exact video frame indices.
        val snapped = segments.mapIndexed { idx, seg ->
            val rawStart = (seg.startMs + lipOffsetMs).coerceIn(0L, totalDurationMs)
            val rawEnd = (seg.endMs + lipOffsetMs).coerceIn(rawStart + 180L, totalDurationMs)
            var sFrame = snapMsToFrameIndex(rawStart, fps).coerceIn(0L, (totalFrames - minCueFrames).coerceAtLeast(0L))
            var eFrame = snapMsToFrameIndex(rawEnd, fps).coerceIn(sFrame + minCueFrames, totalFrames)
            Triple(idx, seg, sFrame to eFrame)
        }

        // Second pass: enforce strict monotonic frame order and compute available gap windows.
        val slots = ArrayList<FrameAlignedCueSlot>(snapped.size)
        var prevEndFrame = 0L

        for (i in snapped.indices) {
            val (idx, seg, range) = snapped[i]
            val startFrame = maxOf(range.first, prevEndFrame)
                .coerceIn(0L, (totalFrames - 1L).coerceAtLeast(0L))
            val nominalEndFrame = maxOf(range.second, startFrame + minCueFrames)
                .coerceAtMost(totalFrames)
            prevEndFrame = nominalEndFrame

            val nextRawStartFrame = if (i + 1 < snapped.size) {
                snapped[i + 1].third.first
            } else {
                totalFrames
            }
            // Allow gentle extension into trailing silence gap without touching next speaker's frame.
            val availableEndFrame = if (i + 1 < snapped.size) {
                maxOf(
                    nominalEndFrame,
                    (nextRawStartFrame - breathGapFrames).coerceAtLeast(nominalEndFrame)
                ).coerceAtMost(totalFrames)
            } else {
                totalFrames
            }

            val slotStartSample = frameToSampleIndex(startFrame, fps, sampleRate)
                .coerceIn(0, (totalSamples - 1).coerceAtLeast(0))
            val slotEndSample = frameToSampleIndex(nominalEndFrame, fps, sampleRate)
                .coerceIn(slotStartSample + 1, totalSamples)
            val availableEndSample = frameToSampleIndex(availableEndFrame, fps, sampleRate)
                .coerceIn(slotEndSample, totalSamples)
                .let { endPos ->
                    if (i + 1 < snapped.size && endPos + breathGapSamples < totalSamples) {
                        endPos
                    } else {
                        endPos
                    }
                }

            val frameCount = (nominalEndFrame - startFrame).coerceAtLeast(1L)
            val targetDurationMs = ((frameCount.toDouble() / fps) * 1000.0).roundToLong()
            val availableDurationMs = (((availableEndFrame - startFrame).coerceAtLeast(1L).toDouble() / fps) * 1000.0).roundToLong()

            slots.add(
                FrameAlignedCueSlot(
                    index = idx,
                    segment = seg,
                    startFrame = startFrame,
                    endFrame = nominalEndFrame,
                    frameCount = frameCount,
                    slotStartSample = slotStartSample,
                    slotEndSample = slotEndSample,
                    availableEndSample = availableEndSample,
                    targetDurationMs = targetDurationMs,
                    availableDurationMs = availableDurationMs
                )
            )
        }
        return slots
    }

    // Computes smooth sample offset keeping speech tightly locked to video frames even if a line ran slightly long.
    fun computeSafePlacementStart(
        slot: FrameAlignedCueSlot,
        mixCursorSample: Int,
        totalSamples: Int,
        fps: Double,
        sampleRate: Int,
        audioLengthSamples: Int
    ): Int {
        val nominal = slot.slotStartSample
        if (nominal >= mixCursorSample) {
            // Pull back at most 3 video frames into prior silence if the utterance needs room.
            val maxPullSamples = frameToSampleIndex(3L, fps, sampleRate)
            val slackBefore = (nominal - mixCursorSample).coerceIn(0, maxPullSamples)
            val room = (slot.availableEndSample - nominal).coerceAtLeast(0)
            val needed = (audioLengthSamples - room).coerceAtLeast(0)
            val pull = minOf(slackBefore, needed)
            val shifted = nominal - pull
            // Re-snap shifted start to the nearest video frame boundary.
            val snapStep = maxOf(1, (sampleRate / fps).roundToLong().toInt())
            return ((shifted / snapStep) * snapStep).coerceIn(mixCursorSample, totalSamples - 1)
        }
        // Only delay past nominal frame when the previous sentence literally hasn't finished yet.
        val maxDrift = abs(mixCursorSample - nominal)
        val hardCap = (sampleRate * 0.45f).toInt()
        val chosen = if (maxDrift <= hardCap) mixCursorSample else nominal
        return chosen.coerceIn(0, (totalSamples - 1).coerceAtLeast(0))
    }
}
