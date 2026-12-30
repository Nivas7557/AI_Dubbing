// File: ColabBridgeScreen.kt
// Purpose: Interactive tabbed Option 2 remote GPU bridge studio with default-browser
// Google Colab launch, one-click script copy, clipboard tunnel paste, live health status,
// and open-source offline model guide.
package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import com.example.ui.theme.StudioIcons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.colab.ColabScriptProvider
import com.example.domain.model.CloneEnginePreference
import com.example.domain.model.DubEngineMode
import com.example.ui.components.ColabStatusCard
import com.example.ui.components.OpenSourceOfflineModelsCard
import com.example.ui.viewmodel.ColabConnectionState
import com.example.ui.viewmodel.StudioViewModel
import kotlinx.coroutines.launch

private const val DEFAULT_COLAB_NEW_URL = "https://colab.research.google.com/#create=true"

// Bottom navigation tabs for the GPU Bridge screen.
private enum class ColabBridgeTab(
    val label: String,
    val icon: ImageVector,
    val testTag: String
) {
    CONNECT("Connect", StudioIcons.Link, "colab_tab_connect"),
    SCRIPT("Script", StudioIcons.Code, "colab_tab_script"),
    MODELS("Models", StudioIcons.Memory, "colab_tab_models")
}

// Opens a URL in the device's default browser tab so Google OAuth works natively.
private fun openInDefaultBrowser(
    context: Context,
    url: String,
    onError: (String) -> Unit
) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onError("No browser app found to open Google Colab.")
    } catch (_: Exception) {
        onError("Could not launch browser for that URL.")
    }
}

// Reads plain text currently stored in the system clipboard.
private fun readClipboardText(context: Context): String {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return ""
    val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return ""
    return item.coerceToText(context)?.toString()?.trim().orEmpty()
}

// Copies the Python worker cell script to clipboard.
private fun copyColabScript(context: Context, oneLiner: Boolean = false) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val payload = if (oneLiner) {
        ColabScriptProvider.buildSafeOneLiner()
    } else {
        ColabScriptProvider.colabNotebookCellScript
    }
    clipboard.setPrimaryClip(
        ClipData.newPlainText("VoxDub Colab Server", payload)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColabBridgeScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val colabState by viewModel.colabState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable { mutableStateOf(ColabBridgeTab.CONNECT) }
    var colabOpenedOnce by rememberSaveable { mutableStateOf(false) }
    var scriptCopiedOnce by rememberSaveable { mutableStateOf(false) }
    var savedNotebookShortcut by rememberSaveable { mutableStateOf("") }
    var pastedWarning by rememberSaveable { mutableStateOf<String?>(null) }

    val launchColab: (String) -> Unit = { url ->
        colabOpenedOnce = true
        openInDefaultBrowser(context, url) { err ->
            scope.launch { snackbarHostState.showSnackbar(err) }
        }
    }

    val handleCopyScript: () -> Unit = {
        copyColabScript(context, oneLiner = false)
        scriptCopiedOnce = true
        scope.launch {
            snackbarHostState.showSnackbar("Copied! In Colab tap + Code (NOT + Text), paste, then tap Play [ ].")
        }
    }

    val handleCopyOneLiner: () -> Unit = {
        copyColabScript(context, oneLiner = true)
        scriptCopiedOnce = true
        scope.launch {
            snackbarHostState.showSnackbar("Safe 1-Line launcher copied! Paste into a + Code [ ] cell in Colab.")
        }
    }

    val handlePasteAndConnect: () -> Unit = {
        val clip = readClipboardText(context)
        when {
            clip.isBlank() -> {
                scope.launch {
                    snackbarHostState.showSnackbar("Clipboard is empty. Copy the trycloudflare.com URL from Colab first.")
                }
            }
            clip.contains("colab.research.google.com", ignoreCase = true) -> {
                savedNotebookShortcut = clip
                pastedWarning = "That's your Colab notebook link — saved below as a quick shortcut. To connect VoxDub, copy the printed https://xxxx.trycloudflare.com URL from the cell output!"
                scope.launch {
                    snackbarHostState.showSnackbar("Notebook link saved as shortcut. Paste the trycloudflare.com URL to connect.")
                }
            }
            clip.startsWith("http://", ignoreCase = true) || clip.startsWith("https://", ignoreCase = true) -> {
                pastedWarning = null
                viewModel.saveAndTestColabUrl(clip)
                scope.launch {
                    snackbarHostState.showSnackbar("Testing pasted tunnel URL...")
                }
            }
            else -> {
                pastedWarning = "Clipboard doesn't contain a valid HTTPS tunnel URL. Look for https://xxxx.trycloudflare.com in Colab output."
                scope.launch {
                    snackbarHostState.showSnackbar("Copy a valid https://*.trycloudflare.com URL first.")
                }
            }
        }
    }

    val isConnected = colabState is ColabConnectionState.Connected
    val currentUrlIsNotebook = settings.colabServerUrl.contains("colab.research.google.com", ignoreCase = true)

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Colab GPU Bridge", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Option 2 • 1:1 Voice Clone",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("colab_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Studio Home"
                        )
                    }
                },
                actions = {
                    BridgeStatusBadge(colabState = colabState, hasUrl = settings.colabServerUrl.isNotBlank())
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
                ColabBridgeTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = {
                            Icon(imageVector = tab.icon, contentDescription = tab.label)
                        },
                        label = {
                            Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        modifier = Modifier.testTag(tab.testTag)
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
            ) {
                // Pinned Quick-Launch Action Strip so opening Colab or copying script is always 1 tap away.
                QuickBridgeActionBar(
                    hasNotebookShortcut = savedNotebookShortcut.isNotBlank(),
                    scriptCopiedOnce = scriptCopiedOnce,
                    onOpenColab = {
                        launchColab(savedNotebookShortcut.ifBlank { DEFAULT_COLAB_NEW_URL })
                    },
                    onCopyScript = handleCopyScript
                )

                // Tabbed body content with subtle spring transition.
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        fadeIn(spring()) togetherWith fadeOut(spring())
                    },
                    label = "colab_bridge_tab_content",
                    modifier = Modifier.weight(1f)
                ) { tab ->
                    when (tab) {
                        ColabBridgeTab.CONNECT -> ConnectTabContent(
                            colabOpenedOnce = colabOpenedOnce,
                            scriptCopiedOnce = scriptCopiedOnce,
                            savedUrl = settings.colabServerUrl,
                            savedNotebookShortcut = savedNotebookShortcut,
                            pastedWarning = pastedWarning ?: if (currentUrlIsNotebook) {
                                "Your saved URL is a Colab notebook link, not the worker tunnel. Copy the printed https://xxxx.trycloudflare.com URL from the cell output!"
                            } else {
                                null
                            },
                            defaultEngineMode = settings.defaultEngineMode,
                            colabState = colabState,
                            isConnected = isConnected,
                            onOpenColab = { launchColab(savedNotebookShortcut.ifBlank { DEFAULT_COLAB_NEW_URL }) },
                            onCopyScript = handleCopyScript,
                            onPasteAndConnect = handlePasteAndConnect,
                            onConnectAndCheck = { url ->
                                if (url.contains("colab.research.google.com", ignoreCase = true)) {
                                    savedNotebookShortcut = url.trim()
                                    pastedWarning = "That's the Colab notebook link — saved as a shortcut! Paste the printed https://xxxx.trycloudflare.com URL to connect."
                                } else {
                                    pastedWarning = null
                                    viewModel.saveAndTestColabUrl(url)
                                }
                            },
                            onRefreshStatus = viewModel::checkColabStatus,
                            onOpenScriptTab = { selectedTab = ColabBridgeTab.SCRIPT },
                            onSelectDefaultEngine = viewModel::updateDefaultEngineMode
                        )

                        ColabBridgeTab.SCRIPT -> ScriptTabContent(
                            scriptCopiedOnce = scriptCopiedOnce,
                            onCopyScript = handleCopyScript,
                            onCopyOneLiner = handleCopyOneLiner,
                            onOpenColab = { launchColab(savedNotebookShortcut.ifBlank { DEFAULT_COLAB_NEW_URL }) }
                        )

                        ColabBridgeTab.MODELS -> ModelsAndOptionsTabContent(
                            preserveOriginalBgm = settings.preserveOriginalBgm,
                            enableVisualLipSync = settings.enableVisualLipSyncOnColab,
                            selectedCloneEngine = settings.gpuCloneEngine,
                            onSelectCloneEngine = viewModel::updateGpuCloneEngine,
                            onUpdateOptions = viewModel::updateColabOptions,
                            onOpenColab = { launchColab(DEFAULT_COLAB_NEW_URL) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BridgeStatusBadge(colabState: ColabConnectionState, hasUrl: Boolean) {
    val (color, label) = when (colabState) {
        is ColabConnectionState.Connected -> MaterialTheme.colorScheme.primary to "ONLINE"
        is ColabConnectionState.Testing -> MaterialTheme.colorScheme.secondary to "SYNCING"
        is ColabConnectionState.Failed -> MaterialTheme.colorScheme.error to "OFFLINE"
        ColabConnectionState.Idle -> if (hasUrl) {
            MaterialTheme.colorScheme.secondary to "LINKED"
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant to "SETUP"
        }
    }

    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
        modifier = Modifier.padding(end = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = color
            )
        }
    }
}

@Composable
private fun QuickBridgeActionBar(
    hasNotebookShortcut: Boolean,
    scriptCopiedOnce: Boolean,
    onOpenColab: () -> Unit,
    onCopyScript: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(10.dp)
        ) {
            Button(
                onClick = onOpenColab,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("open_colab_browser_button")
            ) {
                Icon(
                    imageVector = StudioIcons.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (hasNotebookShortcut) "Open My Colab" else "Open Colab Tab",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalButton(
                onClick = onCopyScript,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("quick_copy_script_button")
            ) {
                Icon(
                    imageVector = if (scriptCopiedOnce) Icons.Rounded.CheckCircle else StudioIcons.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (scriptCopiedOnce) "Script Copied" else "Copy Script",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ConnectTabContent(
    colabOpenedOnce: Boolean,
    scriptCopiedOnce: Boolean,
    savedUrl: String,
    savedNotebookShortcut: String,
    pastedWarning: String?,
    defaultEngineMode: String,
    colabState: ColabConnectionState,
    isConnected: Boolean,
    onOpenColab: () -> Unit,
    onCopyScript: () -> Unit,
    onPasteAndConnect: () -> Unit,
    onConnectAndCheck: (String) -> Unit,
    onRefreshStatus: () -> Unit,
    onOpenScriptTab: () -> Unit,
    onSelectDefaultEngine: (String) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            SetupJourneyCard(
                colabOpenedOnce = colabOpenedOnce,
                scriptCopiedOnce = scriptCopiedOnce,
                hasValidTunnel = savedUrl.isNotBlank() && !savedUrl.contains("colab.research.google.com", ignoreCase = true),
                isConnected = isConnected,
                onOpenColab = onOpenColab,
                onCopyScript = onCopyScript,
                onPasteAndConnect = onPasteAndConnect
            )
        }

        item {
            ColabCodeCellWarningBanner()
        }

        item {
            AnimatedVisibility(visible = pastedWarning != null) {
                pastedWarning?.let { warning ->
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(
                                imageVector = StudioIcons.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                Text(
                                    text = warning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                if (savedNotebookShortcut.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = onOpenColab,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("reopen_saved_notebook_button")
                                    ) {
                                        Icon(
                                            imageVector = StudioIcons.OpenInNew,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Open Saved Notebook")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(
                    onClick = onPasteAndConnect,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("paste_colab_url_button")
                ) {
                    Icon(
                        imageVector = StudioIcons.ContentPaste,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Paste Tunnel URL from Clipboard & Connect")
                }
            }
        }

        item {
            ColabStatusCard(
                savedUrl = savedUrl,
                colabState = colabState,
                onConnectAndCheck = onConnectAndCheck,
                onRefreshStatus = onRefreshStatus,
                onOpenGuide = onOpenScriptTab
            )
        }

        item {
            DefaultEngineSelectorCard(
                defaultEngineMode = defaultEngineMode,
                onSelectDefaultEngine = onSelectDefaultEngine
            )
        }

        item {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SetupJourneyCard(
    colabOpenedOnce: Boolean,
    scriptCopiedOnce: Boolean,
    hasValidTunnel: Boolean,
    isConnected: Boolean,
    onOpenColab: () -> Unit,
    onCopyScript: () -> Unit,
    onPasteAndConnect: () -> Unit
) {
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .background(gradient)
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "4-Step Fast Connect (Browser Auth)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                StepChip(
                    step = "1",
                    label = "Open Colab T4",
                    done = colabOpenedOnce,
                    onClick = onOpenColab,
                    tag = "step_chip_open_colab"
                )
                StepChip(
                    step = "2",
                    label = "Copy & Run Cell",
                    done = scriptCopiedOnce,
                    onClick = onCopyScript,
                    tag = "step_chip_copy_script"
                )
                StepChip(
                    step = "3",
                    label = "Paste Tunnel",
                    done = hasValidTunnel,
                    onClick = onPasteAndConnect,
                    tag = "step_chip_paste_url"
                )
                StepChip(
                    step = "4",
                    label = "GPU Ready",
                    done = isConnected,
                    onClick = onPasteAndConnect,
                    tag = "step_chip_gpu_ready"
                )
            }

            Text(
                text = "Run the cell once in your browser tab (Runtime -> T4 GPU). It prints a green trycloudflare.com link and finishes cleanly without spinning forever.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StepChip(
    step: String,
    label: String,
    done: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (done) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .height(48.dp)
            .testTag(tag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            if (done) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Text(
                        text = step,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (done) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun DefaultEngineSelectorCard(
    defaultEngineMode: String,
    onSelectDefaultEngine: (String) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Default Engine Mode",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            DubEngineMode.entries.forEach { mode ->
                val isDefault = defaultEngineMode == mode.name
                Card(
                    onClick = { onSelectDefaultEngine(mode.name) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (isDefault) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                    ),
                    border = BorderStroke(
                        width = if (isDefault) 1.5.dp else 1.dp,
                        color = if (isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_engine_${mode.name}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = if (isDefault) Icons.Rounded.CheckCircle else StudioIcons.CloudDone,
                            contentDescription = null,
                            tint = if (isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isDefault) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = mode.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isDefault) {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScriptTabContent(
    scriptCopiedOnce: Boolean,
    onCopyScript: () -> Unit,
    onCopyOneLiner: () -> Unit,
    onOpenColab: () -> Unit
) {
    val lineCount = remember { ColabScriptProvider.colabNotebookCellScript.lines().size }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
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
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Text(
                        text = "Single-Cell Background Worker (Fixed!)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Safe with Colab's CUDA PyTorch (zero torch conflict), launches FastAPI + Cloudflare in the background, and prints the https://xxxx.trycloudflare.com URL. Use 'Safe 1-Liner' if mobile Colab mangles multi-line paste!",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        FilledTonalButton(
                            onClick = onCopyOneLiner,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("copy_colab_oneliner_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Safe 1-Liner")
                        }
                        OutlinedButton(
                            onClick = onCopyScript,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("copy_colab_script_button")
                        ) {
                            Icon(
                                imageVector = if (scriptCopiedOnce) Icons.Rounded.CheckCircle else StudioIcons.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (scriptCopiedOnce) "Copied" else "Full ($lineCount lines)")
                        }
                        OutlinedButton(
                            onClick = onOpenColab,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("script_tab_open_colab_button")
                        ) {
                            Icon(
                                imageVector = StudioIcons.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Launch Colab")
                        }
                    }
                }
            }
        }

        item {
            ColabCodeCellWarningBanner()
        }

        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = ColabScriptProvider.colabNotebookCellScript,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelsAndOptionsTabContent(
    preserveOriginalBgm: Boolean,
    enableVisualLipSync: Boolean,
    selectedCloneEngine: String,
    onSelectCloneEngine: (String) -> Unit,
    onUpdateOptions: (Boolean, Boolean) -> Unit,
    onOpenColab: () -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Voice Clone Engine (Free Colab / Kaggle GPU)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Offline phone mode runs ML Kit Translate + Piper/Minor TTS today. For English→Telugu 1.7B voice cloning & lip-sync, pick your GPU engine:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CloneEnginePreference.entries.forEach { pref ->
                        val isSelected = selectedCloneEngine.equals(pref.id, ignoreCase = true)
                        Surface(
                            onClick = { onSelectCloneEngine(pref.id) },
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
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
                                .testTag("clone_engine_${pref.name.lowercase()}")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = pref.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        },
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = pref.badge,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            },
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = pref.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.86f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "GPU Worker Render Options",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Preserve Original BGM Stem", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Uses Demucs to keep music & SFX intact",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preserveOriginalBgm,
                            onCheckedChange = { onUpdateOptions(enableVisualLipSync, it) },
                            modifier = Modifier.testTag("switch_preserve_bgm")
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable Lip-Sync Processing (MuseTalk v1.5)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Free T4 GPU face-check + lip & expression sync (1st run auto-installs ~3m)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = enableVisualLipSync,
                            onCheckedChange = { onUpdateOptions(it, preserveOriginalBgm) },
                            modifier = Modifier.testTag("switch_lip_sync")
                        )
                    }
                }
            }
        }

        item {
            OpenSourceOfflineModelsCard()
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "100% Free GPU Options (Colab T4 & Kaggle T4x2)",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    Text(
                        text = "Both Google Colab (free T4 15GB) and Kaggle Notebooks (free 30 hrs/week T4x2) run this exact single-cell script with zero paid plans. Launching in your browser tab keeps login active cleanly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onOpenColab,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("models_tab_open_colab_button")
                    ) {
                        Icon(
                            imageVector = StudioIcons.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Google Colab in Browser")
                    }
                }
            }
        }
    }
}

// Prominent mobile hint preventing the common Colab mistake of pasting Python into a Markdown (+ TT) cell.
@Composable
private fun ColabCodeCellWarningBanner() {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("colab_code_cell_warning")
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
            modifier = Modifier.padding(12.dp)
        ) {
            Icon(
                imageVector = StudioIcons.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = "Important: Paste into + Code (+ <>), NOT + Text (+ TT)!",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = "If code collapses into a single paragraph with no Play button, you pasted into a Text cell. Delete it, tap + Code (with [ ] on the left), paste, and press ▶ Play.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}
