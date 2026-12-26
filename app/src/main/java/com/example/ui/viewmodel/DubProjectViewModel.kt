package com.example.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.ExoPlayer
import com.example.ai.AppCheckSetupException
import com.example.data.local.DialogueSegmentEntity
import com.example.data.local.DubProjectEntity
import com.example.data.local.StudioSettings
import com.example.di.AppContainer
import com.example.domain.model.DubEngineMode
import com.example.domain.model.DubLanguage
import com.example.domain.model.ModulationSettings
import com.example.domain.model.ProjectStatus
import com.example.domain.model.StudioVoicePersona
import com.example.domain.model.VideoTelemetry
import com.example.media.ActiveAudioTrack
import com.example.media.ExportState
import com.example.media.PlayerPlaybackState
import com.example.media.VoxDubPlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

private const val TAG = "DubProjectViewModel"

sealed interface PipelineUiState {
    data object Idle : PipelineUiState
    data class Working(val stage: String, val progressPercent: Int) : PipelineUiState
    data class Error(
        val message: String,
        val debugToken: String? = null,
        val firebaseProjectId: String? = null
    ) : PipelineUiState
}

class DubProjectViewModel(
    private val projectId: Long,
    private val container: AppContainer
) : ViewModel() {

    val project: StateFlow<DubProjectEntity?> = container.projectRepository.observeProject(projectId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val segments: StateFlow<List<DialogueSegmentEntity>> =
        container.projectRepository.observeSegments(projectId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<StudioSettings> = container.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioSettings())

    private val _pipelineState = MutableStateFlow<PipelineUiState>(PipelineUiState.Idle)
    val pipelineState: StateFlow<PipelineUiState> = _pipelineState.asStateFlow()

    private val _exportState = MutableStateFlow<ExportState?>(null)
    val exportState: StateFlow<ExportState?> = _exportState.asStateFlow()

    private val _modulationState = MutableStateFlow(ModulationSettings())
    val modulationState: StateFlow<ModulationSettings> = _modulationState.asStateFlow()

    private val _selectedVoicePersona = MutableStateFlow(StudioVoicePersona.AUTO)
    val selectedVoicePersona: StateFlow<StudioVoicePersona> = _selectedVoicePersona.asStateFlow()

    private var playerControllerInstance: VoxDubPlayerController? = null
    private val playerController: VoxDubPlayerController
        get() = playerControllerInstance ?: VoxDubPlayerController(
            context = container.appContext,
            scope = viewModelScope
        ).also { controller ->
            playerControllerInstance = controller
            val mod = _modulationState.value
            controller.updateModulation(mod.bgmBalance, mod.pitchShift, mod.lipOffsetMs)
        }

    val videoPlayer: ExoPlayer
        get() = playerController.videoPlayer

    private val _playbackState = MutableStateFlow(PlayerPlaybackState())
    val playbackState: StateFlow<PlayerPlaybackState> = _playbackState.asStateFlow()
    private var playbackObserverStarted = false

    init {
        viewModelScope.launch {
            val saved = container.projectRepository.getProject(projectId) ?: return@launch
            val mod = ModulationSettings(
                pitchShift = saved.pitchShift,
                throatDepth = saved.throatDepth,
                bgmBalance = saved.bgmBalance,
                lipOffsetMs = saved.lipOffsetMs
            )
            _modulationState.value = mod
            playerControllerInstance?.updateModulation(mod.bgmBalance, mod.pitchShift, mod.lipOffsetMs)
        }
    }

    private fun ensurePlaybackObserver() {
        if (playbackObserverStarted) return
        playbackObserverStarted = true
        val controller = playerController
        viewModelScope.launch {
            controller.playbackState.collect { state ->
                _playbackState.value = state
            }
        }
    }

    fun loadPlayerMedia(
        videoUriString: String,
        dubbedAudioPath: String?,
        colabVideoPath: String?
    ) {
        ensurePlaybackObserver()
        playerController.loadMedia(videoUriString, dubbedAudioPath, colabVideoPath)
        val mod = _modulationState.value
        playerController.updateModulation(mod.bgmBalance, mod.pitchShift, mod.lipOffsetMs)
    }

    fun togglePlayPause() {
        ensurePlaybackObserver()
        playerController.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        ensurePlaybackObserver()
        playerController.seekTo(positionMs)
    }

    fun skipBy(deltaMs: Long) {
        ensurePlaybackObserver()
        val state = _playbackState.value
        val maxDur = state.durationMs.coerceAtLeast(0L)
        val target = if (maxDur > 0L) {
            (state.currentPositionMs + deltaMs).coerceIn(0L, maxDur)
        } else {
            (state.currentPositionMs + deltaMs).coerceAtLeast(0L)
        }
        playerController.seekTo(target)
    }

    fun setActiveTrack(track: ActiveAudioTrack) {
        ensurePlaybackObserver()
        playerController.setActiveTrack(track)
    }

    fun updatePitchShift(pitch: Float) {
        val next = _modulationState.value.copy(pitchShift = pitch.coerceIn(0.75f, 1.35f))
        _modulationState.value = next
        playerControllerInstance?.updateModulation(next.bgmBalance, next.pitchShift, next.lipOffsetMs)
    }

    fun updateThroatDepth(depth: Float) {
        _modulationState.value = _modulationState.value.copy(throatDepth = depth.coerceIn(0f, 1f))
    }

    fun updateBgmBalance(bgm: Float) {
        val next = _modulationState.value.copy(bgmBalance = bgm.coerceIn(0f, 1f))
        _modulationState.value = next
        playerControllerInstance?.updateModulation(next.bgmBalance, next.pitchShift, next.lipOffsetMs)
    }

    fun updateLipOffsetMs(offsetMs: Int) {
        val next = _modulationState.value.copy(lipOffsetMs = offsetMs.coerceIn(-300, 300))
        _modulationState.value = next
        playerControllerInstance?.updateModulation(next.bgmBalance, next.pitchShift, next.lipOffsetMs)
    }

    fun selectVoicePersona(persona: StudioVoicePersona) {
        _selectedVoicePersona.value = persona
    }

    fun updateTargetLanguage(language: DubLanguage) {
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            container.projectRepository.updateProject(
                current.copy(targetLanguageCode = language.isoCode)
            )
            container.settingsRepository.updateDefaultTargetLanguage(language.isoCode)
        }
    }

    fun updateEngineMode(mode: DubEngineMode) {
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            container.projectRepository.updateProject(current.copy(engineMode = mode.name))
        }
    }

    fun updateSegment(segment: DialogueSegmentEntity) {
        viewModelScope.launch {
            container.projectRepository.updateSegment(segment)
        }
    }

    fun analyzeWithGemini(targetLanguage: DubLanguage) {
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            _pipelineState.value = PipelineUiState.Working("Inspecting video acoustics & lip gaps...", 15)
            container.projectRepository.updateProject(
                current.copy(
                    status = ProjectStatus.ANALYZING.name,
                    targetLanguageCode = targetLanguage.isoCode,
                    errorMessage = null
                )
            )
            try {
                val videoFile = File(current.videoUri)
                val videoUri = if (videoFile.exists()) Uri.fromFile(videoFile) else Uri.parse(current.videoUri)
                val telemetry = VideoTelemetry(
                    durationMs = current.durationMs,
                    width = current.width,
                    height = current.height,
                    fps = current.fps,
                    hasAudio = true,
                    estimatedPitchHz = current.detectedPitchHz,
                    voiceProfileLabel = current.voiceProfileSummary.ifBlank { "Expressive Vocalist" },
                    detectedPausesCount = 2
                )

                _pipelineState.value = PipelineUiState.Working("Preparing media stream for Gemini...", 35)
                val (payloadBytes, mimeType) = container.metadataInspector.prepareMediaPayloadForGemini(videoUri)

                _pipelineState.value = PipelineUiState.Working(
                    "Gemini analyzing emotion, pauses & lip timing...",
                    60
                )
                val analysis = container.geminiDubbingService.analyzeAndGenerateLipTimedDub(
                    projectId = projectId,
                    mediaBytes = payloadBytes,
                    mimeType = mimeType,
                    telemetry = telemetry,
                    targetLanguage = targetLanguage
                )

                container.projectRepository.replaceSegments(projectId, analysis.segments)
                val latest = container.projectRepository.getProject(projectId) ?: current
                container.projectRepository.updateProject(
                    latest.copy(
                        sourceLanguage = analysis.detectedSourceLanguage,
                        voiceProfileSummary = analysis.speakerVoiceSummary,
                        status = ProjectStatus.SCRIPT_READY.name,
                        errorMessage = null
                    )
                )
                _pipelineState.value = PipelineUiState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini dubbing analysis failed", e)
                val msg = e.localizedMessage ?: "Gemini analysis failed."
                val latest = container.projectRepository.getProject(projectId) ?: current
                container.projectRepository.updateProject(
                    latest.copy(status = ProjectStatus.FAILED.name, errorMessage = msg)
                )
                val appCheckErr = e as? AppCheckSetupException
                _pipelineState.value = PipelineUiState.Error(
                    message = msg,
                    debugToken = appCheckErr?.debugToken,
                    firebaseProjectId = appCheckErr?.firebaseProjectId
                )
            }
        }
    }

    fun synthesizeDubTrack(mode: DubEngineMode, onReady: () -> Unit) {
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            val currentSegments = container.projectRepository.getSegments(projectId)
            if (currentSegments.isEmpty()) {
                _pipelineState.value = PipelineUiState.Error(
                    "Run Gemini Lip-Timed Analysis first so dialogue cues are ready."
                )
                return@launch
            }

            val language = DubLanguage.fromCodeOrName(current.targetLanguageCode)
            val modulation = ModulationSettings(
                pitchShift = current.pitchShift,
                throatDepth = current.throatDepth,
                bgmBalance = current.bgmBalance,
                lipOffsetMs = current.lipOffsetMs
            )

            container.projectRepository.updateProject(
                current.copy(status = ProjectStatus.SYNTHESIZING.name, engineMode = mode.name, errorMessage = null)
            )

            try {
                if (mode == DubEngineMode.COLAB_GPU_PRO) {
                    val studioSettings = container.settingsRepository.settings.first()
                    if (studioSettings.colabServerUrl.isBlank()) {
                        _pipelineState.value = PipelineUiState.Error(
                            "Link your Free Colab GPU URL in Colab Bridge first, or switch to Built-in Gemini + DSP mode."
                        )
                        return@launch
                    }
                    val localFile = File(current.videoUri)
                    require(localFile.exists()) { "Source video file is missing from app storage." }

                    val resultVideo = container.colabWorkerClient.runColabDubbingJob(
                        baseUrl = studioSettings.colabServerUrl,
                        projectId = projectId,
                        localVideoFile = localFile,
                        targetLanguageCode = language.isoCode,
                        enableVisualLipSync = studioSettings.enableVisualLipSyncOnColab,
                        preserveBgm = studioSettings.preserveOriginalBgm,
                        segments = currentSegments,
                        onProgress = { stage, pct ->
                            _pipelineState.value = PipelineUiState.Working(stage, pct)
                        }
                    )

                    val latest = container.projectRepository.getProject(projectId) ?: current
                    container.projectRepository.updateProject(
                        latest.copy(
                            colabResultVideoPath = resultVideo.absolutePath,
                            status = ProjectStatus.READY.name,
                            errorMessage = null
                        )
                    )
                } else {
                    _pipelineState.value = PipelineUiState.Working("Synthesizing Gemini Neural Studio Voice...", 20)
                    val wavFile = container.onDeviceSynthesizer.synthesizeDubbedAudioTrack(
                        projectId = projectId,
                        totalDurationMs = current.durationMs,
                        segments = currentSegments,
                        targetLanguage = language,
                        speakerBasePitchHz = current.detectedPitchHz,
                        modulation = modulation,
                        preferredVoice = _selectedVoicePersona.value,
                        onSegmentProgress = { done, total ->
                            val pct = 20 + ((done.toFloat() / total.coerceAtLeast(1)) * 75).toInt()
                            _pipelineState.value = PipelineUiState.Working(
                                "Generating Gemini Neural Voice cue $done/$total...",
                                pct
                            )
                        }
                    )

                    val latest = container.projectRepository.getProject(projectId) ?: current
                    container.projectRepository.updateProject(
                        latest.copy(
                            dubbedAudioPath = wavFile.absolutePath,
                            colabResultVideoPath = null,
                            status = ProjectStatus.READY.name,
                            errorMessage = null
                        )
                    )
                }
                _pipelineState.value = PipelineUiState.Idle
                onReady()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Dub synthesis failed", e)
                val msg = e.localizedMessage ?: "Dub synthesis failed."
                val latest = container.projectRepository.getProject(projectId) ?: current
                container.projectRepository.updateProject(
                    latest.copy(status = ProjectStatus.FAILED.name, errorMessage = msg)
                )
                val appCheckErr = e as? AppCheckSetupException
                _pipelineState.value = PipelineUiState.Error(
                    message = msg,
                    debugToken = appCheckErr?.debugToken,
                    firebaseProjectId = appCheckErr?.firebaseProjectId
                )
            }
        }
    }

    fun saveAndApplyModulation(modulation: ModulationSettings, reRenderWav: Boolean) {
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            container.projectRepository.updateProject(
                current.copy(
                    pitchShift = modulation.pitchShift,
                    throatDepth = modulation.throatDepth,
                    bgmBalance = modulation.bgmBalance,
                    lipOffsetMs = modulation.lipOffsetMs
                )
            )
            if (reRenderWav) {
                synthesizeDubTrack(DubEngineMode.ON_DEVICE_GEMINI) {}
            }
        }
    }

    fun exportFinalMp4(bgmBalance: Float) {
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            container.mp4ExportManager.exportDubbedMp4(
                title = current.title,
                originalVideoUri = current.videoUri,
                dubbedAudioPath = current.dubbedAudioPath,
                colabVideoPath = current.colabResultVideoPath,
                bgmBalance = bgmBalance
            ).collect { state ->
                _exportState.value = state
                if (state is ExportState.Success) {
                    val latest = container.projectRepository.getProject(projectId) ?: current
                    container.projectRepository.updateProject(
                        latest.copy(exportedMp4Path = state.localPath)
                    )
                }
            }
        }
    }

    fun dismissExportState() {
        _exportState.value = null
    }

    fun dismissPipelineError() {
        _pipelineState.value = PipelineUiState.Idle
    }

    override fun onCleared() {
        playerControllerInstance?.release()
        playerControllerInstance = null
        super.onCleared()
    }

    class Factory(
        private val projectId: Long,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DubProjectViewModel(projectId, container) as T
        }
    }
}
