package com.docvault.app.sync

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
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
      Scope("https://www.googleapis.com/auth/drive"),
      Scope("https://www.googleapis.com/auth/userinfo.email"),
    )

  private fun buildRequest(): AuthorizationRequest =
    AuthorizationRequest.builder().setRequestedScopes(requiredScopes).build()

  suspend fun authorizeInteractive(activity: Activity): AuthOutcome =
    suspendCancellableCoroutine { cont ->
      Identity.getAuthorizationClient(activity)
        .authorize(buildRequest())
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
              cont.resume(AuthOutcome.Authorized(result.accessToken!!))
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

  suspend fun authorizeSilently(): AuthOutcome =
    suspendCancellableCoroutine { cont ->
      Identity.getAuthorizationClient(context)
        .authorize(buildRequest())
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
              cont.resume(AuthOutcome.Authorized(result.accessToken!!))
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
      val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
      val token = result.accessToken
      if (!token.isNullOrBlank()) {
        AuthOutcome.Authorized(token)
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
    val msg = e.message.orEmpty()
    return when {
      msg.contains("10:") || msg.contains("DEVELOPER_ERROR", ignoreCase = true) ->
        "Google OAuth client is not configured for com.docvault.app yet. See the Drive Setup Guide in Settings."
      msg.contains("12501") || msg.contains("canceled", ignoreCase = true) ->
        "Google sign-in was canceled."
      msg.contains("7:") || msg.contains("NETWORK_ERROR", ignoreCase = true) ->
        "Network error while contacting Google Play Services."
      else -> msg.ifBlank { "Google authorization failed" }
    }
  }
}
