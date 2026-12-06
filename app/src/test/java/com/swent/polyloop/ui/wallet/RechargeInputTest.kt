// Made with Claude.

package com.swent.polyloop.ui.wallet

import com.swent.polyloop.model.wallet.WalletRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RechargeInputTest {

  @Test
  fun aWholeAmountInRangeHasNoError() {
    listOf("1", "50", " 50 ", "007", WalletRepository.MAX_RECHARGE.toString()).forEach {
      assertNull(it, rechargeInputError(it))
    }
  }

  @Test
  fun anEmptyOrBlankTextIsEmpty() {
    assertEquals(RechargeInputError.EMPTY, rechargeInputError(""))
    assertEquals(RechargeInputError.EMPTY, rechargeInputError("   "))
  }

  @Test
  fun zeroAndNegativeAmountsAreTooLow() {
    assertEquals(RechargeInputError.TOO_LOW, rechargeInputError("0"))
    assertEquals(RechargeInputError.TOO_LOW, rechargeInputError("-5"))
  }

  @Test
  fun anAmountAboveTheMaximumIsTooHighEvenWhenItOverflowsAnInt() {
    assertEquals(
        RechargeInputError.TOO_HIGH,
        rechargeInputError((WalletRepository.MAX_RECHARGE + 1).toString()),
    )
    assertEquals(RechargeInputError.TOO_HIGH, rechargeInputError("99999999999999999999"))
  }

  @Test
  fun aDecimalOrLettersAreNotWhole() {
    listOf("5.5", "5,5", "abc", "-", "1e3").forEach {
      assertEquals(it, RechargeInputError.NOT_WHOLE, rechargeInputError(it))
    }
  }

  @Test
  fun theAmountIsTheNumberOnlyWhenValid() {
    assertEquals(50, rechargeAmount(" 50 "))
    assertNull(rechargeAmount("0"))
    assertNull(rechargeAmount("100000"))
    assertNull(rechargeAmount(""))
  }

  @Test
  fun theFilterDropsWhitespaceAndApostrophesOnly() {
    assertEquals("1000", filterRechargeInput("1 000"))
    assertEquals("1000", filterRechargeInput("1'000"))
    assertEquals("1000", filterRechargeInput("1\u2019000\u00a0"))
    assertEquals("12.50", filterRechargeInput("12.50"))
    assertEquals("5a0", filterRechargeInput("5a 0"))
  }

  @Test
  fun aDecimalIsNotWholeAndHasNoAmount() {
    assertEquals(RechargeInputError.NOT_WHOLE, rechargeInputError(filterRechargeInput("12.50")))
    assertNull(rechargeAmount(filterRechargeInput("12.50")))
    assertEquals(RechargeInputError.NOT_WHOLE, rechargeInputError("1,5"))
  }
}
