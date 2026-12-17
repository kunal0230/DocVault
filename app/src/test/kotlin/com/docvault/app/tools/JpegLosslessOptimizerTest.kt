package com.docvault.app.tools

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class JpegLosslessOptimizerTest {

  @Test
  fun stripExtraMetadata_removesApp2AndComWhilePreservingApp1AndScanData() {
    val buf = ByteArrayOutputStream()
    // SOI
    buf.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
    // APP1 (EXIF orientation) - keep! (length = 6 => 2 len bytes + 4 data bytes)
    buf.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, 0x06, 0x45, 0x78, 0x69, 0x66))
    // APP2 (ICC profile bloat) - strip! (length = 8)
    buf.write(byteArrayOf(0xFF.toByte(), 0xE2.toByte(), 0x00, 0x08, 1, 2, 3, 4, 5, 6))
    // COM (comment) - strip! (length = 5)
    buf.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x05, 65, 66, 67))
    // SOS + scan data + EOI - keep verbatim!
    val scanTail = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x03, 0x01, 0x42, 0xFF.toByte(), 0xD9.toByte())
    buf.write(scanTail)

    val original = buf.toByteArray()
    val stripped = JpegLosslessOptimizer.stripExtraMetadata(original)

    assertTrue(stripped.size < original.size)
    // Expected: SOI + APP1 + scanTail
    val expected =
      byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xE1.toByte(), 0x00, 0x06, 0x45, 0x78, 0x69, 0x66,
      ) + scanTail
    assertArrayEquals(expected, stripped)
  }

  @Test
  fun stripExtraMetadata_returnsInputUnchangedIfNotJpeg() {
    val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
    assertArrayEquals(pngHeader, JpegLosslessOptimizer.stripExtraMetadata(pngHeader))
  }
}
