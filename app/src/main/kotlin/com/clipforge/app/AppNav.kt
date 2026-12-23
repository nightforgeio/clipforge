package com.clipforge.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import com.clipforge.feature.editor.EditorScreen
import com.clipforge.feature.editor.createProjectFromFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.clipforge.core.data.AppGraph

object Routes {
    const val ONBOARDING = "onboarding"
    const val MAIN = "main"
    const val SETTINGS = "settings"
    const val PERMISSIONS = "permissions"
    const val EDITOR = "editor/{id}"
    fun editor(id: String) = "editor/$id"
}

@Composable
fun AppNav() {
    val nav = rememberNavController()
    val settings by AppGraph.settings.settings.collectAsStateWithLifecycle()
    val start = remember { if (settings.onboardingDone) Routes.MAIN else Routes.ONBOARDING }
    val dur = 280
    NavHost(
        navController = nav,
        startDestination = start,
        enterTransition = { slideInHorizontally(tween(dur)) { it / 5 } + fadeIn(tween(dur)) },
        exitTransition = { fadeOut(tween(dur / 2)) },
        popEnterTransition = { fadeIn(tween(dur)) },
        popExitTransition = { slideOutHorizontally(tween(dur)) { it / 5 } + fadeOut(tween(dur)) },
    ) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                onFinish = {
                    AppGraph.settings.update { it.copy(onboardingDone = true) }
                    nav.navigate(Routes.MAIN) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                },
                onPermissions = { nav.navigate(Routes.PERMISSIONS) },
            )
        }
        composable(Routes.MAIN) {
            val scope = rememberCoroutineScope()
            val context = LocalContext.current
            MainScreen(
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenProject = { nav.navigate(Routes.editor(it)) },
                onEditFile = { f -> scope.launch { createProjectFromFile(context, f)?.let { nav.navigate(Routes.editor(it)) } } },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onPermissions = { nav.navigate(Routes.PERMISSIONS) },
                onReplayGuide = { nav.navigate(Routes.ONBOARDING) },
            )
        }
        composable(Routes.EDITOR) { entry -> EditorScreen(entry.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }) }
        composable(Routes.PERMISSIONS) { PermissionsScreen(onBack = { nav.popBackStack() }) }
    }
}

@Suppress("unused")
private fun AnimatedContentTransitionScope<NavBackStackEntry>.unused() = Unit
