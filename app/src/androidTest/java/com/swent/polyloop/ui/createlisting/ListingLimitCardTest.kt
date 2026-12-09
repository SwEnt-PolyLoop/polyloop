// Made with Claude.

package com.swent.polyloop.ui.createlisting

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.resources.C
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What Create listing shows instead of the form about the limit of listings per user (Figma frame
 * 09b, #675).
 */
@RunWith(AndroidJUnit4::class)
class ListingLimitCardTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private var myListingsClicks = 0
  private var retryClicks = 0

  private fun setContent(uiState: CreateListingUiState) {
    composeTestRule.setContent {
      CreateListingContent(
          uiState = uiState,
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
          onGoToMyListings = { myListingsClicks++ },
          onRetryCount = { retryClicks++ },
      )
    }
  }

  @Test
  fun aSpinnerShowsInsteadOfTheFormWhileTheCountIsRead() {
    setContent(CreateListingUiState(isCountLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.create_listing_count_loading).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_title_field).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_publish_button).assertDoesNotExist()
  }

  @Test
  fun atTheLimitTheCardReplacesTheFormAndItsButtonOpensMyListings() {
    setContent(CreateListingUiState(isAtListingLimit = true))

    composeTestRule.onNodeWithTag(C.Tag.create_listing_limit_card).assertIsDisplayed()
    composeTestRule
        .onNodeWithText(
            context.resources.getQuantityString(
                R.plurals.create_listing_limit_title,
                Listing.MAX_LISTINGS_PER_USER,
                Listing.MAX_LISTINGS_PER_USER,
            )
        )
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_publish_button).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_limit_button).performClick()

    assertEquals(1, myListingsClicks)
  }

  @Test
  fun aCountThatCanNeverBeReadShowsAnErrorWhoseRetryReadsItAgain() {
    setContent(CreateListingUiState(countFailed = true))

    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_count_error)
        .assertTextEquals(context.getString(R.string.create_listing_count_error))
    composeTestRule.onNodeWithTag(C.Tag.create_listing_publish_button).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_limit_card).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_count_retry).performClick()

    assertEquals(1, retryClicks)
  }

  @Test
  fun offlineAtTheLimitTheBannerShowsAndTheButtonStaysEnabled() {
    // The profile reads the user's own listings from the cache, so it still opens offline.
    setContent(CreateListingUiState(isAtListingLimit = true, isOffline = true))

    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_limit_button).assertIsEnabled()
  }
}
