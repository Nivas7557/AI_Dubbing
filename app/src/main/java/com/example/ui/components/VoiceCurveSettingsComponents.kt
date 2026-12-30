// File: VoiceCurveSettingsComponents.kt
// Purpose: Reusable composables for MainSettingsScreen: 4-stage offline pipeline status card,
// ML Kit offline translation language pack manager, and visual Canvas pitch modulation curve picker.
package com.example.ui.components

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.OfflineTranslatePack
import com.example.domain.model.VoiceModulationProfile
import com.example.domain.model.WordContourShape
import com.example.ui.theme.StudioIcons
import java.util.Locale

@Composable
fun OfflinePipelineOverviewCard(
    installedTranslateCount: Int,
    installedOnnxCount: Int,
    installedWhisperCount: Int = 0,
    activeSttName: String? = null,
    activeVoiceName: String? = null
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Text(
                text = "Active Offline Models",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Tap 'Activate' on any downloaded model below to switch:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            PipelineStageRow("1. Audio Extract", "MediaCodec PCM + bursts", "LIVE", isLive = true)
            PipelineStageRow(
                "2. Audio -> Text (STT)",
                activeSttName ?: if (installedWhisperCount > 0) {
                    "Whisper ONNX ($installedWhisperCount ready)"
                } else {
                    "None active (download Whisper)"
                },
                if (activeSttName != null) "ACTIVE" else "IDLE",
                isLive = activeSttName != null
            )
            PipelineStageRow(
                "3. Offline Translate",
                "ML Kit packs ($installedTranslateCount ready)",
                if (installedTranslateCount > 0) "READY" else "NONE",
                isLive = installedTranslateCount > 0
            )
            PipelineStageRow(
                "4. Voice Rebuild (TTS)",
                activeVoiceName ?: "Minor DSP + $installedOnnxCount ONNX",
                "ACTIVE",
                isLive = true
            )
        }
    }
}

@Composable
private fun PipelineStageRow(
    stage: String,
    engine: String,
    status: String,
    isLive: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stage, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(
                engine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Surface(
            color = if (isLive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
            shape = RoundedCornerShape(50)
        ) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isLive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
fun MlKitTranslatePackCard(
    pack: OfflineTranslatePack,
    isInstalled: Boolean,
    isDownloading: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        color = if (isInstalled) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isInstalled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${pack.displayName} (${pack.nativeLabel})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (isInstalled) {
                        "Installed • Ready offline (0 quota)"
                    } else {
                        "ML Kit • ~${pack.approxSizeMb} MB • Free offline"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isInstalled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isDownloading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Text("Saving...", style = MaterialTheme.typography.labelSmall)
                }
            } else if (isInstalled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Installed offline",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("delete_mlkit_${pack.isoCode}")
                    ) {
                        Icon(
                            imageVector = StudioIcons.DeleteOutline,
                            contentDescription = "Delete ${pack.displayName} offline pack",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            } else {
                FilledTonalButton(
                    onClick = onDownload,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("download_mlkit_${pack.isoCode}")
                ) {
                    Icon(StudioIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Get")
                }
            }
        }
    }
}

@Composable
fun SpeechSpeedAndPitchCard(
    profile: VoiceModulationProfile,
    onUpdateProfile: (VoiceModulationProfile) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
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
                Text(
                    text = "Speech Speed & Pitch",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "${String.format(Locale.US, "%.2fx", profile.speedMultiplier)} • ${String.format(Locale.US, "%+.1f st", profile.pitchSemitones)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            Column {
                Text(
                    text = "Speaking Speed (${String.format(Locale.US, "%.2fx", profile.speedMultiplier)})",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = profile.speedMultiplier.coerceIn(0.75f, 1.35f),
                    onValueChange = { onUpdateProfile(profile.copy(speedMultiplier = it)) },
                    valueRange = 0.75f..1.35f,
                    modifier = Modifier.testTag("settings_speed_slider")
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(
                        "Slow 0.88x" to 0.88f,
                        "Natural 1.0x" to 1.0f,
                        "Brisk 1.15x" to 1.15f
                    ).forEach { (label, value) ->
                        FilterChip(
                            selected = kotlin.math.abs(profile.speedMultiplier - value) < 0.03f,
                            onClick = { onUpdateProfile(profile.copy(speedMultiplier = value)) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Column {
                Text(
                    text = "Voice Pitch Shift (${String.format(Locale.US, "%+.1f semitones", profile.pitchSemitones)})",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = profile.pitchSemitones.coerceIn(-8f, 8f),
                    onValueChange = { onUpdateProfile(profile.copy(pitchSemitones = it)) },
                    valueRange = -8f..8f,
                    modifier = Modifier.testTag("settings_pitch_slider")
                )
            }
        }
    }
}

@Composable
fun PitchCurveSelectorCard(
    selectedShapeName: String,
    onSelectShape: (WordContourShape) -> Unit
) {
    val selected = WordContourShape.fromRaw(selectedShapeName)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Text(
                text = "Pitch Modulation Curve",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Default syllable & sentence pitch contour applied across dubbed lines.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val rows = WordContourShape.entries.chunked(2)
            rows.forEach { pair ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    pair.forEach { shape ->
                        val isSelected = selected == shape
                        Surface(
                            onClick = { onSelectShape(shape) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("curve_option_${shape.name.lowercase()}")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                ContourCurveCanvas(
                                    shape = shape,
                                    isSelected = isSelected,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(38.dp)
                                )
                                Text(
                                    text = shape.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = shape.hint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ContourCurveCanvas(
    shape: WordContourShape,
    isSelected: Boolean,
    modifier: Modifier = Modifier
) {
    val lineColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val padX = 6f
        val padY = 6f
        val usableW = (w - padX * 2f).coerceAtLeast(1f)
        val usableH = (h - padY * 2f).coerceAtLeast(1f)

        drawLine(
            color = gridColor,
            start = Offset(padX, h / 2f),
            end = Offset(w - padX, h / 2f),
            strokeWidth = 1.5f
        )

        val path = Path()
        val steps = 28
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val yNorm = when (shape) {
                WordContourShape.STEADY -> 0.5f
                WordContourShape.ATTACK_DROP -> 1f - shape.eval(t)
                else -> shape.eval(t)
            }
            val x = padX + usableW * t
            val y = padY + usableH * (1f - yNorm.coerceIn(0f, 1f))
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = if (isSelected) 4.5f else 3f, cap = StrokeCap.Round)
        )
        val startNorm = when (shape) {
            WordContourShape.STEADY -> 0.5f
            WordContourShape.ATTACK_DROP -> 1f
            else -> 0f
        }
        val endNorm = when (shape) {
            WordContourShape.STEADY -> 0.5f
            WordContourShape.ATTACK_DROP -> 0f
            else -> 1f
        }
        drawCircle(
            color = lineColor,
            radius = 4.5f,
            center = Offset(padX, padY + usableH * (1f - startNorm))
        )
        drawCircle(
            color = lineColor,
            radius = 4.5f,
            center = Offset(w - padX, padY + usableH * (1f - endNorm))
        )
    }
}
