// Made with Claude.

package com.swent.polyloop.ui.createlisting

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeoutException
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

  private fun editing(listingId: String = "l1") =
      CreateListingViewModel(
          repository,
          FakeAuthRepository(signedInUser = me),
          deletePhoto = { deleted += it },
          fileScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
          listingId = listingId,
          today = { today },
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
    assertFalse(state.isLocked)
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
  fun aListingBookedUntilTodayIsLockedAndNothingIsSaved() {
    repository.listings = listOf(stored.copy(bookedRanges = listOf(BookedRange(today, today))))
    val vm = editing()

    vm.onPublish()

    assertTrue(vm.uiState.value.isLocked)
    assertTrue(repository.updatedPhotos.isEmpty())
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
    assertEquals(ListingStatus.DRAFT, saved.status)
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
    repository.updateFailure = TimeoutException("not confirmed")

    vm.onPublish()

    assertTrue(vm.uiState.value.saveMayApplyLater)
    assertFalse(vm.uiState.value.publishFailed)
    assertFalse(vm.uiState.value.isPublishing)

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
}
