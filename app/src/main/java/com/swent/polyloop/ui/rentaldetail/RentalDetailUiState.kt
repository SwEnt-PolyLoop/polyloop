// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.profile.REVIEW_STARS
import com.swent.polyloop.model.rental.DepositOffer
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * How many late days an overdue rental has before its item counts as lost: the late-fee job marks
 * it Lost after the third late day.
 */
const val OVERDUE_GRACE_DAYS = 3

/** How a closed rental closed: the lender's "Item is fine", or a settled dispute. */
enum class ClosedBy {
  /** The lender answered "Item is fine" after the return: the deposit was released. */
  RETURN_OK,
  /** The dispute was settled (an agreed split or the accepted LLM proposal): it was split. */
  DISPUTE,
}

/** Why the last cancel failed, each shown with its own message under the cancel button. */
enum class CancelError {
  /** It was not sent or the server refused it for a reason it does not name. */
  NOT_SENT,
  /** The rental is no longer Requested or Accepted, e.g. the request was declined or expired. */
  RENTAL_CHANGED,
  /** The rental is accepted and its first day has come by the server's clock. */
  TOO_LATE,
}

/**
 * The prompt to rate the other person of a closed or lost rental (Figma frames 13.12 and 13.12b).
 * [isOpen] is false once "Later" closed the dialog; the status card then has "Rate [name]", which
 * opens it again. [stars] is the number of stars chosen, 0 until one is. [isSending] is true while
 * the review is being sent, and [failed] once the last send failed; the stars chosen are kept, so
 * it can be sent again.
 */
data class ReviewPrompt(
    val isOpen: Boolean = true,
    val stars: Int = 0,
    val isSending: Boolean = false,
    val failed: Boolean = false,
)

/**
 * State of the Rental detail screen for one rental, with raw values the screen formats itself.
 * [errorMsg] is non-null when the rental could not be read; it is blank when the failure carried no
 * message, and the screen then shows a generic text. [notFound] is true when there is no such
 * rental. [isLender] is true when the signed-in user owns the item. [sentAt] is when the request
 * was sent, [endDate] the return day and [rentalPrice] the total price in PolyPoints.
 * [suggestedDeposit] is the listing's item value in PolyPoints, or null when the listing is missing
 * or could not be read. [pickupArea] is the name copied on the rental, or the listing's if the
 * request was sent before the listing was geocoded. [pickupPoint] is the listing's public point, or
 * null when the listing is missing, could not be read or is not geocoded yet. [dropOffArea] is the
 * drop-off area's name copied on the rental, or the listing's when the copy is blank.
 * [dropOffPoint] is the listing's public drop-off point, or null when the listing is missing, could
 * not be read or is not geocoded yet. The maps of a request's pickup area and of the meeting point
 * (pickup or return) are centred on these public points, never on the exact address: a rental
 * stores no point of its own, and geocoding the offer's addresses would change the data model.
 * [otherPerson] is the borrower for the lender and the owner for the borrower. [isOffline] is true
 * while the phone has no connection; the screen then shows the offline banner, and the maps as
 * their placeholder. [offer] is the deposit offer waiting for an answer, if any, [isOfferMine] is
 * true when the signed-in user wrote it, and [isOfferExpired] once it has expired by the phone's
 * clock, even before the hourly `expireOffers` job removes it. [deposit] is the accepted amount in
 * PolyPoints, and [pickupAddress] and [returnAddress] are the exact addresses, set once the rental
 * is accepted, which the screen shows as text under the map. [lateFees] is the total taken from the
 * deposit for a late return, in PolyPoints, and 0 when the return was never late. [cancelledAt] is
 * when the rental was cancelled, null when unknown (not cancelled, or cancelled before the field
 * existed). [missedPickup] is true for a rental cancelled because nobody picked the item up, whose
 * price went to the lender. [returnedAt] is when the item was given back, null when unknown (not
 * returned, or returned before the field existed). [closedAt] is when the rental closed, null when
 * unknown (not closed, or closed before the field existed). [closedBy] is how a closed rental
 * closed, from its dispute; null for any other status and while it is unknown (the dispute not read
 * yet, or its read failed). [serverToday] is today by the server's clock, which Start Pickup, Start
 * Return, the cancel window of an accepted rental and the late day of an overdue one go by: read
 * only for an accepted, active or overdue rental (never for a returned, cancelled, declined or
 * closed one), again each time the screen comes back (so a screen left open across days does not
 * keep an old day), and null until it is read or when it is unknown (the server was not reached
 * since the phone booted). [isReadingServerToday] is true while it is being read with no day known
 * yet, so the screen can tell a read still running from an unknown date; a re-read of a known day
 * leaves it false. [isCancelling] is true while a cancel is being sent, and [cancelError] is why
 * the last one failed, or null. [earlyReturnAccepted] is true once the lender let the item come
 * back before [endDate], which opens Start Return at once; [isAcceptingEarlyReturn] is true while
 * that answer is being sent, and [earlyReturnError] is non-null when the last one failed (blank
 * when the failure carried no message, like [errorMsg]). [liveUpdatesStopped] is true once
 * following the rental failed, until the next load: the offer is then hidden because it may be out
 * of date, so a missing offer no longer means there is none. [reviewPrompt] is the prompt to rate
 * the other person, set only for a closed or lost rental whose review the server confirmed the user
 * has not sent yet; null otherwise, while it is first read, when it cannot be read (offline, an
 * error), and once the review is sent. A reload keeps it, with its stars and whether "Later" closed
 * it.
 */
data class RentalDetailUiState(
    val isLoading: Boolean = false,
    val errorMsg: String? = null,
    val notFound: Boolean = false,
    val isLender: Boolean = false,
    val itemTitle: String = "",
    val status: RentalStatus? = null,
    val sentAt: Instant? = null,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val rentalPrice: Int = 0,
    val suggestedDeposit: Int? = null,
    val pickupArea: String = "",
    val pickupPoint: MapPoint? = null,
    val dropOffArea: String = "",
    val dropOffPoint: MapPoint? = null,
    val otherPerson: OtherPerson? = null,
    val isOffline: Boolean = false,
    val offer: DepositOffer? = null,
    val isOfferMine: Boolean = false,
    val isOfferExpired: Boolean = false,
    val deposit: Int = 0,
    val pickupAddress: String = "",
    val returnAddress: String = "",
    val lateFees: Int = 0,
    val cancelledAt: Instant? = null,
    val missedPickup: Boolean = false,
    val returnedAt: Instant? = null,
    val closedAt: Instant? = null,
    val closedBy: ClosedBy? = null,
    val serverToday: LocalDate? = null,
    val isReadingServerToday: Boolean = false,
    val isCancelling: Boolean = false,
    val cancelError: CancelError? = null,
    val earlyReturnAccepted: Boolean = false,
    val isAcceptingEarlyReturn: Boolean = false,
    val earlyReturnError: String? = null,
    val liveUpdatesStopped: Boolean = false,
    val reviewPrompt: ReviewPrompt? = null,
) {
  // Computed rather than stored, so they can never go out of sync with the fields they come from.

  /**
   * True for the lender of a request with no offer yet, who answers it on Review request. False
   * while the live updates are stopped: the offer is hidden then, not known to be missing.
   */
  val canReviewRequest: Boolean
    get() = isLender && status == RentalStatus.REQUESTED && offer == null && !liveUpdatesStopped

  /**
   * The last day an accepted rental can be cancelled, the day before pickup. Null for any other
   * status, a request included: it has no deadline.
   */
  val cancelUntil: LocalDate?
    get() = if (status == RentalStatus.ACCEPTED) startDate?.minusDays(1) else null

  /**
   * Whether the cancel button is enabled. Disabled offline and while a cancel is being sent.
   *
   * A request can be cancelled at any time, without the server's day: a request without an offer
   * never expires, so without the button it would stay in My rentals as a request forever.
   *
   * An accepted rental is locked from its pickup day: the 1-day buffer before it is the lender's
   * last chance to cancel the next rental, so cancelling stops the day before. That day is the
   * server's, like Start Pickup's, because the phone's date can be changed in Settings; so while it
   * is unknown or being read, the button stays disabled rather than falling back to the phone's
   * date.
   */
  val canCancel: Boolean
    get() {
      if (isOffline || isCancelling) return false
      return when (status) {
        RentalStatus.REQUESTED -> true
        RentalStatus.ACCEPTED -> {
          val today = serverToday
          val lastDay = cancelUntil
          today != null && lastDay != null && !isReadingServerToday && !today.isAfter(lastDay)
        }
        else -> false
      }
    }

  /**
   * Whether the lender is offered "Accept early return": an active rental whose early return is not
   * accepted yet, before its last day by the server's date (from that day on, Start Return is open
   * anyway). Hidden while that date is unknown or being read, like the cancel row's date.
   */
  val canOfferEarlyReturn: Boolean
    get() {
      if (!isLender || status != RentalStatus.ACTIVE || earlyReturnAccepted) return false
      val today = serverToday ?: return false
      val lastDay = endDate ?: return false
      return !isReadingServerToday && today.isBefore(lastDay)
    }

  /** Whether "Accept early return" is enabled: offered, online, and not being sent already. */
  val canAcceptEarlyReturn: Boolean
    get() = canOfferEarlyReturn && !isOffline && !isAcceptingEarlyReturn

  /**
   * How many days an overdue rental is past its last day ([endDate]) by [serverToday], never below
   * 1. Null for any other status, or while either date is unknown.
   *
   * Never below 1: a day read just before the server's midnight can still be [endDate], for example
   * when the rental turned Overdue while the screen was open and kept the day read before. An
   * overdue rental is always at least one day late.
   */
  val daysLate: Int?
    get() {
      if (status != RentalStatus.OVERDUE) return null
      val today = serverToday ?: return null
      val lastDay = endDate ?: return null
      return ChronoUnit.DAYS.between(lastDay, today).toInt().coerceAtLeast(1)
    }

  /**
   * The late day the bar shows: [daysLate] capped at [OVERDUE_GRACE_DAYS], and null whenever
   * [daysLate] is. Only this one is capped: the item is lost only once the job marks it Lost, so
   * until then the bar stays on its last day, while [daysLate] keeps counting every late day.
   */
  val overdueDay: Int?
    get() = daysLate?.coerceAtMost(OVERDUE_GRACE_DAYS)

  /**
   * What is left of the deposit once the late fees are taken from it, never below 0, as on
   * Handover's deposit footer. On a closed rental it is what was released or split, as
   * `depositToSettle` in functions/src/wallet/wallet.ts settles it.
   */
  val depositLeft: Int
    get() = Rental.depositLeft(deposit, lateFees)

  /**
   * Whether "Submit" in the review prompt is enabled: a star is chosen, nothing is being sent, and
   * the phone is online, as only the server saves a review.
   */
  val canSubmitReview: Boolean
    get() =
        reviewPrompt != null &&
            reviewPrompt.stars in REVIEW_STARS &&
            !reviewPrompt.isSending &&
            !isOffline
}

/**
 * The other side of the rental, shown on the person card with their initial. [name] comes from
 * their profile, or from the copy on the rental when the profile has none; it can still be blank,
 * and the screen then shows a placeholder. [averageRating] and [reviewCount] are null when the
 * profile is missing or could not be read (the rating is unknown), while 0.0 and 0 mean the person
 * has no reviews yet.
 */
data class OtherPerson(
    val uid: String,
    val name: String,
    val averageRating: Double?,
    val reviewCount: Int?,
)

/**
 * Whether [status] shows something that goes by the server's day: Start Pickup and the cancel
 * window (Accepted), Start Return (Active), or the late day, "Day n of 3" (Overdue), read from the
 * server because the phone's date can be changed. Start Return on an overdue rental does not use
 * it: the rental is past its last day by definition, so it never waits for a day. A request has no
 * deadline, so it needs no day, and nothing on a cancelled or a declined rental goes by a day: it
 * has no button and no cancel row. Nor on a returned one: "Check the item" opens at any time, and
 * there is no cancel row. Nor on a closed one: nothing is left to do. Nor on a lost one: it has no
 * button, and its late-day bar is full whatever the day is. A rental that turns Returned, Closed or
 * Lost while the screen is open keeps the day it had, which nothing reads any more. A request never
 * reads the day, so one declined while the screen is open reads none either.
 */
internal fun needsServerToday(status: RentalStatus?): Boolean =
    status == RentalStatus.ACCEPTED ||
        status == RentalStatus.ACTIVE ||
        status == RentalStatus.OVERDUE

/**
 * Whether the user is asked to rate the other person of a rental in [status]: once it is closed,
 * however it closed, or lost, the two statuses `submitReview` accepts.
 */
internal fun isReviewable(status: RentalStatus?): Boolean =
    status == RentalStatus.CLOSED || status == RentalStatus.LOST

/**
 * The state of a freshly read rental, which keeps from [previous] what a reload must not reset:
 * whether the phone is offline, whether the offer has expired, the review prompt, the server's day
 * and whether it is being read, and a cancel still running.
 *
 * @param rental the rental just read.
 * @param uid the signed-in user, to tell whether the offer is theirs.
 * @param isLender whether the signed-in user owns the item, worked out once in `load()`.
 * @param listing the rental's listing, or null when it is missing or could not be read.
 * @param otherPerson the other participant, for the person card.
 * @param previous the state before this load.
 */
internal fun loadedUiState(
    rental: Rental,
    uid: String,
    isLender: Boolean,
    listing: Listing?,
    otherPerson: OtherPerson,
    previous: RentalDetailUiState,
): RentalDetailUiState =
    RentalDetailUiState(
        isLender = isLender,
        itemTitle = rental.listingTitle,
        status = rental.status,
        sentAt = rental.createdAt,
        startDate = rental.startDate,
        endDate = rental.endDate,
        rentalPrice = rental.totalPrice,
        suggestedDeposit = listing?.itemValue,
        // A request sent before the listing was geocoded has a blank copy of the area.
        pickupArea = rental.pickupArea.ifBlank { listing?.pickupArea.orEmpty() },
        pickupPoint = listing?.pickupPoint,
        // The return point's map: the item goes back to the drop-off address, so it uses the
        // listing's drop-off area and point, not the pickup ones.
        dropOffArea = rental.dropOffArea.ifBlank { listing?.dropOffArea.orEmpty() },
        dropOffPoint = listing?.dropOffPoint,
        otherPerson = otherPerson,
        isOffline = previous.isOffline,
        offer = rental.offer,
        isOfferMine = rental.offer?.authorId == uid,
        // Kept, as the expiry check only runs again when the offer's expiry changes.
        isOfferExpired = previous.isOfferExpired,
        deposit = rental.deposit,
        pickupAddress = rental.pickupAddress,
        returnAddress = rental.returnAddress,
        lateFees = rental.lateFees,
        cancelledAt = rental.cancelledAt,
        missedPickup = rental.missedPickup,
        returnedAt = rental.returnedAt,
        closedAt = rental.closedAt,
        // closedBy is not kept from before a retry: this load reads the dispute again.
        // Kept from before a retry, with its stars and "Later"; ReviewPromptController.read
        // only clears it if a review is found.
        reviewPrompt = previous.reviewPrompt,
        // Kept from before a retry, so a read still running or a date already known stays.
        serverToday = previous.serverToday,
        isReadingServerToday = previous.isReadingServerToday,
        // A cancel still running keeps the button disabled, so it cannot be sent twice.
        isCancelling = previous.isCancelling,
        earlyReturnAccepted = rental.earlyReturnAccepted,
        // Same for an early return being accepted.
        isAcceptingEarlyReturn = previous.isAcceptingEarlyReturn,
    )

/**
 * The fields a live update of the rental changes; the listing, the other person and the reads are
 * not among them.
 */
internal fun RentalDetailUiState.withLive(live: Rental, uid: String): RentalDetailUiState =
    copy(
        status = live.status,
        offer = live.offer,
        isOfferMine = live.offer?.authorId == uid,
        deposit = live.deposit,
        pickupAddress = live.pickupAddress,
        returnAddress = live.returnAddress,
        lateFees = live.lateFees,
        cancelledAt = live.cancelledAt,
        missedPickup = live.missedPickup,
        returnedAt = live.returnedAt,
        closedAt = live.closedAt,
        earlyReturnAccepted = live.earlyReturnAccepted,
    )
