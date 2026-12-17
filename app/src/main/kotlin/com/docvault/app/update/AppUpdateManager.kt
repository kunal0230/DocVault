package com.docvault.app.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.docvault.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class GitHubReleaseAsset(
  val name: String,
  val size: Long = 0L,
  @SerialName("browser_download_url") val browserDownloadUrl: String = "",
)

@Serializable
data class GitHubReleaseResponse(
  @SerialName("tag_name") val tagName: String = "",
  val name: String = "",
  val body: String = "",
  @SerialName("html_url") val htmlUrl: String = "",
  val draft: Boolean = false,
  val prerelease: Boolean = false,
  val assets: List<GitHubReleaseAsset> = emptyList(),
)

data class AppUpdateInfo(
  val versionTag: String,
  val releaseTitle: String,
  val releaseNotes: String,
  val releasePageUrl: String,
  val apkFileName: String?,
  val apkDownloadUrl: String?,
  val apkSizeBytes: Long,
)

sealed interface UpdateCheckResult {
  data class UpdateAvailable(val info: AppUpdateInfo) : UpdateCheckResult

  data class UpToDate(val currentVersion: String) : UpdateCheckResult

  data class Error(val message: String) : UpdateCheckResult
}

object ReleaseVersionHelper {
  fun parseVersionParts(raw: String): Pair<List<Int>, Long?> {
    val cleaned = raw.trim().removePrefix("v").removePrefix("V")
    val plusSplit = cleaned.split("+", limit = 2)
    val buildNum = plusSplit.getOrNull(1)?.takeWhile { it.isDigit() }?.toLongOrNull()
    val core = plusSplit[0].substringBefore('-')
    val nums =
      core.split(".")
        .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }
    return nums to buildNum
  }

  fun isUpdateAvailable(
    remoteTag: String,
    currentVersionName: String,
    currentVersionCode: Long,
  ): Boolean {
    val (remoteNums, remoteCode) = parseVersionParts(remoteTag)
    val (currentNums, _) = parseVersionParts(currentVersionName)
    if (remoteNums.isEmpty() && remoteCode == null) return false

    val maxLen = maxOf(remoteNums.size, currentNums.size)
    for (i in 0 until maxLen) {
      val r = remoteNums.getOrElse(i) { 0 }
      val c = currentNums.getOrElse(i) { 0 }
      if (r != c) return r > c
    }
    return remoteCode != null && remoteCode > currentVersionCode
  }
}

class AppUpdateManager(
  private val context: Context,
  private val latestReleaseUrl: String = DEFAULT_LATEST_RELEASE_URL,
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .build(),
) {
  private val json = Json { ignoreUnknownKeys = true }

  private val updatesDir: File
    get() = File(context.cacheDir, "apk_updates").apply { mkdirs() }

  suspend fun checkForUpdate(
    currentVersionName: String = BuildConfig.VERSION_NAME,
    currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
  ): UpdateCheckResult =
    withContext(Dispatchers.IO) {
      try {
        val req =
          Request.Builder()
            .url(latestReleaseUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "DocVault-Android/${currentVersionName}")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
          if (resp.code == 404) {
            return@withContext UpdateCheckResult.UpToDate(currentVersionName)
          }
          if (!resp.isSuccessful) {
            return@withContext UpdateCheckResult.Error("GitHub check failed (HTTP ${resp.code})")
          }
          val body = resp.body?.string().orEmpty()
          val release = json.decodeFromString<GitHubReleaseResponse>(body)
          if (release.draft || release.prerelease || release.tagName.isBlank()) {
            return@withContext UpdateCheckResult.UpToDate(currentVersionName)
          }
          if (!ReleaseVersionHelper.isUpdateAvailable(release.tagName, currentVersionName, currentVersionCode)) {
            return@withContext UpdateCheckResult.UpToDate(currentVersionName)
          }
          val apkAsset =
            release.assets.firstOrNull { asset ->
              asset.name.endsWith(".apk", ignoreCase = true) &&
                asset.browserDownloadUrl.startsWith("https://", ignoreCase = true)
            }
          UpdateCheckResult.UpdateAvailable(
            AppUpdateInfo(
              versionTag = release.tagName,
              releaseTitle = release.name.ifBlank { release.tagName },
              releaseNotes = release.body.trim(),
              releasePageUrl = release.htmlUrl.ifBlank { DEFAULT_RELEASES_PAGE_URL },
              apkFileName = apkAsset?.name,
              apkDownloadUrl = apkAsset?.browserDownloadUrl,
              apkSizeBytes = apkAsset?.size ?: 0L,
            ),
          )
        }
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        UpdateCheckResult.Error(e.message ?: "Unable to check for updates")
      }
    }

  suspend fun downloadAndVerifyApk(
    downloadUrl: String,
    currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
    onProgress: (Int) -> Unit = {},
  ): File =
    withContext(Dispatchers.IO) {
      require(downloadUrl.startsWith("https://", ignoreCase = true)) {
        "Update URL must use HTTPS"
      }
      clearOldUpdateApks()

      val tmpFile = File(updatesDir, "docvault-update.apk.tmp")
      val outFile = File(updatesDir, "docvault-update.apk")
      try {
        val req =
          Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", "DocVault-Android/${BuildConfig.VERSION_NAME}")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
          val body = resp.body ?: error("Empty download response")
          val totalBytes = body.contentLength()
          var downloaded = 0L
          var lastPct = -1

          body.byteStream().use { input ->
            FileOutputStream(tmpFile).use { output ->
              val buf = ByteArray(16 * 1024)
              while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                output.write(buf, 0, read)
                downloaded += read
                if (totalBytes > 0) {
                  val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                  if (pct != lastPct) {
                    lastPct = pct
                    onProgress(pct)
                  }
                }
              }
              output.fd.sync()
            }
          }
        }

        verifyDownloadedApk(tmpFile, currentVersionCode)
        if (!tmpFile.renameTo(outFile)) {
          tmpFile.copyTo(outFile, overwrite = true)
          tmpFile.delete()
        }
        onProgress(100)
        outFile
      } finally {
        if (tmpFile.exists()) tmpFile.delete()
      }
    }

  private fun verifyDownloadedApk(apkFile: File, currentVersionCode: Long) {
    val pm = context.packageManager
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val archiveInfo: PackageInfo =
      pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        ?: error("Downloaded file is not a valid Android APK")

    require(archiveInfo.packageName == context.packageName) {
      "APK package mismatch (${archiveInfo.packageName})"
    }
    require(archiveInfo.longVersionCode >= currentVersionCode) {
      "Update build (${archiveInfo.longVersionCode}) is older than installed ($currentVersionCode)"
    }

    val installedSigs =
      pm.getPackageInfo(context.packageName, flags)?.signingInfo?.apkContentsSigners.orEmpty()
    val downloadedSigs = archiveInfo.signingInfo?.apkContentsSigners.orEmpty()
    val installedDigests = installedSigs.map { sha256Hex(it) }.toSet()
    val downloadedDigests = downloadedSigs.map { sha256Hex(it) }.toSet()

    require(installedDigests.isNotEmpty() && downloadedDigests.any { it in installedDigests }) {
      "APK signature does not match your installed DocVault build (debug vs release builds cannot update over each other without uninstalling)."
    }
  }

  private fun sha256Hex(sig: Signature): String {
    return MessageDigest.getInstance("SHA-256")
      .digest(sig.toByteArray())
      .joinToString("") { "%02x".format(it) }
  }

  fun canInstallPackages(): Boolean {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
  }

  fun buildUnknownSourcesPermissionIntent(): Intent {
    return Intent(
      Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
      Uri.parse("package:${context.packageName}"),
    )
  }

  fun launchApkInstaller(activity: Activity, apkFile: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
    val intent =
      Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    activity.startActivity(intent)
  }

  fun clearOldUpdateApks() {
    if (!updatesDir.exists()) return
    updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
  }

  companion object {
    const val DEFAULT_LATEST_RELEASE_URL =
      "https://api.github.com/repos/kunal0230/DocVault/releases/latest"
    const val DEFAULT_RELEASES_PAGE_URL =
      "https://github.com/kunal0230/DocVault/releases"
  }
}
