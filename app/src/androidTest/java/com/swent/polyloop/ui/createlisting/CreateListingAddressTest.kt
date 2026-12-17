// Made with Claude.

package com.swent.polyloop.ui.createlisting

import android.net.Uri
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.model.location.FakeLocationRepository
import com.swent.polyloop.resources.C
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The address suggestions on Create listing. */
@RunWith(AndroidJUnit4::class)
class CreateListingAddressTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val rolex = AddressSuggestion("Rolex Learning Center", "Ecublens, Switzerland")

  private fun setForm(isPublishing: Boolean) {
    composeTestRule.setContent {
      CreateListingContent(
          uiState = CreateListingUiState(isPublishing = isPublishing),
          onTitleChange = {},
          onDescriptionChange = {},
          onCategoryChange = {},
          onPricePerDayChange = {},
          onItemValueChange = {},
          onPickupAddressChange = {},
          onDropOffAddressChange = {},
          onPickDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onAddPhoto = {},
          onRemovePhoto = {},
          onPhotoTaken = {},
          onCloseCamera = {},
          onCaptureFailed = {},
          onPublish = {},
      )
    }
  }

  @Test
  fun addressFieldsAreLockedWhilePublishing() {
    setForm(isPublishing = true)

    listOf(C.Tag.create_listing_pickup_field, C.Tag.create_listing_drop_off_field).forEach {
      composeTestRule.onNodeWithTag(it).performScrollTo().assertIsNotEnabled()
    }
  }

  @Test
  fun typingPickingThenPublishingSavesThePickedAddress() {
    var saved: ListingAddresses? = null
    val repository =
        object : ListingRepository by UnusedListingRepository() {
          override suspend fun createListing(
              listing: Listing,
              addresses: ListingAddresses,
              photos: List<Uri>,
          ): Result<String> {
            saved = addresses
            return Result.success(listing.id)
          }
        }
    val viewModel =
        CreateListingViewModel(
            repository,
            FakeAuthRepository(signedInUser = AuthUser("me", "me@epfl.ch", "Me")),
            FakeConnectivityRepository(),
            FakeLocationRepository().apply { suggestions = listOf(rolex) },
        )
    composeTestRule.setContent {
      CreateListingScreen(viewModel = viewModel, onListingPublished = {})
    }
    composeTestRule.runOnUiThread {
      viewModel.onTitleChange("Tent")
      viewModel.onDescriptionChange("Light tent.")
      viewModel.onCategoryChange(ListingCategory.SPORTS_OUTDOOR)
      viewModel.onPricePerDayChange("15")
      viewModel.onItemValueChange("180")
      viewModel.selectDates(LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 16))
      repeat(Listing.MIN_PHOTOS) { viewModel.onPhotoTaken("file:///photo$it.jpg") }
    }

    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_pickup_field)
        .performScrollTo()
        .performTextReplacement("epfl")
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      viewModel.uiState.value.addressSuggestions.pickup.isNotEmpty()
    }
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).performClick()
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_pickup_field)
        .assertTextContains(rolex.fullText)
    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_drop_off_field)
        .performScrollTo()
        .performTextReplacement("Avenue Piccard 2")
    composeTestRule.onNodeWithTag(C.Tag.create_listing_publish_button).performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000) { saved != null }
    assertEquals(ListingAddresses(rolex.fullText, "Avenue Piccard 2"), saved)
  }
}
