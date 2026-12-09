// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.wallet.FakeWalletRepository
import com.swent.polyloop.model.wallet.Wallet
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.createlisting.UnusedListingRepository
import com.swent.polyloop.utils.FakePhotoServerRule
import com.swent.polyloop.utils.FakePhotos
import com.swent.polyloop.utils.assertNoOfflineBanner
import com.swent.polyloop.utils.assertOfflineBannerAbove
import com.swent.polyloop.utils.waitUntilCenterIs
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ListingDetailScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  // Also keeps the example.com photos below off the network: they just fail to load.
  @get:Rule val fakePhotoServer = FakePhotoServerRule()

  /** The theme's grey, read while composing so it matches what the photos draw. */
  private var grey = Color.Unspecified

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val listing =
      Listing(
          id = "tent",
          ownerId = "owner",
          title = "Camping tent, 2 people",
          description = "Light 2-person tent, used three times.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = List(5) { "https://example.com/photo$it.jpg" },
          pricePerDay = 15,
          itemValue = 180,
          availableFrom = LocalDate.of(2026, 10, 6),
          availableTo = LocalDate.of(2026, 10, 20),
          status = ListingStatus.PUBLISHED,
          pickupArea = "Ecublens",
      )

  private val owner =
      UserProfile(
          uid = "owner",
          name = "Mara",
          averageRating = 4.6,
          reviewCount = 5,
      )

  private val today = LocalDate.of(2026, 10, 1)

  private fun oct(day: Int) = LocalDate.of(2026, 10, day)

  private var requestClicks = 0
  private var lenderClicks = 0
  private val confirmedDates = mutableListOf<Pair<LocalDate, LocalDate>>()

  private fun setContent(listing: Listing = this.listing) {
    composeTestRule.setContent {
      grey = MaterialTheme.colorScheme.surfaceVariant
      ListingDetailContent(
          uiState = ListingDetailUiState(listing = listing, availableBalance = 120),
          onRequestDates = { requestClicks++ },
          onConfirmDates = { start, end -> confirmedDates += start to end },
          onDismissDatePicker = {},
          onLenderClick = { lenderClicks++ },
          onRetry = {},
          today = today,
      )
    }
  }

  private fun setContent(uiState: ListingDetailUiState) {
    composeTestRule.setContent {
      ListingDetailContent(
          uiState = uiState,
          onRequestDates = {},
          onConfirmDates = { start, end -> confirmedDates += start to end },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
          today = today,
      )
    }
  }

  // For a test that changes the state after setContent; the screen follows it.
  private fun setContent(state: () -> ListingDetailUiState) {
    composeTestRule.setContent {
      ListingDetailContent(
          uiState = state(),
          onRequestDates = {},
          onConfirmDates = { start, end -> confirmedDates += start to end },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
          today = today,
      )
    }
  }

  private fun tapDays(vararg dates: LocalDate) = dates.forEach {
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(it)).performClick()
  }

  private fun waitForTag(tag: String) {
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun assertSectionText(tag: String, text: String) {
    composeTestRule
        .onNodeWithTag(tag, useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(text)
  }

  @Test
  fun shortTitleAndDescriptionShowNoSeeMore() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_title_toggle).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_description_toggle).assertDoesNotExist()
  }

  @Test
  fun longTitleIsCutBehindSeeMore() {
    setContent(listing.copy(title = "Camping tent for two people ".repeat(4).trim()))

    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_title_toggle)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.expandable_text_see_more))
        .performClick()
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_title_toggle)
        .assertTextEquals(context.getString(R.string.expandable_text_see_less))
  }

  @Test
  fun displaysTitlePriceAndDescription() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_screen).assertIsDisplayed()
    assertSectionText(C.Tag.listing_detail_title, "Camping tent, 2 people")
    assertSectionText(
        C.Tag.listing_detail_price,
        context.getString(R.string.listing_card_price, listing.pricePerDay) +
            " " +
            context.getString(R.string.listing_card_per_day),
    )
    assertSectionText(C.Tag.listing_detail_description, "Light 2-person tent, used three times.")
  }

  @Test
  fun badgeShowsFirstPhotoOfTotal() {
    setContent()

    assertSectionText(
        C.Tag.listing_detail_photo_badge,
        context.getString(R.string.listing_detail_photo_count, 1, listing.photoUrls.size),
    )
  }

  @Test
  fun swipingPhotosUpdatesBadge() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_photos).performTouchInput { swipeLeft() }

    assertSectionText(
        C.Tag.listing_detail_photo_badge,
        context.getString(R.string.listing_detail_photo_count, 2, listing.photoUrls.size),
    )
  }

  @Test
  fun noPhotosHidesBadge() {
    setContent(listing.copy(photoUrls = emptyList()))

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_photos).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_photo_badge).assertDoesNotExist()
  }

  private fun assertLenderRating(averageRating: Double, reviewCount: Int) =
      assertSectionText(
          C.Tag.listing_detail_lender_rating,
          context.resources.getQuantityString(
              R.plurals.profile_rating,
              reviewCount,
              averageRating,
              reviewCount,
          ),
      )

  @Test
  fun displaysTheOwnersNameAndRating() {
    setContent(uiState = ListingDetailUiState(listing = listing, owner = owner))

    assertSectionText(C.Tag.listing_detail_lender_name, "Mara")
    assertLenderRating(averageRating = 4.6, reviewCount = 5)
  }

  private fun assertLenderStars(filled: Int, empty: Int) {
    composeTestRule
        .onAllNodesWithTag(C.Tag.profile_star_filled, useUnmergedTree = true)
        .assertCountEquals(filled)
    composeTestRule
        .onAllNodesWithTag(C.Tag.profile_star_empty, useUnmergedTree = true)
        .assertCountEquals(empty)
  }

  @Test
  fun anAverageOf4Point8ShowsFiveGoldStars() {
    setContent(
        uiState = ListingDetailUiState(listing = listing, owner = owner.copy(averageRating = 4.8))
    )

    assertLenderStars(filled = 5, empty = 0)
  }

  @Test
  fun anAverageOf2Point5ShowsThreeGoldStarsAndTwoPaleOnes() {
    setContent(
        uiState = ListingDetailUiState(listing = listing, owner = owner.copy(averageRating = 2.5))
    )

    assertLenderStars(filled = 3, empty = 2)
  }

  @Test
  fun ownerWithoutReviewsShowsNoStars() {
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing,
                owner = owner.copy(averageRating = 0.0, reviewCount = 0),
            )
    )

    assertLenderStars(filled = 0, empty = 0)
  }

  @Test
  fun ownerWithoutReviewsShowsNoReviewsYet() {
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing,
                owner = owner.copy(averageRating = 0.0, reviewCount = 0),
            )
    )

    assertSectionText(
        C.Tag.listing_detail_lender_rating,
        context.getString(R.string.profile_no_reviews),
    )
  }

  @Test
  fun ownerWithABlankNameShowsThePlaceholderAndKeepsTheRating() {
    setContent(uiState = ListingDetailUiState(listing = listing, owner = owner.copy(name = " ")))

    assertSectionText(
        C.Tag.listing_detail_lender_name,
        context.getString(R.string.profile_name_placeholder),
    )
    assertSectionText(C.Tag.profile_avatar, "?")
    assertLenderRating(averageRating = 4.6, reviewCount = 5)
  }

  @Test
  fun unknownOwnerShowsThePlaceholderAndNoRating() {
    setContent(uiState = ListingDetailUiState(listing = listing, owner = null))

    assertSectionText(
        C.Tag.listing_detail_lender_name,
        context.getString(R.string.profile_name_placeholder),
    )
    assertSectionText(C.Tag.profile_avatar, "?")
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_lender_rating, useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun listingDetailScreenShowsTheOwnerItLoaded() {
    val viewModel =
        ListingDetailViewModel(
            "tent",
            listingRepository(loadListing = { Result.success(listing) }),
            FakeRentalRepository(),
            FakeAuthRepository(),
            FakeProfileRepository(profiles = listOf(owner)),
            FakeConnectivityRepository(),
            FakeWalletRepository(),
        )
    composeTestRule.setContent {
      ListingDetailScreen(
          viewModel = viewModel,
          onLenderClick = {},
          onOwnProfileClick = {},
          onRequestSent = {},
          onEdit = {},
          onDeleted = {},
      )
    }

    waitForTag(C.Tag.listing_detail_lender_card)
    assertSectionText(C.Tag.listing_detail_lender_name, "Mara")
    assertLenderRating(averageRating = 4.6, reviewCount = 5)
  }

  @Test
  fun displaysDepositAvailabilityAndNote() {
    setContent()

    val (from, to) =
        formatRangeEnds(
            listing.availableFrom,
            listing.availableTo,
            context.resources.configuration.locales[0],
            today,
        )
    assertSectionText(
        C.Tag.listing_detail_deposit,
        context.getString(R.string.listing_card_price, listing.itemValue),
    )
    assertSectionText(
        C.Tag.listing_detail_availability,
        context.getString(R.string.listing_detail_date_range, from, to),
    )
    assertSectionText(
        C.Tag.listing_detail_deposit_note,
        context.getString(R.string.listing_detail_deposit_note),
    )
  }

  @Test
  fun displaysPickupAreaCaption() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_pickup_area)
        .performScrollTo()
        .assertIsDisplayed()
    assertSectionText(
        C.Tag.listing_detail_pickup_caption,
        context.getString(R.string.listing_detail_pickup_caption),
    )
  }

  private val pointNearEpfl = MapPoint(latitude = 46.52, longitude = 6.57)

  /** Scrolls to the pickup area and checks it shows the map, not the placeholder. */
  private fun assertPickupMapShown() {
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_pickup_area).performScrollTo()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map_placeholder).assertDoesNotExist()
  }

  /** Scrolls to the pickup area and checks it shows the placeholder with [area], not the map. */
  private fun assertPickupPlaceholderShown(area: String) {
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_pickup_area).performScrollTo()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map_placeholder).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.pickup_map).assertDoesNotExist()
    assertSectionText(C.Tag.pickup_map_area_name, area)
  }

  @Test
  fun listingDetailScreenSwapsTheMapForThePlaceholderWhenGoingOffline() {
    val connectivity = FakeConnectivityRepository(online = true)
    val viewModel =
        ListingDetailViewModel(
            "tent",
            listingRepository(
                loadListing = { Result.success(listing.copy(pickupPoint = pointNearEpfl)) }
            ),
            FakeRentalRepository(),
            FakeAuthRepository(),
            FakeProfileRepository(),
            connectivity,
            FakeWalletRepository(),
        )
    composeTestRule.setContent {
      ListingDetailScreen(
          viewModel = viewModel,
          onLenderClick = {},
          onOwnProfileClick = {},
          onRequestSent = {},
          onEdit = {},
          onDeleted = {},
      )
    }
    waitForTag(C.Tag.listing_detail_pickup_area)
    assertPickupMapShown()
    assertSectionText(
        C.Tag.listing_detail_pickup_caption,
        context.getString(R.string.listing_detail_pickup_caption),
    )

    connectivity.setOnline(false)
    composeTestRule.waitForIdle()

    assertPickupPlaceholderShown("Ecublens")
  }

  @Test
  fun offlineBannerShowsOnlyWhileOffline() {
    val loaded = ListingDetailUiState(listing = listing, availableBalance = 120)
    var uiState by mutableStateOf(loaded.copy(isOffline = true))
    setContent { uiState }

    assertOfflineBannerAbove(composeTestRule, C.Tag.listing_detail_photos)
    assertSectionText(C.Tag.listing_detail_title, "Camping tent, 2 people")

    uiState = loaded

    assertNoOfflineBanner(composeTestRule)
  }

  @Test
  fun requestButtonIsPinnedAndCallsOnRequestDates() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_request_button)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.listing_detail_request_dates))
        .performClick()

    assertEquals(1, requestClicks)
    assertEquals(0, lenderClicks)
  }

  @Test
  fun requestButtonIsDisabledWhileTheBalanceIsUnknown() {
    setContent(uiState = ListingDetailUiState(listing = listing, availableBalance = null))

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertIsNotEnabled()
  }

  @Test
  fun requestButtonIsEnabledOnceTheBalanceIsKnown() {
    setContent(uiState = ListingDetailUiState(listing = listing, availableBalance = 0))

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertIsEnabled()
  }

  @Test
  fun requestButtonIsDisabledOfflineWithTheReason() {
    setContent(
        uiState = ListingDetailUiState(listing = listing, availableBalance = 120, isOffline = true)
    )

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertIsNotEnabled()
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_request_needs_connection)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.listing_detail_request_needs_connection))
  }

  @Test
  fun requestButtonHasNoReasonOnline() {
    setContent(uiState = ListingDetailUiState(listing = listing, availableBalance = 120))

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertIsEnabled()
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_request_needs_connection)
        .assertDoesNotExist()
  }

  @Test
  fun ownListingShowsNoReasonOffline() {
    setContent(
        uiState = ListingDetailUiState(listing = listing, isOwnListing = true, isOffline = true)
    )

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_request_needs_connection)
        .assertDoesNotExist()
  }

  @Test
  fun clickingLenderCardCallsOnLenderClick() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_lender_card).performScrollTo().performClick()

    assertEquals(1, lenderClicks)
    assertEquals(0, requestClicks)
  }

  @Test
  fun clickingLenderCardOnOwnListingCallsOnOwnProfileClick() {
    var ownProfileClicks = 0
    composeTestRule.setContent {
      ListingDetailContent(
          uiState = ListingDetailUiState(listing = listing, isOwnListing = true),
          onRequestDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onLenderClick = { lenderClicks++ },
          onRetry = {},
          today = today,
          onOwnProfileClick = { ownProfileClicks++ },
      )
    }

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_lender_card).performScrollTo().performClick()

    assertEquals(1, ownProfileClicks)
    assertEquals(0, lenderClicks)
  }

  @Test
  fun requestButtonStaysPinnedAfterScrollingToBottom() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_pickup_area).performScrollTo()

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertIsDisplayed()
  }

  @Test
  fun lenderAvatarShowsFirstLetterOfName() {
    setContent(uiState = ListingDetailUiState(listing = listing, owner = owner.copy(name = " léa")))

    assertSectionText(C.Tag.profile_avatar, "L")
  }

  @Test
  fun lenderAvatarShowsTheOwnersPhoto() {
    setContent(
        uiState =
            ListingDetailUiState(listing = listing, owner = owner.copy(photoUrl = FakePhotos.RED))
    )
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_lender_card).performScrollTo()

    composeTestRule.waitUntilCenterIs(Color.Red) {
      composeTestRule.onNodeWithTag(C.Tag.profile_avatar_photo, useUnmergedTree = true)
    }
    composeTestRule.onNodeWithTag(C.Tag.profile_avatar, useUnmergedTree = true).assertDoesNotExist()
  }

  private fun photoPage(index: Int) =
      composeTestRule.onNodeWithTag(C.Tag.listing_detail_photo_ + index, useUnmergedTree = true)

  private fun swipeToNextPhoto() =
      composeTestRule.onNodeWithTag(C.Tag.listing_detail_photos).performTouchInput { swipeLeft() }

  private fun assertBadge(current: Int, total: Int) =
      assertSectionText(
          C.Tag.listing_detail_photo_badge,
          context.getString(R.string.listing_detail_photo_count, current, total),
      )

  @Test
  fun firstPageShowsTheFirstPhoto() {
    setContent(listing.copy(photoUrls = listOf(FakePhotos.RED, FakePhotos.BLUE)))

    composeTestRule.waitUntilCenterIs(Color.Red) { photoPage(0) }
  }

  @Test
  fun swipingShowsTheNextPhoto() {
    setContent(listing.copy(photoUrls = listOf(FakePhotos.RED, FakePhotos.BLUE)))

    swipeToNextPhoto()

    composeTestRule.waitUntilCenterIs(Color.Blue) { photoPage(1) }
  }

  @Test
  fun eachPageSaysWhichPhotoItShows() {
    setContent(listing.copy(photoUrls = listOf(FakePhotos.RED, FakePhotos.BLUE)))

    photoPage(0).assertContentDescriptionEquals("Photo 1 of 2")
    swipeToNextPhoto()
    photoPage(1).assertContentDescriptionEquals("Photo 2 of 2")
  }

  @Test
  fun cannotSwipePastTheLastPhoto() {
    setContent(listing.copy(photoUrls = listOf(FakePhotos.RED)))

    swipeToNextPhoto()

    assertBadge(current = 1, total = 1)
    composeTestRule.waitUntilCenterIs(Color.Red) { photoPage(0) }
    photoPage(1).assertDoesNotExist()
  }

  @Test
  fun allTenPhotosCanBeReached() {
    val photos = List(9) { FakePhotos.RED } + FakePhotos.BLUE
    setContent(listing.copy(photoUrls = photos))

    repeat(9) { swipeToNextPhoto() }

    assertBadge(current = 10, total = 10)
    composeTestRule.waitUntilCenterIs(Color.Blue) { photoPage(9) }
  }

  @Test
  fun aBrokenPhotoDoesNotStopTheNextOneLoading() {
    setContent(listing.copy(photoUrls = listOf(FakePhotos.BROKEN, FakePhotos.RED)))

    composeTestRule.waitUntilCenterIs(grey) { photoPage(0) }
    swipeToNextPhoto()
    composeTestRule.waitUntilCenterIs(Color.Red) { photoPage(1) }
  }

  @Test
  fun noPhotosShowsOneGreyPageWithoutDescription() {
    setContent(listing.copy(photoUrls = emptyList()))

    composeTestRule.waitUntilCenterIs(grey) { photoPage(0) }
    photoPage(0).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
    photoPage(1).assertDoesNotExist()
  }

  @Test
  fun loadingStateShowsProgressIndicator() {
    setContent(uiState = ListingDetailUiState(isLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_loading).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_title).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertDoesNotExist()
  }

  @Test
  fun errorStateShowsMessageAndRetry() {
    setContent(uiState = ListingDetailUiState(errorMsg = "Network down"))

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_error).assertTextEquals("Network down")
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_retry_button)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.listing_detail_retry))
  }

  @Test
  fun blankErrorShowsGenericMessage() {
    setContent(uiState = ListingDetailUiState(errorMsg = ""))

    val fallback =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.listing_detail_error_fallback)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_error).assertTextEquals(fallback)
  }

  @Test
  fun notFoundStateShowsMessage() {
    setContent(uiState = ListingDetailUiState(listingNotFound = true))

    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_not_found)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.listing_detail_not_found))
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertDoesNotExist()
  }

  @Test
  fun loadingTakesPriorityOverError() {
    setContent(uiState = ListingDetailUiState(isLoading = true, errorMsg = "x"))

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_loading).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_error).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_retry_button).assertDoesNotExist()
  }

  @Test
  fun screenTagIsPresentInEveryState() {
    var uiState by mutableStateOf(ListingDetailUiState(isLoading = true))
    composeTestRule.setContent {
      ListingDetailContent(
          uiState = uiState,
          onRequestDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
          today = today,
      )
    }

    listOf(
            ListingDetailUiState(isLoading = true),
            ListingDetailUiState(errorMsg = "Network down"),
            ListingDetailUiState(listingNotFound = true),
            ListingDetailUiState(listing = listing),
        )
        .forEach { state ->
          uiState = state
          composeTestRule.onNodeWithTag(C.Tag.listing_detail_screen).assertIsDisplayed()
        }
  }

  @Test
  fun datePickerIsHiddenByDefault() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertDoesNotExist()
  }

  @Test
  fun datePickerShowsListingWindowAndPrice() {
    setContent(
        uiState =
            ListingDetailUiState(listing = listing, isDatePickerOpen = true, availableBalance = 120)
    )

    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertIsDisplayed()
    val (from, to) =
        formatRangeEnds(
            listing.availableFrom,
            listing.availableTo,
            context.resources.configuration.locales[0],
            today,
        )
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_available)
        .assertTextEquals(context.getString(R.string.date_picker_available, from, to))

    tapDays(oct(15), oct(17))

    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_summary_total)
        .assertTextEquals(context.getString(R.string.listing_card_price, 3 * listing.pricePerDay))
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_balance)
        .assertTextEquals(context.getString(R.string.listing_card_price, 120))
  }

  @Test
  fun sendRequestDisabledWhenTotalExceedsBalance() {
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing.copy(pricePerDay = 50),
                isDatePickerOpen = true,
                availableBalance = 120,
            )
    )

    tapDays(oct(15), oct(17))

    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_confirm_button)
        .performScrollTo()
        .assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.date_picker_balance_error).assertExists()
  }

  @Test
  fun sendRequestCallsOnConfirmDates() {
    setContent(
        uiState =
            ListingDetailUiState(listing = listing, isDatePickerOpen = true, availableBalance = 120)
    )

    tapDays(oct(15), oct(17))
    composeTestRule.onNodeWithTag(C.Tag.date_picker_confirm_button).performScrollTo().performClick()

    assertEquals(listOf(oct(15) to oct(17)), confirmedDates)
  }

  @Test
  fun openPickerOfflineDisablesSendAndSaysWhy() {
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing,
                isDatePickerOpen = true,
                availableBalance = 120,
                isOffline = true,
            )
    )

    tapDays(oct(15), oct(17))
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_send_error)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.listing_detail_send_needs_connection))
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_confirm_button)
        .performScrollTo()
        .assertIsNotEnabled()
        .performClick()

    assertEquals(emptyList<Pair<LocalDate, LocalDate>>(), confirmedDates)
  }

  @Test
  fun offlineReasonReplacesASendErrorInThePicker() {
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing,
                isDatePickerOpen = true,
                availableBalance = 120,
                sendError = "Network down",
                isOffline = true,
            )
    )

    composeTestRule
        .onAllNodesWithTag(C.Tag.date_picker_send_error)
        .assertCountEquals(1)
        .onFirst()
        .assertTextEquals(context.getString(R.string.listing_detail_send_needs_connection))
  }

  /**
   * A [ListingRepository] answering getListing with [loadListing], getBookedRanges with
   * [readBookedRanges].
   */
  private fun listingRepository(
      loadListing: (String) -> Result<Listing?>,
      readBookedRanges: (String) -> Result<List<BookedRange>?> = { Result.success(emptyList()) },
  ) =
      object : ListingRepository by UnusedListingRepository() {
        override suspend fun getListingsByOwner(
            ownerId: String,
            fromServer: Boolean,
        ): Result<List<Listing>> = Result.success(emptyList())

        override suspend fun getAllListings(): Result<List<Listing>> = Result.success(emptyList())

        override suspend fun getListing(id: String) = loadListing(id)

        override suspend fun getBookedRanges(id: String) = readBookedRanges(id)

        override suspend fun createListing(
            listing: Listing,
            addresses: ListingAddresses,
            photos: List<Uri>,
        ): Result<String> = error("Not used in this test")
      }

  @Test
  fun listingDetailScreenShowsErrorThenListingAfterRetry() {
    // Fails the first load, then returns the listing, so Retry must reach the ViewModel.
    var calls = 0
    val repository =
        listingRepository(
            loadListing = { id ->
              if (calls++ == 0) Result.failure(IllegalStateException("Network down"))
              else Result.success(listing.takeIf { it.id == id })
            }
        )
    val viewModel =
        ListingDetailViewModel(
            "tent",
            repository,
            FakeRentalRepository(),
            FakeAuthRepository(),
            FakeProfileRepository(),
            FakeConnectivityRepository(),
            FakeWalletRepository(),
        )
    var clickedOwnerId: String? = null
    composeTestRule.setContent {
      ListingDetailScreen(
          viewModel = viewModel,
          onLenderClick = { clickedOwnerId = it },
          onOwnProfileClick = {},
          onRequestSent = {},
          onEdit = {},
          onDeleted = {},
      )
    }

    waitForTag(C.Tag.listing_detail_error)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_error).assertTextEquals("Network down")
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_retry_button).performClick()

    waitForTag(C.Tag.listing_detail_title)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_lender_card).performScrollTo().performClick()
    assertEquals("owner", clickedOwnerId)
  }

  @Test
  fun ownListingShowsEditInsteadOfRequestAndEditOpensIt() {
    val edited = mutableListOf<String>()
    composeTestRule.setContent {
      ListingDetailContent(
          uiState = ListingDetailUiState(listing = listing, isOwnListing = true),
          onRequestDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
          today = today,
          onEdit = { edited += it },
          onDeleted = {},
      )
    }

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_edit_button).assertIsEnabled().performClick()

    composeTestRule.runOnIdle { assertEquals(listOf(listing.id), edited) }
  }

  @Test
  fun anOwnListingWithARentalInProgressDisablesDeleteAndSaysWhyWhileEditStays() {
    setContent(
        uiState =
            ListingDetailUiState(listing = listing, isOwnListing = true, hasRentalInProgress = true)
    )

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_edit_button).assertIsEnabled()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_button).assertIsNotEnabled()
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_delete_blocked)
        .assertTextEquals(context.getString(R.string.listing_detail_delete_blocked))
  }

  @Test
  fun sentRentalIdCallsOnRequestSentOnce() {
    val sent = mutableListOf<String>()
    composeTestRule.setContent {
      ListingDetailContent(
          uiState =
              ListingDetailUiState(
                  listing = listing,
                  isDatePickerOpen = true,
                  availableBalance = 120,
                  sentRentalId = "r1",
              ),
          onRequestDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
          today = today,
          onRequestSent = { sent += it },
          onEdit = {},
          onDeleted = {},
      )
    }
    composeTestRule.waitForIdle()

    assertEquals(listOf("r1"), sent)
    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertDoesNotExist()
  }

  @Test
  fun sendErrorIsShownInTheOpenPicker() {
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing,
                isDatePickerOpen = true,
                availableBalance = 120,
                sendError = "Network down",
            )
    )

    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_send_error)
        .performScrollTo()
        .assertTextEquals("Network down")
  }

  @Test
  fun pickerShowsBookedDaysAndTheDatesTakenMessage() {
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing,
                isDatePickerOpen = true,
                availableBalance = 120,
                disabledDates = setOf(oct(10)),
                refusal = RequestRefusal.DATES_TAKEN,
                sendError = "Network down",
            )
    )

    composeTestRule
        .onNodeWithTag(C.Tag.datePickerDay(oct(10)))
        .assertContentDescriptionEquals(context.getString(R.string.date_picker_day_booked, 10))
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_send_error)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.listing_detail_dates_taken))
  }

  @Test
  fun pickerShowsTheBalanceMessageWhenTheServerRefusesForFunds() {
    // The wallet read on the phone still covers the price: only the server knew it was too low.
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing,
                isDatePickerOpen = true,
                availableBalance = 120,
                refusal = RequestRefusal.NOT_ENOUGH_BALANCE,
            )
    )

    composeTestRule.onAllNodesWithTag(C.Tag.date_picker_balance_error).assertCountEquals(1)
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_balance_error)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.date_picker_not_enough_balance))
    composeTestRule.onNodeWithTag(C.Tag.date_picker_send_error).assertDoesNotExist()
  }

  @Test
  fun aBalanceRefusalThatTheNewBalanceConfirmsShowsItsMessageOnce() {
    // The wallet now read on the phone (120 PP) no longer covers 3 days at 50 PP either.
    setContent(
        uiState =
            ListingDetailUiState(
                listing = listing.copy(pricePerDay = 50),
                isDatePickerOpen = true,
                availableBalance = 120,
                refusal = RequestRefusal.NOT_ENOUGH_BALANCE,
            )
    )

    tapDays(oct(15), oct(17))

    composeTestRule.onAllNodesWithTag(C.Tag.date_picker_balance_error).assertCountEquals(1)
    composeTestRule.onNodeWithTag(C.Tag.date_picker_send_error).assertDoesNotExist()
  }

  @Test
  fun tappingADayCallsOnDayPicked() {
    var dayPicks = 0
    composeTestRule.setContent {
      ListingDetailContent(
          uiState =
              ListingDetailUiState(
                  listing = listing,
                  isDatePickerOpen = true,
                  availableBalance = 120,
              ),
          onRequestDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
          today = today,
          onDayPicked = { dayPicks++ },
      )
    }

    tapDays(oct(12))

    assertEquals(1, dayPicks)
  }

  @Test
  fun datesBookedMeanwhileThenNewDaysPickedSendsTheRequest() {
    // The picker and the ViewModel get the same fixed phone date. Six days in one month, starting
    // tomorrow, so the picker shows them all.
    val today = LocalDate.of(2026, 10, 1)
    val first = today.plusDays(1)
    val window = listing.copy(availableFrom = first, availableTo = first.plusDays(5))
    // Someone books the first day while the user is picking: only the send reads it.
    val repository =
        listingRepository(
            loadListing = { Result.success(window) },
            readBookedRanges = { Result.success(listOf(BookedRange(first, first))) },
        )
    val rentalRepository = FakeRentalRepository()
    val viewModel =
        ListingDetailViewModel(
            "tent",
            repository,
            rentalRepository,
            FakeAuthRepository(signedInUser = AuthUser("me", "loca@epfl.ch", "Loca")),
            FakeProfileRepository(),
            FakeConnectivityRepository(),
            FakeWalletRepository(wallet = Wallet(available = 489)),
            today = { today },
        )
    val sent = mutableListOf<String>()
    composeTestRule.setContent {
      CompositionLocalProvider(LocalToday provides today) {
        ListingDetailScreen(
            viewModel = viewModel,
            onLenderClick = {},
            onOwnProfileClick = {},
            onRequestSent = { sent += it },
            onEdit = {},
            onDeleted = {},
        )
      }
    }
    waitForTag(C.Tag.listing_detail_request_button)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).performClick()

    tapDays(first, first.plusDays(1))
    composeTestRule.onNodeWithTag(C.Tag.date_picker_confirm_button).performScrollTo().performClick()
    waitForTag(C.Tag.date_picker_send_error)
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_send_error)
        .assertTextEquals(context.getString(R.string.listing_detail_dates_taken))

    tapDays(first.plusDays(3))
    composeTestRule.onNodeWithTag(C.Tag.date_picker_send_error).assertDoesNotExist()
    tapDays(first.plusDays(4))
    composeTestRule.onNodeWithTag(C.Tag.date_picker_confirm_button).performScrollTo().performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000) { sent.isNotEmpty() }
    assertEquals(listOf(rentalRepository.rentals.single().id), sent)
    assertEquals(first.plusDays(3), rentalRepository.rentals.single().startDate)
  }

  @Test
  fun listingDetailScreenDisablesThenEnablesRequestingWithTheConnection() {
    // The picker and the ViewModel get the same fixed phone date, and the window starts tomorrow,
    // so its days can be picked.
    val today = LocalDate.of(2026, 10, 1)
    val first = today.plusDays(1)
    val window = listing.copy(availableFrom = first, availableTo = first.plusDays(5))
    val connectivity = FakeConnectivityRepository(online = true)
    val viewModel =
        ListingDetailViewModel(
            "tent",
            listingRepository(loadListing = { Result.success(window) }),
            FakeRentalRepository(),
            FakeAuthRepository(signedInUser = AuthUser("me", "loca@epfl.ch", "Loca")),
            FakeProfileRepository(),
            connectivity,
            FakeWalletRepository(wallet = Wallet(available = 489)),
            today = { today },
        )
    composeTestRule.setContent {
      CompositionLocalProvider(LocalToday provides today) {
        ListingDetailScreen(
            viewModel = viewModel,
            onLenderClick = {},
            onOwnProfileClick = {},
            onRequestSent = {},
            onEdit = {},
            onDeleted = {},
        )
      }
    }
    val requestButton = composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button)
    val requestReason = composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_needs_connection)
    waitForTag(C.Tag.listing_detail_request_button)
    requestButton.assertIsEnabled()
    requestReason.assertDoesNotExist()

    connectivity.setOnline(false)
    composeTestRule.waitForIdle()
    requestButton.assertIsNotEnabled()
    requestReason.assertIsDisplayed()

    connectivity.setOnline(true)
    composeTestRule.waitForIdle()
    requestButton.assertIsEnabled()
    requestReason.assertDoesNotExist()

    // An open picker keeps its days while offline, and can send again once back online.
    requestButton.performClick()
    tapDays(first, first.plusDays(1))
    connectivity.setOnline(false)
    composeTestRule.waitForIdle()
    val sendButton = composeTestRule.onNodeWithTag(C.Tag.date_picker_confirm_button)
    sendButton.performScrollTo().assertIsNotEnabled()
    composeTestRule
        .onNodeWithTag(C.Tag.date_picker_send_error)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.listing_detail_send_needs_connection))
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(first)).assertIsSelected()
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(first.plusDays(1))).assertIsSelected()

    connectivity.setOnline(true)
    composeTestRule.waitForIdle()
    sendButton.performScrollTo().assertIsEnabled()
    composeTestRule.onNodeWithTag(C.Tag.date_picker_send_error).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(first)).assertIsSelected()
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(first.plusDays(1))).assertIsSelected()
  }

  // ---------- deleting the own listing ----------

  private val deleteCalls = mutableListOf<String>()

  /** The own listing in [state], each delete callback recorded in [deleteCalls]. */
  private fun setOwnContent(state: () -> ListingDetailUiState) {
    composeTestRule.setContent {
      ListingDetailContent(
          uiState = state(),
          onRequestDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
          today = today,
          onDelete = { deleteCalls += "open" },
          onConfirmDelete = { deleteCalls += "confirm" },
          onDismissDelete = { deleteCalls += "dismiss" },
          onDeleted = { deleteCalls += "deleted" },
          onTogglePublished = { deleteCalls += "toggle" },
      )
    }
  }

  private val ownListing = ListingDetailUiState(listing = listing, isOwnListing = true)

  @Test
  fun deleteOnTheOwnListingAsksToConfirm() {
    setOwnContent { ownListing }

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_button).performClick()

    composeTestRule.runOnIdle { assertEquals(listOf("open"), deleteCalls) }
  }

  @Test
  fun deleteIsDisabledOfflineWhileEditStays() {
    setOwnContent { ownListing.copy(isOffline = true) }

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_button).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_edit_button).assertIsEnabled()
  }

  @Test
  fun theConfirmPopUpSaysHowManyRequestsAreDeclinedThenConfirmsOrDismisses() {
    setOwnContent { ownListing.copy(isDeleteConfirmOpen = true, pendingRequestCount = 2) }

    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_delete_requests)
        .assertTextEquals(
            context.resources.getQuantityString(R.plurals.listing_detail_delete_requests, 2, 2)
        )
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_confirm).performClick()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_dismiss).performClick()

    composeTestRule.runOnIdle { assertEquals(listOf("confirm", "dismiss"), deleteCalls) }
  }

  @Test
  fun theConfirmPopUpUsesAGeneralTextWhileTheCountIsUnknown() {
    setOwnContent { ownListing.copy(isDeleteConfirmOpen = true, pendingRequestCount = null) }

    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_delete_requests)
        .assertTextEquals(context.getString(R.string.listing_detail_delete_requests_unknown))
  }

  @Test
  fun whileDeletingBothButtonsWaitThenAFailureShowsItsErrorAndASuccessGoesBack() {
    var state by mutableStateOf(ownListing.copy(isDeleteConfirmOpen = true, isDeleting = true))
    setOwnContent { state }

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_confirm).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_dismiss).assertIsNotEnabled()

    state = state.copy(isDeleting = false, deleteFailed = true)
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_delete_error)
        .assertTextEquals(context.getString(R.string.listing_detail_delete_error))
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_confirm).assertIsEnabled()

    state = state.copy(isDeleteConfirmOpen = false, deleteFailed = false, isDeleted = true)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_delete_dialog).assertDoesNotExist()
    composeTestRule.runOnIdle { assertEquals(listOf("deleted"), deleteCalls) }
  }

  @Test
  fun unpublishSitsBetweenDeleteAndEditAndADraftSaysItAndOffersPublish() {
    var state by mutableStateOf(ownListing)
    setOwnContent { state }
    val status = composeTestRule.onNodeWithTag(C.Tag.listing_detail_status_button)

    status.assertTextEquals(context.getString(R.string.listing_detail_unpublish)).performClick()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_draft_note).assertDoesNotExist()
    composeTestRule.runOnIdle { assertEquals(listOf("toggle"), deleteCalls) }

    state = ownListing.copy(listing = listing.copy(status = ListingStatus.DRAFT))
    status.assertTextEquals(context.getString(R.string.listing_detail_publish))
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_draft_note)
        .assertTextEquals(context.getString(R.string.listing_detail_draft))
  }

  @Test
  fun aFailedStatusChangeShowsItsErrorAndTheButtonIsDisabledOffline() {
    var state by mutableStateOf(ownListing.copy(statusChangeFailed = true))
    setOwnContent { state }

    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_status_error)
        .assertTextEquals(context.getString(R.string.listing_detail_status_error))
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_status_button).assertIsEnabled()

    state = ownListing.copy(statusMayApplyLater = true)
    composeTestRule
        .onNodeWithTag(C.Tag.listing_detail_status_error)
        .assertTextEquals(context.getString(R.string.listing_detail_status_may_apply_later))

    state = ownListing.copy(isOffline = true)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_status_button).assertIsNotEnabled()
  }
}
