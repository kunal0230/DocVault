package com.docvault.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.core.content.FileProvider
import com.docvault.app.security.VaultCryptoManager
import com.docvault.app.tools.OcrTextExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

data class StoredFileResult(
  val relativePath: String,
  val thumbnailRelativePath: String?,
  val fileSizeBytes: Long,
  val sha256: String,
  val originalDisplayName: String,
  val mimeType: String,
  val extractedText: String = "",
)

data class ContentBounds(
  val left: Int,
  val top: Int,
  val right: Int,
  val bottom: Int,
) {
  val width: Int get() = right - left + 1
  val height: Int get() = bottom - top + 1
}

internal object BitmapMarginTrimmer {
  fun isNearWhitePixel(argb: Int): Boolean {
    val alpha = (argb ushr 24) and 0xFF
    if (alpha < 250) return true
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return r >= 245 && g >= 245 && b >= 245
  }

  fun findContentBounds(
    width: Int,
    height: Int,
    step: Int = 2,
    pixelAt: (x: Int, y: Int) -> Int,
  ): ContentBounds? {
    if (width <= 8 || height <= 8) return null
    val s = step.coerceAtLeast(1)

    var top = -1
    var bottom = -1
    var left = width
    var right = -1

    var y = 0
    while (y < height) {
      var rowHasContent = false
      var x = 0
      while (x < width) {
        if (!isNearWhitePixel(pixelAt(x, y))) {
          rowHasContent = true
          if (x < left) left = x
          if (x > right) right = x
        }
        x += s
      }
      if (rowHasContent) {
        if (top == -1) top = y
        bottom = y
      }
      y += s
    }

    if (top == -1 || bottom <= top || right <= left) return null

    val cleanLeft = (left - s).coerceAtLeast(0)
    val cleanTop = (top - s).coerceAtLeast(0)
    val cleanRight = (right + s).coerceAtMost(width - 1)
    val cleanBottom = (bottom + s).coerceAtMost(height - 1)

    val trimmedWidth = cleanRight - cleanLeft + 1
    val trimmedHeight = cleanBottom - cleanTop + 1

    if (trimmedWidth < width * 0.35f || trimmedHeight < height * 0.35f) {
      return null
    }
    if (cleanLeft == 0 && cleanTop == 0 && cleanRight == width - 1 && cleanBottom == height - 1) {
      return null
    }

    return ContentBounds(cleanLeft, cleanTop, cleanRight, cleanBottom)
  }

  fun trimWhiteMargins(bitmap: Bitmap): Bitmap {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 8 || height <= 8) return bitmap

    val rowBuffer = IntArray(width)
    val bounds =
      findContentBounds(width, height, step = 2) { x, y ->
        if (x == 0) {
          bitmap.getPixels(rowBuffer, 0, width, 0, y, width, 1)
        }
        rowBuffer[x]
      } ?: return bitmap

    val cropped = Bitmap.createBitmap(bitmap, bounds.left, bounds.top, bounds.width, bounds.height)
    if (cropped != bitmap) {
      bitmap.recycle()
    }
    return cropped
  }
}

class LocalFileStorage(
  private val context: Context,
  val crypto: VaultCryptoManager,
) {

  private val vaultDir: File
    get() = File(context.filesDir, "vault").apply { mkdirs() }

  private val thumbnailsDir: File
    get() = File(context.filesDir, "thumbnails").apply { mkdirs() }

  private val sessionCacheDir: File
    get() = File(context.cacheDir, "decrypted_session").apply { mkdirs() }

  private val shareCacheDir: File
    get() = File(context.cacheDir, "share_export").apply { mkdirs() }

  private val cameraCacheDir: File
    get() = File(context.cacheDir, "camera_capture").apply { mkdirs() }

  private val toolsCacheDir: File
    get() = File(context.cacheDir, "tools_output").apply { mkdirs() }

  private val thumbnailCache =
    object : LruCache<String, ByteArray>(6 * 1024 * 1024) {
      override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }

  fun resolveVaultFile(relativePath: String?): File? {
    if (relativePath.isNullOrBlank()) return null
    val file = File(context.filesDir, relativePath)
    return if (file.exists() && file.isFile) file else null
  }

  suspend fun openDecryptedSessionFile(
    relativePath: String?,
    hintName: String = "doc",
  ): File? =
    withContext(Dispatchers.IO) {
      val encryptedFile = resolveVaultFile(relativePath) ?: return@withContext null
      val ext = encryptedFile.extension.ifBlank { "bin" }
      val safeHint = hintName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32).ifBlank { "doc" }
      val sessionFile = File(sessionCacheDir, "${UUID.randomUUID()}_${safeHint}.$ext")
      crypto.decryptFileToFile(encryptedFile, sessionFile)
      sessionFile
    }

  suspend fun readDecryptedThumbnailBytes(thumbnailPath: String?): ByteArray? =
    withContext(Dispatchers.IO) {
      if (thumbnailPath.isNullOrBlank()) return@withContext null
      thumbnailCache.get(thumbnailPath)?.let { return@withContext it }
      val thumbFile = resolveVaultFile(thumbnailPath) ?: return@withContext null
      val bytes = runCatching { crypto.decryptFileToBytes(thumbFile) }.getOrNull()
      if (bytes != null) {
        thumbnailCache.put(thumbnailPath, bytes)
      }
      bytes
    }

  fun clearDecryptedSessionCache() {
    wipeDirContents(sessionCacheDir)
  }

  fun clearSensitiveTempCaches() {
    thumbnailCache.evictAll()
    wipeDirContents(sessionCacheDir)
    wipeDirContents(shareCacheDir)
    wipeDirContents(cameraCacheDir)
    wipeDirContents(toolsCacheDir)
  }

  private fun wipeDirContents(dir: File) {
    if (!dir.exists()) return
    dir.listFiles()?.forEach { child ->
      runCatching {
        if (child.isDirectory) {
          wipeDirContents(child)
          child.delete()
        } else {
          child.delete()
        }
      }
    }
  }

  fun createCameraOutputTarget(): Pair<File, Uri> {
    val cutoff = System.currentTimeMillis() - 12L * 60L * 60L * 1000L
    cameraCacheDir.listFiles()?.forEach { child ->
      if (child.isFile && child.lastModified() < cutoff) child.delete()
    }
    val file = File(cameraCacheDir, "scan_${UUID.randomUUID()}.jpg")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    return file to uri
  }

  fun createShareUri(sourceFile: File, exportFileName: String): Uri {
    val cutoff = System.currentTimeMillis() - 10L * 60L * 1000L
    shareCacheDir.listFiles()?.forEach { child ->
      if (child.lastModified() < cutoff) {
        if (child.isDirectory) {
          wipeDirContents(child)
          child.delete()
        } else {
          child.delete()
        }
      }
    }
    val safeName =
      exportFileName
        .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
        .trim('.')
        .ifBlank { sourceFile.name }
    val batchDir = File(shareCacheDir, UUID.randomUUID().toString().take(8)).apply { mkdirs() }
    val exportFile = File(batchDir, safeName)
    sourceFile.copyTo(exportFile, overwrite = true)
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", exportFile)
  }

  suspend fun importFromUri(docId: String, uri: Uri): StoredFileResult =
    withContext(Dispatchers.IO) {
      val contentResolver = context.contentResolver
      val rawMime = contentResolver.getType(uri)
      val displayName = queryDisplayName(uri) ?: "Document_${System.currentTimeMillis()}"
      val mimeType =
        when {
          DocumentNameHelper.isSupportedMimeType(rawMime) -> rawMime!!
          else -> DocumentNameHelper.mimeTypeFromFileName(displayName)
        }
      val ext = extensionForMime(mimeType, displayName)
      val plainTemp = File(sessionCacheDir, "${docId}_import.$ext")
      try {
        val sha256 =
          contentResolver.openInputStream(uri)?.use { input ->
            writeStreamWithDigest(input, plainTemp)
          } ?: error("Unable to open selected document")
        if (plainTemp.length() == 0L) error("Selected file is empty")
        storePlainTempEncrypted(docId, plainTemp, mimeType, displayName, sha256)
      } finally {
        plainTemp.delete()
      }
    }

  suspend fun importFromFile(docId: String, sourceFile: File, mimeType: String, displayName: String): StoredFileResult =
    withContext(Dispatchers.IO) {
      if (sourceFile.length() == 0L) error("Captured file is empty")
      val sha256 = computeSha256(sourceFile)
      storePlainTempEncrypted(docId, sourceFile, mimeType, displayName, sha256)
    }

  suspend fun saveDownloadedStreamAtomically(
    docId: String,
    mimeType: String,
    fileName: String,
    inputStream: InputStream,
  ): StoredFileResult =
    withContext(Dispatchers.IO) {
      val ext = extensionForMime(mimeType, fileName)
      val plainTemp = File(sessionCacheDir, "${docId}_dl.$ext")
      try {
        val sha256 = writeStreamWithDigest(inputStream, plainTemp)
        if (plainTemp.length() == 0L) error("Downloaded file was empty")
        storePlainTempEncrypted(docId, plainTemp, mimeType, fileName, sha256)
      } finally {
        plainTemp.delete()
      }
    }

  private suspend fun storePlainTempEncrypted(
    docId: String,
    plainFile: File,
    mimeType: String,
    displayName: String,
    sha256: String,
  ): StoredFileResult {
    val ext = extensionForMime(mimeType, displayName)
    val relativePath = "vault/$docId.$ext"
    val destFile = File(context.filesDir, relativePath)
    val encTemp = File(vaultDir, "$docId.enc.tmp")

    val plainSize = plainFile.length()
    val thumbRel = generateEncryptedThumbnail(docId, plainFile, mimeType)
    val isPdf = mimeType.equals("application/pdf", ignoreCase = true)
    val extractedText = extractTextWithOcrFallback(plainFile, isPdf)

    try {
      FileInputStream(plainFile).use { input ->
        FileOutputStream(encTemp).use { output ->
          crypto.encryptStream(input, output)
          output.fd.sync()
        }
      }
      if (destFile.exists()) destFile.delete()
      if (!encTemp.renameTo(destFile)) {
        encTemp.copyTo(destFile, overwrite = true)
        encTemp.delete()
      }
    } finally {
      if (encTemp.exists()) encTemp.delete()
    }

    return StoredFileResult(
      relativePath = relativePath,
      thumbnailRelativePath = thumbRel,
      fileSizeBytes = plainSize,
      sha256 = sha256,
      originalDisplayName = displayName,
      mimeType = mimeType,
      extractedText = extractedText,
    )
  }

  suspend fun migratePlaintextFilesToEncrypted(): Int =
    withContext(Dispatchers.IO) {
      var migrated = 0
      vaultDir.listFiles()?.forEach { file ->
        if (file.isFile && file.name.endsWith(".tmp")) {
          file.delete()
          return@forEach
        }
        if (file.isFile && !crypto.isEncryptedFile(file)) {
          val encTmp = File(vaultDir, "${file.name}.enc.tmp")
          try {
            FileInputStream(file).use { input ->
              FileOutputStream(encTmp).use { output ->
                crypto.encryptStream(input, output)
                output.fd.sync()
              }
            }
            if (!encTmp.renameTo(file)) {
              encTmp.copyTo(file, overwrite = true)
              encTmp.delete()
            }
            migrated++
          } finally {
            if (encTmp.exists()) encTmp.delete()
          }
        } else if (file.isFile && crypto.reencryptFromLegacyKeyIfNeeded(file)) {
          migrated++
        }
      }

      thumbnailsDir.listFiles()?.forEach { thumb ->
        if (thumb.isFile && thumb.name.endsWith(".tmp")) {
          thumb.delete()
          return@forEach
        }
        if (thumb.isFile && !crypto.isEncryptedFile(thumb)) {
          val encTmp = File(thumbnailsDir, "${thumb.name}.enc.tmp")
          try {
            val plain = thumb.readBytes()
            val enc = crypto.encryptBytes(plain)
            encTmp.writeBytes(enc)
            if (!encTmp.renameTo(thumb)) {
              encTmp.copyTo(thumb, overwrite = true)
              encTmp.delete()
            }
            migrated++
          } finally {
            if (encTmp.exists()) encTmp.delete()
          }
        } else if (thumb.isFile && crypto.reencryptFromLegacyKeyIfNeeded(thumb)) {
          migrated++
        }
      }
      migrated
    }

  suspend fun ensureThumbnail(docId: String, localPath: String?, mimeType: String): String? =
    withContext(Dispatchers.IO) {
      val sessionFile = openDecryptedSessionFile(localPath, docId) ?: return@withContext null
      try {
        generateEncryptedThumbnail(docId, sessionFile, mimeType)
      } finally {
        sessionFile.delete()
      }
    }

  suspend fun extractSearchableText(localPath: String?, mimeType: String): String =
    withContext(Dispatchers.IO) {
      val sessionFile = openDecryptedSessionFile(localPath, "ocr") ?: return@withContext ""
      try {
        val isPdf = mimeType.equals("application/pdf", ignoreCase = true)
        extractTextWithOcrFallback(sessionFile, isPdf)
      } finally {
        sessionFile.delete()
      }
    }

  private suspend fun extractTextWithOcrFallback(file: File, isPdf: Boolean): String {
    val ocrResult = runCatching { OcrTextExtractor.extractTextFromDocument(file, isPdf) }.getOrDefault("")
    if (ocrResult.isNotBlank()) return ocrResult
    return if (isPdf) extractSearchablePdfText(file) else ""
  }

  private fun extractSearchablePdfText(pdfFile: File): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return ""
    return runCatching {
      ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
          val pagesToScan = renderer.pageCount.coerceAtMost(10)
          val sb = StringBuilder()
          for (i in 0 until pagesToScan) {
            renderer.openPage(i).use { page ->
              for (chunk in page.textContents) {
                if (sb.length >= 20_000) break
                sb.append(chunk.text).append(' ')
              }
            }
          }
          sb.toString().replace(Regex("\\s+"), " ").trim().take(20_000)
        }
      }
    }.getOrDefault("")
  }

  suspend fun deleteFilesForDocument(localPath: String?, thumbnailPath: String?) =
    withContext(Dispatchers.IO) {
      thumbnailPath?.let {
        thumbnailCache.remove(it)
        File(context.filesDir, it).delete()
      }
      localPath?.let { File(context.filesDir, it).delete() }
    }

  suspend fun getTotalVaultBytes(): Long =
    withContext(Dispatchers.IO) {
      vaultDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

  suspend fun getPdfPageCount(pdfFile: File): Int =
    withContext(Dispatchers.IO) {
      ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer -> renderer.pageCount }
      }
    }

  suspend fun renderPdfPage(
    pdfFile: File,
    pageIndex: Int,
    targetWidthPx: Int,
    trimMargins: Boolean = true,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      renderPdfPageInternal(pdfFile, pageIndex, targetWidthPx, trimMargins)
    }

  private fun renderPdfPageInternal(
    pdfFile: File,
    pageIndex: Int,
    targetWidthPx: Int,
    trimMargins: Boolean,
  ): Bitmap? {
    return runCatching {
      ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
          if (pageIndex < 0 || pageIndex >= renderer.pageCount) return null
          renderer.openPage(pageIndex).use { page ->
            val scale = (targetWidthPx.toFloat() / page.width.toFloat()).coerceIn(0.5f, 4.0f)
            val width = (page.width * scale).toInt().coerceAtLeast(1)
            val height = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            if (trimMargins) BitmapMarginTrimmer.trimWhiteMargins(bitmap) else bitmap
          }
        }
      }
    }.getOrNull()
  }

  private fun generateEncryptedThumbnail(docId: String, plainFile: File, mimeType: String): String? {
    return runCatching {
      val thumbFile = File(thumbnailsDir, "$docId.jpg")
      val thumbTmp = File(thumbnailsDir, "$docId.jpg.enc.tmp")
      val thumbRelative = "thumbnails/$docId.jpg"
      val bitmap: Bitmap? =
        if (mimeType.equals("application/pdf", ignoreCase = true)) {
          renderPdfPageInternal(plainFile, pageIndex = 0, targetWidthPx = 420, trimMargins = true)
        } else {
          decodeSampledOrientedBitmap(plainFile, 420, 420)
        }

      if (bitmap == null) return null
      val baos = ByteArrayOutputStream()
      bitmap.compress(Bitmap.CompressFormat.JPEG, 85, baos)
      bitmap.recycle()
      val encryptedBytes = crypto.encryptBytes(baos.toByteArray())
      try {
        thumbTmp.writeBytes(encryptedBytes)
        if (thumbFile.exists()) thumbFile.delete()
        if (!thumbTmp.renameTo(thumbFile)) {
          thumbTmp.copyTo(thumbFile, overwrite = true)
          thumbTmp.delete()
        }
      } finally {
        if (thumbTmp.exists()) thumbTmp.delete()
      }
      thumbnailCache.remove(thumbRelative)
      thumbRelative
    }.getOrNull()
  }

  private fun decodeSampledOrientedBitmap(file: File, reqWidth: Int, reqHeight: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var inSampleSize = 1
    while (bounds.outHeight / inSampleSize > reqHeight * 2 || bounds.outWidth / inSampleSize > reqWidth * 2) {
      inSampleSize *= 2
    }
    val opts = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
    val orientation =
      runCatching {
        ExifInterface(file.absolutePath)
          .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
      }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    val matrix = Matrix()
    when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
      ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
      ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
      else -> return decoded
    }
    val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (rotated != decoded) decoded.recycle()
    return rotated
  }

  private fun writeStreamWithDigest(input: InputStream, dest: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16 * 1024)
    FileOutputStream(dest).use { out ->
      while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
        out.write(buffer, 0, read)
      }
      out.fd.sync()
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  private fun computeSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16 * 1024)
    file.inputStream().use { input ->
      while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  private fun queryDisplayName(uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (idx >= 0) cursor.getString(idx) else null
        } else {
          null
        }
      }
    }.getOrNull()
  }

  private fun extensionForMime(mimeType: String, fileName: String): String {
    return when (mimeType.lowercase()) {
      "application/pdf" -> "pdf"
      "image/png" -> "png"
      "image/webp" -> "webp"
      "image/heic" -> "heic"
      "image/heif" -> "heif"
      "image/jpeg", "image/jpg" -> "jpg"
      else -> fileName.substringAfterLast('.', "jpg").lowercase().take(5).ifBlank { "jpg" }
    }
  }
}
