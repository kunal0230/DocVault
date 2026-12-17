package com.docvault.app.profile

import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.SyncStatus
import com.docvault.app.data.TagItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileExtractorTest {

  private fun sampleDoc(
    id: String,
    title: String,
    category: DocCategory,
    text: String,
    docNumber: String? = null,
    tags: List<String> = emptyList(),
  ) = DocumentItem(
    id = id,
    title = title,
    fileName = "$title.pdf",
    mimeType = "application/pdf",
    category = category,
    extractedText = text,
    localPath = "vault/$id.pdf",
    thumbnailPath = null,
    fileSizeBytes = 1000L,
    sha256 = null,
    docNumber = docNumber,
    notes = "",
    isFavorite = false,
    isSensitive = false,
    driveFileId = null,
    driveMd5 = null,
    driveModifiedTimeMs = null,
    syncStatus = SyncStatus.SYNCED,
    syncError = null,
    createdAtMs = 0L,
    updatedAtMs = 0L,
    tags = tags.map { TagItem(it, it, "#1A73E8") },
  )

  @Test
  fun extractFromDocuments_parsesPassportPanAadhaarAndPortfolio() {
    val docs =
      listOf(
        sampleDoc(
          id = "p1",
          title = "Kunal Passport",
          category = DocCategory.IDENTITY,
          text = "P<INDCHICH<<KUNAL<RAJESH<<<<<<<<<<<<<<\nZ1234567<1IND9905142M3405138<<<<<<<<<<<<<<<0",
          tags = listOf("ID", "Passport"),
        ),
        sampleDoc(
          id = "p2",
          title = "PAN CARD",
          category = DocCategory.IDENTITY,
          text = "INCOME TAX DEPARTMENT\nPermanent Account Number\nABCDE1234F\nFather's Name: RAJESH CHICH",
          tags = listOf("ID", "PAN"),
        ),
        sampleDoc(
          id = "p3",
          title = "Adhaar Card",
          category = DocCategory.IDENTITY,
          text = "UIDAI\n9876 5432 1098\nAddress: Flat 12, MG Road, Pune, Maharashtra 411001",
          tags = listOf("ID", "Aadhaar"),
        ),
        sampleDoc(
          id = "p4",
          title = "IELTS Updated",
          category = DocCategory.EDUCATION,
          text = "IELTS Test Report Form\nOverall Band Score: 7.5\nTRF Number: 25IN123456ABC",
        ),
        sampleDoc(
          id = "p5",
          title = "Technical Portfolio Kunal Chaugule",
          category = DocCategory.WORK,
          text = "kunal@example-mail.org\n+91 9876543210\ngithub.com/kunalc\nlinkedin.com/in/kunalc",
        ),
      )

    val byKey = ProfileExtractor.extractFromDocuments(docs).associateBy { it.fieldKey }

    assertEquals("Kunal Rajesh Chich", byKey["full_name"]?.value)
    assertEquals("Z1234567", byKey["passport_number"]?.value)
    assertEquals("14/05/1999", byKey["dob"]?.value)
    assertEquals("13/05/2034", byKey["passport_expiry"]?.value)
    assertEquals("Male", byKey["gender"]?.value)
    assertEquals("Indian", byKey["nationality"]?.value)
    assertEquals("ABCDE1234F", byKey["pan_number"]?.value)
    assertEquals("Rajesh Chich", byKey["father_name"]?.value)
    assertEquals("9876 5432 1098", byKey["aadhaar_number"]?.value)
    assertEquals("Flat 12, MG Road, Pune, Maharashtra 411001", byKey["address"]?.value)
    assertEquals("7.5", byKey["ielts_overall"]?.value)
    assertEquals("25IN123456ABC", byKey["ielts_trf"]?.value)
    assertEquals("kunal@example-mail.org", byKey["email"]?.value)
    assertEquals("+91 9876543210", byKey["phone"]?.value)
    assertEquals("https://github.com/kunalc", byKey["github"]?.value)
  }
}
