// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.dispute.Proposal
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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
 * The Closed state of Rental detail: how the rental closed is read from its dispute, only for a
 * closed rental, and the server's day is never read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RentalDetailViewModelClosedTest {

  private val now = Instant.parse("2026-10-10T10:00:00Z")
  private val closedAt = Instant.parse("2026-10-09T09:15:00Z")

  private val returned =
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
          status = RentalStatus.RETURNED,
          pricePerDay = 15,
          totalPrice = 120,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          pickupAddress = "Route Cantonale 1",
          returnAddress = "Rue de Lausanne 10",
          deposit = 60,
          lateFees = 17,
          returnedAt = Instant.parse("2026-10-08T16:40:00Z"),
          createdAt = Instant.parse("2026-09-20T10:00:00Z"),
      )

  private val closed = returned.copy(status = RentalStatus.CLOSED, closedAt = closedAt)

  /** A dispute settled by an agreed split, as `acceptSplit` leaves it. */
  private val settledDispute =
      Dispute(
          rentalId = "r1",
          stage = DisputeStage.SETTLE,
          proposals = listOf(Proposal("owner", 70, Instant.parse("2026-10-08T18:00:00Z"))),
          escalatesAt = Instant.parse("2026-11-07T18:00:00Z"),
          agreedAt = closedAt,
      )

  private val profiles =
      listOf(
          UserProfile("owner", "Mara Rossi", "m@epfl.ch", averageRating = 4.6, reviewCount = 5),
          UserProfile("borrower", "Loca Meier", "l@epfl.ch", averageRating = 3.0, reviewCount = 2),
      )

  /**
   * Delegates to [fake] and counts the calls to [observeDispute]. A flow queued in [answers] is
   * returned instead of the fake's, one per call, to hold a read back or hand its answer later.
   */
  private class CountingDisputeRepository(private val fake: FakeDisputeRepository) :
      DisputeRepository by fake {
    var observeCalls = 0
    val answers = ArrayDeque<Flow<Dispute?>>()

    override fun observeDispute(rentalId: String): Flow<Dispute?> {
      observeCalls++
      return answers.removeFirstOrNull() ?: fake.observeDispute(rentalId)
    }
  }

  private lateinit var rentals: FakeRentalRepository
  private lateinit var fakeDisputes: FakeDisputeRepository
  private lateinit var disputes: CountingDisputeRepository

  // Also runs the server clock's reads, so they finish before each assertion.
  private val testDispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    fakeDisputes = FakeDisputeRepository(currentUid = { null })
    disputes = CountingDisputeRepository(fakeDisputes)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** The ViewModel for [rental] as [uid]; the server's day is set, so reading it would succeed. */
  private fun viewModel(rental: Rental, uid: String = "borrower"): RentalDetailViewModel {
    rentals = FakeRentalRepository(rentals = listOf(rental), clock = { now })
    rentals.serverNow =
        LocalDate.of(2026, 10, 10).atTime(12, 0).atZone(ZoneId.of("Europe/Zurich")).toInstant()
    return RentalDetailViewModel(
        rental.id,
        rentals,
        FakeListingRepository(),
        FakeProfileRepository(profiles),
        disputes,
        FakeAuthRepository(signedInUser = AuthUser(uid, "$uid@epfl.ch", uid)),
        FakeConnectivityRepository(),
        ServerClock(
            rentals,
            InMemoryServerClockStore(),
            elapsedRealtime = { 0L },
            bootCount = { 0 },
            ioDispatcher = testDispatcher,
        ),
    )
  }

  /** Asserts what both roles see of [closed], apart from the other person and [closedBy]. */
  private fun assertClosed(state: RentalDetailUiState) {
    assertTrue(state.isSupported)
    assertFalse(state.isLoading)
    assertNull(state.errorMsg)
    assertEquals(RentalStatus.CLOSED, state.status)
    assertEquals("Ski helmet", state.itemTitle)
    assertEquals(LocalDate.of(2026, 10, 1), state.startDate)
    assertEquals(LocalDate.of(2026, 10, 8), state.endDate)
    assertEquals(120, state.rentalPrice)
    assertEquals(60, state.deposit)
    assertEquals(17, state.lateFees)
    assertEquals(43, state.depositLeft)
    assertEquals(closedAt, state.closedAt)
  }

  @Test
  fun aClosedRentalWithNoDisputeIsSupportedForTheBorrowerAsReturnOk() {
    val state = viewModel(closed).uiState.value

    assertClosed(state)
    assertFalse(state.isLender)
    assertEquals(
        OtherPerson(uid = "owner", name = "Mara Rossi", averageRating = 4.6, reviewCount = 5),
        state.otherPerson,
    )
    assertEquals(ClosedBy.RETURN_OK, state.closedBy)
  }

  @Test
  fun aClosedRentalWithNoDisputeIsSupportedForTheLenderAsReturnOk() {
    val state = viewModel(closed, uid = "owner").uiState.value

    assertClosed(state)
    assertTrue(state.isLender)
    assertEquals(
        OtherPerson(uid = "borrower", name = "Loca Meier", averageRating = 3.0, reviewCount = 2),
        state.otherPerson,
    )
    assertEquals(ClosedBy.RETURN_OK, state.closedBy)
  }

  @Test
  fun aClosedRentalWithoutACloseDateIsSupportedWithNoDate() {
    val state = viewModel(closed.copy(closedAt = null)).uiState.value

    assertTrue(state.isSupported)
    assertEquals(RentalStatus.CLOSED, state.status)
    assertNull(state.closedAt)
  }

  @Test
  fun aClosedRentalWithASettledDisputeClosedByTheDispute() {
    fakeDisputes.put(settledDispute)

    val state = viewModel(closed).uiState.value

    assertClosed(state)
    assertEquals(ClosedBy.DISPUTE, state.closedBy)
  }

  @Test
  fun whileTheDisputeReadHangsTheRentalShowsWithClosedByUnknown() {
    disputes.answers.add(flow { awaitCancellation() })

    val state = viewModel(closed).uiState.value

    assertClosed(state)
    assertNull(state.closedBy)
  }

  @Test
  fun aFailedDisputeReadLeavesClosedByUnknownWithNoError() {
    fakeDisputes.failure = IllegalStateException("Dispute unreadable")

    val state = viewModel(closed).uiState.value

    assertClosed(state)
    assertNull(state.closedBy)
    assertNull(state.errorMsg)
  }

  @Test
  fun aClosedRentalNeverReadsTheServersDayAndCannotBeCancelled() {
    val vm = viewModel(closed)

    vm.onScreenResumed()

    val state = vm.uiState.value
    assertEquals(0, rentals.serverNowCalls)
    assertNull(state.serverToday)
    assertFalse(state.isReadingServerToday)
    assertFalse(state.canCancel)
  }

  @Test
  fun aReturnedRentalClosedWhileTheScreenIsOpenReadsTheDisputeOnceAsReturnOk() {
    val vm = viewModel(returned, uid = "owner")
    assertEquals(0, disputes.observeCalls)

    rentals.setStatus(returned.id, RentalStatus.CLOSED, closedAt = closedAt)

    val state = vm.uiState.value
    assertTrue(state.isSupported)
    assertEquals(RentalStatus.CLOSED, state.status)
    assertEquals(closedAt, state.closedAt)
    assertEquals(ClosedBy.RETURN_OK, state.closedBy)
    assertEquals(1, disputes.observeCalls)
  }

  @Test
  fun aDisputedRentalClosedWhileTheScreenIsOpenClosedByTheDispute() {
    fakeDisputes.put(settledDispute.copy(agreedAt = null))
    val vm = viewModel(returned.copy(status = RentalStatus.DISPUTED))
    assertEquals(0, disputes.observeCalls)

    fakeDisputes.put(settledDispute)
    rentals.setStatus(returned.id, RentalStatus.CLOSED, closedAt = closedAt)

    val state = vm.uiState.value
    assertEquals(RentalStatus.CLOSED, state.status)
    assertEquals(closedAt, state.closedAt)
    assertEquals(ClosedBy.DISPUTE, state.closedBy)
    assertEquals(1, disputes.observeCalls)
  }

  @Test
  fun theDisputeIsNeverReadForAReturnedRental() {
    val state = viewModel(returned).uiState.value

    assertEquals(0, disputes.observeCalls)
    assertNull(state.closedBy)
  }

  @Test
  fun theDisputeIsNeverReadForADisputedRental() {
    fakeDisputes.put(settledDispute.copy(agreedAt = null))

    val state = viewModel(returned.copy(status = RentalStatus.DISPUTED)).uiState.value

    assertEquals(0, disputes.observeCalls)
    assertNull(state.closedBy)
  }

  @Test
  fun theDisputeIsNeverReadForAStatusNotBuiltYet() {
    val state = viewModel(returned.copy(status = RentalStatus.FROZEN)).uiState.value

    assertFalse(state.isSupported)
    assertEquals(0, disputes.observeCalls)
    assertNull(state.closedBy)
  }

  @Test
  fun retryOnAClosedRentalReadsTheDisputeAgainAndShowsTheNewAnswer() {
    val vm = viewModel(closed)
    assertEquals(ClosedBy.RETURN_OK, vm.uiState.value.closedBy)

    fakeDisputes.put(settledDispute)
    vm.retry()

    assertEquals(2, disputes.observeCalls)
    assertEquals(ClosedBy.DISPUTE, vm.uiState.value.closedBy)
  }

  @Test
  fun anAnswerOfTheEarlierReadThatArrivesAfterARetryIsIgnored() {
    val earlierAnswer = CompletableDeferred<Dispute?>()
    disputes.answers.add(flow { emit(earlierAnswer.await()) })
    val vm = viewModel(closed)
    assertNull(vm.uiState.value.closedBy)

    vm.retry()
    assertEquals(ClosedBy.RETURN_OK, vm.uiState.value.closedBy)
    earlierAnswer.complete(settledDispute)

    assertEquals(2, disputes.observeCalls)
    assertEquals(ClosedBy.RETURN_OK, vm.uiState.value.closedBy)
  }
}
