package com.docvault.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BitmapMarginTrimmerTest {

  private val white = 0xFFFFFFFF.toInt()
  private val dark = 0xFF1A2B3C.toInt()

  @Test
  fun findContentBounds_trimsSideAndTopBottomWhiteBorders() {
    val width = 100
    val height = 100
    val bounds =
      BitmapMarginTrimmer.findContentBounds(width, height, step = 1) { x, y ->
        if (x in 15..84 && y in 10..89) dark else white
      }
    assertNotNull(bounds)
    assertEquals(14, bounds!!.left)
    assertEquals(9, bounds.top)
    assertEquals(85, bounds.right)
    assertEquals(90, bounds.bottom)
  }

  @Test
  fun findContentBounds_returnsNullWhenNoBorders() {
    val bounds =
      BitmapMarginTrimmer.findContentBounds(100, 100, step = 1) { _, _ -> dark }
    assertNull(bounds)
  }

  @Test
  fun findContentBounds_returnsNullForBlankWhitePage() {
    val bounds =
      BitmapMarginTrimmer.findContentBounds(100, 100, step = 1) { _, _ -> white }
    assertNull(bounds)
  }

  @Test
  fun findContentBounds_respectsSafetyGuardForTinyContent() {
    val bounds =
      BitmapMarginTrimmer.findContentBounds(100, 100, step = 1) { x, y ->
        if (x in 45..55 && y in 45..55) dark else white
      }
    assertNull(bounds)
  }
}
