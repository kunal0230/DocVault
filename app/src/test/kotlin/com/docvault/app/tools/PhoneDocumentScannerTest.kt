package com.docvault.app.tools

import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentClassifier
import com.docvault.app.data.DocumentItem
import com.docvault.app.data.SyncStatus
import com.docvault.app.data.TagItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDocumentScannerTest {
  @Test
  fun pdfDocumentsAreScoredHighlyAndBoostedByIdentityKeywords() {
    val genericPdfScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "document_123.pdf",
        folderPath = "/storage/emulated/0/Download",
        mimeType = "application/pdf",
        sizeBytes = 250_000L,
      )
    val passportPdfScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "Kunal_Passport_2026.pdf",
        folderPath = "/storage/emulated/0/Download",
        mimeType = "application/pdf",
        sizeBytes = 813_000L,
      )

    assertTrue(genericPdfScore >= 60)
    assertTrue(passportPdfScore > genericPdfScore)
  }

  @Test
  fun keywordAndScannerFolderImagesAndBroadDocumentTypesAreSuggested() {
    val samples =
      listOf(
        "PAN_Card_Front.jpg" to "/storage/emulated/0/Pictures",
        "Driving_License_2026.jpg" to "/storage/emulated/0/Download",
        "Voter_ID_Card.png" to "/storage/emulated/0/Pictures",
        "Ration_Card.jpg" to "/storage/emulated/0/Download",
        "ABHA_Health_Card.png" to "/storage/emulated/0/Pictures",
        "CoWIN_Vaccination_Cert.jpg" to "/storage/emulated/0/Download",
        "Electricity_Bill_Dec.jpg" to "/storage/emulated/0/Download",
        "Expatrio_Sperrkonto.jpg" to "/storage/emulated/0/Download",
        "12th_HSC_Marksheet.jpg" to "/storage/emulated/0/Pictures",
        "Scan_01.jpg" to "/storage/emulated/0/Documents/CamScanner",
      )
    for ((name, folder) in samples) {
      val score =
        PhoneDocHeuristics.scoreCandidate(
          fileName = name,
          folderPath = folder,
          mimeType = "image/jpeg",
          sizeBytes = 420_000L,
        )
      assertTrue("Expected $name to be suggested, got $score", score >= 50)
    }
  }

  @Test
  fun unlabeledCameraShotsAndScreenshotsArePromotedWhenOcrDetectsDocumentText() {
    val selfieScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "PXL_20261210_142311.jpg",
        folderPath = "/storage/emulated/0/DCIM/Camera",
        mimeType = "image/jpeg",
        sizeBytes = 3_200_000L,
        ocrText = "Beach sunset Goa 2026",
      )
    val panPhotoScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "PXL_20261210_142311.jpg",
        folderPath = "/storage/emulated/0/DCIM/Camera",
        mimeType = "image/jpeg",
        sizeBytes = 1_400_000L,
        ocrText = "INCOME TAX DEPARTMENT GOVT OF INDIA Permanent Account Number ABCDE1234F",
      )
    val aadhaarScreenshotScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "Screenshot_20261210-110200.png",
        folderPath = "/storage/emulated/0/Pictures/Screenshots",
        mimeType = "image/png",
        sizeBytes = 900_000L,
        ocrText = "Unique Identification Authority of India Government of India Aadhaar 4829 7310 5521",
      )
    val flightScreenshotScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "Screenshot_20261210-110300.png",
        folderPath = "/storage/emulated/0/Pictures/Screenshots",
        mimeType = "image/png",
        sizeBytes = 650_000L,
        ocrText = "Boarding Pass IndiGo PNR XYZ123 Departure Time 06:30",
      )

    assertEquals(0, selfieScore)
    assertTrue(panPhotoScore >= 85)
    assertTrue(aadhaarScreenshotScore >= 85)
    assertTrue(flightScreenshotScore >= 75)
  }

  @Test
  fun cameraSelfiesAndGenericScreenshotsWithoutOcrAreFilteredOut() {
    val pixelPhoto =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "PXL_20261210_142311.jpg",
        folderPath = "/storage/emulated/0/DCIM/Camera",
        mimeType = "image/jpeg",
        sizeBytes = 3_200_000L,
      )
    val genericImg =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "IMG_20260511_180000.jpg",
        folderPath = "/storage/emulated/0/DCIM/Camera",
        mimeType = "image/jpeg",
        sizeBytes = 2_400_000L,
      )
    val screenshot =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "Screenshot_20261210-110200.png",
        folderPath = "/storage/emulated/0/Pictures/Screenshots",
        mimeType = "image/png",
        sizeBytes = 900_000L,
      )
    val gifImage =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "aadhaar_funny.gif",
        folderPath = "/storage/emulated/0/Download",
        mimeType = "image/gif",
        sizeBytes = 120_000L,
      )

    val pixelActionPan =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "PXL_20260925_155727495.ACTION_PAN-02.ORIGINAL.jpg",
        folderPath = "/storage/emulated/0/DCIM/Camera",
        mimeType = "image/jpeg",
        sizeBytes = 3_600_000L,
      )
    val pixelActionPanWithNoise =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "PXL_20260925_155727495.ACTION_PAN-02.ORIGINAL.jpg",
        folderPath = "/storage/emulated/0/DCIM/Camera",
        mimeType = "image/jpeg",
        sizeBytes = 3_600_000L,
        ocrText = "KA 01 AB",
      )

    assertEquals(0, pixelActionPan)
    assertEquals(0, pixelActionPanWithNoise)
    assertEquals(0, pixelPhoto)
    assertEquals(0, genericImg)
    assertEquals(0, screenshot)
    assertEquals(0, gifImage)
  }

  @Test
  fun advancedOcrDeduplicationMatchesSameIdOrContentWithoutFalsePositives() {
    val vaultPan =
      fakeVaultDoc(
        id = "doc-pan",
        title = "PAN Card",
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "PAN"),
        docNumber = "ABCDE1234F",
        extractedText = "INCOME TAX DEPARTMENT GOVT OF INDIA Kunal Chaugule Permanent Account Number ABCDE1234F",
        sha256 = "sha-pan-1",
      )
    val vaultAadhaar =
      fakeVaultDoc(
        id = "doc-aadhaar",
        title = "Aadhaar Card",
        category = DocCategory.IDENTITY,
        tags = listOf("ID", "Aadhaar"),
        docNumber = "4829 7310 5521",
        extractedText = "Unique Identification Authority of India Mera Aadhaar 4829 7310 5521 Kunal Chaugule",
        sha256 = "sha-aadhaar-1",
      )
    val vaultInvoice =
      fakeVaultDoc(
        id = "doc-inv",
        title = "Apple Care Invoice",
        category = DocCategory.BILLS,
        tags = listOf("Bills"),
        docNumber = null,
        extractedText = "Tax Invoice Number INV9988122 Apple India Pvt Ltd Macbook Pro Serial C02XY1234 Total Payable 149900",
        sha256 = "sha-inv-1",
      )

    val index = AdvancedOcrDuplicateMatcher.buildIndex(listOf(vaultPan, vaultAadhaar, vaultInvoice))

    // 1) Different file hash + generic camera filename, but OCR detects same PAN card
    val panPhotoOcr = "INCOME TAX DEPARTMENT Permanent Account Number ABCDE1234F Kunal"
    val panClassified = DocumentClassifier.classify(title = "IMG 20261217", fileName = "IMG_20261217.jpg", extractedText = panPhotoOcr)
    val panDup =
      AdvancedOcrDuplicateMatcher.findMatch(
        indexedVault = index,
        candidateSha256 = "different-sha",
        candidateName = "IMG_20261217.jpg",
        candidateSizeBytes = 750_000L,
        candidateOcrText = panPhotoOcr,
        candidateClassified = panClassified,
      )
    assertNotNull(panDup)
    assertEquals("doc-pan", panDup!!.matchedDoc.id)

    // 2) Different file hash + screenshot filename, OCR detects same Aadhaar 12 digits
    val aadhaarShotOcr = "UIDAI Government of India Aadhaar No 482973105521 Kunal Chaugule"
    val aadhaarClassified = DocumentClassifier.classify(title = "Screenshot", fileName = "Screenshot_1.png", extractedText = aadhaarShotOcr)
    val aadhaarDup =
      AdvancedOcrDuplicateMatcher.findMatch(
        indexedVault = index,
        candidateSha256 = "different-sha-2",
        candidateName = "Screenshot_1.png",
        candidateSizeBytes = 512_000L,
        candidateOcrText = aadhaarShotOcr,
        candidateClassified = aadhaarClassified,
      )
    assertNotNull(aadhaarDup)
    assertEquals("doc-aadhaar", aadhaarDup!!.matchedDoc.id)

    // 3) Re-exported invoice PDF matched by OCR text containment & invoice code
    val invOcr = "Tax Invoice INV9988122 Apple India Pvt Ltd Macbook Pro Serial C02XY1234 Total Payable"
    val invClassified = DocumentClassifier.classify(title = "Document 4", fileName = "Document_4.pdf", extractedText = invOcr)
    val invDup =
      AdvancedOcrDuplicateMatcher.findMatch(
        indexedVault = index,
        candidateSha256 = "different-sha-3",
        candidateName = "Document_4.pdf",
        candidateSizeBytes = 123_000L,
        candidateOcrText = invOcr,
        candidateClassified = invClassified,
      )
    assertNotNull(invDup)
    assertEquals("doc-inv", invDup!!.matchedDoc.id)

    // 4) ITR tax return mentioning user's PAN must NOT be falsely flagged as duplicate of PAN Card
    val itrOcr = "Indian Income Tax Return Verification Form ITR-V Assessment Year 2026-27 Acknowledgement 884412990 PAN ABCDE1234F Total Income 950000"
    val itrClassified = DocumentClassifier.classify(title = "ITR 2026", fileName = "ITR_2026.pdf", extractedText = itrOcr)
    val itrDup =
      AdvancedOcrDuplicateMatcher.findMatch(
        indexedVault = index,
        candidateSha256 = "different-sha-4",
        candidateName = "ITR_2026.pdf",
        candidateSizeBytes = 310_000L,
        candidateOcrText = itrOcr,
        candidateClassified = itrClassified,
      )
    assertNull(itrDup)
  }

  @Test
  fun sizeLimitsAndIgnoredPathsAreRespected() {
    val tinyIcon =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "aadhaar.png",
        folderPath = "/storage/emulated/0/Download",
        mimeType = "image/png",
        sizeBytes = 2_048L,
      )
    val oversizedFile =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "backup.pdf",
        folderPath = "/storage/emulated/0/Download",
        mimeType = "application/pdf",
        sizeBytes = 80L * 1024L * 1024L,
      )

    assertEquals(0, tinyIcon)
    assertEquals(0, oversizedFile)

    assertTrue(PhoneDocHeuristics.isIgnoredPath("/storage/emulated/0/dcim/.thumbnails/123.jpg"))
    assertTrue(PhoneDocHeuristics.isIgnoredPath("/storage/emulated/0/android/data/com.app/file.pdf"))
    assertTrue(PhoneDocHeuristics.isIgnoredPath("/storage/emulated/0/whatsapp/media/whatsapp stickers/stk.webp"))
    assertFalse(PhoneDocHeuristics.isIgnoredPath("/storage/emulated/0/download/passport.pdf"))
  }

  private fun fakeVaultDoc(
    id: String,
    title: String,
    category: DocCategory,
    tags: List<String>,
    docNumber: String?,
    extractedText: String,
    sha256: String,
  ): DocumentItem {
    return DocumentItem(
      id = id,
      title = title,
      fileName = "$title.pdf",
      mimeType = "application/pdf",
      category = category,
      extractedText = extractedText,
      localPath = "vault/$id.pdf",
      thumbnailPath = null,
      fileSizeBytes = 500_000L,
      sha256 = sha256,
      docNumber = docNumber,
      notes = "",
      isFavorite = false,
      isSensitive = true,
      driveFileId = null,
      driveMd5 = null,
      driveModifiedTimeMs = null,
      syncStatus = SyncStatus.LOCAL_ONLY,
      syncError = null,
      createdAtMs = 0L,
      updatedAtMs = 0L,
      tags = tags.mapIndexed { idx, name -> TagItem("t$idx", name, "#1A73E8") },
    )
  }
}
