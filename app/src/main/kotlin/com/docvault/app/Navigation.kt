package com.docvault.app

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.fragment.app.FragmentActivity
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.docvault.app.ui.home.VaultHomeScreen
import com.docvault.app.ui.profile.ProfileScreen
import com.docvault.app.ui.settings.SettingsScreen
import com.docvault.app.ui.tools.ToolsScreen
import com.docvault.app.ui.viewer.DocumentViewerScreen

@Composable
fun MainNavigation(
  container: AppContainer,
  activity: FragmentActivity,
) {
  val backStack = rememberNavBackStack(VaultHome)

  fun switchTab(target: NavKey) {
    if (backStack.lastOrNull() == target) return
    while (backStack.size > 1) {
      backStack.removeLastOrNull()
    }
    if (target != VaultHome) {
      backStack.add(target)
    }
  }

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    transitionSpec = {
      (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 18 }) togetherWith
        (fadeOut(tween(160)) + scaleOut(targetScale = 0.98f, animationSpec = tween(160)))
    },
    popTransitionSpec = {
      (fadeIn(tween(200)) + scaleIn(initialScale = 0.98f, animationSpec = tween(200))) togetherWith
        (fadeOut(tween(200)) + slideOutHorizontally(tween(220)) { it / 14 })
    },
    predictivePopTransitionSpec = {
      (fadeIn(tween(200)) + scaleIn(initialScale = 0.97f, animationSpec = tween(200))) togetherWith
        (fadeOut(tween(200)) + slideOutHorizontally(tween(220)) { it / 10 })
    },
    entryProvider =
      entryProvider {
        entry<VaultHome> {
          VaultHomeScreen(
            container = container,
            activity = activity,
            onOpenDocument = { docId -> backStack.add(DocumentViewer(docId)) },
            onOpenProfile = { switchTab(ProfileRoute) },
            onOpenTools = { switchTab(ToolsRoute) },
            onOpenSettings = { backStack.add(SettingsRoute) },
          )
        }
        entry<ProfileRoute> {
          ProfileScreen(
            container = container,
            activity = activity,
            onOpenVault = { switchTab(VaultHome) },
            onOpenTools = { switchTab(ToolsRoute) },
            onOpenDocument = { docId -> backStack.add(DocumentViewer(docId)) },
            onOpenSettings = { backStack.add(SettingsRoute) },
          )
        }
        entry<ToolsRoute> {
          ToolsScreen(
            container = container,
            activity = activity,
            onOpenVault = { switchTab(VaultHome) },
            onOpenProfile = { switchTab(ProfileRoute) },
            onOpenDocument = { docId -> backStack.add(DocumentViewer(docId)) },
            onOpenSettings = { backStack.add(SettingsRoute) },
          )
        }
        entry<DocumentViewer> { key ->
          DocumentViewerScreen(
            docId = key.docId,
            container = container,
            activity = activity,
            onBack = { backStack.removeLastOrNull() },
          )
        }
        entry<SettingsRoute> {
          SettingsScreen(
            container = container,
            activity = activity,
            onBack = { backStack.removeLastOrNull() },
          )
        }
      },
  )
}
