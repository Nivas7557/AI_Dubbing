// File: StudioComponents.kt
// Purpose: Shared Material 3 studio UI elements including status/emotion pills, live
// waveform bar visualizer, DialogueCueCard (with mic ADR recorder), and cue edit dialog.
package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.EmotionTag
import com.example.domain.model.ProjectStatus
import com.example.domain.model.RasaCategory
import com.example.domain.model.StudioVoicePersona
import com.example.domain.model.decodeWordInflections
import com.example.domain.model.encodeWordInflections
import com.example.domain.model.formatTimestampMs
import com.example.ui.viewmodel.ColabConnectionState
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun StatusPill(status: ProjectStatus, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        ProjectStatus.READY -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ProjectStatus.SCRIPT_READY -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        ProjectStatus.ANALYZING, ProjectStatus.SYNTHESIZING -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.primary
        ProjectStatus.FAILED -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        ProjectStatus.DRAFT -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(50),
        modifier = modifier
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun EmotionPill(emotion: EmotionTag, modifier: Modifier = Modifier) {
    val (bg, fg) = when (emotion.rasa) {
        RasaCategory.RAUDRA, RasaCategory.VEERA ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        RasaCategory.HASYA, RasaCategory.ADBHUTA ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        RasaCategory.SHRINGARA, RasaCategory.KARUNA, RasaCategory.BHAYANAKA ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.primary
        RasaCategory.SHANTA, RasaCategory.BIBHATSA ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Text(
            text = "${emotion.rasa.title.uppercase(Locale.US)} • ${emotion.label.uppercase(Locale.US)}",
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun AudioWaveformVisualizer(
    isPlaying: Boolean,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    Canvas(modifier = modifier) {
        val barCount = 32
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
        val centerY = size.height / 2f

        for (i in 0 until barCount) {
            val norm = i.toFloat() / barCount
            val env = sin(norm * PI).toFloat()
            val amp = if (isPlaying) {
                (0.28f + 0.72f * ((sin(phase + i * 0.55f) + 1f) / 2f)) * env
            } else {
                (0.18f + 0.25f * ((sin(i * 0.7f) + 1f) / 2f)) * env
            }
            val barH = (size.height * amp).coerceAtLeast(4.dp.toPx())
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = activeColor.copy(alpha = if (isPlaying) 0.92f else 0.45f),
                topLeft = Offset(x, centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
fun DialogueCueCard(
    segment: DialogueSegmentEntity,
    isActiveNow: Boolean,
    onEditSegment: (DialogueSegmentEntity) -> Unit,
    hasAdrGuide: Boolean = false,
    isRecordingAdr: Boolean = false,
    onToggleAdrRecord: (() -> Unit)? = null,
    onDeleteAdrGuide: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showEditDialog by remember { mutableStateOf(false) }
    val emotion = EmotionTag.fromRaw(segment.emotion)
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onToggleAdrRecord?.invoke()
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isActiveNow) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        ),
        border = BorderStroke(
            width = if (isActiveNow) 1.5.dp else 1.dp,
            color = if (isActiveNow) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${formatTimestampMs(segment.startMs)} -> ${formatTimestampMs(segment.endMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    EmotionPill(emotion = emotion)
                }

                IconButton(
                    onClick = { showEditDialog = true },
                    modifier = Modifier.testTag("edit_segment_${segment.orderIndex}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit dialogue cue",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (segment.originalText.isNotBlank()) {
                Text(
                    text = segment.originalText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            Text(
                text = segment.dubbedText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "${segment.speakerId} • Pitch ${String.format(Locale.US, "%.2fx", segment.pitchScale)} • Speed ${String.format(Locale.US, "%.2fx", segment.speakingRate)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onToggleAdrRecord != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (hasAdrGuide && onDeleteAdrGuide != null && !isRecordingAdr) {
                            IconButton(
                                onClick = onDeleteAdrGuide,
                                modifier = Modifier.testTag("delete_adr_${segment.orderIndex}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Remove Mic ADR take",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        FilterChip(
                            selected = isRecordingAdr || hasAdrGuide,
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (isRecordingAdr || granted) {
                                    onToggleAdrRecord()
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isRecordingAdr) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = when {
                                        isRecordingAdr -> "Stop ADR"
                                        hasAdrGuide -> "ADR Ready"
                                        else -> "Mic ADR"
                                    },
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (isRecordingAdr) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                selectedLabelColor = if (isRecordingAdr) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                }
                            ),
                            modifier = Modifier.testTag("adr_record_${segment.orderIndex}")
                        )
                    }
                }
            }
        }
    }

    if (showEditDialog) {
        EditSegmentDialog(
            segment = segment,
            onDismiss = { showEditDialog = false },
            onSave = { updated ->
                onEditSegment(updated)
                showEditDialog = false
            }
        )
    }
}

@Composable
private fun EditSegmentDialog(
    segment: DialogueSegmentEntity,
    onDismiss: () -> Unit,
    onSave: (DialogueSegmentEntity) -> Unit
) {
    var dubbedText by remember { mutableStateOf(segment.dubbedText) }
    var selectedEmotion by remember { mutableStateOf(EmotionTag.fromRaw(segment.emotion)) }
    var selectedPersona by remember {
        mutableStateOf(StudioVoicePersona.fromRaw(segment.speakerId) ?: StudioVoicePersona.AUTO)
    }
    var pitchScale by remember { mutableFloatStateOf(segment.pitchScale) }
    var speakingRate by remember { mutableFloatStateOf(segment.speakingRate) }
    var energyLevel by remember { mutableFloatStateOf(segment.energyLevel) }
    var showNavarasaPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Tune Individual Cue",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "${formatTimestampMs(segment.startMs)} - ${formatTimestampMs(segment.endMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                OutlinedTextField(
                    value = dubbedText,
                    onValueChange = { dubbedText = it },
                    label = { Text("Lip-Matched Dubbed Line") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                VoicePersonaDropdownPicker(
                    selectedVoice = selectedPersona,
                    onSelectVoice = { selectedPersona = it },
                    label = "Cue Voice Persona (Individual)",
                    autoLabel = "Auto / Keep Speaker",
                    testTagPrefix = "cue_voice_dropdown"
                )

                Text(
                    text = "Emotion Tone (${selectedEmotion.rasa.title}: ${selectedEmotion.label})",
                    style = MaterialTheme.typography.labelLarge
                )
                FilledTonalButton(
                    onClick = { showNavarasaPicker = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("cue_open_36_emotions")
                ) {
                    Text("Browse All 54 Navarasa Emotions")
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    listOf(
                        EmotionTag.NEUTRAL,
                        EmotionTag.INTENSE,
                        EmotionTag.RAGE_SHOUT,
                        EmotionTag.TRAILER_DEEP,
                        EmotionTag.TERRIFIED,
                        EmotionTag.TREMBLING,
                        EmotionTag.WHISPER,
                        EmotionTag.SOBBING,
                        EmotionTag.PLEADING,
                        EmotionTag.SARCASTIC,
                        EmotionTag.EVIL_LAUGH,
                        EmotionTag.DRAMATIC
                    ).forEach { tag ->
                        FilterChip(
                            selected = selectedEmotion == tag,
                            onClick = {
                                selectedEmotion = tag
                                pitchScale = tag.defaultPitch
                                speakingRate = tag.defaultSpeed
                                energyLevel = tag.defaultEnergy
                            },
                            label = { Text(tag.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }
                Text(
                    text = "Cue Pitch: ${String.format(Locale.US, "%.2fx", pitchScale)}",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = pitchScale,
                    onValueChange = { pitchScale = it },
                    valueRange = 0.70f..1.45f
                )
                Text(
                    text = "Speaking Speed: ${String.format(Locale.US, "%.2fx", speakingRate)}",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = speakingRate,
                    onValueChange = { speakingRate = it },
                    valueRange = 0.65f..1.55f
                )
                Text(
                    text = "Emotion Energy / Intensity: ${(energyLevel * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = energyLevel,
                    onValueChange = { energyLevel = it },
                    valueRange = 0.20f..1.00f
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = dubbedText.trim()
                    val estSyllables = trimmed.split(Regex("\\s+")).size * 2
                    val updatedSpeakerId = if (selectedPersona == StudioVoicePersona.AUTO) {
                        if (StudioVoicePersona.fromRaw(segment.speakerId) != null) "Speaker 1" else segment.speakerId
                    } else {
                        selectedPersona.apiVoiceName
                    }
                    val updatedCurve = if (segment.inflectionCurveJson.isNotBlank()) {
                        encodeWordInflections(
                            decodeWordInflections(
                                json = segment.inflectionCurveJson,
                                fallbackText = trimmed,
                                fallbackEmotion = selectedEmotion,
                                fallbackPitch = pitchScale,
                                fallbackEnergy = energyLevel,
                                fallbackSpeed = speakingRate
                            )
                        )
                    } else {
                        ""
                    }
                    onSave(
                        segment.copy(
                            speakerId = updatedSpeakerId,
                            dubbedText = trimmed,
                            emotion = selectedEmotion.name,
                            pitchScale = pitchScale,
                            speakingRate = speakingRate,
                            energyLevel = energyLevel,
                            syllableCount = estSyllables.coerceAtLeast(1),
                            inflectionCurveJson = updatedCurve
                        )
                    )
                }
            ) {
                Text("Save Cue")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    if (showNavarasaPicker) {
        NavarasaEmotionPickerDialog(
            initialEmotion = selectedEmotion,
            title = "Cue Vocal Emotion (54 Navarasas)",
            onDismiss = { showNavarasaPicker = false },
            onSelectEmotion = { picked ->
                selectedEmotion = picked
                pitchScale = picked.defaultPitch
                speakingRate = picked.defaultSpeed
                energyLevel = picked.defaultEnergy
                showNavarasaPicker = false
            }
        )
    }
}

@Composable
fun ColabStatusCard(
    savedUrl: String,
    colabState: ColabConnectionState,
    onConnectAndCheck: (String) -> Unit,
    onRefreshStatus: () -> Unit,
    onOpenGuide: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var urlInput by remember(savedUrl) { mutableStateOf(savedUrl) }

    val (dotColor, statusText, statusColor) = when (colabState) {
        is ColabConnectionState.Connected -> Triple(
            MaterialTheme.colorScheme.primary,
            "ONLINE • ${colabState.health.gpu} (${colabState.latencyMs} ms)",
            MaterialTheme.colorScheme.primary
        )
        is ColabConnectionState.Testing -> Triple(
            MaterialTheme.colorScheme.secondary,
            "CHECKING...",
            MaterialTheme.colorScheme.secondary
        )
        is ColabConnectionState.Failed -> Triple(
            MaterialTheme.colorScheme.error,
            "OFFLINE",
            MaterialTheme.colorScheme.error
        )
        ColabConnectionState.Idle -> if (savedUrl.isNotBlank()) {
            Triple(
                MaterialTheme.colorScheme.secondary,
                "LINKED • UNVERIFIED",
                MaterialTheme.colorScheme.secondary
            )
        } else {
            Triple(
                MaterialTheme.colorScheme.onSurfaceVariant,
                "NOT LINKED",
                MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = if (colabState is ColabConnectionState.Connected) 1.5.dp else 1.dp,
            color = if (colabState is ColabConnectionState.Connected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = "Colab GPU Compute",
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                Surface(
                    color = dotColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("Colab Tunnel URL") },
                placeholder = { Text("https://xxxx.trycloudflare.com") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("colab_url_input")
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = { onConnectAndCheck(urlInput) },
                    enabled = colabState !is ColabConnectionState.Testing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("test_colab_button")
                ) {
                    if (colabState is ColabConnectionState.Testing) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Checking...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.CloudDone,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Connect & Check")
                    }
                }

                if (savedUrl.isNotBlank() && colabState !is ColabConnectionState.Testing) {
                    IconButton(
                        onClick = onRefreshStatus,
                        modifier = Modifier.testTag("refresh_colab_status_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Re-check Colab GPU status",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                }

                if (onOpenGuide != null) {
                    OutlinedButton(
                        onClick = onOpenGuide,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("open_colab_script_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Script")
                    }
                }
            }

            when (colabState) {
                is ColabConnectionState.Connected -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Notebook active • ${colabState.health.gpu} ready for heavy rendering",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (colabState.health.models.isNotEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                colabState.health.models.forEach { model ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = model,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                is ColabConnectionState.Failed -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = colabState.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                else -> {
                    Text(
                        text = "Option 2 GPU Worker (Colab / Kaggle / HF / PC): Demucs vocal split + AI4Bharat IndicF5 native Telugu + Seed-VC 1:1 cloning with your Mic ADR guides (no robotic Edge-TTS).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

