// Made with Claude.

package com.swent.polyloop.utils

import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import com.swent.polyloop.resources.C
import org.junit.Assert.assertTrue

/**
 * Asserts that the offline banner is displayed and sits above the node tagged [firstTag], the
 * screen's first element under it. It compares with that element rather than with the top of the
 * screen because the banner's test tag sits inside its padding, so its bounds do not start at the
 * top.
 */
fun assertOfflineBannerAbove(rule: SemanticsNodeInteractionsProvider, firstTag: String) {
  rule.onNodeWithTag(C.Tag.offline_banner).assertIsDisplayed()
  val banner = rule.onNodeWithTag(C.Tag.offline_banner).getBoundsInRoot()
  val under = rule.onNodeWithTag(firstTag).getBoundsInRoot()
  assertTrue("The offline banner should end above $firstTag", banner.bottom <= under.top)
}

/** Asserts that the offline banner is not shown at all. */
fun assertNoOfflineBanner(rule: SemanticsNodeInteractionsProvider) {
  rule.onNodeWithTag(C.Tag.offline_banner).assertDoesNotExist()
}
