// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.Review
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.closed
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.closedAt
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.newViewModel
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.profiles
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.rentalsWith
import com.swent.polyloop.ui.rentaldetail.ClosedRentalFixtures.returned
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The review prompt of Rental detail: shown on a closed or lost rental the user has not rated yet,
 * read only for a closed or lost rental, and sent, closed with "Later" or opened again with "Rate
 * [name]". The rental and the people are in [ClosedRentalFixtures].
 */
class RentalDetailViewModelReviewTest {

  @get:Rule val mainDispatcher = MainDispatcherRule()

  /** The rental of [ClosedRentalFixtures] while its item is late: never returned. */
  private val overdue = returned.copy(status = RentalStatus.OVERDUE, returnedAt = null)

  /** The same rental once the late-fee job marked its item lost. */
  private val lost = overdue.copy(status = RentalStatus.LOST)

  /** The borrower's review of the owner for [rentalId]. */
  private fun borrowersReview(rentalId: String = "r1") =
      Review(
          rentalId = rentalId,
          authorId = "borrower",
          authorName = "Loca Meier",
          stars = 4,
          itemTitle = "Ski helmet",
          createdAt = closedAt,
      )

  /** The lender's review of the borrower for the rental `r1`. */
  private val lendersReview =
      Review(
          rentalId = "r1",
          authorId = "owner",
          authorName = "Mara Rossi",
          stars = 5,
          itemTitle = "Ski helmet",
          createdAt = closedAt,
      )

  /**
   * Delegates to [fake] and counts the calls to [getReview]. An answer queued in [reviewAnswers] is
   * awaited instead of the fake's, one per call, to hold a read back. When [submitGate] is set,
   * [submitReview] waits for it before the fake answers.
   */
  private class ControlledProfileRepository(private val fake: FakeProfileRepository) :
      ProfileRepository by fake {
    var getReviewCalls = 0
    val reviewAnswers = ArrayDeque<CompletableDeferred<Result<Review?>>>()
    var submitGate: CompletableDeferred<Unit>? = null

    override suspend fun getReview(revieweeId: String, rentalId: String): Result<Review?> {
      getReviewCalls++
      return reviewAnswers.removeFirstOrNull()?.await() ?: fake.getReview(revieweeId, rentalId)
    }

    override suspend fun submitReview(rentalId: String, stars: Int): Result<Unit> {
      submitGate?.await()
      return fake.submitReview(rentalId, stars)
    }
  }

  private lateinit var rentals: FakeRentalRepository
  private lateinit var fakeProfiles: FakeProfileRepository
  private lateinit var profileRepository: ControlledProfileRepository
  private val connectivity = FakeConnectivityRepository()

  @Before
  fun setUp() {
    fakeProfiles = FakeProfileRepository(profiles)
    profileRepository = ControlledProfileRepository(fakeProfiles)
  }

  /** The ViewModel for [rental] as [uid]. */
  private fun viewModel(rental: Rental = closed, uid: String = "borrower"): RentalDetailViewModel {
    rentals = rentalsWith(rental)
    return newViewModel(
        rentals,
        rental.id,
        uid,
        mainDispatcher.dispatcher,
        profileRepository = profileRepository,
        connectivity = connectivity,
    )
  }

  /** The ViewModel of [closed] for the borrower, with its prompt open and [stars] chosen. */
  private fun promptedWith(stars: Int): RentalDetailViewModel {
    val vm = viewModel()
    vm.selectReviewStars(stars)
    return vm
  }

  @Test
  fun theBorrowerWhoHasNotRatedTheLenderIsPrompted() {
    val state = viewModel().uiState.value

    assertEquals(ReviewPrompt(), state.reviewPrompt)
    assertEquals(1, profileRepository.getReviewCalls)
  }

  @Test
  fun theLenderWhoHasNotRatedTheBorrowerIsPrompted() {
    val state = viewModel(uid = "owner").uiState.value

    assertEquals(ReviewPrompt(), state.reviewPrompt)
  }

  @Test
  fun aBorrowerWhoAlreadyRatedTheLenderIsNotPrompted() {
    fakeProfiles.setReviews("owner", listOf(borrowersReview()))

    val state = viewModel().uiState.value

    assertNull(state.reviewPrompt)
  }

  @Test
  fun aLenderWhoAlreadyRatedTheBorrowerIsNotPrompted() {
    fakeProfiles.setReviews("borrower", listOf(lendersReview))

    val state = viewModel(uid = "owner").uiState.value

    assertNull(state.reviewPrompt)
  }

  @Test
  fun theLendersReviewDoesNotCountAsTheBorrowers() {
    // Each review is stored under the person rated, so the lender's review, under the borrower,
    // says nothing about whether the borrower rated the lender.
    fakeProfiles.setReviews("borrower", listOf(lendersReview))

    val state = viewModel(uid = "borrower").uiState.value

    assertEquals(ReviewPrompt(), state.reviewPrompt)
  }

  @Test
  fun theBorrowersReviewDoesNotCountAsTheLenders() {
    fakeProfiles.setReviews("owner", listOf(borrowersReview()))

    val state = viewModel(uid = "owner").uiState.value

    assertEquals(ReviewPrompt(), state.reviewPrompt)
  }

  @Test
  fun aReviewOfAnotherRentalStillPrompts() {
    fakeProfiles.setReviews("owner", listOf(borrowersReview(rentalId = "r0")))

    val state = viewModel().uiState.value

    assertEquals(ReviewPrompt(), state.reviewPrompt)
  }

  @Test
  fun aReviewThatCannotBeReadPromptsNothingAndShowsNoError() {
    fakeProfiles.failure = IllegalStateException("Offline")

    val state = viewModel().uiState.value

    assertEquals(RentalStatus.CLOSED, state.status)
    assertNull(state.reviewPrompt)
    assertNull(state.errorMsg)
  }

  @Test
  fun aReviewThatCouldNotBeReadIsReadAgainWhenThePhoneIsBackOnline() {
    fakeProfiles.failure = IllegalStateException("Offline")
    val vm = viewModel()
    assertNull(vm.uiState.value.reviewPrompt)

    connectivity.setOnline(false)
    fakeProfiles.failure = null
    connectivity.setOnline(true)

    assertEquals(ReviewPrompt(), vm.uiState.value.reviewPrompt)
    assertEquals(2, profileRepository.getReviewCalls)
  }

  @Test
  fun aRentalClosedWhileOpenWhoseReviewCouldNotBeReadIsReadAgainWhenBackOnline() {
    val vm = viewModel(returned, uid = "owner")
    fakeProfiles.failure = IllegalStateException("Offline")
    rentals.setStatus(returned.id, RentalStatus.CLOSED, closedAt = closedAt)
    assertNull(vm.uiState.value.reviewPrompt)

    connectivity.setOnline(false)
    fakeProfiles.failure = null
    connectivity.setOnline(true)

    assertEquals(ReviewPrompt(), vm.uiState.value.reviewPrompt)
  }

  @Test
  fun aReviewReadOnceIsNotReadAgainWhenThePhoneIsBackOnline() {
    val vm = viewModel()

    connectivity.setOnline(false)
    connectivity.setOnline(true)

    assertEquals(ReviewPrompt(), vm.uiState.value.reviewPrompt)
    assertEquals(1, profileRepository.getReviewCalls)
  }

  @Test
  fun whileTheReviewIsReadThereIsNoPrompt() {
    profileRepository.reviewAnswers.add(CompletableDeferred())

    val state = viewModel().uiState.value

    assertEquals(RentalStatus.CLOSED, state.status)
    assertNull(state.reviewPrompt)
  }

  @Test
  fun theReviewIsNeverReadForARentalThatIsNeitherClosedNorLost() {
    val state = viewModel(returned).uiState.value

    assertNull(state.reviewPrompt)
    assertEquals(0, profileRepository.getReviewCalls)
  }

  @Test
  fun aRentalClosedWhileTheScreenIsOpenPromptsOnce() {
    val vm = viewModel(returned, uid = "owner")

    rentals.setStatus(returned.id, RentalStatus.CLOSED, closedAt = closedAt)

    assertEquals(ReviewPrompt(), vm.uiState.value.reviewPrompt)
    assertEquals(1, profileRepository.getReviewCalls)
  }

  @Test
  fun theBorrowerOfALostRentalWhoHasNotRatedTheLenderIsPrompted() {
    val state = viewModel(lost).uiState.value

    assertEquals(RentalStatus.LOST, state.status)
    assertEquals(ReviewPrompt(), state.reviewPrompt)
    assertEquals(1, profileRepository.getReviewCalls)
  }

  @Test
  fun theLenderOfALostRentalWhoHasNotRatedTheBorrowerIsPrompted() {
    val state = viewModel(lost, uid = "owner").uiState.value

    assertEquals(ReviewPrompt(), state.reviewPrompt)
  }

  @Test
  fun aLenderWhoAlreadyRatedTheBorrowerOfALostRentalIsNotPrompted() {
    fakeProfiles.setReviews("borrower", listOf(lendersReview))

    val state = viewModel(lost, uid = "owner").uiState.value

    assertNull(state.reviewPrompt)
  }

  @Test
  fun anOverdueRentalLostWhileTheScreenIsOpenPromptsOnce() {
    val vm = viewModel(overdue, uid = "owner")
    assertEquals(0, profileRepository.getReviewCalls)

    rentals.setStatus(overdue.id, RentalStatus.LOST)

    assertEquals(RentalStatus.LOST, vm.uiState.value.status)
    assertEquals(ReviewPrompt(), vm.uiState.value.reviewPrompt)
    assertEquals(1, profileRepository.getReviewCalls)
  }

  @Test
  fun aReviewOfALostRentalIsSent() {
    val vm = viewModel(lost)
    vm.selectReviewStars(1)

    vm.submitReview()

    assertEquals(listOf("r1" to 1), fakeProfiles.submittedReviews)
    assertNull(vm.uiState.value.reviewPrompt)
  }

  @Test
  fun choosingStarsKeepsTheLastNumberAndIgnoresNumbersOutOfRange() {
    val vm = viewModel()

    vm.selectReviewStars(2)
    vm.selectReviewStars(4)
    vm.selectReviewStars(0)
    vm.selectReviewStars(6)

    assertEquals(4, vm.uiState.value.reviewPrompt?.stars)
  }

  @Test
  fun submitIsEnabledOnlyOnceAStarIsChosenAndWhileOnline() {
    val vm = viewModel()
    assertFalse(vm.uiState.value.canSubmitReview)

    vm.selectReviewStars(1)
    assertTrue(vm.uiState.value.canSubmitReview)

    connectivity.setOnline(false)
    assertFalse(vm.uiState.value.canSubmitReview)
  }

  @Test
  fun submittingWithoutAStarOrOfflineSendsNothing() {
    val vm = viewModel()

    vm.submitReview()
    vm.selectReviewStars(5)
    connectivity.setOnline(false)
    vm.submitReview()

    assertTrue(fakeProfiles.submittedReviews.isEmpty())
    assertEquals(ReviewPrompt(stars = 5), vm.uiState.value.reviewPrompt)
  }

  @Test
  fun aSentReviewClosesThePromptForGoodEvenAfterAReload() {
    val vm = promptedWith(4)

    vm.submitReview()

    assertEquals(listOf("r1" to 4), fakeProfiles.submittedReviews)
    assertNull(vm.uiState.value.reviewPrompt)
    // The fake keeps no review, so only the ViewModel knows it was sent.
    vm.retry()
    assertNull(vm.uiState.value.reviewPrompt)
  }

  @Test
  fun whileTheReviewIsSentEverythingWaitsAndLaterDoesNothing() {
    val vm = promptedWith(3)
    val gate = CompletableDeferred<Unit>()
    profileRepository.submitGate = gate

    vm.submitReview()
    vm.selectReviewStars(5)
    vm.closeReviewPrompt()
    vm.submitReview()

    val sending = vm.uiState.value
    assertEquals(ReviewPrompt(stars = 3, isSending = true), sending.reviewPrompt)
    assertFalse(sending.canSubmitReview)
    gate.complete(Unit)
    assertEquals(listOf("r1" to 3), fakeProfiles.submittedReviews)
    assertNull(vm.uiState.value.reviewPrompt)
  }

  @Test
  fun aFailedSendKeepsTheStarsAndTheNextAttemptClearsTheError() {
    fakeProfiles.submitFailure = IllegalStateException("Network")
    val vm = promptedWith(2)

    vm.submitReview()

    assertEquals(ReviewPrompt(stars = 2, failed = true), vm.uiState.value.reviewPrompt)
    assertTrue(vm.uiState.value.canSubmitReview)
    fakeProfiles.submitFailure = null
    profileRepository.submitGate = CompletableDeferred()
    vm.submitReview()
    assertEquals(ReviewPrompt(stars = 2, isSending = true), vm.uiState.value.reviewPrompt)
  }

  @Test
  fun aReviewSentWhileARereadRunsDoesNotBringThePromptBack() {
    val vm = promptedWith(4)
    val gate = CompletableDeferred<Unit>()
    profileRepository.submitGate = gate
    vm.submitReview()
    val reread = CompletableDeferred<Result<Review?>>()
    profileRepository.reviewAnswers.add(reread)
    vm.retry()

    gate.complete(Unit)
    reread.complete(Result.success(null))

    assertNull(vm.uiState.value.reviewPrompt)
  }

  @Test
  fun laterClosesThePromptAndRateOpensItAgainWithItsStars() {
    val vm = promptedWith(3)

    vm.closeReviewPrompt()
    assertEquals(ReviewPrompt(isOpen = false, stars = 3), vm.uiState.value.reviewPrompt)

    vm.openReviewPrompt()
    assertEquals(ReviewPrompt(stars = 3), vm.uiState.value.reviewPrompt)
  }

  @Test
  fun laterClearsTheErrorOfAFailedSend() {
    fakeProfiles.submitFailure = IllegalStateException("Network")
    val vm = promptedWith(2)
    vm.submitReview()

    vm.closeReviewPrompt()

    assertEquals(ReviewPrompt(isOpen = false, stars = 2), vm.uiState.value.reviewPrompt)
  }

  @Test
  fun thePromptClosedWithLaterStaysClosedAfterAReloadUntilRateOpensIt() {
    val vm = viewModel()
    vm.closeReviewPrompt()

    vm.retry()
    assertEquals(ReviewPrompt(isOpen = false), vm.uiState.value.reviewPrompt)

    vm.openReviewPrompt()
    vm.retry()
    assertEquals(ReviewPrompt(), vm.uiState.value.reviewPrompt)
  }

  @Test
  fun aReloadKeepsTheStarsChosen() {
    val vm = promptedWith(3)

    vm.retry()

    assertEquals(ReviewPrompt(stars = 3), vm.uiState.value.reviewPrompt)
    assertEquals(2, profileRepository.getReviewCalls)
  }

  @Test
  fun aReloadThatFindsAReviewRemovesThePrompt() {
    val vm = promptedWith(3)
    fakeProfiles.setReviews("owner", listOf(borrowersReview()))

    vm.retry()

    assertNull(vm.uiState.value.reviewPrompt)
  }

  @Test
  fun aReloadWhoseReadFailsKeepsThePromptAsItWas() {
    val vm = promptedWith(2)
    vm.closeReviewPrompt()
    fakeProfiles.failure = IllegalStateException("Offline")

    vm.retry()

    assertEquals(ReviewPrompt(isOpen = false, stars = 2), vm.uiState.value.reviewPrompt)
  }

  @Test
  fun aNewViewModelPromptsAgainAfterLater() {
    viewModel().closeReviewPrompt()

    assertEquals(ReviewPrompt(), viewModel().uiState.value.reviewPrompt)
  }

  @Test
  fun withoutAPromptStarsLaterAndRateChangeNothing() {
    val vm = viewModel(returned)

    vm.selectReviewStars(3)
    vm.closeReviewPrompt()
    vm.openReviewPrompt()
    vm.submitReview()

    assertNull(vm.uiState.value.reviewPrompt)
    assertTrue(fakeProfiles.submittedReviews.isEmpty())
  }
}
