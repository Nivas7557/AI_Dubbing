// File: StudioViewModel.kt
// Purpose: Activity-scoped ViewModel managing project list CRUD, video import telemetry,
// default engine mode selection, and Option 2 remote GPU server health checks/settings.
package com.example.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.DubProjectEntity
import com.example.data.local.StudioSettings
import com.example.di.AppContainer
import com.example.domain.model.ProjectStatus
import com.example.network.ColabHealthResponse
import kotlinx.coroutines.CancellationException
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

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StudioViewModel(container) as T
        }
    }
}
