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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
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

// Metadata for a single catalog or user-added offline voice model.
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
    val license: String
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
            license = "Built-in"
        ),
        OfflineModelSpec(
            id = "piper_te_maya_medium",
            name = "Piper Telugu • Maya",
            languageLabel = "Telugu (te_IN)",
            genderLabel = "Female",
            description = "Compact MIT-licensed neural Telugu voice ONNX model from HuggingFace rhasspy/piper-voices. One-time download.",
            approxSizeMb = 31.7f,
            primaryUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/maya/medium/te_IN-maya-medium.onnx",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/main/te/te_IN/maya/medium/te_IN-maya-medium.onnx.json",
            fileName = "te_IN-maya-medium.onnx",
            configFileName = "te_IN-maya-medium.onnx.json",
            kind = OfflineModelKind.OPEN_SOURCE_ONNX,
            license = "MIT / CC"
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
            license = "MIT / CC"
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
            license = "MIT / CC"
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
            license = "MIT / CC"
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
            license = "MIT / CC"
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

    private val _uiState = MutableStateFlow(OfflineModelsUiState())
    val uiState: StateFlow<OfflineModelsUiState> = _uiState.asStateFlow()

    init {
        refreshInventory()
    }

    // Re-scans app-private model directories and custom registry metadata.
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
                if (existing?.isActive == true && current is ModelDownloadState.Downloading) {
                    stateMap[spec.id] = current
                } else {
                    val modelFile = File(modelDir(spec.id), spec.fileName)
                    if (modelFile.exists() && modelFile.length() > 1024L) {
                        val dirBytes = directorySize(modelDir(spec.id))
                        totalBytes += dirBytes
                        stateMap[spec.id] = ModelDownloadState.Installed(
                            filePath = modelFile.absolutePath,
                            sizeBytes = dirBytes,
                            installedAtMs = modelFile.lastModified()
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

    // Returns the active downloaded (.onnx, .onnx.json?) file pair when an ONNX model is installed & selected.
    fun getActiveOnnxFiles(): Pair<File, File?>? {
        val state = _uiState.value
        val activeId = state.activeModelId
        if (activeId == OfflineModelCatalog.BUILT_IN_MINOR_ID) return null
        val spec = (state.catalog + state.customModels).firstOrNull { it.id == activeId } ?: return null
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

    // Tracks a coroutine Job for a model so the user can cancel an in-flight download cleanly.
    fun trackJob(modelId: String, job: Job) {
        activeJobs[modelId]?.cancel()
        activeJobs[modelId] = job
        job.invokeOnCompletion { activeJobs.remove(modelId, job) }
    }

    // Cancels any running download for the given model ID and cleans up partial files.
    fun cancelDownload(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
        val partFile = File(modelDir(modelId), "download.part")
        runCatching { if (partFile.exists()) partFile.delete() }
        setModelState(modelId, ModelDownloadState.NotInstalled)
    }

    // Streams an open-source catalog model (ONNX + optional JSON config) into app-private storage.
    suspend fun downloadCatalogModel(spec: OfflineModelSpec): Result<File> = withContext(Dispatchers.IO) {
        if (spec.kind == OfflineModelKind.BUILT_IN_MINOR) {
            return@withContext Result.success(modelsRoot)
        }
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
            setModelState(spec.id, ModelDownloadState.NotInstalled)
            throw e
        } catch (e: Exception) {
            setModelState(
                spec.id,
                ModelDownloadState.Failed(e.localizedMessage ?: "Download failed. Check internet & retry.")
            )
            Result.failure(e)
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
            deleteModel(modelId)
            throw e
        } catch (e: Exception) {
            setModelState(
                modelId,
                ModelDownloadState.Failed(e.localizedMessage ?: "Custom engine download failed.")
            )
            Result.failure(e)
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

    private fun streamUrlToFile(
        modelId: String,
        url: String,
        destFile: File,
        estimatedBytes: Long
    ) {
        val dir = destFile.parentFile ?: modelsRoot
        val partFile = File(dir, "download.part")
        setModelState(
            modelId,
            ModelDownloadState.Downloading(0L, estimatedBytes, 0, "Connecting...")
        )

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "VoxDub-Android/1.0")
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Server returned HTTP ${resp.code} for model download.")
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body from server.")
            val contentLength = body.contentLength().takeIf { it > 0L } ?: estimatedBytes
            var downloaded = 0L
            var lastEmitMs = System.currentTimeMillis()
            var lastEmitBytes = 0L

            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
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
