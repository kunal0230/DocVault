package com.docvault.app.ui.tools

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.docvault.app.AppContainer
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.DocumentNameHelper
import com.docvault.app.data.VaultSettings
import com.docvault.app.sync.DriveSyncWorker
import com.docvault.app.tools.PageRangeParser
import com.docvault.app.tools.SmartScanOutput
import com.docvault.app.tools.SmartScannerHelper
import com.docvault.app.ui.components.DocVaultBottomBar
import com.docvault.app.ui.components.DocVaultTab
import com.docvault.app.ui.components.EditDocumentDialog
import com.docvault.app.ui.components.PhoneScanSheet
import com.docvault.app.ui.components.vaultCardBorder
import com.docvault.app.util.PrintAndShareHelper
import kotlinx.coroutines.launch
import java.io.File

private enum class ActiveTool {
  IMAGES_TO_PDF,
  PDF_TO_IMAGES,
  MERGE,
  SPLIT_PDF,
  WATERMARK,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
  container: AppContainer,
  activity: FragmentActivity,
  onOpenVault: () -> Unit,
  onOpenProfile: () -> Unit,
  onOpenDocument: (String) -> Unit,
  onOpenSettings: () -> Unit,
) {
  val documents by container.repository.documents.collectAsState()
  val tags by container.repository.tags.collectAsState()
  val settings by container.preferences.settingsFlow.collectAsState(initial = VaultSettings())

  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  var activeTool by remember { mutableStateOf<ActiveTool?>(null) }
  var showPhoneScanSheet by remember { mutableStateOf(false) }
  var pendingScanOutput by remember { mutableStateOf<SmartScanOutput?>(null) }
  var editingDoc by remember { mutableStateOf<DocumentItem?>(null) }
  var busyText by remember { mutableStateOf<String?>(null) }

  val smartScannerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
      if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
      val parsed = SmartScannerHelper.parseScanResult(res.data) ?: return@rememberLauncherForActivityResult
      if (parsed.pageImageUris.size <= 1 && parsed.pageImageUris.isNotEmpty() && parsed.pdfUri != null) {
        pendingScanOutput = parsed
      } else {
        val uri = parsed.pdfUri ?: parsed.pageImageUris.firstOrNull() ?: return@rememberLauncherForActivityResult
        scope.launch {
          runCatching { container.repository.importFromUri(uri, customTitle = "Scanned Document") }
            .onSuccess { doc ->
              editingDoc = doc
              if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
              }
            }.onFailure { err ->
              snackbarHostState.showSnackbar(err.message ?: "Scan import failed")
            }
        }
      }
    }

  fun launchSmartScanner() {
    container.lockManager.suppressNextBackgroundLock()
    SmartScannerHelper.buildScannerIntent(
      activity = activity,
      onReady = { req -> smartScannerLauncher.launch(req) },
      onError = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
    )
  }

  val galleryImagesToPdfLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
      if (uris.isEmpty()) return@rememberLauncherForActivityResult
      scope.launch {
        busyText = "Creating PDF from ${uris.size} image(s)…"
        val tempImages = mutableListOf<File>()
        try {
          uris.forEachIndexed { index, uri ->
            val mime = activity.contentResolver.getType(uri).orEmpty().lowercase()
            val ext =
              when (mime) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                else -> "jpg"
              }
            val f = container.toolsEngine.createTempOutputFile("img_$index", ext)
            activity.contentResolver.openInputStream(uri)?.use { input ->
              f.outputStream().use { out -> input.copyTo(out) }
            }
            if (f.exists() && f.length() > 0) tempImages += f else f.delete()
          }
          runCatching {
            val outPdf = container.toolsEngine.createTempOutputFile("Combined_Images", "pdf")
            container.toolsEngine.imagesToPdf(tempImages, outPdf)
            val saved =
              container.repository.importGeneratedFile(
                sourceFile = outPdf,
                title = "Combined Images",
                mimeType = "application/pdf",
                deleteSource = true,
              )
            editingDoc = saved
            if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
              DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
            }
          }.onFailure { err ->
            snackbarHostState.showSnackbar(err.message ?: "Failed to create PDF")
          }
        } finally {
          tempImages.forEach { it.delete() }
        }
        busyText = null
      }
    }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Document Tools", style = MaterialTheme.typography.titleLarge)
            Text(
              text = "Scan, convert, combine & protect offline",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        actions = {
          IconButton(onClick = onOpenSettings) {
            Icon(Icons.Rounded.Settings, contentDescription = "Settings")
          }
        },
      )
    },
    bottomBar = {
      DocVaultBottomBar(
        selectedTab = DocVaultTab.TOOLS,
        onOpenVault = onOpenVault,
        onOpenProfile = onOpenProfile,
        onOpenTools = {},
      )
    },
  ) { innerPadding ->
    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
      ) {
        item {
          Card(
            onClick = { launchSmartScanner() },
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.DocumentScanner,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onPrimary,
                  modifier = Modifier.padding(11.dp),
                )
              }
              Spacer(modifier = Modifier.width(14.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "Smart Document Scanner",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                  text = "Auto edge detection, perspective crop, shadow cleanup & multi-page PDF/JPG",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                )
              }
            }
          }
        }

        item {
          ToolActionCard(
            icon = Icons.Rounded.FindInPage,
            title = "Find Documents on Phone",
            subtitle = "Scan Downloads, WhatsApp & Photos to suggest IDs and PDFs to import",
            onClick = { showPhoneScanSheet = true },
          )
        }

        item {
          Text(
            text = "Convert, Combine & Protect",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
          )
        }

        item {
          ToolActionCard(
            icon = Icons.Rounded.PictureAsPdf,
            title = "Image(s) → PDF",
            subtitle = "Combine photos or Vault images into a single clean PDF",
            onClick = { activeTool = ActiveTool.IMAGES_TO_PDF },
          )
        }

        item {
          ToolActionCard(
            icon = Icons.Rounded.Image,
            title = "PDF → Image (JPG)",
            subtitle = "Export any PDF page as a crisp, trimmed JPG to share or save",
            onClick = { activeTool = ActiveTool.PDF_TO_IMAGES },
          )
        }

        item {
          ToolActionCard(
            icon = Icons.Rounded.Merge,
            title = "Merge PDFs & Images",
            subtitle = "Combine multiple Vault documents (e.g. Marksheets + Degree) into one PDF",
            onClick = { activeTool = ActiveTool.MERGE },
          )
        }

        item {
          ToolActionCard(
            icon = Icons.Rounded.ContentCut,
            title = "Extract PDF Pages",
            subtitle = "Split out specific pages from a multi-page PDF into a new document",
            onClick = { activeTool = ActiveTool.SPLIT_PDF },
          )
        }

        item {
          ToolActionCard(
            icon = Icons.Rounded.VerifiedUser,
            title = "Watermark & Share (KYC)",
            subtitle = "Stamp custom watermark text on a temporary copy before sharing IDs",
            onClick = { activeTool = ActiveTool.WATERMARK },
          )
        }
      }

      if (busyText != null) {
        Surface(
          color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f),
          modifier =
            Modifier
              .fillMaxSize()
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
              ),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Card(
              shape = RoundedCornerShape(20.dp),
              border = vaultCardBorder(),
            ) {
              Row(
                modifier = Modifier.padding(24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                CircularProgressIndicator(modifier = Modifier.size(26.dp))
                Text(busyText!!, style = MaterialTheme.typography.bodyMedium)
              }
            }
          }
        }
      }
    }
  }

  pendingScanOutput?.let { scan ->
    AlertDialog(
      onDismissRequest = { pendingScanOutput = null },
      title = { Text("Save Scanned Document") },
      text = { Text("Save your scanned document as a PDF (recommended) or a JPG image?") },
      confirmButton = {
        Button(
          onClick = {
            val uri = scan.pdfUri ?: scan.pageImageUris.first()
            pendingScanOutput = null
            scope.launch {
              runCatching { container.repository.importFromUri(uri, customTitle = "Scanned Document") }
                .onSuccess { doc ->
                  editingDoc = doc
                  container.cachedPhoneScanSummary = null
                  if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                    DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
                  }
                }
                .onFailure { err ->
                  snackbarHostState.showSnackbar(err.message ?: "Failed to save scanned PDF")
                }
            }
          },
        ) {
          Text("Save as PDF")
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            val uri = scan.pageImageUris.first()
            pendingScanOutput = null
            scope.launch {
              runCatching { container.repository.importFromUri(uri, customTitle = "Scanned Document") }
                .onSuccess { doc ->
                  editingDoc = doc
                  container.cachedPhoneScanSummary = null
                  if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                    DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
                  }
                }
                .onFailure { err ->
                  snackbarHostState.showSnackbar(err.message ?: "Failed to save scanned JPG")
                }
            }
          },
        ) {
          Text("Save as JPG")
        }
      },
    )
  }

  // Tool Dialogs
  when (activeTool) {
    ActiveTool.IMAGES_TO_PDF -> {
      val vaultImages = remember(documents) { documents.filter { !it.isPdf } }
      var selectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
      var title by remember { mutableStateOf("Combined Document") }
      AlertDialog(
        onDismissRequest = { activeTool = null },
        title = { Text("Image(s) → PDF") },
        text = {
          Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            OutlinedButton(
              onClick = {
                activeTool = null
                container.lockManager.suppressNextBackgroundLock()
                galleryImagesToPdfLauncher.launch(arrayOf("image/*"))
              },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Pick Images from Phone Gallery")
            }
            if (vaultImages.isNotEmpty()) {
              Text("Or pick from Vault:", style = MaterialTheme.typography.labelMedium)
              OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Output PDF name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              vaultImages.forEach { doc ->
                val order = selectedIds.indexOf(doc.id)
                ListItem(
                  headlineContent = { Text(doc.title) },
                  trailingContent = {
                    if (order >= 0) Text("#${order + 1}", color = MaterialTheme.colorScheme.primary)
                  },
                  modifier =
                    Modifier.clickable {
                      selectedIds = if (order >= 0) selectedIds - doc.id else selectedIds + doc.id
                    },
                )
              }
            } else {
              Text(
                "No image documents in Vault yet — pick images from your phone gallery above.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        },
        confirmButton = {
          Button(
            enabled = selectedIds.isNotEmpty(),
            onClick = {
              val chosen = selectedIds.mapNotNull { id -> vaultImages.firstOrNull { it.id == id } }
              val pdfTitle = title.trim().ifBlank { "Combined PDF" }
              activeTool = null
              scope.launch {
                busyText = "Creating PDF…"
                runCatching {
                  val files = chosen.mapNotNull { container.fileStorage.openDecryptedSessionFile(it.localPath, it.id) }
                  try {
                    val outPdf = container.toolsEngine.createTempOutputFile(pdfTitle, "pdf")
                    container.toolsEngine.imagesToPdf(files, outPdf)
                    val saved =
                      container.repository.importGeneratedFile(
                        sourceFile = outPdf,
                        title = pdfTitle,
                        mimeType = "application/pdf",
                        deleteSource = true,
                      )
                    snackbarHostState.showSnackbar("Saved '$pdfTitle' to Vault")
                    onOpenDocument(saved.id)
                  } finally {
                    files.forEach { it.delete() }
                  }
                }.onFailure { err ->
                  snackbarHostState.showSnackbar(err.message ?: "Failed to create PDF")
                }
                busyText = null
              }
            },
          ) {
            Text("Create PDF")
          }
        },
        dismissButton = {
          TextButton(onClick = { activeTool = null }) { Text("Cancel") }
        },
      )
    }

    ActiveTool.PDF_TO_IMAGES -> {
      val pdfDocs = remember(documents) { documents.filter { it.isPdf } }
      var selectedDoc by remember { mutableStateOf(pdfDocs.firstOrNull()) }
      var pageRange by remember { mutableStateOf("") }
      AlertDialog(
        onDismissRequest = { activeTool = null },
        title = { Text("PDF → Images (JPG)") },
        text = {
          Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (pdfDocs.isEmpty()) {
              Text("No PDFs in your Vault yet.")
            } else {
              Text("Choose a PDF:", style = MaterialTheme.typography.labelMedium)
              pdfDocs.forEach { doc ->
                ListItem(
                  headlineContent = { Text(doc.title) },
                  leadingContent = {
                    if (selectedDoc?.id == doc.id) {
                      Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                  },
                  modifier = Modifier.clickable { selectedDoc = doc },
                )
              }
              OutlinedTextField(
                value = pageRange,
                onValueChange = { pageRange = it },
                label = { Text("Pages (blank = all, e.g. 1, 2)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
        },
        confirmButton = {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
              enabled = selectedDoc != null,
              onClick = {
                val doc = selectedDoc ?: return@TextButton
                val range = pageRange
                activeTool = null
                scope.launch {
                  busyText = "Exporting JPG(s)…"
                  runCatching {
                    val file = container.fileStorage.openDecryptedSessionFile(doc.localPath, doc.id) ?: error("File missing")
                    val imgs =
                      try {
                        val total = container.fileStorage.getPdfPageCount(file)
                        val pages = PageRangeParser.parseOneBased(range, total)
                        container.toolsEngine.pdfToImages(
                          pdfFile = file,
                          baseName = doc.title,
                          pageIndices = pages,
                        )
                      } finally {
                        file.delete()
                      }
                    val pairs =
                      imgs.mapIndexed { idx, f ->
                        val base = DocumentNameHelper.sanitizeFileName(doc.title, "image/jpeg").substringBeforeLast('.')
                        f to "${base}_p${idx + 1}.jpg"
                      }
                    container.lockManager.suppressNextBackgroundLock()
                    PrintAndShareHelper.shareExportedFiles(
                      context = activity,
                      filesWithExportNames = pairs,
                      mimeType = "image/jpeg",
                      subject = doc.title,
                      fileStorage = container.fileStorage,
                    )
                    imgs.forEach { it.delete() }
                  }.onFailure { err ->
                    snackbarHostState.showSnackbar(err.message ?: "Export failed")
                  }
                  busyText = null
                }
              },
            ) {
              Text("Share JPGs")
            }
            Button(
              enabled = selectedDoc != null,
              onClick = {
                val doc = selectedDoc ?: return@Button
                val range = pageRange
                activeTool = null
                scope.launch {
                  busyText = "Saving JPG(s) to Vault…"
                  runCatching {
                    val file = container.fileStorage.openDecryptedSessionFile(doc.localPath, doc.id) ?: error("File missing")
                    val imgs =
                      try {
                        val total = container.fileStorage.getPdfPageCount(file)
                        val pages = PageRangeParser.parseOneBased(range, total)
                        container.toolsEngine.pdfToImages(
                          pdfFile = file,
                          baseName = doc.title,
                          pageIndices = pages,
                        )
                      } finally {
                        file.delete()
                      }
                    imgs.forEachIndexed { idx, imgFile ->
                      val suffix = if (imgs.size == 1) "Image" else "Page ${idx + 1}"
                      container.repository.importGeneratedFile(
                        sourceFile = imgFile,
                        title = "${doc.title} ($suffix)",
                        mimeType = "image/jpeg",
                        category = doc.category,
                        tagIds = doc.tags.map { it.id },
                        deleteSource = true,
                      )
                    }
                    snackbarHostState.showSnackbar("Saved ${imgs.size} JPG(s) to Vault")
                  }.onFailure { err ->
                    snackbarHostState.showSnackbar(err.message ?: "Conversion failed")
                  }
                  busyText = null
                }
              },
            ) {
              Text("Save to Vault")
            }
          }
        },
        dismissButton = {
          TextButton(onClick = { activeTool = null }) { Text("Cancel") }
        },
      )
    }

    ActiveTool.MERGE -> {
      var selectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
      var mergedTitle by remember { mutableStateOf("Merged Documents") }
      AlertDialog(
        onDismissRequest = { activeTool = null },
        title = { Text("Merge PDFs & Images") },
        text = {
          Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = mergedTitle,
              onValueChange = { mergedTitle = it },
              label = { Text("Merged PDF name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            Text("Tap documents in order (2+):", style = MaterialTheme.typography.labelMedium)
            documents.forEach { doc ->
              val order = selectedIds.indexOf(doc.id)
              ListItem(
                headlineContent = { Text(doc.title) },
                supportingContent = { Text(if (doc.isPdf) "PDF" else "Image") },
                trailingContent = {
                  if (order >= 0) Text("#${order + 1}", color = MaterialTheme.colorScheme.primary)
                },
                modifier =
                  Modifier.clickable {
                    selectedIds = if (order >= 0) selectedIds - doc.id else selectedIds + doc.id
                  },
              )
            }
          }
        },
        confirmButton = {
          Button(
            enabled = selectedIds.size >= 2,
            onClick = {
              val chosen = selectedIds.mapNotNull { id -> documents.firstOrNull { it.id == id } }
              val title = mergedTitle.trim().ifBlank { "Merged PDF" }
              activeTool = null
              scope.launch {
                busyText = "Merging ${chosen.size} documents…"
                runCatching {
                  val pairs =
                    chosen.mapNotNull { d ->
                      container.fileStorage.openDecryptedSessionFile(d.localPath, d.id)?.let { it to d.isPdf }
                    }
                  try {
                    val outPdf = container.toolsEngine.createTempOutputFile(title, "pdf")
                    container.toolsEngine.mergeDocumentsToPdf(pairs, outPdf)
                    val saved =
                      container.repository.importGeneratedFile(
                        sourceFile = outPdf,
                        title = title,
                        mimeType = "application/pdf",
                        deleteSource = true,
                      )
                    snackbarHostState.showSnackbar("Saved '$title' to Vault")
                    onOpenDocument(saved.id)
                  } finally {
                    pairs.forEach { it.first.delete() }
                  }
                }.onFailure { err ->
                  snackbarHostState.showSnackbar(err.message ?: "Merge failed")
                }
                busyText = null
              }
            },
          ) {
            Text("Merge (${selectedIds.size})")
          }
        },
        dismissButton = {
          TextButton(onClick = { activeTool = null }) { Text("Cancel") }
        },
      )
    }

    ActiveTool.SPLIT_PDF -> {
      val pdfDocs = remember(documents) { documents.filter { it.isPdf } }
      var selectedDoc by remember { mutableStateOf(pdfDocs.firstOrNull()) }
      var pageRange by remember { mutableStateOf("1") }
      var newTitle by remember { mutableStateOf("") }
      AlertDialog(
        onDismissRequest = { activeTool = null },
        title = { Text("Extract PDF Pages") },
        text = {
          Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (pdfDocs.isEmpty()) {
              Text("No PDFs in your Vault yet.")
            } else {
              pdfDocs.forEach { doc ->
                ListItem(
                  headlineContent = { Text(doc.title) },
                  leadingContent = {
                    if (selectedDoc?.id == doc.id) {
                      Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                  },
                  modifier =
                    Modifier.clickable {
                      selectedDoc = doc
                      if (newTitle.isBlank()) newTitle = "${doc.title} (Extracted)"
                    },
                )
              }
              OutlinedTextField(
                value = pageRange,
                onValueChange = { pageRange = it },
                label = { Text("Pages (e.g. 1 or 1, 3-4)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              OutlinedTextField(
                value = newTitle,
                onValueChange = { newTitle = it },
                label = { Text("New document name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
        },
        confirmButton = {
          Button(
            enabled = selectedDoc != null && pageRange.isNotBlank(),
            onClick = {
              val doc = selectedDoc ?: return@Button
              val range = pageRange
              val outTitle = newTitle.trim().ifBlank { "${doc.title} (Pages $range)" }
              activeTool = null
              scope.launch {
                busyText = "Extracting pages…"
                runCatching {
                  val file = container.fileStorage.openDecryptedSessionFile(doc.localPath, doc.id) ?: error("File missing")
                  try {
                    val total = container.fileStorage.getPdfPageCount(file)
                    val indices = PageRangeParser.parseOneBased(range, total)
                    val outPdf = container.toolsEngine.createTempOutputFile(outTitle, "pdf")
                    container.toolsEngine.extractPdfPages(file, indices, outPdf)
                    val saved =
                      container.repository.importGeneratedFile(
                        sourceFile = outPdf,
                        title = outTitle,
                        mimeType = "application/pdf",
                        category = doc.category,
                        tagIds = doc.tags.map { it.id },
                        deleteSource = true,
                      )
                    snackbarHostState.showSnackbar("Saved '$outTitle' to Vault")
                    onOpenDocument(saved.id)
                  } finally {
                    file.delete()
                  }
                }.onFailure { err ->
                  snackbarHostState.showSnackbar(err.message ?: "Extract failed")
                }
                busyText = null
              }
            },
          ) {
            Text("Extract")
          }
        },
        dismissButton = {
          TextButton(onClick = { activeTool = null }) { Text("Cancel") }
        },
      )
    }

    ActiveTool.WATERMARK -> {
      var selectedDoc by remember { mutableStateOf(documents.firstOrNull()) }
      var watermarkText by remember { mutableStateOf("FOR KYC / VERIFICATION ONLY") }
      AlertDialog(
        onDismissRequest = { activeTool = null },
        title = { Text("Watermark & Share") },
        text = {
          Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = watermarkText,
              onValueChange = { watermarkText = it },
              label = { Text("Watermark text") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            documents.forEach { doc ->
              ListItem(
                headlineContent = { Text(doc.title) },
                leadingContent = {
                  if (selectedDoc?.id == doc.id) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                  }
                },
                modifier = Modifier.clickable { selectedDoc = doc },
              )
            }
          }
        },
        confirmButton = {
          Button(
            enabled = selectedDoc != null && watermarkText.isNotBlank(),
            onClick = {
              val doc = selectedDoc ?: return@Button
              val mark = watermarkText.trim()
              activeTool = null
              scope.launch {
                busyText = "Applying watermark…"
                runCatching {
                  val file = container.fileStorage.openDecryptedSessionFile(doc.localPath, doc.id) ?: error("File missing")
                  val out =
                    try {
                      container.toolsEngine.applyWatermarkCopy(file, doc.isPdf, doc.title, mark)
                    } finally {
                      file.delete()
                    }
                  val mime = if (doc.isPdf) "application/pdf" else "image/jpeg"
                  container.lockManager.suppressNextBackgroundLock()
                  PrintAndShareHelper.shareExportedFiles(
                    context = activity,
                    filesWithExportNames = listOf(out to doc.fileName),
                    mimeType = mime,
                    subject = doc.title,
                    fileStorage = container.fileStorage,
                  )
                  out.delete()
                }.onFailure { err ->
                  snackbarHostState.showSnackbar(err.message ?: "Watermark failed")
                }
                busyText = null
              }
            },
          ) {
            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Share Copy")
          }
        },
        dismissButton = {
          TextButton(onClick = { activeTool = null }) { Text("Cancel") }
        },
      )
    }

    null -> Unit
  }

  if (showPhoneScanSheet) {
    PhoneScanSheet(
      container = container,
      activity = activity,
      onDismiss = { showPhoneScanSheet = false },
      onImportedCount = { count ->
        showPhoneScanSheet = false
        scope.launch {
          snackbarHostState.showSnackbar("Imported $count document(s) from phone into Vault")
        }
        if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
          DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
        }
      },
    )
  }

  editingDoc?.let { doc ->
    EditDocumentDialog(
      initialTitle = doc.title,
      initialCategory = doc.category,
      initialTagIds = doc.tags.map { it.id }.toSet(),
      initialDocNumber = doc.docNumber.orEmpty(),
      initialNotes = doc.notes,
      initialFavorite = doc.isFavorite,
      initialSensitive = doc.isSensitive,
      extractedText = doc.extractedText,
      allTags = tags,
      isNewDocument = true,
      onCreateTag = { name -> container.repository.createOrGetTag(name) },
      onDismiss = { editingDoc = null },
      onSave = { title, category, tagIds, docNumber, notes, isFavorite, isSensitive ->
        scope.launch {
          container.repository.updateDocumentMetadata(
            docId = doc.id,
            title = title,
            category = category,
            tagIds = tagIds,
            docNumber = docNumber,
            notes = notes,
            isFavorite = isFavorite,
            isSensitive = isSensitive,
          )
          editingDoc = null
          if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
            DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
          }
        }
      },
    )
  }
}

@Composable
private fun ToolActionCard(
  icon: ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
) {
  Card(
    onClick = onClick,
    shape = RoundedCornerShape(18.dp),
    border = vaultCardBorder(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.size(44.dp),
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.padding(10.dp),
        )
      }
      Spacer(modifier = Modifier.width(14.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(modifier = Modifier.width(8.dp))
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.size(20.dp),
      )
    }
  }
}
