package com.docvault.app.profile

import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.SyncStatus
import com.docvault.app.data.TagItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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
  fun verhoeffChecksumValidatesAadhaar() {
    assertTrue(ProfileExtractor.isValidVerhoeff("499118665246"))
    assertFalse(ProfileExtractor.isValidVerhoeff("499118665247"))
    assertFalse(ProfileExtractor.isValidVerhoeff("987654321098"))
  }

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
          text = "INCOME TAX DEPARTMENT\nPermanent Account Number\nName: KUNAL RAJESH CHICH\nABCPC1234F\nFather's Name: RAJESH CHICH\nDOB: 14/05/1999",
          tags = listOf("ID", "PAN"),
        ),
        sampleDoc(
          id = "p3",
          title = "Adhaar Card",
          category = DocCategory.IDENTITY,
          text = "UIDAI\nKunal Rajesh Chich\nDOB: 14/05/1999\n4991 1866 5246\nVID: 9123 4567 8901 2345\nAddress: Flat 12, MG Road, Pune, Maharashtra 411001",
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
          title = "Technical Portfolio Kunal Chich",
          category = DocCategory.WORK,
          text = "kunal@personalmail.org\n+91 9876543210\ngithub.com/kunalc\nlinkedin.com/in/kunalc",
        ),
      )

    val byKey = ProfileExtractor.extractFromDocuments(docs).associateBy { it.fieldKey }

    assertEquals("Kunal Rajesh Chich", byKey["full_name"]?.value)
    assertEquals("Z1234567", byKey["passport_number"]?.value)
    assertEquals("14/05/1999", byKey["dob"]?.value)
    assertEquals("13/05/2034", byKey["passport_expiry"]?.value)
    assertEquals("Male", byKey["gender"]?.value)
    assertEquals("Indian", byKey["nationality"]?.value)
    assertEquals("ABCPC1234F", byKey["pan_number"]?.value)
    assertEquals(ProfileVerificationStatus.VERIFIED, byKey["pan_number"]?.verificationStatus)
    assertEquals("Rajesh Chich", byKey["father_name"]?.value)
    assertEquals("4991 1866 5246", byKey["aadhaar_number"]?.value)
    assertEquals(ProfileVerificationStatus.VERIFIED, byKey["aadhaar_number"]?.verificationStatus)
    assertEquals("9123 4567 8901 2345", byKey["aadhaar_vid"]?.value)
    assertEquals("Flat 12, MG Road, Pune, Maharashtra 411001", byKey["address"]?.value)
    assertEquals("7.5", byKey["ielts_overall"]?.value)
    assertEquals("25IN123456ABC", byKey["ielts_trf"]?.value)
    assertEquals("kunal@personalmail.org", byKey["email"]?.value)
    assertEquals("+91 9876543210", byKey["phone"]?.value)
    assertEquals("https://github.com/kunalc", byKey["github"]?.value)
  }

  @Test
  fun familyMemberDocumentsNeverOverwritePrimaryOwnerIds() {
    val docs =
      listOf(
        // Put mother's & father's cards BEFORE Kunal's cards to prove order independence!
        sampleDoc(
          id = "fam1",
          title = "Manisha Aadhaar",
          category = DocCategory.IDENTITY,
          text = "UIDAI\nManisha Rajendra Chaugule\nDOB: 03/08/1974\n9999 8888 7774\nVID: 9000 1111 2222 3333\nAddress: Family House 1, Pune 411001",
          tags = listOf("ID", "Aadhaar"),
        ),
        sampleDoc(
          id = "fam2",
          title = "PAN Rajendra",
          category = DocCategory.IDENTITY,
          text = "INCOME TAX DEPARTMENT\nPermanent Account Number\nName: RAJENDRA CHAUGULE\nZZZPC9999Z\nDOB: 01/01/1970",
          tags = listOf("ID", "PAN"),
        ),
        sampleDoc(
          id = "fam3",
          title = "Father Aadhaar",
          category = DocCategory.IDENTITY,
          text = "UIDAI\nRajendra Chaugule\nYear of Birth: 1970\n4991 1866 5246",
          tags = listOf("ID", "Aadhaar"),
        ),
        sampleDoc(
          id = "fam4",
          title = "Aadhaar Card 2",
          category = DocCategory.IDENTITY,
          // Neutral title, but OCR shows different holder name & different DOB
          text = "UIDAI\nMadhura Chaugule\nDOB: 22/11/2003\n4991 1866 5246",
          tags = listOf("ID", "Aadhaar"),
        ),
        sampleDoc(
          id = "spon1",
          title = "SPONSORSHIP LETTER",
          category = DocCategory.OTHER,
          text = "support@insurancecorp.com\n+91 9111122222\nSponsor: Rajendra Chaugule",
        ),
        sampleDoc(
          id = "own_pass",
          title = "Kunal Passport",
          category = DocCategory.IDENTITY,
          text = "P<INDCHAUGULE<<KUNAL<RAJENDRA<<<<<<<<<<<<<\nW7654321<1IND0105142M3405138<<<<<<<<<<<<<<<0",
          tags = listOf("ID", "Passport"),
        ),
        sampleDoc(
          id = "own_pan",
          title = "PAN CARD",
          category = DocCategory.IDENTITY,
          text = "INCOME TAX DEPARTMENT\nName: KUNAL RAJENDRA CHAUGULE\nFather's Name: RAJENDRA CHAUGULE\nDOB: 14/05/2001\nABCPC4321K",
          tags = listOf("ID", "PAN"),
        ),
        sampleDoc(
          id = "own_aadhaar",
          title = "Adhaar Card",
          category = DocCategory.IDENTITY,
          text = "UIDAI\nKunal Rajendra Chaugule\nDOB: 14/05/2001\nS/O Rajendra Chaugule\n5432 1098 7652\nAddress: My Home 99, Pune 411038",
          tags = listOf("ID", "Aadhaar"),
        ),
        sampleDoc(
          id = "own_res",
          title = "Kunal Resume",
          category = DocCategory.WORK,
          text = "Kunal Chaugule\nkunalchaugule36@gmail.com\n+91 9822001122",
        ),
      )

    val byKey = ProfileExtractor.extractFromDocuments(docs).associateBy { it.fieldKey }

    assertEquals("ABCPC4321K", byKey["pan_number"]?.value)
    assertEquals("PAN CARD", byKey["pan_number"]?.sourceDocTitle)
    assertEquals("Adhaar Card", byKey["aadhaar_number"]?.sourceDocTitle)
    assertNotEquals("Manisha Aadhaar", byKey["aadhaar_number"]?.sourceDocTitle)
    assertNotEquals("Manisha Aadhaar", byKey["address"]?.sourceDocTitle)
    assertEquals("My Home 99, Pune 411038", byKey["address"]?.value)
    assertEquals("kunalchaugule36@gmail.com", byKey["email"]?.value)
    assertEquals("+91 9822001122", byKey["phone"]?.value)
    assertEquals("14/05/2001", byKey["dob"]?.value)
    assertEquals(ProfileVerificationStatus.VERIFIED, byKey["pan_number"]?.verificationStatus)
  }

  @Test
  fun rejects16DigitVidSubstringAndInvalidVerhoeffAsAadhaar() {
    val docs =
      listOf(
        sampleDoc(
          id = "a1",
          title = "Adhaar Card",
          category = DocCategory.IDENTITY,
          // 9876 5432 1098 fails Verhoeff, and 9123 4567 8901 2345 is a 16-digit VID (must NOT truncate to Aadhaar)
          text = "UIDAI\n9876 5432 1098\nVID: 9123 4567 8901 2345",
          tags = listOf("ID", "Aadhaar"),
        ),
      )

    val byKey = ProfileExtractor.extractFromDocuments(docs).associateBy { it.fieldKey }
    assertFalse(byKey.containsKey("aadhaar_number"))
    assertEquals("9123 4567 8901 2345", byKey["aadhaar_vid"]?.value)
  }
}
