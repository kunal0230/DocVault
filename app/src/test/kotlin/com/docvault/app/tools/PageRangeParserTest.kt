package com.docvault.app.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class PageRangeParserTest {

  @Test
  fun parseOneBased_blankInputSelectsAllPages() {
    assertEquals(listOf(0, 1, 2), PageRangeParser.parseOneBased("", 3))
    assertEquals(listOf(0, 1), PageRangeParser.parseOneBased("   ", 2))
  }

  @Test
  fun parseOneBased_parsesSinglePagesAndRangesWithoutDuplicates() {
    assertEquals(listOf(0, 2, 3, 4), PageRangeParser.parseOneBased("1, 3-5", 6))
    assertEquals(listOf(1, 2, 3), PageRangeParser.parseOneBased("4-2, 3", 5))
  }

  @Test
  fun parseOneBased_ignoresOutOfRangeTokens() {
    assertEquals(listOf(0, 2), PageRangeParser.parseOneBased("1, 99, abc, 3", 4))
  }

  @Test
  fun watermarkTextSanitizer_handlesUnicodeAndEmojisSafely() {
    assertEquals("FOR KYC - ONLY", WatermarkTextSanitizer.toWinAnsiSafe("FOR KYC • ONLY 🔒"))
    assertEquals("DOCVAULT", WatermarkTextSanitizer.toWinAnsiSafe("🔒🔑"))
  }
}
