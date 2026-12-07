// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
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

/**
 * The review prompt of a closed or lost rental on Rental detail (Figma frames 13.12, 13.12b and
 * 13.12c).
 */
@RunWith(AndroidJUnit4::class)
class RentalDetailReviewPromptTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val prompted =
      RentalDetailUiState(
          itemTitle = "Ski helmet",
          status = RentalStatus.CLOSED,
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
          rentalPrice = 120,
          otherPerson = OtherPerson("lea", "Léa", averageRating = 4.6, reviewCount = 5),
          deposit = 60,
          closedAt = Instant.parse("2026-10-09T07:15:00Z"),
          closedBy = ClosedBy.RETURN_OK,
          reviewPrompt = ReviewPrompt(),
      )

  /** [prompted] with no name for the other person, nor any profile. */
  private val noName = prompted.copy(otherPerson = OtherPerson("lea", "", null, null))

  /** [prompted] on the same rental once its item was lost instead of returned. */
  private val lost =
      prompted.copy(status = RentalStatus.LOST, lateFees = 51, closedAt = null, closedBy = null)

  private val clicks = mutableListOf<String>()

  private fun setContent(state: RentalDetailUiState = prompted) {
    composeTestRule.setContent {
      RentalDetailContent(
          uiState = state,
          onRetry = {},
          onChatClick = {},
          onPersonClick = {},
          onStartPickupClick = {},
          onStartReturnClick = {},
          onViewDisputeClick = {},
          onCheckItemClick = {},
          onCancelClick = {},
          onReviewStarClick = { clicks += "star$it" },
          onSubmitReview = { clicks += "submit" },
          onReviewLater = { clicks += "later" },
          onRateClick = { clicks += "rate" },
          today = LocalDate.of(2026, 10, 10),
          zone = ZoneId.of("Europe/Zurich"),
          locale = Locale.ENGLISH,
      )
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)

  private fun button(tag: String) = composeTestRule.onNodeWithTag(tag)

  @Test
  fun theBorrowerIsAskedAboutRentingFromTheLender() {
    setContent()

    node(C.Tag.rental_detail_review_dialog).assertIsDisplayed()
    node(C.Tag.rental_detail_review_title).assertTextEquals("How was renting from Léa?")
    node(C.Tag.rental_detail_review_item).assertTextEquals("Ski helmet · rental closed")
    for (star in 1..5) button(C.Tag.rentalDetailReviewStar(star)).assertIsDisplayed()
    button(C.Tag.rental_detail_review_later).assertIsEnabled()
  }

  @Test
  fun theLenderIsAskedAboutLendingToTheBorrower() {
    setContent(prompted.copy(isLender = true))

    node(C.Tag.rental_detail_review_title).assertTextEquals("How was lending to Léa?")
  }

  @Test
  fun onALostRentalTheBorrowerIsAskedWithItemLost() {
    setContent(lost)

    node(C.Tag.rental_detail_review_dialog).assertIsDisplayed()
    node(C.Tag.rental_detail_review_title).assertTextEquals("How was renting from Léa?")
    node(C.Tag.rental_detail_review_item).assertTextEquals("Ski helmet · item lost")
  }

  @Test
  fun onALostRentalTheLenderIsAskedWithItemLost() {
    setContent(lost.copy(isLender = true))

    node(C.Tag.rental_detail_review_title).assertTextEquals("How was lending to Léa?")
    node(C.Tag.rental_detail_review_item).assertTextEquals("Ski helmet · item lost")
  }

  @Test
  fun afterLaterOnALostRentalTheStatusCardOffersToRateUnderTheLateDayBar() {
    setContent(lost.copy(reviewPrompt = ReviewPrompt(isOpen = false)))

    node(C.Tag.rental_detail_review_dialog).assertDoesNotExist()
    node(C.Tag.rental_detail_lost_end).assertIsDisplayed()
    button(C.Tag.rental_detail_review_rate_button)
        .performScrollTo()
        .assertTextEquals("Rate Léa")
        .performClick()
    assertEquals(listOf("rate"), clicks)
  }

  @Test
  fun anUnknownLenderReadsAsTheLender() {
    setContent(noName)

    node(C.Tag.rental_detail_review_title).assertTextEquals("How was renting from the lender?")
  }

  @Test
  fun anUnknownBorrowerReadsAsTheBorrower() {
    setContent(noName.copy(isLender = true))

    node(C.Tag.rental_detail_review_title).assertTextEquals("How was lending to the borrower?")
  }

  @Test
  fun rateForAnUnknownLenderSaysRateTheLender() {
    setContent(noName.copy(reviewPrompt = ReviewPrompt(isOpen = false)))

    button(C.Tag.rental_detail_review_rate_button)
        .performScrollTo()
        .assertTextEquals("Rate the lender")
  }

  @Test
  fun rateForAnUnknownBorrowerSaysRateTheBorrower() {
    setContent(noName.copy(isLender = true, reviewPrompt = ReviewPrompt(isOpen = false)))

    button(C.Tag.rental_detail_review_rate_button)
        .performScrollTo()
        .assertTextEquals("Rate the borrower")
  }

  @Test
  fun submitIsDisabledUntilAStarIsChosen() {
    setContent()

    button(C.Tag.rental_detail_review_submit).assertIsNotEnabled()
    for (star in 1..5) button(C.Tag.rentalDetailReviewStar(star)).assertIsNotSelected()
  }

  @Test
  fun withStarsChosenTheyAreSelectedAndSubmitCallsOnSubmitReview() {
    setContent(prompted.copy(reviewPrompt = ReviewPrompt(stars = 3)))

    for (star in 1..3) button(C.Tag.rentalDetailReviewStar(star)).assertIsSelected()
    for (star in 4..5) button(C.Tag.rentalDetailReviewStar(star)).assertIsNotSelected()
    button(C.Tag.rental_detail_review_submit).assertIsEnabled().performClick()
    assertEquals(listOf("submit"), clicks)
  }

  @Test
  fun submitIsDisabledOfflineEvenWithAStar() {
    setContent(prompted.copy(isOffline = true, reviewPrompt = ReviewPrompt(stars = 3)))

    button(C.Tag.rental_detail_review_submit).assertIsNotEnabled()
  }

  @Test
  fun tappingAStarGivesItsNumber() {
    setContent()

    button(C.Tag.rentalDetailReviewStar(4)).performClick()

    assertEquals(listOf("star4"), clicks)
  }

  @Test
  fun whileSendingASpinnerShowsAndEveryButtonIsDisabled() {
    setContent(prompted.copy(reviewPrompt = ReviewPrompt(stars = 3, isSending = true)))

    node(C.Tag.rental_detail_review_sending).assertIsDisplayed()
    button(C.Tag.rental_detail_review_submit).assertIsNotEnabled()
    button(C.Tag.rental_detail_review_later).assertIsNotEnabled()
    button(C.Tag.rentalDetailReviewStar(1)).assertIsNotEnabled()
  }

  @Test
  fun aFailedSendShowsTheErrorInTheDialog() {
    setContent(prompted.copy(reviewPrompt = ReviewPrompt(stars = 3, failed = true)))

    node(C.Tag.rental_detail_review_error)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.rental_detail_review_error))
    button(C.Tag.rental_detail_review_submit).assertIsEnabled()
  }

  @Test
  fun laterCallsOnReviewLater() {
    setContent()

    button(C.Tag.rental_detail_review_later).performClick()

    assertEquals(listOf("later"), clicks)
  }

  @Test
  fun backCallsOnReviewLater() {
    setContent()

    Espresso.pressBack()
    composeTestRule.waitForIdle()

    assertEquals(listOf("later"), clicks)
  }

  @Test
  fun backWhileSendingCallsNothingAndTheDialogStays() {
    setContent(prompted.copy(reviewPrompt = ReviewPrompt(stars = 3, isSending = true)))

    Espresso.pressBack()
    composeTestRule.waitForIdle()

    assertEquals(emptyList<String>(), clicks)
    node(C.Tag.rental_detail_review_dialog).assertIsDisplayed()
  }

  @Test
  fun afterLaterTheStatusCardOffersToRateAgain() {
    setContent(prompted.copy(reviewPrompt = ReviewPrompt(isOpen = false)))

    node(C.Tag.rental_detail_review_dialog).assertDoesNotExist()
    button(C.Tag.rental_detail_review_rate_button)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals("Rate Léa")
        .performClick()
    assertEquals(listOf("rate"), clicks)
  }

  @Test
  fun withoutAPromptThereIsNoDialogAndNoRateButton() {
    setContent(prompted.copy(reviewPrompt = null))

    node(C.Tag.rental_detail_review_dialog).assertDoesNotExist()
    node(C.Tag.rental_detail_review_rate_button).assertDoesNotExist()
  }
}
