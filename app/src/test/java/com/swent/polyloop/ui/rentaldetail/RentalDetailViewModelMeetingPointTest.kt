// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * The meeting point's areas and points on Rental detail: the listing's public pickup and drop-off
 * points, and the areas copied on the rental, for an accepted, active or overdue rental.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RentalDetailViewModelMeetingPointTest {

  private val pickupPoint = MapPoint(latitude = 46.52, longitude = 6.57)
  private val dropOffPoint = MapPoint(latitude = 46.54, longitude = 6.59)

  private val rental =
      Rental(
          id = "rental1",
          listingId = "listing1",
          listingTitle = "Camping tent, 2 people",
          ownerId = "owner",
          ownerName = "Mara",
          borrowerId = "borrower",
          borrowerName = "Loca",
          startDate = LocalDate.of(2026, 10, 6),
          endDate = LocalDate.of(2026, 10, 8),
          status = RentalStatus.ACCEPTED,
          pricePerDay = 15,
          totalPrice = 45,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          pickupAddress = "Route Cantonale 1, Lausanne",
          returnAddress = "Rue de Lausanne 10, Renens",
          deposit = 60,
          createdAt = Instant.parse("2026-10-01T09:30:00Z"),
      )

  private val listing =
      Listing(
          id = "listing1",
          ownerId = "owner",
          title = "Camping tent, 2 people",
          description = "Light 2-person tent, used three times.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = List(3) { "https://example.com/photo$it.jpg" },
          pricePerDay = 15,
          itemValue = 180,
          availableFrom = LocalDate.of(2026, 10, 6),
          availableTo = LocalDate.of(2026, 10, 20),
          status = ListingStatus.PUBLISHED,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          pickupPoint = pickupPoint,
          dropOffPoint = dropOffPoint,
      )

  private lateinit var rentalRepository: FakeRentalRepository
  private lateinit var listingRepository: FakeListingRepository
  private lateinit var connectivityRepository: FakeConnectivityRepository

  // Also runs the server clock's reads, so they finish before each assertion.
  private val testDispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    rentalRepository = FakeRentalRepository(rentals = listOf(rental))
    listingRepository = FakeListingRepository(listings = listOf(listing))
    connectivityRepository = FakeConnectivityRepository()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun viewModel(rentalToOpen: Rental = rental): RentalDetailViewModel {
    rentalRepository = FakeRentalRepository(rentals = listOf(rentalToOpen))
    return RentalDetailViewModel(
        rentalToOpen.id,
        rentalRepository,
        listingRepository,
        FakeProfileRepository(),
        FakeDisputeRepository(currentUid = { null }),
        FakeAuthRepository(
            signedInUser = AuthUser(uid = "borrower", email = "loca@epfl.ch", name = "Loca")
        ),
        connectivityRepository,
        ServerClock(
            rentalRepository,
            InMemoryServerClockStore(),
            elapsedRealtime = { 0L },
            bootCount = { 0 },
            ioDispatcher = testDispatcher,
        ),
    )
  }

  // Opens the screen offline with a listing read that fails, then leaves the phone offline.
  private fun viewModelWithFailedListingRead(
      rentalToOpen: Rental = rental,
      listingToRead: Listing = listing,
  ): RentalDetailViewModel {
    listingRepository.listings = listOf(listingToRead)
    listingRepository.failure = IllegalStateException("offline")
    connectivityRepository.setOnline(false)
    return viewModel(rentalToOpen)
  }

  private fun assertMeetingPoint(state: RentalDetailUiState) {
    assertEquals(pickupPoint, state.pickupPoint)
    assertEquals(dropOffPoint, state.dropOffPoint)
    assertEquals("Ecublens", state.pickupArea)
    assertEquals("Renens", state.dropOffArea)
  }

  @Test
  fun acceptedRentalHasTheListingsPointsAndTheRentalsAreas() {
    assertMeetingPoint(viewModel().uiState.value)
  }

  @Test
  fun activeRentalHasTheListingsPointsAndTheRentalsAreas() {
    assertMeetingPoint(viewModel(rental.copy(status = RentalStatus.ACTIVE)).uiState.value)
  }

  @Test
  fun overdueRentalHasTheListingsPointsAndTheRentalsAreas() {
    assertMeetingPoint(viewModel(rental.copy(status = RentalStatus.OVERDUE)).uiState.value)
  }

  @Test
  fun blankDropOffAreaOnTheRentalTakesTheListings() {
    listingRepository.listings = listOf(listing.copy(dropOffArea = "Prilly"))

    assertEquals("Prilly", viewModel(rental.copy(dropOffArea = "")).uiState.value.dropOffArea)
  }

  @Test
  fun dropOffAreaOnTheRentalIsKeptWhenTheListingsIsDifferent() {
    listingRepository.listings = listOf(listing.copy(dropOffArea = "Prilly"))

    assertEquals("Renens", viewModel().uiState.value.dropOffArea)
  }

  @Test
  fun listingNotGeocodedYetLeavesTheDropOffPointOut() {
    listingRepository.listings = listOf(listing.copy(dropOffPoint = null))

    val state = viewModel().uiState.value

    assertNull(state.dropOffPoint)
    assertEquals(pickupPoint, state.pickupPoint)
  }

  @Test
  fun missingListingLeavesBothPointsOutAndKeepsTheRentalsAreas() {
    listingRepository.listings = emptyList()

    val state = viewModel().uiState.value

    assertNull(state.pickupPoint)
    assertNull(state.dropOffPoint)
    assertEquals("Ecublens", state.pickupArea)
    assertEquals("Renens", state.dropOffArea)
  }

  @Test
  fun failedListingReadLeavesBothPointsOutAndKeepsTheRentalsAreas() {
    listingRepository.failure = IllegalStateException("Network down")

    val state = viewModel().uiState.value

    assertNull(state.pickupPoint)
    assertNull(state.dropOffPoint)
    assertEquals("Ecublens", state.pickupArea)
    assertEquals("Renens", state.dropOffArea)
  }

  @Test
  fun failedListingReadOfAnAcceptedRentalIsRepeatedWhenBackOnline() {
    val vm = viewModelWithFailedListingRead()
    assertNull(vm.uiState.value.pickupPoint)
    assertNull(vm.uiState.value.dropOffPoint)

    listingRepository.failure = null
    connectivityRepository.setOnline(true)

    assertMeetingPoint(vm.uiState.value)
  }

  @Test
  fun rereadThatFindsTheListingMissingClearsThePointsAndIsNotRepeated() {
    val vm = viewModelWithFailedListingRead(rental.copy(pickupArea = "", dropOffArea = ""))

    // The re-read succeeds, but the listing no longer exists.
    listingRepository.failure = null
    listingRepository.listings = emptyList()
    connectivityRepository.setOnline(true)

    val state = vm.uiState.value
    assertNull(state.pickupPoint)
    assertNull(state.dropOffPoint)
    assertNull(state.suggestedDeposit)
    assertEquals("", state.pickupArea)
    assertEquals("", state.dropOffArea)
    assertEquals(2, listingRepository.getListingCalls)

    // A missing listing counts as read, so the next reconnection reads nothing.
    connectivityRepository.setOnline(false)
    connectivityRepository.setOnline(true)

    assertEquals(2, listingRepository.getListingCalls)
  }

  @Test
  fun failedListingReadOfAnActiveRentalIsRepeatedWhenBackOnline() {
    val vm = viewModelWithFailedListingRead(rental.copy(status = RentalStatus.ACTIVE))

    listingRepository.failure = null
    connectivityRepository.setOnline(true)

    assertMeetingPoint(vm.uiState.value)
  }

  @Test
  fun failedListingReadOfAnOverdueRentalIsRepeatedWhenBackOnline() {
    val vm = viewModelWithFailedListingRead(rental.copy(status = RentalStatus.OVERDUE))

    listingRepository.failure = null
    connectivityRepository.setOnline(true)

    assertMeetingPoint(vm.uiState.value)
  }

  @Test
  fun blankDropOffAreaIsFilledFromTheListingOnReread() {
    val vm =
        viewModelWithFailedListingRead(
            rentalToOpen = rental.copy(dropOffArea = ""),
            listingToRead = listing.copy(dropOffArea = "Prilly"),
        )
    assertEquals("", vm.uiState.value.dropOffArea)

    listingRepository.failure = null
    connectivityRepository.setOnline(true)

    assertEquals("Prilly", vm.uiState.value.dropOffArea)
  }

  @Test
  fun nonBlankDropOffAreaIsKeptOnReread() {
    val vm = viewModelWithFailedListingRead(listingToRead = listing.copy(dropOffArea = "Prilly"))

    listingRepository.failure = null
    connectivityRepository.setOnline(true)

    assertEquals("Renens", vm.uiState.value.dropOffArea)
  }

  @Test
  fun returnedRentalDoesNotRereadTheListing() {
    viewModelWithFailedListingRead(rental.copy(status = RentalStatus.RETURNED))
    listingRepository.failure = null

    connectivityRepository.setOnline(true)

    assertEquals(1, listingRepository.getListingCalls)
  }

  @Test
  fun liveChangeFromAcceptedToActiveKeepsThePointsAndAreas() {
    val vm = viewModel()

    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)

    assertEquals(RentalStatus.ACTIVE, vm.uiState.value.status)
    assertMeetingPoint(vm.uiState.value)
  }
}
