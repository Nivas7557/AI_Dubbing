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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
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
                // Acoustic Speaker Profile Card
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Text(
                                text = "Detected Speaker Acoustic Profile",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = currentProject.voiceProfileSummary.ifBlank {
                                    "Baseline pitch ~${currentProject.detectedPitchHz.toInt()} Hz"
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Source: ${currentProject.sourceLanguage} • Pitch Baseline: ${currentProject.detectedPitchHz.toInt()} Hz",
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
                                    Icon(Icons.Rounded.CloudQueue, contentDescription = null, modifier = Modifier.size(16.dp))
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
                            Text(
                                text = "Tip: Batches up to 6 cues per API call (5–10× less quota). Or tap 'Mic ADR' on any cue below for 0-quota human acting!",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                                    Text(
                                        text = if (actorSamplePath != null) {
                                            "Actor Voice Reference Sample Ready (8s WAV)"
                                        } else {
                                            "Step 2: Auto-Extract Actor Voice Sample"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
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
                                            Text("GPU Bridge")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Step 1 CTA: Gemini Lip-Timed Script & Emotion Extraction
                item {
                    Button(
                        onClick = { viewModel.analyzeWithGemini(targetLanguage) },
                        enabled = pipelineState !is PipelineUiState.Working,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("analyze_dub_button")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (segments.isEmpty()) {
                                "Analyze Emotions & Lip-Timed Script (Gemini)"
                            } else {
                                "Re-Analyze with Gemini (${targetLanguage.displayName})"
                            }
                        )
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
                                        imageVector = Icons.Rounded.ErrorOutline,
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

                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(
                                            onClick = {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.setPrimaryClip(
                                                    ClipData.newPlainText("Firebase Debug Token", err.debugToken)
                                                )
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("Debug Token copied! Paste in Firebase Console -> App Check.")
                                                }
                                            },
                                            modifier = Modifier.testTag("copy_appcheck_token_button")
                                        ) {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Copy Debug Token")
                                        }

                                        OutlinedButton(onClick = onOpenColabBridge) {
                                            Icon(Icons.Rounded.CloudQueue, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Use Colab GPU")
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
