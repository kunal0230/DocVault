package com.docvault.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentNameHelperTest {

  @Test
  fun smartTitleFromFileName_formatsAcronymsAndSeparators() {
    assertEquals("PAN Card 2026", DocumentNameHelper.smartTitleFromFileName("pan_card-2026.pdf"))
    assertEquals("Aadhaar Front", DocumentNameHelper.smartTitleFromFileName("aadhar_front.jpg"))
    assertEquals("DL Copy", DocumentNameHelper.smartTitleFromFileName("dl-copy.png"))
  }

  @Test
  fun sanitizeFileName_addsMatchingExtension() {
    assertEquals("PAN_Card.pdf", DocumentNameHelper.sanitizeFileName("PAN Card", "application/pdf"))
    assertEquals("Aadhaar_Card.jpg", DocumentNameHelper.sanitizeFileName("Aadhaar Card", "image/jpeg"))
    assertEquals("Scan.png", DocumentNameHelper.sanitizeFileName("Scan.png", "image/png"))
  }

  @Test
  fun suggestTagNames_detectsIndianAndTravelDocuments() {
    assertEquals(listOf("ID", "PAN", "Tax", "KYC"), DocumentNameHelper.suggestTagNames("PAN Card"))
    assertEquals(listOf("ID", "Aadhaar", "KYC"), DocumentNameHelper.suggestTagNames("Aadhaar Card"))
    assertEquals(listOf("ID", "Passport", "Travel"), DocumentNameHelper.suggestTagNames("Indian Passport"))
    assertEquals(listOf("ID", "Vehicle"), DocumentNameHelper.suggestTagNames("Driving License"))
  }

  @Test
  fun isSupportedMimeType_acceptsImagesAndPdfsOnly() {
    assertTrue(DocumentNameHelper.isSupportedMimeType("application/pdf"))
    assertTrue(DocumentNameHelper.isSupportedMimeType("image/jpeg"))
    assertTrue(DocumentNameHelper.isSupportedMimeType("image/png"))
    assertFalse(DocumentNameHelper.isSupportedMimeType("video/mp4"))
    assertFalse(DocumentNameHelper.isSupportedMimeType(null))
  }
}
