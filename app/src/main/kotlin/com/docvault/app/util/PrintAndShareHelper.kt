package com.docvault.app.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.widget.Toast
import androidx.print.PrintHelper
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.LocalFileStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object PrintAndShareHelper {

  suspend fun printDocument(activity: Activity, doc: DocumentItem, fileStorage: LocalFileStorage) {
    val file = withContext(Dispatchers.IO) { fileStorage.openDecryptedSessionFile(doc.localPath, doc.id) }
    if (file == null) {
      withContext(Dispatchers.Main) {
        Toast.makeText(activity, "Document file is not downloaded yet", Toast.LENGTH_SHORT).show()
      }
      return
    }
    withContext(Dispatchers.Main) {
      if (doc.isPdf) {
        val printManager = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
        printManager.print(
          doc.title,
          PdfFilePrintDocumentAdapter(file, doc.fileName, deleteAfterFinish = true),
          PrintAttributes.Builder().build(),
        )
      } else {
        val helper = PrintHelper(activity).apply {
          scaleMode = PrintHelper.SCALE_MODE_FIT
          colorMode = PrintHelper.COLOR_MODE_COLOR
        }
        helper.printBitmap(doc.title, Uri.fromFile(file), PrintHelper.OnPrintFinishCallback { file.delete() })
      }
    }
  }

  suspend fun shareDocuments(
    context: Context,
    docs: List<DocumentItem>,
    fileStorage: LocalFileStorage,
  ) {
    val sharePairs =
      withContext(Dispatchers.IO) {
        docs.mapNotNull { doc ->
          val sessionFile = fileStorage.openDecryptedSessionFile(doc.localPath, doc.id) ?: return@mapNotNull null
          try {
            doc to fileStorage.createShareUri(sessionFile, doc.fileName)
          } finally {
            sessionFile.delete()
          }
        }
      }
    if (sharePairs.isEmpty()) {
      withContext(Dispatchers.Main) {
        Toast.makeText(context, "No offline files available to share", Toast.LENGTH_SHORT).show()
      }
      return
    }

    val intent =
      if (sharePairs.size == 1) {
        val (doc, uri) = sharePairs.first()
        Intent(Intent.ACTION_SEND).apply {
          type = doc.mimeType
          putExtra(Intent.EXTRA_STREAM, uri)
          putExtra(Intent.EXTRA_SUBJECT, doc.title)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      } else {
        val uris = ArrayList(sharePairs.map { it.second })
        val allImages = sharePairs.all { !it.first.isPdf }
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
          type = if (allImages) "image/*" else "*/*"
          putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
          putExtra(
            Intent.EXTRA_SUBJECT,
            sharePairs.joinToString(", ") { it.first.title },
          )
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      }

    withContext(Dispatchers.Main) {
      context.startActivity(Intent.createChooser(intent, "Share ${sharePairs.size} document(s)"))
    }
  }

  fun shareExportedFiles(
    context: Context,
    filesWithExportNames: List<Pair<File, String>>,
    mimeType: String,
    subject: String,
    fileStorage: LocalFileStorage,
  ) {
    if (filesWithExportNames.isEmpty()) {
      Toast.makeText(context, "No files to share", Toast.LENGTH_SHORT).show()
      return
    }
    val uris =
      ArrayList(
        filesWithExportNames.map { (file, exportName) ->
          fileStorage.createShareUri(file, exportName)
        },
      )
    val intent =
      if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
          type = mimeType
          putExtra(Intent.EXTRA_STREAM, uris.first())
          putExtra(Intent.EXTRA_SUBJECT, subject)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
          type = mimeType
          putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
          putExtra(Intent.EXTRA_SUBJECT, subject)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      }
    context.startActivity(Intent.createChooser(intent, "Share $subject"))
  }

  private class PdfFilePrintDocumentAdapter(
    private val pdfFile: File,
    private val documentName: String,
    private val deleteAfterFinish: Boolean = false,
  ) : PrintDocumentAdapter() {

    override fun onFinish() {
      super.onFinish()
      if (deleteAfterFinish) {
        pdfFile.delete()
      }
    }

    override fun onLayout(
      oldAttributes: PrintAttributes?,
      newAttributes: PrintAttributes?,
      cancellationSignal: CancellationSignal?,
      callback: LayoutResultCallback,
      extras: Bundle?,
    ) {
      if (cancellationSignal?.isCanceled == true) {
        callback.onLayoutCancelled()
        return
      }
      val info =
        PrintDocumentInfo.Builder(documentName)
          .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
          .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
          .build()
      callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
      pages: Array<out PageRange>?,
      destination: ParcelFileDescriptor?,
      cancellationSignal: CancellationSignal?,
      callback: WriteResultCallback,
    ) {
      if (destination == null) {
        callback.onWriteFailed("Missing print destination")
        return
      }
      try {
        FileInputStream(pdfFile).use { input ->
          FileOutputStream(destination.fileDescriptor).use { output ->
            val buf = ByteArray(16 * 1024)
            while (true) {
              if (cancellationSignal?.isCanceled == true) {
                callback.onWriteCancelled()
                return
              }
              val read = input.read(buf)
              if (read <= 0) break
              output.write(buf, 0, read)
            }
          }
        }
        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
      } catch (e: Exception) {
        callback.onWriteFailed(e.message ?: "Failed to print PDF")
      }
    }
  }
}
