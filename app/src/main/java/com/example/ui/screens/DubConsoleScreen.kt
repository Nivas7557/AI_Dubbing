// File: DubConsoleScreen.kt
// Purpose: Cleanly rebuilt VoxDub studio console — minimal, fast, zero stuck banners,
// compact 3-mode workflow selector, clear script cues, and sticky bottom synth bar.
package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.ai.getDebugTokenSnapshot
import com.example.domain.model.DubEngineMode
import com.example.domain.model.DubLanguage
import com.example.domain.model.ProjectStatus
import com.example.domain.model.formatTimestampMs
import com.example.ui.components.AdvancedModulationPanel
import com.example.ui.components.AppCheckRecoveryCard
import com.example.ui.components.ConsoleAudioHeroCard
import com.example.ui.components.ConsoleWorkflow
import com.example.ui.components.ConsoleWorkflowSelector
import com.example.ui.components.DialogueCueCard
import com.example.ui.components.MultiTrackTimelineCard
import com.example.ui.components.QuotaLimitBannerCard
import com.example.ui.components.StatusPill
import com.example.ui.components.VoicePersonaDropdownPicker
import com.example.ui.theme.StudioIcons
import com.example.ui.viewmodel.DubProjectViewModel
import com.example.ui.viewmodel.PipelineUiState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DubConsoleScreen(
    viewModel: DubProjectViewModel,
    onBack: () -> Unit,
    onOpenPlayerLab: () -> Unit,
    onOpenColabBridge: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val project by viewModel.project.collectAsStateWithLifecycle()
    val segments by viewModel.segments.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val pipelineState by viewModel.pipelineState.collectAsStateWithLifecycle()
    val selectedVoicePersona by viewModel.selectedVoicePersona.collectAsStateWithLifecycle()
    val modulationProfile by viewModel.modulationProfile.collectAsStateWithLifecycle()
    val adrGuideFiles by viewModel.adrGuideFiles.collectAsStateWithLifecycle()
    val recordingAdrSegmentId by viewModel.recordingAdrSegmentId.collectAsStateWithLifecycle()
    val actorSamplePath by viewModel.actorSamplePath.collectAsStateWithLifecycle()
    val studioNotice by viewModel.studioNotice.collectAsStateWithLifecycle()
    val offlineModelsState by viewModel.offlineModelsState.collectAsStateWithLifecycle()
    val timelineWaveforms by viewModel.timelineWaveforms.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val trackMixState by viewModel.trackMixState.collectAsStateWithLifecycle()
    val installedWhisperName = remember(offlineModelsState) { viewModel.getInstalledWhisperName() }
    val partialWhisperOnly = remember(offlineModelsState) { viewModel.hasPartialWhisperEncoderOnly() }
    var showInlineTimeline by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(showInlineTimeline, segments.size) {
        if (showInlineTimeline && segments.isNotEmpty()) {
            viewModel.loadTimelineWaveforms()
        }
    }

    LaunchedEffect(studioNotice) {
        val note = studioNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(note)
        viewModel.clearStudioNotice()
    }

    val currentProject = project ?: return
    val targetLanguage = DubLanguage.fromCodeOrName(currentProject.targetLanguageCode)
    val savedEngineMode = runCatching { DubEngineMode.valueOf(currentProject.engineMode) }
        .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
    val status = runCatching { ProjectStatus.valueOf(currentProject.status) }
        .getOrDefault(ProjectStatus.DRAFT)

    val initialWorkflow = when {
        savedEngineMode == DubEngineMode.COLAB_GPU_PRO -> ConsoleWorkflow.FREE_GPU
        settings.preferBuiltInMinorEngine -> ConsoleWorkflow.FREE_OFFLINE
        else -> ConsoleWorkflow.CLOUD_GEMINI
    }
    var activeWorkflow by rememberSaveable { mutableStateOf(initialWorkflow) }
    var tokenRefreshTick by remember { mutableStateOf(0) }
    val tokenSnapshot = remember(tokenRefreshTick, pipelineState) {
        getDebugTokenSnapshot(context)
    }

    val isBusy = pipelineState is PipelineUiState.Working
    val gpuLinked = settings.colabServerUrl.isNotBlank()

    val copyToClipboard: (String, String) -> Unit = { value, snack ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Firebase Debug Token", value))
        scope.launch { snackbarHostState.showSnackbar(snack) }
    }

    val selectWorkflow: (ConsoleWorkflow) -> Unit = { flow ->
        activeWorkflow = flow
        when (flow) {
            ConsoleWorkflow.FREE_OFFLINE -> {
                viewModel.updateEngineMode(DubEngineMode.ON_DEVICE_GEMINI)
                viewModel.updatePreferBuiltInMinorEngine(true)
            }
            ConsoleWorkflow.FREE_GPU -> viewModel.updateEngineMode(DubEngineMode.COLAB_GPU_PRO)
            ConsoleWorkflow.CLOUD_GEMINI -> {
                viewModel.updateEngineMode(DubEngineMode.ON_DEVICE_GEMINI)
                viewModel.updatePreferBuiltInMinorEngine(false)
            }
        }
    }

    val triggerOfflineAction: () -> Unit = {
        if (segments.isNotEmpty()) {
            viewModel.synthesizeDubTrack(DubEngineMode.ON_DEVICE_GEMINI, useOfflineFallback = true, onReady = onOpenPlayerLab)
        } else {
            viewModel.buildOfflineAcousticCues(targetLanguage)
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
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${currentProject.width}x${currentProject.height} • ${currentProject.fps.toInt()} FPS • V${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("console_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Studio Home")
                    }
                },
                actions = {
                    StatusPill(status = status)
                    IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("console_settings_button")) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Open Settings & Models")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (status == ProjectStatus.READY || segments.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onOpenPlayerLab,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("open_player_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Player Lab", maxLines = 1)
                        }
                    }

                    Button(
                        onClick = {
                            when (activeWorkflow) {
                                ConsoleWorkflow.FREE_OFFLINE -> viewModel.synthesizeDubTrack(
                                    mode = DubEngineMode.ON_DEVICE_GEMINI,
                                    useOfflineFallback = true,
                                    onReady = onOpenPlayerLab
                                )
                                ConsoleWorkflow.FREE_GPU -> viewModel.synthesizeDubTrack(
                                    mode = DubEngineMode.COLAB_GPU_PRO,
                                    onReady = onOpenPlayerLab
                                )
                                ConsoleWorkflow.CLOUD_GEMINI -> viewModel.synthesizeDubTrack(
                                    mode = DubEngineMode.ON_DEVICE_GEMINI,
                                    useOfflineFallback = false,
                                    onReady = onOpenPlayerLab
                                )
                            }
                        },
                        enabled = segments.isNotEmpty() && !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1.3f).height(48.dp).testTag("synthesize_dub_button")
                    ) {
                        Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when (activeWorkflow) {
                                ConsoleWorkflow.FREE_OFFLINE -> "Bake Offline"
                                ConsoleWorkflow.FREE_GPU -> "Run Free GPU"
                                ConsoleWorkflow.CLOUD_GEMINI -> "Synthesize & Play"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier.fillMaxSize().padding(innerPadding)
        ) {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize().widthIn(max = 640.dp)
            ) {
                item {
                    ConsoleAudioHeroCard(
                        pitchHz = currentProject.detectedPitchHz.toInt(),
                        fps = currentProject.fps.toInt(),
                        durationLabel = formatTimestampMs(currentProject.durationMs),
                        sourceLang = currentProject.sourceLanguage,
                        targetLang = targetLanguage.displayName,
                        voiceSummary = currentProject.voiceProfileSummary,
                        cueCount = segments.size,
                        isReady = status == ProjectStatus.READY
                    )
                }

                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        DubLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = targetLanguage == lang,
                                onClick = { viewModel.updateTargetLanguage(lang) },
                                label = { Text(lang.displayName) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier.testTag("lang_chip_${lang.isoCode}")
                            )
                        }
                    }
                }

                item {
                    ConsoleWorkflowSelector(
                        selected = activeWorkflow,
                        gpuLinked = gpuLinked,
                        onSelect = selectWorkflow
                    )
                }

                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
                            when (activeWorkflow) {
                                ConsoleWorkflow.FREE_OFFLINE -> {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = when {
                                            installedWhisperName != null -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                            partialWhisperOnly -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
                                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = when {
                                                installedWhisperName != null -> "LIVE STT Ready • $installedWhisperName"
                                                partialWhisperOnly -> "Whisper incomplete (encoder only) • Tap Offline AI Brains -> Retry Download"
                                                else -> "No STT model downloaded yet • Download 'Whisper Tiny • Live STT' below to convert speech to text"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when {
                                                installedWhisperName != null -> MaterialTheme.colorScheme.onPrimaryContainer
                                                partialWhisperOnly -> MaterialTheme.colorScheme.onTertiaryContainer
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                        )
                                    }
                                    Button(
                                        onClick = { viewModel.buildOfflineAcousticCues(targetLanguage) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("build_offline_cues_button")
                                    ) {
                                        Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            when {
                                                installedWhisperName != null && segments.isEmpty() -> "Detect & Transcribe Offline"
                                                installedWhisperName != null -> "Re-Transcribe Offline (Whisper)"
                                                segments.isEmpty() -> "Auto-Detect Cues Offline"
                                                else -> "Re-Scan Audio Cues"
                                            },
                                            maxLines = 1
                                        )
                                    }
                                    if (segments.isNotEmpty()) {
                                        FilledTonalButton(
                                            onClick = {
                                                viewModel.translateCuesOffline(
                                                    sourceLangCode = currentProject.sourceLanguage,
                                                    targetLanguage = targetLanguage
                                                )
                                            },
                                            enabled = !isBusy,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("translate_offline_button")
                                        ) {
                                            Icon(StudioIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Translate Offline (${targetLanguage.displayName})", maxLines = 1)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = onOpenSettings,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("console_open_models_button")
                                    ) {
                                        Icon(StudioIcons.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Offline AI Brains & Translate Packs")
                                    }
                                }

                                ConsoleWorkflow.FREE_GPU -> {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        FilledTonalButton(
                                            onClick = { viewModel.extractActorReferenceSample() },
                                            enabled = !isBusy,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f).height(48.dp).testTag("extract_actor_sample_button")
                                        ) {
                                            Text(if (actorSamplePath != null) "Re-Extract Ref" else "Extract Ref", maxLines = 1)
                                        }
                                        Button(
                                            onClick = onOpenColabBridge,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f).height(48.dp).testTag("open_gpu_bridge_button")
                                        ) {
                                            Text(if (gpuLinked) "GPU Linked" else "Link Free GPU", maxLines = 1)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.buildOfflineAcousticCues(targetLanguage) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("build_offline_cues_button")
                                    ) {
                                        Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Detect Cues Offline (0 Quota)", maxLines = 1)
                                    }
                                }

                                ConsoleWorkflow.CLOUD_GEMINI -> {
                                    VoicePersonaDropdownPicker(
                                        selectedVoice = selectedVoicePersona,
                                        onSelectVoice = viewModel::selectVoicePersona,
                                        label = "Voice Cast",
                                        autoLabel = "Auto Match (Gender & Tone)",
                                        testTagPrefix = "console_voice"
                                    )
                                    Button(
                                        onClick = { viewModel.analyzeWithGemini(targetLanguage) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("analyze_dub_button")
                                    ) {
                                        Icon(StudioIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (segments.isEmpty()) "Analyze & Translate (${targetLanguage.displayName})" else "Re-Analyze (${targetLanguage.displayName})",
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    AnimatedVisibility(visible = pipelineState is PipelineUiState.Working) {
                        val working = pipelineState as? PipelineUiState.Working ?: return@AnimatedVisibility
                        com.example.ui.components.PipelineProgressControlCard(
                            stage = working.stage,
                            progressPercent = working.progressPercent,
                            isPaused = working.isPaused,
                            onTogglePause = viewModel::togglePausePipeline,
                            onCancel = viewModel::cancelPipeline
                        )
                    }
                }

                if (pipelineState is PipelineUiState.Error) {
                    val err = pipelineState as PipelineUiState.Error
                    item {
                        when {
                            err.quotaInfo != null -> QuotaLimitBannerCard(
                                quotaInfo = err.quotaInfo,
                                onRetryOfflineTts = {
                                    selectWorkflow(ConsoleWorkflow.FREE_OFFLINE)
                                    viewModel.synthesizeDubTrack(DubEngineMode.ON_DEVICE_GEMINI, useOfflineFallback = true, onReady = onOpenPlayerLab)
                                },
                                onSwitchToGpuMode = {
                                    selectWorkflow(ConsoleWorkflow.FREE_GPU)
                                    viewModel.dismissPipelineError()
                                    onOpenColabBridge()
                                },
                                onDismiss = { viewModel.dismissPipelineError() }
                            )

                            !err.debugToken.isNullOrBlank() -> AppCheckRecoveryCard(
                                title = "App Check Verification Required",
                                message = err.message,
                                projectId = err.firebaseProjectId ?: tokenSnapshot.projectId,
                                debugToken = err.debugToken,
                                needsRestart = tokenSnapshot.needsRestart,
                                hasSegments = segments.isNotEmpty(),
                                onCopyToken = {
                                    copyToClipboard(
                                        err.debugToken,
                                        "Token copied! Add in ${err.firebaseProjectId ?: tokenSnapshot.projectId} -> App Check."
                                    )
                                },
                                onResetToken = {
                                    viewModel.resetAppCheckDebugToken { newToken ->
                                        tokenRefreshTick++
                                        copyToClipboard(newToken, "New token copied! Register it & reopen VoxDub.")
                                    }
                                },
                                onGoOffline = {
                                    selectWorkflow(ConsoleWorkflow.FREE_OFFLINE)
                                    viewModel.dismissPipelineError()
                                    triggerOfflineAction()
                                },
                                onOpenGpuBridge = {
                                    selectWorkflow(ConsoleWorkflow.FREE_GPU)
                                    viewModel.dismissPipelineError()
                                    onOpenColabBridge()
                                },
                                onDismiss = { viewModel.dismissPipelineError() }
                            )

                            else -> Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                                    Text(err.message, style = MaterialTheme.typography.bodySmall)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        FilledTonalButton(
                                            onClick = {
                                                selectWorkflow(ConsoleWorkflow.FREE_OFFLINE)
                                                viewModel.dismissPipelineError()
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("error_switch_offline_button")
                                        ) { Text("Use Offline") }
                                        OutlinedButton(
                                            onClick = { viewModel.dismissPipelineError() },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.height(48.dp)
                                        ) { Text("Dismiss") }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    AdvancedModulationPanel(
                        profile = modulationProfile,
                        onUpdateProfile = viewModel::updateModulationProfile,
                        title = "Voice Modulation",
                        subtitle = "Pitch, speed, warmth & breathing",
                        initiallyExpanded = false,
                        isBusy = isBusy
                    )
                }

                if (segments.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Script Cues (${segments.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            FilledTonalButton(
                                onClick = { showInlineTimeline = !showInlineTimeline },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("console_toggle_timeline_button")
                            ) {
                                Icon(StudioIcons.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (showInlineTimeline) "Hide Timeline" else "Timeline", maxLines = 1)
                            }
                        }
                    }
                    item {
                        AnimatedVisibility(visible = showInlineTimeline) {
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
                                onOpenCurveEditor = onOpenPlayerLab
                            )
                        }
                    }
                    items(segments, key = { it.id }) { segment ->
                        DialogueCueCard(
                            segment = segment,
                            isActiveNow = false,
                            hasAdrGuide = adrGuideFiles.containsKey(segment.id),
                            isRecordingAdr = recordingAdrSegmentId == segment.id,
                            onToggleAdrRecord = { viewModel.toggleAdrRecording(segment.id) },
                            onDeleteAdrGuide = { viewModel.deleteAdrGuide(segment.id) },
                            onEditSegment = { updated -> viewModel.updateSegment(updated) }
                        )
                    }
                }
            }
        }
    }
}
