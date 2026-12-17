package com.docvault.app.profile

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.VaultDatabaseHelper
import com.docvault.app.security.VaultCryptoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

class ProfileRepository(
  private val dbHelper: VaultDatabaseHelper,
  private val crypto: VaultCryptoManager,
) {
  private val mutex = Mutex()

  private val _fields = MutableStateFlow<List<ProfileFieldItem>>(emptyList())
  val fields: StateFlow<List<ProfileFieldItem>> = _fields.asStateFlow()

  suspend fun refresh() {
    mutex.withLock {
      _fields.value = withContext(Dispatchers.IO) { loadAllLocked() }
    }
  }

  suspend fun rebuildFromDocuments(documents: List<DocumentItem>) {
    val candidates = ProfileExtractor.extractFromDocuments(documents)
    mutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val existingByKey = loadAllLocked().associateBy { it.fieldKey }
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
          val candidateKeys = candidates.map { it.fieldKey }.toSet()
          // Remove stale auto-extracted fields whose source docs are gone (keep user-edited/custom fields)
          for (existing in existingByKey.values) {
            if (!existing.isUserEdited && existing.fieldKey !in candidateKeys) {
              db.delete("profile_fields", "id = ?", arrayOf(existing.id))
            }
          }

          for (c in candidates) {
            val existing = existingByKey[c.fieldKey]
            if (existing?.isUserEdited == true) continue
            val cv =
              ContentValues().apply {
                put("id", existing?.id ?: UUID.randomUUID().toString())
                put("field_key", c.fieldKey)
                put("label", c.label)
                put("value", crypto.encryptString(c.value))
                put("category", c.category.name)
                put("source_doc_id", c.sourceDocId)
                put("source_doc_title", c.sourceDocTitle)
                put("is_sensitive", if (c.isSensitive) 1 else 0)
                put("is_pinned", if (existing?.isPinned == true) 1 else 0)
                put("is_user_edited", 0)
                put("verification_status", c.verificationStatus.name)
                put("verification_detail", c.verificationDetail)
                put("updated_at_ms", now)
              }
            db.insertWithOnConflict("profile_fields", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
          }
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
        _fields.value = loadAllLocked()
      }
    }
  }

  suspend fun upsertCustomOrEditedField(
    existingId: String? = null,
    label: String,
    value: String,
    category: ProfileCategory,
    isSensitive: Boolean,
    isPinned: Boolean = false,
  ) {
    val cleanLabel = label.trim()
    val cleanValue = value.trim()
    if (cleanLabel.isBlank() || cleanValue.isBlank()) return
    mutex.withLock {
      withContext(Dispatchers.IO) {
        val existing = existingId?.let { id -> loadAllLocked().firstOrNull { it.id == id } }
        val key =
          existing?.fieldKey
            ?: "custom_${cleanLabel.lowercase().replace(Regex("[^a-z0-9]+"), "_")}_${System.currentTimeMillis()}"
        val cv =
          ContentValues().apply {
            put("id", existing?.id ?: UUID.randomUUID().toString())
            put("field_key", key)
            put("label", cleanLabel)
            put("value", crypto.encryptString(cleanValue))
            put("category", category.name)
            put("source_doc_id", existing?.sourceDocId)
            put("source_doc_title", existing?.sourceDocTitle)
            put("is_sensitive", if (isSensitive) 1 else 0)
            put("is_pinned", if (isPinned) 1 else 0)
            put("is_user_edited", 1)
            put("verification_status", ProfileVerificationStatus.USER_CONFIRMED.name)
            put("verification_detail", if (existing == null) "Added manually" else "Confirmed by you")
            put("updated_at_ms", System.currentTimeMillis())
          }
        dbHelper.writableDatabase.insertWithOnConflict("profile_fields", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        _fields.value = loadAllLocked()
      }
    }
  }

  suspend fun togglePinned(fieldId: String) {
    mutex.withLock {
      withContext(Dispatchers.IO) {
        val item = loadAllLocked().firstOrNull { it.id == fieldId } ?: return@withContext
        val cv = ContentValues().apply { put("is_pinned", if (item.isPinned) 0 else 1) }
        dbHelper.writableDatabase.update("profile_fields", cv, "id = ?", arrayOf(fieldId))
        _fields.value = loadAllLocked()
      }
    }
  }

  suspend fun deleteField(fieldId: String) {
    mutex.withLock {
      withContext(Dispatchers.IO) {
        dbHelper.writableDatabase.delete("profile_fields", "id = ?", arrayOf(fieldId))
        _fields.value = loadAllLocked()
      }
    }
  }

  suspend fun encryptLegacyRows(): Int =
    mutex.withLock {
      withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        var migrated = 0
        db.beginTransaction()
        try {
          db.rawQuery("SELECT id, value FROM profile_fields", null).use { c ->
            while (c.moveToNext()) {
              val id = c.getString(0)
              val rawVal = c.getString(1)
              if (!rawVal.isNullOrEmpty() && !crypto.isEncryptedString(rawVal)) {
                val cv = ContentValues().apply { put("value", crypto.encryptString(rawVal)) }
                db.update("profile_fields", cv, "id = ?", arrayOf(id))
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

  private fun loadAllLocked(): List<ProfileFieldItem> {
    val list = mutableListOf<ProfileFieldItem>()
    dbHelper.readableDatabase
      .rawQuery(
        "SELECT id, field_key, label, value, category, source_doc_id, source_doc_title, is_sensitive, is_pinned, is_user_edited, verification_status, verification_detail, updated_at_ms FROM profile_fields",
        null,
      )
      .use { c ->
        while (c.moveToNext()) {
          list +=
            ProfileFieldItem(
              id = c.getString(0),
              fieldKey = c.getString(1),
              label = c.getString(2),
              value = crypto.decryptString(c.getString(3)).orEmpty(),
              category = ProfileCategory.fromStorage(c.getString(4)),
              sourceDocId = c.getString(5),
              sourceDocTitle = c.getString(6),
              isSensitive = c.getInt(7) == 1,
              isPinned = c.getInt(8) == 1,
              isUserEdited = c.getInt(9) == 1,
              verificationStatus = ProfileVerificationStatus.fromStorage(c.getString(10)),
              verificationDetail = c.getString(11),
              updatedAtMs = c.getLong(12),
            )
        }
      }
    return list.sortedWith(
      compareByDescending<ProfileFieldItem> { it.isPinned }
        .thenBy { it.category.sortOrder }
        .thenBy { it.label.lowercase() },
    )
  }
}
