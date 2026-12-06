// Made with Claude.

package com.swent.polyloop.ui.createlisting

import android.net.Uri
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.navigation.LeaveGuard
import com.swent.polyloop.ui.navigation.LocalLeaveGuard
import java.time.LocalDate
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Leaving Create listing: Back and the app's own navigation ask first once the form changed. */
@RunWith(AndroidJUnit4::class)
class CreateListingLeaveTest {

  @get:Rule val composeTestRule = createComposeRule()

  /** Stands in for the app's guard, which the drawer and the top bar go through. */
  private val guard = LeaveGuard()

  private lateinit var backDispatcher: OnBackPressedDispatcher

  /** How many times the screen asked to go back. */
  private var wentBack = 0

  /** A publish that never ends, so the screen stays publishing. */
  private val neverEndingPublish =
      object : ListingRepository by UnusedListingRepository() {
        override suspend fun createListing(
            listing: Listing,
            addresses: ListingAddresses,
            photos: List<Uri>,
        ): Result<String> = awaitCancellation()
      }

  private val viewModel =
      CreateListingViewModel(
          neverEndingPublish,
          FakeAuthRepository(signedInUser = AuthUser("me", "me@epfl.ch", "Me")),
      )

  private fun setScreen() {
    composeTestRule.setContent {
      backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
      CompositionLocalProvider(LocalLeaveGuard provides guard) {
        CreateListingScreen(
            viewModel = viewModel,
            onListingPublished = {},
            onNavigateBack = { wentBack++ },
        )
      }
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun typeTitle() {
    node(C.Tag.create_listing_title_field).performTextReplacement("Tent")
  }

  /** Presses Back once the screen has caught up with the form, as a user's Back would. */
  private fun pressBack() {
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    composeTestRule.waitForIdle()
  }

  /** Asks the guard to leave, as a drawer item does, and says whether it left at once. */
  private fun leaveThroughTheApp(): () -> Boolean {
    var left = false
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread { guard.leave { left = true } }
    composeTestRule.waitForIdle()
    return { left }
  }

  @Test
  fun anUntouchedFormLetsTheAppLeaveAtOnce() {
    setScreen()

    val left = leaveThroughTheApp()

    assertTrue(left())
    node(C.Tag.create_listing_discard_dialog).assertDoesNotExist()
  }

  @Test
  fun backOnAChangedFormAsksFirst() {
    setScreen()
    typeTitle()

    pressBack()

    node(C.Tag.create_listing_discard_dialog).assertIsDisplayed()
    assertEquals(0, wentBack)
  }

  @Test
  fun keepEditingClosesTheDialogAndKeepsTheForm() {
    setScreen()
    typeTitle()
    pressBack()

    node(C.Tag.create_listing_discard_keep_editing).performClick()

    node(C.Tag.create_listing_discard_dialog).assertDoesNotExist()
    assertEquals(0, wentBack)
    assertEquals("Tent", viewModel.uiState.value.title)
  }

  @Test
  fun discardAfterBackGoesBack() {
    setScreen()
    typeTitle()
    pressBack()

    node(C.Tag.create_listing_discard_confirm).performClick()

    assertEquals(1, wentBack)
    node(C.Tag.create_listing_discard_dialog).assertDoesNotExist()
  }

  @Test
  fun theAppsNavigationOnAChangedFormWaitsForDiscard() {
    setScreen()
    typeTitle()

    val left = leaveThroughTheApp()

    assertFalse(left())
    node(C.Tag.create_listing_discard_dialog).assertIsDisplayed()
    node(C.Tag.create_listing_discard_confirm).performClick()
    assertTrue(left())
    // The app's own navigation, not Back.
    assertEquals(0, wentBack)
  }

  @Test
  fun theAppsNavigationIsDroppedOnKeepEditing() {
    setScreen()
    typeTitle()
    val left = leaveThroughTheApp()

    node(C.Tag.create_listing_discard_keep_editing).performClick()

    assertFalse(left())
  }

  @Test
  fun whilePublishingNothingLeavesAndNothingAsks() {
    setScreen()
    composeTestRule.runOnUiThread {
      viewModel.onTitleChange("Tent")
      viewModel.onDescriptionChange("Light tent.")
      viewModel.onCategoryChange(ListingCategory.SPORTS_OUTDOOR)
      viewModel.onPricePerDayChange("15")
      viewModel.onItemValueChange("180")
      viewModel.selectDates(LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 16))
      viewModel.onPickupAddressChange("Route Cantonale 1, Ecublens")
      viewModel.onDropOffAddressChange("Avenue Piccard 2, Lausanne")
      repeat(Listing.MIN_PHOTOS) { viewModel.onPhotoTaken("file:///photo$it.jpg") }
      viewModel.onPublish()
    }
    composeTestRule.waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.isPublishing }

    pressBack()
    val left = leaveThroughTheApp()

    assertEquals(0, wentBack)
    assertFalse(left())
    node(C.Tag.create_listing_discard_dialog).assertDoesNotExist()
  }
}
