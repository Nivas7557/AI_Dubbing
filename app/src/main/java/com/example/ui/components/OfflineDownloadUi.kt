// File: OfflineDownloadUi.kt
// Purpose: Redesigned, studio-grade offline model download manager UI with live active-downloads
// summary banner, smooth animated progress bars, multi-file bundle step pills, speed/ETA telemetry,
// and clear Pause/Resume/Retry/Cancel states adhering to Material 3 and 48.dp touch targets.
package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.models.BundleFileStatus
import com.example.data.models.ModelDownloadState
import com.example.data.models.OfflineModelKind
import com.example.data.models.OfflineModelManager
import com.example.data.models.OfflineModelSpec
import com.example.data.models.OfflineModelStage
import com.example.ui.theme.StudioIcons
import java.util.Locale

@Composable
fun ActiveDownloadsBanner(
    allSpecs: List<OfflineModelSpec>,
    states: Map<String, ModelDownloadState>,
    onPauseAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeEntries = allSpecs.mapNotNull { spec ->
        val st = states[spec.id]
        val isActiveDownloading = st is ModelDownloadState.Downloading &&
            st.progressPercent < 100 &&
            !st.phaseLabel.startsWith("Verifying", ignoreCase = true)
        if (isActiveDownloading || st is ModelDownloadState.Paused) spec to st else null
    }
    AnimatedVisibility(
        visible = activeEntries.isNotEmpty(),
        enter = fadeIn(spring()) + expandVertically(spring()),
        exit = fadeOut(spring()) + shrinkVertically(spring()),
        modifier = modifier
    ) {
        val downloading = activeEntries.filter { it.second is ModelDownloadState.Downloading }
        val pausedCount = activeEntries.size - downloading.size
        val totalDownloaded = activeEntries.sumOf {
            when (val s = it.second) {
                is ModelDownloadState.Downloading -> s.bytesDownloaded
                is ModelDownloadState.Paused -> s.bytesDownloaded
                else -> 0L
            }
        }
        val totalSize = activeEntries.sumOf {
            when (val s = it.second) {
                is ModelDownloadState.Downloading -> s.totalBytes.coerceAtLeast(s.bytesDownloaded)
                is ModelDownloadState.Paused -> s.totalBytes.coerceAtLeast(s.bytesDownloaded)
                else -> 0L
            }
        }
        val combinedProgress = if (totalSize > 0L) (totalDownloaded.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f) else 0f
        val animatedProgress by animateFloatAsState(
            targetValue = combinedProgress,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "active_banner_progress"
        )
        val combinedPct = (combinedProgress * 100f).toInt().coerceIn(0, 100)
        val combinedSpeedBps = downloading.sumOf { (it.second as ModelDownloadState.Downloading).bytesPerSecond }
        val leadDownloading = downloading.firstOrNull()
        val headerTitle = when {
            downloading.isNotEmpty() -> if (downloading.size == 1) {
                "Downloading ${leadDownloading!!.first.name}"
            } else {
                "Downloading ${downloading.size} models"
            }
            else -> if (pausedCount == 1) "1 paused download saved" else "$pausedCount paused downloads saved"
        }
        val speedSummary = when {
            downloading.isEmpty() -> "Tap Continue below to resume"
            combinedSpeedBps >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB/s", combinedSpeedBps / (1024.0 * 1024.0))
            combinedSpeedBps >= 1024.0 -> String.format(Locale.US, "%.0f KB/s", combinedSpeedBps / 1024.0)
            else -> (leadDownloading?.second as? ModelDownloadState.Downloading)?.phaseLabel ?: "Connecting"
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(
                width = 1.dp,
                color = if (downloading.isNotEmpty()) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                }
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("active_downloads_banner")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                (if (downloading.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary)
                                    .copy(alpha = 0.12f),
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        )
                    )
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            color = if (downloading.isNotEmpty()) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.tertiaryContainer
                            },
                            shape = CircleShape,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (downloading.isNotEmpty()) {
                                    CircularProgressIndicator(
                                        progress = { animatedProgress.coerceAtLeast(0.05f) },
                                        strokeWidth = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f),
                                        modifier = Modifier.size(24.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = StudioIcons.Pause,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${OfflineModelManager.formatBytes(totalDownloaded)} / ${OfflineModelManager.formatBytes(totalSize)} • $speedSummary" +
                                    if (downloading.isNotEmpty() && pausedCount > 0) " • $pausedCount paused" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "$combinedPct%",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (downloading.isNotEmpty()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            }
                        )
                    }

                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        color = if (downloading.isNotEmpty()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(50))
                    )

                    if (downloading.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val sub = (leadDownloading?.second as? ModelDownloadState.Downloading)
                            Text(
                                text = if (sub != null && sub.fileCount > 1) {
                                    "File ${sub.fileIndex}/${sub.fileCount} • ${sub.currentFileLabel}"
                                } else {
                                    "Auto-resume enabled on network drops"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = onPauseAll,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("pause_all_downloads_button")
                            ) {
                                Icon(StudioIcons.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Pause All")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OfflineModelDownloadCard(
    spec: OfflineModelSpec,
    state: ModelDownloadState,
    isActive: Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onActivate: () -> Unit,
    onDelete: () -> Unit
) {
    val isDownloading = state is ModelDownloadState.Downloading
    val isPaused = state is ModelDownloadState.Paused
    val isInstalled = state is ModelDownloadState.Installed
    val isFailed = state is ModelDownloadState.Failed

    val borderColor = when {
        isDownloading -> MaterialTheme.colorScheme.primary
        isActive -> MaterialTheme.colorScheme.primary
        isPaused -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
        isFailed -> MaterialTheme.colorScheme.error.copy(alpha = 0.75f)
        isInstalled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = when {
                isActive || isDownloading -> MaterialTheme.colorScheme.surfaceContainerHigh
                else -> MaterialTheme.colorScheme.surfaceContainer
            }
        ),
        border = BorderStroke(
            width = if (isActive || isDownloading) 1.5.dp else 1.dp,
            color = borderColor
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("model_card_${spec.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            // Header row: Model icon/title + metadata + dynamic status pill
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = when {
                            isActive || isInstalled -> MaterialTheme.colorScheme.primaryContainer
                            isDownloading -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            isPaused -> MaterialTheme.colorScheme.tertiaryContainer
                            isFailed -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when (spec.stage) {
                                    OfflineModelStage.STT_BRAIN -> StudioIcons.GraphicEq
                                    OfflineModelStage.TRANSLATE_BRAIN -> StudioIcons.Subtitles
                                    OfflineModelStage.TTS_VOICE -> StudioIcons.RecordVoiceOver
                                },
                                contentDescription = null,
                                tint = when {
                                    isActive || isInstalled || isDownloading -> MaterialTheme.colorScheme.primary
                                    isPaused -> MaterialTheme.colorScheme.onTertiaryContainer
                                    isFailed -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = spec.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${spec.stage.badge} • ${spec.languageLabel}" +
                                if (spec.approxSizeMb > 0f) {
                                    " • ~${String.format(Locale.US, "%.1f MB", spec.approxSizeMb)}"
                                } else {
                                    ""
                                },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                ModelStatusBadge(spec = spec, state = state, isActive = isActive)
            }

            if (spec.description.isNotBlank() && !isDownloading) {
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // State-specific download engine panel
            when (state) {
                is ModelDownloadState.Downloading -> {
                    DownloadingPanel(
                        specId = spec.id,
                        state = state,
                        onPause = onPause,
                        onCancel = onCancel
                    )
                }

                is ModelDownloadState.Paused -> {
                    PausedPanel(
                        specId = spec.id,
                        state = state,
                        onResume = onResume,
                        onCancel = onCancel
                    )
                }

                is ModelDownloadState.Installed -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val canActivate = spec.stage == OfflineModelStage.TTS_VOICE ||
                            spec.stage == OfflineModelStage.STT_BRAIN ||
                            spec.kind == OfflineModelKind.CUSTOM_ENGINE
                        val sizeText = OfflineModelManager.formatBytes(state.sizeBytes)

                        if (isActive) {
                            Button(
                                onClick = {},
                                enabled = false,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("active_model_${spec.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Active Mode • $sizeText",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            FilledTonalButton(
                                onClick = onActivate,
                                enabled = canActivate,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("activate_model_${spec.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (canActivate) {
                                        "Activate • $sizeText"
                                    } else {
                                        "Saved • $sizeText"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_model_${spec.id}")
                        ) {
                            Icon(
                                imageVector = StudioIcons.DeleteOutline,
                                contentDescription = "Delete downloaded model",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                is ModelDownloadState.Failed -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = StudioIcons.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.errorMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                if (state.savedBytes > 0L) {
                                    Text(
                                        text = "${OfflineModelManager.formatBytes(state.savedBytes)} already saved safely",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = if (state.canResume) onResume else onDownload,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("retry_model_${spec.id}")
                        ) {
                            Icon(StudioIcons.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (state.canResume) "Resume Safely" else "Retry Download")
                        }
                        if (state.canResume) {
                            OutlinedButton(
                                onClick = onCancel,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("cancel_model_${spec.id}")
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Clear")
                            }
                        }
                    }
                }

                else -> {
                    Button(
                        onClick = onDownload,
                        enabled = spec.primaryUrl.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("download_model_${spec.id}")
                    ) {
                        Icon(StudioIcons.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        val sizeSuffix = if (spec.approxSizeMb > 0f) {
                            " (~${String.format(Locale.US, "%.0f MB", spec.approxSizeMb)})"
                        } else {
                            ""
                        }
                        Text("Download One-Time$sizeSuffix", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelStatusBadge(
    spec: OfflineModelSpec,
    state: ModelDownloadState,
    isActive: Boolean
) {
    val (label, bg, fg) = when {
        isActive -> Triple(
            "ACTIVE",
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.onPrimary
        )
        state is ModelDownloadState.Downloading -> {
            val txt = when {
                state.phaseLabel.startsWith("Verifying", ignoreCase = true) ||
                    state.phaseLabel.startsWith("Saving", ignoreCase = true) -> "SAVING"
                state.phaseLabel.startsWith("Retrying", ignoreCase = true) -> "RETRY"
                else -> "${state.progressPercent}%"
            }
            Triple(
                txt,
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        state is ModelDownloadState.Paused -> Triple(
            "PAUSED",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        state is ModelDownloadState.Failed -> Triple(
            "ERROR",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        state is ModelDownloadState.Installed && spec.runtimeStatus == "LIVE" -> Triple(
            "READY",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        spec.runtimeStatus != "LIVE" -> Triple(
            "COMPANION",
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        else -> Triple(
            spec.tierLabel.uppercase(Locale.US),
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Surface(color = bg, shape = RoundedCornerShape(50)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun DownloadingPanel(
    specId: String,
    state: ModelDownloadState.Downloading,
    onPause: () -> Unit,
    onCancel: () -> Unit
) {
    val targetProgress = if (state.totalBytes > 0L) {
        (state.progressPercent / 100f).coerceIn(0f, 1f)
    } else {
        0f
    }
    val smoothProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "model_dl_progress_$specId"
    )
    val showIndeterminate = state.isIndeterminate ||
        (state.totalBytes <= 0L && !state.phaseLabel.startsWith("Verifying", ignoreCase = true))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Multi-file bundle step pills (Whisper Enc -> Dec -> Tok / Piper Model -> Config)
        if (state.fileStatuses.size > 1) {
            BundleStepRow(statuses = state.fileStatuses)
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.padding(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.fileCount > 1) {
                                "${state.phaseLabel} • File ${state.fileIndex}/${state.fileCount}: ${state.currentFileLabel}"
                            } else {
                                "${state.phaseLabel}${if (state.currentFileLabel.isNotBlank()) " • ${state.currentFileLabel}" else ""}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(OfflineModelManager.formatBytes(state.bytesDownloaded))
                                if (state.totalBytes > 0L) {
                                    append(" / ")
                                    append(OfflineModelManager.formatBytes(state.totalBytes))
                                }
                                if (state.speedLabel.isNotBlank()) {
                                    append(" • ")
                                    append(state.speedLabel)
                                }
                                if (state.etaLabel.isNotBlank()) {
                                    append(" • ")
                                    append(state.etaLabel)
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (showIndeterminate) "..." else "${state.progressPercent}%",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (showIndeterminate) {
                    LinearProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(50))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { smoothProgress },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(50))
                    )
                }
            }
        }

        val isFinalizing = state.progressPercent >= 100 ||
            state.phaseLabel.startsWith("Verifying", ignoreCase = true) ||
            state.phaseLabel.startsWith("Saving", ignoreCase = true)

        if (isFinalizing) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Saving & verifying offline model...",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(
                    onClick = onPause,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("pause_model_$specId")
                ) {
                    Icon(StudioIcons.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pause")
                }
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("cancel_model_$specId")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun PausedPanel(
    specId: String,
    state: ModelDownloadState.Paused,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val smoothProgress by animateFloatAsState(
        targetValue = if (state.totalBytes > 0L) (state.progressPercent / 100f).coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "model_paused_progress_$specId"
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.fileStatuses.size > 1) {
            BundleStepRow(statuses = state.fileStatuses)
        }
        LinearProgressIndicator(
            progress = { smoothProgress },
            color = MaterialTheme.colorScheme.tertiary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(50))
        )
        Text(
            text = "${state.statusLabel} • ${state.progressPercent}% (${OfflineModelManager.formatBytes(state.bytesDownloaded)}" +
                (if (state.totalBytes > 0L) " / ${OfflineModelManager.formatBytes(state.totalBytes)}" else "") +
                " saved)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.tertiary
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = onResume,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("resume_model_$specId")
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Continue")
            }
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("cancel_model_$specId")
            ) {
                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun BundleStepRow(statuses: List<BundleFileStatus>) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
    ) {
        statuses.forEachIndexed { idx, step ->
            val bg = when {
                step.isComplete -> MaterialTheme.colorScheme.primaryContainer
                step.isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                else -> MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val fg = when {
                step.isComplete -> MaterialTheme.colorScheme.onPrimaryContainer
                step.isActive -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val border = if (step.isActive) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
            } else {
                null
            }
            Surface(
                color = bg,
                border = border,
                shape = RoundedCornerShape(50)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    if (step.isComplete) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    Text(
                        text = "${idx + 1}. ${step.shortLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (step.isActive || step.isComplete) FontWeight.SemiBold else FontWeight.Normal,
                        color = fg
                    )
                }
            }
        }
    }
}
