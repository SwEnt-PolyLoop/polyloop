// Made with Claude.

package com.swent.polyloop.ui.admin

import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.AdminDecisionSent
import com.swent.polyloop.model.dispute.AdminReview
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class AdminReviewViewModelTest {

  private val now = Instant.parse("2026-12-10T10:00:00Z")
  private val tent = AdminReview("tent", "Camping tent", 33, emptyList())
  private val pump = AdminReview("pump", "Bike pump", 20, emptyList())

  private fun waiting(rentalId: String) =
      Dispute(rentalId, DisputeStage.ADMIN_REVIEW, emptyList(), escalatesAt = null)

  private val connectivity = FakeConnectivityRepository()
  private val disputes =
      FakeDisputeRepository(
          listOf(waiting("tent"), waiting("pump")),
          currentUid = { "admin" },
          clock = { now },
          adminReviews = listOf(tent, pump),
      )

  private fun viewModel() = AdminReviewViewModel(disputes, connectivity)

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun loadsTheQueueWhenCreated() {
    val state = viewModel().uiState.value

    assertEquals(listOf(tent, pump), state.reviews)
    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertNull(state.selected)
  }

  @Test
  fun isLoadingWhileTheQueueIsRead() {
    disputes.gate = CompletableDeferred()
    val viewModel = viewModel()
    assertTrue(viewModel.uiState.value.isLoading)

    disputes.gate?.complete(Unit)

    assertFalse(viewModel.uiState.value.isLoading)
    assertEquals(listOf(tent, pump), viewModel.uiState.value.reviews)
  }

  @Test
  fun aQueueThatCannotBeReadFailsAndRetryReadsItAgain() {
    disputes.failure = IOException("offline")
    val viewModel = viewModel()
    assertTrue(viewModel.uiState.value.loadFailed)
    assertEquals(emptyList<AdminReview>(), viewModel.uiState.value.reviews)

    disputes.failure = null
    viewModel.retry()

    assertFalse(viewModel.uiState.value.loadFailed)
    assertEquals(listOf(tent, pump), viewModel.uiState.value.reviews)
  }

  @Test
  fun openingADisputeShowsItWithNoSplitAndCannotApplyYet() {
    val viewModel = viewModel()

    viewModel.open("pump")

    val state = viewModel.uiState.value
    assertEquals(pump, state.selected)
    assertNull(state.lenderPercent)
    assertNull(state.lenderGets)
    assertFalse(state.canApply)
  }

  @Test
  fun openingAnUnknownDisputeChangesNothing() {
    val viewModel = viewModel()

    viewModel.open("gone")

    assertNull(viewModel.uiState.value.selected)
  }

  @Test
  fun settingASplitGivesBothSharesWithTheBorrowersRoundedDown() {
    val viewModel = viewModel()
    viewModel.open("tent")

    viewModel.setLenderPercent(50)

    // 50% of 33 PP: 16 PP to the borrower (rounded down), 17 PP to the lender.
    assertEquals(17, viewModel.uiState.value.lenderGets)
    assertEquals(16, viewModel.uiState.value.borrowerGets)
    assertTrue(viewModel.uiState.value.canApply)
  }

  @Test
  fun aSplitOutsideZeroToOneHundredIsKeptInside() {
    val viewModel = viewModel()
    viewModel.open("tent")

    viewModel.setLenderPercent(140)
    assertEquals(100, viewModel.uiState.value.lenderPercent)
    viewModel.setLenderPercent(-5)
    assertEquals(0, viewModel.uiState.value.lenderPercent)
  }

  @Test
  fun applyingAsksFirstAndCancellingSendsNothing() {
    val viewModel = viewModel()
    viewModel.open("tent")
    viewModel.setLenderPercent(50)

    viewModel.askToApply()
    assertTrue(viewModel.uiState.value.isConfirming)
    viewModel.cancelApply()

    assertFalse(viewModel.uiState.value.isConfirming)
    assertTrue(disputes.adminDecisions.isEmpty())
  }

  @Test
  fun askingToApplyWithoutASplitShowsNoConfirmation() {
    val viewModel = viewModel()
    viewModel.open("tent")

    viewModel.askToApply()

    assertFalse(viewModel.uiState.value.isConfirming)
  }

  @Test
  fun aConfirmedSplitIsAppliedThenTheQueueOpensWithoutIt() {
    val viewModel = viewModel()
    viewModel.open("tent")
    viewModel.setLenderPercent(50)
    viewModel.askToApply()

    viewModel.confirmApply()

    assertEquals(mapOf("tent" to AdminDecisionSent("admin", 50)), disputes.adminDecisions)
    val state = viewModel.uiState.value
    assertNull(state.selected)
    assertNull(state.applyError)
    assertEquals(listOf(pump), state.reviews)
  }

  @Test
  fun aDecidedDisputeLeavesTheQueueEvenWhenTheReloadFails() {
    val viewModel = viewModel()
    viewModel.open("tent")
    viewModel.setLenderPercent(50)
    viewModel.askToApply()
    disputes.adminReviewsFailure = IOException("offline")

    viewModel.confirmApply()

    assertEquals(mapOf("tent" to AdminDecisionSent("admin", 50)), disputes.adminDecisions)
    val state = viewModel.uiState.value
    assertNull(state.selected)
    assertNull(state.applyError)
    assertEquals(listOf(pump), state.reviews)
    assertTrue(state.loadFailed)
    assertFalse(state.isLoading)
  }

  @Test
  fun aNewerLoadCancelsAnEarlierOneInFlight() {
    val firstGate = CompletableDeferred<Unit>()
    disputes.gate = firstGate
    val viewModel = viewModel()
    assertTrue(viewModel.uiState.value.isLoading)

    disputes.gate = null
    disputes.adminReviews = listOf(pump)
    viewModel.retry()
    assertEquals(listOf(pump), viewModel.uiState.value.reviews)

    // Completing the cancelled first load must not overwrite the newer result.
    disputes.adminReviews = listOf(tent, pump)
    firstGate.complete(Unit)
    assertEquals(listOf(pump), viewModel.uiState.value.reviews)
  }

  @Test
  fun whileApplyingNothingElseCanBeSentAndTheDetailStays() {
    val viewModel = viewModel()
    viewModel.open("tent")
    viewModel.setLenderPercent(50)
    viewModel.askToApply()
    disputes.gate = CompletableDeferred()

    viewModel.confirmApply()
    viewModel.close()

    val state = viewModel.uiState.value
    assertTrue(state.isApplying)
    assertFalse(state.canApply)
    assertEquals(tent, state.selected)
    disputes.gate?.complete(Unit)
    assertNull(viewModel.uiState.value.selected)
  }

  @Test
  fun aDisputeAnotherAdminDecidedSaysSoAndReadsTheQueueAgain() {
    val viewModel = viewModel()
    viewModel.open("tent")
    disputes.put(waiting("tent").copy(agreedAt = now))
    viewModel.setLenderPercent(50)
    viewModel.askToApply()

    viewModel.confirmApply()

    val state = viewModel.uiState.value
    assertEquals(ApplyError.ALREADY_DECIDED, state.applyError)
    assertEquals(tent, state.selected)
    assertFalse(state.canApply)
    assertEquals(listOf(pump), state.reviews)
  }

  @Test
  fun aDecisionThatFailsKeepsTheSplitToSendAgain() {
    val viewModel = viewModel()
    viewModel.open("tent")
    viewModel.setLenderPercent(70)
    viewModel.askToApply()
    disputes.failure = IOException("offline")

    viewModel.confirmApply()

    val state = viewModel.uiState.value
    assertEquals(ApplyError.FAILED, state.applyError)
    assertEquals(70, state.lenderPercent)
    assertTrue(state.canApply)
    disputes.failure = null
    viewModel.askToApply()
    viewModel.confirmApply()
    assertEquals(mapOf("tent" to AdminDecisionSent("admin", 70)), disputes.adminDecisions)
  }

  @Test
  fun closingGoesBackToTheQueueAndForgetsTheSplit() {
    val viewModel = viewModel()
    viewModel.open("tent")
    viewModel.setLenderPercent(50)

    viewModel.close()

    assertNull(viewModel.uiState.value.selected)
    assertNull(viewModel.uiState.value.lenderPercent)
  }

  @Test
  fun offlineNothingCanBeAppliedAndAConfirmationIsNotSent() {
    val viewModel = viewModel()
    viewModel.open("tent")
    viewModel.setLenderPercent(50)
    viewModel.askToApply()

    connectivity.setOnline(false)
    viewModel.confirmApply()

    assertFalse(viewModel.uiState.value.isOnline)
    assertFalse(viewModel.uiState.value.canApply)
    assertTrue(disputes.adminDecisions.isEmpty())
  }

  @Test
  fun theFactoryCreatesTheViewModel() {
    val factory = AdminReviewViewModel.Factory(disputes, connectivity)

    val created = factory.create(AdminReviewViewModel::class.java)

    assertEquals(listOf(tent, pump), created.uiState.value.reviews)
  }
}
