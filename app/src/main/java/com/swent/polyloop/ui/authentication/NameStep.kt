// Made with Claude.

package com.swent.polyloop.ui.authentication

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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.polyloop.R
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C

/**
 * Asks for the name of a verified user whose name could not be saved at sign-up, before their
 * profile is created.
 *
 * @param state current screen state; only the name, loading flag and error are used.
 * @param onNameChange called when the user edits the name.
 * @param onContinue called when the user presses "Continue".
 */
@Composable
internal fun NameStep(
    state: AuthUiState,
    onNameChange: (String) -> Unit,
    onContinue: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme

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

    Text(
        text = stringResource(R.string.auth_name_step_title),
        color = colors.onBackground,
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold,
    )

    Spacer(Modifier.height(16.dp))

    AuthTextField(
        label = stringResource(R.string.auth_name_label),
        value = state.name,
        placeholder = stringResource(R.string.auth_name_placeholder),
        onValueChange = onNameChange,
        errorText =
            if (state.hasAttemptedSubmit && state.isNameBlank) {
              stringResource(R.string.auth_name_required)
            } else {
              null
            },
        testTag = C.Tag.auth_name_field,
        errorTestTag = C.Tag.auth_name_error,
        maxLength = UserProfile.MAX_NAME_LENGTH,
        counterTag = C.Tag.auth_name_counter,
    )

    Spacer(Modifier.height(20.dp))

    AuthButton(
        text = stringResource(R.string.auth_continue),
        onClick = onContinue,
        enabled = !state.isLoading,
        testTag = C.Tag.auth_name_continue_button,
    )

    AuthMessage(state.error)
  }
}
