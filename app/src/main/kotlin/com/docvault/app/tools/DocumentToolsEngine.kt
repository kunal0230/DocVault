package com.docvault.app.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import com.docvault.app.data.BitmapMarginTrimmer
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix as PdfMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

object JpegLosslessOptimizer {
  fun isJpeg(bytes: ByteArray): Boolean {
    return bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8
  }

  /**
   * Strips non-essential JPEG comment (COM) and APP2..APP15 metadata segments
   * without decoding or re-encoding any DCT image coefficients.
   * Keeps APP0 (JFIF) and APP1 (EXIF orientation) intact.
   */
  fun stripExtraMetadata(bytes: ByteArray): ByteArray {
    if (!isJpeg(bytes)) return bytes
    val out = ByteArrayOutputStream(bytes.size)
    out.write(0xFF)
    out.write(0xD8)

    var idx = 2
    while (idx + 1 < bytes.size) {
      if ((bytes[idx].toInt() and 0xFF) != 0xFF) {
        return bytes
      }
      while (idx < bytes.size && (bytes[idx].toInt() and 0xFF) == 0xFF) {
        idx++
      }
      if (idx >= bytes.size) break
      val marker = bytes[idx].toInt() and 0xFF
      idx++

      if (marker == 0xD9) {
        out.write(0xFF)
        out.write(0xD9)
        return out.toByteArray()
      }
      if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD7) {
        out.write(0xFF)
        out.write(marker)
        continue
      }
      if (marker == 0xDA) {
        out.write(0xFF)
        out.write(marker)
        out.write(bytes, idx, bytes.size - idx)
        return out.toByteArray()
      }
      if (idx + 1 >= bytes.size) return bytes
      val segLen = ((bytes[idx].toInt() and 0xFF) shl 8) or (bytes[idx + 1].toInt() and 0xFF)
      if (segLen < 2 || idx + segLen > bytes.size) return bytes

      val shouldStrip = marker == 0xFE || marker in 0xE2..0xEF
      if (!shouldStrip) {
        out.write(0xFF)
        out.write(marker)
        out.write(bytes, idx, segLen)
      }
      idx += segLen
    }
    return out.toByteArray()
  }
}

object PageRangeParser {
  fun parseOneBased(input: String, totalPages: Int): List<Int> {
    if (totalPages <= 0) return emptyList()
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return (0 until totalPages).toList()

    val result = linkedSetOf<Int>()
    for (part in trimmed.split(",")) {
      val token = part.trim()
      if (token.isEmpty()) continue
      if (token.contains("-")) {
        val bounds = token.split("-", limit = 2)
        val start = bounds[0].trim().toIntOrNull() ?: continue
        val end = bounds[1].trim().toIntOrNull() ?: continue
        val lo = minOf(start, end).coerceIn(1, totalPages)
        val hi = maxOf(start, end).coerceIn(1, totalPages)
        for (p in lo..hi) {
          result += (p - 1)
        }
      } else {
        val page = token.toIntOrNull() ?: continue
        if (page in 1..totalPages) {
          result += (page - 1)
        }
      }
    }
    return result.toList()
  }
}

object WatermarkTextSanitizer {
  fun toWinAnsiSafe(raw: String): String {
    val replaced =
      raw
        .replace('₹', ' ')
        .replace('\u2014', '-')
        .replace('\u2013', '-')
        .replace('\u2018', '\'')
        .replace('\u2019', '\'')
        .replace('\u201C', '"')
        .replace('\u201D', '"')
        .replace('\u2022', '-')
    val ascii =
      buildString(replaced.length) {
        for (ch in replaced) {
          if (ch.code in 0x20..0x7E) append(ch)
        }
      }.replace(Regex("\\s+"), " ").trim()
    return ascii.ifBlank { "DOCVAULT" }
  }
}

class DocumentToolsEngine(private val context: Context) {

  @Volatile private var pdfBoxReady = false
  private val tempCounter = AtomicInteger(0)

  private fun ensurePdfBoxInitialized() {
    if (!pdfBoxReady) {
      synchronized(this) {
        if (!pdfBoxReady) {
          PDFBoxResourceLoader.init(context.applicationContext)
          pdfBoxReady = true
        }
      }
    }
  }

  private val toolsTempDir: File
    get() = File(context.cacheDir, "tools_output").apply { mkdirs() }

  fun createTempOutputFile(prefix: String, ext: String): File {
    val cutoff = System.currentTimeMillis() - 12L * 60L * 60L * 1000L
    toolsTempDir.listFiles()?.forEach { child ->
      if (child.lastModified() < cutoff) child.delete()
    }
    val safePrefix = prefix.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40).ifBlank { "doc" }
    val seq = tempCounter.incrementAndGet()
    return File(toolsTempDir, "${safePrefix}_${System.currentTimeMillis()}_$seq.$ext")
  }

  suspend fun imagesToPdf(
    imageFiles: List<File>,
    outputPdf: File,
    watermarkText: String? = null,
    lossless: Boolean = true,
  ): File =
    withContext(Dispatchers.IO) {
      require(imageFiles.isNotEmpty()) { "Select at least one image" }
      ensurePdfBoxInitialized()
      val pdDoc = PDDocument()
      try {
        for (file in imageFiles) {
          val bytes = file.readBytes()
          val xImage =
            if (lossless && JpegLosslessOptimizer.isJpeg(bytes) && watermarkText.isNullOrBlank()) {
              val stripped = JpegLosslessOptimizer.stripExtraMetadata(bytes)
              PDImageXObject.createFromByteArray(pdDoc, stripped, file.name)
            } else if (lossless && watermarkText.isNullOrBlank()) {
              PDImageXObject.createFromFileByContent(file, pdDoc)
            } else {
              val oriented = decodeOrientedBitmap(file, 2200, 2200)
                ?: error("Could not decode ${file.name}")
              val prepared =
                if (!watermarkText.isNullOrBlank()) {
                  drawWatermarkOnBitmap(oriented, watermarkText).also {
                    if (it != oriented) oriented.recycle()
                  }
                } else {
                  oriented
                }
              val baos = ByteArrayOutputStream()
              prepared.compress(Bitmap.CompressFormat.JPEG, 92, baos)
              prepared.recycle()
              PDImageXObject.createFromByteArray(pdDoc, baos.toByteArray(), file.name)
            }

          val w = xImage.width.toFloat().coerceAtLeast(1f)
          val h = xImage.height.toFloat().coerceAtLeast(1f)
          val page = PDPage(PDRectangle(w, h))
          if (lossless && watermarkText.isNullOrBlank()) {
            val deg = readExifRotationDegrees(file)
            if (deg != 0) page.rotation = deg
          }
          pdDoc.addPage(page)
          PDPageContentStream(pdDoc, page).use { cs ->
            cs.drawImage(xImage, 0f, 0f, w, h)
          }
        }
        pdDoc.save(outputPdf)
      } finally {
        pdDoc.close()
      }
      outputPdf
    }

  suspend fun pdfToImages(
    pdfFile: File,
    baseName: String,
    pageIndices: List<Int>? = null,
    trimMargins: Boolean = true,
    jpegQuality: Int = 95,
    watermarkText: String? = null,
  ): List<File> =
    withContext(Dispatchers.IO) {
      val outputs = mutableListOf<File>()
      ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
          val total = renderer.pageCount
          val targets =
            (pageIndices ?: (0 until total).toList()).filter { it in 0 until total }
          require(targets.isNotEmpty()) { "No valid PDF pages selected" }

          for (idx in targets) {
            renderer.openPage(idx).use { page ->
              val scale = (2000f / page.width.toFloat()).coerceIn(0.8f, 3.5f)
              val w = (page.width * scale).roundToInt().coerceAtLeast(1)
              val h = (page.height * scale).roundToInt().coerceAtLeast(1)
              var bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
              Canvas(bmp).drawColor(Color.WHITE)
              page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
              if (trimMargins) {
                bmp = BitmapMarginTrimmer.trimWhiteMargins(bmp)
              }
              val finalBmp =
                if (!watermarkText.isNullOrBlank()) {
                  drawWatermarkOnBitmap(bmp, watermarkText).also { if (it != bmp) bmp.recycle() }
                } else {
                  bmp
                }
              val outFile = createTempOutputFile("${baseName}_p${idx + 1}", "jpg")
              FileOutputStream(outFile).use { out ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
              }
              finalBmp.recycle()
              outputs += outFile
            }
          }
        }
      }
      outputs
    }

  suspend fun mergeDocumentsToPdf(
    sources: List<Pair<File, Boolean>>,
    outputPdf: File,
  ): File =
    withContext(Dispatchers.IO) {
      require(sources.isNotEmpty()) { "Select at least one document" }
      ensurePdfBoxInitialized()
      val destDoc = PDDocument()
      val openedSources = mutableListOf<PDDocument>()
      try {
        for ((file, isPdf) in sources) {
          if (isPdf) {
            val src = PDDocument.load(file)
            openedSources += src
            for (page in src.pages) {
              destDoc.importPage(page)
            }
          } else {
            val bytes = file.readBytes()
            val xImage =
              if (JpegLosslessOptimizer.isJpeg(bytes)) {
                PDImageXObject.createFromByteArray(
                  destDoc,
                  JpegLosslessOptimizer.stripExtraMetadata(bytes),
                  file.name,
                )
              } else {
                PDImageXObject.createFromFileByContent(file, destDoc)
              }
            val w = xImage.width.toFloat().coerceAtLeast(1f)
            val h = xImage.height.toFloat().coerceAtLeast(1f)
            val page = PDPage(PDRectangle(w, h))
            val deg = readExifRotationDegrees(file)
            if (deg != 0) page.rotation = deg
            destDoc.addPage(page)
            PDPageContentStream(destDoc, page).use { cs ->
              cs.drawImage(xImage, 0f, 0f, w, h)
            }
          }
        }
        destDoc.save(outputPdf)
      } finally {
        openedSources.forEach { runCatching { it.close() } }
        destDoc.close()
      }
      outputPdf
    }

  suspend fun extractPdfPages(
    pdfFile: File,
    pageIndicesZeroBased: List<Int>,
    outputPdf: File,
  ): File =
    withContext(Dispatchers.IO) {
      require(pageIndicesZeroBased.isNotEmpty()) { "Select at least one page" }
      ensurePdfBoxInitialized()
      PDDocument.load(pdfFile).use { srcDoc ->
        val total = srcDoc.numberOfPages
        val validIndices = pageIndicesZeroBased.filter { it in 0 until total }
        require(validIndices.isNotEmpty()) { "Selected pages out of range" }

        PDDocument().use { destDoc ->
          for (idx in validIndices) {
            destDoc.importPage(srcDoc.getPage(idx))
          }
          destDoc.save(outputPdf)
        }
      }
      outputPdf
    }

  suspend fun applyWatermarkCopy(
    sourceFile: File,
    isPdf: Boolean,
    baseName: String,
    watermarkText: String,
  ): File =
    withContext(Dispatchers.IO) {
      if (isPdf) {
        ensurePdfBoxInitialized()
        val out = createTempOutputFile("${baseName}_watermarked", "pdf")
        PDDocument.load(sourceFile).use { pdDoc ->
          for (page in pdDoc.pages) {
            stampVectorWatermarkOnPage(pdDoc, page, watermarkText)
          }
          pdDoc.save(out)
        }
        out
      } else {
        val out = createTempOutputFile("${baseName}_watermarked", "jpg")
        val decoded = decodeOrientedBitmap(sourceFile, 2400, 2400) ?: error("Unable to read image")
        val marked = drawWatermarkOnBitmap(decoded, watermarkText)
        if (marked != decoded) decoded.recycle()
        FileOutputStream(out).use { fos ->
          marked.compress(Bitmap.CompressFormat.JPEG, 92, fos)
        }
        marked.recycle()
        out
      }
    }

  private fun stampVectorWatermarkOnPage(
    pdDoc: PDDocument,
    page: PDPage,
    watermarkText: String,
  ) {
    val safeWatermark = WatermarkTextSanitizer.toWinAnsiSafe(watermarkText)
    val box = page.cropBox ?: page.mediaBox ?: PDRectangle.A4
    val w = box.width
    val h = box.height
    val fontSize = (minOf(w, h) * 0.055f).coerceIn(18f, 44f)
    val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.28f }

    PDPageContentStream(pdDoc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
      cs.setGraphicsStateParameters(gs)
      cs.setNonStrokingColor(0.78f, 0.14f, 0.14f)
      cs.setFont(PDType1Font.HELVETICA_BOLD, fontSize)
      val angle = Math.toRadians(35.0)
      val stepY = fontSize * 4.5f
      var y = box.lowerLeftY + h * 0.15f
      while (y < box.upperRightY) {
        cs.beginText()
        val matrix = PdfMatrix.getRotateInstance(angle, box.lowerLeftX + w * 0.18f, y)
        cs.setTextMatrix(matrix)
        cs.showText(safeWatermark)
        cs.endText()
        y += stepY
      }
    }
  }

  private fun drawWatermarkOnBitmap(source: Bitmap, text: String): Bitmap {
    val copy = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(copy)
    val textSize = (minOf(copy.width, copy.height) * 0.055f).coerceIn(24f, 96f)
    val paint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 210, 45, 45)
        this.textSize = textSize
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
      }

    canvas.save()
    canvas.rotate(-32f, copy.width / 2f, copy.height / 2f)
    val stepY = textSize * 4.5f
    var y = -copy.height * 0.3f
    while (y < copy.height * 1.4f) {
      canvas.drawText(text, copy.width / 2f, y, paint)
      y += stepY
    }
    canvas.restore()
    return copy
  }

  private fun readExifRotationDegrees(file: File): Int {
    val orientation =
      runCatching {
        ExifInterface(file.absolutePath)
          .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
      }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    return when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> 90
      ExifInterface.ORIENTATION_ROTATE_180 -> 180
      ExifInterface.ORIENTATION_ROTATE_270 -> 270
      else -> 0
    }
  }

  private fun decodeOrientedBitmap(file: File, reqWidth: Int, reqHeight: Int): Bitmap? {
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
}
