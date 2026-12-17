package com.docvault.app.update

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

  @Test
  fun releaseVersionHelperComparesSemverAndBuildCodes() {
    assertTrue(ReleaseVersionHelper.isUpdateAvailable("v1.0.2", "1.0.1", 2L))
    assertTrue(ReleaseVersionHelper.isUpdateAvailable("v1.1.0", "1.0.9", 5L))
    assertTrue(ReleaseVersionHelper.isUpdateAvailable("2.0", "1.9.9", 9L))
    assertTrue(ReleaseVersionHelper.isUpdateAvailable("v1.0.1+3", "1.0.1", 2L))

    assertFalse(ReleaseVersionHelper.isUpdateAvailable("v1.0.1", "1.0.1", 2L))
    assertFalse(ReleaseVersionHelper.isUpdateAvailable("v1.0.0", "1.0.1", 2L))
    assertFalse(ReleaseVersionHelper.isUpdateAvailable("v1.0.1+2", "1.0.1", 2L))
  }

  @Test
  fun privateRepoHandlingAndSlugNormalizationWorkCorrectly() {
    assertEquals("kunal0230/DocVault", ReleaseVersionHelper.normalizeRepoSlug("https://github.com/kunal0230/DocVault.git"))
    assertEquals("kunal0230/DocVault-Releases", ReleaseVersionHelper.normalizeRepoSlug("kunal0230/DocVault-Releases/"))
    assertEquals(ReleaseVersionHelper.DEFAULT_REPO_SLUG, ReleaseVersionHelper.normalizeRepoSlug("invalid"))

    val private404 = ReleaseVersionHelper.interpretHttpFailure(404, "kunal0230/DocVault", hasToken = false)
    assertTrue(private404 is UpdateCheckResult.Error)
    assertTrue((private404 as UpdateCheckResult.Error).message.contains("private"))

    val publicNoRelease404 =
      ReleaseVersionHelper.interpretHttpFailure(
        statusCode = 404,
        repoSlug = "kunal0230/DocVault",
        hasToken = false,
        repoExistsPublicly = true,
      )
    assertTrue(publicNoRelease404 is UpdateCheckResult.Error)
    assertFalse((publicNoRelease404 as UpdateCheckResult.Error).message.contains("private"))

    val denied401 = ReleaseVersionHelper.interpretHttpFailure(401, "kunal0230/DocVault", hasToken = true)
    assertTrue(denied401 is UpdateCheckResult.Error)
    assertTrue((denied401 as UpdateCheckResult.Error).message.contains("401"))

    val releaseAsset =
      GitHubReleaseAsset(
        name = "app-release.apk",
        size = 64_000_000L,
        url = "https://api.github.com/repos/kunal0230/DocVault/releases/assets/99",
        browserDownloadUrl = "https://github.com/kunal0230/DocVault/releases/download/v1.0.2/app-release.apk",
      )
    val debugAsset =
      GitHubReleaseAsset(
        name = "app-debug.apk",
        size = 84_000_000L,
        url = "https://api.github.com/repos/kunal0230/DocVault/releases/assets/100",
        browserDownloadUrl = "https://github.com/kunal0230/DocVault/releases/download/v1.0.2/app-debug.apk",
      )
    val (_, authUrl, usesApi) =
      ReleaseVersionHelper.selectApkAssetDownload(listOf(debugAsset, releaseAsset), hasToken = true, preferDebug = false)
    assertEquals("https://api.github.com/repos/kunal0230/DocVault/releases/assets/99", authUrl)
    assertTrue(usesApi)

    val (_, pubUrl, usesPubApi) =
      ReleaseVersionHelper.selectApkAssetDownload(listOf(debugAsset, releaseAsset), hasToken = false, preferDebug = false)
    assertEquals("https://github.com/kunal0230/DocVault/releases/download/v1.0.2/app-release.apk", pubUrl)
    assertFalse(usesPubApi)

    val (pickedDbg, _, _) =
      ReleaseVersionHelper.selectApkAssetDownload(listOf(releaseAsset, debugAsset), hasToken = false, preferDebug = true)
    assertEquals("app-debug.apk", pickedDbg?.name)
  }

  @Test
  fun jsonParsesGitHubReleaseResponseFromMockServer() = runTest {
    val server = MockWebServer()
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody(
          """
          {
            "tag_name": "v1.0.2",
            "name": "DocVault v1.0.2",
            "body": "- Fixed Motorola lock crash\n- Verified IDs",
            "html_url": "https://github.com/kunal0230/DocVault/releases/tag/v1.0.2",
            "draft": false,
            "prerelease": false,
            "assets": [
              {
                "name": "app-release.apk",
                "size": 67108864,
                "browser_download_url": "https://github.com/kunal0230/DocVault/releases/download/v1.0.2/app-release.apk"
              }
            ]
          }
          """.trimIndent(),
        ),
    )
    server.start()
    try {
      val req = okhttp3.Request.Builder().url(server.url("/repos/kunal0230/DocVault/releases/latest")).build()
      okhttp3.OkHttpClient().newCall(req).execute().use { resp ->
        val parsed = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
          .decodeFromString<GitHubReleaseResponse>(resp.body!!.string())
        assertEquals("v1.0.2", parsed.tagName)
        assertEquals(1, parsed.assets.size)
        assertEquals("app-release.apk", parsed.assets.first().name)
        assertTrue(ReleaseVersionHelper.isUpdateAvailable(parsed.tagName, "1.0.1", 2L))
      }
    } finally {
      server.shutdown()
    }
  }
}
