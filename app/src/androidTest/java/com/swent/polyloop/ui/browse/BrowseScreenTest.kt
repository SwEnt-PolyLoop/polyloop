// Edited with Claude.

package com.swent.polyloop.ui.browse

import android.Manifest
import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingFilter
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.model.location.FakeLocationRepository
import com.swent.polyloop.model.location.LocationRepository
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.location.hasCoarseLocationPermission
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.createlisting.UnusedListingRepository
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowseScreenTest {

  // Browse asks for the coarse location when it is not granted; granted here, no dialog opens.
  @get:Rule(order = 0)
  val locationPermissionRule = GrantPermissionRule.grant(Manifest.permission.ACCESS_COARSE_LOCATION)

  @get:Rule val composeTestRule = createComposeRule()

  // Signed in as "me", who owns none of the listings below.
  private val authRepository = SignedInAuthRepository(AuthUser("me", "me@epfl.ch", "Me"))

  private val listings =
      listOf("tent", "projector", "drill", "helmet", "bike", "guitar").map { id ->
        Listing(
            id = id,
            ownerId = "owner",
            title = "Item $id",
            description = "Description of $id",
            category = ListingCategory.OTHER,
            photoUrls = emptyList(),
            pricePerDay = 10,
            itemValue = 100,
            availableFrom = LocalDate.of(2026, 10, 1),
            availableTo = LocalDate.of(2026, 12, 31),
            status = ListingStatus.PUBLISHED,
            pickupArea = "Ecublens",
        )
      }

  // What the header shows when Browse opens, with the filters hidden.
  private val headerTags =
      listOf(
          C.Tag.browse_title,
          C.Tag.browse_search_bar,
          C.Tag.browse_filters_button,
          C.Tag.browse_map_toggle,
          C.Tag.browse_list_toggle,
      )

  // The filters, hidden until the filters button is tapped.
  private val filterTags =
      listOf(C.Tag.browse_category_chips, C.Tag.browse_category_all, C.Tag.browse_dates_chip)

  private fun setContent(
      uiState: BrowseUiState = BrowseUiState(listings = listings),
      onListingClick: (String) -> Unit = {},
  ) {
    composeTestRule.setContent {
      BrowseContent(uiState = uiState, onListingClick = onListingClick, onRetry = {})
    }
  }

  private fun setContentWithViewModel(
      listings: List<Listing>,
      onListingClick: (String) -> Unit = {},
      locationRepository: LocationRepository = FakeLocationRepository(),
      online: Boolean = true,
      hasLocationPermission: (Context) -> Boolean = ::hasCoarseLocationPermission,
      wrap: @Composable (@Composable () -> Unit) -> Unit = { it() },
      host: (@Composable () -> Unit) -> Unit = { composeTestRule.setContent(it) },
      today: () -> LocalDate = { oct13 },
  ): BrowseViewModel {
    val repository =
        object : ListingRepository by UnusedListingRepository() {
          override suspend fun getListingsByOwner(
              ownerId: String,
              fromServer: Boolean,
          ): Result<List<Listing>> = Result.success(emptyList())

          override suspend fun getAllListings(): Result<List<Listing>> = Result.success(listings)

          override suspend fun getListing(id: String): Result<Listing?> = Result.success(null)

          override suspend fun getBookedRanges(id: String) =
              Result.success(emptyList<BookedRange>())

          override suspend fun createListing(
              listing: Listing,
              addresses: ListingAddresses,
              photos: List<Uri>,
          ): Result<String> = error("Not used in this test")
        }
    val viewModel =
        BrowseViewModel(
            repository,
            authRepository,
            FakeConnectivityRepository(online),
            locationRepository,
            today,
        )
    host {
      wrap {
        BrowseScreen(
            viewModel = viewModel,
            onListingClick = onListingClick,
            hasLocationPermission = hasLocationPermission,
        )
      }
    }
    return viewModel
  }

  /** A registry that records each permission requested and answers it with [granted]. */
  private class RecordingRegistry(private val granted: Boolean) : ActivityResultRegistry() {
    val requests = mutableListOf<String>()

    override fun <I, O> onLaunch(
        requestCode: Int,
        contract: ActivityResultContract<I, O>,
        input: I,
        options: ActivityOptionsCompat?,
    ) {
      requests += input as String
      @Suppress("UNCHECKED_CAST") dispatchResult(requestCode, granted as O)
    }
  }

  private fun withRegistry(
      registry: ActivityResultRegistry
  ): @Composable (@Composable () -> Unit) -> Unit = { content ->
    val owner =
        object : ActivityResultRegistryOwner {
          override val activityResultRegistry = registry
        }
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { content() }
  }

  @Test
  fun locationPermissionIsAskedOnceWhenNotGrantedAndTheAnswerReadsThePositionAgain() {
    val registry = RecordingRegistry(granted = false)
    val location = FakeLocationRepository()
    setContentWithViewModel(
        listings,
        locationRepository = location,
        online = false,
        hasLocationPermission = { false },
        wrap = withRegistry(registry),
    )

    composeTestRule.waitForIdle()
    // The read when Browse is shown, then the one after the answer.
    composeTestRule.waitUntil(timeoutMillis = 5_000) { location.reads >= 2 }
    assertEquals(listOf(Manifest.permission.ACCESS_COARSE_LOCATION), registry.requests)
  }

  @Test
  fun locationPermissionIsNotAskedWhenGranted() {
    val registry = RecordingRegistry(granted = true)
    val location = FakeLocationRepository()
    setContentWithViewModel(
        listings,
        locationRepository = location,
        online = false,
        hasLocationPermission = { true },
        wrap = withRegistry(registry),
    )

    composeTestRule.waitUntil(timeoutMillis = 5_000) { location.reads >= 1 }
    composeTestRule.waitForIdle()
    assertTrue(registry.requests.isEmpty())
  }

  @Test
  fun refusedLocationPermissionIsNotAskedAgainWhenBrowseIsComposedAgainWithItsSavedState() {
    val registry = RecordingRegistry(granted = false)
    val restorationTester = StateRestorationTester(composeTestRule)
    setContentWithViewModel(
        listings,
        online = false,
        hasLocationPermission = { false },
        wrap = withRegistry(registry),
        host = { restorationTester.setContent(it) },
    )
    composeTestRule.waitForIdle()
    assertEquals(1, registry.requests.size)

    restorationTester.emulateSavedInstanceStateRestore()
    composeTestRule.waitForIdle()

    assertEquals(1, registry.requests.size)
  }

  private fun waitForTag(tag: String) {
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
  }

  @Test
  fun headerPartsAreDisplayed() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.browse_screen).assertIsDisplayed()
    headerTags.forEach { composeTestRule.onNodeWithTag(it).assertIsDisplayed() }
    filterTags.forEach { composeTestRule.onNodeWithTag(it).assertDoesNotExist() }
  }

  @Test
  fun shownFiltersAreDisplayedUnderTheSearchBar() {
    setContent(uiState = BrowseUiState(listings = listings, filtersShown = true))

    (headerTags + filterTags).forEach { composeTestRule.onNodeWithTag(it).assertIsDisplayed() }
  }

  @Test
  fun loadingStateShowsProgressIndicator() {
    setContent(uiState = BrowseUiState(isLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.browse_loading).assertIsDisplayed()
  }

  @Test
  fun loadingWithListingsKeepsThemDisplayed() {
    setContent(uiState = BrowseUiState(listings = listings, isLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.browse_list).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_loading).assertDoesNotExist()
  }

  @Test
  fun blankErrorShowsGenericMessage() {
    setContent(uiState = BrowseUiState(errorMsg = ""))

    val fallback =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.browse_error_fallback)
    composeTestRule.onNodeWithTag(C.Tag.browse_error).assertTextEquals(fallback)
  }

  @Test
  fun emptyListShowsEmptyState() {
    setContent(uiState = BrowseUiState(listings = emptyList()))

    composeTestRule
        .onNodeWithTag(C.Tag.browse_empty)
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.browse_empty))
  }

  @Test
  fun filterWithoutMatchShowsNoResults() {
    setContent(uiState = BrowseUiState(listings = listings, filter = ListingFilter(query = "zzz")))

    composeTestRule
        .onNodeWithTag(C.Tag.browse_empty)
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.browse_no_results))
  }

  @Test
  fun onlineShowsNoOfflineBanner() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.browse_offline).assertDoesNotExist()
  }

  @Test
  fun offlineShowsBannerAndOfflineStateInsteadOfListings() {
    var myRentalsOpened = false
    composeTestRule.setContent {
      BrowseContent(
          uiState = BrowseUiState(listings = listings, isOffline = true),
          onListingClick = {},
          onRetry = {},
          onOpenMyRentals = { myRentalsOpened = true },
      )
    }

    composeTestRule
        .onNodeWithTag(C.Tag.offline_banner)
        .assertIsDisplayed()
        // The text is a child of the tagged banner row.
        .assert(hasAnyDescendant(hasText(string(R.string.offline_banner))))
    composeTestRule.onNodeWithTag(C.Tag.browse_title).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_offline).assertIsDisplayed()
    // Browsing needs a connection: no filters and no listings, even the ones already loaded.
    (headerTags + filterTags - C.Tag.browse_title + C.Tag.browse_list).forEach {
      composeTestRule.onNodeWithTag(it).assertDoesNotExist()
    }

    composeTestRule.onNodeWithTag(C.Tag.browse_offline_my_rentals_button).performClick()
    assertTrue(myRentalsOpened)
  }

  @Test
  fun browseScreenFollowsTheConnection() {
    val connectivity = FakeConnectivityRepository(online = true)
    val repository =
        object : ListingRepository by UnusedListingRepository() {
          override suspend fun getListingsByOwner(
              ownerId: String,
              fromServer: Boolean,
          ): Result<List<Listing>> = Result.success(emptyList())

          override suspend fun getAllListings(): Result<List<Listing>> = Result.success(listings)

          override suspend fun getListing(id: String): Result<Listing?> = Result.success(null)

          override suspend fun getBookedRanges(id: String) =
              Result.success(emptyList<BookedRange>())

          override suspend fun createListing(
              listing: Listing,
              addresses: ListingAddresses,
              photos: List<Uri>,
          ): Result<String> = error("Not used in this test")
        }
    val viewModel =
        BrowseViewModel(
            repository,
            authRepository,
            connectivity,
            FakeLocationRepository(),
            today = { oct13 },
        )
    composeTestRule.setContent { BrowseScreen(viewModel = viewModel) }
    waitForTag(C.Tag.browse_list)

    connectivity.setOnline(false)
    waitForTag(C.Tag.browse_offline)
    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_list).assertDoesNotExist()

    connectivity.setOnline(true)
    waitForTag(C.Tag.browse_list)
    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertDoesNotExist()
  }

  @Test
  fun reconnectingKeepsListingsDisplayedWhileReloading() {
    // The first load returns the listings; the reload after reconnecting never finishes.
    val connectivity = FakeConnectivityRepository(online = true)
    var calls = 0
    val repository =
        object : ListingRepository by UnusedListingRepository() {
          override suspend fun getListingsByOwner(
              ownerId: String,
              fromServer: Boolean,
          ): Result<List<Listing>> = Result.success(emptyList())

          override suspend fun getAllListings(): Result<List<Listing>> =
              if (calls++ == 0) Result.success(listings) else awaitCancellation()

          override suspend fun getListing(id: String): Result<Listing?> = Result.success(null)

          override suspend fun getBookedRanges(id: String) =
              Result.success(emptyList<BookedRange>())

          override suspend fun createListing(
              listing: Listing,
              addresses: ListingAddresses,
              photos: List<Uri>,
          ): Result<String> = error("Not used in this test")
        }
    val viewModel =
        BrowseViewModel(
            repository,
            authRepository,
            connectivity,
            FakeLocationRepository(),
            today = { oct13 },
        )
    composeTestRule.setContent { BrowseScreen(viewModel = viewModel) }
    waitForTag(C.Tag.browse_list)
    connectivity.setOnline(false)
    waitForTag(C.Tag.browse_offline)

    connectivity.setOnline(true)
    composeTestRule.waitUntil(timeoutMillis = 5_000) { calls == 2 }

    composeTestRule.onNodeWithTag(C.Tag.browse_list).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_loading).assertDoesNotExist()
  }

  private fun string(id: Int) =
      InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

  @Test
  fun everyCardCanBeReachedByScrolling() {
    setContent()

    listings.forEach { listing ->
      val cardTag = C.Tag.listing_card_ + listing.id
      composeTestRule.onNodeWithTag(C.Tag.browse_list).performScrollToNode(hasTestTag(cardTag))
      composeTestRule.onNodeWithTag(cardTag).assertIsDisplayed()
    }
  }

  @Test
  fun pressingHeaderControlsOpensNoListing() {
    var clickedId: String? = null
    setContent(onListingClick = { clickedId = it })

    listOf(C.Tag.browse_map_toggle, C.Tag.browse_list_toggle).forEach {
      composeTestRule.onNodeWithTag(it).performClick()
    }

    assertNull(clickedId)
  }

  @Test
  fun mapToggleShowsTheMapAndListToggleShowsTheListAgain() {
    setContentWithViewModel(listings)
    waitForTag(C.Tag.browse_list)
    composeTestRule.onNodeWithTag(C.Tag.browse_list_toggle).assertIsSelected()

    composeTestRule.onNodeWithTag(C.Tag.browse_map_toggle).performClick()
    composeTestRule.onNodeWithTag(C.Tag.browse_map).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_list).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.browse_map_toggle).assertIsSelected()

    composeTestRule.onNodeWithTag(C.Tag.browse_list_toggle).performClick()
    composeTestRule.onNodeWithTag(C.Tag.browse_list).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_map).assertDoesNotExist()
  }

  @Test
  fun offlineShowsTheOfflineStateInsteadOfTheMap() {
    setContent(
        uiState = BrowseUiState(listings = listings, view = BrowseView.MAP, isOffline = true)
    )

    composeTestRule.onNodeWithTag(C.Tag.browse_offline).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_map).assertDoesNotExist()
  }

  private val ecublens = MapPoint(latitude = 46.52, longitude = 6.57)

  private val lausanne = MapPoint(latitude = 46.51, longitude = 6.63)

  // Two pins on the map: the tent and the projector share Ecublens, the drill is in Lausanne.
  private val listingsOnTheMap =
      listOf(
          listings[0].copy(pickupPoint = ecublens),
          listings[1].copy(pickupPoint = ecublens),
          listings[2].copy(pickupPoint = lausanne),
      )

  /** Shows [listingsOnTheMap] on the map, with the pin at [selectedPoint] selected, if any. */
  private fun setMapContent(selectedPoint: MapPoint?, onListingClick: (String) -> Unit = {}) {
    setContent(
        uiState =
            BrowseUiState(
                listings = listingsOnTheMap,
                view = BrowseView.MAP,
                selectedPoint = selectedPoint,
            ),
        onListingClick = onListingClick,
    )
  }

  @Test
  fun selectedPinShowsItsListingsUnderTheMap() {
    setMapContent(selectedPoint = ecublens)

    composeTestRule.onNodeWithTag(C.Tag.browse_map).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_pin_listings).assertIsDisplayed()
    listOf("tent", "projector").forEach { id ->
      val cardTag = C.Tag.listing_card_ + id
      composeTestRule
          .onNodeWithTag(C.Tag.browse_pin_listings)
          .performScrollToNode(hasTestTag(cardTag))
      composeTestRule.onNodeWithTag(cardTag).assertIsDisplayed()
    }
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "drill").assertDoesNotExist()
  }

  @Test
  fun tappingACardUnderTheMapOpensItsListing() {
    var clickedId: String? = null
    setMapContent(selectedPoint = lausanne, onListingClick = { clickedId = it })

    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "drill").performClick()

    assertEquals("drill", clickedId)
  }

  @Test
  fun cardsUnderTheMapAllHaveTheSameHeight() {
    // A long title that wrapped would make its card taller, so the row would change height on a
    // swipe and the map above it would jump.
    val longTitle =
        listingsOnTheMap[1].copy(
            title = "Mountain bike with a helmet, a lock and two bags for a weekend away"
        )
    setContent(
        uiState =
            BrowseUiState(
                listings = listOf(listingsOnTheMap[0], longTitle),
                view = BrowseView.MAP,
                selectedPoint = ecublens,
            )
    )

    val heights =
        listOf("tent", "projector").map { id ->
          val cardTag = C.Tag.listing_card_ + id
          composeTestRule
              .onNodeWithTag(C.Tag.browse_pin_listings)
              .performScrollToNode(hasTestTag(cardTag))
          composeTestRule.onNodeWithTag(cardTag).fetchSemanticsNode().size.height
        }

    assertEquals(heights[0], heights[1])
  }

  // ---------- distances ----------

  private fun locationOf(id: String) =
      composeTestRule.onNode(
          hasTestTag(C.Tag.listing_card_location) and
              hasAnyAncestor(hasTestTag(C.Tag.listing_card_ + id)),
          useUnmergedTree = true,
      )

  @Test
  fun listCardShowsItsDistanceAndACardWithoutOneShowsOnlyItsArea() {
    setContent(
        uiState =
            BrowseUiState(
                listings = listings,
                distancesMeters = mapOf(listings[0].id to 350.0),
            )
    )

    locationOf(listings[0].id).assertTextEquals("350 m · Ecublens")
    composeTestRule
        .onNodeWithTag(C.Tag.browse_list)
        .performScrollToNode(hasTestTag(C.Tag.listing_card_ + listings[1].id))
    locationOf(listings[1].id).assertTextEquals("Ecublens")
  }

  @Test
  fun cardsUnderTheMapShowTheirDistance() {
    setContent(
        uiState =
            BrowseUiState(
                listings = listingsOnTheMap,
                view = BrowseView.MAP,
                selectedPoint = ecublens,
                distancesMeters = mapOf("tent" to 1200.0),
            )
    )

    locationOf("tent").assertTextEquals("1.2 km · Ecublens")
    composeTestRule
        .onNodeWithTag(C.Tag.browse_pin_listings)
        .performScrollToNode(hasTestTag(C.Tag.listing_card_ + "projector"))
    locationOf("projector").assertTextEquals("Ecublens")
  }

  @Test
  fun noCardsShowUnderTheMapWithoutASelection() {
    setMapContent(selectedPoint = null)

    composeTestRule.onNodeWithTag(C.Tag.browse_map).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_pin_listings).assertDoesNotExist()
    listingsOnTheMap.forEach {
      composeTestRule.onNodeWithTag(C.Tag.listing_card_ + it.id).assertDoesNotExist()
    }
  }

  @Test
  fun pinSelectedThroughTheViewModelShowsItsCardsUntilCleared() {
    // Pins are drawn inside the Google map, so a Compose test cannot tap them: it calls the
    // ViewModel functions the map is given instead.
    val viewModel = setContentWithViewModel(listingsOnTheMap)
    // selectPin drops a point with no pin, so the listings must be loaded first.
    waitForTag(C.Tag.listing_card_ + "tent")
    composeTestRule.onNodeWithTag(C.Tag.browse_map_toggle).performClick()

    composeTestRule.runOnIdle { viewModel.selectPin(ecublens) }
    composeTestRule.onNodeWithTag(C.Tag.browse_pin_listings).assertIsDisplayed()
    listOf("tent", "projector").forEach { id ->
      val cardTag = C.Tag.listing_card_ + id
      composeTestRule
          .onNodeWithTag(C.Tag.browse_pin_listings)
          .performScrollToNode(hasTestTag(cardTag))
      composeTestRule.onNodeWithTag(cardTag).assertIsDisplayed()
    }
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "drill").assertDoesNotExist()

    composeTestRule.runOnIdle { viewModel.clearSelection() }
    composeTestRule.onNodeWithTag(C.Tag.browse_map).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_pin_listings).assertDoesNotExist()
  }

  // ---------- dates ----------

  private val oct13 = LocalDate.of(2026, 10, 13)

  @Test
  fun datePickerShowsWhileOpenWithTheDaysFromTomorrow() {
    composeTestRule.setContent {
      BrowseContent(
          uiState = BrowseUiState(listings = listings, isDatePickerOpen = true),
          onListingClick = {},
          onRetry = {},
          today = oct13,
      )
    }

    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertIsDisplayed()
    // A rental starts tomorrow at the earliest.
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(oct13)).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(oct13.plusDays(1))).assertIsEnabled()
  }

  @Test
  fun datePickerIsHiddenWhileClosed() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertDoesNotExist()
  }

  @Test
  fun datePickerIsHiddenOfflineEvenWhileOpen() {
    var uiState by mutableStateOf(BrowseUiState(listings = listings, isDatePickerOpen = true))
    composeTestRule.setContent {
      BrowseContent(uiState = uiState, onListingClick = {}, onRetry = {}, today = oct13)
    }
    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertIsDisplayed()

    uiState = uiState.copy(isOffline = true)
    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertDoesNotExist()

    // Back online, it shows again, as the ViewModel kept it open.
    uiState = uiState.copy(isOffline = false)
    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertIsDisplayed()
  }

  @Test
  fun pickingDaysShowsOnlyTheListingsFreeOnThemUntilTheyAreCleared() {
    // The tent is booked on 17 Oct; the projector is free all month.
    val booked =
        listings[0].copy(
            bookedRanges =
                listOf(BookedRange(LocalDate.of(2026, 10, 17), LocalDate.of(2026, 10, 17)))
        )
    setContentWithViewModel(
        listOf(booked, listings[1]),
        wrap = { content -> CompositionLocalProvider(LocalToday provides oct13) { content() } },
        today = { oct13 },
    )
    waitForTag(C.Tag.listing_card_ + "tent")

    composeTestRule.onNodeWithTag(C.Tag.browse_filters_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.browse_dates_chip).performClick()
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(LocalDate.of(2026, 10, 15))).performClick()
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(LocalDate.of(2026, 10, 18))).performClick()
    composeTestRule.onNodeWithTag(C.Tag.date_picker_confirm_button).performClick()

    composeTestRule.onNodeWithTag(C.Tag.date_picker_sheet).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.browse_dates_chip).assertTextEquals("15 – 18 Oct")
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "projector").assertIsDisplayed()

    composeTestRule.onNodeWithTag(C.Tag.browse_clear_dates).performClick()

    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "projector").assertIsDisplayed()
  }

  @Test
  fun aNewDayChecksThePickedDaysAgainstIt() {
    // Browse stays open from 13 to 14 Oct, the first day picked.
    var day by mutableStateOf(oct13)
    var clock = oct13
    val viewModel =
        setContentWithViewModel(
            listings,
            wrap = { content -> CompositionLocalProvider(LocalToday provides day) { content() } },
            today = { clock },
        )
    waitForTag(C.Tag.listing_card_ + "tent")
    composeTestRule.runOnIdle { viewModel.setDates(oct13.plusDays(1), oct13.plusDays(3)) }
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertIsDisplayed()

    clock = oct13.plusDays(1)
    day = clock

    // A request can no longer start on 14 Oct, now today.
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertDoesNotExist()
  }

  @Test
  fun aListingThatEndsDisappearsAtMidnight() {
    // The tent's last day is 14 Oct; Browse stays open from 13 to 14 Oct.
    var day by mutableStateOf(oct13)
    var clock = oct13
    setContentWithViewModel(
        listOf(listings[0].copy(availableTo = oct13.plusDays(1)), listings[1]),
        wrap = { content -> CompositionLocalProvider(LocalToday provides day) { content() } },
        today = { clock },
    )
    waitForTag(C.Tag.listing_card_ + "tent")
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertIsDisplayed()

    clock = oct13.plusDays(1)
    day = clock

    // 14 Oct is now today: a rental starts tomorrow at the earliest, after the window.
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "projector").assertIsDisplayed()
  }

  @Test
  fun aListingThatEndedWhileBrowseWasHiddenIsGoneWhenItComesBack() {
    var shown by mutableStateOf(true)
    var clock = oct13
    setContentWithViewModel(
        listOf(listings[0].copy(availableTo = oct13.plusDays(1)), listings[1]),
        wrap = { content ->
          CompositionLocalProvider(LocalToday provides oct13) { if (shown) content() }
        },
        today = { clock },
    )
    waitForTag(C.Tag.listing_card_ + "tent")
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertIsDisplayed()

    shown = false
    composeTestRule.waitForIdle()
    // LocalToday stays on 13 Oct on purpose, so only coming back on screen can trigger the check.
    clock = oct13.plusDays(1)
    shown = true
    waitForTag(C.Tag.listing_card_ + "projector")

    // 14 Oct, the tent's last day, is now today: the check runs again when Browse comes back,
    // though
    // LocalToday did not change.
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "projector").assertIsDisplayed()
  }

  @Test
  fun tappingCardCallsOnListingClickWithItsId() {
    var clickedId: String? = null
    setContent(onListingClick = { clickedId = it })

    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "projector").performClick()

    assertEquals("projector", clickedId)
  }

  @Test
  fun browseScreenShowsErrorThenListingsAfterRetry() {
    // Fails the first load, then returns the listings, so Retry must reach the ViewModel.
    var calls = 0
    val repository =
        object : ListingRepository by UnusedListingRepository() {
          override suspend fun getListingsByOwner(
              ownerId: String,
              fromServer: Boolean,
          ): Result<List<Listing>> = Result.success(emptyList())

          override suspend fun getAllListings(): Result<List<Listing>> =
              if (calls++ == 0) Result.failure(IllegalStateException("Network down"))
              else Result.success(listings)

          override suspend fun getListing(id: String): Result<Listing?> = Result.success(null)

          override suspend fun getBookedRanges(id: String) =
              Result.success(emptyList<BookedRange>())

          override suspend fun createListing(
              listing: Listing,
              addresses: ListingAddresses,
              photos: List<Uri>,
          ): Result<String> = error("Not used in this test")
        }
    val viewModel =
        BrowseViewModel(
            repository,
            authRepository,
            FakeConnectivityRepository(),
            FakeLocationRepository(),
            today = { oct13 },
        )
    var clickedId: String? = null
    composeTestRule.setContent {
      BrowseScreen(viewModel = viewModel, onListingClick = { clickedId = it })
    }

    waitForTag(C.Tag.browse_error)
    composeTestRule.onNodeWithTag(C.Tag.browse_error).assertTextEquals("Network down")
    composeTestRule.onNodeWithTag(C.Tag.browse_retry_button).performClick()

    waitForTag(C.Tag.browse_list)
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + "tent").performClick()
    assertEquals("tent", clickedId)
  }

  /**
   * Scrolls the lazy chip row to the chip with [tag] before clicking it, in case it is off screen.
   */
  private fun clickChip(tag: String) {
    composeTestRule.onNodeWithTag(C.Tag.browse_category_chips).performScrollToNode(hasTestTag(tag))
    composeTestRule.onNodeWithTag(tag).performClick()
  }

  /**
   * Checks that the list shows exactly the listings [ids]: each can be reached by scrolling, and
   * every other listing has no card.
   */
  private fun assertShownListings(vararg ids: String) {
    listings.forEach { listing ->
      val cardTag = C.Tag.listing_card_ + listing.id
      if (listing.id in ids) {
        composeTestRule.onNodeWithTag(C.Tag.browse_list).performScrollToNode(hasTestTag(cardTag))
        composeTestRule.onNodeWithTag(cardTag).assertIsDisplayed()
      } else {
        composeTestRule.onNodeWithTag(cardTag).assertDoesNotExist()
      }
    }
  }

  @Test
  fun ownListingIsNotDisplayed() {
    setContentWithViewModel(listings.map { if (it.id == "drill") it.copy(ownerId = "me") else it })
    waitForTag(C.Tag.browse_list)

    assertShownListings("tent", "projector", "helmet", "bike", "guitar")
  }

  @Test
  fun searchFiltersListingsAndClearingRestoresThem() {
    setContentWithViewModel(listings)
    waitForTag(C.Tag.browse_list)

    composeTestRule.onNodeWithTag(C.Tag.browse_search_bar).performTextInput("drill")
    assertShownListings("drill")

    composeTestRule.onNodeWithTag(C.Tag.browse_clear_search).performClick()
    assertShownListings(*listings.map { it.id }.toTypedArray())
  }

  @Test
  fun searchFieldNeverShowsMoreThanTheLongestQuery() {
    setContentWithViewModel(listings)
    waitForTag(C.Tag.browse_list)
    val longest = "a".repeat(ListingFilter.MAX_QUERY_LENGTH)

    // A paste longer than the limit, then one more character typed at the limit.
    composeTestRule.onNodeWithTag(C.Tag.browse_search_bar).performTextInput("a".repeat(150))
    composeTestRule.onNodeWithTag(C.Tag.browse_search_bar).performTextInput("b")

    composeTestRule
        .onNodeWithTag(C.Tag.browse_search_bar)
        .assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(longest))
        )
  }

  @Test
  fun categoryChipsToggleTheirCategoryAndAllClearsThem() {
    val categories =
        mapOf("tent" to ListingCategory.SPORTS_OUTDOOR, "projector" to ListingCategory.ELECTRONICS)
    setContentWithViewModel(
        listings.map { it.copy(category = categories[it.id] ?: ListingCategory.OTHER) }
    )
    waitForTag(C.Tag.browse_list)
    val electronicsChip = C.Tag.browseCategoryChip(ListingCategory.ELECTRONICS)
    val sportsChip = C.Tag.browseCategoryChip(ListingCategory.SPORTS_OUTDOOR)

    composeTestRule.onNodeWithTag(C.Tag.browse_filters_button).performClick()
    clickChip(electronicsChip)
    assertShownListings("projector")

    clickChip(sportsChip)
    assertShownListings("projector", "tent")

    clickChip(electronicsChip)
    assertShownListings("tent")

    clickChip(electronicsChip)
    clickChip(C.Tag.browse_category_all)
    assertShownListings(*listings.map { it.id }.toTypedArray())
  }

  // ---------- hiding the filters ----------

  @Test
  fun hiddenFiltersKeepApplyingInTheListAndOnTheMapWithTheirCountOnTheButton() {
    setContentWithViewModel(
        listings.map {
          if (it.id == "projector") it.copy(category = ListingCategory.ELECTRONICS) else it
        }
    )
    waitForTag(C.Tag.browse_list)
    val filtersButton = composeTestRule.onNodeWithTag(C.Tag.browse_filters_button)
    val electronicsChip = C.Tag.browseCategoryChip(ListingCategory.ELECTRONICS)
    composeTestRule.onNodeWithTag(C.Tag.browse_filters_badge).assertDoesNotExist()

    filtersButton.performClick()
    clickChip(electronicsChip)
    filtersButton.performClick()

    composeTestRule.onNodeWithTag(C.Tag.browse_filters_panel).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.browse_filters_badge).assertTextEquals("1")
    assertShownListings("projector")

    // On the map and back, the filters stay hidden and on.
    composeTestRule.onNodeWithTag(C.Tag.browse_map_toggle).performClick()
    composeTestRule.onNodeWithTag(C.Tag.browse_map).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_filters_badge).assertTextEquals("1")
    filtersButton.performClick()
    composeTestRule.onNodeWithTag(electronicsChip).assertIsSelected()
    composeTestRule.onNodeWithTag(C.Tag.browse_list_toggle).performClick()
    assertShownListings("projector")
  }

  /** A [LocationRepository] whose reads wait until the test answers them. */
  private class GatedLocationRepository : LocationRepository {
    private val pending = mutableListOf<CompletableDeferred<MapPoint?>>()

    val reads
      get() = pending.size

    override suspend fun currentPosition(): MapPoint? =
        CompletableDeferred<MapPoint?>().also { pending += it }.await()

    override suspend fun suggestAddresses(query: String): Result<List<AddressSuggestion>> =
        Result.success(emptyList())

    /** Answers every read still waiting with [position]. */
    fun answer(position: MapPoint?) = pending.forEach { it.complete(position) }
  }

  @Test
  fun distanceChipsAreGreyedOutWithTheReasonUntilThePositionIsKnown() {
    val location = GatedLocationRepository()
    val viewModel =
        setContentWithViewModel(
            listings,
            locationRepository = location,
            hasLocationPermission = { true },
        )
    waitForTag(C.Tag.browse_list)
    composeTestRule.onNodeWithTag(C.Tag.browse_filters_button).performClick()
    val chips = DistanceRadius.entries.map { C.Tag.browseDistanceChip(it) }

    // Reading the first position.
    composeTestRule.waitUntil(timeoutMillis = 5_000) { location.reads >= 1 }
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_locating).assertIsDisplayed()
    chips.forEach { composeTestRule.onNodeWithTag(it).assertIsNotEnabled() }

    // No position.
    composeTestRule.runOnIdle { location.answer(null) }
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_unavailable).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_locating).assertDoesNotExist()
    chips.forEach { composeTestRule.onNodeWithTag(it).assertIsNotEnabled() }

    // Read again, and found.
    composeTestRule.runOnIdle { viewModel.refreshLocation() }
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_locating).assertIsDisplayed()
    composeTestRule.runOnIdle { location.answer(ecublens) }
    chips.forEach { composeTestRule.onNodeWithTag(it).assertIsEnabled() }
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_locating).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_unavailable).assertDoesNotExist()
  }

  @Test
  fun withoutThePermissionTheDistanceChipsOnlySayToTurnOnLocation() {
    val location = GatedLocationRepository()
    setContentWithViewModel(
        listings,
        locationRepository = location,
        hasLocationPermission = { false },
        wrap = withRegistry(RecordingRegistry(granted = false)),
    )
    waitForTag(C.Tag.browse_list)
    composeTestRule.onNodeWithTag(C.Tag.browse_filters_button).performClick()

    // A read still waits, but without the permission it is not shown as getting the position.
    composeTestRule.waitUntil(timeoutMillis = 5_000) { location.reads >= 1 }
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_unavailable).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.browse_distance_locating).assertDoesNotExist()
  }

  /** An [AuthRepository] where [user] is signed in, or nobody when null; Browse only reads it. */
  private class SignedInAuthRepository(var user: AuthUser?) : AuthRepository {
    override suspend fun signUp(name: String, email: String, password: String) =
        AuthResult.Success(Unit)

    override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> =
        error("Not used by Browse")

    override suspend fun resendVerificationEmail(email: String, password: String) =
        AuthResult.Success(Unit)

    override fun getCurrentUser(): AuthUser? = user

    override fun signOut() {}
  }
}
