package com.docvault.app.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.docvault.app.security.VaultCryptoManager
import java.io.File
import java.util.UUID

class DocumentRepository(
  private val dbHelper: VaultDatabaseHelper,
  val fileStorage: LocalFileStorage,
  private val crypto: VaultCryptoManager,
) {
  private val dbMutex = Mutex()

  private val _documents = MutableStateFlow<List<DocumentItem>>(emptyList())
  val documents: StateFlow<List<DocumentItem>> = _documents.asStateFlow()

  private val _tags = MutableStateFlow<List<TagItem>>(emptyList())
  val tags: StateFlow<List<TagItem>> = _tags.asStateFlow()

  suspend fun refresh() {
    val snapshot =
      dbMutex.withLock {
        withContext(Dispatchers.IO) {
          val (docs, allTags) = loadSnapshotLocked()
          _tags.value = allTags
          _documents.value = docs
          docs
        }
      }

    // Backfill missing thumbnails or smart categorization/text for existing docs
    var updatedAny = false
    for (doc in snapshot) {
      if (doc.localPath == null) continue
      val missingThumb =
        doc.thumbnailPath == null || fileStorage.resolveVaultFile(doc.thumbnailPath) == null
      val needsBackfillClassify = doc.category == DocCategory.OTHER && doc.extractedText.isBlank()

      if (!missingThumb && !needsBackfillClassify) continue

      val newThumb =
        if (missingThumb) fileStorage.ensureThumbnail(doc.id, doc.localPath, doc.mimeType)
        else doc.thumbnailPath

      val extractedText =
        if (needsBackfillClassify) fileStorage.extractSearchableText(doc.localPath, doc.mimeType)
        else doc.extractedText

      val classified =
        if (needsBackfillClassify) {
          DocumentClassifier.classify(
            title = doc.title,
            fileName = doc.fileName,
            extractedText = extractedText,
            notes = doc.notes,
          )
        } else {
          null
        }

      val resolvedSuggestedTagIds =
        if (classified != null && doc.tags.isEmpty() && classified.suggestedTags.isNotEmpty()) {
          resolveOrCreateTagIds(classified.suggestedTags)
        } else {
          emptyList()
        }

      dbMutex.withLock {
        withContext(Dispatchers.IO) {
          val db = dbHelper.writableDatabase
          db.beginTransaction()
          try {
            val cv = ContentValues()
            if (newThumb != null && newThumb != doc.thumbnailPath) {
              cv.put("thumbnail_path", newThumb)
            }
            if (extractedText.isNotBlank() && extractedText != doc.extractedText) {
              cv.put("extracted_text", crypto.encryptString(extractedText))
            }
            if (classified != null && classified.category != DocCategory.OTHER) {
              cv.put("category", classified.category.name)
            }
            if (doc.docNumber.isNullOrBlank() && classified?.extractedDocNumber != null) {
              cv.put("doc_number", crypto.encryptString(classified.extractedDocNumber))
            }
            if (!doc.isSensitive && classified?.isLikelySensitive == true) {
              cv.put("is_sensitive", 1)
            }
            if (cv.size() > 0) {
              db.update("documents", cv, "id = ?", arrayOf(doc.id))
              updatedAny = true
            }
            if (resolvedSuggestedTagIds.isNotEmpty()) {
              replaceDocumentTagsLocked(db, doc.id, resolvedSuggestedTagIds)
              updatedAny = true
            }
            db.setTransactionSuccessful()
          } finally {
            db.endTransaction()
          }
        }
      }
    }
    if (updatedAny) {
      dbMutex.withLock {
        withContext(Dispatchers.IO) {
          val (docs, allTags) = loadSnapshotLocked()
          _tags.value = allTags
          _documents.value = docs
        }
      }
    }
  }

  suspend fun reclassifyAllDocuments(
    overwriteExistingTags: Boolean = true,
    forceReOcr: Boolean = false,
  ): Int {
    val snapshot =
      dbMutex.withLock {
        withContext(Dispatchers.IO) {
          val (docs, allTags) = loadSnapshotLocked()
          _tags.value = allTags
          _documents.value = docs
          docs
        }
      }
    var updatedCount = 0
    for (doc in snapshot) {
      val text =
        if ((forceReOcr || doc.extractedText.isBlank()) && doc.localPath != null) {
          fileStorage.extractSearchableText(doc.localPath, doc.mimeType).ifBlank { doc.extractedText }
        } else {
          doc.extractedText
        }
      val classified =
        DocumentClassifier.classify(
          title = doc.title,
          fileName = doc.fileName,
          extractedText = text,
          notes = doc.notes,
        )
      val newTagIds =
        if (overwriteExistingTags || doc.tags.isEmpty()) {
          resolveOrCreateTagIds(classified.suggestedTags)
        } else {
          doc.tags.map { it.id }
        }
      dbMutex.withLock {
        withContext(Dispatchers.IO) {
          val db = dbHelper.writableDatabase
          db.beginTransaction()
          try {
            val cv =
              ContentValues().apply {
                if (overwriteExistingTags || doc.category == DocCategory.OTHER) {
                  put("category", classified.category.name)
                }
                if (text.isNotBlank()) put("extracted_text", crypto.encryptString(text))
                if (doc.docNumber.isNullOrBlank() && !classified.extractedDocNumber.isNullOrBlank()) {
                  put("doc_number", crypto.encryptString(classified.extractedDocNumber))
                }
                if (classified.isLikelySensitive) {
                  put("is_sensitive", 1)
                }
              }
            if (cv.size() > 0) {
              db.update("documents", cv, "id = ?", arrayOf(doc.id))
            }
            if (overwriteExistingTags || doc.tags.isEmpty()) {
              replaceDocumentTagsLocked(db, doc.id, newTagIds)
            }
            db.setTransactionSuccessful()
          } finally {
            db.endTransaction()
          }
        }
      }
      updatedCount++
    }
    if (updatedCount > 0) {
      dbMutex.withLock {
        withContext(Dispatchers.IO) {
          val (docs, allTags) = loadSnapshotLocked()
          _tags.value = allTags
          _documents.value = docs
        }
      }
    }
    return updatedCount
  }

  suspend fun getDocumentById(id: String): DocumentItem? {
    return _documents.value.firstOrNull { it.id == id }
      ?: dbMutex.withLock { loadSingleDocumentLocked(id) }
  }

  suspend fun importFromUri(
    uri: Uri,
    customTitle: String? = null,
    tagIds: List<String> = emptyList(),
    category: DocCategory? = null,
    docNumber: String? = null,
    notes: String = "",
    isFavorite: Boolean = false,
    isSensitive: Boolean? = null,
  ): DocumentItem {
    val docId = UUID.randomUUID().toString()
    val stored = fileStorage.importFromUri(docId, uri)
    val now = System.currentTimeMillis()
    val rawTitle =
      customTitle?.trim()?.takeIf { it.isNotBlank() }
        ?: DocumentNameHelper.smartTitleFromFileName(stored.originalDisplayName)
    val classified =
      DocumentClassifier.classify(
        title = rawTitle,
        fileName = stored.originalDisplayName,
        extractedText = stored.extractedText,
        notes = notes,
      )
    val isDefaultTitle =
      customTitle.isNullOrBlank() ||
        customTitle.trim().equals("Scanned Document", ignoreCase = true)
    val title =
      if (isDefaultTitle && classified.suggestedTitle != null) classified.suggestedTitle
      else rawTitle
    val resolvedTagIds =
      if (tagIds.isNotEmpty()) tagIds
      else resolveOrCreateTagIds(classified.suggestedTags)

    val item =
      DocumentItem(
        id = docId,
        title = title,
        fileName = DocumentNameHelper.sanitizeFileName(title, stored.mimeType),
        mimeType = stored.mimeType,
        category = category ?: classified.category,
        extractedText = stored.extractedText,
        localPath = stored.relativePath,
        thumbnailPath = stored.thumbnailRelativePath,
        fileSizeBytes = stored.fileSizeBytes,
        sha256 = stored.sha256,
        docNumber = docNumber?.trim()?.takeIf { it.isNotBlank() } ?: classified.extractedDocNumber,
        notes = notes.trim(),
        isFavorite = isFavorite,
        isSensitive = isSensitive ?: classified.isLikelySensitive,
        driveFileId = null,
        driveMd5 = null,
        driveModifiedTimeMs = null,
        syncStatus = SyncStatus.PENDING_UPLOAD,
        syncError = null,
        createdAtMs = now,
        updatedAtMs = now,
      )
    insertOrReplaceDocument(item, resolvedTagIds)
    return getDocumentById(docId) ?: item
  }

  suspend fun importCapturedPhoto(
    photoFile: File,
    title: String,
    tagIds: List<String>,
    category: DocCategory? = null,
    docNumber: String? = null,
    notes: String = "",
    isFavorite: Boolean = false,
    isSensitive: Boolean? = null,
  ): DocumentItem {
    return importGeneratedFile(
      sourceFile = photoFile,
      title = title.trim().ifBlank { "Scanned Document" },
      mimeType = "image/jpeg",
      category = category,
      tagIds = tagIds,
      docNumber = docNumber,
      notes = notes,
      isFavorite = isFavorite,
      isSensitive = isSensitive,
      deleteSource = true,
    )
  }

  suspend fun importPhoneFileOrUri(
    file: File?,
    contentUri: Uri?,
    displayName: String,
    mimeType: String,
  ): DocumentItem {
    if (file != null && file.exists() && file.canRead()) {
      val docId = UUID.randomUUID().toString()
      val stored = fileStorage.importFromFile(docId, file, mimeType, displayName)
      val now = System.currentTimeMillis()
      val rawTitle = DocumentNameHelper.smartTitleFromFileName(displayName)
      val classified =
        DocumentClassifier.classify(
          title = rawTitle,
          fileName = displayName,
          extractedText = stored.extractedText,
          notes = "",
        )
      val title = classified.suggestedTitle ?: rawTitle
      val resolvedTagIds = resolveOrCreateTagIds(classified.suggestedTags)
      val item =
        DocumentItem(
          id = docId,
          title = title,
          fileName = DocumentNameHelper.sanitizeFileName(title, stored.mimeType),
          mimeType = stored.mimeType,
          category = classified.category,
          extractedText = stored.extractedText,
          localPath = stored.relativePath,
          thumbnailPath = stored.thumbnailRelativePath,
          fileSizeBytes = stored.fileSizeBytes,
          sha256 = stored.sha256,
          docNumber = classified.extractedDocNumber,
          notes = "",
          isFavorite = false,
          isSensitive = classified.isLikelySensitive,
          driveFileId = null,
          driveMd5 = null,
          driveModifiedTimeMs = null,
          syncStatus = SyncStatus.PENDING_UPLOAD,
          syncError = null,
          createdAtMs = now,
          updatedAtMs = now,
        )
      insertOrReplaceDocument(item, resolvedTagIds)
      return getDocumentById(docId) ?: item
    }
    if (contentUri != null) {
      return importFromUri(contentUri)
    }
    error("Cannot read $displayName")
  }

  suspend fun importGeneratedFile(
    sourceFile: File,
    title: String,
    mimeType: String,
    category: DocCategory? = null,
    tagIds: List<String> = emptyList(),
    docNumber: String? = null,
    notes: String = "",
    isFavorite: Boolean = false,
    isSensitive: Boolean? = null,
    deleteSource: Boolean = false,
  ): DocumentItem {
    val docId = UUID.randomUUID().toString()
    val cleanTitle = title.trim().ifBlank { "Document" }
    val sanitizedName = DocumentNameHelper.sanitizeFileName(cleanTitle, mimeType)
    val stored = fileStorage.importFromFile(docId, sourceFile, mimeType, sanitizedName)
    if (deleteSource) sourceFile.delete()
    val now = System.currentTimeMillis()
    val classified =
      DocumentClassifier.classify(
        title = cleanTitle,
        fileName = sanitizedName,
        extractedText = stored.extractedText,
        notes = notes,
      )
    val finalTitle =
      if (classified.suggestedTitle != null && cleanTitle.startsWith("Scanned", ignoreCase = true)) {
        classified.suggestedTitle
      } else {
        cleanTitle
      }
    val resolvedTagIds = if (tagIds.isNotEmpty()) tagIds else resolveOrCreateTagIds(classified.suggestedTags)

    val item =
      DocumentItem(
        id = docId,
        title = finalTitle,
        fileName = DocumentNameHelper.sanitizeFileName(finalTitle, stored.mimeType),
        mimeType = stored.mimeType,
        category = category ?: classified.category,
        extractedText = stored.extractedText,
        localPath = stored.relativePath,
        thumbnailPath = stored.thumbnailRelativePath,
        fileSizeBytes = stored.fileSizeBytes,
        sha256 = stored.sha256,
        docNumber = docNumber?.trim()?.takeIf { it.isNotBlank() } ?: classified.extractedDocNumber,
        notes = notes.trim(),
        isFavorite = isFavorite,
        isSensitive = isSensitive ?: classified.isLikelySensitive,
        driveFileId = null,
        driveMd5 = null,
        driveModifiedTimeMs = null,
        syncStatus = SyncStatus.PENDING_UPLOAD,
        syncError = null,
        createdAtMs = now,
        updatedAtMs = now,
      )
    insertOrReplaceDocument(item, resolvedTagIds)
    return getDocumentById(docId) ?: item
  }

  suspend fun replaceDocumentFile(
    docId: String,
    newSourceFile: File,
    newMimeType: String,
    deleteSource: Boolean = true,
  ): DocumentItem? {
    val existing = getDocumentById(docId) ?: return null
    val newFileName = DocumentNameHelper.sanitizeFileName(existing.title, newMimeType)
    val stored = fileStorage.importFromFile(docId, newSourceFile, newMimeType, newFileName)
    if (deleteSource) newSourceFile.delete()
    if (existing.localPath != null && existing.localPath != stored.relativePath) {
      fileStorage.deleteFilesForDocument(existing.localPath, null)
    }
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val cv =
          ContentValues().apply {
            put("file_name", newFileName)
            put("mime_type", newMimeType)
            put("local_path", stored.relativePath)
            put("thumbnail_path", stored.thumbnailRelativePath)
            put("file_size_bytes", stored.fileSizeBytes)
            put("sha256", stored.sha256)
            if (stored.extractedText.isNotBlank()) put("extracted_text", crypto.encryptString(stored.extractedText))
            put("updated_at_ms", System.currentTimeMillis())
            if (existing.driveFileId != null) {
              put("sync_status", SyncStatus.PENDING_UPLOAD.name)
            }
          }
        dbHelper.writableDatabase.update("documents", cv, "id = ?", arrayOf(docId))
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
    return getDocumentById(docId)
  }

  suspend fun updateDocumentMetadata(
    docId: String,
    title: String,
    category: DocCategory,
    tagIds: List<String>,
    docNumber: String?,
    notes: String,
    isFavorite: Boolean,
    isSensitive: Boolean,
  ) {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
          val existing = loadSingleDocumentLocked(docId) ?: return@withContext
          val now = System.currentTimeMillis()
          val cleanTitle = title.trim().ifBlank { existing.title }
          val newFileName = DocumentNameHelper.sanitizeFileName(cleanTitle, existing.mimeType)
          val values =
            ContentValues().apply {
              put("title", cleanTitle)
              put("file_name", newFileName)
              put("category", category.name)
              put("doc_number", docNumber?.trim()?.takeIf { it.isNotBlank() }?.let { crypto.encryptString(it) })
              put("notes", crypto.encryptString(notes.trim()))
              put("is_favorite", if (isFavorite) 1 else 0)
              put("is_sensitive", if (isSensitive) 1 else 0)
              put("updated_at_ms", now)
              if (existing.driveFileId != null &&
                (existing.syncStatus == SyncStatus.SYNCED || existing.syncStatus == SyncStatus.ERROR)
              ) {
                put("sync_status", SyncStatus.PENDING_METADATA.name)
                putNull("sync_error")
              }
            }
          db.update("documents", values, "id = ?", arrayOf(docId))
          replaceDocumentTagsLocked(db, docId, tagIds)
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun toggleFavorite(docId: String) {
    val doc = getDocumentById(docId) ?: return
    updateDocumentMetadata(
      docId = doc.id,
      title = doc.title,
      category = doc.category,
      tagIds = doc.tags.map { it.id },
      docNumber = doc.docNumber,
      notes = doc.notes,
      isFavorite = !doc.isFavorite,
      isSensitive = doc.isSensitive,
    )
  }

  suspend fun addTagToDocuments(docIds: List<String>, tagId: String) {
    if (docIds.isEmpty()) return
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
          for (docId in docIds) {
            val cv =
              ContentValues().apply {
                put("document_id", docId)
                put("tag_id", tagId)
              }
            db.insertWithOnConflict("document_tags", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            val existingDoc = loadSingleDocumentLocked(docId)
            val docUpdate =
              ContentValues().apply {
                put("updated_at_ms", now)
                if (existingDoc?.driveFileId != null && existingDoc.syncStatus == SyncStatus.SYNCED) {
                  put("sync_status", SyncStatus.PENDING_METADATA.name)
                }
              }
            db.update("documents", docUpdate, "id = ?", arrayOf(docId))
          }
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun createOrGetTag(name: String): TagItem {
    val trimmed = name.trim()
    require(trimmed.isNotBlank()) { "Tag name cannot be blank" }
    return dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val existing = findTagByNameLocked(db, trimmed)
        if (existing != null) return@withContext existing

        val newTag =
          TagItem(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            colorHex = DocumentNameHelper.colorForTagName(trimmed),
            isPreset = false,
          )
        val cv =
          ContentValues().apply {
            put("id", newTag.id)
            put("name", newTag.name)
            put("color_hex", newTag.colorHex)
            put("is_preset", 0)
          }
        db.insertWithOnConflict("tags", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
        allTags.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: newTag
      }
    }
  }

  suspend fun deleteTag(tagId: String) {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        dbHelper.writableDatabase.delete("tags", "id = ? AND is_preset = 0", arrayOf(tagId))
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun softDeleteDocuments(docIds: List<String>) {
    if (docIds.isEmpty()) return
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val now = System.currentTimeMillis()
        for (docId in docIds) {
          val doc = loadSingleDocumentLocked(docId) ?: continue
          if (doc.driveFileId == null) {
            // Never uploaded to Drive -> delete completely
            db.delete("documents", "id = ?", arrayOf(docId))
            fileStorage.deleteFilesForDocument(doc.localPath, doc.thumbnailPath)
          } else {
            // Mark deleted locally so next sync trashes it on Drive
            val cv =
              ContentValues().apply {
                put("is_deleted_locally", 1)
                put("updated_at_ms", now)
              }
            db.update("documents", cv, "id = ?", arrayOf(docId))
            fileStorage.deleteFilesForDocument(doc.localPath, doc.thumbnailPath)
          }
        }
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun upsertSyncedRemoteDocument(
    docId: String,
    title: String,
    fileName: String,
    mimeType: String,
    category: DocCategory,
    stored: StoredFileResult,
    driveFileId: String,
    driveMd5: String?,
    driveModifiedTimeMs: Long?,
    tagNames: List<String>,
    docNumber: String?,
    notes: String,
    isFavorite: Boolean,
    isSensitive: Boolean,
    updatedAtMs: Long,
  ) {
    val resolvedTagIds = resolveOrCreateTagIds(tagNames)
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
          val existing = loadSingleDocumentLocked(docId)
          val cv =
            ContentValues().apply {
              put("id", docId)
              put("title", title)
              put("file_name", fileName)
              put("mime_type", mimeType)
              put("category", category.name)
              put("extracted_text", crypto.encryptString(stored.extractedText))
              put("local_path", stored.relativePath)
              put("thumbnail_path", stored.thumbnailRelativePath)
              put("file_size_bytes", stored.fileSizeBytes)
              put("sha256", stored.sha256)
              put("doc_number", docNumber?.let { crypto.encryptString(it) })
              put("notes", crypto.encryptString(notes))
              put("is_favorite", if (isFavorite) 1 else 0)
              put("is_sensitive", if (isSensitive) 1 else 0)
              put("drive_file_id", driveFileId)
              put("drive_md5", driveMd5)
              if (driveModifiedTimeMs != null) put("drive_modified_time_ms", driveModifiedTimeMs) else putNull("drive_modified_time_ms")
              put("sync_status", SyncStatus.SYNCED.name)
              putNull("sync_error")
              put("is_deleted_locally", 0)
              put("created_at_ms", existing?.createdAtMs ?: updatedAtMs)
              put("updated_at_ms", updatedAtMs)
            }
          db.insertWithOnConflict("documents", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
          replaceDocumentTagsLocked(db, docId, resolvedTagIds)
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun applyRemoteMetadataUpdate(
    docId: String,
    title: String,
    category: DocCategory,
    tagNames: List<String>,
    docNumber: String?,
    notes: String,
    isFavorite: Boolean,
    isSensitive: Boolean,
    updatedAtMs: Long,
  ) {
    val resolvedTagIds = resolveOrCreateTagIds(tagNames)
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
          val cv =
            ContentValues().apply {
              put("title", title)
              put("category", category.name)
              put("doc_number", docNumber?.let { crypto.encryptString(it) })
              put("notes", crypto.encryptString(notes))
              put("is_favorite", if (isFavorite) 1 else 0)
              put("is_sensitive", if (isSensitive) 1 else 0)
              put("updated_at_ms", updatedAtMs)
            }
          db.update("documents", cv, "id = ?", arrayOf(docId))
          replaceDocumentTagsLocked(db, docId, resolvedTagIds)
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun markUploadedToDrive(
    docId: String,
    driveFileId: String,
    driveMd5: String?,
    driveModifiedTimeMs: Long?,
  ) {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val cv =
          ContentValues().apply {
            put("drive_file_id", driveFileId)
            put("drive_md5", driveMd5)
            if (driveModifiedTimeMs != null) put("drive_modified_time_ms", driveModifiedTimeMs)
            put("sync_status", SyncStatus.SYNCED.name)
            putNull("sync_error")
          }
        dbHelper.writableDatabase.update("documents", cv, "id = ?", arrayOf(docId))
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun markSyncError(docId: String, message: String) {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val cv =
          ContentValues().apply {
            put("sync_status", SyncStatus.ERROR.name)
            put("sync_error", message)
          }
        dbHelper.writableDatabase.update("documents", cv, "id = ?", arrayOf(docId))
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun detachDocDriveLink(docId: String) {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val cv =
          ContentValues().apply {
            putNull("drive_file_id")
            putNull("drive_md5")
            putNull("drive_modified_time_ms")
            put("sync_status", SyncStatus.LOCAL_ONLY.name)
            putNull("sync_error")
          }
        dbHelper.writableDatabase.update("documents", cv, "id = ?", arrayOf(docId))
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun detachDriveLinksForFolderSwitch() {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val cv =
          ContentValues().apply {
            putNull("drive_file_id")
            putNull("drive_md5")
            putNull("drive_modified_time_ms")
            put("sync_status", SyncStatus.LOCAL_ONLY.name)
            putNull("sync_error")
          }
        dbHelper.writableDatabase.update("documents", cv, "is_deleted_locally = 0 AND drive_file_id IS NOT NULL", null)
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun purgeDocumentCompletely(docId: String) {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val doc = loadSingleDocumentLocked(docId)
        dbHelper.writableDatabase.delete("documents", "id = ?", arrayOf(docId))
        if (doc != null) {
          fileStorage.deleteFilesForDocument(doc.localPath, doc.thumbnailPath)
        }
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun getAllDocumentsIncludingDeleted(): List<DocumentItem> {
    return dbMutex.withLock {
      withContext(Dispatchers.IO) {
        loadAllDocumentsLocked(includeDeleted = true)
      }
    }
  }

  suspend fun resolveOrCreateTagIds(names: List<String>): List<String> {
    val ids = mutableListOf<String>()
    for (name in names.distinct()) {
      if (name.isBlank()) continue
      ids += createOrGetTag(name).id
    }
    return ids
  }

  private suspend fun insertOrReplaceDocument(item: DocumentItem, tagIds: List<String>) {
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
          val cv =
            ContentValues().apply {
              put("id", item.id)
              put("title", item.title)
              put("file_name", item.fileName)
              put("mime_type", item.mimeType)
              put("category", item.category.name)
              put("extracted_text", crypto.encryptString(item.extractedText))
              put("local_path", item.localPath)
              put("thumbnail_path", item.thumbnailPath)
              put("file_size_bytes", item.fileSizeBytes)
              put("sha256", item.sha256)
              put("doc_number", item.docNumber?.let { crypto.encryptString(it) })
              put("notes", crypto.encryptString(item.notes))
              put("is_favorite", if (item.isFavorite) 1 else 0)
              put("is_sensitive", if (item.isSensitive) 1 else 0)
              put("drive_file_id", item.driveFileId)
              put("drive_md5", item.driveMd5)
              if (item.driveModifiedTimeMs != null) put("drive_modified_time_ms", item.driveModifiedTimeMs)
              put("sync_status", item.syncStatus.name)
              put("sync_error", item.syncError)
              put("is_deleted_locally", if (item.isDeletedLocally) 1 else 0)
              put("created_at_ms", item.createdAtMs)
              put("updated_at_ms", item.updatedAtMs)
            }
          db.insertWithOnConflict("documents", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
          replaceDocumentTagsLocked(db, item.id, tagIds)
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
        val (docs, allTags) = loadSnapshotLocked()
        _tags.value = allTags
        _documents.value = docs
      }
    }
  }

  suspend fun encryptLegacyPlaintextDatabaseRows(): Int =
    dbMutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        var migrated = 0
        db.beginTransaction()
        try {
          db.rawQuery("SELECT id, extracted_text, doc_number, notes FROM documents", null).use { c ->
            while (c.moveToNext()) {
              val id = c.getString(0)
              val extractedText = c.getString(1)
              val docNumber = c.getString(2)
              val notes = c.getString(3)
              val cv = ContentValues()
              var dirty = false
              if (!extractedText.isNullOrEmpty() && !crypto.isEncryptedString(extractedText)) {
                cv.put("extracted_text", crypto.encryptString(extractedText))
                dirty = true
              }
              if (!docNumber.isNullOrEmpty() && !crypto.isEncryptedString(docNumber)) {
                cv.put("doc_number", crypto.encryptString(docNumber))
                dirty = true
              }
              if (!notes.isNullOrEmpty() && !crypto.isEncryptedString(notes)) {
                cv.put("notes", crypto.encryptString(notes))
                dirty = true
              }
              if (dirty) {
                db.update("documents", cv, "id = ?", arrayOf(id))
                migrated++
              }
            }
          }
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
        migrated
      }
    }

  private fun replaceDocumentTagsLocked(db: SQLiteDatabase, docId: String, tagIds: List<String>) {
    db.delete("document_tags", "document_id = ?", arrayOf(docId))
    for (tagId in tagIds.distinct()) {
      val cv =
        ContentValues().apply {
          put("document_id", docId)
          put("tag_id", tagId)
        }
      db.insertWithOnConflict("document_tags", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }
  }

  private fun loadSnapshotLocked(): Pair<List<DocumentItem>, List<TagItem>> {
    val allTags = loadAllTagsLocked()
    val docs = loadAllDocumentsLocked(includeDeleted = false, cachedTags = allTags)
    return docs to allTags
  }

  private fun loadAllTagsLocked(): List<TagItem> {
    val db = dbHelper.readableDatabase
    val list = mutableListOf<TagItem>()
    db.rawQuery("SELECT id, name, color_hex, is_preset FROM tags ORDER BY is_preset DESC, name COLLATE NOCASE ASC", null)
      .use { c ->
        while (c.moveToNext()) {
          list +=
            TagItem(
              id = c.getString(0),
              name = c.getString(1),
              colorHex = c.getString(2),
              isPreset = c.getInt(3) == 1,
            )
        }
      }
    return list
  }

  private fun findTagByNameLocked(db: SQLiteDatabase, name: String): TagItem? {
    db.rawQuery("SELECT id, name, color_hex, is_preset FROM tags WHERE name = ? COLLATE NOCASE LIMIT 1", arrayOf(name))
      .use { c ->
        return if (c.moveToFirst()) {
          TagItem(
            id = c.getString(0),
            name = c.getString(1),
            colorHex = c.getString(2),
            isPreset = c.getInt(3) == 1,
          )
        } else {
          null
        }
      }
  }

  private fun loadAllDocumentsLocked(
    includeDeleted: Boolean,
    cachedTags: List<TagItem>? = null,
  ): List<DocumentItem> {
    val db = dbHelper.readableDatabase
    val tagsById = (cachedTags ?: loadAllTagsLocked()).associateBy { it.id }
    val docTagsMap = mutableMapOf<String, MutableList<TagItem>>()
    db.rawQuery("SELECT document_id, tag_id FROM document_tags", null).use { c ->
      while (c.moveToNext()) {
        val docId = c.getString(0)
        val tag = tagsById[c.getString(1)] ?: continue
        docTagsMap.getOrPut(docId) { mutableListOf() }.add(tag)
      }
    }

    val where = if (includeDeleted) "" else "WHERE is_deleted_locally = 0"
    val docs = mutableListOf<DocumentItem>()
    db.rawQuery(
      "SELECT * FROM documents $where ORDER BY is_favorite DESC, updated_at_ms DESC",
      null,
    ).use { c ->
      while (c.moveToNext()) {
        val id = c.getString(c.getColumnIndexOrThrow("id"))
        docs += cursorToDocument(c, docTagsMap[id].orEmpty())
      }
    }
    return docs
  }

  private fun loadSingleDocumentLocked(docId: String): DocumentItem? {
    val db = dbHelper.readableDatabase
    val tagsById = loadAllTagsLocked().associateBy { it.id }
    val docTags = mutableListOf<TagItem>()
    db.rawQuery("SELECT tag_id FROM document_tags WHERE document_id = ?", arrayOf(docId)).use { c ->
      while (c.moveToNext()) {
        tagsById[c.getString(0)]?.let { docTags += it }
      }
    }
    db.rawQuery("SELECT * FROM documents WHERE id = ? LIMIT 1", arrayOf(docId)).use { c ->
      return if (c.moveToFirst()) cursorToDocument(c, docTags) else null
    }
  }

  private fun cursorToDocument(c: Cursor, tags: List<TagItem>): DocumentItem {
    val syncStr = c.getString(c.getColumnIndexOrThrow("sync_status"))
    val syncStatus = runCatching { SyncStatus.valueOf(syncStr) }.getOrDefault(SyncStatus.LOCAL_ONLY)
    val modIdx = c.getColumnIndexOrThrow("drive_modified_time_ms")
    val catIdx = c.getColumnIndex("category")
    val textIdx = c.getColumnIndex("extracted_text")
    return DocumentItem(
      id = c.getString(c.getColumnIndexOrThrow("id")),
      title = c.getString(c.getColumnIndexOrThrow("title")),
      fileName = c.getString(c.getColumnIndexOrThrow("file_name")),
      mimeType = c.getString(c.getColumnIndexOrThrow("mime_type")),
      category = if (catIdx >= 0) DocCategory.fromStorage(c.getString(catIdx)) else DocCategory.OTHER,
      extractedText = if (textIdx >= 0) crypto.decryptString(c.getString(textIdx)).orEmpty() else "",
      localPath = c.getString(c.getColumnIndexOrThrow("local_path")),
      thumbnailPath = c.getString(c.getColumnIndexOrThrow("thumbnail_path")),
      fileSizeBytes = c.getLong(c.getColumnIndexOrThrow("file_size_bytes")),
      sha256 = c.getString(c.getColumnIndexOrThrow("sha256")),
      docNumber = crypto.decryptString(c.getString(c.getColumnIndexOrThrow("doc_number"))),
      notes = crypto.decryptString(c.getString(c.getColumnIndexOrThrow("notes"))).orEmpty(),
      isFavorite = c.getInt(c.getColumnIndexOrThrow("is_favorite")) == 1,
      isSensitive = c.getInt(c.getColumnIndexOrThrow("is_sensitive")) == 1,
      driveFileId = c.getString(c.getColumnIndexOrThrow("drive_file_id")),
      driveMd5 = c.getString(c.getColumnIndexOrThrow("drive_md5")),
      driveModifiedTimeMs = if (c.isNull(modIdx)) null else c.getLong(modIdx),
      syncStatus = syncStatus,
      syncError = c.getString(c.getColumnIndexOrThrow("sync_error")),
      isDeletedLocally = c.getInt(c.getColumnIndexOrThrow("is_deleted_locally")) == 1,
      createdAtMs = c.getLong(c.getColumnIndexOrThrow("created_at_ms")),
      updatedAtMs = c.getLong(c.getColumnIndexOrThrow("updated_at_ms")),
      tags = tags.sortedBy { it.name.lowercase() },
    )
  }
}
