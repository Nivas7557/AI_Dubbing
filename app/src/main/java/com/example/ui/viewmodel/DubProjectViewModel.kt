// File: DubProjectViewModel.kt
// Purpose: Project-scoped ViewModel orchestrating Gemini analysis, Option 1/2 dub synthesis,
// clean BGM vocal suppression, ADR mic recording, Audio FX rack, batch edits, and MP4 export.
package com.example.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.ExoPlayer
import com.example.ai.AppCheckSetupException
import com.example.ai.rotateLocalDebugSecret
import com.example.data.local.DialogueSegmentEntity
import com.example.data.local.DubProjectEntity
import com.example.data.local.StudioSettings
import com.example.di.AppContainer
import com.example.domain.model.AudioFxPreset
import com.example.domain.model.AudioFxRackSettings
import com.example.domain.model.DubEngineMode
import com.example.domain.model.DubLanguage
import com.example.domain.model.EmotionTag
import com.example.domain.model.ModulationSettings
import com.example.domain.model.NeuralEngineTuning
import com.example.domain.model.NeuralTuningPreset
import com.example.domain.model.ProjectStatus
import com.example.domain.model.QuotaLimitInfo
import com.example.domain.model.SegmentWaveformData
import com.example.domain.model.StudioVoicePersona
import com.example.domain.model.VideoTelemetry
import com.example.domain.model.VoiceModulationProfile
import com.example.domain.model.WordContourShape
import com.example.domain.model.WordInflectionEffect
import com.example.domain.model.WordInflectionPoint
import com.example.domain.model.buildDefaultWordInflections
import com.example.domain.model.parseQuotaLimitError
import com.example.domain.model.decodeWordInflections
import com.example.domain.model.encodeWordInflections
import com.example.media.ActiveAudioTrack
import com.example.media.ExportState
import com.example.media.PlayerPlaybackState
import com.example.media.SpeakerAudioSpan
import com.example.media.TrackMixState
import com.example.media.VoxDubPlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
    data class Working(
        val stage: String,
        val progressPercent: Int,
        val isPaused: Boolean = false
    ) : PipelineUiState
    data class Error(
        val message: String,
        val debugToken: String? = null,
        val firebaseProjectId: String? = null,
        val quotaInfo: QuotaLimitInfo? = null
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

    val offlineModelsState = container.offlineModelManager.uiState

    fun getInstalledWhisperName(): String? = container.offlineModelManager.getInstalledWhisperBundle()?.first?.name

    fun hasPartialWhisperEncoderOnly(): Boolean = container.offlineModelManager.hasPartialWhisperEncoderOnly()

    private val _pipelineState = MutableStateFlow<PipelineUiState>(PipelineUiState.Idle)
    val pipelineState: StateFlow<PipelineUiState> = _pipelineState.asStateFlow()

    private val _exportState = MutableStateFlow<ExportState?>(null)
    val exportState: StateFlow<ExportState?> = _exportState.asStateFlow()

    private val _modulationState = MutableStateFlow(ModulationSettings())
    val modulationState: StateFlow<ModulationSettings> = _modulationState.asStateFlow()

    private val _selectedVoicePersona = MutableStateFlow(StudioVoicePersona.AUTO)
    val selectedVoicePersona: StateFlow<StudioVoicePersona> = _selectedVoicePersona.asStateFlow()

    private val _neuralTuning = MutableStateFlow(NeuralEngineTuning())
    val neuralTuning: StateFlow<NeuralEngineTuning> = _neuralTuning.asStateFlow()
    private var tuningPersistJob: Job? = null

    private val _audioFxRack = MutableStateFlow(AudioFxRackSettings())
    val audioFxRack: StateFlow<AudioFxRackSettings> = _audioFxRack.asStateFlow()
    private var fxPersistJob: Job? = null

    private val _modulationProfile = MutableStateFlow(VoiceModulationProfile())
    val modulationProfile: StateFlow<VoiceModulationProfile> = _modulationProfile.asStateFlow()
    private var modProfilePersistJob: Job? = null

    private val _studioNotice = MutableStateFlow<String?>(null)
    val studioNotice: StateFlow<String?> = _studioNotice.asStateFlow()

    // Remembers when the user switched to zero-quota offline TTS so Re-Render/Batch won't hit Gemini 429 again.
    private var lastUsedOfflineFallback: Boolean = false

    private var activePipelineJob: Job? = null
    @Volatile
    private var isPipelinePausedFlag: Boolean = false
    @Volatile
    private var isPipelineCancelledFlag: Boolean = false

    private fun updateWorkingState(stage: String, progressPercent: Int) {
        if (isPipelineCancelledFlag) return
        _pipelineState.value = PipelineUiState.Working(
            stage = stage,
            progressPercent = progressPercent.coerceIn(0, 100),
            isPaused = isPipelinePausedFlag
        )
    }

    private suspend fun awaitPipelineResumed() {
        while (isPipelinePausedFlag && !isPipelineCancelledFlag) {
            delay(150L)
        }
        if (isPipelineCancelledFlag) {
            throw CancellationException("Pipeline cancelled by user")
        }
    }

    private fun launchPipelineJob(block: suspend CoroutineScope.() -> Unit) {
        activePipelineJob?.cancel()
        isPipelinePausedFlag = false
        isPipelineCancelledFlag = false
        activePipelineJob = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (coroutineContext[Job] === activePipelineJob) {
                    activePipelineJob = null
                    isPipelinePausedFlag = false
                }
            }
        }
    }

    fun togglePausePipeline() {
        val current = _pipelineState.value as? PipelineUiState.Working ?: return
        val nextPaused = !isPipelinePausedFlag
        isPipelinePausedFlag = nextPaused
        _pipelineState.value = current.copy(isPaused = nextPaused)
        _studioNotice.value = if (nextPaused) {
            "Paused at ${current.progressPercent}%. Tap Play to continue."
        } else {
            "Resumed processing..."
        }
    }

    fun cancelPipeline() {
        isPipelinePausedFlag = false
        isPipelineCancelledFlag = true
        activePipelineJob?.cancel()
        activePipelineJob = null
        _pipelineState.value = PipelineUiState.Idle
        _studioNotice.value = "Process cancelled."
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            if (current.status == ProjectStatus.ANALYZING.name || current.status == ProjectStatus.SYNTHESIZING.name) {
                val hasSegments = container.projectRepository.getSegments(projectId).isNotEmpty()
                val resetStatus = when {
                    current.dubbedAudioPath != null || current.colabResultVideoPath != null -> ProjectStatus.READY.name
                    hasSegments -> ProjectStatus.SCRIPT_READY.name
                    else -> ProjectStatus.DRAFT.name
                }
                container.projectRepository.updateProject(current.copy(status = resetStatus))
            }
        }
    }

    fun clearStudioNotice() {
        _studioNotice.value = null
    }

    private suspend fun isOfflineRenderActive(): Boolean {
        val currentSettings = container.settingsRepository.settings.first()
        return lastUsedOfflineFallback || currentSettings.preferBuiltInMinorEngine
    }

    private val _segmentWaveforms = MutableStateFlow<Map<Long, SegmentWaveformData>>(emptyMap())
    val segmentWaveforms: StateFlow<Map<Long, SegmentWaveformData>> = _segmentWaveforms.asStateFlow()

    private val _timelineWaveforms = MutableStateFlow(com.example.audio.VideoMetadataInspector.TimelineWaveforms())
    val timelineWaveforms: StateFlow<com.example.audio.VideoMetadataInspector.TimelineWaveforms> = _timelineWaveforms.asStateFlow()

    private val _adrGuideFiles = MutableStateFlow<Map<Long, String>>(emptyMap())
    val adrGuideFiles: StateFlow<Map<Long, String>> = _adrGuideFiles.asStateFlow()

    private val _recordingAdrSegmentId = MutableStateFlow<Long?>(null)
    val recordingAdrSegmentId: StateFlow<Long?> = _recordingAdrSegmentId.asStateFlow()

    private val _actorSamplePath = MutableStateFlow<String?>(null)
    val actorSamplePath: StateFlow<String?> = _actorSamplePath.asStateFlow()

    private val _cleanBgmPath = MutableStateFlow<String?>(null)
    val cleanBgmPath: StateFlow<String?> = _cleanBgmPath.asStateFlow()

    private val _isIsolatingBgm = MutableStateFlow(false)
    val isIsolatingBgm: StateFlow<Boolean> = _isIsolatingBgm.asStateFlow()

    private val _isStereoBgmIsolated = MutableStateFlow(true)
    val isStereoBgmIsolated: StateFlow<Boolean> = _isStereoBgmIsolated.asStateFlow()

    private var bgmExtractJob: Job? = null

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
    private val _trackMixState = MutableStateFlow(TrackMixState())
    val trackMixState: StateFlow<TrackMixState> = _trackMixState.asStateFlow()
    private var playbackObserverStarted = false

    init {
        viewModelScope.launch {
            val initialSettings = container.settingsRepository.settings.first()
            _neuralTuning.value = initialSettings.neuralTuning
            _audioFxRack.value = initialSettings.audioFxRack
            _modulationProfile.value = initialSettings.modulationProfile
            val saved = container.projectRepository.getProject(projectId) ?: return@launch
            val mod = ModulationSettings(
                pitchShift = saved.pitchShift,
                throatDepth = saved.throatDepth,
                bgmBalance = saved.bgmBalance,
                lipOffsetMs = saved.lipOffsetMs
            )
            _modulationState.value = mod
            playerControllerInstance?.updateModulation(mod.bgmBalance, mod.pitchShift, mod.lipOffsetMs)

            val existingRef = File(container.appContext.filesDir, "speaker_refs/actor_ref_${projectId}.wav")
            if (existingRef.exists() && existingRef.length() > 100L) {
                _actorSamplePath.value = existingRef.absolutePath
            }
            val segIds = container.projectRepository.getSegments(projectId).map { it.id }
            _adrGuideFiles.value = container.micGuideRecorder.getExistingAdrMap(projectId, segIds)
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
        playerController.loadMedia(
            videoUriString = videoUriString,
            dubbedAudioPath = dubbedAudioPath,
            colabVideoPath = colabVideoPath,
            isolatedBgmPath = _cleanBgmPath.value
        )
        val mod = _modulationState.value
        playerController.updateModulation(mod.bgmBalance, mod.pitchShift, mod.lipOffsetMs)

        // Automatically isolate clean BGM (suppressing original actor voice) for local dubs
        if (colabVideoPath == null && _cleanBgmPath.value == null && bgmExtractJob?.isActive != true) {
            extractCleanBgmStem(videoUriString, dubbedAudioPath, forceRebuild = false)
        }
    }

    fun extractCleanBgmStem(
        videoUriString: String,
        dubbedAudioPath: String?,
        forceRebuild: Boolean = true
    ) {
        bgmExtractJob?.cancel()
        bgmExtractJob = viewModelScope.launch {
            _isIsolatingBgm.value = true
            val segs = container.projectRepository.getSegments(projectId)
            val result = container.bgmVocalSuppressor.extractCleanBgmWav(
                projectId = projectId,
                videoUriString = videoUriString,
                segments = segs,
                forceRebuild = forceRebuild
            )
            _isIsolatingBgm.value = false
            if (result != null) {
                _cleanBgmPath.value = result.bgmWavFile.absolutePath
                _isStereoBgmIsolated.value = result.isStereoMidSide
                playerControllerInstance?.loadMedia(
                    videoUriString = videoUriString,
                    dubbedAudioPath = dubbedAudioPath,
                    colabVideoPath = null,
                    isolatedBgmPath = result.bgmWavFile.absolutePath
                )
                loadTimelineWaveforms(forceRefresh = true)
            }
        }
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

    private fun pushTrackMixToPlayer(mixState: TrackMixState) {
        val spans = segments.value.map { SpeakerAudioSpan(it.startMs, it.endMs, it.speakerId) }
        playerControllerInstance?.updateTrackMixState(mixState, spans)
    }

    fun syncTimelineSpans(currentSegments: List<DialogueSegmentEntity>) {
        val spans = currentSegments.map { SpeakerAudioSpan(it.startMs, it.endMs, it.speakerId) }
        playerControllerInstance?.updateTrackMixState(_trackMixState.value, spans)
    }

    fun toggleTrackMute(trackKey: String) {
        val cur = _trackMixState.value
        val nextMuted = if (trackKey in cur.mutedTracks) cur.mutedTracks - trackKey else cur.mutedTracks + trackKey
        val nextSolo = if (trackKey in nextMuted) cur.soloTracks - trackKey else cur.soloTracks
        val next = cur.copy(mutedTracks = nextMuted, soloTracks = nextSolo)
        _trackMixState.value = next
        pushTrackMixToPlayer(next)
    }

    fun toggleTrackSolo(trackKey: String) {
        val cur = _trackMixState.value
        val nextSolo = if (trackKey in cur.soloTracks) cur.soloTracks - trackKey else cur.soloTracks + trackKey
        val nextMuted = if (trackKey in nextSolo) cur.mutedTracks - trackKey else cur.mutedTracks
        val next = cur.copy(mutedTracks = nextMuted, soloTracks = nextSolo)
        _trackMixState.value = next
        pushTrackMixToPlayer(next)
    }

    fun updateTrackVolume(trackKey: String, volume: Float) {
        val cur = _trackMixState.value
        val next = cur.copy(trackVolumes = cur.trackVolumes + (trackKey to volume.coerceIn(0f, 1.0f)))
        _trackMixState.value = next
        pushTrackMixToPlayer(next)
    }

    fun resetTimelineMix() {
        val next = TrackMixState()
        _trackMixState.value = next
        pushTrackMixToPlayer(next)
    }

    fun selectVoicePersona(persona: StudioVoicePersona) {
        _selectedVoicePersona.value = persona
    }

    fun updateNeuralTuning(tuning: NeuralEngineTuning) {
        val clamped = tuning.copy(
            timbreWarmth = tuning.timbreWarmth.coerceIn(0f, 1f),
            airPresence = tuning.airPresence.coerceIn(0f, 1f),
            breathTexture = tuning.breathTexture.coerceIn(0f, 1f),
            prosodyStrength = tuning.prosodyStrength.coerceIn(0f, 1.5f),
            formantPreserve = tuning.formantPreserve.coerceIn(0f, 1f),
            cloneDiffusionSteps = tuning.cloneDiffusionSteps.coerceIn(15, 50)
        )
        _neuralTuning.value = clamped
        tuningPersistJob?.cancel()
        tuningPersistJob = viewModelScope.launch {
            delay(150L)
            container.settingsRepository.updateNeuralTuning(clamped)
        }
    }

    fun applyNeuralTuningPreset(preset: NeuralTuningPreset) {
        _neuralTuning.value = preset.tuning
        tuningPersistJob?.cancel()
        tuningPersistJob = viewModelScope.launch {
            container.settingsRepository.updateNeuralTuning(preset.tuning)
        }
    }

    fun updateAudioFxRack(fx: AudioFxRackSettings) {
        val clamped = fx.copy(
            noiseReductionStrength = fx.noiseReductionStrength.coerceIn(0f, 1f),
            reverbRoomSize = fx.reverbRoomSize.coerceIn(0.1f, 1f),
            reverbWetMix = fx.reverbWetMix.coerceIn(0f, 0.85f),
            echoDelayMs = fx.echoDelayMs.coerceIn(60, 750),
            echoFeedback = fx.echoFeedback.coerceIn(0.05f, 0.75f),
            echoWetMix = fx.echoWetMix.coerceIn(0f, 0.85f)
        )
        _audioFxRack.value = clamped
        fxPersistJob?.cancel()
        fxPersistJob = viewModelScope.launch {
            delay(150L)
            container.settingsRepository.updateAudioFxRack(clamped)
        }
    }

    fun applyAudioFxPreset(preset: AudioFxPreset) {
        _audioFxRack.value = preset.settings
        fxPersistJob?.cancel()
        fxPersistJob = viewModelScope.launch {
            container.settingsRepository.updateAudioFxRack(preset.settings)
        }
    }

    fun applyFxRackAndReRender() {
        viewModelScope.launch {
            container.settingsRepository.updateAudioFxRack(_audioFxRack.value)
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
            synthesizeDubTrack(
                mode = activeMode,
                useOfflineFallback = isOfflineRenderActive()
            ) {}
        }
    }

    fun saveSegmentWordCurve(
        segmentId: Long,
        points: List<WordInflectionPoint>,
        reRenderAfterSave: Boolean = false
    ) {
        viewModelScope.launch {
            val seg = container.projectRepository.getSegments(projectId)
                .firstOrNull { it.id == segmentId } ?: return@launch
            val encoded = encodeWordInflections(points)
            container.projectRepository.updateSegment(
                seg.copy(inflectionCurveJson = encoded)
            )
            if (reRenderAfterSave) {
                val current = container.projectRepository.getProject(projectId) ?: return@launch
                val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                    .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
                synthesizeDubTrack(
                    mode = activeMode,
                    useOfflineFallback = isOfflineRenderActive()
                ) {}
            } else {
                _studioNotice.value = "Word pitch curve saved."
            }
        }
    }

    fun updateModulationProfile(profile: VoiceModulationProfile) {
        _modulationProfile.value = profile
        modProfilePersistJob?.cancel()
        modProfilePersistJob = viewModelScope.launch {
            delay(250)
            container.settingsRepository.updateModulationProfile(profile)
        }
    }

    fun reRenderWithActiveTuning() {
        viewModelScope.launch {
            container.settingsRepository.updateNeuralTuning(_neuralTuning.value)
            container.settingsRepository.updateModulationProfile(_modulationProfile.value)
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
            synthesizeDubTrack(
                mode = activeMode,
                useOfflineFallback = isOfflineRenderActive()
            ) {}
        }
    }

    fun loadSegmentWaveform(segment: DialogueSegmentEntity, forceRefresh: Boolean = false) {
        if (!forceRefresh && _segmentWaveforms.value.containsKey(segment.id)) return
        viewModelScope.launch {
            val current = project.value ?: container.projectRepository.getProject(projectId) ?: return@launch
            val data = container.metadataInspector.extractSegmentWaveform(
                dubbedAudioPath = current.dubbedAudioPath,
                colabVideoPath = current.colabResultVideoPath,
                originalVideoUriString = current.videoUri,
                startMs = segment.startMs,
                endMs = segment.endMs
            )
            _segmentWaveforms.value = _segmentWaveforms.value + (segment.id to data)
        }
    }

    private var timelineWaveformLoadedForKey: String? = null
    fun loadTimelineWaveforms(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            val current = project.value ?: container.projectRepository.getProject(projectId) ?: return@launch
            val key = "${current.videoUri}|${_cleanBgmPath.value}|${current.dubbedAudioPath}|${current.colabResultVideoPath}"
            if (!forceRefresh && timelineWaveformLoadedForKey == key && _timelineWaveforms.value.originalBars.isNotEmpty()) {
                return@launch
            }
            timelineWaveformLoadedForKey = key
            val dur = current.durationMs.coerceAtLeast(_playbackState.value.durationMs).coerceAtLeast(1000L)
            val peaks = container.metadataInspector.extractTimelineWaveforms(
                originalVideoUriString = current.videoUri,
                bgmWavPath = _cleanBgmPath.value,
                dubbedAudioPath = current.dubbedAudioPath,
                colabVideoPath = current.colabResultVideoPath,
                durationMs = dur,
                bucketCount = 180
            )
            _timelineWaveforms.value = peaks
        }
    }

    fun updateSegmentTiming(segmentId: Long, newStartMs: Long, newEndMs: Long) {
        viewModelScope.launch {
            val currentProj = project.value ?: container.projectRepository.getProject(projectId)
            val maxDur = (currentProj?.durationMs ?: 0L).coerceAtLeast(_playbackState.value.durationMs)
                .coerceAtLeast(newEndMs)
            val clampedStart = newStartMs.coerceIn(0L, (maxDur - 250L).coerceAtLeast(0L))
            val clampedEnd = newEndMs.coerceIn(clampedStart + 250L, maxDur)
            val seg = container.projectRepository.getSegments(projectId)
                .firstOrNull { it.id == segmentId } ?: return@launch
            if (seg.startMs == clampedStart && seg.endMs == clampedEnd) return@launch
            container.projectRepository.updateSegment(
                seg.copy(startMs = clampedStart, endMs = clampedEnd)
            )
            val updatedList = container.projectRepository.getSegments(projectId)
            syncTimelineSpans(updatedList)
        }
    }

    fun updateSegmentPitchScale(segmentId: Long, newPitchScale: Float) {
        val clamped = newPitchScale.coerceIn(0.75f, 1.35f)
        viewModelScope.launch {
            val seg = container.projectRepository.getSegments(projectId)
                .firstOrNull { it.id == segmentId } ?: return@launch
            val updatedCurve = decodeWordInflections(
                json = seg.inflectionCurveJson,
                fallbackText = seg.dubbedText,
                fallbackEmotion = EmotionTag.fromRaw(seg.emotion),
                fallbackPitch = clamped,
                fallbackEnergy = seg.energyLevel,
                fallbackSpeed = seg.speakingRate
            ).map { pt ->
                pt.copy(pitchMultiplier = clamped, endPitchMultiplier = clamped)
            }
            container.projectRepository.updateSegment(
                seg.copy(pitchScale = clamped, inflectionCurveJson = encodeWordInflections(updatedCurve))
            )
        }
    }

    fun updateSegmentSpeakingRate(segmentId: Long, newRate: Float) {
        val clamped = newRate.coerceIn(0.70f, 1.45f)
        viewModelScope.launch {
            val seg = container.projectRepository.getSegments(projectId)
                .firstOrNull { it.id == segmentId } ?: return@launch
            val updatedCurve = decodeWordInflections(
                json = seg.inflectionCurveJson,
                fallbackText = seg.dubbedText,
                fallbackEmotion = EmotionTag.fromRaw(seg.emotion),
                fallbackPitch = seg.pitchScale,
                fallbackEnergy = seg.energyLevel,
                fallbackSpeed = clamped
            ).map { pt ->
                pt.copy(startSpeed = clamped, endSpeed = clamped)
            }
            container.projectRepository.updateSegment(
                seg.copy(speakingRate = clamped, inflectionCurveJson = encodeWordInflections(updatedCurve))
            )
        }
    }

    fun toggleAdrRecording(segmentId: Long) {
        viewModelScope.launch {
            val active = _recordingAdrSegmentId.value
            if (active == segmentId) {
                val saved = container.micGuideRecorder.stopRecordingAndSave()
                _recordingAdrSegmentId.value = null
                if (saved != null) {
                    _adrGuideFiles.value = _adrGuideFiles.value + (segmentId to saved.absolutePath)
                }
            } else {
                if (active != null) {
                    val prevSaved = container.micGuideRecorder.stopRecordingAndSave()
                    if (prevSaved != null) {
                        _adrGuideFiles.value = _adrGuideFiles.value + (active to prevSaved.absolutePath)
                    }
                }
                val result = container.micGuideRecorder.startRecording(projectId, segmentId)
                if (result.isSuccess) {
                    _recordingAdrSegmentId.value = segmentId
                } else {
                    _recordingAdrSegmentId.value = null
                    _pipelineState.value = PipelineUiState.Error(
                        message = result.exceptionOrNull()?.localizedMessage
                            ?: "Could not start microphone recording."
                    )
                }
            }
        }
    }

    fun deleteAdrGuide(segmentId: Long) {
        viewModelScope.launch {
            if (_recordingAdrSegmentId.value == segmentId) {
                container.micGuideRecorder.stopRecordingAndSave()
                _recordingAdrSegmentId.value = null
            }
            container.micGuideRecorder.deleteAdrTake(projectId, segmentId)
            _adrGuideFiles.value = _adrGuideFiles.value - segmentId
        }
    }

    fun extractActorReferenceSample(preferredStartMs: Long = 0L, preferredEndMs: Long = 0L) {
        viewModelScope.launch {
            val current = container.projectRepository.getProject(projectId) ?: return@launch
            _pipelineState.value = PipelineUiState.Working("Auto-extracting cleanest actor voice sample...", 30)
            val file = container.metadataInspector.extractActorReferenceSampleWav(
                projectId = projectId,
                videoUriString = current.videoUri,
                preferredStartMs = preferredStartMs,
                preferredEndMs = preferredEndMs
            )
            if (file != null) {
                _actorSamplePath.value = file.absolutePath
                _pipelineState.value = PipelineUiState.Idle
            } else {
                _pipelineState.value = PipelineUiState.Error("Could not extract a clean vocal sample from this video.")
            }
        }
    }

    fun applyVoiceToAllCues(persona: StudioVoicePersona) {
        _selectedVoicePersona.value = persona
        viewModelScope.launch {
            val all = container.projectRepository.getSegments(projectId)
            val speakerLabel = if (persona == StudioVoicePersona.AUTO) {
                "Speaker 1"
            } else {
                "${persona.apiVoiceName} (${persona.gender.label})"
            }
            val updated = all.map { seg ->
                if (persona == StudioVoicePersona.AUTO && StudioVoicePersona.fromRaw(seg.speakerId) == null) {
                    seg
                } else {
                    seg.copy(speakerId = speakerLabel)
                }
            }
            if (updated.isNotEmpty()) {
                container.projectRepository.replaceSegments(projectId, updated)
                val offline = isOfflineRenderActive()
                _studioNotice.value = if (offline) {
                    "Voice set to ${persona.displayName} (${persona.gender.label}) for ${updated.size} cues. (Offline TTS uses 1 system voice; switch to Gemini/Colab for cast voices.)"
                } else {
                    "Voice updated to $speakerLabel on all ${updated.size} cues. Tap Re-Render All to bake."
                }
            }
        }
    }

    fun applyEmotionToAllCues(emotion: EmotionTag, applyDefaults: Boolean) {
        viewModelScope.launch {
            val all = container.projectRepository.getSegments(projectId)
            val updated = all.map { seg ->
                val pitch = if (applyDefaults) emotion.defaultPitch else seg.pitchScale
                val speed = if (applyDefaults) emotion.defaultSpeed else seg.speakingRate
                val energy = if (applyDefaults) emotion.defaultEnergy else seg.energyLevel
                val curveJson = if (applyDefaults || seg.inflectionCurveJson.isNotBlank()) {
                    encodeWordInflections(
                        buildDefaultWordInflections(
                            text = seg.dubbedText,
                            emotion = emotion,
                            basePitch = pitch,
                            baseEnergy = energy,
                            baseSpeed = speed
                        )
                    )
                } else {
                    ""
                }
                seg.copy(
                    emotion = emotion.name,
                    pitchScale = pitch,
                    speakingRate = speed,
                    energyLevel = energy,
                    inflectionCurveJson = curveJson
                )
            }
            if (updated.isNotEmpty()) {
                container.projectRepository.replaceSegments(projectId, updated)
                val offline = isOfflineRenderActive()
                if (offline) {
                    _studioNotice.value = "Applied ${emotion.label} to ${updated.size} cues — re-baking offline audio..."
                    val current = container.projectRepository.getProject(projectId) ?: return@launch
                    val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                        .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
                    synthesizeDubTrack(activeMode, useOfflineFallback = true) {}
                } else {
                    _studioNotice.value = "Applied ${emotion.label} to all ${updated.size} cues. Tap Re-Render All to bake."
                }
            }
        }
    }

    fun applyPitchToAllCues(pitch: Float) {
        val clamped = pitch.coerceIn(0.75f, 1.35f)
        updatePitchShift(clamped)
        viewModelScope.launch {
            val all = container.projectRepository.getSegments(projectId)
            val updated = all.map { seg ->
                val existing = decodeWordInflections(
                    json = seg.inflectionCurveJson,
                    fallbackText = seg.dubbedText,
                    fallbackEmotion = EmotionTag.fromRaw(seg.emotion),
                    fallbackPitch = clamped,
                    fallbackEnergy = seg.energyLevel,
                    fallbackSpeed = seg.speakingRate
                ).map { pt ->
                    pt.copy(pitchMultiplier = clamped, endPitchMultiplier = clamped)
                }
                seg.copy(
                    pitchScale = clamped,
                    inflectionCurveJson = encodeWordInflections(existing)
                )
            }
            if (updated.isNotEmpty()) {
                container.projectRepository.replaceSegments(projectId, updated)
                val offline = isOfflineRenderActive()
                val label = String.format(java.util.Locale.US, "%.2fx", clamped)
                if (offline) {
                    _studioNotice.value = "Pitch $label applied to ${updated.size} cues — re-baking offline audio..."
                    val current = container.projectRepository.getProject(projectId) ?: return@launch
                    val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                        .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
                    synthesizeDubTrack(activeMode, useOfflineFallback = true) {}
                } else {
                    _studioNotice.value = "Pitch $label applied to all ${updated.size} cues. Tap Re-Render All to bake."
                }
            }
        }
    }

    fun applySpeedToAllCues(speed: Float) {
        val clamped = speed.coerceIn(0.70f, 1.45f)
        viewModelScope.launch {
            val all = container.projectRepository.getSegments(projectId)
            val updated = all.map { seg ->
                val existing = decodeWordInflections(
                    json = seg.inflectionCurveJson,
                    fallbackText = seg.dubbedText,
                    fallbackEmotion = EmotionTag.fromRaw(seg.emotion),
                    fallbackPitch = seg.pitchScale,
                    fallbackEnergy = seg.energyLevel,
                    fallbackSpeed = clamped
                ).map { pt ->
                    pt.copy(startSpeed = clamped, endSpeed = clamped)
                }
                seg.copy(
                    speakingRate = clamped,
                    inflectionCurveJson = encodeWordInflections(existing)
                )
            }
            if (updated.isNotEmpty()) {
                container.projectRepository.replaceSegments(projectId, updated)
                val offline = isOfflineRenderActive()
                val label = String.format(java.util.Locale.US, "%.2fx", clamped)
                if (offline) {
                    _studioNotice.value = "Speed $label applied to ${updated.size} cues — re-baking offline audio..."
                    val current = container.projectRepository.getProject(projectId) ?: return@launch
                    val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                        .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
                    synthesizeDubTrack(activeMode, useOfflineFallback = true) {}
                } else {
                    _studioNotice.value = "Speed $label applied to all ${updated.size} cues. Tap Re-Render All to bake."
                }
            }
        }
    }

    fun applyContourToAllCues(shape: WordContourShape) {
        viewModelScope.launch {
            val all = container.projectRepository.getSegments(projectId)
            val updated = all.map { seg ->
                val curve = decodeWordInflections(
                    json = seg.inflectionCurveJson,
                    fallbackText = seg.dubbedText,
                    fallbackEmotion = EmotionTag.fromRaw(seg.emotion),
                    fallbackPitch = seg.pitchScale,
                    fallbackEnergy = seg.energyLevel,
                    fallbackSpeed = seg.speakingRate
                ).map { pt ->
                    when (shape) {
                        WordContourShape.ATTACK_DROP -> pt.copy(
                            contourShape = shape,
                            effect = WordInflectionEffect.LOUD_PEAK,
                            endEffect = WordInflectionEffect.SLOW_HEAVY,
                            pitchMultiplier = 1.18f,
                            endPitchMultiplier = 0.86f,
                            loudness = 0.95f,
                            endLoudness = 0.46f,
                            startSpeed = 1.28f,
                            endSpeed = 0.74f
                        )
                        WordContourShape.RISE_SWELL -> pt.copy(
                            contourShape = shape,
                            effect = WordInflectionEffect.SLOW_HEAVY,
                            endEffect = WordInflectionEffect.LOUD_PEAK,
                            pitchMultiplier = 0.88f,
                            endPitchMultiplier = 1.22f,
                            loudness = 0.50f,
                            endLoudness = 0.98f,
                            startSpeed = 0.76f,
                            endSpeed = 1.24f
                        )
                        WordContourShape.EXPONENTIAL, WordContourShape.LINEAR, WordContourShape.S_CURVE -> pt.copy(
                            contourShape = shape,
                            endPitchMultiplier = (pt.pitchMultiplier + 0.14f).coerceAtMost(1.35f),
                            endLoudness = (pt.loudness + 0.15f).coerceAtMost(1.0f),
                            endSpeed = (pt.startSpeed + 0.18f).coerceAtMost(1.45f)
                        )
                        WordContourShape.STEADY -> pt.copy(
                            contourShape = shape,
                            endPitchMultiplier = pt.pitchMultiplier,
                            endLoudness = pt.loudness,
                            endSpeed = pt.startSpeed,
                            endEffect = pt.effect
                        )
                    }
                }
                seg.copy(inflectionCurveJson = encodeWordInflections(curve))
            }
            if (updated.isNotEmpty()) {
                container.projectRepository.replaceSegments(projectId, updated)
                val offline = isOfflineRenderActive()
                if (offline) {
                    _studioNotice.value = "${shape.label} curve applied to ${updated.size} cues — re-baking offline audio..."
                    val current = container.projectRepository.getProject(projectId) ?: return@launch
                    val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                        .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
                    synthesizeDubTrack(activeMode, useOfflineFallback = true) {}
                } else {
                    _studioNotice.value = "${shape.label} curve applied to all ${updated.size} cues. Tap Re-Render All to bake."
                }
            }
        }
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
            container.settingsRepository.updateDefaultEngineMode(mode.name)
        }
    }

    fun updatePreferBuiltInMinorEngine(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.updatePreferBuiltInMinorEngine(enabled)
        }
    }

    fun updateSegment(segment: DialogueSegmentEntity) {
        viewModelScope.launch {
            container.projectRepository.updateSegment(segment)
        }
    }

    fun analyzeWithGemini(targetLanguage: DubLanguage) {
        launchPipelineJob {
            val current = container.projectRepository.getProject(projectId) ?: return@launchPipelineJob
            updateWorkingState("Inspecting video acoustics & lip gaps...", 15)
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

                _pipelineState.value = PipelineUiState.Working("Extracting clean audio & visual expression cues...", 35)
                val audioPayload = container.metadataInspector.prepareAudioFirstPayloadForGemini(
                    uri = videoUri,
                    expectedDurationMs = current.durationMs
                )
                val keyframes = container.metadataInspector.extractPreviewKeyframes(
                    uri = videoUri,
                    durationMs = current.durationMs,
                    maxFrames = 3
                )

                val telemetry = VideoTelemetry(
                    durationMs = current.durationMs,
                    width = current.width,
                    height = current.height,
                    fps = current.fps,
                    hasAudio = audioPayload.mimeType.startsWith("audio/"),
                    estimatedPitchHz = current.detectedPitchHz,
                    voiceProfileLabel = current.voiceProfileSummary.ifBlank { "Expressive Vocalist" },
                    detectedPausesCount = audioPayload.detectedPausesCount.coerceAtLeast(1)
                )

                awaitPipelineResumed()
                updateWorkingState(
                    "Translating dialogue to ${targetLanguage.displayName} (${audioPayload.speechWindows.size} bursts, ${keyframes.size} frames)...",
                    60
                )
                val analysis = container.geminiDubbingService.analyzeAndGenerateLipTimedDub(
                    projectId = projectId,
                    mediaBytes = audioPayload.mediaBytes,
                    mimeType = audioPayload.mimeType,
                    telemetry = telemetry,
                    targetLanguage = targetLanguage,
                    speechWindows = audioPayload.speechWindows,
                    videoFrames = keyframes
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
                    firebaseProjectId = appCheckErr?.firebaseProjectId,
                    quotaInfo = parseQuotaLimitError(msg)
                )
            }
        }
    }

    // Generates a fresh debug App Check token to escape Firebase's 'Too many attempts.' throttle.
    fun resetAppCheckDebugToken(onRotated: (String) -> Unit) {
        val newToken = rotateLocalDebugSecret(container.appContext)
        if (!newToken.isNullOrBlank()) {
            val currentErr = _pipelineState.value as? PipelineUiState.Error
            _pipelineState.value = PipelineUiState.Error(
                message = "New Debug Token generated for project '${currentErr?.firebaseProjectId ?: "ai-dubbing-a94f7"}'. " +
                    "Copy it, add it under Firebase Console -> App Check -> Apps -> shree.audio.aidubbing -> Manage debug tokens, then restart the app once.",
                debugToken = newToken,
                firebaseProjectId = currentErr?.firebaseProjectId ?: "ai-dubbing-a94f7"
            )
            onRotated(newToken)
        }
    }

    // Builds frame-aligned cues and transcribes real speech offline via Whisper ONNX when installed.
    fun buildOfflineAcousticCues(targetLanguage: DubLanguage) {
        launchPipelineJob {
            val current = container.projectRepository.getProject(projectId) ?: return@launchPipelineJob
            container.offlineModelManager.refreshInventory()
            val whisperBundle = container.offlineModelManager.getInstalledWhisperBundle()
            val partialWhisperOnly = container.offlineModelManager.hasPartialWhisperEncoderOnly()
            updateWorkingState(
                if (whisperBundle != null) {
                    "Extracting audio & speech bursts for ${whisperBundle.first.name}..."
                } else {
                    "Scanning extracted audio for speech bursts (0 quota)..."
                },
                20
            )
            try {
                val videoFile = File(current.videoUri)
                val videoUri = if (videoFile.exists()) Uri.fromFile(videoFile) else Uri.parse(current.videoUri)
                val extracted = container.metadataInspector.extractAudioSamplesAndWindows(
                    uri = videoUri,
                    expectedDurationMs = current.durationMs
                )
                val safeDurationMs = current.durationMs.coerceAtLeast(1000L)
                val validWindows = extracted.speechWindows
                    .filter { it.startMs < safeDurationMs - 250L }
                    .map { w ->
                        val s = w.startMs.coerceIn(0L, (safeDurationMs - 300L).coerceAtLeast(0L))
                        val e = w.endMs.coerceIn(s + 300L, safeDurationMs)
                        w.copy(startMs = s, endMs = e)
                    }

                var transcribedCount = 0
                val langCounts = mutableMapOf<String, Int>()
                val preferredSrc = current.sourceLanguage.takeUnless {
                    it.isBlank() || it.equals("auto", true) || it.startsWith("auto-", true)
                }

                val createdSegments = if (validWindows.isNotEmpty()) {
                    val out = ArrayList<DialogueSegmentEntity>(validWindows.size)
                    validWindows.forEachIndexed { idx, w ->
                        val durSec = ((w.endMs - w.startMs).coerceAtLeast(250L)) / 1000.0
                        var spokenText = ""

                        awaitPipelineResumed()
                        coroutineContext.ensureActive()

                        if (whisperBundle != null && extracted.pcmSamples.isNotEmpty()) {
                            val pct = 25 + (((idx + 1).toFloat() / validWindows.size.coerceAtLeast(1)) * 68f).toInt()
                            updateWorkingState(
                                "Transcribing burst ${idx + 1}/${validWindows.size} offline (${whisperBundle.first.tierLabel})...",
                                pct
                            )
                            val sr = extracted.sampleRate
                            // Add a small 120ms pre/post pad so leading/trailing consonants aren't clipped.
                            val padSamples = (sr * 0.12).toInt()
                            val sIdx = (((w.startMs / 1000.0) * sr).toInt() - padSamples)
                                .coerceIn(0, (extracted.pcmSamples.size - 1).coerceAtLeast(0))
                            val eIdx = (((w.endMs / 1000.0) * sr).toInt() + padSamples)
                                .coerceIn((sIdx + 1).coerceAtMost(extracted.pcmSamples.size), extracted.pcmSamples.size)
                            val slice = if (eIdx > sIdx) extracted.pcmSamples.copyOfRange(sIdx, eIdx) else ShortArray(0)

                            if (slice.isNotEmpty()) {
                                val (enc, dec, tok) = whisperBundle.second
                                val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                    container.whisperOnnxEngine.transcribeWindow(
                                        encoderFile = enc,
                                        decoderFile = dec,
                                        tokenizerFile = tok,
                                        pcmSamples = slice,
                                        sampleRate = sr,
                                        preferredLangCode = preferredSrc
                                    )
                                }
                                if (res.text.isNotBlank()) {
                                    spokenText = res.text
                                    transcribedCount++
                                    if (res.detectedLangCode.isNotBlank()) {
                                        langCounts[res.detectedLangCode] = (langCounts[res.detectedLangCode] ?: 0) + 1
                                    }
                                }
                            }
                        }

                        val estSyllables = if (spokenText.isNotBlank()) {
                            spokenText.split(Regex("\\s+")).count { it.isNotBlank() }.coerceAtLeast(2) * 2
                        } else {
                            6
                        }

                        out.add(
                            DialogueSegmentEntity(
                                projectId = projectId,
                                orderIndex = idx,
                                startMs = w.startMs,
                                endMs = w.endMs,
                                speakerId = if (w.avgPitchHz > 175f) "Speaker 1 (Female)" else "Speaker 1",
                                originalText = spokenText.ifBlank {
                                    "Speech burst #${idx + 1} (${String.format(java.util.Locale.US, "%.1fs", durSec)})"
                                },
                                dubbedText = "",
                                syllableCount = estSyllables,
                                emotion = when (w.tempoHint) {
                                    "intense/fast" -> EmotionTag.INTENSE.name
                                    "soft/intimate" -> EmotionTag.SERENE.name
                                    "steady/dense" -> EmotionTag.COMMANDING.name
                                    else -> EmotionTag.NEUTRAL.name
                                },
                                pitchScale = (w.avgPitchHz / current.detectedPitchHz.coerceAtLeast(90f)).coerceIn(0.84f, 1.18f),
                                speakingRate = if (w.tempoHint == "intense/fast") 1.10f else 1.0f,
                                pauseBeforeMs = if (idx == 0) 0 else (w.startMs - validWindows[idx - 1].endMs).toInt().coerceAtLeast(0),
                                energyLevel = w.peakRms.coerceIn(0.35f, 1.0f)
                            )
                        )
                    }
                    out
                } else {
                    listOf(
                        DialogueSegmentEntity(
                            projectId = projectId,
                            orderIndex = 0,
                            startMs = 0L,
                            endMs = current.durationMs.coerceAtMost(4000L),
                            speakerId = "Speaker 1",
                            originalText = "Full clip cue 1",
                            dubbedText = "",
                            syllableCount = 6,
                            emotion = EmotionTag.NEUTRAL.name,
                            pitchScale = 1.0f,
                            speakingRate = 1.0f,
                            pauseBeforeMs = 0,
                            energyLevel = 0.75f
                        )
                    )
                }

                val detectedSource = langCounts.maxByOrNull { it.value }?.key ?: current.sourceLanguage
                container.projectRepository.replaceSegments(projectId, createdSegments)
                container.projectRepository.updateProject(
                    current.copy(
                        sourceLanguage = detectedSource,
                        targetLanguageCode = targetLanguage.isoCode,
                        status = ProjectStatus.SCRIPT_READY.name,
                        errorMessage = null
                    )
                )
                _pipelineState.value = PipelineUiState.Idle
                _studioNotice.value = when {
                    whisperBundle != null && transcribedCount > 0 ->
                        "Transcribed $transcribedCount/${createdSegments.size} cues offline (${whisperBundle.first.name})! Tap Translate Offline (${targetLanguage.displayName}) next."
                    whisperBundle != null ->
                        "Detected ${createdSegments.size} bursts, but Whisper returned blank text (try Whisper Base/Small or clearer audio)."
                    partialWhisperOnly ->
                        "Whisper decoder & tokenizer missing! Open Offline AI Brains -> tap Retry Download to enable live offline speech-to-text."
                    else ->
                        "Found ${createdSegments.size} timing bursts. Download 'Whisper Tiny • Live STT' in Offline AI Brains to convert speech to real text."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Offline acoustic cue extraction failed", e)
                _pipelineState.value = PipelineUiState.Error(
                    e.localizedMessage ?: "Failed to extract offline speech cues."
                )
            }
        }
    }

    // Translates existing script cue lines on-device using ML Kit Translate (0 Gemini quota / 0 App Check).
    fun translateCuesOffline(sourceLangCode: String, targetLanguage: DubLanguage) {
        launchPipelineJob {
            val current = container.projectRepository.getProject(projectId) ?: return@launchPipelineJob
            val currentSegments = container.projectRepository.getSegments(projectId)
            if (currentSegments.isEmpty()) {
                _studioNotice.value = "Detect audio cues or add script lines first before translating offline."
                return@launchPipelineJob
            }
            val hasRealText = currentSegments.any { seg ->
                val raw = seg.originalText.trim()
                raw.isNotBlank() &&
                    !raw.startsWith("Speech burst #", ignoreCase = true) &&
                    !raw.startsWith("Full clip cue", ignoreCase = true)
            }
            if (!hasRealText) {
                _studioNotice.value = "Tap Edit on a cue to enter spoken words (or run Gemini / Whisper STT), then translate offline!"
                return@launchPipelineJob
            }
            updateWorkingState(
                "Re-translating ${currentSegments.size} lines to ${targetLanguage.displayName} (Offline ML Kit)...",
                25
            )
            val result = container.offlineTranslatorService.translateSegmentsOffline(
                segments = currentSegments,
                sourceCodeOrName = sourceLangCode,
                targetCodeOrName = targetLanguage.isoCode,
                onProgress = { done, total ->
                    val pct = 25 + ((done.toFloat() / total.coerceAtLeast(1)) * 70).toInt()
                    updateWorkingState(
                        "Re-translated $done/$total lines (${targetLanguage.displayName})...",
                        pct
                    )
                }
            )
            result.fold(
                onSuccess = { translated ->
                    container.projectRepository.replaceSegments(projectId, translated)
                    container.projectRepository.updateProject(
                        current.copy(
                            targetLanguageCode = targetLanguage.isoCode,
                            status = ProjectStatus.SCRIPT_READY.name,
                            errorMessage = null
                        )
                    )
                    _pipelineState.value = PipelineUiState.Idle
                    val updatedCount = translated.zip(currentSegments).count { (n, o) -> n.dubbedText != o.dubbedText }
                    _studioNotice.value = if (updatedCount > 0) {
                        "Re-translated $updatedCount lines to ${targetLanguage.displayName}. Tap Bake to hear the updated voice!"
                    } else {
                        "Script synced for ${targetLanguage.displayName}. Tap Bake to preview voice."
                    }
                },
                onFailure = { err ->
                    _pipelineState.value = PipelineUiState.Error(
                        err.localizedMessage ?: "Offline ML Kit translation failed. Download the language pack in Settings -> AI Brains."
                    )
                }
            )
        }
    }

    fun synthesizeDubTrack(
        mode: DubEngineMode,
        useOfflineFallback: Boolean = false,
        onReady: () -> Unit
    ) {
        launchPipelineJob {
            val current = container.projectRepository.getProject(projectId) ?: return@launchPipelineJob
            val currentSegments = container.projectRepository.getSegments(projectId)
            if (currentSegments.isEmpty()) {
                _pipelineState.value = PipelineUiState.Error(
                    "Run Gemini Lip-Timed Analysis first so dialogue cues are ready."
                )
                return@launchPipelineJob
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
                            "Link your GPU worker URL (Colab / Kaggle / HF / PC) in Option 2 Bridge first, or switch to Option 1."
                        )
                        return@launchPipelineJob
                    }
                    val localFile = File(current.videoUri)
                    require(localFile.exists()) { "Source video file is missing from app storage." }

                    var refFile = _actorSamplePath.value?.let { File(it) }?.takeIf { it.exists() }
                    if (refFile == null) {
                        updateWorkingState("Auto-extracting clean actor voice sample...", 6)
                        refFile = container.metadataInspector.extractActorReferenceSampleWav(
                            projectId = projectId,
                            videoUriString = current.videoUri
                        )
                        if (refFile != null) _actorSamplePath.value = refFile.absolutePath
                    }

                    val adrMap = container.micGuideRecorder.getExistingAdrMap(projectId, currentSegments.map { it.id })
                    _adrGuideFiles.value = adrMap

                    val resultVideo = container.colabWorkerClient.runColabDubbingJob(
                        baseUrl = studioSettings.colabServerUrl,
                        projectId = projectId,
                        localVideoFile = localFile,
                        targetLanguageCode = language.isoCode,
                        enableVisualLipSync = studioSettings.enableVisualLipSyncOnColab,
                        preserveBgm = studioSettings.preserveOriginalBgm,
                        segments = currentSegments,
                        neuralTuning = _neuralTuning.value,
                        audioFxRack = _audioFxRack.value,
                        referenceSampleWav = refFile,
                        adrGuideFiles = adrMap,
                        cloneEngine = studioSettings.gpuCloneEngine,
                        isPaused = { isPipelinePausedFlag },
                        isCancelled = { isPipelineCancelledFlag },
                        awaitIfPaused = { awaitPipelineResumed() },
                        onProgress = { stage, pct ->
                            updateWorkingState(stage, pct)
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
                    val studioSettings = container.settingsRepository.settings.first()
                    val useLocalMinorEngine = useOfflineFallback || studioSettings.preferBuiltInMinorEngine
                    lastUsedOfflineFallback = useLocalMinorEngine
                    val activeOnnx = if (useLocalMinorEngine) container.offlineModelManager.getActiveOnnxFiles() else null
                    val usingOnnxBrain = activeOnnx != null && container.onnxPiperEngine.canRunModel(activeOnnx.first, activeOnnx.second)
                    val label = when {
                        usingOnnxBrain -> "Native ONNX Brain: ${container.offlineModelManager.getActiveModelDisplayName()}..."
                        useLocalMinorEngine -> "Chunked Minor Offline Engine (0 quota)..."
                        else -> "Batching Gemini Neural Studio Voice..."
                    }
                    updateWorkingState(label, 20)
                    val adrMap = container.micGuideRecorder.getExistingAdrMap(projectId, currentSegments.map { it.id })
                    _adrGuideFiles.value = adrMap

                    val wavFile = container.onDeviceSynthesizer.synthesizeDubbedAudioTrack(
                        projectId = projectId,
                        totalDurationMs = current.durationMs,
                        segments = currentSegments,
                        targetLanguage = language,
                        speakerBasePitchHz = current.detectedPitchHz,
                        speakerVoiceSummary = current.voiceProfileSummary,
                        modulation = modulation,
                        preferredVoice = _selectedVoicePersona.value,
                        neuralTuning = _neuralTuning.value,
                        adrGuideFiles = adrMap,
                        useOfflineTtsFallback = useLocalMinorEngine,
                        fxRack = _audioFxRack.value,
                        modulationProfile = _modulationProfile.value,
                        videoFps = current.fps,
                        activeOnnxModelFile = activeOnnx?.first,
                        activeOnnxConfigFile = activeOnnx?.second,
                        onSegmentProgress = { done, total ->
                            val pct = 20 + ((done.toFloat() / total.coerceAtLeast(1)) * 75).toInt()
                            updateWorkingState(
                                when {
                                    usingOnnxBrain -> "ONNX Brain frame-aligned cue $done/$total..."
                                    useLocalMinorEngine -> "Offline chunked cue $done/$total..."
                                    else -> "Studio voice ready: $done/$total cues..."
                                },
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
                _segmentWaveforms.value = emptyMap()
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
                    firebaseProjectId = appCheckErr?.firebaseProjectId,
                    quotaInfo = parseQuotaLimitError(msg)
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
                val activeMode = runCatching { DubEngineMode.valueOf(current.engineMode) }
                    .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
                synthesizeDubTrack(
                    mode = activeMode,
                    useOfflineFallback = isOfflineRenderActive()
                ) {}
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
                bgmBalance = bgmBalance,
                isolatedBgmPath = _cleanBgmPath.value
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
        container.micGuideRecorder.release()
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
