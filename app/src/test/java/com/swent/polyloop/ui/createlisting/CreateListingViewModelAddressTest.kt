// Made with Claude.

package com.swent.polyloop.ui.createlisting

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.model.location.FakeLocationRepository
import com.swent.polyloop.ui.components.AddressKind
import com.swent.polyloop.ui.components.AddressSuggestions
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The address suggestions of Create listing and Edit listing. Robolectric, because publishing
 * parses the photos with `Uri.parse`.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CreateListingViewModelAddressTest {

  private val rolex = AddressSuggestion("Rolex Learning Center", "Ecublens, Switzerland")
  private val location = FakeLocationRepository().apply { suggestions = listOf(rolex) }
  private val connectivity = FakeConnectivityRepository()
  private val listings = FakeListingRepository()

  private val state: CreateListingUiState
    get() = viewModel.uiState.value

  private lateinit var viewModel: CreateListingViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    viewModel = viewModel()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun viewModel(listingId: String? = null) =
      CreateListingViewModel(
          listings,
          FakeAuthRepository(signedInUser = AuthUser("me", "me@epfl.ch", "Me")),
          connectivity,
          location,
          listingId = listingId,
      )

  @Test
  fun typingThePickupAddressShowsItsSuggestionsOnly() = runTest {
    viewModel.onPickupAddressChange("epfl")
    advanceUntilIdle()

    assertEquals(AddressSuggestions(pickup = listOf(rolex)), state.addressSuggestions)
  }

  @Test
  fun pickingADropOffSuggestionFillsTheDropOffAddress() {
    viewModel.onSuggestionPicked(AddressKind.DROP_OFF, rolex)

    assertEquals("Rolex Learning Center, Ecublens, Switzerland", state.dropOffAddress)
    assertEquals("", state.pickupAddress)
  }

  @Test
  fun goingOfflineClosesTheListsAndTypingOfflineLooksNothingUp() = runTest {
    viewModel.onPickupAddressChange("epfl")
    advanceUntilIdle()

    connectivity.setOnline(false)
    viewModel.onDropOffAddressChange("Avenue Piccard")
    advanceUntilIdle()

    assertEquals(AddressSuggestions(), state.addressSuggestions)
    assertEquals("Avenue Piccard", state.dropOffAddress)
    assertEquals(listOf("epfl"), location.suggestionQueries)
  }

  @Test
  fun publishingClosesTheOpenList() = runTest {
    val gate = CompletableDeferred<Unit>()
    listings.gate = gate
    with(viewModel) {
      onTitleChange("Tent")
      onDescriptionChange("Light tent.")
      onCategoryChange(ListingCategory.SPORTS_OUTDOOR)
      onPricePerDayChange("15")
      onItemValueChange("180")
      selectDates(LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 16))
      onPickupAddressChange("Route Cantonale 1")
      onDropOffAddressChange("Avenue Piccard")
      repeat(Listing.MIN_PHOTOS) { onPhotoTaken("file:///photo$it.jpg") }
    }
    advanceUntilIdle()
    assertEquals(listOf(rolex), state.addressSuggestions.dropOff)

    viewModel.onPublish()

    assertTrue(state.isPublishing)
    assertTrue(state.addressSuggestions.dropOff.isEmpty())
    gate.complete(Unit)
  }

  @Test
  fun addressesLoadedForAnEditOpenNoList() = runTest {
    val listing =
        Listing(
            id = "l1",
            ownerId = "me",
            title = "Camping tent",
            description = "Light tent.",
            category = ListingCategory.SPORTS_OUTDOOR,
            photoUrls = List(3) { "https://example.com/$it.jpg" },
            pricePerDay = 15,
            itemValue = 180,
            availableFrom = LocalDate.of(2026, 12, 1),
            availableTo = LocalDate.of(2027, 1, 31),
            status = ListingStatus.PUBLISHED,
        )
    listings.listings = listOf(listing)
    listings.createdAddresses["l1"] = ListingAddresses("Route Cantonale 1", "Avenue Piccard 2")

    viewModel = viewModel(listingId = "l1")
    advanceUntilIdle()

    assertEquals("Route Cantonale 1", state.pickupAddress)
    assertEquals(AddressSuggestions(), state.addressSuggestions)
    assertTrue(location.suggestionQueries.isEmpty())
  }
}
