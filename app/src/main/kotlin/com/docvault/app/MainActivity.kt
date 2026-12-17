package com.docvault.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.docvault.app.data.VaultSettings
import com.docvault.app.ui.lock.LockScreen
import com.docvault.app.ui.theme.DocVaultTheme
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

  private val appContainer: AppContainer
    get() = (application as DocVaultApplication).container

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    setContent {
      val settings by appContainer.preferences.settingsFlow.collectAsState(initial = VaultSettings())
      val isLocked by appContainer.lockManager.isLocked.collectAsState()

      LaunchedEffect(settings.screenPrivacyEnabled, isLocked) {
        if (settings.screenPrivacyEnabled || isLocked) {
          window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
          )
        } else {
          window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
      }

      DocVaultTheme(dynamicColor = true) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          AnimatedContent(
            targetState = isLocked && settings.appLockEnabled,
            transitionSpec = {
              (fadeIn(animationSpec = tween(220)) + scaleIn(initialScale = 0.97f, animationSpec = tween(220))) togetherWith
                fadeOut(animationSpec = tween(160))
            },
            label = "lock_transition",
          ) { locked ->
            if (locked) {
              LockScreen(
                onUnlockRequested = { onError ->
                  appContainer.lockManager.promptUnlock(this@MainActivity, onError)
                },
              )
            } else {
              MainNavigation(container = appContainer, activity = this@MainActivity)
            }
          }
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    lifecycleScope.launch {
      val settings = appContainer.preferences.getCurrent()
      appContainer.lockManager.onForegrounded(
        appLockEnabled = settings.appLockEnabled,
        timeoutSeconds = settings.lockTimeoutSeconds,
      )
    }
  }

  override fun onStop() {
    super.onStop()
    appContainer.lockManager.onBackgrounded()
  }
}
