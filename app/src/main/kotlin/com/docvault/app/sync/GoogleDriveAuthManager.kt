package com.docvault.app.sync

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

sealed interface AuthOutcome {
  data class Authorized(val accessToken: String) : AuthOutcome

  data class NeedsResolution(val intentSender: IntentSender) : AuthOutcome

  data class Error(val message: String) : AuthOutcome
}

class GoogleDriveAuthManager(private val context: Context) {

  private val requiredScopes =
    listOf(
      Scope(DRIVE_SCOPE),
      Scope("https://www.googleapis.com/auth/userinfo.email"),
    )

  private fun buildRequest(accountEmail: String? = null): AuthorizationRequest {
    val builder = AuthorizationRequest.builder().setRequestedScopes(requiredScopes)
    val cleanEmail = accountEmail?.trim()?.takeIf { it.isNotBlank() }
    if (cleanEmail != null) {
      builder.setAccount(Account(cleanEmail, "com.google"))
    }
    return builder.build()
  }

  private fun verifyDriveScopeGranted(result: AuthorizationResult): String? {
    val token = result.accessToken
    if (token.isNullOrBlank()) return null
    val granted = result.grantedScopes
    if (granted.isNotEmpty() && granted.none { it.equals(DRIVE_SCOPE, ignoreCase = true) }) {
      return null
    }
    return token
  }

  suspend fun authorizeInteractive(
    activity: Activity,
    accountEmail: String? = null,
  ): AuthOutcome =
    suspendCancellableCoroutine { cont ->
      Identity.getAuthorizationClient(activity)
        .authorize(buildRequest(accountEmail))
        .addOnSuccessListener { result ->
          when {
            result.hasResolution() -> {
              val pi = result.pendingIntent
              if (pi != null) {
                cont.resume(AuthOutcome.NeedsResolution(pi.intentSender))
              } else {
                cont.resume(AuthOutcome.Error("Google sign-in resolution missing"))
              }
            }
            !result.accessToken.isNullOrBlank() -> {
              val verified = verifyDriveScopeGranted(result)
              if (verified != null) {
                cont.resume(AuthOutcome.Authorized(verified))
              } else {
                cont.resume(
                  AuthOutcome.Error(
                    "Google Drive permission checkbox was not ticked. Tap 'Choose Folder' again and allow Drive access.",
                  ),
                )
              }
            }
            else -> {
              cont.resume(AuthOutcome.Error("Google did not return an access token"))
            }
          }
        }
        .addOnFailureListener { e ->
          cont.resume(AuthOutcome.Error(friendlyAuthError(e)))
        }
    }

  suspend fun authorizeSilently(accountEmail: String? = null): AuthOutcome =
    suspendCancellableCoroutine { cont ->
      Identity.getAuthorizationClient(context)
        .authorize(buildRequest(accountEmail))
        .addOnSuccessListener { result ->
          when {
            result.hasResolution() -> {
              val pi = result.pendingIntent
              if (pi != null) {
                cont.resume(AuthOutcome.NeedsResolution(pi.intentSender))
              } else {
                cont.resume(AuthOutcome.Error("Sign-in required"))
              }
            }
            !result.accessToken.isNullOrBlank() -> {
              val verified = verifyDriveScopeGranted(result)
              if (verified != null) {
                cont.resume(AuthOutcome.Authorized(verified))
              } else {
                cont.resume(AuthOutcome.Error("Drive scope not granted — reconnect in Settings"))
              }
            }
            else -> cont.resume(AuthOutcome.Error("Sign-in required"))
          }
        }
        .addOnFailureListener { e ->
          cont.resume(AuthOutcome.Error(friendlyAuthError(e)))
        }
    }

  fun extractTokenFromResolutionIntent(activity: Activity, data: Intent?): AuthOutcome {
    return try {
      if (data == null) {
        return AuthOutcome.Error(
          "Google sign-in canceled or blocked. Make sure your email is in Google Cloud Test Users and grant Drive access.",
        )
      }
      val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
      if (!result.accessToken.isNullOrBlank()) {
        val verified = verifyDriveScopeGranted(result)
        if (verified != null) {
          AuthOutcome.Authorized(verified)
        } else {
          AuthOutcome.Error(
            "Google Drive access box was not checked on the consent screen. Tap 'Choose Folder' again and tick Drive access.",
          )
        }
      } else {
        AuthOutcome.Error("Authorization canceled or incomplete")
      }
    } catch (e: Exception) {
      AuthOutcome.Error(friendlyAuthError(e))
    }
  }

  suspend fun invalidateToken(token: String) {
    withContext(Dispatchers.IO) {
      runCatching { GoogleAuthUtil.clearToken(context, token) }
    }
  }

  private fun friendlyAuthError(e: Exception): String {
    val apiCode = (e as? ApiException)?.statusCode
    val msg = e.message.orEmpty()
    return when {
      apiCode == CommonStatusCodes.DEVELOPER_ERROR ||
        msg.contains("10:") ||
        msg.contains("DEVELOPER_ERROR", ignoreCase = true) ->
        "OAuth configuration mismatch (Error 10): check that com.docvault.app and this APK's SHA-1 signing key are registered in Google Cloud Console."
      apiCode == CommonStatusCodes.CANCELED ||
        msg.contains("12501") ||
        msg.contains("16:") ||
        msg.contains("canceled", ignoreCase = true) ->
        "Google sign-in was canceled or blocked. Ensure your email is in Google Cloud Test Users and tap Continue on 'App isn't verified'."
      apiCode == CommonStatusCodes.NETWORK_ERROR ||
        msg.contains("7:") ||
        msg.contains("NETWORK_ERROR", ignoreCase = true) ->
        "Network error while contacting Google Play Services."
      apiCode != null ->
        "Google authorization failed (code $apiCode): ${msg.ifBlank { "check OAuth Test Users & SHA-1" }}"
      else -> msg.ifBlank { "Google authorization failed" }
    }
  }

  companion object {
    const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive"
  }
}
