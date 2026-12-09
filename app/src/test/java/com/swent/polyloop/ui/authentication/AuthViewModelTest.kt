// Made with Claude.

package com.swent.polyloop.ui.authentication

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.auth.PasswordRule
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

  private lateinit var repository: FakeAuthRepository
  private lateinit var profileRepository: FakeProfileRepository
  private lateinit var viewModel: AuthViewModel
  private lateinit var scheduler: TestCoroutineScheduler

  private val state
    get() = viewModel.uiState.value

  @Before
  fun setUp() {
    val dispatcher = UnconfinedTestDispatcher()
    scheduler = dispatcher.scheduler
    Dispatchers.setMain(dispatcher)
    repository = FakeAuthRepository()
    profileRepository = FakeProfileRepository()
    viewModel = AuthViewModel(repository, profileRepository)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun fillLogIn() {
    viewModel.onEmailChange("john@epfl.ch")
    viewModel.onPasswordChange("secret")
  }

  /** Fills a valid sign-up form, with a password that follows every rule. */
  private fun fillSignUp() {
    viewModel.switchMode(AuthMode.SIGN_UP)
    viewModel.onNameChange("John")
    viewModel.onEmailChange("john@epfl.ch")
    viewModel.onPasswordChange("Secret12!")
  }

  /** Moves the virtual clock forward, running what was due, e.g. the resend countdown. */
  private fun advanceSeconds(seconds: Long) {
    scheduler.advanceTimeBy(seconds * 1_000)
    scheduler.runCurrent()
  }

  // ---------- form ----------

  @Test
  fun startsOnEmptyLogInForm() {
    assertEquals(AuthUiState(), state)
    assertEquals(AuthMode.LOG_IN, state.mode)
    assertFalse(state.canSubmit)
  }

  @Test
  fun logInNeedsEpflEmailAndPassword() {
    viewModel.onEmailChange("john@gmail.com")
    viewModel.onPasswordChange("secret")
    assertFalse(state.isEmailValid)
    assertFalse(state.canSubmit)

    viewModel.onEmailChange("john@epfl.ch")
    assertTrue(state.canSubmit)

    viewModel.onPasswordChange(" ")
    assertFalse(state.canSubmit)
  }

  @Test
  fun exposesBlankNameAndPassword() {
    assertTrue(state.isNameBlank)
    assertTrue(state.isPasswordBlank)

    viewModel.onNameChange("  ")
    viewModel.onPasswordChange("  ")
    assertTrue(state.isNameBlank)
    assertTrue(state.isPasswordBlank)

    viewModel.onNameChange("John")
    viewModel.onPasswordChange("secret")
    assertFalse(state.isNameBlank)
    assertFalse(state.isPasswordBlank)
  }

  @Test
  fun signUpAlsoNeedsName() {
    fillSignUp()
    viewModel.onNameChange(" ")
    assertFalse(state.canSubmit)

    viewModel.onNameChange("John")
    assertTrue(state.canSubmit)
  }

  @Test
  fun nameIsCutToTheLimitWhenTypedOrPasted() {
    viewModel.onNameChange("a".repeat(UserProfile.MAX_NAME_LENGTH + 5))

    assertEquals("a".repeat(UserProfile.MAX_NAME_LENGTH), state.name)
  }

  @Test
  fun passwordRulesShowOnlyWhenSigningUpWithATypedPassword() {
    viewModel.onPasswordChange("abc")
    assertEquals(emptyList<PasswordRule>(), state.shownPasswordRules)

    viewModel.switchMode(AuthMode.SIGN_UP)
    assertEquals(
        listOf(
            PasswordRule.MIN_LENGTH,
            PasswordRule.UPPERCASE,
            PasswordRule.DIGIT,
            PasswordRule.SPECIAL,
        ),
        state.shownPasswordRules,
    )

    viewModel.onPasswordChange("")
    assertEquals(emptyList<PasswordRule>(), state.shownPasswordRules)
  }

  @Test
  fun signUpNeedsAPasswordFollowingEveryRule() {
    fillSignUp()
    viewModel.onPasswordChange("secret")
    assertFalse(state.canSubmit)

    viewModel.submit()
    assertTrue(repository.calls.isEmpty())

    viewModel.onPasswordChange("Secret12!")
    assertTrue(state.canSubmit)
  }

  @Test
  fun submitWithInvalidFieldsOnlyMarksTheAttempt() {
    viewModel.onEmailChange("john@gmail.com")

    viewModel.submit()

    assertTrue(state.hasAttemptedSubmit)
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun switchingModeKeepsFieldsAndClearsErrors() {
    fillLogIn()
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    viewModel.submit()

    viewModel.switchMode(AuthMode.SIGN_UP)

    assertEquals(AuthMode.SIGN_UP, state.mode)
    assertEquals("john@epfl.ch", state.email)
    assertNull(state.error)
    assertFalse(state.hasAttemptedSubmit)
  }

  @Test
  fun switchingToTheModeAlreadyShownKeepsTheError() {
    fillLogIn()
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    viewModel.submit()

    viewModel.switchMode(AuthMode.LOG_IN)

    assertEquals(AuthError.WRONG_CREDENTIALS, state.error)
    assertTrue(state.hasAttemptedSubmit)
  }

  @Test
  fun editingAnyFieldClearsTheError() {
    fillLogIn()
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)

    viewModel.submit()
    viewModel.onPasswordChange("secret2")
    assertNull(state.error)

    viewModel.submit()
    viewModel.onEmailChange("jane@epfl.ch")
    assertNull(state.error)

    viewModel.submit()
    viewModel.onNameChange("Jane")
    assertNull(state.error)
  }

  // ---------- log in ----------

  @Test
  fun logInSuccessSignsIn() {
    fillLogIn()

    viewModel.submit()

    assertEquals(listOf("signIn(john@epfl.ch, secret)"), repository.calls)
    assertTrue(state.isSignedIn)
    assertFalse(state.isLoading)
    assertNull(state.error)
  }

  @Test
  fun logInShowsLoadingAndIgnoresSecondSubmitWhileWaiting() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    fillLogIn()

    viewModel.submit()
    assertTrue(state.isLoading)
    assertFalse(state.canSubmit)
    viewModel.submit()

    gate.complete(Unit)
    assertEquals(1, repository.calls.size)
    assertFalse(state.isLoading)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun logInFailureShowsTheError() {
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    fillLogIn()

    viewModel.submit()

    assertEquals(AuthError.WRONG_CREDENTIALS, state.error)
    assertFalse(state.isSignedIn)
    assertFalse(state.isAwaitingVerification)
  }

  @Test
  fun logInWithUnverifiedEpflEmailGoesToCheckInbox() {
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    fillLogIn()

    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(AuthError.EMAIL_NOT_VERIFIED, state.error)
  }

  @Test
  fun logInWithNonEpflEmailNeverReachesCheckInbox() {
    viewModel.onEmailChange("john@gmail.com")
    viewModel.onPasswordChange("secret")

    viewModel.submit()

    assertTrue(state.hasAttemptedSubmit)
    assertFalse(state.isAwaitingVerification)
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun unverifiedResultForNonEpflEmailDoesNotOpenCheckInbox() {
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    viewModel.onEmailChange("john@gmail.com")
    viewModel.onPasswordChange("secret")

    viewModel.confirmVerified()

    assertFalse(state.isAwaitingVerification)
    assertEquals(AuthError.EMAIL_NOT_VERIFIED, state.error)
  }

  // ---------- sign up ----------

  @Test
  fun signUpSuccessGoesToCheckInbox() {
    fillSignUp()

    viewModel.submit()

    assertEquals(listOf("signUp(John, john@epfl.ch, Secret12!)"), repository.calls)
    assertTrue(state.isAwaitingVerification)
    assertFalse(state.isSignedIn)
    assertNull(state.error)
  }

  @Test
  fun signUpWhoseEmailWasNotSentStillGoesToCheckInbox() {
    repository.signUpResult = AuthResult.Failure(AuthError.VERIFICATION_EMAIL_NOT_SENT)
    fillSignUp()

    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(AuthError.VERIFICATION_EMAIL_NOT_SENT, state.error)
  }

  @Test
  fun signUpWhoseNameWasNotSavedStillGoesToCheckInbox() {
    repository.signUpResult = AuthResult.Failure(AuthError.NAME_NOT_SAVED)
    fillSignUp()

    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(AuthError.NAME_NOT_SAVED, state.error)
  }

  @Test
  fun signUpWithBadEmailShowsTheErrorAndNeverReachesCheckInbox() {
    viewModel.switchMode(AuthMode.SIGN_UP)
    viewModel.onNameChange("John")
    viewModel.onEmailChange("john@gmail.com")
    viewModel.onPasswordChange("secret")

    viewModel.submit()

    assertTrue(state.hasAttemptedSubmit)
    assertFalse(state.isEmailValid)
    assertFalse(state.isAwaitingVerification)
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun signUpRejectedDomainStaysOnTheForm() {
    repository.signUpResult = AuthResult.Failure(AuthError.INVALID_DOMAIN)
    fillSignUp()

    viewModel.submit()

    assertFalse(state.isAwaitingVerification)
    assertEquals(AuthError.INVALID_DOMAIN, state.error)
  }

  @Test
  fun signUpFailureStaysOnTheForm() {
    repository.signUpResult = AuthResult.Failure(AuthError.EMAIL_ALREADY_IN_USE)
    fillSignUp()

    viewModel.submit()

    assertFalse(state.isAwaitingVerification)
    assertEquals(AuthError.EMAIL_ALREADY_IN_USE, state.error)
  }

  // ---------- check your inbox ----------

  @Test
  fun resendSucceeds() {
    fillSignUp()
    viewModel.submit()
    advanceSeconds(60)

    viewModel.resendVerificationEmail()

    assertEquals("resendVerificationEmail(john@epfl.ch, Secret12!)", repository.calls.last())
    assertTrue(state.isVerificationEmailResent)
    assertNull(state.error)
  }

  @Test
  fun resendFailureShowsTheError() {
    repository.resendResult = AuthResult.Failure(AuthError.TOO_MANY_REQUESTS)
    fillSignUp()
    viewModel.submit()
    advanceSeconds(60)

    viewModel.resendVerificationEmail()

    assertFalse(state.isVerificationEmailResent)
    assertEquals(AuthError.TOO_MANY_REQUESTS, state.error)
  }

  @Test
  fun resendIsIgnoredWhileLoading() {
    val gate = CompletableDeferred<Unit>()
    fillSignUp()
    viewModel.submit()
    advanceSeconds(60)
    repository.gate = gate

    viewModel.resendVerificationEmail()
    viewModel.resendVerificationEmail()
    gate.complete(Unit)

    assertEquals(1, repository.calls.count { it.startsWith("resend") })
  }

  @Test
  fun confirmVerifiedSignsInOnceVerified() {
    fillSignUp()
    viewModel.submit()

    viewModel.confirmVerified()

    assertEquals("signIn(john@epfl.ch, Secret12!)", repository.calls.last())
    assertTrue(state.isSignedIn)
    assertFalse(state.isAwaitingVerification)
  }

  @Test
  fun confirmVerifiedBeforeVerifyingStaysOnCheckInbox() {
    fillSignUp()
    viewModel.submit()
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)

    viewModel.confirmVerified()

    assertTrue(state.isAwaitingVerification)
    assertEquals(AuthError.EMAIL_NOT_VERIFIED, state.error)
    assertFalse(state.isSignedIn)
  }

  @Test
  fun confirmVerifiedIsIgnoredWhileLoading() {
    val gate = CompletableDeferred<Unit>()
    fillSignUp()
    viewModel.submit()
    repository.gate = gate

    viewModel.confirmVerified()
    viewModel.confirmVerified()
    gate.complete(Unit)

    assertEquals(1, repository.calls.count { it.startsWith("signIn") })
  }

  @Test
  fun backToFormFromLogInReturnsToLogIn() {
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    fillLogIn()
    viewModel.submit()

    assertTrue(viewModel.backToForm())

    assertEquals(AuthMode.LOG_IN, state.mode)
    assertFalse(state.isAwaitingVerification)
    assertNull(state.error)
  }

  @Test
  fun backToFormReturnsToSignUpKeepingTheFields() {
    fillSignUp()
    viewModel.submit()
    advanceSeconds(60)
    viewModel.resendVerificationEmail()

    viewModel.backToForm()

    assertEquals(AuthMode.SIGN_UP, state.mode)
    assertFalse(state.isAwaitingVerification)
    assertFalse(state.isVerificationEmailResent)
    assertFalse(state.hasAttemptedSubmit)
    assertEquals("John", state.name)
    assertEquals("john@epfl.ch", state.email)
  }

  @Test
  fun backToFormIsIgnoredWhileARequestRuns() {
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    fillLogIn()
    viewModel.submit()
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate

    viewModel.confirmVerified()
    assertFalse(viewModel.backToForm())

    assertTrue(state.isAwaitingVerification)
    gate.complete(Unit)
    assertTrue(state.isAwaitingVerification)
    assertEquals(AuthError.EMAIL_NOT_VERIFIED, state.error)
  }

  // ---------- expired sign-up ----------

  @Test
  fun confirmVerifiedAfterTheAccountWasDeletedSaysTheSignUpExpired() {
    fillSignUp()
    viewModel.submit()
    // The server deleted the unverified account: the same email and password are now refused.
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)

    viewModel.confirmVerified()

    assertEquals(AuthError.SIGN_UP_EXPIRED, state.error)
    assertTrue(state.isAwaitingVerification)
    assertFalse(state.isSignedIn)
  }

  @Test
  fun resendAfterTheAccountWasDeletedSaysTheSignUpExpired() {
    fillSignUp()
    viewModel.submit()
    advanceSeconds(60)
    repository.resendResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)

    viewModel.resendVerificationEmail()

    assertEquals(AuthError.SIGN_UP_EXPIRED, state.error)
    assertFalse(state.isVerificationEmailResent)
    assertTrue(state.canResend) // no new countdown: nothing was sent
  }

  @Test
  fun expiredSignUpAfterLoggingInUnverifiedSaysTheSignUpExpired() {
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    fillLogIn()
    viewModel.submit()
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)

    viewModel.confirmVerified()

    assertEquals(AuthError.SIGN_UP_EXPIRED, state.error)
  }

  @Test
  fun otherErrorsOnCheckInboxAreShownAsTheyAre() {
    fillSignUp()
    viewModel.submit()
    repository.signInResult = AuthResult.Failure(AuthError.NETWORK)

    viewModel.confirmVerified()
    assertEquals(AuthError.NETWORK, state.error)

    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    viewModel.confirmVerified()
    assertEquals(AuthError.EMAIL_NOT_VERIFIED, state.error)
  }

  @Test
  fun wrongCredentialsOnTheLogInFormAreNotAnExpiredSignUp() {
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    fillLogIn()

    viewModel.submit()

    assertEquals(AuthError.WRONG_CREDENTIALS, state.error)
    assertFalse(state.isAwaitingVerification)
  }

  @Test
  fun backToFormAfterAnExpiredSignUpKeepsTheFieldsToSignUpAgain() {
    fillSignUp()
    viewModel.submit()
    repository.signInResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    viewModel.confirmVerified()

    assertTrue(viewModel.backToForm())

    assertNull(state.error)
    assertFalse(state.isAwaitingVerification)
    assertEquals(AuthMode.SIGN_UP, state.mode)
    assertEquals("john@epfl.ch", state.email)
  }

  // ---------- resend countdown ----------

  @Test
  fun signUpDisablesResendFor60Seconds() {
    fillSignUp()
    viewModel.submit()

    assertEquals(60, state.resendCooldownSeconds)
    assertFalse(state.canResend)

    advanceSeconds(1)
    assertEquals(59, state.resendCooldownSeconds)

    advanceSeconds(58)
    assertEquals(1, state.resendCooldownSeconds)
    assertFalse(state.canResend)

    advanceSeconds(1)
    assertEquals(0, state.resendCooldownSeconds)
    assertTrue(state.canResend)
  }

  @Test
  fun resendIsIgnoredDuringTheCountdown() {
    fillSignUp()
    viewModel.submit()
    advanceSeconds(30)

    viewModel.resendVerificationEmail()

    assertEquals(0, repository.calls.count { it.startsWith("resend") })
    assertEquals(30, state.resendCooldownSeconds)
  }

  @Test
  fun resendSuccessRestartsTheCountdown() {
    fillSignUp()
    viewModel.submit()
    advanceSeconds(60)

    viewModel.resendVerificationEmail()

    assertEquals(60, state.resendCooldownSeconds)
    advanceSeconds(1)
    assertEquals(59, state.resendCooldownSeconds)
  }

  @Test
  fun resendFailureDoesNotStartTheCountdown() {
    repository.resendResult = AuthResult.Failure(AuthError.TOO_MANY_REQUESTS)
    fillSignUp()
    viewModel.submit()
    advanceSeconds(60)

    viewModel.resendVerificationEmail()

    assertEquals(0, state.resendCooldownSeconds)
    assertTrue(state.canResend)
  }

  @Test
  fun signUpWhoseEmailWasNotSentCanResendRightAway() {
    repository.signUpResult = AuthResult.Failure(AuthError.VERIFICATION_EMAIL_NOT_SENT)
    fillSignUp()
    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(0, state.resendCooldownSeconds)
    assertTrue(state.canResend)
  }

  @Test
  fun logInWithUnverifiedEmailCanResendRightAway() {
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    fillLogIn()
    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(0, state.resendCooldownSeconds)

    viewModel.resendVerificationEmail()

    assertEquals("resendVerificationEmail(john@epfl.ch, secret)", repository.calls.last())
  }

  @Test
  fun backToFormKeepsTheCountdownSoLoggingInAgainCannotResendRightAway() {
    fillSignUp()
    viewModel.submit()
    advanceSeconds(10)

    viewModel.backToForm()
    advanceSeconds(1)
    assertEquals(49, state.resendCooldownSeconds)

    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    viewModel.switchMode(AuthMode.LOG_IN)
    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(49, state.resendCooldownSeconds)
    assertFalse(state.canResend)
  }

  @Test
  fun countdownDoesNotBlockResendForAnotherEmail() {
    fillSignUp()
    viewModel.submit()
    advanceSeconds(10)
    viewModel.backToForm()

    // The address was mistyped: the user fixes it and logs in to their real, unverified account.
    viewModel.onEmailChange("jane@epfl.ch")
    repository.signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    viewModel.switchMode(AuthMode.LOG_IN)
    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(0, state.resendSecondsLeft)
    assertTrue(state.canResend)
  }

  @Test
  fun countdownStillAppliesToTheSameEmailTypedDifferently() {
    fillSignUp()
    viewModel.submit()
    viewModel.backToForm()

    viewModel.onEmailChange(" John@EPFL.ch ")

    assertEquals(60, state.resendSecondsLeft)
    assertFalse(state.canResend)
  }

  @Test
  fun signUpWhoseNameWasNotSavedStartsTheCountdown() {
    repository.signUpResult = AuthResult.Failure(AuthError.NAME_NOT_SAVED)
    fillSignUp()
    viewModel.submit()

    assertTrue(state.isAwaitingVerification)
    assertEquals(60, state.resendCooldownSeconds)
    assertFalse(state.canResend)
  }

  @Test
  fun canResendNeedsNoLoadingAndNoCountdown() {
    assertTrue(AuthUiState().canResend)
    assertFalse(AuthUiState(isLoading = true).canResend)
    assertFalse(AuthUiState(resendCooldownSeconds = 5).canResend)
    assertFalse(
        AuthUiState(
                email = "john@epfl.ch",
                resendCooldownSeconds = 5,
                resendCooldownEmail = "john@epfl.ch",
            )
            .canResend
    )
    assertTrue(
        AuthUiState(
                email = "jane@epfl.ch",
                resendCooldownSeconds = 5,
                resendCooldownEmail = "john@epfl.ch",
            )
            .canResend
    )
  }

  // ---------- forgot password ----------

  /** Types [email] on the log-in form and opens the "Forgot password" step. */
  private fun openReset(email: String = "john@epfl.ch") {
    viewModel.onEmailChange(email)
    viewModel.openPasswordReset()
  }

  @Test
  fun openPasswordResetShowsTheStepWithTheTypedEmail() {
    viewModel.submit() // an empty form marks the attempt and shows its errors
    openReset()

    assertTrue(state.isResettingPassword)
    assertEquals("john@epfl.ch", state.email)
    assertFalse(state.hasAttemptedSubmit)
    assertFalse(state.isResetEmailSent)
    assertNull(state.error)
    assertTrue(state.canSendReset)
  }

  @Test
  fun openPasswordResetEmptiesThePasswordSoItIsGoneBackOnTheForm() {
    fillLogIn()

    viewModel.openPasswordReset()
    assertEquals("", state.password)
    viewModel.backToForm()

    assertEquals("", state.password)
    assertEquals("john@epfl.ch", state.email)
  }

  @Test
  fun openPasswordResetIsIgnoredWhileARequestRuns() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    fillLogIn()
    viewModel.submit()

    viewModel.openPasswordReset()
    gate.complete(Unit)

    assertFalse(state.isResettingPassword)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun sendPasswordResetSendsToTheTypedEmailAndConfirms() {
    openReset()

    viewModel.sendPasswordReset()

    assertEquals(listOf("sendPasswordResetEmail(john@epfl.ch)"), repository.calls)
    assertTrue(state.isResetEmailSent)
    assertTrue(state.isResettingPassword)
    assertNull(state.error)
    assertFalse(state.isLoading)
  }

  @Test
  fun sendPasswordResetWithNonEpflEmailOnlyMarksTheAttempt() {
    openReset("john@gmail.com")

    viewModel.sendPasswordReset()

    assertTrue(state.hasAttemptedSubmit)
    assertFalse(state.isResetEmailSent)
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun sendPasswordResetFailureShowsTheErrorWithoutCountdown() {
    repository.resetResult = AuthResult.Failure(AuthError.NETWORK)
    openReset()

    viewModel.sendPasswordReset()

    assertEquals(AuthError.NETWORK, state.error)
    assertFalse(state.isResetEmailSent)
    assertEquals(0, state.resetCooldownSeconds)
    assertTrue(state.canSendReset)
  }

  @Test
  fun sendPasswordResetFailureAfterASentEmailHidesTheConfirmation() {
    openReset()
    viewModel.sendPasswordReset()
    advanceSeconds(60)
    repository.resetResult = AuthResult.Failure(AuthError.TOO_MANY_REQUESTS)

    viewModel.sendPasswordReset()

    assertFalse(state.isResetEmailSent)
    assertEquals(AuthError.TOO_MANY_REQUESTS, state.error)
  }

  @Test
  fun sendPasswordResetIsIgnoredWhileLoading() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    openReset()

    viewModel.sendPasswordReset()
    assertTrue(state.isLoading)
    assertFalse(state.canSendReset)
    viewModel.sendPasswordReset()
    gate.complete(Unit)

    assertEquals(1, repository.calls.count { it.startsWith("sendPasswordResetEmail") })
  }

  @Test
  fun sendPasswordResetDisablesSendingAgainFor60Seconds() {
    openReset()
    viewModel.sendPasswordReset()

    assertEquals(60, state.resetSecondsLeft)
    assertFalse(state.canSendReset)

    advanceSeconds(30)
    viewModel.sendPasswordReset()
    assertEquals(1, repository.calls.size)
    assertEquals(30, state.resetSecondsLeft)

    advanceSeconds(30)
    assertEquals(0, state.resetSecondsLeft)
    assertTrue(state.canSendReset)
  }

  @Test
  fun resetCountdownDoesNotBlockAnotherAddress() {
    openReset()
    viewModel.sendPasswordReset()

    viewModel.onEmailChange("jane@epfl.ch")
    assertEquals(0, state.resetSecondsLeft)
    viewModel.sendPasswordReset()

    assertEquals("sendPasswordResetEmail(jane@epfl.ch)", repository.calls.last())
  }

  @Test
  fun resetAndResendCountdownsAreSeparate() {
    fillSignUp()
    viewModel.submit() // sends the verification email: Resend waits 60 seconds
    viewModel.backToForm()
    viewModel.switchMode(AuthMode.LOG_IN)
    viewModel.openPasswordReset()

    assertTrue(state.canSendReset)
    viewModel.sendPasswordReset()

    assertEquals("sendPasswordResetEmail(john@epfl.ch)", repository.calls.last())
    assertEquals(60, state.resendSecondsLeft)
  }

  @Test
  fun editingTheEmailHidesTheConfirmation() {
    openReset()
    viewModel.sendPasswordReset()

    viewModel.onEmailChange("jane@epfl.ch")

    assertFalse(state.isResetEmailSent)
  }

  @Test
  fun editingTheEmailWhileSendingConfirmsOnlyTheAddressSent() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    openReset()
    viewModel.sendPasswordReset()

    viewModel.onEmailChange("jane@epfl.ch")
    gate.complete(Unit)

    assertFalse(state.isResetEmailSent)
    assertEquals(0, state.resetSecondsLeft)
    assertTrue(state.canSendReset)
    // The countdown applies to the address the email went to.
    viewModel.onEmailChange(" John@EPFL.ch ")
    assertEquals(60, state.resetSecondsLeft)
    assertFalse(state.canSendReset)
  }

  @Test
  fun editingTheEmailWhileSendingShowsNoErrorForTheNewAddress() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    repository.resetResult = AuthResult.Failure(AuthError.TOO_MANY_REQUESTS)
    openReset()
    viewModel.sendPasswordReset()

    viewModel.onEmailChange("jane@epfl.ch")
    gate.complete(Unit)

    assertNull(state.error)
    assertFalse(state.isResetEmailSent)
    assertFalse(state.isLoading)
  }

  @Test
  fun editingTheEmailBackBeforeTheAnswerStillConfirms() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    openReset()
    viewModel.sendPasswordReset()

    viewModel.onEmailChange("jane@epfl.ch")
    viewModel.onEmailChange("john@epfl.ch")
    gate.complete(Unit)

    assertTrue(state.isResetEmailSent)
    assertEquals(60, state.resetSecondsLeft)
  }

  @Test
  fun backToFormLeavesTheStepKeepingTheEmailAndTheCountdown() {
    openReset(" John@EPFL.ch ")
    viewModel.sendPasswordReset()
    advanceSeconds(10)

    assertTrue(viewModel.backToForm())

    assertFalse(state.isResettingPassword)
    assertFalse(state.isResetEmailSent)
    assertEquals(AuthMode.LOG_IN, state.mode)
    assertEquals(" John@EPFL.ch ", state.email)

    viewModel.openPasswordReset()
    assertEquals(50, state.resetSecondsLeft)
    assertFalse(state.canSendReset)
  }

  @Test
  fun backToFormIsIgnoredWhileTheResetEmailIsSent() {
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    openReset()
    viewModel.sendPasswordReset()

    assertFalse(viewModel.backToForm())
    gate.complete(Unit)

    assertTrue(state.isResettingPassword)
    assertTrue(state.isResetEmailSent)
  }

  // ---------- profile creation ----------

  private fun signInWithoutName() {
    repository.signInResult =
        AuthResult.Success(AuthUser(uid = "uid1", email = "john@epfl.ch", name = ""))
    fillLogIn()
    viewModel.submit()
  }

  @Test
  fun logInCreatesTheProfileWithTheSignUpName() {
    fillLogIn()

    viewModel.submit()

    assertEquals(listOf(UserProfile("uid1", "John")), profileRepository.profiles)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun logInKeepsAnExistingProfile() {
    val existing = UserProfile("uid1", "Johnny", averageRating = 4.5)
    profileRepository = FakeProfileRepository(listOf(existing))
    viewModel = AuthViewModel(repository, profileRepository)
    fillLogIn()

    viewModel.submit()

    assertEquals(listOf(existing), profileRepository.profiles)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun logInCutsAnAccountNameLongerThanTheLimit() {
    val long = "a".repeat(UserProfile.MAX_NAME_LENGTH + 5)
    repository.signInResult =
        AuthResult.Success(AuthUser(uid = "uid1", email = "john@epfl.ch", name = long))
    fillLogIn()

    viewModel.submit()

    assertEquals(
        listOf(UserProfile("uid1", long.take(UserProfile.MAX_NAME_LENGTH))),
        profileRepository.profiles,
    )
    assertTrue(state.isSignedIn)
  }

  @Test
  fun confirmVerifiedAlsoCreatesTheProfile() {
    fillSignUp()
    viewModel.submit()

    viewModel.confirmVerified()

    assertEquals(listOf(UserProfile("uid1", "John")), profileRepository.profiles)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun logInWithoutNameAsksForTheName() {
    signInWithoutName()

    assertTrue(state.isAskingName)
    assertFalse(state.isSignedIn)
    assertFalse(state.hasAttemptedSubmit)
    assertTrue(profileRepository.profiles.isEmpty())
  }

  @Test
  fun logInWithoutNameButWithAProfileSignsInWithoutTheNameStep() {
    // The name typed on the name step is only saved in the profile, never in the account.
    val existing = UserProfile("uid1", "Ben")
    profileRepository = FakeProfileRepository(listOf(existing))
    viewModel = AuthViewModel(repository, profileRepository)

    signInWithoutName()

    assertTrue(state.isSignedIn)
    assertFalse(state.isAskingName)
    assertEquals(listOf(existing), profileRepository.profiles)
  }

  @Test
  fun logInWithoutNameSignsOutWhenTheProfileCannotBeRead() {
    profileRepository.failure = IllegalStateException("offline")

    signInWithoutName()

    assertEquals("signOut()", repository.calls.last())
    assertEquals(AuthError.PROFILE_NOT_CREATED, state.error)
    assertEquals(AuthMode.LOG_IN, state.mode)
    assertFalse(state.isAskingName)
    assertFalse(state.isSignedIn)
  }

  @Test
  fun confirmVerifiedWithoutNameLeavesCheckInboxForTheNameStep() {
    repository.signUpResult = AuthResult.Failure(AuthError.NAME_NOT_SAVED)
    fillSignUp()
    viewModel.submit()
    repository.signInResult =
        AuthResult.Success(AuthUser(uid = "uid1", email = "john@epfl.ch", name = ""))

    viewModel.confirmVerified()

    assertTrue(state.isAskingName)
    assertFalse(state.isAwaitingVerification)
  }

  @Test
  fun submitNameCreatesTheProfileWithTheTrimmedNameAndSignsIn() {
    signInWithoutName()
    viewModel.onNameChange("  Jane Doe ")

    viewModel.submitName()

    assertEquals(
        listOf(UserProfile("uid1", "Jane Doe")),
        profileRepository.profiles,
    )
    assertTrue(state.isSignedIn)
    assertFalse(state.isAskingName)
  }

  @Test
  fun submitBlankNameOnlyMarksTheAttempt() {
    signInWithoutName()
    viewModel.onNameChange(" ")

    viewModel.submitName()

    assertTrue(state.hasAttemptedSubmit)
    assertTrue(state.isAskingName)
    assertTrue(profileRepository.profiles.isEmpty())
  }

  @Test
  fun submitNameWithoutPendingUserDoesNothing() {
    viewModel.onNameChange("John")

    viewModel.submitName()

    assertTrue(profileRepository.profiles.isEmpty())
    assertFalse(state.isSignedIn)
  }

  @Test
  fun submitNameIsIgnoredWhileLoading() {
    signInWithoutName()
    viewModel.onNameChange("Jane")
    val gate = CompletableDeferred<Unit>()
    profileRepository.gate = gate

    viewModel.submitName()
    assertTrue(state.isLoading)
    viewModel.submitName()
    gate.complete(Unit)

    assertEquals(1, profileRepository.profiles.size)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun profileFailureSignsOutAndShowsTheErrorOnTheLogInForm() {
    profileRepository.failure = IllegalStateException("offline")
    fillSignUp()
    viewModel.submit()

    viewModel.confirmVerified()

    assertEquals("signOut()", repository.calls.last())
    assertEquals(AuthError.PROFILE_NOT_CREATED, state.error)
    assertEquals(AuthMode.LOG_IN, state.mode)
    assertFalse(state.isSignedIn)
    assertFalse(state.isAwaitingVerification)
    assertEquals("john@epfl.ch", state.email)
  }

  @Test
  fun profileFailureAfterTheNameStepSignsOut() {
    signInWithoutName()
    profileRepository.failure = IllegalStateException("offline")
    viewModel.onNameChange("Jane")

    viewModel.submitName()

    assertEquals("signOut()", repository.calls.last())
    assertEquals(AuthError.PROFILE_NOT_CREATED, state.error)
    assertFalse(state.isAskingName)
    assertFalse(state.isSignedIn)
  }

  @Test
  fun leavingOnTheNameStepSignsOut() {
    val store = ViewModelStore()
    val created =
        ViewModelProvider(store, AuthViewModel.Factory(repository, profileRepository))[
            AuthViewModel::class.java]
    repository.signInResult =
        AuthResult.Success(AuthUser(uid = "uid1", email = "john@epfl.ch", name = ""))
    created.onEmailChange("john@epfl.ch")
    created.onPasswordChange("secret")
    created.submit()

    store.clear()

    assertEquals("signOut()", repository.calls.last())
  }

  @Test
  fun leavingAfterSigningInDoesNotSignOut() {
    val store = ViewModelStore()
    val created =
        ViewModelProvider(store, AuthViewModel.Factory(repository, profileRepository))[
            AuthViewModel::class.java]
    created.onEmailChange("john@epfl.ch")
    created.onPasswordChange("secret")
    created.submit()

    store.clear()

    assertFalse("signOut()" in repository.calls)
  }

  // ---------- unexpected failures ----------

  @Test
  fun unexpectedExceptionShowsUnknownErrorInsteadOfCrashing() {
    repository.exception = IllegalStateException("not an AuthResult")
    fillLogIn()

    viewModel.submit()

    assertEquals(AuthError.UNKNOWN, state.error)
    assertFalse(state.isLoading)
    assertFalse(state.isSignedIn)
  }

  @Test
  fun cancellationIsNotShownAsAnError() {
    repository.exception = CancellationException("screen closed")
    fillLogIn()

    viewModel.submit()

    assertNull(state.error)
    assertFalse(state.isLoading)
  }

  // ---------- factory ----------

  @Test
  fun factoryCreatesTheViewModel() {
    val created =
        AuthViewModel.Factory(repository, profileRepository).create(AuthViewModel::class.java)

    assertTrue(created is AuthViewModel)
  }

  @Test
  fun factoryRejectsOtherViewModels() {
    class Other : ViewModel()

    assertThrows(IllegalArgumentException::class.java) {
      AuthViewModel.Factory(repository, profileRepository).create(Other::class.java)
    }
  }

  // ---------- profile check at start ----------

  /** Opens the screen with [user] already signed in, as when the app starts. */
  private fun startSignedIn(user: AuthUser, profiles: List<UserProfile> = emptyList()) {
    repository.signedInUser = user
    profileRepository = FakeProfileRepository(profiles)
    viewModel = AuthViewModel(repository, profileRepository)
  }

  private val ben = AuthUser(uid = "ben", email = "ben@epfl.ch", name = "Ben")

  @Test
  fun aUserSignedInWithAProfileGoesOnAtStart() {
    startSignedIn(ben, listOf(UserProfile("ben", "Ben")))

    assertTrue(state.isSignedIn)
    assertFalse(state.isCheckingProfile)
  }

  @Test
  fun aUserSignedInWithANameButNoProfileGetsItCreatedAtStart() {
    startSignedIn(ben)

    assertEquals(listOf(UserProfile("ben", "Ben")), profileRepository.profiles)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun aUserSignedInWithoutNameOrProfileIsAskedTheNameAtStartThenLetIn() {
    startSignedIn(ben.copy(name = ""))
    assertTrue(state.isAskingName)
    assertFalse(state.isSignedIn)

    viewModel.onNameChange("Benjamin")
    viewModel.submitName()

    assertEquals(
        listOf(UserProfile("ben", "Benjamin")),
        profileRepository.profiles,
    )
    assertTrue(state.isSignedIn)
  }

  @Test
  fun aProfileThatCannotBeReadAtStartLetsTheUserInWithoutSigningOut() {
    repository.signedInUser = ben
    profileRepository = FakeProfileRepository(failure = IllegalStateException("offline"))
    viewModel = AuthViewModel(repository, profileRepository)

    assertTrue(state.isSignedIn)
    assertFalse("signOut()" in repository.calls)
  }

  @Test
  fun onlyTheSpinnerShowsWhileTheProfileIsReadAtStart() {
    val gate = CompletableDeferred<Unit>()
    repository.signedInUser = ben
    profileRepository = FakeProfileRepository(listOf(UserProfile("ben", "Ben")))
    profileRepository.gate = gate
    viewModel = AuthViewModel(repository, profileRepository)
    assertTrue(state.isCheckingProfile)
    assertFalse(state.isSignedIn)

    gate.complete(Unit)

    assertFalse(state.isCheckingProfile)
    assertTrue(state.isSignedIn)
  }

  @Test
  fun aProfileThatCannotBeCreatedAtStartSignsTheUserOut() {
    repository.signedInUser = ben
    val failingCreate =
        object : ProfileRepository by FakeProfileRepository() {
          override suspend fun createProfileIfMissing(uid: String, name: String) =
              Result.failure<Unit>(IllegalStateException("server error"))
        }
    viewModel = AuthViewModel(repository, failingCreate)

    assertTrue("signOut()" in repository.calls)
    assertEquals(AuthError.PROFILE_NOT_CREATED, state.error)
    assertFalse(state.isSignedIn)
    assertFalse(state.isCheckingProfile)
  }

  @Test
  fun aProfileReadThatThrowsAtStartLetsTheUserInAndStopsTheSpinner() {
    repository.signedInUser = ben
    val throwingRead =
        object : ProfileRepository by FakeProfileRepository() {
          override suspend fun getProfile(uid: String): Result<UserProfile?> =
              throw IllegalStateException("unexpected")
        }
    viewModel = AuthViewModel(repository, throwingRead)

    assertTrue(state.isSignedIn)
    assertFalse(state.isCheckingProfile)
  }

  @Test
  fun aProfileReadThatNeverAnswersAtStartLetsTheUserInAfterTheTimeout() {
    repository.signedInUser = ben
    profileRepository = FakeProfileRepository(gate = CompletableDeferred())
    viewModel = AuthViewModel(repository, profileRepository)

    scheduler.advanceTimeBy(AuthViewModel.PROFILE_CHECK_TIMEOUT_MS - 1)
    assertTrue(state.isCheckingProfile)
    scheduler.advanceTimeBy(2)

    assertTrue(state.isSignedIn)
    assertFalse(state.isCheckingProfile)
  }

  @Test
  fun nobodySignedInChecksNoProfileAtStart() {
    assertFalse(state.isCheckingProfile)
    assertFalse(state.isSignedIn)
  }
}
