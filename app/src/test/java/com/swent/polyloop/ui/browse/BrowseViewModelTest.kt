// Edited with Claude.

package com.swent.polyloop.ui.browse

import android.net.Uri
import androidx.lifecycle.ViewModel
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.connectivity.ConnectivityRepository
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
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModelTest {

  private fun listing(id: String, status: ListingStatus = ListingStatus.PUBLISHED) =
      Listing(
          id = id,
          ownerId = "user1",
          title = "Item $id",
          description = "Description of $id",
          category = ListingCategory.OTHER,
          photoUrls = List(3) { "https://example.com/$id$it.jpg" },
          pricePerDay = 10,
          itemValue = 100,
          availableFrom = LocalDate.of(2026, 10, 6),
          availableTo = LocalDate.of(2026, 10, 20),
          status = status,
      )

  private val listings = listOf(listing("tent"), listing("drill"))

  private lateinit var repository: FakeListingRepository

  // Signed in as "me", who owns none of the listings above.
  private lateinit var authRepository: SignedInAuthRepository

  private lateinit var connectivity: FakeConnectivityRepository

  private lateinit var locationRepository: FakeLocationRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    repository = FakeListingRepository(listings = listings)
    authRepository = SignedInAuthRepository(AuthUser("me", "me@epfl.ch", "Me"))
    connectivity = FakeConnectivityRepository(online = true)
    locationRepository = FakeLocationRepository()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun initLoadsListings() {
    val state =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value

    assertEquals(listings, state.listings)
    assertFalse(state.isLoading)
    assertNull(state.errorMsg)
  }

  @Test
  fun draftListingIsHidden() {
    val published = listing("tent")
    // Returns the DRAFT unfiltered, unlike FakeListingRepository, so the ViewModel must hide it.
    val unfiltered =
        object : ListingRepository {
          override suspend fun getListingCount(ownerId: String) = Result.success(0)

          override suspend fun getListingsByOwner(
              ownerId: String,
              fromServer: Boolean,
          ): Result<List<Listing>> = Result.success(emptyList())

          override suspend fun getAllListings(): Result<List<Listing>> =
              Result.success(listOf(published, listing("draft", ListingStatus.DRAFT)))

          override suspend fun getListing(id: String): Result<Listing?> = Result.success(null)

          override suspend fun getBookedRanges(id: String) =
              Result.success(emptyList<BookedRange>())

          override suspend fun createListing(
              listing: Listing,
              addresses: ListingAddresses,
              photos: List<Uri>,
          ): Result<String> = error("Not used in this test")
        }

    assertEquals(
        listOf(published),
        BrowseViewModel(unfiltered, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value
            .listings,
    )
  }

  @Test
  fun failureSetsErrorMsgAndStopsLoading() {
    repository.failure = IllegalStateException("Network down")
    val state =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value

    assertEquals("Network down", state.errorMsg)
    assertFalse(state.isLoading)
  }

  @Test
  fun failureWithoutMessageStillSetsAnError() {
    repository.failure = RuntimeException()

    // Blank, not null: the screen shows its generic error text.
    assertEquals(
        "",
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value
            .errorMsg,
    )
  }

  @Test
  fun failureKeepsPreviouslyLoadedListings() {
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
    repository.failure = IllegalStateException("Network down")

    vm.refresh()

    assertEquals("Network down", vm.uiState.value.errorMsg)
    assertEquals(listings, vm.uiState.value.listings)
  }

  @Test
  fun refreshAfterFailureClearsErrorWhileLoading() {
    repository.failure = IllegalStateException("Network down")
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })

    repository.failure = null
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    vm.refresh()
    assertTrue(vm.uiState.value.isLoading)
    assertNull(vm.uiState.value.errorMsg)

    gate.complete(Unit)

    assertFalse(vm.uiState.value.isLoading)
    assertEquals(listings, vm.uiState.value.listings)
  }

  // --- Own listings ---

  private val myListing = listing("my-camera").copy(ownerId = "me")

  @Test
  fun ownListingsAreHidden() {
    repository.listings = listings + myListing

    assertEquals(
        listings,
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value
            .listings,
    )
  }

  @Test
  fun ownListingsStayHiddenAfterRefresh() {
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
    val myBike = listing("my-bike").copy(ownerId = "me")
    repository.listings = listings + myListing + myBike

    vm.refresh()

    assertEquals(listings, vm.uiState.value.listings)
  }

  @Test
  fun allListingsShownWhenNobodySignedIn() {
    repository.listings = listings + myListing
    authRepository.user = null

    assertEquals(
        listings + myListing,
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value
            .listings,
    )
  }

  // --- Offline ---

  @Test
  fun startsLoadingUntilTheNetworkStatusIsKnown() {
    // A network status that never arrives, so the ViewModel cannot decide yet.
    val unknown =
        object : ConnectivityRepository {
          override val isOnline = emptyFlow<Boolean>()
        }

    val state =
        BrowseViewModel(repository, authRepository, unknown, locationRepository, { oct(1) })
            .uiState
            .value

    assertTrue(state.isLoading)
    assertFalse(state.isOffline)
  }

  @Test
  fun startingOfflineShowsOfflineStateWithoutLoading() {
    connectivity.setOnline(false)

    val state =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value

    assertTrue(state.isOffline)
    assertFalse(state.isLoading)
    assertTrue(state.listings.isEmpty())
  }

  @Test
  fun onlineThenOfflineThenOnlineKeepsThenReloadsTheListings() {
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
    assertEquals(listings, vm.uiState.value.listings)

    connectivity.setOnline(false)
    assertTrue(vm.uiState.value.isOffline)
    // Kept, though hidden: they come back with the connection.
    assertEquals(listings, vm.uiState.value.listings)

    val tent = listing("tent")
    repository.listings = listOf(tent)
    connectivity.setOnline(true)

    val state = vm.uiState.value
    assertFalse(state.isOffline)
    assertFalse(state.isLoading)
    assertEquals(listOf(tent), state.listings)
  }

  @Test
  fun reconnectingClearsALoadError() {
    repository.failure = IllegalStateException("Network down")
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
    connectivity.setOnline(false)
    repository.failure = null

    connectivity.setOnline(true)

    assertNull(vm.uiState.value.errorMsg)
    assertEquals(listings, vm.uiState.value.listings)
  }

  @Test
  fun goingOfflineCancelsTheLoadInProgress() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
    assertTrue(vm.uiState.value.isLoading)

    connectivity.setOnline(false)
    gate.complete(Unit)

    assertFalse(vm.uiState.value.isLoading)
    assertTrue(vm.uiState.value.listings.isEmpty())
  }

  @Test
  fun aNewLoadReplacesTheOneInProgress() {
    val firstGate = CompletableDeferred<Unit>()
    repository.gate = firstGate
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })

    val tent = listing("tent")
    repository.listings = listOf(tent)
    repository.gate = null
    vm.refresh()
    // The first load would return the same listings, but it was cancelled: nothing changes.
    repository.listings = listings
    firstGate.complete(Unit)

    assertEquals(listOf(tent), vm.uiState.value.listings)
  }

  // --- Filter ---

  private val tent = listing("tent").copy(category = ListingCategory.SPORTS_OUTDOOR)
  private val projector = listing("projector").copy(category = ListingCategory.ELECTRONICS)
  private val drill = listing("drill").copy(category = ListingCategory.TOOLS_DIY)

  private fun filterViewModel(): BrowseViewModel {
    repository.listings = listOf(tent, projector, drill)
    return BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
  }

  @Test
  fun allListingsAreVisibleWithoutFilter() {
    assertEquals(listOf(tent, projector, drill), filterViewModel().uiState.value.visibleListings)
  }

  @Test
  fun setQueryShowsOnlyMatchingListings() {
    val vm = filterViewModel()

    vm.setQuery("drill")

    assertEquals("drill", vm.uiState.value.filter.query)
    assertEquals(listOf(drill), vm.uiState.value.visibleListings)
  }

  @Test
  fun setQueryKeepsOnlyTheFirstHundredCharactersOfAPaste() {
    val vm = filterViewModel()
    val paste = "drill ".repeat(25)

    vm.setQuery(paste)

    assertEquals(paste.take(ListingFilter.MAX_QUERY_LENGTH), vm.uiState.value.filter.query)
    assertEquals(listOf(drill), vm.uiState.value.visibleListings)
  }

  @Test
  fun setQueryKeepsAQueryOfExactlyTheLimit() {
    val vm = filterViewModel()
    val query = "a".repeat(ListingFilter.MAX_QUERY_LENGTH)

    vm.setQuery(query)

    assertEquals(query, vm.uiState.value.filter.query)
  }

  @Test
  fun toggleCategorySelectsThenDeselectsIt() {
    val vm = filterViewModel()

    vm.toggleCategory(ListingCategory.ELECTRONICS)
    vm.toggleCategory(ListingCategory.SPORTS_OUTDOOR)
    assertEquals(
        setOf(ListingCategory.ELECTRONICS, ListingCategory.SPORTS_OUTDOOR),
        vm.uiState.value.filter.categories,
    )
    assertEquals(listOf(tent, projector), vm.uiState.value.visibleListings)

    vm.toggleCategory(ListingCategory.ELECTRONICS)
    assertEquals(setOf(ListingCategory.SPORTS_OUTDOOR), vm.uiState.value.filter.categories)
    assertEquals(listOf(tent), vm.uiState.value.visibleListings)
  }

  @Test
  fun clearCategoriesKeepsTheQuery() {
    val vm = filterViewModel()
    vm.setQuery("item")
    vm.toggleCategory(ListingCategory.ELECTRONICS)

    vm.clearCategories()

    assertEquals(ListingFilter(query = "item"), vm.uiState.value.filter)
    assertEquals(listOf(tent, projector, drill), vm.uiState.value.visibleListings)
  }

  @Test
  fun refreshKeepsTheFilterAndAppliesItToTheNewListings() {
    val vm = filterViewModel()
    vm.toggleCategory(ListingCategory.ELECTRONICS)
    val speaker = listing("speaker").copy(category = ListingCategory.ELECTRONICS)
    repository.listings = listOf(tent, projector, drill, speaker)

    vm.refresh()

    assertEquals(setOf(ListingCategory.ELECTRONICS), vm.uiState.value.filter.categories)
    assertEquals(listOf(projector, speaker), vm.uiState.value.visibleListings)
  }

  // ---------- list or map ----------

  @Test
  fun listIsShownByDefault() =
      assertEquals(
          BrowseView.LIST,
          BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
              .uiState
              .value
              .view,
      )

  @Test
  fun showMapThenShowListSwitchesTheViewAndKeepsTheFilter() {
    val vm = filterViewModel()
    vm.setQuery("drill")

    vm.showMap()
    assertEquals(BrowseView.MAP, vm.uiState.value.view)
    assertEquals(listOf(drill), vm.uiState.value.visibleListings)

    vm.showList()
    assertEquals(BrowseView.LIST, vm.uiState.value.view)
    assertEquals(listOf(drill), vm.uiState.value.visibleListings)
  }

  @Test
  fun refreshKeepsTheMapView() {
    val vm = filterViewModel()
    vm.showMap()

    vm.refresh()

    assertEquals(BrowseView.MAP, vm.uiState.value.view)
  }

  // ---------- pins ----------

  private val ecublens = MapPoint(46.52, 6.57)
  private val renens = MapPoint(46.54, 6.59)

  @Test
  fun listingsAtTheSamePointShareOnePinAndListingsWithoutAPointHaveNone() {
    val tentHere = tent.copy(pickupPoint = ecublens)
    val drillThere = drill.copy(pickupPoint = renens)
    val bikeHere = listing("bike").copy(pickupPoint = ecublens)
    repository.listings = listOf(tentHere, projector, drillThere, bikeHere)

    val pins =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
            .uiState
            .value
            .pins

    assertEquals(
        listOf(
            BrowsePin(ecublens, listOf(tentHere, bikeHere)),
            BrowsePin(renens, listOf(drillThere)),
        ),
        pins,
    )
  }

  @Test
  fun pinsFollowTheSearchAndCategories() {
    val tentHere = tent.copy(pickupPoint = ecublens)
    val projectorHere = projector.copy(pickupPoint = ecublens)
    val drillThere = drill.copy(pickupPoint = renens)
    repository.listings = listOf(tentHere, projectorHere, drillThere)
    val vm =
        BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })

    vm.setQuery("drill")
    assertEquals(listOf(BrowsePin(renens, listOf(drillThere))), vm.uiState.value.pins)

    vm.setQuery("")
    vm.toggleCategory(ListingCategory.ELECTRONICS)
    assertEquals(listOf(BrowsePin(ecublens, listOf(projectorHere))), vm.uiState.value.pins)
  }

  @Test
  fun noPinsWhenNoListingHasAPoint() =
      assertEquals(emptyList<BrowsePin>(), filterViewModel().uiState.value.pins)

  // ---------- selected pin ----------

  private val tentHere = tent.copy(pickupPoint = ecublens)
  private val projectorHere = projector.copy(pickupPoint = ecublens)
  private val drillThere = drill.copy(pickupPoint = renens)

  /** A ViewModel whose tent and projector share the Ecublens pin, and the drill is in Renens. */
  private fun pinViewModel(): BrowseViewModel {
    repository.listings = listOf(tentHere, projectorHere, drillThere)
    return BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
  }

  @Test
  fun selectingAPinGivesItsListingsAndClearingTheSelectionRemovesThem() {
    val vm = pinViewModel()
    assertNull(vm.uiState.value.selectedPin)

    vm.selectPin(ecublens)
    assertEquals(BrowsePin(ecublens, listOf(tentHere, projectorHere)), vm.uiState.value.selectedPin)

    vm.clearSelection()
    assertNull(vm.uiState.value.selectedPoint)
    assertNull(vm.uiState.value.selectedPin)
  }

  @Test
  fun filterKeepingSomeListingsOfTheSelectedPinKeepsTheSelection() {
    val vm = pinViewModel()
    vm.selectPin(ecublens)

    vm.toggleCategory(ListingCategory.ELECTRONICS)

    assertEquals(BrowsePin(ecublens, listOf(projectorHere)), vm.uiState.value.selectedPin)
  }

  @Test
  fun filterHidingTheSelectedPinDropsTheSelectionForGood() {
    val vm = pinViewModel()
    vm.selectPin(ecublens)

    vm.setQuery("drill")
    assertNull(vm.uiState.value.selectedPoint)
    assertNull(vm.uiState.value.selectedPin)

    vm.setQuery("")
    assertNull(vm.uiState.value.selectedPin)
  }

  @Test
  fun reloadWithoutTheSelectedPinDropsTheSelectionForGood() {
    val vm = pinViewModel()
    vm.selectPin(ecublens)

    // Both Ecublens listings were unpublished meanwhile.
    repository.listings = listOf(drillThere)
    vm.refresh()
    assertNull(vm.uiState.value.selectedPoint)

    repository.listings = listOf(tentHere, projectorHere, drillThere)
    vm.refresh()
    assertNull(vm.uiState.value.selectedPin)
  }

  @Test
  fun selectingAPointWithoutAPinSelectsNothing() {
    val vm = pinViewModel()

    vm.selectPin(MapPoint(46.60, 6.70))

    assertNull(vm.uiState.value.selectedPoint)
    assertNull(vm.uiState.value.selectedPin)
  }

  @Test
  fun showingTheListClearsTheSelection() {
    val vm = pinViewModel()
    vm.showMap()
    vm.selectPin(ecublens)

    vm.showList()
    vm.showMap()

    assertNull(vm.uiState.value.selectedPoint)
    assertNull(vm.uiState.value.selectedPin)
  }

  // ---------- distance ----------

  private val phone = MapPoint(46.52, 6.57)

  // Meters per degree of latitude on the sphere distanceMeters uses.
  private val metersPerDegree = 6_371_000.0 * Math.PI / 180

  /** A point [meters] north of [phone], so its distance from it is [meters]. */
  private fun north(meters: Double) = MapPoint(phone.latitude + meters / metersPerDegree, 6.57)

  private fun at(id: String, meters: Double) = listing(id).copy(pickupPoint = north(meters))

  private fun distanceViewModel(vararg ls: Listing, position: MapPoint? = phone): BrowseViewModel {
    repository.listings = ls.toList()
    locationRepository.position = position
    return BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })
  }

  private fun BrowseViewModel.ids() = uiState.value.listings.map { it.id }

  @Test
  fun listingsAreSortedByDistanceWithTheirDistancesInMeters() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0))

    assertEquals(listOf("near", "far"), vm.ids())
    assertEquals(setOf("near", "far"), vm.uiState.value.distancesMeters.keys)
    assertEquals(350.0, vm.uiState.value.distancesMeters["near"]!!, 0.5)
    assertEquals(3300.0, vm.uiState.value.distancesMeters["far"]!!, 0.5)
  }

  @Test
  fun refusedPermissionKeepsTheOrderAndShowsNoDistance() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0), position = null)

    assertEquals(listOf("far", "near"), vm.ids())
    assertTrue(vm.uiState.value.distancesMeters.isEmpty())
  }

  @Test
  fun listingWithoutAPointComesLastWithNoDistance() {
    val noPoint = listing("nowhere")
    val vm = distanceViewModel(noPoint, at("far", 3300.0), at("near", 350.0))

    assertEquals(listOf("near", "far", "nowhere"), vm.ids())
    assertEquals(setOf("near", "far"), vm.uiState.value.distancesMeters.keys)
  }

  @Test
  fun listingsWithoutADistanceKeepTheirOrderAmongThemselves() {
    val vm = distanceViewModel(listing("b"), at("near", 350.0), listing("a"))

    assertEquals(listOf("near", "b", "a"), vm.ids())
  }

  @Test
  fun distanceOrderSurvivesASearchWithEqualRelevance() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0), at("mid", 1200.0))

    vm.setQuery("item")

    assertEquals(listOf("near", "mid", "far"), vm.uiState.value.visibleListings.map { it.id })
  }

  @Test
  fun aBetterMatchStillRanksBeforeANearerListing() {
    val far = at("far", 3300.0).copy(title = "Mountain bike")
    val near = at("near", 350.0).copy(title = "Tent", description = "Fits a bike")
    val vm = distanceViewModel(far, near)

    vm.setQuery("bike")

    assertEquals(listOf("far", "near"), vm.uiState.value.visibleListings.map { it.id })
  }

  @Test
  fun pinsFollowTheDistanceOrder() {
    val farPoint = north(3300.0)
    val nearPoint = north(350.0)
    val far = listing("far").copy(pickupPoint = farPoint)
    val near = listing("near").copy(pickupPoint = nearPoint)
    val near2 = listing("near2").copy(pickupPoint = nearPoint)
    val vm = distanceViewModel(far, near2, near)

    assertEquals(
        listOf(BrowsePin(nearPoint, listOf(near2, near)), BrowsePin(farPoint, listOf(far))),
        vm.uiState.value.pins,
    )
  }

  @Test
  fun selectedPinSurvivesReadingThePositionAgain() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0))
    vm.selectPin(north(350.0))

    locationRepository.position = null
    vm.refreshLocation()

    assertEquals(north(350.0), vm.uiState.value.selectedPoint)
    assertEquals(listOf("far", "near"), vm.ids())
  }

  @Test
  fun positionIsReadAgainAfterRefreshLocation() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0), position = null)
    assertEquals(listOf("far", "near"), vm.ids())

    locationRepository.position = phone
    vm.refreshLocation()

    assertEquals(listOf("near", "far"), vm.ids())
    assertEquals(350.0, vm.uiState.value.distancesMeters["near"]!!, 0.5)
  }

  @Test
  fun positionIsReadAgainAfterAReload() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0), position = null)

    locationRepository.position = phone
    vm.refresh()

    assertEquals(listOf("near", "far"), vm.ids())
  }

  @Test
  fun readingTheSamePositionAgainKeepsTheListAndItsSelection() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0), at("mid", 1200.0))
    vm.selectPin(north(1200.0))
    val before = vm.uiState.value
    val reads = locationRepository.reads

    vm.refreshLocation()

    assertEquals(reads + 1, locationRepository.reads)
    assertEquals(listOf("near", "mid", "far"), vm.ids())
    assertEquals(before, vm.uiState.value)
  }

  @Test
  fun creatingTheViewModelDoesNotReadThePositionByItself() {
    connectivity.setOnline(false)
    val reads = locationRepository.reads
    BrowseViewModel(repository, authRepository, connectivity, locationRepository, { oct(1) })

    assertEquals(reads, locationRepository.reads)
  }

  @Test
  fun losingThePositionRemovesTheDistances() {
    val vm = distanceViewModel(at("far", 3300.0), at("near", 350.0))
    assertEquals(listOf("near", "far"), vm.ids())

    locationRepository.position = null
    vm.refreshLocation()

    assertEquals(listOf("far", "near"), vm.ids())
    assertTrue(vm.uiState.value.distancesMeters.isEmpty())
  }

  // ---------- distance filter ----------

  @Test
  fun browseOpensOnAnyWithEveryListing() {
    val vm = distanceViewModel(at("near", 350.0), at("far", 12_000.0), listing("nowhere"))

    assertEquals(DistanceRadius.ANY, vm.uiState.value.radius)
    assertTrue(vm.uiState.value.hasPosition)
    assertEquals(listOf("near", "far", "nowhere"), vm.visibleIds())
  }

  @Test
  fun eachRadiusKeepsOnlyTheListingsWithinIt() {
    val vm =
        distanceViewModel(
            at("m800", 800.0),
            at("km3", 3_000.0),
            at("km7", 7_000.0),
            at("km12", 12_000.0),
        )

    vm.setRadius(DistanceRadius.KM_1)
    assertEquals(listOf("m800"), vm.visibleIds())
    vm.setRadius(DistanceRadius.KM_5)
    assertEquals(listOf("m800", "km3"), vm.visibleIds())
    vm.setRadius(DistanceRadius.KM_10)
    assertEquals(listOf("m800", "km3", "km7"), vm.visibleIds())
    vm.setRadius(DistanceRadius.ANY)
    assertEquals(listOf("m800", "km3", "km7", "km12"), vm.visibleIds())
  }

  @Test
  fun theRadiusComparesTheDistanceShownOnTheCard() {
    // 1,049 m reads "1.0 km" on its card, so the 1 km chip keeps it; 1,050 m reads "1.1 km".
    listOf(DistanceRadius.KM_1, DistanceRadius.KM_5, DistanceRadius.KM_10).forEach { radius ->
      val border = radius.meters!!.toDouble()
      val state =
          BrowseUiState(
              listings = listOf(listing("edge"), listing("beyond")),
              distancesMeters = mapOf("edge" to border + 49, "beyond" to border + 50),
              hasPosition = true,
              radius = radius,
          )

      assertEquals(radius.name, listOf("edge"), state.visibleListings.map { it.id })
    }
  }

  @Test
  fun theRadiusAndTheDatesFilterTogether() {
    val nearFree = at("nearFree", 350.0)
    val nearBooked =
        at("nearBooked", 350.0).copy(bookedRanges = listOf(BookedRange(oct(12), oct(14))))
    val farFree = at("farFree", 3300.0)
    val vm = distanceViewModel(nearFree, nearBooked, farFree)

    vm.setRadius(DistanceRadius.KM_1)
    vm.setDates(oct(12), oct(13))

    // Only the listing within 1 km that can be requested for these days stays.
    assertEquals(listOf("nearFree"), vm.uiState.value.visibleListings.map { it.id })
  }

  @Test
  fun aRadiusHidesTheListingsWithoutADistance() {
    val vm = distanceViewModel(at("near", 350.0), listing("nowhere"))

    vm.setRadius(DistanceRadius.KM_10)

    assertEquals(listOf("near"), vm.visibleIds())
  }

  @Test
  fun aRadiusCannotBePickedWithoutAPosition() {
    val vm = distanceViewModel(at("near", 350.0), position = null)

    vm.setRadius(DistanceRadius.KM_1)

    assertFalse(vm.uiState.value.hasPosition)
    assertEquals(DistanceRadius.ANY, vm.uiState.value.radius)
    assertEquals(listOf("near"), vm.visibleIds())
  }

  @Test
  fun losingThePositionResetsTheRadiusToAny() {
    val vm = distanceViewModel(at("near", 350.0), at("far", 12_000.0))
    vm.setRadius(DistanceRadius.KM_1)

    locationRepository.position = null
    vm.refreshLocation()

    assertFalse(vm.uiState.value.hasPosition)
    assertEquals(DistanceRadius.ANY, vm.uiState.value.radius)
    assertEquals(listOf("near", "far"), vm.visibleIds())
  }

  @Test
  fun theRadiusWorksWithTheSearchAndTheCategories() {
    val nearTent =
        at("nearTent", 350.0).copy(title = "Tent", category = ListingCategory.SPORTS_OUTDOOR)
    val nearDrill =
        at("nearDrill", 400.0).copy(title = "Drill", category = ListingCategory.TOOLS_DIY)
    val farTent =
        at("farTent", 8_000.0).copy(title = "Tent", category = ListingCategory.SPORTS_OUTDOOR)
    val vm = distanceViewModel(nearTent, nearDrill, farTent)

    vm.setRadius(DistanceRadius.KM_1)
    vm.setQuery("tent")
    assertEquals(listOf("nearTent"), vm.visibleIds())

    vm.setQuery("")
    vm.toggleCategory(ListingCategory.TOOLS_DIY)
    assertEquals(listOf("nearDrill"), vm.visibleIds())
  }

  @Test
  fun theMapShowsTheSameListingsAsTheList() {
    val vm = distanceViewModel(at("near", 350.0), at("far", 8_000.0))

    vm.setRadius(DistanceRadius.KM_1)

    assertEquals(
        listOf(BrowsePin(north(350.0), vm.uiState.value.visibleListings)),
        vm.uiState.value.pins,
    )
  }

  @Test
  fun aRadiusThatHidesTheSelectedPinClearsTheSelection() {
    val vm = distanceViewModel(at("near", 350.0), at("far", 8_000.0))
    vm.selectPin(north(8_000.0))

    vm.setRadius(DistanceRadius.KM_1)

    assertNull(vm.uiState.value.selectedPoint)
  }

  /** A [LocationRepository] whose every read waits for the test to answer it. */
  private class GatedLocationRepository : LocationRepository {
    val reads = mutableListOf<CompletableDeferred<MapPoint?>>()

    override suspend fun currentPosition(): MapPoint? =
        CompletableDeferred<MapPoint?>().also { reads += it }.await()

    override suspend fun suggestAddresses(query: String): Result<List<AddressSuggestion>> =
        Result.success(emptyList())
  }

  @Test
  fun theLatestReadWinsEvenWhenAnOlderOneEndsLast() {
    val gated = GatedLocationRepository()
    repository.listings = listOf(at("far", 3300.0), at("near", 350.0))
    val vm = BrowseViewModel(repository, authRepository, connectivity, gated, { oct(1) })
    val before = gated.reads.size

    vm.refreshLocation() // older
    vm.refreshLocation() // newer
    // The newer read answers with the phone south of both listings' far end, the older one late
    // with a position next to "far"; the older one was cancelled, so it must not apply.
    gated.reads[before + 1].complete(phone)
    gated.reads[before].complete(north(3300.0))

    assertEquals(listOf("near", "far"), vm.ids())
  }

  // ---------- dates ----------

  private fun oct(day: Int) = LocalDate.of(2026, 10, day)

  // Available from 6 to 20 Oct, like every listing of these tests, booked from 12 to 14 Oct.
  private val bookedTent = tent.copy(bookedRanges = listOf(BookedRange(oct(12), oct(14))))

  /** A ViewModel showing [ls], on a phone whose date [today] gives. */
  private fun datesViewModel(vararg ls: Listing, today: () -> LocalDate = { oct(1) }) =
      BrowseViewModel(
          repository.also { it.listings = ls.toList() },
          authRepository,
          connectivity,
          locationRepository,
          today,
      )

  private fun BrowseViewModel.visibleIds() = uiState.value.visibleListings.map { it.id }

  /** The ids of [ls] shown for the days [start] to [end], picked on 1 Oct. */
  private fun visibleOn(start: LocalDate, end: LocalDate, vararg ls: Listing) =
      datesViewModel(*ls).apply { setDates(start, end) }.visibleIds()

  @Test
  fun everyListingIsVisibleWithoutDates() {
    val vm = datesViewModel(bookedTent, drill)

    assertNull(vm.uiState.value.dates)
    assertEquals(listOf("tent", "drill"), vm.visibleIds())
  }

  @Test
  fun setDatesKeepsTheDaysAndClosesThePicker() {
    val vm = datesViewModel(tent)
    vm.openDatePicker()

    vm.setDates(oct(8), oct(10))

    assertEquals(BrowseDates(oct(8), oct(10), oct(1)), vm.uiState.value.dates)
    assertFalse(vm.uiState.value.isDatePickerOpen)
  }

  @Test
  fun daysInsideTheWindowShowTheListing() {
    assertEquals(listOf("tent"), visibleOn(oct(6), oct(19), tent))
    assertEquals(listOf("tent"), visibleOn(oct(10), oct(10), tent))
  }

  @Test
  fun daysOutsideTheWindowHideTheListing() {
    assertEquals(emptyList<String>(), visibleOn(oct(5), oct(8), tent))
    assertEquals(emptyList<String>(), visibleOn(oct(18), oct(22), tent))
    assertEquals(emptyList<String>(), visibleOn(oct(25), oct(27), tent))
  }

  @Test
  fun daysEndingOnTheWindowsLastDayShowTheListing() {
    // As on Listing detail: no free day is needed after a rental that ends with the window.
    assertEquals(listOf("tent"), visibleOn(oct(15), oct(20), tent))
  }

  @Test
  fun aBookedDayHidesTheListing() {
    assertEquals(emptyList<String>(), visibleOn(oct(13), oct(13), bookedTent))
    // Around the booking, from before it to after it.
    assertEquals(emptyList<String>(), visibleOn(oct(7), oct(18), bookedTent))
  }

  @Test
  fun aBufferDayHidesTheListing() {
    // 11 and 15 Oct are the buffer days around the booking of 12 to 14 Oct.
    assertEquals(emptyList<String>(), visibleOn(oct(9), oct(11), bookedTent))
    assertEquals(emptyList<String>(), visibleOn(oct(15), oct(17), bookedTent))
  }

  @Test
  fun daysNextToTheBufferDaysShowTheListing() {
    assertEquals(listOf("tent"), visibleOn(oct(8), oct(10), bookedTent))
    assertEquals(listOf("tent"), visibleOn(oct(16), oct(18), bookedTent))
  }

  @Test
  fun theFirstDayMustComeAfterTheDayTheDatesArePicked() {
    var today = oct(1)
    val vm = datesViewModel(tent, today = { today })
    today = oct(8)

    // A rental starts tomorrow at the earliest, by the date read when the days are picked.
    vm.setDates(oct(8), oct(10))
    assertEquals(emptyList<String>(), vm.visibleIds())

    vm.setDates(oct(9), oct(10))
    assertEquals(listOf("tent"), vm.visibleIds())
  }

  @Test
  fun clearDatesShowsEveryListingAgain() {
    val vm = datesViewModel(bookedTent, drill)
    vm.setDates(oct(12), oct(13))
    assertEquals(listOf("drill"), vm.visibleIds())

    vm.clearDates()

    assertNull(vm.uiState.value.dates)
    assertEquals(listOf("tent", "drill"), vm.visibleIds())
  }

  @Test
  fun datesCombineWithTheSearchAndTheCategories() {
    val lateProjector = projector.copy(availableFrom = oct(21), availableTo = oct(30))
    val vm = datesViewModel(bookedTent, lateProjector, drill)

    vm.setDates(oct(16), oct(18))
    assertEquals(listOf("tent", "drill"), vm.visibleIds())

    vm.toggleCategory(ListingCategory.TOOLS_DIY)
    assertEquals(listOf("drill"), vm.visibleIds())

    vm.clearCategories()
    vm.setQuery("projector")
    assertEquals(emptyList<String>(), vm.visibleIds())

    vm.clearDates()
    assertEquals(listOf("projector"), vm.visibleIds())
  }

  @Test
  fun datesKeepTheDistanceOrder() {
    locationRepository.position = phone
    val vm =
        datesViewModel(
            at("far", 3300.0),
            at("booked", 350.0).copy(bookedRanges = listOf(BookedRange(oct(9), oct(9)))),
            at("near", 900.0),
        )

    vm.setDates(oct(8), oct(10))

    assertEquals(listOf("near", "far"), vm.visibleIds())
  }

  @Test
  fun pinsFollowTheDates() {
    val vm = datesViewModel(tentHere.copy(bookedRanges = bookedTent.bookedRanges), drillThere)

    vm.setDates(oct(12), oct(13))

    assertEquals(listOf(BrowsePin(renens, listOf(drillThere))), vm.uiState.value.pins)
  }

  @Test
  fun datesHidingTheSelectedPinDropTheSelection() {
    val vm = datesViewModel(tentHere.copy(bookedRanges = bookedTent.bookedRanges), drillThere)
    vm.selectPin(ecublens)
    assertEquals(ecublens, vm.uiState.value.selectedPoint)

    vm.setDates(oct(12), oct(13))

    assertNull(vm.uiState.value.selectedPoint)
  }

  @Test
  fun datesKeepingTheSelectedPinKeepTheSelection() {
    val vm = datesViewModel(tentHere, drillThere)
    vm.selectPin(ecublens)

    vm.setDates(oct(8), oct(10))

    assertEquals(ecublens, vm.uiState.value.selectedPoint)
  }

  @Test
  fun refreshTodayChecksTheDaysAgainstTheNewDate() {
    var today = oct(1)
    val vm = datesViewModel(tent, today = { today })
    vm.setDates(oct(8), oct(10))
    assertEquals(listOf("tent"), vm.visibleIds())

    // Browse stayed open until 8 Oct, the first day: a request can no longer start on it.
    today = oct(8)
    vm.refreshToday()

    assertEquals(BrowseDates(oct(8), oct(10), oct(8)), vm.uiState.value.dates)
    assertEquals(emptyList<String>(), vm.visibleIds())
  }

  @Test
  fun refreshTodayDropsThePinItHides() {
    var today = oct(1)
    val vm = datesViewModel(tentHere, drillThere, today = { today })
    vm.setDates(oct(8), oct(10))
    vm.selectPin(ecublens)
    assertEquals(ecublens, vm.uiState.value.selectedPoint)

    today = oct(8)
    vm.refreshToday()

    assertNull(vm.uiState.value.selectedPoint)
  }

  @Test
  fun refreshTodayWithoutDaysChangesNothing() {
    val vm = datesViewModel(tent, today = { oct(8) })

    vm.refreshToday()

    assertNull(vm.uiState.value.dates)
    assertEquals(listOf("tent"), vm.visibleIds())
  }

  @Test
  fun dismissingThePickerKeepsTheDays() {
    val vm = datesViewModel(tent)
    vm.setDates(oct(8), oct(10))

    vm.openDatePicker()
    assertTrue(vm.uiState.value.isDatePickerOpen)

    vm.dismissDatePicker()
    assertFalse(vm.uiState.value.isDatePickerOpen)
    assertEquals(BrowseDates(oct(8), oct(10), oct(1)), vm.uiState.value.dates)
  }

  @Test
  fun refreshKeepsTheDatesAndAppliesThemToTheNewListings() {
    val vm = datesViewModel(tent)
    vm.setDates(oct(12), oct(13))
    repository.listings = listOf(bookedTent, drill)

    vm.refresh()

    assertEquals(listOf("drill"), vm.visibleIds())
  }

  // ---------- ended listings ----------

  @Test
  fun listingThatEndedYesterdayIsHidden() {
    val vm = datesViewModel(tent, today = { oct(21) })

    assertEquals(emptyList<String>(), vm.visibleIds())
    assertEquals(emptyList<Listing>(), vm.uiState.value.listings)
  }

  @Test
  fun listingThatEndsTodayIsHidden() {
    val vm = datesViewModel(tent, today = { oct(20) })

    assertEquals(emptyList<String>(), vm.visibleIds())
    assertEquals(emptyList<Listing>(), vm.uiState.value.listings)
  }

  @Test
  fun listingThatEndsTomorrowIsShown() {
    // A one-day rental on 20 Oct ends on the window's last day.
    val vm = datesViewModel(tent, today = { oct(19) })

    assertEquals(listOf("tent"), vm.visibleIds())
  }

  @Test
  fun endedListingHasNoPin() {
    val vm = datesViewModel(tentHere, drillThere.copy(availableTo = oct(25)), today = { oct(20) })

    assertEquals(listOf(renens), vm.uiState.value.pins.map { it.point })
  }

  @Test
  fun refreshTodayHidesTheListingsThatEndedOvernight() {
    var today = oct(19)
    val vm = datesViewModel(tent, today = { today })
    assertEquals(listOf("tent"), vm.visibleIds())

    today = oct(20)
    vm.refreshToday()

    assertEquals(emptyList<String>(), vm.visibleIds())
    assertNull(vm.uiState.value.dates)
  }

  @Test
  fun refreshTodayWithDaysHidesEndedListingsAndUpdatesTheDate() {
    var today = oct(19)
    val vm = datesViewModel(tent, drill.copy(availableTo = oct(31)), today = { today })
    vm.setDates(oct(25), oct(26))

    // The tent ends on 20 Oct, so on 20 Oct it has ended.
    today = oct(20)
    vm.refreshToday()

    assertEquals(listOf("drill"), vm.uiState.value.listings.map { it.id })
    assertEquals(BrowseDates(oct(25), oct(26), oct(20)), vm.uiState.value.dates)
    assertEquals(listOf("drill"), vm.visibleIds())
  }

  @Test
  fun refreshTodayDropsThePinOfAnEndedListing() {
    var today = oct(19)
    val vm = datesViewModel(tentHere, drillThere.copy(availableTo = oct(25)), today = { today })
    vm.selectPin(ecublens)
    assertEquals(ecublens, vm.uiState.value.selectedPoint)

    today = oct(20)
    vm.refreshToday()

    assertNull(vm.uiState.value.selectedPoint)
  }

  @Test
  fun reloadKeepsEndedListingsHidden() {
    val vm = datesViewModel(tent, today = { oct(20) })

    vm.refresh()

    assertEquals(emptyList<String>(), vm.visibleIds())
  }

  // ---------- hiding the filters ----------

  @Test
  fun browseOpensWithTheFiltersHidden() {
    assertFalse(filterViewModel().uiState.value.filtersShown)
  }

  @Test
  fun toggleFiltersShowsThenHidesThemAndKeepsEveryFilter() {
    val vm = distanceViewModel(at("near", 350.0), at("far", 3300.0))
    vm.setQuery("item")
    vm.toggleCategory(ListingCategory.OTHER)
    vm.setRadius(DistanceRadius.KM_1)
    vm.setDates(oct(8), oct(10))
    val chosen = vm.uiState.value

    vm.toggleFilters()
    assertTrue(vm.uiState.value.filtersShown)
    assertEquals(chosen.copy(filtersShown = true), vm.uiState.value)

    vm.toggleFilters()
    assertFalse(vm.uiState.value.filtersShown)
    assertEquals(chosen, vm.uiState.value)
    // Hidden, they still apply.
    assertEquals(listOf("near"), vm.visibleIds())
  }

  @Test
  fun theFiltersStayShownOnTheMapAndBackOnTheList() {
    val vm = filterViewModel()
    vm.toggleFilters()

    vm.showMap()
    assertTrue(vm.uiState.value.filtersShown)

    vm.showList()
    assertTrue(vm.uiState.value.filtersShown)
  }

  @Test
  fun activeFilterCountCountsEachKindOfFilterOnce() {
    val none = BrowseUiState()
    assertEquals(0, none.activeFilterCount)
    // The search bar always shows, so the query is not counted.
    assertEquals(0, none.copy(filter = ListingFilter(query = "tent")).activeFilterCount)

    val twoCategories =
        none.copy(
            filter =
                ListingFilter(
                    categories = setOf(ListingCategory.ELECTRONICS, ListingCategory.MUSIC)
                )
        )
    assertEquals(1, twoCategories.activeFilterCount)
    val withDates = twoCategories.copy(dates = BrowseDates(oct(8), oct(10), oct(1)))
    assertEquals(2, withDates.activeFilterCount)
    assertEquals(3, withDates.copy(radius = DistanceRadius.KM_5).activeFilterCount)
    assertEquals(1, none.copy(radius = DistanceRadius.KM_10).activeFilterCount)
  }

  // ---------- locating ----------

  @Test
  fun theStateIsLocatingWhileNoPositionIsKnownAndTheReadRuns() {
    val gated = GatedLocationRepository()
    repository.listings = listOf(at("near", 350.0))
    // The load reads the position at once.
    val vm = BrowseViewModel(repository, authRepository, connectivity, gated, { oct(1) })
    assertTrue(vm.uiState.value.isLocating)

    gated.reads.last().complete(null)
    assertFalse(vm.uiState.value.isLocating)
    assertFalse(vm.uiState.value.hasPosition)

    vm.refreshLocation()
    assertTrue(vm.uiState.value.isLocating)

    gated.reads.last().complete(phone)
    assertFalse(vm.uiState.value.isLocating)
    assertTrue(vm.uiState.value.hasPosition)
  }

  @Test
  fun readingAKnownPositionAgainIsNotLocating() {
    val gated = GatedLocationRepository()
    repository.listings = listOf(at("near", 350.0))
    val vm = BrowseViewModel(repository, authRepository, connectivity, gated, { oct(1) })
    gated.reads.last().complete(phone)

    vm.refreshLocation()

    // The position known stays in use, so the distance chips stay enabled.
    assertFalse(vm.uiState.value.isLocating)
    assertTrue(vm.uiState.value.hasPosition)
  }

  @Test
  fun withoutThePermissionTheStateIsNotLocatingUntilItIsGranted() {
    val gated = GatedLocationRepository()
    repository.listings = listOf(at("near", 350.0))
    val vm = BrowseViewModel(repository, authRepository, connectivity, gated, { oct(1) })
    assertTrue(vm.uiState.value.isLocating)

    // The reads still wait, yet without the permission they give null at once: not locating.
    vm.refreshLocation(hasPermission = false)
    assertFalse(vm.uiState.value.isLocating)

    // A reload reads the position again, still without the permission.
    vm.refresh()
    assertEquals(3, gated.reads.size)
    assertFalse(vm.uiState.value.isLocating)

    vm.refreshLocation(hasPermission = true)
    assertTrue(vm.uiState.value.isLocating)
  }

  @Test
  fun factoryCreatesBrowseViewModel() {
    // The Factory reads the phone's date, so the listings end on a day that never passes.
    val neverEnding = listings.map { it.copy(availableTo = LocalDate.MAX) }
    repository.listings = neverEnding
    val vm =
        BrowseViewModel.Factory(repository, authRepository, connectivity, locationRepository)
            .create(BrowseViewModel::class.java)
    assertEquals(neverEnding, vm.uiState.value.listings)
  }

  @Test(expected = IllegalArgumentException::class)
  fun factoryRejectsOtherViewModels() {
    BrowseViewModel.Factory(repository, authRepository, connectivity, locationRepository)
        .create(OtherViewModel::class.java)
  }

  private class OtherViewModel : ViewModel()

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
