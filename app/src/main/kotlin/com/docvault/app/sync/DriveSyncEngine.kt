package com.docvault.app.sync

import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentClassifier
import com.docvault.app.data.DocumentNameHelper
import com.docvault.app.data.DocumentRepository
import com.docvault.app.data.DriveManifest
import com.docvault.app.data.DriveManifestEntry
import com.docvault.app.data.SyncStatus
import com.docvault.app.data.VaultPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.UUID

sealed interface SyncState {
  data object Idle : SyncState

  data class Syncing(val message: String) : SyncState

  data class Success(val summary: String) : SyncState

  data class NeedsAuth(val message: String) : SyncState

  data class Error(val message: String) : SyncState
}

class DriveSyncEngine(
  private val repository: DocumentRepository,
  private val preferences: VaultPreferences,
  private val authManager: GoogleDriveAuthManager,
  private val driveClient: GoogleDriveApiClient,
) {
  private val syncMutex = Mutex()
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

  private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
  val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

  suspend fun syncWithToken(initialToken: String): SyncState =
    syncMutex.withLock {
      val settings = preferences.getCurrent()
      val folderId = settings.driveFolderId
      if (folderId.isNullOrBlank()) {
        val err = SyncState.Error("No Google Drive folder selected yet")
        _syncState.value = err
        return@withLock err
      }

      return@withLock try {
        executeWithAuthRetry(initialToken) { token ->
          performTwoWaySync(token, folderId)
        }
      } catch (e: DriveApiException) {
        val msg =
          if (e.statusCode == 401 || e.statusCode == 403) {
            "Google Drive access expired or denied. Please reconnect your account."
          } else {
            e.message ?: "Drive sync failed (${e.statusCode})"
          }
        val state = if (e.statusCode == 401) SyncState.NeedsAuth(msg) else SyncState.Error(msg)
        preferences.recordSyncResult(System.currentTimeMillis(), null, msg)
        _syncState.value = state
        state
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        val msg = e.message ?: "Sync failed"
        preferences.recordSyncResult(System.currentTimeMillis(), null, msg)
        val state = SyncState.Error(msg)
        _syncState.value = state
        state
      }
    }

  suspend fun syncSilently(): SyncState {
    val accountEmail = preferences.getCurrent().googleAccountEmail
    return when (val auth = authManager.authorizeSilently(accountEmail)) {
      is AuthOutcome.Authorized -> syncWithToken(auth.accessToken)
      is AuthOutcome.NeedsResolution -> {
        val msg = "Reconnect Google Drive in Settings"
        preferences.recordSyncResult(System.currentTimeMillis(), null, msg)
        SyncState.NeedsAuth(msg).also { _syncState.value = it }
      }
      is AuthOutcome.Error -> {
        SyncState.Error(auth.message).also { _syncState.value = it }
      }
    }
  }

  private suspend fun executeWithAuthRetry(
    initialToken: String,
    block: suspend (String) -> SyncState,
  ): SyncState {
    return try {
      block(initialToken)
    } catch (e: DriveApiException) {
      if (e.statusCode == 401) {
        authManager.invalidateToken(initialToken)
        val accountEmail = preferences.getCurrent().googleAccountEmail
        when (val refreshed = authManager.authorizeSilently(accountEmail)) {
          is AuthOutcome.Authorized -> block(refreshed.accessToken)
          else -> throw e
        }
      } else {
        throw e
      }
    }
  }

  private suspend fun performTwoWaySync(token: String, folderId: String): SyncState {
    _syncState.value = SyncState.Syncing("Checking Drive folder…")
    val folderMeta = driveClient.getFileMetadata(token, folderId)
    if (folderMeta == null || folderMeta.trashed || !folderMeta.isFolder) {
      val msg = "Selected Google Drive folder was moved or deleted. Pick a folder in Settings."
      preferences.recordSyncResult(System.currentTimeMillis(), null, msg)
      val err = SyncState.Error(msg)
      _syncState.value = err
      return err
    }

    _syncState.value = SyncState.Syncing("Listing Drive files…")
    val remoteFiles = driveClient.listFolderFiles(token, folderId)
    val remoteManifestFile = remoteFiles.firstOrNull { it.name == GoogleDriveApiClient.MANIFEST_FILE_NAME }
    val remoteManifest =
      if (remoteManifestFile != null) {
        runCatching {
          val text = driveClient.downloadTextFile(token, remoteManifestFile.id)
          json.decodeFromString<DriveManifest>(text)
        }.getOrDefault(DriveManifest())
      } else {
        DriveManifest()
      }

    val manifestByDriveId = remoteManifest.entries.associateBy { it.driveFileId }
    val deletedDriveIds = remoteManifest.deletedDriveIds.toMutableSet()

    val supportedRemoteDocs =
      remoteFiles.filter {
        !it.isFolder &&
          it.name != GoogleDriveApiClient.MANIFEST_FILE_NAME &&
          DocumentNameHelper.isSupportedMimeType(it.mimeType)
      }

    var downloadedCount = 0
    var uploadedCount = 0
    var deletedCount = 0
    var manifestDirty = false

    val allLocalBefore = repository.getAllDocumentsIncludingDeleted()
    val localByDriveId = allLocalBefore.filter { it.driveFileId != null }.associateBy { it.driveFileId!! }

    // 1) Push local deletions to Drive first so we don't re-download them
    for (localDoc in allLocalBefore.filter { it.isDeletedLocally }) {
      val remoteId = localDoc.driveFileId
      if (remoteId != null) {
        _syncState.value = SyncState.Syncing("Removing ${localDoc.title} from Drive…")
        driveClient.trashFile(token, remoteId)
        deletedDriveIds += remoteId
        deletedCount++
        manifestDirty = true
      }
      repository.purgeDocumentCompletely(localDoc.id)
    }

    // 2) Pull new or updated files from Drive -> local offline storage
    val remoteDriveIdSet = supportedRemoteDocs.map { it.id }.toSet()
    for (remoteFile in supportedRemoteDocs) {
      val localMatch = localByDriveId[remoteFile.id]
      val remoteMeta = manifestByDriveId[remoteFile.id]
      val localFileExists =
        localMatch?.localPath != null && repository.fileStorage.resolveVaultFile(localMatch.localPath) != null

      val needsDownload =
        localMatch == null ||
          !localFileExists ||
          (localMatch.syncStatus == SyncStatus.SYNCED &&
            remoteFile.md5Checksum != null &&
            remoteFile.md5Checksum != localMatch.driveMd5)

      if (needsDownload) {
        _syncState.value = SyncState.Syncing("Downloading ${remoteFile.name}…")
        val docId = localMatch?.id ?: remoteMeta?.docId ?: UUID.randomUUID().toString()
        val stored =
          driveClient.downloadFile(token, remoteFile.id) { stream ->
            repository.fileStorage.saveDownloadedStreamAtomically(
              docId = docId,
              mimeType = remoteFile.mimeType,
              fileName = remoteFile.name,
              inputStream = stream,
            )
          }
        val rawTitle =
          remoteMeta?.title?.takeIf { it.isNotBlank() }
            ?: localMatch?.title
            ?: DocumentNameHelper.smartTitleFromFileName(remoteFile.name)
        val classified =
          DocumentClassifier.classify(
            title = rawTitle,
            fileName = remoteFile.name,
            extractedText = stored.extractedText,
            notes = remoteMeta?.notes ?: localMatch?.notes.orEmpty(),
          )
        val title =
          if (remoteMeta == null && localMatch == null && classified.suggestedTitle != null) {
            classified.suggestedTitle
          } else {
            rawTitle
          }
        val category =
          remoteMeta?.category?.let { DocCategory.fromStorage(it) }?.takeIf { it != DocCategory.OTHER }
            ?: localMatch?.category?.takeIf { it != DocCategory.OTHER }
            ?: classified.category
        val tags =
          when {
            remoteMeta != null && remoteMeta.tags.isNotEmpty() -> remoteMeta.tags
            localMatch != null && localMatch.tags.isNotEmpty() -> localMatch.tags.map { it.name }
            else -> classified.suggestedTags
          }
        repository.upsertSyncedRemoteDocument(
          docId = docId,
          title = title,
          fileName = remoteFile.name,
          mimeType = remoteFile.mimeType,
          category = category,
          stored = stored,
          driveFileId = remoteFile.id,
          driveMd5 = remoteFile.md5Checksum,
          driveModifiedTimeMs = remoteFile.modifiedTimeMs,
          tagNames = tags,
          docNumber = remoteMeta?.docNumber ?: localMatch?.docNumber ?: classified.extractedDocNumber,
          notes = remoteMeta?.notes ?: localMatch?.notes.orEmpty(),
          isFavorite = remoteMeta?.isFavorite ?: localMatch?.isFavorite ?: false,
          isSensitive = remoteMeta?.isSensitive ?: localMatch?.isSensitive ?: classified.isLikelySensitive,
          updatedAtMs =
            maxOf(
              remoteMeta?.updatedAtMs ?: 0L,
              remoteFile.modifiedTimeMs ?: System.currentTimeMillis(),
            ),
        )
        downloadedCount++
      } else if (remoteMeta != null && localMatch.syncStatus == SyncStatus.SYNCED) {
        // Sync metadata changes from another device if remote manifest is newer
        if (remoteMeta.updatedAtMs > localMatch.updatedAtMs) {
          repository.applyRemoteMetadataUpdate(
            docId = localMatch.id,
            title = remoteMeta.title,
            category = DocCategory.fromStorage(remoteMeta.category),
            tagNames = remoteMeta.tags,
            docNumber = remoteMeta.docNumber,
            notes = remoteMeta.notes,
            isFavorite = remoteMeta.isFavorite,
            isSensitive = remoteMeta.isSensitive,
            updatedAtMs = remoteMeta.updatedAtMs,
          )
        }
      }
    }

    // 3) Remove local synced docs that were trashed/deleted remotely on Drive
    val refreshedAfterPull = repository.getAllDocumentsIncludingDeleted().filter { !it.isDeletedLocally }
    for (localDoc in refreshedAfterPull) {
      val remoteId = localDoc.driveFileId ?: continue
      if (localDoc.syncStatus == SyncStatus.SYNCED && remoteId !in remoteDriveIdSet) {
        repository.purgeDocumentCompletely(localDoc.id)
        deletedCount++
      }
    }

    // 4) Push metadata-only changes & new/edited local docs -> Google Drive
    val remoteById = supportedRemoteDocs.associateBy { it.id }
    val docsNeedingMetadataSync =
      repository.getAllDocumentsIncludingDeleted().filter {
        !it.isDeletedLocally &&
          it.driveFileId != null &&
          it.syncStatus == SyncStatus.PENDING_METADATA
      }
    for (localDoc in docsNeedingMetadataSync) {
      val remoteFile = remoteById[localDoc.driveFileId]
      if (remoteFile == null || remoteFile.trashed) {
        // Remote file was removed from this Drive folder; keep local copy and upload cleanly below
        repository.detachDocDriveLink(localDoc.id)
        continue
      }
      val updatedMeta =
        if (remoteFile.name != localDoc.fileName) {
          _syncState.value = SyncState.Syncing("Updating ${localDoc.title} on Drive…")
          driveClient.renameFile(token, localDoc.driveFileId!!, localDoc.fileName)
        } else {
          remoteFile
        }
      repository.markUploadedToDrive(
        docId = localDoc.id,
        driveFileId = localDoc.driveFileId!!,
        driveMd5 = updatedMeta.md5Checksum ?: localDoc.driveMd5,
        driveModifiedTimeMs = updatedMeta.modifiedTimeMs ?: localDoc.driveModifiedTimeMs,
      )
      manifestDirty = true
    }

    val docsToPush =
      repository.getAllDocumentsIncludingDeleted().filter {
        !it.isDeletedLocally &&
          (it.driveFileId == null ||
            it.syncStatus == SyncStatus.PENDING_UPLOAD ||
            it.syncStatus == SyncStatus.LOCAL_ONLY ||
            (it.syncStatus == SyncStatus.ERROR && !it.localPath.isNullOrBlank()))
      }

    for (localDoc in docsToPush) {
      val localFile = repository.fileStorage.openDecryptedSessionFile(localDoc.localPath, localDoc.id)
      if (localFile == null) {
        repository.markSyncError(localDoc.id, "Local file missing")
        continue
      }
      _syncState.value = SyncState.Syncing("Uploading ${localDoc.title}…")
      val uploaded =
        try {
          if (localDoc.driveFileId == null) {
            driveClient.uploadNewFileMultipart(
              accessToken = token,
              folderId = folderId,
              fileName = localDoc.fileName,
              mimeType = localDoc.mimeType,
              file = localFile,
            )
          } else {
            try {
              driveClient.updateFileMultipart(
                accessToken = token,
                fileId = localDoc.driveFileId,
                fileName = localDoc.fileName,
                mimeType = localDoc.mimeType,
                file = localFile,
              )
            } catch (e: DriveApiException) {
              if (e.statusCode == 404) {
                driveClient.uploadNewFileMultipart(
                  accessToken = token,
                  folderId = folderId,
                  fileName = localDoc.fileName,
                  mimeType = localDoc.mimeType,
                  file = localFile,
                )
              } else {
                throw e
              }
            }
          }
        } finally {
          localFile.delete()
        }
      repository.markUploadedToDrive(
        docId = localDoc.id,
        driveFileId = uploaded.id,
        driveMd5 = uploaded.md5Checksum,
        driveModifiedTimeMs = uploaded.modifiedTimeMs,
      )
      uploadedCount++
      manifestDirty = true
    }

    // 5) Write updated manifest so tags, titles, favorites & IDs persist on Drive
    val finalDocs = repository.getAllDocumentsIncludingDeleted().filter { !it.isDeletedLocally && it.driveFileId != null }
    val newEntries =
      finalDocs.map { doc ->
        DriveManifestEntry(
          docId = doc.id,
          driveFileId = doc.driveFileId!!,
          title = doc.title,
          fileName = doc.fileName,
          mimeType = doc.mimeType,
          category = doc.category.name,
          docNumber = doc.docNumber,
          notes = doc.notes,
          isFavorite = doc.isFavorite,
          isSensitive = doc.isSensitive,
          tags = doc.tags.map { it.name },
          updatedAtMs = doc.updatedAtMs,
        )
      }

    if (manifestDirty || remoteManifestFile == null || newEntries != remoteManifest.entries) {
      _syncState.value = SyncState.Syncing("Saving document tags index…")
      val updatedManifest =
        DriveManifest(
          version = 1,
          updatedAtMs = System.currentTimeMillis(),
          entries = newEntries,
          deletedDriveIds = deletedDriveIds.toList().takeLast(200),
        )
      driveClient.upsertTextFile(
        accessToken = token,
        folderId = folderId,
        existingFileId = remoteManifestFile?.id,
        fileName = GoogleDriveApiClient.MANIFEST_FILE_NAME,
        content = json.encodeToString(updatedManifest),
      )
    }

    val summary =
      buildList {
        if (downloadedCount > 0) add("$downloadedCount downloaded")
        if (uploadedCount > 0) add("$uploadedCount uploaded")
        if (deletedCount > 0) add("$deletedCount removed")
      }.joinToString(", ").ifBlank { "Everything up to date (${finalDocs.size} offline)" }

    preferences.recordSyncResult(System.currentTimeMillis(), summary, null)
    val result = SyncState.Success(summary)
    _syncState.value = result
    return result
  }
}
