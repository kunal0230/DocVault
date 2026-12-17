package com.docvault.app.tools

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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.roundToInt

object OcrTextExtractor {

  private const val MAX_PDF_PAGES = 10
  private const val MAX_OUTPUT_CHARS = 20_000
  private const val PDF_OCR_RENDER_WIDTH_PX = 2000
  private const val IMAGE_OCR_MAX_DIM_PX = 2200

  fun createRecognizer(): TextRecognizer =
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

  suspend fun extractQuickOcrFromFileOrUri(
    context: Context,
    file: File?,
    contentUri: Uri?,
    isPdf: Boolean,
    recognizer: TextRecognizer,
    maxPdfPages: Int = 2,
    maxDimPx: Int = 1400,
  ): String =
    withContext(Dispatchers.IO) {
      if (isPdf) {
        extractQuickPdfText(context, file, contentUri, recognizer, maxPdfPages, maxDimPx)
      } else {
        extractQuickImageText(context, file, contentUri, recognizer, maxDimPx)
      }
    }

  private suspend fun extractQuickImageText(
    context: Context,
    file: File?,
    contentUri: Uri?,
    recognizer: TextRecognizer,
    maxDimPx: Int,
  ): String {
    val bitmap =
      when {
        file != null && file.exists() && file.canRead() ->
          decodeOrientedBitmapForOcr(file, maxDimPx)
        contentUri != null ->
          decodeBitmapFromUri(context, contentUri, maxDimPx)
        else -> null
      } ?: return ""
    return try {
      normalizeText(recognizeBitmap(recognizer, bitmap))
    } finally {
      bitmap.recycle()
    }
  }

  private suspend fun extractQuickPdfText(
    context: Context,
    file: File?,
    contentUri: Uri?,
    recognizer: TextRecognizer,
    maxPdfPages: Int,
    renderWidthPx: Int,
  ): String {
    val sb = StringBuilder()
    val pfd =
      runCatching {
        when {
          file != null && file.exists() && file.canRead() ->
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
          contentUri != null ->
            context.contentResolver.openFileDescriptor(contentUri, "r")
          else -> null
        }
      }.getOrNull() ?: return ""

    return try {
      pfd.use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
          val pageLimit = renderer.pageCount.coerceAtMost(maxPdfPages)
          for (i in 0 until pageLimit) {
            if (sb.length >= 6000) break
            var pageText = ""
            var bitmapForOcr: Bitmap? = null
            renderer.openPage(i).use { page ->
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val embedded =
                  runCatching { page.textContents.joinToString(" ") { it.text }.trim() }
                    .getOrDefault("")
                if (embedded.length > 20) {
                  pageText = embedded
                }
              }
              if (pageText.isBlank()) {
                val scale = (renderWidthPx.toFloat() / page.width.toFloat()).coerceIn(0.6f, 2.5f)
                val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                bitmapForOcr =
                  Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                    Canvas(bmp).drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                  }
              }
            }
            if (pageText.isBlank() && bitmapForOcr != null) {
              pageText =
                try {
                  recognizeBitmap(recognizer, bitmapForOcr)
                } finally {
                  bitmapForOcr.recycle()
                }
            }
            if (pageText.isNotBlank()) {
              if (sb.isNotEmpty()) sb.append('\n')
              sb.append(pageText)
            }
          }
        }
      }
      normalizeText(sb.toString())
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      normalizeText(sb.toString())
    }
  }

  suspend fun extractTextFromDocument(file: File, isPdf: Boolean): String =
    withContext(Dispatchers.IO) {
      if (!file.exists() || file.length() == 0L) return@withContext ""
      if (isPdf) {
        extractHybridPdfText(file)
      } else {
        extractImageText(file)
      }
    }

  private suspend fun extractImageText(imageFile: File): String {
    val bitmap = decodeOrientedBitmapForOcr(imageFile) ?: return ""
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    return try {
      val raw = recognizeBitmap(recognizer, bitmap)
      normalizeText(raw)
    } finally {
      bitmap.recycle()
      recognizer.close()
    }
  }

  private suspend fun extractHybridPdfText(pdfFile: File): String {
    val sb = StringBuilder()
    var recognizer: TextRecognizer? = null
    return try {
      ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
          val pageLimit = renderer.pageCount.coerceAtMost(MAX_PDF_PAGES)
          for (i in 0 until pageLimit) {
            if (sb.length >= MAX_OUTPUT_CHARS) break

            var pageText = ""
            var bitmapForOcr: Bitmap? = null

            renderer.openPage(i).use { page ->
              // 1) Try native embedded PDF text on API 35+ first (zero rasterization cost)
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val embedded =
                  runCatching {
                    page.textContents.joinToString(" ") { it.text }.trim()
                  }.getOrDefault("")
                if (embedded.length > 20) {
                  pageText = embedded
                }
              }

              // 2) Render high-res page for ML Kit OCR if page is image-only / sparse text
              if (pageText.isBlank()) {
                val scale = (PDF_OCR_RENDER_WIDTH_PX.toFloat() / page.width.toFloat()).coerceIn(0.8f, 3.5f)
                val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                bitmapForOcr =
                  Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                    Canvas(bmp).drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                  }
              }
            }

            if (pageText.isBlank() && bitmapForOcr != null) {
              val activeRecognizer =
                recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
                  recognizer = it
                }
              pageText =
                try {
                  recognizeBitmap(activeRecognizer, bitmapForOcr)
                } finally {
                  bitmapForOcr.recycle()
                }
            }

            if (pageText.isNotBlank()) {
              if (sb.isNotEmpty()) sb.append('\n')
              sb.append(pageText)
            }
          }
        }
      }
      normalizeText(sb.toString())
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      normalizeText(sb.toString())
    } finally {
      recognizer?.close()
    }
  }

  private fun decodeOrientedBitmapForOcr(
    imageFile: File,
    maxDimPx: Int = IMAGE_OCR_MAX_DIM_PX,
  ): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(imageFile.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (
      bounds.outWidth / sample > maxDimPx * 2 ||
      bounds.outHeight / sample > maxDimPx * 2
    ) {
      sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = BitmapFactory.decodeFile(imageFile.absolutePath, opts) ?: return null

    val orientation =
      runCatching {
        ExifInterface(imageFile.absolutePath)
          .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
      }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    return applyExifOrientation(decoded, orientation)
  }

  private fun decodeBitmapFromUri(context: Context, uri: Uri, maxDimPx: Int): Bitmap? {
    val cr = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
      cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (
      bounds.outWidth / sample > maxDimPx * 2 ||
      bounds.outHeight / sample > maxDimPx * 2
    ) {
      sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded =
      runCatching {
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
      }.getOrNull() ?: return null

    val orientation =
      runCatching {
        cr.openInputStream(uri)?.use {
          ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
      }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

    return applyExifOrientation(decoded, orientation)
  }

  private fun applyExifOrientation(decoded: Bitmap, orientation: Int): Bitmap {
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

  private suspend fun recognizeBitmap(recognizer: TextRecognizer, bitmap: Bitmap): String =
    suspendCancellableCoroutine { cont ->
      val image = InputImage.fromBitmap(bitmap, 0)
      recognizer
        .process(image)
        .addOnSuccessListener { visionText ->
          cont.resume(visionText.text)
        }
        .addOnFailureListener {
          cont.resume("")
        }
    }

  private fun normalizeText(raw: String): String {
    if (raw.isBlank()) return ""
    return raw
      .lines()
      .map { it.replace(Regex("[ \\t]+"), " ").trim() }
      .filter { it.isNotBlank() }
      .joinToString("\n")
      .take(MAX_OUTPUT_CHARS)
  }
}
