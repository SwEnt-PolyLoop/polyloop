// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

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
 * null when the listing is missing, could not be read or is not geocoded yet. [otherPerson] is the
 * borrower for the lender and the owner for the borrower. [isOffline] is true while the phone has
 * no connection; the screen then shows the offline banner, and the pickup area of a request as
 * text. [offer] is the deposit offer waiting for an answer, if any, [isOfferMine] is true when the
 * signed-in user wrote it, and [isOfferExpired] once it has expired by the phone's clock, even
 * before the hourly `expireOffers` job removes it. [deposit] is the accepted amount in PolyPoints,
 * and [pickupAddress] and [returnAddress] are the exact addresses, set once the rental is accepted.
 * [lateFees] is the total taken from the deposit for a late return, in PolyPoints, and 0 when the
 * return was never late. [cancelledAt] is when the rental was cancelled, null when unknown (not
 * cancelled, or cancelled before the field existed). [returnedAt] is when the item was given back,
 * null when unknown (not returned, or returned before the field existed). [closedAt] is when the
 * rental closed, null when unknown (not closed, or closed before the field existed). [closedBy] is
 * how a closed rental closed, from its dispute; null for any other status and while it is unknown
 * (the dispute not read yet, or its read failed). [serverToday] is today by the server's clock,
 * which Start Pickup, Start Return, the cancel window of an accepted rental and the late day of an
 * overdue one go by: read only for an accepted, active or overdue rental (never for a returned,
 * cancelled, declined or closed one), again each time the screen comes back (so a screen left open
 * across days does not keep an old day), and null until it is read or when it is unknown (the
 * server was not reached since the phone booted). [isReadingServerToday] is true while it is being
 * read with no day known yet, so the screen can tell a read still running from an unknown date; a
 * re-read of a known day leaves it false. [isCancelling] is true while a cancel is being sent, and
 * [cancelError] is non-null when the last one failed (blank when the failure carried no message,
 * like [errorMsg]). [liveUpdatesStopped] is true once following the rental failed, until the next
 * load: the offer is then hidden because it may be out of date, so a missing offer no longer means
 * there is none. [reviewPrompt] is the prompt to rate the other person, set only for a closed or
 * lost rental whose review the server confirmed the user has not sent yet; null otherwise, while it
 * is first read, when it cannot be read (offline, an error), and once the review is sent. A reload
 * keeps it, with its stars and whether "Later" closed it.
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
    val returnedAt: Instant? = null,
    val closedAt: Instant? = null,
    val closedBy: ClosedBy? = null,
    val serverToday: LocalDate? = null,
    val isReadingServerToday: Boolean = false,
    val isCancelling: Boolean = false,
    val cancelError: String? = null,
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
