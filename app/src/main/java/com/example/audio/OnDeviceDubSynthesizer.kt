// File: OnDeviceDubSynthesizer.kt
// Purpose: Cleanly rebuilt VoxDub synthesis engine delivering smooth, continuous 24 kHz studio
// dubbing via Gemini Neural TTS (with longest-silence batch splitting & natural single-tag emotion),
// zero-quota offline ONNX/chunked TTS, Mic ADR overrides, SHA-256 caching, and crash-proof timing.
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
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

private const val TAG = "VoxDubSynth"
private const val OUTPUT_SAMPLE_RATE = 24_000
private const val PRIMARY_TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val FALLBACK_TTS_MODEL = "gemini-3.8-flash-tts"
private const val PRIMARY_TTS_TIMEOUT_MS = 32_000L
private const val FALLBACK_TTS_TIMEOUT_MS = 40_000L
private const val MAX_BATCH_CUES = 4 // Smaller batches preserve prosody & clean pause boundaries on free tier.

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
        val cacheDir = File(context.filesDir, "tts_clean_cache").apply { mkdirs() }

        val fps = TimelineFrameMapper.normalizeFps(videoFps)
        val safeDurationMs = totalDurationMs.coerceAtLeast(1000L)
        val totalSamples = ((safeDurationMs / 1000.0) * OUTPUT_SAMPLE_RATE).toInt().coerceAtLeast(OUTPUT_SAMPLE_RATE)
        val masterBuffer = FloatArray(totalSamples)

        if (segments.isEmpty()) {
            writeWavFile(outputFile, ShortArray(totalSamples), OUTPUT_SAMPLE_RATE)
            return@withContext outputFile
        }

        val frameSlots = TimelineFrameMapper.mapSegmentsToFrames(
            segments = segments,
            videoFps = fps.toFloat(),
            totalDurationMs = safeDurationMs,
            sampleRate = OUTPUT_SAMPLE_RATE,
            lipOffsetMs = modulation.lipOffsetMs,
            breathGapMs = 24,
            bufferTotalSamples = totalSamples
        )
        val slotByIndex = frameSlots.associateBy { it.index }

        data class CueJob(
            val index: Int,
            val segment: DialogueSegmentEntity,
            val cleanText: String,
            val stylePromptText: String,
            val voiceName: String,
            val emotion: EmotionTag,
            val cacheFile: File,
            val adrFile: File?
        )

        // Lock consistent voice gender per speaker across the entire video.
        val speakerVoiceMap = mutableMapOf<String, String>()
        val jobs = segments.mapIndexedNotNull { index, segment ->
            val cleanText = segment.dubbedText.trim()
            if (cleanText.isEmpty()) return@mapIndexedNotNull null
            val voiceName = speakerVoiceMap.getOrPut(segment.speakerId.trim()) {
                resolveVoiceForSpeaker(
                    speakerId = segment.speakerId,
                    speakerVoiceSummary = speakerVoiceSummary,
                    speakerBasePitchHz = speakerBasePitchHz,
                    preferredVoice = preferredVoice,
                    speakerIndex = speakerVoiceMap.size
                )
            }
            val emotion = EmotionTag.fromRaw(segment.emotion)
            val stylePromptText = buildCleanCuePrompt(cleanText, emotion, segment.energyLevel)
            val digest = sha256Short("v2|$voiceName|${targetLanguage.isoCode}|$stylePromptText")
            val cacheFile = File(cacheDir, "cue_${voiceName}_${targetLanguage.isoCode}_${digest}.wav")
            val adrFile = adrGuideFiles[segment.id]?.let { File(it) }?.takeIf { it.exists() && it.length() > 100L }
            CueJob(index, segment, cleanText, stylePromptText, voiceName, emotion, cacheFile, adrFile)
        }

        val audioByIndex = mutableMapOf<Int, FloatArray>()
        val uncached = mutableListOf<CueJob>()
        jobs.forEach { job ->
            when {
                job.adrFile != null -> audioByIndex[job.index] = readWavMonoFloat(job.adrFile.readBytes())
                !useOfflineTtsFallback && job.cacheFile.exists() && job.cacheFile.length() > 44L ->
                    audioByIndex[job.index] = readWavMonoFloat(job.cacheFile.readBytes())
                else -> uncached.add(job)
            }
        }

        val total = segments.size
        onSegmentProgress(audioByIndex.size, total)

        if (uncached.isNotEmpty()) {
            if (useOfflineTtsFallback) {
                val pitchMap = mutableMapOf<Int, Float>()
                val rateMap = mutableMapOf<Int, Float>()
                val textsByIndex = uncached.map { job ->
                    val slot = slotByIndex[job.index]
                    val winSec = ((slot?.availableDurationMs ?: (job.segment.endMs - job.segment.startMs))
                        .coerceAtLeast(500L)) / 1000f
                    val adaptive = computeAdaptiveOfflineRate(job.cleanText, targetLanguage, winSec)
                    pitchMap[job.index] = (job.segment.pitchScale * modulationProfile.pitchRatio).coerceIn(0.70f, 1.48f)
                    rateMap[job.index] = (job.segment.speakingRate * modulationProfile.speedMultiplier * adaptive).coerceIn(0.85f, 1.26f)
                    job.index to job.cleanText
                }
                val baseDone = audioByIndex.size
                val generated = offlineChunkedEngine.synthesizeBatch(
                    textsByIndex = textsByIndex,
                    language = targetLanguage,
                    pitchByIndex = pitchMap,
                    rateByIndex = rateMap,
                    onnxModelFile = activeOnnxModelFile,
                    onnxConfigFile = activeOnnxConfigFile,
                    onCueComplete = { done, _ -> onSegmentProgress((baseDone + done).coerceAtMost(total), total) }
                )
                audioByIndex.putAll(generated)
            } else {
                verifyAppCheckBeforeAiCall(context)
                // Batch up to MAX_BATCH_CUES sharing one locked voice, split by longest continuous silence valley.
                uncached.groupBy { it.voiceName }.forEach { (voiceName, voiceJobs) ->
                    voiceJobs.chunked(MAX_BATCH_CUES).forEach { batch ->
                        if (batch.size == 1) {
                            val job = batch.first()
                            val bytes = synthesizeWithGeminiNeuralTts(job.stylePromptText, job.cleanText, voiceName)
                            val decoded = decodeAudioTo24kFloat(bytes.first, bytes.second)
                            if (decoded.isNotEmpty()) {
                                writeFloatWav(job.cacheFile, decoded, OUTPUT_SAMPLE_RATE)
                                audioByIndex[job.index] = decoded
                            }
                        } else {
                            // Clear ellipsis separator forces clean breath valleys between cues without cutting words.
                            val batchPrompt = batch.joinToString("\n\n...\n\n...\n\n") { it.stylePromptText }
                            val batchClean = batch.joinToString("\n\n...\n\n...\n\n") { it.cleanText }
                            val bytes = synthesizeWithGeminiNeuralTts(batchPrompt, batchClean, voiceName)
                            val combined = decodeAudioTo24kFloat(bytes.first, bytes.second)
                            val parts = splitByLongestSilenceGap(
                                audio = combined,
                                weights = batch.map { it.cleanText.length.coerceAtLeast(4).toFloat() }
                            )
                            batch.forEachIndexed { idx, job ->
                                val part = parts.getOrNull(idx) ?: FloatArray(0)
                                if (part.isNotEmpty()) {
                                    writeFloatWav(job.cacheFile, part, OUTPUT_SAMPLE_RATE)
                                    audioByIndex[job.index] = part
                                }
                            }
                        }
                        onSegmentProgress(audioByIndex.size.coerceAtMost(total), total)
                    }
                }
            }
        }

        // Smooth continuous timeline mixing (zero empty-range crashes, zero mid-word cuts).
        val lastValidSample = (totalSamples - 1).coerceAtLeast(0)
        val breathGapSamples = ((0.024) * OUTPUT_SAMPLE_RATE).toInt()
        var mixCursor = 0

        jobs.forEach { job ->
            val raw = audioByIndex[job.index] ?: FloatArray(0)
            if (raw.isNotEmpty() && totalSamples >= 1200 && mixCursor < totalSamples - 600) {
                val trimmed = trimSilenceGentle(raw)
                val targetPitch = (job.segment.pitchScale * modulationProfile.pitchRatio).coerceIn(0.68f, 1.55f)
                val needsLocalPitch = (!useOfflineTtsFallback || onnxEngine.canRunModel(activeOnnxModelFile, activeOnnxConfigFile)) &&
                    abs(targetPitch - 1f) > 0.03f
                val pitched = if (needsLocalPitch) applyPitchShiftPreserveTempo(trimmed, targetPitch) else trimmed

                val slot = slotByIndex[job.index]
                val placementStart = if (slot != null) {
                    TimelineFrameMapper.computeSafePlacementStart(
                        slot = slot,
                        mixCursorSample = mixCursor,
                        totalSamples = totalSamples,
                        fps = fps,
                        sampleRate = OUTPUT_SAMPLE_RATE,
                        audioLengthSamples = pitched.size
                    )
                } else {
                    (((job.segment.startMs + modulation.lipOffsetMs).coerceAtLeast(0L) / 1000.0) * OUTPUT_SAMPLE_RATE)
                        .toInt()
                        .coerceIn(mixCursor.coerceIn(0, lastValidSample), lastValidSample)
                }

                val roomToEnd = (totalSamples - placementStart).coerceAtLeast(1)
                val minEnd = (placementStart + 1).coerceAtMost(totalSamples)
                val windowEnd = (slot?.availableEndSample ?: totalSamples).coerceIn(minEnd, totalSamples)
                val slotBudget = (windowEnd - placementStart).coerceIn(minOf(600, roomToEnd), roomToEnd)

                // Smart timing & pause matching (isochrony):
                // 1) Compact dead internal silence gaps before touching speech speed.
                // 2) Cap automatic speed-up gently at 1.16x so vocal emotion stays natural (never robotic 1.30x).
                // 3) Never auto slo-mo short cues (e.g. 7s inside 10s) — leave a clean natural pause instead.
                val requestedSpeed = (job.segment.speakingRate * modulationProfile.speedMultiplier).coerceIn(0.95f, 1.24f)
                val baseAudio = if (pitched.size > (slotBudget * 1.04).toInt() && roomToEnd > 600) {
                    compactInternalSilences(pitched, targetLen = slotBudget)
                } else {
                    pitched
                }
                val desiredLenFromSpeed = (baseAudio.size / requestedSpeed).toInt().coerceAtLeast(600)
                val fitted = when {
                    desiredLenFromSpeed > (slotBudget * 1.05).toInt() && roomToEnd > 600 -> {
                        val safeMaxSpeed = maxOf(1.16f, requestedSpeed.coerceAtMost(1.20f))
                        val floorLen = (baseAudio.size / safeMaxSpeed).toInt().coerceAtLeast(600)
                        val targetLen = maxOf(slotBudget, floorLen).coerceIn(minOf(600, roomToEnd), roomToEnd)
                        wsolaTimeScale(baseAudio, targetLen)
                    }
                    requestedSpeed > 1.05f && abs(requestedSpeed - 1f) > 0.05f && roomToEnd > 600 -> {
                        wsolaTimeScale(baseAudio, desiredLenFromSpeed.coerceIn(minOf(600, roomToEnd), roomToEnd))
                    }
                    requestedSpeed < 0.96f && abs(requestedSpeed - 1f) > 0.05f && roomToEnd > 600 -> {
                        // Allow intentional user slow-down slider only down to 0.95x so voice never drags.
                        val cappedSlowLen = (baseAudio.size / 0.95f).toInt().coerceAtMost(slotBudget)
                        wsolaTimeScale(baseAudio, cappedSlowLen.coerceIn(minOf(600, roomToEnd), roomToEnd))
                    }
                    else -> baseAudio
                }

                val polished = polishVocalTone(
                    samples = fitted,
                    throatDepth = modulation.throatDepth,
                    energyLevel = job.segment.energyLevel,
                    emotion = job.emotion,
                    tuning = neuralTuning,
                    profile = modulationProfile
                )

                mixIntoMaster(masterBuffer, polished, placementStart)
                mixCursor = (placementStart + polished.size + breathGapSamples).coerceIn(0, lastValidSample)
            }
            onSegmentProgress((job.index + 1).coerceAtMost(total), total)
        }

        // Studio FX Rack + transparent peak limiter.
        val fxMaster = AudioFxRackProcessor.applyRack(masterBuffer, OUTPUT_SAMPLE_RATE, fxRack)
        val pcmOut = ShortArray(fxMaster.size) { i ->
            val x = fxMaster[i]
            val limited = if (abs(x) <= 0.90f) x else {
                val sign = if (x >= 0f) 1f else -1f
                sign * (0.90f + 0.10f * tanh(((abs(x) - 0.90f) / 0.10f).toDouble()).toFloat())
            }
            (limited * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        writeWavFile(outputFile, pcmOut, OUTPUT_SAMPLE_RATE)
        outputFile
    }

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
            val trimmed = trimSilenceGentle(raw)
            val pitched = if (onnxEngine.canRunModel(onnxModelFile, onnxConfigFile) && abs(profile.pitchRatio - 1f) > 0.03f) {
                applyPitchShiftPreserveTempo(trimmed, profile.pitchRatio)
            } else trimmed
            polishVocalTone(
                samples = pitched,
                throatDepth = profile.formantDepth.coerceAtLeast(0f),
                energyLevel = profile.arousal,
                emotion = EmotionTag.NEUTRAL,
                tuning = NeuralEngineTuning(
                    timbreWarmth = profile.warmth,
                    airPresence = profile.airPresence,
                    breathTexture = profile.breathiness,
                    prosodyStrength = profile.emotionIntensity
                ),
                profile = profile
            )
        } else FloatArray(0)
        writeFloatWav(outFile, shaped, OUTPUT_SAMPLE_RATE)
        outFile
    }

    // One gentle cue-level style tag (never spamming conflicting tags inside a sentence!).
    private fun buildCleanCuePrompt(cleanText: String, emotion: EmotionTag, energyLevel: Float): String {
        val gentleTag = when {
            emotion == EmotionTag.ANGRY && energyLevel >= 0.88f -> "[shouting]"
            emotion == EmotionTag.INTENSE && energyLevel >= 0.90f -> "[shouting]"
            emotion.ttsTag != null -> emotion.ttsTag
            energyLevel <= 0.42f -> "[softly]"
            else -> null
        }
        return if (gentleTag.isNullOrBlank()) cleanText else "$gentleTag $cleanText"
    }

    private fun resolveVoiceForSpeaker(
        speakerId: String,
        speakerVoiceSummary: String,
        speakerBasePitchHz: Float,
        preferredVoice: StudioVoicePersona,
        speakerIndex: Int
    ): String {
        StudioVoicePersona.fromRaw(speakerId)?.let { return it.apiVoiceName }
        if (preferredVoice != StudioVoicePersona.AUTO) return preferredVoice.apiVoiceName

        val idFemale = FEMALE_SPEAKER_REGEX.containsMatchIn(speakerId)
        val idMale = MALE_SPEAKER_REGEX.containsMatchIn(speakerId)
        val sumFemale = FEMALE_SPEAKER_REGEX.containsMatchIn(speakerVoiceSummary)
        val sumMale = MALE_SPEAKER_REGEX.containsMatchIn(speakerVoiceSummary)

        val useFemale = when {
            idFemale && !idMale -> true
            idMale && !idFemale -> false
            idFemale -> true
            sumFemale && !sumMale -> true
            sumMale && !sumFemale -> false
            else -> speakerBasePitchHz >= 155f
        }
        val pool = if (useFemale) FEMALE_VOICES else MALE_VOICES
        return when {
            speakerIndex == 0 && useFemale -> "Kore"
            speakerIndex == 0 && !useFemale && speakerBasePitchHz < 120f -> "Charon"
            else -> pool[speakerIndex % pool.size]
        }
    }

    // Finds the LONGEST consecutive low-energy silence gap near each split ratio so words are NEVER cut!
    private fun splitByLongestSilenceGap(
        audio: FloatArray,
        weights: List<Float>
    ): List<FloatArray> {
        val count = weights.size
        if (count <= 1 || audio.size < count * 1200) {
            return List(count) { if (it == 0) audio else FloatArray(0) }
        }
        val totalWeight = weights.sum().coerceAtLeast(1f)
        val frameSize = 240 // 10ms RMS window
        val frameCount = (audio.size / frameSize).coerceAtLeast(1)
        val rms = FloatArray(frameCount) { f ->
            val off = f * frameSize
            var sumSq = 0f
            val end = minOf(off + frameSize, audio.size)
            for (i in off until end) sumSq += audio[i] * audio[i]
            sqrt(sumSq / (end - off).coerceAtLeast(1))
        }
        val sortedRms = rms.sortedArray()
        val silenceThreshold = (sortedRms[(sortedRms.size * 22) / 100] * 1.9f).coerceIn(0.008f, 0.045f)

        val splits = IntArray(count + 1)
        splits[0] = 0
        splits[count] = audio.size
        val searchRadiusFrames = (OUTPUT_SAMPLE_RATE * 1.6f / frameSize).toInt()

        var accum = 0f
        for (k in 1 until count) {
            accum += weights[k - 1]
            val nominalFrame = ((accum / totalWeight) * frameCount).toInt()
            val minFrame = (splits[k - 1] / frameSize) + 8
            val maxFrame = frameCount - (count - k) * 8
            if (minFrame >= maxFrame) {
                splits[k] = ((accum / totalWeight) * audio.size).toInt().coerceIn(splits[k - 1] + 1, audio.size - 1)
                continue
            }
            val winStart = (nominalFrame - searchRadiusFrames).coerceIn(minFrame, maxFrame)
            val winEnd = (nominalFrame + searchRadiusFrames).coerceIn(winStart, maxFrame)

            // Find the longest continuous silence valley inside [winStart, winEnd]
            var bestRunStart = -1
            var bestRunLen = 0
            var curStart = -1
            var curLen = 0
            for (f in winStart..winEnd) {
                if (rms[f] <= silenceThreshold) {
                    if (curStart < 0) curStart = f
                    curLen++
                    if (curLen > bestRunLen) {
                        bestRunLen = curLen
                        bestRunStart = curStart
                    }
                } else {
                    curStart = -1
                    curLen = 0
                }
            }

            val chosenFrame = if (bestRunLen >= 3) {
                bestRunStart + (bestRunLen / 2)
            } else {
                // Fallback: lowest single RMS frame inside the search window.
                (winStart..winEnd).minByOrNull { rms[it] } ?: nominalFrame.coerceIn(minFrame, maxFrame)
            }
            splits[k] = (chosenFrame * frameSize).coerceIn(splits[k - 1] + 1, audio.size - 1)
        }

        return List(count) { idx ->
            val s = splits[idx].coerceIn(0, audio.size - 1)
            val e = splits[idx + 1].coerceIn(s + 1, audio.size)
            audio.copyOfRange(s, e)
        }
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
                "not found" in msg || "unavailable" in msg || "overloaded" in msg ||
                "high demand" in msg || "quota" in msg || "rate limit" in msg
        }
        return false
    }

    private suspend fun synthesizeWithGeminiNeuralTts(
        expressiveText: String,
        cleanText: String,
        voiceName: String
    ): Pair<ByteArray, String> {
        val primary = createTtsModel(PRIMARY_TTS_MODEL, voiceName)
        val part: InlineDataPart = try {
            withTimeout(PRIMARY_TTS_TIMEOUT_MS) {
                val resp = primary.generateContent(expressiveText)
                resp.inlineDataParts.firstOrNull { it.mimeType.startsWith("audio/", ignoreCase = true) }
                    ?: resp.inlineDataParts.firstOrNull()
                    ?: throw IllegalStateException("Gemini TTS returned no audio payload.")
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary TTS timed out; failing over to $FALLBACK_TTS_MODEL", e)
            synthesizeFallbackTts(cleanText, voiceName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!shouldFailoverTts(e)) throw e
            Log.w(TAG, "Primary TTS failed (${e.message}); trying $FALLBACK_TTS_MODEL", e)
            synthesizeFallbackTts(cleanText, voiceName)
        }
        return part.inlineData to part.mimeType
    }

    private suspend fun synthesizeFallbackTts(text: String, voiceName: String): InlineDataPart {
        val backup = createTtsModel(FALLBACK_TTS_MODEL, voiceName)
        return withTimeout(FALLBACK_TTS_TIMEOUT_MS) {
            val resp = backup.generateContent(text)
            resp.inlineDataParts.firstOrNull { it.mimeType.startsWith("audio/", ignoreCase = true) }
                ?: resp.inlineDataParts.firstOrNull()
                ?: throw IllegalStateException("Backup Gemini TTS returned no audio payload.")
        }
    }

    private fun decodeAudioTo24kFloat(bytes: ByteArray, mimeType: String): FloatArray {
        if (bytes.size < 4) return FloatArray(0)
        val isWav = bytes.size >= 44 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()
        if (isWav || mimeType.contains("wav", ignoreCase = true)) {
            val wav = readWavMonoFloat(bytes)
            if (wav.isNotEmpty()) return wav
        }
        val parsedRate = RATE_REGEX.find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: OUTPUT_SAMPLE_RATE
        val shortCount = bytes.size / 2
        if (shortCount <= 0) return FloatArray(0)
        val sb = ByteBuffer.wrap(bytes, 0, shortCount * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val mono = FloatArray(shortCount) { sb.get().toFloat() / 32768f }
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
                pos += (8 + chunkSize).coerceAtLeast(8)
            }
        }
        if (dataOffset < 0 || dataSize <= 0) return FloatArray(0)
        val sb = ByteBuffer.wrap(bytes, dataOffset, dataSize).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = sb.remaining() / channels
        if (frames <= 0) return FloatArray(0)
        val mono = FloatArray(frames) {
            var sum = 0f
            for (c in 0 until channels) sum += sb.get().toFloat() / 32768f
            sum / channels
        }
        return resampleToOutputRate(mono, sampleRate)
    }

    private fun resampleToOutputRate(mono: FloatArray, sourceRate: Int): FloatArray {
        if (sourceRate == OUTPUT_SAMPLE_RATE || mono.isEmpty()) return mono
        val ratio = sourceRate.toDouble() / OUTPUT_SAMPLE_RATE.toDouble()
        val outLen = (mono.size / ratio).toInt().coerceAtLeast(1)
        return FloatArray(outLen) { idx ->
            val srcPos = idx * ratio
            val i0 = srcPos.toInt().coerceIn(0, mono.lastIndex)
            val i1 = (i0 + 1).coerceIn(0, mono.lastIndex)
            val frac = (srcPos - i0).toFloat()
            mono[i0] * (1f - frac) + mono[i1] * frac
        }
    }

    private fun trimSilenceGentle(samples: FloatArray, threshold: Float = 0.003f): FloatArray {
        if (samples.isEmpty()) return samples
        var start = 0
        while (start < samples.size && abs(samples[start]) < threshold) start++
        var end = samples.lastIndex
        while (end > start && abs(samples[end]) < threshold) end--
        val pad = (OUTPUT_SAMPLE_RATE * 0.080f).toInt()
        val safeStart = (start - pad).coerceAtLeast(0)
        val safeEnd = (end + pad).coerceAtMost(samples.lastIndex)
        return if (safeStart >= safeEnd) samples else samples.copyOfRange(safeStart, safeEnd + 1)
    }

    // Shrinks long dead internal pauses (> ~110ms) down to natural ~75ms breaths before any speed stretch.
    private fun compactInternalSilences(
        samples: FloatArray,
        targetLen: Int,
        threshold: Float = 0.008f,
        maxKeepGapMs: Int = 75
    ): FloatArray {
        if (samples.size <= targetLen || samples.size < OUTPUT_SAMPLE_RATE / 4) return samples
        val frameSize = (OUTPUT_SAMPLE_RATE * 0.015f).toInt().coerceAtLeast(160) // 15ms frames
        val maxKeepSamples = (OUTPUT_SAMPLE_RATE * maxKeepGapMs / 1000).coerceAtLeast(frameSize)
        val out = FloatArray(samples.size)
        var outPos = 0
        var silentRun = 0
        var i = 0
        while (i < samples.size) {
            val end = minOf(i + frameSize, samples.size)
            var peak = 0f
            for (k in i until end) {
                val a = abs(samples[k])
                if (a > peak) peak = a
            }
            val len = end - i
            if (peak < threshold) {
                silentRun += len
                if (silentRun <= maxKeepSamples) {
                    System.arraycopy(samples, i, out, outPos, len)
                    outPos += len
                }
            } else {
                silentRun = 0
                System.arraycopy(samples, i, out, outPos, len)
                outPos += len
            }
            i = end
        }
        return if (outPos in 600 until samples.size) out.copyOf(outPos) else samples
    }

    private fun wsolaTimeScale(input: FloatArray, targetLength: Int): FloatArray {
        if (input.isEmpty() || targetLength <= 0) return FloatArray(0)
        val ratio = input.size.toDouble() / targetLength.toDouble()
        if (ratio in 0.96..1.04) return input.copyOf(minOf(input.size, targetLength))

        val winSize = 840 // 35ms at 24 kHz
        if (input.size <= winSize || targetLength <= winSize) {
            return input.copyOf(minOf(input.size, targetLength))
        }
        val hopOut = winSize / 2
        val output = FloatArray(targetLength)
        val norm = FloatArray(targetLength)
        val hann = FloatArray(winSize) { i -> (0.5 * (1.0 - cos(2.0 * PI * i / (winSize - 1)))).toFloat() }

        var outPos = 0
        while (outPos + winSize <= targetLength) {
            val nominalIn = (outPos * ratio).toInt()
            val maxStart = (input.size - winSize).coerceAtLeast(0)
            val sStart = (nominalIn - 110).coerceIn(0, maxStart)
            val sEnd = (nominalIn + 110).coerceIn(sStart, maxStart)
            val bestIn = if (outPos == 0) 0 else {
                var bp = sStart
                var bs = Float.NEGATIVE_INFINITY
                for (cand in sStart..sEnd step 2) {
                    var corr = 0f
                    for (i in 0 until hopOut step 2) corr += input[cand + i] * output[outPos + i]
                    if (corr > bs) { bs = corr; bp = cand }
                }
                bp
            }
            for (i in 0 until winSize) {
                val w = hann[i]
                output[outPos + i] += input[bestIn + i] * w
                norm[outPos + i] += w
            }
            outPos += hopOut
        }
        for (i in output.indices) if (norm[i] > 0.001f) output[i] /= norm[i]
        return output
    }

    private fun applyPitchShiftPreserveTempo(input: FloatArray, pitchRatio: Float): FloatArray {
        val ratio = pitchRatio.coerceIn(0.65f, 1.65f)
        if (input.size < 1024 || abs(ratio - 1f) < 0.025f) return input
        val resampledLen = (input.size / ratio).toInt().coerceAtLeast(512)
        val resampled = FloatArray(resampledLen) { idx ->
            val srcPos = idx * ratio
            val i0 = srcPos.toInt().coerceIn(0, input.lastIndex)
            val i1 = (i0 + 1).coerceIn(0, input.lastIndex)
            val frac = srcPos - i0
            input[i0] * (1f - frac) + input[i1] * frac
        }
        return wsolaTimeScale(resampled, input.size)
    }

    private fun polishVocalTone(
        samples: FloatArray,
        throatDepth: Float,
        energyLevel: Float,
        emotion: EmotionTag,
        tuning: NeuralEngineTuning,
        profile: VoiceModulationProfile
    ): FloatArray {
        if (samples.isEmpty()) return samples
        val isWhisper = emotion == EmotionTag.WHISPER || profile.breathiness >= 0.62f
        val isTremor = emotion.rasa == RasaCategory.BHAYANAKA || emotion == EmotionTag.WEEPING || profile.vibratoDepth > 0.15f

        var sumSq = 0.0
        for (s in samples) sumSq += s * s
        val rms = sqrt(sumSq / samples.size).toFloat().coerceAtLeast(0.01f)
        val targetRms = (if (isWhisper) 0.15f else 0.20f + (energyLevel - 0.5f) * 0.08f).coerceIn(0.12f, 0.28f)
        val gain = (targetRms / rms).coerceIn(0.65f, 1.60f)

        val warmth = maxOf(throatDepth * 0.5f, maxOf(tuning.timbreWarmth, profile.warmth) * 0.42f).coerceIn(0f, 0.85f)
        val air = (maxOf(tuning.airPresence, profile.airPresence) * 0.30f).coerceIn(0f, 0.45f)
        val lowAlpha = (2.0 * PI * 175.0 / OUTPUT_SAMPLE_RATE).toFloat()
        val highCutAlpha = (2.0 * PI * 3200.0 / OUTPUT_SAMPLE_RATE).toFloat()
        var lowState = 0f
        var midState = 0f

        val out = FloatArray(samples.size) { i ->
            var x = samples[i] * gain
            if (isTremor) {
                val vib = (profile.vibratoDepth * 0.22f).coerceAtLeast(0.06f)
                x *= 1f + vib * sin(2.0 * PI * 5.8 * i / OUTPUT_SAMPLE_RATE).toFloat()
            }
            lowState += lowAlpha * (x - lowState)
            midState += highCutAlpha * (x - midState)
            x + warmth * lowState + air * (x - midState)
        }

        // Smooth 30ms raised-cosine fade-in/out for seamless continuity between cues.
        val fadeSamples = minOf((OUTPUT_SAMPLE_RATE * 0.030f).toInt(), out.size / 4)
        for (i in 0 until fadeSamples) {
            val w = (0.5 * (1.0 - cos(PI * i / fadeSamples))).toFloat()
            out[i] *= w
            out[out.lastIndex - i] *= w
        }
        return out
    }

    private fun computeAdaptiveOfflineRate(text: String, language: DubLanguage, windowSec: Float): Float {
        val visibleChars = text.count { !it.isWhitespace() && it != '.' && it != ',' && it != '!' && it != '?' }
        if (visibleChars <= 2 || windowSec <= 0.1f) return 1.0f
        val cps = if (language.localeTag.startsWith("en", ignoreCase = true)) 14.5f else 12.2f
        return (visibleChars / cps / windowSec).coerceIn(0.95f, 1.24f)
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun mixIntoMaster(master: FloatArray, segment: FloatArray, startSample: Int) {
        if (master.isEmpty() || segment.isEmpty()) return
        val safeStart = startSample.coerceIn(0, master.lastIndex)
        val count = minOf(segment.size, master.size - safeStart)
        for (i in 0 until count) master[safeStart + i] += segment[i]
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
