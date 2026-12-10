// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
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
    composeTestRule.setContent { PolyLoopTheme { ConditionPhotoGroups(photos, onPhoto = onPhoto) } }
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
  fun noTimeIsShownUnderThePhotos() {
    setGroups(listOf(first))

    // In the device's zone, as a time shown by mistake would be.
    val localTime =
        DateTimeFormatter.ofPattern("HH:mm").format(first.takenAt!!.atZone(ZoneId.systemDefault()))
    composeTestRule.onNodeWithText(localTime).assertDoesNotExist()
  }

  @Test
  fun theLabelOfAPhotoNamesItsPhaseThenTheDetailWhenGiven() {
    var withDetail = ""
    var alone = ""
    composeTestRule.setContent {
      withDetail = conditionPhotoLabel(HandoverPhase.RETURN, "2 Dec")
      alone = conditionPhotoLabel(HandoverPhase.PICKUP, null)
    }
    composeTestRule.waitForIdle()

    assertEquals(context.getString(R.string.photo_label_return, "2 Dec"), withDetail)
    assertEquals(context.getString(R.string.photo_label_pickup_alone), alone)
  }
}
