// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.rental.DepositOffer
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.utils.assertNoOfflineBanner
import com.swent.polyloop.utils.assertOfflineBannerAbove
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RentalDetailScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val today = LocalDate.of(2026, 9, 28)

  private val requested =
      RentalDetailUiState(
          isLender = false,
          itemTitle = "Ski helmet, size M",
          status = RentalStatus.REQUESTED,
          sentAt = Instant.parse("2026-09-28T10:00:00Z"),
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
          rentalPrice = 120,
          suggestedDeposit = 180,
          pickupArea = "Ecublens",
          otherPerson =
              OtherPerson(uid = "lea", name = "Léa", averageRating = 4.6, reviewCount = 5),
      )

  private var retries = 0
  private var chatClicks = 0
  private var reviewRequestClicks = 0
  private val personClicks = mutableListOf<String>()

  private fun setContent(uiState: RentalDetailUiState = requested) {
    composeTestRule.setContent {
      RentalDetailContent(
          uiState = uiState,
          onRetry = { retries++ },
          onChatClick = { chatClicks++ },
          onPersonClick = { personClicks += it },
          onStartPickupClick = {},
          onStartReturnClick = {},
          onViewDisputeClick = {},
          onCheckItemClick = {},
          onCancelClick = {},
          onReviewRequestClick = { reviewRequestClicks++ },
          today = today,
          zone = ZoneOffset.UTC,
          // English is fixed so the expected dates pass on an emulator in any language.
          locale = Locale.ENGLISH,
      )
    }
  }

  // For a test that changes the state after setContent; the screen follows it.
  private fun setContent(state: () -> RentalDetailUiState) {
    composeTestRule.setContent {
      RentalDetailContent(
          uiState = state(),
          onRetry = { retries++ },
          onChatClick = { chatClicks++ },
          onPersonClick = { personClicks += it },
          onStartPickupClick = {},
          onStartReturnClick = {},
          onViewDisputeClick = {},
          onCheckItemClick = {},
          onCancelClick = {},
          onReviewRequestClick = { reviewRequestClicks++ },
          today = today,
          zone = ZoneOffset.UTC,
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
    composeTestRule.onNodeWithTag(tag).assertDoesNotExist()
  }

  @Test
  fun theLenderOfARequestWithNoOfferOpensReviewRequest() {
    setContent(requested.copy(isLender = true))

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_action_button)
        .assertTextEquals(context.getString(R.string.my_rentals_review_request))
        .assertIsEnabled()
        .performClick()
    assertEquals(1, reviewRequestClicks)
  }

  @Test
  fun theLenderOfARequestWithAnOfferHasNoActionButton() {
    val offer = DepositOffer(180, "lender", false, null, Instant.parse("2026-10-22T12:00:00Z"))
    setContent(requested.copy(isLender = true, offer = offer))

    assertAbsent(C.Tag.rental_detail_action_button)
  }

  @Test
  fun aRequestHasNoActionButton() {
    setContent()

    assertAbsent(C.Tag.rental_detail_action_button)
    assertAbsent(C.Tag.rental_detail_pickup_available_on)
  }

  @Test
  fun loadingShowsTheSpinner() {
    setContent(RentalDetailUiState(isLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_screen).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_loading).assertIsDisplayed()
    assertAbsent(C.Tag.rental_detail_title)
  }

  @Test
  fun errorShowsItsMessageAndRetryCallsOnRetry() {
    setContent(RentalDetailUiState(errorMsg = "Network down"))

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_error).assertTextEquals("Network down")
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_retry_button).performClick()
    assertEquals(1, retries)
    assertAbsent(C.Tag.rental_detail_title)
  }

  @Test
  fun blankErrorShowsTheFallback() {
    setContent(RentalDetailUiState(errorMsg = ""))

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_error)
        .assertTextEquals(context.getString(R.string.rental_detail_error_fallback))
  }

  @Test
  fun notFoundShowsItsMessage() {
    setContent(RentalDetailUiState(notFound = true))

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_not_found)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.rental_detail_not_found))
    assertAbsent(C.Tag.rental_detail_title)
  }

  @Test
  fun requestedShowsTheTitle() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_title)
        .assertIsDisplayed()
        .assertTextEquals("Ski helmet, size M")
  }

  @Test
  fun stageStripShowsItsFourLabels() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_stage_strip).assertIsDisplayed()
    listOf(
            R.string.rental_detail_stage_accepted,
            R.string.rental_detail_stage_in_use,
            R.string.rental_detail_stage_returned,
            R.string.rental_detail_stage_closed,
        )
        .forEach { label ->
          composeTestRule
              .onNode(
                  hasText(context.getString(label)) and
                      hasAnyAncestor(hasTestTag(C.Tag.rental_detail_stage_strip))
              )
              .assertIsDisplayed()
        }
  }

  @Test
  fun statusCardShowsTheBadgeAndHeadline() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_status)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.rental_status_requested))
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_status_headline)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.rental_detail_status_headline))
  }

  @Test
  fun statusBodyShowsTheSentDayWithoutTheYear() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_status_body)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.rental_detail_status_body, "28 Sep"))
  }

  @Test
  fun statusBodyShowsTheYearWhenSentInAnotherYear() {
    setContent(requested.copy(sentAt = Instant.parse("2025-12-30T10:00:00Z")))

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_status_body)
        .assertTextEquals(context.getString(R.string.rental_detail_status_body, "30 Dec 2025"))
  }

  @Test
  fun detailsCardShowsEachRow() {
    setContent()

    assertShown(C.Tag.rental_detail_dates, "1 – 8 Oct")
    assertShown(C.Tag.rental_detail_return, "8 Oct")
    assertShown(C.Tag.rental_detail_price, context.getString(R.string.rental_detail_price, 120))
    assertShown(C.Tag.rental_detail_deposit, context.getString(R.string.listing_card_price, 180))
  }

  @Test
  fun datesAcrossTwoMonthsShowBothMonths() {
    setContent(
        requested.copy(startDate = LocalDate.of(2026, 10, 28), endDate = LocalDate.of(2026, 11, 3))
    )

    assertShown(C.Tag.rental_detail_dates, "28 Oct – 3 Nov")
    assertShown(C.Tag.rental_detail_return, "3 Nov")
  }

  @Test
  fun returnShowsTheYearWhenNotThisYear() {
    setContent(
        requested.copy(startDate = LocalDate.of(2027, 1, 2), endDate = LocalDate.of(2027, 1, 5))
    )

    assertShown(C.Tag.rental_detail_return, "5 Jan 2027")
  }

  @Test
  fun depositRowIsAbsentWhenUnknown() {
    setContent(requested.copy(suggestedDeposit = null))

    assertShown(C.Tag.rental_detail_price, context.getString(R.string.rental_detail_price, 120))
    assertAbsent(C.Tag.rental_detail_deposit)
  }

  private fun withPerson(
      name: String = "Léa",
      averageRating: Double? = 4.6,
      reviewCount: Int? = 5,
  ) = requested.copy(otherPerson = OtherPerson("lea", name, averageRating, reviewCount))

  @Test
  fun personCardShowsTheInitialAndName() {
    setContent()

    assertShown(C.Tag.rental_detail_person_initial, "L")
    assertShown(C.Tag.rental_detail_person_name, "Léa")
  }

  @Test
  fun blankNameShowsThePlaceholderAndAQuestionMark() {
    setContent(withPerson(name = "  "))

    assertShown(C.Tag.rental_detail_person_initial, "?")
    assertShown(
        C.Tag.rental_detail_person_name,
        context.getString(R.string.profile_name_placeholder),
    )
  }

  @Test
  fun ratingShowsTheAverageAndReviewCount() {
    setContent()

    assertShown(
        C.Tag.rental_detail_person_rating,
        context.resources.getQuantityString(R.plurals.profile_rating, 5, 4.6, 5),
    )
  }

  private fun assertPersonStars(filled: Int, empty: Int) {
    composeTestRule
        .onAllNodesWithTag(C.Tag.profile_star_filled, useUnmergedTree = true)
        .assertCountEquals(filled)
    composeTestRule
        .onAllNodesWithTag(C.Tag.profile_star_empty, useUnmergedTree = true)
        .assertCountEquals(empty)
  }

  @Test
  fun ratingShowsFiveGoldStarsFor4Point8() {
    setContent(withPerson(averageRating = 4.8, reviewCount = 12))

    assertPersonStars(filled = 5, empty = 0)
  }

  @Test
  fun noReviewsShowNoStars() {
    setContent(withPerson(averageRating = 0.0, reviewCount = 0))

    assertPersonStars(filled = 0, empty = 0)
  }

  @Test
  fun anUnknownRatingShowsNoStars() {
    setContent(withPerson(averageRating = null, reviewCount = null))

    assertPersonStars(filled = 0, empty = 0)
  }

  @Test
  fun noReviewsShowsNoReviewsYet() {
    setContent(withPerson(averageRating = 0.0, reviewCount = 0))

    assertShown(
        C.Tag.rental_detail_person_rating,
        context.getString(R.string.profile_no_reviews),
    )
  }

  @Test
  fun unknownRatingHidesTheRatingLine() {
    setContent(withPerson(averageRating = null, reviewCount = null))

    assertShown(C.Tag.rental_detail_person_name, "Léa")
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_person_rating, useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun noOtherPersonShowsNoCard() {
    setContent(requested.copy(otherPerson = null))

    assertAbsent(C.Tag.rental_detail_person_card)
    assertAbsent(C.Tag.rental_detail_chat_button)
  }

  @Test
  fun tappingThePersonCardCallsOnPersonClickWithTheUid() {
    setContent()

    // The left edge is the avatar side, away from the Chat button.
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_person_card)
        .performScrollTo()
        .performTouchInput { click(centerLeft + Offset(8f, 0f)) }

    assertEquals(listOf("lea"), personClicks)
    assertEquals(0, chatClicks)
  }

  @Test
  fun tappingChatCallsOnChatClickOnly() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_chat_button).performScrollTo().performClick()

    assertEquals(1, chatClicks)
    assertEquals(emptyList<String>(), personClicks)
  }

  @Test
  fun pickupAreaShowsTheMapBoxTheAreaAndTheNote() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_map).performScrollTo().assertIsDisplayed()
    assertShown(C.Tag.rental_detail_pickup_area, "Ecublens")
    assertShown(
        C.Tag.rental_detail_pickup_note,
        context.getString(R.string.rental_detail_pickup_note),
    )
  }

  private val pointNearEpfl = MapPoint(latitude = 46.52, longitude = 6.57)

  /** Scrolls to the pickup area and checks it shows the map, not the placeholder. */
  private fun assertPickupMapShown() {
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_map).performScrollTo()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map_placeholder).assertDoesNotExist()
  }

  /** Scrolls to the pickup area and checks it shows the placeholder with [area], not the map. */
  private fun assertPickupPlaceholderShown(area: String) {
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_map).performScrollTo()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map_placeholder).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map_area_name).assertTextEquals(area)
  }

  @Test
  fun pickupAreaSwapsTheMapForThePlaceholderWhenGoingOffline() {
    var uiState by mutableStateOf(requested.copy(pickupPoint = pointNearEpfl))
    composeTestRule.setContent {
      RentalDetailContent(
          uiState = uiState,
          onRetry = {},
          onChatClick = {},
          onPersonClick = {},
          onStartPickupClick = {},
          onStartReturnClick = {},
          onViewDisputeClick = {},
          onCheckItemClick = {},
          onCancelClick = {},
          today = today,
          zone = ZoneOffset.UTC,
          locale = Locale.ENGLISH,
      )
    }
    assertPickupMapShown()

    uiState = uiState.copy(isOffline = true)

    assertPickupPlaceholderShown("Ecublens")
  }

  @Test
  fun offlineBannerShowsOnlyWhileOffline() {
    var uiState by mutableStateOf(requested.copy(isOffline = true))
    setContent { uiState }

    assertOfflineBannerAbove(composeTestRule, C.Tag.rental_detail_title)
    assertShown(C.Tag.rental_detail_title, "Ski helmet, size M")

    uiState = requested

    assertNoOfflineBanner(composeTestRule)
  }

  @Test
  fun blankPickupAreaShowsThePlaceholder() {
    setContent(requested.copy(pickupArea = ""))

    assertShown(
        C.Tag.rental_detail_pickup_area,
        context.getString(R.string.rental_detail_area_placeholder),
    )
  }
}
