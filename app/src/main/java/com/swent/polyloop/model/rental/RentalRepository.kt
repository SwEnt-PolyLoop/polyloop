// Made with Claude.

package com.swent.polyloop.model.rental

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.listing.Listing
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** Rentals the signed-in user takes part in, as borrower or as lender. */
interface RentalRepository {

  /**
   * Sends a request from [borrower] to rent [listing] from [startDate] to [endDate], both days
   * included, and returns the new rental, with status [RentalStatus.REQUESTED]. The rental holds
   * the listing's title, price and public areas, the borrower's name, and the owner's name (a blank
   * name is stored as ""; the screens show a placeholder). The Firestore implementation sends only
   * the listing's id and the days to the `requestRental` Cloud Function, which copies the rest from
   * the listing and the profiles; [ownerName] and the borrower's name are used by fakes.
   *
   * The server holds the rental price in the borrower's wallet when it creates the request. The
   * caller checks the dates first (inside the availability window, not on booked days). Fails with
   * an [IllegalArgumentException] if [endDate] is before [startDate], a
   * [RentalDatesUnavailableException] if the days were booked meanwhile, a
   * [ListingUnavailableException] if the listing was deleted or unpublished meanwhile, an
   * [InsufficientFundsException] if the borrower's available balance cannot cover the price, or
   * with the cause if the request cannot be sent.
   */
  suspend fun requestRental(
      listing: Listing,
      ownerName: String,
      borrower: AuthUser,
      startDate: LocalDate,
      endDate: LocalDate,
  ): Result<Rental>

  /**
   * The rentals in which [uid] borrows, newest first, emitted again every time one changes. A read
   * error is thrown to the collector, which handles it with `catch`.
   */
  fun observeRentalsAsBorrower(uid: String): Flow<List<Rental>>

  /**
   * The rentals in which [uid] lends, newest first, emitted again every time one changes. A read
   * error is thrown to the collector, which handles it with `catch`.
   */
  fun observeRentalsAsLender(uid: String): Flow<List<Rental>>

  /**
   * The rentals of the listing [listingId] lent by [ownerId], whatever their status, read once from
   * the server and never from the phone's cache, so what is counted or checked on them is up to
   * date. Fails with the cause if the server cannot be reached, offline included. Fails by default,
   * for the test repositories that do not implement it.
   */
  suspend fun getListingRentals(listingId: String, ownerId: String): Result<List<Rental>> =
      Result.failure(UnsupportedOperationException("getListingRentals"))

  /**
   * The rental with this [id], read once, or null if there is none. Fails with the cause if it
   * cannot be read.
   */
  suspend fun getRental(id: String): Result<Rental?>

  /**
   * The rental with this [id], emitted again every time it changes, or null if there is none. A
   * read error is thrown to the collector, which handles it with `catch`.
   */
  fun observeRental(id: String): Flow<Rental?>

  /**
   * Sends the lender's offer on a request with no offer yet. The borrower sees the addresses only
   * once the rental is accepted.
   *
   * @param rentalId the request to answer.
   * @param deposit the deposit offered, in PP.
   * @param pickupAddress the exact pickup address.
   * @param returnAddress the exact drop-off address.
   * @return a failure with the cause if the server refuses or cannot be reached.
   */
  suspend fun makeOffer(
      rentalId: String,
      deposit: Int,
      pickupAddress: String,
      returnAddress: String,
  ): Result<Unit>

  /**
   * Accepts the offer waiting on a rental, which the other participant wrote. The rental becomes
   * accepted, and the other requests whose dates overlap are declined.
   *
   * @param rentalId the rental whose offer is accepted.
   * @return a failure with the cause if the server refuses or cannot be reached.
   */
  suspend fun acceptOffer(rentalId: String): Result<Unit>

  /**
   * Declines the offer waiting on a rental, which the other participant wrote. The rental becomes
   * declined.
   *
   * @param rentalId the rental whose offer is declined.
   * @return a failure with the cause if the server refuses or cannot be reached.
   */
  suspend fun declineOffer(rentalId: String): Result<Unit>

  /**
   * Answers the lender's offer with the borrower's single counteroffer.
   *
   * @param rentalId the rental whose offer is countered.
   * @param deposit the deposit proposed instead, in PP.
   * @return a failure with the cause if the server refuses or cannot be reached.
   */
  suspend fun counterOffer(rentalId: String, deposit: Int): Result<Unit>

  /**
   * Declines a request with no offer yet.
   *
   * @param rentalId the request to decline.
   * @return a failure with the cause if the server refuses or cannot be reached.
   */
  suspend fun declineRequest(rentalId: String): Result<Unit>

  /**
   * Cancels a Requested or Accepted rental, for either participant. The app only asks: the Cloud
   * Function checks the status and the day, sets the status to Cancelled and gives the reserved
   * money back. So a success only means the request was accepted; the screen learns the new status
   * from the live rental, not from this result.
   *
   * @param rentalId the rental to cancel.
   * @return a failure with [RentalChangedException] if the rental is no longer Requested or
   *   Accepted, [CancelTooLateException] if it is accepted and its first day has come by the
   *   server's clock, or the cause if the server refuses otherwise or cannot be reached.
   */
  suspend fun cancelRental(rentalId: String): Result<Unit>

  /**
   * Lets the item of an Active rental come back before its last day, for its lender. The app only
   * asks: the Cloud Function checks the caller, the status and the day, and stores the acceptance,
   * after which the return opens at once. A success only means the request was accepted; the screen
   * learns it from the live rental ([Rental.earlyReturnAccepted]).
   *
   * @param rentalId the rental whose item may come back early.
   * @return a failure with the cause if the server refuses or cannot be reached.
   */
  suspend fun acceptEarlyReturn(rentalId: String): Result<Unit>

  /**
   * The server's current time, from the `serverToday` Cloud Function. Start Pickup opens from it
   * rather than from the phone's clock, which the user can change in the phone's settings; the
   * server's cannot be changed from the phone.
   *
   * @return a failure with the cause if the server refuses, cannot be reached, or gives no time.
   */
  suspend fun serverNow(): Result<Instant>
}

/** Thrown when a request asks for days that were booked since the borrower picked them. */
class RentalDatesUnavailableException : IllegalStateException("These dates are no longer available")

/** Thrown when a request is sent for a listing that was deleted or unpublished meanwhile. */
class ListingUnavailableException : IllegalStateException("This listing is no longer available")

/** Thrown when the borrower's available balance cannot cover the price of the request. */
class InsufficientFundsException : IllegalStateException("Not enough PolyPoints for this request")

/**
 * Thrown when the rental's status changed meanwhile and no longer allows the action, e.g. it was
 * cancelled before the scan, or the lender's other answer to the return check was sent first.
 */
class RentalChangedException : IllegalStateException("The rental changed")

/** Thrown when an accepted rental is cancelled on or after its first day by the server's clock. */
class CancelTooLateException : IllegalStateException("The pickup day has come")
