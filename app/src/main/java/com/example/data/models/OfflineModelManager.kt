// File: OfflineModelManager.kt
// Purpose: Manages one-time downloads, local file imports, disk storage tracking, deletion,
// and active selection for built-in minor offline TTS, open-source HuggingFace Piper ONNX
// models, and user-provided custom AI engine files inside app-private storage.
package com.example.data.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// Identifies the runtime type of an offline/downloadable voice model entry.
enum class OfflineModelKind(val badge: String) {
    BUILT_IN_MINOR("BUILT-IN"),
    OPEN_SOURCE_ONNX("OPENSOURCE"),
    CUSTOM_ENGINE("CUSTOM")
}

// Categorizes offline AI engines across the 3 dubbing pipeline stages.
enum class OfflineModelStage(val label: String, val badge: String) {
    STT_BRAIN("Audio -> Text (STT Brain)", "STT BRAIN"),
    TRANSLATE_BRAIN("Translate Brain", "TRANSLATE"),
    TTS_VOICE("Text -> Audio (Voice Pack)", "TTS VOICE")
}

// Metadata for a single catalog or user-added offline AI brain / voice model.
data class OfflineModelSpec(
    val id: String,
    val name: String,
    val languageLabel: String,
    val genderLabel: String,
    val description: String,
    val approxSizeMb: Float,
    val primaryUrl: String,
    val configUrl: String? = null,
    val fileName: String,
    val configFileName: String? = null,
    val kind: OfflineModelKind,
    val license: String,
    val stage: OfflineModelStage = OfflineModelStage.TTS_VOICE,
    val tierLabel: String = "Balanced",
    val runtimeStatus: String = "LIVE"
)

// Download lifecycle state exposed per model ID to MainSettingsScreen.
sealed interface ModelDownloadState {
    data object NotInstalled : ModelDownloadState
    data object BuiltInReady : ModelDownloadState
    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int,
        val speedLabel: String
    ) : ModelDownloadState
    data class Paused(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int
    ) : ModelDownloadState
    data class Installed(
        val filePath: String,
        val sizeBytes: Long,
        val installedAtMs: Long
    ) : ModelDownloadState
    data class Failed(val errorMessage: String) : ModelDownloadState
}

// Snapshot of the entire offline model manager state.
data class OfflineModelsUiState(
    val catalog: List<OfflineModelSpec> = OfflineModelCatalog.entries,
    val customModels: List<OfflineModelSpec> = emptyList(),
    val states: Map<String, ModelDownloadState> = emptyMap(),
    val activeModelId: String = OfflineModelCatalog.BUILT_IN_MINOR_ID,
    val totalDiskBytes: Long = 0L
)

// Curated verified public HuggingFace Piper ONNX voice models + built-in minor offline engine.
object OfflineModelCatalog {
    const val BUILT_IN_MINOR_ID = "builtin_minor_offline_tts"

    val entries: List<OfflineModelSpec> = listOf(
        OfflineModelSpec(
            id = BUILT_IN_MINOR_ID,
            name = "VoxDub Minor Offline Engine",
            languageLabel = "Multi (te/hi/en+)",
            genderLabel = "Auto",
            description = "Zero-download minor offline engine (Android Neural TTS + VoxDub Continuous DSP Modulator). Works with 0 internet & 0 quota!",
            approxSizeMb = 0f,
            primaryUrl = "",
            fileName = "",
            kind = OfflineModelKind.BUILT_IN_MINOR,
            license = "Built-in",
            stage = OfflineModelStage.TTS_VOICE,
            tierLabel = "Built-In",
            runtimeStatus = "LIVE"
        ),
        // --- Stage 1: Open-Source STT Brains (Audio -> Text) by size tier ---
        OfflineModelSpec(
            id = "whisper_tiny_onnx",
            name = "Whisper Tiny (Quantized ONNX)",
            languageLabel = "99 Languages (incl. te/hi)",
            genderLabel = "Encoder",
            description = "Basic ultra-light speech recognition encoder (~39 MB, int8). Pre-stage offline for whisper.cpp / sherpa-onnx companion runtimes or local archive.",
            approxSizeMb = 39.0f,
            primaryUrl = "https://huggingface.co/Xenova/whisper-tiny/resolve/main/onnx/encoder_model_quantized.onnx",
            fileName = "whisper-tiny-encoder-int8.onnx",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT",
            stage = OfflineModelStage.STT_BRAIN,
            tierLabel = "Basic",
            runtimeStatus = "COMPANION"
        ),
        OfflineModelSpec(
            id = "whisper_base_onnx",
            name = "Whisper Base (Quantized ONNX)",
            languageLabel = "99 Languages (incl. te/hi)",
            genderLabel = "Encoder",
            description = "Balanced speech recognition encoder (~142 MB) with stronger Indian accent & noise handling. Stored offline for native/companion STT runtimes.",
            approxSizeMb = 142.0f,
            primaryUrl = "https://huggingface.co/Xenova/whisper-base/resolve/main/onnx/encoder_model_quantized.onnx",
            fileName = "whisper-base-encoder-int8.onnx",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT",
            stage = OfflineModelStage.STT_BRAIN,
            tierLabel = "Balanced",
            runtimeStatus = "COMPANION"
        ),
        OfflineModelSpec(
            id = "whisper_small_onnx",
            name = "Whisper Small (Quantized ONNX)",
            languageLabel = "99 Languages (incl. te/hi)",
            genderLabel = "Encoder",
            description = "Advanced higher-accuracy speech encoder (~464 MB) for fast dialogue & regional Telugu/Hindi phrasing. Pre-download for companion STT / PC GPU.",
            approxSizeMb = 464.0f,
            primaryUrl = "https://huggingface.co/Xenova/whisper-small/resolve/main/onnx/encoder_model_quantized.onnx",
            fileName = "whisper-small-encoder-int8.onnx",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT",
            stage = OfflineModelStage.STT_BRAIN,
            tierLabel = "Advanced",
            runtimeStatus = "COMPANION"
        ),
        // --- Stage 2: Open-Source Translation Brains (Text -> Target Lang) ---
        OfflineModelSpec(
            id = "nllb_200_600m_onnx",
            name = "NLLB-200 Distilled 600M (ONNX int8)",
            languageLabel = "200 Languages (incl. te/ml)",
            genderLabel = "Encoder",
            description = "Advanced Meta open-source multilingual translation brain (~615 MB int8 encoder). Pre-stage offline alongside LIVE ML Kit Translate packs above.",
            approxSizeMb = 615.0f,
            primaryUrl = "https://huggingface.co/Xenova/nllb-200-distilled-600M/resolve/main/onnx/encoder_model_quantized.onnx",
            fileName = "nllb-200-600m-encoder-int8.onnx",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "CC-BY-NC",
            stage = OfflineModelStage.TRANSLATE_BRAIN,
            tierLabel = "Advanced",
            runtimeStatus = "COMPANION"
        ),
        // --- Stage 3: Neural TTS Voice Packs (Text -> Audio) LIVE via embedded ONNX Runtime ---
        OfflineModelSpec(
            id = "piper_te_maya_medium",
            name = "Piper Telugu • Maya",
            languageLabel = "Telugu (te_IN)",
            genderLabel = "Female",
            description = "Compact MIT-licensed neural Telugu voice ONNX model from HuggingFace rhasspy/piper-voices. Runs live offline on-device.",
            approxSizeMb = 31.7f,
            primaryUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/maya/medium/te_IN-maya-medium.onnx",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/maya/medium/te_IN-maya-medium.onnx.json",
            fileName = "te_IN-maya-medium.onnx",
            configFileName = "te_IN-maya-medium.onnx.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT / CC",
            stage = OfflineModelStage.TTS_VOICE,
            tierLabel = "Basic",
            runtimeStatus = "LIVE"
        ),
        OfflineModelSpec(
            id = "piper_te_padmavathi_medium",
            name = "Piper Telugu • Padmavathi",
            languageLabel = "Telugu (te_IN)",
            genderLabel = "Female",
            description = "Expressive studio-grade Telugu female ONNX model (rhasspy/piper-voices). Ideal for clean offline Telugu narration.",
            approxSizeMb = 63.5f,
            primaryUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/padmavathi/medium/te_IN-padmavathi-medium.onnx",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/padmavathi/medium/te_IN-padmavathi-medium.onnx.json",
            fileName = "te_IN-padmavathi-medium.onnx",
            configFileName = "te_IN-padmavathi-medium.onnx.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT / CC",
            stage = OfflineModelStage.TTS_VOICE,
            tierLabel = "Balanced",
            runtimeStatus = "LIVE"
        ),
        OfflineModelSpec(
            id = "piper_te_venkatesh_medium",
            name = "Piper Telugu • Venkatesh",
            languageLabel = "Telugu (te_IN)",
            genderLabel = "Male",
            description = "Natural Telugu male voice ONNX model (rhasspy/piper-voices) for hero/narrator dialogue lines.",
            approxSizeMb = 63.0f,
            primaryUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/venkatesh/medium/te_IN-venkatesh-medium.onnx",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/venkatesh/medium/te_IN-venkatesh-medium.onnx.json",
            fileName = "te_IN-venkatesh-medium.onnx",
            configFileName = "te_IN-venkatesh-medium.onnx.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT / CC",
            stage = OfflineModelStage.TTS_VOICE,
            tierLabel = "Balanced",
            runtimeStatus = "LIVE"
        ),
        OfflineModelSpec(
            id = "piper_hi_rohan_medium",
            name = "Piper Hindi • Rohan",
            languageLabel = "Hindi (hi_IN)",
            genderLabel = "Male",
            description = "IITM IndicTTS-trained Hindi male ONNX voice (rhasspy/piper-voices). One-time download with no API limits.",
            approxSizeMb = 63.0f,
            primaryUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/hi/hi_IN/rohan/medium/hi_IN-rohan-medium.onnx",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/hi/hi_IN/rohan/medium/hi_IN-rohan-medium.onnx.json",
            fileName = "hi_IN-rohan-medium.onnx",
            configFileName = "hi_IN-rohan-medium.onnx.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT / CC",
            stage = OfflineModelStage.TTS_VOICE,
            tierLabel = "Balanced",
            runtimeStatus = "LIVE"
        ),
        OfflineModelSpec(
            id = "piper_en_lessac_medium",
            name = "Piper English • Lessac",
            languageLabel = "English (en_US)",
            genderLabel = "Female",
            description = "Popular clear American English neural ONNX voice (rhasspy/piper-voices) with zero usage caps.",
            approxSizeMb = 63.2f,
            primaryUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/lessac/medium/en_US-lessac-medium.onnx",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/lessac/medium/en_US-lessac-medium.onnx.json",
            fileName = "en_US-lessac-medium.onnx",
            configFileName = "en_US-lessac-medium.onnx.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT / CC",
            stage = OfflineModelStage.TTS_VOICE,
            tierLabel = "Balanced",
            runtimeStatus = "LIVE"
        )
    )
}

// Handles streaming HTTPS downloads, cancellation, custom imports, and local manifest persistence.
class OfflineModelManager(private val context: Context) {

    private val modelsRoot = File(context.filesDir, "models").apply { mkdirs() }
    private val customRegistryFile = File(modelsRoot, "custom_registry.json")

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()

    private val _uiState = MutableStateFlow(OfflineModelsUiState())
    val uiState: StateFlow<OfflineModelsUiState> = _uiState.asStateFlow()

    init {
        refreshInventory()
    }

    // Re-scans app-private model directories, paused partial downloads, and custom registry metadata.
    fun refreshInventory(preferredActiveId: String? = null) {
        val customList = loadCustomRegistry()
        val allSpecs = OfflineModelCatalog.entries + customList
        val stateMap = mutableMapOf<String, ModelDownloadState>()
        var totalBytes = 0L

        allSpecs.forEach { spec ->
            if (spec.kind == OfflineModelKind.BUILT_IN_MINOR) {
                stateMap[spec.id] = ModelDownloadState.BuiltInReady
            } else {
                val existing = activeJobs[spec.id]
                val current = _uiState.value.states[spec.id]
                val dir = modelDir(spec.id)
                val modelFile = File(dir, spec.fileName)
                val partFile = File(dir, "download.part")
                val metaFile = File(dir, "download.meta")

                if (existing?.isActive == true && current is ModelDownloadState.Downloading) {
                    stateMap[spec.id] = current
                } else if (modelFile.exists() && modelFile.length() > 1024L) {
                    val dirBytes = directorySize(dir)
                    totalBytes += dirBytes
                    stateMap[spec.id] = ModelDownloadState.Installed(
                        filePath = modelFile.absolutePath,
                        sizeBytes = dirBytes,
                        installedAtMs = modelFile.lastModified()
                    )
                } else if (partFile.exists() && partFile.length() > 0L) {
                    val partBytes = partFile.length()
                    val fallbackTotal = (spec.approxSizeMb * 1024f * 1024f).toLong().coerceAtLeast(partBytes)
                    val total = runCatching {
                        if (metaFile.exists()) metaFile.readText().trim().toLongOrNull() else null
                    }.getOrNull()?.coerceAtLeast(partBytes) ?: fallbackTotal
                    val pct = if (total > 0L) ((partBytes * 100L) / total).toInt().coerceIn(0, 99) else 0
                    totalBytes += partBytes
                    stateMap[spec.id] = ModelDownloadState.Paused(partBytes, total, pct)
                } else {
                    stateMap[spec.id] = ModelDownloadState.NotInstalled
                }
            }
        }

        val resolvedActive = preferredActiveId
            ?.takeIf { id -> allSpecs.any { it.id == id } }
            ?: _uiState.value.activeModelId.takeIf { id -> allSpecs.any { it.id == id } }
            ?: OfflineModelCatalog.BUILT_IN_MINOR_ID

        _uiState.value = OfflineModelsUiState(
            catalog = OfflineModelCatalog.entries,
            customModels = customList,
            states = stateMap,
            activeModelId = resolvedActive,
            totalDiskBytes = totalBytes
        )
    }

    // Sets the preferred offline model ID in memory (caller also persists to DataStore).
    fun setActiveModel(modelId: String) {
        _uiState.update { it.copy(activeModelId = modelId) }
    }

    // Returns the active downloaded (.onnx, .onnx.json?) file pair when a live TTS/custom ONNX model is selected.
    fun getActiveOnnxFiles(): Pair<File, File?>? {
        val state = _uiState.value
        val activeId = state.activeModelId
        if (activeId == OfflineModelCatalog.BUILT_IN_MINOR_ID) return null
        val spec = (state.catalog + state.customModels).firstOrNull { it.id == activeId } ?: return null
        if (spec.stage != OfflineModelStage.TTS_VOICE && spec.kind != OfflineModelKind.CUSTOM_ENGINE) return null
        val dir = modelDir(spec.id)
        val modelFile = File(dir, spec.fileName)
        if (!modelFile.exists() || modelFile.length() < 10_000L) return null
        if (!modelFile.name.endsWith(".onnx", ignoreCase = true)) return null
        val cfgFile = spec.configFileName?.let { File(dir, it) }?.takeIf { it.exists() && it.length() > 50L }
            ?: File(dir, "${modelFile.name}.json").takeIf { it.exists() && it.length() > 50L }
        return modelFile to cfgFile
    }

    // Returns the human-readable name of the currently active offline model/engine.
    fun getActiveModelDisplayName(): String {
        val state = _uiState.value
        return (state.catalog + state.customModels)
            .firstOrNull { it.id == state.activeModelId }
            ?.name ?: "VoxDub Minor Offline Engine"
    }

    // Tracks a coroutine Job for a model so the user can pause or cancel an in-flight download cleanly.
    fun trackJob(modelId: String, job: Job) {
        activeJobs[modelId]?.cancel()
        activeJobs[modelId] = job
        job.invokeOnCompletion { activeJobs.remove(modelId, job) }
    }

    // Pauses an active download while preserving partial bytes on disk for HTTP Range resume.
    fun pauseDownload(modelId: String) {
        pausedIds.add(modelId)
        val current = _uiState.value.states[modelId]
        val partFile = File(modelDir(modelId), "download.part")
        val metaFile = File(modelDir(modelId), "download.meta")
        activeCalls.remove(modelId)?.cancel()
        activeJobs.remove(modelId)?.cancel()

        val bytes = when {
            partFile.exists() && partFile.length() > 0L -> partFile.length()
            current is ModelDownloadState.Downloading -> current.bytesDownloaded
            else -> 0L
        }
        val total = when {
            metaFile.exists() -> metaFile.readText().trim().toLongOrNull() ?: bytes
            current is ModelDownloadState.Downloading -> current.totalBytes.coerceAtLeast(bytes)
            else -> bytes
        }
        val pct = if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 99) else 0
        setModelState(modelId, ModelDownloadState.Paused(bytes, total, pct))
    }

    // Cancels any running or paused download for the given model ID and deletes partial files.
    fun cancelDownload(modelId: String) {
        pausedIds.remove(modelId)
        activeCalls.remove(modelId)?.cancel()
        activeJobs.remove(modelId)?.cancel()
        val dir = modelDir(modelId)
        runCatching { File(dir, "download.part").delete() }
        runCatching { File(dir, "download.meta").delete() }
        setModelState(modelId, ModelDownloadState.NotInstalled)
        refreshInventory()
    }

    // Streams or resumes an open-source/custom model (ONNX + optional JSON config) into app-private storage.
    suspend fun downloadCatalogModel(spec: OfflineModelSpec): Result<File> = withContext(Dispatchers.IO) {
        if (spec.kind == OfflineModelKind.BUILT_IN_MINOR) {
            return@withContext Result.success(modelsRoot)
        }
        pausedIds.remove(spec.id)
        currentCoroutineContext()[Job]?.let { job -> activeJobs[spec.id] = job }
        try {
            val dir = modelDir(spec.id).apply { mkdirs() }
            val targetFile = File(dir, spec.fileName)
            val fallbackTotal = (spec.approxSizeMb * 1024f * 1024f).toLong().coerceAtLeast(1L)

            streamUrlToFile(
                modelId = spec.id,
                url = spec.primaryUrl,
                destFile = targetFile,
                estimatedBytes = fallbackTotal
            )

            if (!spec.configUrl.isNullOrBlank() && !spec.configFileName.isNullOrBlank()) {
                val cfgFile = File(dir, spec.configFileName)
                runCatching {
                    downloadSmallFile(spec.configUrl, cfgFile)
                }
            }

            refreshInventory()
            Result.success(targetFile)
        } catch (e: CancellationException) {
            if (!pausedIds.remove(spec.id)) {
                val partFile = File(modelDir(spec.id), "download.part")
                if (!partFile.exists()) {
                    setModelState(spec.id, ModelDownloadState.NotInstalled)
                }
            }
            throw e
        } catch (e: Exception) {
            if (pausedIds.remove(spec.id)) {
                val partFile = File(modelDir(spec.id), "download.part")
                val metaFile = File(modelDir(spec.id), "download.meta")
                val bytes = if (partFile.exists()) partFile.length() else 0L
                val total = runCatching { metaFile.readText().trim().toLongOrNull() }.getOrNull() ?: bytes
                val pct = if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 99) else 0
                setModelState(spec.id, ModelDownloadState.Paused(bytes, total, pct))
                return@withContext Result.failure(CancellationException("Paused"))
            }
            setModelState(
                spec.id,
                ModelDownloadState.Failed(e.localizedMessage ?: "Download failed. Check internet & retry.")
            )
            Result.failure(e)
        } finally {
            activeCalls.remove(spec.id)
        }
    }

    // Downloads a user-provided custom AI engine URL one time and registers it permanently.
    suspend fun downloadCustomEngine(name: String, rawUrl: String): Result<OfflineModelSpec> = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://", ignoreCase = true)) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid HTTPS model download URL."))
        }
        val safeFile = sanitizeFileName(
            cleanUrl.substringBefore('?').substringAfterLast('/').ifBlank { "custom_engine.bin" }
        )
        val modelId = "custom_${System.currentTimeMillis()}"
        val displayName = name.trim().ifBlank { safeFile.substringBeforeLast('.') }
        val spec = OfflineModelSpec(
            id = modelId,
            name = displayName,
            languageLabel = "Custom Engine",
            genderLabel = "User",
            description = cleanUrl,
            approxSizeMb = 0f,
            primaryUrl = cleanUrl,
            fileName = safeFile,
            kind = OfflineModelKind.CUSTOM_ENGINE,
            license = "User URL"
        )
        currentCoroutineContext()[Job]?.let { job -> activeJobs[modelId] = job }
        try {
            saveCustomSpec(spec)
            refreshInventory()
            val destFile = File(modelDir(modelId).apply { mkdirs() }, safeFile)
            streamUrlToFile(
                modelId = modelId,
                url = cleanUrl,
                destFile = destFile,
                estimatedBytes = 0L
            )
            refreshInventory(preferredActiveId = modelId)
            Result.success(spec)
        } catch (e: CancellationException) {
            if (!pausedIds.remove(modelId)) {
                deleteModel(modelId)
            }
            throw e
        } catch (e: Exception) {
            if (pausedIds.remove(modelId)) {
                val partFile = File(modelDir(modelId), "download.part")
                val bytes = if (partFile.exists()) partFile.length() else 0L
                setModelState(modelId, ModelDownloadState.Paused(bytes, bytes, 0))
                return@withContext Result.failure(CancellationException("Paused"))
            }
            setModelState(
                modelId,
                ModelDownloadState.Failed(e.localizedMessage ?: "Custom engine download failed.")
            )
            Result.failure(e)
        } finally {
            activeCalls.remove(modelId)
        }
    }

    // Imports a local model file selected via Android's zero-permission OpenDocument picker.
    suspend fun importLocalCustomModel(uri: Uri): Result<OfflineModelSpec> = withContext(Dispatchers.IO) {
        try {
            val resolvedName = resolveDisplayName(uri) ?: "custom_model_${System.currentTimeMillis()}.onnx"
            val safeFile = sanitizeFileName(resolvedName)
            val modelId = "custom_${System.currentTimeMillis()}"
            val dir = modelDir(modelId).apply { mkdirs() }
            val destFile = File(dir, safeFile)

            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open selected model file."))
            input.use { src ->
                FileOutputStream(destFile).use { dst ->
                    val buffer = ByteArray(16 * 1024)
                    var copied = 0L
                    while (true) {
                        val read = src.read(buffer)
                        if (read <= 0) break
                        dst.write(buffer, 0, read)
                        copied += read
                        setModelState(
                            modelId,
                            ModelDownloadState.Downloading(
                                bytesDownloaded = copied,
                                totalBytes = copied,
                                progressPercent = 50,
                                speedLabel = "Importing..."
                            )
                        )
                    }
                }
            }

            if (destFile.length() < 128L) {
                dir.deleteRecursively()
                return@withContext Result.failure(IllegalStateException("Selected file is empty or too small."))
            }

            val spec = OfflineModelSpec(
                id = modelId,
                name = safeFile.substringBeforeLast('.'),
                languageLabel = "Local File",
                genderLabel = "Custom",
                description = "Imported offline model ($safeFile)",
                approxSizeMb = destFile.length() / (1024f * 1024f),
                primaryUrl = "",
                fileName = safeFile,
                kind = OfflineModelKind.CUSTOM_ENGINE,
                license = "Local Import"
            )
            saveCustomSpec(spec)
            refreshInventory(preferredActiveId = modelId)
            Result.success(spec)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Deletes downloaded files for a model (and removes it from custom registry if custom).
    suspend fun deleteModel(modelId: String) = withContext(Dispatchers.IO) {
        if (modelId == OfflineModelCatalog.BUILT_IN_MINOR_ID) return@withContext
        activeJobs.remove(modelId)?.cancel()
        runCatching { modelDir(modelId).deleteRecursively() }
        removeCustomSpec(modelId)
        val nextActive = if (_uiState.value.activeModelId == modelId) {
            OfflineModelCatalog.BUILT_IN_MINOR_ID
        } else {
            _uiState.value.activeModelId
        }
        refreshInventory(preferredActiveId = nextActive)
    }

    // Streams or resumes a URL into partFile using HTTP Range headers when partial bytes exist.
    private fun streamUrlToFile(
        modelId: String,
        url: String,
        destFile: File,
        estimatedBytes: Long,
        allowFreshRetry: Boolean = true
    ) {
        val dir = destFile.parentFile ?: modelsRoot
        val partFile = File(dir, "download.part")
        val metaFile = File(dir, "download.meta")
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        setModelState(
            modelId,
            ModelDownloadState.Downloading(
                bytesDownloaded = existingBytes,
                totalBytes = estimatedBytes.coerceAtLeast(existingBytes),
                progressPercent = if (estimatedBytes > 0L) ((existingBytes * 100L) / estimatedBytes).toInt().coerceIn(0, 99) else 0,
                speedLabel = if (existingBytes > 0L) "Resuming..." else "Connecting..."
            )
        )

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "VoxDub-Android/1.0")
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = httpClient.newCall(reqBuilder.build())
        activeCalls[modelId] = call
        call.execute().use { resp ->
            if (resp.code == 416 && existingBytes > 0L && allowFreshRetry) {
                runCatching { partFile.delete() }
                return streamUrlToFile(modelId, url, destFile, estimatedBytes, allowFreshRetry = false)
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Server returned HTTP ${resp.code} for model download.")
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body from server.")
            val isPartialAppend = resp.code == 206 && existingBytes > 0L
            val contentLength = if (isPartialAppend) {
                val rangeTotal = resp.header("Content-Range")
                    ?.substringAfterLast('/')
                    ?.toLongOrNull()
                rangeTotal ?: (existingBytes + body.contentLength().coerceAtLeast(0L)).takeIf { it > existingBytes } ?: estimatedBytes
            } else {
                body.contentLength().takeIf { it > 0L } ?: estimatedBytes
            }

            if (contentLength > 0L) {
                runCatching { metaFile.writeText(contentLength.toString()) }
            }

            var downloaded = if (isPartialAppend) existingBytes else 0L
            var lastEmitMs = System.currentTimeMillis()
            var lastEmitBytes = downloaded

            body.byteStream().use { input ->
                FileOutputStream(partFile, isPartialAppend).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        if (pausedIds.contains(modelId)) {
                            output.flush()
                            throw CancellationException("Paused")
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 160L) {
                            val dtSec = ((now - lastEmitMs) / 1000.0).coerceAtLeast(0.05)
                            val bps = (downloaded - lastEmitBytes) / dtSec
                            val pct = if (contentLength > 0L) {
                                ((downloaded * 100L) / contentLength).toInt().coerceIn(0, 99)
                            } else {
                                0
                            }
                            setModelState(
                                modelId,
                                ModelDownloadState.Downloading(
                                    bytesDownloaded = downloaded,
                                    totalBytes = contentLength,
                                    progressPercent = pct,
                                    speedLabel = formatSpeed(bps)
                                )
                            )
                            lastEmitMs = now
                            lastEmitBytes = downloaded
                        }
                    }
                    output.flush()
                }
            }
        }

        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
        runCatching { metaFile.delete() }
    }

    private fun downloadSmallFile(url: String, destFile: File) {
        val req = Request.Builder().url(url).header("User-Agent", "VoxDub-Android/1.0").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val bytes = resp.body?.bytes() ?: return
            destFile.writeBytes(bytes)
        }
    }

    private fun setModelState(modelId: String, state: ModelDownloadState) {
        _uiState.update { current ->
            current.copy(states = current.states + (modelId to state))
        }
    }

    private fun modelDir(modelId: String): File = File(modelsRoot, modelId)

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
        return cleaned.ifBlank { "custom_model.bin" }
    }

    private fun loadCustomRegistry(): List<OfflineModelSpec> {
        if (!customRegistryFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(customRegistryFile.readText(Charsets.UTF_8))
            (0 until arr.length()).map { idx ->
                val obj = arr.getJSONObject(idx)
                OfflineModelSpec(
                    id = obj.getString("id"),
                    name = obj.optString("name", "Custom Model"),
                    languageLabel = obj.optString("languageLabel", "Custom"),
                    genderLabel = obj.optString("genderLabel", "Custom"),
                    description = obj.optString("description", ""),
                    approxSizeMb = obj.optDouble("approxSizeMb", 0.0).toFloat(),
                    primaryUrl = obj.optString("primaryUrl", ""),
                    fileName = obj.getString("fileName"),
                    kind = OfflineModelKind.CUSTOM_ENGINE,
                    license = obj.optString("license", "Custom")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveCustomSpec(spec: OfflineModelSpec) {
        val existing = loadCustomRegistry().filterNot { it.id == spec.id } + spec
        writeCustomRegistry(existing)
    }

    private fun removeCustomSpec(modelId: String) {
        val existing = loadCustomRegistry()
        val filtered = existing.filterNot { it.id == modelId }
        if (filtered.size != existing.size) {
            writeCustomRegistry(filtered)
        }
    }

    private fun writeCustomRegistry(list: List<OfflineModelSpec>) {
        val arr = JSONArray()
        list.forEach { spec ->
            arr.put(JSONObject().apply {
                put("id", spec.id)
                put("name", spec.name)
                put("languageLabel", spec.languageLabel)
                put("genderLabel", spec.genderLabel)
                put("description", spec.description)
                put("approxSizeMb", spec.approxSizeMb.toDouble())
                put("primaryUrl", spec.primaryUrl)
                put("fileName", spec.fileName)
                put("license", spec.license)
            })
        }
        customRegistryFile.writeText(arr.toString(), Charsets.UTF_8)
    }

    companion object {
        fun formatBytes(bytes: Long): String = when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }

        private fun formatSpeed(bps: Double): String = when {
            bps >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB/s", bps / (1024.0 * 1024.0))
            bps >= 1024.0 -> String.format(Locale.US, "%.0f KB/s", bps / 1024.0)
            else -> "Starting..."
        }
    }
}
