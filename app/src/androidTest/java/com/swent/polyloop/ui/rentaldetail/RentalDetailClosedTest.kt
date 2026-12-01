// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Closed state of Rental detail (Figma frame 13.05-closed and its dispute variant). */
@RunWith(AndroidJUnit4::class)
class RentalDetailClosedTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val closed =
      RentalDetailUiState(
          itemTitle = "Ski helmet, size M",
          status = RentalStatus.CLOSED,
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
          rentalPrice = 120,
          // Set so that a meeting point or the request's pickup area would show if drawn.
          pickupArea = "Ecublens",
          pickupPoint = MapPoint(latitude = 46.52, longitude = 6.57),
          pickupAddress = "Route Cantonale 1, Ecublens",
          returnAddress = "Rue de Lausanne 10, Renens",
          otherPerson = OtherPerson("lea", "Léa", averageRating = 4.6, reviewCount = 5),
          deposit = 60,
          lateFees = 17,
          // 09:15 in Zurich on 9 Oct.
          closedAt = Instant.parse("2026-10-09T07:15:00Z"),
          closedBy = ClosedBy.RETURN_OK,
      )

  private val closedByDispute = closed.copy(closedBy = ClosedBy.DISPUTE)

  private val closedByUnknown = closed.copy(closedBy = null)

  private var chatClicks = 0
  // Every callback but Chat: a closed rental has no bottom button and no cancel row to call them.
  private val otherClicks = mutableListOf<String>()

  private fun setContent(state: RentalDetailUiState = closed) {
    composeTestRule.setContent {
      RentalDetailContent(
          uiState = state,
          onRetry = { otherClicks += "retry" },
          onChatClick = { chatClicks++ },
          onPersonClick = { otherClicks += "person" },
          onStartPickupClick = { otherClicks += "startPickup" },
          onStartReturnClick = { otherClicks += "startReturn" },
          onViewDisputeClick = { otherClicks += "viewDispute" },
          onCheckItemClick = { otherClicks += "checkItem" },
          onCancelClick = { otherClicks += "cancel" },
          onReviewRequestClick = { otherClicks += "reviewRequest" },
          today = LocalDate.of(2026, 10, 10),
          zone = ZoneId.of("Europe/Zurich"),
          // English is fixed so the expected dates pass on an emulator in any language.
          locale = Locale.ENGLISH,
      )
    }
  }

  private fun assertShown(tag: String, text: String) {
    composeTestRule
        .onNodeWithTag(tag, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(text)
  }

  private fun assertAbsent(tag: String) {
    composeTestRule.onNodeWithTag(tag, useUnmergedTree = true).assertDoesNotExist()
  }

  @Test
  fun theStripReachesAllFourStagesWithClosedCurrent() {
    setContent()

    composeTestRule
        .onAllNodesWithTag(C.Tag.rental_detail_stage_reached, useUnmergedTree = true)
        .assertCountEquals(4)
    assertShown(
        C.Tag.rental_detail_stage_current,
        context.getString(R.string.rental_detail_stage_closed),
    )
  }

  @Test
  fun theBadgeSaysClosed() {
    setContent()

    assertShown(C.Tag.rental_detail_status, context.getString(R.string.rental_status_closed))
  }

  @Test
  fun theHeadlineGivesTheCloseDay() {
    setContent()

    assertShown(C.Tag.rental_detail_status_headline, "Closed 9 Oct")
  }

  @Test
  fun aCloseDayInAnotherYearShowsItsYear() {
    setContent(closed.copy(closedAt = Instant.parse("2025-12-30T10:00:00Z")))

    assertShown(C.Tag.rental_detail_status_headline, "Closed 30 Dec 2025")
  }

  @Test
  fun anUnknownCloseDayShowsClosedAlone() {
    setContent(closed.copy(closedAt = null))

    assertShown(C.Tag.rental_detail_status_headline, "Closed")
  }

  @Test
  fun aCloseLateInTheEveningUtcShowsTheDayInZurich() {
    // 23:30 UTC on 8 Oct is already 01:30 on 9 Oct in Zurich.
    setContent(closed.copy(closedAt = Instant.parse("2026-10-08T23:30:00Z")))

    assertShown(C.Tag.rental_detail_status_headline, "Closed 9 Oct")
  }

  @Test
  fun aCleanReturnSaysTheDepositWasReleased() {
    setContent()

    assertShown(C.Tag.rental_detail_status_headline, "Closed 9 Oct")
    assertShown(C.Tag.rental_detail_status_body, "The deposit was released.")
    assertShown(C.Tag.rental_detail_accepted_deposit, "43 PP · released")
  }

  @Test
  fun aDisputeAgreementSaysTheDisputeWasSettled() {
    setContent(closedByDispute)

    assertShown(C.Tag.rental_detail_status_headline, "Closed 9 Oct")
    assertShown(C.Tag.rental_detail_status_body, "The dispute was settled.")
    assertShown(C.Tag.rental_detail_accepted_deposit, "43 PP · split")
  }

  @Test
  fun whileItIsUnknownHowItClosedThereIsNoBodyAndTheDepositHasNoWord() {
    setContent(closedByUnknown)

    assertShown(C.Tag.rental_detail_status_headline, "Closed 9 Oct")
    assertAbsent(C.Tag.rental_detail_status_body)
    assertShown(C.Tag.rental_detail_accepted_deposit, "43 PP")
  }

  @Test
  fun anUnknownDepositShowsADashAfterACleanReturn() {
    setContent(closed.copy(deposit = 0))

    assertShown(C.Tag.rental_detail_accepted_deposit, "—")
  }

  @Test
  fun anUnknownDepositShowsADashAfterADispute() {
    setContent(closedByDispute.copy(deposit = 0))

    assertShown(C.Tag.rental_detail_accepted_deposit, "—")
  }

  @Test
  fun anUnknownDepositShowsADashWhileItIsUnknownHowItClosed() {
    setContent(closedByUnknown.copy(deposit = 0))

    assertShown(C.Tag.rental_detail_accepted_deposit, "—")
  }

  @Test
  fun aDepositFullyTakenByLateFeesShowsZeroReleased() {
    setContent(closed.copy(lateFees = 75))

    assertShown(C.Tag.rental_detail_accepted_deposit, "0 PP · released")
  }

  @Test
  fun theDetailsGiveTheDatesThePaidPriceAndTheLateFeesWithNoReturnRow() {
    setContent()

    assertShown(C.Tag.rental_detail_dates, "1 – 8 Oct")
    assertShown(C.Tag.rental_detail_price, "120 PP · paid")
    assertShown(C.Tag.rental_detail_late_fees, "17 PP")
    assertAbsent(C.Tag.rental_detail_return)
  }

  @Test
  fun lateFeesOfZeroStillShowTheRow() {
    setContent(closed.copy(lateFees = 0))

    assertShown(C.Tag.rental_detail_late_fees, "0 PP")
    assertShown(C.Tag.rental_detail_accepted_deposit, "60 PP · released")
  }

  @Test
  fun theLenderSeesTheSameTextsAfterACleanReturn() {
    setContent(closed.copy(isLender = true))

    assertShown(C.Tag.rental_detail_status_headline, "Closed 9 Oct")
    assertShown(C.Tag.rental_detail_status_body, "The deposit was released.")
    assertShown(C.Tag.rental_detail_accepted_deposit, "43 PP · released")
  }

  @Test
  fun theLenderSeesTheSameTextsAfterADispute() {
    setContent(closedByDispute.copy(isLender = true))

    assertShown(C.Tag.rental_detail_status_headline, "Closed 9 Oct")
    assertShown(C.Tag.rental_detail_status_body, "The dispute was settled.")
    assertShown(C.Tag.rental_detail_accepted_deposit, "43 PP · split")
  }

  @Test
  fun chatIsEnabledAndOpensTheChat() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_chat_button)
        .performScrollTo()
        .assertIsEnabled()
        .performClick()

    assertEquals(1, chatClicks)
    assertEquals(emptyList<String>(), otherClicks)
  }

  @Test
  fun thereIsNoMeetingPointNoCancelRowAndNoBottomButton() {
    setContent()

    assertAbsent(C.Tag.rental_detail_map)
    assertAbsent(C.Tag.pickup_map)
    assertAbsent(C.Tag.rental_detail_pickup_point_label)
    assertAbsent(C.Tag.rental_detail_return_point_label)
    assertAbsent(C.Tag.rental_detail_pickup_area)
    assertAbsent(C.Tag.rental_detail_cancel_button)
    assertAbsent(C.Tag.rental_detail_cancel_until)
    assertAbsent(C.Tag.rental_detail_action_button)
  }

  @Test
  fun theLenderHasNoBottomButtonEither() {
    setContent(closed.copy(isLender = true))

    assertAbsent(C.Tag.rental_detail_action_button)
  }
}
