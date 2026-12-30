// File: PlayerLabScreen.kt
// Purpose: Dubbing Player Lab featuring a frozen video preview deck at the top and
// bottom navigation tabs (Cues, Mixer, FX Rack, Pitch, Batch) for non-scrolling editing.
package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.DubEngineMode
import com.example.media.ExportState
import com.example.ui.components.AdvancedModulationPanel
import com.example.ui.components.AudioFxRackCard
import com.example.ui.components.BatchStudioMasterCard
import com.example.ui.components.DialogueCueCard
import com.example.ui.components.FrozenVideoPreviewDeck
import com.example.ui.components.FullscreenVideoPreviewDialog
import com.example.ui.components.MultiTrackTimelineCard
import com.example.ui.components.NeuralEngineTuningCard
import com.example.ui.components.OpenSourceOfflineModelsCard
import com.example.ui.components.QuotaLimitBannerCard
import com.example.ui.components.WordPitchCurveEditorCard
import com.example.ui.viewmodel.DubProjectViewModel
import com.example.ui.viewmodel.PipelineUiState

private enum class StudioTab(
    val label: String,
    val icon: ImageVector
) {
    CUES("Cues", StudioIcons.Subtitles),
    MIXER("Timeline", StudioIcons.Tune),
    FX("FX Rack", StudioIcons.GraphicEq),
    PITCH("Pitch", StudioIcons.ShowChart),
    BATCH("Batch", StudioIcons.LibraryAddCheck)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerLabScreen(
    viewModel: DubProjectViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val project by viewModel.project.collectAsStateWithLifecycle()
    val segments by viewModel.segments.collectAsStateWithLifecycle()
    val pipelineState by viewModel.pipelineState.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val modulation by viewModel.modulationState.collectAsStateWithLifecycle()
    val modulationProfile by viewModel.modulationProfile.collectAsStateWithLifecycle()
    val audioFxRack by viewModel.audioFxRack.collectAsStateWithLifecycle()
    val neuralTuning by viewModel.neuralTuning.collectAsStateWithLifecycle()
    val selectedVoicePersona by viewModel.selectedVoicePersona.collectAsStateWithLifecycle()
    val segmentWaveforms by viewModel.segmentWaveforms.collectAsStateWithLifecycle()
    val timelineWaveforms by viewModel.timelineWaveforms.collectAsStateWithLifecycle()
    val adrGuideFiles by viewModel.adrGuideFiles.collectAsStateWithLifecycle()
    val recordingAdrSegmentId by viewModel.recordingAdrSegmentId.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val trackMixState by viewModel.trackMixState.collectAsStateWithLifecycle()
    val isIsolatingBgm by viewModel.isIsolatingBgm.collectAsStateWithLifecycle()
    val isStereoBgmIsolated by viewModel.isStereoBgmIsolated.collectAsStateWithLifecycle()
    val studioNotice by viewModel.studioNotice.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val currentProject = project ?: return
    var activeTab by rememberSaveable { mutableStateOf(StudioTab.CUES) }
    var isPreviewFullscreen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(studioNotice) {
        val message = studioNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearStudioNotice()
    }

    val activeSubtitleText by remember(segments, playbackState.currentPositionMs) {
        derivedStateOf {
            val pos = playbackState.currentPositionMs
            segments.firstOrNull { pos in it.startMs..it.endMs }?.dubbedText
        }
    }

    LaunchedEffect(
        currentProject.videoUri,
        currentProject.dubbedAudioPath,
        currentProject.colabResultVideoPath
    ) {
        viewModel.loadPlayerMedia(
            videoUriString = currentProject.videoUri,
            dubbedAudioPath = currentProject.dubbedAudioPath,
            colabVideoPath = currentProject.colabResultVideoPath
        )
    }

    LaunchedEffect(segments) {
        viewModel.syncTimelineSpans(segments)
    }

    LaunchedEffect(activeTab, currentProject.videoUri, currentProject.dubbedAudioPath) {
        if (activeTab == StudioTab.MIXER) {
            viewModel.loadTimelineWaveforms()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = currentProject.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (currentProject.colabResultVideoPath != null) {
                                "GPU Cloned Studio"
                            } else {
                                "VoxDub Studio · ${segments.size} cues"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("player_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Dub Console"
                        )
                    }
                },
                actions = {
                    if (currentProject.colabResultVideoPath == null) {
                        FilledTonalButton(
                            onClick = { viewModel.saveAndApplyModulation(modulation, reRenderWav = true) },
                            enabled = pipelineState !is PipelineUiState.Working,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .padding(end = 6.dp)
                                .testTag("rerender_audio_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.AutoFixHigh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Bake", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Button(
                        onClick = { viewModel.exportFinalMp4(modulation.bgmBalance) },
                        enabled = exportState !is ExportState.Progress,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .padding(end = 8.dp)
                            .testTag("export_mp4_button")
                    ) {
                        Icon(
                            imageVector = StudioIcons.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Export", style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("player_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Open Studio Settings & Models",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp
            ) {
                StudioTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label
                            )
                        },
                        label = {
                            Text(
                                text = tab.label,
                                maxLines = 1,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        modifier = Modifier.testTag("studio_tab_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isWideScreen = maxWidth >= 720.dp

            val deckContent: @Composable (Modifier) -> Unit = { deckMod ->
                Column(modifier = deckMod) {
                    FrozenVideoPreviewDeck(
                        videoPlayer = viewModel.videoPlayer,
                        playbackState = playbackState,
                        fallbackVideoWidth = currentProject.width,
                        fallbackVideoHeight = currentProject.height,
                        isFullscreenOpen = isPreviewFullscreen,
                        activeSubtitleText = activeSubtitleText,
                        isColabRemuxed = currentProject.colabResultVideoPath != null,
                        isIsolatingBgm = isIsolatingBgm,
                        isStereoBgmIsolated = isStereoBgmIsolated,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onSkipBy = viewModel::skipBy,
                        onSeekTo = viewModel::seekTo,
                        onSelectTrack = viewModel::setActiveTrack,
                        onReIsolateBgm = {
                            viewModel.extractCleanBgmStem(
                                videoUriString = currentProject.videoUri,
                                dubbedAudioPath = currentProject.dubbedAudioPath,
                                forceRebuild = true
                            )
                        },
                        onMaximize = { isPreviewFullscreen = true }
                    )

                    // Slim inline status banners (only shown when active)
                    if (exportState != null) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                            ExportStatusBanner(
                                state = exportState!!,
                                onShareUri = { uri ->
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "video/mp4"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Dubbed Video"))
                                },
                                onDismiss = { viewModel.dismissExportState() }
                            )
                        }
                    }

                    when (val pState = pipelineState) {
                        is PipelineUiState.Working -> {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Text(pState.stage, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    LinearProgressIndicator(
                                        progress = { pState.progressPercent / 100f },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                        is PipelineUiState.Error -> {
                            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                                if (pState.quotaInfo != null) {
                                    QuotaLimitBannerCard(
                                        quotaInfo = pState.quotaInfo,
                                        onRetryOfflineTts = {
                                            viewModel.synthesizeDubTrack(
                                                mode = DubEngineMode.ON_DEVICE_GEMINI,
                                                useOfflineFallback = true,
                                                onReady = {}
                                            )
                                        },
                                        onSwitchToGpuMode = {
                                            viewModel.updateEngineMode(DubEngineMode.COLAB_GPU_PRO)
                                            viewModel.dismissPipelineError()
                                        },
                                        onDismiss = { viewModel.dismissPipelineError() }
                                    )
                                } else {
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(10.dp)
                                        ) {
                                            Text(
                                                text = pState.message,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            if (!pState.debugToken.isNullOrBlank()) {
                                                Button(
                                                    onClick = {
                                                        viewModel.synthesizeDubTrack(
                                                            mode = DubEngineMode.ON_DEVICE_GEMINI,
                                                            useOfflineFallback = true,
                                                            onReady = {}
                                                        )
                                                    },
                                                    modifier = Modifier
                                                        .height(48.dp)
                                                        .testTag("player_bake_offline_button")
                                                ) {
                                                    Text("Bake Offline")
                                                }
                                                Spacer(modifier = Modifier.width(6.dp))
                                            }
                                            FilledTonalButton(
                                                onClick = { viewModel.dismissPipelineError() },
                                                modifier = Modifier.height(48.dp)
                                            ) {
                                                Text("Dismiss")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        PipelineUiState.Idle -> Unit
                    }
                }
            }

            val workspaceContent: @Composable (Modifier) -> Unit = { workMod ->
                Crossfade(
                    targetState = activeTab,
                    label = "studio_tab_crossfade",
                    modifier = workMod
                ) { tab ->
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        when (tab) {
                            StudioTab.CUES -> {
                                if (segments.isEmpty()) {
                                    item {
                                        EmptyTabNotice("No dialogue cues yet. Run Gemini analysis from the Dub Console first.")
                                    }
                                } else {
                                    items(segments, key = { it.id }) { segment ->
                                        val active = playbackState.currentPositionMs in segment.startMs..segment.endMs
                                        DialogueCueCard(
                                            segment = segment,
                                            isActiveNow = active,
                                            hasAdrGuide = adrGuideFiles.containsKey(segment.id),
                                            isRecordingAdr = recordingAdrSegmentId == segment.id,
                                            onToggleAdrRecord = { viewModel.toggleAdrRecording(segment.id) },
                                            onDeleteAdrGuide = { viewModel.deleteAdrGuide(segment.id) },
                                            onEditSegment = { updated -> viewModel.updateSegment(updated) },
                                            modifier = Modifier.clickable { viewModel.seekTo(segment.startMs) }
                                        )
                                    }
                                }
                            }

                            StudioTab.MIXER -> {
                                item {
                                    MultiTrackTimelineCard(
                                        durationMs = currentProject.durationMs.coerceAtLeast(playbackState.durationMs),
                                        currentPositionMs = playbackState.currentPositionMs,
                                        videoFps = currentProject.fps,
                                        segments = segments,
                                        hasCleanBgm = playbackState.hasCleanBgm,
                                        mixState = trackMixState,
                                        waveforms = timelineWaveforms,
                                        isPlaying = playbackState.isPlaying,
                                        onSeekTo = viewModel::seekTo,
                                        onToggleMute = viewModel::toggleTrackMute,
                                        onToggleSolo = viewModel::toggleTrackSolo,
                                        onVolumeChange = viewModel::updateTrackVolume,
                                        onResetMix = viewModel::resetTimelineMix,
                                        onCueClick = { cue -> viewModel.seekTo(cue.startMs) },
                                        onUpdateSegmentTiming = viewModel::updateSegmentTiming,
                                        onUpdateSegmentPitch = viewModel::updateSegmentPitchScale,
                                        onUpdateSegmentSpeed = viewModel::updateSegmentSpeakingRate,
                                        onOpenCurveEditor = { activeTab = StudioTab.PITCH }
                                    )
                                }
                                item {
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        shape = MaterialTheme.shapes.medium
                                    ) {
                                        Column(
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(16.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "Live Voice & Clean BGM Mixer",
                                                    style = MaterialTheme.typography.titleMedium
                                                )
                                                FilledTonalButton(
                                                    onClick = {
                                                        viewModel.updateBgmBalance(0.35f)
                                                        viewModel.updatePitchShift(1.0f)
                                                        viewModel.updateThroatDepth(0f)
                                                        viewModel.updateLipOffsetMs(0)
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                                    shape = RoundedCornerShape(50),
                                                    modifier = Modifier
                                                        .height(48.dp)
                                                        .testTag("mixer_reset_button")
                                                ) {
                                                    Text("Reset", style = MaterialTheme.typography.labelMedium)
                                                }
                                            }
                                            ModulationSliderRow(
                                                label = "Clean BGM Level (No Original Voice)",
                                                valueLabel = "${(modulation.bgmBalance * 100).toInt()}%",
                                                value = modulation.bgmBalance,
                                                range = 0f..1f,
                                                onValueChange = viewModel::updateBgmBalance
                                            )
                                            ModulationSliderRow(
                                                label = "Live Vocal Pitch",
                                                valueLabel = "${String.format("%.2f", modulation.pitchShift)}x",
                                                value = modulation.pitchShift,
                                                range = 0.75f..1.35f,
                                                onValueChange = viewModel::updatePitchShift
                                            )
                                            ModulationSliderRow(
                                                label = "Throat Depth (Bass Resonance)",
                                                valueLabel = "${(modulation.throatDepth * 100).toInt()}%",
                                                value = modulation.throatDepth,
                                                range = 0f..1f,
                                                onValueChange = viewModel::updateThroatDepth
                                            )
                                            ModulationSliderRow(
                                                label = "Lip-Sync Timing Offset",
                                                valueLabel = "${if (modulation.lipOffsetMs >= 0) "+" else ""}${modulation.lipOffsetMs} ms",
                                                value = modulation.lipOffsetMs.toFloat(),
                                                range = -300f..300f,
                                                onValueChange = { viewModel.updateLipOffsetMs(it.toInt()) }
                                            )
                                        }
                                    }
                                }
                                item {
                                    AdvancedModulationPanel(
                                        profile = modulationProfile,
                                        onUpdateProfile = viewModel::updateModulationProfile,
                                        title = "Advanced Voice Modulation",
                                        subtitle = "Continuous pitch (st), speed, mood, energy, formant & vibrato",
                                        initiallyExpanded = true,
                                        isBusy = pipelineState is PipelineUiState.Working,
                                        applyButtonLabel = "Re-Bake with Modulation",
                                        onApplyAndRender = viewModel::reRenderWithActiveTuning
                                    )
                                }
                                item {
                                    NeuralEngineTuningCard(
                                        tuning = neuralTuning,
                                        isColabMode = currentProject.engineMode == DubEngineMode.COLAB_GPU_PRO.name,
                                        isBusy = pipelineState is PipelineUiState.Working,
                                        onUpdateTuning = viewModel::updateNeuralTuning,
                                        onApplyPreset = viewModel::applyNeuralTuningPreset,
                                        onReRenderWithTuning = viewModel::reRenderWithActiveTuning
                                    )
                                }
                            }

                            StudioTab.FX -> {
                                item {
                                    AudioFxRackCard(
                                        settings = audioFxRack,
                                        isColabMode = currentProject.engineMode == DubEngineMode.COLAB_GPU_PRO.name,
                                        isBusy = pipelineState is PipelineUiState.Working,
                                        onUpdateSettings = viewModel::updateAudioFxRack,
                                        onApplyPreset = viewModel::applyAudioFxPreset,
                                        onApplyAndReRender = viewModel::applyFxRackAndReRender
                                    )
                                }
                            }

                            StudioTab.PITCH -> {
                                if (segments.isEmpty()) {
                                    item {
                                        EmptyTabNotice("Generate dialogue cues first to sculpt word-by-word pitch curves.")
                                    }
                                } else {
                                    item {
                                        WordPitchCurveEditorCard(
                                            segments = segments,
                                            segmentWaveforms = segmentWaveforms,
                                            activePositionMs = playbackState.currentPositionMs,
                                            isPlaying = playbackState.isPlaying,
                                            isBusy = pipelineState is PipelineUiState.Working,
                                            onRequestWaveform = viewModel::loadSegmentWaveform,
                                            onTogglePlayPause = viewModel::togglePlayPause,
                                            onSelectCueSeek = { ms -> viewModel.seekTo(ms) },
                                            onSaveCurve = { segId, points, reRender ->
                                                viewModel.saveSegmentWordCurve(
                                                    segmentId = segId,
                                                    points = points,
                                                    reRenderAfterSave = reRender
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            StudioTab.BATCH -> {
                                if (segments.isNotEmpty()) {
                                    item {
                                        BatchStudioMasterCard(
                                            totalCueCount = segments.size,
                                            selectedGlobalVoice = selectedVoicePersona,
                                            isBusy = pipelineState is PipelineUiState.Working,
                                            onSelectGlobalVoice = viewModel::selectVoicePersona,
                                            onApplyVoiceToAll = viewModel::applyVoiceToAllCues,
                                            onApplyEmotionToAll = viewModel::applyEmotionToAllCues,
                                            onApplyPitchToAll = viewModel::applyPitchToAllCues,
                                            onApplySpeedToAll = viewModel::applySpeedToAllCues,
                                            onApplyContourToAll = viewModel::applyContourToAllCues,
                                            onReRenderAll = viewModel::reRenderWithActiveTuning
                                        )
                                    }
                                }
                                item {
                                    OpenSourceOfflineModelsCard(onOpenModelManager = onOpenSettings)
                                }
                            }
                        }
                    }
                }
            }

            if (isWideScreen) {
                Row(modifier = Modifier.fillMaxSize()) {
                    deckContent(
                        Modifier
                            .weight(0.46f)
                            .fillMaxHeight()
                    )
                    workspaceContent(
                        Modifier
                            .weight(0.54f)
                            .fillMaxHeight()
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Frozen video preview deck stays locked at top!
                    deckContent(Modifier.fillMaxWidth())
                    // Tabbed workspace scrolls independently below it
                    workspaceContent(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        }
    }

    if (isPreviewFullscreen) {
        FullscreenVideoPreviewDialog(
            title = currentProject.title,
            videoPlayer = viewModel.videoPlayer,
            playbackState = playbackState,
            fallbackVideoWidth = currentProject.width,
            fallbackVideoHeight = currentProject.height,
            activeSubtitleText = activeSubtitleText,
            isColabRemuxed = currentProject.colabResultVideoPath != null,
            onTogglePlayPause = viewModel::togglePlayPause,
            onSkipBy = viewModel::skipBy,
            onSeekTo = viewModel::seekTo,
            onSelectTrack = viewModel::setActiveTrack,
            onDismiss = { isPreviewFullscreen = false }
        )
    }
}

@Composable
private fun EmptyTabNotice(message: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(20.dp)
        )
    }
}

@Composable
private fun ModulationSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range
        )
    }
}

@Composable
private fun ExportStatusBanner(
    state: ExportState,
    onShareUri: (android.net.Uri) -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when (state) {
                is ExportState.Success -> MaterialTheme.colorScheme.primaryContainer
                is ExportState.Error -> MaterialTheme.colorScheme.tertiaryContainer
                is ExportState.Progress -> MaterialTheme.colorScheme.surfaceContainerHigh
            }
        ),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            when (state) {
                is ExportState.Progress -> {
                    Text(state.stage, style = MaterialTheme.typography.labelMedium)
                    LinearProgressIndicator(
                        progress = { state.percent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is ExportState.Success -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Saved to Movies/VoxDub!",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { onShareUri(state.galleryUri) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("share_mp4_button")
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Share", style = MaterialTheme.typography.labelMedium)
                            }
                            FilledTonalButton(
                                onClick = onDismiss,
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Done", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                is ExportState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        }
    }
}
