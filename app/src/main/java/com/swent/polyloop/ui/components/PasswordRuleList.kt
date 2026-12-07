// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.PasswordRule
import com.swent.polyloop.resources.C

/** The accepted special characters, spaced so that each one reads on its own. */
private val SHOWN_SPECIAL_CHARACTERS =
    PasswordRule.SPECIAL_CHARACTERS.asIterable().joinToString(" ")

/**
 * Lists the password rules still broken, as bullet points under a header. Shown under a new
 * password, on sign-up and on Edit profile. The special character rule lists the accepted
 * characters on a line under it, since other symbols do not count.
 *
 * @param rules the broken rules, in display order; not empty.
 */
@Composable
fun PasswordRuleList(rules: List<PasswordRule>) {
  val color = MaterialTheme.colorScheme.error
  // A bullet list keeps its lines tight; the theme's default line height spreads them out.
  val lineHeight = 16.sp

  Text(
      text = stringResource(R.string.auth_password_rules_header),
      color = color,
      fontSize = 13.sp,
      lineHeight = lineHeight,
      modifier = Modifier.testTag(C.Tag.auth_password_rules_header),
  )
  rules.forEach { rule ->
    // Wrapped lines stay aligned with the text of their bullet.
    Row {
      Text(
          text = stringResource(R.string.auth_password_rule_bullet),
          color = color,
          fontSize = 13.sp,
          lineHeight = lineHeight,
          modifier = Modifier.padding(start = 4.dp, end = 6.dp),
      )
      Column {
        Text(
            text = stringResource(rule.messageRes()),
            color = color,
            fontSize = 13.sp,
            lineHeight = lineHeight,
            modifier = Modifier.testTag(C.Tag.auth_password_rule),
        )
        if (rule == PasswordRule.SPECIAL) {
          Text(
              text =
                  stringResource(
                      R.string.auth_password_rule_special_accepted,
                      SHOWN_SPECIAL_CHARACTERS,
                  ),
              color = color,
              fontSize = 13.sp,
              lineHeight = lineHeight,
              modifier = Modifier.testTag(C.Tag.auth_password_special_characters),
          )
        }
      }
    }
  }
}

/** Converts a broken password rule into the string resource of its error message. */
@StringRes
fun PasswordRule.messageRes(): Int =
    when (this) {
      PasswordRule.MIN_LENGTH -> R.string.auth_password_rule_min_length
      PasswordRule.UPPERCASE -> R.string.auth_password_rule_uppercase
      PasswordRule.LOWERCASE -> R.string.auth_password_rule_lowercase
      PasswordRule.DIGIT -> R.string.auth_password_rule_digit
      PasswordRule.SPECIAL -> R.string.auth_password_rule_special
    }
