// Made with Claude.

package com.swent.polyloop.ui.wallet

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.wallet.FakeWalletRepository
import com.swent.polyloop.model.wallet.Wallet
import com.swent.polyloop.resources.C
import java.text.NumberFormat
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RechargeSheetTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  /** [n] with the device's thousands separator, as `%,d` writes it ("99,999", "99 999"…). */
  private fun formatted(n: Int): String =
      NumberFormat.getIntegerInstance(context.resources.configuration.locales[0]).format(n)

  private val wallets = FakeWalletRepository(wallet = Wallet(available = 120))
  private val connectivity = FakeConnectivityRepository(online = true)

  /** The Wallet screen on a real ViewModel over the fakes, with the sheet open. */
  private fun openSheet() {
    val viewModel =
        WalletViewModel(
            wallets,
            FakeAuthRepository(signedInUser = AuthUser("me", "me@epfl.ch", "Me")),
            connectivity,
        )
    composeTestRule.setContent { WalletScreen(viewModel) }
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(C.Tag.wallet_available).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sheet).assertIsDisplayed()
  }

  private fun type(text: String) {
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_amount_field).performTextInput(text)
  }

  private fun sheetIsGone() =
      composeTestRule.onAllNodesWithTag(C.Tag.wallet_recharge_sheet).fetchSemanticsNodes().isEmpty()

  @Test
  fun theSheetOpensFromTheRechargeButtonWithItsPlaceholders() {
    openSheet()

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_notice).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("0 PolyPoints")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_new_balance).assertTextEquals("120 PP")
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_confirm)
        .assertIsNotEnabled()
        .assertTextEquals(context.getString(R.string.wallet_recharge))
    composeTestRule
        .onAllNodesWithTag(C.Tag.wallet_recharge_error, useUnmergedTree = true)
        .assertCountEquals(0)
  }

  @Test
  fun theSummaryAndTheButtonFollowTheTypedAmount() {
    openSheet()

    type("50")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("50 PolyPoints")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_new_balance).assertTextEquals("170 PP")
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_confirm)
        .assertIsEnabled()
        .assertTextEquals("Recharge 50 CHF")
  }

  @Test
  fun anAmountOfOneSaysOnePolyPoint() {
    openSheet()

    type("1")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("1 PolyPoint")
  }

  @Test
  fun anInvalidAmountShowsItsErrorAndKeepsTheButtonDisabled() {
    openSheet()

    type("0")

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_error, useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.wallet_recharge_error_too_low, 1))
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("0 PolyPoints")
  }

  @Test
  fun anAmountAboveTheMaximumShowsTheMaximumError() {
    openSheet()

    type("100000")

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_error, useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.wallet_recharge_error_too_high, 99_999))
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_error, useUnmergedTree = true)
        .assertTextEquals("The maximum is ${formatted(99_999)} CHF.")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).assertIsNotEnabled()
  }

  @Test
  fun anEmptiedFieldShowsTheEmptyError() {
    openSheet()

    type("5")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_amount_field).performTextClearance()

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_error, useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.wallet_recharge_error_empty))
  }

  @Test
  fun aTypedDecimalShowsTheNotWholeErrorAndNeverBecomesAnotherAmount() {
    openSheet()

    type("12.50")

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_error, useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.wallet_recharge_error_not_whole))
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("0 PolyPoints")
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_confirm)
        .assertIsNotEnabled()
        .assertTextEquals(context.getString(R.string.wallet_recharge))
    composeTestRule.onAllNodesWithText("1250", substring = true).assertCountEquals(0)
    composeTestRule.onAllNodesWithText("12.50", substring = true).assertCountEquals(1)
  }

  @Test
  fun pastedThousandsSeparatorsAreDropped() {
    openSheet()

    type("1 0'0\u20190")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("1000 PolyPoints")
  }

  @Test
  fun theButtonShowsASpinnerWhileSendingAndCannotBeTappedTwice() {
    val gate = CompletableDeferred<Unit>()
    wallets.gate = gate
    openSheet()
    type("50")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).performClick()

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sending).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).performClick()
    assertEquals(listOf("me" to 50), wallets.recharges)
    gate.complete(Unit)
  }

  private fun failAndWaitForTheMessage(cause: Throwable) {
    openSheet()
    wallets.failure = cause
    type("50")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodesWithTag(C.Tag.wallet_recharge_failed)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    // The amount is kept.
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("50 PolyPoints")
  }

  private fun assertFailureText(text: String) {
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_failed).assertTextEquals(text)
  }

  @Test
  fun anOverflowShowsTheBalanceTooHighText() {
    failAndWaitForTheMessage(ArithmeticException("overflow"))

    assertFailureText(context.getString(R.string.wallet_recharge_error_overflow))
  }

  @Test
  fun aRefusedAmountShowsTheRangeText() {
    failAndWaitForTheMessage(IllegalArgumentException("The recharge was refused"))

    assertFailureText(context.getString(R.string.wallet_recharge_error_refused, 1, 99_999))
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_recharge_failed)
        .assertTextEquals(
            "The amount was refused. Enter a whole number from 1 to ${formatted(99_999)} CHF."
        )
  }

  private fun assertGenericForRawCode(raw: String) {
    failAndWaitForTheMessage(IllegalStateException(raw))

    assertFailureText(context.getString(R.string.wallet_recharge_failed))
    composeTestRule.onAllNodesWithText(raw).assertCountEquals(0)
  }

  @Test fun anInternalErrorShowsTheGenericTextNotItsCode() = assertGenericForRawCode("INTERNAL")

  @Test
  fun anUnavailableErrorShowsTheGenericTextNotItsCode() = assertGenericForRawCode("UNAVAILABLE")

  @Test
  fun aDeadlineErrorShowsTheGenericTextNotItsCode() = assertGenericForRawCode("DEADLINE_EXCEEDED")

  @Test
  fun theSheetCannotBeClosedWhileSending() {
    val gate = CompletableDeferred<Unit>()
    wallets.gate = gate
    openSheet()
    type("50")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).performClick()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sending).assertIsDisplayed()

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sheet).performTouchInput { swipeDown() }
    composeTestRule.waitForIdle()
    // Espresso, not the activity's back dispatcher: the sheet is its own dialog window.
    Espresso.pressBack()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sheet).assertIsDisplayed()
    gate.complete(Unit)
    composeTestRule.waitUntil(timeoutMillis = 5_000) { sheetIsGone() }
  }

  @Test
  fun theSheetClosesWithBackWhenNothingIsSending() {
    openSheet()

    // Espresso, not the activity's back dispatcher: the sheet is its own dialog window.
    Espresso.pressBack()

    composeTestRule.waitUntil(timeoutMillis = 5_000) { sheetIsGone() }
  }

  @Test
  fun aFailureShowsAnErrorAndKeepsTheAmount() {
    openSheet()
    wallets.failure = IllegalStateException("down")
    type("50")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodesWithTag(C.Tag.wallet_recharge_failed)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sheet).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_you_get).assertTextEquals("50 PolyPoints")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).assertIsEnabled()
  }

  @Test
  fun editingTheAmountHidesAnEarlierFailure() {
    openSheet()
    wallets.failure = IllegalStateException("down")
    type("50")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodesWithTag(C.Tag.wallet_recharge_failed)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }

    type("1")

    composeTestRule.onAllNodesWithTag(C.Tag.wallet_recharge_failed).assertCountEquals(0)
  }

  @Test
  fun aSuccessClosesTheSheetAndTheBalanceUpdatesFromTheRepository() {
    openSheet()
    type("50")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000) { sheetIsGone() }
    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("170")
    assertEquals(listOf("me" to 50), wallets.recharges)
  }

  @Test
  fun doneOnTheKeyboardWithAValidAmountConfirmsTheRecharge() {
    openSheet()
    type("50")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_amount_field).performImeAction()

    composeTestRule.waitUntil(timeoutMillis = 5_000) { sheetIsGone() }
    assertEquals(listOf("me" to 50), wallets.recharges)
  }

  @Test
  fun doneOnTheKeyboardWithAnInvalidAmountSendsNothing() {
    openSheet()
    type("0")

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_amount_field).performImeAction()

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sheet).assertIsDisplayed()
    assertTrue(wallets.recharges.isEmpty())
  }

  @Test
  fun confirmIsDisabledOfflineEvenWithAValidAmount() {
    openSheet()
    type("50")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).assertIsEnabled()

    connectivity.setOnline(false)

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_confirm).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_offline).assertIsDisplayed()
  }
}
