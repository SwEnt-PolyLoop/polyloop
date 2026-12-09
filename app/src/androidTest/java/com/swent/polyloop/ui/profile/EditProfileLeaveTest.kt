// Made with Claude.

package com.swent.polyloop.ui.profile

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.navigation.LeaveGuard
import com.swent.polyloop.ui.navigation.LocalLeaveGuard
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Leaving Edit profile: Back and the app's own navigation ask first once the form changed. */
@RunWith(AndroidJUnit4::class)
class EditProfileLeaveTest {

  @get:Rule val composeTestRule = createComposeRule()

  /** Stands in for the app's guard, which the drawer and the top bar go through. */
  private val guard = LeaveGuard()

  private lateinit var backDispatcher: OnBackPressedDispatcher

  /** How many times the screen asked to go back. */
  private var wentBack = 0

  private val profiles = FakeProfileRepository(listOf(UserProfile(uid = "me", name = "John")))
  private val auth =
      FakeAuthRepository(signedInUser = AuthUser(uid = "me", email = "john@epfl.ch", name = "John"))
  private val viewModel by lazy {
    EditProfileViewModel(profiles, auth, FakeConnectivityRepository())
  }

  private fun setScreen() {
    composeTestRule.setContent {
      backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
      CompositionLocalProvider(LocalLeaveGuard provides guard) {
        EditProfileScreen(viewModel = viewModel, onSaved = {}, onNavigateBack = { wentBack++ })
      }
    }
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodesWithTag(C.Tag.edit_profile_name_field)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun typeName() {
    node(C.Tag.edit_profile_name_field).performTextReplacement("Johnny")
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
  fun anUntouchedProfileLetsTheAppLeaveAtOnce() {
    setScreen()

    val left = leaveThroughTheApp()

    assertTrue(left())
    node(C.Tag.discard_dialog).assertDoesNotExist()
  }

  @Test
  fun backOnAChangedNameAsksAboutTheChanges() {
    setScreen()
    typeName()

    pressBack()

    node(C.Tag.discard_dialog).assertIsDisplayed()
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    composeTestRule
        .onNodeWithText(context.getString(R.string.edit_profile_discard_title))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(context.getString(R.string.edit_profile_discard_text))
        .assertIsDisplayed()
    assertEquals(0, wentBack)
  }

  @Test
  fun keepEditingClosesTheDialogAndKeepsTheName() {
    setScreen()
    typeName()
    pressBack()

    node(C.Tag.discard_dialog_keep_editing).performClick()

    node(C.Tag.discard_dialog).assertDoesNotExist()
    assertEquals(0, wentBack)
    assertEquals("Johnny", viewModel.uiState.value.name)
  }

  @Test
  fun discardAfterBackGoesBackWithoutSaving() {
    setScreen()
    typeName()
    pressBack()

    node(C.Tag.discard_dialog_confirm).performClick()

    assertEquals(1, wentBack)
    node(C.Tag.discard_dialog).assertDoesNotExist()
    assertEquals("John", profiles.profiles.single { it.uid == "me" }.name)
  }

  @Test
  fun theAppsNavigationWithATypedPasswordWaitsForDiscard() {
    setScreen()
    node(C.Tag.edit_profile_change_password_button).performScrollTo().performClick()
    node(C.Tag.edit_profile_current_password_field).performScrollTo().performTextReplacement("x")

    val left = leaveThroughTheApp()

    assertFalse(left())
    node(C.Tag.discard_dialog).assertIsDisplayed()
    node(C.Tag.discard_dialog_confirm).performClick()
    assertTrue(left())
    // The app's own navigation, not Back.
    assertEquals(0, wentBack)
  }

  @Test
  fun theAppsNavigationIsDroppedOnKeepEditing() {
    setScreen()
    typeName()
    val left = leaveThroughTheApp()

    node(C.Tag.discard_dialog_keep_editing).performClick()

    assertFalse(left())
    assertEquals("Johnny", viewModel.uiState.value.name)
  }

  @Test
  fun whileSavingNothingLeavesAndNothingAsks() {
    setScreen()
    typeName()
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate
    try {
      node(C.Tag.edit_profile_save_button).performScrollTo().performClick()
      composeTestRule.waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.isSaving }

      pressBack()
      val left = leaveThroughTheApp()

      assertEquals(0, wentBack)
      assertFalse(left())
      node(C.Tag.discard_dialog).assertDoesNotExist()
    } finally {
      gate.complete(Unit)
    }
  }
}
