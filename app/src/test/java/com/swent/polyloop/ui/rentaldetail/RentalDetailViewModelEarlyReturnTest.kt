// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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

/**
 * The lender's "Accept early return" on an active rental: when it is offered and enabled, and
 * [RentalDetailViewModel.acceptEarlyReturn].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RentalDetailViewModelEarlyReturnTest {

  private val now = Instant.parse("2026-11-04T10:00:00Z")
  private val lastDay = LocalDate.of(2026, 12, 12)

  private val lender = AuthUser("owner", "m@epfl.ch", "Mara")
  private val borrower = AuthUser("borrower", "l@epfl.ch", "Loca")

  private val active =
      Rental(
          id = "r1",
          listingId = "l1",
          listingTitle = "Camping tent",
          ownerId = "owner",
          ownerName = "Mara",
          borrowerId = "borrower",
          borrowerName = "Loca",
          startDate = lastDay.minusDays(4),
          endDate = lastDay,
          status = RentalStatus.ACTIVE,
          pricePerDay = 5,
          totalPrice = 25,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          deposit = 60,
          createdAt = now,
      )

  private lateinit var rentals: FakeRentalRepository
  private var acceptCalls = 0

  private val testDispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /**
   * The ViewModel for [rental] as seen by [user], with the server on [serverDay]. [outcome], when
   * set, replaces the fake's answer; [liveFails] makes the live updates fail as they start.
   */
  private fun viewModel(
      rental: Rental = active,
      user: AuthUser = lender,
      serverDay: LocalDate = lastDay.minusDays(1),
      connectivity: FakeConnectivityRepository = FakeConnectivityRepository(),
      outcome: Result<Unit>? = null,
      liveFails: Boolean = false,
  ): RentalDetailViewModel {
    rentals = FakeRentalRepository(rentals = listOf(rental), clock = { now })
    rentals.serverNow = serverDay.atTime(12, 0).atZone(ZoneId.of("Europe/Zurich")).toInstant()
    val fake = rentals
    val repository =
        object : RentalRepository by fake {
          override suspend fun acceptEarlyReturn(rentalId: String): Result<Unit> {
            acceptCalls++
            return outcome ?: fake.acceptEarlyReturn(rentalId)
          }

          override fun observeRental(id: String): Flow<Rental?> =
              if (liveFails) flow<Rental?> { throw IOException("live updates down") }
              else fake.observeRental(id)
        }
    return RentalDetailViewModel(
        rental.id,
        repository,
        FakeListingRepository(),
        FakeProfileRepository(),
        FakeDisputeRepository(currentUid = { null }),
        FakeAuthRepository(signedInUser = user),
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

  @Test
  fun theLenderIsOfferedAnEarlyReturnBeforeTheLastDay() {
    val state = viewModel().uiState.value

    assertTrue(state.canOfferEarlyReturn)
    assertTrue(state.canAcceptEarlyReturn)
  }

  @Test
  fun theBorrowerIsNeverOfferedAnEarlyReturn() {
    assertFalse(viewModel(user = borrower).uiState.value.canOfferEarlyReturn)
  }

  @Test
  fun noEarlyReturnIsOfferedFromTheLastDayOn() {
    assertFalse(viewModel(serverDay = lastDay).uiState.value.canOfferEarlyReturn)
  }

  @Test
  fun noEarlyReturnIsOfferedOnceAcceptedOrForAnotherStatus() {
    assertFalse(
        viewModel(active.copy(earlyReturnAccepted = true)).uiState.value.canOfferEarlyReturn
    )
    assertFalse(
        viewModel(active.copy(status = RentalStatus.OVERDUE)).uiState.value.canOfferEarlyReturn
    )
  }

  @Test
  fun theButtonIsDisabledOffline() {
    val connectivity = FakeConnectivityRepository()
    val vm = viewModel(connectivity = connectivity)

    connectivity.setOnline(false)

    assertTrue(vm.uiState.value.canOfferEarlyReturn)
    assertFalse(vm.uiState.value.canAcceptEarlyReturn)
    vm.acceptEarlyReturn()
    assertEquals(0, acceptCalls)
  }

  @Test
  fun acceptingShowsTheAcceptanceFromTheLiveRental() {
    val vm = viewModel()

    vm.acceptEarlyReturn()

    val state = vm.uiState.value
    assertEquals(1, acceptCalls)
    assertTrue(state.earlyReturnAccepted)
    assertFalse(state.isAcceptingEarlyReturn)
    assertNull(state.earlyReturnError)
    assertFalse(state.canOfferEarlyReturn)
  }

  @Test
  fun aFailureShowsAnErrorThatTheNextAttemptClears() {
    val vm = viewModel(outcome = Result.failure(IOException("refused")))

    vm.acceptEarlyReturn()

    assertEquals("refused", vm.uiState.value.earlyReturnError)
    assertFalse(vm.uiState.value.earlyReturnAccepted)
    assertTrue(vm.uiState.value.canAcceptEarlyReturn)
  }

  @Test
  fun aFailureWithoutMessageStillShowsAnError() {
    val vm = viewModel(outcome = Result.failure(IOException()))

    vm.acceptEarlyReturn()

    assertEquals("", vm.uiState.value.earlyReturnError)
  }

  @Test
  fun acceptingReadsTheRentalAgainWhenTheLiveUpdatesStopped() {
    val vm = viewModel(liveFails = true)

    vm.acceptEarlyReturn()

    assertTrue(vm.uiState.value.earlyReturnAccepted)
  }
}
