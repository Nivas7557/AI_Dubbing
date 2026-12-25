package com.example.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.DubLanguage
import com.example.domain.model.EmotionTag
import com.example.domain.model.ModulationSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

private const val TAG = "OnDeviceDubSynth"
private const val OUTPUT_SAMPLE_RATE = 22050

/**
 * Synthesizes lip-timed dubbed speech segments using on-device TTS, applies WSOLA overlap-add
 * duration locking (preventing frame repetition or speech bleed), throat-depth resonance EQ,
 * and compiles a sample-accurate WAV track aligned to original video timestamps.
 */
class OnDeviceDubSynthesizer(private val context: Context) {

    suspend fun synthesizeDubbedAudioTrack(
        projectId: Long,
        totalDurationMs: Long,
        segments: List<DialogueSegmentEntity>,
        targetLanguage: DubLanguage,
        speakerBasePitchHz: Float,
        modulation: ModulationSettings,
        onSegmentProgress: (completed: Int, total: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val outputDir = File(context.filesDir, "dubs").apply { mkdirs() }
        val outputFile = File(outputDir, "dub_project_${projectId}.wav")
        val totalSamples = ((totalDurationMs.coerceAtLeast(1000L) / 1000.0) * OUTPUT_SAMPLE_RATE).toInt()
        val masterBuffer = FloatArray(totalSamples)

        if (segments.isEmpty()) {
            writeWavFile(outputFile, ShortArray(totalSamples), OUTPUT_SAMPLE_RATE)
            return@withContext outputFile
        }

        val tts = createReadyTts(targetLanguage)
        try {
            val basePitchScale = computeBasePitchScale(speakerBasePitchHz) * modulation.pitchShift
            val total = segments.size

            val speakerOffsets = mutableMapOf<String, Float>()
            segments.forEachIndexed { index, segment ->
                onSegmentProgress(index, total)
                val speakerOffset = speakerOffsets.getOrPut(segment.speakerId) {
                    when (speakerOffsets.size % 4) {
                        0 -> 1.00f
                        1 -> 1.12f
                        2 -> 0.89f
                        else -> 1.06f
                    }
                }
                val emotion = EmotionTag.fromRaw(segment.emotion)
                val emotionPitchMult = when (emotion) {
                    EmotionTag.INTENSE, EmotionTag.DRAMATIC -> 1.05f
                    EmotionTag.ANGRY -> 1.08f
                    EmotionTag.WHISPER -> 0.94f
                    EmotionTag.SAD -> 0.92f
                    EmotionTag.HAPPY -> 1.07f
                    EmotionTag.NEUTRAL -> 1.0f
                }
                val emotionRateMult = when (emotion) {
                    EmotionTag.ANGRY, EmotionTag.INTENSE -> 1.08f
                    EmotionTag.SAD, EmotionTag.WHISPER -> 0.90f
                    EmotionTag.DRAMATIC -> 0.94f
                    EmotionTag.HAPPY -> 1.05f
                    EmotionTag.NEUTRAL -> 1.0f
                }

                val targetPitch = (basePitchScale * speakerOffset * segment.pitchScale * emotionPitchMult).coerceIn(0.60f, 1.50f)
                val targetRate = (segment.speakingRate * emotionRateMult).coerceIn(0.65f, 1.65f)

                tts.setPitch(targetPitch)
                tts.setSpeechRate(targetRate)

                val tempSegFile = File(context.cacheDir, "seg_${projectId}_${index}_${UUID.randomUUID()}.wav")
                val synthesized = synthesizeSegmentToFile(tts, segment.dubbedText, tempSegFile)

                if (synthesized && tempSegFile.exists() && tempSegFile.length() > 44) {
                    val rawWav = readWavAsMono22k(tempSegFile)
                    if (rawWav.isNotEmpty()) {
                        val targetWindowMs = (segment.endMs - segment.startMs).coerceAtLeast(350L)
                        val targetSampleCount = ((targetWindowMs / 1000.0) * OUTPUT_SAMPLE_RATE).toInt()

                        // Trim leading/trailing TTS silence before time-fitting
                        val trimmed = trimSilence(rawWav)
                        val fitted = if (trimmed.size > targetSampleCount && targetSampleCount > 1024) {
                            wsolaTimeCompress(trimmed, targetSampleCount)
                        } else {
                            trimmed
                        }

                        // Apply emotion gain & throat-depth warmth filter
                        val processed = applyThroatDepthAndDynamics(
                            samples = fitted,
                            throatDepth = modulation.throatDepth,
                            energyLevel = segment.energyLevel,
                            isWhisper = emotion == EmotionTag.WHISPER
                        )

                        val startSample = (((segment.startMs + modulation.lipOffsetMs).coerceAtLeast(0L) / 1000.0) * OUTPUT_SAMPLE_RATE).toInt()
                        mixIntoMaster(masterBuffer, processed, startSample)
                    }
                }
                tempSegFile.delete()
                onSegmentProgress(index + 1, total)
            }
        } finally {
            tts.stop()
            tts.shutdown()
        }

        // Soft limiter to prevent clipping when writing 16-bit PCM
        val pcmOut = ShortArray(masterBuffer.size) { i ->
            val limited = tanh(masterBuffer[i].toDouble()).toFloat()
            (limited * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        writeWavFile(outputFile, pcmOut, OUTPUT_SAMPLE_RATE)
        outputFile
    }

    private fun computeBasePitchScale(speakerPitchHz: Float): Float {
        // Center neutral Android TTS (~140 Hz) toward speaker's detected fundamental pitch
        return (speakerPitchHz / 140f).coerceIn(0.74f, 1.32f)
    }

    private suspend fun createReadyTts(language: DubLanguage): TextToSpeech =
        suspendCancellableCoroutine { cont ->
            var ttsRef: TextToSpeech? = null
            ttsRef = TextToSpeech(context.applicationContext) { status ->
                val engine = ttsRef
                if (status == TextToSpeech.SUCCESS && engine != null) {
                    val locale = Locale.forLanguageTag(language.localeTag)
                    val res = engine.setLanguage(locale)
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        Log.w(TAG, "Locale ${language.localeTag} not installed; falling back to US English")
                        engine.setLanguage(Locale.US)
                    }
                    if (cont.isActive) cont.resume(engine)
                } else {
                    if (cont.isActive) {
                        cont.cancel(IllegalStateException("Android TextToSpeech engine failed to initialize (status=$status)."))
                    }
                }
            }
        }

    private suspend fun synthesizeSegmentToFile(
        tts: TextToSpeech,
        text: String,
        outFile: File
    ): Boolean = suspendCancellableCoroutine { cont ->
        val utteranceId = "vox_${UUID.randomUUID()}"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                if (id == utteranceId && cont.isActive) cont.resume(true)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId && cont.isActive) cont.resume(false)
            }

            override fun onError(id: String?, errorCode: Int) {
                if (id == utteranceId && cont.isActive) cont.resume(false)
            }
        })
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        val queued = tts.synthesizeToFile(text.ifBlank { " " }, params, outFile, utteranceId)
        if (queued != TextToSpeech.SUCCESS && cont.isActive) {
            cont.resume(false)
        }
    }

    private fun readWavAsMono22k(file: File): FloatArray {
        val raf = RandomAccessFile(file, "r")
        raf.use { f ->
            if (f.length() < 44) return FloatArray(0)
            val header = ByteArray(44)
            f.readFully(header)
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt().coerceAtLeast(1)
            val sampleRate = bb.getInt(24).coerceAtLeast(8000)

            // Locate "data" chunk reliably
            f.seek(12)
            var dataSize = 0
            while (f.filePointer + 8 <= f.length()) {
                val idBytes = ByteArray(4)
                f.readFully(idBytes)
                val chunkId = String(idBytes, Charsets.US_ASCII)
                val sizeBuf = ByteArray(4)
                f.readFully(sizeBuf)
                val chunkSize = ByteBuffer.wrap(sizeBuf).order(ByteOrder.LITTLE_ENDIAN).int
                if (chunkId == "data") {
                    dataSize = chunkSize.coerceAtMost((f.length() - f.filePointer).toInt())
                    break
                } else {
                    f.seek((f.filePointer + chunkSize).coerceAtMost(f.length()))
                }
            }
            if (dataSize <= 0) return FloatArray(0)

            val rawBytes = ByteArray(dataSize)
            f.readFully(rawBytes)
            val shortBuf = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val frameCount = shortBuf.remaining() / channels
            val monoSource = FloatArray(frameCount)
            for (i in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until channels) {
                    sum += shortBuf.get().toFloat() / 32768f
                }
                monoSource[i] = sum / channels
            }

            if (sampleRate == OUTPUT_SAMPLE_RATE) return monoSource
            // Linear resample to OUTPUT_SAMPLE_RATE
            val ratio = sampleRate.toDouble() / OUTPUT_SAMPLE_RATE.toDouble()
            val outLen = (monoSource.size / ratio).toInt().coerceAtLeast(1)
            return FloatArray(outLen) { outIdx ->
                val srcPos = outIdx * ratio
                val i0 = srcPos.toInt().coerceIn(0, monoSource.lastIndex)
                val i1 = (i0 + 1).coerceIn(0, monoSource.lastIndex)
                val frac = (srcPos - i0).toFloat()
                monoSource[i0] * (1f - frac) + monoSource[i1] * frac
            }
        }
    }

    private fun trimSilence(samples: FloatArray, threshold: Float = 0.012f): FloatArray {
        var start = 0
        while (start < samples.size && kotlin.math.abs(samples[start]) < threshold) start++
        var end = samples.lastIndex
        while (end > start && kotlin.math.abs(samples[end]) < threshold) end--
        val pad = (OUTPUT_SAMPLE_RATE * 0.03f).toInt()
        val safeStart = (start - pad).coerceAtLeast(0)
        val safeEnd = (end + pad).coerceAtMost(samples.lastIndex)
        if (safeStart >= safeEnd) return samples
        return samples.copyOfRange(safeStart, safeEnd + 1)
    }

    /**
     * Phase-preserving overlap-add time compression (WSOLA-lite) so long translations fit
     * cleanly inside original mouth-movement windows without chipmunk pitch shift.
     */
    private fun wsolaTimeCompress(input: FloatArray, targetLength: Int): FloatArray {
        val ratio = input.size.toDouble() / targetLength.toDouble()
        if (ratio <= 1.03) return input.copyOf(minOf(input.size, targetLength))

        val winSize = 640 // ~29ms Hann window
        val hopOut = winSize / 2
        val output = FloatArray(targetLength)
        val norm = FloatArray(targetLength)
        val hann = FloatArray(winSize) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (winSize - 1)))).toFloat()
        }

        var outPos = 0
        while (outPos + winSize < targetLength) {
            val nominalIn = (outPos * ratio).toInt()
            val searchStart = (nominalIn - 80).coerceIn(0, (input.size - winSize).coerceAtLeast(0))
            val searchEnd = (nominalIn + 80).coerceIn(searchStart, (input.size - winSize).coerceAtLeast(0))
            val bestIn = if (outPos == 0) 0 else findBestOverlapOffset(
                input, output, outPos, searchStart, searchEnd, winSize / 2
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
        for (cand in searchStart..searchEnd step 4) {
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

    private fun applyThroatDepthAndDynamics(
        samples: FloatArray,
        throatDepth: Float,
        energyLevel: Float,
        isWhisper: Boolean
    ): FloatArray {
        val out = FloatArray(samples.size)
        // Low-shelf resonance boost (~190 Hz) for vocal chest/throat warmth
        val alpha = (2.0 * PI * 190.0 / OUTPUT_SAMPLE_RATE).toFloat().coerceIn(0.01f, 0.25f)
        var lowState = 0f
        val bassBoost = (throatDepth * 0.9f).coerceIn(0f, 1.1f)
        val gain = (0.78f + energyLevel * 0.35f) * if (isWhisper) 0.72f else 1.0f

        for (i in samples.indices) {
            val x = samples[i]
            lowState += alpha * (x - lowState)
            val shaped = (x + bassBoost * lowState) * gain
            out[i] = shaped
        }

        // Smooth 12ms fade-in/out to prevent clicks at segment boundaries
        val fadeSamples = minOf((OUTPUT_SAMPLE_RATE * 0.012f).toInt(), out.size / 4)
        for (i in 0 until fadeSamples) {
            val factor = sin((i.toDouble() / fadeSamples) * (PI / 2.0)).toFloat()
            out[i] *= factor
            out[out.lastIndex - i] *= factor
        }
        return out
    }

    private fun mixIntoMaster(master: FloatArray, segment: FloatArray, startSample: Int) {
        val safeStart = startSample.coerceIn(0, master.lastIndex)
        val count = minOf(segment.size, master.size - safeStart)
        for (i in 0 until count) {
            master[safeStart + i] += segment[i]
        }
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
