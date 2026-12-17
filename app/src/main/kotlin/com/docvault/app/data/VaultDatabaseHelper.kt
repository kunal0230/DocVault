package com.docvault.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

class VaultDatabaseHelper(context: Context) :
  SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

  override fun onConfigure(db: SQLiteDatabase) {
    super.onConfigure(db)
    db.setForeignKeyConstraintsEnabled(true)
    db.enableWriteAheadLogging()
  }

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE documents (
        id TEXT PRIMARY KEY,
        title TEXT NOT NULL,
        file_name TEXT NOT NULL,
        mime_type TEXT NOT NULL,
        category TEXT NOT NULL DEFAULT 'OTHER',
        extracted_text TEXT NOT NULL DEFAULT '',
        local_path TEXT,
        thumbnail_path TEXT,
        file_size_bytes INTEGER NOT NULL DEFAULT 0,
        sha256 TEXT,
        doc_number TEXT,
        notes TEXT NOT NULL DEFAULT '',
        is_favorite INTEGER NOT NULL DEFAULT 0,
        is_sensitive INTEGER NOT NULL DEFAULT 0,
        drive_file_id TEXT,
        drive_md5 TEXT,
        drive_modified_time_ms INTEGER,
        sync_status TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
        sync_error TEXT,
        is_deleted_locally INTEGER NOT NULL DEFAULT 0,
        created_at_ms INTEGER NOT NULL,
        updated_at_ms INTEGER NOT NULL
      )
      """.trimIndent()
    )

    db.execSQL(
      """
      CREATE TABLE tags (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL UNIQUE COLLATE NOCASE,
        color_hex TEXT NOT NULL,
        is_preset INTEGER NOT NULL DEFAULT 0
      )
      """.trimIndent()
    )

    db.execSQL(
      """
      CREATE TABLE document_tags (
        document_id TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
        tag_id TEXT NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
        PRIMARY KEY (document_id, tag_id)
      )
      """.trimIndent()
    )

    createProfileTable(db)

    db.execSQL("CREATE INDEX idx_documents_drive_id ON documents(drive_file_id)")
    db.execSQL("CREATE INDEX idx_documents_updated ON documents(updated_at_ms DESC)")
    db.execSQL("CREATE INDEX idx_document_tags_tag ON document_tags(tag_id)")

    seedDefaultTags(db)
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 2) {
      db.execSQL("ALTER TABLE documents ADD COLUMN category TEXT NOT NULL DEFAULT 'OTHER'")
      db.execSQL("ALTER TABLE documents ADD COLUMN extracted_text TEXT NOT NULL DEFAULT ''")
      seedDefaultTags(db)
    }
    if (oldVersion < 3) {
      createProfileTable(db)
    }
    if (oldVersion < 4) {
      db.execSQL("ALTER TABLE profile_fields ADD COLUMN verification_status TEXT NOT NULL DEFAULT 'UNVERIFIED'")
      db.execSQL("ALTER TABLE profile_fields ADD COLUMN verification_detail TEXT")
    }
  }

  private fun createProfileTable(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS profile_fields (
        id TEXT PRIMARY KEY,
        field_key TEXT NOT NULL UNIQUE,
        label TEXT NOT NULL,
        value TEXT NOT NULL,
        category TEXT NOT NULL,
        source_doc_id TEXT,
        source_doc_title TEXT,
        is_sensitive INTEGER NOT NULL DEFAULT 0,
        is_pinned INTEGER NOT NULL DEFAULT 0,
        is_user_edited INTEGER NOT NULL DEFAULT 0,
        verification_status TEXT NOT NULL DEFAULT 'UNVERIFIED',
        verification_detail TEXT,
        updated_at_ms INTEGER NOT NULL
      )
      """.trimIndent()
    )
  }

  private fun seedDefaultTags(db: SQLiteDatabase) {
    val presets =
      listOf(
        "ID" to "#1A73E8",
        "PAN" to "#1E88E5",
        "Aadhaar" to "#0288D1",
        "Passport" to "#5E35B1",
        "KYC" to "#00ACC1",
        "Tax" to "#0F9D58",
        "Bank" to "#00897B",
        "Health" to "#D93025",
        "Insurance" to "#C2185B",
        "Travel" to "#A142F4",
        "Vehicle" to "#E37400",
        "Education" to "#3949AB",
        "Property" to "#6D4C41",
        "Work" to "#546E7A",
        "Bills" to "#7CB342",
      )
    for ((name, color) in presets) {
      val values =
        ContentValues().apply {
          put("id", UUID.randomUUID().toString())
          put("name", name)
          put("color_hex", color)
          put("is_preset", 1)
        }
      db.insertWithOnConflict("tags", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }
  }

  companion object {
    private const val DATABASE_NAME = "docvault.db"
    private const val DATABASE_VERSION = 4
  }
}
