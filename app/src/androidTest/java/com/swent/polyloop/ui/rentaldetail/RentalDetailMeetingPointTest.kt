// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.location.MapPoint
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

/**
 * The meeting point's map on Rental detail: the listing's public pickup area for an accepted
 * rental, and its public drop-off area for an active or overdue one, or the placeholder with the
 * area name offline or without a point. The exact address and "Navigate" stay under it.
 */
@RunWith(AndroidJUnit4::class)
class RentalDetailMeetingPointTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val today = LocalDate.of(2026, 10, 3)

  private val pickupPoint = MapPoint(latitude = 46.52, longitude = 6.57)
  private val dropOffPoint = MapPoint(latitude = 46.54, longitude = 6.59)

  private val pickupAddress = "Route Cantonale 1, Lausanne"
  private val returnAddress = "Rue de Lausanne 10, Renens"

  private val accepted =
      RentalDetailUiState(
          itemTitle = "Ski helmet, size M",
          status = RentalStatus.ACCEPTED,
          startDate = LocalDate.of(2026, 10, 6),
          endDate = LocalDate.of(2026, 10, 8),
          rentalPrice = 120,
          deposit = 60,
          pickupArea = "Ecublens",
          pickupPoint = pickupPoint,
          dropOffArea = "Renens",
          dropOffPoint = dropOffPoint,
          pickupAddress = pickupAddress,
          returnAddress = returnAddress,
          otherPerson =
              OtherPerson(uid = "mara", name = "Mara", averageRating = 4.6, reviewCount = 5),
          serverToday = today,
      )

  private val active =
      accepted.copy(
          status = RentalStatus.ACTIVE,
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
      )

  private val overdue =
      accepted.copy(
          status = RentalStatus.OVERDUE,
          startDate = LocalDate.of(2026, 9, 25),
          endDate = LocalDate.of(2026, 10, 2),
          lateFees = 17,
      )

  /** Records the links the Navigate button opens, instead of opening Google Maps. */
  private val uriHandler = FakeUriHandler()

  private fun setContent(state: () -> RentalDetailUiState) {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        RentalDetailContent(
            uiState = state(),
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
            // English is fixed so the descriptions pass on an emulator in any language.
            locale = Locale.ENGLISH,
        )
      }
    }
  }

  private fun setContent(state: RentalDetailUiState) = setContent { state }

  /**
   * Checks that the meeting point's box shows the map, not the placeholder, and that the map is
   * described as [description] and as no other map description.
   */
  private fun assertMapShown(description: String) {
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_map, useUnmergedTree = true).performScrollTo()
    composeTestRule
        .onNode(
            hasTestTag(C.Tag.pickup_map) and hasAnyAncestor(hasTestTag(C.Tag.rental_detail_map)),
            useUnmergedTree = true,
        )
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(C.Tag.pickup_map_placeholder, useUnmergedTree = true)
        .assertDoesNotExist()
    // Through Espresso: maps-compose sets the description on the underlying MapView, an Android
    // View, not in the Compose semantics, so the Compose finders cannot see it.
    composeTestRule.waitForIdle()
    onView(withContentDescription(description)).check(matches(isDisplayed()))
    for (other in allMapDescriptions - description) {
      onView(withContentDescription(other)).check(doesNotExist())
    }
  }

  /**
   * Checks that the meeting point's box shows the placeholder with [area] (no name when null), not
   * the map.
   */
  private fun assertPlaceholderShown(area: String?) {
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_map, useUnmergedTree = true).performScrollTo()
    composeTestRule
        .onNode(
            hasTestTag(C.Tag.pickup_map_placeholder) and
                hasAnyAncestor(hasTestTag(C.Tag.rental_detail_map)),
            useUnmergedTree = true,
        )
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map, useUnmergedTree = true).assertDoesNotExist()
    val name = composeTestRule.onNodeWithTag(C.Tag.pickup_map_area_name, useUnmergedTree = true)
    if (area == null) name.assertDoesNotExist() else name.assertTextEquals(area)
  }

  private fun assertAddressWithNavigate(addressTag: String, address: String, navigateTag: String) {
    composeTestRule
        .onNodeWithTag(addressTag, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(address)
    composeTestRule.onNodeWithTag(navigateTag).performScrollTo().assertIsEnabled()
  }

  private val pickupMapDescription
    get() = context.getString(R.string.rental_detail_pickup_map_description)

  private val returnMapDescription
    get() = context.getString(R.string.rental_detail_return_map_description)

  /** Every description a map can have: the two meeting points', and PickupMap's default. */
  private val allMapDescriptions
    get() =
        listOf(
            pickupMapDescription,
            returnMapDescription,
            context.getString(R.string.pickup_map_description),
        )

  @Test
  fun acceptedOnlineShowsThePickupPointsMapAboveTheAddress() {
    setContent(accepted)

    assertMapShown(pickupMapDescription)
    assertAddressWithNavigate(
        C.Tag.rental_detail_pickup_address,
        pickupAddress,
        C.Tag.rental_detail_pickup_navigate,
    )

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_pickup_navigate).performClick()

    assertEquals(listOf(directionsUrl(pickupAddress)), uriHandler.opened)
  }

  @Test
  fun acceptedOfflineShowsThePlaceholderAndKeepsTheAddresses() {
    setContent(accepted.copy(isOffline = true))

    assertPlaceholderShown("Ecublens")
    assertAddressWithNavigate(
        C.Tag.rental_detail_pickup_address,
        pickupAddress,
        C.Tag.rental_detail_pickup_navigate,
    )
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_return_address, useUnmergedTree = true)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.rental_detail_return_address, returnAddress))
  }

  @Test
  fun acceptedWithoutAPickupPointShowsThePlaceholder() {
    setContent(accepted.copy(pickupPoint = null))

    assertPlaceholderShown("Ecublens")
  }

  @Test
  fun acceptedWithABlankAreaAndNoPointShowsThePlaceholderWithoutAName() {
    setContent(accepted.copy(pickupArea = "", pickupPoint = null))

    assertPlaceholderShown(null)
  }

  @Test
  fun goingOfflineAndBackSwapsTheMapAndThePlaceholder() {
    var uiState by mutableStateOf(accepted)
    setContent { uiState }
    assertMapShown(pickupMapDescription)

    uiState = uiState.copy(isOffline = true)
    assertPlaceholderShown("Ecublens")

    uiState = uiState.copy(isOffline = false)
    assertMapShown(pickupMapDescription)
  }

  @Test
  fun activeOnlineShowsTheReturnPointsMapAboveTheAddress() {
    setContent(active)

    assertMapShown(returnMapDescription)
    assertAddressWithNavigate(
        C.Tag.rental_detail_return_address,
        returnAddress,
        C.Tag.rental_detail_return_navigate,
    )
  }

  @Test
  fun activeWithoutADropOffPointShowsThePlaceholderWithTheDropOffArea() {
    // The pickup point is known, but the return point must never fall back to it.
    setContent(active.copy(dropOffPoint = null))

    assertPlaceholderShown("Renens")
  }

  @Test
  fun activeOfflineShowsThePlaceholderWithTheDropOffArea() {
    setContent(active.copy(isOffline = true))

    assertPlaceholderShown("Renens")
    assertAddressWithNavigate(
        C.Tag.rental_detail_return_address,
        returnAddress,
        C.Tag.rental_detail_return_navigate,
    )
  }

  @Test
  fun overdueOnlineShowsTheReturnPointsMap() {
    setContent(overdue)

    assertMapShown(returnMapDescription)
    assertAddressWithNavigate(
        C.Tag.rental_detail_return_address,
        returnAddress,
        C.Tag.rental_detail_return_navigate,
    )
  }

  @Test
  fun overdueOfflineShowsThePlaceholderWithTheDropOffArea() {
    setContent(overdue.copy(isOffline = true))

    assertPlaceholderShown("Renens")
  }

  private fun assertCaption(text: String) {
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_map_caption, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(text)
  }

  private fun assertNoCaption() {
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_map_caption, useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun acceptedOnlineCaptionsTheMapAsTheListingsArea() {
    setContent(accepted)

    // Never the area copied on the rental, which may no longer match the listing's point.
    assertCaption(CAPTION)
  }

  @Test
  fun activeOnlineCaptionsTheMapAsTheListingsArea() {
    setContent(active)

    assertCaption(CAPTION)
  }

  @Test
  fun aBlankAreaWithAPointCaptionsTheMapAsTheListingsArea() {
    setContent(accepted.copy(pickupArea = ""))

    assertCaption(CAPTION)
  }

  @Test
  fun acceptedWithoutAPickupAddressHasNoCaption() {
    setContent(accepted.copy(pickupAddress = ""))

    assertMapShown(pickupMapDescription)
    assertNoCaption()
  }

  @Test
  fun activeWithoutAReturnAddressHasNoCaption() {
    setContent(active.copy(returnAddress = ""))

    assertMapShown(returnMapDescription)
    assertNoCaption()
  }

  @Test
  fun theMapHasNoCaptionOffline() {
    setContent(accepted.copy(isOffline = true))

    assertPlaceholderShown("Ecublens")
    assertNoCaption()
  }

  @Test
  fun theMapHasNoCaptionWithoutAPoint() {
    setContent(active.copy(dropOffPoint = null))

    assertPlaceholderShown("Renens")
    assertNoCaption()
  }

  @Test
  fun aRequestsMapHasNoCaption() {
    setContent(accepted.copy(status = RentalStatus.REQUESTED))

    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_pickup_area, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    assertNoCaption()
  }

  private companion object {
    const val CAPTION = "Map of the listing's area. Meet at the address below."
  }
}
