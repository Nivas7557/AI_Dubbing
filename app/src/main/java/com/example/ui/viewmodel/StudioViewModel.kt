// File: StudioViewModel.kt
// Purpose: Activity-scoped ViewModel managing project list CRUD, video import telemetry,
// default engine mode selection, and Option 2 remote GPU server health checks/settings.
package com.example.ui.viewmodel

import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.DubProjectEntity
import com.example.data.local.StudioSettings
import com.example.data.models.OfflineModelSpec
import com.example.data.models.OfflineModelsUiState
import com.example.di.AppContainer
import com.example.domain.model.DubLanguage
import com.example.domain.model.ProjectStatus
import com.example.domain.model.VoiceModulationProfile
import com.example.network.ColabHealthResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "StudioViewModel"

sealed interface ColabConnectionState {
    data object Idle : ColabConnectionState
    data object Testing : ColabConnectionState
    data class Connected(
        val health: ColabHealthResponse,
        val latencyMs: Long,
        val checkedAtMs: Long
    ) : ColabConnectionState
    data class Failed(val error: String, val checkedAtMs: Long = System.currentTimeMillis()) : ColabConnectionState
}

sealed interface ImportState {
    data object Idle : ImportState
    data object Importing : ImportState
    data class Error(val message: String) : ImportState
}

class StudioViewModel(private val container: AppContainer) : ViewModel() {

    val projects: StateFlow<List<DubProjectEntity>> = container.projectRepository.allProjects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<StudioSettings> = container.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioSettings())

    private val _colabState = MutableStateFlow<ColabConnectionState>(ColabConnectionState.Idle)
    val colabState: StateFlow<ColabConnectionState> = _colabState.asStateFlow()

    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _importState.asStateFlow()

    val offlineModelsState: StateFlow<OfflineModelsUiState> = container.offlineModelManager.uiState
    val downloadedTranslateLangs: StateFlow<Set<String>> = container.offlineTranslatorService.downloadedLangCodes
    val downloadingTranslateLangs: StateFlow<Set<String>> = container.offlineTranslatorService.downloadingLangCodes

    private val _isPreviewingMinorEngine = MutableStateFlow(false)
    val isPreviewingMinorEngine: StateFlow<Boolean> = _isPreviewingMinorEngine.asStateFlow()

    private var previewPlayer: MediaPlayer? = null
    private var modPersistJob: Job? = null

    init {
        viewModelScope.launch {
            val savedActive = container.settingsRepository.settings.first().activeOfflineModelId
            container.offlineModelManager.refreshInventory(preferredActiveId = savedActive)
            container.offlineTranslatorService.refreshDownloadedModels()
        }
    }

    fun importPickedVideo(uri: Uri, onProjectCreated: (Long) -> Unit) {
        viewModelScope.launch {
            _importState.value = ImportState.Importing
            try {
                val savedFile = container.metadataInspector.copyUriToAppStorage(uri)
                val localUri = Uri.fromFile(savedFile)
                val telemetry = container.metadataInspector.inspectVideo(localUri)
                val currentSettings = container.settingsRepository.settings.first()
                val title = "Clip ${projects.value.size + 1}"

                val projectId = container.projectRepository.createProject(
                    DubProjectEntity(
                        title = title,
                        videoUri = savedFile.absolutePath,
                        durationMs = telemetry.durationMs,
                        width = telemetry.width,
                        height = telemetry.height,
                        fps = telemetry.fps,
                        targetLanguageCode = currentSettings.defaultTargetLanguageCode,
                        engineMode = currentSettings.defaultEngineMode,
                        status = ProjectStatus.DRAFT.name,
                        detectedPitchHz = telemetry.estimatedPitchHz,
                        voiceProfileSummary = telemetry.voiceProfileLabel
                    )
                )
                _importState.value = ImportState.Idle
                onProjectCreated(projectId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to import picked video", e)
                _importState.value = ImportState.Error(
                    e.localizedMessage ?: "Could not load selected video."
                )
            }
        }
    }

    fun clearImportError() {
        _importState.value = ImportState.Idle
    }

    fun deleteProject(projectId: Long) {
        viewModelScope.launch {
            container.projectRepository.deleteProject(projectId)
        }
    }

    fun saveAndTestColabUrl(url: String) {
        viewModelScope.launch {
            val trimmed = url.trim().trimEnd('/')
            container.settingsRepository.updateColabServerUrl(trimmed)
            if (trimmed.isBlank()) {
                _colabState.value = ColabConnectionState.Idle
                return@launch
            }
            _colabState.value = ColabConnectionState.Testing
            val result = container.colabWorkerClient.testConnection(trimmed)
            _colabState.value = result.fold(
                onSuccess = {
                    ColabConnectionState.Connected(
                        health = it.health,
                        latencyMs = it.latencyMs,
                        checkedAtMs = it.checkedAtMs
                    )
                },
                onFailure = {
                    ColabConnectionState.Failed(
                        error = it.localizedMessage ?: "Connection failed."
                    )
                }
            )
        }
    }

    fun checkColabStatus() {
        viewModelScope.launch {
            val currentUrl = container.settingsRepository.settings.first().colabServerUrl.trim().trimEnd('/')
            if (currentUrl.isBlank()) {
                _colabState.value = ColabConnectionState.Failed("Paste a Google Colab tunnel URL first.")
                return@launch
            }
            saveAndTestColabUrl(currentUrl)
        }
    }

    fun updateColabOptions(enableVisualLipSync: Boolean, preserveOriginalBgm: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.updateColabOptions(enableVisualLipSync, preserveOriginalBgm)
        }
    }

    fun updateDefaultTargetLanguage(languageCode: String) {
        viewModelScope.launch {
            container.settingsRepository.updateDefaultTargetLanguage(languageCode)
        }
    }

    fun updateDefaultEngineMode(modeName: String) {
        viewModelScope.launch {
            container.settingsRepository.updateDefaultEngineMode(modeName)
        }
    }

    fun updatePreferBuiltInMinorEngine(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.updatePreferBuiltInMinorEngine(enabled)
        }
    }

    fun updateModulationProfile(profile: VoiceModulationProfile) {
        modPersistJob?.cancel()
        modPersistJob = viewModelScope.launch {
            container.settingsRepository.updateModulationProfile(profile)
        }
    }

    fun updateDefaultContourShape(shapeName: String) {
        viewModelScope.launch {
            container.settingsRepository.updateDefaultContourShape(shapeName)
        }
    }

    fun updateGpuCloneEngine(engineId: String) {
        viewModelScope.launch {
            container.settingsRepository.updateGpuCloneEngine(engineId)
        }
    }

    fun refreshTranslatePacks() {
        viewModelScope.launch {
            container.offlineTranslatorService.refreshDownloadedModels()
        }
    }

    fun downloadTranslatePack(langCode: String, displayName: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val res = container.offlineTranslatorService.downloadLanguagePack(langCode)
            res.fold(
                onSuccess = { onResult("$displayName offline translation pack ready (~30 MB)!") },
                onFailure = { err -> onResult(err.localizedMessage ?: "Failed to download $displayName pack.") }
            )
        }
    }

    fun deleteTranslatePack(langCode: String, displayName: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val res = container.offlineTranslatorService.deleteLanguagePack(langCode)
            res.fold(
                onSuccess = { onResult("Removed $displayName offline translation pack.") },
                onFailure = { err -> onResult(err.localizedMessage ?: "Failed to remove pack.") }
            )
        }
    }

    fun selectActiveOfflineModel(modelId: String) {
        container.offlineModelManager.setActiveModel(modelId)
        viewModelScope.launch {
            container.settingsRepository.updateActiveOfflineModel(modelId)
        }
    }

    fun downloadCatalogModel(spec: OfflineModelSpec, onResult: (String) -> Unit) {
        val job = viewModelScope.launch {
            val res = container.offlineModelManager.downloadCatalogModel(spec)
            res.fold(
                onSuccess = {
                    if (spec.stage == com.example.data.models.OfflineModelStage.TTS_VOICE) {
                        selectActiveOfflineModel(spec.id)
                        onResult("${spec.name} downloaded & active offline!")
                    } else {
                        onResult("${spec.name} saved offline (${spec.tierLabel} ${spec.stage.badge}).")
                    }
                },
                onFailure = { err ->
                    if (err !is kotlinx.coroutines.CancellationException) {
                        onResult(err.localizedMessage ?: "Model download failed.")
                    }
                }
            )
        }
        container.offlineModelManager.trackJob(spec.id, job)
    }

    fun pauseModelDownload(modelId: String) {
        container.offlineModelManager.pauseDownload(modelId)
    }

    fun pauseAllModelDownloads() {
        container.offlineModelManager.pauseAllDownloads()
    }

    fun resumeModelDownload(spec: OfflineModelSpec, onResult: (String) -> Unit) {
        downloadCatalogModel(spec, onResult)
    }

    fun cancelModelDownload(modelId: String) {
        container.offlineModelManager.cancelDownload(modelId)
    }

    fun downloadCustomEngine(name: String, url: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val res = container.offlineModelManager.downloadCustomEngine(name, url)
            res.fold(
                onSuccess = { spec ->
                    selectActiveOfflineModel(spec.id)
                    onResult("Saved custom engine: ${spec.name}")
                },
                onFailure = { err ->
                    if (err !is kotlinx.coroutines.CancellationException) {
                        onResult(err.localizedMessage ?: "Custom engine download failed.")
                    }
                }
            )
        }
    }

    fun importLocalCustomModel(uri: Uri, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val res = container.offlineModelManager.importLocalCustomModel(uri)
            res.fold(
                onSuccess = { spec ->
                    selectActiveOfflineModel(spec.id)
                    onResult("Imported offline model: ${spec.name}")
                },
                onFailure = { err ->
                    onResult(err.localizedMessage ?: "Could not import model file.")
                }
            )
        }
    }

    fun deleteOfflineModel(modelId: String) {
        viewModelScope.launch {
            container.offlineModelManager.deleteModel(modelId)
            container.settingsRepository.updateActiveOfflineModel(
                container.offlineModelManager.uiState.value.activeModelId
            )
        }
    }

    fun previewBuiltInMinorVoice(
        language: DubLanguage,
        profile: VoiceModulationProfile,
        onStatus: (String) -> Unit
    ) {
        if (_isPreviewingMinorEngine.value) return
        viewModelScope.launch {
            _isPreviewingMinorEngine.value = true
            try {
                val sample = when (language) {
                    DubLanguage.TELUGU -> "నమస్కారం! ఇది వోక్స్ డబ్ ఆఫ్ లైన్ వాయిస్ టెస్ట్."
                    DubLanguage.HINDI -> "नमस्ते! यह वॉक्स डब ऑफलाइन आवाज़ परीक्षण है।"
                    DubLanguage.TAMIL -> "வணக்கம்! இது ஆஃப்லைன் குரல் சோதனை."
                    else -> "Hello! This is the VoxDub minor offline engine with live modulation."
                }
                val onnxFiles = container.offlineModelManager.getActiveOnnxFiles()
                val wav = container.onDeviceSynthesizer.previewBuiltInMinorVoice(
                    sampleText = sample,
                    language = language,
                    profile = profile,
                    onnxModelFile = onnxFiles?.first,
                    onnxConfigFile = onnxFiles?.second
                )
                if (!wav.exists() || wav.length() <= 44L) {
                    onStatus("No offline voice pack installed for ${language.displayName}. Tap 'System Packs' or download a Piper ONNX model!")
                    _isPreviewingMinorEngine.value = false
                    return@launch
                }
                if (onnxFiles != null) {
                    onStatus("Playing via Native ONNX Brain: ${container.offlineModelManager.getActiveModelDisplayName()}")
                }
                previewPlayer?.release()
                previewPlayer = MediaPlayer().apply {
                    setDataSource(wav.absolutePath)
                    setOnCompletionListener {
                        it.release()
                        previewPlayer = null
                        _isPreviewingMinorEngine.value = false
                    }
                    setOnErrorListener { mp, _, _ ->
                        mp.release()
                        previewPlayer = null
                        _isPreviewingMinorEngine.value = false
                        true
                    }
                    prepare()
                    start()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Minor offline engine preview failed", e)
                _isPreviewingMinorEngine.value = false
                onStatus(e.localizedMessage ?: "Preview failed.")
            }
        }
    }

    override fun onCleared() {
        runCatching { previewPlayer?.release() }
        previewPlayer = null
        super.onCleared()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StudioViewModel(container) as T
        }
    }
}
