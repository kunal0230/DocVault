package com.docvault.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentClassifierTest {

  @Test
  fun classify_detectsGenericScanWithPanPdfTextAndExtractsPanNumber() {
    val result =
      DocumentClassifier.classify(
        title = "scan_0042",
        fileName = "scan_0042.pdf",
        extractedText = "INCOME TAX DEPARTMENT GOVT OF INDIA Permanent Account Number ABCDE1234F",
      )
    assertEquals(DocCategory.IDENTITY, result.category)
    assertEquals("PAN Card", result.suggestedTitle)
    assertEquals("ABCDE1234F", result.extractedDocNumber)
    assertTrue(result.isLikelySensitive)
    assertTrue(result.suggestedTags.containsAll(listOf("ID", "PAN", "Tax", "KYC")))
  }

  @Test
  fun classify_detectsAdhaarSpellingVariant() {
    val result =
      DocumentClassifier.classify(
        title = "Adhaar Card",
        fileName = "Adhaar_card .pdf",
        extractedText = "Some masked text",
      )
    assertEquals(DocCategory.IDENTITY, result.category)
    assertEquals(listOf("ID", "Aadhaar", "KYC"), result.suggestedTags)
    assertTrue(result.isLikelySensitive)
  }

  @Test
  fun classify_travelInsuranceDoesNotGetPollutedByPolicyFinePrint() {
    val result =
      DocumentClassifier.classify(
        title = "Travel Insurance",
        fileName = "Travel Insurance.pdf",
        extractedText =
          "Overseas Travel Insurance Policy Schedule. Passport number required for claim. " +
            "GST raised on premium receipt. Loss of personal property covered. Medical emergency.",
      )
    assertEquals(DocCategory.TRAVEL, result.category)
    assertEquals(listOf("Travel", "Insurance"), result.suggestedTags)
  }

  @Test
  fun classify_detectsApsPortfolioDomicileAndPassportCleanly() {
    val aps =
      DocumentClassifier.classify(
        title = "Kunal APS",
        fileName = "Kunal_APS.pdf",
        extractedText = "Akademische Prüfstelle APS Certificate University Bachelor CGPA fee paid via bank",
      )
    assertEquals(DocCategory.EDUCATION, aps.category)
    assertEquals(listOf("Education"), aps.suggestedTags)

    val portfolio =
      DocumentClassifier.classify(
        title = "Technical Portfolio Kunal Chaugule",
        fileName = "Technical_Portfolio_Kunal_Chaugule_.pdf",
        extractedText = "Projects Skills GitHub Work Experience",
      )
    assertEquals(DocCategory.WORK, portfolio.category)
    assertEquals(listOf("Work"), portfolio.suggestedTags)

    val domicile =
      DocumentClassifier.classify(
        title = "Domicile",
        fileName = "Domicile.pdf",
        extractedText = "",
      )
    assertEquals(DocCategory.IDENTITY, domicile.category)
    assertEquals(listOf("ID", "Certificate"), domicile.suggestedTags)

    val passport =
      DocumentClassifier.classify(
        title = "Kunal Passport",
        fileName = "Kunal_Passport.pdf",
        extractedText = "",
      )
    assertEquals(DocCategory.IDENTITY, passport.category)
    assertEquals(listOf("ID", "Passport", "Travel"), passport.suggestedTags)
  }

  @Test
  fun classify_detectsBankAndTravelDocs() {
    val bank = DocumentClassifier.classify(title = "HDFC Statement", extractedText = "IFSC code HDFC0001234")
    assertEquals(DocCategory.FINANCE_TAX, bank.category)
    assertTrue("Bank" in bank.suggestedTags)

    val flight = DocumentClassifier.classify(title = "IndiGo Boarding Pass", extractedText = "PNR XYZ123 Flight 6E")
    assertEquals(DocCategory.TRAVEL, flight.category)
    assertTrue("Travel" in flight.suggestedTags)

    val emiratesCamelCase = DocumentClassifier.classify(title = "EmiratesTicket1", fileName = "EmiratesTicket1.pdf")
    assertEquals(DocCategory.TRAVEL, emiratesCamelCase.category)
    assertTrue("Travel" in emiratesCamelCase.suggestedTags)
  }

  @Test
  fun matchesSearch_performsMultiTokenSearchAcrossFieldsAndExtractedText() {
    val doc =
      DocumentItem(
        id = "1",
        title = "Passport",
        fileName = "passport.pdf",
        mimeType = "application/pdf",
        category = DocCategory.IDENTITY,
        extractedText = "Republic of India Ministry of External Affairs Bengaluru",
        localPath = "vault/1.pdf",
        thumbnailPath = null,
        fileSizeBytes = 1000L,
        sha256 = null,
        docNumber = "Z1234567",
        notes = "Valid till 2034",
        isFavorite = true,
        isSensitive = true,
        driveFileId = null,
        driveMd5 = null,
        driveModifiedTimeMs = null,
        syncStatus = SyncStatus.LOCAL_ONLY,
        syncError = null,
        createdAtMs = 0L,
        updatedAtMs = 0L,
        tags = listOf(TagItem("t1", "Travel", "#A142F4"), TagItem("t2", "ID", "#1A73E8")),
      )

    assertTrue(DocumentClassifier.matchesSearch(doc, "travel bengaluru"))
    assertTrue(DocumentClassifier.matchesSearch(doc, "identity 2034"))
    assertTrue(DocumentClassifier.matchesSearch(doc, "Z1234567"))
    assertFalse(DocumentClassifier.matchesSearch(doc, "pan tax"))
  }

  @Test
  fun classify_handlesExpandedTypesWithoutMislabeling() {
    val voter =
      DocumentClassifier.classify(
        title = "scan_99",
        fileName = "scan_99.jpg",
        extractedText = "ELECTION COMMISSION OF INDIA Elector Photo Identity Card EPIC No XYZ1234567",
      )
    assertEquals(DocCategory.IDENTITY, voter.category)
    assertEquals("Voter ID", voter.suggestedTitle)
    assertEquals("XYZ1234567", voter.extractedDocNumber)

    val ration =
      DocumentClassifier.classify(
        title = "Ration Card Family",
        fileName = "Ration_Card_Family.pdf",
      )
    assertEquals(DocCategory.IDENTITY, ration.category)
    assertNull(ration.suggestedTitle)

    val dl =
      DocumentClassifier.classify(
        title = "IMG_552",
        fileName = "IMG_552.jpg",
        extractedText = "DRIVING LICENCE Transport Department MH12 20190012345 COV LMV",
      )
    assertEquals(DocCategory.VEHICLE, dl.category)
    assertEquals("Driving License", dl.suggestedTitle)

    val sperrkonto =
      DocumentClassifier.classify(
        title = "Expatrio Sperrkonto Confirmation",
        fileName = "Expatrio_Sperrkonto.pdf",
      )
    assertEquals(DocCategory.FINANCE_TAX, sperrkonto.category)

    val actionPanPhoto =
      DocumentClassifier.classify(
        title = "PXL 20260925 155727495 ACTION PAN 02 ORIGINAL",
        fileName = "PXL_20260925_155727495.ACTION_PAN-02.ORIGINAL.jpg",
      )
    assertEquals(DocCategory.OTHER, actionPanPhoto.category)
    assertNull(actionPanPhoto.suggestedTitle)
  }
}
