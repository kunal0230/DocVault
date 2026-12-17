package com.docvault.app.ui.home

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.docvault.app.AppContainer
import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentClassifier
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.DocumentNameHelper
import com.docvault.app.data.SyncStatus
import com.docvault.app.data.TagItem
import com.docvault.app.data.VaultSettings
import com.docvault.app.sync.AuthOutcome
import com.docvault.app.sync.DriveSyncWorker
import com.docvault.app.sync.SyncState
import com.docvault.app.tools.SmartScanOutput
import com.docvault.app.tools.SmartScannerHelper
import com.docvault.app.ui.components.BatchTagDialog
import com.docvault.app.ui.components.EditDocumentDialog
import com.docvault.app.ui.components.ManageTagsDialog
import com.docvault.app.ui.components.PhoneScanSheet
import com.docvault.app.ui.components.SmartShareSheet
import com.docvault.app.ui.components.TagPill
import com.docvault.app.util.PrintAndShareHelper
import kotlinx.coroutines.launch
import java.io.File

private const val FILTER_ALL = "__ALL__"
private const val FILTER_FAVORITES = "__FAVORITES__"
private const val FILTER_UNTAGGED = "__UNTAGGED__"

private enum class SortOption(val label: String) {
  RECENT("Pinned & Recent"),
  NAME_ASC("Name (A–Z)"),
  CATEGORY("Category"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun VaultHomeScreen(
  container: AppContainer,
  activity: FragmentActivity,
  onOpenDocument: (String) -> Unit,
  onOpenProfile: () -> Unit,
  onOpenTools: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  val documents by container.repository.documents.collectAsState()
  val tags by container.repository.tags.collectAsState()
  val settings by container.preferences.settingsFlow.collectAsState(initial = VaultSettings())
  val syncState by container.syncEngine.syncState.collectAsState()

  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  var searchQuery by remember { mutableStateOf("") }
  var selectedFilter by remember { mutableStateOf(FILTER_ALL) }
  var selectedTagIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  var sortOption by remember { mutableStateOf(SortOption.RECENT) }
  var sortMenuExpanded by remember { mutableStateOf(false) }
  var showTagFilters by remember { mutableStateOf(false) }
  var showManageTagsDialog by remember { mutableStateOf(false) }
  var selectedDocIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  var showAddSheet by remember { mutableStateOf(false) }
  var showPhoneScanSheet by remember { mutableStateOf(false) }
  var editingDoc by remember { mutableStateOf<DocumentItem?>(null) }
  var editingIsNew by remember { mutableStateOf(false) }
  var smartShareDoc by remember { mutableStateOf<DocumentItem?>(null) }
  var pendingScanOutput by remember { mutableStateOf<SmartScanOutput?>(null) }
  var showBatchTagDialog by remember { mutableStateOf(false) }
  var confirmDeleteDocs by remember { mutableStateOf<List<DocumentItem>>(emptyList()) }
  var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }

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
              editingIsNew = true
              if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
              }
            }.onFailure { err ->
              snackbarHostState.showSnackbar(err.message ?: "Scan import failed")
            }
        }
      }
    }

  val authResolutionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
      if (res.resultCode == Activity.RESULT_OK) {
        when (val outcome = container.authManager.extractTokenFromResolutionIntent(activity, res.data)) {
          is AuthOutcome.Authorized -> {
            scope.launch {
              val result = container.syncEngine.syncWithToken(outcome.accessToken)
              val msg =
                when (result) {
                  is SyncState.Success -> result.summary
                  is SyncState.Error -> result.message
                  is SyncState.NeedsAuth -> result.message
                  else -> "Sync complete"
                }
              snackbarHostState.showSnackbar(msg)
            }
          }
          is AuthOutcome.Error -> {
            scope.launch { snackbarHostState.showSnackbar(outcome.message) }
          }
          else -> Unit
        }
      } else {
        val outcome = container.authManager.extractTokenFromResolutionIntent(activity, res.data)
        val msg = (outcome as? AuthOutcome.Error)?.message ?: "Google Drive sign-in canceled or incomplete"
        scope.launch { snackbarHostState.showSnackbar(msg) }
      }
    }

  fun triggerSyncNow() {
    if (settings.driveFolderId.isNullOrBlank()) {
      onOpenSettings()
      return
    }
    scope.launch {
      container.lockManager.suppressNextBackgroundLock()
      when (val auth = container.authManager.authorizeInteractive(activity, accountEmail = settings.googleAccountEmail)) {
        is AuthOutcome.Authorized -> {
          val result = container.syncEngine.syncWithToken(auth.accessToken)
          val msg =
            when (result) {
              is SyncState.Success -> result.summary
              is SyncState.Error -> result.message
              is SyncState.NeedsAuth -> result.message
              else -> "Sync complete"
            }
          snackbarHostState.showSnackbar(msg)
        }
        is AuthOutcome.NeedsResolution -> {
          authResolutionLauncher.launch(IntentSenderRequest.Builder(auth.intentSender).build())
        }
        is AuthOutcome.Error -> {
          snackbarHostState.showSnackbar(auth.message)
        }
      }
    }
  }

  val importDocsLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
      if (uris.isEmpty()) return@rememberLauncherForActivityResult
      scope.launch {
        val imported = mutableListOf<DocumentItem>()
        for (uri in uris) {
          runCatching { container.repository.importFromUri(uri) }
            .onSuccess { imported += it }
            .onFailure { err ->
              snackbarHostState.showSnackbar(err.message ?: "Failed to import file")
            }
        }
        if (imported.size == 1) {
          editingDoc = imported.first()
          editingIsNew = true
        } else if (imported.size > 1) {
          snackbarHostState.showSnackbar("Saved ${imported.size} documents offline")
        }
        if (imported.isNotEmpty()) {
          container.cachedPhoneScanSummary = null
          if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
            DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
          }
        }
      }
    }

  val takePhotoLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
      val path = pendingCameraFilePath
      pendingCameraFilePath = null
      val file = path?.let { File(it) }
      if (!success || file == null || !file.exists() || file.length() == 0L) {
        file?.delete()
        return@rememberLauncherForActivityResult
      }
      scope.launch {
        runCatching {
          container.repository.importCapturedPhoto(
            photoFile = file,
            title = "Scanned Document",
            tagIds = emptyList(),
          )
        }.onSuccess { doc ->
          editingDoc = doc
          editingIsNew = true
          container.cachedPhoneScanSummary = null
          if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
            DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
          }
        }.onFailure { err ->
          file.delete()
          snackbarHostState.showSnackbar(err.message ?: "Failed to save photo")
        }
      }
    }

  fun launchQuickCameraCapture() {
    runCatching {
      val (file, uri) = container.fileStorage.createCameraOutputTarget()
      pendingCameraFilePath = file.absolutePath
      container.lockManager.suppressNextBackgroundLock()
      takePhotoLauncher.launch(uri)
    }.onFailure { err ->
      pendingCameraFilePath = null
      scope.launch { snackbarHostState.showSnackbar(err.message ?: "Unable to open camera") }
    }
  }

  fun launchSmartScanner() {
    container.lockManager.suppressNextBackgroundLock()
    SmartScannerHelper.buildScannerIntent(
      activity = activity,
      onReady = { req -> smartScannerLauncher.launch(req) },
      onError = { msg ->
        scope.launch { snackbarHostState.showSnackbar("$msg — using camera fallback") }
        launchQuickCameraCapture()
      },
    )
  }

  val filteredDocs =
    remember(documents, searchQuery, selectedFilter, selectedTagIds, sortOption) {
      val matching =
        documents.filter { doc ->
          val matchesCategoryOrBucket =
            when (selectedFilter) {
              FILTER_ALL -> true
              FILTER_FAVORITES -> doc.isFavorite
              FILTER_UNTAGGED -> doc.tags.isEmpty()
              else -> doc.category.name == selectedFilter
            }
          if (!matchesCategoryOrBucket) return@filter false
          if (selectedTagIds.isNotEmpty()) {
            val docTagSet = doc.tags.map { it.id }.toSet()
            if (!selectedTagIds.all { it in docTagSet }) return@filter false
          }
          DocumentClassifier.matchesSearch(doc, searchQuery)
        }
      when (sortOption) {
        SortOption.RECENT -> matching
        SortOption.NAME_ASC -> matching.sortedBy { it.title.lowercase() }
        SortOption.CATEGORY -> matching.sortedWith(compareBy({ it.category.displayName }, { it.title.lowercase() }))
      }
    }

  val pinnedDocs = remember(documents) { documents.filter { it.isFavorite } }
  val categoryCounts = remember(documents) { documents.groupingBy { it.category }.eachCount() }
  val tagCounts =
    remember(documents) {
      buildMap<String, Int> {
        documents.forEach { d ->
          d.tags.forEach { t -> put(t.id, (get(t.id) ?: 0) + 1) }
        }
      }
    }
  val untaggedDocsCount = remember(documents) { documents.count { it.tags.isEmpty() } }
  val activeCategories =
    remember(categoryCounts) {
      DocCategory.entries.filter { (categoryCounts[it] ?: 0) > 0 }
    }
  val isMultiSelect = selectedDocIds.isNotEmpty()
  BackHandler(enabled = isMultiSelect) { selectedDocIds = emptySet() }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      if (isMultiSelect) {
        TopAppBar(
          title = { Text("${selectedDocIds.size} selected") },
          navigationIcon = {
            IconButton(onClick = { selectedDocIds = emptySet() }) {
              Icon(Icons.Rounded.Close, contentDescription = "Clear selection")
            }
          },
          actions = {
            IconButton(
              onClick = {
                val chosen = documents.filter { it.id in selectedDocIds }
                scope.launch {
                  container.lockManager.suppressNextBackgroundLock()
                  PrintAndShareHelper.shareDocuments(activity, chosen, container.fileStorage)
                }
              },
            ) {
              Icon(Icons.Rounded.Share, contentDescription = "Share selected")
            }
            IconButton(onClick = { showBatchTagDialog = true }) {
              Icon(Icons.AutoMirrored.Rounded.Label, contentDescription = "Tag selected")
            }
            IconButton(
              onClick = {
                confirmDeleteDocs = documents.filter { it.id in selectedDocIds }
              },
            ) {
              Icon(Icons.Rounded.Delete, contentDescription = "Delete selected")
            }
          },
        )
      } else {
        TopAppBar(
          title = {
            Column {
              Text("DocVault", fontWeight = FontWeight.SemiBold)
              val statusLabel =
                when {
                  syncState is SyncState.Syncing -> (syncState as SyncState.Syncing).message
                  settings.driveFolderId.isNullOrBlank() ->
                    "${documents.size} offline • Connect Google Drive"
                  !settings.lastSyncError.isNullOrBlank() ->
                    "${documents.size} offline • Sync issue"
                  else ->
                    "${documents.size} offline • Drive: ${settings.driveFolderName ?: "Linked"}"
                }
              Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          },
          actions = {
            IconButton(onClick = { triggerSyncNow() }) {
              if (syncState is SyncState.Syncing) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
              } else {
                Icon(
                  imageVector =
                    if (settings.driveFolderId.isNullOrBlank()) Icons.Rounded.CloudOff
                    else Icons.Rounded.CloudSync,
                  contentDescription = "Sync with Google Drive",
                )
              }
            }
            IconButton(
              onClick = {
                scope.launch { container.preferences.setViewAsGrid(!settings.viewAsGrid) }
              },
            ) {
              Icon(
                imageVector =
                  if (settings.viewAsGrid) Icons.AutoMirrored.Rounded.ViewList
                  else Icons.Rounded.GridView,
                contentDescription = "Toggle layout",
              )
            }
            IconButton(onClick = onOpenSettings) {
              Icon(Icons.Rounded.Settings, contentDescription = "Settings")
            }
          },
        )
      }
    },
    floatingActionButton = {
      if (!isMultiSelect) {
        ExtendedFloatingActionButton(
          onClick = { showAddSheet = true },
          icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
          text = { Text("Add Doc") },
        )
      }
    },
    bottomBar = {
      if (!isMultiSelect) {
        NavigationBar {
          NavigationBarItem(
            selected = true,
            onClick = {},
            icon = { Icon(Icons.Rounded.Folder, contentDescription = null) },
            label = { Text("Vault") },
          )
          NavigationBarItem(
            selected = false,
            onClick = onOpenProfile,
            icon = { Icon(Icons.Rounded.Person, contentDescription = null) },
            label = { Text("Profile") },
          )
          NavigationBarItem(
            selected = false,
            onClick = onOpenTools,
            icon = { Icon(Icons.Rounded.Build, contentDescription = null) },
            label = { Text("Tools") },
          )
        }
      }
    },
  ) { innerPadding ->
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(innerPadding),
    ) {
      if (syncState is SyncState.Syncing) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      }

      Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .height(44.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (searchQuery.isEmpty()) {
              Text(
                text = "Search docs, IDs, tags…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            BasicTextField(
              value = searchQuery,
              onValueChange = { searchQuery = it },
              singleLine = true,
              textStyle =
                MaterialTheme.typography.bodyMedium.copy(
                  color = MaterialTheme.colorScheme.onSurface,
                ),
              cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
              modifier = Modifier.fillMaxWidth(),
            )
          }
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(34.dp)) {
              Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
            }
          }
          IconButton(
            onClick = { showTagFilters = !showTagFilters },
            modifier = Modifier.size(36.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Tune,
              contentDescription = "Filter by tags",
              tint =
                if (showTagFilters || selectedTagIds.isNotEmpty()) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
          Box {
            IconButton(onClick = { sortMenuExpanded = true }, modifier = Modifier.size(36.dp)) {
              Icon(
                imageVector = Icons.AutoMirrored.Rounded.Sort,
                contentDescription = "Sort documents",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
            DropdownMenu(
              expanded = sortMenuExpanded,
              onDismissRequest = { sortMenuExpanded = false },
            ) {
              SortOption.entries.forEach { option ->
                DropdownMenuItem(
                  text = { Text(option.label) },
                  leadingIcon = {
                    if (sortOption == option) {
                      Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                    }
                  },
                  onClick = {
                    sortOption = option
                    sortMenuExpanded = false
                  },
                )
              }
            }
          }
        }
      }

      // Single clean Category filter strip
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item {
          FilterChip(
            selected = selectedFilter == FILTER_ALL,
            onClick = { selectedFilter = FILTER_ALL },
            label = { Text("All (${documents.size})") },
          )
        }
        if (pinnedDocs.isNotEmpty()) {
          item {
            FilterChip(
              selected = selectedFilter == FILTER_FAVORITES,
              onClick = {
                selectedFilter = if (selectedFilter == FILTER_FAVORITES) FILTER_ALL else FILTER_FAVORITES
              },
              label = { Text("Pinned (${pinnedDocs.size})") },
              leadingIcon = {
                Icon(Icons.Rounded.Star, contentDescription = null, modifier = Modifier.size(16.dp))
              },
            )
          }
        }
        if (untaggedDocsCount > 0) {
          item {
            FilterChip(
              selected = selectedFilter == FILTER_UNTAGGED,
              onClick = {
                selectedFilter = if (selectedFilter == FILTER_UNTAGGED) FILTER_ALL else FILTER_UNTAGGED
              },
              label = { Text("Untagged ($untaggedDocsCount)") },
            )
          }
        }
        items(activeCategories, key = { it.name }) { cat ->
          val count = categoryCounts[cat] ?: 0
          FilterChip(
            selected = selectedFilter == cat.name,
            onClick = {
              selectedFilter = if (selectedFilter == cat.name) FILTER_ALL else cat.name
            },
            label = { Text("${cat.displayName} ($count)") },
          )
        }
      }

      // Multi-tag filter strip (shown when toggled or when tag filters are active)
      if (showTagFilters || selectedTagIds.isNotEmpty()) {
        LazyRow(
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          item {
            AssistChip(
              onClick = { showManageTagsDialog = true },
              label = { Text("Manage", style = MaterialTheme.typography.labelSmall) },
              leadingIcon = {
                Icon(Icons.AutoMirrored.Rounded.Label, contentDescription = "Manage tags", modifier = Modifier.size(14.dp))
              },
            )
          }
          items(tags, key = { "tag_filter_${it.id}" }) { tag ->
            val count = tagCounts[tag.id] ?: 0
            val isTagSelected = tag.id in selectedTagIds
            if (count > 0 || isTagSelected) {
              FilterChip(
                selected = isTagSelected,
                onClick = {
                  selectedTagIds =
                    if (isTagSelected) selectedTagIds - tag.id else selectedTagIds + tag.id
                },
                label = { Text("#${tag.name} ($count)", style = MaterialTheme.typography.labelSmall) },
              )
            }
          }
          if (selectedTagIds.isNotEmpty()) {
            item {
              TextButton(onClick = { selectedTagIds = emptySet() }) {
                Text("Clear", style = MaterialTheme.typography.labelSmall)
              }
            }
          }
        }
      }

      if (documents.isEmpty()) {
        EmptyVaultState(
          hasDriveFolder = !settings.driveFolderId.isNullOrBlank(),
          onAddDocument = { showAddSheet = true },
          onConfigureDrive = onOpenSettings,
          onSyncDrive = { triggerSyncNow() },
        )
      } else if (filteredDocs.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize().padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No matching documents", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              "Try clearing the search or tag filter.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))
            TextButton(
              onClick = {
                searchQuery = ""
                selectedFilter = FILTER_ALL
                selectedTagIds = emptySet()
              },
            ) {
              Text("Show all documents")
            }
          }
        }
      } else if (settings.viewAsGrid) {
        LazyVerticalGrid(
          columns = GridCells.Fixed(2),
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          items(filteredDocs, key = { it.id }) { doc ->
            DocumentGridCard(
              doc = doc,
              fileStorage = container.fileStorage,
              isSelected = doc.id in selectedDocIds,
              onClick = {
                if (isMultiSelect) {
                  selectedDocIds =
                    if (doc.id in selectedDocIds) selectedDocIds - doc.id else selectedDocIds + doc.id
                } else {
                  onOpenDocument(doc.id)
                }
              },
              onLongClick = {
                selectedDocIds = selectedDocIds + doc.id
              },
              onPrint = {
                scope.launch {
                  container.lockManager.suppressNextBackgroundLock()
                  PrintAndShareHelper.printDocument(activity, doc, container.fileStorage)
                }
              },
              onShare = {
                smartShareDoc = doc
              },
            )
          }
        }
      } else {
        LazyColumn(
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          if (pinnedDocs.isNotEmpty() && selectedFilter == FILTER_ALL && selectedTagIds.isEmpty() && searchQuery.isBlank()) {
            item(key = "quick_access_header") {
              Text(
                text = "Quick Show",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
              )
              LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(pinnedDocs, key = { "pin_${it.id}" }) { doc ->
                  QuickAccessCard(
                    doc = doc,
                    fileStorage = container.fileStorage,
                    onClick = { onOpenDocument(doc.id) },
                  )
                }
              }
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = "All Documents",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
              )
            }
          }

          items(filteredDocs, key = { it.id }) { doc ->
            DocumentListCard(
              doc = doc,
              fileStorage = container.fileStorage,
              isSelected = doc.id in selectedDocIds,
              onClick = {
                if (isMultiSelect) {
                  selectedDocIds =
                    if (doc.id in selectedDocIds) selectedDocIds - doc.id else selectedDocIds + doc.id
                } else {
                  onOpenDocument(doc.id)
                }
              },
              onLongClick = {
                selectedDocIds = selectedDocIds + doc.id
              },
              onPrint = {
                scope.launch {
                  container.lockManager.suppressNextBackgroundLock()
                  PrintAndShareHelper.printDocument(activity, doc, container.fileStorage)
                }
              },
              onShare = {
                smartShareDoc = doc
              },
              onToggleFavorite = {
                scope.launch {
                  container.repository.toggleFavorite(doc.id)
                  if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                    DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
                  }
                }
              },
              onEdit = {
                editingDoc = doc
                editingIsNew = false
              },
              onDelete = { confirmDeleteDocs = listOf(doc) },
            )
          }
        }
      }
    }
  }

  if (showAddSheet) {
    ModalBottomSheet(onDismissRequest = { showAddSheet = false }) {
      Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(
          text = "Add Important Document",
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        ListItem(
          headlineContent = { Text("Smart Document Scanner") },
          supportingContent = { Text("Edge detection, perspective crop, filters & multi-page PDF") },
          leadingContent = { Icon(Icons.Rounded.DocumentScanner, contentDescription = null) },
          modifier =
            Modifier.combinedClickable(
              onClick = {
                showAddSheet = false
                launchSmartScanner()
              },
            ),
        )
        ListItem(
          headlineContent = { Text("Quick Camera Photo") },
          supportingContent = { Text("Take a direct photo without scanner processing") },
          leadingContent = { Icon(Icons.Rounded.CameraAlt, contentDescription = null) },
          modifier =
            Modifier.combinedClickable(
              onClick = {
                showAddSheet = false
                launchQuickCameraCapture()
              },
            ),
        )
        ListItem(
          headlineContent = { Text("Import PDF or Image") },
          supportingContent = { Text("Pick one or multiple files from your phone") },
          leadingContent = { Icon(Icons.Rounded.UploadFile, contentDescription = null) },
          modifier =
            Modifier.combinedClickable(
              onClick = {
                showAddSheet = false
                container.lockManager.suppressNextBackgroundLock()
                importDocsLauncher.launch(arrayOf("application/pdf", "image/*"))
              },
            ),
        )
        ListItem(
          headlineContent = { Text("Find Documents on Phone") },
          supportingContent = { Text("Scan folders & gallery to suggest IDs, PDFs and bills") },
          leadingContent = { Icon(Icons.Rounded.FindInPage, contentDescription = null) },
          modifier =
            Modifier.combinedClickable(
              onClick = {
                showAddSheet = false
                showPhoneScanSheet = true
              },
            ),
        )
        ListItem(
          headlineContent = {
            Text(
              if (settings.driveFolderId.isNullOrBlank()) "Connect Google Drive Folder"
              else "Sync from Google Drive",
            )
          },
          supportingContent = {
            Text(
              if (settings.driveFolderId.isNullOrBlank()) "Download files uploaded to Drive for offline use"
              else "Pull new files from '${settings.driveFolderName}'",
            )
          },
          leadingContent = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
          modifier =
            Modifier.combinedClickable(
              onClick = {
                showAddSheet = false
                triggerSyncNow()
              },
            ),
        )
      }
    }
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

  smartShareDoc?.let { doc ->
    SmartShareSheet(
      doc = doc,
      container = container,
      activity = activity,
      onDismiss = { smartShareDoc = null },
      onSavedCopyMessage = { msg ->
        scope.launch { snackbarHostState.showSnackbar(msg) }
      },
    )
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
                  editingIsNew = true
                  if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                    DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
                  }
                }.onFailure { err ->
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
                  editingIsNew = true
                  if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                    DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
                  }
                }.onFailure { err ->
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
      isNewDocument = editingIsNew,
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

  if (showManageTagsDialog) {
    ManageTagsDialog(
      allTags = tags,
      docCountByTagId = tagCounts,
      onCreateTag = { name -> container.repository.createOrGetTag(name) },
      onDeleteCustomTag = { tagId ->
        selectedTagIds = selectedTagIds - tagId
        container.repository.deleteTag(tagId)
      },
      onReclassifyAll = {
        val count = container.repository.reclassifyAllDocuments(overwriteExistingTags = true)
        snackbarHostState.showSnackbar("Auto-categorized $count document(s)")
      },
      onDismiss = { showManageTagsDialog = false },
    )
  }

  if (showBatchTagDialog && selectedDocIds.isNotEmpty()) {
    BatchTagDialog(
      selectedCount = selectedDocIds.size,
      allTags = tags,
      onCreateTag = { name -> container.repository.createOrGetTag(name) },
      onDismiss = { showBatchTagDialog = false },
      onPickTag = { tag ->
        scope.launch {
          container.repository.addTagToDocuments(selectedDocIds.toList(), tag.id)
          showBatchTagDialog = false
          selectedDocIds = emptySet()
          if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
            DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
          }
        }
      },
    )
  }

  if (confirmDeleteDocs.isNotEmpty()) {
    AlertDialog(
      onDismissRequest = { confirmDeleteDocs = emptyList() },
      title = { Text("Delete ${confirmDeleteDocs.size} Document(s)?") },
      text = {
        Text(
          if (settings.driveFolderId.isNullOrBlank()) {
            "This removes the offline copy from your phone."
          } else {
            "This removes the offline copy from your phone and moves the synced file to Google Drive Trash on next sync."
          },
        )
      },
      confirmButton = {
        Button(
          onClick = {
            val targets = confirmDeleteDocs
            confirmDeleteDocs = emptyList()
            selectedDocIds = emptySet()
            scope.launch {
              container.repository.softDeleteDocuments(targets.map { it.id })
              container.cachedPhoneScanSummary = null
              if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
              }
            }
          },
        ) {
          Text("Delete")
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmDeleteDocs = emptyList() }) {
          Text("Cancel")
        }
      },
    )
  }
}

@Composable
private fun QuickAccessCard(
  doc: DocumentItem,
  fileStorage: com.docvault.app.data.LocalFileStorage,
  onClick: () -> Unit,
) {
  Card(
    onClick = onClick,
    modifier = Modifier.width(140.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
  ) {
    Column(modifier = Modifier.padding(10.dp)) {
      DocumentThumbnail(
        doc = doc,
        fileStorage = fileStorage,
        modifier =
          Modifier
            .fillMaxWidth()
            .height(78.dp)
            .clip(RoundedCornerShape(8.dp)),
      )
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = doc.title,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      val firstTag = doc.tags.firstOrNull()?.name
      if (firstTag != null) {
        Text(
          text = firstTag,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
          maxLines = 1,
        )
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun DocumentListCard(
  doc: DocumentItem,
  fileStorage: com.docvault.app.data.LocalFileStorage,
  isSelected: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  onPrint: () -> Unit,
  onShare: () -> Unit,
  onToggleFavorite: () -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }

  Card(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .then(
          if (isSelected) {
            Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
          } else {
            Modifier
          },
        )
        .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
          else MaterialTheme.colorScheme.surfaceContainerLow,
      ),
  ) {
    Row(
      modifier = Modifier.padding(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box {
        DocumentThumbnail(
          doc = doc,
          fileStorage = fileStorage,
          modifier =
            Modifier
              .size(56.dp)
              .clip(RoundedCornerShape(10.dp)),
        )
        if (isSelected) {
          Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = "Selected",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(20.dp),
          )
        }
      }

      Spacer(modifier = Modifier.width(12.dp))

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (doc.isFavorite) {
            Icon(
              imageVector = Icons.Rounded.Star,
              contentDescription = "Pinned",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(16.dp).padding(end = 3.dp),
            )
          }
          Text(
            text = doc.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
        }

        if (doc.category != DocCategory.OTHER || doc.tags.isNotEmpty()) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (doc.category != DocCategory.OTHER) {
              Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.secondaryContainer,
              ) {
                Text(
                  text = doc.category.displayName,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
              }
            }
            doc.tags.take(3).forEach { tag -> TagPill(tag = tag) }
            if (doc.tags.size > 3) {
              Text(
                text = "+${doc.tags.size - 3}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = if (doc.isPdf) "PDF" else "Image",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (doc.isOfflineReady) {
            Icon(
              imageVector = Icons.Rounded.OfflinePin,
              contentDescription = "Available offline",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(14.dp),
            )
          }
          SyncBadgeIconOnly(doc.syncStatus)
        }
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrint) {
          Icon(Icons.Rounded.Print, contentDescription = "Print ${doc.title}")
        }
        IconButton(onClick = onShare) {
          Icon(Icons.Rounded.Share, contentDescription = "Share ${doc.title}")
        }
        Box {
          IconButton(onClick = { menuExpanded = true }) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "More actions")
          }
          DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            DropdownMenuItem(
              text = { Text(if (doc.isFavorite) "Unpin from Quick Show" else "Pin to Quick Show") },
              leadingIcon = {
                Icon(
                  if (doc.isFavorite) Icons.Rounded.StarOutline else Icons.Rounded.Star,
                  contentDescription = null,
                )
              },
              onClick = {
                menuExpanded = false
                onToggleFavorite()
              },
            )
            DropdownMenuItem(
              text = { Text("Edit Name & Tags") },
              leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onEdit()
              },
            )
            DropdownMenuItem(
              text = { Text("Delete") },
              leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onDelete()
              },
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentGridCard(
  doc: DocumentItem,
  fileStorage: com.docvault.app.data.LocalFileStorage,
  isSelected: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  onPrint: () -> Unit,
  onShare: () -> Unit,
) {
  Card(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .then(
          if (isSelected) {
            Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
          } else {
            Modifier
          },
        )
        .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
  ) {
    Column(modifier = Modifier.padding(10.dp)) {
      Box {
        DocumentThumbnail(
          doc = doc,
          fileStorage = fileStorage,
          modifier =
            Modifier
              .fillMaxWidth()
              .aspectRatio(1.25f)
              .clip(RoundedCornerShape(10.dp)),
        )
        if (doc.isPdf) {
          Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
          ) {
            Text(
              text = "PDF",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
        }
      }
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = doc.title,
        style = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (doc.tags.isNotEmpty()) {
        Spacer(modifier = Modifier.height(4.dp))
        TagPill(tag = doc.tags.first())
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
      ) {
        IconButton(onClick = onPrint, modifier = Modifier.size(34.dp)) {
          Icon(Icons.Rounded.Print, contentDescription = "Print", modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onShare, modifier = Modifier.size(34.dp)) {
          Icon(Icons.Rounded.Share, contentDescription = "Share", modifier = Modifier.size(18.dp))
        }
      }
    }
  }
}

@Composable
private fun DocumentThumbnail(
  doc: DocumentItem,
  fileStorage: com.docvault.app.data.LocalFileStorage,
  modifier: Modifier = Modifier,
) {
  val thumbBytes by produceState<ByteArray?>(initialValue = null, doc.thumbnailPath, doc.updatedAtMs) {
    value = fileStorage.readDecryptedThumbnailBytes(doc.thumbnailPath)
  }
  if (thumbBytes != null) {
    AsyncImage(
      model = thumbBytes,
      contentDescription = doc.title,
      contentScale = ContentScale.Crop,
      modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    )
  } else {
    Box(
      modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (doc.isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.Image,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun SyncBadgeIconOnly(status: SyncStatus) {
  val (icon, label, tint) =
    when (status) {
      SyncStatus.SYNCED -> Triple(Icons.Rounded.CloudDone, "Synced", MaterialTheme.colorScheme.onSurfaceVariant)
      SyncStatus.PENDING_UPLOAD, SyncStatus.PENDING_METADATA ->
        Triple(Icons.Rounded.CloudUpload, "Pending sync", MaterialTheme.colorScheme.tertiary)
      SyncStatus.LOCAL_ONLY -> Triple(Icons.Rounded.CloudOff, "Local only", MaterialTheme.colorScheme.onSurfaceVariant)
      SyncStatus.DOWNLOADING -> Triple(Icons.Rounded.CloudSync, "Downloading", MaterialTheme.colorScheme.primary)
      SyncStatus.ERROR -> Triple(Icons.Rounded.ErrorOutline, "Sync error", MaterialTheme.colorScheme.error)
    }
  Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(14.dp))
}

@Composable
private fun EmptyVaultState(
  hasDriveFolder: Boolean,
  onAddDocument: () -> Unit,
  onConfigureDrive: () -> Unit,
  onSyncDrive: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Surface(
      shape = MaterialTheme.shapes.extraLarge,
      color = MaterialTheme.colorScheme.primaryContainer,
      modifier = Modifier.size(84.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Description,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.padding(20.dp),
      )
    }
    Spacer(modifier = Modifier.height(20.dp))
    Text("Your Offline Document Vault", style = MaterialTheme.typography.headlineSmall)
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text =
        "Store PAN Card, Aadhaar Card, Passport, and PDFs locally on your Pixel so you can show, print, and share them even without internet.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(24.dp))
    Button(onClick = onAddDocument, modifier = Modifier.fillMaxWidth(0.75f)) {
      Icon(Icons.Rounded.Add, contentDescription = null)
      Spacer(modifier = Modifier.width(8.dp))
      Text("Add First Document")
    }
    Spacer(modifier = Modifier.height(10.dp))
    OutlinedButton(
      onClick = if (hasDriveFolder) onSyncDrive else onConfigureDrive,
      modifier = Modifier.fillMaxWidth(0.75f),
    ) {
      Icon(Icons.Rounded.CloudSync, contentDescription = null)
      Spacer(modifier = Modifier.width(8.dp))
      Text(if (hasDriveFolder) "Pull from Google Drive" else "Connect Google Drive Folder")
    }
  }
}
