package com.docvault.app.ui.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import com.docvault.app.AppContainer
import com.docvault.app.BuildConfig
import com.docvault.app.data.VaultSettings
import com.docvault.app.security.AndroidKeyStoreKeyProvider
import com.docvault.app.sync.AuthOutcome
import com.docvault.app.sync.DriveApiException
import com.docvault.app.sync.DriveFileMetadata
import com.docvault.app.sync.DriveSyncWorker
import com.docvault.app.sync.SyncState
import com.docvault.app.tools.ZipExportHelper
import com.docvault.app.ui.components.vaultCardBorder
import com.docvault.app.update.AppUpdateInfo
import com.docvault.app.update.UpdateCheckResult
import com.docvault.app.util.PrintAndShareHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  container: AppContainer,
  activity: FragmentActivity,
  onBack: () -> Unit,
) {
  val settings by container.preferences.settingsFlow.collectAsState(initial = VaultSettings())
  val documents by container.repository.documents.collectAsState()
  val profileFields by container.profileRepository.fields.collectAsState()
  val syncState by container.syncEngine.syncState.collectAsState()

  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  var vaultBytes by remember { mutableLongStateOf(0L) }
  var showFolderPicker by remember { mutableStateOf(false) }
  var activeAccessToken by remember { mutableStateOf<String?>(null) }
  var showSetupGuide by remember { mutableStateOf(false) }
  var pendingActionAfterAuth by rememberSaveable { mutableStateOf<String?>(null) }
  var showZipPasswordDialog by remember { mutableStateOf(false) }
  var exportingZip by remember { mutableStateOf(false) }
  var readyBackupZip by remember { mutableStateOf<File?>(null) }

  var checkingUpdates by remember { mutableStateOf(false) }
  var updateStatusText by remember { mutableStateOf<String?>(null) }
  var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
  var downloadingUpdate by remember { mutableStateOf(false) }
  var downloadProgressPct by remember { mutableIntStateOf(0) }
  var pendingInstallApkPath by rememberSaveable { mutableStateOf<String?>(null) }
  var showUpdateSourceDialog by remember { mutableStateOf(false) }
  val savedGithubToken =
    remember(settings.encryptedGithubToken) {
      settings.encryptedGithubToken?.let { runCatching { container.crypto.decryptString(it) }.getOrNull() }
    }

  val unknownSourcesLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      val apk = pendingInstallApkPath?.let { File(it) }
      if (apk != null && apk.exists() && container.updateManager.canInstallPackages()) {
        pendingInstallApkPath = null
        container.lockManager.suppressNextBackgroundLock()
        container.updateManager.launchApkInstaller(activity, apk)
      } else if (apk != null) {
        scope.launch {
          snackbarHostState.showSnackbar("Enable 'Allow from this source' and tap Install again")
        }
      }
    }

  val saveZipDocumentLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      val zipFile = readyBackupZip
      if (uri == null || zipFile == null || !zipFile.exists()) return@rememberLauncherForActivityResult
      scope.launch {
        runCatching {
          withContext(Dispatchers.IO) {
            activity.contentResolver.openOutputStream(uri)?.use { out ->
              zipFile.inputStream().use { input -> input.copyTo(out) }
            } ?: error("Could not open destination file")
          }
        }.onSuccess {
          zipFile.delete()
          readyBackupZip = null
          snackbarHostState.showSnackbar("Saved encrypted ZIP backup")
        }.onFailure { err ->
          snackbarHostState.showSnackbar(err.message ?: "Failed to save ZIP")
        }
      }
    }

  LaunchedEffect(documents.size) {
    vaultBytes = container.fileStorage.getTotalVaultBytes()
  }

  suspend fun handleAuthenticated(token: String, action: String?) {
    activeAccessToken = token
    val email = container.driveClient.fetchUserEmail(token)
    if (!email.isNullOrBlank()) {
      container.preferences.setGoogleAccountEmail(email)
    }
    when (action) {
      "PICK_FOLDER" -> showFolderPicker = true
      "SYNC_NOW" -> {
        val result = container.syncEngine.syncWithToken(token)
        val msg =
          when (result) {
            is SyncState.Success -> result.summary
            is SyncState.Error -> result.message
            is SyncState.NeedsAuth -> result.message
            else -> "Sync finished"
          }
        snackbarHostState.showSnackbar(msg)
      }
      else -> snackbarHostState.showSnackbar("Connected to Google Drive")
    }
  }

  val authLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
      val action = pendingActionAfterAuth
      pendingActionAfterAuth = null
      if (res.resultCode == Activity.RESULT_OK) {
        when (val outcome = container.authManager.extractTokenFromResolutionIntent(activity, res.data)) {
          is AuthOutcome.Authorized -> {
            scope.launch { handleAuthenticated(outcome.accessToken, action) }
          }
          is AuthOutcome.Error -> {
            scope.launch { snackbarHostState.showSnackbar(outcome.message) }
          }
          else -> Unit
        }
      } else {
        val outcome = container.authManager.extractTokenFromResolutionIntent(activity, res.data)
        val msg =
          (outcome as? AuthOutcome.Error)?.message
            ?: "Google sign-in was canceled or blocked. Check Test Users & SHA-1 in Google Cloud Console."
        scope.launch { snackbarHostState.showSnackbar(msg) }
      }
    }

  fun authorizeAndRun(action: String) {
    scope.launch {
      container.lockManager.suppressNextBackgroundLock()
      val emailHint = if (action == "SYNC_NOW") settings.googleAccountEmail else null
      when (val outcome = container.authManager.authorizeInteractive(activity, accountEmail = emailHint)) {
        is AuthOutcome.Authorized -> handleAuthenticated(outcome.accessToken, action)
        is AuthOutcome.NeedsResolution -> {
          pendingActionAfterAuth = action
          authLauncher.launch(IntentSenderRequest.Builder(outcome.intentSender).build())
        }
        is AuthOutcome.Error -> {
          snackbarHostState.showSnackbar(outcome.message)
        }
      }
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = { Text("Settings & Sync", style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .verticalScroll(rememberScrollState())
          .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // Google Drive Sync Card
      Card(
        shape = RoundedCornerShape(20.dp),
        border = vaultCardBorder(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Google Drive Two-Way Sync", style = MaterialTheme.typography.titleMedium)
          }

          Text(
            text =
              "Files in your chosen Drive folder automatically download to local phone storage for offline use, and documents added or tagged here upload back to Drive.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          if (!settings.googleAccountEmail.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                Icons.Rounded.CloudDone,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Account: ${settings.googleAccountEmail}",
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = { authorizeAndRun("PICK_FOLDER") },
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                if (settings.driveFolderId.isNullOrBlank()) "Choose Folder"
                else settings.driveFolderName ?: "Change Folder",
              )
            }
            if (!settings.driveFolderId.isNullOrBlank()) {
              OutlinedButton(
                enabled = syncState !is SyncState.Syncing,
                onClick = { authorizeAndRun("SYNC_NOW") },
              ) {
                if (syncState is SyncState.Syncing) {
                  CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                  Text("Sync Now")
                }
              }
            }
          }

          if (settings.lastSyncAtMs != null) {
            val relTime = DateUtils.getRelativeTimeSpanString(settings.lastSyncAtMs!!)
            val infoText =
              if (!settings.lastSyncError.isNullOrBlank()) "Error ($relTime): ${settings.lastSyncError}"
              else "Last sync ($relTime): ${settings.lastSyncSummary ?: "OK"}"
            Text(
              text = infoText,
              style = MaterialTheme.typography.bodySmall,
              color =
                if (!settings.lastSyncError.isNullOrBlank()) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          HorizontalDivider()

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text("Auto-sync in background", style = MaterialTheme.typography.bodyMedium)
              Text(
                "Syncs changes when internet is available",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.autoSyncEnabled,
              onCheckedChange = { enabled ->
                scope.launch {
                  container.preferences.setAutoSyncEnabled(enabled)
                  DriveSyncWorker.schedulePeriodicSync(
                    context = activity,
                    enabled = enabled && !settings.driveFolderId.isNullOrBlank(),
                    wifiOnly = settings.wifiOnlySync,
                  )
                }
              },
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text("Wi-Fi only sync", style = MaterialTheme.typography.bodyMedium)
              Text(
                "Skip background Drive transfers on mobile data",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.wifiOnlySync,
              onCheckedChange = { wifiOnly ->
                scope.launch {
                  container.preferences.setWifiOnlySync(wifiOnly)
                  DriveSyncWorker.schedulePeriodicSync(
                    context = activity,
                    enabled = settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank(),
                    wifiOnly = wifiOnly,
                  )
                }
              },
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            TextButton(onClick = { showSetupGuide = true }) {
              Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Drive OAuth Setup Guide")
            }
            if (!settings.driveFolderId.isNullOrBlank() || !settings.googleAccountEmail.isNullOrBlank()) {
              TextButton(
                onClick = {
                  scope.launch {
                    activeAccessToken = null
                    showFolderPicker = false
                    container.preferences.clearGoogleDriveConnection()
                    DriveSyncWorker.schedulePeriodicSync(activity, enabled = false, wifiOnly = false)
                    snackbarHostState.showSnackbar("Disconnected Google Drive (offline files kept)")
                  }
                },
              ) {
                Text("Disconnect")
              }
            }
          }
        }
      }

      // Security & App Lock Card
      Card(
        shape = RoundedCornerShape(20.dp),
        border = vaultCardBorder(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Security & App Lock", style = MaterialTheme.typography.titleMedium)
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text("Biometric / PIN Lock", style = MaterialTheme.typography.bodyMedium)
              Text(
                "Require Pixel fingerprint, face, or PIN to open",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.appLockEnabled,
              onCheckedChange = { enabled ->
                scope.launch { container.preferences.setAppLockEnabled(enabled) }
              },
            )
          }

          if (settings.appLockEnabled) {
            Text("Auto-lock after leaving app", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf(0 to "Immediate", 30 to "30s", 60 to "1m", 300 to "5m").forEach { (secs, label) ->
                FilterChip(
                  selected = settings.lockTimeoutSeconds == secs,
                  onClick = { scope.launch { container.preferences.setLockTimeoutSeconds(secs) } },
                  label = { Text(label) },
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text("Screenshot & Recents Protection", style = MaterialTheme.typography.bodyMedium)
              Text(
                "Blocks screenshots and hides previews in Recent Apps (turn off when you want to take screenshots)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.screenPrivacyEnabled,
              onCheckedChange = { enabled ->
                scope.launch { container.preferences.setScreenPrivacyEnabled(enabled) }
              },
            )
          }

          HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
          val strongBoxAvailable = remember {
            AndroidKeyStoreKeyProvider.hasStrongBox(activity.packageManager)
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              Icons.Rounded.VerifiedUser,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Defense-in-Depth Status", style = MaterialTheme.typography.labelLarge)
          }
          Text(
            text =
              buildString {
                append("• Files & Thumbnails: AES-256-GCM ")
                append(if (strongBoxAvailable) "(StrongBox Hardware Keystore)\n" else "(Hardware-Backed Keystore)\n")
                append("• Database Secrets: Encrypted ID numbers, OCR text, notes & profile fields\n")
                append("• Clipboard: Marked sensitive (hidden from history) + 45s auto-clear\n")
                append("• Backups & Network: Android cloud backup disabled; HTTPS-only enforced")
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (settings.appLockEnabled) {
              OutlinedButton(
                onClick = {
                  container.lockManager.lockNow()
                },
              ) {
                Text("Lock Vault Now")
              }
            }
            OutlinedButton(
              onClick = {
                container.fileStorage.clearSensitiveTempCaches()
                scope.launch {
                  snackbarHostState.showSnackbar("Cleared temporary share & viewer caches")
                }
              },
            ) {
              Text("Purge Temp Cache")
            }
          }
        }
      }

      // Offline Storage Card
      Card(
        shape = RoundedCornerShape(20.dp),
        border = vaultCardBorder(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Offline Phone Storage", style = MaterialTheme.typography.titleMedium)
          }
          val formattedSize = Formatter.formatShortFileSize(activity, vaultBytes)
          Text(
            text = "${documents.size} document(s) stored locally • $formattedSize used",
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            text = "All synced and imported documents live in DocVault's private local storage so they work offline in flights, basements, and low-signal counters.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(4.dp))
          OutlinedButton(
            enabled = documents.isNotEmpty() && !exportingZip,
            onClick = { showZipPasswordDialog = true },
            modifier = Modifier.fillMaxWidth(),
          ) {
            if (exportingZip) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Encrypting Backup…")
            } else {
              Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Export Password-Protected ZIP (AES-256)")
            }
          }
        }
      }

      // App Updates Card
      Card(
        shape = RoundedCornerShape(20.dp),
        border = vaultCardBorder(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(8.dp))
            Text("App Updates", style = MaterialTheme.typography.titleMedium)
          }
          Text(
            text = "Installed: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            text =
              buildString {
                append("Source: github.com/${settings.updateRepoSlug}")
                if (!savedGithubToken.isNullOrBlank()) append(" • Private token active")
              },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = "Updates install directly over this app without losing your encrypted documents, tags, or Smart Profile.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (!updateStatusText.isNullOrBlank()) {
            Text(
              text = updateStatusText!!,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              enabled = !checkingUpdates && !downloadingUpdate,
              onClick = {
                checkingUpdates = true
                updateStatusText = null
                scope.launch {
                  when (
                    val result =
                      container.updateManager.checkForUpdate(
                        repoSlug = settings.updateRepoSlug,
                        authToken = savedGithubToken,
                      )
                  ) {
                    is UpdateCheckResult.UpdateAvailable -> {
                      availableUpdate = result.info
                      updateStatusText = "New update ready: ${result.info.versionTag}"
                    }
                    is UpdateCheckResult.UpToDate -> {
                      updateStatusText = "You are on the latest version (v${result.currentVersion})"
                    }
                    is UpdateCheckResult.Error -> {
                      updateStatusText = result.message
                    }
                  }
                  checkingUpdates = false
                }
              },
              modifier = Modifier.weight(1f),
            ) {
              if (checkingUpdates) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Checking…")
              } else {
                Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Check for Updates")
              }
            }
            TextButton(
              enabled = !checkingUpdates && !downloadingUpdate,
              onClick = { showUpdateSourceDialog = true },
            ) {
              Text("Update Source")
            }
          }
        }
      }
    }
  }

  val token = activeAccessToken
  if (showFolderPicker && token != null) {
    DriveFolderPickerDialog(
      accessToken = token,
      container = container,
      onDismiss = { showFolderPicker = false },
      onFolderSelected = { folder ->
        showFolderPicker = false
        val previousFolderId = settings.driveFolderId
        scope.launch {
          if (!previousFolderId.isNullOrBlank() && previousFolderId != folder.id) {
            container.repository.detachDriveLinksForFolderSwitch()
          }
          container.preferences.setDriveFolder(folder.id, folder.name)
          DriveSyncWorker.schedulePeriodicSync(
            context = activity,
            enabled = settings.autoSyncEnabled,
            wifiOnly = settings.wifiOnlySync,
          )
          val result = container.syncEngine.syncWithToken(token)
          val msg =
            when (result) {
              is SyncState.Success -> "Linked '${folder.name}': ${result.summary}"
              is SyncState.Error -> result.message
              else -> "Linked '${folder.name}'"
            }
          snackbarHostState.showSnackbar(msg)
        }
      },
    )
  }

  if (showZipPasswordDialog) {
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val valid = password.length >= 4 && password == confirmPassword

    AlertDialog(
      onDismissRequest = { showZipPasswordDialog = false },
      title = { Text("Password-Protected ZIP Backup") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Creates an AES-256 encrypted ZIP containing all ${documents.size} document(s), tags, and your Smart Profile.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Backup password (4+ chars)") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = { showPassword = !showPassword }) {
                Icon(
                  if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                  contentDescription = "Toggle password",
                )
              }
            },
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = confirmPassword,
            onValueChange = { confirmPassword = it },
            label = { Text("Confirm password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            isError = confirmPassword.isNotEmpty() && password != confirmPassword,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          enabled = valid,
          onClick = {
            val pwd = password
            showZipPasswordDialog = false
            exportingZip = true
            scope.launch {
              runCatching {
                val dateTag = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                val outZip = container.toolsEngine.createTempOutputFile("DocVault_Backup_$dateTag", "zip")
                ZipExportHelper.exportEncryptedZip(
                  docs = documents,
                  profileFields = profileFields,
                  fileStorage = container.fileStorage,
                  outputZip = outZip,
                  password = pwd,
                )
              }.onSuccess { result ->
                readyBackupZip = result.zipFile
              }.onFailure { err ->
                snackbarHostState.showSnackbar(err.message ?: "ZIP export failed")
              }
              exportingZip = false
            }
          },
        ) {
          Text("Create ZIP")
        }
      },
      dismissButton = {
        TextButton(onClick = { showZipPasswordDialog = false }) { Text("Cancel") }
      },
    )
  }

  readyBackupZip?.let { zipFile ->
    val sizeStr = Formatter.formatShortFileSize(activity, zipFile.length())
    AlertDialog(
      onDismissRequest = {
        zipFile.delete()
        readyBackupZip = null
      },
      title = { Text("Encrypted Backup Ready") },
      text = {
        Text("${zipFile.name} ($sizeStr)\nEncrypted with AES-256. Choose where to save or share it:")
      },
      confirmButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(
            onClick = {
              container.lockManager.suppressNextBackgroundLock()
              PrintAndShareHelper.shareExportedFiles(
                context = activity,
                filesWithExportNames = listOf(zipFile to zipFile.name),
                mimeType = "application/zip",
                subject = "DocVault Encrypted Backup",
                fileStorage = container.fileStorage,
              )
              zipFile.delete()
              readyBackupZip = null
            },
          ) {
            Text("Share")
          }
          Button(
            onClick = {
              container.lockManager.suppressNextBackgroundLock()
              saveZipDocumentLauncher.launch(zipFile.name)
            },
          ) {
            Text("Save to Files")
          }
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            zipFile.delete()
            readyBackupZip = null
          },
        ) {
          Text("Discard")
        }
      },
    )
  }

  availableUpdate?.let { update ->
    AlertDialog(
      onDismissRequest = { if (!downloadingUpdate) availableUpdate = null },
      properties = DialogProperties(dismissOnBackPress = !downloadingUpdate, dismissOnClickOutside = !downloadingUpdate),
      title = { Text("Update Available: ${update.versionTag}") },
      text = {
        Column(
          modifier = Modifier.verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (update.apkSizeBytes > 0) {
            val sizeStr = Formatter.formatShortFileSize(activity, update.apkSizeBytes)
            Text(
              text = "${update.apkFileName ?: "DocVault update APK"} ($sizeStr)",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          if (update.releaseNotes.isNotBlank()) {
            Text(
              text = update.releaseNotes,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            Text(
              text = "Includes bug fixes and improvements. Your local encrypted documents stay untouched.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (downloadingUpdate) {
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
              progress = { (downloadProgressPct / 100f).coerceIn(0f, 1f) },
              modifier = Modifier.fillMaxWidth(),
            )
            Text(
              text = "Downloading & verifying signature… $downloadProgressPct%",
              style = MaterialTheme.typography.labelSmall,
            )
          }
        }
      },
      confirmButton = {
        if (update.apkDownloadUrl != null) {
          Button(
            enabled = !downloadingUpdate,
            onClick = {
              downloadingUpdate = true
              downloadProgressPct = 0
              scope.launch {
                runCatching {
                  container.updateManager.downloadAndVerifyApk(
                    downloadUrl = update.apkDownloadUrl,
                    authToken = savedGithubToken,
                    usesApiAssetEndpoint = update.usesApiAssetEndpoint,
                    onProgress = { pct -> downloadProgressPct = pct },
                  )
                }.onSuccess { apkFile ->
                  downloadingUpdate = false
                  availableUpdate = null
                  if (container.updateManager.canInstallPackages()) {
                    container.lockManager.suppressNextBackgroundLock()
                    container.updateManager.launchApkInstaller(activity, apkFile)
                  } else {
                    pendingInstallApkPath = apkFile.absolutePath
                    container.lockManager.suppressNextBackgroundLock()
                    unknownSourcesLauncher.launch(
                      container.updateManager.buildUnknownSourcesPermissionIntent(),
                    )
                  }
                }.onFailure { err ->
                  downloadingUpdate = false
                  snackbarHostState.showSnackbar(err.message ?: "Update download failed")
                }
              }
            },
          ) {
            Text(if (downloadingUpdate) "Downloading…" else "Download & Install")
          }
        } else {
          Button(
            onClick = {
              availableUpdate = null
              container.lockManager.suppressNextBackgroundLock()
              activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releasePageUrl)))
            },
          ) {
            Text("Open Release")
          }
        }
      },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          if (update.apkDownloadUrl != null && !downloadingUpdate) {
            TextButton(
              onClick = {
                container.lockManager.suppressNextBackgroundLock()
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releasePageUrl)))
              },
            ) {
              Text("Notes")
            }
          }
          TextButton(
            enabled = !downloadingUpdate,
            onClick = { availableUpdate = null },
          ) {
            Text("Later")
          }
        }
      },
    )
  }

  if (showUpdateSourceDialog) {
    var repoSlugInput by remember { mutableStateOf(settings.updateRepoSlug) }
    var tokenInput by remember { mutableStateOf(savedGithubToken.orEmpty()) }
    var showToken by remember { mutableStateOf(false) }

    AlertDialog(
      onDismissRequest = { showUpdateSourceDialog = false },
      title = { Text("App Update Source") },
      text = {
        Column(
          modifier = Modifier.verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            "Because kunal0230/DocVault is private, GitHub blocks unauthenticated update checks. You can either:\n" +
              "1. Enter a fine-grained read-only GitHub token (encrypted with Keystore), OR\n" +
              "2. Point to a separate public APK-only releases repo (e.g. kunal0230/DocVault-Releases) so friends can also update with zero tokens.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = repoSlugInput,
            onValueChange = { repoSlugInput = it },
            label = { Text("GitHub Repo (owner/repo)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = tokenInput,
            onValueChange = { tokenInput = it },
            label = { Text("GitHub Read-Only Token (optional)") },
            singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = { showToken = !showToken }) {
                Icon(
                  if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                  contentDescription = "Toggle token",
                )
              }
            },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val cleanSlug = repoSlugInput.trim().ifBlank { VaultSettings().updateRepoSlug }
            val cleanTok = tokenInput.trim().takeIf { it.isNotBlank() }
            scope.launch {
              val encrypted = cleanTok?.let { container.crypto.encryptString(it) }
              container.preferences.setUpdateSource(cleanSlug, encrypted)
              showUpdateSourceDialog = false
              updateStatusText = null
              snackbarHostState.showSnackbar("Saved update source: $cleanSlug")
            }
          },
        ) {
          Text("Save")
        }
      },
      dismissButton = {
        TextButton(onClick = { showUpdateSourceDialog = false }) { Text("Cancel") }
      },
    )
  }

  if (showSetupGuide) {
    AlertDialog(
      onDismissRequest = { showSetupGuide = false },
      title = { Text("Google Drive Setup Guide") },
      text = {
        Column(
          modifier = Modifier.verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            "Because DocVault reads & writes directly to your personal Google Drive folder without a middleman server, your Google Cloud project needs an Android OAuth Client ID:",
            style = MaterialTheme.typography.bodySmall,
          )
          Text(
            "1. Open console.cloud.google.com and create/select a project.\n" +
              "2. Enable the Google Drive API.\n" +
              "3. In OAuth Consent Screen, choose External (Testing) and add your Gmail under Test Users.\n" +
              "4. Under Credentials -> Create OAuth Client ID -> Android:\n" +
              "   • Package name: com.docvault.app\n" +
              "   • SHA-1: your signing keystore SHA-1\n" +
              "5. Back in DocVault, tap 'Choose Folder', pick or create a folder (e.g. Important Docs), and sync!",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      },
      confirmButton = {
        TextButton(onClick = { showSetupGuide = false }) { Text("Got it") }
      },
    )
  }
}

@Composable
private fun DriveFolderPickerDialog(
  accessToken: String,
  container: AppContainer,
  onDismiss: () -> Unit,
  onFolderSelected: (DriveFileMetadata) -> Unit,
) {
  var currentParentId by remember { mutableStateOf("root") }
  var breadcrumbs by remember { mutableStateOf(listOf("root" to "My Drive")) }
  var folders by remember { mutableStateOf<List<DriveFileMetadata>>(emptyList()) }
  var loading by remember { mutableStateOf(true) }
  var errorMsg by remember { mutableStateOf<String?>(null) }
  var showCreateFolder by remember { mutableStateOf(false) }
  var newFolderName by remember { mutableStateOf("DocVault") }
  var liveToken by remember(accessToken) { mutableStateOf(accessToken) }
  val scope = rememberCoroutineScope()

  suspend fun <T> withTokenRetry(block: suspend (String) -> T): T {
    return try {
      block(liveToken)
    } catch (e: DriveApiException) {
      if (e.statusCode == 401) {
        container.authManager.invalidateToken(liveToken)
        when (val refreshed = container.authManager.authorizeSilently()) {
          is AuthOutcome.Authorized -> {
            liveToken = refreshed.accessToken
            block(refreshed.accessToken)
          }
          else -> throw e
        }
      } else {
        throw e
      }
    }
  }

  LaunchedEffect(currentParentId) {
    loading = true
    errorMsg = null
    runCatching { withTokenRetry { tok -> container.driveClient.listFolders(tok, currentParentId) } }
      .onSuccess { folders = it }
      .onFailure { errorMsg = it.message ?: "Failed to load folders" }
    loading = false
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column {
        Text("Pick Google Drive Folder")
        Text(
          text = breadcrumbs.joinToString(" / ") { it.second },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    text = {
      Column(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (breadcrumbs.size > 1) {
            TextButton(
              onClick = {
                val dropped = breadcrumbs.dropLast(1)
                breadcrumbs = dropped
                currentParentId = dropped.last().first
              },
            ) {
              Text("Up")
            }
          } else {
            Spacer(modifier = Modifier.width(1.dp))
          }
          TextButton(onClick = { showCreateFolder = !showCreateFolder }) {
            Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("New Folder")
          }
        }

        if (showCreateFolder) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedTextField(
              value = newFolderName,
              onValueChange = { newFolderName = it },
              label = { Text("Folder name") },
              singleLine = true,
              modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
              enabled = newFolderName.isNotBlank() && !loading,
              onClick = {
                scope.launch {
                  loading = true
                  runCatching {
                    withTokenRetry { tok ->
                      container.driveClient.createFolder(tok, newFolderName, currentParentId)
                    }
                  }.onSuccess { created ->
                    showCreateFolder = false
                    onFolderSelected(created)
                  }.onFailure { err ->
                    errorMsg = err.message ?: "Could not create folder"
                  }
                  loading = false
                }
              },
            ) {
              Text("Create")
            }
          }
        }

        when {
          loading -> {
            Column(
              modifier = Modifier.fillMaxWidth().padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              CircularProgressIndicator()
            }
          }
          errorMsg != null -> {
            Text(errorMsg!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
          }
          folders.isEmpty() -> {
            Text(
              "No subfolders here. Tap 'New Folder' above or use the current folder.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(vertical = 12.dp),
            )
          }
          else -> {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
              items(folders, key = { it.id }) { folder ->
                ListItem(
                  headlineContent = { Text(folder.name) },
                  leadingContent = { Icon(Icons.Rounded.Folder, contentDescription = null) },
                  trailingContent = {
                    TextButton(onClick = { onFolderSelected(folder) }) {
                      Text("Use")
                    }
                  },
                  modifier =
                    Modifier.clickable {
                      breadcrumbs = breadcrumbs + (folder.id to folder.name)
                      currentParentId = folder.id
                    },
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      if (currentParentId != "root") {
        Button(
          onClick = {
            onFolderSelected(
              DriveFileMetadata(
                id = currentParentId,
                name = breadcrumbs.last().second,
                mimeType = DriveFileMetadata.FOLDER_MIME_TYPE,
              ),
            )
          },
        ) {
          Text("Use '${breadcrumbs.last().second}'")
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
