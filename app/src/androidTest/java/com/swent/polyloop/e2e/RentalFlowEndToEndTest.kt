// Made with Claude.

package com.swent.polyloop.e2e

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.navigation.Screen
import java.time.LocalDate
import java.util.UUID
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A request becoming an accepted rental, through the real screens and the real Cloud Functions
 * (`requestRental`, `makeOffer`, `respondToOffer`), with two accounts that sign out and log in
 * through the app. Only the lender's listing and the borrower's balance are written by the test.
 */
@RunWith(AndroidJUnit4::class)
class RentalFlowEndToEndTest : EndToEndTestBase() {

  private val lenderEmail = "e2e-lender-${UUID.randomUUID().toString().take(8)}@epfl.ch"

  // The day after firstDay: firstDay can be today in Zurich when the phone's clock is behind it,
  // and the server refuses a request that starts today.
  private val start: LocalDate = firstDay.plusDays(1)
  private val end: LocalDate = start.plusDays(1)

  @Test
  fun aRequestBecomesAnAcceptedRentalWithItsPriceAndDepositHeld() {
    val lenderUid = signUpAnotherUser(lenderEmail, LENDER_NAME)
    val listing = seedListing(ownerId = lenderUid)
    seedWallet(signInWithoutTheUi(), BALANCE)
    setApp()

    // The borrower sends the request: requestRental holds the rental price.
    val rentalId = sendRequest(listing)
    assertWallet(available = BALANCE - PRICE, heldAsDeposits = 0, heldForRentals = PRICE)

    // The lender answers it with an offer: makeOffer.
    logInAs(lenderEmail)
    sendOffer(rentalId)

    // The borrower accepts it: respondToOffer holds the deposit and gives the exact address.
    logInAs(email)
    acceptOffer(rentalId)
    composeTestRule.onNodeWithTag(C.Tag.chat_rental_details).performClick()
    waitForText(C.Tag.rental_detail_status, context.getString(R.string.rental_status_accepted))
    waitForText(
        C.Tag.rental_detail_accepted_deposit,
        context.getString(R.string.rental_detail_deposit_held, DEPOSIT),
    )
    waitForText(C.Tag.rental_detail_pickup_address, PICKUP_ADDRESS)
    assertWallet(
        available = BALANCE - PRICE - DEPOSIT,
        heldAsDeposits = DEPOSIT,
        heldForRentals = PRICE,
    )
  }

  /**
   * As the borrower on Browse, requests [listing] from [start] to [end]. Returns the id of the
   * rental the server created, read from the chat the app opens for it.
   */
  private fun sendRequest(listing: Listing): String {
    val card = C.Tag.listing_card_ + listing.id
    composeTestRule.onNodeWithTag(C.Tag.browse_search_bar).performTextInput(titleWord)
    waitForTag(card)
    composeTestRule.onNodeWithTag(card).performClick()
    waitForText(C.Tag.listing_detail_title, listing.title)
    pressPinned(C.Tag.listing_detail_request_button)
    waitForTag(C.Tag.date_picker_sheet)
    pickDays(start, end)
    pressWhenEnabled(C.Tag.date_picker_confirm_button)

    waitFor(
        hasTestTag(C.Tag.chat_header_item) and hasText(listing.title),
        FUNCTION_TIMEOUT_MS,
    )
    val rentalId = composeTestRule.runOnIdle {
      navController.currentBackStackEntry?.arguments?.getString(Screen.ARG_RENTAL_ID)
    }
    assertNotNull("The chat opened without a rental id", rentalId)
    trackRental(rentalId!!)
    return rentalId
  }

  /** As the lender, opens the request from My rentals and offers [DEPOSIT] with both addresses. */
  private fun sendOffer(rentalId: String) {
    val card = C.Tag.my_rentals_request_ + rentalId
    openFromMenu(Screen.MyRentals)
    composeTestRule.onNodeWithTag(C.Tag.my_rentals_tab_lending).performClick()
    waitForTag(card)
    inNode(card, C.Tag.my_rentals_review_request_button).performClick()

    // The deposit field is filled in with the item value once the listing is read.
    waitFor(hasTestTag(C.Tag.review_request_deposit) and hasText(ITEM_VALUE.toString()))
    composeTestRule
        .onNodeWithTag(C.Tag.review_request_deposit)
        .performScrollTo()
        .performTextReplacement(DEPOSIT.toString())
    fillField(C.Tag.review_request_pickup, PICKUP_ADDRESS)
    fillField(C.Tag.review_request_return, RETURN_ADDRESS)
    pressPinned(C.Tag.review_request_send)

    // Sending the offer opens the chat, where it waits for the borrower's answer.
    waitFor(hasTestTag(C.Tag.chat_offer_card), FUNCTION_TIMEOUT_MS)
    composeTestRule
        .onNodeWithTag(C.Tag.chat_offer_amount)
        .assertTextEquals(context.getString(R.string.chat_offer_amount_mine, DEPOSIT))
  }

  /** As the borrower, opens the chat of the offer from My rentals and accepts it. */
  private fun acceptOffer(rentalId: String) {
    val card = C.Tag.my_rentals_request_ + rentalId
    openFromMenu(Screen.MyRentals)
    composeTestRule.onNodeWithTag(C.Tag.my_rentals_tab_borrowing).performClick()
    waitForTag(card)
    inNode(card, C.Tag.my_rentals_open_chat_button).performClick()
    waitForText(C.Tag.chat_offer_amount, offerAmount)
    pressPinned(C.Tag.chat_offer_accept)
    // The offer card goes away once the rental is accepted, which calls a Cloud Function.
    waitForNone(hasTestTag(C.Tag.chat_offer_card), FUNCTION_TIMEOUT_MS)
  }

  /**
   * Presses the button [tag] once it is enabled. For a button pinned outside the scrolling part of
   * its screen, which `pressWhenEnabled` cannot scroll to.
   */
  private fun pressPinned(tag: String) {
    waitUntilEnabled(tag)
    composeTestRule.onNodeWithTag(tag).performClick()
  }

  /** Signs out from the profile, then logs in as [accountEmail] through the log-in form. */
  private fun logInAs(accountEmail: String) {
    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).performClick()
    waitForTag(C.Tag.profile_sign_out_button)
    composeTestRule.onNodeWithTag(C.Tag.profile_sign_out_button).performScrollTo().performClick()
    waitForTag(C.Tag.auth_login_button)
    composeTestRule.onNodeWithTag(C.Tag.auth_login_tab).performClick()
    fillField(C.Tag.auth_email_field, accountEmail)
    fillField(C.Tag.auth_password_field, PASSWORD)
    pressWhenEnabled(C.Tag.auth_login_button)
    waitForTag(C.Tag.browse_screen)
  }

  /** Opens Wallet and waits for the signed-in user's three amounts, in PP. */
  private fun assertWallet(available: Int, heldAsDeposits: Int, heldForRentals: Int) {
    openFromMenu(Screen.Wallet)
    waitForText(C.Tag.wallet_available, available.toString())
    waitForText(C.Tag.wallet_held_deposits, pp(heldAsDeposits))
    waitForText(C.Tag.wallet_held_rentals, pp(heldForRentals))
  }

  private fun pp(amount: Int) = context.getString(R.string.wallet_pp_amount, amount)

  private val offerAmount
    get() = context.getString(R.string.listing_card_price, DEPOSIT)

  private companion object {
    const val BALANCE = 200
    const val DAYS = 2
    const val PRICE = DAYS * PRICE_PER_DAY
    // Not the item value the form suggests, so the test shows the amount typed is the one held.
    const val DEPOSIT = 60
    const val PICKUP_ADDRESS = "Route Cantonale 1, Ecublens"
    const val RETURN_ADDRESS = "Avenue Piccard 2, Lausanne"
  }
}
