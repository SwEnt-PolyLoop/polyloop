// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoViewerTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun theLabelShowsUnderThePhotoAndDescribesItToTalkBack() {
    composeTestRule.setContent {
      PolyLoopTheme { PhotoViewer("https://photos.test/1", "Pickup", onClose = {}) }
    }

    composeTestRule.onNodeWithTag(C.Tag.photo_viewer_label).assertTextEquals("Pickup")
    composeTestRule.onNodeWithContentDescription("Pickup").assertIsDisplayed()
  }

  @Test
  fun theCloseButtonCallsOnClose() {
    var closed = false
    composeTestRule.setContent {
      PolyLoopTheme { PhotoViewer("https://photos.test/1", "Pickup", onClose = { closed = true }) }
    }

    composeTestRule.onNodeWithTag(C.Tag.photo_viewer_close).performClick()

    assertTrue(closed)
  }
}
