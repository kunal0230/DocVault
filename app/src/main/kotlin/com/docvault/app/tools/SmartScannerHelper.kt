package com.docvault.app.tools

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

data class SmartScanOutput(
  val pdfUri: Uri?,
  val pageImageUris: List<Uri>,
)

object SmartScannerHelper {

  fun buildScannerIntent(
    activity: Activity,
    pageLimit: Int = 20,
    onReady: (IntentSenderRequest) -> Unit,
    onError: (String) -> Unit,
  ) {
    val options =
      GmsDocumentScannerOptions.Builder()
        .setGalleryImportAllowed(true)
        .setPageLimit(pageLimit)
        .setResultFormats(
          GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
          GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
        )
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .build()

    GmsDocumentScanning.getClient(options)
      .getStartScanIntent(activity)
      .addOnSuccessListener { intentSender ->
        onReady(IntentSenderRequest.Builder(intentSender).build())
      }
      .addOnFailureListener { err ->
        onError(err.message ?: "Smart Document Scanner unavailable on this device")
      }
  }

  fun parseScanResult(data: Intent?): SmartScanOutput? {
    val result = GmsDocumentScanningResult.fromActivityResultIntent(data) ?: return null
    val pdfUri = result.pdf?.uri
    val pages = result.pages?.mapNotNull { it.imageUri }.orEmpty()
    if (pdfUri == null && pages.isEmpty()) return null
    return SmartScanOutput(pdfUri = pdfUri, pageImageUris = pages)
  }
}
