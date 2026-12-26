// File: DubConsoleScreen.kt
// Purpose: Freshly redesigned studio console with 3 clash-free workflows (Free Offline,
// Free GPU Lip-Sync, Cloud Gemini AI), zero-clipping App Check recovery card, and sticky action bar.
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
import androidx.compose.foundation.layout.heightIn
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
            ConsoleWorkflow.FREE_GPU -> {
                viewModel.updateEngineMode(DubEngineMode.COLAB_GPU_PRO)
            }
            ConsoleWorkflow.CLOUD_GEMINI -> {
                viewModel.updateEngineMode(DubEngineMode.ON_DEVICE_GEMINI)
                viewModel.updatePreferBuiltInMinorEngine(false)
            }
        }
    }

    val triggerOfflineAction: () -> Unit = {
        if (segments.isNotEmpty()) {
            viewModel.synthesizeDubTrack(
                mode = DubEngineMode.ON_DEVICE_GEMINI,
                useOfflineFallback = true,
                onReady = onOpenPlayerLab
            )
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
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Studio Home"
                        )
                    }
                },
                actions = {
                    StatusPill(status = status)
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("console_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Open Studio Settings & Models"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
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
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_player_button")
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
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("synthesize_dub_button")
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
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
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

                // Target Language selector
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Target Language",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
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
                }

                // Unified 3-lane workflow cards
                item {
                    ConsoleWorkflowSelector(
                        selected = activeWorkflow,
                        gpuLinked = gpuLinked,
                        onSelect = selectWorkflow
                    )
                }

                // Workflow-specific primary control card (no more clash between Offline switch & Gemini button!)
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            when (activeWorkflow) {
                                ConsoleWorkflow.FREE_OFFLINE -> {
                                    Text(
                                        text = "Phone Offline Engine (Zero API • Zero App Check)",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Extracts exact speech timing bursts from audio locally. Edit lines or record Mic ADR, then bake with ONNX / Minor TTS.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Button(
                                        onClick = { viewModel.buildOfflineAcousticCues(targetLanguage) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("build_offline_cues_button")
                                    ) {
                                        Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (segments.isEmpty()) "Auto-Detect Cues Offline" else "Re-Scan Audio Cues Offline",
                                            maxLines = 1
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = onOpenSettings,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("console_open_models_button")
                                    ) {
                                        Icon(StudioIcons.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Manage Offline ONNX Models")
                                    }
                                }

                                ConsoleWorkflow.FREE_GPU -> {
                                    Text(
                                        text = if (actorSamplePath != null) {
                                            "Actor Sample Ready • Free GPU Lip-Sync"
                                        } else {
                                            "Colab T4 / Kaggle T4x2 Free GPU Pipeline"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Demucs BGM ducking + AI4Bharat IndicF5 Telugu clone + Seed-VC emotion transfer + MuseTalk v1.5 visual lip-sync.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        FilledTonalButton(
                                            onClick = { viewModel.extractActorReferenceSample() },
                                            enabled = !isBusy,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("extract_actor_sample_button")
                                        ) {
                                            Text(
                                                text = if (actorSamplePath != null) "Re-Extract" else "Extract Sample",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Button(
                                            onClick = onOpenColabBridge,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("open_gpu_bridge_button")
                                        ) {
                                            Text(
                                                text = if (gpuLinked) "GPU Linked" else "Link Free GPU",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.buildOfflineAcousticCues(targetLanguage) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("build_offline_cues_button")
                                    ) {
                                        Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Auto-Detect Cues Offline (0 Quota)", maxLines = 1)
                                    }
                                }

                                ConsoleWorkflow.CLOUD_GEMINI -> {
                                    VoicePersonaDropdownPicker(
                                        selectedVoice = selectedVoicePersona,
                                        onSelectVoice = viewModel::selectVoicePersona,
                                        label = "Gemini Neural Voice Cast",
                                        autoLabel = "Auto Match (Gender & Pitch)",
                                        testTagPrefix = "console_voice"
                                    )
                                    Button(
                                        onClick = { viewModel.analyzeWithGemini(targetLanguage) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .testTag("analyze_dub_button")
                                    ) {
                                        Icon(StudioIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (segments.isEmpty()) {
                                                "Analyze Script & Emotions (Gemini)"
                                            } else {
                                                "Re-Analyze (${targetLanguage.displayName})"
                                            },
                                            maxLines = 1
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.buildOfflineAcousticCues(targetLanguage) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("build_offline_cues_button")
                                    ) {
                                        Text("Skip Gemini • Use Offline Cues (0 Quota)", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }

                // Live progress card
                item {
                    AnimatedVisibility(visible = pipelineState is PipelineUiState.Working) {
                        val working = pipelineState as? PipelineUiState.Working ?: return@AnimatedVisibility
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Text(working.stage, style = MaterialTheme.typography.bodyMedium)
                                LinearProgressIndicator(
                                    progress = { working.progressPercent / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                // Error / Quota / App Check recovery card (zero horizontal clipping!)
                if (pipelineState is PipelineUiState.Error) {
                    val err = pipelineState as PipelineUiState.Error
                    item {
                        when {
                            err.quotaInfo != null -> QuotaLimitBannerCard(
                                quotaInfo = err.quotaInfo,
                                onRetryOfflineTts = {
                                    selectWorkflow(ConsoleWorkflow.FREE_OFFLINE)
                                    viewModel.synthesizeDubTrack(
                                        mode = DubEngineMode.ON_DEVICE_GEMINI,
                                        useOfflineFallback = true,
                                        onReady = onOpenPlayerLab
                                    )
                                },
                                onSwitchToGpuMode = {
                                    selectWorkflow(ConsoleWorkflow.FREE_GPU)
                                    viewModel.dismissPipelineError()
                                    onOpenColabBridge()
                                },
                                onDismiss = { viewModel.dismissPipelineError() }
                            )

                            !err.debugToken.isNullOrBlank() -> AppCheckRecoveryCard(
                                title = "Gemini Blocked by App Check (Debug Build)",
                                message = err.message,
                                projectId = err.firebaseProjectId ?: tokenSnapshot.projectId,
                                debugToken = err.debugToken,
                                needsRestart = tokenSnapshot.needsRestart,
                                hasSegments = segments.isNotEmpty(),
                                onCopyToken = {
                                    copyToClipboard(
                                        err.debugToken,
                                        "Token copied! Paste in ${err.firebaseProjectId ?: tokenSnapshot.projectId} -> App Check -> Manage debug tokens."
                                    )
                                },
                                onResetToken = {
                                    viewModel.resetAppCheckDebugToken { newToken ->
                                        tokenRefreshTick++
                                        copyToClipboard(
                                            newToken,
                                            "New token copied! Add it to App Check, then force-close & reopen VoxDub."
                                        )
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
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Text(
                                        text = err.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    OutlinedButton(
                                        onClick = { viewModel.dismissPipelineError() },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Text("Dismiss")
                                    }
                                }
                            }
                        }
                    }
                }

                // Proactive Debug Token helper card ONLY when Gemini AI mode is selected in Debug builds
                if (BuildConfig.DEBUG && activeWorkflow == ConsoleWorkflow.CLOUD_GEMINI &&
                    pipelineState !is PipelineUiState.Error && !tokenSnapshot.token.isNullOrBlank()
                ) {
                    item {
                        AppCheckRecoveryCard(
                            title = "Debug Token Helper (Optional Setup)",
                            message = "Register this token once under Firebase Console -> ${tokenSnapshot.projectId} -> App Check -> Apps -> ${tokenSnapshot.packageName} -> Manage debug tokens.",
                            projectId = tokenSnapshot.projectId,
                            debugToken = tokenSnapshot.token,
                            needsRestart = tokenSnapshot.needsRestart,
                            hasSegments = segments.isNotEmpty(),
                            onCopyToken = {
                                copyToClipboard(
                                    tokenSnapshot.token,
                                    "Copied! Paste in ${tokenSnapshot.projectId} -> App Check."
                                )
                            },
                            onResetToken = {
                                viewModel.resetAppCheckDebugToken { newToken ->
                                    tokenRefreshTick++
                                    copyToClipboard(
                                        newToken,
                                        "New token copied! Add it to App Check & restart VoxDub."
                                    )
                                }
                            },
                            onGoOffline = {
                                selectWorkflow(ConsoleWorkflow.FREE_OFFLINE)
                                triggerOfflineAction()
                            },
                            onOpenGpuBridge = {
                                selectWorkflow(ConsoleWorkflow.FREE_GPU)
                                onOpenColabBridge()
                            }
                        )
                    }
                }

                // Voice Modulation Sliders
                item {
                    AdvancedModulationPanel(
                        profile = modulationProfile,
                        onUpdateProfile = viewModel::updateModulationProfile,
                        title = "Voice Modulation Sliders",
                        subtitle = "Pitch (st), speed, mood, energy, formant & vibrato",
                        initiallyExpanded = false,
                        isBusy = isBusy
                    )
                }

                // Editable Dialogue Timeline
                if (segments.isNotEmpty()) {
                    item {
                        Text(
                            text = "Dialogue Timeline (${segments.size} cues)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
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
