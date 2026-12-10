// Made with Copilot
// Edited with Claude.

package com.swent.polyloop.ui.authentication

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.PasswordRuleList
import com.swent.polyloop.ui.theme.PolyLoopTheme

/** Space above the logo, shared by the form and the name step so the header does not move. */
internal val ScreenTopPadding = 59.dp

/**
 * Displays the login and sign-up forms and forwards user actions to [AuthViewModel].
 *
 * The host navigates once the ViewModel reports a verified signed-in user. When the account needs
 * email verification, the host shows the "Check your inbox" step instead, sharing this ViewModel
 * instance to retain the credentials needed for verification. "Forgot password?" makes the host
 * show the [ForgotPasswordScreen] step the same way.
 *
 * @param viewModel screen state holder. By default, it is obtained from the current
 *   [androidx.lifecycle.ViewModelStoreOwner].
 */
@Composable
fun AuthScreen(
    viewModel: AuthViewModel = viewModel(factory = AuthViewModel.Factory()),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  if (state.isAskingName) {
    NameStep(
        state = state,
        onNameChange = viewModel::onNameChange,
        onContinue = viewModel::submitName,
    )
    return
  }

  val colors = MaterialTheme.colorScheme
  val isSignUp = state.mode == AuthMode.SIGN_UP

  /*
   * Field validation is driven by the flags exposed by AuthUiState.
   *
   * Name and empty-password errors are shown after the user attempts to submit.
   * Email errors are shown as soon as the typed address doesn't match, or after submission.
   * When signing up, the broken password rules are listed as bullets under a header as soon as a
   * password is typed.
   */
  val emailError = state.emailErrorRes()

  val nameError =
      if (isSignUp && state.hasAttemptedSubmit && state.isNameBlank) {
        R.string.auth_name_required
      } else {
        null
      }

  val passwordError =
      if (state.hasAttemptedSubmit && state.isPasswordBlank) {
        R.string.auth_password_required
      } else {
        null
      }

  Column(
      modifier =
          Modifier.fillMaxSize()
              .background(colors.background)
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 14.dp)
              .padding(top = ScreenTopPadding)
  ) {
    Header()

    Spacer(Modifier.height(16.dp))

    SegmentedTabs(
        mode = state.mode,
        enabled = !state.isLoading,
        onModeChange = viewModel::switchMode,
    )

    Spacer(Modifier.height(16.dp))

    // The name field is only displayed in sign-up mode.
    if (isSignUp) {
      AuthTextField(
          label = stringResource(R.string.auth_name_label),
          value = state.name,
          placeholder = stringResource(R.string.auth_name_placeholder),
          onValueChange = viewModel::onNameChange,
          errorText = nameError?.let { stringResource(it) },
          testTag = C.Tag.auth_name_field,
          errorTestTag = C.Tag.auth_name_error,
          maxLength = UserProfile.MAX_NAME_LENGTH,
          counterTag = C.Tag.auth_name_counter,
      )

      Spacer(Modifier.height(4.dp))
    }

    AuthTextField(
        label = stringResource(R.string.auth_email_label),
        value = state.email,
        placeholder = stringResource(R.string.auth_email_placeholder),
        onValueChange = viewModel::onEmailChange,
        errorText = emailError?.let { stringResource(it) },
        keyboardType = KeyboardType.Email,
        testTag = C.Tag.auth_email_field,
        errorTestTag = C.Tag.auth_email_error,
    )

    Spacer(Modifier.height(4.dp))

    AuthTextField(
        label = stringResource(R.string.auth_password_label),
        value = state.password,
        placeholder = stringResource(R.string.auth_password_placeholder),
        onValueChange = viewModel::onPasswordChange,
        errorText = passwordError?.let { stringResource(it) },
        keyboardType = KeyboardType.Password,
        isPassword = true,
        testTag = C.Tag.auth_password_field,
        errorTestTag = C.Tag.auth_password_error,
        errorContent =
            if (state.shownPasswordRules.isNotEmpty()) {
              { PasswordRuleList(state.shownPasswordRules) }
            } else {
              null
            },
    )

    if (!isSignUp) {
      TextButton(
          onClick = viewModel::openPasswordReset,
          enabled = !state.isLoading,
          modifier = Modifier.align(Alignment.End).testTag(C.Tag.auth_forgot_password_link),
      ) {
        Text(text = stringResource(R.string.auth_forgot_password), fontSize = 15.sp)
      }
    }

    Spacer(Modifier.height(20.dp))

    AuthButton(
        text = stringResource(if (isSignUp) R.string.auth_signup else R.string.auth_login),
        onClick = viewModel::submit,
        enabled = !state.isLoading,
        testTag = if (isSignUp) C.Tag.auth_signup_button else C.Tag.auth_login_button,
    )

    AuthMessage(state.error)
  }
}

/**
 * The error under the email field, or null: shown as soon as the typed address does not match, or
 * once the user pressed the main button with no address.
 */
@StringRes
internal fun AuthUiState.emailErrorRes(): Int? =
    when {
      isEmailValid || (email.isEmpty() && !hasAttemptedSubmit) -> null
      email.isBlank() -> R.string.auth_email_required
      else -> R.string.auth_email_invalid_domain
    }

/** Converts an authentication failure into the string resource of the message shown to the user. */
@StringRes
internal fun AuthError.messageRes(): Int =
    when (this) {
      AuthError.WRONG_CREDENTIALS -> R.string.auth_error_wrong_credentials
      AuthError.WEAK_PASSWORD -> R.string.auth_error_weak_password
      AuthError.PASSWORD_TOO_LONG -> R.string.auth_error_password_too_long
      AuthError.EMAIL_NOT_VERIFIED -> R.string.auth_error_email_not_verified
      AuthError.TOO_MANY_REQUESTS -> R.string.auth_error_too_many_requests
      AuthError.NETWORK -> R.string.auth_error_network
      AuthError.UNKNOWN -> R.string.auth_error_unknown
      AuthError.NAME_REQUIRED -> R.string.auth_name_required
      AuthError.INVALID_DOMAIN -> R.string.auth_email_invalid_domain
      AuthError.EMAIL_ALREADY_IN_USE -> R.string.auth_error_email_already_in_use
      AuthError.VERIFICATION_EMAIL_NOT_SENT -> R.string.auth_error_verification_email_not_sent
      AuthError.NAME_NOT_SAVED -> R.string.auth_error_name_not_saved
      AuthError.PROFILE_NOT_CREATED -> R.string.auth_error_profile_not_created
      AuthError.SIGN_UP_EXPIRED -> R.string.auth_error_sign_up_expired
    }

/** Preview of the login form backed by an in-memory authentication repository. */
@Preview(showBackground = true)
@Composable
private fun AuthScreenLogInPreview() {
  val viewModel = remember {
    AuthViewModel(FakeAuthRepository(), FakeProfileRepository()).also {
      it.switchMode(AuthMode.LOG_IN)
    }
  }

  PolyLoopTheme { AuthScreen(viewModel = viewModel) }
}

/** Preview of the sign-up form backed by an in-memory authentication repository. */
@Preview(showBackground = true)
@Composable
private fun AuthScreenSignUpPreview() {
  val viewModel = remember {
    AuthViewModel(FakeAuthRepository(), FakeProfileRepository()).also {
      it.switchMode(AuthMode.SIGN_UP)
    }
  }

  PolyLoopTheme { AuthScreen(viewModel = viewModel) }
}
