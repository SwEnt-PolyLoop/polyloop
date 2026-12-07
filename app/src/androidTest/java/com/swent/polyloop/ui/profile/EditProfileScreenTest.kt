// Made with Claude.

package com.swent.polyloop.ui.profile

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.createlisting.CameraLens
import com.swent.polyloop.ui.createlisting.CameraLensKey
import com.swent.polyloop.ui.createlisting.staleFile
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Edit profile screen, through a real [EditProfileViewModel] with fake repositories, and its
 * stateless content for states that are hard to reach. No photo is taken: the camera preview needs
 * a real camera, which the CI emulator may not have.
 */
@RunWith(AndroidJUnit4::class)
class EditProfileScreenTest {

  @get:Rule(order = 0) val permissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

  @get:Rule(order = 1) val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val john = UserProfile(uid = "me", name = "John")
  private val profiles = FakeProfileRepository(listOf(john))
  private val auth =
      FakeAuthRepository(signedInUser = AuthUser(uid = "me", email = "john@epfl.ch", name = "John"))
  private val connectivity = FakeConnectivityRepository()
  private val viewModel by lazy { EditProfileViewModel(profiles, auth, connectivity) }

  private var savedCalls = 0
  private var takePhotoClicks = 0
  private var retryClicks = 0
  private val files = mutableListOf<File>()

  @After
  fun tearDown() {
    files.forEach { it.delete() }
  }

  private lateinit var backDispatcher: OnBackPressedDispatcher

  /** Shows the screen backed by the real ViewModel. */
  private fun showScreen() {
    composeTestRule.setContent {
      backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
      PolyLoopTheme { EditProfileScreen(viewModel = viewModel, onSaved = { savedCalls++ }) }
    }
  }

  /** Shows only the stateless content in [state]. */
  private fun showContent(state: EditProfileUiState, cameraPermissionGranted: Boolean? = null) {
    composeTestRule.setContent {
      PolyLoopTheme {
        EditProfileContent(
            uiState = state,
            onNameChange = {},
            onTakePhoto = { takePhotoClicks++ },
            onPhotoTaken = {},
            onCloseCamera = {},
            onCaptureFailed = {},
            onSave = {},
            onRetry = { retryClicks++ },
            onSaved = { savedCalls++ },
            cameraPermissionGranted = cameraPermissionGranted,
        )
      }
    }
  }

  private val loaded = EditProfileUiState(name = "John", isLoading = false)

  /** A real JPEG in the cache filled with [color], like a photo from the camera, as a file Uri. */
  private fun photoFile(color: Int = Color.RED): String {
    val file = File(context.cacheDir, "edit-profile-${UUID.randomUUID()}.jpg")
    file.outputStream().use {
      Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888)
          .apply { eraseColor(color) }
          .compress(Bitmap.CompressFormat.JPEG, 80, it)
    }
    files += file
    return Uri.fromFile(file).toString()
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  // ---------- loading ----------

  @Test
  fun loadingShowsASpinnerInTheMiddle() {
    showContent(EditProfileUiState())

    node(C.Tag.edit_profile_loading).assertIsDisplayed()
    node(C.Tag.edit_profile_name_field).assertDoesNotExist()
    val screen = node(C.Tag.edit_profile_screen).fetchSemanticsNode().boundsInRoot
    val spinner = node(C.Tag.edit_profile_loading).fetchSemanticsNode().boundsInRoot
    assertEquals(screen.center.x, spinner.center.x, 1f)
  }

  @Test
  fun aFailedLoadShowsTheErrorAndRetry() {
    showContent(EditProfileUiState(isLoading = false, loadFailed = true))

    node(C.Tag.edit_profile_load_error)
        .assertTextEquals(context.getString(R.string.edit_profile_load_error))
    node(C.Tag.edit_profile_retry_button).performClick()

    composeTestRule.runOnIdle { assertEquals(1, retryClicks) }
    node(C.Tag.edit_profile_save_button).assertDoesNotExist()
  }

  @Test
  fun theLoadedProfileFillsTheForm() {
    showScreen()

    node(C.Tag.edit_profile_name_field).assertTextContains("John")
    node(C.Tag.profile_avatar).assertTextEquals("J")
    node(C.Tag.edit_profile_take_photo_button).assertIsEnabled()
    node(C.Tag.edit_profile_save_button).assertIsEnabled()
  }

  // ---------- saving ----------

  @Test
  fun savingANewNameSavesItAndGoesBack() {
    showScreen()

    node(C.Tag.edit_profile_name_field).performTextReplacement("Johnny")
    node(C.Tag.edit_profile_save_button).performClick()

    composeTestRule.runOnIdle {
      assertEquals("Johnny", profiles.profiles.single().name)
      assertEquals(1, savedCalls)
    }
  }

  @Test
  fun aBlankNameShowsTheErrorAndSavesNothing() {
    showScreen()

    node(C.Tag.edit_profile_name_field).performTextReplacement("   ")
    node(C.Tag.edit_profile_save_button).performClick()

    // The supporting text is merged into the field's node, so it is looked up unmerged.
    composeTestRule
        .onNodeWithTag(C.Tag.edit_profile_name_error, useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.edit_profile_name_required))
    composeTestRule.runOnIdle {
      assertEquals(john, profiles.profiles.single())
      assertEquals(0, savedCalls)
    }
  }

  @Test
  fun theNameStopsAtTheLimitWithACounter() {
    showScreen()
    assertNameCounter(john.name.length)

    node(C.Tag.edit_profile_name_field)
        .performTextReplacement("a".repeat(UserProfile.MAX_NAME_LENGTH + 5))
    node(C.Tag.edit_profile_save_button).performClick()

    assertNameCounter(UserProfile.MAX_NAME_LENGTH)
    composeTestRule.runOnIdle {
      assertEquals("a".repeat(UserProfile.MAX_NAME_LENGTH), profiles.profiles.single().name)
    }
  }

  /** Checks that the name's counter shows [used] characters out of the limit. */
  private fun assertNameCounter(used: Int) {
    // The supporting text is merged into the field's node, so it is looked up unmerged.
    composeTestRule
        .onNodeWithTag(C.Tag.edit_profile_name_counter, useUnmergedTree = true)
        .assertTextEquals(
            context.getString(R.string.name_character_count, used, UserProfile.MAX_NAME_LENGTH)
        )
  }

  @Test
  fun aFailedSaveShowsTheErrorAndKeepsTheName() {
    showScreen()
    profiles.failure = IllegalStateException("offline")

    node(C.Tag.edit_profile_name_field).performTextReplacement("Johnny")
    node(C.Tag.edit_profile_save_button).performClick()

    node(C.Tag.edit_profile_save_error)
        .assertTextEquals(context.getString(R.string.edit_profile_save_error))
    node(C.Tag.edit_profile_name_field).assertTextContains("Johnny")
    node(C.Tag.edit_profile_save_button).assertIsEnabled()
    composeTestRule.runOnIdle { assertEquals(0, savedCalls) }
  }

  @Test
  fun backDoesNothingWhileSaving() {
    showScreen()
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate
    try {
      node(C.Tag.edit_profile_save_button).performClick()
      node(C.Tag.edit_profile_saving).assertIsDisplayed()

      // Through the dispatcher, as in CheckInboxScreenTest: Espresso.pressBack() waits for focus.
      composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }

      node(C.Tag.edit_profile_screen).assertIsDisplayed()
      composeTestRule.runOnIdle { assertTrue(viewModel.uiState.value.isSaving) }
    } finally {
      gate.complete(Unit)
    }
    composeTestRule.runOnIdle { assertEquals(1, savedCalls) }
  }

  @Test
  fun whileSavingTheFormIsDisabledAndShowsASpinner() {
    showContent(loaded.copy(isSaving = true))

    node(C.Tag.edit_profile_saving).assertIsDisplayed()
    node(C.Tag.edit_profile_save_button).assertIsNotEnabled()
    node(C.Tag.edit_profile_name_field).assertIsNotEnabled()
    node(C.Tag.edit_profile_take_photo_button).assertIsNotEnabled()
  }

  // ---------- photo ----------

  @Test
  fun takePhotoAsksForTheCamera() {
    showContent(loaded)

    node(C.Tag.edit_profile_take_photo_button).performClick()

    composeTestRule.runOnIdle { assertEquals(1, takePhotoClicks) }
  }

  @Test
  fun aRefusedCameraPermissionShowsHowToAllowIt() {
    showContent(loaded, cameraPermissionGranted = false)

    node(C.Tag.create_listing_camera_permission_message)
        .assertTextEquals(context.getString(R.string.create_listing_camera_permission_denied))
  }

  @Test
  fun theNewPhotoReplacesTheSavedOneInTheAvatar() {
    showContent(loaded.copy(photoUrl = photoFile(Color.BLUE), newPhotoUri = photoFile(Color.RED)))

    // The centre of the avatar turns red (the new photo), never staying blue (the saved one).
    composeTestRule.waitUntil(5_000) {
      val image = node(C.Tag.profile_avatar_photo).captureToImage().asAndroidBitmap()
      val pixel = image.getPixel(image.width / 2, image.height / 2)
      Color.red(pixel) > 200 && Color.blue(pixel) < 80
    }
  }

  @Test
  fun theCameraOpensForASinglePhotoWithoutCount() {
    showScreen()
    composeTestRule.runOnIdle { viewModel.openCamera() }

    node(C.Tag.create_listing_camera).assertIsDisplayed()
    node(C.Tag.create_listing_camera_shutter).assertIsEnabled()
    node(C.Tag.create_listing_camera_count).assertDoesNotExist()
  }

  @Test
  fun theCameraOpensOnTheFrontCamera() {
    showScreen()
    composeTestRule.runOnIdle { viewModel.openCamera() }

    // The test emulators have both cameras, or none on CI. Only a phone with a back camera and no
    // front one would open on the back camera.
    node(C.Tag.create_listing_camera)
        .assert(SemanticsMatcher.expectValue(CameraLensKey, CameraLens.FRONT))
  }

  @Test
  fun theCloseButtonClosesTheCamera() {
    showScreen()
    composeTestRule.runOnIdle { viewModel.openCamera() }

    node(C.Tag.create_listing_camera_close).performClick()

    node(C.Tag.create_listing_camera).assertDoesNotExist()
    composeTestRule.runOnIdle { assertFalse(viewModel.uiState.value.isCameraOpen) }
  }

  @Test
  fun aPhotoTakenIsSavedWithTheNameOnceTheCameraCloses() {
    showScreen()
    composeTestRule.runOnIdle { viewModel.openCamera() }
    val photo = photoFile()

    // As the camera does: the photo first, then the close once its flash is over.
    composeTestRule.runOnIdle {
      viewModel.onPhotoTaken(photo)
      viewModel.closeCamera()
    }
    node(C.Tag.create_listing_camera).assertDoesNotExist()
    node(C.Tag.edit_profile_save_button).performClick()

    composeTestRule.runOnIdle {
      assertEquals(listOf("me" to photo), profiles.uploadedPhotos)
      assertEquals(FakeProfileRepository.uploadedUrl(photo), profiles.profiles.single().photoUrl)
      assertEquals(1, savedCalls)
    }
  }

  @Test
  fun openingTheCameraKeepsTheNewPhotoNotSavedYetAndDeletesOtherStalePhotos() {
    val held = staleFile(context, "held-${System.nanoTime()}.jpg")
    val notHeld = staleFile(context, "not-held-${System.nanoTime()}.jpg")
    try {
      showScreen()
      composeTestRule.runOnIdle {
        viewModel.onPhotoTaken(Uri.fromFile(held).toString())
        viewModel.openCamera()
      }

      composeTestRule.waitUntil(5_000) { !notHeld.exists() }
      composeTestRule.waitForIdle()
      assertTrue(held.exists())
    } finally {
      held.delete()
      notHeld.delete()
    }
  }

  // ---------- change password ----------

  /** The node, scrolled into view: the password form sits under "Save". */
  private fun shown(tag: String) = node(tag).performScrollTo()

  private fun type(tag: String, text: String) = shown(tag).performTextReplacement(text)

  /**
   * Opens the form on the real screen and types [new] twice, after the current password. Shows the
   * screen first unless [screenShown].
   */
  private fun fillPasswordForm(
      new: String = "NewSecret2!",
      again: String = new,
      screenShown: Boolean = false,
  ) {
    if (!screenShown) showScreen()
    shown(C.Tag.edit_profile_change_password_button).performClick()
    type(C.Tag.edit_profile_current_password_field, "OldSecret1!")
    type(C.Tag.edit_profile_new_password_field, new)
    type(C.Tag.edit_profile_password_confirmation_field, again)
  }

  @Test
  fun aWeakOrMismatchedNewPasswordShowsWhyAndCannotBeSent() {
    fillPasswordForm(new = "Newsecret", again = "Newsecret2")

    // Both sit under their field, inside its semantics node.
    composeTestRule
        .onNodeWithTag(C.Tag.auth_password_rules_header, useUnmergedTree = true)
        .assertExists()
    composeTestRule
        .onNodeWithTag(C.Tag.auth_password_special_characters, useUnmergedTree = true)
        .assertExists()
    composeTestRule
        .onNodeWithTag(C.Tag.edit_profile_password_mismatch, useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.edit_profile_password_mismatch))
    shown(C.Tag.edit_profile_password_send_button).assertIsNotEnabled()
  }

  @Test
  fun aValidChangeIsSentThenTheFormClosesAndSaysItWorked() {
    fillPasswordForm()

    shown(C.Tag.edit_profile_password_send_button).assertIsEnabled().performClick()

    composeTestRule.runOnIdle {
      assertTrue(auth.calls.contains("changePassword(OldSecret1!, NewSecret2!)"))
    }
    shown(C.Tag.edit_profile_password_changed)
        .assertTextEquals(context.getString(R.string.edit_profile_password_changed))
    node(C.Tag.edit_profile_current_password_field).assertDoesNotExist()
    node(C.Tag.offline_banner).assertDoesNotExist()
  }

  @Test
  fun backDoesNothingWhileThePasswordIsSent() {
    val gate = CompletableDeferred<Unit>()
    auth.gate = gate
    fillPasswordForm()
    try {
      shown(C.Tag.edit_profile_password_send_button).performClick()
      shown(C.Tag.edit_profile_password_sending).assertIsDisplayed()
      node(C.Tag.edit_profile_password_cancel_button).assertIsNotEnabled()
      composeTestRule
          .onAllNodesWithContentDescription(context.getString(R.string.edit_profile_show_password))
          .assertAll(isNotEnabled())

      composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }

      composeTestRule.runOnIdle { assertTrue(viewModel.uiState.value.password.isChanging) }
    } finally {
      gate.complete(Unit)
    }
  }

  @Test
  fun theEyeButtonShowsThenHidesAPassword() {
    showContent(loaded.copy(password = PasswordChangeState(isOpen = true)))
    val show = context.getString(R.string.edit_profile_show_password)
    val hide = context.getString(R.string.edit_profile_hide_password)

    composeTestRule.onAllNodesWithContentDescription(show)[0].performClick()
    composeTestRule.onNodeWithContentDescription(hide).performClick()

    composeTestRule.onAllNodesWithContentDescription(show).assertCountEquals(3)
  }

  @Test
  fun aWrongCurrentPasswordAndAnyOtherErrorShowTheirOwnMessage() {
    var form by
        mutableStateOf(PasswordChangeState(isOpen = true, error = AuthError.WRONG_CREDENTIALS))
    composeTestRule.setContent {
      PolyLoopTheme {
        EditProfileContent(
            uiState = loaded.copy(password = form),
            onNameChange = {},
            onTakePhoto = {},
            onPhotoTaken = {},
            onCloseCamera = {},
            onCaptureFailed = {},
            onSave = {},
            onRetry = {},
            onSaved = {},
        )
      }
    }
    shown(C.Tag.edit_profile_password_error)
        .assertTextEquals(context.getString(R.string.edit_profile_wrong_current_password))

    form = form.copy(error = AuthError.NETWORK)

    shown(C.Tag.edit_profile_password_error)
        .assertTextEquals(context.getString(R.string.auth_error_network))
  }

  @Test
  fun offlineTheBannerShowsAndAValidPasswordCannotBeSent() {
    connectivity.setOnline(false)
    showScreen()
    // Checked before typing: in the test's window, unlike the app's, the keyboard pans the screen
    // up and hides the top of it.
    node(C.Tag.offline_banner).assertIsDisplayed()

    fillPasswordForm(screenShown = true)

    shown(C.Tag.edit_profile_password_send_button).assertIsNotEnabled()
  }
}
