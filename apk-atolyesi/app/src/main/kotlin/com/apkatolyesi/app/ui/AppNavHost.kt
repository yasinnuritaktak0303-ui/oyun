package com.apkatolyesi.app.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.apkatolyesi.app.ui.build.BuildScreen
import com.apkatolyesi.app.ui.editor.EditorScreen
import com.apkatolyesi.app.ui.keys.KeysScreen
import com.apkatolyesi.app.ui.onboarding.OnboardingScreen
import com.apkatolyesi.app.ui.play.PlayHelpScreen
import com.apkatolyesi.app.ui.play.PlaySettingsScreen
import com.apkatolyesi.app.ui.play.PlayUploadScreen
import com.apkatolyesi.app.ui.preview.PreviewScreen
import com.apkatolyesi.app.ui.projects.ProjectsScreen
import com.apkatolyesi.app.ui.result.ResultScreen
import com.apkatolyesi.app.ui.store.StoreKitScreen

object Routes {
    const val ONBOARDING = "onboarding"
    const val PROJECTS = "projects"
    const val KEYS = "keys"
    const val PLAY_SETTINGS = "play_settings"
    const val PLAY_HELP = "play_help"
    const val ARG_ID = "projectId"

    const val EDITOR = "editor/{$ARG_ID}"
    const val PREVIEW = "preview/{$ARG_ID}"
    const val BUILD = "build/{$ARG_ID}"
    const val RESULT = "result/{$ARG_ID}"
    const val PLAY_UPLOAD = "play/{$ARG_ID}"
    const val STORE = "store/{$ARG_ID}"

    fun editor(id: Long) = "editor/$id"
    fun preview(id: Long) = "preview/$id"
    fun build(id: Long) = "build/$id"
    fun result(id: Long) = "result/$id"
    fun playUpload(id: Long) = "play/$id"
    fun store(id: Long) = "store/$id"
}

private val idArgument = listOf(navArgument(Routes.ARG_ID) { type = NavType.LongType })

@Composable
fun AppNavHost(showOnboarding: Boolean, navController: NavHostController = rememberNavController()) {
    val back: () -> Unit = { navController.popBackStack() }
    NavHost(navController = navController, startDestination = if (showOnboarding) Routes.ONBOARDING else Routes.PROJECTS) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(onFinished = {
                navController.navigate(Routes.PROJECTS) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            })
        }
        composable(Routes.PROJECTS) {
            ProjectsScreen(
                onOpenProject = { navController.navigate(Routes.editor(it)) },
                onBuildProject = { navController.navigate(Routes.build(it)) },
                onOpenKeys = { navController.navigate(Routes.KEYS) },
                onOpenPlaySettings = { navController.navigate(Routes.PLAY_SETTINGS) },
                onOpenHelp = { navController.navigate(Routes.PLAY_HELP) },
            )
        }
        composable(Routes.EDITOR, arguments = idArgument) {
            EditorScreen(
                onBack = back,
                onPreview = { navController.navigate(Routes.preview(it)) },
                onBuild = { navController.navigate(Routes.build(it)) },
                onStoreKit = { navController.navigate(Routes.store(it)) },
                onResults = { navController.navigate(Routes.result(it)) },
            )
        }
        composable(Routes.PREVIEW, arguments = idArgument) {
            PreviewScreen(onBack = back)
        }
        composable(Routes.BUILD, arguments = idArgument) {
            BuildScreen(
                onBack = back,
                onShowResult = { id ->
                    navController.navigate(Routes.result(id)) { popUpTo(Routes.BUILD) { inclusive = true } }
                },
                onOpenKeys = { navController.navigate(Routes.KEYS) },
            )
        }
        composable(Routes.RESULT, arguments = idArgument) {
            ResultScreen(
                onBack = back,
                onUploadToPlay = { navController.navigate(Routes.playUpload(it)) },
                onBuildAgain = { id -> navController.navigate(Routes.build(id)) { popUpTo(Routes.RESULT) { inclusive = true } } },
            )
        }
        composable(Routes.KEYS) { KeysScreen(onBack = back) }
        composable(Routes.PLAY_SETTINGS) {
            PlaySettingsScreen(onBack = back, onHelp = { navController.navigate(Routes.PLAY_HELP) })
        }
        composable(Routes.PLAY_HELP) { PlayHelpScreen(onBack = back) }
        composable(Routes.PLAY_UPLOAD, arguments = idArgument) {
            PlayUploadScreen(
                onBack = back,
                onOpenSettings = { navController.navigate(Routes.PLAY_SETTINGS) },
                onOpenHelp = { navController.navigate(Routes.PLAY_HELP) },
                onBuild = { id -> navController.navigate(Routes.build(id)) },
            )
        }
        composable(Routes.STORE, arguments = idArgument) { StoreKitScreen(onBack = back) }
    }
}
