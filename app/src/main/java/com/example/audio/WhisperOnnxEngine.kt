// File: WhisperOnnxEngine.kt
// Purpose: Real on-device offline Speech-to-Text engine running quantized Whisper ONNX bundles
// (encoder + decoder + tokenizer.json) via embedded Microsoft ONNX Runtime (onnxruntime-android).
package com.example.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

private const val TAG_WHISPER = "WhisperOnnxEngine"

data class WhisperTranscriptResult(
    val text: String,
    val detectedLangCode: String
)

private class WhisperTokenizer(
    private val idToToken: Map<Int, String>,
    private val specialTokenIds: Set<Int>,
    val sotId: Int,
    val eotId: Int,
    val transcribeId: Int,
    val noTimestampsId: Int,
    val langTokenToCode: Map<Int, String>,
    val codeToLangToken: Map<String, Int>,
    val firstTimestampId: Int
) {
    private val unicodeToByte: Map<Char, Byte> = buildUnicodeToByteMap()

    fun decode(tokenIds: List<Int>): String {
        val byteList = ArrayList<Byte>(tokenIds.size * 4)
        for (id in tokenIds) {
            if (id in specialTokenIds || id == eotId || id >= firstTimestampId) continue
            val piece = idToToken[id] ?: continue
            if (piece.startsWith("<|") && piece.endsWith("|>")) continue
            for (ch in piece) {
                val b = unicodeToByte[ch]
                if (b != null) {
                    byteList.add(b)
                } else {
                    for (utf8Byte in ch.toString().toByteArray(Charsets.UTF_8)) {
                        byteList.add(utf8Byte)
                    }
                }
            }
        }
        return if (byteList.isEmpty()) {
            ""
        } else {
            byteList.toByteArray().toString(Charsets.UTF_8).trim()
        }
    }

    companion object {
        fun loadFromFile(file: File): WhisperTokenizer {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val idToToken = HashMap<Int, String>(52_000)
            val vocabObj = root.optJSONObject("model")?.optJSONObject("vocab")
            if (vocabObj != null) {
                val keys = vocabObj.keys()
                while (keys.hasNext()) {
                    val token = keys.next()
                    val id = vocabObj.optInt(token, -1)
                    if (id >= 0) idToToken[id] = token
                }
            }

            val specialIds = HashSet<Int>(256)
            val langTokenToCode = HashMap<Int, String>(128)
            val codeToLangToken = HashMap<String, Int>(128)
            var sotId = 50258
            var eotId = 50257
            var transcribeId = 50359
            var noTimestampsId = 50363
            var firstTimestampId = 50364

            val added = root.optJSONArray("added_tokens")
            if (added != null) {
                for (i in 0 until added.length()) {
                    val obj = added.optJSONObject(i) ?: continue
                    val id = obj.optInt("id", -1)
                    val content = obj.optString("content", "")
                    if (id < 0 || content.isEmpty()) continue
                    idToToken[id] = content
                    if (obj.optBoolean("special", false) || (content.startsWith("<|") && content.endsWith("|>"))) {
                        specialIds.add(id)
                    }
                    when (content) {
                        "<|startoftranscript|>" -> sotId = id
                        "<|endoftext|>" -> eotId = id
                        "<|transcribe|>" -> transcribeId = id
                        "<|notimestamps|>" -> noTimestampsId = id
                        "<|0.00|>" -> firstTimestampId = id
                        else -> {
                            val match = LANG_TAG_REGEX.matchEntire(content)
                            if (match != null) {
                                val code = match.groupValues[1]
                                if (code != "nospeech" && code != "startofprev" && code != "startoflm") {
                                    langTokenToCode[id] = code
                                    codeToLangToken[code] = id
                                }
                            }
                        }
                    }
                }
            }

            return WhisperTokenizer(
                idToToken = idToToken,
                specialTokenIds = specialIds,
                sotId = sotId,
                eotId = eotId,
                transcribeId = transcribeId,
                noTimestampsId = noTimestampsId,
                langTokenToCode = langTokenToCode,
                codeToLangToken = codeToLangToken,
                firstTimestampId = firstTimestampId
            )
        }

        private val LANG_TAG_REGEX = Regex("^<\\|([a-z]{2,3})\\|>$")

        // Inverse of OpenAI GPT-2 bytes_to_unicode() table used by Whisper BPE tokenizer.
        private fun buildUnicodeToByteMap(): Map<Char, Byte> {
            val bs = ArrayList<Int>(256)
            for (b in 33..126) bs.add(b)
            for (b in 161..172) bs.add(b)
            for (b in 174..255) bs.add(b)
            val cs = ArrayList<Int>(bs)
            var extra = 0
            for (b in 0..255) {
                if (b !in bs) {
                    bs.add(b)
                    cs.add(256 + extra)
                    extra++
                }
            }
            val map = HashMap<Char, Byte>(256)
            for (i in bs.indices) {
                map[cs[i].toChar()] = bs[i].toByte()
            }
            return map
        }
    }
}

// Thread-safe ONNX Runtime host executing downloaded Whisper Tiny/Base/Small STT bundles offline.
class WhisperOnnxEngine {

    private val lock = Any()
    private var ortEnv: OrtEnvironment? = null
    private var cachedKey: String? = null
    private var encoderSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var tokenizer: WhisperTokenizer? = null

    private val melFilters: Array<FloatArray> by lazy { buildSlaneyMelFilters() }
    private val hannWindow: FloatArray by lazy {
        FloatArray(N_FFT) { n ->
            (0.5 * (1.0 - cos((2.0 * PI * n) / N_FFT))).toFloat()
        }
    }
    private val dftCos: Array<FloatArray> by lazy {
        Array(N_FREQ_BINS) { k ->
            val factor = (2.0 * PI * k) / N_FFT
            FloatArray(N_FFT) { n -> cos(factor * n).toFloat() }
        }
    }
    private val dftSin: Array<FloatArray> by lazy {
        Array(N_FREQ_BINS) { k ->
            val factor = (2.0 * PI * k) / N_FFT
            FloatArray(N_FFT) { n -> (-sin(factor * n)).toFloat() }
        }
    }

    fun canRunBundle(encoderFile: File?, decoderFile: File?, tokenizerFile: File?): Boolean {
        return encoderFile != null && encoderFile.exists() && encoderFile.length() > 100_000L &&
            decoderFile != null && decoderFile.exists() && decoderFile.length() > 100_000L &&
            tokenizerFile != null && tokenizerFile.exists() && tokenizerFile.length() > 10_000L
    }

    // Transcribes a single mono 16 kHz PCM window into text and detected ISO language code.
    fun transcribeWindow(
        encoderFile: File,
        decoderFile: File,
        tokenizerFile: File,
        pcmSamples: ShortArray,
        sampleRate: Int = SAMPLE_RATE,
        preferredLangCode: String? = null
    ): WhisperTranscriptResult {
        if (!canRunBundle(encoderFile, decoderFile, tokenizerFile) || pcmSamples.size < sampleRate / 5) {
            return WhisperTranscriptResult("", preferredLangCode ?: "en")
        }

        val floatPcm = if (sampleRate == SAMPLE_RATE) {
            FloatArray(pcmSamples.size) { pcmSamples[it] / 32768f }
        } else {
            resampleTo16k(pcmSamples, sampleRate)
        }
        val cappedLen = minOf(floatPcm.size, MAX_SAMPLES)
        val audioSlice = if (floatPcm.size > cappedLen) floatPcm.copyOf(cappedLen) else floatPcm
        val durationSec = (audioSlice.size.toFloat() / SAMPLE_RATE).coerceIn(0.3f, 30f)

        return synchronized(lock) {
            try {
                val (env, enc, dec, tok) = ensureLoadedLocked(encoderFile, decoderFile, tokenizerFile)
                val melFeatures = computeLogMelSpectrogram(audioSlice)

                val encInputName = enc.inputNames.firstOrNull { it.contains("feature") }
                    ?: enc.inputNames.first()
                val encTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(melFeatures),
                    longArrayOf(1L, N_MELS.toLong(), N_FRAMES.toLong())
                )

                val hiddenStatesData: FloatArray
                val hiddenShape: LongArray
                try {
                    enc.run(mapOf(encInputName to encTensor)).use { encOut ->
                        val outVal = encOut[0] as? OnnxTensor
                            ?: return WhisperTranscriptResult("", preferredLangCode ?: "en")
                        hiddenShape = outVal.info.shape
                        val fb = outVal.floatBuffer
                        hiddenStatesData = FloatArray(fb.remaining())
                        fb.get(hiddenStatesData)
                    }
                } finally {
                    runCatching { encTensor.close() }
                }

                val encHiddenTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(hiddenStatesData),
                    hiddenShape
                )
                try {
                    val cleanLang = normalizeWhisperLang(preferredLangCode)
                    val explicitLangId = if (cleanLang != null) tok.codeToLangToken[cleanLang] else null

                    val tokenSeq = ArrayList<Long>(64)
                    tokenSeq.add(tok.sotId.toLong())

                    val resolvedLangCode: String
                    if (explicitLangId != null) {
                        tokenSeq.add(explicitLangId.toLong())
                        resolvedLangCode = cleanLang!!
                    } else {
                        val langLogits = runDecoderLastLogits(env, dec, tokenSeq, encHiddenTensor)
                        val detectedId = pickBestLangToken(langLogits, tok.langTokenToCode.keys)
                            ?: tok.codeToLangToken["en"]
                            ?: 50259
                        tokenSeq.add(detectedId.toLong())
                        resolvedLangCode = tok.langTokenToCode[detectedId] ?: "en"
                    }

                    tokenSeq.add(tok.transcribeId.toLong())
                    tokenSeq.add(tok.noTimestampsId.toLong())

                    val prefixLen = tokenSeq.size
                    val maxNewTokens = (durationSec * 12f).toInt().coerceIn(20, 96)
                    val generated = ArrayList<Int>(maxNewTokens)
                    var repeatRun = 0
                    var prevToken = -1

                    for (step in 0 until maxNewTokens) {
                        val lastLogits = runDecoderLastLogits(env, dec, tokenSeq, encHiddenTensor)
                        val nextId = pickNextTokenGreedy(lastLogits, tok.eotId, tok.firstTimestampId, generated)
                        if (nextId == tok.eotId || nextId < 0) break

                        if (nextId == prevToken) {
                            repeatRun++
                            if (repeatRun >= 4) break
                        } else {
                            repeatRun = 0
                            prevToken = nextId
                        }

                        generated.add(nextId)
                        tokenSeq.add(nextId.toLong())

                        // Guard against short repeating 2-token loops on noisy music beds.
                        if (generated.size >= 8) {
                            val n = generated.size
                            if (generated[n - 1] == generated[n - 3] &&
                                generated[n - 2] == generated[n - 4] &&
                                generated[n - 3] == generated[n - 5] &&
                                generated[n - 4] == generated[n - 6]
                            ) {
                                break
                            }
                        }
                    }

                    val text = tok.decode(generated)
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    Log.d(TAG_WHISPER, "Transcribed ${String.format("%.1fs", durationSec)} [$resolvedLangCode] (${tokenSeq.size - prefixLen} tok): $text")
                    WhisperTranscriptResult(text = text, detectedLangCode = resolvedLangCode)
                } finally {
                    runCatching { encHiddenTensor.close() }
                }
            } catch (e: Throwable) {
                Log.w(TAG_WHISPER, "Whisper ONNX inference failed: ${e.message}", e)
                WhisperTranscriptResult("", preferredLangCode ?: "en")
            }
        }
    }

    fun release() {
        synchronized(lock) {
            runCatching { encoderSession?.close() }
            runCatching { decoderSession?.close() }
            encoderSession = null
            decoderSession = null
            tokenizer = null
            cachedKey = null
        }
    }

    private data class LoadedBundle(
        val env: OrtEnvironment,
        val encoder: OrtSession,
        val decoder: OrtSession,
        val tokenizer: WhisperTokenizer
    )

    private fun ensureLoadedLocked(
        encoderFile: File,
        decoderFile: File,
        tokenizerFile: File
    ): LoadedBundle {
        val key = "${encoderFile.absolutePath}|${decoderFile.absolutePath}|${tokenizerFile.absolutePath}"
        val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
        if (cachedKey == key && encoderSession != null && decoderSession != null && tokenizer != null) {
            return LoadedBundle(env, encoderSession!!, decoderSession!!, tokenizer!!)
        }

        release()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val encOpts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val decOpts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val enc = env.createSession(encoderFile.absolutePath, encOpts)
        val dec = env.createSession(decoderFile.absolutePath, decOpts)
        encOpts.close()
        decOpts.close()

        val tok = WhisperTokenizer.loadFromFile(tokenizerFile)
        encoderSession = enc
        decoderSession = dec
        tokenizer = tok
        cachedKey = key
        Log.i(
            TAG_WHISPER,
            "Loaded Whisper ONNX bundle: ${encoderFile.name} (encIn=${enc.inputNames}, decIn=${dec.inputNames})"
        )
        return LoadedBundle(env, enc, dec, tok)
    }

    private fun runDecoderLastLogits(
        env: OrtEnvironment,
        decoder: OrtSession,
        tokenSeq: List<Long>,
        encHiddenTensor: OnnxTensor
    ): FloatArray {
        val idsArray = LongArray(tokenSeq.size) { tokenSeq[it] }
        val idsTensor = OnnxTensor.createTensor(
            env,
            LongBuffer.wrap(idsArray),
            longArrayOf(1L, idsArray.size.toLong())
        )
        try {
            val feed = mapOf(
                "input_ids" to idsTensor,
                "encoder_hidden_states" to encHiddenTensor
            )
            decoder.run(feed).use { out ->
                val logitsTensor = out[0] as? OnnxTensor ?: return FloatArray(0)
                val shape = logitsTensor.info.shape
                val seqLen = shape.getOrNull(1)?.toInt() ?: idsArray.size
                val vocabSize = shape.getOrNull(2)?.toInt() ?: return FloatArray(0)
                val fb = logitsTensor.floatBuffer
                val startOffset = (seqLen - 1).coerceAtLeast(0) * vocabSize
                val slice = FloatArray(vocabSize)
                fb.position(startOffset)
                fb.get(slice, 0, vocabSize)
                return slice
            }
        } finally {
            runCatching { idsTensor.close() }
        }
    }

    private fun pickBestLangToken(logits: FloatArray, langIds: Set<Int>): Int? {
        if (logits.isEmpty() || langIds.isEmpty()) return null
        var bestId: Int? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for (id in langIds) {
            if (id in logits.indices) {
                val score = logits[id]
                if (score > bestScore) {
                    bestScore = score
                    bestId = id
                }
            }
        }
        return bestId
    }

    private fun pickNextTokenGreedy(
        logits: FloatArray,
        eotId: Int,
        firstTimestampId: Int,
        generated: List<Int>
    ): Int {
        if (logits.isEmpty()) return -1
        val limit = minOf(logits.size, firstTimestampId)
        val recent = if (generated.size > 8) generated.takeLast(8) else generated
        var bestId = -1
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in 0 until limit) {
            // Suppress control tokens between eotId+1 and firstTimestampId-1 so only text or EOT emits.
            if (i > eotId) continue
            var v = logits[i]
            // Mild repetition penalty for immediately repeated tokens in noisy clips.
            if (i != eotId && i in recent) {
                val occ = recent.count { it == i }
                if (occ >= 2) v -= 1.2f * occ
            }
            if (v > bestVal) {
                bestVal = v
                bestId = i
            }
        }
        return bestId
    }

    // Computes Whisper's exact [1, 80, 3000] normalized Slaney log-mel spectrogram.
    // Frames beyond the end of actual audio remain exact zero-energy silence (computed in O(1)).
    private fun computeLogMelSpectrogram(audio: FloatArray): FloatArray {
        val pad = N_FFT / 2 // 200
        val paddedAudioLen = audio.size + pad * 2
        val activeFrames = minOf(N_FRAMES, max(1, (paddedAudioLen - N_FFT) / HOP_LENGTH + 1))

        val melFlat = FloatArray(N_MELS * N_FRAMES)
        val frameBuf = FloatArray(N_FFT)
        val power = FloatArray(N_FREQ_BINS)
        val filters = melFilters
        val win = hannWindow
        val cosT = dftCos
        val sinT = dftSin

        var maxLogMel = -10.0f
        for (f in 0 until activeFrames) {
            val start = f * HOP_LENGTH
            for (n in 0 until N_FFT) {
                val srcIdx = start + n - pad
                val sample = when {
                    srcIdx < 0 -> audio[(-srcIdx).coerceAtMost(audio.lastIndex)]
                    srcIdx >= audio.size -> {
                        val mirrored = audio.size - 2 - (srcIdx - audio.size)
                        if (mirrored in audio.indices) audio[mirrored] else 0f
                    }
                    else -> audio[srcIdx]
                }
                frameBuf[n] = sample * win[n]
            }

            for (k in 0 until N_FREQ_BINS) {
                var re = 0f
                var im = 0f
                val ck = cosT[k]
                val sk = sinT[k]
                for (n in 0 until N_FFT) {
                    val v = frameBuf[n]
                    re += v * ck[n]
                    im += v * sk[n]
                }
                power[k] = re * re + im * im
            }

            for (m in 0 until N_MELS) {
                val filt = filters[m]
                var energy = 0f
                for (k in 0 until N_FREQ_BINS) {
                    val w = filt[k]
                    if (w != 0f) energy += w * power[k]
                }
                val lm = log10(max(energy.toDouble(), 1e-10)).toFloat()
                melFlat[m * N_FRAMES + f] = lm
                if (lm > maxLogMel) maxLogMel = lm
            }
        }

        val floorClamp = maxLogMel - 8.0f
        val silenceNormalized = (max(floorClamp, -10.0f) + 4.0f) / 4.0f

        for (m in 0 until N_MELS) {
            val rowOff = m * N_FRAMES
            for (f in 0 until activeFrames) {
                val clamped = max(melFlat[rowOff + f], floorClamp)
                melFlat[rowOff + f] = (clamped + 4.0f) / 4.0f
            }
            for (f in activeFrames until N_FRAMES) {
                melFlat[rowOff + f] = silenceNormalized
            }
        }
        return melFlat
    }

    // Slaney-scale 80-bin Mel filterbank matching OpenAI Whisper / librosa(norm="slaney").
    private fun buildSlaneyMelFilters(): Array<FloatArray> {
        val fMin = 0.0
        val fMax = SAMPLE_RATE / 2.0
        val melMin = hzToMelSlaney(fMin)
        val melMax = hzToMelSlaney(fMax)

        val melPoints = DoubleArray(N_MELS + 2) { i ->
            melMin + (melMax - melMin) * i / (N_MELS + 1)
        }
        val hzPoints = DoubleArray(N_MELS + 2) { i -> melToHzSlaney(melPoints[i]) }
        val fftFreqs = DoubleArray(N_FREQ_BINS) { k -> (k * SAMPLE_RATE.toDouble()) / N_FFT }

        return Array(N_MELS) { m ->
            val lower = hzPoints[m]
            val center = hzPoints[m + 1]
            val upper = hzPoints[m + 2]
            val enorm = 2.0 / (upper - lower)
            val row = FloatArray(N_FREQ_BINS)
            for (k in 0 until N_FREQ_BINS) {
                val freq = fftFreqs[k]
                val up = if (center > lower) (freq - lower) / (center - lower) else 0.0
                val down = if (upper > center) (upper - freq) / (upper - center) else 0.0
                val w = max(0.0, minOf(up, down)) * enorm
                row[k] = w.toFloat()
            }
            row
        }
    }

    private fun hzToMelSlaney(freq: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (freq >= minLogHz) {
            minLogMel + ln(freq / minLogHz) / logStep
        } else {
            freq / fSp
        }
    }

    private fun melToHzSlaney(mel: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (mel >= minLogMel) {
            minLogHz * exp(logStep * (mel - minLogMel))
        } else {
            fSp * mel
        }
    }

    private fun resampleTo16k(src: ShortArray, srcRate: Int): FloatArray {
        val ratio = srcRate.toDouble() / SAMPLE_RATE.toDouble()
        val outLen = (src.size / ratio).toInt().coerceAtLeast(1)
        return FloatArray(outLen) { i ->
            val pos = i * ratio
            val i0 = pos.toInt().coerceIn(0, src.lastIndex)
            val i1 = (i0 + 1).coerceIn(0, src.lastIndex)
            val frac = (pos - i0).toFloat()
            ((src[i0] * (1f - frac) + src[i1] * frac) / 32768f)
        }
    }

    private fun normalizeWhisperLang(raw: String?): String? {
        val clean = raw?.trim()?.lowercase().orEmpty()
        if (clean.isBlank() || clean == "auto" || clean.startsWith("auto-")) return null
        return when {
            clean.startsWith("english") || clean.startsWith("en") -> "en"
            clean.startsWith("telugu") || clean.startsWith("te") -> "te"
            clean.startsWith("hindi") || clean.startsWith("hi") -> "hi"
            clean.startsWith("tamil") || clean.startsWith("ta") -> "ta"
            clean.startsWith("kannada") || clean.startsWith("kn") -> "kn"
            clean.startsWith("malayalam") || clean.startsWith("ml") -> "ml"
            clean.startsWith("spanish") || clean.startsWith("es") -> "es"
            clean.startsWith("french") || clean.startsWith("fr") -> "fr"
            clean.startsWith("japanese") || clean.startsWith("ja") -> "ja"
            clean.length == 2 -> clean
            else -> null
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val N_FFT = 400
        private const val HOP_LENGTH = 160
        private const val N_MELS = 80
        private const val N_FRAMES = 3000
        private const val N_FREQ_BINS = N_FFT / 2 + 1 // 201
        private const val MAX_SAMPLES = 30 * SAMPLE_RATE // 480,000
    }
}
