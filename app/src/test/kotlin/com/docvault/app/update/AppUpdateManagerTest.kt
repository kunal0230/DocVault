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
