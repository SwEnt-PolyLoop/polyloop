// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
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

/** The Active state of Rental detail, and the server's day it reads for Start Return. */
@OptIn(ExperimentalCoroutinesApi::class)
class RentalDetailViewModelActiveTest {

  private val now = Instant.parse("2026-11-04T10:00:00Z")

  private val request =
      Rental(
          id = "r1",
          listingId = "l1",
          listingTitle = "Ski helmet",
          ownerId = "owner",
          ownerName = "Mara",
          borrowerId = "borrower",
          borrowerName = "Loca",
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
          status = RentalStatus.REQUESTED,
          pricePerDay = 15,
          totalPrice = 120,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          createdAt = now,
      )

  private val accepted =
      request.copy(
          status = RentalStatus.ACCEPTED,
          deposit = 60,
          pickupAddress = "Route Cantonale 1",
          returnAddress = "Rue de Lausanne 10",
      )

  private val active = accepted.copy(status = RentalStatus.ACTIVE)

  private val profiles =
      listOf(
          UserProfile("owner", "Mara Rossi", averageRating = 4.6, reviewCount = 5),
          UserProfile("borrower", "Loca Meier", averageRating = 3.0, reviewCount = 2),
      )

  private lateinit var rentals: FakeRentalRepository

  // Also runs the server clock's reads, so they finish before each assertion.
  private val testDispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // A week after the return day.
  private val serverDay = LocalDate.of(2026, 10, 15)

  /** Noon on [day] in Zurich, as the server's time. */
  private fun noonOn(day: LocalDate): Instant =
      day.atTime(12, 0).atZone(ZoneId.of("Europe/Zurich")).toInstant()

  /**
   * The ViewModel for [rental] as [uid], with the server's day at [serverDayAt] and [wrap] around
   * the fake repository to change one of its calls.
   */
  private fun viewModel(
      rental: Rental,
      uid: String = "borrower",
      connectivity: FakeConnectivityRepository = FakeConnectivityRepository(),
      serverDayAt: LocalDate = serverDay,
      wrap: (FakeRentalRepository) -> RentalRepository = { it },
  ): RentalDetailViewModel {
    rentals = FakeRentalRepository(rentals = listOf(rental), clock = { now })
    rentals.serverNow = noonOn(serverDayAt)
    val repository = wrap(rentals)
    return RentalDetailViewModel(
        rental.id,
        repository,
        FakeListingRepository(),
        FakeProfileRepository(profiles),
        FakeDisputeRepository(currentUid = { null }),
        FakeAuthRepository(signedInUser = AuthUser(uid, "$uid@epfl.ch", uid)),
        connectivity,
        ServerClock(
            repository,
            InMemoryServerClockStore(),
            elapsedRealtime = { 0L },
            bootCount = { 0 },
            ioDispatcher = testDispatcher,
        ),
    )
  }

  /** Asserts what both roles see of [active], apart from the other person. */
  private fun assertActive(state: RentalDetailUiState) {
    assertFalse(state.isLoading)
    assertNull(state.errorMsg)
    assertEquals(RentalStatus.ACTIVE, state.status)
    assertEquals("Ski helmet", state.itemTitle)
    assertEquals(LocalDate.of(2026, 10, 1), state.startDate)
    assertEquals(LocalDate.of(2026, 10, 8), state.endDate)
    assertEquals(120, state.rentalPrice)
    assertEquals(60, state.deposit)
    assertEquals("Rue de Lausanne 10", state.returnAddress)
  }

  @Test
  fun anActiveRentalShowsForTheBorrower() {
    val state = viewModel(active).uiState.value

    assertActive(state)
    assertFalse(state.isLender)
    assertEquals(
        OtherPerson(uid = "owner", name = "Mara Rossi", averageRating = 4.6, reviewCount = 5),
        state.otherPerson,
    )
  }

  @Test
  fun anActiveRentalShowsForTheLender() {
    val state = viewModel(active, uid = "owner").uiState.value

    assertActive(state)
    assertTrue(state.isLender)
    assertEquals(
        OtherPerson(uid = "borrower", name = "Loca Meier", averageRating = 3.0, reviewCount = 2),
        state.otherPerson,
    )
  }

  @Test
  fun anActiveRentalGetsTheServersDay() {
    val state = viewModel(active).uiState.value

    assertEquals(serverDay, state.serverToday)
    assertFalse(state.isReadingServerToday)
    assertEquals(1, rentals.serverNowCalls)
  }

  @Test
  fun anActiveRentalShowsWhileTheServersDayIsRead() {
    val gate = CompletableDeferred<Unit>()
    val vm =
        viewModel(active) { fake ->
          object : RentalRepository by fake {
            override suspend fun serverNow(): Result<Instant> {
              gate.await()
              return fake.serverNow()
            }
          }
        }
    val reading = vm.uiState.value
    assertFalse(reading.isLoading)
    assertEquals(RentalStatus.ACTIVE, reading.status)
    assertNull(reading.serverToday)
    assertTrue(reading.isReadingServerToday)

    gate.complete(Unit)

    val read = vm.uiState.value
    assertEquals(serverDay, read.serverToday)
    assertFalse(read.isReadingServerToday)
  }

  @Test
  fun aPickupWhileTheScreenIsOpenShowsTheActiveStateWithoutReadingTheDayAgain() {
    // The live rental is driven by hand, so it can move from Accepted to Active.
    val live = MutableStateFlow<Rental?>(accepted)
    val vm =
        viewModel(accepted) { fake ->
          object : RentalRepository by fake {
            override fun observeRental(id: String): Flow<Rental?> = live
          }
        }
    assertEquals(1, rentals.serverNowCalls)

    live.value = active

    val state = vm.uiState.value
    assertEquals(RentalStatus.ACTIVE, state.status)
    assertEquals(serverDay, state.serverToday)
    assertEquals(1, rentals.serverNowCalls)
  }

  @Test
  fun aRequestPickedUpWhileTheScreenIsOpenReadsTheServersDayOnce() {
    val live = MutableStateFlow<Rental?>(request)
    val vm =
        viewModel(request) { fake ->
          object : RentalRepository by fake {
            override fun observeRental(id: String): Flow<Rental?> = live
          }
        }
    assertEquals(0, rentals.serverNowCalls)

    live.value = active
    live.value = active.copy(deposit = 70)

    assertEquals(serverDay, vm.uiState.value.serverToday)
    assertEquals(70, vm.uiState.value.deposit)
    assertEquals(1, rentals.serverNowCalls)
  }

  @Test
  fun anUnknownServerDayLeavesItNullWithoutAnError() {
    val vm =
        viewModel(active) { fake ->
          object : RentalRepository by fake {
            override suspend fun serverNow(): Result<Instant> =
                Result.failure(IOException("offline"))
          }
        }

    val state = vm.uiState.value
    assertFalse(state.isLoading)
    assertFalse(state.isReadingServerToday)
    assertNull(state.serverToday)
    assertNull(state.errorMsg)
    assertEquals(RentalStatus.ACTIVE, state.status)
  }

  @Test
  fun anUnknownServerDayIsReadAgainWhenThePhoneComesBackOnline() {
    val connectivity = FakeConnectivityRepository()
    var reachable = false
    val vm =
        viewModel(active, connectivity = connectivity) { fake ->
          object : RentalRepository by fake {
            override suspend fun serverNow(): Result<Instant> =
                if (reachable) fake.serverNow() else Result.failure(IOException("offline"))
          }
        }
    assertNull(vm.uiState.value.serverToday)
    connectivity.setOnline(false)

    reachable = true
    connectivity.setOnline(true)

    assertEquals(serverDay, vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.isReadingServerToday)
  }

  private val pickupDay = LocalDate.of(2026, 10, 1)
  private val returnDay = LocalDate.of(2026, 10, 8)

  @Test
  fun anActiveRentalGetsTheNewDayWhenTheScreenComesBack() {
    val vm = viewModel(active, serverDayAt = pickupDay)
    assertEquals(pickupDay, vm.uiState.value.serverToday)
    // The screen waited in memory until the return day.
    rentals.serverNow = noonOn(returnDay)

    vm.onScreenResumed()

    assertEquals(returnDay, vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.isReadingServerToday)
    assertEquals(2, rentals.serverNowCalls)
  }

  @Test
  fun readingTheDayAgainKeepsTheKnownDayWithoutTheReadingState() {
    val vm = viewModel(active, serverDayAt = pickupDay)
    rentals.serverNow = noonOn(returnDay)
    val gate = CompletableDeferred<Unit>()
    rentals.gate = gate

    vm.onScreenResumed()

    val reading = vm.uiState.value
    assertFalse(reading.isReadingServerToday)
    assertEquals(pickupDay, reading.serverToday)

    gate.complete(Unit)

    assertEquals(returnDay, vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.isReadingServerToday)
  }

  @Test
  fun comingBackWhileTheRentalIsLoadingReadsNothing() {
    val gate = CompletableDeferred<Unit>()
    val vm =
        viewModel(active) { fake ->
          object : RentalRepository by fake {
            override suspend fun getRental(id: String): Result<Rental?> {
              gate.await()
              return fake.getRental(id)
            }
          }
        }
    assertTrue(vm.uiState.value.isLoading)

    vm.onScreenResumed()

    assertEquals(0, rentals.serverNowCalls)
    gate.complete(Unit)
    assertEquals(1, rentals.serverNowCalls)
  }

  @Test
  fun comingBackToARequestReadsNothing() {
    val vm = viewModel(request)

    vm.onScreenResumed()

    assertEquals(0, rentals.serverNowCalls)
    assertNull(vm.uiState.value.serverToday)
  }

  @Test
  fun comingBackToADisputedRentalReadsNothing() {
    val vm = viewModel(active.copy(status = RentalStatus.DISPUTED))

    vm.onScreenResumed()

    assertEquals(0, rentals.serverNowCalls)
    assertNull(vm.uiState.value.serverToday)
  }

  @Test
  fun aPickupThenComingBackOnTheReturnDayGivesTheReturnDay() {
    val live = MutableStateFlow<Rental?>(accepted)
    val vm =
        viewModel(accepted, serverDayAt = pickupDay) { fake ->
          object : RentalRepository by fake {
            override fun observeRental(id: String): Flow<Rental?> = live
          }
        }
    assertEquals(pickupDay, vm.uiState.value.serverToday)
    live.value = active
    // Back from Handover a week later, on the return day.
    rentals.serverNow = noonOn(returnDay)

    vm.onScreenResumed()

    val state = vm.uiState.value
    assertEquals(RentalStatus.ACTIVE, state.status)
    assertEquals(returnDay, state.serverToday)
    assertEquals(2, rentals.serverNowCalls)
  }

  // ---------- Early return ----------

  private var earlyReturnCalls = 0

  /**
   * [rental] seen by its lender two days before its last day. [outcome], when set, replaces the
   * fake's answer to an early return; [liveFails] makes the live updates fail as they start.
   */
  private fun lenderBeforeLastDay(
      rental: Rental = active,
      connectivity: FakeConnectivityRepository = FakeConnectivityRepository(),
      outcome: Result<Unit>? = null,
      liveFails: Boolean = false,
  ) =
      viewModel(rental, "owner", connectivity, LocalDate.of(2026, 10, 6)) { fake ->
        object : RentalRepository by fake {
          override suspend fun acceptEarlyReturn(rentalId: String): Result<Unit> {
            earlyReturnCalls++
            return outcome ?: fake.acceptEarlyReturn(rentalId)
          }

          override fun observeRental(id: String): Flow<Rental?> =
              if (liveFails) flow<Rental?> { throw IOException("live updates down") }
              else fake.observeRental(id)
        }
      }

  @Test
  fun onlyTheLenderIsOfferedAnEarlyReturnBeforeTheLastDay() {
    val beforeLastDay = LocalDate.of(2026, 10, 6)
    assertTrue(lenderBeforeLastDay().uiState.value.canAcceptEarlyReturn)
    assertFalse(viewModel(active, serverDayAt = beforeLastDay).uiState.value.canOfferEarlyReturn)
    assertFalse(viewModel(active, "owner").uiState.value.canOfferEarlyReturn)
    assertFalse(
        lenderBeforeLastDay(active.copy(earlyReturnAccepted = true))
            .uiState
            .value
            .canOfferEarlyReturn
    )
  }

  @Test
  fun anEarlyReturnCannotBeAcceptedOffline() {
    val connectivity = FakeConnectivityRepository()
    val vm = lenderBeforeLastDay(connectivity = connectivity)

    connectivity.setOnline(false)
    vm.acceptEarlyReturn()

    assertFalse(vm.uiState.value.canAcceptEarlyReturn)
    assertEquals(0, earlyReturnCalls)
  }

  @Test
  fun acceptingAnEarlyReturnShowsItFromTheLiveRental() {
    val vm = lenderBeforeLastDay()

    vm.acceptEarlyReturn()

    assertEquals(1, earlyReturnCalls)
    assertTrue(vm.uiState.value.earlyReturnAccepted)
    assertFalse(vm.uiState.value.isAcceptingEarlyReturn)
    assertFalse(vm.uiState.value.canOfferEarlyReturn)
  }

  @Test
  fun aFailedEarlyReturnShowsAnErrorThatTheNextAttemptClears() {
    val vm = lenderBeforeLastDay(outcome = Result.failure(IOException()))

    vm.acceptEarlyReturn()

    assertEquals("", vm.uiState.value.earlyReturnError)
    assertFalse(vm.uiState.value.earlyReturnAccepted)
    assertTrue(vm.uiState.value.canAcceptEarlyReturn)
  }

  @Test
  fun anEarlyReturnRefusedAfterMidnightOpensStartReturnInstead() {
    val vm = lenderBeforeLastDay(outcome = Result.failure(IOException()))
    // The screen stays open into the last day, which it has not read yet.
    rentals.serverNow = noonOn(returnDay)

    vm.acceptEarlyReturn()

    assertEquals(returnDay, vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.canOfferEarlyReturn)
  }

  @Test
  fun anEarlyReturnIsReadAgainWhenTheLiveUpdatesStopped() {
    val vm = lenderBeforeLastDay(liveFails = true)

    vm.acceptEarlyReturn()

    assertTrue(vm.uiState.value.earlyReturnAccepted)
  }
}
