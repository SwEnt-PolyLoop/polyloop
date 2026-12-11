// Made with ChatGPT and Claude.

package com.swent.polyloop.ui.authentication

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI tests for AuthScreen. No Firebase, network, sleeps or coordinate-based gestures. */
@RunWith(AndroidJUnit4::class)
class AuthScreenTest {
  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private lateinit var repository: FakeAuthRepository
  private lateinit var profileRepository: FakeProfileRepository
  private lateinit var viewModel: AuthViewModel

  // Owns the ViewModel so tearDown can clear it and stop the resend countdown.
  private val viewModelStore = ViewModelStore()

  @Before
  fun setUp() {
    repository = FakeAuthRepository()
    profileRepository = FakeProfileRepository()
    viewModel =
        ViewModelProvider(viewModelStore, AuthViewModel.Factory(repository, profileRepository))[
            AuthViewModel::class.java]
    composeTestRule.setContent { PolyLoopTheme { AuthScreen(viewModel = viewModel) } }
    composeTestRule.waitForIdle()
  }

  @After
  fun tearDown() {
    viewModelStore.clear()
  }

  @Test
  fun loginIsShownInitially() {
    composeTestRule.onNodeWithText(context.getString(R.string.auth_tagline)).assertExists()
    composeTestRule.onNodeWithTag(C.Tag.auth_login_tab).assertExists()
    composeTestRule.onNodeWithTag(C.Tag.auth_signup_tab).assertExists()
    composeTestRule.onNodeWithTag(C.Tag.auth_email_field).assertExists()
    composeTestRule
        .onNodeWithTag(C.Tag.auth_password_field)
        .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
    composeTestRule.onNodeWithTag(C.Tag.auth_name_field).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertIsEnabled()
    composeTestRule.onNodeWithTag(C.Tag.auth_signup_button).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.auth_error).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.auth_email_error).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.auth_password_error).assertDoesNotExist()
  }

  @Test
  fun signUpTabShowsNameAndSignUpButton() {
    tap(C.Tag.auth_signup_tab)
    composeTestRule.onNodeWithTag(C.Tag.auth_name_field).assertExists()
    composeTestRule.onNodeWithTag(C.Tag.auth_signup_button).assertIsEnabled()
    composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertDoesNotExist()
  }

  @Test
  fun signUpNameStopsAtTheLimitWithACounter() {
    tap(C.Tag.auth_signup_tab)
    assertNameCounter(0)

    type(C.Tag.auth_name_field, "a".repeat(UserProfile.MAX_NAME_LENGTH + 5))

    assertNameCounter(UserProfile.MAX_NAME_LENGTH)
    composeTestRule.runOnIdle {
      assertEquals("a".repeat(UserProfile.MAX_NAME_LENGTH), viewModel.uiState.value.name)
    }
  }

  @Test
  fun switchingBackToLoginHidesName() {
    tap(C.Tag.auth_signup_tab)
    tap(C.Tag.auth_login_tab)
    composeTestRule.onNodeWithTag(C.Tag.auth_name_field).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertExists()
  }

  @Test
  fun tabsTellTalkBackWhichOneIsSelected() {
    assertTab(C.Tag.auth_login_tab, selected = true)
    assertTab(C.Tag.auth_signup_tab, selected = false)

    tap(C.Tag.auth_signup_tab)

    assertTab(C.Tag.auth_login_tab, selected = false)
    assertTab(C.Tag.auth_signup_tab, selected = true)
  }

  @Test
  fun tabsPreserveEmailAndPassword() {
    type(C.Tag.auth_email_field, VALID_EMAIL)
    type(C.Tag.auth_password_field, VALID_PASSWORD)
    tap(C.Tag.auth_signup_tab)
    tap(C.Tag.auth_login_tab)
    tap(C.Tag.auth_login_button)
    composeTestRule.runOnIdle {
      assertEquals(listOf("signIn($VALID_EMAIL, $VALID_PASSWORD)"), repository.calls)
    }
  }

  @Test
  fun tappingEmptyEmailFieldShowsNoError() {
    tap(C.Tag.auth_email_field)
    composeTestRule.onNodeWithTag(C.Tag.auth_email_error).assertDoesNotExist()
  }

  @Test
  fun invalidEmailErrorStaysAfterMovingToPassword() {
    type(C.Tag.auth_email_field, "bob@gmail.com")
    tap(C.Tag.auth_password_field)
    assertErrorText(C.Tag.auth_email_error, R.string.auth_email_invalid_domain)
  }

  @Test
  fun invalidEmailShowsDomainMessageAndCorrectionRemovesIt() {
    tap(C.Tag.auth_email_field)
    type(C.Tag.auth_email_field, "test@gmail.com")
    assertErrorText(C.Tag.auth_email_error, R.string.auth_email_invalid_domain)
    clear(C.Tag.auth_email_field)
    type(C.Tag.auth_email_field, VALID_EMAIL)
    composeTestRule.onNodeWithTag(C.Tag.auth_email_error).assertDoesNotExist()
  }

  @Test
  fun emptyLoginShowsOnlyEmailAndPasswordValidation() {
    tap(C.Tag.auth_login_button)
    assertErrorText(C.Tag.auth_email_error, R.string.auth_email_required)
    assertErrorText(C.Tag.auth_password_error, R.string.auth_password_required)
    composeTestRule.onNodeWithTag(C.Tag.auth_name_error).assertDoesNotExist()
  }

  @Test
  fun emptySignUpShowsThreeValidationMessages() {
    tap(C.Tag.auth_signup_tab)
    tap(C.Tag.auth_signup_button)
    assertErrorText(C.Tag.auth_name_error, R.string.auth_name_required)
    assertErrorText(C.Tag.auth_email_error, R.string.auth_email_required)
    assertErrorText(C.Tag.auth_password_error, R.string.auth_password_required)
  }

  @Test
  fun weakSignUpPasswordShowsEveryBrokenRule() {
    tap(C.Tag.auth_signup_tab)
    type(C.Tag.auth_password_field, "abc")
    assertErrorText(C.Tag.auth_password_rules_header, R.string.auth_password_rules_header)
    assertPasswordErrors(
        R.string.auth_password_rule_min_length,
        R.string.auth_password_rule_uppercase,
        R.string.auth_password_rule_digit,
        R.string.auth_password_rule_special,
    )
  }

  @Test
  fun fixingAPasswordRuleRemovesOnlyItsMessage() {
    tap(C.Tag.auth_signup_tab)
    type(C.Tag.auth_password_field, "abc")
    type(C.Tag.auth_password_field, "D")
    assertPasswordErrors(
        R.string.auth_password_rule_min_length,
        R.string.auth_password_rule_digit,
        R.string.auth_password_rule_special,
    )

    type(C.Tag.auth_password_field, "123!")
    assertPasswordErrors()
    composeTestRule.onNodeWithTag(C.Tag.auth_password_rules_header).assertDoesNotExist()
  }

  @Test
  fun specialCharacterRuleListsTheAcceptedCharactersUntilItIsMet() {
    tap(C.Tag.auth_signup_tab)
    // "+" is not an accepted special character, so only that rule is broken.
    type(C.Tag.auth_password_field, "Passw0rd+")

    assertPasswordErrors(R.string.auth_password_rule_special)
    composeTestRule
        .onNodeWithTag(C.Tag.auth_password_special_characters)
        .assertTextEquals(
            context.getString(
                R.string.auth_password_rule_special_accepted,
                ACCEPTED_SPECIAL_CHARACTERS,
            )
        )

    type(C.Tag.auth_password_field, "!")
    composeTestRule.onNodeWithTag(C.Tag.auth_password_special_characters).assertDoesNotExist()
  }

  @Test
  fun loginDoesNotCheckPasswordRules() {
    type(C.Tag.auth_password_field, "abc")
    composeTestRule.onNodeWithTag(C.Tag.auth_password_rules_header).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.auth_password_error).assertDoesNotExist()
  }

  @Test
  fun successfulLoginSignsIn() {
    fillLogin()
    tap(C.Tag.auth_login_button)
    composeTestRule.runOnIdle { assertTrue(viewModel.uiState.value.isSignedIn) }
  }

  @Test
  fun successfulSignUpAwaitsVerificationWithoutSigningIn() {
    fillSignUp()
    tap(C.Tag.auth_signup_button)
    composeTestRule.runOnIdle {
      assertFalse(viewModel.uiState.value.isSignedIn)
      assertTrue(viewModel.uiState.value.isAwaitingVerification)
    }
  }

  @Test
  fun wrongCredentialsDisplayErrorWithoutNavigation() {
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    fillLogin()
    tap(C.Tag.auth_login_button)
    assertErrorText(C.Tag.auth_error, R.string.auth_error_wrong_credentials)
    composeTestRule.runOnIdle {
      assertFalse(viewModel.uiState.value.isSignedIn)
      assertFalse(viewModel.uiState.value.isAwaitingVerification)
    }
  }

  @Test
  fun loginButtonDisabledUntilPendingRequestCompletes() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    try {
      fillLogin()
      tap(C.Tag.auth_login_button)
      composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertIsNotEnabled()
      composeTestRule.runOnIdle { assertFalse(viewModel.uiState.value.isSignedIn) }
      gate.complete(Unit)
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertIsEnabled()
      composeTestRule.runOnIdle { assertTrue(viewModel.uiState.value.isSignedIn) }
    } finally {
      gate.complete(Unit)
    }
  }

  @Test
  fun tabsDisabledWhileALoginRuns() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    try {
      fillLogin()
      tap(C.Tag.auth_login_button)
      composeTestRule.onNodeWithTag(C.Tag.auth_signup_tab).assertIsNotEnabled()
      composeTestRule.onNodeWithTag(C.Tag.auth_login_tab).assertIsNotEnabled()
    } finally {
      gate.complete(Unit)
    }
  }

  @Test
  fun loginWithoutNameShowsTheNameStepInsteadOfTheForm() {
    loginWithoutName()

    composeTestRule.onNodeWithText(context.getString(R.string.auth_name_step_title)).assertExists()
    composeTestRule.onNodeWithTag(C.Tag.auth_name_field).assertExists()
    composeTestRule.onNodeWithTag(C.Tag.auth_name_continue_button).assertIsEnabled()
    assertNameCounter(0)
    composeTestRule.onNodeWithTag(C.Tag.auth_login_tab).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.auth_email_field).assertDoesNotExist()
    composeTestRule.runOnIdle { assertFalse(viewModel.uiState.value.isSignedIn) }
  }

  @Test
  fun continueWithBlankNameShowsTheNameError() {
    loginWithoutName()

    tap(C.Tag.auth_name_continue_button)

    assertErrorText(C.Tag.auth_name_error, R.string.auth_name_required)
    composeTestRule.runOnIdle { assertFalse(viewModel.uiState.value.isSignedIn) }
  }

  @Test
  fun continueWithNameCreatesTheProfileAndSignsIn() {
    loginWithoutName()

    type(C.Tag.auth_name_field, VALID_NAME)
    tap(C.Tag.auth_name_continue_button)

    composeTestRule.runOnIdle {
      assertEquals(
          listOf(UserProfile("uid1", VALID_NAME)),
          profileRepository.profiles,
      )
      assertTrue(viewModel.uiState.value.isSignedIn)
    }
  }

  @Test
  fun profileFailureShowsTheErrorOnTheLoginForm() {
    profileRepository.failure = IllegalStateException("offline")
    fillLogin()

    tap(C.Tag.auth_login_button)

    assertErrorText(C.Tag.auth_error, R.string.auth_error_profile_not_created)
    composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertExists()
    composeTestRule.runOnIdle { assertFalse(viewModel.uiState.value.isSignedIn) }
  }

  @Test
  fun forgotPasswordShowsOnlyWhenLoggingIn() {
    composeTestRule.onNodeWithTag(C.Tag.auth_forgot_password_link).assertIsEnabled()

    tap(C.Tag.auth_signup_tab)

    composeTestRule.onNodeWithTag(C.Tag.auth_forgot_password_link).assertDoesNotExist()
  }

  @Test
  fun forgotPasswordOpensTheResetStepWithTheTypedEmail() {
    type(C.Tag.auth_email_field, VALID_EMAIL)

    tap(C.Tag.auth_forgot_password_link)

    composeTestRule.runOnIdle {
      assertTrue(viewModel.uiState.value.isResettingPassword)
      assertEquals(VALID_EMAIL, viewModel.uiState.value.email)
      assertTrue(repository.calls.isEmpty())
    }
  }

  @Test
  fun forgotPasswordIsDisabledWhileLoggingIn() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    try {
      fillLogin()
      tap(C.Tag.auth_login_button)

      composeTestRule.onNodeWithTag(C.Tag.auth_forgot_password_link).assertIsNotEnabled()
    } finally {
      gate.complete(Unit)
    }
  }

  private fun loginWithoutName() {
    repository.signInResult =
        AuthResult.Success(AuthUser(uid = "uid1", email = VALID_EMAIL, name = ""))
    fillLogin()
    tap(C.Tag.auth_login_button)
  }

  private fun assertErrorText(tag: String, messageRes: Int) {
    composeTestRule.onNodeWithTag(tag).assertTextEquals(context.getString(messageRes))
  }

  /** Checks that the tab with [tag] tells TalkBack it is a tab, and whether it is [selected]. */
  private fun assertTab(tag: String, selected: Boolean) {
    composeTestRule
        .onNodeWithTag(tag)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        .assert(if (selected) isSelected() else isNotSelected())
  }

  /** Checks that the name's counter shows [used] characters out of the limit. */
  private fun assertNameCounter(used: Int) {
    composeTestRule
        .onNodeWithTag(C.Tag.auth_name_counter)
        .assertTextEquals(
            context.getString(R.string.name_character_count, used, UserProfile.MAX_NAME_LENGTH)
        )
  }

  /** Checks the password messages shown, in order; none when [messageRes] is empty. */
  private fun assertPasswordErrors(vararg messageRes: Int) {
    val shown =
        composeTestRule.onAllNodesWithTag(C.Tag.auth_password_rule).fetchSemanticsNodes().map {
          it.config[SemanticsProperties.Text].joinToString()
        }
    assertEquals(messageRes.map { context.getString(it) }, shown)
  }

  private fun fillLogin() {
    type(C.Tag.auth_email_field, VALID_EMAIL)
    type(C.Tag.auth_password_field, VALID_PASSWORD)
  }

  private fun fillSignUp() {
    tap(C.Tag.auth_signup_tab)
    type(C.Tag.auth_name_field, VALID_NAME)
    type(C.Tag.auth_email_field, VALID_EMAIL)
    type(C.Tag.auth_password_field, VALID_PASSWORD)
  }

  private fun tap(tag: String) {
    composeTestRule.onNodeWithTag(tag).performScrollTo().performClick()
    composeTestRule.waitForIdle()
  }

  private fun type(tag: String, value: String) {
    composeTestRule.onNodeWithTag(tag).performScrollTo().performTextInput(value)
    composeTestRule.waitForIdle()
  }

  private fun clear(tag: String) {
    composeTestRule.onNodeWithTag(tag).performScrollTo().performTextClearance()
    composeTestRule.waitForIdle()
  }

  private companion object {
    const val VALID_NAME = "John"
    const val VALID_EMAIL = "john@epfl.ch"
    const val VALID_PASSWORD = "Secret123!"
    // Written out, as SCREENS.md lists them, so a change to the accepted list fails here.
    const val ACCEPTED_SPECIAL_CHARACTERS =
        "^ \$ * . [ ] { } ( ) ? \" ! @ # % & / \\ , > < ' : ; | _ ~ ` -"
  }
}
