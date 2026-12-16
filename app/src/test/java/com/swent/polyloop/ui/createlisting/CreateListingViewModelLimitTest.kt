// Made with Claude.

package com.swent.polyloop.ui.createlisting

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingCountUnreadableException
import com.swent.polyloop.model.listing.ListingLimitReachedException
import com.swent.polyloop.model.location.FakeLocationRepository
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CancellationException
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The limit of [Listing.MAX_LISTINGS_PER_USER] listings per user on Create listing (#675): the
 * count read when the form opens, and a publish the server refuses at the limit. It runs with
 * Robolectric because publishing turns the photo strings into `Uri`s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CreateListingViewModelLimitTest {

  private val me = AuthUser("me", "me@epfl.ch", "Me")
  private val photos = List(3) { "file:///photo$it.jpg" }

  private lateinit var listingRepository: FakeListingRepository
  private lateinit var authRepository: FakeAuthRepository
  private val deleted = mutableListOf<String>()

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    listingRepository = FakeListingRepository()
    authRepository = FakeAuthRepository(signedInUser = me)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** A new listing's form, or the form editing [listingId]. */
  private fun viewModel(listingId: String? = null) =
      CreateListingViewModel(
          listingRepository,
          authRepository,
          FakeConnectivityRepository(),
          FakeLocationRepository(),
          photoFiles = PhotoFileDeleter({ deleted += it }),
          listingId = listingId,
      )

  private fun CreateListingViewModel.fillForm() {
    onTitleChange("Camping tent")
    onDescriptionChange("Light tent.")
    onCategoryChange(ListingCategory.SPORTS_OUTDOOR)
    onPricePerDayChange("15")
    onItemValueChange("180")
    selectDates(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 20))
    onPickupAddressChange("Route Cantonale 1, Ecublens")
    onDropOffAddressChange("Avenue Piccard 2, Lausanne")
    photos.forEach(::onPhotoTaken)
  }

  @Test
  fun aUserWithTheMostListingsSeesTheLimitInsteadOfTheForm() {
    listingRepository.listingCount = Result.success(Listing.MAX_LISTINGS_PER_USER)

    val state = viewModel().uiState.value

    assertTrue(state.isAtListingLimit)
    assertFalse(state.isCountLoading)
    assertEquals(listOf(me.uid), listingRepository.countOwners)
  }

  @Test
  fun aUserOneListingBelowTheLimitSeesTheForm() {
    listingRepository.listingCount = Result.success(Listing.MAX_LISTINGS_PER_USER - 1)

    assertFalse(viewModel().uiState.value.isAtListingLimit)
  }

  @Test
  fun theCountIsLoadingUntilItIsRead() {
    val gate = CompletableDeferred<Unit>()
    listingRepository.countGate = gate
    listingRepository.listingCount = Result.success(Listing.MAX_LISTINGS_PER_USER)
    val viewModel = viewModel()

    assertTrue(viewModel.uiState.value.isCountLoading)
    gate.complete(Unit)

    assertFalse(viewModel.uiState.value.isCountLoading)
    assertTrue(viewModel.uiState.value.isAtListingLimit)
  }

  @Test
  fun aCountThatCannotBeReadShowsTheForm() {
    // E.g. offline with nothing in the cache: the server checks the count again on "Publish".
    listingRepository.listingCount = Result.failure(IOException("offline"))

    val state = viewModel().uiState.value

    assertFalse(state.isCountLoading)
    assertFalse(state.isAtListingLimit)
    assertFalse(state.countFailed)
  }

  @Test
  fun aCountReadThatFirebaseCancelledShowsTheForm() {
    // Firebase cancelling its own task is a failure that may pass, though a CancellationException
    // is an IllegalStateException: it must not show the error meant for a count that never reads.
    listingRepository.listingCount = Result.failure(CancellationException("cancelled"))

    val state = viewModel().uiState.value

    assertFalse(state.isCountLoading)
    assertFalse(state.countFailed)
  }

  @Test
  fun aCountThatCanNeverBeReadShowsAnErrorUntilARetryReadsIt() {
    // No profile, or a malformed count: "Publish" would always fail, so the form does not show.
    listingRepository.listingCount =
        Result.failure(ListingCountUnreadableException("user1", "Malformed count"))
    val viewModel = viewModel()

    assertTrue(viewModel.uiState.value.countFailed)
    assertFalse(viewModel.uiState.value.isAtListingLimit)

    // Coming online also retries it, so count the reads from here.
    val reads = listingRepository.countOwners.size
    listingRepository.listingCount = Result.success(Listing.MAX_LISTINGS_PER_USER - 1)
    viewModel.retry()

    assertFalse(viewModel.uiState.value.countFailed)
    assertFalse(viewModel.uiState.value.isAtListingLimit)
    assertEquals(reads + 1, listingRepository.countOwners.size)
  }

  @Test
  fun retryDoesNotReadTheCountAgainOnceItWasRead() {
    val viewModel = viewModel()

    viewModel.retry()

    assertEquals(listOf(me.uid), listingRepository.countOwners)
  }

  @Test
  fun nobodySignedInShowsTheFormWithoutReadingTheCount() {
    authRepository = FakeAuthRepository(signedInUser = null)
    listingRepository.countGate = CompletableDeferred()

    val state = viewModel().uiState.value

    assertFalse(state.isCountLoading)
    assertFalse(state.isAtListingLimit)
    assertTrue(listingRepository.countOwners.isEmpty())
  }

  @Test
  fun editingAListingNeverWaitsForTheCount() {
    // The limit is about new listings: an edit saves over one already counted.
    listingRepository.countGate = CompletableDeferred()

    assertFalse(viewModel(listingId = "my-listing").uiState.value.isCountLoading)
    assertTrue(listingRepository.countOwners.isEmpty())
  }

  @Test
  fun aPublishRefusedAtTheLimitSaysSoAndKeepsTheForm() {
    val viewModel = viewModel()
    viewModel.fillForm()
    listingRepository.failure = ListingLimitReachedException()

    viewModel.onPublish()

    val state = viewModel.uiState.value
    assertTrue(state.publishRefusedAtLimit)
    assertFalse(state.publishFailed)
    assertNull(state.publishedListingId)
    assertEquals(photos, state.photos)
    assertTrue(deleted.isEmpty())
  }

  @Test
  fun anotherPublishClearsTheLimitRefusal() {
    val viewModel = viewModel()
    viewModel.fillForm()
    listingRepository.failure = ListingLimitReachedException()
    viewModel.onPublish()
    // E.g. the user deleted a listing from another phone meanwhile.
    listingRepository.failure = null

    viewModel.onPublish()

    assertFalse(viewModel.uiState.value.publishRefusedAtLimit)
    assertEquals(listingRepository.receivedIds.first(), viewModel.uiState.value.publishedListingId)
  }
}
