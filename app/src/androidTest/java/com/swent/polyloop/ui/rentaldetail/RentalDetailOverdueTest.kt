// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.utils.FakeUriHandler
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Overdue state of Rental detail (Figma frame 13.03-overdue). */
@RunWith(AndroidJUnit4::class)
class RentalDetailOverdueTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val lastDay = LocalDate.of(2026, 10, 8)

  private val overdue =
      RentalDetailUiState(
          itemTitle = "Ski helmet, size M",
          status = RentalStatus.OVERDUE,
          startDate = LocalDate.of(2026, 10, 1),
          endDate = lastDay,
          rentalPrice = 120,
          deposit = 60,
          lateFees = 17,
          pickupAddress = "Route Cantonale 1, Ecublens",
          returnAddress = "Rue de Lausanne 10, Renens",
          otherPerson =
              OtherPerson(uid = "mara", name = "Mara", averageRating = 4.6, reviewCount = 5),
          // The first late day, the same as the phone's today in setContent, unless a test sets
          // another.
          serverToday = lastDay.plusDays(1),
      )

  private var chatClicks = 0
  private var startPickupClicks = 0
  private var startReturnClicks = 0

  /** Records the links the Navigate button opens, instead of opening Google Maps. */
  private val uriHandler = FakeUriHandler()

  private fun setContent(
      state: RentalDetailUiState = overdue,
      today: LocalDate = lastDay.plusDays(1),
  ) {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        RentalDetailContent(
            uiState = state,
            onRetry = {},
            onChatClick = { chatClicks++ },
            onPersonClick = {},
            onStartPickupClick = { startPickupClicks++ },
            onStartReturnClick = { startReturnClicks++ },
            onViewDisputeClick = {},
            onCheckItemClick = {},
            onCancelClick = {},
            today = today,
            zone = ZoneOffset.UTC,
            // English is fixed so the expected dates pass on an emulator in any language.
            locale = Locale.ENGLISH,
        )
      }
    }
  }

  private fun assertShown(tag: String, text: String) {
    composeTestRule
        .onNodeWithTag(tag, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(text)
  }

  private fun daysLate(days: Int): String =
      context.resources.getQuantityString(R.plurals.rental_detail_overdue_headline, days, days)

  private fun day(n: Int): String =
      context.getString(R.string.rental_detail_overdue_day, n, OVERDUE_GRACE_DAYS)

  private fun lostAfter(): String =
      context.getString(R.string.rental_detail_overdue_lost_after, OVERDUE_GRACE_DAYS)

  @Test
  fun theStripReachesInUseAsTheCurrentStage() {
    setContent()

    composeTestRule
        .onAllNodesWithTag(C.Tag.rental_detail_stage_reached, useUnmergedTree = true)
        .assertCountEquals(2)
    assertShown(
        C.Tag.rental_detail_stage_current,
        context.getString(R.string.rental_detail_stage_in_use),
    )
  }

  @Test
  fun theStatusCardSaysHowLateAndWhenItWasDue() {
    setContent()

    assertShown(C.Tag.rental_detail_status, context.getString(R.string.rental_status_overdue))
    assertShown(C.Tag.rental_detail_status_headline, daysLate(1))
    assertShown(
        C.Tag.rental_detail_status_body,
        context.getString(R.string.rental_detail_overdue_body, "8 Oct"),
    )
  }

  @Test
  fun aLastDayInAnotherYearShowsTheYearInTheBody() {
    val lastDayLastYear = LocalDate.of(2025, 12, 30)
    setContent(overdue.copy(endDate = lastDayLastYear, serverToday = lastDayLastYear.plusDays(1)))

    assertShown(
        C.Tag.rental_detail_status_body,
        context.getString(R.string.rental_detail_overdue_body, "30 Dec 2025"),
    )
  }

  @Test
  fun dayOneShowsTheBarDayOneAndLostAfterDayThree() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_overdue_bar, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    assertShown(C.Tag.rental_detail_overdue_day, day(1))
    assertShown(C.Tag.rental_detail_overdue_lost_after, lostAfter())
  }

  @Test
  fun twoDaysLateIsDayTwo() {
    setContent(overdue.copy(serverToday = lastDay.plusDays(2)))

    assertShown(C.Tag.rental_detail_status_headline, daysLate(2))
    assertShown(C.Tag.rental_detail_overdue_day, day(2))
  }

  @Test
  fun threeDaysLateIsDayThree() {
    setContent(overdue.copy(serverToday = lastDay.plusDays(3)))

    assertShown(C.Tag.rental_detail_status_headline, daysLate(3))
    assertShown(C.Tag.rental_detail_overdue_day, day(3))
  }

  @Test
  fun fiveDaysLateStaysOnDayThree() {
    setContent(overdue.copy(serverToday = LocalDate.of(2026, 10, 13)))

    assertShown(C.Tag.rental_detail_status_headline, daysLate(5))
    assertShown(C.Tag.rental_detail_overdue_day, day(3))
  }

  /** Asserts that the late day is hidden, while the rest of the cards still show. */
  private fun assertLateDayHidden() {
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_status_headline).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_overdue_bar).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_overdue_day).assertDoesNotExist()
    assertShown(C.Tag.rental_detail_overdue_lost_after, lostAfter())
    assertShown(C.Tag.rental_detail_status, context.getString(R.string.rental_status_overdue))
    assertShown(
        C.Tag.rental_detail_status_body,
        context.getString(R.string.rental_detail_overdue_body, "8 Oct"),
    )
    assertShown(C.Tag.rental_detail_return, "8 Oct")
    assertShown(
        C.Tag.rental_detail_accepted_deposit,
        context.getString(R.string.rental_detail_deposit_held, 43),
    )
    assertShown(
        C.Tag.rental_detail_late_fees,
        context.getString(R.string.rental_detail_late_fees, 17),
    )
  }

  @Test
  fun anUnknownServerDayHidesTheLateDayButNotTheRest() {
    setContent(overdue.copy(serverToday = null))

    assertLateDayHidden()
  }

  @Test
  fun whileTheServersDayIsReadTheLateDayIsHidden() {
    setContent(overdue.copy(serverToday = null, isReadingServerToday = true))

    assertLateDayHidden()
  }

  @Test
  fun theDetailsGiveTheReturnByDayThePaidPriceTheDepositLeftAndTheLateFees() {
    setContent()

    composeTestRule
        .onNodeWithText(context.getString(R.string.rental_detail_return_by_label))
        .performScrollTo()
        .assertIsDisplayed()
    assertShown(C.Tag.rental_detail_return, "8 Oct")
    assertShown(
        C.Tag.rental_detail_price,
        context.getString(R.string.rental_detail_price_paid, 120),
    )
    assertShown(
        C.Tag.rental_detail_accepted_deposit,
        context.getString(R.string.rental_detail_deposit_held, 43),
    )
    composeTestRule
        .onNodeWithText(context.getString(R.string.rental_detail_late_fees_so_far_label))
        .performScrollTo()
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(context.getString(R.string.rental_detail_late_fees_label))
        .assertDoesNotExist()
    assertShown(
        C.Tag.rental_detail_late_fees,
        context.getString(R.string.rental_detail_late_fees, 17),
    )
  }

  @Test
  fun lateFeesOfZeroAreStillShown() {
    setContent(overdue.copy(lateFees = 0))

    assertShown(
        C.Tag.rental_detail_late_fees,
        context.getString(R.string.rental_detail_late_fees, 0),
    )
    assertShown(
        C.Tag.rental_detail_accepted_deposit,
        context.getString(R.string.rental_detail_deposit_held, 60),
    )
  }

  @Test
  fun anUnknownDepositShowsADash() {
    setContent(overdue.copy(deposit = 0))

    assertShown(C.Tag.rental_detail_accepted_deposit, "—")
  }

  @Test
  fun lateFeesAboveTheDepositLeaveZeroHeld() {
    setContent(overdue.copy(lateFees = 75))

    assertShown(
        C.Tag.rental_detail_accepted_deposit,
        context.getString(R.string.rental_detail_deposit_held, 0),
    )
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
  fun theReturnPointGivesTheReturnAddressWithNavigate() {
    setContent()

    assertShown(
        C.Tag.rental_detail_return_point_label,
        context.getString(R.string.rental_detail_return_point_label),
    )
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_map, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    assertShown(C.Tag.rental_detail_return_address, "Rue de Lausanne 10, Renens")
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_return_navigate)
        .performScrollTo()
        .assertIsEnabled()
    // No "Drop-off: …" line, and nothing of the pickup point or the public area.
    composeTestRule
        .onNodeWithText(
            context.getString(R.string.rental_detail_return_address, "Rue de Lausanne 10, Renens")
        )
        .assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_pickup_point_label).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_pickup_address).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_pickup_area).assertDoesNotExist()
  }

  @Test
  fun thereIsNoCancelRow() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_cancel_button).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_cancel_until).assertDoesNotExist()
  }

  /** Asserts that Start Return is enabled with nothing written under it, like on the return day. */
  private fun assertStartReturnEnabledAlone() {
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_action_button)
        .assertIsDisplayed()
        .assertIsEnabled()
        .assertTextEquals(context.getString(R.string.rental_detail_start_return))
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_return_available_on).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_return_needs_connection).assertDoesNotExist()
  }

  @Test
  fun startReturnIsEnabledAndOpensTheReturn() {
    setContent()

    assertStartReturnEnabledAlone()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_action_button).performClick()

    assertEquals(1, startReturnClicks)
    assertEquals(0, startPickupClicks)
  }

  @Test
  fun startReturnStaysEnabledWhenTheServersDayIsUnknown() {
    setContent(overdue.copy(serverToday = null))

    assertStartReturnEnabledAlone()
  }

  @Test
  fun startReturnStaysEnabledWhileTheServersDayIsRead() {
    setContent(overdue.copy(serverToday = null, isReadingServerToday = true))

    assertStartReturnEnabledAlone()
  }

  @Test
  fun startReturnIsEnabledForTheLenderToo() {
    setContent(overdue.copy(isLender = true))

    assertStartReturnEnabledAlone()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_action_button).performClick()

    assertEquals(1, startReturnClicks)
  }
}
