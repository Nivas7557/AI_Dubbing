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
import com.example.ui.components.ControlGuideInfo
import com.example.ui.components.InteractiveControlHelpButton
import com.example.ui.components.OpenSourceOfflineModelsCard
import com.example.ui.components.QuickRetranslateCard
import com.example.ui.components.QuotaLimitBannerCard
import com.example.ui.components.StudioTabTipBanner
import com.example.ui.components.WordPitchCurveEditorCard
import com.example.ui.viewmodel.DubProjectViewModel
import com.example.ui.viewmodel.PipelineUiState

private enum class StudioTab(
    val label: String,
    val icon: ImageVector
) {
    CUES("Script", StudioIcons.Subtitles),
    MIXER("Timing", StudioIcons.Tune),
    FX("Voice FX", StudioIcons.GraphicEq),
    PITCH("Tone", StudioIcons.ShowChart),
    BATCH("Presets", StudioIcons.LibraryAddCheck)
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
    var showInteractiveGuides by rememberSaveable { mutableStateOf(false) }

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
                        onClick = { showInteractiveGuides = !showInteractiveGuides },
                        modifier = Modifier.testTag("studio_guides_toggle_button")
                    ) {
                        Icon(
                            imageVector = StudioIcons.HelpOutline,
                            contentDescription = if (showInteractiveGuides) "Hide control guides" else "Show interactive control guides",
                            tint = if (showInteractiveGuides) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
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
                    val currentExport = exportState
                    if (currentExport != null) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                            ExportStatusBanner(
                                state = currentExport,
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
                                item {
                                    StudioTabTipBanner(
                                        icon = StudioIcons.Subtitles,
                                        title = "Edit & Re-Translate Dialogue",
                                        tip = "Tap any line to jump the video there, edit words, or re-translate all lines below.",
                                        forceExpanded = showInteractiveGuides,
                                        guides = listOf(
                                            ControlGuideInfo(
                                                title = "Re-Translate",
                                                summary = "Translates all spoken lines offline using ML Kit, cleans punctuation, and recalculates syllable timing.",
                                                lowLabel = "Text only (instant, 0 quota)",
                                                highLabel = "Tap Bake Voice to hear audio",
                                                proTip = "Fix any rough spoken word in the line first for much better translation."
                                            ),
                                            ControlGuideInfo(
                                                title = "Bake Voice",
                                                summary = "Rebuilds the dubbed voice audio track using your latest script, pitch, speed, and mood edits.",
                                                lowLabel = "Skipped until you tap Bake",
                                                highLabel = "Generates playable dubbed audio",
                                                proTip = "Bake once after editing several lines to save time."
                                            ),
                                            ControlGuideInfo(
                                                title = "ADR Guide",
                                                summary = "Record your own voice line as a timing & emotion reference guide directly inside a dialogue cue.",
                                                lowLabel = "Optional reference",
                                                highLabel = "Helps match acting & pauses",
                                                proTip = "Tap Record on a cue card while watching the video lip movement."
                                            )
                                        )
                                    )
                                }
                                if (segments.isEmpty()) {
                                    item {
                                        EmptyTabNotice("No dialogue lines yet. Open Dub Console to detect or transcribe speech first.")
                                    }
                                } else {
                                    item {
                                        QuickRetranslateCard(
                                            sourceLanguage = currentProject.sourceLanguage,
                                            currentTargetCode = currentProject.targetLanguageCode,
                                            lineCount = segments.size,
                                            isBusy = pipelineState is PipelineUiState.Working,
                                            showBakeButton = currentProject.colabResultVideoPath == null,
                                            onRetranslate = { targetLang ->
                                                viewModel.translateCuesOffline(
                                                    sourceLangCode = currentProject.sourceLanguage,
                                                    targetLanguage = targetLang
                                                )
                                            },
                                            onBakeVoice = {
                                                viewModel.saveAndApplyModulation(modulation, reRenderWav = true)
                                            }
                                        )
                                    }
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
                                    StudioTabTipBanner(
                                        icon = StudioIcons.Tune,
                                        title = "Timeline & Volume Balance",
                                        tip = "Slide dialogue clips to match lips and balance voice vs background music.",
                                        forceExpanded = showInteractiveGuides,
                                        guides = listOf(
                                            ControlGuideInfo(
                                                title = "Multitrack Timeline",
                                                summary = "Drag dialogue blocks left/right to align with lip movement, and use Mute/Solo (M/S) to isolate music or voice.",
                                                lowLabel = "Left: line speaks earlier",
                                                highLabel = "Right: line speaks later",
                                                proTip = "Pinch or zoom on the timeline for tighter lip-sync nudging."
                                            ),
                                            ControlGuideInfo(
                                                title = "Lip-Sync Delay",
                                                summary = "Shifts the entire dubbed audio track slightly earlier or later relative to video lips.",
                                                lowLabel = "-ms: dubbed voice plays earlier",
                                                highLabel = "+ms: dubbed voice plays later",
                                                proTip = "Start around ±40 ms to ±120 ms when mouth opens just before/after sound."
                                            ),
                                            ControlGuideInfo(
                                                title = "BGM Level",
                                                summary = "Controls how loud the clean background music plays underneath the dubbed dialogue.",
                                                lowLabel = "0%: voice only (dry)",
                                                highLabel = "100%: loud music bed",
                                                proTip = "25%–40% keeps dialogue crystal clear on phone speakers."
                                            ),
                                            ControlGuideInfo(
                                                title = "Voice Controls",
                                                summary = "Continuous sliders for pitch, speed, emotion intensity, formant throat depth, vibrato, and warmth.",
                                                lowLabel = "Subtle natural adjustment",
                                                highLabel = "Strong character voice change",
                                                proTip = "Tap ? on any slider to see what it changes."
                                            )
                                        )
                                    )
                                }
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
                                                    text = "Quick Voice & Music Mix",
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
                                                label = "Background Music Level",
                                                valueLabel = "${(modulation.bgmBalance * 100).toInt()}%",
                                                value = modulation.bgmBalance,
                                                range = 0f..1f,
                                                liveHint = when {
                                                    modulation.bgmBalance < 0.15f -> "Mostly voice, very quiet music"
                                                    modulation.bgmBalance > 0.60f -> "Loud music bed (dialogue may soften)"
                                                    else -> "Balanced movie voice & music mix"
                                                },
                                                guide = ControlGuideInfo(
                                                    title = "Background Music Level",
                                                    summary = "Adjusts the separated background music stem volume behind your dubbed voice.",
                                                    lowLabel = "Quiet/no background music",
                                                    highLabel = "Strong background music",
                                                    proTip = "30%–40% works well for clear cinema dubbing."
                                                ),
                                                onValueChange = viewModel::updateBgmBalance
                                            )
                                            ModulationSliderRow(
                                                label = "Voice Pitch (Low / High)",
                                                valueLabel = "${String.format("%.2f", modulation.pitchShift)}x",
                                                value = modulation.pitchShift,
                                                range = 0.75f..1.35f,
                                                liveHint = when {
                                                    modulation.pitchShift < 0.94f -> "Lower, deeper voice"
                                                    modulation.pitchShift > 1.06f -> "Higher, sharper voice"
                                                    else -> "Original speaker pitch"
                                                },
                                                guide = ControlGuideInfo(
                                                    title = "Live Voice Pitch",
                                                    summary = "Shifts the dubbed voice pitch deeper or higher in real time during playback.",
                                                    lowLabel = "0.75x: deep bass voice",
                                                    highLabel = "1.35x: bright higher voice",
                                                    proTip = "Tap Bake after adjusting to lock this into exported MP4."
                                                ),
                                                onValueChange = viewModel::updatePitchShift
                                            )
                                            ModulationSliderRow(
                                                label = "Voice Depth (Bass / Throat)",
                                                valueLabel = "${(modulation.throatDepth * 100).toInt()}%",
                                                value = modulation.throatDepth,
                                                range = 0f..1f,
                                                liveHint = if (modulation.throatDepth > 0.25f) "Adds fuller chest/bass weight" else "Natural light resonance",
                                                guide = ControlGuideInfo(
                                                    title = "Voice Depth (Bass / Throat)",
                                                    summary = "Adds rich chest/throat bass resonance so the dubbed voice sounds heavier and fuller.",
                                                    lowLabel = "Clean & lighter voice",
                                                    highLabel = "Deep, booming trailer weight",
                                                    proTip = "Try 15%–35% to remove thin metallic TTS sound."
                                                ),
                                                onValueChange = viewModel::updateThroatDepth
                                            )
                                            ModulationSliderRow(
                                                label = "Lip-Sync Delay",
                                                valueLabel = "${if (modulation.lipOffsetMs >= 0) "+" else ""}${modulation.lipOffsetMs} ms",
                                                value = modulation.lipOffsetMs.toFloat(),
                                                range = -300f..300f,
                                                liveHint = when {
                                                    modulation.lipOffsetMs < -10 -> "Voice plays ${-modulation.lipOffsetMs} ms earlier than video"
                                                    modulation.lipOffsetMs > 10 -> "Voice plays ${modulation.lipOffsetMs} ms later than video"
                                                    else -> "Aligned directly with original timing"
                                                },
                                                guide = ControlGuideInfo(
                                                    title = "Lip-Sync Delay",
                                                    summary = "Nudges the entire dubbed voice track earlier or later to match lip opening.",
                                                    lowLabel = "Negative (-ms): plays earlier",
                                                    highLabel = "Positive (+ms): plays later",
                                                    proTip = "Adjust while watching a close-up talking shot."
                                                ),
                                                onValueChange = { viewModel.updateLipOffsetMs(it.toInt()) }
                                            )
                                        }
                                    }
                                }
                                item {
                                    AdvancedModulationPanel(
                                        profile = modulationProfile,
                                        onUpdateProfile = viewModel::updateModulationProfile,
                                        title = "Advanced Voice Modulation (Continuous)",
                                        subtitle = "Pitch, speed, mood, energy, formant, vibrato & warmth — tap ? on any slider",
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
                                    StudioTabTipBanner(
                                        icon = StudioIcons.GraphicEq,
                                        title = "Sound Quality & Voice Effects",
                                        tip = "Add studio polish like noise cleanup, room reverb, or dramatic echo.",
                                        forceExpanded = showInteractiveGuides,
                                        guides = listOf(
                                            ControlGuideInfo(
                                                title = "Noise Reduction",
                                                summary = "Removes low rumble and background hiss between words.",
                                                lowLabel = "Gentle natural air",
                                                highLabel = "Aggressive hiss gate",
                                                proTip = "Turn off if your voice already sounds clean."
                                            ),
                                            ControlGuideInfo(
                                                title = "Studio Reverb",
                                                summary = "Simulates room reflections so the voice sits naturally in the video scene.",
                                                lowLabel = "Small dry room",
                                                highLabel = "Large hall / outdoor echo",
                                                proTip = "10%–20% mix adds instant cinema realism."
                                            ),
                                            ControlGuideInfo(
                                                title = "Echo / Delay",
                                                summary = "Adds repeating echo tails for flashbacks, dreams, or dramatic lines.",
                                                lowLabel = "Short slapback echo",
                                                highLabel = "Long canyon repeat",
                                                proTip = "Tap ? on any module card for details."
                                            )
                                        )
                                    )
                                }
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
                                item {
                                    StudioTabTipBanner(
                                        icon = StudioIcons.ShowChart,
                                        title = "Word-by-Word Tone Curve",
                                        tip = "Drag points up or down to make specific words sound more expressive.",
                                        forceExpanded = showInteractiveGuides,
                                        guides = listOf(
                                            ControlGuideInfo(
                                                title = "Drag Curve Dots",
                                                summary = "Each dot represents a spoken word inside the selected line. Drag up for emphasis/higher pitch or down for calm/lower pitch.",
                                                lowLabel = "Lower pitch (calm / serious)",
                                                highLabel = "Higher pitch (excited / question)",
                                                proTip = "Raise the final word slightly for questions (?)."
                                            ),
                                            ControlGuideInfo(
                                                title = "Save & Re-Render",
                                                summary = "Applies your custom word pitch melody into the baked audio track.",
                                                lowLabel = "Save Only: store curve",
                                                highLabel = "Save & Bake: hear immediately",
                                                proTip = "Tap Play to watch the live word highlight while adjusting."
                                            )
                                        )
                                    )
                                }
                                if (segments.isEmpty()) {
                                    item {
                                        EmptyTabNotice("Generate dialogue lines first to shape word-by-word tone.")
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
                                item {
                                    StudioTabTipBanner(
                                        icon = StudioIcons.LibraryAddCheck,
                                        title = "Batch Presets (All Lines)",
                                        tip = "Apply voice, 54 moods, pitch, speed or contour curve across every dialogue line at once.",
                                        forceExpanded = showInteractiveGuides,
                                        guides = listOf(
                                            ControlGuideInfo(
                                                title = "1-Tap Style Presets",
                                                summary = "Sets mood, pitch, and speed together for the whole video in a single tap (Natural, Cinema, Energetic, Calm).",
                                                lowLabel = "Natural / Calm",
                                                highLabel = "Cinema / Energetic",
                                                proTip = "Great starting point before tweaking individual lines."
                                            ),
                                            ControlGuideInfo(
                                                title = "Mood Only vs Mood+Tone",
                                                summary = "Mood Only keeps your custom pitch & speed sliders. Mood + Tone applies the emotion with matching pitch, energy, speed & curve.",
                                                lowLabel = "Mood Only: tag only",
                                                highLabel = "Mood + Tone: full style",
                                                proTip = "Pick from 54 Navarasa shades using Choose Mood."
                                            ),
                                            ControlGuideInfo(
                                                title = "Voice Flow Style",
                                                summary = "Changes the word-to-word pitch melody shape (S-Curve, Rise, Drop, Flat) across every dialogue line.",
                                                lowLabel = "Flat: narration",
                                                highLabel = "S-Curve: cinematic acting",
                                                proTip = "Tap Apply Flow after selecting a shape chip."
                                            )
                                        )
                                    )
                                }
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
    liveHint: String? = null,
    guide: ControlGuideInfo? = null,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (guide != null) {
                    InteractiveControlHelpButton(
                        guide = guide,
                        testTag = "mixer_help_${label.lowercase().replace(Regex("[^a-z0-9]+"), "_")}"
                    )
                }
            }
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (!liveHint.isNullOrBlank()) {
            Text(
                text = liveHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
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
