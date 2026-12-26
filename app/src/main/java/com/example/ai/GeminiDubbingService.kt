// File: GeminiDubbingService.kt
// Purpose: Uses Firebase AI Logic (Gemini multimodal) to analyze uploaded video/audio clips
// and generate lip-timed, emotion-tagged dubbing cues with automatic model failover.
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

private const val TAG = "GeminiDubbingService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

// Structured result returned by Gemini containing source language, speaker profile, and timed cues.
data class GeminiDubbingAnalysis(
    val detectedSourceLanguage: String,
    val speakerVoiceSummary: String,
    val segments: List<DialogueSegmentEntity>
)

// Multimodal Gemini client producing structured JSON dubbing scripts via Firebase AI Logic.
class GeminiDubbingService(private val context: Context) {

    // Enforces strict JSON output matching DialogueSegmentEntity fields and 54 Navarasa emotions.
    private val dubbingSchema = Schema.obj(
        properties = mapOf(
            "detectedSourceLanguage" to Schema.string(
                description = "Primary spoken language detected in the clip, e.g. Telugu, Hindi, English"
            ),
            "speakerVoiceSummary" to Schema.string(
                description = "Concise vocal characterization including pitch depth, cadence, and emotional intensity"
            ),
            "segments" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "startMs" to Schema.integer(description = "Dialogue cue start timestamp in milliseconds"),
                        "endMs" to Schema.integer(description = "Dialogue cue end timestamp in milliseconds"),
                        "speakerId" to Schema.string(description = "Consistent speaker label including TRUE heard/seen gender and vocal warmth, e.g. Host (Warm Female), Speaker 2 (Male)"),
                        "originalText" to Schema.string(description = "Complete, verbatim transcription of every spoken word in this cue"),
                        "dubbedText" to Schema.string(
                            description = "Complete, meaning-faithful, natural spoken translation in target language covering EVERY clause in originalText (never drop phrases or omit sentences), without stage directions or brackets"
                        ),
                        "syllableCount" to Schema.integer(description = "Approximate syllable count of dubbedText"),
                        "emotion" to Schema.enumeration(
                            values = EmotionTag.entries.map { it.name },
                            description = "True vocal Navarasa emotion actually heard in the voice and seen on the speaker's face (do NOT force Raudra/Bibhatsa for calm or smiling conversational speech)"
                        ),
                        "pitchScale" to Schema.double(description = "Relative vocal pitch multiplier between 0.75 and 1.30"),
                        "speakingRate" to Schema.double(description = "Relative speaking cadence multiplier between 0.80 and 1.30"),
                        "pauseBeforeMs" to Schema.integer(description = "Natural silence gap before speaking in ms"),
                        "energyLevel" to Schema.double(description = "Vocal intensity from 0.2 to 1.0")
                    )
                ),
                description = "Ordered timeline of OTT-style timed dubbing segments"
            )
        )
    )

    // Builds JSON generation config with the requested Gemini thinking budget.
    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = dubbingSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    // Primary high-quality model for nuanced prosody splitting & emotion tagging.
    private val primaryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    // Fast lightweight failover model used on timeouts or transient 429/503/504 errors.
    private val fallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    // Returns true only for transient capacity/timeout failures worth retrying on fallbackModel.
    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    // Executes an AI call with bounded timeout and automatic failover to the backup model.
    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    // Streams Gemini's multimodal analysis of extracted WAV audio + optional keyframes into timed dubbing cues.
    suspend fun analyzeAndGenerateLipTimedDub(
        projectId: Long,
        mediaBytes: ByteArray,
        mimeType: String,
        telemetry: VideoTelemetry,
        targetLanguage: DubLanguage,
        speechWindows: List<AcousticSpeechWindow> = emptyList(),
        videoFrames: List<ByteArray> = emptyList()
    ): GeminiDubbingAnalysis {
        val acousticAnchorsText = if (speechWindows.isNotEmpty()) {
            buildString {
                appendLine("DETECTED ACOUSTIC SPEECH WINDOWS FROM EXTRACTED AUDIO (${speechWindows.size} bursts):")
                speechWindows.take(40).forEachIndexed { idx, w ->
                    appendLine(
                        "  #${idx + 1}: [${w.startMs}ms..${w.endMs}ms] (${String.format(java.util.Locale.US, "%.1fs", (w.endMs - w.startMs) / 1000.0)}) " +
                            "energy=${String.format(java.util.Locale.US, "%.2f", w.peakRms)} style=${w.tempoHint}"
                    )
                }
            }
        } else {
            "ACOUSTIC SPEECH WINDOWS: Listen closely to the raw audio track for natural pauses and emotional shifts."
        }

        val visualHintLine = if (videoFrames.isNotEmpty()) {
            "- Attached ${videoFrames.size} video keyframes so you can visually verify each speaker's gender, age, smiling warmth, and facial expression."
        } else {
            "- Audio-only analysis: identify gender and tone purely from the human voice timbre, resonance, and speaking cadence (ignore background music bass)."
        }

        val charBudgetRule = if (targetLanguage == DubLanguage.ENGLISH || targetLanguage == DubLanguage.SPANISH || targetLanguage == DubLanguage.FRENCH) {
            "~13-15 characters per second"
        } else {
            "~11-14 non-space characters per second"
        }

        val promptText = """
            You are an expert OTT Cinema Dubbing Director (like Netflix / Prime Video multi-language localization).
            Analyze the extracted audio track${if (videoFrames.isNotEmpty()) " AND the attached video keyframes" else ""} carefully so translated dialogue preserves FULL meaning, exact speaker gender, authentic tone, and smooth natural flow:
            - Total clip duration: ${telemetry.durationMs} ms (${telemetry.fps} FPS)
            - Detected natural silence gaps: ${telemetry.detectedPausesCount}
            - Target dubbing language: ${targetLanguage.displayName} (${targetLanguage.localeTag})
            $visualHintLine
            $acousticAnchorsText
            CRITICAL ACCURACY, GENDER, EMOTION & COMPLETENESS RULES:
            1. TRUE SPEAKER GENDER & TIMBRE (CRITICAL): Determine each speaker's gender, age, and vocal warmth DIRECTLY from the voice timbre${if (videoFrames.isNotEmpty()) " and the speaker's face in the keyframes" else ""}. Background piano/music can confuse naive pitch trackers — NEVER label a female speaker as "Male Baritone" or vice versa! Use clear speakerId labels like "Host (Warm Female)" or "Guest (Male)".
            2. TRUE EMOTION MATCHING (CRITICAL): Match the ACTUAL emotion you hear and see! A warm, calm, smiling, or reflective podcast/advice speaker should be tagged TENDER, SOOTHING, SERENE, NEUTRAL, PLAYFUL, TEASING, or HAPPY — do NOT falsely assign BIBHATSA (Cold Scorn/Cynical/Bitter) or RAUDRA (Threatening/Fierce/Angry) just because the topic mentions a flaw or mistake!
            3. 100% COMPLETE, MEANING-FAITHFUL TRANSLATION (CRITICAL): First transcribe every spoken word accurately into `originalText`. Then translate EVERY clause, thought, and nuance into natural, fluent spoken ${targetLanguage.displayName} in `dubbedText`. NEVER drop phrases, skip clauses, or omit short exclamations like "Oh yes", "Whenever you try to...", or "who cannot take correction"!
            4. NATURAL SPOKEN FLOW & TIMING: Keep phrasing idiomatic and spoken (not stiff textbook literal), aiming roughly around $charBudgetRule so TTS delivers it smoothly around 0.90x–1.18x. It is much better to be slightly natural and complete than to delete meaning!
            5. TIMING CONTINUITY: Anchor [startMs, endMs] cleanly onto real speech boundaries without overlapping cues. Avoid unnecessary dead gaps between consecutive phrases of the same sentence so playback flows smoothly and continuously.
            6. PROSODY TUNING: Set pitchScale (0.85..1.18), speakingRate (0.88..1.18), and energyLevel (0.35..0.95) accurately for the speaker's real delivery (warm conversational speech is typically ~0.55–0.78 energy, ~0.96–1.05 rate).
            7. Write pure spoken ${targetLanguage.displayName} dialogue with natural punctuation (,, ., ?, !) and zero bracketed stage notes.
            8. If the clip has little or no speech, return at least 1 scene narration segment within [0, ${minOf(telemetry.durationMs, 4000L)}].
        """.trimIndent()

        verifyAppCheckBeforeAiCall(context)

        val requestContent = content {
            videoFrames.take(3).forEach { jpegBytes ->
                inlineData(jpegBytes, "image/jpeg")
            }
            inlineData(mediaBytes, mimeType)
            text(promptText)
        }

        val rawJson = try {
            runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(requestContent).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }
        } catch (e: IllegalStateException) {
            if (e.message?.contains("Default FirebaseApp is not initialized") == true) {
                throw IllegalStateException(
                    "Firebase is not configured in this APK build (missing app/google-services.json). " +
                        "Make sure app/google-services.json is included in your GitHub repo or GOOGLE_SERVICES_JSON secret, then rebuild.",
                    e
                )
            }
            throw e
        }

        if (rawJson.isBlank()) {
            throw IllegalStateException("Gemini returned an empty dubbing analysis.")
        }

        return parseDubbingJson(projectId, rawJson, telemetry.durationMs)
    }

    // Parses Gemini JSON output and clamps timestamps, pitch, speed, and energy into safe bounds.
    private fun parseDubbingJson(
        projectId: Long,
        jsonString: String,
        totalDurationMs: Long
    ): GeminiDubbingAnalysis {
        val root = JSONObject(jsonString)
        val detectedLanguage = root.optString("detectedSourceLanguage", "Auto-Detected")
        val voiceSummary = root.optString("speakerVoiceSummary", "Expressive dialogue cadence")
        val arr = root.optJSONArray("segments")
            ?: throw IllegalStateException("Gemini response did not contain dialogue segments.")

        val segments = mutableListOf<DialogueSegmentEntity>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val start = obj.optLong("startMs", 0L).coerceIn(0L, (totalDurationMs - 300L).coerceAtLeast(0L))
            val end = obj.optLong("endMs", start + 1500L).coerceIn(start + 300L, totalDurationMs)
            segments.add(
                DialogueSegmentEntity(
                    projectId = projectId,
                    orderIndex = i,
                    startMs = start,
                    endMs = end,
                    speakerId = obj.optString("speakerId", "Speaker 1").ifBlank { "Speaker 1" },
                    originalText = obj.optString("originalText", ""),
                    dubbedText = obj.optString("dubbedText", ""),
                    syllableCount = obj.optInt("syllableCount", 6).coerceAtLeast(1),
                    emotion = EmotionTag.fromRaw(obj.optString("emotion", "NEUTRAL")).name,
                    pitchScale = obj.optDouble("pitchScale", 1.0).toFloat().coerceIn(0.75f, 1.30f),
                    speakingRate = obj.optDouble("speakingRate", 1.0).toFloat().coerceIn(0.75f, 1.35f),
                    pauseBeforeMs = obj.optInt("pauseBeforeMs", 0).coerceAtLeast(0),
                    energyLevel = obj.optDouble("energyLevel", 0.75).toFloat().coerceIn(0.2f, 1.0f)
                )
            )
        }

        if (segments.isEmpty()) {
            throw IllegalStateException("No dialogue segments were extracted from this clip.")
        }

        return GeminiDubbingAnalysis(
            detectedSourceLanguage = detectedLanguage,
            speakerVoiceSummary = voiceSummary,
            segments = segments
        )
    }
}
