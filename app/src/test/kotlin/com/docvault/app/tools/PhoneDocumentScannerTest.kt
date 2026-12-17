package com.docvault.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
  fun keywordAndScannerFolderImagesAreSuggested() {
    val panImageScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "PAN_Card_Front.jpg",
        folderPath = "/storage/emulated/0/Pictures",
        mimeType = "image/jpeg",
        sizeBytes = 420_000L,
      )
    val camScannerScore =
      PhoneDocHeuristics.scoreCandidate(
        fileName = "Scan_01.jpg",
        folderPath = "/storage/emulated/0/Documents/CamScanner",
        mimeType = "image/jpeg",
        sizeBytes = 600_000L,
      )

    assertTrue(panImageScore >= 75)
    assertTrue(camScannerScore >= 50)
  }

  @Test
  fun cameraSelfiesAndGenericScreenshotsAreFilteredOut() {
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

    assertEquals(0, pixelPhoto)
    assertEquals(0, genericImg)
    assertEquals(0, screenshot)
    assertEquals(0, gifImage)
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
}
