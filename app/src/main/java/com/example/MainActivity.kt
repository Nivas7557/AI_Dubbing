// File: MainActivity.kt
// Purpose: App entry point that configures Firebase App Check, enables edge-to-edge UI,
// creates the manual AppContainer dependency graph, and hosts the Navigation Compose graph.
package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ai.configureAppCheck
import com.example.di.AppContainer
import com.example.ui.screens.ColabBridgeScreen
import com.example.ui.screens.DubConsoleScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MainSettingsScreen
import com.example.ui.screens.PlayerLabScreen
import com.example.ui.theme.VoxDubTheme
import com.example.ui.viewmodel.DubProjectViewModel
import com.example.ui.viewmodel.StudioViewModel

// Navigation route constants and helper builders for all app screens.
object Routes {
    const val HOME = "home"
    const val DUB_CONSOLE = "dub_console/{projectId}"
    const val PLAYER_LAB = "player_lab/{projectId}"
    const val COLAB_BRIDGE = "colab_bridge"
    const val SETTINGS = "settings"

    // Builds the route to open DubConsoleScreen for a specific project ID.
    fun dubConsole(projectId: Long) = "dub_console/$projectId"
    // Builds the route to open PlayerLabScreen for a specific project ID.
    fun playerLab(projectId: Long) = "player_lab/$projectId"
}

// Single-activity host for the entire Jetpack Compose UI.
class MainActivity : ComponentActivity() {
    // Initializes App Check, edge-to-edge insets, dependency container, and root Compose theme.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI or ViewModels run.
        configureAppCheck(this, intent)

        // Draw behind system status/navigation bars with proper Compose WindowInsets padding.
        enableEdgeToEdge()
        // Shared singleton container holding repositories, audio DSP engines, and API clients.
        val container = AppContainer(applicationContext)

        setContent {
            VoxDubTheme {
                VoxDubNavGraph(container = container)
            }
        }
    }
}

// Defines the screen navigation graph and wires scoped ViewModels to each destination.
@Composable
private fun VoxDubNavGraph(container: AppContainer) {
    val navController = rememberNavController()
    // Activity-scoped ViewModel shared between Home and ColabBridge screens.
    val studioViewModel: StudioViewModel = viewModel(
        factory = remember(container) { StudioViewModel.Factory(container) }
    )

    NavHost(
        navController = navController,
        startDestination = Routes.HOME
    ) {
        // Project library & video import screen.
        composable(Routes.HOME) {
            HomeScreen(
                viewModel = studioViewModel,
                onOpenDubConsole = { id -> navController.navigate(Routes.dubConsole(id)) },
                onOpenPlayerLab = { id -> navController.navigate(Routes.playerLab(id)) },
                onOpenColabBridge = { navController.navigate(Routes.COLAB_BRIDGE) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        // Script analysis, emotion setup, ADR guide & synthesis console for a single project.
        composable(
            route = Routes.DUB_CONSOLE,
            arguments = listOf(navArgument("projectId") { type = NavType.LongType })
        ) { backStackEntry ->
            val projectId = backStackEntry.arguments?.getLong("projectId") ?: 0L
            // Project-scoped ViewModel keyed per route so state stays isolated per clip.
            val projectVm: DubProjectViewModel = viewModel(
                key = "console_$projectId",
                factory = remember(projectId, container) {
                    DubProjectViewModel.Factory(projectId, container)
                }
            )
            DubConsoleScreen(
                viewModel = projectVm,
                onBack = { navController.popBackStack() },
                onOpenPlayerLab = { navController.navigate(Routes.playerLab(projectId)) },
                onOpenColabBridge = { navController.navigate(Routes.COLAB_BRIDGE) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        // Frozen-video dubbing player lab with Cues, Mixer, FX Rack, Pitch & Batch tabs.
        composable(
            route = Routes.PLAYER_LAB,
            arguments = listOf(navArgument("projectId") { type = NavType.LongType })
        ) { backStackEntry ->
            val projectId = backStackEntry.arguments?.getLong("projectId") ?: 0L
            val projectVm: DubProjectViewModel = viewModel(
                key = "player_$projectId",
                factory = remember(projectId, container) {
                    DubProjectViewModel.Factory(projectId, container)
                }
            )
            PlayerLabScreen(
                viewModel = projectVm,
                onBack = { navController.popBackStack() },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        // Option 2 remote GPU worker bridge & one-click Colab script screen.
        composable(Routes.COLAB_BRIDGE) {
            ColabBridgeScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        // Global Studio Settings: offline model downloader, custom AI engines & modulation defaults.
        composable(Routes.SETTINGS) {
            MainSettingsScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onOpenColabBridge = { navController.navigate(Routes.COLAB_BRIDGE) }
            )
        }
    }
}
