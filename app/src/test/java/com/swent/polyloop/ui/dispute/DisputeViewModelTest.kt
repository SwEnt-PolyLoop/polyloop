// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.lifecycle.ViewModel
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.connectivity.UNREACHABLE_AFTER_MS
import com.swent.polyloop.model.dispute.AdminDecision
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.dispute.LlmProposal
import com.swent.polyloop.model.dispute.LlmProposalStatus
import com.swent.polyloop.model.dispute.PhotoRole
import com.swent.polyloop.model.dispute.Proposal
import com.swent.polyloop.model.handover.FakeHandoverRepository
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.ui.components.ConditionPhoto
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DisputeViewModelTest {

  private val now = Instant.parse("2026-10-03T10:00:00Z")
  private val me = AuthUser(uid = "me", email = "me@epfl.ch", name = "Me")
  private val lender = AuthUser(uid = "lender", email = "lender@epfl.ch", name = "Lender")

  // I borrowed the lender's bike pump; I proposed 40/60, the lender countered 70/30.
  private val pump =
      Rental(
          id = "pump",
          listingId = "listing",
          listingTitle = "Bike pump",
          ownerId = "lender",
          ownerName = "Lender",
          borrowerId = "me",
          borrowerName = "Me",
          startDate = LocalDate.of(2026, 9, 20),
          endDate = LocalDate.of(2026, 9, 25),
          status = RentalStatus.DISPUTED,
          pricePerDay = 2,
          totalPrice = 12,
          deposit = 60,
          pickupArea = "Ecublens",
          dropOffArea = "Ecublens",
          createdAt = now.minus(Duration.ofDays(20)),
      )
  private val mine = Proposal("me", 40, now.minus(Duration.ofDays(2)))
  private val lenderProposal = Proposal("lender", 70, now.minus(Duration.ofDays(1)))
  private val open =
      Dispute(
          rentalId = "pump",
          stage = DisputeStage.SETTLE,
          proposals = listOf(mine, lenderProposal),
          escalatesAt = now + Duration.ofDays(27).plusHours(12),
      )

  private val dispatcher = UnconfinedTestDispatcher()
  private lateinit var disputes: FakeDisputeRepository
  private lateinit var rentals: FakeRentalRepository
  private lateinit var handovers: FakeHandoverRepository
  private lateinit var auth: FakeAuthRepository
  private lateinit var connectivity: FakeConnectivityRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    disputes = fakeDisputes(open)
    rentals = FakeRentalRepository(listOf(pump))
    handovers = FakeHandoverRepository(currentUid = "me")
    auth = FakeAuthRepository(signedInUser = me)
    connectivity = FakeConnectivityRepository()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** Holds [stored]; each call acts as the user signed in to [auth] at that moment. */
  private fun fakeDisputes(vararg stored: Dispute) =
      FakeDisputeRepository(
          stored.toList(),
          currentUid = { auth.signedInUser?.uid },
          clock = { now },
      )

  /** Runs [action] on the disputes as the lender, the other person, then signs the user back in. */
  private fun asLender(action: suspend FakeDisputeRepository.() -> Result<Unit>) {
    val user = auth.signedInUser
    auth.signedInUser = lender
    runBlocking { disputes.action() }
    auth.signedInUser = user
  }

  private fun viewModel(rentalId: String = "pump", clock: () -> Instant = { now }) =
      DisputeViewModel(rentalId, disputes, rentals, handovers, auth, connectivity, clock)

  // ---------- loading ----------

  @Test
  fun borrowerSeesTheItemTheLenderAndTheirRole() {
    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertEquals("Bike pump", state.itemTitle)
    assertEquals("Lender", state.otherPersonName)
    assertFalse(state.isLender)
    assertEquals(DisputeStage.SETTLE, state.stage)
  }

  @Test
  fun lenderSeesTheBorrowerAndTheirRole() {
    auth.signedInUser = lender

    val state = viewModel().uiState.value

    assertEquals("Me", state.otherPersonName)
    assertTrue(state.isLender)
  }

  @Test
  fun depositIsTheOneOfTheRental() {
    val state = viewModel().uiState.value

    assertEquals(60, state.deposit)
    assertFalse(state.afterLateFees)
  }

  @Test
  fun depositAndSharesAreWhatIsLeftAfterLateFees() {
    // 40 PP held, 14 PP of late fees already paid to the lender: 26 PP left to split.
    rentals = FakeRentalRepository(listOf(pump.copy(deposit = 40, lateFees = 14)))
    disputes = fakeDisputes(open.copy(proposals = listOf(Proposal("lender", 50, now))))

    val state = viewModel().uiState.value

    assertEquals(26, state.deposit)
    assertTrue(state.afterLateFees)
    assertEquals(13, state.youGetBack)
  }

  @Test
  fun lateFeesAboveTheDepositLeaveNothingToSplit() {
    rentals = FakeRentalRepository(listOf(pump.copy(deposit = 10, lateFees = 14)))

    val state = viewModel().uiState.value

    assertEquals(0, state.deposit)
    // The header must still say why the deposit reads 0 PP.
    assertTrue(state.afterLateFees)
  }

  @Test
  fun aRentalWithoutDepositHasAnUnknownDeposit() {
    // An accepted deposit is at least 1 PP, so 0 means it was never stored.
    rentals = FakeRentalRepository(listOf(pump.copy(deposit = 0)))
    disputes = fakeDisputes(open.copy(proposals = listOf(Proposal("lender", 50, now))))

    val state = viewModel().uiState.value

    assertNull(state.deposit)
    assertNull(state.youGetBack)
  }

  @Test
  fun historyIsNewestFirstAndMarksMyProposals() {
    assertEquals(
        listOf(
            ProposalRow(byMe = false, lenderPercent = 70, createdAt = lenderProposal.createdAt),
            ProposalRow(byMe = true, lenderPercent = 40, createdAt = mine.createdAt),
        ),
        viewModel().uiState.value.history,
    )
  }

  @Test
  fun daysUntilEscalationAreRoundedUpAndZeroOncePassed() {
    assertEquals(28, viewModel().uiState.value.daysUntilEscalation)

    disputes = fakeDisputes(open.copy(escalatesAt = now.minusSeconds(1)))

    assertEquals(0, viewModel().uiState.value.daysUntilEscalation)
  }

  @Test
  fun aDisputeWithoutEscalatesAtHasNoDaysLeftAndStaysOpen() {
    disputes = fakeDisputes(open.copy(escalatesAt = null))
    val vm = viewModel(clock = { time })
    val screen = show(vm)

    elapse(Duration.ofDays(40))

    assertNull(vm.uiState.value.daysUntilEscalation)
    assertTrue(vm.uiState.value.canEscalate)
    screen.cancel()
  }

  /**
   * Collects the state of [vm], as the screen does while it is shown, until the job is cancelled.
   */
  private fun show(vm: DisputeViewModel): Job =
      CoroutineScope(dispatcher).launch { vm.uiState.collect {} }

  /** Moves the clock read through [time] and the test dispatcher on by [duration]. */
  private fun elapse(duration: Duration) {
    time += duration
    dispatcher.scheduler.advanceTimeBy(duration.toMillis())
    dispatcher.scheduler.runCurrent()
  }

  private var time = now

  @Test
  fun daysUntilEscalationDropWhileTheScreenIsShown() {
    val vm = viewModel(clock = { time })
    val screen = show(vm)
    assertEquals(28, vm.uiState.value.daysUntilEscalation)

    // 27 days and 12 hours were left: 12 hours later, 27 days are.
    elapse(Duration.ofHours(12))

    assertEquals(27, vm.uiState.value.daysUntilEscalation)
    screen.cancel()
  }

  @Test
  fun countdownPausesWhileTheScreenIsHiddenAndCatchesUpWhenShown() {
    val vm = viewModel(clock = { time })

    elapse(Duration.ofHours(12))
    assertEquals(28, vm.uiState.value.daysUntilEscalation)

    val screen = show(vm)
    assertEquals(27, vm.uiState.value.daysUntilEscalation)
    screen.cancel()
  }

  @Test
  fun countdownReachesZeroWhenTheDeadlinePassesWhileTheScreenIsShown() {
    disputes = fakeDisputes(open.copy(escalatesAt = now + Duration.ofHours(12)))
    val vm = viewModel(clock = { time })
    val screen = show(vm)
    assertEquals(1, vm.uiState.value.daysUntilEscalation)

    elapse(Duration.ofHours(13))

    assertEquals(0, vm.uiState.value.daysUntilEscalation)
    screen.cancel()
  }

  @Test
  fun aSettledDisputeStopsTheCountdown() {
    val vm = viewModel(clock = { time })
    val screen = show(vm)

    disputes.put(open.copy(agreedAt = now))
    elapse(Duration.ofHours(12))

    assertEquals(0, vm.uiState.value.daysUntilEscalation)
    screen.cancel()
  }

  @Test
  fun goingOfflineIsShown() {
    val vm = viewModel()

    connectivity.setOnline(false)

    assertFalse(vm.uiState.value.isOnline)
  }

  @Test
  fun errorWhenNobodyIsSignedIn() {
    auth.signedInUser = null

    assertTrue(viewModel().uiState.value.loadFailed)
  }

  @Test
  fun errorWhenTheRentalIsMissingOrNotTheUsers() {
    assertTrue(viewModel(rentalId = "other").uiState.value.loadFailed)

    auth.signedInUser = AuthUser(uid = "eve", email = "eve@epfl.ch", name = "Eve")

    assertTrue(viewModel().uiState.value.loadFailed)
  }

  @Test
  fun errorWhenTheRentalHasNoDispute() {
    disputes = fakeDisputes()

    assertTrue(viewModel().uiState.value.loadFailed)
  }

  @Test
  fun errorWhenTheRentalCannotBeRead() {
    rentals.failure = IOException("offline")

    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertTrue(state.loadFailed)
  }

  @Test
  fun errorWhenTheDisputeCannotBeRead() {
    disputes.failure = IOException("denied")

    assertTrue(viewModel().uiState.value.loadFailed)
  }

  @Test
  fun retryLoadsTheDisputeAfterAnError() {
    rentals.failure = IOException("offline")
    val vm = viewModel()

    rentals.failure = null
    vm.retry()

    assertFalse(vm.uiState.value.loadFailed)
    assertNotNull(vm.uiState.value.latestProposal)
  }

  @Test
  fun refreshFailureKeepsTheDisputeShown() {
    val vm = viewModel()

    disputes.failure = IOException("offline")
    disputes.put(open.copy(proposals = listOf(mine)))

    val state = vm.uiState.value
    assertTrue(state.refreshFailed)
    assertFalse(state.loadFailed)
    assertEquals(70, state.latestProposal?.lenderPercent)
  }

  @Test
  fun retryAfterARefreshFailureShowsTheNewDispute() {
    val vm = viewModel()
    disputes.failure = IOException("offline")
    disputes.put(open.copy(proposals = listOf(mine)))

    disputes.failure = null
    vm.retry()

    val state = vm.uiState.value
    assertFalse(state.refreshFailed)
    assertEquals(40, state.latestProposal?.lenderPercent)
  }

  @Test
  fun aDisputeGoneAfterItWasShownIsARefreshFailure() {
    val vm = viewModel()

    disputes.remove("pump")

    val state = vm.uiState.value
    assertTrue(state.refreshFailed)
    assertFalse(state.loadFailed)
    assertEquals(70, state.latestProposal?.lenderPercent)
  }

  // ---------- unreachable ----------

  @Test
  fun offlineWithNoDisputeYetStaysLoadingWithoutUnreachable() {
    disputes = fakeDisputes()
    disputes.disputeFromServer = false
    connectivity.setOnline(false)
    val vm = viewModel()

    var state = vm.uiState.value
    assertTrue(state.isLoading)
    assertFalse(state.isOnline)
    assertFalse(state.isUnreachable)

    waitFor(UNREACHABLE_AFTER_MS * 2)

    state = vm.uiState.value
    assertTrue(state.isLoading)
    assertFalse(state.isUnreachable)
  }

  @Test
  fun theDisputeShowsOnceItArrivesBackOnline() {
    disputes = fakeDisputes()
    disputes.disputeFromServer = false
    connectivity.setOnline(false)
    val vm = viewModel()

    connectivity.setOnline(true)
    assertTrue(vm.uiState.value.isLoading)
    disputes.put(open)

    val state = vm.uiState.value
    assertFalse(state.isLoading)
    assertEquals("Bike pump", state.itemTitle)
    assertEquals(70, state.latestProposal?.lenderPercent)
  }

  @Test
  fun aRentalReadThatFailedOfflineLoadsAgainOnceBackOnline() {
    rentals.failure = IOException("offline")
    connectivity.setOnline(false)
    val vm = viewModel()
    assertTrue(vm.uiState.value.loadFailed)

    rentals.failure = null
    connectivity.setOnline(true)

    val state = vm.uiState.value
    assertFalse(state.loadFailed)
    assertFalse(state.isLoading)
    assertEquals(70, state.latestProposal?.lenderPercent)
  }

  @Test
  fun noDisputeAfterTenSecondsOnlineIsUnreachable() {
    disputes = fakeDisputes()
    disputes.disputeFromServer = false
    val vm = viewModel()

    waitFor(UNREACHABLE_AFTER_MS - 1)
    assertFalse(vm.uiState.value.isUnreachable)
    waitFor(1)

    val state = vm.uiState.value
    assertTrue(state.isUnreachable)
    assertTrue(state.isLoading)
    assertFalse(state.loadFailed)
  }

  @Test
  fun aDisputeArrivingAfterUnreachableReplacesIt() {
    disputes = fakeDisputes()
    disputes.disputeFromServer = false
    val vm = viewModel()
    waitFor(UNREACHABLE_AFTER_MS)
    assertTrue(vm.uiState.value.isUnreachable)

    disputes.put(open)

    val state = vm.uiState.value
    assertFalse(state.isUnreachable)
    assertFalse(state.isLoading)
    assertEquals(70, state.latestProposal?.lenderPercent)
  }

  @Test
  fun retryStartsTheTenSecondsAgain() {
    disputes = fakeDisputes()
    disputes.disputeFromServer = false
    val vm = viewModel()
    waitFor(UNREACHABLE_AFTER_MS)
    assertTrue(vm.uiState.value.isUnreachable)

    vm.retry()

    assertFalse(vm.uiState.value.isUnreachable)
    assertTrue(vm.uiState.value.isLoading)
    waitFor(UNREACHABLE_AFTER_MS - 1)
    assertFalse(vm.uiState.value.isUnreachable)
    waitFor(1)
    assertTrue(vm.uiState.value.isUnreachable)
  }

  @Test
  fun goingOfflineAndBackRestartsTheTenSeconds() {
    disputes = fakeDisputes()
    disputes.disputeFromServer = false
    val vm = viewModel()

    waitFor(UNREACHABLE_AFTER_MS - 1)
    connectivity.setOnline(false)
    connectivity.setOnline(true)
    waitFor(UNREACHABLE_AFTER_MS - 1)
    assertFalse(vm.uiState.value.isUnreachable)
    waitFor(1)
    assertTrue(vm.uiState.value.isUnreachable)
  }

  @Test
  fun aShownDisputeIsNeverUnreachable() {
    val vm = viewModel()

    waitFor(UNREACHABLE_AFTER_MS * 2)
    connectivity.setOnline(false)
    connectivity.setOnline(true)
    waitFor(UNREACHABLE_AFTER_MS * 2)

    val state = vm.uiState.value
    assertFalse(state.isUnreachable)
    assertFalse(state.isLoading)
    assertEquals(70, state.latestProposal?.lenderPercent)
  }

  @Test
  fun aConfirmedMissingDisputeShowsTheErrorNotUnreachable() {
    disputes = fakeDisputes()
    val vm = viewModel()
    assertTrue(vm.uiState.value.loadFailed)

    waitFor(UNREACHABLE_AFTER_MS)

    assertTrue(vm.uiState.value.loadFailed)
    assertFalse(vm.uiState.value.isUnreachable)
  }

  // ---------- actions ----------

  /** Asks [vm] to escalate and confirms it, as the user does on the screen. */
  private fun confirmEscalate(vm: DisputeViewModel) {
    vm.askEscalate()
    vm.escalate()
  }

  /** Opens the editor of [vm], moves the draft to [lenderPercent] and sends it. */
  private fun propose(vm: DisputeViewModel, lenderPercent: Int) {
    vm.startEditing()
    vm.setDraft(lenderPercent)
    vm.sendDraft()
  }

  @Test
  fun editingStartsFromTheProposalOnTheTable() {
    val vm = viewModel()

    vm.startEditing()

    assertEquals(70, vm.uiState.value.draftLenderPercent)
  }

  @Test
  fun editingStartsFromAnEvenSplitWithoutAProposal() {
    disputes = fakeDisputes(open.copy(proposals = emptyList()))
    val vm = viewModel()

    vm.startEditing()

    assertEquals(50, vm.uiState.value.draftLenderPercent)
  }

  @Test
  fun theirNewOfferKeepsMyDraftButANewStageEndsTheEditing() {
    val vm = viewModel()
    vm.startEditing()
    vm.setDraft(55)

    disputes.put(open.copy(proposals = listOf(mine, lenderProposal, Proposal("lender", 80, now))))
    assertEquals(55, vm.uiState.value.draftLenderPercent)

    disputes.put(open.copy(stage = DisputeStage.LLM_PROPOSAL))
    assertFalse(vm.uiState.value.isEditing)
  }

  @Test
  fun sendingTheDraftSendsMyProposalAndClosesTheEditor() {
    val vm = viewModel()

    propose(vm, 55)

    assertEquals(ProposalRow(true, 55, now), vm.uiState.value.latestProposal)
    assertFalse(vm.uiState.value.isEditing)
    assertFalse(vm.uiState.value.canAccept)
  }

  @Test
  fun theDraftDoesNotMoveWhileTheEditorIsClosed() {
    val vm = viewModel()

    vm.setDraft(50)

    assertNull(vm.uiState.value.draftLenderPercent)
  }

  @Test
  fun aProposalSentAfterSigningOutFailsAndKeepsTheDraft() {
    val vm = viewModel()
    vm.startEditing()
    vm.setDraft(50)

    auth.signedInUser = null
    vm.sendDraft()

    assertEquals(DisputeActionError.PROPOSE, vm.uiState.value.actionError)
    assertEquals(50, vm.uiState.value.draftLenderPercent)
    assertEquals(open, disputes.disputes.single())
  }

  @Test
  fun theSplitOnTheTableIsNotSentAgainAndCancelClosesTheEditor() {
    val vm = viewModel()

    propose(vm, 70)
    assertEquals(2, disputes.disputes.single().proposals.size)
    assertTrue(vm.uiState.value.isEditing)

    vm.cancelEditing()
    assertFalse(vm.uiState.value.isEditing)
  }

  @Test
  fun draftStaysBetweenZeroAndAHundred() {
    val vm = viewModel()
    vm.startEditing()

    vm.setDraft(101)
    assertEquals(100, vm.uiState.value.draftLenderPercent)

    vm.setDraft(-1)
    assertEquals(0, vm.uiState.value.draftLenderPercent)
  }

  @Test
  fun anAgreementReachedMeanwhileEndsTheEditing() {
    disputes = fakeDisputes(open.copy(proposals = listOf(lenderProposal, mine)))
    val vm = viewModel()
    vm.startEditing()

    asLender { accept("pump", 40) }

    assertFalse(vm.uiState.value.isEditing)
  }

  @Test
  fun acceptSettlesTheDispute() {
    val vm = viewModel()

    vm.accept()

    assertTrue(vm.uiState.value.isSettled)
    assertFalse(vm.uiState.value.canEscalate)
  }

  @Test
  fun acceptDoesNothingOnMyOwnProposal() {
    disputes = fakeDisputes(open.copy(proposals = listOf(lenderProposal, mine)))
    val vm = viewModel()

    vm.accept()

    assertFalse(vm.uiState.value.isSettled)
    assertNull(vm.uiState.value.actionError)
  }

  @Test
  fun acceptOfAProposalThatChangedSettlesNothingAndSaysSo() {
    val vm = viewModel()
    // The lender's update reaches the server before the screen.
    disputes.gate = CompletableDeferred()
    vm.accept()
    disputes.put(open.copy(proposals = listOf(mine, lenderProposal, Proposal("lender", 90, now))))
    disputes.gate?.complete(Unit)

    assertFalse(vm.uiState.value.isSettled)
    assertEquals(DisputeActionError.PROPOSAL_CHANGED, vm.uiState.value.actionError)
  }

  @Test
  fun failedAcceptAndEscalateNameTheirAction() {
    val vm = viewModel()
    disputes.failure = IOException("offline")

    vm.accept()
    assertEquals(DisputeActionError.ACCEPT, vm.uiState.value.actionError)

    confirmEscalate(vm)
    assertEquals(DisputeActionError.ESCALATE, vm.uiState.value.actionError)
  }

  @Test
  fun escalateMovesToTheLlmStageWhereNothingEscalatesAnymore() {
    val vm = viewModel()

    confirmEscalate(vm)

    assertEquals(DisputeStage.LLM_PROPOSAL, vm.uiState.value.stage)
    assertFalse(vm.uiState.value.canEscalate)
    assertEquals(0, vm.uiState.value.daysUntilEscalation)
  }

  @Test
  fun escalatingAsksForAConfirmation() {
    val vm = viewModel()

    vm.askEscalate()
    assertTrue(vm.uiState.value.isConfirmingEscalation)

    vm.dismissEscalate()
    assertFalse(vm.uiState.value.isConfirmingEscalation)
    assertEquals(DisputeStage.SETTLE, vm.uiState.value.stage)
  }

  @Test
  fun confirmationClosesWhenTheDisputeMovesOnMeanwhile() {
    val vm = viewModel()
    vm.askEscalate()

    disputes.put(open.copy(stage = DisputeStage.LLM_PROPOSAL))

    assertFalse(vm.uiState.value.isConfirmingEscalation)
  }

  @Test
  fun confirmationClosesWhenAnAgreementIsReachedMeanwhile() {
    disputes = fakeDisputes(open.copy(proposals = listOf(lenderProposal, mine)))
    val vm = viewModel()
    vm.askEscalate()

    asLender { accept("pump", 40) }

    assertFalse(vm.uiState.value.isConfirmingEscalation)
  }

  @Test
  fun aConfirmationLeftOpenAfterTheDisputeMovedOnEscalatesNothing() {
    disputes.gate = CompletableDeferred()
    val vm = viewModel()
    vm.askEscalate()

    disputes.put(open.copy(stage = DisputeStage.LLM_PROPOSAL, escalatedBy = "lender"))
    vm.escalate()

    // Nothing is sent: a request would wait for the gate.
    assertFalse(vm.uiState.value.isSending)
  }

  @Test
  fun anEscalationRefusedWhileTheDisputeCannotBeRefreshedLoadsTheNewStage() {
    val vm = viewModel()
    disputes.failure = IOException("offline")
    disputes.put(open.copy(proposals = listOf(mine)))
    disputes.failure = null
    disputes.put(open.copy(stage = DisputeStage.LLM_PROPOSAL, escalatedBy = "lender"))

    confirmEscalate(vm)

    val state = vm.uiState.value
    assertEquals(DisputeStage.LLM_PROPOSAL, state.stage)
    assertFalse(state.refreshFailed)
    assertNull(state.actionError)
    assertEquals(EscalationNotice.BY_OTHER, state.escalationNotice)
  }

  @Test
  fun anAcceptRefusedWhileTheDisputeCannotBeRefreshedLoadsTheNewProposal() {
    val vm = viewModel()
    disputes.failure = IOException("offline")
    disputes.put(open.copy(proposals = listOf(mine)))
    disputes.failure = null
    disputes.put(open.copy(proposals = listOf(mine, lenderProposal, Proposal("lender", 90, now))))

    vm.accept()

    val state = vm.uiState.value
    assertEquals(90, state.latestProposal?.lenderPercent)
    assertFalse(state.refreshFailed)
    assertEquals(DisputeActionError.PROPOSAL_CHANGED, state.actionError)
  }

  @Test
  fun anEscalationSentAsTheOtherPersonEscalatesSkipsNoStage() {
    disputes.gate = CompletableDeferred()
    val vm = viewModel()

    confirmEscalate(vm)
    disputes.put(open.copy(stage = DisputeStage.LLM_PROPOSAL, escalatedBy = "lender"))
    disputes.gate?.complete(Unit)

    assertEquals(DisputeStage.LLM_PROPOSAL, disputes.disputes.single().stage)
    assertNull(vm.uiState.value.actionError)
    assertEquals(EscalationNotice.BY_OTHER, vm.uiState.value.escalationNotice)
  }

  @Test
  fun aProposalSentOnceTheTimeIsUpShowsTheNextStageWithoutAnError() {
    disputes = fakeDisputes(open.copy(escalatesAt = now))
    val vm = viewModel()

    propose(vm, 50)

    val state = vm.uiState.value
    assertEquals(DisputeStage.LLM_PROPOSAL, state.stage)
    assertNull(state.actionError)
    assertEquals(EscalationNotice.AUTOMATIC, state.escalationNotice)
  }

  @Test
  fun actionsDoNothingOffline() {
    connectivity.setOnline(false)
    val vm = viewModel()

    propose(vm, 50)
    vm.accept()
    confirmEscalate(vm)

    assertEquals(open, disputes.disputes.single())
  }

  @Test
  fun noSecondActionWhileOneIsSending() {
    val gate = CompletableDeferred<Unit>()
    disputes.gate = gate
    val vm = viewModel()

    confirmEscalate(vm)
    assertTrue(vm.uiState.value.isSending)
    confirmEscalate(vm)
    gate.complete(Unit)

    assertFalse(vm.uiState.value.isSending)
    assertEquals(DisputeStage.LLM_PROPOSAL, vm.uiState.value.stage)
  }

  @Test
  fun aFailedProposalKeepsTheDraftToSendAgain() {
    val vm = viewModel()
    disputes.failure = IOException("offline")

    propose(vm, 50)

    assertEquals(DisputeActionError.PROPOSE, vm.uiState.value.actionError)
    assertEquals(50, vm.uiState.value.draftLenderPercent)
  }

  @Test
  fun cancellingAfterAFailedProposalClearsItsError() {
    val vm = viewModel()
    disputes.failure = IOException("offline")
    propose(vm, 50)

    vm.cancelEditing()

    assertFalse(vm.uiState.value.isEditing)
    assertNull(vm.uiState.value.actionError)
  }

  @Test
  fun cancellingWhileTheProposalIsSentKeepsTheEditorToShowItsError() {
    val gate = CompletableDeferred<Unit>()
    val vm = viewModel()
    disputes.gate = gate
    disputes.failure = IOException("offline")
    propose(vm, 50)

    vm.cancelEditing()
    assertTrue(vm.uiState.value.isEditing)
    gate.complete(Unit)

    assertEquals(DisputeActionError.PROPOSE, vm.uiState.value.actionError)
    assertEquals(50, vm.uiState.value.draftLenderPercent)
  }

  @Test
  fun aNewStageOrAnAgreementClearsTheErrorOfAnActionThatNoLongerApplies() {
    val vm = viewModel()
    disputes.failure = IOException("offline")
    confirmEscalate(vm)
    disputes.failure = null

    disputes.put(open.copy(stage = DisputeStage.LLM_PROPOSAL, escalatedBy = "lender"))
    assertNull(vm.uiState.value.actionError)

    disputes.put(open)
    disputes.failure = IOException("offline")
    vm.accept()
    disputes.failure = null
    disputes.put(open.copy(agreedAt = now))
    assertNull(vm.uiState.value.actionError)
  }

  // ---------- what the other person did ----------

  @Test
  fun theirNewOfferIsToldUntilMyNextAction() {
    val vm = viewModel()
    assertFalse(vm.uiState.value.offerUpdated)

    disputes.put(open.copy(proposals = listOf(mine, lenderProposal, Proposal("lender", 80, now))))
    assertTrue(vm.uiState.value.showsOfferUpdated)

    vm.startEditing()
    assertFalse(vm.uiState.value.offerUpdated)
  }

  @Test
  fun theirNewOfferIsNoLongerToldOnceISendSomething() {
    val vm = viewModel()
    vm.startEditing()
    disputes.put(open.copy(proposals = listOf(mine, lenderProposal, Proposal("lender", 80, now))))
    assertTrue(vm.uiState.value.offerUpdated)

    vm.setDraft(55)
    vm.sendDraft()

    assertFalse(vm.uiState.value.offerUpdated)
  }

  @Test
  fun theirNewOfferIsNoLongerToldOnceTheDisputeLeavesDirectSettlement() {
    val vm = viewModel()
    val updated = open.copy(proposals = listOf(mine, lenderProposal, Proposal("lender", 80, now)))
    disputes.put(updated)
    assertTrue(vm.uiState.value.offerUpdated)

    disputes.put(updated.copy(stage = DisputeStage.LLM_PROPOSAL))

    assertFalse(vm.uiState.value.offerUpdated)
  }

  @Test
  fun myOwnNewOfferIsNotTold() {
    val vm = viewModel()

    propose(vm, 50)

    assertFalse(vm.uiState.value.offerUpdated)
  }

  @Test
  fun aFailedAcceptHidesTheNewOfferItFailedOn() {
    val vm = viewModel()
    disputes.gate = CompletableDeferred()
    vm.accept()
    disputes.put(open.copy(proposals = listOf(mine, lenderProposal, Proposal("lender", 90, now))))
    disputes.gate?.complete(Unit)

    assertTrue(vm.uiState.value.offerUpdated)
    assertFalse(vm.uiState.value.showsOfferUpdated)
  }

  @Test
  fun theirAcceptanceOfMyProposalIsTold() {
    disputes = fakeDisputes(open.copy(proposals = listOf(lenderProposal, mine)))
    val vm = viewModel()

    asLender { accept("pump", 40) }

    assertTrue(vm.uiState.value.acceptedByOther)
  }

  @Test
  fun myOwnAcceptanceIsNotTold() {
    val vm = viewModel()

    vm.accept()

    assertTrue(vm.uiState.value.isSettled)
    assertFalse(vm.uiState.value.acceptedByOther)
  }

  @Test
  fun anEscalationTellsWhetherTheOtherPersonOrNobodyDidIt() {
    val vm = viewModel()

    disputes.put(open.copy(stage = DisputeStage.LLM_PROPOSAL, escalatedBy = "lender"))
    assertEquals(EscalationNotice.BY_OTHER, vm.uiState.value.escalationNotice)

    disputes.put(open.copy(stage = DisputeStage.ADMIN_REVIEW))
    assertEquals(EscalationNotice.AUTOMATIC, vm.uiState.value.escalationNotice)
  }

  @Test
  fun myOwnEscalationAndADisputeAlreadySettledAreNotTold() {
    disputes = fakeDisputes(open.copy(agreedAt = now))
    assertFalse(viewModel().uiState.value.acceptedByOther)

    disputes = fakeDisputes(open)
    val vm = viewModel()
    confirmEscalate(vm)

    assertNull(vm.uiState.value.escalationNotice)
  }

  // ---------- LLM proposal ----------

  private val ready =
      LlmProposal(
          LlmProposalStatus.READY,
          attempt = 1,
          lenderPercent = 55,
          reasoning = "A new scratch on the frame.",
      )

  /** The dispute after I escalated it, with [llm] as its LLM proposal. */
  private fun atLlm(llm: LlmProposal?) =
      open.copy(stage = DisputeStage.LLM_PROPOSAL, escalatedBy = "me", llmProposal = llm)

  /** Asks [vm] to reject the LLM proposal and confirms it, as the user does on the screen. */
  private fun confirmReject(vm: DisputeViewModel) {
    vm.askReject()
    vm.reject()
  }

  @Test
  fun whileTheLlmPreparesItsProposalNothingCanBeAnswered() {
    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.PENDING, attempt = 1)))

    val state = viewModel().uiState.value

    assertEquals(LlmProposalRow(LlmProposalStatus.PENDING, attempt = 1), state.llmProposal)
    assertNull(state.llmLenderGets)
    assertNull(state.llmBorrowerGets)
    assertFalse(state.canAcceptLlm)
    assertFalse(state.canRejectLlm)
    assertFalse(state.canRetryLlm)
  }

  @Test
  fun aReadyProposalShowsTheSplitTheReasoningAndWhatEachPartyGets() {
    disputes = fakeDisputes(atLlm(ready))

    val state = viewModel().uiState.value

    val row = state.llmProposal
    assertEquals(55, row?.lenderPercent)
    assertEquals(45, row?.borrowerPercent)
    assertEquals("A new scratch on the frame.", row?.reasoning)
    // 45% of 60 PP is 27 PP for the borrower; the lender gets the rest.
    assertEquals(33, state.llmLenderGets)
    assertEquals(27, state.llmBorrowerGets)
    assertTrue(state.canAcceptLlm)
    assertTrue(state.canRejectLlm)
    assertFalse(state.canRetryLlm)
  }

  @Test
  fun aReadyProposalWithoutASplitCanOnlyBeRejected() {
    disputes = fakeDisputes(atLlm(ready.copy(lenderPercent = null)))

    val state = viewModel().uiState.value

    assertEquals(false, state.llmProposal?.hasSplit)
    assertFalse(state.canAcceptLlm)
    assertTrue(state.canRejectLlm)
    assertFalse(state.canRetryLlm)
  }

  @Test
  fun theLlmProposalIsShownOnlyAtItsStage() {
    assertNull(viewModel().uiState.value.llmProposal)
  }

  @Test
  fun acceptingTheLlmProposalWaitsForTheOtherPerson() {
    disputes = fakeDisputes(atLlm(ready))
    val vm = viewModel()

    vm.acceptLlm()

    val state = vm.uiState.value
    assertEquals(true, state.llmProposal?.acceptedByMe)
    assertEquals(false, state.llmProposal?.acceptedByOther)
    assertFalse(state.isSettled)
    assertFalse(state.canAcceptLlm)
    // Rejecting stays open until both accepted.
    assertTrue(state.canRejectLlm)
  }

  @Test
  fun theOtherPersonsAcceptanceIsShown() {
    disputes = fakeDisputes(atLlm(ready))
    val vm = viewModel()

    asLender { acceptLlmProposal("pump", 1) }

    val state = vm.uiState.value
    assertEquals(true, state.llmProposal?.acceptedByOther)
    assertEquals(false, state.llmProposal?.acceptedByMe)
    assertTrue(state.canAcceptLlm)
  }

  @Test
  fun acceptingAfterTheOtherPersonSettlesTheDispute() {
    disputes = fakeDisputes(atLlm(ready.copy(acceptedBy = setOf("lender"))))
    val vm = viewModel()

    vm.acceptLlm()

    val state = vm.uiState.value
    assertTrue(state.isSettled)
    assertFalse(state.canAcceptLlm)
    assertFalse(state.canRejectLlm)
    // "Accepted your proposal" is about direct settlement only.
    assertFalse(state.acceptedByOther)
  }

  @Test
  fun acceptOfAnLlmProposalThatChangedAcceptsNothingAndSaysSo() {
    disputes = fakeDisputes(atLlm(ready))
    val vm = viewModel()
    // A new attempt reaches the server before the screen.
    disputes.gate = CompletableDeferred()
    vm.acceptLlm()
    disputes.put(atLlm(ready.copy(attempt = 2, lenderPercent = 80)))
    disputes.gate?.complete(Unit)

    assertEquals(DisputeActionError.LLM_PROPOSAL_CHANGED, vm.uiState.value.actionError)
    assertEquals(emptySet<String>(), disputes.disputes.single().llmProposal?.acceptedBy)

    // "Check the new one" is about the new proposal, so it stays when that one changes.
    disputes.put(atLlm(ready.copy(attempt = 3, lenderPercent = 60)))
    assertEquals(DisputeActionError.LLM_PROPOSAL_CHANGED, vm.uiState.value.actionError)
  }

  @Test
  fun rejectingAsksForAConfirmationThenSendsTheDisputeToAdminReview() {
    disputes = fakeDisputes(atLlm(ready))
    val vm = viewModel()

    vm.askReject()
    assertTrue(vm.uiState.value.isConfirmingReject)
    vm.dismissReject()
    assertFalse(vm.uiState.value.isConfirmingReject)
    assertEquals(DisputeStage.LLM_PROPOSAL, vm.uiState.value.stage)

    confirmReject(vm)

    val state = vm.uiState.value
    assertEquals(DisputeStage.ADMIN_REVIEW, state.stage)
    assertNull(state.llmProposal)
    assertNull(state.escalationNotice)
    assertFalse(state.isConfirmingReject)
  }

  @Test
  fun aRejectConfirmationLeftOpenAfterTheDisputeMovedOnRejectsNothing() {
    disputes = fakeDisputes(atLlm(ready))
    val vm = viewModel()
    vm.askReject()

    asLender { rejectLlmProposal("pump") }
    vm.reject()

    val state = vm.uiState.value
    assertFalse(state.isConfirmingReject)
    assertEquals(DisputeStage.ADMIN_REVIEW, state.stage)
    assertEquals(EscalationNotice.BY_OTHER, state.escalationNotice)
    assertEquals("lender", disputes.disputes.single().escalatedBy)
  }

  @Test
  fun aRejectConfirmationLeftOpenAfterANewAttemptRejectsNothing() {
    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1)))
    val vm = viewModel()
    vm.askReject()

    // The other person tries again, and the new proposal is ready before the user confirms.
    asLender { retryLlmProposal("pump") }
    assertFalse(vm.uiState.value.isConfirmingReject)
    disputes.put(atLlm(ready.copy(attempt = 2)))
    vm.reject()

    val state = vm.uiState.value
    assertFalse(state.isConfirmingReject)
    assertEquals(DisputeStage.LLM_PROPOSAL, state.stage)
    assertEquals(2, state.llmProposal?.attempt)
    assertNull(state.actionError)
    assertEquals(DisputeStage.LLM_PROPOSAL, disputes.disputes.single().stage)
  }

  @Test
  fun rejectOfAnLlmProposalThatChangedRejectsNothingAndSaysSo() {
    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1)))
    val vm = viewModel()
    // The other person's retry reaches the server before the screen.
    disputes.gate = CompletableDeferred()
    confirmReject(vm)
    disputes.put(atLlm(LlmProposal(LlmProposalStatus.PENDING, attempt = 2)))
    disputes.gate?.complete(Unit)

    val state = vm.uiState.value
    assertEquals(DisputeActionError.LLM_PROPOSAL_CHANGED, state.actionError)
    assertEquals(DisputeStage.LLM_PROPOSAL, state.stage)
  }

  @Test
  fun aFailedProposalCanBeTriedAgainOrRejected() {
    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1)))
    val vm = viewModel()
    assertTrue(vm.uiState.value.canRetryLlm)
    assertTrue(vm.uiState.value.canRejectLlm)
    assertFalse(vm.uiState.value.canAcceptLlm)

    vm.retryLlm()

    val state = vm.uiState.value
    assertEquals(LlmProposalRow(LlmProposalStatus.PENDING, attempt = 2), state.llmProposal)
    assertNull(state.actionError)
  }

  @Test
  fun aFailedProposalWithNoAttemptLeftCanOnlyBeRejected() {
    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 3)))
    val vm = viewModel()

    vm.retryLlm()

    val state = vm.uiState.value
    assertFalse(state.canRetryLlm)
    assertTrue(state.canRejectLlm)
    assertEquals(3, disputes.disputes.single().llmProposal?.attempt)
  }

  @Test
  fun aMalformedProposalCanOnlyBeRejected() {
    disputes =
        fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1, isMalformed = true)))

    val state = viewModel().uiState.value

    assertEquals(false, state.llmProposal?.canRetry)
    assertFalse(state.canRetryLlm)
    assertFalse(state.canAcceptLlm)
    assertTrue(state.canRejectLlm)
  }

  @Test
  fun aRetrySentAsAnotherAttemptStartsShowsThatAttemptWithoutAnError() {
    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1)))
    val vm = viewModel()
    disputes.gate = CompletableDeferred()

    vm.retryLlm()
    disputes.put(atLlm(LlmProposal(LlmProposalStatus.PENDING, attempt = 2)))
    disputes.gate?.complete(Unit)

    val state = vm.uiState.value
    assertNull(state.actionError)
    assertEquals(2, state.llmProposal?.attempt)
    assertEquals(2, disputes.disputes.single().llmProposal?.attempt)
  }

  @Test
  fun failedLlmActionsNameTheirAction() {
    disputes = fakeDisputes(atLlm(ready))
    val vm = viewModel()
    disputes.failure = IOException("offline")

    vm.acceptLlm()
    assertEquals(DisputeActionError.LLM_ACCEPT, vm.uiState.value.actionError)

    confirmReject(vm)
    assertEquals(DisputeActionError.LLM_REJECT, vm.uiState.value.actionError)

    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1)))
    val failed = viewModel()
    disputes.failure = IOException("offline")

    failed.retryLlm()
    assertEquals(DisputeActionError.LLM_RETRY, failed.uiState.value.actionError)
  }

  @Test
  fun aNewAttemptClearsTheErrorOfAnLlmActionThatNoLongerApplies() {
    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1)))
    val vm = viewModel()
    disputes.failure = IOException("offline")
    vm.retryLlm()
    disputes.failure = null

    disputes.put(atLlm(LlmProposal(LlmProposalStatus.PENDING, attempt = 2)))

    assertNull(vm.uiState.value.actionError)
  }

  @Test
  fun llmActionsDoNothingOffline() {
    connectivity.setOnline(false)
    disputes = fakeDisputes(atLlm(ready))
    val vm = viewModel()

    vm.acceptLlm()
    confirmReject(vm)

    val state = vm.uiState.value
    assertFalse(state.canAcceptLlm)
    assertFalse(state.canRejectLlm)
    assertFalse(state.isConfirmingReject)
    assertEquals(atLlm(ready), disputes.disputes.single())

    disputes = fakeDisputes(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 1)))
    val failed = viewModel()
    failed.retryLlm()

    assertFalse(failed.uiState.value.canRetryLlm)
    assertEquals(1, disputes.disputes.single().llmProposal?.attempt)
  }

  // ---------- admin review ----------

  private fun atAdminReview(
      agreedAt: Instant? = null,
      adminDecision: AdminDecision? = null,
  ) =
      open.copy(
          stage = DisputeStage.ADMIN_REVIEW,
          escalatedBy = "lender",
          agreedAt = agreedAt,
          adminDecision = adminDecision,
      )

  @Test
  fun waitingAdminReviewExposesStageWithoutDecision() {
    disputes = fakeDisputes(atAdminReview())

    val state = viewModel().uiState.value

    assertEquals(DisputeStage.ADMIN_REVIEW, state.stage)
    assertFalse(state.isSettled)
    assertNull(state.adminDecisionLenderPercent)
    assertNull(state.adminLenderGets)
    assertNull(state.adminBorrowerGets)
  }

  @Test
  fun adminDecisionExposesSplitAndSharesWhenSettled() {
    disputes = fakeDisputes(atAdminReview())
    val vm = viewModel()

    // Apply an admin decision as an admin (different from both parties).
    disputes.put(
        atAdminReview(
            agreedAt = now,
            adminDecision = AdminDecision("admin", 55, now),
        )
    )

    val state = vm.uiState.value
    assertEquals(DisputeStage.ADMIN_REVIEW, state.stage)
    assertTrue(state.isSettled)
    assertEquals(55, state.adminDecisionLenderPercent)
    assertEquals(45, state.adminDecisionBorrowerPercent)
    assertEquals(33, state.adminLenderGets)
    assertEquals(27, state.adminBorrowerGets)
  }

  @Test
  fun settledAdminReviewWithoutStoredDecisionLeavesSplitNull() {
    disputes = fakeDisputes(atAdminReview(agreedAt = now, adminDecision = null))

    val state = viewModel().uiState.value

    assertEquals(DisputeStage.ADMIN_REVIEW, state.stage)
    assertTrue(state.isSettled)
    assertNull(state.adminDecisionLenderPercent)
    assertNull(state.adminLenderGets)
    assertNull(state.adminBorrowerGets)
  }

  @Test
  fun unsettledAdminReviewIgnoresStoredAdminDecision() {
    disputes =
        fakeDisputes(
            atAdminReview(
                agreedAt = null,
                adminDecision = AdminDecision("admin", 55, now),
            )
        )

    val state = viewModel().uiState.value

    assertFalse(state.isSettled)
    assertNull(state.adminDecisionLenderPercent)
  }

  // ---------- evidence photos ----------

  private fun photo(id: String, takenBy: String, phase: HandoverPhase, minutes: Long = 0) =
      FakeHandoverRepository.StoredPhoto(
          "pump",
          HandoverPhoto(
              id,
              takenBy,
              phase,
              now.plusSeconds(minutes * 60),
              "https://photos.test/$id",
          ),
      )

  @Test
  fun eachPhotoIsTheLendersOrTheBorrowersByWhoTookIt() {
    handovers.photos =
        listOf(
            photo("a", "lender", HandoverPhase.PICKUP),
            photo("b", "me", HandoverPhase.RETURN, 5),
        )

    val evidence = viewModel().uiState.value.evidence

    assertEquals(
        listOf(
            ConditionPhoto(HandoverPhase.PICKUP, PhotoRole.LENDER, "https://photos.test/a", now),
            ConditionPhoto(
                HandoverPhase.RETURN,
                PhotoRole.BORROWER,
                "https://photos.test/b",
                now.plusSeconds(300),
            ),
        ),
        evidence.photos,
    )
    assertFalse(evidence.isLoading)
  }

  @Test
  fun aPhotoTakenByAnyoneElseIsLeftOut() {
    handovers.photos =
        listOf(photo("a", "lender", HandoverPhase.PICKUP), photo("b", "eve", HandoverPhase.PICKUP))

    assertEquals(
        listOf(PhotoRole.LENDER),
        viewModel().uiState.value.evidence.photos.map { it.role },
    )
  }

  @Test
  fun anEmptyListShowsFourEmptyGroups() {
    val evidence = viewModel().uiState.value.evidence

    assertEquals(EvidenceState(isLoading = false), evidence)
  }

  /** Moves the test dispatcher on by [millis], for the waits of the evidence. */
  private fun waitFor(millis: Long) {
    dispatcher.scheduler.advanceTimeBy(millis)
    dispatcher.scheduler.runCurrent()
  }

  @Test
  fun cachedPhotosOnlineShowTheNoteAfterASecond() {
    handovers.rentalPhotosFromServer = false
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    val vm = viewModel()

    waitFor(999)
    assertFalse(vm.uiState.value.evidence.mayBeIncomplete)
    waitFor(1)
    assertTrue(vm.uiState.value.evidence.mayBeIncomplete)
  }

  @Test
  fun theServersListShowsNoNote() {
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    val vm = viewModel()

    waitFor(1_000)

    assertFalse(vm.uiState.value.evidence.mayBeIncomplete)
  }

  @Test
  fun theNoteStaysBackOnlineUntilTheServerConfirmsThePhotos() {
    connectivity.setOnline(false)
    handovers.rentalPhotosFromServer = false
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    val vm = viewModel()

    connectivity.setOnline(true)
    assertTrue(vm.uiState.value.evidence.mayBeIncomplete)
    handovers.rentalPhotosFromServer = true

    assertFalse(vm.uiState.value.evidence.mayBeIncomplete)
  }

  @Test
  fun noListAfterTenSecondsOnlineShowsTheErrorUntilOneArrives() {
    // An empty copy on the phone is not given until the server answers.
    handovers.rentalPhotosFromServer = false
    val vm = viewModel()

    waitFor(UNREACHABLE_AFTER_MS - 1)
    assertEquals(EvidenceState(), vm.uiState.value.evidence)
    waitFor(1)
    assertEquals(EvidenceState(isLoading = false, loadFailed = true), vm.uiState.value.evidence)

    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    handovers.rentalPhotosFromServer = true
    assertFalse(vm.uiState.value.evidence.loadFailed)
    assertEquals(1, vm.uiState.value.evidence.photos.size)
  }

  @Test
  fun theTenSecondsStartAgainOnceBackOnline() {
    handovers.rentalPhotosFromServer = false
    val vm = viewModel()

    waitFor(UNREACHABLE_AFTER_MS - 1)
    connectivity.setOnline(false)
    connectivity.setOnline(true)
    waitFor(UNREACHABLE_AFTER_MS - 1)

    assertEquals(EvidenceState(), vm.uiState.value.evidence)
  }

  @Test
  fun photosAreNotReadOutsideDirectSettlement() {
    disputes = fakeDisputes(atLlm(ready))
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))

    assertEquals(EvidenceState(), viewModel().uiState.value.evidence)
  }

  @Test
  fun photosStopBeingReadOnceTheDisputeLeavesDirectSettlement() {
    val vm = viewModel()

    disputes.put(atLlm(null))
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))

    assertEquals(EvidenceState(isLoading = false), vm.uiState.value.evidence)
  }

  @Test
  fun aFailedLoadShowsTheErrorAndRetryEvidenceLoadsAgain() {
    handovers.failure = IOException("refused")
    val vm = viewModel()
    assertEquals(EvidenceState(isLoading = false, loadFailed = true), vm.uiState.value.evidence)

    handovers.failure = null
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    vm.retryEvidence()

    assertFalse(vm.uiState.value.evidence.loadFailed)
    assertEquals(1, vm.uiState.value.evidence.photos.size)
  }

  @Test
  fun retryingTheDisputeDoesNotLoadThePhotosAgain() {
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    val vm = viewModel()

    // Read again, the photos would now fail.
    handovers.failure = IOException("refused")
    vm.retry()

    assertEquals(1, vm.uiState.value.evidence.photos.size)
    assertFalse(vm.uiState.value.evidence.loadFailed)
  }

  @Test
  fun offlineShowsTheCachedPhotosWithTheNote() {
    connectivity.setOnline(false)
    handovers.rentalPhotosFromServer = false
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))

    val evidence = viewModel().uiState.value.evidence

    assertEquals(1, evidence.photos.size)
    assertTrue(evidence.mayBeIncomplete)
    assertFalse(evidence.unavailableOffline)
    assertFalse(evidence.isLoading)
  }

  @Test
  fun offlineWithNothingCachedSaysUnavailable() {
    connectivity.setOnline(false)
    handovers.rentalPhotosFromServer = false

    assertTrue(viewModel().uiState.value.evidence.unavailableOffline)
  }

  @Test
  fun goingOfflineWhileThePhotosLoadSaysUnavailable() {
    handovers.rentalPhotosFromServer = false
    val vm = viewModel()

    connectivity.setOnline(false)

    assertTrue(vm.uiState.value.evidence.unavailableOffline)
  }

  @Test
  fun goingOfflineKeepsTheLoadedPhotos() {
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    val vm = viewModel()

    connectivity.setOnline(false)

    assertEquals(1, vm.uiState.value.evidence.photos.size)
    assertFalse(vm.uiState.value.evidence.unavailableOffline)
  }

  @Test
  fun comingBackOnlineLoadsThePhotos() {
    connectivity.setOnline(false)
    handovers.rentalPhotosFromServer = false
    val vm = viewModel()

    connectivity.setOnline(true)
    // The spinner until the server answers.
    assertEquals(EvidenceState(), vm.uiState.value.evidence)
    handovers.photos = listOf(photo("a", "lender", HandoverPhase.PICKUP))
    handovers.rentalPhotosFromServer = true

    assertEquals(1, vm.uiState.value.evidence.photos.size)
  }

  @Test
  fun withoutTheRentalThePhotosAreNeitherLoadedNorMarkedOffline() {
    rentals.failure = IOException("offline")
    val vm = viewModel()

    vm.retryEvidence()
    connectivity.setOnline(false)

    assertEquals(EvidenceState(), vm.uiState.value.evidence)
  }

  // ---------- factory ----------

  @Test
  fun factoryCreatesTheViewModel() {
    val vm =
        DisputeViewModel.Factory("pump", disputes, rentals, handovers, auth, connectivity)
            .create(DisputeViewModel::class.java)

    assertEquals("Bike pump", vm.uiState.value.itemTitle)
  }

  @Test(expected = IllegalArgumentException::class)
  fun factoryRejectsOtherViewModels() {
    DisputeViewModel.Factory("pump", disputes, rentals, handovers, auth, connectivity)
        .create(OtherViewModel::class.java)
  }

  private class OtherViewModel : ViewModel()
}
