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
        val src = OfflineTranslateCatalog.resolveMlKitCode(sourceCodeOrName)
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
                val outText = if (shouldSkipPlaceholder || src == dst) {
                    seg.dubbedText.ifBlank { raw }
                } else {
                    suspendCancellableCoroutine<String> { cont ->
                        translator.translate(raw)
                            .addOnSuccessListener { out -> if (cont.isActive) cont.resume(out) }
                            .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
                    }
                }
                updated.add(seg.copy(dubbedText = outText))
                onProgress(idx + 1, segments.size)
            }
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { translator.close() }
        }
    }
}
