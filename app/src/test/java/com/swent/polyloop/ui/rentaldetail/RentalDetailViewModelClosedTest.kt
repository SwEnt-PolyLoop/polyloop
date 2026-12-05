// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.dispute.Proposal
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.closed
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.closedAt
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.newViewModel
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.rentalsWith
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.returned
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The Closed state of Rental detail: how the rental closed is read from its dispute, only for a
 * closed rental, and the server's day is never read. The rental and the people are in
 * [ClosedRentalFixtures].
 */
class RentalDetailViewModelClosedTest {

  // Unconfined, so the server clock's reads finish before each assertion too.
  @get:Rule val mainDispatcher = MainDispatcherRule()

  /** A dispute settled by an agreed split, as `acceptSplit` leaves it. */
  private val settledDispute =
      Dispute(
          rentalId = "r1",
          stage = DisputeStage.SETTLE,
          proposals = listOf(Proposal("owner", 70, Instant.parse("2026-10-08T18:00:00Z"))),
          escalatesAt = Instant.parse("2026-11-07T18:00:00Z"),
          agreedAt = closedAt,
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

  @Before
  fun setUp() {
    fakeDisputes = FakeDisputeRepository(currentUid = { null })
    disputes = CountingDisputeRepository(fakeDisputes)
  }

  /** The ViewModel for [rental] as [uid]; the server's day is set, so reading it would succeed. */
  private fun viewModel(rental: Rental, uid: String = "borrower"): RentalDetailViewModel {
    rentals = rentalsWith(rental)
    return newViewModel(
        rentals,
        rental.id,
        uid,
        mainDispatcher.dispatcher,
        disputeRepository = disputes,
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
  fun theDisputeIsNeverReadForARentalThatTurnsLostWhileTheScreenIsOpen() {
    // A lost rental reads its review like a closed one, but not its dispute: it never closed.
    val vm = viewModel(returned.copy(status = RentalStatus.OVERDUE, returnedAt = null))

    rentals.setStatus(returned.id, RentalStatus.LOST)

    assertEquals(RentalStatus.LOST, vm.uiState.value.status)
    assertEquals(0, disputes.observeCalls)
    assertNull(vm.uiState.value.closedBy)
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
