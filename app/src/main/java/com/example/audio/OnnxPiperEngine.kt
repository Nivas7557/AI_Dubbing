// File: OnnxPiperEngine.kt
// Purpose: Embedded C++ ONNX Runtime ("brain") executing downloaded Piper VITS .onnx voice
// models fully offline on Android via ai.onnxruntime with Telugu/Indic/English IPA phonemizing.
package com.example.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import com.example.domain.model.DubLanguage
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

private const val TAG_ONNX = "OnnxPiperEngine"

// Parsed metadata from a Piper *.onnx.json sidecar config file.
private data class PiperConfig(
    val sampleRate: Int,
    val noiseScale: Float,
    val lengthScale: Float,
    val noiseW: Float,
    val numSpeakers: Int,
    val phonemeIdMap: Map<String, List<Long>>
)

// Thread-safe native ONNX Runtime host running downloaded Piper VITS voice models offline.
class OnnxPiperEngine {

    private val sessionLock = Any()
    private var ortEnv: OrtEnvironment? = null
    private var cachedModelPath: String? = null
    private var cachedSession: OrtSession? = null
    private var cachedConfig: PiperConfig? = null

    // Returns true if the supplied files form a loadable Piper ONNX model + JSON phoneme config.
    fun canRunModel(onnxFile: File?, configFile: File?): Boolean {
        return onnxFile != null && onnxFile.exists() && onnxFile.length() > 10_000L &&
            configFile != null && configFile.exists() && configFile.length() > 100L
    }

    // Executes real native ONNX inference for a phrase chunk and returns mono float PCM resampled to targetSampleRate.
    fun synthesizeChunk(
        onnxFile: File,
        configFile: File,
        text: String,
        language: DubLanguage,
        speedMultiplier: Float,
        targetSampleRate: Int,
        speakerId: Long = 0L
    ): FloatArray {
        if (!canRunModel(onnxFile, configFile) || text.isBlank()) return FloatArray(0)

        return synchronized(sessionLock) {
            try {
                val (env, session, config) = ensureSessionLocked(onnxFile, configFile)
                val phonemeIds = textToPhonemeIds(text, language, config.phonemeIdMap)
                if (phonemeIds.size < 3) {
                    Log.w(TAG_ONNX, "Phoneme mapping produced too few tokens for '$text'")
                    return FloatArray(0)
                }

                // In Piper VITS, length_scale is inverse speed (smaller = faster, larger = slower).
                val clampedSpeed = speedMultiplier.coerceIn(0.68f, 1.45f)
                val effectiveLengthScale = (config.lengthScale / clampedSpeed).coerceIn(0.55f, 1.75f)

                val inputTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(phonemeIds),
                    longArrayOf(1L, phonemeIds.size.toLong())
                )
                val lengthsTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(phonemeIds.size.toLong())),
                    longArrayOf(1L)
                )
                val scalesTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(config.noiseScale, effectiveLengthScale, config.noiseW)),
                    longArrayOf(3L)
                )

                val inputNames = session.inputNames
                val feed = mutableMapOf<String, OnnxTensor>()
                feed["input"] = inputTensor
                feed["input_lengths"] = lengthsTensor
                feed["scales"] = scalesTensor

                var sidTensor: OnnxTensor? = null
                if (inputNames.contains("sid") && config.numSpeakers > 1) {
                    val safeSid = speakerId.coerceIn(0L, (config.numSpeakers - 1).toLong())
                    sidTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(safeSid)), longArrayOf(1L))
                    feed["sid"] = sidTensor
                }

                try {
                    session.run(feed).use { result ->
                        val rawValue = result[0]?.value ?: return FloatArray(0)
                        val rawAudio = flattenAudioOutput(rawValue)
                        if (rawAudio.isEmpty()) return FloatArray(0)
                        normalizeAndResample(rawAudio, config.sampleRate, targetSampleRate)
                    }
                } finally {
                    runCatching { inputTensor.close() }
                    runCatching { lengthsTensor.close() }
                    runCatching { scalesTensor.close() }
                    runCatching { sidTensor?.close() }
                }
            } catch (e: Throwable) {
                Log.w(TAG_ONNX, "Native ONNX inference failed for ${onnxFile.name}: ${e.message}")
                FloatArray(0)
            }
        }
    }

    // Releases the active native OrtSession to reclaim RAM when idle or switching models.
    fun release() {
        synchronized(sessionLock) {
            runCatching { cachedSession?.close() }
            cachedSession = null
            cachedConfig = null
            cachedModelPath = null
        }
    }

    private fun ensureSessionLocked(
        onnxFile: File,
        configFile: File
    ): Triple<OrtEnvironment, OrtSession, PiperConfig> {
        val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
        if (cachedModelPath == onnxFile.absolutePath && cachedSession != null && cachedConfig != null) {
            return Triple(env, cachedSession!!, cachedConfig!!)
        }

        runCatching { cachedSession?.close() }
        val config = parsePiperConfig(configFile)
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val session = env.createSession(onnxFile.absolutePath, options)
        options.close()

        cachedModelPath = onnxFile.absolutePath
        cachedSession = session
        cachedConfig = config
        Log.i(TAG_ONNX, "Loaded native ONNX brain: ${onnxFile.name} (${config.sampleRate} Hz, inputs=${session.inputNames})")
        return Triple(env, session, config)
    }

    private fun parsePiperConfig(configFile: File): PiperConfig {
        val root = JSONObject(configFile.readText(Charsets.UTF_8))
        val audio = root.optJSONObject("audio")
        val inf = root.optJSONObject("inference")
        val idMapObj = root.optJSONObject("phoneme_id_map") ?: JSONObject()

        val idMap = mutableMapOf<String, List<Long>>()
        val keys = idMapObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val arr = idMapObj.optJSONArray(k) ?: continue
            val ids = List(arr.length()) { idx -> arr.optLong(idx, 0L) }
            if (ids.isNotEmpty()) idMap[k] = ids
        }

        return PiperConfig(
            sampleRate = audio?.optInt("sample_rate", 22050) ?: 22050,
            noiseScale = inf?.optDouble("noise_scale", 0.667)?.toFloat() ?: 0.667f,
            lengthScale = inf?.optDouble("length_scale", 1.0)?.toFloat() ?: 1.0f,
            noiseW = inf?.optDouble("noise_w", 0.8)?.toFloat() ?: 0.8f,
            numSpeakers = root.optInt("num_speakers", 1).coerceAtLeast(1),
            phonemeIdMap = idMap
        )
    }

    // Converts Unicode text into Piper phoneme IDs interleaved with pad (0), BOS (^), and EOS ($).
    private fun textToPhonemeIds(
        text: String,
        language: DubLanguage,
        map: Map<String, List<Long>>
    ): LongArray {
        val ipa = when {
            language == DubLanguage.TELUGU || text.any { it.code in 0x0C00..0x0C7F } -> teluguToIpa(text)
            language == DubLanguage.HINDI || text.any { it.code in 0x0900..0x097F } -> devanagariToIpa(text)
            else -> text.lowercase()
        }

        val padId = map["_"]?.firstOrNull() ?: 0L
        val out = ArrayList<Long>(ipa.length * 2 + 4)
        map["^"]?.let { out.addAll(it) }
        out.add(padId)

        for (ch in ipa) {
            val key = ch.toString()
            val mapped = map[key] ?: map[key.lowercase()]
            if (mapped != null) {
                out.addAll(mapped)
                out.add(padId)
            } else if (ch == ' ') {
                map[" "]?.let {
                    out.addAll(it)
                    out.add(padId)
                }
            }
        }
        map["$"]?.let { out.addAll(it) }
        return out.toLongArray()
    }

    // Lightweight rule-based Telugu Grapheme-to-IPA converter aligned with espeak-ng Telugu symbols.
    private fun teluguToIpa(text: String): String {
        val sb = StringBuilder(text.length * 2)
        val len = text.length
        var i = 0
        while (i < len) {
            val ch = text[i]
            val cons = TELUGU_CONSONANTS[ch]
            if (cons != null) {
                sb.append(cons)
                val next = text.getOrNull(i + 1)
                val matra = next?.let { TELUGU_MATRAS[it] }
                when {
                    next == '\u0C4D' -> i++ // Virama suppresses inherent vowel
                    matra != null -> {
                        sb.append(matra)
                        i++
                    }
                    else -> sb.append('a') // Inherent Telugu vowel
                }
            } else {
                sb.append(TELUGU_VOWELS[ch] ?: TELUGU_MATRAS[ch] ?: ch)
            }
            i++
        }
        return sb.toString()
    }

    // Lightweight rule-based Devanagari (Hindi) Grapheme-to-IPA converter.
    private fun devanagariToIpa(text: String): String {
        val sb = StringBuilder(text.length * 2)
        val len = text.length
        var i = 0
        while (i < len) {
            val ch = text[i]
            val cons = HINDI_CONSONANTS[ch]
            if (cons != null) {
                sb.append(cons)
                val next = text.getOrNull(i + 1)
                val matra = next?.let { HINDI_MATRAS[it] }
                when {
                    next == '\u094D' -> i++
                    matra != null -> {
                        sb.append(matra)
                        i++
                    }
                    i + 1 < len && text[i + 1] != ' ' -> sb.append('a')
                }
            } else {
                sb.append(HINDI_VOWELS[ch] ?: HINDI_MATRAS[ch] ?: ch)
            }
            i++
        }
        return sb.toString()
    }

    private fun flattenAudioOutput(raw: Any): FloatArray {
        val buf = ArrayList<Float>(16_384)
        fun collect(node: Any?) {
            when (node) {
                is FloatArray -> for (v in node) buf.add(v)
                is Array<*> -> for (item in node) collect(item)
            }
        }
        collect(raw)
        return buf.toFloatArray()
    }

    private fun normalizeAndResample(
        src: FloatArray,
        srcRate: Int,
        dstRate: Int
    ): FloatArray {
        var peak = 0.001f
        for (v in src) {
            val a = kotlin.math.abs(v)
            if (a > peak) peak = a
        }
        val gain = if (peak > 1.0f) 0.92f / peak else 1.0f
        if (srcRate == dstRate) {
            return if (gain == 1.0f) src else FloatArray(src.size) { src[it] * gain }
        }
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = (src.size / ratio).toInt().coerceAtLeast(1)
        return FloatArray(outLen) { i ->
            val pos = i * ratio
            val i0 = pos.toInt().coerceIn(0, src.lastIndex)
            val i1 = (i0 + 1).coerceIn(0, src.lastIndex)
            val frac = (pos - i0).toFloat()
            (src[i0] * (1f - frac) + src[i1] * frac) * gain
        }
    }

    companion object {
        private val TELUGU_VOWELS = mapOf(
            'అ' to "a", 'ఆ' to "aː", 'ఇ' to "i", 'ఈ' to "iː",
            'ఉ' to "u", 'ఊ' to "uː", 'ఋ' to "ru", 'ఎ' to "e",
            'ఏ' to "eː", 'ఐ' to "aj", 'ఒ' to "o", 'ఓ' to "oː",
            'ఔ' to "aw", 'ం' to "m", 'ః' to "h"
        )
        private val TELUGU_MATRAS = mapOf(
            '\u0C3E' to "aː", '\u0C3F' to "i", '\u0C40' to "iː",
            '\u0C41' to "u", '\u0C42' to "uː", '\u0C43' to "ru",
            '\u0C46' to "e", '\u0C47' to "eː", '\u0C48' to "aj",
            '\u0C4A' to "o", '\u0C4B' to "oː", '\u0C4C' to "aw",
            '\u0C02' to "n", '\u0C03' to "h"
        )
        private val TELUGU_CONSONANTS = mapOf(
            'క' to "k", 'ఖ' to "kʰ", 'గ' to "ɡ", 'ఘ' to "ɡʰ", 'ఙ' to "ŋ",
            'చ' to "tʃ", 'ఛ' to "tʃʰ", 'జ' to "dʒ", 'ఝ' to "dʒʰ", 'ఞ' to "ɲ",
            'ట' to "ʈ", 'ఠ' to "ʈʰ", 'డ' to "ɖ", 'ఢ' to "ɖʰ", 'ణ' to "ɳ",
            'త' to "t", 'థ' to "tʰ", 'ద' to "d", 'ధ' to "dʰ", 'న' to "n",
            'ప' to "p", 'ఫ' to "pʰ", 'బ' to "b", 'భ' to "bʰ", 'మ' to "m",
            'య' to "j", 'ర' to "r", 'ల' to "l", 'వ' to "ʋ",
            'శ' to "ʃ", 'ష' to "ʂ", 'స' to "s", 'హ' to "h", 'ళ' to "ɭ", 'ఱ' to "r"
        )

        private val HINDI_VOWELS = mapOf(
            'अ' to "a", 'आ' to "aː", 'इ' to "i", 'ई' to "iː",
            'उ' to "u", 'ऊ' to "uː", 'ए' to "eː", 'ऐ' to "ɛː",
            'ओ' to "oː", 'औ' to "ɔː", 'ं' to "n", 'ः' to "h"
        )
        private val HINDI_MATRAS = mapOf(
            '\u093E' to "aː", '\u093F' to "i", '\u0940' to "iː",
            '\u0941' to "u", '\u0942' to "uː", '\u0947' to "eː",
            '\u0948' to "ɛː", '\u094B' to "oː", '\u094C' to "ɔː",
            '\u0902' to "n", '\u0903' to "h"
        )
        private val HINDI_CONSONANTS = mapOf(
            'क' to "k", 'ख' to "kʰ", 'ग' to "ɡ", 'घ' to "ɡʰ", 'ङ' to "ŋ",
            'च' to "tʃ", 'छ' to "tʃʰ", 'ज' to "dʒ", 'झ' to "dʒʰ",
            'ट' to "ʈ", 'ठ' to "ʈʰ", 'ड' to "ɖ", 'ढ' to "ɖʰ", 'ण' to "ɳ",
            'त' to "t", 'थ' to "tʰ", 'द' to "d", 'ध' to "dʰ", 'न' to "n",
            'प' to "p", 'फ' to "pʰ", 'ब' to "b", 'भ' to "bʰ", 'म' to "m",
            'य' to "j", 'र' to "r", 'ल' to "l", 'व' to "ʋ",
            'श' to "ʃ", 'ष' to "ʂ", 'स' to "s", 'ह' to "h"
        )
    }
}
