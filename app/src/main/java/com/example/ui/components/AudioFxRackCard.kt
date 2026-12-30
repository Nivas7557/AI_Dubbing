// File: AudioFxRackCard.kt
// Purpose: Material 3 Audio Effects Rack UI with Master Bypass, 6 studio presets,
// Noise Reduction, Studio Reverb, Echo/Delay sliders, and 0-quota local FX re-bake action.
package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.AudioFxPreset
import com.example.domain.model.AudioFxRackSettings
import kotlin.math.abs

@Composable
fun AudioFxRackCard(
    settings: AudioFxRackSettings,
    isColabMode: Boolean,
    isBusy: Boolean,
    onUpdateSettings: (AudioFxRackSettings) -> Unit,
    onApplyPreset: (AudioFxPreset) -> Unit,
    onApplyAndReRender: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeCount = settings.activeModuleCount

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = 1.dp,
            color = if (settings.enabled && activeCount > 0) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            // Header with Active Module Badge & Master Bypass Switch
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
                        imageVector = StudioIcons.GraphicEq,
                        contentDescription = null,
                        tint = if (settings.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Audio Effects Rack",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (settings.enabled && activeCount > 0) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            ) {
                                Text(
                                    text = if (!settings.enabled || activeCount == 0) {
                                        "Bypassed"
                                    } else {
                                        "$activeCount Active"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (settings.enabled && activeCount > 0) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = if (isColabMode) {
                                "Syncs FFmpeg NR, Reverb & Echo to GPU worker"
                            } else {
                                "Instant local DSP · Reverb, Echo & Noise Reduction"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(enabled = it)) },
                    modifier = Modifier.testTag("fx_rack_master_switch")
                )
            }

            // Preset Chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                AudioFxPreset.entries.forEach { preset ->
                    val isSelected = settings.matchesPreset(preset.settings)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onApplyPreset(preset) },
                        label = { Text(preset.displayName, style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("fx_preset_${preset.name.lowercase()}")
                    )
                }
            }

            // Rack Modules (dimmed when Master Bypass is off)
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.alpha(if (settings.enabled) 1f else 0.45f)
            ) {
                // Module 1: Noise Reduction
                FxRackModule(
                    icon = StudioIcons.CleaningServices,
                    title = "Noise Reduction",
                    subtitle = "Rumble high-pass, soft gate & hiss dampener",
                    guide = ControlGuideInfo(
                        title = "Noise Reduction",
                        summary = "Cleans out background hum, fan hiss, and low-end rumble during quiet pauses.",
                        lowLabel = "Gentle cleanup keeping natural air",
                        highLabel = "Stronger noise gate removing hiss",
                        proTip = "Use 25%–45% for clean dialogue; too high can cut soft word endings."
                    ),
                    enabled = settings.noiseReductionEnabled,
                    masterEnabled = settings.enabled,
                    switchTag = "fx_nr_switch",
                    onToggle = {
                        onUpdateSettings(settings.copy(noiseReductionEnabled = it))
                    }
                ) {
                    FxSliderRow(
                        label = "Reduction Strength",
                        valueLabel = "${(settings.noiseReductionStrength * 100).toInt()}%",
                        value = settings.noiseReductionStrength,
                        range = 0f..1f,
                        enabled = settings.enabled && settings.noiseReductionEnabled,
                        sliderTag = "fx_nr_strength_slider",
                        onValueChange = {
                            onUpdateSettings(settings.copy(noiseReductionStrength = it))
                        }
                    )
                }

                // Module 2: Studio Reverb
                FxRackModule(
                    icon = StudioIcons.SurroundSound,
                    title = "Studio Reverb",
                    subtitle = "Schroeder multi-tap room acoustics",
                    guide = ControlGuideInfo(
                        title = "Studio Reverb",
                        summary = "Places the dry dubbed voice into a natural room space so it matches the video scene.",
                        lowLabel = "Small bedroom / tight indoor feel",
                        highLabel = "Big hall / temple / outdoor space",
                        proTip = "Keep Reverb Mix around 10%–22% for natural movie dialogue."
                    ),
                    enabled = settings.reverbEnabled,
                    masterEnabled = settings.enabled,
                    switchTag = "fx_reverb_switch",
                    onToggle = {
                        onUpdateSettings(settings.copy(reverbEnabled = it))
                    }
                ) {
                    FxSliderRow(
                        label = "Room Size",
                        valueLabel = "${(settings.reverbRoomSize * 100).toInt()}%",
                        value = settings.reverbRoomSize,
                        range = 0.1f..1f,
                        enabled = settings.enabled && settings.reverbEnabled,
                        sliderTag = "fx_reverb_room_slider",
                        onValueChange = {
                            onUpdateSettings(settings.copy(reverbRoomSize = it))
                        }
                    )
                    FxSliderRow(
                        label = "Reverb Mix",
                        valueLabel = "${(settings.reverbWetMix * 100).toInt()}%",
                        value = settings.reverbWetMix,
                        range = 0f..0.85f,
                        enabled = settings.enabled && settings.reverbEnabled,
                        sliderTag = "fx_reverb_wet_slider",
                        onValueChange = {
                            onUpdateSettings(settings.copy(reverbWetMix = it))
                        }
                    )
                }

                // Module 3: Echo / Delay
                FxRackModule(
                    icon = StudioIcons.Repeat,
                    title = "Echo / Delay",
                    subtitle = "Warm analog-damped feedback delay",
                    guide = ControlGuideInfo(
                        title = "Echo / Delay",
                        summary = "Creates repeating sound reflections for dramatic flashbacks, inner thoughts, or mountain/cave scenes.",
                        lowLabel = "Short slapback echo (tight space)",
                        highLabel = "Long canyon/flashback repeats",
                        proTip = "Keep Feedback below 45% so repeats fade smoothly."
                    ),
                    enabled = settings.echoEnabled,
                    masterEnabled = settings.enabled,
                    switchTag = "fx_echo_switch",
                    onToggle = {
                        onUpdateSettings(settings.copy(echoEnabled = it))
                    }
                ) {
                    FxSliderRow(
                        label = "Delay Time",
                        valueLabel = "${settings.echoDelayMs} ms",
                        value = settings.echoDelayMs.toFloat(),
                        range = 60f..750f,
                        enabled = settings.enabled && settings.echoEnabled,
                        sliderTag = "fx_echo_delay_slider",
                        onValueChange = {
                            onUpdateSettings(settings.copy(echoDelayMs = it.toInt()))
                        }
                    )
                    FxSliderRow(
                        label = "Feedback",
                        valueLabel = "${(settings.echoFeedback * 100).toInt()}%",
                        value = settings.echoFeedback,
                        range = 0.05f..0.75f,
                        enabled = settings.enabled && settings.echoEnabled,
                        sliderTag = "fx_echo_feedback_slider",
                        onValueChange = {
                            onUpdateSettings(settings.copy(echoFeedback = it))
                        }
                    )
                    FxSliderRow(
                        label = "Echo Mix",
                        valueLabel = "${(settings.echoWetMix * 100).toInt()}%",
                        value = settings.echoWetMix,
                        range = 0f..0.85f,
                        enabled = settings.enabled && settings.echoEnabled,
                        sliderTag = "fx_echo_wet_slider",
                        onValueChange = {
                            onUpdateSettings(settings.copy(echoWetMix = it))
                        }
                    )
                }
            }

            // Apply FX Rack button (0 Gemini API quota on cached local tracks)
            Button(
                onClick = onApplyAndReRender,
                enabled = !isBusy,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("apply_fx_rack_button")
            ) {
                Icon(
                    imageVector = StudioIcons.AutoFixHigh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isColabMode) {
                        "Apply FX & Re-Render on GPU"
                    } else {
                        "Apply FX Rack (0 Quota)"
                    }
                )
            }
        }
    }
}

@Composable
private fun FxRackModule(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    masterEnabled: Boolean,
    switchTag: String,
    onToggle: (Boolean) -> Unit,
    guide: ControlGuideInfo? = null,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (enabled && masterEnabled) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled && masterEnabled) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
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
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (enabled && masterEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (guide != null) {
                    InteractiveControlHelpButton(
                        guide = guide,
                        testTag = "${switchTag}_help"
                    )
                }
                Switch(
                    checked = enabled,
                    enabled = masterEnabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag(switchTag)
                )
            }

            AnimatedVisibility(
                visible = enabled,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun FxSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    sliderTag: String,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.testTag(sliderTag)
        )
    }
}

private fun AudioFxRackSettings.matchesPreset(target: AudioFxRackSettings): Boolean {
    if (enabled != target.enabled) return false
    if (!enabled) return true
    if (noiseReductionEnabled != target.noiseReductionEnabled) return false
    if (reverbEnabled != target.reverbEnabled) return false
    if (echoEnabled != target.echoEnabled) return false
    if (noiseReductionEnabled && abs(noiseReductionStrength - target.noiseReductionStrength) > 0.03f) return false
    if (reverbEnabled && (abs(reverbRoomSize - target.reverbRoomSize) > 0.03f || abs(reverbWetMix - target.reverbWetMix) > 0.03f)) return false
    if (echoEnabled && (abs(echoDelayMs - target.echoDelayMs) > 10 || abs(echoFeedback - target.echoFeedback) > 0.03f || abs(echoWetMix - target.echoWetMix) > 0.03f)) return false
    return true
}
