// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Lost state of Rental detail, the same for both roles (Figma frame 13.08-lost). */
@RunWith(AndroidJUnit4::class)
class RentalDetailLostTest {

  @get:Rule val composeTestRule = createComposeRule()

  /**
   * A rental lost after its three late days, as the borrower sees it. The server's day is unknown
   * and being read is never set: the Lost state must show whole without it.
   */
  private val lost =
      RentalDetailUiState(
          itemTitle = "Ski helmet, size M",
          status = RentalStatus.LOST,
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
          rentalPrice = 120,
          deposit = 60,
          lateFees = 51,
          pickupAddress = "Route Cantonale 1, Ecublens",
          returnAddress = "Rue de Lausanne 10, Renens",
          otherPerson =
              OtherPerson(uid = "mara", name = "Mara", averageRating = 4.6, reviewCount = 5),
      )

  private var chatClicks = 0

  private fun setContent(state: RentalDetailUiState = lost) {
    composeTestRule.setContent {
      RentalDetailContent(
          uiState = state,
          onRetry = {},
          onChatClick = { chatClicks++ },
          onPersonClick = {},
          onStartPickupClick = {},
          onStartReturnClick = {},
          onViewDisputeClick = {},
          onCheckItemClick = {},
          onCancelClick = {},
          today = LocalDate.of(2026, 10, 12),
          zone = ZoneOffset.UTC,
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
  fun theStripHasThreeReachedStagesAndEndsAtLost() {
    setContent()

    composeTestRule
        .onAllNodesWithTag(C.Tag.rental_detail_stage_reached, useUnmergedTree = true)
        .assertCountEquals(3)
    assertShown(C.Tag.rental_detail_stage_current, "Lost")
    // Lost takes the place of Returned and Closed: a strip that kept the four labels must fail.
    listOf("Returned", "Closed").forEach { label ->
      composeTestRule
          .onNode(
              hasText(label) and hasAnyAncestor(hasTestTag(C.Tag.rental_detail_stage_strip)),
              useUnmergedTree = true,
          )
          .assertDoesNotExist()
    }
  }

  @Test
  fun theStatusCardSaysTheItemCountsAsLostAndTheDepositWasPaid() {
    setContent()

    assertShown(C.Tag.rental_detail_status, "Lost")
    assertShown(C.Tag.rental_detail_status_headline, "Counted as lost")
    assertShown(
        C.Tag.rental_detail_status_body,
        "The item wasn't returned within 3 days of the deadline. The deposit was paid.",
    )
  }

  @Test
  fun theLateDayBarIsOnDayThreeAndEndsWithLostWithoutTheServersDay() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_overdue_bar, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    assertShown(C.Tag.rental_detail_overdue_day, "Day 3 of 3")
    assertShown(C.Tag.rental_detail_lost_end, "Lost")
    assertAbsent(C.Tag.rental_detail_overdue_lost_after)
  }

  @Test
  fun theDetailsGiveTheDatesTheReturnByDayAndThePaidPrice() {
    setContent()

    assertShown(C.Tag.rental_detail_dates, "1 – 8 Oct")
    assertShown(C.Tag.rental_detail_return, "8 Oct")
    // "Return by", not "Return": the label is what changes for a lost rental.
    composeTestRule
        .onNodeWithText("Return by", useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    assertShown(C.Tag.rental_detail_price, "120 PP · paid")
  }

  @Test
  fun theWholeDepositShowsAsPaidWithNoLateFeesRow() {
    setContent()

    assertShown(C.Tag.rental_detail_accepted_deposit, "60 PP · paid")
    assertAbsent(C.Tag.rental_detail_late_fees)
  }

  @Test
  fun anUnknownDepositShowsADash() {
    setContent(lost.copy(deposit = 0))

    assertShown(C.Tag.rental_detail_accepted_deposit, "—")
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
  }

  @Test
  fun thereIsNoMeetingPointCancelRowOrBottomButton() {
    setContent()

    assertAbsent(C.Tag.rental_detail_return_point_label)
    assertAbsent(C.Tag.rental_detail_return_address)
    assertAbsent(C.Tag.rental_detail_pickup_point_label)
    assertAbsent(C.Tag.rental_detail_pickup_area)
    assertAbsent(C.Tag.rental_detail_map)
    assertAbsent(C.Tag.rental_detail_cancel_button)
    assertAbsent(C.Tag.rental_detail_action_button)
  }

  @Test
  fun theLenderSeesTheSameStateWithNoBottomButton() {
    setContent(lost.copy(isLender = true))

    assertShown(C.Tag.rental_detail_status_headline, "Counted as lost")
    assertShown(
        C.Tag.rental_detail_status_body,
        "The item wasn't returned within 3 days of the deadline. The deposit was paid.",
    )
    assertShown(C.Tag.rental_detail_overdue_day, "Day 3 of 3")
    assertShown(C.Tag.rental_detail_price, "120 PP · paid")
    assertShown(C.Tag.rental_detail_accepted_deposit, "60 PP · paid")
    assertAbsent(C.Tag.rental_detail_action_button)
  }
}
