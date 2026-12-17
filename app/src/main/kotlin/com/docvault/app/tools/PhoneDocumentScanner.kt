package com.docvault.app.tools

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.docvault.app.data.ClassificationResult
import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentClassifier
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.DocumentNameHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class SuggestedPhoneDoc(
  val id: String,
  val file: File?,
  val contentUri: Uri?,
  val displayName: String,
  val relativeFolder: String,
  val mimeType: String,
  val sizeBytes: Long,
  val modifiedAtMs: Long,
  val classified: ClassificationResult,
  val confidenceScore: Int,
) {
  val isPdf: Boolean get() = mimeType.equals("application/pdf", ignoreCase = true)
}

data class PhoneScanSummary(
  val suggestions: List<SuggestedPhoneDoc>,
  val scannedCount: Int,
  val skippedAlreadyInVault: Int,
  val hasAllFilesAccess: Boolean,
)

object PhoneDocHeuristics {
  private val docNameKeywords =
    Regex(
      "\\b(aadhaar|aadhar|adhaar|pan|passport|licen[cs]e|voter|epic|domicile|birth|marriage|" +
        "caste|income|bonafide|marksheet|marksheets|degree|diploma|transcript|aps|ielts|" +
        "toefl|gre|gmat|resume|cv|portfolio|offer|experience|relieving|payslip|salary|" +
        "appointment|ticket|boarding|pnr|visa|itinerary|insurance|policy|mediclaim|bank|" +
        "statement|passbook|cheque|itr|form16|form\\s*16|26as|tax|invoice|receipt|bill|" +
        "rent|lease|agreement|deed|affidavit|notary|kyc|pcc|sponsorship|admission|letter|" +
        "certificate|cert|scan|scanned|doc|document|rc|puc|vaccination|prescription|" +
        "lab\\s*report|medical|blocked)\\b",
      RegexOption.IGNORE_CASE,
    )

  private val docScannerFolders =
    listOf(
      "documents", "camscanner", "adobe scan", "adobescan", "microsoft lens", "officelens",
      "docscanner", "clearscanner", "tapscanner", "vflat", "genius scan", "whatsapp documents",
      "telegram documents", "notebloc", "tinyscanner",
    )

  private val cameraOrScreenshotPrefix =
    Regex("^(img|pxl|mvimg|dsc|screenshot|snap|vid|wa\\d|photo)[-_ ]?\\d+", RegexOption.IGNORE_CASE)

  private val ignoredPathSegments =
    listOf(
      "/android/data/", "/android/obb/", "/android/media/", "/.thumbnails", "/.trash",
      "/.cache", "/cache/", "/stickers", "/whatsapp animated gifs", "/whatsapp stickers",
      "/whatsapp profile photos", "/telegram video", "/thumbnails/",
    )

  fun isIgnoredPath(pathLower: String): Boolean {
    if (pathLower.contains("/.")) return true
    return ignoredPathSegments.any { seg -> pathLower.contains(seg) }
  }

  /**
   * Returns a confidence score >= 50 if [fileName] / [folderPath] looks like an important document
   * worth suggesting, or 0 if it should be filtered out (selfies, memes, tiny icons, etc.).
   */
  fun scoreCandidate(
    fileName: String,
    folderPath: String,
    mimeType: String,
    sizeBytes: Long,
  ): Int {
    if (sizeBytes < 4 * 1024L || sizeBytes > 50L * 1024L * 1024L) return 0
    val lowerName = fileName.lowercase()
    val lowerFolder = folderPath.lowercase()
    if (isIgnoredPath("$lowerFolder/$lowerName")) return 0

    // Treat underscores, hyphens, and dots as word separators so names like PAN_Card_Front.jpg match cleanly.
    val normalizedName = fileName.replace('_', ' ').replace('-', ' ').replace('.', ' ')
    val isPdf = mimeType.equals("application/pdf", ignoreCase = true) || lowerName.endsWith(".pdf")
    val classified = DocumentClassifier.classify(title = normalizedName, fileName = fileName)

    if (isPdf) {
      var score = 60
      if (classified.category != DocCategory.OTHER) score += 30
      if (docNameKeywords.containsMatchIn(normalizedName)) score += 15
      if (lowerFolder.contains("download") || docScannerFolders.any { it in lowerFolder }) score += 5
      return score
    }

    // Images: require explicit document signal or scanner folder (avoid flooding with camera selfies/memes)
    val isSupportedImage =
      mimeType.startsWith("image/", ignoreCase = true) &&
        !mimeType.equals("image/gif", ignoreCase = true) &&
        !mimeType.equals("image/svg+xml", ignoreCase = true)
    if (!isSupportedImage) return 0

    val inScannerFolder = docScannerFolders.any { folder -> folder in lowerFolder }
    val hasKeywordInName = docNameKeywords.containsMatchIn(normalizedName)
    val hasStrongClassification = classified.category != DocCategory.OTHER
    val looksLikeRandomCameraShot = cameraOrScreenshotPrefix.containsMatchIn(fileName)

    if (!inScannerFolder && !hasKeywordInName && !hasStrongClassification) {
      return 0
    }
    if (looksLikeRandomCameraShot && !inScannerFolder && !hasKeywordInName) {
      return 0
    }

    var score = 50
    if (hasKeywordInName) score += 25
    if (hasStrongClassification) score += 25
    if (inScannerFolder) score += 15
    if (classified.category == DocCategory.IDENTITY) score += 10
    return score
  }
}

object PhoneDocumentScanner {

  fun requiredMediaPermission(): String {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Manifest.permission.READ_MEDIA_IMAGES
    } else {
      Manifest.permission.READ_EXTERNAL_STORAGE
    }
  }

  fun hasMediaPermission(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(context, requiredMediaPermission()) ==
      PackageManager.PERMISSION_GRANTED
  }

  fun hasAllFilesAccess(): Boolean {
    return Environment.isExternalStorageManager()
  }

  fun buildAllFilesAccessIntent(context: Context): Intent {
    return Intent(
      Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
      Uri.parse("package:${context.packageName}"),
    )
  }

  suspend fun scanPhone(
    context: Context,
    existingDocs: List<DocumentItem>,
  ): PhoneScanSummary =
    withContext(Dispatchers.IO) {
      val existingShaSet = existingDocs.mapNotNull { it.sha256?.lowercase() }.toSet()
      val existingSizes = existingDocs.map { it.fileSizeBytes }.toSet()
      val existingTitles = existingDocs.map { it.title.lowercase() }.toSet()
      val existingFileNames = existingDocs.map { it.fileName.lowercase() }.toSet()

      val seenKeys = mutableSetOf<String>()
      val candidates = mutableListOf<SuggestedPhoneDoc>()
      var scannedCount = 0
      var skippedAlreadyInVault = 0

      val allFilesAccess = hasAllFilesAccess()
      val rootStorage = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()

      fun maybeAddCandidate(
        file: File?,
        uri: Uri?,
        name: String,
        folderPath: String,
        mime: String,
        sizeBytes: Long,
        modifiedAtMs: Long,
      ) {
        scannedCount++
        val dedupeKey = file?.absolutePath ?: "${name.lowercase()}:$sizeBytes"
        if (!seenKeys.add(dedupeKey)) return

        val score = PhoneDocHeuristics.scoreCandidate(name, folderPath, mime, sizeBytes)
        if (score <= 0) return

        // For direct local images, verify dimensions >= 350px (skip tiny thumbnails/icons)
        if (file != null && !mime.equals("application/pdf", ignoreCase = true)) {
          val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
          runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
          if (bounds.outWidth in 1..349 && bounds.outHeight in 1..349) return
        }

        // Check if already imported into vault
        val smartTitle = DocumentNameHelper.smartTitleFromFileName(name).lowercase()
        val sanitizedPdfOrImg =
          DocumentNameHelper.sanitizeFileName(smartTitle, mime).lowercase()
        val potentialDuplicate =
          (sizeBytes in existingSizes && file != null && sha256Of(file) in existingShaSet) ||
            (sizeBytes in existingSizes && (smartTitle in existingTitles || sanitizedPdfOrImg in existingFileNames))
        if (potentialDuplicate) {
          skippedAlreadyInVault++
          return
        }

        val classified = DocumentClassifier.classify(title = name, fileName = name)
        val relFolder =
          if (rootStorage != null && folderPath.startsWith(rootStorage.absolutePath)) {
            folderPath.removePrefix(rootStorage.absolutePath).trimStart('/').ifBlank { "Internal Storage" }
          } else {
            folderPath.trim('/').ifBlank { "Phone Storage" }
          }

        candidates +=
          SuggestedPhoneDoc(
            id = dedupeKey,
            file = file,
            contentUri = uri,
            displayName = name,
            relativeFolder = relFolder,
            mimeType = mime,
            sizeBytes = sizeBytes,
            modifiedAtMs = modifiedAtMs,
            classified = classified,
            confidenceScore = score,
          )
      }

      // 1) If All-Files access is granted, walk external storage directly (finds PDFs in Download, Documents, WhatsApp Documents, Telegram, etc.)
      if (allFilesAccess && rootStorage != null && rootStorage.exists()) {
        walkStorageDir(rootStorage, depth = 0, maxDepth = 5) { file ->
          val mime = DocumentNameHelper.mimeTypeFromFileName(file.name)
          if (!DocumentNameHelper.isSupportedMimeType(mime)) return@walkStorageDir
          maybeAddCandidate(
            file = file,
            uri = null,
            name = file.name,
            folderPath = file.parentFile?.absolutePath.orEmpty(),
            mime = mime,
            sizeBytes = file.length(),
            modifiedAtMs = file.lastModified(),
          )
        }
      }

      // 2) Always query MediaStore (works on Android 11-16 with READ_MEDIA_IMAGES / READ_EXTERNAL_STORAGE)
      if (hasMediaPermission(context) || allFilesAccess) {
        queryMediaStore(
          context = context,
          collectionUri = MediaStore.Files.getContentUri("external"),
          limit = 1500,
        ) { uri, name, folder, mime, size, modifiedMs, dataPath ->
          val fileObj = dataPath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
          maybeAddCandidate(fileObj, uri, name, folder, mime, size, modifiedMs)
        }

        queryMediaStore(
          context = context,
          collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          limit = 1500,
        ) { uri, name, folder, mime, size, modifiedMs, dataPath ->
          val fileObj = dataPath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
          maybeAddCandidate(fileObj, uri, name, folder, mime, size, modifiedMs)
        }
      }

      val sorted =
        candidates
          .sortedWith(
            compareByDescending<SuggestedPhoneDoc> { it.confidenceScore }
              .thenByDescending { it.modifiedAtMs },
          )
          .take(100)

      PhoneScanSummary(
        suggestions = sorted,
        scannedCount = scannedCount,
        skippedAlreadyInVault = skippedAlreadyInVault,
        hasAllFilesAccess = allFilesAccess,
      )
    }

  private fun walkStorageDir(
    dir: File,
    depth: Int,
    maxDepth: Int,
    onFile: (File) -> Unit,
  ) {
    if (depth > maxDepth || !dir.isDirectory || !dir.canRead()) return
    val nameLower = dir.name.lowercase()
    if (dir.name.startsWith(".") || nameLower == "android" && depth <= 1) return

    val children = dir.listFiles() ?: return
    for (child in children) {
      if (child.isDirectory) {
        if (!PhoneDocHeuristics.isIgnoredPath("${child.absolutePath.lowercase()}/")) {
          walkStorageDir(child, depth + 1, maxDepth, onFile)
        }
      } else if (child.isFile) {
        onFile(child)
      }
    }
  }

  private inline fun queryMediaStore(
    context: Context,
    collectionUri: Uri,
    limit: Int,
    onRow: (
      uri: Uri,
      name: String,
      folder: String,
      mime: String,
      sizeBytes: Long,
      modifiedMs: Long,
      dataPath: String?,
    ) -> Unit,
  ) {
    val projection =
      arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.RELATIVE_PATH,
        MediaStore.MediaColumns.DATA,
      )
    val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
    runCatching {
      context.contentResolver.query(collectionUri, projection, null, null, sortOrder)?.use { cursor ->
        val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
        val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
        val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
        val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
        val modCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
        val relCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
        val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)

        var seen = 0
        while (cursor.moveToNext() && seen < limit) {
          seen++
          val id = if (idCol >= 0) cursor.getLong(idCol) else continue
          val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else continue
          if (name.isBlank()) continue
          val rawMime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
          val mime =
            if (DocumentNameHelper.isSupportedMimeType(rawMime)) rawMime!!
            else DocumentNameHelper.mimeTypeFromFileName(name)
          if (!DocumentNameHelper.isSupportedMimeType(mime)) continue

          val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
          val modifiedMs = (if (modCol >= 0) cursor.getLong(modCol) else 0L) * 1000L
          val relPath = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""
          val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
          val folder = dataPath?.let { File(it).parentFile?.absolutePath } ?: relPath
          val itemUri = ContentUris.withAppendedId(collectionUri, id)
          onRow(itemUri, name, folder, mime, size, modifiedMs, dataPath)
        }
      }
    }
  }

  private fun sha256Of(file: File): String? {
    return runCatching {
      val digest = MessageDigest.getInstance("SHA-256")
      val buf = ByteArray(16 * 1024)
      file.inputStream().use { input ->
        while (true) {
          val read = input.read(buf)
          if (read <= 0) break
          digest.update(buf, 0, read)
        }
      }
      digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
  }
}
