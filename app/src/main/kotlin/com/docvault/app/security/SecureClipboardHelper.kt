package com.docvault.app.security

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast

object SecureClipboardHelper {
  private const val AUTO_CLEAR_DELAY_MS = 45_000L
  private val handler = Handler(Looper.getMainLooper())
  private var pendingClearRunnable: Runnable? = null

  fun copy(
    context: Context,
    label: String,
    value: String,
    isSensitive: Boolean = true,
  ) {
    val appCtx = context.applicationContext
    val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip =
      ClipData.newPlainText(label, value).apply {
        if (isSensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          description.extras =
            PersistableBundle().apply {
              putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
      }
    cm.setPrimaryClip(clip)

    val toastMsg =
      if (isSensitive) "Copied $label (auto-clears in 45s)" else "Copied $label"
    Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()

    if (isSensitive) {
      pendingClearRunnable?.let { handler.removeCallbacks(it) }
      val expected = value
      val clearTask =
        Runnable {
          runCatching {
            val current = cm.primaryClip?.getItemAt(0)?.text?.toString()
            if (current == expected) {
              cm.clearPrimaryClip()
            }
          }
        }
      pendingClearRunnable = clearTask
      handler.postDelayed(clearTask, AUTO_CLEAR_DELAY_MS)
    }
  }
}
