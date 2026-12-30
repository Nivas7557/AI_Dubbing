// File: StudioQuickTools.kt
// Purpose: Interactive Studio guidance components (tap-to-learn ? dialogs, live control hints,
// expandable tab control explorers) and the interactive in-Studio Re-Translate card.
package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audio.OfflineTranslateCatalog
import com.example.domain.model.DubLanguage
import com.example.ui.theme.StudioIcons

/**
 * Structured plain-language explanation displayed when a user taps a control's `?` icon
 * or selects a control inside a tab's interactive guide explorer.
 */
data class ControlGuideInfo(
    val title: String,
    val summary: String,
    val lowLabel: String,
    val highLabel: String,
    val proTip: String
)

@Composable
fun InteractiveControlHelpButton(
    guide: ControlGuideInfo,
    testTag: String,
    modifier: Modifier = Modifier
) {
    var showDialog by remember { mutableStateOf(false) }

    IconButton(
        onClick = { showDialog = true },
        modifier = modifier.testTag(testTag)
    ) {
        Icon(
            imageVector = StudioIcons.HelpOutline,
            contentDescription = "How ${guide.title} works",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
    }

    if (showDialog) {
        ControlGuideDialog(
            guide = guide,
            onDismiss = { showDialog = false }
        )
    }
}

@Composable
fun ControlGuideDialog(
    guide: ControlGuideInfo,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = StudioIcons.HelpOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = guide.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = guide.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Text(
                                text = "Lower / Left",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = guide.lowLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Text(
                                text = "Higher / Right",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = guide.highLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tip: ${guide.proTip}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it")
            }
        }
    )
}

@Composable
fun StudioTabTipBanner(
    icon: ImageVector,
    title: String,
    tip: String,
    guides: List<ControlGuideInfo> = emptyList(),
    forceExpanded: Boolean = false,
    modifier: Modifier = Modifier
) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    var selectedGuideIndex by rememberSaveable(title) { mutableStateOf(0) }
    val showExplorer = (expanded || forceExpanded) && guides.isNotEmpty()
    val safeIndex = selectedGuideIndex.coerceIn(0, (guides.size - 1).coerceAtLeast(0))

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (showExplorer) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            }
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tip,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (guides.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = { expanded = !expanded },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("tab_guide_toggle_${title.lowercase().replace(' ', '_')}")
                    ) {
                        Icon(
                            imageVector = StudioIcons.HelpOutline,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (showExplorer) "Close" else "Guide",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showExplorer) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        guides.forEachIndexed { idx, info ->
                            FilterChip(
                                selected = safeIndex == idx,
                                onClick = { selectedGuideIndex = idx },
                                label = {
                                    Text(
                                        text = info.title,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                modifier = Modifier.testTag("guide_chip_$idx")
                            )
                        }
                    }

                    val activeGuide = guides[safeIndex]
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Text(
                                text = activeGuide.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "← ${activeGuide.lowLabel}   •   → ${activeGuide.highLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Tip: ${activeGuide.proTip}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QuickRetranslateCard(
    sourceLanguage: String,
    currentTargetCode: String,
    lineCount: Int,
    isBusy: Boolean,
    showBakeButton: Boolean,
    onRetranslate: (DubLanguage) -> Unit,
    onBakeVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedCode by rememberSaveable(currentTargetCode) {
        mutableStateOf(
            DubLanguage.fromCodeOrName(currentTargetCode).isoCode.takeIf {
                OfflineTranslateCatalog.isSupported(it)
            } ?: DubLanguage.TELUGU.isoCode
        )
    }
    val selectedLanguage = DubLanguage.fromCodeOrName(selectedCode)
    val isSupportedOffline = OfflineTranslateCatalog.isSupported(selectedLanguage.isoCode)
    val displaySource = if (sourceLanguage.isBlank() || sourceLanguage.equals("auto", ignoreCase = true)) {
        "Auto-Detect"
    } else {
        DubLanguage.fromCodeOrName(sourceLanguage).displayName
    }
    val retranslateGuide = remember {
        ControlGuideInfo(
            title = "Re-Translate & Bake Flow",
            summary = "Re-Translate converts all spoken original dialogue lines into the chosen language offline using ML Kit, cleans punctuation, and recalculates syllable counts for lip-sync timing.",
            lowLabel = "Step 1: Pick language & tap Re-Translate",
            highLabel = "Step 2: Edit any line if needed, then tap Bake Voice",
            proTip = "Re-Translate only updates text. Tap Bake Voice afterwards to generate the new dubbed audio."
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = StudioIcons.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Quick Re-Translate ($lineCount lines)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = "$displaySource → ${selectedLanguage.displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                InteractiveControlHelpButton(
                    guide = retranslateGuide,
                    testTag = "retranslate_help_button"
                )
            }

            // Interactive 3-step micro-indicator
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                StepHintBadge("1. Pick Language", active = true)
                StepHintBadge("2. Re-Translate Text", active = isSupportedOffline && lineCount > 0)
                if (showBakeButton) {
                    StepHintBadge("3. Bake Voice", active = lineCount > 0)
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                OfflineTranslateCatalog.packs.forEach { pack ->
                    val isSelected = selectedLanguage.isoCode.equals(pack.isoCode, ignoreCase = true)
                    FilterChip(
                        selected = isSelected,
                        enabled = !isBusy,
                        onClick = { selectedCode = pack.isoCode },
                        label = {
                            Text(
                                text = pack.displayName,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        modifier = Modifier.testTag("studio_retranslate_lang_${pack.isoCode}")
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = { onRetranslate(selectedLanguage) },
                    enabled = !isBusy && lineCount > 0 && isSupportedOffline,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(48.dp)
                        .testTag("studio_retranslate_button")
                ) {
                    Icon(
                        imageVector = StudioIcons.Repeat,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Re-Translate",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                if (showBakeButton) {
                    FilledTonalButton(
                        onClick = onBakeVoice,
                        enabled = !isBusy && lineCount > 0,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("studio_retranslate_bake_button")
                    ) {
                        Icon(
                            imageVector = StudioIcons.AutoFixHigh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Bake Voice",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            Text(
                text = if (isSupportedOffline) {
                    "Free offline ML Kit • Cleans punctuation, detects source script & re-times syllables. Tap Bake Voice after re-translating to hear changes."
                } else {
                    "ML Kit offline pack isn't available for ${selectedLanguage.displayName} yet."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StepHintBadge(text: String, active: Boolean) {
    Surface(
        color = if (active) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun PipelineProgressControlCard(
    stage: String,
    progressPercent: Int,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safePercent = progressPercent.coerceIn(0, 100)
    val animatedProgress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = safePercent / 100f,
        label = "pipeline_progress_anim"
    )
    val accentColor = if (isPaused) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.primary
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (isPaused) 0.55f else 0.25f)),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp)
            ) {
                Text(
                    text = if (isPaused) "Paused · $stage" else stage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isPaused) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = accentColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "$safePercent%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        modifier = Modifier
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("pipeline_progress_percent")
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { animatedProgress },
                    color = accentColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    drawStopIndicator = {},
                    modifier = Modifier
                        .weight(1f)
                        .height(8.dp)
                        .testTag("pipeline_linear_progress")
                )
                IconButton(
                    onClick = onTogglePause,
                    modifier = Modifier.testTag("pipeline_pause_resume_button")
                ) {
                    Icon(
                        imageVector = if (isPaused) {
                            Icons.Rounded.PlayArrow
                        } else {
                            StudioIcons.Pause
                        },
                        contentDescription = if (isPaused) "Continue processing" else "Pause processing",
                        tint = accentColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("pipeline_cancel_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel processing",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
