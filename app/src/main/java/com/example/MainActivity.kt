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
import com.example.ui.screens.PlayerLabScreen
import com.example.ui.theme.VoxDubTheme
import com.example.ui.viewmodel.DubProjectViewModel
import com.example.ui.viewmodel.StudioViewModel

object Routes {
    const val HOME = "home"
    const val DUB_CONSOLE = "dub_console/{projectId}"
    const val PLAYER_LAB = "player_lab/{projectId}"
    const val COLAB_BRIDGE = "colab_bridge"

    fun dubConsole(projectId: Long) = "dub_console/$projectId"
    fun playerLab(projectId: Long) = "player_lab/$projectId"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        val container = AppContainer(applicationContext)

        setContent {
            VoxDubTheme {
                VoxDubNavGraph(container = container)
            }
        }
    }
}

@Composable
private fun VoxDubNavGraph(container: AppContainer) {
    val navController = rememberNavController()
    val studioViewModel: StudioViewModel = viewModel(
        factory = remember(container) { StudioViewModel.Factory(container) }
    )

    NavHost(
        navController = navController,
        startDestination = Routes.HOME
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                viewModel = studioViewModel,
                onOpenDubConsole = { id -> navController.navigate(Routes.dubConsole(id)) },
                onOpenPlayerLab = { id -> navController.navigate(Routes.playerLab(id)) },
                onOpenColabBridge = { navController.navigate(Routes.COLAB_BRIDGE) }
            )
        }

        composable(
            route = Routes.DUB_CONSOLE,
            arguments = listOf(navArgument("projectId") { type = NavType.LongType })
        ) { backStackEntry ->
            val projectId = backStackEntry.arguments?.getLong("projectId") ?: 0L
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
                onOpenColabBridge = { navController.navigate(Routes.COLAB_BRIDGE) }
            )
        }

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
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.COLAB_BRIDGE) {
            ColabBridgeScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
