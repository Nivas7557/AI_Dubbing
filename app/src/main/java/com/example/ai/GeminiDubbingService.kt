// File: GeminiDubbingService.kt
// Purpose: Cleanly rebuilt multimodal Gemini dubbing director using extracted 16 kHz audio +
// optional keyframes to produce natural sentence-level translations, accurate speaker gender &
// emotion, and strictly sanitized non-overlapping timestamps.
package com.example.ai

import android.content.Context
import android.util.Log
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.AcousticSpeechWindow
import com.example.domain.model.DubLanguage
import com.example.domain.model.EmotionTag
import com.example.domain.model.VideoTelemetry
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Locale

private const val TAG = "GeminiDubbingService"
private const val PRIMARY_TIMEOUT_MS = 28_000L
private const val FALLBACK_TIMEOUT_MS = 38_000L

private val TRANSIENT_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val BLOCKED_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable", "overloaded", "high demand", "resource exhausted",
    "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

data class GeminiDubbingAnalysis(
    val detectedSourceLanguage: String,
    val speakerVoiceSummary: String,
    val segments: List<DialogueSegmentEntity>
)

class GeminiDubbingService(private val context: Context) {

    private val dubbingSchema = Schema.obj(
        properties = mapOf(
            "detectedSourceLanguage" to Schema.string(
                description = "Primary spoken language detected in the clip, e.g. English, Telugu, Hindi"
            ),
            "speakerVoiceSummary" to Schema.string(
                description = "Short natural description of speaker gender, tone warmth, and delivery style"
            ),
            "segments" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "startMs" to Schema.integer(description = "Cue start timestamp in ms within video duration"),
                        "endMs" to Schema.integer(description = "Cue end timestamp in ms within video duration"),
                        "speakerId" to Schema.string(description = "Consistent label with TRUE gender, e.g. Host (Warm Female)"),
                        "originalText" to Schema.string(description = "Complete verbatim transcription of spoken words in this sentence"),
                        "dubbedText" to Schema.string(description = "Natural, idiomatic, everyday cinema-quality spoken translation covering FULL meaning with zero stage notes"),
                        "syllableCount" to Schema.integer(description = "Approximate spoken syllable count of dubbedText"),
                        "emotion" to Schema.enumeration(
                            values = EmotionTag.entries.map { it.name },
                            description = "Authentic emotion heard/seen (keep calm conversational advice as NEUTRAL/TENDER/SERENE/HAPPY, NOT angry/scorn)"
                        ),
                        "pitchScale" to Schema.double(description = "Relative pitch multiplier 0.85..1.18"),
                        "speakingRate" to Schema.double(description = "Relative speed multiplier 0.88..1.16"),
                        "pauseBeforeMs" to Schema.integer(description = "Silence before this cue in ms"),
                        "energyLevel" to Schema.double(description = "Vocal intensity 0.3..0.95")
                    )
                ),
                description = "Ordered sentence-level dubbing timeline"
            )
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = dubbingSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private val primaryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase(Locale.US)
            if ("app check" in msg || BLOCKED_STATUS_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_STATUS_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun analyzeAndGenerateLipTimedDub(
        projectId: Long,
        mediaBytes: ByteArray,
        mimeType: String,
        telemetry: VideoTelemetry,
        targetLanguage: DubLanguage,
        speechWindows: List<AcousticSpeechWindow> = emptyList(),
        videoFrames: List<ByteArray> = emptyList()
    ): GeminiDubbingAnalysis {
        verifyAppCheckBeforeAiCall(context)

        val validBursts = speechWindows
            .filter { it.startMs in 0L until telemetry.durationMs && it.endMs > it.startMs }
            .take(32)
        val timingHintBlock = if (validBursts.isNotEmpty()) {
            buildString {
                appendLine("DETECTED SPEECH BURSTS (${validBursts.size}):")
                validBursts.forEachIndexed { i, w ->
                    val sec = String.format(Locale.US, "%.1fs", (w.endMs - w.startMs) / 1000.0)
                    appendLine("  #${i + 1}: [${w.startMs}ms..${w.endMs}ms] ($sec, ${w.tempoHint})")
                }
            }
        } else {
            "Listen directly to the extracted audio to align every sentence boundary."
        }

        val visualNote = if (videoFrames.isNotEmpty()) {
            "Attached ${videoFrames.size} keyframes — verify speaker gender, age, and facial warmth visually."
        } else {
            "Audio-only: judge speaker gender strictly from vocal timbre (ignore background music bass)."
        }

        val prompt = """
            You are a veteran cinema dubbing director creating a smooth, natural ${targetLanguage.displayName} (${targetLanguage.localeTag}) dub.
            Clip duration: ${telemetry.durationMs} ms (${telemetry.fps} FPS).
            $visualNote
            $timingHintBlock

            RULES FOR HIGHEST QUALITY DUBBING:
            1. SENTENCE-LEVEL TIMING: Split cleanly at natural pauses so cues are ideally 1.8s–6.5s long. NEVER cram 10+ seconds of multiple sentences into one cue, and NEVER orphan a tiny < 0.6s mid-sentence tail fragment.
            2. TRUE SPEAKER GENDER: Identify each speaker's actual gender & warmth consistently across every cue (e.g., "Host (Warm Female)").
            3. AUTHENTIC EMOTION: Match real spoken & facial mood. Calm/warm/smiling advice MUST be NEUTRAL, TENDER, SERENE, or HAPPY — never falsely tag ANGRY/RAUDRA or SCORN/BIBHATSA.
            4. ISOCHRONOUS SPOKEN ${targetLanguage.displayName.uppercase(Locale.US)} (TIMING MATCH): Transcribe every word verbatim in `originalText`. Translate the FULL emotional meaning into natural, everyday, flowing spoken ${targetLanguage.displayName} in `dubbedText` — avoid stiff literal bookish words. Match each cue's spoken length to its [startMs, endMs] duration (~3.0–4.2 syllables/sec for Telugu/Indic, concise natural phrasing when the clip is tight so nothing gets cut or rushed; if the translation is slightly shorter than the English clip, keep it crisp and calm with natural pauses rather than adding filler words).
            5. SMOOTH CONTINUITY: Align [startMs, endMs] inside [0, ${telemetry.durationMs}] with zero overlaps and natural short breaths (~50–150ms) between sentences.
            6. PROSODY: Keep pitchScale in 0.88..1.14, speakingRate in 0.92..1.10, energyLevel in 0.40..0.90.
            7. Output pure spoken dialogue with natural punctuation (,, ., ?, !) and ZERO brackets or stage directions.
            8. If there is no speech, return 1 scene cue inside [0, ${minOf(telemetry.durationMs, 4000L)}].
        """.trimIndent()

        val requestContent = content {
            videoFrames.take(3).forEach { inlineData(it, "image/jpeg") }
            inlineData(mediaBytes, mimeType)
            text(prompt)
        }

        val rawJson = try {
            runWithFallback { model ->
                val sb = StringBuilder()
                model.generateContentStream(requestContent).collect { chunk ->
                    chunk.text?.let { if (it.isNotEmpty()) sb.append(it) }
                }
                sb.toString()
            }
        } catch (e: IllegalStateException) {
            if (e.message?.contains("Default FirebaseApp is not initialized") == true) {
                throw IllegalStateException(
                    "Firebase is not configured in this APK build (missing app/google-services.json).", e
                )
            }
            throw e
        }

        if (rawJson.isBlank()) throw IllegalStateException("Gemini returned an empty script response.")
        return parseAndSanitize(projectId, rawJson, telemetry.durationMs)
    }

    private fun parseAndSanitize(
        projectId: Long,
        jsonString: String,
        totalDurationMs: Long
    ): GeminiDubbingAnalysis {
        val root = JSONObject(jsonString)
        val sourceLang = root.optString("detectedSourceLanguage", "Auto-Detected")
        val voiceSummary = root.optString("speakerVoiceSummary", "Natural conversational voice")
        val arr = root.optJSONArray("segments")
            ?: throw IllegalStateException("Gemini response contained no dialogue segments.")

        val safeTotal = totalDurationMs.coerceAtLeast(1000L)
        val raw = mutableListOf<DialogueSegmentEntity>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val orig = obj.optString("originalText", "").trim()
            val dub = obj.optString("dubbedText", "").trim()
            if (orig.isEmpty() && dub.isEmpty()) continue
            val start = obj.optLong("startMs", 0L).coerceIn(0L, (safeTotal - 300L).coerceAtLeast(0L))
            val end = obj.optLong("endMs", start + 1500L).coerceIn((start + 300L).coerceAtMost(safeTotal), safeTotal)
            raw.add(
                DialogueSegmentEntity(
                    projectId = projectId,
                    orderIndex = i,
                    startMs = start,
                    endMs = end,
                    speakerId = obj.optString("speakerId", "Speaker 1").trim().ifBlank { "Speaker 1" },
                    originalText = orig,
                    dubbedText = dub.ifBlank { orig },
                    syllableCount = obj.optInt("syllableCount", 6).coerceAtLeast(1),
                    emotion = EmotionTag.fromRaw(obj.optString("emotion", "NEUTRAL")).name,
                    pitchScale = obj.optDouble("pitchScale", 1.0).toFloat().coerceIn(0.82f, 1.22f),
                    speakingRate = obj.optDouble("speakingRate", 1.0).toFloat().coerceIn(0.84f, 1.22f),
                    pauseBeforeMs = obj.optInt("pauseBeforeMs", 0).coerceAtLeast(0),
                    energyLevel = obj.optDouble("energyLevel", 0.68).toFloat().coerceIn(0.25f, 1.0f)
                )
            )
        }

        val cleaned = sanitizeTimeline(raw, safeTotal)
        if (cleaned.isEmpty()) throw IllegalStateException("No dialogue segments could be parsed from this clip.")
        return GeminiDubbingAnalysis(sourceLang, voiceSummary, cleaned)
    }

    private fun sanitizeTimeline(
        input: List<DialogueSegmentEntity>,
        totalDurationMs: Long
    ): List<DialogueSegmentEntity> {
        val sorted = input.sortedBy { it.startMs }
        val out = mutableListOf<DialogueSegmentEntity>()

        for (seg in sorted) {
            if (out.isNotEmpty()) {
                val prev = out.last()
                val segDur = seg.endMs - seg.startMs
                val gap = (seg.startMs - prev.endMs).coerceAtLeast(0L)
                val sameSpeaker = prev.speakerId.equals(seg.speakerId, ignoreCase = true)
                // Merge orphaned tiny fragments into their parent sentence cleanly.
                if (segDur < 600L && gap < 400L && sameSpeaker && (prev.endMs - prev.startMs) < 7500L) {
                    out[out.lastIndex] = prev.copy(
                        endMs = maxOf(prev.endMs, seg.endMs).coerceAtMost(totalDurationMs),
                        originalText = "${prev.originalText} ${seg.originalText}".trim(),
                        dubbedText = "${prev.dubbedText} ${seg.dubbedText}".trim(),
                        syllableCount = prev.syllableCount + seg.syllableCount
                    )
                    continue
                }
                // Resolve overlaps strictly monotonically.
                if (seg.startMs < prev.endMs) {
                    val trimmedPrevEnd = (seg.startMs - 24L).coerceAtLeast(prev.startMs + 300L)
                    if (trimmedPrevEnd < prev.endMs && prev.endMs - prev.startMs >= 600L) {
                        out[out.lastIndex] = prev.copy(endMs = trimmedPrevEnd)
                    }
                    val adjStart = (out.last().endMs + 24L).coerceIn(0L, (totalDurationMs - 260L).coerceAtLeast(0L))
                    val adjEnd = maxOf(seg.endMs, adjStart + 260L).coerceAtMost(totalDurationMs)
                    if (adjEnd - adjStart >= 240L) {
                        out.add(seg.copy(startMs = adjStart, endMs = adjEnd))
                    } else {
                        out[out.lastIndex] = out.last().copy(
                            endMs = maxOf(out.last().endMs, seg.endMs).coerceAtMost(totalDurationMs),
                            originalText = "${out.last().originalText} ${seg.originalText}".trim(),
                            dubbedText = "${out.last().dubbedText} ${seg.dubbedText}".trim()
                        )
                    }
                    continue
                }
            }
            out.add(seg)
        }

        return out.mapIndexed { idx, s ->
            val prevEnd = if (idx == 0) 0L else out[idx - 1].endMs
            s.copy(
                orderIndex = idx,
                pauseBeforeMs = if (idx == 0) s.pauseBeforeMs else (s.startMs - prevEnd).toInt().coerceAtLeast(0)
            )
        }
    }
}
