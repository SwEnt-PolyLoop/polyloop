// Made with Claude.

package com.swent.polyloop.ui.admin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChildAt
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.swent.polyloop.R
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.AdminDecisionSent
import com.swent.polyloop.model.dispute.AdminReview
import com.swent.polyloop.model.dispute.AdminReviewPhoto
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.dispute.PhotoRole
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.io.IOException
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AdminReviewScreenTest {

  // An activity, so that system Back can be pressed through its dispatcher.
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val context
    get() = composeTestRule.activity

  private val now = Instant.parse("2026-12-10T10:00:00Z")
  private val tent =
      AdminReview(
          "tent",
          "Camping tent",
          33,
          listOf(
              AdminReviewPhoto(HandoverPhase.PICKUP, PhotoRole.LENDER, "https://photos.test/1"),
              AdminReviewPhoto(HandoverPhase.RETURN, PhotoRole.BORROWER, "https://photos.test/2"),
          ),
      )
  private val pump = AdminReview("pump", "", 20, emptyList())

  private val connectivity = FakeConnectivityRepository()
  private val disputes =
      FakeDisputeRepository(
          listOf(waiting("tent"), waiting("pump")),
          currentUid = { "admin" },
          clock = { now },
          adminReviews = listOf(tent, pump),
      )

  private fun waiting(rentalId: String) =
      Dispute(rentalId, DisputeStage.ADMIN_REVIEW, emptyList(), escalatesAt = null)

  private fun setScreen() {
    val viewModel = AdminReviewViewModel(disputes, connectivity)
    composeTestRule.setContent { PolyLoopTheme { AdminReviewScreen(viewModel) } }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun openTent() {
    node(C.Tag.admin_review_row_ + "tent").performClick()
    node(C.Tag.admin_review_detail).assertIsDisplayed()
  }

  private fun setSplit(lenderPercent: Int) {
    node(C.Tag.dispute_split_lender_field)
        .performScrollTo()
        .performTextReplacement("$lenderPercent")
  }

  @Test
  fun theQueueShowsEachDisputeWithItsItemAndDeposit() {
    setScreen()

    node(C.Tag.admin_review_row_ + "tent").assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(C.Tag.admin_review_row_ + "pump")
        .assertIsDisplayed()
        .assertTextEquals(
            context.getString(R.string.admin_review_untitled),
            context.getString(R.string.admin_review_deposit, 20),
        )
  }

  @Test
  fun anEmptyQueueSaysThereIsNothingToReview() {
    disputes.adminReviews = emptyList()
    setScreen()

    node(C.Tag.admin_review_empty)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.admin_review_empty))
  }

  @Test
  fun aQueueThatCannotBeReadShowsAnErrorAndRetryReadsItAgain() {
    disputes.failure = IOException("offline")
    setScreen()
    node(C.Tag.admin_review_error).assertIsDisplayed()

    disputes.failure = null
    node(C.Tag.admin_review_retry_button).performClick()

    node(C.Tag.admin_review_row_ + "tent").assertIsDisplayed()
  }

  @Test
  fun theDetailShowsTheItemEachPhotoInItsGroupAndNoPhotosForAnEmptyGroup() {
    setScreen()

    openTent()

    node(C.Tag.admin_review_title).assertTextEquals("Camping tent")
    node(C.Tag.admin_review_deposit)
        .assertTextEquals(context.getString(R.string.admin_review_deposit, 33))
    node(C.Tag.condition_photos_photo_ + "PICKUP_LENDER_0").performScrollTo().assertIsDisplayed()
    node(C.Tag.condition_photos_photo_ + "RETURN_BORROWER_0").performScrollTo().assertIsDisplayed()
    // The borrower's pickup photos and the lender's return photos are missing.
    composeTestRule.onAllNodesWithTag(C.Tag.condition_photos_no_photos).assertCountEquals(2)
  }

  @Test
  fun tappingAPhotoShowsItFullScreenUntilClosed() {
    setScreen()
    openTent()

    node(C.Tag.condition_photos_photo_ + "PICKUP_LENDER_0").performScrollTo().performClick()
    // The admin is not given the day: the label, also read by TalkBack, is the phase alone.
    node(C.Tag.photo_viewer_label)
        .assertTextEquals(context.getString(R.string.photo_label_pickup_alone))
    node(C.Tag.photo_viewer_close).performClick()

    node(C.Tag.photo_viewer).assertDoesNotExist()
  }

  @Test
  fun applyStaysDisabledUntilASplitIsSetThenShowsBothShares() {
    setScreen()
    openTent()
    node(C.Tag.admin_review_apply_button).performScrollTo().assertIsNotEnabled()

    setSplit(50)

    // Each row is a label and an amount; the amount is its second child.
    node(C.Tag.admin_review_lender_gets)
        .onChildAt(1)
        .assertTextEquals(context.getString(R.string.dispute_amount, 17))
    node(C.Tag.admin_review_borrower_gets)
        .onChildAt(1)
        .assertTextEquals(context.getString(R.string.dispute_amount, 16))
    node(C.Tag.admin_review_apply_button).performScrollTo().assertIsEnabled()
  }

  @Test
  fun anEmptiedFieldDisablesApplyUntilANumberIsTyped() {
    setScreen()
    openTent()
    setSplit(50)

    node(C.Tag.dispute_split_borrower_field).performScrollTo().performTextClearance()
    node(C.Tag.admin_review_apply_button).performScrollTo().assertIsNotEnabled()

    node(C.Tag.dispute_split_borrower_field).performScrollTo().performTextInput("20")
    node(C.Tag.admin_review_apply_button).performScrollTo().assertIsEnabled()
    node(C.Tag.dispute_split_lender_field).assertTextEquals("80")
  }

  @Test
  fun applyingAsksFirstThenSendsTheSplitAndReturnsToTheQueueWithoutIt() {
    setScreen()
    openTent()
    setSplit(50)

    node(C.Tag.admin_review_apply_button).performScrollTo().performClick()
    node(C.Tag.admin_review_confirm_dialog).assertIsDisplayed()
    assertTrue(disputes.adminDecisions.isEmpty())
    node(C.Tag.admin_review_confirm_button).performClick()

    assertEquals(mapOf("tent" to AdminDecisionSent("admin", 50)), disputes.adminDecisions)
    node(C.Tag.admin_review_row_ + "tent").assertDoesNotExist()
    node(C.Tag.admin_review_row_ + "pump").assertIsDisplayed()
  }

  @Test
  fun cancellingTheConfirmationSendsNothing() {
    setScreen()
    openTent()
    setSplit(30)

    node(C.Tag.admin_review_apply_button).performScrollTo().performClick()
    node(C.Tag.admin_review_cancel_button).performClick()

    node(C.Tag.admin_review_confirm_dialog).assertDoesNotExist()
    assertTrue(disputes.adminDecisions.isEmpty())
  }

  @Test
  fun aDisputeAnotherAdminDecidedSaysSoAndCannotBeAppliedAgain() {
    setScreen()
    openTent()
    disputes.put(waiting("tent").copy(agreedAt = now))
    setSplit(50)

    node(C.Tag.admin_review_apply_button).performScrollTo().performClick()
    node(C.Tag.admin_review_confirm_button).performClick()

    node(C.Tag.admin_review_apply_error)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.admin_review_already_decided))
    node(C.Tag.admin_review_apply_button).assertIsNotEnabled()
  }

  @Test
  fun aSplitThatFailsToSendSaysSoAndCanBeSentAgain() {
    setScreen()
    openTent()
    setSplit(50)
    disputes.failure = IOException("offline")

    node(C.Tag.admin_review_apply_button).performScrollTo().performClick()
    node(C.Tag.admin_review_confirm_button).performClick()

    node(C.Tag.admin_review_apply_error)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.admin_review_failed))
    node(C.Tag.admin_review_apply_button).assertIsEnabled()
  }

  @Test
  fun offlineTheBannerShowsAndApplyIsDisabled() {
    setScreen()
    openTent()

    connectivity.setOnline(false)
    // The ViewModel hears of it on the main thread, which the test does not wait for by itself.
    composeTestRule.waitUntil(TIMEOUT_MS) {
      composeTestRule.onAllNodesWithTag(C.Tag.offline_banner).fetchSemanticsNodes().isNotEmpty()
    }
    // Checked before typing a split, as the keyboard may then pan the banner off the screen.
    node(C.Tag.offline_banner).assertIsDisplayed()
    setSplit(50)

    node(C.Tag.admin_review_apply_button).performScrollTo().assertIsNotEnabled()
    node(C.Tag.admin_review_offline_hint).performScrollTo().assertIsDisplayed()
  }

  @Test
  fun backAndTheBackArrowReturnToTheQueue() {
    setScreen()
    openTent()
    composeTestRule.runOnUiThread { context.onBackPressedDispatcher.onBackPressed() }
    node(C.Tag.admin_review_row_ + "tent").assertIsDisplayed()

    openTent()
    node(C.Tag.admin_review_back_button).performClick()

    node(C.Tag.admin_review_detail).assertDoesNotExist()
    node(C.Tag.admin_review_row_ + "pump").assertIsDisplayed()
  }

  private companion object {
    const val TIMEOUT_MS = 5_000L
  }
}
