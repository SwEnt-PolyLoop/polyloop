// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.REVIEW_STARS
import com.swent.polyloop.model.rental.DepositOffer
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.components.isOfferExpired
import com.swent.polyloop.ui.components.withNowAtExpiries
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
 * rental. [isSupported] is false for a status the screen does not handle yet (any but Requested,
 * Accepted, Active, Overdue, Returned, Disputed, Cancelled, Declined, Closed, Lost): only
 * [itemTitle] is then set, for the placeholder. [isLender] is true when the signed-in user owns the
 * item. [sentAt] is when the request was sent, [endDate] the return day and [rentalPrice] the total
 * price in PolyPoints. [suggestedDeposit] is the listing's item value in PolyPoints, or null when
 * the listing is missing or could not be read. [pickupArea] is the name copied on the rental, or
 * the listing's if the request was sent before the listing was geocoded. [pickupPoint] is the
 * listing's public point, or null when the listing is missing, could not be read or is not geocoded
 * yet. [otherPerson] is the borrower for the lender and the owner for the borrower. [isOffline] is
 * true while the phone has no connection; the screen then shows the pickup area of a request as a
 * placeholder instead of the map. [offer] is the deposit offer waiting for an answer, if any,
 * [isOfferMine] is true when the signed-in user wrote it, and [isOfferExpired] once it has expired
 * by the phone's clock, even before the hourly `expireOffers` job removes it. [deposit] is the
 * accepted amount in PolyPoints, and [pickupAddress] and [returnAddress] are the exact addresses,
 * set once the rental is accepted. [lateFees] is the total taken from the deposit for a late
 * return, in PolyPoints, and 0 when the return was never late. [cancelledAt] is when the rental was
 * cancelled, null when unknown (not cancelled, or cancelled before the field existed). [returnedAt]
 * is when the item was given back, null when unknown (not returned, or returned before the field
 * existed). [closedAt] is when the rental closed, null when unknown (not closed, or closed before
 * the field existed, which for now is every closed rental: no Cloud Function writes it yet).
 * [closedBy] is how a closed rental closed, from its dispute; null for any other status and while
 * it is unknown (the dispute not read yet, or its read failed). [serverToday] is today by the
 * server's clock, which Start Pickup, Start Return, the cancel window of an accepted rental and the
 * late day of an overdue one go by: read only for an accepted, active or overdue rental (never for
 * a returned, cancelled, declined or closed one), again each time the screen comes back (so a
 * screen left open across days does not keep an old day), and null until it is read or when it is
 * unknown (the server was not reached since the phone booted). [isReadingServerToday] is true while
 * it is being read with no day known yet, so the screen can tell a read still running from an
 * unknown date; a re-read of a known day leaves it false. [isCancelling] is true while a cancel is
 * being sent, and [cancelError] is non-null when the last one failed (blank when the failure
 * carried no message, like [errorMsg]). [liveUpdatesStopped] is true once following the rental
 * failed, until the next load: the offer is then hidden because it may be out of date, so a missing
 * offer no longer means there is none. [reviewPrompt] is the prompt to rate the other person, set
 * only for a closed or lost rental whose review the server confirmed the user has not sent yet;
 * null otherwise, while it is first read, when it cannot be read (offline, an error), and once the
 * review is sent. A reload keeps it, with its stars and whether "Later" closed it.
 */
data class RentalDetailUiState(
    val isLoading: Boolean = false,
    val errorMsg: String? = null,
    val notFound: Boolean = false,
    val isSupported: Boolean = true,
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
   * `depositToSettle` in functions/src/wallet.ts settles it.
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
 * Shows one rental as seen by the signed-in user. Requested, Accepted, Active, Overdue, Returned,
 * Disputed, Cancelled, Declined, Closed and Lost are handled so far. The rental is read once, then
 * followed, so that the offer, an acceptance and a decline show without a reload. It follows the
 * network status from [connectivityRepository], so the screen knows when to replace the map. For an
 * accepted, active or overdue rental, it reads today from [serverClock], so that Start Pickup,
 * Start Return, the cancel window of an accepted rental and the late day of an overdue one do not
 * go by the phone's date, which the user can change; a request has no deadline, so it does not need
 * that date, and neither does a cancelled, declined, returned or closed one. The screen shows
 * without waiting for it. For a closed rental only, it reads the rental's dispute from
 * [disputeRepository], once per load, to tell whether it closed through "Item is fine" or a settled
 * dispute; the screen shows without waiting for that either. [cancel] asks the server to cancel a
 * requested or accepted rental. The date is read again each time the screen comes back
 * ([onScreenResumed]), and an unknown date when the phone comes back online. A requested rental
 * whose listing could not be read (e.g. opened offline, listing not cached) reads it again when the
 * phone comes back online, to fill the suggested deposit and the map point. The offer shows as
 * expired once it expires by [clock], checked again each time the screen comes back. For a closed
 * or lost rental, it also reads from [profileRepository] whether the user already rated the other
 * person (again when the phone comes back online, if the read failed), and if not, prompts them to
 * ([submitReview]); "Later" ([closeReviewPrompt]) closes the prompt for as long as this ViewModel
 * lives, that is until Rental detail is opened again from another screen.
 */
class RentalDetailViewModel(
    private val rentalId: String,
    private val rentalRepository: RentalRepository,
    private val listingRepository: ListingRepository,
    private val profileRepository: ProfileRepository,
    private val disputeRepository: DisputeRepository,
    private val authRepository: AuthRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val serverClock: ServerClock,
    private val clock: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(RentalDetailUiState())
  val uiState: StateFlow<RentalDetailUiState> = _uiState.asStateFlow()

  private var loading: Job? = null
  private var serverTodayRead: Job? = null
  private var listingReread: Job? = null
  private var disputeRead: Job? = null
  private var reviewRead: Job? = null
  // Set once the review is sent. Not the same as no prompt, which also means not read yet or
  // unreadable: a read that started before the send can still answer "not rated", and must not
  // bring the prompt back.
  private var isReviewSent = false
  // Set when the review could not be read, so it is read again on reconnection; cleared once read.
  private var hasReviewReadFailed = false
  // The listing whose read failed, so it is read again on reconnection; null once read (a missing
  // listing counts as read).
  private var failedListingId: String? = null
  // Asks to check the offer's expiry again by [clock], when the screen comes back.
  private val offerRechecks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

  init {
    load()
    viewModelScope.launch {
      _uiState
          .map { it.offer?.expiresAt }
          .distinctUntilChanged()
          .withNowAtExpiries({ listOfNotNull(it) }, clock, offerRechecks)
          .collect { (expiresAt, now) ->
            val expired = expiresAt != null && isOfferExpired(expiresAt, now)
            _uiState.update { it.copy(isOfferExpired = expired) }
          }
    }
    viewModelScope.launch {
      var wasOnline: Boolean? = null
      connectivityRepository.isOnline.collect { online ->
        _uiState.update { it.copy(isOffline = !online) }
        // Under the grey button, an unknown date asks the user to connect, so connecting reads it
        // again.
        val state = _uiState.value
        val reconnected = online && wasOnline == false
        if (reconnected && needsServerToday(state.status) && state.serverToday == null) {
          readServerToday()
        }
        if (reconnected && state.status == RentalStatus.REQUESTED) readListingAgain()
        // Without it, a review that failed to be read would show no prompt until Rental detail
        // is opened again.
        if (reconnected && hasReviewReadFailed) state.otherPerson?.uid?.let { readReview(it) }
        wasOnline = online
      }
    }
  }

  /**
   * Reads today from [serverClock] again when the screen comes back, for an accepted, active or
   * overdue rental, even when a day is already known: the ViewModel can stay in memory across days
   * (behind Handover, or with the app in the background), so a day read earlier would keep Start
   * Pickup or Start Return grey on the very day they should open, leave cancelling open after its
   * last day, or keep an overdue rental on an old late day. [ServerClock] works offline from its
   * saved time, so this needs no connection. It does nothing while the rental is loading (no status
   * yet), for a status with nothing that goes by the server's day, or while a read is running. It
   * also checks the offer's expiry again by [clock], whose wait stops while the phone sleeps.
   */
  fun onScreenResumed() {
    offerRechecks.tryEmit(Unit)
    val state = _uiState.value
    if (!needsServerToday(state.status)) return
    readServerToday(showReading = state.serverToday == null)
  }

  /**
   * Cancels the rental, if [RentalDetailUiState.canCancel]; otherwise does nothing. It does not set
   * the status itself: the rental is followed live, so it turns Cancelled once the Cloud Function
   * has run, and a call that failed never shows as Cancelled. After a success it loads the rental
   * again only when the live updates had stopped (see below); either way, the screen then shows the
   * Cancelled state. A failure sets [RentalDetailUiState.cancelError], which the next attempt
   * clears.
   */
  fun cancel() {
    if (!_uiState.value.canCancel) return
    _uiState.update { it.copy(isCancelling = true, cancelError = null) }
    viewModelScope.launch {
      val error = rentalRepository.cancelRental(rentalId).exceptionOrNull()
      _uiState.update {
        it.copy(isCancelling = false, cancelError = error?.let { e -> e.message ?: "" })
      }
      // While the rental is still followed, the live update shows the result, so nothing is read
      // again: no full-screen spinner, and no second read that could fail. Only when the live
      // updates had stopped would nothing show the Cancelled rental, leaving the screen on
      // Requested or Accepted with no sign that it worked; reading the rental again then shows it
      // as it is now (Cancelled) and restarts the live updates.
      if (error == null && _uiState.value.liveUpdatesStopped) load()
    }
  }

  /**
   * Chooses [stars] (1 to 5) in the review prompt. Does nothing without a prompt, while the review
   * is being sent, or for a number out of range.
   */
  fun selectReviewStars(stars: Int) {
    if (stars !in REVIEW_STARS) return
    updateReviewPrompt { if (it.isSending) it else it.copy(stars = stars) }
  }

  /**
   * Sends the review with the stars chosen, if [RentalDetailUiState.canSubmitReview]; otherwise
   * does nothing. On success the prompt goes away and does not come back, the "Rate [name]" button
   * included. A failure keeps the prompt and its stars and sets [ReviewPrompt.failed], which the
   * next attempt clears.
   */
  fun submitReview() {
    val state = _uiState.value
    if (!state.canSubmitReview) return
    val stars = state.reviewPrompt?.stars ?: return
    updateReviewPrompt { it.copy(isSending = true, failed = false) }
    viewModelScope.launch {
      val sent = profileRepository.submitReview(rentalId, stars).isSuccess
      if (sent) {
        isReviewSent = true
        _uiState.update { it.copy(reviewPrompt = null) }
      } else {
        updateReviewPrompt { it.copy(isSending = false, failed = true) }
      }
    }
  }

  /**
   * "Later": closes the review prompt, which "Rate [name]" opens again ([openReviewPrompt]). It
   * stays closed when the screen comes back (from another screen above it or from the background)
   * and after a reload, which keeps the prompt; Rental detail opened again from another screen gets
   * a new ViewModel, which prompts again. Does nothing while the review is being sent.
   */
  fun closeReviewPrompt() {
    if (_uiState.value.reviewPrompt?.isSending != false) return
    updateReviewPrompt { it.copy(isOpen = false, failed = false) }
  }

  /** "Rate [name]": opens the review prompt again after "Later". */
  fun openReviewPrompt() {
    updateReviewPrompt { it.copy(isOpen = true) }
  }

  /** Applies [change] to the review prompt, if there is one. */
  private fun updateReviewPrompt(change: (ReviewPrompt) -> ReviewPrompt) {
    _uiState.update { state -> state.copy(reviewPrompt = state.reviewPrompt?.let(change)) }
  }

  /**
   * Reads today from [serverClock] for Start Pickup, Start Return, the cancel window or the late
   * day, unless a read is already running. Whatever it returns replaces the day, null included
   * (unknown, e.g. after a reboot).
   *
   * @param showReading whether [RentalDetailUiState.isReadingServerToday] turns true during the
   *   read. False when a day is already known, so the bottom button keeps its look until the new
   *   day arrives instead of flickering to the reading state and back.
   */
  private fun readServerToday(showReading: Boolean = true) {
    if (serverTodayRead?.isActive == true) return
    if (showReading) _uiState.update { it.copy(isReadingServerToday = true) }
    serverTodayRead = viewModelScope.launch {
      val today = serverClock.today()
      _uiState.update { it.copy(serverToday = today, isReadingServerToday = false) }
    }
  }

  /**
   * Reads the listing again after a failed read, unless a re-read is already running or the last
   * read succeeded. On success it fills the same fields as [load] (the suggested deposit and the
   * map point, and the pickup area only when it is still blank, so the area copied on the rental is
   * never overwritten). A missing listing (a successful read with no listing) counts as read and is
   * not tried again; it clears the suggested deposit and the map point. A failure changes nothing
   * and is retried at the next reconnection. [load] and [retry] cancel a running re-read, so an old
   * result cannot land after a reload.
   */
  private fun readListingAgain() {
    val listingId = failedListingId ?: return
    if (listingReread?.isActive == true) return
    listingReread = viewModelScope.launch {
      // A failure changes nothing; the next reconnection tries again.
      val result = listingRepository.getListing(listingId)
      if (result.isFailure) return@launch
      failedListingId = null
      // Null when the listing does not exist: that is a successful read, and it clears the fields.
      val listing = result.getOrNull()
      _uiState.update {
        it.copy(
            suggestedDeposit = listing?.itemValue,
            pickupPoint = listing?.pickupPoint,
            // Never overwrites the area copied on the rental.
            pickupArea = it.pickupArea.ifBlank { listing?.pickupArea.orEmpty() },
        )
      }
    }
  }

  /**
   * Reads the rental's dispute once to tell how a closed rental closed, and sets
   * [RentalDetailUiState.closedBy]: a closed rental that has a dispute was closed by it, since a
   * dispute only opens on a Returned rental and only its settlement closes a disputed one; with no
   * dispute, the lender answered "Item is fine". Only a closed rental needs this, so no other
   * status reads it. Only the first answer is taken: a closed rental never changes again. A failed
   * read leaves [RentalDetailUiState.closedBy] null, with no error on screen, as the rest of the
   * screen is still right. [load] cancels a running read, so an old answer cannot land after a
   * reload.
   */
  private fun readClosedBy() {
    disputeRead?.cancel()
    disputeRead = viewModelScope.launch {
      val closedBy =
          disputeRepository
              .observeDispute(rentalId)
              .map<Dispute?, ClosedBy?> { if (it != null) ClosedBy.DISPUTE else ClosedBy.RETURN_OK }
              .catch { emit(null) }
              .firstOrNull() ?: return@launch
      _uiState.update { it.copy(closedBy = closedBy) }
    }
  }

  /**
   * Reads once whether the user already rated [otherUid] for this closed or lost rental. When they
   * have not, it creates [RentalDetailUiState.reviewPrompt] if there is none yet, and keeps the one
   * a reload carried over (its stars, and closed if "Later" closed it). When they have, it removes
   * the prompt. Only a closed or lost rental needs this, so no other status reads it. The review is
   * read from the server only, so offline, like after any failed read, nothing changes: no prompt
   * on a first read rather than one for a rental the user may have rated already, and the last
   * answer kept on a reload. A failed read is tried again when the phone comes back online. Nothing
   * is read once the review is sent. [load] cancels a running read, so an old answer cannot land
   * after a reload.
   */
  private fun readReview(otherUid: String) {
    reviewRead?.cancel()
    if (isReviewSent) return
    reviewRead = viewModelScope.launch {
      val review =
          profileRepository.getReview(otherUid, rentalId).getOrElse {
            hasReviewReadFailed = true
            return@launch
          }
      hasReviewReadFailed = false
      _uiState.update {
        // A review sent while this read ran is not asked for again.
        val isRated = review != null || isReviewSent
        it.copy(reviewPrompt = if (isRated) null else it.reviewPrompt ?: ReviewPrompt())
      }
    }
  }

  /** Loads the rental again, e.g. after an error. */
  fun retry() = load()

  private fun load() {
    // A retry while an earlier load is still running would otherwise let the older, slower result
    // overwrite the newer one.
    loading?.cancel()
    // A re-read still running would otherwise land its result after the reload.
    listingReread?.cancel()
    // Likewise for the dispute and review reads; the new load reads them again if the rental is
    // still closed (or lost, for the review).
    disputeRead?.cancel()
    reviewRead?.cancel()
    failedListingId = null
    // The new load reads the review again if the rental is still closed or lost.
    hasReviewReadFailed = false
    // The next load restarts the live updates; [cancel] reads the rental again while they are
    // stopped, to show its result.
    _uiState.update {
      it.copy(isLoading = true, errorMsg = null, notFound = false, liveUpdatesStopped = false)
    }
    loading = viewModelScope.launch {
      val rental =
          rentalRepository.getRental(rentalId).getOrElse { e ->
            _uiState.update { it.copy(isLoading = false, errorMsg = e.message ?: "") }
            return@launch
          }
      if (rental == null) {
        _uiState.update { it.copy(isLoading = false, notFound = true) }
        return@launch
      }
      if (rental.status !in SUPPORTED_STATUSES) {
        // Only these statuses are built so far: the screen shows a placeholder with the title until
        // the
        // other statuses are, so everything else stays at its default and neither the listing, the
        // other person's profile nor the dispute is read.
        _uiState.update {
          RentalDetailUiState(
              isSupported = false,
              itemTitle = rental.listingTitle,
              isOffline = it.isOffline,
          )
        }
        return@launch
      }
      val uid = authRepository.getCurrentUser()?.uid.orEmpty()
      val isLender = uid == rental.ownerId
      val otherUid = if (isLender) rental.borrowerId else rental.ownerId
      // Only the rental is required: a missing or unreadable listing or profile falls back (no
      // deposit, the name copied on the rental) instead of failing the screen. The two reads need
      // nothing from each other, so they run at the same time; both are awaited before isLoading
      // turns false, so the screen does not flash a half-filled card.
      val listingRead = async { listingRepository.getListing(rental.listingId) }
      val profileRead = async { profileRepository.getProfile(otherUid).getOrNull() }
      val listingResult = listingRead.await()
      val listing = listingResult.getOrNull()
      failedListingId = if (listingResult.isFailure) rental.listingId else null
      val profile = profileRead.await()
      val otherPerson =
          OtherPerson(
              uid = otherUid,
              name = profile?.name.orEmpty().ifBlank { rental.otherPersonName(uid) },
              averageRating = profile?.averageRating,
              reviewCount = profile?.reviewCount,
          )
      _uiState.update {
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
            otherPerson = otherPerson,
            isOffline = it.isOffline,
            offer = rental.offer,
            isOfferMine = rental.offer?.authorId == uid,
            // Kept, as the expiry check only runs again when the offer's expiry changes.
            isOfferExpired = it.isOfferExpired,
            deposit = rental.deposit,
            pickupAddress = rental.pickupAddress,
            returnAddress = rental.returnAddress,
            lateFees = rental.lateFees,
            cancelledAt = rental.cancelledAt,
            returnedAt = rental.returnedAt,
            closedAt = rental.closedAt,
            // closedBy is not kept from before a retry: this load reads the dispute again.
            // Kept from before a retry, with its stars and "Later"; readReview only clears it if
            // a review is found.
            reviewPrompt = it.reviewPrompt,
            // Kept from before a retry, so a read still running or a date already known stays.
            serverToday = it.serverToday,
            isReadingServerToday = it.isReadingServerToday,
            // A cancel still running keeps the button disabled, so it cannot be sent twice.
            isCancelling = it.isCancelling,
        )
      }
      followRental(
          uid,
          otherUid,
          readsServerToday = needsServerToday(rental.status),
          readsClosedBy = rental.status == RentalStatus.CLOSED,
          readsReview = isReviewable(rental.status),
      )
    }
  }

  /**
   * Reads today for Start Pickup, Start Return, the cancel window or the late day when
   * [readsServerToday], how a closed rental closed when [readsClosedBy], and whether the user rated
   * the other person when [readsReview], then follows the rental live until the collection ends or
   * fails.
   *
   * A failure of the live updates hides the offer rather than leaving it out of date. A rental
   * cancelled, returned or closed meanwhile shows as Cancelled, Returned or Closed, with its date,
   * without a reload (a rental that turns Closed reads its dispute and the review then, so the
   * prompt shows as soon as it closes), an overdue rental that turns lost meanwhile shows as Lost
   * and reads the review then too, and a request declined meanwhile shows as Declined, with no
   * offer, without a reload either; one that moves to a status the screen does not handle yet (e.g.
   * Frozen) shows the placeholder. The listing id never changes, so it is not copied from the live
   * rental.
   *
   * @param uid the signed-in user, used to tell whether the live offer is theirs.
   * @param otherUid the other participant, whom the user rates (see [readReview]).
   * @param readsServerToday true when the rental is accepted, active or overdue (see
   *   [needsServerToday]).
   * @param readsClosedBy true when the rental is closed (see [readClosedBy]).
   * @param readsReview true when the rental is closed or lost (see [isReviewable] and
   *   [readReview]).
   */
  private suspend fun followRental(
      uid: String,
      otherUid: String,
      readsServerToday: Boolean,
      readsClosedBy: Boolean,
      readsReview: Boolean,
  ) {
    // Read after the state is shown, not awaited with the listing and profile: only the bottom
    // button, the cancel row and the late-day bar need the date, and the Function can take seconds
    // on a cold start.
    var serverTodayAsked = readsServerToday
    if (serverTodayAsked) readServerToday()
    // Not awaited either: until it answers, the screen shows the closed rental without saying how
    // it closed.
    var closedByAsked = readsClosedBy
    if (closedByAsked) readClosedBy()
    // Nor this one: until it answers, the closed or lost rental shows without the review prompt.
    var reviewAsked = readsReview
    if (reviewAsked) readReview(otherUid)
    // A read error here stops the updates: the rental read above stays on screen, but not its
    // offer, which could be out of date. The chat hides its offer card in the same way.
    rentalRepository
        .observeRental(rentalId)
        .catch {
          _uiState.update { it.copy(offer = null, isOfferMine = false, liveUpdatesStopped = true) }
        }
        .collect { live ->
          when {
            live == null -> Unit
            live.status !in SUPPORTED_STATUSES ->
                _uiState.update {
                  RentalDetailUiState(
                      isSupported = false,
                      itemTitle = live.listingTitle,
                      isOffline = it.isOffline,
                  )
                }
            else ->
                _uiState.update {
                  it.copy(
                      status = live.status,
                      offer = live.offer,
                      isOfferMine = live.offer?.authorId == uid,
                      deposit = live.deposit,
                      pickupAddress = live.pickupAddress,
                      returnAddress = live.returnAddress,
                      lateFees = live.lateFees,
                      cancelledAt = live.cancelledAt,
                      returnedAt = live.returnedAt,
                      closedAt = live.closedAt,
                  )
                }
          }
          // A returned rental the lender confirmed, or a disputed one whose dispute was settled,
          // while the screen is open: asked once, as a closed rental never changes again.
          if (live?.status == RentalStatus.CLOSED && !closedByAsked) {
            closedByAsked = true
            readClosedBy()
          }
          // Likewise, or an overdue rental the late-fee job marked lost: asked once, as neither a
          // closed nor a lost rental changes again.
          if (live != null && isReviewable(live.status) && !reviewAsked) {
            reviewAsked = true
            readReview(otherUid)
          }
          // A request accepted, or picked up, while the screen is open now needs the date for its
          // button. Asked once, so an unknown date is not asked again at every change of the
          // rental: from Accepted to Active, the day already read for Start Pickup serves Start
          // Return too, and from Active to Overdue it serves the late day (read again when the
          // screen comes back); reconnecting still reads it if it is unknown.
          if (live != null && needsServerToday(live.status) && !serverTodayAsked) {
            serverTodayAsked = true
            readServerToday()
          }
        }
  }

  private companion object {
    /** The statuses the screen shows in full; every other one shows the placeholder. */
    val SUPPORTED_STATUSES =
        setOf(
            RentalStatus.REQUESTED,
            RentalStatus.ACCEPTED,
            RentalStatus.ACTIVE,
            RentalStatus.OVERDUE,
            RentalStatus.RETURNED,
            RentalStatus.DISPUTED,
            RentalStatus.CANCELLED,
            RentalStatus.DECLINED,
            RentalStatus.CLOSED,
            RentalStatus.LOST,
        )

    /**
     * Whether [status] shows something that goes by the server's day: Start Pickup and the cancel
     * window (Accepted), Start Return (Active), or the late day, "Day n of 3" (Overdue), read from
     * the server because the phone's date can be changed. Start Return on an overdue rental does
     * not use it: the rental is past its last day by definition, so it never waits for a day. A
     * request has no deadline, so it needs no day, and nothing on a cancelled or a declined rental
     * goes by a day: it has no button and no cancel row. Nor on a returned one: "Check the item"
     * opens at any time, and there is no cancel row. Nor on a closed one: nothing is left to do.
     * Nor on a lost one: it has no button, and its late-day bar is full whatever the day is. A
     * rental that turns Returned, Closed or Lost while the screen is open keeps the day it had,
     * which nothing reads any more. A request never reads the day, so one declined while the screen
     * is open reads none either.
     */
    fun needsServerToday(status: RentalStatus?): Boolean =
        status == RentalStatus.ACCEPTED ||
            status == RentalStatus.ACTIVE ||
            status == RentalStatus.OVERDUE

    /**
     * Whether the user is asked to rate the other person of a rental in [status]: once it is
     * closed, however it closed, or lost, the two statuses `submitReview` accepts.
     */
    fun isReviewable(status: RentalStatus?): Boolean =
        status == RentalStatus.CLOSED || status == RentalStatus.LOST
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val rentalId: String,
      private val rentalRepository: RentalRepository,
      private val listingRepository: ListingRepository,
      private val profileRepository: ProfileRepository,
      private val disputeRepository: DisputeRepository,
      private val authRepository: AuthRepository,
      private val connectivityRepository: ConnectivityRepository,
      private val serverClock: ServerClock,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(RentalDetailViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return RentalDetailViewModel(
          rentalId,
          rentalRepository,
          listingRepository,
          profileRepository,
          disputeRepository,
          authRepository,
          connectivityRepository,
          serverClock,
      )
          as T
    }
  }
}
