// File: OnDeviceDubSynthesizer.kt
// Purpose: Option 1 synthesis engine combining batched Gemini Neural TTS, persistent SHA-256
// caching, ADR mic overrides, offline Android TTS fallback, WSOLA speed warping, timber EQ, and FX rack.
package com.example.audio

import android.content.Context
import android.util.Log
import com.example.ai.verifyAppCheckBeforeAiCall
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.AudioFxRackSettings
import com.example.domain.model.DubLanguage
import com.example.domain.model.EmotionTag
import com.example.domain.model.ModulationSettings
import com.example.domain.model.NeuralEngineTuning
import com.example.domain.model.RasaCategory
import com.example.domain.model.StudioVoicePersona
import com.example.domain.model.VoiceModulationProfile
import com.example.domain.model.WordContourShape
import com.example.domain.model.WordInflectionEffect
import com.example.domain.model.WordInflectionPoint
import com.example.domain.model.decodeWordInflections
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

private const val TAG = "NeuralDubSynth"
private const val OUTPUT_SAMPLE_RATE = 24000
private const val PRIMARY_TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val FALLBACK_TTS_MODEL = "gemini-3.8-flash-tts"
private const val PRIMARY_TTS_TIMEOUT_MS = 30_000L
private const val FALLBACK_TTS_TIMEOUT_MS = 38_000L
private const val MAX_BATCH_CUES = 6

private val MALE_VOICES = listOf("Charon", "Orus", "Fenrir", "Puck", "Algenib")
private val FEMALE_VOICES = listOf("Kore", "Aoede", "Leda", "Zephyr")
private val FEMALE_SPEAKER_REGEX = Regex(
    "\\b(female|woman|women|girl|lady|heroine|mother|mom|sister|daughter|alto|soprano|actress|queen|wife|aunt|grandma|she|her|feminine|kore|aoede|leda|zephyr)\\b",
    RegexOption.IGNORE_CASE
)
private val MALE_SPEAKER_REGEX = Regex(
    "\\b(male|man|men|boy|hero|father|dad|brother|son|baritone|tenor|deep|bass|actor|king|husband|uncle|grandpa|he|his|masculine|charon|orus|fenrir|puck|algenib)\\b",
    RegexOption.IGNORE_CASE
)
private val RATE_REGEX = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE)
private val FALLBACK_STATUS_REGEX = Regex("\\b(?:404|429|503|504)\\b")

/**
 * Synthesizes expressive multi-speaker dubbed speech using Gemini Neural TTS
 * (`gemini-3.1-flash-tts-preview` with `gemini-3.8-flash-tts` failover) at 24 kHz studio clarity.
 * Applies word-level inflection prompts ([shouting], [scared], [whispers], [slowly]),
 * smooth sample-level loudness & tremor/breath envelopes, and artifact-free biquad timber
 * shaping (warmth, air presence, anti-fizz formant preservation) without robotic pitch warping.
 */
class OnDeviceDubSynthesizer(
    private val context: Context,
    private val onnxEngine: OnnxPiperEngine = OnnxPiperEngine()
) {
    private val offlineChunkedEngine by lazy {
        OfflineChunkedTtsEngine(
            context = context,
            onnxEngine = onnxEngine,
            outputSampleRate = OUTPUT_SAMPLE_RATE,
            readWavMono = ::readWavMonoFloat
        )
    }

    // Synthesizes all project dialogue cues aligned to exact video frames into a 24 kHz mono WAV track.
    suspend fun synthesizeDubbedAudioTrack(
        projectId: Long,
        totalDurationMs: Long,
        segments: List<DialogueSegmentEntity>,
        targetLanguage: DubLanguage,
        speakerBasePitchHz: Float,
        speakerVoiceSummary: String = "",
        modulation: ModulationSettings,
        preferredVoice: StudioVoicePersona = StudioVoicePersona.AUTO,
        neuralTuning: NeuralEngineTuning = NeuralEngineTuning(),
        adrGuideFiles: Map<Long, String> = emptyMap(),
        useOfflineTtsFallback: Boolean = false,
        fxRack: AudioFxRackSettings = AudioFxRackSettings(),
        modulationProfile: VoiceModulationProfile = VoiceModulationProfile(),
        videoFps: Float = 30f,
        activeOnnxModelFile: File? = null,
        activeOnnxConfigFile: File? = null,
        onSegmentProgress: (completed: Int, total: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val outputDir = File(context.filesDir, "dubs").apply { mkdirs() }
        val outputFile = File(outputDir, "dub_project_${projectId}.wav")
        val globalCacheDir = File(context.filesDir, "tts_global_cache").apply { mkdirs() }

        val fps = TimelineFrameMapper.normalizeFps(videoFps)
        val totalSamples = ((totalDurationMs.coerceAtLeast(1000L) / 1000.0) * OUTPUT_SAMPLE_RATE).toInt()
        val masterBuffer = FloatArray(totalSamples)

        if (segments.isEmpty()) {
            writeWavFile(outputFile, ShortArray(totalSamples), OUTPUT_SAMPLE_RATE)
            return@withContext outputFile
        }

        // Map every dialogue cue to exact monotonic video frame boundaries before synthesis.
        val frameSlots = TimelineFrameMapper.mapSegmentsToFrames(
            segments = segments,
            videoFps = fps.toFloat(),
            totalDurationMs = totalDurationMs,
            sampleRate = OUTPUT_SAMPLE_RATE,
            lipOffsetMs = modulation.lipOffsetMs,
            breathGapMs = 40
        )
        val slotByIndex = frameSlots.associateBy { it.index }

        data class PreparedCue(
            val index: Int,
            val segment: DialogueSegmentEntity,
            val cleanText: String,
            val voiceName: String,
            val emotion: EmotionTag,
            val wordCurve: List<WordInflectionPoint>,
            val expressiveText: String,
            val cacheFile: File,
            val adrFile: File?
        )

        val speakerVoiceMap = mutableMapOf<String, String>()
        val prepared = segments.mapIndexedNotNull { index, segment ->
            val cleanText = segment.dubbedText.trim()
            if (cleanText.isEmpty()) return@mapIndexedNotNull null
            val voiceName = speakerVoiceMap.getOrPut(segment.speakerId) {
                resolveVoiceForSpeaker(
                    speakerId = segment.speakerId,
                    speakerVoiceSummary = speakerVoiceSummary,
                    speakerBasePitchHz = speakerBasePitchHz,
                    preferredVoice = preferredVoice,
                    speakerIndex = speakerVoiceMap.size
                )
            }
            val emotion = EmotionTag.fromRaw(segment.emotion)
            val wordCurve = decodeWordInflections(
                json = segment.inflectionCurveJson,
                fallbackText = cleanText,
                fallbackEmotion = emotion,
                fallbackPitch = segment.pitchScale,
                fallbackEnergy = segment.energyLevel,
                fallbackSpeed = segment.speakingRate
            )
            val expressiveText = buildInflectedTtsPrompt(
                cleanText = cleanText,
                emotion = emotion,
                speakingRate = segment.speakingRate,
                energyLevel = segment.energyLevel,
                wordCurve = wordCurve
            )
            val digest = sha256Short("${voiceName}|${targetLanguage.isoCode}|${expressiveText}")
            val cacheFile = File(globalCacheDir, "tts_${voiceName}_${targetLanguage.isoCode}_${digest}.wav")
            val adrFile = adrGuideFiles[segment.id]?.let { File(it) }?.takeIf { it.exists() && it.length() > 100L }
            PreparedCue(
                index = index,
                segment = segment,
                cleanText = cleanText,
                voiceName = voiceName,
                emotion = emotion,
                wordCurve = wordCurve,
                expressiveText = expressiveText,
                cacheFile = cacheFile,
                adrFile = adrFile
            )
        }

        val audioByIndex = mutableMapOf<Int, FloatArray>()
        val uncachedForGemini = mutableListOf<PreparedCue>()

        prepared.forEach { cue ->
            when {
                cue.adrFile != null -> {
                    audioByIndex[cue.index] = readWavMonoFloat(cue.adrFile.readBytes())
                }
                !useOfflineTtsFallback && cue.cacheFile.exists() && cue.cacheFile.length() > 44 -> {
                    audioByIndex[cue.index] = readWavMonoFloat(cue.cacheFile.readBytes())
                }
                else -> uncachedForGemini.add(cue)
            }
        }

        val total = segments.size
        onSegmentProgress(audioByIndex.size, total)

        if (uncachedForGemini.isNotEmpty()) {
            if (useOfflineTtsFallback) {
                // Route through refactored chunked offline engine (+ native ONNX Runtime brain when installed).
                val pitchMap = mutableMapOf<Int, Float>()
                val rateMap = mutableMapOf<Int, Float>()
                val batchTexts = uncachedForGemini.map { cue ->
                    val slot = slotByIndex[cue.index]
                    val windowSec = ((slot?.availableDurationMs ?: (cue.segment.endMs - cue.segment.startMs))
                        .coerceAtLeast(450L)) / 1000f
                    // Gentle rate guidance (never rushes >1.28x so Telugu syllables remain crystal clear!).
                    val adaptiveRate = computeAdaptiveOfflineRate(
                        text = cue.cleanText,
                        language = targetLanguage,
                        availableWindowSec = windowSec
                    ).coerceIn(0.95f, 1.24f)
                    pitchMap[cue.index] = (cue.segment.pitchScale * modulationProfile.pitchRatio).coerceIn(0.68f, 1.55f)
                    rateMap[cue.index] = (cue.segment.speakingRate * modulationProfile.speedMultiplier * adaptiveRate)
                        .coerceIn(0.85f, 1.30f)
                    cue.index to cue.cleanText
                }
                val baseDone = audioByIndex.size
                val generatedMap = offlineChunkedEngine.synthesizeBatch(
                    textsByIndex = batchTexts,
                    language = targetLanguage,
                    pitchByIndex = pitchMap,
                    rateByIndex = rateMap,
                    onnxModelFile = activeOnnxModelFile,
                    onnxConfigFile = activeOnnxConfigFile,
                    onCueComplete = { done, _ ->
                        onSegmentProgress((baseDone + done).coerceAtMost(total), total)
                    }
                )
                audioByIndex.putAll(generatedMap)
            } else {
                verifyAppCheckBeforeAiCall(context)
                // Batch cues sharing the same voice into 1 single Gemini TTS request (up to 6 cues/call)
                val groupedByVoice = uncachedForGemini.groupBy { it.voiceName }
                groupedByVoice.forEach { (voiceName, voiceCues) ->
                    voiceCues.chunked(MAX_BATCH_CUES).forEach { batch ->
                        if (batch.size == 1) {
                            val cue = batch.first()
                            val generatedBytes = synthesizeWithGeminiNeuralTts(
                                expressiveText = cue.expressiveText,
                                cleanText = cue.cleanText,
                                voiceName = voiceName
                            )
                            val decoded = decodeAudioTo24kFloat(generatedBytes.first, generatedBytes.second)
                            if (decoded.isNotEmpty()) {
                                writeFloatWav(cue.cacheFile, decoded, OUTPUT_SAMPLE_RATE)
                                audioByIndex[cue.index] = decoded
                            }
                            onSegmentProgress(audioByIndex.size, total)
                        } else {
                            val batchPrompt = batch.joinToString("\n\n... ... ...\n\n") { it.expressiveText }
                            val batchFallback = batch.joinToString("\n\n... ... ...\n\n") { it.cleanText }
                            val generatedBytes = synthesizeWithGeminiNeuralTts(
                                expressiveText = batchPrompt,
                                cleanText = batchFallback,
                                voiceName = voiceName
                            )
                            val combined = decodeAudioTo24kFloat(generatedBytes.first, generatedBytes.second)
                            val sliced = splitBatchedAudioBySilence(
                                audio = combined,
                                weights = batch.map { it.cleanText.length.coerceAtLeast(4).toFloat() }
                            )
                            batch.forEachIndexed { idx, cue ->
                                val part = sliced.getOrNull(idx) ?: FloatArray(0)
                                if (part.isNotEmpty()) {
                                    writeFloatWav(cue.cacheFile, part, OUTPUT_SAMPLE_RATE)
                                    audioByIndex[cue.index] = part
                                }
                            }
                            onSegmentProgress(audioByIndex.size, total)
                        }
                    }
                }
            }
        }

        // Mix and align every synthesized cue to its exact video frame boundary with zero word chopping!
        val breathGapSamples = TimelineFrameMapper.frameToSampleIndex(
            frameIndex = maxOf(1L, ((0.040) * fps).toLong()),
            fps = fps,
            sampleRate = OUTPUT_SAMPLE_RATE
        )
        var mixCursorSample = 0
        prepared.forEach { cue ->
            val rawAudio24k = audioByIndex[cue.index] ?: FloatArray(0)
            if (rawAudio24k.isNotEmpty()) {
                val trimmed = trimSilence(rawAudio24k)
                val targetPitchRatio = (cue.segment.pitchScale * modulationProfile.pitchRatio)
                    .coerceIn(0.60f, 1.80f)
                // Offline TTS already receives pitch directly; apply pitch shift locally for Gemini/ONNX/ADR audio.
                val needsLocalPitch = (!useOfflineTtsFallback || onnxEngine.canRunModel(activeOnnxModelFile, activeOnnxConfigFile)) &&
                    abs(targetPitchRatio - 1f) > 0.025f
                val pitchShifted = if (needsLocalPitch) {
                    applyPitchShiftPreserveTempo(trimmed, targetPitchRatio)
                } else {
                    trimmed
                }
                val effectiveSegmentSpeed = (cue.segment.speakingRate * modulationProfile.speedMultiplier)
                    .coerceIn(0.75f, 1.45f)
                val (warped, wordBounds) = applyVariableWordSpeedWsola(
                    input = pitchShifted,
                    wordCurve = cue.wordCurve,
                    segmentSpeed = effectiveSegmentSpeed
                )

                val slot = slotByIndex[cue.index]
                val placementStartSample = if (slot != null) {
                    TimelineFrameMapper.computeSafePlacementStart(
                        slot = slot,
                        mixCursorSample = mixCursorSample,
                        totalSamples = totalSamples,
                        fps = fps,
                        sampleRate = OUTPUT_SAMPLE_RATE,
                        audioLengthSamples = warped.size
                    )
                } else {
                    (((cue.segment.startMs + modulation.lipOffsetMs).coerceAtLeast(0L) / 1000.0) * OUTPUT_SAMPLE_RATE)
                        .toInt()
                        .coerceIn(0, (totalSamples - 1).coerceAtLeast(0))
                }

                val windowEndSample = (slot?.availableEndSample ?: totalSamples)
                    .coerceIn(placementStartSample + 1, totalSamples)
                val maxAllowedSamples = (windowEndSample - placementStartSample).coerceAtLeast(1200)

                // Align cleanly into the frame slot using gentle WSOLA (up to 1.48x max, NEVER hard-truncating words).
                val (fitted, fittedBounds) = if (warped.size > (maxAllowedSamples * 1.04).toInt()) {
                    val minStretchedSamples = (warped.size / 1.48).toInt().coerceAtLeast(1200)
                    val targetLen = maxOf(maxAllowedSamples, minStretchedSamples)
                        .coerceAtMost((totalSamples - placementStartSample).coerceAtLeast(1200))
                    val compressed = wsolaTimeCompress(warped, targetLen)
                    val scale = compressed.size.toFloat() / warped.size.coerceAtLeast(1)
                    val rescaled = wordBounds.map { (s, e) ->
                        (s * scale).toInt().coerceIn(0, compressed.size) to
                            (e * scale).toInt().coerceIn(0, compressed.size)
                    }
                    compressed to rescaled
                } else {
                    warped to wordBounds
                }

                val processed = applyCurveAndTimberShaping(
                    samples = fitted,
                    throatDepth = modulation.throatDepth,
                    energyLevel = cue.segment.energyLevel,
                    emotion = cue.emotion,
                    wordCurve = cue.wordCurve,
                    wordBounds = fittedBounds,
                    tuning = neuralTuning,
                    profile = modulationProfile
                )

                mixIntoMaster(masterBuffer, processed, placementStartSample)
                mixCursorSample = (placementStartSample + processed.size + breathGapSamples)
                    .coerceAtMost(totalSamples)
            }
            onSegmentProgress((cue.index + 1).coerceAtMost(total), total)
        }

        // Studio Audio Effects Rack (Noise Reduction -> Echo/Delay -> Schroeder Reverb)
        val fxMaster = AudioFxRackProcessor.applyRack(masterBuffer, OUTPUT_SAMPLE_RATE, fxRack)

        // Transparent soft limiter only near full-scale peaks so studio speech stays uncolored
        val pcmOut = ShortArray(fxMaster.size) { i ->
            val x = fxMaster[i]
            val limited = if (abs(x) <= 0.90f) {
                x
            } else {
                val sign = if (x >= 0f) 1f else -1f
                sign * (0.90f + 0.10f * tanh(((abs(x) - 0.90f) / 0.10f).toDouble()).toFloat())
            }
            (limited * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        writeWavFile(outputFile, pcmOut, OUTPUT_SAMPLE_RATE)
        outputFile
    }

    // Picks a male/female Gemini voice using explicit override first, then female-first word-boundary regex.
    private fun resolveVoiceForSpeaker(
        speakerId: String,
        speakerVoiceSummary: String,
        speakerBasePitchHz: Float,
        preferredVoice: StudioVoicePersona,
        speakerIndex: Int
    ): String {
        // Explicit per-cue voice override (e.g., user chose Kore or Charon on this specific cue)
        StudioVoicePersona.fromRaw(speakerId)?.let { explicit ->
            return explicit.apiVoiceName
        }

        if (preferredVoice != StudioVoicePersona.AUTO) {
            return preferredVoice.apiVoiceName
        }

        // Check female FIRST with word-boundary regex so "female", "woman", "heroine" NEVER match "male"/"man"/"hero"
        val idHasFemale = FEMALE_SPEAKER_REGEX.containsMatchIn(speakerId)
        val idHasMale = MALE_SPEAKER_REGEX.containsMatchIn(speakerId)
        val summaryHasFemale = FEMALE_SPEAKER_REGEX.containsMatchIn(speakerVoiceSummary)
        val summaryHasMale = MALE_SPEAKER_REGEX.containsMatchIn(speakerVoiceSummary)

        val useFemale = when {
            idHasFemale && !idHasMale -> true
            idHasMale && !idHasFemale -> false
            idHasFemale -> true
            summaryHasFemale && !summaryHasMale -> true
            summaryHasMale && !summaryHasFemale -> false
            else -> speakerBasePitchHz >= 152f
        }

        val pool = if (useFemale) FEMALE_VOICES else MALE_VOICES
        return if (speakerIndex == 0 && !useFemale && speakerBasePitchHz < 120f) {
            "Charon"
        } else if (speakerIndex == 0 && useFemale) {
            "Kore"
        } else {
            pool[speakerIndex % pool.size]
        }
    }

    private fun splitBatchedAudioBySilence(
        audio: FloatArray,
        weights: List<Float>
    ): List<FloatArray> {
        val count = weights.size
        if (count <= 1 || audio.size < count * 800) {
            return List(count) { if (it == 0) audio else FloatArray(0) }
        }
        val totalWeight = weights.sum().coerceAtLeast(1f)
        val frameSize = 240 // 10ms RMS window at 24 kHz
        val searchRadius = (OUTPUT_SAMPLE_RATE * 1.15f).toInt()

        val splitPoints = IntArray(count + 1)
        splitPoints[0] = 0
        splitPoints[count] = audio.size

        var accumWeight = 0f
        for (k in 1 until count) {
            accumWeight += weights[k - 1]
            val nominal = ((accumWeight / totalWeight) * audio.size).toInt()
            val prevMin = splitPoints[k - 1] + 600
            val nextMax = audio.size - (count - k) * 600
            val winStart = (nominal - searchRadius).coerceIn(prevMin, nextMax)
            val winEnd = (nominal + searchRadius).coerceIn(winStart, nextMax)

            var bestPos = nominal.coerceIn(prevMin, nextMax)
            var bestScore = Float.POSITIVE_INFINITY
            var pos = winStart
            while (pos + frameSize < winEnd) {
                var sumSq = 0f
                for (i in 0 until frameSize) {
                    val s = audio[pos + i]
                    sumSq += s * s
                }
                val rms = sqrt(sumSq / frameSize)
                val distPenalty = (abs(pos - nominal).toFloat() / searchRadius) * 0.015f
                val score = rms + distPenalty
                if (score < bestScore) {
                    bestScore = score
                    bestPos = pos + frameSize / 2
                }
                pos += frameSize
            }
            splitPoints[k] = bestPos
        }

        return List(count) { idx ->
            val s = splitPoints[idx].coerceIn(0, audio.size - 1)
            val e = splitPoints[idx + 1].coerceIn(s + 1, audio.size)
            audio.copyOfRange(s, e)
        }
    }

    // Estimates the speaking rate multiplier needed so offline TTS finishes a line inside its cue window.
    private fun computeAdaptiveOfflineRate(
        text: String,
        language: DubLanguage,
        availableWindowSec: Float
    ): Float {
        val visibleChars = text.count { !it.isWhitespace() && it != '.' && it != ',' && it != '!' && it != '?' }
        if (visibleChars <= 2 || availableWindowSec <= 0.1f) return 1.0f
        // Indic scripts pack more codepoints per spoken beat than Latin, so estimate slightly conservatively.
        val charsPerSecAt1x = if (language.localeTag.startsWith("en", ignoreCase = true)) 14.5f else 12.2f
        val estimatedSec = visibleChars / charsPerSecAt1x
        val ratio = estimatedSec / availableWindowSec
        return when {
            ratio <= 1.02f -> 1.0f
            else -> ratio.coerceIn(1.0f, 1.72f)
        }
    }

    private suspend fun synthesizeWithAndroidOfflineTts(
        text: String,
        language: DubLanguage,
        pitch: Float,
        rate: Float
    ): FloatArray = suspendCancellableCoroutine { cont ->
        val tmpWav = File(context.cacheDir, "offline_tts_${UUID.randomUUID()}.wav")
        var ttsRef: TextToSpeech? = null
        ttsRef = TextToSpeech(context) { status ->
            val engine = ttsRef
            if (status != TextToSpeech.SUCCESS || engine == null) {
                engine?.shutdown()
                if (cont.isActive) cont.resume(FloatArray(0))
                return@TextToSpeech
            }
            val locale = Locale.forLanguageTag(language.localeTag)
            engine.language = locale
            engine.setPitch(pitch.coerceIn(0.60f, 1.60f))
            engine.setSpeechRate(rate.coerceIn(0.65f, 1.85f))
            val uttId = UUID.randomUUID().toString()
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    val samples = runCatching {
                        if (tmpWav.exists()) readWavMonoFloat(tmpWav.readBytes()) else FloatArray(0)
                    }.getOrDefault(FloatArray(0))
                    runCatching { tmpWav.delete() }
                    engine.shutdown()
                    if (cont.isActive) cont.resume(samples)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    runCatching { tmpWav.delete() }
                    engine.shutdown()
                    if (cont.isActive) cont.resume(FloatArray(0))
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    runCatching { tmpWav.delete() }
                    engine.shutdown()
                    if (cont.isActive) cont.resume(FloatArray(0))
                }
            })
            val res = engine.synthesizeToFile(text, null, tmpWav, uttId)
            if (res != TextToSpeech.SUCCESS) {
                runCatching { tmpWav.delete() }
                engine.shutdown()
                if (cont.isActive) cont.resume(FloatArray(0))
            }
        }
        cont.invokeOnCancellation {
            runCatching { ttsRef?.stop(); ttsRef?.shutdown() }
            runCatching { tmpWav.delete() }
        }
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    @OptIn(PublicPreviewAPI::class)
    private fun createTtsModel(modelName: String, voiceName: String): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(voice = Voice(voiceName = voiceName))
            }
        )

    private fun shouldFailoverTts(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase(Locale.US)
            if ("app check" in msg || "401" in msg || "403" in msg) return false
            return FALLBACK_STATUS_REGEX.containsMatchIn(msg) ||
                "not found" in msg ||
                "unavailable" in msg ||
                "overloaded" in msg ||
                "high demand" in msg ||
                "quota" in msg ||
                "rate limit" in msg
        }
        return false
    }

    private fun buildInflectedTtsPrompt(
        cleanText: String,
        emotion: EmotionTag,
        speakingRate: Float,
        energyLevel: Float,
        wordCurve: List<WordInflectionPoint>
    ): String {
        val hasPerWordContrast = wordCurve.any {
            it.effect != WordInflectionEffect.NATURAL ||
                it.endEffect != it.effect ||
                it.contourShape != WordContourShape.STEADY ||
                it.pitchMultiplier >= 1.15f ||
                it.pitchMultiplier <= 0.85f ||
                it.loudness <= 0.45f
        }

        if (wordCurve.isNotEmpty() && hasPerWordContrast) {
            val sb = StringBuilder()
            emotion.ttsTag?.let { baseTag ->
                sb.append(baseTag).append(' ')
            }
            var lastTag: String? = emotion.ttsTag
            wordCurve.forEachIndexed { idx, pt ->
                val resolvedStartTag = when {
                    pt.effect.ttsTag != null -> pt.effect.ttsTag
                    pt.pitchMultiplier >= 1.16f && pt.loudness >= 0.85f -> "[shouting]"
                    pt.loudness <= 0.42f -> "[whispers]"
                    pt.pitchMultiplier <= 0.84f || pt.startSpeed <= 0.82f -> "[slowly]"
                    else -> null
                }
                if (idx > 0) {
                    if (resolvedStartTag != lastTag && resolvedStartTag != null) {
                        sb.append(", ")
                    } else {
                        sb.append(' ')
                    }
                }
                if (resolvedStartTag != null && resolvedStartTag != lastTag) {
                    sb.append(resolvedStartTag).append(' ')
                }
                sb.append(pt.word)
                lastTag = resolvedStartTag

                // If a single word splits delivery mode between start and tail (e.g. Loud -> Whisper/Fear),
                // cue the trailing transition on Gemini 3.1 so the tail breathes out naturally.
                if (pt.contourShape != WordContourShape.STEADY && pt.endEffect != pt.effect && pt.endEffect.ttsTag != null) {
                    sb.append("... ").append(pt.endEffect.ttsTag)
                    lastTag = pt.endEffect.ttsTag
                }
            }
            return sb.toString().trim()
        }

        val tags = buildList {
            val baseTag = when {
                emotion == EmotionTag.ANGRY && energyLevel >= 0.88f -> "[shouting]"
                emotion == EmotionTag.INTENSE && energyLevel >= 0.90f -> "[shouting]"
                emotion.ttsTag != null -> emotion.ttsTag
                energyLevel <= 0.42f -> "[softly]"
                else -> null
            }
            if (baseTag != null) add(baseTag)
            if (speakingRate <= 0.84f && emotion != EmotionTag.WHISPER && baseTag != "[slowly]") {
                add("[slowly]")
            }
        }
        return if (tags.isEmpty()) cleanText else "${tags.joinToString(" ")} $cleanText"
    }

    private suspend fun synthesizeWithGeminiNeuralTts(
        expressiveText: String,
        cleanText: String,
        voiceName: String
    ): Pair<ByteArray, String> {
        val primaryModel = createTtsModel(PRIMARY_TTS_MODEL, voiceName)
        val audioPart: InlineDataPart = try {
            withTimeout(PRIMARY_TTS_TIMEOUT_MS) {
                val resp = primaryModel.generateContent(expressiveText)
                resp.inlineDataParts.firstOrNull {
                    it.mimeType.startsWith("audio/", ignoreCase = true)
                } ?: resp.inlineDataParts.firstOrNull()
                ?: throw IllegalStateException("Gemini TTS ($PRIMARY_TTS_MODEL) returned no audio payload.")
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini TTS timed out; failing over to $FALLBACK_TTS_MODEL", e)
            synthesizeFallbackTts(cleanText, voiceName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!shouldFailoverTts(e)) throw e
            Log.w(TAG, "Primary Gemini TTS failed cleanly (${e.message}); trying $FALLBACK_TTS_MODEL", e)
            synthesizeFallbackTts(cleanText, voiceName)
        }

        return audioPart.inlineData to audioPart.mimeType
    }

    private suspend fun synthesizeFallbackTts(text: String, voiceName: String): InlineDataPart {
        val fallbackModel = createTtsModel(FALLBACK_TTS_MODEL, voiceName)
        return withTimeout(FALLBACK_TTS_TIMEOUT_MS) {
            val resp = fallbackModel.generateContent(text)
            resp.inlineDataParts.firstOrNull {
                it.mimeType.startsWith("audio/", ignoreCase = true)
            } ?: resp.inlineDataParts.firstOrNull()
            ?: throw IllegalStateException("Gemini TTS ($FALLBACK_TTS_MODEL) returned no audio payload.")
        }
    }

    private fun decodeAudioTo24kFloat(bytes: ByteArray, mimeType: String): FloatArray {
        if (bytes.size < 4) return FloatArray(0)
        val isWavHeader = bytes.size >= 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()

        if (isWavHeader || mimeType.contains("wav", ignoreCase = true)) {
            val parsed = readWavMonoFloat(bytes)
            if (parsed.isNotEmpty()) return parsed
        }

        val parsedRate = RATE_REGEX.find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: OUTPUT_SAMPLE_RATE
        val shortCount = bytes.size / 2
        if (shortCount <= 0) return FloatArray(0)

        val sb = ByteBuffer.wrap(bytes, 0, shortCount * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val mono = FloatArray(shortCount)
        for (i in 0 until shortCount) {
            mono[i] = sb.get().toFloat() / 32768f
        }
        return resampleToOutputRate(mono, parsedRate)
    }

    private fun readWavMonoFloat(bytes: ByteArray): FloatArray {
        if (bytes.size < 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = bb.getShort(22).toInt().coerceAtLeast(1)
        val sampleRate = bb.getInt(24).coerceAtLeast(8000)

        var pos = 12
        var dataOffset = -1
        var dataSize = 0
        DataInputStream(ByteArrayInputStream(bytes)).use {
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "data") {
                    dataOffset = pos + 8
                    dataSize = chunkSize.coerceIn(0, bytes.size - dataOffset)
                    break
                }
                val advance = (8 + chunkSize).coerceAtLeast(8)
                pos += advance
            }
        }
        if (dataOffset < 0 || dataSize <= 0) return FloatArray(0)

        val shortBuf = ByteBuffer.wrap(bytes, dataOffset, dataSize)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
        val frameCount = shortBuf.remaining() / channels
        if (frameCount <= 0) return FloatArray(0)

        val mono = FloatArray(frameCount)
        for (i in 0 until frameCount) {
            var sum = 0f
            for (c in 0 until channels) {
                sum += shortBuf.get().toFloat() / 32768f
            }
            mono[i] = sum / channels
        }
        return resampleToOutputRate(mono, sampleRate)
    }

    private fun resampleToOutputRate(monoSource: FloatArray, sourceRate: Int): FloatArray {
        if (sourceRate == OUTPUT_SAMPLE_RATE || monoSource.isEmpty()) return monoSource
        val ratio = sourceRate.toDouble() / OUTPUT_SAMPLE_RATE.toDouble()
        val outLen = (monoSource.size / ratio).toInt().coerceAtLeast(1)
        return FloatArray(outLen) { outIdx ->
            val srcPos = outIdx * ratio
            val i0 = srcPos.toInt().coerceIn(0, monoSource.lastIndex)
            val i1 = (i0 + 1).coerceIn(0, monoSource.lastIndex)
            val frac = (srcPos - i0).toFloat()
            monoSource[i0] * (1f - frac) + monoSource[i1] * frac
        }
    }

    private fun trimSilence(samples: FloatArray, threshold: Float = 0.008f): FloatArray {
        var start = 0
        while (start < samples.size && abs(samples[start]) < threshold) start++
        var end = samples.lastIndex
        while (end > start && abs(samples[end]) < threshold) end--
        val pad = (OUTPUT_SAMPLE_RATE * 0.035f).toInt()
        val safeStart = (start - pad).coerceAtLeast(0)
        val safeEnd = (end + pad).coerceAtMost(samples.lastIndex)
        if (safeStart >= safeEnd) return samples
        return samples.copyOfRange(safeStart, safeEnd + 1)
    }

    private fun wsolaTimeCompress(input: FloatArray, targetLength: Int): FloatArray {
        val ratio = input.size.toDouble() / targetLength.toDouble()
        if (ratio <= 1.05) return input.copyOf(minOf(input.size, targetLength))

        val winSize = 840 // 35ms at 24 kHz
        if (input.size <= winSize || targetLength <= winSize) {
            return input.copyOf(minOf(input.size, targetLength))
        }

        val hopOut = winSize / 2
        val output = FloatArray(targetLength)
        val norm = FloatArray(targetLength)
        val hann = FloatArray(winSize) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (winSize - 1)))).toFloat()
        }

        var outPos = 0
        while (outPos + winSize <= targetLength) {
            val nominalIn = (outPos * ratio).toInt()
            val searchStart = (nominalIn - 110).coerceIn(0, (input.size - winSize).coerceAtLeast(0))
            val searchEnd = (nominalIn + 110).coerceIn(searchStart, (input.size - winSize).coerceAtLeast(0))
            val bestIn = if (outPos == 0) 0 else findBestOverlapOffset(
                input, output, outPos, searchStart, searchEnd, hopOut
            )

            for (i in 0 until winSize) {
                val w = hann[i]
                output[outPos + i] += input[bestIn + i] * w
                norm[outPos + i] += w
            }
            outPos += hopOut
        }

        for (i in output.indices) {
            if (norm[i] > 0.001f) output[i] /= norm[i]
        }
        return output
    }

    private fun findBestOverlapOffset(
        input: FloatArray,
        output: FloatArray,
        outPos: Int,
        searchStart: Int,
        searchEnd: Int,
        overlapLen: Int
    ): Int {
        var bestPos = searchStart
        var bestScore = Float.NEGATIVE_INFINITY
        for (cand in searchStart..searchEnd step 2) {
            var corr = 0f
            for (i in 0 until overlapLen step 2) {
                corr += input[cand + i] * output[outPos + i]
            }
            if (corr > bestScore) {
                bestScore = corr
                bestPos = cand
            }
        }
        return bestPos
    }

    /**
     * Intra-word variable-speed WSOLA time-warping (pitch-preserving!).
     * Allows each word to start fast/punchy and slow down into its tail (or vice versa)
     * following its chosen WordContourShape (Linear, Exponential, S-Curve, Attack-Drop, Rise-Swell).
     */
    private fun applyVariableWordSpeedWsola(
        input: FloatArray,
        wordCurve: List<WordInflectionPoint>,
        segmentSpeed: Float
    ): Pair<FloatArray, List<Pair<Int, Int>>> {
        val wordCount = wordCurve.size
        if (input.isEmpty() || wordCount == 0) {
            return input to emptyList()
        }
        val needsWarp = abs(segmentSpeed - 1f) > 0.04f || wordCurve.any {
            abs(it.startSpeed - 1f) > 0.04f || abs(it.endSpeed - 1f) > 0.04f
        }
        if (!needsWarp || input.size < 1600) {
            val uniformBounds = List(wordCount) { idx ->
                val s = ((idx.toFloat() / wordCount) * input.size).toInt()
                val e = (((idx + 1).toFloat() / wordCount) * input.size).toInt()
                s to e.coerceAtLeast(s + 1)
            }
            return input to uniformBounds
        }

        val winSize = 720 // 30ms at 24kHz
        val hopOut = 320
        val hann = FloatArray(winSize) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (winSize - 1)))).toFloat()
        }

        // First simulate cursor path to allocate exact output buffer and track per-word sample bounds
        val maxEstOut = (input.size * 1.65).toInt() + winSize
        val outList = FloatArray(maxEstOut)
        val normList = FloatArray(maxEstOut)
        val wordStarts = IntArray(wordCount) { -1 }
        val wordEnds = IntArray(wordCount) { -1 }

        var inPos = 0.0
        var outPos = 0
        val maxIn = (input.size - winSize).coerceAtLeast(0)

        while (inPos < maxIn && outPos + winSize < maxEstOut) {
            val globalFrac = (inPos / input.size.coerceAtLeast(1)).toFloat().coerceIn(0f, 0.9999f)
            val wordPos = globalFrac * wordCount
            val wIdx = wordPos.toInt().coerceIn(0, wordCount - 1)
            val localT = (wordPos - wIdx).coerceIn(0f, 1f)
            val pt = wordCurve[wIdx]
            val u = pt.contourShape.eval(localT)
            val localSpeed = ((pt.startSpeed * (1f - u) + pt.endSpeed * u) * segmentSpeed)
                .coerceIn(0.62f, 1.50f)

            if (wordStarts[wIdx] < 0) wordStarts[wIdx] = outPos
            wordEnds[wIdx] = outPos + winSize

            val nominalIn = inPos.toInt().coerceIn(0, maxIn)
            val searchStart = (nominalIn - 96).coerceIn(0, maxIn)
            val searchEnd = (nominalIn + 96).coerceIn(searchStart, maxIn)
            val bestIn = if (outPos == 0) 0 else findBestOverlapOffset(
                input, outList, outPos, searchStart, searchEnd, hopOut
            )

            for (i in 0 until winSize) {
                val w = hann[i]
                outList[outPos + i] += input[bestIn + i] * w
                normList[outPos + i] += w
            }

            outPos += hopOut
            inPos += hopOut * localSpeed
        }

        val finalLen = (outPos + winSize - hopOut).coerceIn(1, maxEstOut)
        val out = FloatArray(finalLen) { i ->
            if (normList[i] > 0.001f) outList[i] / normList[i] else outList[i]
        }

        val bounds = List(wordCount) { idx ->
            val s = if (wordStarts[idx] >= 0) wordStarts[idx].coerceIn(0, finalLen - 1) else ((idx.toFloat() / wordCount) * finalLen).toInt()
            val e = if (wordEnds[idx] >= 0) wordEnds[idx].coerceIn(s + 1, finalLen) else (((idx + 1).toFloat() / wordCount) * finalLen).toInt().coerceAtLeast(s + 1)
            s to e
        }
        return out to bounds
    }

    /**
     * Organic, zero-robotic DSP shaping:
     * 1. RMS loudness leveling.
     * 2. Sub-word shaped loudness, fear breath-tremor (5.8 Hz), & whisper aspiration (start -> end via WordContourShape).
     * 3. Biquad Warmth Low-Shelf (~175 Hz), Crisp Air Presence (~3.2 kHz), and anti-fizz HF smoothing.
     */
    private fun applyCurveAndTimberShaping(
        samples: FloatArray,
        throatDepth: Float,
        energyLevel: Float,
        emotion: EmotionTag,
        wordCurve: List<WordInflectionPoint>,
        wordBounds: List<Pair<Int, Int>>,
        tuning: NeuralEngineTuning,
        profile: VoiceModulationProfile = VoiceModulationProfile()
    ): FloatArray {
        if (samples.isEmpty()) return samples

        val isWhisperEmotion = emotion == EmotionTag.WHISPER ||
            emotion == EmotionTag.PARANOID ||
            emotion == EmotionTag.BREATHLESS ||
            profile.breathiness >= 0.62f
        val isFearRasa = emotion.rasa == RasaCategory.BHAYANAKA || emotion == EmotionTag.WEEPING || emotion == EmotionTag.SOBBING

        var sumSq = 0.0
        for (s in samples) sumSq += s * s
        val rms = sqrt(sumSq / samples.size).toFloat().coerceAtLeast(0.01f)
        // Continuous arousal & emotion intensity shape target loudness smoothly.
        val arousalBoost = (profile.arousal - 0.55f) * 0.10f * profile.emotionIntensity
        val desiredRms = (if (isWhisperEmotion) 0.145f else (0.19f + energyLevel * 0.06f + arousalBoost))
            .coerceIn(0.11f, 0.30f)
        val levelGain = (desiredRms / rms).coerceIn(0.60f, 1.65f)

        val out = FloatArray(samples.size) { samples[it] * levelGain }

        // Per-word + intra-word contour modulation scaled by emotionIntensity & expressionSwing.
        val effectiveProsody = (tuning.prosodyStrength * profile.emotionIntensity * (0.45f + profile.expressionSwing * 0.65f))
            .coerceIn(0f, 2.2f)
        if (wordCurve.isNotEmpty() && (effectiveProsody > 0.04f || profile.vibratoDepth > 0.04f || profile.breathiness > 0.08f)) {
            val wordCount = wordCurve.size
            var noisePrev = 0f
            var lcg = 0x5DEECE66DL
            var envFollower = 0f
            var wCursor = 0

            for (i in out.indices) {
                while (wCursor < wordCount - 1 && wordCursorEnd(wordBounds, wCursor, wordCount, out.size) <= i) {
                    wCursor++
                }
                val (wStart, wEnd) = if (wCursor in wordBounds.indices) {
                    wordBounds[wCursor]
                } else {
                    val s = ((wCursor.toFloat() / wordCount) * out.size).toInt()
                    val e = (((wCursor + 1).toFloat() / wordCount) * out.size).toInt()
                    s to e.coerceAtLeast(s + 1)
                }

                val span = (wEnd - wStart).coerceAtLeast(1)
                val localT = ((i - wStart).toFloat() / span).coerceIn(0f, 1f)
                val pt = wordCurve[wCursor]
                val u = pt.contourShape.eval(localT)

                val interpLoud = pt.loudness * (1f - u) + pt.endLoudness * u
                val targetGain = 1f + ((interpLoud / 0.80f) - 1f) * 0.58f * effectiveProsody

                val startFear = if (pt.effect == WordInflectionEffect.FEAR_TREMOR || isFearRasa) 1f else 0f
                val endFear = if (pt.endEffect == WordInflectionEffect.FEAR_TREMOR || isFearRasa) 1f else 0f
                val fearWeight = (startFear * (1f - u) + endFear * u).coerceIn(0f, 1f)

                val vibAmt = maxOf(0.13f * fearWeight * effectiveProsody, profile.vibratoDepth * 0.28f)
                val vibFreq = if (profile.vibratoDepth > 0.35f) 6.6 else 5.8
                val tremorGain = if (vibAmt > 0.02f) {
                    1f + vibAmt * sin(2.0 * PI * vibFreq * i / OUTPUT_SAMPLE_RATE).toFloat()
                } else {
                    1f
                }

                var sig = out[i] * targetGain.coerceIn(0.32f, 1.75f) * tremorGain
                envFollower = envFollower * 0.992f + abs(sig) * 0.008f

                val startBreath = when (pt.effect) {
                    WordInflectionEffect.WHISPER_DROP -> maxOf(tuning.breathTexture, profile.breathiness) * 0.28f
                    WordInflectionEffect.FEAR_TREMOR -> maxOf(tuning.breathTexture, profile.breathiness) * 0.16f
                    else -> if (isWhisperEmotion) maxOf(tuning.breathTexture, profile.breathiness) * 0.22f else profile.breathiness * 0.12f
                }
                val endBreath = when (pt.endEffect) {
                    WordInflectionEffect.WHISPER_DROP -> maxOf(tuning.breathTexture, profile.breathiness) * 0.28f
                    WordInflectionEffect.FEAR_TREMOR -> maxOf(tuning.breathTexture, profile.breathiness) * 0.16f
                    else -> if (isWhisperEmotion) maxOf(tuning.breathTexture, profile.breathiness) * 0.22f else profile.breathiness * 0.12f
                }
                val breathAmt = startBreath * (1f - u) + endBreath * u

                if (breathAmt > 0.005f && envFollower > 0.006f) {
                    lcg = (lcg * 6364136223846793005L + 1442695040888963407L)
                    val white = ((lcg ushr 33).toInt() / 2147483648f) - 0.5f
                    val air = white - noisePrev
                    noisePrev = white * 0.65f
                    sig += air * breathAmt * (envFollower * 2.2f).coerceAtMost(0.45f)
                }
                out[i] = sig
            }
        }

        // Continuous Timber Shaping: combines Throat Depth, Formant Depth, Valence (dark <-> bright),
        // Warmth, and Air Presence into artifact-free low/high shelf EQ.
        val darkTilt = (-profile.valence).coerceAtLeast(0f) * 0.24f
        val brightTilt = profile.valence.coerceAtLeast(0f) * 0.24f
        val formantLowBoost = profile.formantDepth.coerceAtLeast(0f) * 0.42f
        val formantHighCut = profile.formantDepth.coerceAtLeast(0f) * 0.18f
        val warmthAmount = maxOf(
            throatDepth * 0.55f,
            maxOf(tuning.timbreWarmth, profile.warmth) * 0.45f
        ).let { (it + formantLowBoost + darkTilt).coerceIn(0f, 0.95f) }
        val airAmount = (maxOf(tuning.airPresence, profile.airPresence) * 0.34f + brightTilt - formantHighCut)
            .coerceIn(0f, 0.52f)
        val antiFizzAlpha = (0.35f + (1f - tuning.formantPreserve) * 0.60f).coerceIn(0.35f, 0.95f)

        val lowAlpha = (2.0 * PI * 175.0 / OUTPUT_SAMPLE_RATE).toFloat().coerceIn(0.01f, 0.22f)
        val highCutAlpha = (2.0 * PI * 3200.0 / OUTPUT_SAMPLE_RATE).toFloat().coerceIn(0.15f, 0.70f)
        var lowState = 0f
        var midState = 0f
        var smoothState = 0f

        for (i in out.indices) {
            val x = out[i]
            lowState += lowAlpha * (x - lowState)
            midState += highCutAlpha * (x - midState)
            val highs = x - midState
            val shaped = x + (warmthAmount * lowState) + (airAmount * highs)
            smoothState += antiFizzAlpha * (shaped - smoothState)
            out[i] = smoothState
        }

        val fadeSamples = minOf((OUTPUT_SAMPLE_RATE * 0.014f).toInt(), out.size / 4)
        for (i in 0 until fadeSamples) {
            val factor = sin((i.toDouble() / fadeSamples) * (PI / 2.0)).toFloat()
            out[i] *= factor
            out[out.lastIndex - i] *= factor
        }
        return out
    }

    // Resamples audio to shift pitch smoothly while restoring original duration via WSOLA.
    private fun applyPitchShiftPreserveTempo(input: FloatArray, pitchRatio: Float): FloatArray {
        val ratio = pitchRatio.coerceIn(0.55f, 1.85f)
        if (input.size < 1024 || abs(ratio - 1f) < 0.02f) return input
        val resampledLen = (input.size / ratio).toInt().coerceAtLeast(512)
        val resampled = FloatArray(resampledLen) { idx ->
            val srcPos = idx * ratio
            val i0 = srcPos.toInt().coerceIn(0, input.lastIndex)
            val i1 = (i0 + 1).coerceIn(0, input.lastIndex)
            val frac = srcPos - i0
            input[i0] * (1f - frac) + input[i1] * frac
        }
        return if (resampled.size > input.size) {
            wsolaTimeCompress(resampled, input.size)
        } else {
            resampled
        }
    }

    // Quick offline preview helper testing either the native ONNX brain or the chunked minor engine.
    suspend fun previewBuiltInMinorVoice(
        sampleText: String,
        language: DubLanguage,
        profile: VoiceModulationProfile,
        onnxModelFile: File? = null,
        onnxConfigFile: File? = null
    ): File = withContext(Dispatchers.IO) {
        val outDir = File(context.cacheDir, "previews").apply { mkdirs() }
        val outFile = File(outDir, "minor_engine_preview.wav")
        val results = offlineChunkedEngine.synthesizeBatch(
            textsByIndex = listOf(0 to sampleText),
            language = language,
            pitchByIndex = mapOf(0 to profile.pitchRatio.coerceIn(0.68f, 1.55f)),
            rateByIndex = mapOf(0 to profile.speedMultiplier.coerceIn(0.85f, 1.30f)),
            onnxModelFile = onnxModelFile,
            onnxConfigFile = onnxConfigFile,
            onCueComplete = { _, _ -> }
        )
        val raw = results[0] ?: FloatArray(0)
        val shaped = if (raw.isNotEmpty()) {
            val pitchAdjusted = if (onnxEngine.canRunModel(onnxModelFile, onnxConfigFile) && abs(profile.pitchRatio - 1f) > 0.025f) {
                applyPitchShiftPreserveTempo(trimSilence(raw), profile.pitchRatio)
            } else {
                trimSilence(raw)
            }
            applyCurveAndTimberShaping(
                samples = pitchAdjusted,
                throatDepth = profile.formantDepth.coerceAtLeast(0f),
                energyLevel = profile.arousal,
                emotion = EmotionTag.NEUTRAL,
                wordCurve = emptyList(),
                wordBounds = emptyList(),
                tuning = NeuralEngineTuning(
                    timbreWarmth = profile.warmth,
                    airPresence = profile.airPresence,
                    breathTexture = profile.breathiness,
                    prosodyStrength = profile.emotionIntensity
                ),
                profile = profile
            )
        } else {
            FloatArray(0)
        }
        writeFloatWav(outFile, shaped, OUTPUT_SAMPLE_RATE)
        outFile
    }

    private fun wordCursorEnd(
        wordBounds: List<Pair<Int, Int>>,
        idx: Int,
        wordCount: Int,
        totalSize: Int
    ): Int = wordBounds.getOrNull(idx)?.second
        ?: (((idx + 1).toFloat() / wordCount.coerceAtLeast(1)) * totalSize).toInt()

    private fun mixIntoMaster(master: FloatArray, segment: FloatArray, startSample: Int) {
        if (master.isEmpty() || segment.isEmpty()) return
        val safeStart = startSample.coerceIn(0, master.lastIndex)
        val count = minOf(segment.size, master.size - safeStart)
        for (i in 0 until count) {
            master[safeStart + i] += segment[i]
        }
    }

    private fun writeFloatWav(file: File, samples: FloatArray, sampleRate: Int) {
        val shorts = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
        }
        writeWavFile(file, shorts, sampleRate)
    }

    private fun writeWavFile(file: File, samples: ShortArray, sampleRate: Int) {
        val dataBytes = samples.size * 2
        FileOutputStream(file).use { fos ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + dataBytes)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)
            header.putShort(1)
            header.putInt(sampleRate)
            header.putInt(sampleRate * 2)
            header.putShort(2)
            header.putShort(16)
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataBytes)
            fos.write(header.array())

            val buf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) buf.putShort(s)
            fos.write(buf.array())
        }
    }
}
