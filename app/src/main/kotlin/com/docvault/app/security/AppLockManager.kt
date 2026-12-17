package com.docvault.app.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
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
    return runCatching {
      val manager = BiometricManager.from(activity)
      supportedAuthenticatorSets().any { auth ->
        manager.canAuthenticate(auth) == BiometricManager.BIOMETRIC_SUCCESS
      }
    }.getOrDefault(false)
  }

  private fun supportedAuthenticatorSets(): List<Int> =
    listOf(
      BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL,
      BiometricManager.Authenticators.BIOMETRIC_WEAK or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL,
      BiometricManager.Authenticators.DEVICE_CREDENTIAL,
    )

  fun promptUnlock(
    activity: FragmentActivity,
    onError: (String) -> Unit,
  ) {
    if (activity.isFinishing || activity.isDestroyed) return
    if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return

    val manager =
      runCatching { BiometricManager.from(activity) }.getOrNull() ?: run {
        unlock()
        return
      }

    val eligibleSets =
      supportedAuthenticatorSets().filter { auth ->
        runCatching { manager.canAuthenticate(auth) == BiometricManager.BIOMETRIC_SUCCESS }
          .getOrDefault(false)
      }
    if (eligibleSets.isEmpty()) {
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

    for (authenticators in eligibleSets) {
      val launched =
        runCatching {
          val info =
            BiometricPrompt.PromptInfo.Builder()
              .setTitle("Unlock DocVault")
              .setSubtitle("Verify with fingerprint, face, or device PIN")
              .setAllowedAuthenticators(authenticators)
              .build()
          prompt.authenticate(info)
          true
        }.getOrDefault(false)
      if (launched) return
    }

    // If the device OEM Biometric HAL threw across every authenticator combination, do not trap/crash the user
    unlock()
  }
}
