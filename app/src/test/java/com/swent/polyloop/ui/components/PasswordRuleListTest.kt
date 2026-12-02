// Made with Claude.

package com.swent.polyloop.ui.components

import com.swent.polyloop.R
import com.swent.polyloop.model.auth.PasswordRule
import org.junit.Assert.assertEquals
import org.junit.Test

class PasswordRuleListTest {

  @Test
  fun everyPasswordRuleMapsToItsMessage() {
    val expected =
        mapOf(
            PasswordRule.MIN_LENGTH to R.string.auth_password_rule_min_length,
            PasswordRule.UPPERCASE to R.string.auth_password_rule_uppercase,
            PasswordRule.LOWERCASE to R.string.auth_password_rule_lowercase,
            PasswordRule.DIGIT to R.string.auth_password_rule_digit,
            PasswordRule.SPECIAL to R.string.auth_password_rule_special,
        )

    assertEquals(expected, PasswordRule.entries.associateWith { it.messageRes() })
  }
}
