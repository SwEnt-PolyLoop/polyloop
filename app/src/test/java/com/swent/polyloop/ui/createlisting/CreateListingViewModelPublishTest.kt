// Made with Claude.

package com.swent.polyloop.ui.createlisting

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Publishing, kept apart from [CreateListingViewModelTest]. It runs with Robolectric because
 * publishing turns the photo strings into `Uri`s, and `Uri.parse` returns null in a plain JVM test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CreateListingViewModelPublishTest {

  private val me = AuthUser("me", "me@epfl.ch", "Me")
  private val from = LocalDate.of(2026, 10, 6)
  private val to = LocalDate.of(2026, 10, 20)

  private lateinit var listingRepository: FakeListingRepository
  private lateinit var authRepository: FakeAuthRepository
  private lateinit var connectivityRepository: FakeConnectivityRepository
  private lateinit var viewModel: CreateListingViewModel
  private val deleted = mutableListOf<String>()

  private val state: CreateListingUiState
    get() = viewModel.uiState.value

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    listingRepository = FakeListingRepository()
    authRepository = FakeAuthRepository(signedInUser = me)
    connectivityRepository = FakeConnectivityRepository()
    viewModel = storedViewModel()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun fillForm(vm: CreateListingViewModel = viewModel) {
    vm.onTitleChange("  Camping tent  ")
    vm.onDescriptionChange("  Light tent.  ")
    vm.onCategoryChange(ListingCategory.SPORTS_OUTDOOR)
    vm.onPricePerDayChange("15")
    vm.onItemValueChange("180")
    vm.selectDates(from, to)
    vm.onPickupAddressChange("Route Cantonale 1, Ecublens")
    vm.onDropOffAddressChange("Avenue Piccard 2, Lausanne")
    repeat(3) { vm.onPhotoTaken("file:///photo$it.jpg") }
  }

  private val photos = List(3) { "file:///photo$it.jpg" }

  /**
   * A ViewModel held by [store] that records its deletions in [deleted].
   *
   * @param store the store that holds the ViewModel, to clear it like the navigation does.
   * @param fileScope where the deletions run; by default they run at once, tests that check the
   *   timing pass a [TestScope] on a [StandardTestDispatcher].
   */
  private fun storedViewModel(
      store: ViewModelStore = ViewModelStore(),
      fileScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
  ): CreateListingViewModel =
      storedCreateListingViewModel(
          store,
          listingRepository,
          authRepository,
          connectivityRepository,
          FakeLocationRepository(),
          fileScope = fileScope,
      ) {
        deleted += it
      }

  @Test
  fun publishDeletesThePhotosOnlyAfterTheUploadSucceeded() {
    fillForm()
    val gate = CompletableDeferred<Unit>()
    listingRepository.gate = gate

    viewModel.onPublish()
    assertTrue(deleted.isEmpty())
    gate.complete(Unit)

    assertEquals(photos, deleted)
  }

  @Test
  fun publishingBlocksLeavingUntilItEnds() {
    fillForm()
    assertEquals(LeaveMode.ASK, state.leaveMode)
    val gate = CompletableDeferred<Unit>()
    listingRepository.gate = gate

    viewModel.onPublish()
    assertEquals(LeaveMode.WAIT, state.leaveMode)
    gate.complete(Unit)

    assertNotNull(state.publishedListingId)
    assertNotEquals(LeaveMode.WAIT, state.leaveMode)
  }

  @Test
  fun priceEqualToTheItemValueIsPublished() {
    fillForm()
    viewModel.onPricePerDayChange("180")

    viewModel.onPublish()

    assertFalse(state.isPriceAboveItemValue)
    assertNotNull(state.publishedListingId)
  }

  @Test
  fun priceAboveTheItemValueIsNotPublished() {
    fillForm()
    viewModel.onPricePerDayChange("181")

    viewModel.onPublish()

    assertTrue(state.isPriceAboveItemValue)
    assertNull(state.publishedListingId)
    assertFalse(state.isPublishing)
  }

  @Test
  fun raisingTheItemValueClearsThePriceErrorAndPublishes() {
    fillForm()
    viewModel.onPricePerDayChange("181")

    viewModel.onItemValueChange("181")
    viewModel.onPublish()

    assertFalse(state.isPriceAboveItemValue)
    assertNotNull(state.publishedListingId)
  }

  @Test
  fun loweringThePriceClearsThePriceErrorAndPublishes() {
    fillForm()
    viewModel.onPricePerDayChange("181")

    viewModel.onPricePerDayChange("15")
    viewModel.onPublish()

    assertFalse(state.isPriceAboveItemValue)
    assertNotNull(state.publishedListingId)
  }

  @Test
  fun publishFailureKeepsThePhotosSoTheUserCanRetry() {
    fillForm()
    listingRepository.failure = IOException("No connection")

    viewModel.onPublish()

    assertTrue(deleted.isEmpty())
    assertEquals(photos, state.photos)
  }

  @Test
  fun removingAPhotoWhilePublishingDeletesNothingAndKeepsThePhoto() {
    fillForm()
    listingRepository.gate = CompletableDeferred()
    viewModel.onPublish()

    viewModel.onRemovePhoto(0)

    assertTrue(deleted.isEmpty())
    assertEquals(photos, state.photos)
  }

  @Test
  fun movingAPhotoWhilePublishingKeepsTheOrder() {
    fillForm()
    listingRepository.gate = CompletableDeferred()
    viewModel.onPublish()

    viewModel.movePhoto(0, 1)

    assertEquals(photos, state.photos)
  }

  @Test
  fun publishSavesThePhotosInTheOrderShown() {
    fillForm()
    viewModel.movePhoto(2, 0)

    viewModel.onPublish()

    assertEquals(
        listOf(photos[2], photos[0], photos[1]),
        listingRepository.listings.single().photoUrls,
    )
  }

  @Test
  fun aPhotoTakenWhilePublishingIsDeletedAndNotAdded() {
    fillForm()
    listingRepository.gate = CompletableDeferred()
    viewModel.onPublish()

    viewModel.onPhotoTaken("file:///late.jpg")

    assertEquals(listOf("file:///late.jpg"), deleted)
    assertEquals(photos, state.photos)
  }

  @Test
  fun openCameraIsIgnoredWhilePublishing() {
    fillForm()
    listingRepository.gate = CompletableDeferred()
    viewModel.onPublish()

    viewModel.openCamera()

    assertFalse(state.isCameraOpen)
  }

  @Test
  fun clearingAfterAPublishDeletesNothingMore() {
    val store = ViewModelStore()
    val vm = storedViewModel(store)
    fillForm(vm)
    vm.onPublish()
    assertEquals(photos, deleted)

    store.clear()

    assertEquals(photos, deleted)
  }

  @Test
  fun clearingAfterAFailedPublishDeletesThePhotos() {
    val store = ViewModelStore()
    val vm = storedViewModel(store)
    fillForm(vm)
    listingRepository.failure = IOException("No connection")
    vm.onPublish()

    store.clear()

    assertEquals(photos, deleted)
  }

  @Test
  fun clearingWithoutPublishingDeletesThePhotos() {
    val store = ViewModelStore()
    fillForm(storedViewModel(store))

    store.clear()

    assertEquals(photos, deleted)
  }

  @Test
  fun publishSavesTheListingWithTheTypedValuesAndSetsItsId() {
    fillForm()

    viewModel.onPublish()

    val saved = listingRepository.listings.single()
    assertEquals("me", saved.ownerId)
    assertEquals("Camping tent", saved.title)
    assertEquals("Light tent.", saved.description)
    assertEquals(ListingCategory.SPORTS_OUTDOOR, saved.category)
    assertEquals(15, saved.pricePerDay)
    assertEquals(180, saved.itemValue)
    assertEquals(from, saved.availableFrom)
    assertEquals(to, saved.availableTo)
    assertEquals(ListingStatus.PUBLISHED, saved.status)
    assertEquals(List(3) { "file:///photo$it.jpg" }, saved.photoUrls)
    assertEquals(
        ListingAddresses("Route Cantonale 1, Ecublens", "Avenue Piccard 2, Lausanne"),
        listingRepository.createdAddresses[saved.id],
    )
    assertEquals(saved.id, state.publishedListingId)
    assertFalse(state.isPublishing)
    assertFalse(state.publishFailed)
    assertTrue(state.hasAttemptedPublish)
  }

  @Test
  fun publishWithAnInvalidFormSavesNothing() {
    fillForm()
    viewModel.onTitleChange("")

    viewModel.onPublish()

    assertTrue(listingRepository.listings.isEmpty())
    assertTrue(state.hasAttemptedPublish)
    assertFalse(state.isPublishing)
    assertNull(state.publishedListingId)
    assertFalse(state.publishFailed)
  }

  @Test
  fun publishFailureWithAMessageSetsPublishFailed() {
    fillForm()
    listingRepository.failure = IOException("No connection")

    viewModel.onPublish()

    assertTrue(state.publishFailed)
    assertFalse(state.isPublishing)
    assertNull(state.publishedListingId)
  }

  @Test
  fun publishFailureWithoutAMessageSetsPublishFailed() {
    fillForm()
    listingRepository.failure = Exception()

    viewModel.onPublish()

    assertTrue(state.publishFailed)
    assertFalse(state.isPublishing)
  }

  @Test
  fun publishFailureThenRetryClearsPublishFailed() {
    fillForm()
    listingRepository.failure = IOException("No connection")
    viewModel.onPublish()
    assertTrue(state.publishFailed)

    listingRepository.failure = null
    viewModel.onPublish()

    assertFalse(state.publishFailed)
    assertEquals(1, listingRepository.listings.size)
    assertEquals(listingRepository.listings.single().id, state.publishedListingId)
  }

  @Test
  fun publishWithoutASignedInUserFailsWithoutSaving() {
    fillForm()
    authRepository.signedInUser = null

    viewModel.onPublish()

    assertTrue(state.publishFailed)
    assertFalse(state.isPublishing)
    assertTrue(listingRepository.listings.isEmpty())
  }

  @Test
  fun publishingShowsProgressAndASecondPressIsIgnored() {
    fillForm()
    val gate = CompletableDeferred<Unit>()
    listingRepository.gate = gate

    viewModel.onPublish()
    assertTrue(state.isPublishing)
    viewModel.onPublish()
    gate.complete(Unit)

    assertFalse(state.isPublishing)
    assertEquals(1, listingRepository.listings.size)
  }

  @Test
  fun onPublishedHandledClearsTheNewListingId() {
    fillForm()
    viewModel.onPublish()

    viewModel.onPublishedHandled()

    assertNull(state.publishedListingId)
  }

  @Test
  fun offlineBlocksPublishAndComingBackOnlineEnablesIt() {
    fillForm()
    assertTrue(state.canPublish)

    connectivityRepository.setOnline(false)
    assertTrue(state.isOffline)
    assertFalse(state.canPublish)
    viewModel.onPublish()

    assertTrue(listingRepository.receivedIds.isEmpty())
    assertFalse(state.isPublishing)
    assertFalse(state.publishFailed)
    assertTrue(state.hasAttemptedPublish)
    assertNull(state.publishedListingId)

    connectivityRepository.setOnline(true)
    assertFalse(state.isOffline)
    assertTrue(state.canPublish)
    viewModel.onPublish()
    assertNotNull(state.publishedListingId)
  }

  @Test
  fun offlineStillShowsTheErrorsOfEmptyFieldsWithoutPublishing() {
    connectivityRepository.setOnline(false)

    viewModel.onPublish()

    assertTrue(state.hasAttemptedPublish)
    assertTrue(listingRepository.receivedIds.isEmpty())
  }

  @Test
  fun goingOfflineWhilePublishingKeepsThePublishAndTheForm() {
    fillForm()
    val gate = CompletableDeferred<Unit>()
    listingRepository.gate = gate
    viewModel.onPublish()

    connectivityRepository.setOnline(false)

    assertTrue(state.isPublishing)
    assertEquals(photos, state.photos)
    assertEquals("  Camping tent  ".take(80), state.title)
    gate.complete(Unit)
    assertNotNull(state.publishedListingId)
    assertFalse(state.isPublishing)
  }

  @Test
  fun aTimeoutKeepsTheWholeFormAndSetsPublishFailed() {
    fillForm()
    listingRepository.failure = TimeoutException("Listing not confirmed in time")

    viewModel.onPublish()

    assertTrue(state.publishFailed)
    assertFalse(state.isPublishing)
    assertNull(state.publishedListingId)
    assertEquals(photos, state.photos)
    assertEquals("  Camping tent  ", state.title)
    assertEquals("  Light tent.  ", state.description)
    assertEquals("15", state.pricePerDay)
    assertEquals("180", state.itemValue)
    assertEquals(from, state.availableFrom)
    assertEquals("Route Cantonale 1, Ecublens", state.pickupAddress)
    assertTrue(deleted.isEmpty())
  }

  @Test
  fun aRetryAfterAFailureSavesAtTheSameId() {
    fillForm()
    listingRepository.failure = TimeoutException("Listing not confirmed in time")
    viewModel.onPublish()
    viewModel.onPublish()

    listingRepository.failure = null
    viewModel.onPublish()

    val ids = listingRepository.receivedIds
    assertEquals(3, ids.size)
    assertTrue(ids.first().isNotBlank())
    assertEquals(1, ids.toSet().size)
    assertEquals(ids.first(), state.publishedListingId)
    assertEquals(1, listingRepository.listings.size)
  }

  @Test
  fun aSuccessfulPublishForgetsTheIdAndANewFormGetsAnotherOne() {
    fillForm()
    viewModel.onPublish()
    val first = listingRepository.receivedIds.single()
    val other = storedViewModel()
    fillForm(other)

    other.onPublish()
    viewModel.onPublishedHandled()
    fillForm()
    viewModel.onPublish()

    val ids = listingRepository.receivedIds
    assertEquals(3, ids.size)
    assertEquals(3, ids.toSet().size)
    assertEquals(first, ids.first())
  }

  @Test
  fun twoQuickTapsWhilePublishingStartOnlyOnePublish() {
    fillForm()
    listingRepository.gate = CompletableDeferred()

    viewModel.onPublish()
    viewModel.onPublish()

    assertEquals(1, listingRepository.receivedIds.size)
  }

  @Test
  fun factoryBuildsTheViewModelAndRejectsOtherClasses() {
    val factory =
        CreateListingViewModel.Factory(
            listingRepository,
            authRepository,
            connectivityRepository,
            FakeLocationRepository(),
        )

    assertNotNull(factory.create(CreateListingViewModel::class.java))
    val rejected = runCatching { factory.create(OtherViewModel::class.java) }
    assertTrue(rejected.exceptionOrNull() is IllegalArgumentException)
  }

  @Test
  fun aFailedCaptureDeletesItsFileOnTheFileScopeAndAddsNoPhoto() {
    val fileScope = TestScope(StandardTestDispatcher())
    val vm = storedViewModel(fileScope = fileScope)

    vm.onCaptureFailed("file:///failed.jpg")
    assertTrue(deleted.isEmpty())
    fileScope.advanceUntilIdle()

    assertEquals(listOf("file:///failed.jpg"), deleted)
    assertTrue(vm.uiState.value.photos.isEmpty())
  }

  @Test
  fun clearingDeletesThePhotosOnTheFileScopeEvenThoughViewModelScopeIsCancelled() {
    val fileScope = TestScope(StandardTestDispatcher())
    val store = ViewModelStore()
    fillForm(storedViewModel(store, fileScope))

    store.clear()
    assertTrue(deleted.isEmpty())
    fileScope.advanceUntilIdle()

    assertEquals(photos, deleted)
  }

  @Test
  fun removingAPhotoDeletesItsFileOnlyOnceTheFileScopeRuns() {
    val fileScope = TestScope(StandardTestDispatcher())
    val vm = storedViewModel(fileScope = fileScope)
    fillForm(vm)

    vm.onRemovePhoto(0)
    assertTrue(deleted.isEmpty())
    fileScope.advanceUntilIdle()

    assertEquals(listOf(photos[0]), deleted)
  }

  @Test
  fun aPublishedListingsPhotosAreDeletedOnTheFileScope() {
    val fileScope = TestScope(StandardTestDispatcher())
    val vm = storedViewModel(fileScope = fileScope)
    fillForm(vm)

    vm.onPublish()
    assertTrue(deleted.isEmpty())
    fileScope.advanceUntilIdle()

    assertEquals(photos, deleted)
  }

  private class OtherViewModel : ViewModel()
}
