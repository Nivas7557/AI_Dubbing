// File: OfflineTranslatorService.kt
// Purpose: Real zero-cost on-device offline translation engine powered by Google ML Kit Translate.
// Manages ~30 MB per-language offline packs (English, Telugu, Hindi, Tamil, Kannada, Spanish, etc.)
// and translates dialogue cues 100% offline with zero API keys, zero App Check, and zero quota.
package com.example.audio

import com.example.data.local.DialogueSegmentEntity
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OfflineTranslatePack(
    val isoCode: String,
    val displayName: String,
    val nativeLabel: String,
    val approxSizeMb: Int = 30
)

object OfflineTranslateCatalog {
    // Verified ML Kit Translate languages commonly used for dubbing (resolved safely via fromLanguageTag).
    val packs: List<OfflineTranslatePack> = listOf(
        OfflineTranslatePack("en", "English", "English", 30),
        OfflineTranslatePack("te", "Telugu", "తెలుగు", 30),
        OfflineTranslatePack("hi", "Hindi", "हिन्दी", 30),
        OfflineTranslatePack("ta", "Tamil", "தமிழ்", 30),
        OfflineTranslatePack("kn", "Kannada", "ಕನ್ನಡ", 30),
        OfflineTranslatePack("es", "Spanish", "Español", 30),
        OfflineTranslatePack("fr", "French", "Français", 30),
        OfflineTranslatePack("ja", "Japanese", "日本語", 30)
    )

    fun resolveMlKitCode(rawCodeOrName: String): String? {
        val clean = rawCodeOrName.trim().lowercase()
        val mapped = when {
            clean == "auto" || clean == "auto-detect" || clean.isBlank() -> "en"
            clean.startsWith("english") || clean.startsWith("en") -> "en"
            clean.startsWith("telugu") || clean.startsWith("te") -> "te"
            clean.startsWith("hindi") || clean.startsWith("hi") -> "hi"
            clean.startsWith("tamil") || clean.startsWith("ta") -> "ta"
            clean.startsWith("kannada") || clean.startsWith("kn") -> "kn"
            clean.startsWith("spanish") || clean.startsWith("es") -> "es"
            clean.startsWith("french") || clean.startsWith("fr") -> "fr"
            clean.startsWith("japanese") || clean.startsWith("ja") -> "ja"
            else -> clean.substringBefore('-').substringBefore('_')
        }
        return TranslateLanguage.fromLanguageTag(mapped)
    }

    fun isSupported(isoCode: String): Boolean = resolveMlKitCode(isoCode) != null
}

class OfflineTranslatorService {
    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }

    private val _downloadedLangCodes = MutableStateFlow<Set<String>>(emptySet())
    val downloadedLangCodes: StateFlow<Set<String>> = _downloadedLangCodes.asStateFlow()

    private val _downloadingLangCodes = MutableStateFlow<Set<String>>(emptySet())
    val downloadingLangCodes: StateFlow<Set<String>> = _downloadingLangCodes.asStateFlow()

    suspend fun refreshDownloadedModels(): Set<String> = withContext(Dispatchers.IO) {
        val result = runCatching {
            suspendCancellableCoroutine<Set<String>> { cont ->
                modelManager.getDownloadedModels(TranslateRemoteModel::class.java)
                    .addOnSuccessListener { models ->
                        val codes = models.mapNotNull { it.language }.toSet()
                        if (cont.isActive) cont.resume(codes)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }
        }.getOrDefault(emptySet())
        _downloadedLangCodes.value = result
        result
    }

    suspend fun downloadLanguagePack(rawCode: String): Result<String> = withContext(Dispatchers.IO) {
        val mlCode = OfflineTranslateCatalog.resolveMlKitCode(rawCode)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Language '$rawCode' is not yet supported by ML Kit offline translation.")
            )
        _downloadingLangCodes.update { it + mlCode }
        try {
            val model = TranslateRemoteModel.Builder(mlCode).build()
            val conditions = DownloadConditions.Builder().build()
            suspendCancellableCoroutine<Unit> { cont ->
                modelManager.download(model, conditions)
                    .addOnSuccessListener {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }
            refreshDownloadedModels()
            Result.success(mlCode)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _downloadingLangCodes.update { it - mlCode }
        }
    }

    suspend fun deleteLanguagePack(rawCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        val mlCode = OfflineTranslateCatalog.resolveMlKitCode(rawCode)
            ?: return@withContext Result.success(Unit)
        try {
            val model = TranslateRemoteModel.Builder(mlCode).build()
            suspendCancellableCoroutine<Unit> { cont ->
                modelManager.deleteDownloadedModel(model)
                    .addOnSuccessListener {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }
            refreshDownloadedModels()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun translateText(
        text: String,
        sourceCodeOrName: String,
        targetCodeOrName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isBlank()) return@withContext Result.success("")
        val src = OfflineTranslateCatalog.resolveMlKitCode(sourceCodeOrName)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Source language '$sourceCodeOrName' isn't supported offline yet.")
            )
        val dst = OfflineTranslateCatalog.resolveMlKitCode(targetCodeOrName)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Target language '$targetCodeOrName' isn't supported by ML Kit offline translation.")
            )
        if (src == dst) return@withContext Result.success(clean)

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(src)
            .setTargetLanguage(dst)
            .build()
        val translator = Translation.getClient(options)
        try {
            _downloadingLangCodes.update { it + src + dst }
            val conditions = DownloadConditions.Builder().build()
            suspendCancellableCoroutine<Unit> { cont ->
                translator.downloadModelIfNeeded(conditions)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(Unit) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
            refreshDownloadedModels()
            val translated = suspendCancellableCoroutine<String> { cont ->
                translator.translate(clean)
                    .addOnSuccessListener { out -> if (cont.isActive) cont.resume(out) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
            Result.success(translated)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _downloadingLangCodes.update { it - src - dst }
            runCatching { translator.close() }
        }
    }

    suspend fun translateSegmentsOffline(
        segments: List<DialogueSegmentEntity>,
        sourceCodeOrName: String,
        targetCodeOrName: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<List<DialogueSegmentEntity>> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext Result.success(emptyList())
        val rawSrc = sourceCodeOrName.trim().lowercase()
        val isAutoSource = rawSrc.isBlank() || rawSrc == "auto" || rawSrc == "auto-detect"
        val inferredSrc = if (isAutoSource) {
            detectDominantScriptCode(segments.map { it.originalText })
        } else {
            null
        }
        val src = OfflineTranslateCatalog.resolveMlKitCode(inferredSrc ?: sourceCodeOrName)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Source language '$sourceCodeOrName' isn't supported offline yet.")
            )
        val dst = OfflineTranslateCatalog.resolveMlKitCode(targetCodeOrName)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Target language '$targetCodeOrName' isn't supported by ML Kit offline translation (Malayalam not yet in ML Kit).")
            )

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(src)
            .setTargetLanguage(dst)
            .build()
        val translator = Translation.getClient(options)
        try {
            _downloadingLangCodes.update { it + src + dst }
            val conditions = DownloadConditions.Builder().build()
            suspendCancellableCoroutine<Unit> { cont ->
                translator.downloadModelIfNeeded(conditions)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(Unit) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
            refreshDownloadedModels()

            val updated = ArrayList<DialogueSegmentEntity>(segments.size)
            segments.forEachIndexed { idx, seg ->
                val raw = seg.originalText.trim()
                val shouldSkipPlaceholder = raw.isBlank() ||
                    raw.startsWith("Speech burst #", ignoreCase = true) ||
                    raw.startsWith("Full clip cue", ignoreCase = true)
                val outText = if (shouldSkipPlaceholder) {
                    seg.dubbedText.ifBlank { raw }
                } else {
                    val cleanedInput = normalizeForTranslation(raw)
                    if (cleanedInput.isBlank()) {
                        seg.dubbedText.ifBlank { raw }
                    } else if (src == dst) {
                        cleanedInput
                    } else {
                        translatePreservingSentences(translator, cleanedInput)
                    }
                }
                val finalDubbed = polishTranslatedOutput(outText, raw)
                val recalculatedSyllables = estimateSpokenSyllables(finalDubbed).coerceAtLeast(1)
                updated.add(
                    seg.copy(
                        dubbedText = finalDubbed,
                        syllableCount = if (shouldSkipPlaceholder) seg.syllableCount else recalculatedSyllables
                    )
                )
                onProgress(idx + 1, segments.size)
            }
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _downloadingLangCodes.update { it - src - dst }
            runCatching { translator.close() }
        }
    }

    private suspend fun translatePreservingSentences(
        translator: com.google.mlkit.nl.translate.Translator,
        input: String
    ): String {
        val parts = input
            .split(Regex("(?<=[.!?।])\\s+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (parts.size <= 1) {
            return suspendCancellableCoroutine { cont ->
                translator.translate(input)
                    .addOnSuccessListener { out -> if (cont.isActive) cont.resume(out) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
        }
        val translatedParts = ArrayList<String>(parts.size)
        for (part in parts) {
            val out = suspendCancellableCoroutine<String> { cont ->
                translator.translate(part)
                    .addOnSuccessListener { res -> if (cont.isActive) cont.resume(res) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
            if (out.isNotBlank()) translatedParts.add(out.trim())
        }
        return translatedParts.joinToString(" ")
    }

    private fun normalizeForTranslation(raw: String): String {
        return raw
            .replace(Regex("\\[[^\\]]{1,24}\\]"), " ")
            .replace(Regex("\\([^)]{1,24}\\)"), " ")
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('“', '"')
            .replace('”', '"')
            .replace("…", "...")
            .replace(Regex("\\.{4,}"), "...")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun polishTranslatedOutput(output: String, originalRaw: String): String {
        val cleaned = output
            .replace(Regex("\\s+([,.!?;:])"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return originalRaw.trim()
        val origTrim = originalRaw.trim()
        val endsWithPunctuation = cleaned.last() in listOf('.', '!', '?', '।', '…')
        return if (!endsWithPunctuation && origTrim.isNotEmpty()) {
            when (origTrim.last()) {
                '?' -> "$cleaned?"
                '!' -> "$cleaned!"
                else -> cleaned
            }
        } else {
            cleaned
        }
    }

    private fun detectDominantScriptCode(lines: List<String>): String? {
        var te = 0
        var hi = 0
        var ta = 0
        var kn = 0
        var ja = 0
        var latin = 0
        lines.forEach { line ->
            line.forEach { ch ->
                val code = ch.code
                when (code) {
                    in 0x0C00..0x0C7F -> te++
                    in 0x0900..0x097F -> hi++
                    in 0x0B80..0x0BFF -> ta++
                    in 0x0C80..0x0CFF -> kn++
                    in 0x3040..0x30FF -> ja++
                    in 0x0041..0x005A, in 0x0061..0x007A -> latin++
                }
            }
        }
        val best = listOf("te" to te, "hi" to hi, "ta" to ta, "kn" to kn, "ja" to ja, "en" to latin)
            .maxByOrNull { it.second }
        return best?.takeIf { it.second > 0 }?.first
    }

    private fun estimateSpokenSyllables(text: String): Int {
        val clean = text.trim()
        if (clean.isBlank()) return 1
        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        var total = 0
        for (word in words) {
            val hasNonLatin = word.any { it.code > 0x024F }
            total += if (hasNonLatin) {
                (word.length / 2).coerceAtLeast(2)
            } else {
                val vowelGroups = Regex("[aeiouyAEIOUY]+").findAll(word).count()
                vowelGroups.coerceAtLeast(1)
            }
        }
        return total.coerceAtLeast(1)
    }
}
