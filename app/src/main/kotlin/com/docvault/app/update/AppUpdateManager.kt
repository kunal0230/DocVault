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
  val url: String = "",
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
  val usesApiAssetEndpoint: Boolean = false,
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

  fun normalizeRepoSlug(raw: String): String {
    val cleaned =
      raw.trim()
        .removePrefix("https://github.com/")
        .removePrefix("http://github.com/")
        .removeSuffix(".git")
        .trim('/')
    return if (Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$").matches(cleaned)) {
      cleaned
    } else {
      DEFAULT_REPO_SLUG
    }
  }

  const val DEFAULT_REPO_SLUG = "kunal0230/DocVault"

  fun interpretHttpFailure(
    statusCode: Int,
    repoSlug: String,
    hasToken: Boolean,
    repoExistsPublicly: Boolean = false,
  ): UpdateCheckResult {
    if (statusCode == 401 || statusCode == 403) {
      return UpdateCheckResult.Error(
        "GitHub access denied (HTTP $statusCode). Verify your GitHub token in Update Source.",
      )
    }
    if (statusCode == 404) {
      val msg =
        when {
          repoExistsPublicly -> "No published GitHub release found in '$repoSlug' yet."
          !hasToken ->
            "No release found for '$repoSlug'. Either no release is published yet or the repo is private (add a token in Update Source if private)."
          else -> "No published GitHub release found in '$repoSlug' yet."
        }
      return UpdateCheckResult.Error(msg)
    }
    return UpdateCheckResult.Error("GitHub check failed (HTTP $statusCode)")
  }

  fun selectApkAssetDownload(
    assets: List<GitHubReleaseAsset>,
    hasToken: Boolean,
    preferDebug: Boolean = false,
  ): Triple<GitHubReleaseAsset?, String?, Boolean> {
    val apks =
      assets.filter { asset ->
        asset.name.endsWith(".apk", ignoreCase = true) &&
          (asset.browserDownloadUrl.startsWith("https://", ignoreCase = true) ||
            asset.url.startsWith("https://", ignoreCase = true))
      }
    val apkAsset =
      if (preferDebug) {
        apks.firstOrNull { it.name.contains("debug", ignoreCase = true) } ?: apks.firstOrNull()
      } else {
        apks.firstOrNull { it.name.contains("release", ignoreCase = true) } ?: apks.firstOrNull()
      }
    val useApiEndpoint =
      hasToken && apkAsset != null && apkAsset.url.startsWith("https://", ignoreCase = true)
    val chosenUrl = if (useApiEndpoint) apkAsset.url else apkAsset?.browserDownloadUrl
    return Triple(apkAsset, chosenUrl, useApiEndpoint)
  }
}

class AppUpdateManager(
  private val context: Context,
  private val latestReleaseUrlOverride: String? = null,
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
    repoSlug: String = ReleaseVersionHelper.DEFAULT_REPO_SLUG,
    authToken: String? = null,
    currentVersionName: String = BuildConfig.VERSION_NAME,
    currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
  ): UpdateCheckResult =
    withContext(Dispatchers.IO) {
      try {
        val cleanSlug = ReleaseVersionHelper.normalizeRepoSlug(repoSlug)
        val endpoint =
          latestReleaseUrlOverride
            ?: "https://api.github.com/repos/$cleanSlug/releases/latest"
        val cleanToken = authToken?.trim()?.takeIf { it.isNotBlank() }

        val reqBuilder =
          Request.Builder()
            .url(endpoint)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "DocVault-Android/$currentVersionName")
            .get()
        if (cleanToken != null) {
          reqBuilder.header("Authorization", "Bearer $cleanToken")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
          if (!resp.isSuccessful) {
            val repoPublic =
              resp.code == 404 &&
                latestReleaseUrlOverride == null &&
                checkRepoPubliclyAccessible(cleanSlug, cleanToken)
            return@withContext ReleaseVersionHelper.interpretHttpFailure(
              statusCode = resp.code,
              repoSlug = cleanSlug,
              hasToken = cleanToken != null,
              repoExistsPublicly = repoPublic,
            )
          }
          val body = resp.body?.string().orEmpty()
          val release = json.decodeFromString<GitHubReleaseResponse>(body)
          if (release.draft || release.prerelease || release.tagName.isBlank()) {
            return@withContext UpdateCheckResult.UpToDate(currentVersionName)
          }
          if (!ReleaseVersionHelper.isUpdateAvailable(release.tagName, currentVersionName, currentVersionCode)) {
            return@withContext UpdateCheckResult.UpToDate(currentVersionName)
          }
          val (apkAsset, chosenUrl, useApiEndpoint) =
            ReleaseVersionHelper.selectApkAssetDownload(
              assets = release.assets,
              hasToken = cleanToken != null,
              preferDebug = BuildConfig.DEBUG,
            )

          UpdateCheckResult.UpdateAvailable(
            AppUpdateInfo(
              versionTag = release.tagName,
              releaseTitle = release.name.ifBlank { release.tagName },
              releaseNotes = release.body.trim(),
              releasePageUrl = release.htmlUrl.ifBlank { "https://github.com/$cleanSlug/releases" },
              apkFileName = apkAsset?.name,
              apkDownloadUrl = chosenUrl,
              apkSizeBytes = apkAsset?.size ?: 0L,
              usesApiAssetEndpoint = useApiEndpoint,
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
    authToken: String? = null,
    usesApiAssetEndpoint: Boolean = false,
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
      val cleanToken = authToken?.trim()?.takeIf { it.isNotBlank() }

      try {
        val reqBuilder =
          Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", "DocVault-Android/${BuildConfig.VERSION_NAME}")
            .get()
        if (usesApiAssetEndpoint || cleanToken != null && downloadUrl.startsWith("https://api.github.com/")) {
          reqBuilder.header("Accept", "application/octet-stream")
          if (cleanToken != null) {
            reqBuilder.header("Authorization", "Bearer $cleanToken")
          }
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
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

  private fun checkRepoPubliclyAccessible(repoSlug: String, token: String?): Boolean {
    return runCatching {
      val req =
        Request.Builder()
          .url("https://api.github.com/repos/$repoSlug")
          .header("Accept", "application/vnd.github+json")
          .header("User-Agent", "DocVault-Android/${BuildConfig.VERSION_NAME}")
          .apply {
            if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
          }
          .get()
          .build()
      httpClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)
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
      "APK signature mismatch: installed app and GitHub APK were signed with different keys (debug vs release)."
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
