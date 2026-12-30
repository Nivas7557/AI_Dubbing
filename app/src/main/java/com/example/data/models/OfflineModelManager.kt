// File: OfflineModelManager.kt
// Purpose: Manages reliable multi-file HTTPS downloads with per-file HTTP Range resume,
// gzip-safe exact Content-Length tracking, truncated-EOF auto-retry, unified bundle progress,
// local file imports, disk storage tracking, deletion, and active selection for offline AI models.
package com.example.data.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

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

// Per-file step status displayed inside multi-file bundle download cards.
data class BundleFileStatus(
    val shortLabel: String,
    val fullLabel: String,
    val isComplete: Boolean,
    val isActive: Boolean = false
)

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
    val decoderUrl: String? = null,
    val decoderFileName: String? = null,
    val tokenizerUrl: String? = null,
    val tokenizerFileName: String? = null,
    val kind: OfflineModelKind,
    val license: String,
    val stage: OfflineModelStage = OfflineModelStage.TTS_VOICE,
    val tierLabel: String = "Balanced",
    val runtimeStatus: String = "LIVE"
)

// Download lifecycle state exposed per model ID to MainSettingsScreen and download UI.
sealed interface ModelDownloadState {
    data object NotInstalled : ModelDownloadState
    data object BuiltInReady : ModelDownloadState
    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int,
        val speedLabel: String,
        val etaLabel: String = "",
        val phaseLabel: String = "Downloading",
        val bytesPerSecond: Double = 0.0,
        val fileIndex: Int = 1,
        val fileCount: Int = 1,
        val currentFileLabel: String = "",
        val fileStatuses: List<BundleFileStatus> = emptyList(),
        val isIndeterminate: Boolean = false
    ) : ModelDownloadState
    data class Paused(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int,
        val fileIndex: Int = 1,
        val fileCount: Int = 1,
        val statusLabel: String = "Paused",
        val fileStatuses: List<BundleFileStatus> = emptyList()
    ) : ModelDownloadState
    data class Installed(
        val filePath: String,
        val sizeBytes: Long,
        val installedAtMs: Long
    ) : ModelDownloadState
    data class Failed(
        val errorMessage: String,
        val savedBytes: Long = 0L,
        val canResume: Boolean = false
    ) : ModelDownloadState
}

// Snapshot of the entire offline model manager state.
data class OfflineModelsUiState(
    val catalog: List<OfflineModelSpec> = OfflineModelCatalog.entries,
    val customModels: List<OfflineModelSpec> = emptyList(),
    val states: Map<String, ModelDownloadState> = emptyMap(),
    val activeModelId: String = OfflineModelCatalog.BUILT_IN_MINOR_ID,
    val activeSttModelId: String? = null,
    val totalDiskBytes: Long = 0L
)

// Internal descriptor for each downloadable file inside a model bundle.
private data class BundleFileTask(
    val url: String,
    val destFile: File,
    val shortLabel: String,
    val fullLabel: String,
    val required: Boolean,
    val minValidBytes: Long,
    val estimatedBytes: Long
) {
    val partFile: File get() = File(destFile.parentFile, "${destFile.name}.part")
    val metaFile: File get() = File(destFile.parentFile, "${destFile.name}.meta")
}

// Curated verified public HuggingFace ONNX voice/STT models + built-in minor offline engine.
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
        // --- Stage 1: Open-Source STT Brains (Audio -> Text) LIVE via embedded ONNX Runtime ---
        OfflineModelSpec(
            id = "whisper_tiny_onnx",
            name = "Whisper Tiny • Live STT",
            languageLabel = "99 Languages (incl. te/hi)",
            genderLabel = "Enc+Dec",
            description = "Fast on-device Whisper speech-to-text bundle (encoder + decoder + tokenizer, ~42 MB). Converts speech bursts into real text 100% offline.",
            approxSizeMb = 42.0f,
            primaryUrl = "https://huggingface.co/Xenova/whisper-tiny/resolve/main/onnx/encoder_model_quantized.onnx",
            fileName = "whisper-tiny-encoder-int8.onnx",
            decoderUrl = "https://huggingface.co/Xenova/whisper-tiny/resolve/main/onnx/decoder_model_quantized.onnx",
            decoderFileName = "whisper-tiny-decoder-int8.onnx",
            tokenizerUrl = "https://huggingface.co/Xenova/whisper-tiny/resolve/main/tokenizer.json",
            tokenizerFileName = "tokenizer.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT",
            stage = OfflineModelStage.STT_BRAIN,
            tierLabel = "Fast",
            runtimeStatus = "LIVE"
        ),
        OfflineModelSpec(
            id = "whisper_base_onnx",
            name = "Whisper Base • Live STT",
            languageLabel = "99 Languages (incl. te/hi)",
            genderLabel = "Enc+Dec",
            description = "Balanced on-device Whisper STT bundle (~78 MB) with stronger Indian accent & noise accuracy. Transcribes dialogue offline directly on phone.",
            approxSizeMb = 78.0f,
            primaryUrl = "https://huggingface.co/Xenova/whisper-base/resolve/main/onnx/encoder_model_quantized.onnx",
            fileName = "whisper-base-encoder-int8.onnx",
            decoderUrl = "https://huggingface.co/Xenova/whisper-base/resolve/main/onnx/decoder_model_quantized.onnx",
            decoderFileName = "whisper-base-decoder-int8.onnx",
            tokenizerUrl = "https://huggingface.co/Xenova/whisper-base/resolve/main/tokenizer.json",
            tokenizerFileName = "tokenizer.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT",
            stage = OfflineModelStage.STT_BRAIN,
            tierLabel = "Balanced",
            runtimeStatus = "LIVE"
        ),
        OfflineModelSpec(
            id = "whisper_small_onnx",
            name = "Whisper Small • Live STT",
            languageLabel = "99 Languages (incl. te/hi)",
            genderLabel = "Enc+Dec",
            description = "High-accuracy on-device Whisper STT bundle (~265 MB) for fast dialogue & regional Telugu/Hindi phrasing. Runs offline with zero API quota.",
            approxSizeMb = 265.0f,
            primaryUrl = "https://huggingface.co/Xenova/whisper-small/resolve/main/onnx/encoder_model_quantized.onnx",
            fileName = "whisper-small-encoder-int8.onnx",
            decoderUrl = "https://huggingface.co/Xenova/whisper-small/resolve/main/onnx/decoder_model_quantized.onnx",
            decoderFileName = "whisper-small-decoder-int8.onnx",
            tokenizerUrl = "https://huggingface.co/Xenova/whisper-small/resolve/main/tokenizer.json",
            tokenizerFileName = "tokenizer.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT",
            stage = OfflineModelStage.STT_BRAIN,
            tierLabel = "Advanced",
            runtimeStatus = "LIVE"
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

// Handles reliable streaming multi-file HTTPS downloads, pause/resume, auto-retry, custom imports,
// and local manifest persistence without stalling near 98%.
class OfflineModelManager(private val context: Context) {

    private val modelsRoot = File(context.filesDir, "models").apply { mkdirs() }
    private val customRegistryFile = File(modelsRoot, "custom_registry.json")

    // Shorter readTimeout prevents 2-minute stalls on mobile networks; auto-retry resumes cleanly.
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .build()

    // Fast client for optional HEAD size probing so multi-file progress bars start accurately.
    private val probeClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .build()

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()

    private val prefs = context.getSharedPreferences("voxdub_offline_model_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(OfflineModelsUiState())
    val uiState: StateFlow<OfflineModelsUiState> = _uiState.asStateFlow()

    init {
        refreshInventory()
    }

    // Re-scans app-private model directories, per-file partial downloads, and custom registry metadata.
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
                val tasks = buildBundleTasks(spec)
                val dir = modelDir(spec.id)

                val requiredTasks = tasks.filter { it.required }
                val allRequiredComplete = requiredTasks.isNotEmpty() && requiredTasks.all { isTaskComplete(it) }

                val isInFlightDownloading = existing?.isActive == true &&
                    current is ModelDownloadState.Downloading &&
                    !(allRequiredComplete && current.progressPercent >= 100)

                if (isInFlightDownloading) {
                    stateMap[spec.id] = current
                    return@forEach
                }

                if (allRequiredComplete) {
                    val dirBytes = directorySizeExcludingTemp(dir)
                    totalBytes += dirBytes
                    val primaryFile = File(dir, spec.fileName)
                    stateMap[spec.id] = ModelDownloadState.Installed(
                        filePath = primaryFile.absolutePath,
                        sizeBytes = dirBytes,
                        installedAtMs = primaryFile.lastModified()
                    )
                } else {
                    val savedInfo = computePartialSnapshot(spec, tasks)
                    if (savedInfo.savedBytes > 0L) {
                        totalBytes += savedInfo.savedBytes
                        val isLegacyPartial = tasks.size > 1 && savedInfo.completedCount > 0 && savedInfo.hasAnyPartFile.not()
                        val label = if (isLegacyPartial) {
                            "${savedInfo.completedCount}/${tasks.size} files saved • Resume to finish"
                        } else {
                            "Paused • ${savedInfo.completedCount}/${tasks.size} files done"
                        }
                        stateMap[spec.id] = ModelDownloadState.Paused(
                            bytesDownloaded = savedInfo.savedBytes,
                            totalBytes = savedInfo.totalBytes,
                            progressPercent = savedInfo.percent,
                            fileIndex = (savedInfo.completedCount + 1).coerceAtMost(tasks.size),
                            fileCount = tasks.size,
                            statusLabel = label,
                            fileStatuses = savedInfo.statuses
                        )
                    } else {
                        stateMap[spec.id] = ModelDownloadState.NotInstalled
                    }
                }
            }
        }

        val resolvedActive = preferredActiveId
            ?.takeIf { id -> allSpecs.any { it.id == id } }
            ?: _uiState.value.activeModelId.takeIf { id -> allSpecs.any { it.id == id } }
            ?: OfflineModelCatalog.BUILT_IN_MINOR_ID

        val installedWhisperIds = listOf("whisper_small_onnx", "whisper_base_onnx", "whisper_tiny_onnx")
            .filter { stateMap[it] is ModelDownloadState.Installed }
        val savedSttId = prefs.getString("active_stt_model_id", null)
        val resolvedActiveStt = listOfNotNull(
            _uiState.value.activeSttModelId,
            savedSttId
        ).firstOrNull { it in installedWhisperIds } ?: installedWhisperIds.firstOrNull()

        if (resolvedActiveStt != savedSttId) {
            prefs.edit().putString("active_stt_model_id", resolvedActiveStt).apply()
        }

        _uiState.value = OfflineModelsUiState(
            catalog = OfflineModelCatalog.entries,
            customModels = customList,
            states = stateMap,
            activeModelId = resolvedActive,
            activeSttModelId = resolvedActiveStt,
            totalDiskBytes = totalBytes
        )
    }

    // Sets the preferred offline voice/TTS model ID in memory (caller also persists to DataStore).
    fun setActiveModel(modelId: String) {
        _uiState.update { it.copy(activeModelId = modelId) }
    }

    // Explicitly sets the active Whisper STT model ID and persists it in SharedPreferences.
    fun setActiveSttModel(modelId: String?) {
        prefs.edit().putString("active_stt_model_id", modelId).apply()
        _uiState.update { it.copy(activeSttModelId = modelId) }
    }

    // Returns the user-selected (or best installed) full Whisper STT bundle so TTS & STT work together.
    fun getInstalledWhisperBundle(): Pair<OfflineModelSpec, Triple<File, File, File>>? {
        val defaultOrder = listOf("whisper_small_onnx", "whisper_base_onnx", "whisper_tiny_onnx")
        val selected = _uiState.value.activeSttModelId ?: prefs.getString("active_stt_model_id", null)
        val preferenceOrder = buildList {
            if (selected != null && selected in defaultOrder) add(selected)
            defaultOrder.forEach { if (it !in this) add(it) }
        }
        for (id in preferenceOrder) {
            val spec = OfflineModelCatalog.entries.firstOrNull { it.id == id } ?: continue
            val decName = spec.decoderFileName ?: continue
            val tokName = spec.tokenizerFileName ?: continue
            val dir = modelDir(spec.id)
            val enc = File(dir, spec.fileName)
            val dec = File(dir, decName)
            val tok = File(dir, tokName)
            if (enc.exists() && enc.length() > 100_000L &&
                dec.exists() && dec.length() > 100_000L &&
                tok.exists() && tok.length() > 10_000L
            ) {
                return spec to Triple(enc, dec, tok)
            }
        }
        return null
    }

    // Returns true if an older encoder-only Whisper download exists without its decoder/tokenizer.
    fun hasPartialWhisperEncoderOnly(): Boolean {
        if (getInstalledWhisperBundle() != null) return false
        return listOf("whisper_small_onnx", "whisper_base_onnx", "whisper_tiny_onnx").any { id ->
            val spec = OfflineModelCatalog.entries.firstOrNull { it.id == id } ?: return@any false
            val enc = File(modelDir(spec.id), spec.fileName)
            enc.exists() && enc.length() > 100_000L
        }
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

    // Pauses all currently active downloads while preserving partial bytes for resume.
    fun pauseAllDownloads() {
        val ids = activeJobs.keys.toList()
        ids.forEach { pauseDownload(it) }
    }

    // Pauses an active download while preserving per-file partial bytes on disk for HTTP Range resume.
    fun pauseDownload(modelId: String) {
        pausedIds.add(modelId)
        activeCalls.remove(modelId)?.cancel()
        activeJobs.remove(modelId)?.cancel()
        val spec = findSpec(modelId)
        if (spec != null) {
            val snap = computePartialSnapshot(spec, buildBundleTasks(spec))
            setModelState(
                modelId,
                ModelDownloadState.Paused(
                    bytesDownloaded = snap.savedBytes,
                    totalBytes = snap.totalBytes,
                    progressPercent = snap.percent,
                    fileIndex = (snap.completedCount + 1).coerceAtMost(snap.statuses.size.coerceAtLeast(1)),
                    fileCount = snap.statuses.size.coerceAtLeast(1),
                    statusLabel = "Paused • ${snap.completedCount}/${snap.statuses.size.coerceAtLeast(1)} files done",
                    fileStatuses = snap.statuses
                )
            )
        } else {
            val current = _uiState.value.states[modelId]
            if (current is ModelDownloadState.Downloading) {
                setModelState(
                    modelId,
                    ModelDownloadState.Paused(current.bytesDownloaded, current.totalBytes, current.progressPercent)
                )
            }
        }
    }

    // Cancels any running or paused download for the given model ID and deletes all partial/meta files.
    fun cancelDownload(modelId: String) {
        pausedIds.remove(modelId)
        activeCalls.remove(modelId)?.cancel()
        activeJobs.remove(modelId)?.cancel()
        cleanupTempFiles(modelDir(modelId))
        // If this was a custom URL entry that hasn't finished yet, remove the partial directory.
        val spec = findSpec(modelId)
        if (spec?.kind == OfflineModelKind.CUSTOM_ENGINE && !File(modelDir(modelId), spec.fileName).exists()) {
            runCatching { modelDir(modelId).deleteRecursively() }
            removeCustomSpec(modelId)
        }
        setModelState(modelId, ModelDownloadState.NotInstalled)
        refreshInventory()
    }

    // Downloads or resumes an entire model bundle (e.g., Whisper encoder+decoder+tokenizer or Piper onnx+json)
    // with unified 0% -> 100% progress, per-file resume, exact gzip-safe byte sizes, and auto-retry.
    suspend fun downloadCatalogModel(spec: OfflineModelSpec): Result<File> = withContext(Dispatchers.IO) {
        if (spec.kind == OfflineModelKind.BUILT_IN_MINOR) {
            return@withContext Result.success(modelsRoot)
        }
        pausedIds.remove(spec.id)
        currentCoroutineContext()[Job]?.let { job -> activeJobs[spec.id] = job }

        val dir = modelDir(spec.id).apply { mkdirs() }
        // Remove legacy shared temp files from older versions so stale offsets never corrupt resume.
        deleteLegacyTempFiles(dir)
        val tasks = buildBundleTasks(spec)

        try {
            val initialStatuses = tasks.map {
                BundleFileStatus(it.shortLabel, it.fullLabel, isComplete = isTaskComplete(it))
            }
            val initialDoneBytes = tasks.sumOf { completedOrPartBytes(it) }
            val initialTotal = tasks.sumOf { readMetaSize(it) ?: it.estimatedBytes }.coerceAtLeast(initialDoneBytes)

            setModelState(
                spec.id,
                ModelDownloadState.Downloading(
                    bytesDownloaded = initialDoneBytes,
                    totalBytes = initialTotal,
                    progressPercent = computePercent(initialDoneBytes, initialTotal, allowHundred = false),
                    speedLabel = if (initialDoneBytes > 0L) "Resuming..." else "Preparing...",
                    phaseLabel = "Preparing",
                    fileIndex = (initialStatuses.count { it.isComplete } + 1).coerceAtMost(tasks.size),
                    fileCount = tasks.size,
                    currentFileLabel = tasks.firstOrNull { !isTaskComplete(it) }?.fullLabel ?: spec.name,
                    fileStatuses = initialStatuses,
                    isIndeterminate = initialDoneBytes == 0L
                )
            )

            // Best-effort HEAD probe for exact file sizes (fast 7s timeout; never blocks if server ignores HEAD).
            val resolvedTotals = LongArray(tasks.size) { idx ->
                val task = tasks[idx]
                when {
                    isTaskComplete(task) -> task.destFile.length()
                    else -> readMetaSize(task) ?: probeContentLength(task.url) ?: task.estimatedBytes
                }
            }
            tasks.forEachIndexed { idx, task ->
                if (!isTaskComplete(task) && resolvedTotals[idx] > 0L) {
                    writeMetaSize(task, resolvedTotals[idx])
                }
            }

            var emaSpeedBps = 0.0
            for (idx in tasks.indices) {
                if (pausedIds.contains(spec.id)) throw CancellationException("Paused")
                val task = tasks[idx]
                if (isTaskComplete(task)) {
                    resolvedTotals[idx] = task.destFile.length()
                    continue
                }

                try {
                    emaSpeedBps = downloadSingleTaskWithRetry(
                        modelId = spec.id,
                        tasks = tasks,
                        taskIndex = idx,
                        resolvedTotals = resolvedTotals,
                        initialEmaSpeed = emaSpeedBps
                    )
                } catch (e: Exception) {
                    if (e is CancellationException || pausedIds.contains(spec.id)) throw e
                    if (task.required) throw e
                    // Optional config file (e.g. Piper .onnx.json) should not block the voice pack if missing.
                }
            }

            // Final verification & explicit 100% Saving/Verifying phase so UI never appears stuck at 98%.
            val doneStatuses = tasks.map {
                BundleFileStatus(it.shortLabel, it.fullLabel, isComplete = isTaskComplete(it))
            }
            val finalBytes = tasks.sumOf { if (isTaskComplete(it)) it.destFile.length() else 0L }
            setModelState(
                spec.id,
                ModelDownloadState.Downloading(
                    bytesDownloaded = finalBytes,
                    totalBytes = finalBytes.coerceAtLeast(1L),
                    progressPercent = 100,
                    speedLabel = "Complete",
                    etaLabel = "",
                    phaseLabel = "Verifying",
                    fileIndex = tasks.size,
                    fileCount = tasks.size,
                    currentFileLabel = "Saving offline files",
                    fileStatuses = doneStatuses,
                    isIndeterminate = false
                )
            )

            val missingRequired = tasks.firstOrNull { it.required && !isTaskComplete(it) }
            if (missingRequired != null) {
                throw IOException("Incomplete download (${missingRequired.fullLabel}). Tap Resume to finish.")
            }

            cleanupTempFiles(dir)
            val primaryFile = File(dir, spec.fileName)
            val installedBytes = directorySizeExcludingTemp(dir)
            // Detach active job marker BEFORE emitting Installed/refreshing so UI switches immediately.
            activeCalls.remove(spec.id)
            currentCoroutineContext()[Job]?.let { job -> activeJobs.remove(spec.id, job) } ?: activeJobs.remove(spec.id)
            setModelState(
                spec.id,
                ModelDownloadState.Installed(
                    filePath = primaryFile.absolutePath,
                    sizeBytes = installedBytes,
                    installedAtMs = primaryFile.lastModified()
                )
            )
            refreshInventory()
            Result.success(primaryFile)
        } catch (e: CancellationException) {
            if (pausedIds.remove(spec.id)) {
                emitPausedState(spec, tasks)
            } else {
                refreshInventory()
            }
            throw e
        } catch (e: Exception) {
            if (pausedIds.remove(spec.id)) {
                emitPausedState(spec, tasks)
                return@withContext Result.failure(CancellationException("Paused"))
            }
            val snap = computePartialSnapshot(spec, tasks)
            setModelState(
                spec.id,
                ModelDownloadState.Failed(
                    errorMessage = friendlyErrorMessage(e),
                    savedBytes = snap.savedBytes,
                    canResume = snap.savedBytes > 0L
                )
            )
            Result.failure(e)
        } finally {
            activeCalls.remove(spec.id)
            currentCoroutineContext()[Job]?.let { job -> activeJobs.remove(spec.id, job) }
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
        saveCustomSpec(spec)
        refreshInventory()
        val result = downloadCatalogModel(spec)
        result.fold(
            onSuccess = {
                refreshInventory(preferredActiveId = modelId)
                Result.success(spec)
            },
            onFailure = { err ->
                Result.failure(err)
            }
        )
    }

    // Imports a local model file selected via Android's zero-permission OpenDocument picker.
    suspend fun importLocalCustomModel(uri: Uri): Result<OfflineModelSpec> = withContext(Dispatchers.IO) {
        try {
            val (resolvedName, expectedSize) = resolveFileMeta(uri)
            val safeFile = sanitizeFileName(resolvedName ?: "custom_model_${System.currentTimeMillis()}.onnx")
            val modelId = "custom_${System.currentTimeMillis()}"
            val dir = modelDir(modelId).apply { mkdirs() }
            val destFile = File(dir, safeFile)

            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open selected model file."))
            var lastEmit = 0L
            input.use { src ->
                FileOutputStream(destFile).use { dst ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val read = src.read(buffer)
                        if (read <= 0) break
                        dst.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L) {
                            lastEmit = now
                            val pct = if (expectedSize > 0L) ((copied * 100L) / expectedSize).toInt().coerceIn(0, 99) else 0
                            setModelState(
                                modelId,
                                ModelDownloadState.Downloading(
                                    bytesDownloaded = copied,
                                    totalBytes = expectedSize.coerceAtLeast(copied),
                                    progressPercent = pct,
                                    speedLabel = "Importing",
                                    phaseLabel = "Importing",
                                    currentFileLabel = safeFile,
                                    isIndeterminate = expectedSize <= 0L
                                )
                            )
                        }
                    }
                    dst.flush()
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
        pausedIds.remove(modelId)
        activeCalls.remove(modelId)?.cancel()
        activeJobs.remove(modelId)?.cancel()
        runCatching { modelDir(modelId).deleteRecursively() }
        removeCustomSpec(modelId)
        val nextActive = if (_uiState.value.activeModelId == modelId) {
            OfflineModelCatalog.BUILT_IN_MINOR_ID
        } else {
            _uiState.value.activeModelId
        }
        if (_uiState.value.activeSttModelId == modelId) {
            setActiveSttModel(null)
        }
        refreshInventory(preferredActiveId = nextActive)
    }

    // Downloads a single file task with up to 3 automatic HTTP Range resume retries on EOF/stall errors.
    private suspend fun downloadSingleTaskWithRetry(
        modelId: String,
        tasks: List<BundleFileTask>,
        taskIndex: Int,
        resolvedTotals: LongArray,
        initialEmaSpeed: Double
    ): Double {
        val maxAttempts = 4
        var emaSpeed = initialEmaSpeed
        var lastError: Exception? = null
        var allowFreshRestart = true

        for (attempt in 1..maxAttempts) {
            if (pausedIds.contains(modelId)) throw CancellationException("Paused")
            if (attempt > 1) {
                val backoffMs = (attempt - 1) * 900L
                val task = tasks[taskIndex]
                val doneBefore = sumCompletedBytes(tasks, taskIndex, resolvedTotals)
                val partBytes = task.partFile.takeIf { it.exists() }?.length() ?: 0L
                val aggregateDownloaded = doneBefore + partBytes
                val aggregateTotal = resolvedTotals.sum().coerceAtLeast(aggregateDownloaded)
                setModelState(
                    modelId,
                    ModelDownloadState.Downloading(
                        bytesDownloaded = aggregateDownloaded,
                        totalBytes = aggregateTotal,
                        progressPercent = computePercent(aggregateDownloaded, aggregateTotal, allowHundred = false),
                        speedLabel = formatSpeed(emaSpeed),
                        etaLabel = "",
                        phaseLabel = "Retrying ${attempt - 1}/${maxAttempts - 1}",
                        bytesPerSecond = emaSpeed,
                        fileIndex = taskIndex + 1,
                        fileCount = tasks.size,
                        currentFileLabel = task.fullLabel,
                        fileStatuses = buildLiveFileStatuses(tasks, taskIndex),
                        isIndeterminate = false
                    )
                )
                delay(backoffMs)
            }

            try {
                emaSpeed = streamTaskOnce(
                    modelId = modelId,
                    tasks = tasks,
                    taskIndex = taskIndex,
                    resolvedTotals = resolvedTotals,
                    initialEmaSpeed = emaSpeed,
                    allowFreshRestartOn416 = allowFreshRestart
                )
                return emaSpeed
            } catch (e: RangeRestartException) {
                allowFreshRestart = false
                runCatching { tasks[taskIndex].partFile.delete() }
                lastError = e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (pausedIds.contains(modelId)) throw CancellationException("Paused")
                lastError = e
            }
        }
        throw lastError ?: IOException("Failed to download ${tasks[taskIndex].fullLabel} after retries.")
    }

    private class RangeRestartException(message: String) : IOException(message)

    // Executes one HTTP GET (with Accept-Encoding: identity + Range resume), verifies EOF completeness,
    // and atomically promotes .part -> final file.
    private fun streamTaskOnce(
        modelId: String,
        tasks: List<BundleFileTask>,
        taskIndex: Int,
        resolvedTotals: LongArray,
        initialEmaSpeed: Double,
        allowFreshRestartOn416: Boolean
    ): Double {
        val task = tasks[taskIndex]
        val partFile = task.partFile
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val statuses = buildLiveFileStatuses(tasks, taskIndex)

        val doneBeforeInit = sumCompletedBytes(tasks, taskIndex, resolvedTotals)
        val totalInit = resolvedTotals.sum().coerceAtLeast(doneBeforeInit + existingBytes)
        setModelState(
            modelId,
            ModelDownloadState.Downloading(
                bytesDownloaded = doneBeforeInit + existingBytes,
                totalBytes = totalInit,
                progressPercent = computePercent(doneBeforeInit + existingBytes, totalInit, allowHundred = false),
                speedLabel = if (existingBytes > 0L) "Resuming" else "Connecting",
                etaLabel = "",
                phaseLabel = if (existingBytes > 0L) "Resuming" else "Connecting",
                bytesPerSecond = initialEmaSpeed,
                fileIndex = taskIndex + 1,
                fileCount = tasks.size,
                currentFileLabel = task.fullLabel,
                fileStatuses = statuses,
                isIndeterminate = existingBytes == 0L && totalInit <= 0L
            )
        )

        val reqBuilder = Request.Builder()
            .url(task.url)
            .header("User-Agent", "VoxDub-Android/1.0")
            // Disabling gzip guarantees exact Content-Length & byte-range offsets (fixes 98% mismatch hangs).
            .header("Accept-Encoding", "identity")
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = httpClient.newCall(reqBuilder.build())
        activeCalls[modelId] = call
        var emaSpeed = initialEmaSpeed

        call.execute().use { resp ->
            if (resp.code == 416 && existingBytes > 0L) {
                val rangeTotal = parseTotalFromContentRange(resp.header("Content-Range"))
                if (rangeTotal != null && existingBytes >= rangeTotal && existingBytes >= task.minValidBytes) {
                    // Partial file actually already holds every single byte — promote directly.
                    promotePartFile(partFile, task.destFile, task.metaFile)
                    resolvedTotals[taskIndex] = task.destFile.length()
                    return emaSpeed
                }
                if (allowFreshRestartOn416) {
                    throw RangeRestartException("Server rejected byte range; restarting file.")
                }
                throw IOException("Range resume failed (HTTP 416).")
            }
            if (!resp.isSuccessful) {
                throw IOException("Server returned HTTP ${resp.code} for ${task.fullLabel}.")
            }

            val body = resp.body ?: throw IOException("Empty response body for ${task.fullLabel}.")
            val isPartialAppend = resp.code == 206 && existingBytes > 0L
            val serverTotal = if (isPartialAppend) {
                parseTotalFromContentRange(resp.header("Content-Range"))
                    ?: body.contentLength().takeIf { it > 0L }?.let { existingBytes + it }
            } else {
                body.contentLength().takeIf { it > 0L }
            }

            if (serverTotal != null && serverTotal > 0L) {
                resolvedTotals[taskIndex] = serverTotal
                writeMetaSize(task, serverTotal)
            }

            val expectedFileBytes = serverTotal ?: 0L
            var downloadedFile = if (isPartialAppend) existingBytes else 0L
            var lastEmitMs = System.currentTimeMillis()
            var lastEmitBytes = downloadedFile
            val buffer = ByteArray(64 * 1024)

            body.byteStream().use { input ->
                FileOutputStream(partFile, isPartialAppend).use { output ->
                    while (true) {
                        if (pausedIds.contains(modelId)) {
                            output.flush()
                            throw CancellationException("Paused")
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedFile += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 180L) {
                            val dtSec = ((now - lastEmitMs) / 1000.0).coerceAtLeast(0.05)
                            val instantBps = (downloadedFile - lastEmitBytes) / dtSec
                            emaSpeed = if (emaSpeed <= 0.0) instantBps else (emaSpeed * 0.65) + (instantBps * 0.35)

                            if (downloadedFile > resolvedTotals[taskIndex]) {
                                resolvedTotals[taskIndex] = downloadedFile
                            }
                            val doneBefore = sumCompletedBytes(tasks, taskIndex, resolvedTotals)
                            val aggregateDownloaded = doneBefore + downloadedFile
                            val aggregateTotal = resolvedTotals.sum().coerceAtLeast(aggregateDownloaded)
                            val remaining = (aggregateTotal - aggregateDownloaded).coerceAtLeast(0L)
                            val etaLabel = formatEta(remaining, emaSpeed)

                            setModelState(
                                modelId,
                                ModelDownloadState.Downloading(
                                    bytesDownloaded = aggregateDownloaded,
                                    totalBytes = aggregateTotal,
                                    progressPercent = computePercent(aggregateDownloaded, aggregateTotal, allowHundred = false),
                                    speedLabel = formatSpeed(emaSpeed),
                                    etaLabel = etaLabel,
                                    phaseLabel = "Downloading",
                                    bytesPerSecond = emaSpeed,
                                    fileIndex = taskIndex + 1,
                                    fileCount = tasks.size,
                                    currentFileLabel = task.fullLabel,
                                    fileStatuses = statuses,
                                    isIndeterminate = aggregateTotal <= 0L
                                )
                            )
                            lastEmitMs = now
                            lastEmitBytes = downloadedFile
                        }
                    }
                    output.flush()
                    runCatching { output.fd.sync() }
                }
            }

            // Guard against truncated connections that silently close early at ~98%.
            if (expectedFileBytes > 0L && downloadedFile < expectedFileBytes) {
                throw IOException(
                    "Connection closed early at ${formatBytes(downloadedFile)} / ${formatBytes(expectedFileBytes)}."
                )
            }
            if (downloadedFile < task.minValidBytes) {
                throw IOException("Downloaded ${task.fullLabel} is too small (${formatBytes(downloadedFile)}).")
            }

            // Emit visible Saving phase while atomically promoting .part -> final file.
            resolvedTotals[taskIndex] = downloadedFile
            val doneBeforeSave = sumCompletedBytes(tasks, taskIndex, resolvedTotals)
            val aggregateAfter = doneBeforeSave + downloadedFile
            val aggregateTotalAfter = resolvedTotals.sum().coerceAtLeast(aggregateAfter)
            setModelState(
                modelId,
                ModelDownloadState.Downloading(
                    bytesDownloaded = aggregateAfter,
                    totalBytes = aggregateTotalAfter,
                    progressPercent = computePercent(aggregateAfter, aggregateTotalAfter, allowHundred = true),
                    speedLabel = formatSpeed(emaSpeed),
                    etaLabel = "",
                    phaseLabel = "Saving ${task.shortLabel}",
                    bytesPerSecond = emaSpeed,
                    fileIndex = taskIndex + 1,
                    fileCount = tasks.size,
                    currentFileLabel = task.fullLabel,
                    fileStatuses = statuses,
                    isIndeterminate = false
                )
            )
        }

        promotePartFile(partFile, task.destFile, task.metaFile)
        return emaSpeed
    }

    private fun promotePartFile(partFile: File, destFile: File, metaFile: File) {
        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
        runCatching { metaFile.delete() }
    }

    private fun probeContentLength(url: String): Long? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "VoxDub-Android/1.0")
                .header("Accept-Encoding", "identity")
                .build()
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
            }
        }.getOrNull()
    }

    private fun buildBundleTasks(spec: OfflineModelSpec): List<BundleFileTask> {
        val dir = modelDir(spec.id)
        val totalApproxBytes = (spec.approxSizeMb * 1024f * 1024f).roundToLong().coerceAtLeast(0L)
        val decoderUrl = spec.decoderUrl
        val decoderFileName = spec.decoderFileName
        val tokenizerUrl = spec.tokenizerUrl
        val tokenizerFileName = spec.tokenizerFileName
        val configUrl = spec.configUrl
        val configFileName = spec.configFileName

        val list = mutableListOf<BundleFileTask>()
        if (!decoderUrl.isNullOrBlank() && !decoderFileName.isNullOrBlank()) {
            val hasTokenizer = !tokenizerUrl.isNullOrBlank() && !tokenizerFileName.isNullOrBlank()
            // Whisper ONNX bundle: encoder (~28%), decoder (~66%), tokenizer (~6%) fallback weights before HEAD probe.
            val encEst = (totalApproxBytes * 0.28).roundToLong().coerceAtLeast(1L)
            val decEst = (totalApproxBytes * 0.66).roundToLong().coerceAtLeast(1L)
            val tokEst = if (hasTokenizer) (totalApproxBytes - encEst - decEst).coerceAtLeast(2_000_000L) else 0L
            list.add(
                BundleFileTask(
                    url = spec.primaryUrl,
                    destFile = File(dir, spec.fileName),
                    shortLabel = "Enc",
                    fullLabel = "Encoder Model",
                    required = true,
                    minValidBytes = 100_000L,
                    estimatedBytes = encEst
                )
            )
            list.add(
                BundleFileTask(
                    url = decoderUrl,
                    destFile = File(dir, decoderFileName),
                    shortLabel = "Dec",
                    fullLabel = "Decoder Model",
                    required = true,
                    minValidBytes = 100_000L,
                    estimatedBytes = decEst
                )
            )
            if (!tokenizerUrl.isNullOrBlank() && !tokenizerFileName.isNullOrBlank()) {
                list.add(
                    BundleFileTask(
                        url = tokenizerUrl,
                        destFile = File(dir, tokenizerFileName),
                        shortLabel = "Tok",
                        fullLabel = "Tokenizer JSON",
                        required = true,
                        minValidBytes = 10_000L,
                        estimatedBytes = tokEst
                    )
                )
            }
        } else {
            val hasConfig = !configUrl.isNullOrBlank() && !configFileName.isNullOrBlank()
            val cfgEst = if (hasConfig) 8_192L else 0L
            val primaryEst = (totalApproxBytes - cfgEst).coerceAtLeast(0L)
            list.add(
                BundleFileTask(
                    url = spec.primaryUrl,
                    destFile = File(dir, spec.fileName),
                    shortLabel = if (hasConfig) "Model" else "File",
                    fullLabel = if (spec.stage == OfflineModelStage.TTS_VOICE) "Voice Model" else "Model File",
                    required = true,
                    minValidBytes = 1_024L,
                    estimatedBytes = primaryEst
                )
            )
            if (!configUrl.isNullOrBlank() && !configFileName.isNullOrBlank()) {
                list.add(
                    BundleFileTask(
                        url = configUrl,
                        destFile = File(dir, configFileName),
                        shortLabel = "Config",
                        fullLabel = "Voice Config JSON",
                        required = false,
                        minValidBytes = 32L,
                        estimatedBytes = cfgEst
                    )
                )
            }
        }
        return list
    }

    private fun isTaskComplete(task: BundleFileTask): Boolean {
        return task.destFile.exists() && task.destFile.length() >= task.minValidBytes
    }

    private fun completedOrPartBytes(task: BundleFileTask): Long = when {
        isTaskComplete(task) -> task.destFile.length()
        task.partFile.exists() -> task.partFile.length()
        else -> 0L
    }

    private fun sumCompletedBytes(tasks: List<BundleFileTask>, currentIndex: Int, resolvedTotals: LongArray): Long {
        var total = 0L
        for (i in 0 until currentIndex) {
            total += if (isTaskComplete(tasks[i])) tasks[i].destFile.length() else resolvedTotals[i]
        }
        return total
    }

    private fun buildLiveFileStatuses(tasks: List<BundleFileTask>, activeIndex: Int): List<BundleFileStatus> {
        return tasks.mapIndexed { idx, task ->
            BundleFileStatus(
                shortLabel = task.shortLabel,
                fullLabel = task.fullLabel,
                isComplete = isTaskComplete(task),
                isActive = idx == activeIndex && !isTaskComplete(task)
            )
        }
    }

    private data class PartialSnapshot(
        val savedBytes: Long,
        val totalBytes: Long,
        val percent: Int,
        val completedCount: Int,
        val hasAnyPartFile: Boolean,
        val statuses: List<BundleFileStatus>
    )

    private fun computePartialSnapshot(spec: OfflineModelSpec, tasks: List<BundleFileTask>): PartialSnapshot {
        var saved = 0L
        var total = 0L
        var completed = 0
        var hasPart = false
        val statuses = tasks.map { task ->
            val done = isTaskComplete(task)
            if (done) {
                completed++
                val len = task.destFile.length()
                saved += len
                total += len
            } else {
                val partLen = if (task.partFile.exists()) task.partFile.length() else 0L
                if (partLen > 0L) hasPart = true
                saved += partLen
                total += (readMetaSize(task) ?: task.estimatedBytes).coerceAtLeast(partLen)
            }
            BundleFileStatus(task.shortLabel, task.fullLabel, isComplete = done)
        }
        if (total < saved) total = saved
        val pct = computePercent(saved, total, allowHundred = false)
        return PartialSnapshot(saved, total, pct, completed, hasPart, statuses)
    }

    private fun emitPausedState(spec: OfflineModelSpec, tasks: List<BundleFileTask>) {
        val snap = computePartialSnapshot(spec, tasks)
        setModelState(
            spec.id,
            ModelDownloadState.Paused(
                bytesDownloaded = snap.savedBytes,
                totalBytes = snap.totalBytes,
                progressPercent = snap.percent,
                fileIndex = (snap.completedCount + 1).coerceAtMost(tasks.size),
                fileCount = tasks.size,
                statusLabel = "Paused • ${snap.completedCount}/${tasks.size} files done",
                fileStatuses = snap.statuses
            )
        )
    }

    private fun readMetaSize(task: BundleFileTask): Long? {
        if (!task.metaFile.exists()) return null
        return runCatching { task.metaFile.readText().trim().toLongOrNull() }.getOrNull()?.takeIf { it > 0L }
    }

    private fun writeMetaSize(task: BundleFileTask, bytes: Long) {
        runCatching { task.metaFile.writeText(bytes.toString()) }
    }

    private fun deleteLegacyTempFiles(dir: File) {
        runCatching { File(dir, "download.part").delete() }
        runCatching { File(dir, "download.meta").delete() }
    }

    private fun cleanupTempFiles(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") || file.name.endsWith(".meta")) {
                runCatching { file.delete() }
            }
        }
    }

    private fun findSpec(modelId: String): OfflineModelSpec? {
        val state = _uiState.value
        return (state.catalog + state.customModels).firstOrNull { it.id == modelId }
            ?: loadCustomRegistry().firstOrNull { it.id == modelId }
    }

    private fun setModelState(modelId: String, state: ModelDownloadState) {
        _uiState.update { current ->
            current.copy(states = current.states + (modelId to state))
        }
    }

    private fun modelDir(modelId: String): File = File(modelsRoot, modelId)

    private fun directorySizeExcludingTemp(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".meta") }
            .sumOf { it.length() }
    }

    private fun resolveFileMeta(uri: Uri): Pair<String?, Long> {
        var displayName: String? = null
        var size = -1L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return displayName to size.coerceAtLeast(0L)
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

    private fun friendlyErrorMessage(e: Exception): String {
        val raw = e.localizedMessage.orEmpty()
        return when {
            raw.contains("timeout", ignoreCase = true) || raw.contains("timed out", ignoreCase = true) ->
                "Network timed out. Saved progress is kept — tap Resume to continue."
            raw.contains("Unable to resolve host", ignoreCase = true) ->
                "No internet connection. Reconnect and tap Resume."
            raw.contains("ENOSPC", ignoreCase = true) || raw.contains("No space left", ignoreCase = true) ->
                "Not enough storage space on phone. Free space and retry."
            raw.isNotBlank() -> raw
            else -> "Download interrupted. Tap Resume to continue."
        }
    }

    companion object {
        private fun computePercent(downloaded: Long, total: Long, allowHundred: Boolean): Int {
            if (total <= 0L) return 0
            val raw = ((downloaded * 100L) / total).toInt()
            return if (allowHundred) raw.coerceIn(0, 100) else raw.coerceIn(0, 99)
        }

        private fun parseTotalFromContentRange(header: String?): Long? {
            val totalPart = header?.substringAfterLast('/')?.trim() ?: return null
            return if (totalPart == "*") null else totalPart.toLongOrNull()?.takeIf { it > 0L }
        }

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

        private fun formatEta(remainingBytes: Long, bps: Double): String {
            if (remainingBytes <= 0L || bps < 8_192.0) return ""
            val seconds = (remainingBytes / bps).roundToLong().coerceAtLeast(1L)
            return when {
                seconds < 60L -> "~${seconds}s left"
                seconds < 3600L -> {
                    val m = seconds / 60L
                    val s = seconds % 60L
                    if (s == 0L) "~${m}m left" else "~${m}m ${s}s left"
                }
                else -> String.format(Locale.US, "~%.1fh left", seconds / 3600.0)
            }
        }
    }
}
