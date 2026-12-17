package com.docvault.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.docvault.app.AppContainer
import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentNameHelper
import com.docvault.app.data.VaultSettings
import com.docvault.app.sync.DriveSyncWorker
import com.docvault.app.tools.PhoneDocumentScanner
import com.docvault.app.tools.PhoneScanSummary
import com.docvault.app.tools.SuggestedPhoneDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val FILTER_SUGGESTED_ALL = "ALL"
private const val FILTER_SUGGESTED_IDS = "IDS"
private const val FILTER_SUGGESTED_PDFS = "PDFS"
private const val FILTER_ALREADY_IN_VAULT = "IN_VAULT"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhoneScanSheet(
  container: AppContainer,
  activity: FragmentActivity,
  onDismiss: () -> Unit,
  onImportedCount: (Int) -> Unit,
) {
  val documents by container.repository.documents.collectAsState()
  val settings by container.preferences.settingsFlow.collectAsState(initial = VaultSettings())
  val scope = rememberCoroutineScope()

  var hasMediaPerm by remember { mutableStateOf(PhoneDocumentScanner.hasMediaPermission(activity)) }
  var hasAllFiles by remember { mutableStateOf(PhoneDocumentScanner.hasAllFilesAccess()) }
  var scanning by remember { mutableStateOf(false) }
  var activeScanJob by remember { mutableStateOf<Job?>(null) }
  var scanProgressMsg by remember { mutableStateOf("Scanning phone folders…") }
  var scanProgressPct by remember { mutableStateOf<Float?>(null) }
  var summary by remember { mutableStateOf(container.cachedPhoneScanSummary) }
  var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  var activeFilter by remember { mutableStateOf(FILTER_SUGGESTED_ALL) }
  var previewDoc by remember { mutableStateOf<SuggestedPhoneDoc?>(null) }
  var importing by remember { mutableStateOf(false) }
  var importDoneCount by remember { mutableIntStateOf(0) }
  var importTotalCount by remember { mutableIntStateOf(0) }

  fun runScan() {
    activeScanJob?.cancel()
    scanning = true
    scanProgressMsg = "Scanning phone folders…"
    scanProgressPct = null
    activeScanJob =
      scope.launch {
        try {
          val result =
            PhoneDocumentScanner.scanPhone(activity, documents) { progress ->
              activity.runOnUiThread {
                scanProgressMsg = progress.message
                scanProgressPct =
                  if (progress.total > 0) (progress.processed.toFloat() / progress.total).coerceIn(0f, 1f)
                  else null
              }
            }
          summary = result
          container.cachedPhoneScanSummary = result
          hasAllFiles = result.hasAllFilesAccess
          selectedIds = emptySet()
          if (activeFilter == FILTER_ALREADY_IN_VAULT && result.alreadyInVault.isEmpty()) {
            activeFilter = FILTER_SUGGESTED_ALL
          }
        } finally {
          scanning = false
        }
      }
  }

  val mediaPermLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasMediaPerm = granted || PhoneDocumentScanner.hasMediaPermission(activity)
      if (hasMediaPerm || PhoneDocumentScanner.hasAllFilesAccess()) {
        runScan()
      }
    }

  val allFilesLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      val nowAllFiles = PhoneDocumentScanner.hasAllFilesAccess()
      val changed = nowAllFiles != hasAllFiles
      hasAllFiles = nowAllFiles
      if (changed || summary == null) {
        runScan()
      }
    }

  LaunchedEffect(Unit) {
    if (summary == null) {
      if (hasMediaPerm || hasAllFiles) {
        runScan()
      } else {
        mediaPermLauncher.launch(PhoneDocumentScanner.requiredMediaPermission())
      }
    }
  }

  val allSelectablePool =
    remember(summary) {
      summary?.let { it.suggestions + it.alreadyInVault }.orEmpty()
    }

  val visibleSuggestions =
    remember(summary, activeFilter) {
      val all = summary?.suggestions.orEmpty()
      when (activeFilter) {
        FILTER_SUGGESTED_IDS -> all.filter { it.classified.category == DocCategory.IDENTITY }
        FILTER_SUGGESTED_PDFS -> all.filter { it.isPdf }
        FILTER_ALREADY_IN_VAULT -> summary?.alreadyInVault.orEmpty()
        else -> all
      }
    }

  val isBusy = scanning || importing

  Dialog(
    onDismissRequest = { if (!isBusy) onDismiss() },
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        dismissOnClickOutside = false,
        dismissOnBackPress = !isBusy,
      ),
  ) {
    Scaffold(
      modifier = Modifier.fillMaxSize(),
      topBar = {
        TopAppBar(
          title = {
            Column {
              Text("Find Documents on Phone", maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(
                text =
                  summary?.let {
                    "${it.suggestions.size} new • ${it.skippedAlreadyInVault} already in Vault (${it.ocrScannedCount} OCR-checked)"
                  } ?: "Checks IDs, PDFs & folders with OCR",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          },
          navigationIcon = {
            IconButton(
              enabled = !isBusy,
              onClick = onDismiss,
            ) {
              Icon(Icons.Rounded.Close, contentDescription = "Close scanner")
            }
          },
          actions = {
            IconButton(
              enabled = !isBusy,
              onClick = { runScan() },
            ) {
              Icon(Icons.Rounded.Refresh, contentDescription = "Rescan phone")
            }
          },
        )
      },
      bottomBar = {
        if (!scanning && summary != null && (summary!!.suggestions.isNotEmpty() || summary!!.alreadyInVault.isNotEmpty())) {
          val chosen = allSelectablePool.filter { it.id in selectedIds }
          Surface(tonalElevation = 3.dp) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
              if (importing) {
                val pct = if (importTotalCount > 0) importDoneCount.toFloat() / importTotalCount else 0f
                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = "Encrypting & importing $importDoneCount of $importTotalCount…",
                  style = MaterialTheme.typography.bodySmall,
                )
              } else {
                Button(
                  enabled = chosen.isNotEmpty(),
                  onClick = {
                    importing = true
                    importDoneCount = 0
                    importTotalCount = chosen.size
                    scope.launch {
                      var importedOk = 0
                      val importedIds = mutableSetOf<String>()
                      try {
                        for (item in chosen) {
                          runCatching {
                            container.repository.importPhoneFileOrUri(
                              file = item.file,
                              contentUri = item.contentUri,
                              displayName = item.displayName,
                              mimeType = item.mimeType,
                            )
                          }.onSuccess {
                            importedOk++
                            importedIds += item.id
                          }
                          importDoneCount++
                        }
                        if (importedIds.isNotEmpty()) {
                          val prev = summary
                          if (prev != null) {
                            val remaining = prev.suggestions.filterNot { it.id in importedIds }
                            val updated = prev.copy(suggestions = remaining)
                            summary = updated
                            container.cachedPhoneScanSummary = updated
                          }
                        }
                        if (importedOk > 0 && settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                          DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
                        }
                      } finally {
                        importing = false
                      }
                      onImportedCount(importedOk)
                    }
                  },
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(modifier = Modifier.width(8.dp))
                  Text(
                    if (chosen.isEmpty()) "Select documents above to import"
                    else "Import ${chosen.size} Selected to Encrypted Vault",
                  )
                }
              }
            }
          }
        }
      },
    ) { innerPadding ->
      Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (!hasAllFiles && !importing) {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                Icons.Rounded.FolderSpecial,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  "Scan Downloads & WhatsApp PDFs too",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                  "Android requires All-Files permission to detect PDFs saved by browsers and WhatsApp.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                )
              }
              TextButton(
                enabled = !scanning,
                onClick = {
                  container.lockManager.suppressNextBackgroundLock()
                  allFilesLauncher.launch(PhoneDocumentScanner.buildAllFilesAccessIntent(activity))
                },
              ) {
                Text("Allow")
              }
            }
          }
        }

        if (!hasMediaPerm && !hasAllFiles) {
          OutlinedButton(
            enabled = !scanning,
            onClick = { mediaPermLauncher.launch(PhoneDocumentScanner.requiredMediaPermission()) },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text("Grant Media Permission to Scan Images")
          }
        }

        if (scanning) {
          Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              val pct = scanProgressPct
              if (pct != null) {
                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
              } else {
                CircularProgressIndicator()
              }
              Text(scanProgressMsg, style = MaterialTheme.typography.bodyMedium)
              Text(
                "Checking PDFs, IDs & screenshots with on-device OCR…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              TextButton(
                onClick = {
                  activeScanJob?.cancel()
                  activeScanJob = null
                  scanning = false
                  if (summary == null) onDismiss()
                },
              ) {
                Text("Cancel Scan")
              }
            }
          }
        } else if (summary != null && summary!!.suggestions.isEmpty() && summary!!.alreadyInVault.isEmpty()) {
          Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "No document files detected on phone. Try tapping 'Allow' above if your PDFs are in Downloads/WhatsApp.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        } else if (summary != null) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            FilterChip(
              selected = activeFilter == FILTER_SUGGESTED_ALL,
              onClick = { activeFilter = FILTER_SUGGESTED_ALL },
              label = { Text("New (${summary?.suggestions?.size ?: 0})") },
            )
            val idCount = summary?.suggestions?.count { it.classified.category == DocCategory.IDENTITY } ?: 0
            if (idCount > 0) {
              FilterChip(
                selected = activeFilter == FILTER_SUGGESTED_IDS,
                onClick = { activeFilter = FILTER_SUGGESTED_IDS },
                label = { Text("IDs ($idCount)") },
              )
            }
            val pdfCount = summary?.suggestions?.count { it.isPdf } ?: 0
            if (pdfCount > 0) {
              FilterChip(
                selected = activeFilter == FILTER_SUGGESTED_PDFS,
                onClick = { activeFilter = FILTER_SUGGESTED_PDFS },
                label = { Text("PDFs ($pdfCount)") },
              )
            }
            val dupCount = summary?.alreadyInVault?.size ?: 0
            if (dupCount > 0) {
              FilterChip(
                selected = activeFilter == FILTER_ALREADY_IN_VAULT,
                onClick = { activeFilter = FILTER_ALREADY_IN_VAULT },
                label = { Text("In Vault ($dupCount)") },
              )
            }
            if (visibleSuggestions.isNotEmpty()) {
              TextButton(
                onClick = {
                  val allIds = visibleSuggestions.map { it.id }.toSet()
                  selectedIds =
                    if (allIds.all { it in selectedIds }) selectedIds - allIds
                    else selectedIds + allIds
                },
              ) {
                val allVisibleSelected = visibleSuggestions.all { it.id in selectedIds }
                Text(if (allVisibleSelected) "Clear" else "Select All")
              }
            }
          }

          if (visibleSuggestions.isEmpty()) {
            Box(
              modifier = Modifier.weight(1f).fillMaxWidth(),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text =
                  if (activeFilter != FILTER_ALREADY_IN_VAULT && (summary?.alreadyInVault?.isNotEmpty() == true)) {
                    "All detected documents are already in your Vault. Tap 'In Vault' above to inspect them."
                  } else {
                    "No items in this filter."
                  },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            LazyColumn(
              modifier = Modifier.weight(1f).fillMaxWidth(),
              contentPadding = PaddingValues(vertical = 4.dp),
            ) {
              items(visibleSuggestions, key = { it.id }) { doc ->
                val checked = doc.id in selectedIds
                SuggestedDocRow(
                  doc = doc,
                  sizeStr = Formatter.formatShortFileSize(activity, doc.sizeBytes),
                  checked = checked,
                  onToggle = {
                    selectedIds = if (checked) selectedIds - doc.id else selectedIds + doc.id
                  },
                  onPreview = { previewDoc = doc },
                )
                HorizontalDivider(
                  thickness = 0.5.dp,
                  color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
              }
            }
          }
        }
      }
    }
  }

  previewDoc?.let { doc ->
    PhoneDocPreviewDialog(
      doc = doc,
      activity = activity,
      sizeStr = Formatter.formatShortFileSize(activity, doc.sizeBytes),
      isSelected = doc.id in selectedIds,
      onToggleSelect = {
        selectedIds = if (doc.id in selectedIds) selectedIds - doc.id else selectedIds + doc.id
      },
      onDismiss = { previewDoc = null },
    )
  }
}

@Composable
private fun SuggestedDocRow(
  doc: SuggestedPhoneDoc,
  sizeStr: String,
  checked: Boolean,
  onToggle: () -> Unit,
  onPreview: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(checked = checked, onCheckedChange = { onToggle() })
    Spacer(modifier = Modifier.width(4.dp))
    Surface(
      shape = RoundedCornerShape(10.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      modifier = Modifier.size(38.dp).clickable(onClick = onPreview),
    ) {
      Icon(
        imageVector = if (doc.isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.Image,
        contentDescription = "Preview",
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(8.dp),
      )
    }
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      val displayTitle =
        doc.classified.suggestedTitle
          ?: DocumentNameHelper.smartTitleFromFileName(doc.displayName)
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = displayTitle,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (doc.ocrVerified && !doc.isAlreadyInVault) {
          Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = "OCR verified",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
          )
        }
      }
      Text(
        text =
          doc.duplicateMatchReason
            ?: "${doc.classified.category.displayName} • ${doc.relativeFolder} • $sizeStr",
        style = MaterialTheme.typography.labelSmall,
        color =
          if (doc.isAlreadyInVault) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    IconButton(onClick = onPreview) {
      Icon(
        imageVector = Icons.Rounded.Visibility,
        contentDescription = "Preview document",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun PhoneDocPreviewDialog(
  doc: SuggestedPhoneDoc,
  activity: FragmentActivity,
  sizeStr: String,
  isSelected: Boolean,
  onToggleSelect: () -> Unit,
  onDismiss: () -> Unit,
) {
  var pdfPageIndex by remember(doc.id) { mutableIntStateOf(0) }
  var pdfPageCount by remember(doc.id) { mutableIntStateOf(1) }
  var pdfBitmap by remember(doc.id) { mutableStateOf<Bitmap?>(null) }
  var loadingPdf by remember(doc.id) { mutableStateOf(doc.isPdf) }

  LaunchedEffect(doc.id, pdfPageIndex) {
    if (!doc.isPdf) return@LaunchedEffect
    loadingPdf = true
    val rendered =
      withContext(Dispatchers.IO) {
        runCatching {
          val pfd =
            when {
              doc.file != null && doc.file.exists() ->
                ParcelFileDescriptor.open(doc.file, ParcelFileDescriptor.MODE_READ_ONLY)
              doc.contentUri != null ->
                activity.contentResolver.openFileDescriptor(doc.contentUri, "r")
              else -> null
            } ?: return@runCatching null
          pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
              val total = renderer.pageCount.coerceAtLeast(1)
              val idx = pdfPageIndex.coerceIn(0, total - 1)
              renderer.openPage(idx).use { page ->
                val scale = (1400f / page.width.toFloat()).coerceIn(0.7f, 3.0f)
                val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                Triple(bmp, idx, total)
              }
            }
          }
        }.getOrNull()
      }
    pdfBitmap?.recycle()
    pdfBitmap = rendered?.first
    if (rendered != null) {
      pdfPageIndex = rendered.second
      pdfPageCount = rendered.third
    }
    loadingPdf = false
  }

  DisposableEffect(doc.id) {
    onDispose {
      pdfBitmap?.recycle()
      pdfBitmap = null
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(20.dp),
      color = MaterialTheme.colorScheme.surface,
      modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(max = 680.dp),
    ) {
      Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val displayTitle =
          doc.classified.suggestedTitle
            ?: DocumentNameHelper.smartTitleFromFileName(doc.displayName)
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(displayTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
              "${doc.displayName} • $sizeStr • ${doc.relativeFolder}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          IconButton(onClick = onDismiss) {
            Icon(Icons.Rounded.Close, contentDescription = "Close preview")
          }
        }

        Column(
          modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (!doc.duplicateMatchReason.isNullOrBlank()) {
            Surface(
              color = MaterialTheme.colorScheme.secondaryContainer,
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(
                text = "Already in Vault: ${doc.duplicateMatchReason}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              )
            }
          }

          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(androidx.compose.ui.graphics.Color(0xFF141619), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
          ) {
            if (doc.isPdf) {
              val bmp = pdfBitmap
              when {
                loadingPdf -> CircularProgressIndicator(color = androidx.compose.ui.graphics.Color.White)
                bmp != null && !bmp.isRecycled -> {
                  Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                  )
                }
                else -> Text("Unable to render PDF preview", color = androidx.compose.ui.graphics.Color.White)
              }
              if (pdfPageCount > 1 && !loadingPdf) {
                Surface(
                  shape = RoundedCornerShape(20.dp),
                  color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.72f),
                  modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = pdfPageIndex > 0, onClick = { pdfPageIndex-- }) {
                      Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Previous page",
                        tint = androidx.compose.ui.graphics.Color.White,
                      )
                    }
                    Text(
                      "Page ${pdfPageIndex + 1}/$pdfPageCount",
                      color = androidx.compose.ui.graphics.Color.White,
                      style = MaterialTheme.typography.labelMedium,
                    )
                    IconButton(enabled = pdfPageIndex < pdfPageCount - 1, onClick = { pdfPageIndex++ }) {
                      Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Next page",
                        tint = androidx.compose.ui.graphics.Color.White,
                      )
                    }
                  }
                }
              }
            } else {
              AsyncImage(
                model = doc.file ?: doc.contentUri,
                contentDescription = displayTitle,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(8.dp),
              )
            }
          }

          if (doc.ocrText.isNotBlank()) {
            Text(
              text = "OCR preview: ${doc.ocrText.replace('\n', ' ').take(180)}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 3,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
            Text("Close")
          }
          Button(
            onClick = {
              onToggleSelect()
              onDismiss()
            },
            modifier = Modifier.weight(1f),
          ) {
            Text(
              when {
                isSelected -> "Remove Selection"
                doc.isAlreadyInVault -> "Import Anyway"
                else -> "Select to Import"
              },
            )
          }
        }
      }
    }
  }
}
