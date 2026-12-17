// Made with Claude.

package com.swent.polyloop.ui.handover

import android.Manifest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.handover.FakeHandoverRepository
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.createlisting.CameraLens
import com.swent.polyloop.ui.createlisting.CameraLensKey
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The in-app camera on Handover, with the camera permission granted. No photo is taken: the preview
 * needs a real camera, which the CI emulator may not have, so only the controls are checked.
 */
@RunWith(AndroidJUnit4::class)
class HandoverCameraTest {

  @get:Rule(order = 0) val permissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

  @get:Rule(order = 1) val composeTestRule = createComposeRule()

  private val pickupDay = LocalDate.of(2026, 10, 6)

  private var closes = 0

  private fun photo(n: Int) =
      HandoverPhoto(
          "p$n",
          "borrower",
          HandoverPhase.PICKUP,
          Instant.parse("2026-10-06T10:00:00Z").plusSeconds(60L * n),
          "https://example.com/p$n.jpg",
      )

  private fun setContent(
      isCameraOpen: Boolean,
      photos: List<HandoverPhoto> = emptyList(),
      addingPhotos: List<PhotoFile> = emptyList(),
  ) {
    composeTestRule.setContent {
      HandoverContent(
          uiState =
              HandoverUiState(
                  isLoading = false,
                  phase = HandoverPhase.PICKUP,
                  pickupDate = pickupDay,
                  serverToday = pickupDay,
                  isCameraOpen = isCameraOpen,
                  photos = photos,
                  addingPhotos = addingPhotos,
              ),
          onRetry = {},
          onAddPhoto = {},
          onRetryUpload = {},
          onCloseCamera = { closes++ },
      )
    }
  }

  @Test
  fun theCameraIsHiddenWhileClosed() {
    setContent(isCameraOpen = false)

    composeTestRule.onNodeWithTag(C.Tag.create_listing_camera).assertDoesNotExist()
  }

  @Test
  fun anOpenCameraShowsItsShutterAndClosesWithItsCloseButton() {
    setContent(isCameraOpen = true)

    composeTestRule.onNodeWithTag(C.Tag.create_listing_camera_shutter).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_camera_close).performClick()
    assertEquals(1, closes)
  }

  @Test
  fun theCameraCountsThePhotosTakenAndThoseStillBeingAddedOutOfTwenty() {
    val adding = listOf(PhotoFile("file:///a.jpg", HandoverPhase.PICKUP))
    setContent(isCameraOpen = true, photos = List(3) { photo(it) }, addingPhotos = adding)

    val context = InstrumentationRegistry.getInstrumentation().targetContext
    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_camera_count)
        .assertTextEquals(context.getString(R.string.create_listing_camera_count, 4, 20))
    assertEquals(0, closes)
  }

  @Test
  fun theCameraClosesByItselfAtTwentyPhotos() {
    setContent(isCameraOpen = true, photos = List(HandoverPhoto.MAX_PHOTOS) { photo(it) })

    composeTestRule.waitForIdle()
    assertEquals(1, closes)
  }

  @Test
  fun handoverOpensTheBackCamera() {
    setContent(isCameraOpen = true)

    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_camera)
        .assert(SemanticsMatcher.expectValue(CameraLensKey, CameraLens.BACK))
  }

  @Test
  fun tappingACameraTileOpensTheCameraAndHandoverClosesItOnClose() {
    val rental =
        Rental(
            id = "rental1",
            listingId = "listing1",
            listingTitle = "Camping tent",
            ownerId = "owner",
            ownerName = "Mara",
            borrowerId = "borrower",
            borrowerName = "Loca",
            startDate = pickupDay,
            endDate = pickupDay.plusDays(2),
            status = RentalStatus.ACCEPTED,
            pricePerDay = 15,
            totalPrice = 45,
            pickupArea = "Ecublens",
            dropOffArea = "Renens",
            createdAt = Instant.parse("2026-10-01T09:30:00Z"),
        )
    // The server's day is the pickup day.
    val rentals = FakeRentalRepository(listOf(rental))
    rentals.serverNow = pickupDay.atTime(12, 0).atZone(ZoneId.of("Europe/Zurich")).toInstant()
    val viewModel =
        HandoverViewModel(
            rental.id,
            rentals,
            FakeHandoverRepository(currentUid = "borrower"),
            FakeDisputeRepository(currentUid = { "borrower" }),
            FakeAuthRepository(signedInUser = AuthUser("borrower", "loca@epfl.ch", "Loca")),
            FakeConnectivityRepository(),
            ServerClock(rentals, InMemoryServerClockStore(), bootCount = { 0 }),
        )
    composeTestRule.setContent { HandoverScreen(viewModel) }
    // The server's day is read off the main thread, so the camera tiles come once it is known.
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(C.Tag.handover_add_photo).fetchSemanticsNodes().isNotEmpty()
    }

    composeTestRule.onAllNodesWithTag(C.Tag.handover_add_photo)[0].performClick()

    composeTestRule.onNodeWithTag(C.Tag.create_listing_camera_shutter).assertIsDisplayed()
    // The close button calls the camera's onClose, which the camera also calls by itself at 20
    // photos: Handover must close the camera then.
    composeTestRule.onNodeWithTag(C.Tag.create_listing_camera_close).performClick()
    composeTestRule.onNodeWithTag(C.Tag.create_listing_camera).assertDoesNotExist()
  }
}
