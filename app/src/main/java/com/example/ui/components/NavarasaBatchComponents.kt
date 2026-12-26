// File: NavarasaBatchComponents.kt
// Purpose: Reusable UI components for the tabbed Male/Female/Auto voice persona dropdown,
// quota-limit recovery banner, 54-emotion Navarasa picker dialog, and Batch Master card.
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
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Female
import androidx.compose.material.icons.rounded.Male
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import com.example.domain.model.QuotaLimitInfo
import com.example.domain.model.RasaCategory
import com.example.domain.model.StudioVoicePersona
import com.example.domain.model.VoiceGender
import com.example.domain.model.WordContourShape
import java.util.Locale

@Composable
fun VoicePersonaDropdownPicker(
    selectedVoice: StudioVoicePersona,
    onSelectVoice: (StudioVoicePersona) -> Unit,
    label: String = "Studio Voice Persona",
    autoLabel: String = "Auto Match (Gender & Pitch)",
    testTagPrefix: String = "voice_dropdown",
    modifier: Modifier = Modifier
) {
    var showPopup by remember { mutableStateOf(false) }

    Surface(
        onClick = { showPopup = true },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .testTag("${testTagPrefix}_trigger")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = when (selectedVoice.gender) {
                        VoiceGender.FEMALE -> Icons.Rounded.Female
                        VoiceGender.MALE -> Icons.Rounded.Male
                        VoiceGender.AUTO -> Icons.Rounded.RecordVoiceOver
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (selectedVoice == StudioVoicePersona.AUTO) {
                            autoLabel
                        } else {
                            "${selectedVoice.displayName} • ${selectedVoice.toneLabel}"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = selectedVoice.gender.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = "Open voice selector",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showPopup) {
        VoicePersonaPopupDialog(
            initialVoice = selectedVoice,
            autoLabel = autoLabel,
            testTagPrefix = testTagPrefix,
            onDismiss = { showPopup = false },
            onSelect = { picked ->
                onSelectVoice(picked)
                showPopup = false
            }
        )
    }
}

@Composable
private fun VoicePersonaPopupDialog(
    initialVoice: StudioVoicePersona,
    autoLabel: String,
    testTagPrefix: String,
    onDismiss: () -> Unit,
    onSelect: (StudioVoicePersona) -> Unit
) {
    val tabs = listOf(VoiceGender.FEMALE, VoiceGender.MALE, VoiceGender.AUTO)
    var activeTab by remember(initialVoice) {
        mutableStateOf(initialVoice.gender)
    }
    val voicesInTab = remember(activeTab) { StudioVoicePersona.byGender(activeTab) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Select Voice Persona", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "Organized by Female, Male & Auto-Match",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                SecondaryTabRow(
                    selectedTabIndex = tabs.indexOf(activeTab).coerceAtLeast(0),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    tabs.forEach { gender ->
                        val count = StudioVoicePersona.byGender(gender).size
                        Tab(
                            selected = activeTab == gender,
                            onClick = { activeTab = gender },
                            text = {
                                Text(
                                    text = if (gender == VoiceGender.AUTO) "Auto" else "${gender.label} ($count)",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("${testTagPrefix}_tab_${gender.name}")
                        )
                    }
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    voicesInTab.forEach { persona ->
                        val isSelected = initialVoice == persona
                        Card(
                            onClick = { onSelect(persona) },
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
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
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .testTag("${testTagPrefix}_option_${persona.name}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = when (persona.gender) {
                                            VoiceGender.FEMALE -> Icons.Rounded.Female
                                            VoiceGender.MALE -> Icons.Rounded.Male
                                            VoiceGender.AUTO -> Icons.Rounded.RecordVoiceOver
                                        },
                                        contentDescription = null,
                                        tint = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column {
                                        Text(
                                            text = if (persona == StudioVoicePersona.AUTO) autoLabel else persona.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                        Text(
                                            text = persona.toneLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected voice",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}

@Composable
fun QuotaLimitBannerCard(
    quotaInfo: QuotaLimitInfo,
    onRetryOfflineTts: () -> Unit,
    onSwitchToGpuMode: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .fillMaxWidth()
            .testTag("quota_limit_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    text = "Gemini Free Quota Reached (${quotaInfo.modelName})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            Text(
                text = quotaInfo.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            Text(
                text = "Tip: New renders now batch up to 6 cues per request (5–10× less quota) & cache locally. You can also record Mic ADR on any cue for 0 quota!",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onRetryOfflineTts,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("quota_use_offline_tts_button")
                ) {
                    Text("Offline TTS")
                }
                if (onSwitchToGpuMode != null) {
                    FilledTonalButton(
                        onClick = onSwitchToGpuMode,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1.1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quota_switch_gpu_button")
                    ) {
                        Icon(Icons.Rounded.CloudQueue, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Option 2 GPU")
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Dismiss", color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
            }
        }
    }
}

@Composable
fun NavarasaEmotionPickerDialog(
    initialEmotion: EmotionTag,
    title: String = "Select Vocal Emotion (54 Navarasas)",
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
                    text = "9 Navarasas × 6 acting nuances = 54 presets (+ continuous sliders!)",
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
                            text = "Override voice, 54 emotions, pitch, speed & word curves across every cue. Offline mode auto re-bakes instantly; Gemini mode waits for Re-Render All to save quota.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 1. Batch Voice Cast (Tabbed Dropdown: Female / Male / Auto)
            VoicePersonaDropdownPicker(
                selectedVoice = selectedGlobalVoice,
                onSelectVoice = onSelectGlobalVoice,
                label = "Voice Cast (Batch to All Cues)",
                autoLabel = "Auto Match (Gender & Pitch)",
                testTagPrefix = "batch_voice"
            )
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

            // 2. Batch 54 Navarasa Emotions
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Vocal Emotion (54 Navarasas)",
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
                    Text("Pick 54 Emotions")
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
