package com.docvault.app.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppLockManager(
  private val onLocked: () -> Unit = {},
) {
  private val _isLocked = MutableStateFlow(true)
  val isLocked: StateFlow<Boolean> = _isStateLocked()

  private var lastBackgroundAtMs: Long? = null
  private var suppressRequestedAtMs: Long? = null
  private var didBackgroundWhileSuppressed = false

  private fun _isStateLocked() = _isLocked.asStateFlow()

  fun initialize(appLockEnabled: Boolean) {
    _isLocked.value = appLockEnabled
    if (appLockEnabled) onLocked()
  }

  fun suppressNextBackgroundLock() {
    suppressRequestedAtMs = System.currentTimeMillis()
    didBackgroundWhileSuppressed = false
  }

  fun onBackgrounded() {
    val suppressedAt = suppressRequestedAtMs
    if (suppressedAt != null && (System.currentTimeMillis() - suppressedAt) < 10_000L) {
      didBackgroundWhileSuppressed = true
      return
    }
    suppressRequestedAtMs = null
    didBackgroundWhileSuppressed = false
    lastBackgroundAtMs = System.currentTimeMillis()
  }

  fun onForegrounded(appLockEnabled: Boolean, timeoutSeconds: Int) {
    if (didBackgroundWhileSuppressed) {
      suppressRequestedAtMs = null
      didBackgroundWhileSuppressed = false
      return
    }
    suppressRequestedAtMs = null
    if (!appLockEnabled) {
      _isLocked.value = false
      return
    }
    val bgTime = lastBackgroundAtMs ?: return
    val elapsedSeconds = (System.currentTimeMillis() - bgTime) / 1000L
    if (elapsedSeconds >= timeoutSeconds) {
      _isLocked.value = true
      onLocked()
    }
  }

  fun lockNow() {
    _isLocked.value = true
    onLocked()
  }

  fun unlock() {
    _isLocked.value = false
    lastBackgroundAtMs = null
    suppressRequestedAtMs = null
    didBackgroundWhileSuppressed = false
  }

  fun canAuthenticate(activity: FragmentActivity): Boolean {
    val manager = BiometricManager.from(activity)
    val authenticators =
      BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
    return manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
  }

  fun promptUnlock(
    activity: FragmentActivity,
    onError: (String) -> Unit,
  ) {
    val manager = BiometricManager.from(activity)
    val authenticators =
      BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
    if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
      unlock()
      return
    }

    val executor = ContextCompat.getMainExecutor(activity)
    val prompt =
      BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
          override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            unlock()
          }

          override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
              errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
              errorCode != BiometricPrompt.ERROR_CANCELED
            ) {
              onError(errString.toString())
            }
          }
        },
      )

    val info =
      BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock DocVault")
        .setSubtitle("Verify with fingerprint, face, or device PIN")
        .setAllowedAuthenticators(authenticators)
        .build()

    prompt.authenticate(info)
  }
}
