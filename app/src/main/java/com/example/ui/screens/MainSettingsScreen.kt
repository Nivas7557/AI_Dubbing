// File: MainSettingsScreen.kt
// Purpose: Global Main Settings hub with 3 tabs (Models, Custom AI, Modulation) featuring a
// real HuggingFace Piper ONNX downloader, built-in minor offline engine audition & Android TTS
// voice-pack installer, one-time custom AI engine URL/file import, and continuous modulation defaults.
package com.example.ui.screens

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.OfflineTranslateCatalog
import com.example.data.models.ModelDownloadState
import com.example.data.models.OfflineModelCatalog
import com.example.data.models.OfflineModelKind
import com.example.data.models.OfflineModelManager
import com.example.data.models.OfflineModelSpec
import com.example.data.models.OfflineModelStage
import com.example.domain.model.DubEngineMode
import com.example.domain.model.DubLanguage
import com.example.ui.components.AdvancedModulationPanel
import com.example.ui.components.MlKitTranslatePackCard
import com.example.ui.components.OfflinePipelineOverviewCard
import com.example.ui.components.PitchCurveSelectorCard
import com.example.ui.components.SpeechSpeedAndPitchCard
import com.example.ui.viewmodel.StudioViewModel
import kotlinx.coroutines.launch

private enum class MainSettingsTab(
    val label: String,
    val icon: ImageVector,
    val tag: String
) {
    MODELS("AI Brains", StudioIcons.Memory, "settings_tab_models"),
    MODULATION("Voice & Dub", StudioIcons.Tune, "settings_tab_modulation"),
    CUSTOM("Custom AI", StudioIcons.AddLink, "settings_tab_custom")
}

private enum class OfflineBrainFilter(val label: String) {
    ALL("All"),
    TRANSLATE("Translate (Live)"),
    STT("STT Brains"),
    TTS("TTS Voices")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainSettingsScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onOpenColabBridge: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val modelsState by viewModel.offlineModelsState.collectAsStateWithLifecycle()
    val downloadedTranslateLangs by viewModel.downloadedTranslateLangs.collectAsStateWithLifecycle()
    val downloadingTranslateLangs by viewModel.downloadingTranslateLangs.collectAsStateWithLifecycle()
    val isPreviewingMinor by viewModel.isPreviewingMinorEngine.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(MainSettingsTab.MODELS) }
    var brainFilter by rememberSaveable { mutableStateOf(OfflineBrainFilter.ALL) }
    var customName by rememberSaveable { mutableStateOf("") }
    var customUrl by rememberSaveable { mutableStateOf("") }

    val installedOnnxCount = modelsState.states.values.count { it is ModelDownloadState.Installed }

    val localModelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalCustomModel(uri) { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            }
        }
    }

    val openSystemTtsInstaller: () -> Unit = {
        runCatching {
            val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            scope.launch {
                snackbarHostState.showSnackbar("Open Android Settings -> Language & Input -> Text-to-Speech to install offline voices.")
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Studio Settings", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Offline AI Brains • Voice Curves • Custom AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Text(
                            text = "Stored ${OfflineModelManager.formatBytes(modelsState.totalDiskBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                MainSettingsTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag(tab.tag)
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = { fadeIn(spring()) togetherWith fadeOut(spring()) },
                label = "main_settings_tab_anim",
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
            ) { tab ->
                when (tab) {
                    MainSettingsTab.MODELS -> {
                        val openSourceModels = modelsState.catalog.filter { it.kind == OfflineModelKind.OPEN_SOURCE_ONNX }
                        val filteredBrains = openSourceModels.filter { spec ->
                            when (brainFilter) {
                                OfflineBrainFilter.ALL -> true
                                OfflineBrainFilter.TRANSLATE -> spec.stage == OfflineModelStage.TRANSLATE_BRAIN
                                OfflineBrainFilter.STT -> spec.stage == OfflineModelStage.STT_BRAIN
                                OfflineBrainFilter.TTS -> spec.stage == OfflineModelStage.TTS_VOICE
                            }
                        }
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                OfflinePipelineOverviewCard(
                                    installedTranslateCount = downloadedTranslateLangs.size,
                                    installedOnnxCount = installedOnnxCount
                                )
                            }

                            item {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                ) {
                                    OfflineBrainFilter.entries.forEach { f ->
                                        FilterChip(
                                            selected = brainFilter == f,
                                            onClick = { brainFilter = f },
                                            label = { Text(f.label) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            ),
                                            modifier = Modifier.testTag("brain_filter_${f.name.lowercase()}")
                                        )
                                    }
                                }
                            }

                            if (brainFilter == OfflineBrainFilter.ALL || brainFilter == OfflineBrainFilter.TRANSLATE) {
                                item {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Live Offline Translation Packs",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "ML Kit • ~30 MB/lang",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                items(
                                    items = OfflineTranslateCatalog.packs,
                                    key = { "mlkit_${it.isoCode}" }
                                ) { pack ->
                                    MlKitTranslatePackCard(
                                        pack = pack,
                                        isInstalled = downloadedTranslateLangs.contains(pack.isoCode),
                                        isDownloading = downloadingTranslateLangs.contains(pack.isoCode),
                                        onDownload = {
                                            viewModel.downloadTranslatePack(pack.isoCode, pack.displayName) { msg ->
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            }
                                        },
                                        onDelete = {
                                            viewModel.deleteTranslatePack(pack.isoCode, pack.displayName) { msg ->
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            }
                                        }
                                    )
                                }
                            }

                            if (brainFilter == OfflineBrainFilter.ALL || brainFilter == OfflineBrainFilter.TTS) {
                                item {
                                    BuiltInMinorEngineCard(
                                        isActive = modelsState.activeModelId == OfflineModelCatalog.BUILT_IN_MINOR_ID,
                                        preferMinorDefault = settings.preferBuiltInMinorEngine,
                                        isPreviewing = isPreviewingMinor,
                                        onTogglePreferMinor = viewModel::updatePreferBuiltInMinorEngine,
                                        onSetActive = { viewModel.selectActiveOfflineModel(OfflineModelCatalog.BUILT_IN_MINOR_ID) },
                                        onPreviewVoice = {
                                            viewModel.previewBuiltInMinorVoice(
                                                language = DubLanguage.fromCodeOrName(settings.defaultTargetLanguageCode),
                                                profile = settings.modulationProfile
                                            ) { msg ->
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            }
                                        },
                                        onInstallSystemVoices = openSystemTtsInstaller
                                    )
                                }
                            }

                            item {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = when (brainFilter) {
                                            OfflineBrainFilter.STT -> "STT Brains • Basic -> Advanced"
                                            OfflineBrainFilter.TRANSLATE -> "Advanced Translation Brain (ONNX)"
                                            OfflineBrainFilter.TTS -> "TTS Voice Packs (Piper ONNX)"
                                            OfflineBrainFilter.ALL -> "Open-Source AI Brains & Voices"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "HuggingFace ONNX",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            items(
                                items = filteredBrains,
                                key = { it.id }
                            ) { spec ->
                                val state = modelsState.states[spec.id] ?: ModelDownloadState.NotInstalled
                                OfflineModelDownloadCard(
                                    spec = spec,
                                    state = state,
                                    isActive = modelsState.activeModelId == spec.id,
                                    onDownload = {
                                        viewModel.downloadCatalogModel(spec) { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        }
                                    },
                                    onPause = { viewModel.pauseModelDownload(spec.id) },
                                    onResume = {
                                        viewModel.resumeModelDownload(spec) { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        }
                                    },
                                    onCancel = { viewModel.cancelModelDownload(spec.id) },
                                    onActivate = {
                                        viewModel.selectActiveOfflineModel(spec.id)
                                        scope.launch { snackbarHostState.showSnackbar("${spec.name} set as active offline model.") }
                                    },
                                    onDelete = {
                                        viewModel.deleteOfflineModel(spec.id)
                                        scope.launch { snackbarHostState.showSnackbar("Deleted ${spec.name} to free storage.") }
                                    }
                                )
                            }

                            item {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "LIVE offline engines today: Audio Extraction (MediaCodec), Translation (ML Kit packs above), and Voice Rebuild (VoxDub Minor Engine + Piper ONNX voices). Whisper & NLLB encoders are pre-stageable by size (Basic -> Advanced) for companion native STT/NMT runtimes or PC GPU.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }

                    MainSettingsTab.CUSTOM -> {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.padding(16.dp)
                                    ) {
                                        Text(
                                            text = "One-Time Custom AI Engine Download",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "Paste any direct HTTPS link (.onnx, .tflite, .bin, .gguf, .zip) or import a local model file once — VoxDub stores it permanently inside offline app storage.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        OutlinedTextField(
                                            value = customName,
                                            onValueChange = { customName = it },
                                            label = { Text("Engine / Voice Name (Optional)") },
                                            placeholder = { Text("e.g. My Telugu IndicF5 Model") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("custom_engine_name_input")
                                        )
                                        OutlinedTextField(
                                            value = customUrl,
                                            onValueChange = { customUrl = it },
                                            label = { Text("Direct HTTPS Model URL") },
                                            placeholder = { Text("https://huggingface.co/.../model.onnx") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("custom_engine_url_input")
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Button(
                                                onClick = {
                                                    val urlSnap = customUrl.trim()
                                                    val nameSnap = customName.trim()
                                                    viewModel.downloadCustomEngine(nameSnap, urlSnap) { msg ->
                                                        scope.launch { snackbarHostState.showSnackbar(msg) }
                                                    }
                                                },
                                                enabled = customUrl.isNotBlank(),
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("custom_engine_download_button")
                                            ) {
                                                Icon(StudioIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Download Once")
                                            }
                                            OutlinedButton(
                                                onClick = { localModelPicker.launch(arrayOf("*/*")) },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("custom_engine_import_file_button")
                                            ) {
                                                Icon(StudioIcons.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Import File")
                                            }
                                        }
                                    }
                                }
                            }

                            item {
                                Text(
                                    text = "Your Custom Engines (${modelsState.customModels.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }

                            if (modelsState.customModels.isEmpty()) {
                                item {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "No custom engines saved yet. Paste a direct model URL above or import a file from your device storage.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                            } else {
                                items(modelsState.customModels, key = { it.id }) { spec ->
                                    val state = modelsState.states[spec.id] ?: ModelDownloadState.NotInstalled
                                    OfflineModelDownloadCard(
                                        spec = spec,
                                        state = state,
                                        isActive = modelsState.activeModelId == spec.id,
                                        onDownload = {
                                            viewModel.downloadCatalogModel(spec) { msg ->
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            }
                                        },
                                        onPause = { viewModel.pauseModelDownload(spec.id) },
                                        onResume = {
                                            viewModel.resumeModelDownload(spec) { msg ->
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            }
                                        },
                                        onCancel = { viewModel.cancelModelDownload(spec.id) },
                                        onActivate = {
                                            viewModel.selectActiveOfflineModel(spec.id)
                                            scope.launch { snackbarHostState.showSnackbar("${spec.name} selected.") }
                                        },
                                        onDelete = {
                                            viewModel.deleteOfflineModel(spec.id)
                                            scope.launch { snackbarHostState.showSnackbar("Removed ${spec.name}.") }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    MainSettingsTab.MODULATION -> {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(14.dp)
                                    ) {
                                        Text(
                                            text = "Default Dub Language",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                        ) {
                                            DubLanguage.entries.forEach { lang ->
                                                FilterChip(
                                                    selected = settings.defaultTargetLanguageCode == lang.isoCode,
                                                    onClick = { viewModel.updateDefaultTargetLanguage(lang.isoCode) },
                                                    label = { Text(lang.displayName, style = MaterialTheme.typography.labelSmall) },
                                                    colors = FilterChipDefaults.filterChipColors(
                                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                                                    )
                                                )
                                            }
                                        }

                                        Text(
                                            text = "Default Dubbing Pipeline",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        DubEngineMode.entries.forEach { mode ->
                                            val isSelected = settings.defaultEngineMode == mode.name
                                            Surface(
                                                onClick = { viewModel.updateDefaultEngineMode(mode.name) },
                                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(
                                                    if (isSelected) 1.5.dp else 1.dp,
                                                    if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(12.dp)) {
                                                    Text(mode.displayName, style = MaterialTheme.typography.labelLarge)
                                                    Text(
                                                        mode.subtitle,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = onOpenColabBridge,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("settings_open_colab_bridge")
                                        ) {
                                            Icon(StudioIcons.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Open Option 2 Colab GPU Bridge")
                                        }
                                    }
                                }
                            }

                            item {
                                SpeechSpeedAndPitchCard(
                                    profile = settings.modulationProfile,
                                    onUpdateProfile = viewModel::updateModulationProfile
                                )
                            }

                            item {
                                PitchCurveSelectorCard(
                                    selectedShapeName = settings.defaultContourShape,
                                    onSelectShape = { shape ->
                                        viewModel.updateDefaultContourShape(shape.name)
                                    }
                                )
                            }

                            item {
                                AdvancedModulationPanel(
                                    profile = settings.modulationProfile,
                                    onUpdateProfile = viewModel::updateModulationProfile,
                                    title = "Fine Voice Modulation Rack",
                                    subtitle = "Warmth, air, breathiness, formant & vibrato",
                                    initiallyExpanded = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BuiltInMinorEngineCard(
    isActive: Boolean,
    preferMinorDefault: Boolean,
    isPreviewing: Boolean,
    onTogglePreferMinor: (Boolean) -> Unit,
    onSetActive: () -> Unit,
    onPreviewVoice: () -> Unit,
    onInstallSystemVoices: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        shape = RoundedCornerShape(16.dp)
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(StudioIcons.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(
                            text = "VoxDub Minor Offline Engine",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "0 MB • Zero API Quota • Instant Built-In",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = if (isActive) "ACTIVE" else "READY",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = "Includes Android's on-device Neural TTS piped directly into VoxDub's continuous semitone pitch, formant, vibrato, breathiness & FX rack DSP.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Use Minor Offline Engine by Default", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    Text(
                        "Skip cloud quota & synthesize straight on-device",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = preferMinorDefault,
                    onCheckedChange = onTogglePreferMinor,
                    modifier = Modifier.testTag("switch_prefer_minor_engine")
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onPreviewVoice,
                    enabled = !isPreviewing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("preview_minor_engine_button")
                ) {
                    if (isPreviewing) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                    } else {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isPreviewing) "Playing..." else "Test Voice")
                }
                OutlinedButton(
                    onClick = onInstallSystemVoices,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("install_system_tts_packs_button")
                ) {
                    Icon(StudioIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("System Packs", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!isActive) {
                FilledTonalButton(
                    onClick = onSetActive,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Set Minor Engine Active")
                }
            }
        }
    }
}

@Composable
private fun OfflineModelDownloadCard(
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
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        ),
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = spec.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${spec.stage.badge} • ${spec.tierLabel} • ${spec.languageLabel}" +
                            if (spec.approxSizeMb > 0f) " • ~${String.format(java.util.Locale.US, "%.1f MB", spec.approxSizeMb)}" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Surface(
                    color = when {
                        isActive -> MaterialTheme.colorScheme.primary
                        state is ModelDownloadState.Installed && spec.runtimeStatus == "LIVE" -> MaterialTheme.colorScheme.primaryContainer
                        state is ModelDownloadState.Paused -> MaterialTheme.colorScheme.tertiaryContainer
                        spec.runtimeStatus != "LIVE" -> MaterialTheme.colorScheme.surfaceContainerHighest
                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = when {
                            isActive -> "ACTIVE"
                            state is ModelDownloadState.Paused -> "PAUSED"
                            spec.runtimeStatus != "LIVE" -> "STORAGE"
                            else -> spec.tierLabel.uppercase(java.util.Locale.US)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isActive -> MaterialTheme.colorScheme.onPrimary
                            state is ModelDownloadState.Installed && spec.runtimeStatus == "LIVE" -> MaterialTheme.colorScheme.onPrimaryContainer
                            state is ModelDownloadState.Paused -> MaterialTheme.colorScheme.onTertiaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (spec.description.isNotBlank()) {
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            when (state) {
                is ModelDownloadState.Downloading -> {
                    LinearProgressIndicator(
                        progress = { if (state.totalBytes > 0L) (state.progressPercent / 100f).coerceIn(0f, 1f) else 0.5f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "${state.progressPercent}% • ${OfflineModelManager.formatBytes(state.bytesDownloaded)}" +
                            (if (state.totalBytes > 0L) " / ${OfflineModelManager.formatBytes(state.totalBytes)}" else "") +
                            " • ${state.speedLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalButton(
                            onClick = onPause,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("pause_model_${spec.id}")
                        ) {
                            Icon(StudioIcons.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause")
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("cancel_model_${spec.id}")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel")
                        }
                    }
                }

                is ModelDownloadState.Paused -> {
                    LinearProgressIndicator(
                        progress = { if (state.totalBytes > 0L) (state.progressPercent / 100f).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Paused at ${state.progressPercent}% • ${OfflineModelManager.formatBytes(state.bytesDownloaded)} saved",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = onResume,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("resume_model_${spec.id}")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Continue")
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("cancel_model_${spec.id}")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel")
                        }
                    }
                }

                is ModelDownloadState.Installed -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val canActivateAsTts = spec.stage == OfflineModelStage.TTS_VOICE || spec.kind == OfflineModelKind.CUSTOM_ENGINE
                        FilledTonalButton(
                            onClick = onActivate,
                            enabled = canActivateAsTts && !isActive,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("activate_model_${spec.id}")
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                when {
                                    !canActivateAsTts -> "Saved (${OfflineModelManager.formatBytes(state.sizeBytes)})"
                                    isActive -> "Active (${OfflineModelManager.formatBytes(state.sizeBytes)})"
                                    else -> "Activate (${OfflineModelManager.formatBytes(state.sizeBytes)})"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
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
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = onDownload,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("retry_model_${spec.id}")
                    ) {
                        Icon(StudioIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry Download")
                    }
                }

                else -> {
                    Button(
                        onClick = onDownload,
                        enabled = spec.primaryUrl.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("download_model_${spec.id}")
                    ) {
                        Icon(StudioIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download One-Time")
                    }
                }
            }
        }
    }
}
