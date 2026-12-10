// Made with Claude.

package com.swent.polyloop.ui.authentication

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.resources.C

/** Renders the PolyLoop wordmark and the short description shown above the authentication form. */
@Composable
internal fun Header() {
  val colors = MaterialTheme.colorScheme
  val wordmarkStart = stringResource(R.string.auth_wordmark_start)
  val wordmarkEnd = stringResource(R.string.auth_wordmark_end)

  Text(
      text =
          buildAnnotatedString {
            withStyle(SpanStyle(color = colors.onBackground)) { append(wordmarkStart) }
            withStyle(SpanStyle(color = colors.primary)) { append(wordmarkEnd) }
          },
      fontSize = 44.sp,
      fontWeight = FontWeight.ExtraBold,
      letterSpacing = (-1.5).sp,
  )

  Text(
      text = stringResource(R.string.auth_tagline),
      color = colors.onSurfaceVariant,
      fontSize = 16.sp,
      modifier = Modifier.padding(top = 8.dp),
  )
}

/**
 * Shows the login and sign-up choices as mutually exclusive tabs.
 *
 * @param mode currently selected authentication mode.
 * @param enabled whether the user can switch tabs; false while a request runs.
 * @param onModeChange called with the mode selected by the user.
 */
@Composable
internal fun SegmentedTabs(
    mode: AuthMode,
    enabled: Boolean,
    onModeChange: (AuthMode) -> Unit,
) {
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .selectableGroup()
              .background(
                  MaterialTheme.colorScheme.surfaceVariant,
                  RoundedCornerShape(16.dp),
              )
              .padding(4.dp)
  ) {
    Tab(
        text = stringResource(R.string.auth_signup),
        selected = mode == AuthMode.SIGN_UP,
        enabled = enabled,
        testTag = C.Tag.auth_signup_tab,
    ) {
      onModeChange(AuthMode.SIGN_UP)
    }

    Tab(
        text = stringResource(R.string.auth_login),
        selected = mode == AuthMode.LOG_IN,
        enabled = enabled,
        testTag = C.Tag.auth_login_tab,
    ) {
      onModeChange(AuthMode.LOG_IN)
    }
  }
}

/**
 * Renders one selectable tab within [SegmentedTabs].
 *
 * @param text visible tab label.
 * @param selected whether this tab represents the current mode.
 * @param enabled whether the tab can be selected.
 * @param testTag semantic test tag for UI tests.
 * @param onClick called when the tab is selected.
 */
@Composable
private fun RowScope.Tab(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme

  Box(
      contentAlignment = Alignment.Center,
      modifier =
          Modifier.weight(1f)
              .heightIn(min = dimensionResource(R.dimen.auth_tab_min_height))
              .clip(RoundedCornerShape(12.dp))
              .background(
                  if (selected) {
                    colors.surface
                  } else {
                    colors.surfaceVariant
                  }
              )
              .selectable(
                  selected = selected,
                  enabled = enabled,
                  interactionSource = remember { MutableInteractionSource() },
                  indication = null,
                  role = Role.Tab,
                  onClick = onClick,
              )
              .testTag(testTag),
  ) {
    Text(
        text = text,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        color =
            if (selected) {
              colors.onSurface
            } else {
              colors.onSurfaceVariant
            },
    )
  }
}

/**
 * Renders a labeled text field and its validation messages, in an error slot with a minimum height
 * so the form does not jump when one message appears.
 *
 * Password values are obscured when [isPassword] is true.
 *
 * @param label visible field label.
 * @param value current field value.
 * @param placeholder hint shown while the field is empty.
 * @param onValueChange called when the user edits the value.
 * @param errorText validation message, or null when the field has no visible error.
 * @param testTag semantic test tag for UI tests.
 * @param errorTestTag semantic test tag of the validation message for UI tests.
 * @param keyboardType keyboard layout requested for the field.
 * @param isPassword whether to obscure the entered value.
 * @param errorContent error shown instead of [errorText], such as a list of messages; null when
 *   there is none.
 * @param maxLength when set, a "used / max" character counter shows under the field, at the end.
 *   The cap itself is applied by the ViewModel, which cuts the text it stores.
 * @param counterTag the counter's test tag, used only with [maxLength].
 */
@Composable
internal fun AuthTextField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    errorText: String?,
    testTag: String,
    errorTestTag: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
    errorContent: (@Composable () -> Unit)? = null,
    maxLength: Int? = null,
    counterTag: String = "",
) {
  val colors = MaterialTheme.colorScheme

  Text(
      text = label,
      color = colors.onSurface,
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      modifier = Modifier.padding(bottom = 8.dp),
  )

  OutlinedTextField(
      value = value,
      onValueChange = onValueChange,
      placeholder = {
        Text(
            text = placeholder,
            color = colors.onSurfaceVariant,
            fontSize = 18.sp,
        )
      },
      singleLine = true,
      shape = RoundedCornerShape(14.dp),
      isError = errorText != null || errorContent != null,
      visualTransformation =
          if (isPassword) {
            PasswordVisualTransformation()
          } else {
            VisualTransformation.None
          },
      keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
      textStyle =
          TextStyle(
              fontSize = 18.sp,
              color = colors.onSurface,
          ),
      colors =
          OutlinedTextFieldDefaults.colors(
              focusedContainerColor = colors.surface,
              unfocusedContainerColor = colors.surface,
              focusedBorderColor = colors.onSurface,
              unfocusedBorderColor = colors.outline,
              cursorColor = colors.primary,
          ),
      modifier =
          Modifier.fillMaxWidth()
              .heightIn(min = dimensionResource(R.dimen.auth_field_min_height))
              .testTag(testTag),
  )

  // Keep a minimum height so the form does not jump when one error appears; several errors grow it.
  Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      if (errorContent != null) {
        errorContent()
      } else if (errorText != null) {
        Text(
            text = errorText,
            color = colors.error,
            fontSize = 13.sp,
            modifier = Modifier.testTag(errorTestTag),
        )
      }
    }
    if (maxLength != null) {
      Text(
          text = stringResource(R.string.name_character_count, value.length, maxLength),
          color = colors.onSurfaceVariant,
          fontSize = 13.sp,
          modifier = Modifier.padding(start = 8.dp).testTag(counterTag),
      )
    }
  }
}

/**
 * Displays a form action: filled for the main one, outlined for a [secondary] one.
 *
 * @param text button label.
 * @param onClick action invoked when enabled and pressed.
 * @param enabled whether the user can invoke the action.
 * @param testTag semantic test tag for UI tests.
 * @param secondary shows the outlined style, e.g. for "Resend email" below the main action.
 */
@Composable
internal fun AuthButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean,
    testTag: String,
    secondary: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(14.dp)
  val modifier =
      Modifier.fillMaxWidth()
          .heightIn(min = dimensionResource(R.dimen.auth_button_min_height))
          .testTag(testTag)
  val label: @Composable RowScope.() -> Unit = {
    Text(
        text = text,
        fontSize = 17.sp,
        fontWeight = FontWeight.Medium,
    )
  }

  if (secondary) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        border = BorderStroke(1.dp, colors.outline),
        colors =
            ButtonDefaults.outlinedButtonColors(
                containerColor = colors.surface,
                contentColor = colors.onSurface,
            ),
        modifier = modifier,
        content = label,
    )
  } else {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = colors.primary,
                contentColor = colors.onPrimary,
            ),
        elevation =
            ButtonDefaults.buttonElevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
                focusedElevation = 0.dp,
                hoveredElevation = 0.dp,
                disabledElevation = 0.dp,
            ),
        modifier = modifier,
        content = label,
    )
  }
}

/**
 * Shows the latest authentication error, or else the "email sent again" confirmation, below the
 * primary action. The area keeps a minimum height so the layout does not jump when a message
 * appears, and grows for a message too long for it.
 *
 * @param isEmailResent shows the confirmation of "Resend email" when there is no error.
 * @param centered centers the message, for the centered "Check your inbox" step.
 */
@Composable
internal fun AuthMessage(
    error: AuthError?,
    modifier: Modifier = Modifier,
    isEmailResent: Boolean = false,
    centered: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme
  val textAlign = if (centered) TextAlign.Center else TextAlign.Start
  Column(
      modifier = modifier.heightIn(min = 36.dp).fillMaxWidth(),
      horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
  ) {
    when {
      error != null ->
          Text(
              text = stringResource(error.messageRes()),
              color = colors.error,
              fontSize = 13.sp,
              textAlign = textAlign,
              modifier = Modifier.padding(top = 4.dp).testTag(C.Tag.auth_error),
          )
      isEmailResent ->
          Text(
              text = stringResource(R.string.auth_email_resent),
              color = colors.onSurfaceVariant,
              fontSize = 13.sp,
              textAlign = textAlign,
              modifier = Modifier.padding(top = 4.dp).testTag(C.Tag.auth_email_resent),
          )
    }
  }
}
