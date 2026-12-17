package com.docvault.app.sync

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempFile

class GoogleDriveApiClientTest {

  private lateinit var server: MockWebServer
  private lateinit var client: GoogleDriveApiClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    val base = server.url("/drive/v3").toString().trimEnd('/')
    val upload = server.url("/upload/drive/v3").toString().trimEnd('/')
    val userInfo = server.url("/userinfo").toString()
    client = GoogleDriveApiClient(baseApiUrl = base, uploadApiUrl = upload, userInfoUrl = userInfo)
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun listFolderFiles_handlesPagination() = runTest {
    server.enqueue(
      MockResponse().setBody(
        """
        {
          "nextPageToken": "page2",
          "files": [
            {"id":"f1","name":"PAN_Card.pdf","mimeType":"application/pdf","md5Checksum":"abc","size":"1024"}
          ]
        }
        """.trimIndent(),
      ),
    )
    server.enqueue(
      MockResponse().setBody(
        """
        {
          "files": [
            {"id":"f2","name":"Aadhaar.jpg","mimeType":"image/jpeg","md5Checksum":"def","size":"2048"}
          ]
        }
        """.trimIndent(),
      ),
    )

    val files = client.listFolderFiles("tok", "folder123")
    assertEquals(2, files.size)
    assertEquals("PAN_Card.pdf", files[0].name)
    assertEquals("Aadhaar.jpg", files[1].name)
    assertEquals("Bearer tok", server.takeRequest().getHeader("Authorization"))
    assertTrue(server.takeRequest().path!!.contains("pageToken=page2"))
  }

  @Test
  fun uploadNewFileMultipart_sendsMetadataAndBytes() = runTest {
    server.enqueue(
      MockResponse().setBody(
        """{"id":"new_drive_id","name":"PAN_Card.pdf","mimeType":"application/pdf","md5Checksum":"123"}""",
      ),
    )
    val tmp = createTempFile("docvault_test_", ".pdf").toFile()
    tmp.writeText("%PDF-1.4 dummy")
    try {
      val uploaded =
        client.uploadNewFileMultipart(
          accessToken = "tok",
          folderId = "folder_abc",
          fileName = "PAN_Card.pdf",
          mimeType = "application/pdf",
          file = tmp,
        )
      assertEquals("new_drive_id", uploaded.id)
      val recorded = server.takeRequest()
      val body = recorded.body.readUtf8()
      assertTrue(recorded.path!!.contains("uploadType=multipart"))
      assertTrue(body.contains("PAN_Card.pdf"))
      assertTrue(body.contains("folder_abc"))
      assertTrue(body.contains("%PDF-1.4 dummy"))
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun downloadFile_throwsDriveApiExceptionOn401() = runTest {
    server.enqueue(
      MockResponse()
        .setResponseCode(401)
        .setBody("""{"error":{"code":401,"message":"Invalid Credentials"}}"""),
    )
    var caught: DriveApiException? = null
    try {
      client.downloadTextFile("expired", "file1")
    } catch (e: DriveApiException) {
      caught = e
    }
    assertEquals(401, caught?.statusCode)
    assertEquals("Invalid Credentials", caught?.message)
  }

  @Test
  fun uploadNewFileMultipart_handlesBlankOrMalformedMimeTypeSafely() = runTest {
    server.enqueue(
      MockResponse().setBody(
        """{"id":"id_2","name":"Doc.bin","mimeType":"application/octet-stream","md5Checksum":"xyz"}""",
      ),
    )
    val tmp = createTempFile("docvault_mime_", ".bin").toFile()
    tmp.writeText("hello")
    try {
      val uploaded =
        client.uploadNewFileMultipart(
          accessToken = "tok",
          folderId = "folder_abc",
          fileName = "Doc.bin",
          mimeType = "not-a-valid-mime",
          file = tmp,
        )
      assertEquals("id_2", uploaded.id)
    } finally {
      tmp.delete()
    }
  }
}
