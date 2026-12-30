// File: HomeScreen.kt
// Purpose: Main dashboard listing dubbing projects, hero banner metrics, Android Photo Picker
// video import flow, usage guide dialog, and navigation to Dub Console / Colab Bridge.
package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.BuildConfig
import com.example.R
import com.example.data.local.DubProjectEntity
import com.example.domain.model.DubLanguage
import com.example.domain.model.ProjectStatus
import com.example.domain.model.formatTimestampMs
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.example.ui.components.ColabStatusCard
import com.example.ui.components.StatusPill
import com.example.ui.viewmodel.ColabConnectionState
import com.example.ui.viewmodel.ImportState
import com.example.ui.viewmodel.StudioViewModel

private enum class DashboardStatusFilter(val label: String) {
    ALL("All"),
    READY("Ready"),
    SCRIPT("Script"),
    DRAFT("Draft"),
    FAILED("Failed")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: StudioViewModel,
    onOpenDubConsole: (Long) -> Unit,
    onOpenPlayerLab: (Long) -> Unit,
    onOpenColabBridge: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val colabState by viewModel.colabState.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val offlineState by viewModel.offlineModelsState.collectAsStateWithLifecycle()
    val downloadedTranslateLangs by viewModel.downloadedTranslateLangs.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showUsageGuide by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(DashboardStatusFilter.ALL) }

    val installedOnnxCount = offlineState.states.values.count {
        it is com.example.data.models.ModelDownloadState.Installed
    }
    val totalOfflineAssets = installedOnnxCount + downloadedTranslateLangs.size

    val filteredProjects = remember(projects, searchQuery, activeFilter) {
        val q = searchQuery.trim().lowercase()
        projects.filter { project ->
            val matchesFilter = when (activeFilter) {
                DashboardStatusFilter.ALL -> true
                DashboardStatusFilter.READY -> project.status == ProjectStatus.READY.name
                DashboardStatusFilter.SCRIPT -> project.status == ProjectStatus.SCRIPT_READY.name
                DashboardStatusFilter.DRAFT -> project.status == ProjectStatus.DRAFT.name ||
                    project.status == ProjectStatus.ANALYZING.name ||
                    project.status == ProjectStatus.SYNTHESIZING.name
                DashboardStatusFilter.FAILED -> project.status == ProjectStatus.FAILED.name
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true
            val langName = DubLanguage.fromCodeOrName(project.targetLanguageCode).displayName.lowercase()
            project.title.lowercase().contains(q) ||
                langName.contains(q) ||
                project.sourceLanguage.lowercase().contains(q) ||
                project.voiceProfileSummary.lowercase().contains(q)
        }
    }

    LaunchedEffect(importState) {
        if (importState is ImportState.Error) {
            snackbarHostState.showSnackbar((importState as ImportState.Error).message)
            viewModel.clearImportError()
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importPickedVideo(uri) { projectId ->
                onOpenDubConsole(projectId)
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = { showUsageGuide = true },
                        modifier = Modifier.testTag("usage_guide_button")
                    ) {
                        Icon(
                            imageVector = StudioIcons.HelpOutline,
                            contentDescription = "VoxDub Usage Guidelines",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.MovieCreation,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "VoxDub Studio",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "AI Voice & Cinema Dubbing • V${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("home_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Open Studio Settings & Offline Models",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
            ) {
                item {
                    HeroDubbingBanner(
                        isImporting = importState is ImportState.Importing,
                        onPickVideo = {
                            videoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        }
                    )
                }

                // Interactive Engine & GPU Bridge Quick Strip
                item {
                    val isConnected = colabState is ColabConnectionState.Connected
                    val isLinked = settings.colabServerUrl.isNotBlank()
                    val activeModelName = (offlineState.catalog + offlineState.customModels)
                        .firstOrNull { it.id == offlineState.activeModelId }?.name
                        ?: "Minor Offline Engine"

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp)
                        ) {
                            Surface(
                                onClick = onOpenSettings,
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_models_quick_pill")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = StudioIcons.Tune,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (settings.preferBuiltInMinorEngine) "Offline Default" else "Hybrid Engine",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = activeModelName,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            Surface(
                                onClick = onOpenColabBridge,
                                shape = RoundedCornerShape(12.dp),
                                color = if (isConnected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("colab_bridge_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isConnected) StudioIcons.CloudDone else StudioIcons.CloudQueue,
                                        contentDescription = "Configure Colab GPU Bridge",
                                        tint = if (isConnected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.secondary
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = when {
                                            isConnected -> "GPU Live"
                                            isLinked -> "GPU Bridge"
                                            else -> "Colab GPU"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isConnected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Dubbing Status Dashboard (4 compact metric tiles)
                item {
                    val readyCount = projects.count { it.status == ProjectStatus.READY.name }
                    val draftCount = projects.count {
                        it.status == ProjectStatus.DRAFT.name ||
                            it.status == ProjectStatus.SCRIPT_READY.name ||
                            it.status == ProjectStatus.ANALYZING.name ||
                            it.status == ProjectStatus.SYNTHESIZING.name
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        DashboardMetricTile(
                            label = "Clips",
                            value = projects.size.toString(),
                            accent = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        DashboardMetricTile(
                            label = "Ready",
                            value = readyCount.toString(),
                            accent = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        DashboardMetricTile(
                            label = "In Work",
                            value = draftCount.toString(),
                            accent = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.weight(1f)
                        )
                        DashboardMetricTile(
                            label = "Offline",
                            value = totalOfflineAssets.toString(),
                            accent = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Quick Default Target Language Selector
                item {
                    val selectedLang = DubLanguage.fromCodeOrName(settings.defaultTargetLanguageCode)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Default Dub Language",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            DubLanguage.entries.forEach { lang ->
                                FilterChip(
                                    selected = selectedLang == lang,
                                    onClick = { viewModel.updateDefaultTargetLanguage(lang.isoCode) },
                                    label = { Text(lang.displayName) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    modifier = Modifier.testTag("home_lang_chip_${lang.isoCode}")
                                )
                            }
                        }
                    }
                }

                // Google Colab GPU Notebook Status Checker & Connection URL Card
                item {
                    ColabStatusCard(
                        savedUrl = settings.colabServerUrl,
                        colabState = colabState,
                        onConnectAndCheck = viewModel::saveAndTestColabUrl,
                        onRefreshStatus = viewModel::checkColabStatus,
                        onOpenGuide = onOpenColabBridge
                    )
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Dubbing Projects (${filteredProjects.size}/${projects.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Search & Quick Actions",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (projects.isNotEmpty()) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Search clips, language or voice tone...") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dashboard_search_input")
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                DashboardStatusFilter.entries.forEach { filter ->
                                    val count = when (filter) {
                                        DashboardStatusFilter.ALL -> projects.size
                                        DashboardStatusFilter.READY -> projects.count { it.status == ProjectStatus.READY.name }
                                        DashboardStatusFilter.SCRIPT -> projects.count { it.status == ProjectStatus.SCRIPT_READY.name }
                                        DashboardStatusFilter.DRAFT -> projects.count {
                                            it.status == ProjectStatus.DRAFT.name ||
                                                it.status == ProjectStatus.ANALYZING.name ||
                                                it.status == ProjectStatus.SYNTHESIZING.name
                                        }
                                        DashboardStatusFilter.FAILED -> projects.count { it.status == ProjectStatus.FAILED.name }
                                    }
                                    FilterChip(
                                        selected = activeFilter == filter,
                                        onClick = { activeFilter = filter },
                                        label = { Text("${filter.label} ($count)") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier.testTag("dashboard_filter_${filter.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }

                if (projects.isEmpty()) {
                    item {
                        EmptyProjectsCard(
                            onPickVideo = {
                                videoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                )
                            }
                        )
                    }
                } else if (filteredProjects.isEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(20.dp)
                            ) {
                                Text("No matching projects", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Try another keyword or clear the status filter.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(
                                    onClick = {
                                        searchQuery = ""
                                        activeFilter = DashboardStatusFilter.ALL
                                    }
                                ) {
                                    Text("Clear Search & Filters")
                                }
                            }
                        }
                    }
                } else {
                    items(filteredProjects, key = { it.id }) { project ->
                        ProjectItemCard(
                            project = project,
                            onOpenConsole = { onOpenDubConsole(project.id) },
                            onOpenPlayer = { onOpenPlayerLab(project.id) },
                            onDelete = { viewModel.deleteProject(project.id) }
                        )
                    }
                }
            }
        }
    }

    if (showUsageGuide) {
        UsageGuideDialog(onDismiss = { showUsageGuide = false })
    }
}

@Composable
private fun HeroDubbingBanner(
    isImporting: Boolean,
    onPickVideo: () -> Unit
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_studio_hero_1798218387490)
    } else {
        null
    }

    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            AsyncImage(
                model = R.drawable.img_studio_hero_1798218387490,
                contentDescription = "VoxDub AI Dubbing Studio",
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(MaterialTheme.shapes.large)
            )

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.20f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
                            )
                        )
                    )
            )

            Column(
                verticalArrangement = Arrangement.Bottom,
                modifier = Modifier
                    .matchParentSize()
                    .padding(18.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = "LIP-TIMED • EMOTION & DEPTH PRESERVED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Dub any video in natural cadence",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Preserve pitch depth, pauses & BGM — built-in Gemini DSP or linked Free Colab GPU.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onPickVideo,
                    enabled = !isImporting,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pick_video_button")
                ) {
                    if (isImporting) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Analyzing Video Acoustics...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Pick Video to Dub", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectItemCard(
    project: DubProjectEntity,
    onOpenConsole: () -> Unit,
    onOpenPlayer: () -> Unit,
    onDelete: () -> Unit
) {
    val status = runCatching { ProjectStatus.valueOf(project.status) }.getOrDefault(ProjectStatus.DRAFT)
    val lang = DubLanguage.fromCodeOrName(project.targetLanguageCode)

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenConsole)
            .testTag("project_card_${project.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = project.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${project.sourceLanguage} -> ${lang.displayName} • ${formatTimestampMs(project.durationMs)} • ${project.detectedPitchHz.toInt()} Hz",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                StatusPill(status = status)
            }

            if (project.voiceProfileSummary.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = project.voiceProfileSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(
                    onClick = onOpenConsole,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Dub Console")
                }

                if (status == ProjectStatus.READY) {
                    Button(
                        onClick = onOpenPlayer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Player Lab")
                    }
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_project_${project.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Delete project",
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyProjectsCard(onPickVideo: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
        ) {
            Icon(
                imageVector = StudioIcons.VideoLibrary,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "No dubbed clips yet",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Pick a clip from your gallery to extract vocal pitch, pauses, and lip-matched dubbing cues.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(14.dp))
            FilledTonalButton(onClick = onPickVideo) {
                Text("Select First Video")
            }
        }
    }
}

@Composable
private fun DashboardMetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 8.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun UsageGuideDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "VoxDub Usage Guidelines",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                GuideStepItem(
                    step = "1. Pick Video & Analyze Beats",
                    detail = "Tap 'Pick Video to Dub', pick target language (Telugu, Hindi, English, etc.), then tap 'Analyze Emotions & Lip-Timed Script'. Gemini splits dramatic shifts (e.g. shout -> slow whisper) into separate timed micro-beats."
                )
                GuideStepItem(
                    step = "2. Fine-Tune Cues & Emotion",
                    detail = "Tap the pencil icon on any cue to tweak wording, Emotion (Fierce, Whisper, Dramatic, Sad), Cue Pitch, or Speaking Cadence."
                )
                GuideStepItem(
                    step = "3. Choose Voice Engine",
                    detail = "• Built-in Gemini Neural Voice: Phone-ready 24 kHz studio actors with beat-level acting tags ([shouting], [whispers], [slowly]). Pick Auto Match or a specific cast voice.\n• Free Colab GPU (1:1 Clone): Extracts a starting voice clip from the original actor's vocals via Demucs, transfers beat prosody with Edge-TTS, and clones their real voice via Seed-VC."
                )
                GuideStepItem(
                    step = "4. Player Lab & Crisp MP4 Export",
                    detail = "Toggle Original vs AI Dubbed Mix in real time. Keep Live Pitch at 1.00x and Throat Depth at 0% for clearest natural voice, adjust Original BGM %, and tap 'Export Crisp MP4' (saved to Movies/VoxDub)."
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got It")
            }
        }
    )
}

@Composable
private fun GuideStepItem(step: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = step,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

