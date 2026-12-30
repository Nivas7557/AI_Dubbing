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
import androidx.compose.material.icons.rounded.CheckCircle
import com.example.ui.theme.StudioIcons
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
                        VoiceGender.FEMALE -> StudioIcons.Female
                        VoiceGender.MALE -> StudioIcons.Male
                        VoiceGender.AUTO -> StudioIcons.RecordVoiceOver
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
                                            VoiceGender.FEMALE -> StudioIcons.Female
                                            VoiceGender.MALE -> StudioIcons.Male
                                            VoiceGender.AUTO -> StudioIcons.RecordVoiceOver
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
                    imageVector = StudioIcons.WarningAmber,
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
                        Icon(StudioIcons.CloudQueue, contentDescription = null, modifier = Modifier.size(16.dp))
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

private data class QuickDubPreset(
    val id: String,
    val label: String,
    val emotion: EmotionTag,
    val pitch: Float,
    val speed: Float
)

private val QUICK_DUB_PRESETS = listOf(
    QuickDubPreset("natural", "Natural", EmotionTag.NEUTRAL, 1.00f, 1.00f),
    QuickDubPreset("cinema", "Cinema", EmotionTag.DRAMATIC, 0.94f, 0.93f),
    QuickDubPreset("energetic", "Energetic", EmotionTag.TRIUMPHANT, 1.06f, 1.08f),
    QuickDubPreset("calm", "Calm", EmotionTag.SERENE, 0.96f, 0.91f)
)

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
    var activePresetId by remember { mutableStateOf<String?>(null) }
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = StudioIcons.DoneAll,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Batch: Apply to All Lines ($totalCueCount)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Changes voice, 54 moods, pitch, speed or flow across every line at once.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                InteractiveControlHelpButton(
                    guide = ControlGuideInfo(
                        title = "What is Batch (Apply to All)?",
                        summary = "Instead of editing every single line one by one inside Script, Batch applies your chosen voice, emotion, pitch, speed, or curve shape to all dialogue lines in one tap.",
                        lowLabel = "Single Line: edit inside Script tab",
                        highLabel = "All Lines: update whole video here",
                        proTip = "In Offline mode changes re-bake automatically. In Gemini mode tap Bake All Lines when ready to save quota."
                    ),
                    testTag = "batch_help_button"
                )
            }

            // 1-Tap Quick Mood Presets
            Text(
                text = "1-Tap Style Presets",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                QUICK_DUB_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = activePresetId == preset.id,
                        enabled = !isBusy && totalCueCount > 0,
                        onClick = {
                            activePresetId = preset.id
                            batchEmotion = preset.emotion
                            batchPitch = preset.pitch
                            batchSpeed = preset.speed
                            onApplyEmotionToAll(preset.emotion, true)
                        },
                        label = {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        modifier = Modifier.testTag("batch_preset_${preset.id}")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 1. Speaker Voice (All Lines)
            VoicePersonaDropdownPicker(
                selectedVoice = selectedGlobalVoice,
                onSelectVoice = onSelectGlobalVoice,
                label = "Speaker Voice (All Lines)",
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
                Icon(StudioIcons.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    if (selectedGlobalVoice == StudioVoicePersona.AUTO) {
                        "Use Auto Match on All Lines"
                    } else {
                        "Use ${selectedGlobalVoice.displayName} on All Lines"
                    }
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 2. Mood & Emotion (54 Styles)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = "Mood & Emotion (54 Navarasas)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "${batchEmotion.rasa.title}: ${batchEmotion.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    InteractiveControlHelpButton(
                        guide = ControlGuideInfo(
                            title = "Mood Only vs Mood + Tone",
                            summary = "Mood Only tags the emotion label while keeping your custom pitch & speed untouched. Mood + Tone applies the emotion along with its recommended pitch, speed, energy, and word curve.",
                            lowLabel = "Mood Only: keeps current sliders",
                            highLabel = "Mood + Tone: full acting preset",
                            proTip = "Use Mood + Tone first, then fine-tune Pitch or Speed if needed."
                        ),
                        testTag = "batch_emotion_help_button"
                    )
                }
                FilledTonalButton(
                    onClick = { showEmotionDialog = true },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("batch_pick_emotion_button")
                ) {
                    Icon(StudioIcons.Psychology, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Choose Mood")
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        activePresetId = null
                        onApplyEmotionToAll(batchEmotion, false)
                    },
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_apply_emotion_only_button")
                ) {
                    Text("Mood Only")
                }
                FilledTonalButton(
                    onClick = {
                        activePresetId = null
                        onApplyEmotionToAll(batchEmotion, true)
                    },
                    enabled = !isBusy && totalCueCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.1f)
                        .height(48.dp)
                        .testTag("batch_apply_emotion_button")
                ) {
                    Text("Mood + Tone")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 3. Voice Pitch & Speed (All Lines)
            Column {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Voice Pitch (Low / High)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(String.format(Locale.US, "%.2fx", batchPitch), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text(
                    text = when {
                        batchPitch < 0.94f -> "Deeper, heavier tone across all lines"
                        batchPitch > 1.06f -> "Higher, brighter tone across all lines"
                        else -> "Natural pitch across all lines"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                )
                Slider(
                    value = batchPitch,
                    onValueChange = {
                        activePresetId = null
                        batchPitch = it
                    },
                    valueRange = 0.75f..1.35f,
                    modifier = Modifier.testTag("batch_pitch_slider")
                )
            }
            Column {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Speaking Speed (Slow / Fast)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(String.format(Locale.US, "%.2fx", batchSpeed), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                }
                Text(
                    text = when {
                        batchSpeed < 0.92f -> "Slower, dramatic pacing"
                        batchSpeed > 1.08f -> "Faster pacing for tight lip-sync"
                        else -> "Normal conversational pace"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                )
                Slider(
                    value = batchSpeed,
                    onValueChange = {
                        activePresetId = null
                        batchSpeed = it
                    },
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
                    Text("Apply Pitch")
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
                    Text("Apply Speed")
                }
            }

            // 4. Voice Flow Style / Word Contour Curve (All Lines)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Voice Flow Style (Word Contour)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Selected: ${batchContour.label} — shapes how pitch rises & falls across words.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                }
                InteractiveControlHelpButton(
                    guide = ControlGuideInfo(
                        title = "Voice Flow Style (Word Contour)",
                        summary = "Applies a pitch melody curve across every word in a sentence so dialogue sounds expressive instead of robotic flat TTS.",
                        lowLabel = "Flat: calm narration",
                        highLabel = "S-Curve / Rise / Drop: cinematic acting",
                        proTip = "You can still fine-tune individual words later in the Tone tab."
                    ),
                    testTag = "batch_contour_help_button"
                )
            }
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
                    Text("Apply Flow")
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
                    Icon(StudioIcons.AutoFixHigh, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Bake All Lines")
                }
            }
        }
    }

    if (showEmotionDialog) {
        NavarasaEmotionPickerDialog(
            initialEmotion = batchEmotion,
            title = "Choose Mood for All Lines",
            onDismiss = { showEmotionDialog = false },
            onSelectEmotion = { picked ->
                activePresetId = null
                batchEmotion = picked
                showEmotionDialog = false
            }
        )
    }
}
