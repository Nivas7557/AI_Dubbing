package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.EmotionTag
import com.example.domain.model.RasaCategory
import com.example.domain.model.StudioVoicePersona
import com.example.domain.model.WordContourShape
import java.util.Locale

@Composable
fun NavarasaEmotionPickerDialog(
    initialEmotion: EmotionTag,
    title: String = "Select Vocal Emotion (36 Navarasas)",
    onDismiss: () -> Unit,
    onSelectEmotion: (EmotionTag) -> Unit
) {
    var selectedRasa by remember(initialEmotion) { mutableStateOf(initialEmotion.rasa) }
    var chosenEmotion by remember(initialEmotion) { mutableStateOf(initialEmotion) }
    val emotionsInRasa = remember(selectedRasa) { EmotionTag.byRasa(selectedRasa) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "9 Navarasas × 4 nuanced acting deliveries = 36 voices",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    RasaCategory.entries.forEach { rasa ->
                        FilterChip(
                            selected = selectedRasa == rasa,
                            onClick = { selectedRasa = rasa },
                            label = {
                                Text(
                                    text = "${rasa.title} (${rasa.subtitle})",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ),
                            modifier = Modifier.testTag("rasa_tab_${rasa.name}")
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    emotionsInRasa.forEach { emo ->
                        val isChosen = chosenEmotion == emo
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (isChosen) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                            ),
                            border = BorderStroke(
                                width = if (isChosen) 1.5.dp else 1.dp,
                                color = if (isChosen) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable { chosenEmotion = emo }
                                .testTag("emotion_pick_${emo.name}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = emo.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isChosen) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    Text(
                                        text = "Pitch ${String.format(Locale.US, "%.2fx", emo.defaultPitch)} • Speed ${String.format(Locale.US, "%.2fx", emo.defaultSpeed)} • ${emo.ttsTag ?: "Clean"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isChosen) {
                                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                                if (isChosen) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Text(
                                            text = "Active",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSelectEmotion(chosenEmotion) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("confirm_navarasa_emotion")
            ) {
                Text("Use ${chosenEmotion.label}")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun BatchStudioMasterCard(
    totalCueCount: Int,
    selectedGlobalVoice: StudioVoicePersona,
    isBusy: Boolean,
    onSelectGlobalVoice: (StudioVoicePersona) -> Unit,
    onApplyVoiceToAll: (StudioVoicePersona) -> Unit,
    onApplyEmotionToAll: (EmotionTag, Boolean) -> Unit,
    onApplyPitchToAll: (Float) -> Unit,
    onApplySpeedToAll: (Float) -> Unit,
    onApplyContourToAll: (WordContourShape) -> Unit,
    onReRenderAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    var batchEmotion by remember { mutableStateOf(EmotionTag.INTENSE) }
    var batchPitch by remember { mutableFloatStateOf(1.0f) }
    var batchSpeed by remember { mutableFloatStateOf(1.0f) }
    var batchContour by remember { mutableStateOf(WordContourShape.S_CURVE) }
    var showEmotionDialog by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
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
                        imageVector = Icons.Rounded.DoneAll,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Batch Studio Controls (Apply to All $totalCueCount Cues)",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Override voice, 36 emotions, pitch, speed & word curves across every cue, or tune individually below",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 1. Batch Voice Cast
            Text(
                text = "Voice Cast (Batch to All Cues)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                StudioVoicePersona.entries.forEach { persona ->
                    FilterChip(
                        selected = selectedGlobalVoice == persona,
                        onClick = { onSelectGlobalVoice(persona) },
                        label = {
                            Text(
                                text = if (persona == StudioVoicePersona.AUTO) "Auto Match" else persona.displayName,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ),
                        modifier = Modifier.testTag("batch_voice_chip_${persona.name}")
                    )
                }
            }
            OutlinedButton(
                onClick = { onApplyVoiceToAll(selectedGlobalVoice) },
                enabled = !isBusy && totalCueCount > 0,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("batch_apply_voice_button")
            ) {
                Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Apply ${selectedGlobalVoice.displayName} to All Cues")
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 2. Batch 36 Navarasa Emotions
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Vocal Emotion (36 Navarasas)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${batchEmotion.rasa.title}: ${batchEmotion.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(
                    onClick = { showEmotionDialog = true },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("batch_pick_emotion_button")
                ) {
                    Icon(Icons.Rounded.Psychology, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pick 36 Emotions")
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = { onApplyEmotionToAll(batchEmotion, false) },
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_apply_emotion_only_button")
                ) {
                    Text("Set Emotion Only")
                }
                FilledTonalButton(
                    onClick = { onApplyEmotionToAll(batchEmotion, true) },
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.1f)
                        .height(48.dp)
                        .testTag("batch_apply_emotion_button")
                ) {
                    Text("Apply Emotion + Tone")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 3. Batch Pitch & Speed to All Cues
            Column {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Batch Vocal Pitch", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(String.format(Locale.US, "%.2fx", batchPitch), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = batchPitch,
                    onValueChange = { batchPitch = it },
                    valueRange = 0.75f..1.35f,
                    modifier = Modifier.testTag("batch_pitch_slider")
                )
            }
            Column {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Batch Speaking Speed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(String.format(Locale.US, "%.2fx", batchSpeed), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                }
                Slider(
                    value = batchSpeed,
                    onValueChange = { batchSpeed = it },
                    valueRange = 0.70f..1.45f,
                    modifier = Modifier.testTag("batch_speed_slider")
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = { onApplyPitchToAll(batchPitch) },
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_apply_pitch_button")
                ) {
                    Text("Pitch -> All")
                }
                OutlinedButton(
                    onClick = { onApplySpeedToAll(batchSpeed) },
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_apply_speed_button")
                ) {
                    Text("Speed -> All")
                }
            }

            // 4. Batch Word Contour Curve Shape -> All Cues
            Text(
                text = "Word Ramp Contour (Batch to All Cues)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                WordContourShape.entries.forEach { shape ->
                    FilterChip(
                        selected = batchContour == shape,
                        onClick = { batchContour = shape },
                        label = { Text(shape.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("batch_contour_${shape.name}")
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = { onApplyContourToAll(batchContour) },
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_apply_contour_button")
                ) {
                    Text("Curve -> All")
                }
                Button(
                    onClick = onReRenderAll,
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(48.dp)
                        .testTag("batch_rerender_all_button")
                ) {
                    Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Re-Render All")
                }
            }
        }
    }

    if (showEmotionDialog) {
        NavarasaEmotionPickerDialog(
            initialEmotion = batchEmotion,
            title = "Batch Vocal Emotion (All Cues)",
            onDismiss = { showEmotionDialog = false },
            onSelectEmotion = { picked ->
                batchEmotion = picked
                showEmotionDialog = false
            }
        )
    }
}
