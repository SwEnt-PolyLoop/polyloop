// Made with Claude.

package com.swent.polyloop.ui.createlisting

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.location.FakeLocationRepository
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import com.swent.polyloop.ui.navigation.LeaveMode
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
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

/** Editing an existing listing, kept apart from creating one ([CreateListingViewModelTest]). */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateListingViewModelEditTest {

  private val me = AuthUser("me", "me@epfl.ch", "Me")
  private val today = LocalDate.of(2026, 12, 10)
  private val uploaded = List(3) { "https://example.com/listings%2Fl1%2F$it.jpg" }
  private val stored =
      Listing(
          id = "l1",
          ownerId = "me",
          title = "Camping tent",
          description = "Light tent.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = uploaded,
          pricePerDay = 15,
          itemValue = 180,
          availableFrom = LocalDate.of(2026, 12, 1),
          availableTo = LocalDate.of(2027, 1, 31),
          status = ListingStatus.DRAFT,
      )
  private val addresses = ListingAddresses("Route Cantonale 1, Ecublens", "Avenue Piccard 2")

  private lateinit var repository: FakeListingRepository
  private val deleted = mutableListOf<String>()

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    repository = FakeListingRepository(listings = listOf(stored))
    repository.createdAddresses["l1"] = addresses
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun editing(
      listingId: String = "l1",
      connectivity: FakeConnectivityRepository = FakeConnectivityRepository(),
      today: () -> LocalDate = { this.today },
  ) =
      CreateListingViewModel(
          repository,
          FakeAuthRepository(signedInUser = me),
          connectivity,
          FakeLocationRepository(),
          photoFiles =
              PhotoFileDeleter(
                  { deleted += it },
                  CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
              ),
          listingId = listingId,
          today = today,
      )

  @Test
  fun editingLoadsTheListingAndItsAddressesIntoTheForm() {
    val state = editing().uiState.value

    assertTrue(state.isEditing)
    assertFalse(state.isLoading)
    assertEquals("Camping tent", state.title)
    assertEquals("180", state.itemValue)
    assertEquals(stored.availableTo, state.availableTo)
    assertEquals(addresses.dropOff, state.dropOffAddress)
    assertEquals(uploaded, state.photos)
    assertFalse(state.isWindowMissingBookings)
  }

  @Test
  fun theFormCannotBeSavedWhileTheListingLoads() {
    repository.gate = CompletableDeferred()
    val vm = editing()

    assertTrue(vm.uiState.value.isLoading)
    assertFalse(vm.uiState.value.canPublish)

    repository.gate?.complete(Unit)
    assertFalse(vm.uiState.value.isLoading)
    assertTrue(vm.uiState.value.canPublish)
  }

  @Test
  fun someoneElsesListingFailsToLoad() {
    repository.listings = listOf(stored.copy(ownerId = "someone else"))

    val state = editing().uiState.value

    assertTrue(state.loadFailed)
    assertEquals("", state.title)
    assertFalse(state.canPublish)
  }

  @Test
  fun retryLoadsTheListingAfterAFailure() {
    repository.failure = IOException("offline")
    val vm = editing()
    assertTrue(vm.uiState.value.loadFailed)

    repository.failure = null
    vm.retry()

    assertFalse(vm.uiState.value.loadFailed)
    assertEquals("Camping tent", vm.uiState.value.title)
  }

  @Test
  fun aListingThatFailedToLoadOfflineLoadsAgainWithTheConnection() {
    val connectivity = FakeConnectivityRepository(online = false)
    repository.failure = IOException("offline")
    val vm = editing(connectivity = connectivity)
    assertTrue(vm.uiState.value.loadFailed)

    repository.failure = null
    connectivity.setOnline(true)

    assertEquals("Camping tent", vm.uiState.value.title)
  }

  @Test
  fun aListingWithoutAddressesLoadsEmptyOnesToFillIn() {
    repository.createdAddresses.remove("l1")

    val state = editing().uiState.value

    assertFalse(state.loadFailed)
    assertEquals("Camping tent", state.title)
    assertEquals("", state.pickupAddress)
    assertFalse(state.canPublish)
  }

  @Test
  fun addressesThatCannotBeReadFailTheLoad() {
    repository.addressesFailure = IOException("offline")

    assertTrue(editing().uiState.value.loadFailed)
  }

  @Test
  fun anOverLongTitleLoadsWholeAndCanOnlyBeShortened() {
    val long = "Tent ".repeat(17) // 85 characters, stored before the 80-character limit
    repository.listings = listOf(stored.copy(title = long))
    val vm = editing()
    assertEquals(long, vm.uiState.value.title)
    assertTrue(vm.uiState.value.isTitleTooLong)
    assertFalse(vm.uiState.value.canPublish)

    vm.onTitleChange(long + "s")
    assertEquals(long, vm.uiState.value.title)
    vm.onTitleChange(long.dropLast(1))
    assertEquals(long.dropLast(1), vm.uiState.value.title)
    vm.onTitleChange(long.take(80))
    assertTrue(vm.uiState.value.canPublish)
  }

  @Test
  fun anOverLongDescriptionBlocksSaving() {
    repository.listings = listOf(stored.copy(description = "a".repeat(2_001)))

    val state = editing().uiState.value

    assertTrue(state.isDescriptionTooLong)
    assertFalse(state.canPublish)
  }

  @Test
  fun aBookedListingIsSavedAsLongAsItsWindowHoldsTheBookingsNotOverYet() {
    val over = BookedRange(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 4))
    val booking = BookedRange(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22))
    repository.listings = listOf(stored.copy(bookedRanges = listOf(over, booking)))
    val vm = editing()

    // Ends on the booking's last day, and starts after the booking already over: allowed.
    vm.selectDates(LocalDate.of(2026, 12, 15), booking.end)
    assertTrue(vm.uiState.value.canPublish)
    // One day short, either end: refused.
    vm.selectDates(LocalDate.of(2026, 12, 15), booking.end.minusDays(1))
    assertTrue(vm.uiState.value.isWindowMissingBookings)
    vm.selectDates(booking.start.plusDays(1), LocalDate.of(2027, 2, 14))
    assertTrue(vm.uiState.value.isWindowMissingBookings)
    vm.onPublish()
    assertNull(repository.lastUpdated)

    vm.selectDates(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 2, 14))
    vm.onPublish()
    assertEquals(LocalDate.of(2027, 2, 14), repository.listings.single().availableTo)
  }

  @Test
  fun aBookingUnderWayOnlyNeedsItsDaysFromTodayInTheWindow() {
    // Dec 5 to 15, today Dec 10: the picker cannot go back to Dec 5, so the window may start today.
    val underWay = BookedRange(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 15))
    repository.listings = listOf(stored.copy(bookedRanges = listOf(underWay)))
    val vm = editing()

    vm.selectDates(today, LocalDate.of(2027, 2, 14))
    assertTrue(vm.uiState.value.canPublish)
    vm.selectDates(today.plusDays(1), LocalDate.of(2027, 2, 14))
    assertTrue(vm.uiState.value.isWindowMissingBookings)
  }

  @Test
  fun aFormLeftOpenPastMidnightNeedsOnlyTheNewTodayOfABookingUnderWay() {
    val underWay = BookedRange(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 15))
    repository.listings = listOf(stored.copy(bookedRanges = listOf(underWay)))
    var now = today
    val vm = editing(today = { now })

    // Midnight passes while the form is open: the picker can no longer pick the 10th.
    now = today.plusDays(1)
    vm.selectDates(now, LocalDate.of(2027, 2, 14))

    assertFalse(vm.uiState.value.isWindowMissingBookings)
  }

  @Test
  fun savingStoresTheChangesOnTheSameListing() {
    val vm = editing()
    vm.onTitleChange("  Bigger tent  ")
    vm.movePhoto(2, 0)
    vm.onPhotoTaken("file:///new.jpg")

    vm.onPublish()

    val saved = repository.listings.single()
    assertEquals("l1", vm.uiState.value.publishedListingId)
    assertEquals("Bigger tent", saved.title)
    // What the ViewModel sent, not what the fake stored: the fake keeps the stored status anyway.
    assertEquals(ListingStatus.DRAFT, repository.lastUpdated?.status)
    assertEquals(listOf(uploaded[2], uploaded[0], uploaded[1], "file:///new.jpg"), saved.photoUrls)
    // Only the photo taken on the phone is deleted once it is uploaded.
    assertEquals(listOf("file:///new.jpg"), deleted)
  }

  @Test
  fun aFailedSaveKeepsTheFormAndItsPhotos() {
    val vm = editing()
    vm.onPhotoTaken("file:///new.jpg")
    repository.failure = IOException("offline")

    vm.onPublish()

    assertTrue(vm.uiState.value.publishFailed)
    assertNull(vm.uiState.value.publishedListingId)
    assertEquals(uploaded + "file:///new.jpg", vm.uiState.value.photos)
    assertTrue(deleted.isEmpty())
  }

  @Test
  fun aSaveTheServerDidNotConfirmSaysItMayStillApply() {
    val vm = editing()
    vm.onTitleChange("Bigger tent")
    repository.updateFailure = TimeoutException("not confirmed")

    vm.onPublish()

    assertTrue(vm.uiState.value.saveMayApplyLater)
    assertFalse(vm.uiState.value.publishFailed)
    assertFalse(vm.uiState.value.isPublishing)
    // Discard could not cancel the queued save, so leaving does not ask about it, only about
    // changes made after it.
    assertEquals(LeaveMode.AT_ONCE, vm.uiState.value.leaveMode)
    vm.onTitleChange("Biggest tent")
    assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)

    repository.updateFailure = null
    vm.onPublish()
    assertFalse(vm.uiState.value.saveMayApplyLater)
  }

  @Test
  fun removingAnUploadedPhotoDeletesNoFile() {
    val vm = editing()

    vm.onRemovePhoto(0)

    assertEquals(uploaded.drop(1), vm.uiState.value.photos)
    assertTrue(deleted.isEmpty())
  }

  // ---------- leaving ----------

  @Test
  fun anUntouchedEditLeavesAtOnce() {
    val state = editing().uiState.value

    assertFalse(state.hasChanges)
    assertEquals(LeaveMode.AT_ONCE, state.leaveMode)
  }

  @Test
  fun anEditedFieldAsksAndChangingItBackLeavesAtOnce() {
    val vm = editing()

    vm.onTitleChange("Camping tent, 3 people")
    assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)

    vm.onTitleChange(stored.title)
    assertEquals(LeaveMode.AT_ONCE, vm.uiState.value.leaveMode)
  }

  @Test
  fun removingASavedPhotoAsks() {
    val vm = editing()

    vm.onRemovePhoto(0)

    assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)
  }

  @Test
  fun anEditStillLoadingOrThatFailedToLoadLeavesAtOnce() {
    repository.gate = CompletableDeferred()
    val loading = editing()
    assertEquals(LeaveMode.AT_ONCE, loading.uiState.value.leaveMode)
    repository.gate?.complete(Unit)

    val failed = editing(listingId = "missing")
    assertTrue(failed.uiState.value.loadFailed)
    assertEquals(LeaveMode.AT_ONCE, failed.uiState.value.leaveMode)
  }
}
