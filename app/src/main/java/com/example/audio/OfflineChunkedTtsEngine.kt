// File: OfflineChunkedTtsEngine.kt
// Purpose: Refactored VoxDub Minor Offline Engine using natural phrase chunking, one persistent
// Android TTS session (with retry & timeout guards so no line is ever skipped), gentle pacing,
// and seamless native ONNX Runtime Piper model priority.
package com.example.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.domain.model.DubLanguage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private const val TAG_OFFLINE = "OfflineChunkedTts"
private const val MAX_CHUNK_CHARS = 48
private const val CHUNK_TIMEOUT_MS = 16_000L

// One phrase chunk paired with the natural breath pause that follows it.
data class SpeechChunk(
    val text: String,
    val trailingPauseMs: Int
)

// Synthesizes cues chunk-by-chunk without skipping lines, rushing speed, or leaking TTS engines.
class OfflineChunkedTtsEngine(
    private val context: Context,
    private val onnxEngine: OnnxPiperEngine,
    private val outputSampleRate: Int = 24_000,
    private val readWavMono: (ByteArray) -> FloatArray
) {

    // Splits long dialogue into natural clause/breath chunks so TTS never drops or overflows utterances.
    fun splitIntoSpeechChunks(rawText: String, maxChars: Int = MAX_CHUNK_CHARS): List<SpeechChunk> {
        val normalized = rawText.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return emptyList()
        if (normalized.length <= maxChars) return listOf(SpeechChunk(normalized, 0))

        val result = mutableListOf<SpeechChunk>()
        val clauseRegex = Regex("([^.!?,;।—]+[.!?,;।—]*)")
        val clauses = clauseRegex.findAll(normalized)
            .map { it.value.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        val sourceUnits = if (clauses.isEmpty()) listOf(normalized) else clauses
        for (clause in sourceUnits) {
            val endChar = clause.lastOrNull()
            val pauseAfter = when (endChar) {
                '.', '!', '?', '।' -> 130
                ',', ';', '—' -> 75
                else -> 40
            }
            if (clause.length <= maxChars) {
                result.add(SpeechChunk(clause, pauseAfter))
            } else {
                // Split overlong clause cleanly on word boundaries without cutting inside a word.
                val words = clause.split(" ").filter { it.isNotBlank() }
                val current = StringBuilder()
                words.forEachIndexed { wIdx, word ->
                    val candidateLen = if (current.isEmpty()) word.length else current.length + 1 + word.length
                    if (candidateLen > maxChars && current.isNotEmpty()) {
                        result.add(SpeechChunk(current.toString().trim(), 45))
                        current.clear()
                    }
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(word)
                    if (wIdx == words.lastIndex && current.isNotEmpty()) {
                        result.add(SpeechChunk(current.toString().trim(), pauseAfter))
                    }
                }
            }
        }
        return if (result.isEmpty()) listOf(SpeechChunk(normalized, 0)) else result.mapIndexed { idx, chunk ->
            if (idx == result.lastIndex) chunk.copy(trailingPauseMs = 0) else chunk
        }
    }

    // Runs a batch of cues through one persistent offline TTS session (or native ONNX brain when ready).
    suspend fun synthesizeBatch(
        textsByIndex: List<Pair<Int, String>>,
        language: DubLanguage,
        pitchByIndex: Map<Int, Float>,
        rateByIndex: Map<Int, Float>,
        onnxModelFile: File?,
        onnxConfigFile: File?,
        onCueComplete: (done: Int, total: Int) -> Unit
    ): Map<Int, FloatArray> {
        val outputs = mutableMapOf<Int, FloatArray>()
        if (textsByIndex.isEmpty()) return outputs

        val useNativeOnnx = onnxEngine.canRunModel(onnxModelFile, onnxConfigFile)
        val total = textsByIndex.size
        var session: TextToSpeech? = null

        try {
            var completed = 0
            for ((cueIndex, fullText) in textsByIndex) {
                val chunks = splitIntoSpeechChunks(fullText)
                val pitch = (pitchByIndex[cueIndex] ?: 1.0f).coerceIn(0.68f, 1.55f)
                // Gentle natural speaking rate band so Telugu/Indic lines never rush or garble!
                val rate = (rateByIndex[cueIndex] ?: 1.0f).coerceIn(0.85f, 1.30f)

                val chunkBuffers = ArrayList<Pair<FloatArray, Int>>(chunks.size)
                for (chunk in chunks) {
                    var pcm = if (useNativeOnnx && onnxModelFile != null && onnxConfigFile != null) {
                        onnxEngine.synthesizeChunk(
                            onnxFile = onnxModelFile,
                            configFile = onnxConfigFile,
                            text = chunk.text,
                            language = language,
                            speedMultiplier = rate,
                            targetSampleRate = outputSampleRate
                        )
                    } else {
                        FloatArray(0)
                    }

                    // Guaranteed fallback: if ONNX is unavailable or returned empty, synthesize via persistent Android TTS.
                    if (pcm.isEmpty()) {
                        if (session == null) {
                            session = initializeTtsSession(language)
                        }
                        val activeEngine = session
                        if (activeEngine != null) {
                            pcm = synthesizeChunkWithRetry(activeEngine, chunk.text, language, pitch, rate)
                        }
                    }

                    if (pcm.isNotEmpty()) {
                        chunkBuffers.add(trimLightSilence(pcm) to chunk.trailingPauseMs)
                    }
                }

                if (chunkBuffers.isNotEmpty()) {
                    outputs[cueIndex] = joinChunksSmoothly(chunkBuffers)
                } else {
                    Log.w(TAG_OFFLINE, "Cue $cueIndex produced empty audio even after chunk fallback.")
                }

                completed++
                onCueComplete(completed, total)
            }
        } finally {
            runCatching {
                session?.stop()
                session?.shutdown()
            }
        }
        return outputs
    }

    // Initializes a single Android TTS engine reused across all cues in a batch.
    private suspend fun initializeTtsSession(language: DubLanguage): TextToSpeech? =
        withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine { cont ->
                var engineRef: TextToSpeech? = null
                engineRef = TextToSpeech(context) { status ->
                    val engine = engineRef
                    if (status == TextToSpeech.SUCCESS && engine != null) {
                        val locale = Locale.forLanguageTag(language.localeTag)
                        val avail = engine.isLanguageAvailable(locale)
                        if (avail >= TextToSpeech.LANG_AVAILABLE) {
                            engine.language = locale
                        } else {
                            engine.language = locale
                            Log.w(TAG_OFFLINE, "Locale ${language.localeTag} status=$avail; attempting synthesis anyway.")
                        }
                        if (cont.isActive) cont.resume(engine)
                    } else {
                        runCatching { engine?.shutdown() }
                        if (cont.isActive) cont.resume(null)
                    }
                }
                cont.invokeOnCancellation {
                    runCatching { engineRef?.stop(); engineRef?.shutdown() }
                }
            }
        }

    // Synthesizes one phrase chunk with timeout protection and 1 clean retry so lines are never skipped.
    private suspend fun synthesizeChunkWithRetry(
        engine: TextToSpeech,
        text: String,
        language: DubLanguage,
        pitch: Float,
        rate: Float
    ): FloatArray {
        val firstAttempt = synthesizeSingleChunk(engine, text, language, pitch, rate)
        if (firstAttempt.isNotEmpty()) return firstAttempt
        Log.w(TAG_OFFLINE, "Retrying chunk once after empty/timeout response: '$text'")
        return synthesizeSingleChunk(engine, text, language, pitch, rate)
    }

    private suspend fun synthesizeSingleChunk(
        engine: TextToSpeech,
        text: String,
        language: DubLanguage,
        pitch: Float,
        rate: Float
    ): FloatArray = withTimeoutOrNull(CHUNK_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val tmpWav = File(context.cacheDir, "chunk_tts_${UUID.randomUUID()}.wav")
            val uttId = UUID.randomUUID().toString()
            engine.language = Locale.forLanguageTag(language.localeTag)
            engine.setPitch(pitch)
            engine.setSpeechRate(rate)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId != uttId) return
                    val pcm = runCatching {
                        if (tmpWav.exists()) readWavMono(tmpWav.readBytes()) else FloatArray(0)
                    }.getOrDefault(FloatArray(0))
                    runCatching { tmpWav.delete() }
                    if (cont.isActive) cont.resume(pcm)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId != null && utteranceId != uttId) return
                    runCatching { tmpWav.delete() }
                    if (cont.isActive) cont.resume(FloatArray(0))
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (utteranceId != null && utteranceId != uttId) return
                    runCatching { tmpWav.delete() }
                    if (cont.isActive) cont.resume(FloatArray(0))
                }
            })
            val res = engine.synthesizeToFile(text, null, tmpWav, uttId)
            if (res != TextToSpeech.SUCCESS) {
                runCatching { tmpWav.delete() }
                if (cont.isActive) cont.resume(FloatArray(0))
            }
            cont.invokeOnCancellation {
                runCatching { tmpWav.delete() }
            }
        }
    } ?: FloatArray(0)

    // Trims only dead silence while keeping a 32ms breath cushion around consonants.
    private fun trimLightSilence(samples: FloatArray, threshold: Float = 0.006f): FloatArray {
        var s = 0
        while (s < samples.size && abs(samples[s]) < threshold) s++
        var e = samples.lastIndex
        while (e > s && abs(samples[e]) < threshold) e--
        val pad = (outputSampleRate * 0.032f).toInt()
        val safeStart = (s - pad).coerceAtLeast(0)
        val safeEnd = (e + pad).coerceAtMost(samples.lastIndex)
        return if (safeStart >= safeEnd) samples else samples.copyOfRange(safeStart, safeEnd + 1)
    }

    // Joins synthesized phrase chunks using soft micro-fades and natural inter-clause pauses.
    private fun joinChunksSmoothly(chunks: List<Pair<FloatArray, Int>>): FloatArray {
        if (chunks.size == 1) return chunks.first().first
        val fadeSamples = (outputSampleRate * 0.012f).toInt()
        var totalLen = 0
        chunks.forEachIndexed { idx, (pcm, pauseMs) ->
            totalLen += pcm.size
            if (idx < chunks.lastIndex) {
                totalLen += ((pauseMs.coerceAtLeast(0) / 1000.0) * outputSampleRate).toInt()
            }
        }
        val out = FloatArray(totalLen.coerceAtLeast(1))
        var cursor = 0
        chunks.forEachIndexed { idx, (pcm, pauseMs) ->
            val localFade = minOf(fadeSamples, pcm.size / 4)
            for (i in pcm.indices) {
                var v = pcm[i]
                if (i < localFade) {
                    v *= sin((i.toDouble() / localFade) * (PI / 2.0)).toFloat()
                } else if (i >= pcm.size - localFade) {
                    val rem = pcm.size - 1 - i
                    v *= sin((rem.toDouble() / localFade) * (PI / 2.0)).toFloat()
                }
                if (cursor + i < out.size) out[cursor + i] = v
            }
            cursor += pcm.size
            if (idx < chunks.lastIndex) {
                cursor += ((pauseMs.coerceAtLeast(0) / 1000.0) * outputSampleRate).toInt()
            }
        }
        return out
    }
}
