// Made with Claude.

package com.swent.polyloop.ui.profile

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.authentication.messageRes
import com.swent.polyloop.ui.components.PasswordRuleList

/** What the "Change password" form sends to the ViewModel. Does nothing by default. */
data class ChangePasswordActions(
    val onOpen: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onCurrentChange: (String) -> Unit = {},
    val onNewChange: (String) -> Unit = {},
    val onConfirmationChange: (String) -> Unit = {},
    val onSend: () -> Unit = {},
)

/**
 * The part of Edit profile under "Save": a "Change password" button that opens the form, and once a
 * change went through, "Your password was changed.". The form has the current password, the new one
 * (with the rules it still breaks) and the new one again, each with a show/hide button, then
 * "Cancel" and "Change password". Everything in it is disabled while the change is sent, and the
 * send button also offline or while the form is not valid.
 */
@Composable
fun ChangePasswordSection(uiState: EditProfileUiState, actions: ChangePasswordActions) {
  val form = uiState.password
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    HorizontalDivider()
    if (!form.isOpen) {
      OutlinedButton(
          onClick = actions.onOpen,
          modifier = Modifier.fillMaxWidth().testTag(C.Tag.edit_profile_change_password_button),
      ) {
        Text(stringResource(R.string.edit_profile_change_password))
      }
      if (form.isChanged) {
        Text(
            text = stringResource(R.string.edit_profile_password_changed),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().testTag(C.Tag.edit_profile_password_changed),
        )
      }
    } else {
      ChangePasswordForm(uiState, actions)
    }
  }
}

@Composable
private fun ChangePasswordForm(uiState: EditProfileUiState, actions: ChangePasswordActions) {
  val form = uiState.password
  val enabled = !form.isChanging
  Text(
      text = stringResource(R.string.edit_profile_change_password),
      style = MaterialTheme.typography.titleMedium,
  )
  PasswordField(
      value = form.current,
      onValueChange = actions.onCurrentChange,
      label = R.string.edit_profile_current_password,
      enabled = enabled,
      testTag = C.Tag.edit_profile_current_password_field,
  )
  PasswordField(
      value = form.new,
      onValueChange = actions.onNewChange,
      label = R.string.edit_profile_new_password,
      enabled = enabled,
      testTag = C.Tag.edit_profile_new_password_field,
      error =
          if (form.failedRules.isEmpty()) null
          else {
            { Column { PasswordRuleList(form.failedRules) } }
          },
  )
  PasswordField(
      value = form.confirmation,
      onValueChange = actions.onConfirmationChange,
      label = R.string.edit_profile_password_confirmation,
      enabled = enabled,
      testTag = C.Tag.edit_profile_password_confirmation_field,
      error =
          if (!form.isMismatch) null
          else {
            {
              Text(
                  text = stringResource(R.string.edit_profile_password_mismatch),
                  modifier = Modifier.testTag(C.Tag.edit_profile_password_mismatch),
              )
            }
          },
  )
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    OutlinedButton(
        onClick = actions.onClose,
        enabled = enabled,
        modifier = Modifier.weight(1f).testTag(C.Tag.edit_profile_password_cancel_button),
    ) {
      Text(stringResource(R.string.edit_profile_cancel))
    }
    Button(
        onClick = actions.onSend,
        enabled = uiState.canChangePassword,
        modifier = Modifier.weight(1f).testTag(C.Tag.edit_profile_password_send_button),
    ) {
      if (form.isChanging) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp).testTag(C.Tag.edit_profile_password_sending),
            strokeWidth = 2.dp,
        )
      } else {
        Text(stringResource(R.string.edit_profile_change_password))
      }
    }
  }
  form.error?.let { error ->
    Text(
        text = stringResource(error.changePasswordMessageRes()),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().testTag(C.Tag.edit_profile_password_error),
    )
  }
}

/**
 * A password field, hidden until its eye button shows it.
 *
 * @param error shown under the field, which is then marked as wrong; null when there is none.
 */
@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes label: Int,
    enabled: Boolean,
    testTag: String,
    error: (@Composable () -> Unit)? = null,
) {
  var shown by rememberSaveable { mutableStateOf(false) }
  OutlinedTextField(
      value = value,
      onValueChange = onValueChange,
      label = { Text(stringResource(label)) },
      singleLine = true,
      enabled = enabled,
      isError = error != null,
      supportingText = error,
      visualTransformation =
          if (shown) VisualTransformation.None else PasswordVisualTransformation(),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
      trailingIcon = {
        IconButton(onClick = { shown = !shown }, enabled = enabled) {
          Icon(
              painter =
                  painterResource(
                      if (shown) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                  ),
              contentDescription =
                  stringResource(
                      if (shown) R.string.edit_profile_hide_password
                      else R.string.edit_profile_show_password
                  ),
          )
        }
      },
      modifier = Modifier.fillMaxWidth().testTag(testTag),
  )
}

/** The message of a failed change: a wrong password here is the current one, never the email. */
@StringRes
internal fun AuthError.changePasswordMessageRes(): Int =
    if (this == AuthError.WRONG_CREDENTIALS) R.string.edit_profile_wrong_current_password
    else messageRes()
