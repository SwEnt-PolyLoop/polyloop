// Made with Claude.

package com.swent.polyloop.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class StarsTest {

  @Test
  fun anAverageRoundsToTheNearestWholeStar() {
    assertEquals(5, 4.8.toStarCount())
    assertEquals(4, 4.4.toStarCount())
    assertEquals(3, 2.5.toStarCount())
    assertEquals(3, 3.0.toStarCount())
  }

  @Test
  fun anAverageOutsideOneToFiveIsKeptInRange() {
    assertEquals(0, (-2.0).toStarCount())
    assertEquals(0, 0.0.toStarCount())
    assertEquals(5, 9.0.toStarCount())
  }

  @Test
  fun notANumberFillsNoStar() {
    assertEquals(0, Double.NaN.toStarCount())
  }

  @Test
  fun infinityFillsNoStar() {
    assertEquals(0, Double.POSITIVE_INFINITY.toStarCount())
    assertEquals(0, Double.NEGATIVE_INFINITY.toStarCount())
  }
}
