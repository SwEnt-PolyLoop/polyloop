// Made with Claude.

package com.swent.polyloop.e2e

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.R
import com.swent.polyloop.model.dispute.DisputeFields
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.handover.HandoverFields
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.rental.RentalFields
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.navigation.Screen
import com.swent.polyloop.utils.FirebaseEmulator
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.Test
import org.junit.runner.RunWith

/** An open dispute, followed by the borrower from My rentals to the Dispute screen. */
@RunWith(AndroidJUnit4::class)
class DisputeEndToEndTest : EndToEndTestBase() {

  @Test
  fun anOpenDisputeKeepsTheChatOpenAndShowsTheLendersProposalAndBothPartiesPhotos() {
    seedProfile(lenderId, LENDER_NAME)
    val listing = seedListing()
    val uid = signInWithoutTheUi()
    val rentalId =
        seedRental(
            listing,
            uid,
            USER_NAME,
            LENDER_NAME,
            firstDay,
            firstDay.plusDays(1),
            RentalStatus.DISPUTED,
            extra = mapOf(RentalFields.DEPOSIT to DEPOSIT),
        )
    seedDispute(rentalId)
    seedPhoto(rentalId, lenderId, HandoverPhase.PICKUP)
    seedPhoto(rentalId, uid, HandoverPhase.RETURN)
    setApp()
    val row = C.Tag.my_rentals_row_ + rentalId

    // My rentals: the rental shows as disputed and opens Rental detail.
    openFromMenu(Screen.MyRentals)
    composeTestRule.onNodeWithTag(C.Tag.my_rentals_tab_borrowing).performClick()
    waitForTag(row)
    inNode(row, C.Tag.my_rentals_row_status)
        .assertTextEquals(context.getString(R.string.rental_status_disputed))
    composeTestRule.onNodeWithTag(row).performClick()

    // Rental detail: the chat stays open during the dispute; Back returns to the rental.
    waitForText(C.Tag.rental_detail_title, listing.title)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_chat_button).performScrollTo().performClick()
    waitForText(C.Tag.chat_header_item, listing.title)
    assertRoute(Screen.Chat)
    pressBack()
    assertRoute(Screen.RentalDetail)

    // The main action opens the dispute. It is pinned at the bottom of the screen, outside the
    // scrolling content: no scroll first.
    waitUntilEnabled(C.Tag.rental_detail_action_button)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_action_button).performClick()

    // Dispute: the item and deposit, the lender's split to answer, and the days left to settle.
    waitForTag(C.Tag.dispute_proposal_card)
    assertRoute(Screen.Dispute)
    composeTestRule
        .onNodeWithTag(C.Tag.dispute_item_deposit)
        .assertTextEquals(context.getString(R.string.dispute_item_deposit, listing.title, DEPOSIT))
    composeTestRule
        .onNodeWithTag(C.Tag.dispute_proposal_title)
        .assertTextEquals(context.getString(R.string.dispute_they_propose, LENDER_NAME))
    val split =
        context.getString(R.string.dispute_history_split, LENDER_PERCENT, 100 - LENDER_PERCENT)
    waitFor(hasText(split) and hasAnyAncestor(hasTestTag(C.Tag.dispute_history_row)))
    composeTestRule.onNodeWithTag(C.Tag.dispute_accept_button).assertIsEnabled()
    composeTestRule.onNodeWithTag(C.Tag.dispute_counter_button).assertIsEnabled()
    composeTestRule
        .onNodeWithTag(C.Tag.dispute_escalation)
        .performScrollTo()
        .assertTextEquals(
            context.resources.getQuantityString(
                R.plurals.dispute_auto_escalates,
                DAYS_LEFT.toInt(),
                DAYS_LEFT.toInt(),
            )
        )
    composeTestRule.onNodeWithTag(C.Tag.dispute_escalate_button).assertIsEnabled()
    // Accepting, countering and escalating call Cloud Functions: not covered yet.

    // The evidence: the lender's pickup photo and my return photo, each in its group; a tap shows
    // it full screen with the day it was taken, until closed.
    val lenderPickup = C.Tag.condition_photos_photo_ + "PICKUP_LENDER_0"
    waitForTag(lenderPickup)
    waitForTag(C.Tag.condition_photos_photo_ + "RETURN_BORROWER_0")
    // performScrollTo only scrolls the photo row, not the screen: bring the group into view first.
    composeTestRule.onNodeWithTag(C.Tag.condition_photos_group_ + "PICKUP_LENDER").performScrollTo()
    composeTestRule.onNodeWithTag(lenderPickup).performScrollTo().performClick()
    val day = formatDay(photoTakenAt.atZone(ZoneId.systemDefault()).toLocalDate())
    waitForTag(C.Tag.photo_viewer)
    composeTestRule
        .onNodeWithTag(C.Tag.photo_viewer_label)
        .assertTextEquals(context.getString(R.string.photo_label_pickup, day))
    composeTestRule.onNodeWithTag(C.Tag.photo_viewer_close).performClick()
    waitForNone(hasTestTag(C.Tag.photo_viewer))
    assertRoute(Screen.Dispute)
  }

  /** When the seeded condition photos were taken. */
  private val photoTakenAt = Instant.parse("2026-12-01T14:02:00Z")

  /**
   * A condition photo of [rentalId] taken by [takenBy] in [phase], as the upload queue writes it.
   */
  private fun seedPhoto(rentalId: String, takenBy: String, phase: HandoverPhase) {
    val path =
        "${HandoverFields.RENTALS}/$rentalId/${HandoverFields.PHOTOS}/${takenBy}_${phase.name}_0"
    FirebaseEmulator.createDocumentAsAdmin(
        path,
        mapOf(
            HandoverFields.TAKEN_BY to takenBy,
            HandoverFields.PHASE to phase.name,
            HandoverFields.TAKEN_AT to timestamp(photoTakenAt),
            HandoverFields.URL to "https://photos.test/${takenBy}_${phase.name}",
        ),
    )
    trackDocument(path)
  }

  /**
   * The dispute of [rentalId] in direct settlement, with the lender's proposal, as the Cloud
   * Functions write it. It escalates by itself in a little less than [DAYS_LEFT] days, which the
   * screen rounds up.
   */
  private fun seedDispute(rentalId: String) {
    val path = "${DisputeFields.COLLECTION}/$rentalId"
    val now = Instant.now()
    FirebaseEmulator.createDocumentAsAdmin(
        path,
        mapOf(
            DisputeFields.STAGE to DisputeStage.SETTLE.name,
            DisputeFields.PROPOSALS to
                listOf(
                    mapOf(
                        DisputeFields.PROPOSAL_AUTHOR_ID to lenderId,
                        DisputeFields.PROPOSAL_LENDER_PERCENT to LENDER_PERCENT,
                        DisputeFields.PROPOSAL_CREATED_AT to timestamp(now),
                    )
                ),
            DisputeFields.ESCALATES_AT to
                timestamp(now.plus(Duration.ofDays(DAYS_LEFT)).minus(Duration.ofHours(1))),
            DisputeFields.ESCALATED_BY to null,
            DisputeFields.AGREED_AT to null,
        ),
    )
    trackDocument(path)
  }

  private companion object {
    const val DEPOSIT = 40
    const val LENDER_PERCENT = 70
    const val DAYS_LEFT = 10L
  }
}
