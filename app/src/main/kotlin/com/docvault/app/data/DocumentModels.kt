package com.docvault.app.data

import kotlinx.serialization.Serializable

enum class SyncStatus {
  LOCAL_ONLY,
  PENDING_UPLOAD,
  PENDING_METADATA,
  SYNCED,
  DOWNLOADING,
  ERROR,
}

enum class DocCategory(val displayName: String) {
  IDENTITY("Identity"),
  FINANCE_TAX("Finance & Tax"),
  HEALTH("Health"),
  TRAVEL("Travel"),
  VEHICLE("Vehicle"),
  EDUCATION("Education"),
  PROPERTY("Property"),
  WORK("Work"),
  BILLS("Bills & Receipts"),
  OTHER("Other");

  companion object {
    fun fromStorage(value: String?): DocCategory {
      if (value.isNullOrBlank()) return OTHER
      return entries.firstOrNull {
        it.name.equals(value, ignoreCase = true) ||
          it.displayName.equals(value, ignoreCase = true)
      } ?: OTHER
    }
  }
}

data class TagItem(
  val id: String,
  val name: String,
  val colorHex: String,
  val isPreset: Boolean = false,
)

data class DocumentItem(
  val id: String,
  val title: String,
  val fileName: String,
  val mimeType: String,
  val category: DocCategory = DocCategory.OTHER,
  val extractedText: String = "",
  val localPath: String?,
  val thumbnailPath: String?,
  val fileSizeBytes: Long,
  val sha256: String?,
  val docNumber: String?,
  val notes: String,
  val isFavorite: Boolean,
  val isSensitive: Boolean,
  val driveFileId: String?,
  val driveMd5: String?,
  val driveModifiedTimeMs: Long?,
  val syncStatus: SyncStatus,
  val syncError: String?,
  val isDeletedLocally: Boolean = false,
  val createdAtMs: Long,
  val updatedAtMs: Long,
  val tags: List<TagItem> = emptyList(),
) {
  val isPdf: Boolean
    get() = mimeType.equals("application/pdf", ignoreCase = true)

  val isOfflineReady: Boolean
    get() = !localPath.isNullOrBlank() && syncStatus != SyncStatus.DOWNLOADING
}

@Serializable
data class DriveManifest(
  val version: Int = 1,
  val updatedAtMs: Long = 0L,
  val entries: List<DriveManifestEntry> = emptyList(),
  val deletedDriveIds: List<String> = emptyList(),
)

@Serializable
data class DriveManifestEntry(
  val docId: String,
  val driveFileId: String,
  val title: String,
  val fileName: String,
  val mimeType: String,
  val category: String = DocCategory.OTHER.name,
  val docNumber: String? = null,
  val notes: String = "",
  val isFavorite: Boolean = false,
  val isSensitive: Boolean = false,
  val tags: List<String> = emptyList(),
  val updatedAtMs: Long = 0L,
)

object DocumentNameHelper {
  private val presetColors =
    listOf(
      "#1A73E8",
      "#0F9D58",
      "#E37400",
      "#A142F4",
      "#D93025",
      "#00897B",
      "#3949AB",
      "#7CB342",
    )

  fun colorForTagName(name: String): String {
    val index = (name.lowercase().hashCode() and 0x7fffffff) % presetColors.size
    return presetColors[index]
  }

  fun smartTitleFromFileName(fileName: String): String {
    val base = fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
    if (base.isBlank()) return "Document"
    return base.split(Regex("\\s+")).joinToString(" ") { word ->
      when (word.lowercase()) {
        "pan" -> "PAN"
        "id" -> "ID"
        "dl" -> "DL"
        "aadhar", "aadhaar", "eaadhaar" -> "Aadhaar"
        "pdf" -> "PDF"
        "itr" -> "ITR"
        "kyc" -> "KYC"
        "rc" -> "RC"
        "puc" -> "PUC"
        else -> word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
      }
    }
  }

  fun sanitizeFileName(title: String, mimeType: String): String {
    val ext =
      when (mimeType.lowercase()) {
        "application/pdf" -> "pdf"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        else -> "jpg"
      }
    val clean =
      title
        .trim()
        .replace(Regex("[^a-zA-Z0-9._ -]"), "")
        .replace(Regex("\\s+"), "_")
        .take(64)
        .ifBlank { "Document" }
    return if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
  }

  fun suggestTagNames(titleOrFileName: String): List<String> {
    return DocumentClassifier.classify(title = titleOrFileName, fileName = titleOrFileName).suggestedTags
  }

  fun isSupportedMimeType(mimeType: String?): Boolean {
    if (mimeType.isNullOrBlank()) return false
    return mimeType.equals("application/pdf", ignoreCase = true) ||
      mimeType.startsWith("image/", ignoreCase = true)
  }

  fun mimeTypeFromFileName(fileName: String): String {
    return when (fileName.substringAfterLast('.', "").lowercase()) {
      "pdf" -> "application/pdf"
      "png" -> "image/png"
      "webp" -> "image/webp"
      "heic" -> "image/heic"
      "heif" -> "image/heif"
      else -> "image/jpeg"
    }
  }
}
