package com.docvault.app.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.util.concurrent.TimeUnit

class DriveApiException(val statusCode: Int, message: String) : IOException(message)

@Serializable
data class DriveFileMetadata(
  val id: String,
  val name: String,
  val mimeType: String,
  val md5Checksum: String? = null,
  val modifiedTime: String? = null,
  val size: String? = null,
  val trashed: Boolean = false,
) {
  val modifiedTimeMs: Long?
    get() = modifiedTime?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

  val isFolder: Boolean
    get() = mimeType == FOLDER_MIME_TYPE

  companion object {
    const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
  }
}

@Serializable
private data class DriveFileListResponse(
  val files: List<DriveFileMetadata> = emptyList(),
  val nextPageToken: String? = null,
)

@Serializable
private data class DriveCreateMetadata(
  val name: String,
  val mimeType: String? = null,
  val parents: List<String>? = null,
)

@Serializable
private data class DriveUpdateMetadata(
  val name: String? = null,
  val trashed: Boolean? = null,
)

@Serializable
private data class GoogleUserInfoResponse(
  val email: String? = null,
  val name: String? = null,
)

@Serializable
private data class DriveErrorEnvelope(
  val error: DriveErrorDetail? = null,
)

@Serializable
private data class DriveErrorDetail(
  val code: Int? = null,
  val message: String? = null,
)

class GoogleDriveApiClient(
  private val baseApiUrl: String = "https://www.googleapis.com/drive/v3",
  private val uploadApiUrl: String = "https://www.googleapis.com/upload/drive/v3",
  private val userInfoUrl: String = "https://www.googleapis.com/oauth2/v2/userinfo",
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .writeTimeout(60, TimeUnit.SECONDS)
      .build(),
) {
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

  suspend fun fetchUserEmail(accessToken: String): String? =
    withContext(Dispatchers.IO) {
      val req =
        Request.Builder()
          .url(userInfoUrl)
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
      httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val body = resp.body?.string().orEmpty()
        runCatching { json.decodeFromString<GoogleUserInfoResponse>(body).email }.getOrNull()
      }
    }

  suspend fun listFolders(
    accessToken: String,
    parentFolderId: String = "root",
  ): List<DriveFileMetadata> =
    withContext(Dispatchers.IO) {
      val escapedParent = parentFolderId.replace("'", "\\'")
      val query =
        "'$escapedParent' in parents and mimeType = '${DriveFileMetadata.FOLDER_MIME_TYPE}' and trashed = false"
      listAllFilesByQuery(accessToken, query, orderBy = "name_natural")
    }

  suspend fun createFolder(
    accessToken: String,
    name: String,
    parentFolderId: String = "root",
  ): DriveFileMetadata =
    withContext(Dispatchers.IO) {
      val payload =
        json.encodeToString(
          DriveCreateMetadata(
            name = name.trim(),
            mimeType = DriveFileMetadata.FOLDER_MIME_TYPE,
            parents = listOf(parentFolderId),
          )
        )
      val url =
        "$baseApiUrl/files".toHttpUrl().newBuilder()
          .addQueryParameter("fields", FILE_FIELDS)
          .build()
      val req =
        Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $accessToken")
          .post(payload.toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun getFileMetadata(accessToken: String, fileId: String): DriveFileMetadata? =
    withContext(Dispatchers.IO) {
      val url =
        "$baseApiUrl/files/$fileId".toHttpUrl().newBuilder()
          .addQueryParameter("fields", FILE_FIELDS)
          .build()
      val req =
        Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
      httpClient.newCall(req).execute().use { resp ->
        if (resp.code == 404) return@withContext null
        val bodyStr = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw toDriveException(resp.code, bodyStr)
        json.decodeFromString<DriveFileMetadata>(bodyStr)
      }
    }

  suspend fun listFolderFiles(accessToken: String, folderId: String): List<DriveFileMetadata> =
    withContext(Dispatchers.IO) {
      val escapedFolder = folderId.replace("'", "\\'")
      val query = "'$escapedFolder' in parents and trashed = false"
      listAllFilesByQuery(accessToken, query, orderBy = "modifiedTime desc")
    }

  suspend fun <T> downloadFile(
    accessToken: String,
    fileId: String,
    consumer: suspend (InputStream) -> T,
  ): T {
    val url =
      "$baseApiUrl/files/$fileId".toHttpUrl().newBuilder()
        .addQueryParameter("alt", "media")
        .build()
    val req =
      Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $accessToken")
        .get()
        .build()
    val resp = withContext(Dispatchers.IO) { httpClient.newCall(req).execute() }
    return resp.use { response ->
      if (!response.isSuccessful) {
        val errBody = withContext(Dispatchers.IO) { response.body?.string().orEmpty() }
        throw toDriveException(response.code, errBody)
      }
      val stream = response.body?.byteStream() ?: throw DriveApiException(500, "Empty response body")
      consumer(stream)
    }
  }

  suspend fun downloadTextFile(accessToken: String, fileId: String): String =
    downloadFile(accessToken, fileId) { stream ->
      withContext(Dispatchers.IO) { stream.bufferedReader().readText() }
    }

  suspend fun uploadNewFileMultipart(
    accessToken: String,
    folderId: String,
    fileName: String,
    mimeType: String,
    file: File,
  ): DriveFileMetadata =
    withContext(Dispatchers.IO) {
      val metadataJson =
        json.encodeToString(
          DriveCreateMetadata(
            name = fileName,
            mimeType = mimeType,
            parents = listOf(folderId),
          )
        )
      val body =
        MultipartBody.Builder()
          .setType("multipart/related".toMediaType())
          .addPart(metadataJson.toRequestBody(jsonMediaType))
          .addPart(streamingFileBody(file, mimeType))
          .build()

      val url =
        "$uploadApiUrl/files".toHttpUrl().newBuilder()
          .addQueryParameter("uploadType", "multipart")
          .addQueryParameter("fields", FILE_FIELDS)
          .build()
      val req =
        Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $accessToken")
          .post(body)
          .build()
      executeJson(req)
    }

  suspend fun updateFileMultipart(
    accessToken: String,
    fileId: String,
    fileName: String,
    mimeType: String,
    file: File,
  ): DriveFileMetadata =
    withContext(Dispatchers.IO) {
      val metadataJson = json.encodeToString(DriveUpdateMetadata(name = fileName))
      val body =
        MultipartBody.Builder()
          .setType("multipart/related".toMediaType())
          .addPart(metadataJson.toRequestBody(jsonMediaType))
          .addPart(streamingFileBody(file, mimeType))
          .build()

      val url =
        "$uploadApiUrl/files/$fileId".toHttpUrl().newBuilder()
          .addQueryParameter("uploadType", "multipart")
          .addQueryParameter("fields", FILE_FIELDS)
          .build()
      val req =
        Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $accessToken")
          .patch(body)
          .build()
      executeJson(req)
    }

  suspend fun upsertTextFile(
    accessToken: String,
    folderId: String,
    existingFileId: String?,
    fileName: String,
    content: String,
  ): DriveFileMetadata =
    withContext(Dispatchers.IO) {
      val metadataJson =
        if (existingFileId == null) {
          json.encodeToString(
            DriveCreateMetadata(
              name = fileName,
              mimeType = "application/json",
              parents = listOf(folderId),
            )
          )
        } else {
          json.encodeToString(DriveUpdateMetadata(name = fileName))
        }

      val body =
        MultipartBody.Builder()
          .setType("multipart/related".toMediaType())
          .addPart(metadataJson.toRequestBody(jsonMediaType))
          .addPart(content.toRequestBody(jsonMediaType))
          .build()

      val endpoint =
        if (existingFileId == null) "$uploadApiUrl/files" else "$uploadApiUrl/files/$existingFileId"
      val url =
        endpoint.toHttpUrl().newBuilder()
          .addQueryParameter("uploadType", "multipart")
          .addQueryParameter("fields", FILE_FIELDS)
          .build()

      val reqBuilder = Request.Builder().url(url).header("Authorization", "Bearer $accessToken")
      val req = if (existingFileId == null) reqBuilder.post(body).build() else reqBuilder.patch(body).build()
      executeJson(req)
    }

  suspend fun renameFile(
    accessToken: String,
    fileId: String,
    newName: String,
  ): DriveFileMetadata =
    withContext(Dispatchers.IO) {
      val payload = json.encodeToString(DriveUpdateMetadata(name = newName))
      val url =
        "$baseApiUrl/files/$fileId".toHttpUrl().newBuilder()
          .addQueryParameter("fields", FILE_FIELDS)
          .build()
      val req =
        Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $accessToken")
          .patch(payload.toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun trashFile(accessToken: String, fileId: String) {
    withContext(Dispatchers.IO) {
      val payload = json.encodeToString(DriveUpdateMetadata(trashed = true))
      val url = "$baseApiUrl/files/$fileId"
      val req =
        Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $accessToken")
          .patch(payload.toRequestBody(jsonMediaType))
          .build()
      httpClient.newCall(req).execute().use { resp ->
        if (resp.code == 404) return@withContext
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw toDriveException(resp.code, body)
      }
    }
  }

  private fun listAllFilesByQuery(
    accessToken: String,
    query: String,
    orderBy: String,
  ): List<DriveFileMetadata> {
    val allFiles = mutableListOf<DriveFileMetadata>()
    var pageToken: String? = null
    do {
      val urlBuilder =
        "$baseApiUrl/files".toHttpUrl().newBuilder()
          .addQueryParameter("q", query)
          .addQueryParameter("fields", "nextPageToken,files($FILE_FIELDS)")
          .addQueryParameter("pageSize", "100")
          .addQueryParameter("orderBy", orderBy)
          .addQueryParameter("spaces", "drive")
      if (pageToken != null) {
        urlBuilder.addQueryParameter("pageToken", pageToken)
      }
      val req =
        Request.Builder()
          .url(urlBuilder.build())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
      val page = executeJson<DriveFileListResponse>(req)
      allFiles += page.files
      pageToken = page.nextPageToken
    } while (!pageToken.isNullOrBlank())
    return allFiles
  }

  private inline fun <reified T> executeJson(request: Request): T {
    httpClient.newCall(request).execute().use { resp ->
      val bodyStr = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        throw toDriveException(resp.code, bodyStr)
      }
      return json.decodeFromString(bodyStr)
    }
  }

  private fun toDriveException(code: Int, bodyStr: String): DriveApiException {
    val parsedMsg =
      runCatching { json.decodeFromString<DriveErrorEnvelope>(bodyStr).error?.message }.getOrNull()
    return DriveApiException(code, parsedMsg ?: "Google Drive HTTP $code")
  }

  private fun streamingFileBody(file: File, mimeType: String): RequestBody {
    val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
    return object : RequestBody() {
      override fun contentType() = mediaType
      override fun contentLength() = file.length()
      override fun writeTo(sink: BufferedSink) {
        file.source().use { source -> sink.writeAll(source) }
      }
    }
  }

  companion object {
    const val MANIFEST_FILE_NAME = ".docvault-index.json"
    private const val FILE_FIELDS = "id,name,mimeType,md5Checksum,modifiedTime,size,trashed"
  }
}
