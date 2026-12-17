package com.docvault.app.ui.components

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.docvault.app.AppContainer
import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentNameHelper
import com.docvault.app.data.VaultSettings
import com.docvault.app.sync.DriveSyncWorker
import com.docvault.app.tools.PhoneDocumentScanner
import com.docvault.app.tools.PhoneScanSummary
import com.docvault.app.tools.SuggestedPhoneDoc
import kotlinx.coroutines.launch

private const val FILTER_SUGGESTED_ALL = "ALL"
private const val FILTER_SUGGESTED_IDS = "IDS"
private const val FILTER_SUGGESTED_PDFS = "PDFS"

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
  var summary by remember { mutableStateOf<PhoneScanSummary?>(null) }
  var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  var activeFilter by remember { mutableStateOf(FILTER_SUGGESTED_ALL) }
  var importing by remember { mutableStateOf(false) }
  var importDoneCount by remember { mutableIntStateOf(0) }
  var importTotalCount by remember { mutableIntStateOf(0) }

  fun runScan() {
    scanning = true
    scope.launch {
      val result = PhoneDocumentScanner.scanPhone(activity, documents)
      summary = result
      hasAllFiles = result.hasAllFilesAccess
      // Auto-preselect high-confidence Identity / Education / Travel / Finance docs cleanly
      selectedIds =
        result.suggestions
          .filter { it.confidenceScore >= 85 }
          .take(15)
          .map { it.id }
          .toSet()
      scanning = false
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
      hasAllFiles = PhoneDocumentScanner.hasAllFilesAccess()
      runScan()
    }

  LaunchedEffect(Unit) {
    if (hasMediaPerm || hasAllFiles) {
      runScan()
    } else {
      mediaPermLauncher.launch(PhoneDocumentScanner.requiredMediaPermission())
    }
  }

  val visibleSuggestions =
    remember(summary, activeFilter) {
      val all = summary?.suggestions.orEmpty()
      when (activeFilter) {
        FILTER_SUGGESTED_IDS -> all.filter { it.classified.category == DocCategory.IDENTITY }
        FILTER_SUGGESTED_PDFS -> all.filter { it.isPdf }
        else -> all
      }
    }

  ModalBottomSheet(
    onDismissRequest = { if (!importing) onDismiss() },
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Find Documents on Phone", style = MaterialTheme.typography.titleMedium)
          Text(
            text =
              summary?.let {
                "Found ${it.suggestions.size} document(s) (${it.skippedAlreadyInVault} already in Vault)"
              } ?: "Scans Downloads, Documents & scanner folders",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          enabled = !scanning && !importing,
          onClick = { runScan() },
        ) {
          Icon(Icons.Rounded.Refresh, contentDescription = "Rescan phone")
        }
      }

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
          onClick = { mediaPermLauncher.launch(PhoneDocumentScanner.requiredMediaPermission()) },
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Grant Media Permission to Scan Images")
        }
      }

      if (importing) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          val pct = if (importTotalCount > 0) importDoneCount.toFloat() / importTotalCount else 0f
          LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
          Text(
            text = "Encrypting & importing $importDoneCount of $importTotalCount…",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      } else if (scanning) {
        Box(
          modifier = Modifier.fillMaxWidth().height(180.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator()
            Text("Scanning phone for PDFs, IDs & certificates…", style = MaterialTheme.typography.bodySmall)
          }
        }
      } else if (visibleSuggestions.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text =
              if (summary?.suggestions.isNullOrEmpty()) {
                "No new document files detected on phone. Try tapping 'Allow' above if your PDFs are in Downloads/WhatsApp."
              } else {
                "No items in this filter."
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          FilterChip(
            selected = activeFilter == FILTER_SUGGESTED_ALL,
            onClick = { activeFilter = FILTER_SUGGESTED_ALL },
            label = { Text("All (${summary?.suggestions?.size ?: 0})") },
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

        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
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
            )
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
          }
        }

        val chosen = summary?.suggestions?.filter { it.id in selectedIds }.orEmpty()
        Button(
          enabled = chosen.isNotEmpty() && !importing,
          onClick = {
            importing = true
            importDoneCount = 0
            importTotalCount = chosen.size
            scope.launch {
              var importedOk = 0
              for (item in chosen) {
                runCatching {
                  container.repository.importPhoneFileOrUri(
                    file = item.file,
                    contentUri = item.contentUri,
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                  )
                }.onSuccess { importedOk++ }
                importDoneCount++
              }
              if (importedOk > 0 && settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
              }
              importing = false
              onImportedCount(importedOk)
              onDismiss()
            }
          },
          modifier = Modifier.fillMaxWidth(),
        ) {
          Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text("Import ${chosen.size} Selected to Encrypted Vault")
        }
      }
    }
  }
}

@Composable
private fun SuggestedDocRow(
  doc: SuggestedPhoneDoc,
  sizeStr: String,
  checked: Boolean,
  onToggle: () -> Unit,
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
      modifier = Modifier.size(38.dp),
    ) {
      Icon(
        imageVector = if (doc.isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.Image,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(8.dp),
      )
    }
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      val displayTitle =
        doc.classified.suggestedTitle
          ?: DocumentNameHelper.smartTitleFromFileName(doc.displayName)
      Text(
        text = displayTitle,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "${doc.classified.category.displayName} • ${doc.relativeFolder} • $sizeStr",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
