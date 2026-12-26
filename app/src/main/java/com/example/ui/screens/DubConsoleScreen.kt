// File: DubConsoleScreen.kt
// Purpose: Project setup & synthesis screen with Option 1 vs Option 2 engine selector,
// actor voice sample extractor, language chips, Gemini script analyzer, and cue editor.
package com.example.ui.screens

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
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.domain.model.DubEngineMode
import com.example.domain.model.DubLanguage
import com.example.domain.model.ProjectStatus
import com.example.domain.model.StudioVoicePersona
import com.example.domain.model.formatTimestampMs
import com.example.ui.components.AdvancedModulationPanel
import com.example.ui.components.DialogueCueCard
import com.example.ui.components.QuotaLimitBannerCard
import com.example.ui.components.StatusPill
import com.example.ui.components.VoicePersonaDropdownPicker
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

    val currentProject = project ?: return
    val targetLanguage = DubLanguage.fromCodeOrName(currentProject.targetLanguageCode)
    val selectedMode = runCatching { DubEngineMode.valueOf(currentProject.engineMode) }
        .getOrDefault(DubEngineMode.ON_DEVICE_GEMINI)
    val status = runCatching { ProjectStatus.valueOf(currentProject.status) }
        .getOrDefault(ProjectStatus.DRAFT)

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
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "${currentProject.width}x${currentProject.height} • ${currentProject.fps.toInt()} FPS • ${formatTimestampMs(currentProject.durationMs)} • V${BuildConfig.VERSION_NAME}",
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
                    if (status == ProjectStatus.READY) {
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
                            Text("Player Lab")
                        }
                    }

                    Button(
                        onClick = {
                            viewModel.synthesizeDubTrack(selectedMode, onReady = onOpenPlayerLab)
                        },
                        enabled = segments.isNotEmpty() && pipelineState !is PipelineUiState.Working,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("synthesize_dub_button")
                    ) {
                        Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (selectedMode == DubEngineMode.COLAB_GPU_PRO) {
                                "Run Colab Dub"
                            } else {
                                "Synthesize & Play"
                            }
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
                // Interactive 4-Step Studio Progress Strip
                item {
                    val stepDone1 = true
                    val stepDone2 = true
                    val stepDone3 = segments.isNotEmpty()
                    val stepDone4 = status == ProjectStatus.READY
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        ConsoleStepPill("1. Audio Ready", stepDone1)
                        ConsoleStepPill("2. ${targetLanguage.displayName}", stepDone2)
                        ConsoleStepPill("3. ${segments.size} Cues", stepDone3)
                        ConsoleStepPill("4. Dub Mix", stepDone4)
                    }
                }

                // Acoustic Speaker Profile Card
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Extracted Audio Profile",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(
                                        text = "${currentProject.detectedPitchHz.toInt()} Hz • ${currentProject.fps.toInt()} FPS",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Text(
                                text = currentProject.voiceProfileSummary.ifBlank {
                                    "Baseline pitch ~${currentProject.detectedPitchHz.toInt()} Hz"
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Audio-first VAD locks translated dialogue onto real speech bursts & pauses (${currentProject.sourceLanguage} -> ${targetLanguage.displayName}).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Target Language Chips
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Target Dubbing Language",
                            style = MaterialTheme.typography.titleMedium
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

                // Dubbing Engine Selection (Dual-Mode Connector)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Dubbing Engine Mode", style = MaterialTheme.typography.titleMedium)
                            if (settings.colabServerUrl.isBlank()) {
                                OutlinedButton(
                                    onClick = onOpenColabBridge,
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(StudioIcons.CloudQueue, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Link Free GPU", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        DubEngineMode.entries.forEach { mode ->
                            val isSelected = selectedMode == mode
                            Card(
                                onClick = { viewModel.updateEngineMode(mode) },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isSelected) {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    }
                                ),
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("engine_mode_${mode.name}")
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = mode.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = mode.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (selectedMode == DubEngineMode.ON_DEVICE_GEMINI) {
                            Spacer(modifier = Modifier.height(6.dp))
                            VoicePersonaDropdownPicker(
                                selectedVoice = selectedVoicePersona,
                                onSelectVoice = viewModel::selectVoicePersona,
                                label = "Studio Voice Cast (Option 1 • Gemini Neural TTS)",
                                autoLabel = "Auto Match (Gender & Pitch)",
                                testTagPrefix = "console_voice"
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Use Zero-Quota Offline Engine",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                        Text(
                                            text = "Runs local ONNX Brain / Minor TTS (0 API quota)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = settings.preferBuiltInMinorEngine,
                                        onCheckedChange = viewModel::updatePreferBuiltInMinorEngine,
                                        modifier = Modifier.testTag("console_switch_offline_engine")
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Tip: Batches up to 6 cues per call, or tap 'Mic ADR' below for 0-quota human voice.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = onOpenSettings,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("console_open_models_button")
                                ) {
                                    Icon(StudioIcons.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Models")
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.height(6.dp))
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (actorSamplePath != null) {
                                                "Actor Voice Reference Sample Ready (8s WAV)"
                                            } else {
                                                "Step 2: Auto-Extract Actor Voice Sample"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (settings.colabServerUrl.isNotBlank()) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                shape = RoundedCornerShape(50)
                                            ) {
                                                Text(
                                                    text = "GPU Linked",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "IndicF5 + Seed-VC clones the original actor 1:1 from this clean vocal print (no robotic Edge-TTS). Optionally record 'Mic ADR' on cues below to transfer your exact Navarasa emotion!",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(
                                            onClick = { viewModel.extractActorReferenceSample() },
                                            enabled = pipelineState !is PipelineUiState.Working,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("extract_actor_sample_button")
                                        ) {
                                            Text(if (actorSamplePath != null) "Re-Extract Sample" else "Extract Voice Sample")
                                        }
                                        OutlinedButton(
                                            onClick = onOpenColabBridge,
                                            modifier = Modifier.height(48.dp)
                                        ) {
                                            Text(if (settings.colabServerUrl.isNotBlank()) "GPU Ready" else "GPU Bridge")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Step 1 CTA: Gemini Lip-Timed Script & Emotion Extraction (+ zero-quota offline cue option)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.analyzeWithGemini(targetLanguage) },
                            enabled = pipelineState !is PipelineUiState.Working,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("analyze_dub_button")
                        ) {
                            Icon(StudioIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (segments.isEmpty()) {
                                    "Analyze Emotions & Lip-Timed Script (Gemini)"
                                } else {
                                    "Re-Analyze with Gemini (${targetLanguage.displayName})"
                                }
                            )
                        }

                        if (segments.isEmpty() || settings.preferBuiltInMinorEngine) {
                            OutlinedButton(
                                onClick = { viewModel.buildOfflineAcousticCues(targetLanguage) },
                                enabled = pipelineState !is PipelineUiState.Working,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("build_offline_cues_button")
                            ) {
                                Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Auto-Detect Cues Offline (0 Quota)", maxLines = 1)
                            }
                        }
                    }
                }

                // Live Progress or Transparent Error State
                if (pipelineState is PipelineUiState.Working) {
                    val working = pipelineState as PipelineUiState.Working
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                            shape = MaterialTheme.shapes.medium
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
                } else if (pipelineState is PipelineUiState.Error) {
                    val err = pipelineState as PipelineUiState.Error
                    item {
                        if (err.quotaInfo != null) {
                            QuotaLimitBannerCard(
                                quotaInfo = err.quotaInfo,
                                onRetryOfflineTts = {
                                    viewModel.synthesizeDubTrack(
                                        mode = DubEngineMode.ON_DEVICE_GEMINI,
                                        useOfflineFallback = true,
                                        onReady = onOpenPlayerLab
                                    )
                                },
                                onSwitchToGpuMode = {
                                    viewModel.updateEngineMode(DubEngineMode.COLAB_GPU_PRO)
                                    viewModel.dismissPipelineError()
                                    onOpenColabBridge()
                                },
                                onDismiss = { viewModel.dismissPipelineError() }
                            )
                        } else {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = StudioIcons.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Text(
                                        text = err.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }

                                if (!err.debugToken.isNullOrBlank()) {
                                    if (!err.firebaseProjectId.isNullOrBlank()) {
                                        Text(
                                            text = "Active APK Firebase Project: ${err.firebaseProjectId}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f)
                                        )
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = err.debugToken,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.horizontalScroll(rememberScrollState())
                                    ) {
                                        FilledTonalButton(
                                            onClick = {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.setPrimaryClip(
                                                    ClipData.newPlainText("Firebase Debug Token", err.debugToken)
                                                )
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("Debug Token copied! Register in ${err.firebaseProjectId ?: "Firebase"} -> App Check.")
                                                }
                                            },
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("copy_appcheck_token_button")
                                        ) {
                                            Icon(StudioIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Copy Token")
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                viewModel.resetAppCheckDebugToken { newToken ->
                                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    clipboard.setPrimaryClip(
                                                        ClipData.newPlainText("Firebase Debug Token", newToken)
                                                    )
                                                    scope.launch {
                                                        snackbarHostState.showSnackbar("New token generated & copied! Add it to App Check & restart app.")
                                                    }
                                                }
                                            },
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("reset_appcheck_token_button")
                                        ) {
                                            Icon(StudioIcons.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Reset Token")
                                        }

                                        if (segments.isNotEmpty()) {
                                            Button(
                                                onClick = {
                                                    viewModel.synthesizeDubTrack(
                                                        mode = DubEngineMode.ON_DEVICE_GEMINI,
                                                        useOfflineFallback = true,
                                                        onReady = onOpenPlayerLab
                                                    )
                                                },
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("appcheck_offline_fallback_button")
                                            ) {
                                                Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Dub Offline")
                                            }
                                        } else {
                                            Button(
                                                onClick = { viewModel.buildOfflineAcousticCues(targetLanguage) },
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("appcheck_offline_cues_button")
                                            ) {
                                                Icon(StudioIcons.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Offline Cues")
                                            }
                                        }

                                        OutlinedButton(
                                            onClick = onOpenColabBridge,
                                            modifier = Modifier.height(48.dp)
                                        ) {
                                            Icon(StudioIcons.CloudQueue, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Colab GPU")
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                }

                // Advanced Continuous Voice Modulation Rack (for dialogue synthesis tuning)
                item {
                    AdvancedModulationPanel(
                        profile = modulationProfile,
                        onUpdateProfile = viewModel::updateModulationProfile,
                        title = "Voice Modulation Sliders",
                        subtitle = "Pitch (st), speed, mood, energy, formant & vibrato before synthesizing",
                        initiallyExpanded = false,
                        isBusy = pipelineState is PipelineUiState.Working
                    )
                }

                // Editable Lip-Timed Dialogue Timeline
                if (segments.isNotEmpty()) {
                    item {
                        Text(
                            text = "Lip-Timed Dialogue Timeline (${segments.size} cues)",
                            style = MaterialTheme.typography.titleMedium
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

@Composable
private fun ConsoleStepPill(label: String, active: Boolean) {
    Surface(
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}
