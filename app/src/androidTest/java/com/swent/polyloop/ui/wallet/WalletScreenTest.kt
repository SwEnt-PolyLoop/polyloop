// Made with Claude.

package com.swent.polyloop.ui.wallet

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.wallet.FakeWalletRepository
import com.swent.polyloop.model.wallet.STARTING_BALANCE_ROW_ID
import com.swent.polyloop.model.wallet.Wallet
import com.swent.polyloop.model.wallet.WalletTransaction
import com.swent.polyloop.model.wallet.WalletTransactionType
import com.swent.polyloop.resources.C
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WalletScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val today = LocalDate.of(2026, 10, 30)

  // Noon UTC is the same calendar day in every time zone from UTC-11 to UTC+11.
  private val threeOct = Instant.parse("2026-10-03T12:00:00Z")

  private fun tx(
      id: String,
      type: WalletTransactionType,
      amount: Int,
      item: String = "",
      date: Instant = threeOct,
  ) = WalletTransaction(id, type, amount, item, date)

  private fun state(
      wallet: Wallet? = Wallet(available = 120, heldAsDeposits = 150),
      history: List<WalletTransaction>? = emptyList(),
      isLoading: Boolean = false,
      errorMsg: String? = null,
      isOffline: Boolean = false,
      isUnreachable: Boolean = false,
  ) =
      WalletUiState(
          wallet = wallet,
          history = history,
          isLoading = isLoading,
          errorMsg = errorMsg,
          isOffline = isOffline,
          isUnreachable = isUnreachable,
      )

  private fun setContent(
      state: WalletUiState,
      onRetry: () -> Unit = {},
      onRecharge: () -> Unit = {},
  ) {
    composeTestRule.setContent {
      WalletContent(uiState = state, onRetry = onRetry, onRecharge = onRecharge, today = today)
    }
  }

  private fun inRow(id: String, tag: String) =
      composeTestRule.onNode(
          hasTestTag(tag) and hasAnyAncestor(hasTestTag(C.Tag.wallet_row_ + id)),
          useUnmergedTree = true,
      )

  @Test
  fun availableBalanceAndHeldAsDepositsAreShown() {
    setContent(state())

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("120")
    composeTestRule.onNodeWithTag(C.Tag.wallet_held_deposits).assertTextEquals("150 PP")
  }

  @Test
  fun heldForRentalsIsHiddenWhenItIsZero() {
    setContent(state())

    composeTestRule.onNodeWithTag(C.Tag.wallet_held_rentals).assertDoesNotExist()
  }

  @Test
  fun heldForRentalsShowsItsAmountWhenAboveZero() {
    setContent(state(wallet = Wallet(available = 120, heldAsDeposits = 150, heldForRentals = 30)))

    composeTestRule.onNodeWithTag(C.Tag.wallet_held_rentals).assertTextEquals("30 PP")
  }

  @Test
  fun rechargeRowShowsItsDateInsteadOfAnItem() {
    setContent(state(history = listOf(tx("1", WalletTransactionType.RECHARGE, 50))))

    inRow("1", C.Tag.wallet_row_title).assertTextEquals("Recharge · 3 Oct")
  }

  @Test
  fun rowWithAnItemShowsTheItemTitle() {
    setContent(
        state(history = listOf(tx("1", WalletTransactionType.DEPOSIT_HELD, -150, "Camping tent")))
    )

    inRow("1", C.Tag.wallet_row_title).assertTextEquals("Deposit held · Camping tent")
  }

  @Test
  fun theStartingBalanceRowIsLabelledAndOtherRechargesKeepTheirLabel() {
    setContent(
        state(
            history =
                listOf(
                    tx(STARTING_BALANCE_ROW_ID, WalletTransactionType.RECHARGE, 120),
                    tx("recharge_abc", WalletTransactionType.RECHARGE, 50),
                )
        )
    )

    inRow(STARTING_BALANCE_ROW_ID, C.Tag.wallet_row_title)
        .assertTextEquals("Starting balance · 3 Oct")
    inRow("recharge_abc", C.Tag.wallet_row_title).assertTextEquals("Recharge · 3 Oct")
  }

  @Test
  fun theStartingBalanceIdOnAnotherTypeKeepsThatTypesLabel() {
    setContent(
        state(history = listOf(tx(STARTING_BALANCE_ROW_ID, WalletTransactionType.LATE_FEE, 5)))
    )

    inRow(STARTING_BALANCE_ROW_ID, C.Tag.wallet_row_title)
        .assertTextEquals("Late fee received · 3 Oct")
  }

  @Test
  fun aDateOfAnotherYearShowsTheYear() {
    val lastYear = Instant.parse("2025-10-03T12:00:00Z")
    setContent(
        state(history = listOf(tx("1", WalletTransactionType.RECHARGE, 50, date = lastYear)))
    )

    inRow("1", C.Tag.wallet_row_title).assertTextEquals("Recharge · 3 Oct 2025")
  }

  @Test
  fun everyTransactionTypeHasItsOwnLabel() {
    val labels =
        mapOf(
            WalletTransactionType.RECHARGE to "Recharge",
            WalletTransactionType.RENTAL_PAYMENT to "Rental payment",
            WalletTransactionType.RENTAL_PRICE_RELEASED to "Rental price returned",
            WalletTransactionType.LATE_FEE to "Late fee received",
            WalletTransactionType.DEPOSIT_HELD to "Deposit held",
            WalletTransactionType.DEPOSIT_RELEASED to "Deposit released",
            WalletTransactionType.DEPOSIT_SPLIT to "Deposit split",
            WalletTransactionType.DEPOSIT_FORFEITED to "Lost item deposit received",
        )
    assertEquals(WalletTransactionType.entries.toSet(), labels.keys)
    setContent(state(history = labels.keys.map { tx(it.name, it, 10, item = "Drill") }))

    labels.forEach { (type, label) ->
      inRow(type.name, C.Tag.wallet_row_title).assertTextEquals("$label · Drill")
    }
  }

  @Test
  fun positiveAmountHasAPlusSignAndNegativeARealMinusSign() {
    setContent(
        state(
            history =
                listOf(
                    tx("1", WalletTransactionType.RECHARGE, 50),
                    tx("2", WalletTransactionType.RENTAL_PAYMENT, -45, "Camping tent"),
                )
        )
    )

    inRow("1", C.Tag.wallet_row_amount).assertTextEquals("+50 PP")
    inRow("2", C.Tag.wallet_row_amount).assertTextEquals("−45 PP")
  }

  @Test
  fun zeroAmountShowsNoSign() {
    setContent(state(history = listOf(tx("1", WalletTransactionType.LATE_FEE, 0))))

    inRow("1", C.Tag.wallet_row_amount).assertTextEquals("0 PP")
  }

  @Test
  fun emptyHistoryShowsTheEmptyText() {
    setContent(state())

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_history_empty)
        .assertTextEquals("No transactions yet.")
  }

  @Test
  fun loadingShowsASpinnerInsteadOfTheWallet() {
    setContent(state(wallet = null, history = null, isLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_loading).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertDoesNotExist()
  }

  @Test
  fun anUnknownWalletOfflineShowsDashesAndTheUnavailableLineInsteadOfZero() {
    setContent(state(wallet = null, history = null, isLoading = true, isOffline = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("—")
    composeTestRule.onNodeWithTag(C.Tag.wallet_held_deposits).assertTextEquals("—")
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_unavailable)
        .assertTextEquals("Your balance is unavailable until your phone is back online.")
    composeTestRule.onNodeWithTag(C.Tag.wallet_held_rentals).assertDoesNotExist()
  }

  @Test
  fun anUnknownAmountIsReadAsUnknownByAScreenReaderNotAsADash() {
    setContent(state(wallet = null, history = null, isLoading = true, isOffline = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertContentDescriptionEquals("Unknown")
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_held_deposits)
        .assertContentDescriptionEquals("Unknown")
  }

  @Test
  fun anUnknownWalletOfflineShowsNoSpinnerAndKeepsRechargeDisabled() {
    setContent(state(wallet = null, history = null, isLoading = true, isOffline = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_loading).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_button).assertIsNotEnabled()
  }

  @Test
  fun anUnknownHistoryOfflineShowsTheUnavailableLineInsteadOfTheEmptyText() {
    setContent(state(wallet = null, history = null, isLoading = true, isOffline = true))

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_history_unavailable)
        .assertTextEquals("Your history is unavailable until your phone is back online.")
    composeTestRule.onNodeWithTag(C.Tag.wallet_history_empty).assertDoesNotExist()
  }

  @Test
  fun anUnknownHistoryNextToAKnownWalletOfflineIsUnavailableNotEmpty() {
    setContent(state(history = null, isLoading = true, isOffline = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("120")
    composeTestRule.onNodeWithTag(C.Tag.wallet_unavailable).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.wallet_history_unavailable).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_history_empty).assertDoesNotExist()
  }

  @Test
  fun anUnreachableWalletShowsDashesAndTheUnreachableLinesWithoutTheOfflineBanner() {
    setContent(state(wallet = null, history = null, isLoading = true, isUnreachable = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("—")
    composeTestRule.onNodeWithTag(C.Tag.wallet_held_deposits).assertTextEquals("—")
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_unavailable)
        .assertTextEquals("Your balance is unavailable. The server can't be reached right now.")
    composeTestRule
        .onNodeWithTag(C.Tag.wallet_history_unavailable)
        .assertTextEquals("Your history is unavailable. The server can't be reached right now.")
    composeTestRule.onNodeWithTag(C.Tag.wallet_history_empty).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertDoesNotExist()
  }

  @Test
  fun anUnreachableWalletShowsNoSpinnerAndKeepsRechargeDisabled() {
    setContent(state(wallet = null, history = null, isLoading = true, isUnreachable = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_loading).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_button).assertIsNotEnabled()
  }

  @Test
  fun anUnreachableHistoryNextToAKnownWalletKeepsTheBalanceAndIsUnavailableNotEmpty() {
    setContent(state(history = null, isLoading = true, isUnreachable = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("120")
    composeTestRule.onNodeWithTag(C.Tag.wallet_unavailable).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.wallet_history_unavailable).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_history_empty).assertDoesNotExist()
  }

  @Test
  fun anOfflineAndUnreachableWalletUsesTheOfflineWording() {
    setContent(
        state(
            wallet = null,
            history = null,
            isLoading = true,
            isOffline = true,
            isUnreachable = true,
        )
    )

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_unavailable)
        .assertTextEquals("Your balance is unavailable until your phone is back online.")
    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertIsDisplayed()
  }

  @Test
  fun anUnknownWalletOnlineShowsDashesWithoutTheOfflineLine() {
    setContent(state(wallet = null, history = emptyList(), isLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("—")
    composeTestRule.onNodeWithTag(C.Tag.wallet_unavailable).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.wallet_loading).assertIsDisplayed()
  }

  @Test
  fun aKnownEmptyHistoryStillSaysNoTransactionsYetWhileOffline() {
    setContent(state(history = emptyList(), isOffline = true))

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_history_empty)
        .assertTextEquals("No transactions yet.")
    composeTestRule.onNodeWithTag(C.Tag.wallet_history_unavailable).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.wallet_unavailable).assertDoesNotExist()
  }

  @Test
  fun reloadingKeepsTheHistoryAndShowsTheProgressBar() {
    setContent(
        state(isLoading = true, history = listOf(tx("1", WalletTransactionType.RECHARGE, 50)))
    )

    composeTestRule.onNodeWithTag(C.Tag.wallet_loading).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_row_ + "1").assertIsDisplayed()
  }

  @Test
  fun aBlankErrorShowsTheGenericTextAndHidesTheBalance() {
    setContent(state(wallet = null, history = null, errorMsg = ""))

    composeTestRule.onNodeWithTag(C.Tag.wallet_error).assertTextEquals("Could not load your wallet")
    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertDoesNotExist()
  }

  @Test
  fun retryButtonCallsOnRetry() {
    var retried = 0
    setContent(state(wallet = null, history = null, errorMsg = ""), onRetry = { retried++ })

    composeTestRule.onNodeWithTag(C.Tag.wallet_retry_button).performClick()

    assertEquals(1, retried)
  }

  @Test
  fun theHistoryStaysUnderAnError() {
    setContent(state(errorMsg = "", history = listOf(tx("1", WalletTransactionType.RECHARGE, 50))))

    composeTestRule.onNodeWithTag(C.Tag.wallet_error).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_row_ + "1").assertIsDisplayed()
  }

  @Test
  fun rechargeIsEnabledOnlineAndCallsOnRecharge() {
    var recharged = 0
    setContent(state(), onRecharge = { recharged++ })

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_button).assertIsEnabled().performClick()

    assertEquals(1, recharged)
  }

  @Test
  fun rechargeIsDisabledOffline() {
    setContent(state(isOffline = true))

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_button).assertIsNotEnabled()
  }

  @Test
  fun rechargeShowsNoNotAvailableYetLabel() {
    setContent(state())

    composeTestRule
        .onAllNodesWithText(
            InstrumentationRegistry.getInstrumentation()
                .targetContext
                .getString(R.string.not_available_yet)
        )
        .assertCountEquals(0)
  }

  @Test
  fun theWalletAndHistoryStayReadableOfflineUnderTheBanner() {
    setContent(
        state(isOffline = true, history = listOf(tx("1", WalletTransactionType.RECHARGE, 50)))
    )

    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("120")
    composeTestRule.onNodeWithTag(C.Tag.wallet_row_ + "1").assertIsDisplayed()
  }

  @Test
  fun noBannerIsShownOnline() {
    setContent(state())

    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertDoesNotExist()
  }

  @Test
  fun footerExplainsThePolyPointRate() {
    setContent(state())

    composeTestRule
        .onNodeWithTag(C.Tag.wallet_footer)
        .assertTextEquals("1 CHF = 1 PolyPoint. PolyPoints can't be withdrawn.")
  }

  @Test
  fun walletScreenShowsTheStateOfItsViewModelAndOpensTheRechargeSheet() {
    val viewModel =
        WalletViewModel(
            FakeWalletRepository(wallet = Wallet(available = 50)),
            FakeAuthRepository(signedInUser = AuthUser("me", "me@epfl.ch", "Me")),
            FakeConnectivityRepository(),
        )
    composeTestRule.setContent { WalletScreen(viewModel) }
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(C.Tag.wallet_available).fetchSemanticsNodes().isNotEmpty()
    }

    composeTestRule.onNodeWithTag(C.Tag.wallet_available).assertTextEquals("50")
    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_button).performClick()

    composeTestRule.onNodeWithTag(C.Tag.wallet_recharge_sheet).assertIsDisplayed()
  }
}
