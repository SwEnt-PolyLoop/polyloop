// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.dispute.PhotoRole
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConditionPhotosTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val first =
      ConditionPhoto(
          HandoverPhase.PICKUP,
          PhotoRole.BORROWER,
          "https://photos.test/1",
          Instant.parse("2026-12-10T14:02:00Z"),
      )
  private val second =
      ConditionPhoto(HandoverPhase.PICKUP, PhotoRole.BORROWER, "https://photos.test/2")

  private fun setGroups(photos: List<ConditionPhoto>, onPhoto: (ConditionPhoto) -> Unit = {}) {
    composeTestRule.setContent {
      PolyLoopTheme { ConditionPhotoGroups(photos, zone = ZoneOffset.UTC, onPhoto = onPhoto) }
    }
  }

  @Test
  fun photosOfOneGroupKeepTheirOrderAndATapGivesThePhoto() {
    var tapped: ConditionPhoto? = null
    setGroups(listOf(first, second)) { tapped = it }

    composeTestRule
        .onNodeWithTag(C.Tag.condition_photos_group_ + "PICKUP_BORROWER")
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(C.Tag.condition_photos_photo_ + "PICKUP_BORROWER_1")
        .performClick()

    assertEquals(second, tapped)
    // The three other groups are empty.
    composeTestRule.onAllNodesWithTag(C.Tag.condition_photos_no_photos).assertCountEquals(3)
  }

  @Test
  fun theTimeIsShownUnderAPhotoOnlyWhenKnown() {
    setGroups(listOf(first, second))

    composeTestRule.onNodeWithText("14:02").assertIsDisplayed()
    composeTestRule.onAllNodesWithText(":", substring = true).assertCountEquals(1)
  }

  @Test
  fun theLabelOfAPhotoNamesItsPhaseAndTimeOrIsNullWithoutATime() {
    var withTime: String? = null
    var withoutTime: String? = ""
    composeTestRule.setContent {
      withTime = conditionPhotoLabel(HandoverPhase.RETURN, first.takenAt, ZoneOffset.UTC)
      withoutTime = conditionPhotoLabel(HandoverPhase.PICKUP, null, ZoneOffset.UTC)
    }
    composeTestRule.waitForIdle()

    assertEquals(context.getString(R.string.photo_label_return, "14:02"), withTime)
    assertNull(withoutTime)
  }

  @Test
  fun theViewerHasNoLabelWhenNoneIsGiven() {
    composeTestRule.setContent { PolyLoopTheme { PhotoViewer(first.url, null, onClose = {}) } }

    composeTestRule.onNodeWithTag(C.Tag.photo_viewer).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.photo_viewer_label).assertDoesNotExist()
  }
}
