// Made with Claude.

package com.swent.polyloop.ui.createlisting

import android.Manifest
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.ViewModelStore
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.location.FakeLocationRepository
import com.swent.polyloop.resources.C
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The camera layer over the form, and the camera's shutter flow. The preview needs a real camera,
 * which the CI emulator may not have, so photos are taken with a fake capture and an empty preview.
 */
@RunWith(AndroidJUnit4::class)
class CreateListingCameraTest {

  @get:Rule(order = 0) val permissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

  @get:Rule(order = 1) val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val viewModel =
      CreateListingViewModel(
          UnusedListingRepository(),
          FakeAuthRepository(),
          FakeConnectivityRepository(),
          FakeLocationRepository(),
      )

  private fun setContent() {
    composeTestRule.setContent {
      val uiState by viewModel.uiState.collectAsState()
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
          onPhotoTaken = viewModel::onPhotoTaken,
          onCloseCamera = viewModel::closeCamera,
          onCaptureFailed = {},
          onPublish = {},
      )
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  @Test
  fun cameraIsHiddenWhileClosed() {
    setContent()

    node(C.Tag.create_listing_camera).assertDoesNotExist()
  }

  @Test
  fun openCameraShowsTheCameraTheShutterAndTheCloseButton() {
    viewModel.openCamera()
    setContent()

    node(C.Tag.create_listing_camera).assertIsDisplayed()
    node(C.Tag.create_listing_camera_shutter).assertIsDisplayed()
    node(C.Tag.create_listing_camera_close).assertIsDisplayed()
  }

  @Test
  fun cameraShowsHowManyPhotosWereTaken() {
    viewModel.onPhotoTaken("a")
    viewModel.onPhotoTaken("b")
    viewModel.openCamera()
    setContent()

    node(C.Tag.create_listing_camera_count)
        .assertTextEquals(context.getString(R.string.create_listing_camera_count, 2, 10))
  }

  @Test
  fun createListingOpensTheBackCamera() {
    viewModel.openCamera()
    setContent()

    node(C.Tag.create_listing_camera)
        .assert(SemanticsMatcher.expectValue(CameraLensKey, CameraLens.BACK))
  }

  @Test
  fun closeButtonClosesTheCameraAndKeepsThePhotos() {
    viewModel.onPhotoTaken("a")
    viewModel.openCamera()
    setContent()

    node(C.Tag.create_listing_camera_close).performClick()

    composeTestRule.waitForIdle()
    assertFalse(viewModel.uiState.value.isCameraOpen)
    assertTrue(viewModel.uiState.value.photos == listOf("a"))
    node(C.Tag.create_listing_camera).assertDoesNotExist()
  }

  /** The screen rectangle of the node with [tag], whichever window it is in. */
  private fun screenRect(tag: String): Rect {
    val node = node(tag).fetchSemanticsNode()
    return Rect(node.positionOnScreen, node.size.toSize())
  }

  @Test
  fun cameraCoversThePublishBarAndTheForm() {
    viewModel.openCamera()
    setContent()

    // The camera is a separate window: the form behind it is still composed, but it lies entirely
    // under the camera, so the Publish button cannot be reached.
    val camera = screenRect(C.Tag.create_listing_camera)
    val publish = screenRect(C.Tag.create_listing_publish_button)
    val form = screenRect(C.Tag.create_listing_screen)
    listOf(publish, form).forEach { covered ->
      assertTrue(camera.left <= covered.left && camera.top <= covered.top)
      assertTrue(camera.right >= covered.right && camera.bottom >= covered.bottom)
    }
  }

  @Test
  fun backClosesTheCameraAndKeepsThePhotos() {
    viewModel.onPhotoTaken("a")
    viewModel.onPhotoTaken("b")
    viewModel.openCamera()
    setContent()
    node(C.Tag.create_listing_camera).assertIsDisplayed()

    Espresso.pressBack()

    composeTestRule.waitForIdle()
    assertFalse(viewModel.uiState.value.isCameraOpen)
    assertEquals(listOf("a", "b"), viewModel.uiState.value.photos)
    node(C.Tag.create_listing_camera).assertDoesNotExist()
  }

  @Test
  fun cameraClosesByItselfAtMaxPhotos() {
    repeat(Listing.MAX_PHOTOS) { viewModel.onPhotoTaken("photo$it") }
    viewModel.openCamera()
    setContent()

    composeTestRule.waitForIdle()
    assertFalse(viewModel.uiState.value.isCameraOpen)
    node(C.Tag.create_listing_camera).assertDoesNotExist()
  }

  /** A fake capture that records the file and lets the test decide when and how it ends. */
  private class FakeCapture {
    var file: File? = null
    var onSaved: () -> Unit = {}
    var onError: () -> Unit = {}
    var captures = 0

    fun capture(file: File, onSaved: () -> Unit, onError: () -> Unit) {
      captures++
      file.writeText("jpeg")
      this.file = file
      this.onSaved = onSaved
      this.onError = onError
    }
  }

  private fun setCameraContent(
      fake: FakeCapture,
      photoCount: Int = 0,
      onPhotoTaken: (String) -> Unit = {},
      onClose: () -> Unit = {},
      maxPhotos: Int = Listing.MAX_PHOTOS,
      onCaptureFailed: (String) -> Unit = {},
      fileDispatcher: CoroutineDispatcher = Dispatchers.Main,
      // Off unless a test needs the flash, so the result does not depend on the device's setting.
      animationsEnabled: Boolean = false,
  ) {
    composeTestRule.setContent {
      PolyLoopCameraContent(
          photoCount = photoCount,
          maxPhotos = maxPhotos,
          onPhotoTaken = onPhotoTaken,
          onClose = onClose,
          preview = { _, _, modifier -> Box(modifier) },
          capture = fake::capture,
          onCaptureFailed = onCaptureFailed,
          fileDispatcher = fileDispatcher,
          animationsEnabled = animationsEnabled,
      )
    }
  }

  /** Taps the shutter, lets the photo file be prepared, then pauses the test clock. */
  private fun tapShutterAndPauseTheClock() {
    node(C.Tag.create_listing_camera_shutter).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.mainClock.autoAdvance = false
  }

  /** Lets half of the flash's fade go by: the flash is still on screen. */
  private fun waitForHalfTheFlash() {
    composeTestRule.mainClock.advanceTimeBy(FLASH_DURATION_MS / 2L)
  }

  /**
   * Lets the flash run out. It is held for FLASH_HOLD_FRAMES frames before its fade starts, and the
   * camera reacts on the frame after the fade ends, hence the frames on top of its duration.
   */
  private fun waitForTheFlashToEnd() {
    composeTestRule.mainClock.advanceTimeBy(FLASH_DURATION_MS + 100L)
    composeTestRule.mainClock.advanceTimeByFrame()
  }

  @Test
  fun aSavedPhotoFlashesThePreviewForAMomentThenTheShutterWorksAgain() {
    val fake = FakeCapture()
    setCameraContent(fake, animationsEnabled = true)
    tapShutterAndPauseTheClock()
    node(C.Tag.create_listing_camera_flash).assertDoesNotExist()

    composeTestRule.runOnUiThread { fake.onSaved() }
    composeTestRule.mainClock.advanceTimeByFrame()

    node(C.Tag.create_listing_camera_flash).assertIsDisplayed()
    node(C.Tag.create_listing_camera_shutter).assertIsNotEnabled()
    waitForHalfTheFlash()
    node(C.Tag.create_listing_camera_flash).assertIsDisplayed()
    waitForTheFlashToEnd()
    node(C.Tag.create_listing_camera_flash).assertDoesNotExist()
    node(C.Tag.create_listing_camera_shutter).assertIsEnabled()
  }

  @Test
  fun aFailedPhotoShowsTheErrorWithoutAFlash() {
    val fake = FakeCapture()
    setCameraContent(fake, animationsEnabled = true)
    tapShutterAndPauseTheClock()

    composeTestRule.runOnUiThread { fake.onError() }
    composeTestRule.mainClock.advanceTimeByFrame()

    fake.file!!.delete()
    node(C.Tag.create_listing_camera_error).assertIsDisplayed()
    node(C.Tag.create_listing_camera_flash).assertDoesNotExist()
  }

  @Test
  fun withAnimationsOffASavedPhotoDoesNotFlash() {
    val fake = FakeCapture()
    val taken = mutableListOf<String>()
    setCameraContent(fake, onPhotoTaken = { taken.add(it) }, animationsEnabled = false)
    tapShutterAndPauseTheClock()

    composeTestRule.runOnUiThread { fake.onSaved() }
    composeTestRule.mainClock.advanceTimeByFrame()

    assertEquals(1, taken.size)
    node(C.Tag.create_listing_camera_flash).assertDoesNotExist()
    node(C.Tag.create_listing_camera_shutter).assertIsEnabled()
  }

  @Test
  fun aSinglePhotoCameraHandsThePhotoOverAtOnceAndClosesAfterItsFlash() {
    val fake = FakeCapture()
    val taken = mutableListOf<String>()
    var closed = false
    // As Edit profile and Handover: one photo, and the count they pass stays 0.
    setCameraContent(
        fake,
        maxPhotos = 1,
        onPhotoTaken = { taken.add(it) },
        onClose = { closed = true },
        animationsEnabled = true,
    )
    tapShutterAndPauseTheClock()

    composeTestRule.runOnUiThread { fake.onSaved() }
    composeTestRule.mainClock.advanceTimeByFrame()

    assertEquals(1, taken.size)
    assertFalse(closed)
    node(C.Tag.create_listing_camera_flash).assertIsDisplayed()
    node(C.Tag.create_listing_camera_shutter).assertIsNotEnabled()
    waitForHalfTheFlash()
    assertFalse(closed)
    waitForTheFlashToEnd()
    assertTrue(closed)
    node(C.Tag.create_listing_camera_shutter).assertIsNotEnabled()
  }

  @Test
  fun closingTheCameraDuringTheFlashKeepsThePhotoAndClosesItOnce() {
    val fake = FakeCapture()
    val taken = mutableListOf<String>()
    var closes = 0
    var showCamera by mutableStateOf(true)
    // As Edit profile and Handover: one photo, and the caller removes the camera when it closes.
    // Back does the same as the close button: the dialog's onDismissRequest is the same close.
    composeTestRule.setContent {
      if (showCamera) {
        PolyLoopCameraContent(
            photoCount = 0,
            maxPhotos = 1,
            onPhotoTaken = { taken.add(it) },
            onClose = {
              closes++
              showCamera = false
            },
            preview = { _, _, modifier -> Box(modifier) },
            capture = fake::capture,
            onCaptureFailed = {},
            fileDispatcher = Dispatchers.Main,
            animationsEnabled = true,
        )
      }
    }
    tapShutterAndPauseTheClock()
    composeTestRule.runOnUiThread { fake.onSaved() }
    composeTestRule.mainClock.advanceTimeByFrame()
    node(C.Tag.create_listing_camera_flash).assertIsDisplayed()

    node(C.Tag.create_listing_camera_close).performClick()
    composeTestRule.mainClock.advanceTimeByFrame()

    node(C.Tag.create_listing_camera).assertDoesNotExist()
    // The end of the flash it cut short does not close the camera a second time.
    waitForTheFlashToEnd()
    assertEquals(listOf(Uri.fromFile(fake.file).toString()), taken)
    assertEquals(1, closes)
  }

  @Test
  fun theCameraClosesAfterTheFlashOfTheLastPhoto() {
    val fake = FakeCapture()
    var photoCount by mutableIntStateOf(Listing.MAX_PHOTOS - 1)
    var closed = false
    composeTestRule.setContent {
      PolyLoopCameraContent(
          photoCount = photoCount,
          onPhotoTaken = { photoCount++ },
          onClose = { closed = true },
          preview = { _, _, modifier -> Box(modifier) },
          capture = fake::capture,
          onCaptureFailed = {},
          fileDispatcher = Dispatchers.Main,
          animationsEnabled = true,
      )
    }
    tapShutterAndPauseTheClock()

    composeTestRule.runOnUiThread { fake.onSaved() }
    composeTestRule.mainClock.advanceTimeByFrame()

    assertEquals(Listing.MAX_PHOTOS, photoCount)
    assertFalse(closed)
    node(C.Tag.create_listing_camera_flash).assertIsDisplayed()
    waitForTheFlashToEnd()
    assertTrue(closed)
  }

  @Test
  fun shutterTakesAPhotoInTheListingPhotosFolder() {
    val fake = FakeCapture()
    val taken = mutableListOf<String>()
    setCameraContent(fake, onPhotoTaken = { taken.add(it) })

    node(C.Tag.create_listing_camera_shutter).performClick()
    composeTestRule.runOnIdle { fake.onSaved() }

    composeTestRule.waitForIdle()
    assertEquals(1, taken.size)
    assertEquals("file://${fake.file!!.absolutePath}", taken[0])
    assertEquals(LISTING_PHOTOS_DIR, fake.file!!.parentFile!!.name)
  }

  /** Takes one photo with the shutter into [vm]; returns its file, written inside `filesDir`. */
  private fun takePhotoInto(vm: CreateListingViewModel): File {
    val fake = FakeCapture()
    setCameraContent(fake, onPhotoTaken = vm::onPhotoTaken)
    node(C.Tag.create_listing_camera_shutter).performClick()
    composeTestRule.runOnIdle { fake.onSaved() }
    composeTestRule.waitForIdle()
    val file = fake.file!!
    assertEquals(File(context.filesDir, LISTING_PHOTOS_DIR), file.parentFile)
    assertEquals(1, vm.uiState.value.photos.size)
    assertTrue(file.exists())
    return file
  }

  @Test
  fun removingATakenPhotoDeletesItsFile() {
    val vm =
        storedCreateListingViewModel(
            ViewModelStore(),
            UnusedListingRepository(),
            FakeAuthRepository(),
            FakeConnectivityRepository(),
            FakeLocationRepository(),
        )
    val file = takePhotoInto(vm)

    vm.onRemovePhoto(0)

    assertFalse(file.exists())
    assertTrue(vm.uiState.value.photos.isEmpty())
  }

  @Test
  fun clearingTheViewModelWithoutPublishingDeletesTheTakenPhotoFile() {
    val store = ViewModelStore()
    val vm =
        storedCreateListingViewModel(
            store,
            UnusedListingRepository(),
            FakeAuthRepository(),
            FakeConnectivityRepository(),
            FakeLocationRepository(),
        )
    val file = takePhotoInto(vm)

    store.clear()

    assertFalse(file.exists())
  }

  @Test
  fun shutterIsDisabledWhileAPhotoIsBeingSaved() {
    val fake = FakeCapture()
    setCameraContent(fake)
    node(C.Tag.create_listing_camera_shutter).assertIsEnabled()

    node(C.Tag.create_listing_camera_shutter).performClick()

    node(C.Tag.create_listing_camera_shutter).assertIsNotEnabled()
    composeTestRule.runOnIdle { fake.onSaved() }
    node(C.Tag.create_listing_camera_shutter).assertIsEnabled()
  }

  @Test
  fun twoTapsBeforeTheNextRecompositionTakeOnlyOnePhoto() {
    val fake = FakeCapture()
    val taken = mutableListOf<String>()
    setCameraContent(fake, onPhotoTaken = { taken.add(it) })
    val shutterClick =
        node(C.Tag.create_listing_camera_shutter)
            .fetchSemanticsNode()
            .config[SemanticsActions.OnClick]
            .action!!

    // Both taps run in one UI-thread block, so the shutter cannot be disabled in between.
    composeTestRule.runOnUiThread {
      shutterClick()
      shutterClick()
    }
    composeTestRule.runOnIdle { fake.onSaved() }

    composeTestRule.waitForIdle()
    assertEquals(1, fake.captures)
    assertEquals(1, taken.size)
  }

  @Test
  fun failedCaptureShowsTheErrorAndKeepsTheCameraOpen() {
    val fake = FakeCapture()
    var closed = false
    val taken = mutableListOf<String>()
    val failed = mutableListOf<String>()
    setCameraContent(
        fake,
        onPhotoTaken = { taken.add(it) },
        onClose = { closed = true },
        onCaptureFailed = { failed.add(it) },
    )
    node(C.Tag.create_listing_camera_error).assertDoesNotExist()

    node(C.Tag.create_listing_camera_shutter).performClick()
    composeTestRule.waitForIdle()
    assertTrue(fake.file!!.exists())
    composeTestRule.runOnIdle { fake.onError() }

    composeTestRule.waitForIdle()
    // The screen only reports the failure; deleting the file is the caller's job.
    assertEquals(listOf(Uri.fromFile(fake.file).toString()), failed)
    assertTrue(fake.file!!.exists())
    fake.file!!.delete()
    node(C.Tag.create_listing_camera_error).assertIsDisplayed()
    node(C.Tag.create_listing_camera).assertIsDisplayed()
    node(C.Tag.create_listing_camera_shutter).assertIsEnabled()
    assertFalse(closed)
    assertTrue(taken.isEmpty())
  }

  @Test
  fun aSinglePhotoCameraClosesByItselfOnceThePhotoIsTaken() {
    val fake = FakeCapture()
    var photoCount by mutableIntStateOf(0)
    var closed = false
    composeTestRule.setContent {
      PolyLoopCameraContent(
          photoCount = photoCount,
          maxPhotos = 1,
          onPhotoTaken = { photoCount++ },
          onClose = { closed = true },
          preview = { _, _, modifier -> Box(modifier) },
          capture = fake::capture,
          onCaptureFailed = {},
          fileDispatcher = Dispatchers.Main,
          animationsEnabled = false,
      )
    }

    node(C.Tag.create_listing_camera_shutter).performClick()
    composeTestRule.runOnIdle {
      assertFalse(closed)
      fake.onSaved()
    }

    composeTestRule.runOnIdle { assertTrue(closed) }
  }

  @Test
  fun aSinglePhotoCameraOpenedWithItsPhotoCannotTakeAnother() {
    var closed = false
    setCameraContent(FakeCapture(), photoCount = 1, maxPhotos = 1, onClose = { closed = true })

    node(C.Tag.create_listing_camera_shutter).assertIsNotEnabled()
    composeTestRule.runOnIdle { assertTrue(closed) }
  }

  @Test
  fun openingTheCameraDeletesStalePhotosExceptTheOnesTheFormHolds() {
    val held = staleFile(context, "held-${System.nanoTime()}.jpg")
    val notHeld = staleFile(context, "not-held-${System.nanoTime()}.jpg")
    try {
      viewModel.onPhotoTaken(Uri.fromFile(held).toString())
      viewModel.openCamera()
      setContent()

      composeTestRule.waitUntil(5_000) { !notHeld.exists() }
      composeTestRule.waitForIdle()
      assertTrue(held.exists())
    } finally {
      held.delete()
      notHeld.delete()
    }
  }

  /** Makes the photo folder impossible to create: a plain file sits where it should be. */
  private fun blockPhotoFolder(): File {
    val folder = File(context.filesDir, LISTING_PHOTOS_DIR)
    folder.deleteRecursively()
    folder.writeText("not a folder")
    return folder
  }

  @Test
  fun aFailedFilePreparationShowsTheErrorAndLetsTheUserTapAgain() {
    val folder = blockPhotoFolder()
    try {
      val fake = FakeCapture()
      setCameraContent(fake)

      node(C.Tag.create_listing_camera_shutter).performClick()

      composeTestRule.waitForIdle()
      node(C.Tag.create_listing_camera_error).assertIsDisplayed()
      node(C.Tag.create_listing_camera_shutter).assertIsEnabled()
      assertEquals(0, fake.captures)

      // The folder works again: a new tap takes the photo and clears the error.
      folder.delete()
      node(C.Tag.create_listing_camera_shutter).performClick()
      composeTestRule.waitForIdle()
      assertEquals(1, fake.captures)
      node(C.Tag.create_listing_camera_error).assertDoesNotExist()
    } finally {
      folder.deleteRecursively()
    }
  }

  /** The camera the fake preview was last shown with. */
  private var previewLens: CameraLens? = null

  /**
   * Shows the camera with a fake preview that records its camera in [previewLens] and fails to
   * start [failingLens], and a count that follows the photos taken, from [photoCount].
   */
  private fun setSwitchableCameraContent(
      fake: FakeCapture,
      photoCount: MutableIntState = mutableIntStateOf(0),
      initialLens: CameraLens = CameraLens.BACK,
      failingLens: CameraLens? = null,
  ) {
    composeTestRule.setContent {
      PolyLoopCameraContent(
          photoCount = photoCount.intValue,
          onPhotoTaken = { photoCount.intValue++ },
          onClose = {},
          preview = { lens, onBindError, modifier ->
            SideEffect { previewLens = lens }
            if (lens == failingLens) LaunchedEffect(lens) { onBindError() }
            Box(modifier)
          },
          capture = fake::capture,
          onCaptureFailed = {},
          initialLens = initialLens,
          canSwitchCamera = true,
          fileDispatcher = Dispatchers.Main,
          animationsEnabled = false,
      )
    }
  }

  /** Takes one photo with the fake capture. */
  private fun takePhoto(fake: FakeCapture) {
    node(C.Tag.create_listing_camera_shutter).performClick()
    composeTestRule.runOnIdle { fake.onSaved() }
    composeTestRule.waitForIdle()
    fake.file?.delete()
  }

  @Test
  fun theCameraOpensOnTheCameraItIsGiven() {
    setSwitchableCameraContent(FakeCapture(), initialLens = CameraLens.FRONT)

    composeTestRule.runOnIdle { assertEquals(CameraLens.FRONT, previewLens) }
    node(C.Tag.create_listing_camera)
        .assert(SemanticsMatcher.expectValue(CameraLensKey, CameraLens.FRONT))
  }

  @Test
  fun withOneCameraThereIsNoSwitchButton() {
    setCameraContent(FakeCapture())

    node(C.Tag.create_listing_camera_switch).assertDoesNotExist()
  }

  @Test
  fun aSwitchShowsTheOtherCameraAndKeepsThePhotosAndTheCount() {
    val fake = FakeCapture()
    val photoCount = mutableIntStateOf(2)
    setSwitchableCameraContent(fake, photoCount)
    takePhoto(fake)

    node(C.Tag.create_listing_camera_switch).performClick()

    composeTestRule.runOnIdle { assertEquals(CameraLens.FRONT, previewLens) }
    assertEquals(3, photoCount.intValue)
    node(C.Tag.create_listing_camera_count)
        .assertTextEquals(context.getString(R.string.create_listing_camera_count, 3, 10))
    // The other camera takes photos too, counted after the ones already taken.
    takePhoto(fake)
    node(C.Tag.create_listing_camera_count)
        .assertTextEquals(context.getString(R.string.create_listing_camera_count, 4, 10))
    // Switching again goes back to the first camera.
    node(C.Tag.create_listing_camera_switch).performClick()
    composeTestRule.runOnIdle { assertEquals(CameraLens.BACK, previewLens) }
  }

  @Test
  fun aCameraThatFailsToStartAfterASwitchShowsTheErrorUntilTheNextSwitch() {
    setSwitchableCameraContent(FakeCapture(), failingLens = CameraLens.FRONT)
    node(C.Tag.create_listing_camera_error).assertDoesNotExist()

    node(C.Tag.create_listing_camera_switch).performClick()

    node(C.Tag.create_listing_camera_error)
        .assertTextEquals(context.getString(R.string.create_listing_camera_error))
    node(C.Tag.create_listing_camera_switch).assertIsEnabled().performClick()
    node(C.Tag.create_listing_camera_error).assertDoesNotExist()
    composeTestRule.runOnIdle { assertEquals(CameraLens.BACK, previewLens) }
  }

  @Test
  fun theSwitchIsDisabledWhileAPhotoIsBeingSaved() {
    val fake = FakeCapture()
    setSwitchableCameraContent(fake)

    node(C.Tag.create_listing_camera_shutter).performClick()

    node(C.Tag.create_listing_camera_switch).assertIsNotEnabled()
    composeTestRule.runOnIdle { fake.onSaved() }
    node(C.Tag.create_listing_camera_switch).assertIsEnabled()
    fake.file?.delete()
  }

  @Test
  fun aSwitchTappedInTheSameFrameAsTheShutterKeepsTheCamera() {
    val fake = FakeCapture()
    setSwitchableCameraContent(fake)
    val shutter = clickOf(C.Tag.create_listing_camera_shutter)
    val switch = clickOf(C.Tag.create_listing_camera_switch)

    // Both taps land before the next recomposition can disable the switch.
    composeTestRule.runOnUiThread {
      shutter()
      switch()
    }

    composeTestRule.runOnIdle { assertEquals(CameraLens.BACK, previewLens) }
    composeTestRule.runOnIdle { fake.onSaved() }
    composeTestRule.waitForIdle()
    fake.file?.delete()
    node(C.Tag.create_listing_camera_error).assertDoesNotExist()
  }

  /** The click action of the node tagged [tag], to call it outside a recomposition. */
  private fun clickOf(tag: String): () -> Unit {
    val action = node(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action
    return { action?.invoke() }
  }

  @Test
  fun closingTheCameraWhileTheFileIsPreparedStartsNoCapture() {
    val queued = mutableListOf<Runnable>()
    val manual =
        object : CoroutineDispatcher() {
          override fun dispatch(context: CoroutineContext, block: Runnable) {
            queued += block
          }
        }
    val fake = FakeCapture()
    var showCamera by mutableStateOf(true)
    composeTestRule.setContent {
      if (showCamera) {
        PolyLoopCameraContent(
            photoCount = 0,
            onPhotoTaken = {},
            onClose = {},
            preview = { _, _, modifier -> Box(modifier) },
            capture = fake::capture,
            onCaptureFailed = {},
            fileDispatcher = manual,
        )
      }
    }
    node(C.Tag.create_listing_camera_shutter).performClick()
    composeTestRule.waitForIdle()

    composeTestRule.runOnIdle { showCamera = false }
    composeTestRule.waitForIdle()
    // The preparation (and the opening cleanup) finishes only now, after the camera is gone.
    while (queued.isNotEmpty()) queued.removeAt(0).run()
    composeTestRule.waitForIdle()

    assertEquals(0, fake.captures)
  }
}
