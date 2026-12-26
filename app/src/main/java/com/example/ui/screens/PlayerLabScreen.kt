package com.example.ui.screens

import android.content.Intent
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.example.domain.model.DubEngineMode
import com.example.domain.model.formatTimestampMs
import com.example.media.ActiveAudioTrack
import com.example.media.ExportState
import com.example.ui.components.AudioFxRackCard
import com.example.ui.components.AudioWaveformVisualizer
import com.example.ui.components.BatchStudioMasterCard
import com.example.ui.components.DialogueCueCard
import com.example.ui.components.NeuralEngineTuningCard
import com.example.ui.components.QuotaLimitBannerCard
import com.example.ui.components.WordPitchCurveEditorCard
import com.example.ui.viewmodel.DubProjectViewModel
import com.example.ui.viewmodel.PipelineUiState

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerLabScreen(
    viewModel: DubProjectViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val project by viewModel.project.collectAsStateWithLifecycle()
    val segments by viewModel.segments.collectAsStateWithLifecycle()
    val pipelineState by viewModel.pipelineState.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val modulation by viewModel.modulationState.collectAsStateWithLifecycle()
    val audioFxRack by viewModel.audioFxRack.collectAsStateWithLifecycle()
    val neuralTuning by viewModel.neuralTuning.collectAsStateWithLifecycle()
    val selectedVoicePersona by viewModel.selectedVoicePersona.collectAsStateWithLifecycle()
    val segmentWaveforms by viewModel.segmentWaveforms.collectAsStateWithLifecycle()
    val adrGuideFiles by viewModel.adrGuideFiles.collectAsStateWithLifecycle()
    val recordingAdrSegmentId by viewModel.recordingAdrSegmentId.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()

    val currentProject = project ?: return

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

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Dubbing Player Lab", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = currentProject.title,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    if (currentProject.colabResultVideoPath == null) {
                        FilledTonalButton(
                            onClick = {
                                viewModel.saveAndApplyModulation(modulation, reRenderWav = true)
                            },
                            enabled = pipelineState !is PipelineUiState.Working,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("rerender_audio_button")
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Bake Depth")
                        }
                    }

                    Button(
                        onClick = { viewModel.exportFinalMp4(modulation.bgmBalance) },
                        enabled = exportState !is ExportState.Progress,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1.2f)
                            .height(48.dp)
                            .testTag("export_mp4_button")
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export Crisp MP4")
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
                // Cinema Video Player Surface
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        colors = CardDefaults.cardColors(containerColor = Color.Black),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                                    .clickable { viewModel.togglePlayPause() }
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        PlayerView(ctx).apply {
                                            player = viewModel.videoPlayer
                                            useController = false
                                        }
                                    },
                                    update = { view -> view.player = viewModel.videoPlayer },
                                    modifier = Modifier.fillMaxSize()
                                )

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.45f))
                                            .clickable { viewModel.skipBy(-5_000L) }
                                            .testTag("skip_back_5s_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Replay5,
                                            contentDescription = "Back 5 seconds",
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }

                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f))
                                            .clickable { viewModel.togglePlayPause() }
                                            .testTag("play_pause_button")
                                    ) {
                                        Icon(
                                            imageVector = if (playbackState.isPlaying) {
                                                Icons.Rounded.Pause
                                            } else {
                                                Icons.Rounded.PlayArrow
                                            },
                                            contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                            tint = Color.White,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }

                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.45f))
                                            .clickable { viewModel.skipBy(5_000L) }
                                            .testTag("skip_forward_5s_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Forward5,
                                            contentDescription = "Forward 5 seconds",
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                AudioWaveformVisualizer(
                                    isPlaying = playbackState.isPlaying,
                                    activeColor = if (playbackState.activeTrack == ActiveAudioTrack.AI_DUBBED) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.secondary
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                )
                                val maxDur = playbackState.durationMs.coerceAtLeast(1000L).toFloat()
                                Slider(
                                    value = playbackState.currentPositionMs.toFloat().coerceIn(0f, maxDur),
                                    onValueChange = { viewModel.seekTo(it.toLong()) },
                                    valueRange = 0f..maxDur
                                )
                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = formatTimestampMs(playbackState.currentPositionMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = formatTimestampMs(playbackState.durationMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Instant Original vs AI Dubbed Track Toggle
                item {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = playbackState.activeTrack == ActiveAudioTrack.ORIGINAL,
                            onClick = { viewModel.setActiveTrack(ActiveAudioTrack.ORIGINAL) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier.testTag("track_toggle_original")
                        ) {
                            Text("Original Audio")
                        }
                        SegmentedButton(
                            selected = playbackState.activeTrack == ActiveAudioTrack.AI_DUBBED,
                            onClick = { viewModel.setActiveTrack(ActiveAudioTrack.AI_DUBBED) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            enabled = playbackState.hasDubTrack,
                            modifier = Modifier.testTag("track_toggle_dubbed")
                        ) {
                            Text("AI Dubbed Mix")
                        }
                    }
                }

                // Export / Render Progress & Success Card
                if (exportState != null) {
                    item {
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
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Text(
                                        text = err.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    FilledTonalButton(onClick = { viewModel.dismissPipelineError() }) {
                                        Text("Dismiss")
                                    }
                                }
                            }
                        }
                    }
                }

                // Master Batch-to-All Studio Controls (Top of Studio Lab)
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

                // Real-Time Voice & Lip-Timing Modulation Lab
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = "Real-Time Voice & Lip-Sync Controls",
                                style = MaterialTheme.typography.titleMedium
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
                                label = "Original BGM Level",
                                valueLabel = "${(modulation.bgmBalance * 100).toInt()}%",
                                value = modulation.bgmBalance,
                                range = 0f..1f,
                                onValueChange = viewModel::updateBgmBalance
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

                // Studio Audio Effects Rack (Noise Reduction, Reverb & Echo/Delay)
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

                // Word-by-Word Audio Track Pitch & Inflection Curve Editor
                if (segments.isNotEmpty()) {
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

                // Neural Engine Timber Fine-Tuning (Anti-Robotic Acoustic Matching)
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

                // Synced Emotion Cue Timeline
                if (segments.isNotEmpty()) {
                    item {
                        Text(
                            text = "Synced Emotion & Pause Cues",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    items(segments, key = { it.id }) { segment ->
                        val pos = playbackState.currentPositionMs
                        val active = pos in segment.startMs..segment.endMs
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
        }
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
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            when (state) {
                is ExportState.Progress -> {
                    Text(state.stage, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(
                        progress = { state.percent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is ExportState.Success -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Saved crisp MP4 to Movies/VoxDub!",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onShareUri(state.galleryUri) },
                            modifier = Modifier.testTag("share_mp4_button")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share MP4")
                        }
                        FilledTonalButton(onClick = onDismiss) {
                            Text("Done")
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
