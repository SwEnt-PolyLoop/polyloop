// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The lender's "Accept early return" on an active rental, and the return it opens. */
@RunWith(AndroidJUnit4::class)
class RentalDetailEarlyReturnTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  // The lender, two days before the last day.
  private val active =
      RentalDetailUiState(
          isLender = true,
          itemTitle = "Ski helmet, size M",
          status = RentalStatus.ACTIVE,
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
          rentalPrice = 120,
          deposit = 60,
          returnAddress = "Rue de Lausanne 10, Renens",
          otherPerson =
              OtherPerson(uid = "loca", name = "Loca", averageRating = 4.6, reviewCount = 5),
          serverToday = LocalDate.of(2026, 10, 6),
      )

  private var acceptClicks = 0
  private var startReturnClicks = 0

  private fun setContent(state: RentalDetailUiState = active) {
    composeTestRule.setContent {
      RentalDetailContent(
          uiState = state,
          onRetry = {},
          onChatClick = {},
          onPersonClick = {},
          onStartPickupClick = {},
          onStartReturnClick = { startReturnClicks++ },
          onViewDisputeClick = {},
          onCheckItemClick = {},
          onCancelClick = {},
          onAcceptEarlyReturnClick = { acceptClicks++ },
          today = LocalDate.of(2026, 10, 6),
          zone = ZoneOffset.UTC,
          locale = Locale.ENGLISH,
      )
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)

  @Test
  fun theLenderCanAcceptAnEarlyReturnUnderTheClosedStartReturn() {
    setContent()

    node(C.Tag.rental_detail_action_button).assertIsNotEnabled()
    node(C.Tag.rental_detail_early_return_note)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.rental_detail_early_return_note))
    node(C.Tag.rental_detail_accept_early_return).assertIsEnabled().performClick()
    assertEquals(1, acceptClicks)
    node(C.Tag.rental_detail_early_return_error).assertDoesNotExist()
  }

  @Test
  fun theBorrowerIsNotOfferedAnEarlyReturn() {
    setContent(active.copy(isLender = false))

    node(C.Tag.rental_detail_accept_early_return).assertDoesNotExist()
    node(C.Tag.rental_detail_early_return_note).assertDoesNotExist()
  }

  @Test
  fun theButtonIsDisabledOffline() {
    setContent(active.copy(isOffline = true))

    node(C.Tag.rental_detail_accept_early_return).assertIsNotEnabled()
  }

  @Test
  fun theButtonIsDisabledWhileTheAnswerIsSent() {
    setContent(active.copy(isAcceptingEarlyReturn = true))

    node(C.Tag.rental_detail_accept_early_return).assertIsNotEnabled()
  }

  @Test
  fun aFailedAnswerShowsTheGenericError() {
    setContent(active.copy(earlyReturnError = "raw firebase text"))

    node(C.Tag.rental_detail_early_return_error)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.rental_detail_early_return_error))
  }

  @Test
  fun anAcceptedEarlyReturnOpensStartReturnAtOnce() {
    setContent(active.copy(earlyReturnAccepted = true))

    node(C.Tag.rental_detail_status_body)
        .assertTextEquals(context.getString(R.string.rental_detail_early_return_accepted_body))
    node(C.Tag.rental_detail_accept_early_return).assertDoesNotExist()
    node(C.Tag.rental_detail_return_available_on).assertDoesNotExist()
    node(C.Tag.rental_detail_action_button).assertIsEnabled().performClick()
    assertEquals(1, startReturnClicks)
  }
}
