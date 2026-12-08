// Made with Claude.

package com.swent.polyloop.ui.createlisting

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.resources.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CreateListingPhotosTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private var addPhotoClicks = 0
  private val removedIndexes = mutableListOf<Int>()
  private val moves = mutableListOf<Pair<Int, Int>>()

  private fun photos(count: Int) = List(count) { "" }

  /** Shows the whole form, so the photos card gets its flags from the real screen code. */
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
          onAddPhoto = { addPhotoClicks++ },
          onRemovePhoto = { removedIndexes += it },
          onPhotoTaken = {},
          onCloseCamera = {},
          onCaptureFailed = {},
          onPublish = {},
          onMovePhoto = { from, to -> moves += from to to },
      )
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)

  /** A node in the photo row, scrolled into view first. */
  private fun tile(tag: String) = node(tag).performScrollTo()

  @Test
  fun photoCounterShowsCountAndLimits() {
    setContent(CreateListingUiState(photos = photos(2)))

    node(C.Tag.create_listing_photos_counter)
        .assertTextEquals(
            context.getString(
                R.string.create_listing_photo_count,
                2,
                Listing.MAX_PHOTOS,
                Listing.MIN_PHOTOS,
            )
        )
  }

  @Test
  fun addPhotoTileCallsOnAddPhoto() {
    setContent(CreateListingUiState())

    tile(C.Tag.create_listing_add_photo).performClick()

    assertEquals(1, addPhotoClicks)
  }

  @Test
  fun removeButtonCallsOnRemovePhotoWithItsIndex() {
    setContent(CreateListingUiState(photos = photos(3)))

    tile(C.Tag.create_listing_remove_photo_ + 1).performClick()
    tile(C.Tag.create_listing_remove_photo_ + 2).performClick()

    assertEquals(listOf(1, 2), removedIndexes)
  }

  @Test
  fun removeButtonsAndAddPhotoTileAreDisabledWhilePublishing() {
    setContent(CreateListingUiState(photos = photos(3), isPublishing = true))

    tile(C.Tag.create_listing_remove_photo_ + 0).assertIsNotEnabled()
    tile(C.Tag.create_listing_remove_photo_ + 2).assertIsNotEnabled()
    tile(C.Tag.create_listing_add_photo).assertIsNotEnabled()
  }

  @Test
  fun removeButtonsAndAddPhotoTileAreEnabledWhileNotPublishing() {
    setContent(CreateListingUiState(photos = photos(3)))

    tile(C.Tag.create_listing_remove_photo_ + 0).assertIsEnabled()
    tile(C.Tag.create_listing_add_photo).assertIsEnabled()
  }

  @Test
  fun arrowsCallOnMovePhotoWithThePhotosNewIndex() {
    setContent(CreateListingUiState(photos = photos(3)))

    tile(C.Tag.create_listing_move_photo_left_ + 1).performClick()
    tile(C.Tag.create_listing_move_photo_right_ + 1).performClick()

    assertEquals(listOf(1 to 0, 1 to 2), moves)
  }

  @Test
  fun firstPhotoHasNoLeftArrowAndLastPhotoNoRightArrow() {
    setContent(CreateListingUiState(photos = photos(3)))

    node(C.Tag.create_listing_move_photo_left_ + 0).assertDoesNotExist()
    tile(C.Tag.create_listing_move_photo_right_ + 0).assertIsDisplayed()
    tile(C.Tag.create_listing_move_photo_left_ + 2).assertIsDisplayed()
    node(C.Tag.create_listing_move_photo_right_ + 2).assertDoesNotExist()
  }

  @Test
  fun arrowsNameTheirPhotoAndDirection() {
    setContent(CreateListingUiState(photos = photos(3)))

    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_move_photo_left_ + 1)
        .assertContentDescriptionEquals(
            context.getString(R.string.create_listing_move_photo_left, 2)
        )
    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_move_photo_right_ + 1)
        .assertContentDescriptionEquals(
            context.getString(R.string.create_listing_move_photo_right, 2)
        )
  }

  @Test
  fun arrowsAreDisabledWhilePublishing() {
    setContent(CreateListingUiState(photos = photos(3), isPublishing = true))

    tile(C.Tag.create_listing_move_photo_right_ + 0).assertIsNotEnabled()
    tile(C.Tag.create_listing_move_photo_left_ + 2).assertIsNotEnabled()
  }

  @Test
  fun removeButtonIsDrawnAt24DpButTakesTapsWithin48Dp() {
    setContent(CreateListingUiState(photos = photos(3)))

    tile(C.Tag.create_listing_remove_photo_ + 1)
        .assertWidthIsEqualTo(24.dp)
        .assertHeightIsEqualTo(24.dp)
        .assertTouchWidthIsEqualTo(48.dp)
        .assertTouchHeightIsEqualTo(48.dp)
  }

  @Test
  fun removeButtonTakesATapJustOutsideItsDrawnCircle() {
    setContent(CreateListingUiState(photos = photos(3)))

    // 6 dp left of the 24 dp circle, inside the 48 dp square around it.
    tile(C.Tag.create_listing_remove_photo_ + 1).performTouchInput {
      click(Offset(-6.dp.toPx(), centerY))
    }

    assertEquals(listOf(1), removedIndexes)
  }

  @Test
  fun arrowsAreDrawnAt24Dp() {
    setContent(CreateListingUiState(photos = photos(3)))

    tile(C.Tag.create_listing_move_photo_right_ + 1)
        .assertWidthIsEqualTo(24.dp)
        .assertHeightIsEqualTo(24.dp)
  }

  @Test
  fun arrowsTakeTapsWithin48DpEvenPastTheTilesEdge() {
    setContent(CreateListingUiState(photos = photos(3)))

    tile(C.Tag.create_listing_move_photo_right_ + 0)
        .assertTouchWidthIsEqualTo(48.dp)
        .assertTouchHeightIsEqualTo(48.dp)
        // 6 dp right of the 24 dp arrow, so 2 dp past the tile's edge, in the gap before the next
        // photo.
        .performTouchInput { click(Offset(width + 6.dp.toPx(), centerY)) }

    assertEquals(listOf(0 to 1), moves)
  }

  @Test
  fun coverMarkShowsOnTheFirstPhotoOnly() {
    setContent(CreateListingUiState(photos = photos(3)))

    composeTestRule
        .onAllNodesWithTag(C.Tag.create_listing_cover_photo, useUnmergedTree = true)
        .assertCountEquals(1)
    val cover =
        node(C.Tag.create_listing_cover_photo)
            .assertTextEquals(context.getString(R.string.create_listing_cover_photo))
            .getUnclippedBoundsInRoot()
    val firstPhoto = node(C.Tag.create_listing_photo_ + 0).getUnclippedBoundsInRoot()
    assertTrue(cover.left >= firstPhoto.left && cover.right <= firstPhoto.right)
  }

  /** Shows the photos card alone, with [photos] and the text scaled by [fontScale]. */
  private fun setPhotosCard(photos: () -> List<String>, fontScale: Float = 1f) {
    composeTestRule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        PhotosCard(
            photos = photos(),
            canAddPhoto = true,
            missingPhotos = 0,
            showError = false,
            isPublishing = false,
            onAddPhoto = {},
            onRemovePhoto = {},
            onMovePhoto = { _, _ -> },
        )
      }
    }
  }

  @Test
  fun aMovedTileMovesWithItsPhoto() {
    var photos by mutableStateOf(listOf("a", "b", "c"))
    setPhotosCard({ photos })
    val tileOfA = node(C.Tag.create_listing_photo_ + 0).fetchSemanticsNode().id

    photos = listOf("b", "a", "c")

    // The same node, now second: Compose moved the tile instead of showing "b" in it.
    assertEquals(tileOfA, node(C.Tag.create_listing_photo_ + 1).fetchSemanticsNode().id)
  }

  @Test
  fun coverMarkStaysClearOfTheRemoveButtonAtALargeFontSize() {
    setPhotosCard({ photos(3) }, fontScale = 2f)

    val cover = node(C.Tag.create_listing_cover_photo).getUnclippedBoundsInRoot()
    val remove = node(C.Tag.create_listing_remove_photo_ + 0).getUnclippedBoundsInRoot()
    assertTrue(cover.right <= remove.left)
  }

  @Test
  fun photoHintShowsHowManyPhotosAreMissing() {
    setContent(CreateListingUiState(photos = photos(1)))

    val missing = Listing.MIN_PHOTOS - 1
    node(C.Tag.create_listing_photos_hint)
        .assertTextEquals(
            context.resources.getQuantityString(
                R.plurals.create_listing_missing_photos,
                missing,
                missing,
            )
        )
  }

  @Test
  fun photoHintDisappearsAtMinPhotos() {
    setContent(CreateListingUiState(photos = photos(Listing.MIN_PHOTOS)))

    node(C.Tag.create_listing_photos_hint).assertDoesNotExist()
  }

  @Test
  fun photoHintIsMarkedAsErrorAfterPublishWithTooFewPhotos() {
    setContent(CreateListingUiState(photos = photos(1), hasAttemptedPublish = true))

    node(C.Tag.create_listing_photos_hint)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
  }

  @Test
  fun photoHintIsNotMarkedAsErrorBeforePublish() {
    setContent(CreateListingUiState(photos = photos(1)))

    node(C.Tag.create_listing_photos_hint)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
  }

  @Test
  fun photoHintIsHiddenAfterPublishWithEnoughPhotos() {
    setContent(
        CreateListingUiState(photos = photos(Listing.MIN_PHOTOS), hasAttemptedPublish = true)
    )

    node(C.Tag.create_listing_photos_hint).assertDoesNotExist()
  }

  @Test
  fun cameraPermissionMessageShowsOnlyWhenRefused() {
    var granted by mutableStateOf<Boolean?>(false)
    composeTestRule.setContent { CameraPermissionMessage(granted) }

    node(C.Tag.create_listing_camera_permission_message)
        .assertTextEquals(context.getString(R.string.create_listing_camera_permission_denied))

    granted = true
    node(C.Tag.create_listing_camera_permission_message).assertDoesNotExist()

    granted = null
    node(C.Tag.create_listing_camera_permission_message).assertDoesNotExist()
  }

  @Test
  fun addPhotoTileIsHiddenAtMaxPhotos() {
    setContent(CreateListingUiState(photos = photos(Listing.MAX_PHOTOS)))

    tile(C.Tag.create_listing_photo_ + (Listing.MAX_PHOTOS - 1)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_add_photo).assertDoesNotExist()
  }
}
