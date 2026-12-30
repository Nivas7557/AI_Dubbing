// File: HomeScreen.kt
// Purpose: Two-tab main dashboard host featuring left 'Projects' tab and right 'Studio' tab
// with an animated segmented tab switcher, swipeable HorizontalPager, and Usage Guide dialog.
package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.models.ModelDownloadState
import com.example.domain.model.DubLanguage
import com.example.domain.model.ProjectStatus
import com.example.ui.components.DashboardStatusFilter
import com.example.ui.components.HomeProjectsTab
import com.example.ui.components.HomeStudioTab
import com.example.ui.theme.StudioIcons
import com.example.ui.viewmodel.ColabConnectionState
import com.example.ui.viewmodel.ImportState
import com.example.ui.viewmodel.StudioViewModel
import kotlinx.coroutines.launch

private enum class HomeTab(val index: Int) {
    PROJECTS(0),
    STUDIO(1)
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

    val pagerState = rememberPagerState(
        initialPage = HomeTab.PROJECTS.index,
        pageCount = { HomeTab.entries.size }
    )
    val coroutineScope = rememberCoroutineScope()

    val installedOnnxCount = offlineState.states.values.count {
        it is ModelDownloadState.Installed
    }
    val totalOfflineAssets = installedOnnxCount + downloadedTranslateLangs.size
    val activeModelName = (offlineState.catalog + offlineState.customModels)
        .firstOrNull { it.id == offlineState.activeModelId }?.name
        ?: "Minor Offline Engine"
    val defaultLanguage = DubLanguage.fromCodeOrName(settings.defaultTargetLanguageCode)
    val isColabConnected = colabState is ColabConnectionState.Connected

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

    val launchVideoPicker = {
        videoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
        )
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
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Sticky Two-Tab Segmented Switcher (Left: Projects | Right: Studio)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                HomeSegmentedTabBar(
                    selectedTabIndex = pagerState.currentPage,
                    projectCount = projects.size,
                    isGpuLive = isColabConnected,
                    onSelectTab = { index ->
                        coroutineScope.launch {
                            pagerState.animateScrollToPage(
                                page = index,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                )
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { page ->
                when (page) {
                    HomeTab.PROJECTS.index -> {
                        HomeProjectsTab(
                            projects = projects,
                            filteredProjects = filteredProjects,
                            searchQuery = searchQuery,
                            activeFilter = activeFilter,
                            defaultLanguage = defaultLanguage,
                            preferOffline = settings.preferBuiltInMinorEngine,
                            totalOfflineAssets = totalOfflineAssets,
                            isImporting = importState is ImportState.Importing,
                            onSearchQueryChange = { searchQuery = it },
                            onFilterChange = { activeFilter = it },
                            onPickVideo = launchVideoPicker,
                            onOpenDubConsole = onOpenDubConsole,
                            onOpenPlayerLab = onOpenPlayerLab,
                            onDeleteProject = viewModel::deleteProject,
                            onSwitchToStudio = {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(HomeTab.STUDIO.index)
                                }
                            }
                        )
                    }

                    HomeTab.STUDIO.index -> {
                        HomeStudioTab(
                            isImporting = importState is ImportState.Importing,
                            preferBuiltInMinorEngine = settings.preferBuiltInMinorEngine,
                            activeModelName = activeModelName,
                            installedOnnxCount = installedOnnxCount,
                            downloadedTranslateCount = downloadedTranslateLangs.size,
                            defaultLanguage = defaultLanguage,
                            savedColabUrl = settings.colabServerUrl,
                            colabState = colabState,
                            onPickVideo = launchVideoPicker,
                            onSelectDefaultLanguage = { lang ->
                                viewModel.updateDefaultTargetLanguage(lang.isoCode)
                            },
                            onConnectAndCheckColab = viewModel::saveAndTestColabUrl,
                            onRefreshColabStatus = viewModel::checkColabStatus,
                            onOpenColabBridge = onOpenColabBridge,
                            onOpenSettings = onOpenSettings,
                            onOpenUsageGuide = { showUsageGuide = true }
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
private fun HomeSegmentedTabBar(
    selectedTabIndex: Int,
    projectCount: Int,
    isGpuLive: Boolean,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.height(54.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val tabWidth = maxWidth / 2
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedTabIndex,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                ),
                label = "home_tab_indicator"
            )

            // Animated Active Pill Background
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
            ) {}

            Row(modifier = Modifier.fillMaxSize()) {
                HomeTabButton(
                    label = stringResource(R.string.home_tab_projects),
                    icon = StudioIcons.VideoLibrary,
                    selected = selectedTabIndex == HomeTab.PROJECTS.index,
                    badgeCount = projectCount,
                    showLiveDot = false,
                    onClick = { onSelectTab(HomeTab.PROJECTS.index) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("home_tab_projects")
                )

                HomeTabButton(
                    label = stringResource(R.string.home_tab_studio),
                    icon = StudioIcons.Tune,
                    selected = selectedTabIndex == HomeTab.STUDIO.index,
                    badgeCount = null,
                    showLiveDot = isGpuLive,
                    onClick = { onSelectTab(HomeTab.STUDIO.index) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("home_tab_studio")
                )
            }
        }
    }
}

@Composable
private fun HomeTabButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badgeCount: Int?,
    showLiveDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "home_tab_color"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor
        )
        if (badgeCount != null && badgeCount > 0) {
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                shape = CircleShape,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
                Text(
                    text = badgeCount.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        } else if (showLiveDot) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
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
