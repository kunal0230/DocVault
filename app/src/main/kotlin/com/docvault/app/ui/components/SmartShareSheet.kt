package com.docvault.app.ui.components

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.docvault.app.AppContainer
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.DocumentNameHelper
import com.docvault.app.util.PrintAndShareHelper
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShareSheet(
  doc: DocumentItem,
  currentPdfPageIndex: Int = 0,
  container: AppContainer,
  activity: FragmentActivity,
  onDismiss: () -> Unit,
  onSavedCopyMessage: (String) -> Unit = { msg ->
    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
  },
) {
  val scope = rememberCoroutineScope()
  var addWatermark by remember { mutableStateOf(false) }
  var watermarkText by remember { mutableStateOf("FOR KYC / VERIFICATION ONLY") }
  var busyMessage by remember { mutableStateOf<String?>(null) }

  var localFile by remember(doc.localPath) { mutableStateOf<File?>(null) }
  var decryptingFile by remember(doc.localPath) { mutableStateOf(doc.localPath != null) }

  LaunchedEffect(doc.localPath) {
    localFile?.delete()
    localFile = null
    decryptingFile = doc.localPath != null
    val session = container.fileStorage.openDecryptedSessionFile(doc.localPath, doc.id)
    localFile = session
    decryptingFile = false
  }

  DisposableEffect(Unit) {
    onDispose {
      localFile?.delete()
      localFile = null
    }
  }

  val shareBusy = busyMessage != null
  val sheetState =
    rememberModalBottomSheetState(
      confirmValueChange = { target -> target != SheetValue.Hidden || !shareBusy },
    )
  ModalBottomSheet(
    onDismissRequest = { if (!shareBusy) onDismiss() },
    sheetState = sheetState,
    properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !shareBusy),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
    ) {
      Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        Text("Share & Convert", style = MaterialTheme.typography.titleMedium)
        val sizeStr = Formatter.formatShortFileSize(activity, doc.fileSizeBytes)
        Text(
          text = "${doc.title} • ${if (doc.isPdf) "PDF" else "Image"} ($sizeStr)",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text("Stamp Watermark on Shared Copy", style = MaterialTheme.typography.bodyMedium)
          Text(
            "Protects IDs when sharing (keeps original untouched)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(checked = addWatermark, onCheckedChange = { addWatermark = it })
      }

      if (addWatermark) {
        OutlinedTextField(
          value = watermarkText,
          onValueChange = { watermarkText = it },
          label = { Text("Watermark text") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        )
      }

      if (busyMessage != null || decryptingFile) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(20.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
          Text(busyMessage ?: "Unlocking encrypted document…", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(modifier = Modifier.height(12.dp))
      } else {
        val activeFile = localFile
        if (activeFile == null) {
          Text(
            "Offline file missing. Sync from Google Drive first.",
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(20.dp),
          )
        } else {
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        val activeWatermark = watermarkText.trim().takeIf { addWatermark && it.isNotBlank() }

        if (doc.isPdf) {
          ListItem(
            headlineContent = { Text("Share as PDF") },
            supportingContent = { Text(if (activeWatermark != null) "Watermarked PDF copy" else "Original PDF file") },
            leadingContent = { Icon(Icons.Rounded.Share, contentDescription = null) },
            modifier =
              Modifier.clickable {
                scope.launch {
                  if (activeWatermark == null) {
                    container.lockManager.suppressNextBackgroundLock()
                    PrintAndShareHelper.shareDocuments(activity, listOf(doc), container.fileStorage)
                    onDismiss()
                  } else {
                    busyMessage = "Applying watermark…"
                    runCatching {
                      val out =
                        container.toolsEngine.applyWatermarkCopy(
                          sourceFile = activeFile,
                          isPdf = true,
                          baseName = doc.title,
                          watermarkText = activeWatermark,
                        )
                      container.lockManager.suppressNextBackgroundLock()
                      PrintAndShareHelper.shareExportedFiles(
                        context = activity,
                        filesWithExportNames = listOf(out to doc.fileName),
                        mimeType = "application/pdf",
                        subject = doc.title,
                        fileStorage = container.fileStorage,
                      )
                      out.delete()
                    }.onFailure { err ->
                      onSavedCopyMessage(err.message ?: "Failed to watermark PDF")
                    }
                    busyMessage = null
                    onDismiss()
                  }
                }
              },
          )

          ListItem(
            headlineContent = { Text("Share as Image (JPG)") },
            supportingContent = { Text("Convert PDF pages to crisp JPG image(s)") },
            leadingContent = { Icon(Icons.Rounded.Image, contentDescription = null) },
            modifier =
              Modifier.clickable {
                scope.launch {
                  busyMessage = "Converting PDF to JPG…"
                  runCatching {
                    val images =
                      container.toolsEngine.pdfToImages(
                        pdfFile = activeFile,
                        baseName = doc.title,
                        pageIndices = null,
                        trimMargins = true,
                        watermarkText = activeWatermark,
                      )
                    val pairs =
                      images.mapIndexed { idx, file ->
                        val suffix = if (images.size == 1) "" else "_page_${idx + 1}"
                        val base = DocumentNameHelper.sanitizeFileName(doc.title, "image/jpeg").substringBeforeLast('.')
                        file to "${base}${suffix}.jpg"
                      }
                    container.lockManager.suppressNextBackgroundLock()
                    PrintAndShareHelper.shareExportedFiles(
                      context = activity,
                      filesWithExportNames = pairs,
                      mimeType = "image/jpeg",
                      subject = doc.title,
                      fileStorage = container.fileStorage,
                    )
                    images.forEach { it.delete() }
                  }.onFailure { err ->
                    onSavedCopyMessage(err.message ?: "Failed to convert PDF to image")
                  }
                  busyMessage = null
                  onDismiss()
                }
              },
          )

          ListItem(
            headlineContent = { Text("Save Current Page as Image in Vault") },
            supportingContent = { Text("Saves page ${currentPdfPageIndex + 1} as a JPG copy") },
            leadingContent = { Icon(Icons.Rounded.SaveAlt, contentDescription = null) },
            modifier =
              Modifier.clickable {
                scope.launch {
                  busyMessage = "Saving image to Vault…"
                  runCatching {
                    val imgs =
                      container.toolsEngine.pdfToImages(
                        pdfFile = activeFile,
                        baseName = doc.title,
                        pageIndices = listOf(currentPdfPageIndex),
                        trimMargins = true,
                        watermarkText = activeWatermark,
                      )
                    val img = imgs.first()
                    container.repository.importGeneratedFile(
                      sourceFile = img,
                      title = "${doc.title} (Image)",
                      mimeType = "image/jpeg",
                      category = doc.category,
                      tagIds = doc.tags.map { it.id },
                      notes = doc.notes,
                      deleteSource = true,
                    )
                  }.onSuccess {
                    onSavedCopyMessage("Saved JPG copy to Vault")
                  }.onFailure { err ->
                    onSavedCopyMessage(err.message ?: "Save failed")
                  }
                  busyMessage = null
                  onDismiss()
                }
              },
          )
        } else {
          // Image document -> Share as Image, Share as PDF, Compress, or Save as PDF
          ListItem(
            headlineContent = { Text("Share as Image") },
            supportingContent = { Text(if (activeWatermark != null) "Watermarked image copy" else "Original image") },
            leadingContent = { Icon(Icons.Rounded.Share, contentDescription = null) },
            modifier =
              Modifier.clickable {
                scope.launch {
                  if (activeWatermark == null) {
                    container.lockManager.suppressNextBackgroundLock()
                    PrintAndShareHelper.shareDocuments(activity, listOf(doc), container.fileStorage)
                    onDismiss()
                  } else {
                    busyMessage = "Applying watermark…"
                    runCatching {
                      val out =
                        container.toolsEngine.applyWatermarkCopy(
                          sourceFile = activeFile,
                          isPdf = false,
                          baseName = doc.title,
                          watermarkText = activeWatermark,
                        )
                      container.lockManager.suppressNextBackgroundLock()
                      PrintAndShareHelper.shareExportedFiles(
                        context = activity,
                        filesWithExportNames = listOf(out to doc.fileName),
                        mimeType = "image/jpeg",
                        subject = doc.title,
                        fileStorage = container.fileStorage,
                      )
                      out.delete()
                    }.onFailure { err ->
                      onSavedCopyMessage(err.message ?: "Watermark failed")
                    }
                    busyMessage = null
                    onDismiss()
                  }
                }
              },
          )

          ListItem(
            headlineContent = { Text("Share as PDF") },
            supportingContent = { Text("Convert image to a crisp PDF on the spot") },
            leadingContent = { Icon(Icons.Rounded.PictureAsPdf, contentDescription = null) },
            modifier =
              Modifier.clickable {
                scope.launch {
                  busyMessage = "Converting image to PDF…"
                  runCatching {
                    val outPdf = container.toolsEngine.createTempOutputFile(doc.title, "pdf")
                    container.toolsEngine.imagesToPdf(
                      imageFiles = listOf(activeFile),
                      outputPdf = outPdf,
                      watermarkText = activeWatermark,
                    )
                    val pdfName = DocumentNameHelper.sanitizeFileName(doc.title, "application/pdf")
                    container.lockManager.suppressNextBackgroundLock()
                    PrintAndShareHelper.shareExportedFiles(
                      context = activity,
                      filesWithExportNames = listOf(outPdf to pdfName),
                      mimeType = "application/pdf",
                      subject = doc.title,
                      fileStorage = container.fileStorage,
                    )
                    outPdf.delete()
                  }.onFailure { err ->
                    onSavedCopyMessage(err.message ?: "Failed to convert to PDF")
                  }
                  busyMessage = null
                  onDismiss()
                }
              },
          )

          ListItem(
            headlineContent = { Text("Save Copy as PDF in Vault") },
            supportingContent = { Text("Creates a PDF document in your Vault") },
            leadingContent = { Icon(Icons.Rounded.SaveAlt, contentDescription = null) },
            modifier =
              Modifier.clickable {
                scope.launch {
                  busyMessage = "Creating PDF…"
                  runCatching {
                    val outPdf = container.toolsEngine.createTempOutputFile(doc.title, "pdf")
                    container.toolsEngine.imagesToPdf(
                      imageFiles = listOf(activeFile),
                      outputPdf = outPdf,
                      watermarkText = activeWatermark,
                    )
                    container.repository.importGeneratedFile(
                      sourceFile = outPdf,
                      title = "${doc.title} (PDF)",
                      mimeType = "application/pdf",
                      category = doc.category,
                      tagIds = doc.tags.map { it.id },
                      notes = doc.notes,
                      deleteSource = true,
                    )
                  }.onSuccess {
                    onSavedCopyMessage("Saved PDF copy to Vault")
                  }.onFailure { err ->
                    onSavedCopyMessage(err.message ?: "Save failed")
                  }
                  busyMessage = null
                  onDismiss()
                }
              },
          )
        }
      }
      }
    }
  }
}
