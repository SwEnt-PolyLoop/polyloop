// Made with Claude.

package com.swent.polyloop.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TextLimitsTest {

  @Test
  fun cutToNeverSplitsAnEmoji() {
    // The camping emoji is two UTF-16 units; a cut after 3 units falls between them.
    assertEquals("ab", "ab\uD83C\uDFD5".cutTo(3))
    assertEquals("ab\uD83C\uDFD5", "ab\uD83C\uDFD5c".cutTo(4))
    assertEquals("abc", "abc".cutTo(3))
  }
}
