// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.lifecycle.ViewModel
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InsufficientFundsException
import com.swent.polyloop.model.rental.ListingUnavailableException
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalDatesUnavailableException
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.wallet.FakeWalletRepository
import com.swent.polyloop.model.wallet.Wallet
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeoutException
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
class ListingDetailViewModelTest {

  private val listing =
      Listing(
          id = "listing1",
          ownerId = "user1",
          title = "Camping tent, 2 people",
          description = "Light 2-person tent, used three times.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = List(3) { "https://example.com/photo$it.jpg" },
          pricePerDay = 15,
          itemValue = 180,
          availableFrom = LocalDate.of(2026, 10, 6),
          availableTo = LocalDate.of(2026, 10, 20),
          status = ListingStatus.PUBLISHED,
      )

  private val oct6 = LocalDate.of(2026, 10, 6)
  private val oct8 = LocalDate.of(2026, 10, 8)
  private val today = LocalDate.of(2026, 10, 1)

  private val me = AuthUser(uid = "me", email = "loca@epfl.ch", name = "Loca")

  private lateinit var repository: FakeListingRepository
  private lateinit var rentalRepository: FakeRentalRepository
  private lateinit var authRepository: FakeAuthRepository
  private lateinit var profileRepository: FakeProfileRepository
  private lateinit var connectivityRepository: FakeConnectivityRepository
  private lateinit var walletRepository: FakeWalletRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    repository = FakeListingRepository(listings = listOf(listing))
    rentalRepository = FakeRentalRepository()
    authRepository = FakeAuthRepository(signedInUser = me)
    profileRepository = FakeProfileRepository(profiles = listOf(UserProfile("owner", "Mara")))
    connectivityRepository = FakeConnectivityRepository()
    walletRepository = FakeWalletRepository(wallet = Wallet(available = 489, heldAsDeposits = 50))
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun viewModel(id: String = listing.id) =
      ListingDetailViewModel(
          id,
          repository,
          rentalRepository,
          authRepository,
          profileRepository,
          connectivityRepository,
          walletRepository,
          today = { today },
      )

  private fun factory() =
      ListingDetailViewModel.Factory(
          listing.id,
          repository,
          rentalRepository,
          authRepository,
          profileRepository,
          connectivityRepository,
          walletRepository,
          today = { today },
      )

  /** A view model on the listing, owned by [ownerId], with its date picker open. */
  private fun openPickerOn(ownerId: String = "owner"): ListingDetailViewModel {
    repository.listings = listOf(listing.copy(ownerId = ownerId))
    return viewModel().also { it.openDatePicker() }
  }

  @Test
  fun showsLoadingThenHoldsTheListing() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    val vm = viewModel()
    assertTrue(vm.uiState.value.isLoading)

    gate.complete(Unit)

    val state = vm.uiState.value
    assertFalse(state.isLoading)
    assertEquals(listing, state.listing)
    assertFalse(state.listingNotFound)
    assertNull(state.errorMsg)
  }

  @Test
  fun holdsTheOwnersProfile() {
    val mara = UserProfile("owner", "Mara", averageRating = 4.5, reviewCount = 3)
    profileRepository = FakeProfileRepository(profiles = listOf(mara))
    repository.listings = listOf(listing.copy(ownerId = "owner"))

    assertEquals(mara, viewModel().uiState.value.owner)
  }

  @Test
  fun staysLoadingUntilTheOwnersProfileIsRead() {
    val gate = CompletableDeferred<Unit>()
    profileRepository.gate = gate
    repository.listings = listOf(listing.copy(ownerId = "owner"))
    val vm = viewModel()
    assertTrue(vm.uiState.value.isLoading)

    gate.complete(Unit)

    assertFalse(vm.uiState.value.isLoading)
    assertEquals("Mara", vm.uiState.value.owner?.name)
  }

  @Test
  fun missingOrFailedOwnerProfileStillShowsTheListing() {
    // "user1", the listing's owner, has no profile.
    val missing = viewModel().uiState.value
    assertEquals(listing, missing.listing)
    assertNull(missing.owner)
    assertNull(missing.errorMsg)

    profileRepository = FakeProfileRepository(failure = IllegalStateException("Network down"))
    val failed = viewModel().uiState.value
    assertEquals(listing, failed.listing)
    assertNull(failed.owner)
    assertNull(failed.errorMsg)
  }

  @Test
  fun retryReadsTheOwnersProfileAgain() {
    repository.listings = listOf(listing.copy(ownerId = "owner"))
    profileRepository.failure = IllegalStateException("Network down")
    val vm = viewModel()
    assertNull(vm.uiState.value.owner)

    profileRepository.failure = null
    vm.retry()

    assertEquals("Mara", vm.uiState.value.owner?.name)
  }

  @Test
  fun missingOrUnpublishedListingIsNotFound() {
    assertTrue(viewModel(id = "unknown").uiState.value.listingNotFound)

    repository.listings = listOf(listing.copy(status = ListingStatus.DRAFT))
    val state = viewModel().uiState.value
    assertTrue(state.listingNotFound)
    assertNull(state.listing)
  }

  @Test
  fun repositoryFailureSetsErrorMsg() {
    repository.failure = IllegalStateException("Network down")
    assertEquals("Network down", viewModel().uiState.value.errorMsg)

    // Blank, not null: the screen shows its generic error text.
    repository.failure = RuntimeException()
    assertEquals("", viewModel().uiState.value.errorMsg)
  }

  @Test
  fun retryClearsErrorAndLoadsAgain() {
    repository.failure = IllegalStateException("Network down")
    val vm = viewModel()

    repository.failure = null
    vm.retry()

    assertNull(vm.uiState.value.errorMsg)
    assertEquals(listing, vm.uiState.value.listing)
    assertEquals(2, repository.getListingCalls)
  }

  @Test
  fun validRangeSetsDates() {
    val vm = viewModel()

    vm.selectDates(oct6, oct8)

    val state = vm.uiState.value
    assertEquals(oct6, state.startDate)
    assertEquals(oct8, state.endDate)
  }

  @Test
  fun invalidRangesAreIgnored() {
    val vm = viewModel()
    vm.selectDates(oct6, oct8)
    val before = vm.uiState.value

    vm.selectDates(oct6.minusDays(1), oct8) // starts before the window
    vm.selectDates(oct6, listing.availableTo.plusDays(1)) // ends after the window
    vm.selectDates(oct8, oct6) // ends before it starts

    assertEquals(before, vm.uiState.value)
  }

  @Test
  fun clearDatesRemovesSelection() {
    val vm = viewModel()
    vm.selectDates(oct6, oct8)
    vm.clearDates()

    assertNull(vm.uiState.value.startDate)
    assertNull(vm.uiState.value.endDate)
  }

  @Test
  fun datePickerOpensDismissesAndClosesOnValidPick() {
    val vm = viewModel()
    vm.selectDates(oct6, oct8)

    vm.openDatePicker()
    assertTrue(vm.uiState.value.isDatePickerOpen)
    vm.dismissDatePicker()
    assertFalse(vm.uiState.value.isDatePickerOpen)
    assertEquals(oct6, vm.uiState.value.startDate)

    vm.openDatePicker()
    vm.selectDates(oct8, oct8)
    assertFalse(vm.uiState.value.isDatePickerOpen)
  }

  @Test
  fun datesAndPickerAreIgnoredWithoutListing() {
    repository.listings = emptyList()
    val vm = viewModel()

    vm.openDatePicker()
    vm.selectDates(oct6, oct8)

    assertFalse(vm.uiState.value.isDatePickerOpen)
    assertNull(vm.uiState.value.startDate)
  }

  @Test
  fun factoryCreatesViewModelForTheListing() {
    val vm = factory().create(ListingDetailViewModel::class.java)
    assertEquals(listing, vm.uiState.value.listing)
  }

  @Test(expected = IllegalArgumentException::class)
  fun factoryRejectsOtherViewModels() {
    factory().create(OtherViewModel::class.java)
  }

  @Test
  fun sendRequestCreatesTheRentalWithTheRightValues() {
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)

    val rental = rentalRepository.rentals.single()
    assertEquals(listing.id, rental.listingId)
    assertEquals("owner", rental.ownerId)
    assertEquals("Mara", rental.ownerName)
    assertEquals("me", rental.borrowerId)
    assertEquals("Loca", rental.borrowerName)
    assertEquals(oct6, rental.startDate)
    assertEquals(oct8, rental.endDate)
    assertEquals(RentalStatus.REQUESTED, rental.status)
    assertEquals(rental.id, vm.uiState.value.sentRentalId)
    assertFalse(vm.uiState.value.isDatePickerOpen)
  }

  @Test
  fun missingOrFailedOwnerProfileSendsWithBlankName() {
    profileRepository = FakeProfileRepository()
    openPickerOn().sendRequest(oct6, oct8)

    profileRepository = FakeProfileRepository(failure = IllegalStateException("Network down"))
    openPickerOn().sendRequest(oct6, oct8)

    assertEquals(listOf("", ""), rentalRepository.rentals.map { it.ownerName })
  }

  @Test
  fun sendsTheOwnersNameReadWithTheListing() {
    val vm = openPickerOn()
    // A second read of the profile would now fail and send a blank name.
    profileRepository.failure = IllegalStateException("Network down")

    vm.sendRequest(oct6, oct8)

    assertEquals(listOf("Mara"), rentalRepository.rentals.map { it.ownerName })
  }

  @Test
  fun failedRequestShowsTheErrorAndKeepsTheSheetOpen() {
    rentalRepository.failure = IllegalStateException("Network down")
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)

    val state = vm.uiState.value
    assertEquals("Network down", state.sendError)
    assertFalse(state.isSending)
    assertTrue(state.isDatePickerOpen)
    assertNull(state.sentRentalId)
  }

  @Test
  fun isSendingWhileTheRequestRuns() {
    val gate = CompletableDeferred<Unit>()
    rentalRepository.gate = gate
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)
    assertTrue(vm.uiState.value.isSending)

    gate.complete(Unit)
    assertFalse(vm.uiState.value.isSending)
  }

  @Test
  fun secondTapWhileSendingSendsNothing() {
    val gate = CompletableDeferred<Unit>()
    rentalRepository.gate = gate
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)
    vm.sendRequest(oct6, oct8)
    gate.complete(Unit)

    assertEquals(1, rentalRepository.rentals.size)
  }

  @Test
  fun notSignedInSendsNothingAndShowsTheGenericError() {
    authRepository.signedInUser = null
    val vm = openPickerOn()
    vm.sendRequest(oct6.minusDays(1), oct8) // refused first: shows the dates-taken message
    assertEquals(RequestRefusal.DATES_TAKEN, vm.uiState.value.refusal)

    vm.sendRequest(oct6, oct8)

    assertEquals("", vm.uiState.value.sendError)
    assertNull(vm.uiState.value.refusal)
    assertTrue(rentalRepository.rentals.isEmpty())
  }

  @Test
  fun ownListingIsFlaggedAndCannotSend() {
    val vm = openPickerOn(ownerId = "me")

    vm.sendRequest(oct6, oct8)

    assertTrue(vm.uiState.value.isOwnListing)
    assertTrue(rentalRepository.rentals.isEmpty())
  }

  @Test
  fun invalidRangeSendsNothing() {
    val vm = openPickerOn()

    vm.sendRequest(oct6.minusDays(1), oct8)

    assertTrue(rentalRepository.rentals.isEmpty())
  }

  @Test
  fun onRequestSentHandledClearsTheRentalId() {
    val vm = openPickerOn()
    vm.sendRequest(oct6, oct8)

    vm.onRequestSentHandled()

    assertNull(vm.uiState.value.sentRentalId)
  }

  private val oct10 = LocalDate.of(2026, 10, 10)
  private val oct11 = LocalDate.of(2026, 10, 11)

  @Test
  fun bookedRangesOfTheListingAreDisabled() {
    repository.listings = listOf(listing.copy(bookedRanges = listOf(BookedRange(oct10, oct11))))

    assertEquals(setOf(oct10, oct11), viewModel().uiState.value.disabledDates)
  }

  @Test
  fun rangeThePickerWouldRefuseSendsNothing() {
    repository.listings =
        listOf(listing.copy(ownerId = "owner", bookedRanges = listOf(BookedRange(oct10, oct11))))
    val vm = viewModel().also { it.openDatePicker() }

    vm.sendRequest(oct8, oct10) // crosses a booked day
    vm.sendRequest(oct6, oct10.minusDays(1)) // ends on the buffer day before the booking

    assertTrue(rentalRepository.rentals.isEmpty())
  }

  @Test
  fun rangeEndingOnTheLastAvailableDayIsSent() {
    val vm = openPickerOn()

    vm.sendRequest(oct8, listing.availableTo)

    assertEquals(listing.availableTo, rentalRepository.rentals.single().endDate)
  }

  @Test
  fun datesBookedMeanwhileAreNotSentAndBecomeDisabled() {
    val vm = openPickerOn()
    repository.listings =
        listOf(listing.copy(ownerId = "owner", bookedRanges = listOf(BookedRange(oct6, oct6))))

    vm.sendRequest(oct6, oct8)

    val state = vm.uiState.value
    assertTrue(rentalRepository.rentals.isEmpty())
    assertEquals(RequestRefusal.DATES_TAKEN, state.refusal)
    assertEquals(setOf(oct6), state.disabledDates)
    assertTrue(state.isDatePickerOpen)
    assertFalse(state.isSending)

    vm.openDatePicker()
    assertNull(vm.uiState.value.refusal)
  }

  @Test
  fun datesTakenThenNewDaysPickedSendsTheRequest() {
    val vm = openPickerOn()
    repository.listings =
        listOf(listing.copy(ownerId = "owner", bookedRanges = listOf(BookedRange(oct6, oct6))))
    vm.sendRequest(oct6, oct8)

    vm.clearSendError()
    assertNull(vm.uiState.value.refusal)
    vm.sendRequest(oct10, oct11)

    val state = vm.uiState.value
    assertEquals(1, rentalRepository.rentals.size)
    assertEquals(oct10, rentalRepository.rentals.single().startDate)
    assertEquals(rentalRepository.rentals.single().id, state.sentRentalId)
    assertNull(state.refusal)
    assertNull(state.sendError)
  }

  @Test
  fun clearSendErrorClearsAFailedSend() {
    rentalRepository.failure = IllegalStateException("Network down")
    val vm = openPickerOn()
    vm.sendRequest(oct6, oct8)
    assertEquals("Network down", vm.uiState.value.sendError)

    vm.clearSendError()

    assertNull(vm.uiState.value.sendError)
  }

  @Test
  fun failedBookedRangesReadSendsNothingAndShowsTheGenericError() {
    val vm = openPickerOn()
    repository.failure =
        IllegalStateException("Failed to get document because the client is offline")

    vm.sendRequest(oct6, oct8)

    assertTrue(rentalRepository.rentals.isEmpty())
    assertEquals("", vm.uiState.value.sendError)
    assertFalse(vm.uiState.value.isSending)
  }

  @Test
  fun listingDeletedMeanwhileShowsNotFound() {
    val vm = openPickerOn()
    repository.listings = emptyList()

    vm.sendRequest(oct6, oct8)

    val state = vm.uiState.value
    assertTrue(rentalRepository.rentals.isEmpty())
    assertTrue(state.listingNotFound)
    assertNull(state.listing)
    assertFalse(state.isDatePickerOpen)
    assertFalse(state.isSending)
  }

  @Test
  fun daysTheServerFindsBookedShowDatesTakenWithTheNewBookedDays() {
    val gate = CompletableDeferred<Unit>()
    rentalRepository.gate = gate
    rentalRepository.failure = RentalDatesUnavailableException()
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)
    // Booked after the app's own check, before the server's.
    repository.listings =
        listOf(listing.copy(ownerId = "owner", bookedRanges = listOf(BookedRange(oct6, oct6))))
    gate.complete(Unit)

    val state = vm.uiState.value
    assertEquals(RequestRefusal.DATES_TAKEN, state.refusal)
    assertEquals(setOf(oct6), state.disabledDates)
    assertTrue(state.isDatePickerOpen)
    assertFalse(state.isSending)
    assertNull(state.sendError)
  }

  @Test
  fun daysTheServerFindsBookedKeepTheGreyedDaysWhenTheyCannotBeReadAgain() {
    val gate = CompletableDeferred<Unit>()
    rentalRepository.gate = gate
    rentalRepository.failure = RentalDatesUnavailableException()
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)
    repository.failure = IllegalStateException("Network down")
    gate.complete(Unit)

    val state = vm.uiState.value
    assertEquals(RequestRefusal.DATES_TAKEN, state.refusal)
    assertEquals(emptySet<LocalDate>(), state.disabledDates)
    assertNull(state.sendError)
  }

  @Test
  fun aBalanceTheServerFindsTooLowKeepsThePickerOpenWithTheBalanceMessage() {
    rentalRepository.failure = InsufficientFundsException()
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)

    val state = vm.uiState.value
    assertEquals(RequestRefusal.NOT_ENOUGH_BALANCE, state.refusal)
    assertTrue(state.isDatePickerOpen)
    assertFalse(state.isSending)
    assertNull(state.sendError)
    assertNull(state.sentRentalId)
  }

  @Test
  fun balanceRefusedThenNewDaysPickedSendsTheRequest() {
    rentalRepository.failure = InsufficientFundsException()
    val vm = openPickerOn()
    vm.sendRequest(oct6, oct8)

    // Recharged meanwhile, or picked fewer days.
    rentalRepository.failure = null
    vm.sendRequest(oct10, oct11)

    val state = vm.uiState.value
    assertEquals(1, rentalRepository.rentals.size)
    assertEquals(rentalRepository.rentals.single().id, state.sentRentalId)
    assertNull(state.refusal)
  }

  @Test
  fun aListingTheServerFindsGoneShowsNotFound() {
    rentalRepository.failure = ListingUnavailableException()
    val vm = openPickerOn()

    vm.sendRequest(oct6, oct8)

    val state = vm.uiState.value
    assertTrue(state.listingNotFound)
    assertNull(state.listing)
    assertFalse(state.isDatePickerOpen)
    assertFalse(state.isSending)
  }

  @Test
  fun startDayPassedWhilePickingShowsDatesTaken() {
    repository.listings = listOf(listing.copy(ownerId = "owner"))
    var now = oct6
    val vm =
        ListingDetailViewModel(
                listing.id,
                repository,
                rentalRepository,
                authRepository,
                profileRepository,
                connectivityRepository,
                walletRepository,
                today = { now },
            )
            .also { it.openDatePicker() }
    now = now.plusDays(1)
    // Any read would now fail and show a send error.
    repository.failure = IllegalStateException("Network down")

    vm.sendRequest(oct6, oct8)

    assertTrue(rentalRepository.rentals.isEmpty())
    assertNull(vm.uiState.value.sendError)
    assertEquals(RequestRefusal.DATES_TAKEN, vm.uiState.value.refusal)
    assertTrue(vm.uiState.value.isDatePickerOpen)
  }

  private class OtherViewModel : ViewModel()

  @Test fun isOnlineAtStartWhenThePhoneIsOnline() = assertFalse(viewModel().uiState.value.isOffline)

  @Test
  fun isOfflineAtStartWhenThePhoneIsOffline() {
    connectivityRepository.setOnline(false)

    assertTrue(viewModel().uiState.value.isOffline)
  }

  @Test
  fun isOfflineFollowsTheConnectionAndKeepsTheListing() {
    val vm = viewModel()

    connectivityRepository.setOnline(false)
    assertTrue(vm.uiState.value.isOffline)
    assertEquals(listing, vm.uiState.value.listing)

    connectivityRepository.setOnline(true)
    assertFalse(vm.uiState.value.isOffline)
    assertEquals(listing, vm.uiState.value.listing)
  }

  @Test
  fun openDatePickerIsIgnoredOffline() {
    connectivityRepository.setOnline(false)
    val vm = viewModel()

    vm.openDatePicker()

    assertFalse(vm.uiState.value.isDatePickerOpen)
  }

  @Test
  fun openDatePickerWorksAgainOnceBackOnline() {
    connectivityRepository.setOnline(false)
    val vm = viewModel()
    connectivityRepository.setOnline(true)

    vm.openDatePicker()

    assertTrue(vm.uiState.value.isDatePickerOpen)
  }

  @Test
  fun sendRequestIsIgnoredOffline() {
    val vm = openPickerOn()
    connectivityRepository.setOnline(false)
    // Reading the booked ranges would fail and set the generic error: nothing must be read.
    repository.failure =
        IllegalStateException("Failed to get document because the client is offline")

    vm.sendRequest(oct6, oct8)

    val state = vm.uiState.value
    assertTrue(rentalRepository.rentals.isEmpty())
    assertNull(state.sendError)
    assertNull(state.refusal)
    assertFalse(state.isSending)
    assertTrue(state.isDatePickerOpen)
  }

  @Test
  fun goingOfflineKeepsThePickerOpen() {
    val vm = openPickerOn()

    connectivityRepository.setOnline(false)

    assertTrue(vm.uiState.value.isDatePickerOpen)
  }

  @Test
  fun goingOfflineClearsAnEarlierSendError() {
    val vm = openPickerOn()
    rentalRepository.failure = IllegalStateException("Network down")
    vm.sendRequest(oct6, oct8)
    assertEquals("Network down", vm.uiState.value.sendError)

    connectivityRepository.setOnline(false)
    connectivityRepository.setOnline(true)

    val state = vm.uiState.value
    assertNull(state.sendError)
    assertNull(state.refusal)
    assertTrue(state.isDatePickerOpen)
  }

  @Test
  fun goingOfflineClearsAnEarlierDatesTakenRefusal() {
    val vm = openPickerOn()
    repository.listings =
        listOf(listing.copy(ownerId = "owner", bookedRanges = listOf(BookedRange(oct6, oct6))))
    vm.sendRequest(oct6, oct8)
    assertEquals(RequestRefusal.DATES_TAKEN, vm.uiState.value.refusal)

    connectivityRepository.setOnline(false)
    connectivityRepository.setOnline(true)

    val state = vm.uiState.value
    assertNull(state.refusal)
    assertNull(state.sendError)
    assertTrue(state.isDatePickerOpen)
  }

  @Test
  fun sendRequestWorksAgainOnceBackOnline() {
    val vm = openPickerOn()
    connectivityRepository.setOnline(false)
    connectivityRepository.setOnline(true)

    vm.sendRequest(oct6, oct8)

    val rental = rentalRepository.rentals.single()
    assertEquals(rental.id, vm.uiState.value.sentRentalId)
  }

  @Test
  fun balanceIsTheAvailableAmountOnly() {
    assertEquals(489, viewModel().uiState.value.availableBalance)
    assertEquals(listOf("me"), walletRepository.observedUids)
  }

  @Test
  fun balanceFollowsTheWallet() {
    val vm = viewModel()

    walletRepository.emit(Wallet(available = 20), emptyList())

    assertEquals(20, vm.uiState.value.availableBalance)
  }

  @Test
  fun missingWalletReadsAsZero() {
    walletRepository = FakeWalletRepository()

    assertEquals(0, viewModel().uiState.value.availableBalance)
  }

  @Test
  fun balanceIsUnknownWhenTheWalletCannotBeRead() {
    walletRepository.failure = IllegalStateException("boom")

    assertNull(viewModel().uiState.value.availableBalance)
  }

  @Test
  fun balanceIsUnknownWhenNobodyIsSignedIn() {
    authRepository = FakeAuthRepository()

    assertNull(viewModel().uiState.value.availableBalance)
    assertTrue(walletRepository.observedUids.isEmpty())
  }

  @Test
  fun retryFollowsTheWalletAgain() {
    walletRepository.failure = IllegalStateException("boom")
    val vm = viewModel()
    walletRepository.failure = null

    vm.retry()

    assertEquals(489, vm.uiState.value.availableBalance)
  }

  /** A rental of [listingId] lent by "me", in [status]. */
  private fun myRental(id: String, listingId: String, status: RentalStatus) =
      Rental(
          id = id,
          listingId = listingId,
          listingTitle = listing.title,
          ownerId = me.uid,
          ownerName = me.name,
          borrowerId = "borrower",
          borrowerName = "Bo",
          startDate = oct6,
          endDate = oct8,
          status = status,
          pricePerDay = 15,
          totalPrice = 45,
          pickupArea = "",
          dropOffArea = "",
          createdAt = Instant.EPOCH,
      )

  @Test
  fun aDraftShowsOnlyToItsOwner() {
    repository.listings = listOf(listing.copy(ownerId = me.uid, status = ListingStatus.DRAFT))
    val mine = viewModel().uiState.value
    repository.listings = listOf(listing.copy(ownerId = "owner", status = ListingStatus.DRAFT))
    val theirs = viewModel().uiState.value

    assertEquals(ListingStatus.DRAFT, mine.listing?.status)
    assertTrue(mine.isOwnListing)
    assertTrue(theirs.listingNotFound)
    assertNull(theirs.listing)
  }

  @Test
  fun togglePublishedUnpublishesThenPublishesAgain() {
    val vm = myListing()

    vm.togglePublished()
    assertEquals(ListingStatus.DRAFT, vm.uiState.value.listing?.status)
    assertEquals(ListingStatus.DRAFT, repository.listings.single().status)

    vm.togglePublished()
    assertEquals(ListingStatus.PUBLISHED, vm.uiState.value.listing?.status)
    assertFalse(vm.uiState.value.isChangingStatus)
  }

  @Test
  fun aFailedStatusChangeKeepsTheStatusAndSaysSoUntilTheNextTry() {
    val vm = myListing()
    repository.failure = IllegalStateException("denied")

    vm.togglePublished()
    assertTrue(vm.uiState.value.statusChangeFailed)
    assertEquals(ListingStatus.PUBLISHED, vm.uiState.value.listing?.status)

    repository.failure = null
    vm.togglePublished()
    assertFalse(vm.uiState.value.statusChangeFailed)
    assertEquals(ListingStatus.DRAFT, vm.uiState.value.listing?.status)
  }

  @Test
  fun aStatusChangeNotConfirmedInTimeSaysItMayStillApplyInsteadOfFailing() {
    val vm = myListing()
    repository.failure = TimeoutException("not confirmed")

    vm.togglePublished()
    assertTrue(vm.uiState.value.statusMayApplyLater)
    assertFalse(vm.uiState.value.statusChangeFailed)
    assertEquals(ListingStatus.PUBLISHED, vm.uiState.value.listing?.status)

    repository.failure = null
    vm.togglePublished()
    assertFalse(vm.uiState.value.statusMayApplyLater)
  }

  @Test
  fun togglePublishedIsIgnoredOnSomeoneElsesListingOfflineAndWhileSent() {
    viewModel().togglePublished()
    assertEquals(ListingStatus.PUBLISHED, repository.listings.single().status)

    val offlineVm = myListing()
    connectivityRepository.setOnline(false)
    offlineVm.togglePublished()
    assertEquals(ListingStatus.PUBLISHED, repository.listings.single().status)

    connectivityRepository.setOnline(true)
    val gate = CompletableDeferred<Unit>()
    val vm = myListing()
    repository.gate = gate
    vm.togglePublished()
    vm.togglePublished()
    assertTrue(vm.uiState.value.isChangingStatus)
    gate.complete(Unit)
    // Only the first was sent, so the listing is a draft, not published again.
    assertEquals(ListingStatus.DRAFT, vm.uiState.value.listing?.status)
  }

  /** A view model on the listing owned by "me". */
  private fun myListing(): ListingDetailViewModel {
    repository.listings = listOf(listing.copy(ownerId = me.uid))
    return viewModel()
  }

  @Test
  fun aRentalInProgressBlocksDeleteButNotAFinishedOneAnotherListingsOrAFailedRead() {
    fun canDeleteWith(rentals: FakeRentalRepository): Boolean {
      rentalRepository = rentals
      return myListing().uiState.value.canDelete
    }
    val blocking =
        listOf(
            RentalStatus.ACCEPTED,
            RentalStatus.ACTIVE,
            RentalStatus.OVERDUE,
            RentalStatus.RETURNED,
            RentalStatus.DISPUTED,
        )

    for (status in RentalStatus.entries) {
      val rentals = FakeRentalRepository(listOf(myRental("r", listing.id, status)))
      assertEquals(status.name, status !in blocking, canDeleteWith(rentals))
    }
    val elsewhere = listOf(myRental("r", "otherListing", RentalStatus.ACTIVE))
    assertTrue(canDeleteWith(FakeRentalRepository(elsewhere)))
    assertTrue(canDeleteWith(FakeRentalRepository(failure = IllegalStateException("offline"))))
  }

  @Test
  fun deleteConfirmCountsOnlyTheRequestsWaitingOnThisListing() {
    rentalRepository =
        FakeRentalRepository(
            listOf(
                myRental("r1", listing.id, RentalStatus.REQUESTED),
                myRental("r2", listing.id, RentalStatus.REQUESTED),
                myRental("r3", listing.id, RentalStatus.CLOSED),
                myRental("r4", "otherListing", RentalStatus.REQUESTED),
            )
        )
    val vm = myListing()

    vm.openDeleteConfirm()

    assertTrue(vm.uiState.value.isDeleteConfirmOpen)
    assertEquals(2, vm.uiState.value.pendingRequestCount)
  }

  @Test
  fun deleteConfirmReadsTheRentalsAgainAndBlocksARentalAcceptedSinceTheScreenLoaded() {
    rentalRepository =
        FakeRentalRepository(listOf(myRental("r1", listing.id, RentalStatus.REQUESTED)))
    val vm = myListing()
    rentalRepository.setStatus("r1", RentalStatus.ACCEPTED)

    vm.openDeleteConfirm()

    assertEquals(0, vm.uiState.value.pendingRequestCount)
    assertTrue(vm.uiState.value.hasRentalInProgress)
    assertFalse(vm.uiState.value.canDelete)
  }

  @Test
  fun deleteConfirmLeavesTheCountUnknownWhenTheRentalsCannotBeRead() {
    rentalRepository = FakeRentalRepository(failure = IllegalStateException("offline"))
    val vm = myListing()

    vm.openDeleteConfirm()

    assertTrue(vm.uiState.value.isDeleteConfirmOpen)
    assertNull(vm.uiState.value.pendingRequestCount)
  }

  @Test
  fun deleteConfirmDoesNotOpenOnSomeoneElsesInProgressOrOfflineListing() {
    // Online, so someone else's and the listing in progress are each refused for their own reason.
    val othersVm = viewModel().also { it.openDeleteConfirm() }
    rentalRepository = FakeRentalRepository(listOf(myRental("r", listing.id, RentalStatus.ACTIVE)))
    val inProgressVm = myListing().also { it.openDeleteConfirm() }
    rentalRepository = FakeRentalRepository()
    val offlineVm = myListing()
    connectivityRepository.setOnline(false)
    offlineVm.openDeleteConfirm()

    for (vm in listOf(othersVm, inProgressVm, offlineVm)) {
      assertFalse(vm.uiState.value.isDeleteConfirmOpen)
    }
  }

  @Test
  fun deleteListingDeletesItAndClosesTheSheet() {
    val vm = myListing()
    vm.openDeleteConfirm()

    vm.deleteListing()

    assertEquals(listOf(listing.id), repository.deletedIds)
    assertTrue(vm.uiState.value.isDeleted)
    assertFalse(vm.uiState.value.isDeleteConfirmOpen)
  }

  @Test
  fun aFailedDeleteKeepsTheSheetOpenWithItsErrorUntilDismissed() {
    val vm = myListing()
    vm.openDeleteConfirm()
    repository.failure = IllegalStateException("refused")

    vm.deleteListing()

    assertTrue(vm.uiState.value.deleteFailed)
    assertTrue(vm.uiState.value.isDeleteConfirmOpen)
    assertFalse(vm.uiState.value.isDeleted)
    vm.dismissDeleteConfirm()
    assertFalse(vm.uiState.value.deleteFailed)
    assertFalse(vm.uiState.value.isDeleteConfirmOpen)
  }

  @Test
  fun deleteListingIsIgnoredWhileTheSheetIsClosed() {
    myListing().deleteListing()

    assertTrue(repository.deletedIds.isEmpty())
  }
}
