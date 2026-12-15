package com.docvault.app.tools

import com.docvault.app.data.DocumentItem
import com.docvault.app.data.LocalFileStorage
import com.docvault.app.profile.ProfileFieldItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.File

@Serializable
private data class ZipBackupManifest(
  val exportedAtMs: Long,
  val documentCount: Int,
  val documents: List<ZipBackupDocEntry>,
  val profileFields: List<ProfileFieldItem>,
)

@Serializable
private data class ZipBackupDocEntry(
  val title: String,
  val archivePath: String,
  val category: String,
  val tags: List<String>,
  val docNumber: String? = null,
  val notes: String = "",
)

data class ZipExportResult(
  val zipFile: File,
  val exportedDocsCount: Int,
  val sizeBytes: Long,
)

object ZipExportHelper {
  private val json = Json { prettyPrint = true; encodeDefaults = true }

  suspend fun exportEncryptedZip(
    docs: List<DocumentItem>,
    profileFields: List<ProfileFieldItem>,
    fileStorage: LocalFileStorage,
    outputZip: File,
    password: String,
  ): ZipExportResult =
    withContext(Dispatchers.IO) {
      require(password.length >= 4) { "Password must be at least 4 characters" }
      if (outputZip.exists()) outputZip.delete()

      val zipFile = ZipFile(outputZip, password.toCharArray())
      val usedPaths = mutableSetOf<String>()
      val manifestDocs = mutableListOf<ZipBackupDocEntry>()
      var count = 0

      try {
        for (doc in docs) {
          val file = fileStorage.openDecryptedSessionFile(doc.localPath, doc.id) ?: continue
          try {
            val folder = doc.category.displayName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()
            var candidatePath = "$folder/${doc.fileName}"
            var suffix = 2
            while (!usedPaths.add(candidatePath.lowercase())) {
              val base = doc.fileName.substringBeforeLast('.')
              val ext = doc.fileName.substringAfterLast('.', "")
              val numbered = if (ext.isNotBlank()) "${base}_$suffix.$ext" else "${base}_$suffix"
              candidatePath = "$folder/$numbered"
              suffix++
            }

            val params =
              ZipParameters().apply {
                fileNameInZip = candidatePath
                compressionMethod = CompressionMethod.DEFLATE
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
              }
            zipFile.addFile(file, params)
            manifestDocs +=
              ZipBackupDocEntry(
                title = doc.title,
                archivePath = candidatePath,
                category = doc.category.displayName,
                tags = doc.tags.map { it.name },
                docNumber = doc.docNumber,
                notes = doc.notes,
              )
            count++
          } finally {
            file.delete()
          }
        }

        val manifest =
          ZipBackupManifest(
            exportedAtMs = System.currentTimeMillis(),
            documentCount = count,
            documents = manifestDocs,
            profileFields = profileFields,
          )
        val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        val manifestParams =
          ZipParameters().apply {
            fileNameInZip = "docvault-backup-index.json"
            compressionMethod = CompressionMethod.DEFLATE
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
          }
        manifestBytes.inputStream().use { stream -> zipFile.addStream(stream, manifestParams) }
      } finally {
        runCatching { zipFile.close() }
      }

      ZipExportResult(
        zipFile = outputZip,
        exportedDocsCount = count,
        sizeBytes = outputZip.length(),
      )
    }
}
