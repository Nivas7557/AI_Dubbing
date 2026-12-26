// File: TimelineFrameMapper.kt
// Purpose: Snaps dialogue cue timestamps to exact video frame boundaries and computes
// strictly monotonic, non-overlapping, empty-range-proof PCM sample windows.
package com.example.audio

import com.example.data.local.DialogueSegmentEntity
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

    // Coerces value safely even if min > max due to rounding or edge-case tail cues.
    private fun safeCoerceInt(value: Int, a: Int, b: Int): Int {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return value.coerceIn(lo, hi)
    }

    private fun safeCoerceLong(value: Long, a: Long, b: Long): Long {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return value.coerceIn(lo, hi)
    }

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
        if (frameIndex <= 0L || sampleRate <= 0) return 0
        return ((frameIndex.toDouble() / fps) * sampleRate).roundToLong().coerceAtLeast(0L).toInt()
    }

    // Builds strictly monotonic frame-snapped slots covering every cue without overlap or out-of-range crashes.
    fun mapSegmentsToFrames(
        segments: List<DialogueSegmentEntity>,
        videoFps: Float,
        totalDurationMs: Long,
        sampleRate: Int,
        lipOffsetMs: Int,
        breathGapMs: Int = 20,
        bufferTotalSamples: Int? = null
    ): List<FrameAlignedCueSlot> {
        if (segments.isEmpty()) return emptyList()

        val fps = normalizeFps(videoFps)
        val safeDurationMs = totalDurationMs.coerceAtLeast(1000L)
        val exactTotalSamples = (bufferTotalSamples ?: ((safeDurationMs / 1000.0) * sampleRate).toInt())
            .coerceAtLeast(sampleRate.coerceAtLeast(1))
        val totalFrames = maxOf(2L, ((safeDurationMs / 1000.0) * fps).roundToLong())
        val breathGapFrames = maxOf(1L, ((breathGapMs / 1000.0) * fps).roundToLong())
        val minCueFrames = maxOf(2L, floor(fps * 0.25).toLong()).coerceAtMost(totalFrames)
        val lastValidSample = (exactTotalSamples - 1).coerceAtLeast(0)

        // First pass: snap raw start/end timestamps to exact video frame indices inside [0, totalFrames].
        val snapped = segments.mapIndexed { idx, seg ->
            val maxStartMs = (safeDurationMs - 250L).coerceAtLeast(0L)
            val rawStart = safeCoerceLong(seg.startMs + lipOffsetMs, 0L, maxStartMs)
            val rawEnd = safeCoerceLong(seg.endMs + lipOffsetMs, rawStart + 250L, safeDurationMs)
            val maxStartFrame = (totalFrames - minCueFrames).coerceAtLeast(0L)
            val sFrame = safeCoerceLong(snapMsToFrameIndex(rawStart, fps), 0L, maxStartFrame)
            val eFrame = safeCoerceLong(snapMsToFrameIndex(rawEnd, fps), sFrame + minCueFrames, totalFrames)
            Triple(idx, seg, sFrame to eFrame)
        }

        // Second pass: enforce strict monotonic frame order and compute available gap windows.
        val slots = ArrayList<FrameAlignedCueSlot>(snapped.size)
        var prevEndFrame = 0L

        for (i in snapped.indices) {
            val (idx, seg, range) = snapped[i]
            val maxFrameStart = (totalFrames - 1L).coerceAtLeast(0L)
            val startFrame = safeCoerceLong(maxOf(range.first, prevEndFrame), 0L, maxFrameStart)
            val nominalEndFrame = safeCoerceLong(maxOf(range.second, startFrame + minCueFrames), startFrame + 1L, totalFrames)
            prevEndFrame = nominalEndFrame

            val nextRawStartFrame = if (i + 1 < snapped.size) {
                snapped[i + 1].third.first
            } else {
                totalFrames
            }
            // Allow gentle extension into trailing silence gap without colliding with next speaker's start frame.
            val availableEndFrame = if (i + 1 < snapped.size) {
                safeCoerceLong(
                    maxOf(nominalEndFrame, nextRawStartFrame - breathGapFrames),
                    nominalEndFrame,
                    totalFrames
                )
            } else {
                totalFrames
            }

            val slotStartSample = safeCoerceInt(
                frameToSampleIndex(startFrame, fps, sampleRate),
                0,
                lastValidSample
            )
            val minSlotEnd = (slotStartSample + 1).coerceAtMost(exactTotalSamples)
            val slotEndSample = safeCoerceInt(
                frameToSampleIndex(nominalEndFrame, fps, sampleRate),
                minSlotEnd,
                exactTotalSamples
            )
            val availableEndSample = safeCoerceInt(
                frameToSampleIndex(availableEndFrame, fps, sampleRate),
                slotEndSample,
                exactTotalSamples
            )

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

    // Computes smooth frame-snapped start sample strictly inside [0, totalSamples - 1] with zero range crashes.
    fun computeSafePlacementStart(
        slot: FrameAlignedCueSlot,
        mixCursorSample: Int,
        totalSamples: Int,
        fps: Double,
        sampleRate: Int,
        audioLengthSamples: Int
    ): Int {
        val lastValidSample = (totalSamples - 1).coerceAtLeast(0)
        val safeCursor = mixCursorSample.coerceIn(0, lastValidSample)
        val nominal = slot.slotStartSample.coerceIn(0, lastValidSample)
        val snapStep = maxOf(1, (sampleRate / fps).roundToLong().toInt())

        if (nominal >= safeCursor) {
            // Pull back up to 2 frames into preceding silence only when the cue slightly exceeds its slot.
            val maxPullSamples = frameToSampleIndex(2L, fps, sampleRate)
            val slackBefore = (nominal - safeCursor).coerceIn(0, maxPullSamples)
            val room = (slot.availableEndSample - nominal).coerceAtLeast(0)
            val needed = (audioLengthSamples - room).coerceAtLeast(0)
            val pull = minOf(slackBefore, needed)
            val shifted = (nominal - pull).coerceAtLeast(safeCursor)
            val snapped = (shifted / snapStep) * snapStep
            return safeCoerceInt(snapped, safeCursor, lastValidSample)
        }

        // Never jump backward onto active speech from the previous cue; snap cleanly forward to safeCursor.
        val snappedCursor = ((safeCursor.toLong() + snapStep - 1L) / snapStep) * snapStep
        return safeCoerceInt(snappedCursor.toInt(), safeCursor, lastValidSample)
    }
}
