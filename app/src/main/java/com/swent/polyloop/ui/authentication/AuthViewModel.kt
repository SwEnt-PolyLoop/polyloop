// Made with Claude.

package com.swent.polyloop.ui.authentication

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.RepositoryProvider
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.EpflEmail
import com.swent.polyloop.model.auth.PasswordRule
import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.ui.components.cutTo
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Which form the Sign-up / login screen shows. */
enum class AuthMode {
  LOG_IN,
  SIGN_UP,
}

/**
 * State of the Sign-up / login screen.
 *
 * @property hasAttemptedSubmit true once the user pressed the main button, so the screen can show
 *   the errors of empty or invalid fields from then on.
 * @property error the reason the last action failed; the screen turns it into a message.
 * @property isAwaitingVerification true on the "Check your inbox" step, reached after a sign-up
 *   that created the account, or a log-in with an EPFL email that is not verified yet.
 * @property isVerificationEmailResent true once "Resend email" succeeded.
 * @property resendCooldownSeconds seconds left before "Resend email" can be pressed again; counts
 *   down from 60 after each verification email sent, 0 when it can be pressed.
 * @property resendCooldownEmail the normalized address the last verification email went to. The
 *   countdown only applies to it: going back to fix a mistyped address must not block the right
 *   one.
 * @property isAskingName true on the "What's your name?" step, reached after a verified log-in
 *   whose account has no name (it could not be saved at sign-up); the profile is created once the
 *   user types it.
 * @property isResettingPassword true on the "Forgot password" step, opened from the log-in form. It
 *   uses the form's [email], so the typed address is filled in and a corrected one stays.
 * @property isResetEmailSent true once "Send reset email" succeeded for the current [email]. It
 *   cannot tell whether the address has an account, so the screen does not either.
 * @property resetCooldownSeconds seconds left before "Send reset email" can be pressed again, like
 *   [resendCooldownSeconds].
 * @property resetCooldownEmail the normalized address the last reset email went to; the countdown
 *   only applies to it, like [resendCooldownEmail].
 * @property isSignedIn true once a verified user is signed in; the app then leaves this screen.
 * @property isCheckingProfile true while the profile of a user already signed in when the app
 *   starts is read; the screen shows only a spinner meanwhile.
 */
data class AuthUiState(
    val mode: AuthMode = AuthMode.LOG_IN,
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val hasAttemptedSubmit: Boolean = false,
    val isLoading: Boolean = false,
    val error: AuthError? = null,
    val isAwaitingVerification: Boolean = false,
    val isVerificationEmailResent: Boolean = false,
    val resendCooldownSeconds: Int = 0,
    val resendCooldownEmail: String = "",
    val isAskingName: Boolean = false,
    val isResettingPassword: Boolean = false,
    val isResetEmailSent: Boolean = false,
    val resetCooldownSeconds: Int = 0,
    val resetCooldownEmail: String = "",
    val isSignedIn: Boolean = false,
    val isCheckingProfile: Boolean = false,
) {
  /** Only checked when signing up, where the name is required. */
  val isNameBlank: Boolean
    get() = name.isBlank()

  val isEmailValid: Boolean
    get() = EpflEmail.isValid(email)

  val isPasswordBlank: Boolean
    get() = password.isBlank()

  /**
   * The sign-up rules the password breaks, in display order. Logging in ignores them. Computed once
   * per state, since the rule checks read it several times.
   */
  val failedPasswordRules: List<PasswordRule> = PasswordRule.failedRules(password)

  /** True when the password follows every [PasswordRule]; only signing up requires it. */
  val isPasswordStrong: Boolean
    get() = failedPasswordRules.isEmpty()

  /** The broken rules the screen lists: only when signing up with a typed password. */
  val shownPasswordRules: List<PasswordRule>
    get() =
        if (mode == AuthMode.SIGN_UP && password.isNotEmpty()) failedPasswordRules else emptyList()

  /**
   * True when the main button can be pressed: valid fields and nothing already running. Signing up
   * also needs a name and a password that follows every [PasswordRule].
   */
  val canSubmit: Boolean
    get() =
        !isLoading &&
            isEmailValid &&
            !isPasswordBlank &&
            (mode == AuthMode.LOG_IN || (!isNameBlank && isPasswordStrong))

  /** Seconds left before "Resend email" can be pressed for the current [email], 0 if none. */
  val resendSecondsLeft: Int
    get() = if (resendCooldownEmail == EpflEmail.normalize(email)) resendCooldownSeconds else 0

  /** True when "Resend email" can be pressed: nothing running and the countdown is over. */
  val canResend: Boolean
    get() = !isLoading && resendSecondsLeft == 0

  /** Seconds left before "Send reset email" can be pressed for the current [email], 0 if none. */
  val resetSecondsLeft: Int
    get() = if (resetCooldownEmail == EpflEmail.normalize(email)) resetCooldownSeconds else 0

  /** True when "Send reset email" can be pressed: nothing running and the countdown is over. */
  val canSendReset: Boolean
    get() = !isLoading && resetSecondsLeft == 0
}

/**
 * Logs in and signs up EPFL users, including the email verification step, creates the profile of a
 * verified user the first time they log in, and sends password reset emails.
 */
class AuthViewModel(
    private val authRepository: AuthRepository,
    private val profileRepository: ProfileRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AuthUiState())
  val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

  private var resendCooldownJob: Job? = null
  private var resetCooldownJob: Job? = null

  /** The signed-in user who still has to type their name before their profile is created. */
  private var userWithoutName: AuthUser? = null

  init {
    authRepository.getCurrentUser()?.let { checkProfileAtStart(it) }
  }

  /**
   * A user already signed in when the app starts goes on only once their profile exists: the app
   * may have been killed on "What's your name?" or while the profile was being created. A profile
   * that cannot be read (offline with nothing cached, a server error), or not within
   * [PROFILE_CHECK_TIMEOUT_MS], lets them in, as nearly every user has one, rather than blocking
   * them.
   *
   * This differs from logging in, where a failed read signs the user out: logging in needs a
   * connection anyway, but at start the user may be offline, and signing them out would lock them
   * out of the rentals and wallet that offline mode keeps readable until they are back online.
   */
  private fun checkProfileAtStart(user: AuthUser) {
    _uiState.update { it.copy(isCheckingProfile = true) }
    viewModelScope.launch {
      try {
        val profile =
            withTimeoutOrNull(PROFILE_CHECK_TIMEOUT_MS) { profileRepository.getProfile(user.uid) }
        when {
          profile == null || profile.isFailure || profile.getOrNull() != null -> onSignedIn()
          user.name.isNotBlank() -> createProfile(user, user.name)
          else -> askName(user)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Like a profile that cannot be read: let the user in rather than leave them on the
        // spinner.
        onSignedIn()
      } finally {
        _uiState.update { it.copy(isCheckingProfile = false) }
      }
    }
  }

  /**
   * Sets the name as typed, cut to [UserProfile.MAX_NAME_LENGTH] characters, so typing or pasting
   * stops there.
   */
  fun onNameChange(name: String) = _uiState.update {
    it.copy(name = name.cutTo(UserProfile.MAX_NAME_LENGTH), error = null)
  }

  /** Also hides "reset email sent", which was about the address before the change. */
  fun onEmailChange(email: String) = _uiState.update {
    it.copy(email = email, error = null, isResetEmailSent = false)
  }

  fun onPasswordChange(password: String) = _uiState.update {
    it.copy(password = password, error = null)
  }

  /**
   * Switches between the log-in and sign-up forms, keeping what was typed. Tapping the form already
   * shown changes nothing, so its error stays until the user has read it.
   */
  fun switchMode(mode: AuthMode) = _uiState.update {
    if (it.mode == mode) it else it.copy(mode = mode, error = null, hasAttemptedSubmit = false)
  }

  /** Logs in or signs up, depending on the mode. Only marks the attempt if a field is invalid. */
  fun submit() {
    _uiState.update { it.copy(hasAttemptedSubmit = true) }
    val state = _uiState.value
    if (!state.canSubmit) return
    when (state.mode) {
      AuthMode.LOG_IN -> signIn()
      AuthMode.SIGN_UP -> signUp()
    }
  }

  /** "Resend email" on the "Check your inbox" step. */
  fun resendVerificationEmail() {
    val state = _uiState.value
    if (!state.canResend) return
    launchAction(onStart = { it.copy(isVerificationEmailResent = false) }) {
      when (val result = authRepository.resendVerificationEmail(state.email, state.password)) {
        is AuthResult.Success -> {
          _uiState.update { it.copy(isVerificationEmailResent = true) }
          startResendCooldown()
        }
        is AuthResult.Failure -> _uiState.update { it.copy(error = onCheckInbox(result.error)) }
      }
    }
  }

  /** "I've verified" on the "Check your inbox" step: tries to log in again. */
  fun confirmVerified() {
    if (_uiState.value.isLoading) return
    signIn()
  }

  /**
   * "Forgot password?" on the log-in form: opens the "Forgot password" step, with the typed email.
   * Empties the password, the one that was forgotten, so it is not still filled in when the user
   * comes back to log in with the new one. Ignored while a request runs, so its result cannot land
   * on the step.
   */
  fun openPasswordReset() {
    if (_uiState.value.isLoading) return
    _uiState.update {
      it.copy(
          password = "",
          isResettingPassword = true,
          isResetEmailSent = false,
          error = null,
          hasAttemptedSubmit = false,
      )
    }
  }

  /**
   * "Send reset email" on the "Forgot password" step. Only marks the attempt if the email is not an
   * EPFL address, and does nothing while a request runs or during the countdown.
   *
   * The email field can still be edited while the email is sent, so the answer is about the address
   * sent, not the one typed when it arrives: the countdown applies to the address sent, and the
   * confirmation or the error shows only if the field still holds that address.
   */
  fun sendPasswordReset() {
    _uiState.update { it.copy(hasAttemptedSubmit = true) }
    val state = _uiState.value
    if (!state.isEmailValid || !state.canSendReset) return
    val sentTo = EpflEmail.normalize(state.email)
    launchAction(onStart = { it.copy(isResetEmailSent = false) }) {
      val result = authRepository.sendPasswordResetEmail(state.email)
      if (result is AuthResult.Success) startResetCooldown(sentTo)
      _uiState.update {
        when {
          EpflEmail.normalize(it.email) != sentTo -> it
          result is AuthResult.Failure -> it.copy(error = result.error)
          else -> it.copy(isResetEmailSent = true)
        }
      }
    }
  }

  /**
   * Leaves "Check your inbox" or "Forgot password" for the form it came from, keeping what was
   * typed, e.g. when the email had a typo (a valid EPFL address, but not the user's) and the
   * verification email never arrives.
   *
   * Ignored while a request runs, so its result cannot land on the form. The countdowns keep
   * running for the address the email was sent to: going back must not be a way around them.
   *
   * @return true if the step was left, false if it was ignored.
   */
  fun backToForm(): Boolean {
    if (_uiState.value.isLoading) return false
    _uiState.update {
      it.copy(
          isAwaitingVerification = false,
          isVerificationEmailResent = false,
          isResettingPassword = false,
          isResetEmailSent = false,
          error = null,
          hasAttemptedSubmit = false,
      )
    }
    return true
  }

  /**
   * The error to show for [error] on "Check your inbox". The email and password there were already
   * accepted, so "wrong credentials" means the account no longer exists: it was not verified within
   * [SIGN_UP_EXPIRY_MINUTES] and the server deleted it.
   */
  private fun onCheckInbox(error: AuthError): AuthError =
      if (error == AuthError.WRONG_CREDENTIALS) AuthError.SIGN_UP_EXPIRED else error

  /** "Continue" on the "What's your name?" step. Only marks the attempt if the name is blank. */
  fun submitName() {
    _uiState.update { it.copy(hasAttemptedSubmit = true) }
    val state = _uiState.value
    val user = userWithoutName
    if (state.isLoading || state.isNameBlank || user == null) return
    launchAction { createProfile(user, state.name.trim()) }
  }

  private fun signIn() {
    val state = _uiState.value
    launchAction {
      when (val result = authRepository.signIn(state.email, state.password)) {
        is AuthResult.Success -> onVerifiedSignIn(result.data)
        is AuthResult.Failure ->
            _uiState.update {
              it.copy(
                  error =
                      if (it.isAwaitingVerification) onCheckInbox(result.error) else result.error,
                  // Only an EPFL address can wait for its verification email.
                  isAwaitingVerification =
                      it.isAwaitingVerification ||
                          (result.error == AuthError.EMAIL_NOT_VERIFIED && it.isEmailValid),
              )
            }
      }
    }
  }

  private fun signUp() {
    val state = _uiState.value
    launchAction {
      when (val result = authRepository.signUp(state.name, state.email, state.password)) {
        is AuthResult.Success -> {
          _uiState.update { it.copy(isAwaitingVerification = true) }
          startResendCooldown()
        }
        is AuthResult.Failure -> {
          _uiState.update {
            it.copy(
                error = result.error,
                // In both cases the account exists, so the user still has to verify it.
                isAwaitingVerification = result.error in ACCOUNT_CREATED_ERRORS,
            )
          }
          // Only the name failed: the verification email was sent, so Resend waits too.
          if (result.error == AuthError.NAME_NOT_SAVED) startResendCooldown()
        }
      }
    }
  }

  /**
   * Creates the profile, or first asks for the name when the account has none. The typed name is
   * only saved in the profile, never in the account, so the profile is read first: a user who
   * already has one is let in without being asked again.
   */
  private suspend fun onVerifiedSignIn(user: AuthUser) {
    if (user.name.isNotBlank()) {
      createProfile(user, user.name)
      return
    }
    val profile = profileRepository.getProfile(user.uid)
    when {
      profile.isFailure -> onProfileFailure()
      profile.getOrNull() != null -> onSignedIn()
      else -> askName(user)
    }
  }

  /** Opens the "What's your name?" step for [user], whose profile is created once they type it. */
  private fun askName(user: AuthUser) {
    userWithoutName = user
    _uiState.update {
      it.copy(isAskingName = true, isAwaitingVerification = false, hasAttemptedSubmit = false)
    }
  }

  /**
   * Creates the profile if it is missing, then lets the user in. The name is cut to
   * [UserProfile.MAX_NAME_LENGTH], as an account made before the limit may have a longer one, which
   * the Security Rules would refuse.
   */
  private suspend fun createProfile(user: AuthUser, name: String) {
    val created =
        profileRepository
            .createProfileIfMissing(user.uid, name.cutTo(UserProfile.MAX_NAME_LENGTH))
            .isSuccess
    userWithoutName = null
    if (created) onSignedIn() else onProfileFailure()
  }

  private fun onSignedIn() {
    _uiState.update {
      it.copy(isSignedIn = true, isAwaitingVerification = false, isAskingName = false)
    }
  }

  /**
   * Signs the user out when the profile cannot be read or created, so the next launch comes back
   * here instead of opening the app without a profile.
   */
  private fun onProfileFailure() {
    authRepository.signOut()
    _uiState.update {
      it.copy(
          error = AuthError.PROFILE_NOT_CREATED,
          // The account exists and is verified: the way back in is to log in again.
          mode = AuthMode.LOG_IN,
          isAwaitingVerification = false,
          isAskingName = false,
          hasAttemptedSubmit = false,
      )
    }
  }

  /** Leaving on the "What's your name?" step signs out, so no account stays without a profile. */
  override fun onCleared() {
    if (userWithoutName != null) authRepository.signOut()
  }

  /**
   * Disables "Resend email" for [RESEND_COOLDOWN_SECONDS], counting down once per second.
   *
   * The countdown lives in memory only, so restarting the app resets it. That is intended: it only
   * prevents accidental repeated taps, while Firebase rate-limits verification emails on the server
   * (reported as [AuthError.TOO_MANY_REQUESTS]).
   */
  private fun startResendCooldown() {
    resendCooldownJob?.cancel()
    _uiState.update { it.copy(resendCooldownEmail = EpflEmail.normalize(it.email)) }
    resendCooldownJob = countDown { seconds ->
      _uiState.update { it.copy(resendCooldownSeconds = seconds) }
    }
  }

  /**
   * Disables "Send reset email" the same way, with its own countdown, for [email], the normalized
   * address the reset email went to.
   */
  private fun startResetCooldown(email: String) {
    resetCooldownJob?.cancel()
    _uiState.update { it.copy(resetCooldownEmail = email) }
    resetCooldownJob = countDown { seconds ->
      _uiState.update { it.copy(resetCooldownSeconds = seconds) }
    }
  }

  /** Calls [onTick] with the seconds left, from [RESEND_COOLDOWN_SECONDS] down to 0. */
  private fun countDown(onTick: (Int) -> Unit): Job = viewModelScope.launch {
    for (seconds in RESEND_COOLDOWN_SECONDS downTo 1) {
      onTick(seconds)
      delay(1_000)
    }
    onTick(0)
  }

  /**
   * Runs [block] with the loading flag set, after clearing the previous error. The repository
   * reports failures as [AuthResult.Failure], but an exception it lets through is shown as
   * [AuthError.UNKNOWN] instead of crashing the app.
   */
  private fun launchAction(
      onStart: (AuthUiState) -> AuthUiState = { it },
      block: suspend () -> Unit,
  ) {
    _uiState.update { onStart(it.copy(isLoading = true, error = null)) }
    viewModelScope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        // Cancellation is not a failure: the screen is gone and nobody is waiting.
        throw e
      } catch (e: Exception) {
        _uiState.update { it.copy(error = AuthError.UNKNOWN) }
      } finally {
        _uiState.update { it.copy(isLoading = false) }
      }
    }
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val authRepository: AuthRepository = RepositoryProvider.authRepository,
      private val profileRepository: ProfileRepository = RepositoryProvider.profileRepository,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(AuthViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return AuthViewModel(authRepository, profileRepository) as T
    }
  }

  companion object {
    /**
     * How long a new account has to verify its email. After that a Cloud Function deletes it
     * (`functions/src/profile/expiredSignUps.ts`, `SIGN_UP_EXPIRY_MS`); keep both in sync.
     */
    const val SIGN_UP_EXPIRY_MINUTES = 5

    /** How long "Resend email" or "Send reset email" stays disabled after an email was sent. */
    private const val RESEND_COOLDOWN_SECONDS = 60

    /**
     * How long the profile is read at start before the user is let in anyway. Firestore takes about
     * 10 s to give up on a server that does not answer, too long to stare at a spinner.
     */
    internal const val PROFILE_CHECK_TIMEOUT_MS = 5_000L

    /** Sign-up failures that still created the account and sent (or tried to send) the email. */
    private val ACCOUNT_CREATED_ERRORS =
        setOf(AuthError.VERIFICATION_EMAIL_NOT_SENT, AuthError.NAME_NOT_SAVED)
  }
}
