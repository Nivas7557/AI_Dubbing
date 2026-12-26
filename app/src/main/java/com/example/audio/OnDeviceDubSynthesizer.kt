package com.example.audio

import android.content.Context
import android.util.Log
import com.example.ai.verifyAppCheckBeforeAiCall
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.DubLanguage
import com.example.domain.model.EmotionTag
import com.example.domain.model.ModulationSettings
import com.example.domain.model.StudioVoicePersona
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
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

private const val TAG = "NeuralDubSynth"
private const val OUTPUT_SAMPLE_RATE = 24000
private const val PRIMARY_TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val FALLBACK_TTS_MODEL = "gemini-3.8-flash-tts"
private const val PRIMARY_TTS_TIMEOUT_MS = 25_000L
private const val FALLBACK_TTS_TIMEOUT_MS = 35_000L

private val MALE_VOICES = listOf("Charon", "Orus", "Fenrir", "Puck", "Algenib")
private val FEMALE_VOICES = listOf("Kore", "Aoede", "Leda", "Zephyr")
private val RATE_REGEX = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE)
private val FALLBACK_STATUS_REGEX = Regex("\\b(?:404|429|503|504)\\b")

/**
 * Synthesizes expressive, cinema-quality multi-speaker dubbed speech using Gemini Neural TTS
 * (`gemini-3.1-flash-tts-preview` with `gemini-3.8-flash-tts` failover) at 24 kHz studio clarity.
 * Avoids robotic system TTS pitch-warping, matches speaker gender/timbre to studio voices,
 * uses inter-dialogue silence gaps before applying gentle phase-locked WSOLA if needed,
 * and mixes a sample-accurate 24 kHz master WAV aligned to original video timestamps.
 */
class OnDeviceDubSynthesizer(private val context: Context) {

    suspend fun synthesizeDubbedAudioTrack(
        projectId: Long,
        totalDurationMs: Long,
        segments: List<DialogueSegmentEntity>,
        targetLanguage: DubLanguage,
        speakerBasePitchHz: Float,
        modulation: ModulationSettings,
        preferredVoice: StudioVoicePersona = StudioVoicePersona.AUTO,
        onSegmentProgress: (completed: Int, total: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val outputDir = File(context.filesDir, "dubs").apply { mkdirs() }
        val outputFile = File(outputDir, "dub_project_${projectId}.wav")
        val cacheDir = File(context.cacheDir, "tts_cache_${projectId}").apply { mkdirs() }
        val totalSamples = ((totalDurationMs.coerceAtLeast(1000L) / 1000.0) * OUTPUT_SAMPLE_RATE).toInt()
        val masterBuffer = FloatArray(totalSamples)

        if (segments.isEmpty()) {
            writeWavFile(outputFile, ShortArray(totalSamples), OUTPUT_SAMPLE_RATE)
            return@withContext outputFile
        }

        verifyAppCheckBeforeAiCall(context)

        val speakerVoiceMap = mutableMapOf<String, String>()
        val total = segments.size

        segments.forEachIndexed { index, segment ->
            onSegmentProgress(index, total)
            val cleanText = segment.dubbedText.trim()
            if (cleanText.isNotEmpty()) {
                val voiceName = speakerVoiceMap.getOrPut(segment.speakerId) {
                    resolveVoiceForSpeaker(
                        speakerId = segment.speakerId,
                        speakerBasePitchHz = speakerBasePitchHz,
                        preferredVoice = preferredVoice,
                        speakerIndex = speakerVoiceMap.size
                    )
                }

                val emotion = EmotionTag.fromRaw(segment.emotion)
                val cacheKey = "${voiceName}_${targetLanguage.isoCode}_${emotion.name}_${(segment.speakingRate * 10).toInt()}_${(segment.energyLevel * 10).toInt()}_${cleanText.hashCode()}"
                val cachedWav = File(cacheDir, "cue_${index}_${cacheKey}.wav")

                val rawAudio24k = if (cachedWav.exists() && cachedWav.length() > 44) {
                    readWavMonoFloat(cachedWav.readBytes())
                } else {
                    val expressiveText = buildExpressiveTtsPrompt(
                        cleanText = cleanText,
                        emotion = emotion,
                        speakingRate = segment.speakingRate,
                        energyLevel = segment.energyLevel
                    )
                    val generatedBytes = synthesizeWithGeminiNeuralTts(
                        expressiveText = expressiveText,
                        cleanText = cleanText,
                        voiceName = voiceName
                    )
                    val decoded = decodeAudioTo24kFloat(
                        bytes = generatedBytes.first,
                        mimeType = generatedBytes.second
                    )
                    if (decoded.isNotEmpty()) {
                        writeFloatWav(cachedWav, decoded, OUTPUT_SAMPLE_RATE)
                    }
                    decoded
                }

                if (rawAudio24k.isNotEmpty()) {
                    val trimmed = trimSilence(rawAudio24k)
                    val nextStartMs = segments.getOrNull(index + 1)?.startMs ?: totalDurationMs
                    val breathingEndMs = minOf(
                        totalDurationMs,
                        maxOf(segment.endMs, minOf(segment.endMs + 420L, nextStartMs - 70L))
                    )
                    val availableWindowMs = (breathingEndMs - segment.startMs).coerceAtLeast(400L)
                    val maxAllowedSamples = ((availableWindowMs / 1000.0) * OUTPUT_SAMPLE_RATE).toInt()

                    val fitted = if (trimmed.size > (maxAllowedSamples * 1.08).toInt() && maxAllowedSamples > 1200) {
                        val minStretchedSamples = (trimmed.size / 1.28).toInt()
                        val targetLen = maxOf(maxAllowedSamples, minStretchedSamples)
                        wsolaTimeCompress(trimmed, targetLen).copyOf(minOf(maxAllowedSamples, targetLen))
                    } else {
                        trimmed
                    }

                    val processed = applyNaturalDynamics(
                        samples = fitted,
                        throatDepth = modulation.throatDepth,
                        energyLevel = segment.energyLevel,
                        isWhisper = emotion == EmotionTag.WHISPER
                    )

                    val startSample = (((segment.startMs + modulation.lipOffsetMs)
                        .coerceAtLeast(0L) / 1000.0) * OUTPUT_SAMPLE_RATE).toInt()
                    mixIntoMaster(masterBuffer, processed, startSample)
                }
            }
            onSegmentProgress(index + 1, total)
        }

        // Transparent soft limiter only near full-scale peaks so studio speech stays uncolored
        val pcmOut = ShortArray(masterBuffer.size) { i ->
            val x = masterBuffer[i]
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

    private fun resolveVoiceForSpeaker(
        speakerId: String,
        speakerBasePitchHz: Float,
        preferredVoice: StudioVoicePersona,
        speakerIndex: Int
    ): String {
        if (preferredVoice != StudioVoicePersona.AUTO) {
            return preferredVoice.apiVoiceName
        }

        val lower = speakerId.lowercase(Locale.US)
        val isExplicitFemale = listOf(
            "female", "woman", "girl", "lady", "heroine", "mother", "mom", "sister", "daughter", "alto", "soprano"
        ).any { it in lower }
        val isExplicitMale = listOf(
            "male", "man", "boy", "hero", "father", "dad", "brother", "son", "baritone", "tenor", "deep", "bass"
        ).any { it in lower }

        val useFemale = when {
            isExplicitFemale && !isExplicitMale -> true
            isExplicitMale -> false
            else -> speakerBasePitchHz >= 158f
        }

        val pool = if (useFemale) FEMALE_VOICES else MALE_VOICES
        return if (speakerIndex == 0 && !useFemale && speakerBasePitchHz < 120f) {
            "Charon"
        } else {
            pool[speakerIndex % pool.size]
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
                "not found" in msg ||
                "unavailable" in msg ||
                "overloaded" in msg ||
                "high demand" in msg ||
                "quota" in msg ||
                "rate limit" in msg
        }
        return false
    }

    private fun buildExpressiveTtsPrompt(
        cleanText: String,
        emotion: EmotionTag,
        speakingRate: Float,
        energyLevel: Float
    ): String {
        val tags = buildList {
            when (emotion) {
                EmotionTag.WHISPER -> add("[whispers]")
                EmotionTag.ANGRY -> add(if (energyLevel >= 0.85f) "[shouting]" else "[angry]")
                EmotionTag.INTENSE -> add(if (energyLevel >= 0.88f) "[shouting]" else "[intense]")
                EmotionTag.DRAMATIC -> add("[dramatically]")
                EmotionTag.SAD -> add("[sad]")
                EmotionTag.HAPPY -> add("[excited]")
                EmotionTag.NEUTRAL -> if (energyLevel <= 0.42f) add("[softly]")
            }
            if (speakingRate <= 0.84f && emotion != EmotionTag.WHISPER) {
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

    /**
     * Gentle harmonic-safe WSOLA overlap-add only when dubbed speech significantly overflows
     * into the next actor's cue window. Keeps 35ms Hann windows at 24 kHz for smooth voice texture.
     */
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

    private fun applyNaturalDynamics(
        samples: FloatArray,
        throatDepth: Float,
        energyLevel: Float,
        isWhisper: Boolean
    ): FloatArray {
        if (samples.isEmpty()) return samples
        var sumSq = 0.0
        for (s in samples) sumSq += s * s
        val rms = sqrt(sumSq / samples.size).toFloat().coerceAtLeast(0.01f)
        val desiredRms = if (isWhisper) 0.14f else (0.19f + energyLevel * 0.06f)
        val levelGain = (desiredRms / rms).coerceIn(0.65f, 1.55f)

        val out = FloatArray(samples.size)
        if (throatDepth <= 0.05f) {
            for (i in samples.indices) {
                out[i] = samples[i] * levelGain
            }
        } else {
            val alpha = (2.0 * PI * 180.0 / OUTPUT_SAMPLE_RATE).toFloat().coerceIn(0.01f, 0.25f)
            var lowState = 0f
            val bassBoost = (throatDepth * 0.55f).coerceIn(0f, 0.65f)
            for (i in samples.indices) {
                val x = samples[i]
                lowState += alpha * (x - lowState)
                out[i] = (x + bassBoost * lowState) * levelGain
            }
        }

        val fadeSamples = minOf((OUTPUT_SAMPLE_RATE * 0.014f).toInt(), out.size / 4)
        for (i in 0 until fadeSamples) {
            val factor = sin((i.toDouble() / fadeSamples) * (PI / 2.0)).toFloat()
            out[i] *= factor
            out[out.lastIndex - i] *= factor
        }
        return out
    }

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
