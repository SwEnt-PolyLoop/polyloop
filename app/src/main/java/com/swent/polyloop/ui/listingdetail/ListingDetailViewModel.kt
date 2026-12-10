// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.listing.bookedDays
import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.InsufficientFundsException
import com.swent.polyloop.model.rental.ListingUnavailableException
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalDatesUnavailableException
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.wallet.WalletRepository
import com.swent.polyloop.ui.components.isRequestable
import java.time.LocalDate
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State of the Listing detail screen: the saved listing and the dates the borrower picks.
 * [errorMsg] is non-null when loading failed; it is blank when the failure carried no message, and
 * the screen then shows a generic text. [isOwnListing] is true when the signed-in user owns the
 * listing. [sendError] is non-null when sending the request failed, blank in the same way, and
 * [sentRentalId] holds the new rental's id until the screen has opened its chat. [disabledDates]
 * are the days booked by accepted rentals, and [refusal] says why the request was refused, when it
 * was: the picked dates are no longer available (booked by someone else, or their start day
 * passed), or the available balance cannot cover the price. [isOffline] is true while the phone has
 * no connection; the screen then shows the pickup area as text, since the map tiles need a
 * connection, disables requesting dates and sending the request, and shows the offline banner;
 * going offline clears an earlier send error or refusal. [owner] is the lender's profile, or null
 * when it is missing or could not be read (the listing still shows, without the lender's details).
 * [availableBalance] is the signed-in user's spendable balance in whole PP (`Wallet.available`,
 * held amounts excluded), or null until the wallet has been read, or when it cannot be read or
 * nobody is signed in; the screen then disables "Request" instead of guessing. A missing wallet is
 * a real balance of 0. [hasRentalInProgress] is true while a rental of the user's own listing is
 * accepted, active, overdue, returned or disputed: `deleteListing` refuses to delete it then. It
 * stays false when those rentals cannot be read, and the server decides.
 *
 * Deleting the own listing: [isDeleteConfirmOpen] while its confirm sheet shows, with
 * [pendingRequestCount], the requests waiting on the listing that deleting declines, null until
 * they are read or when they cannot be. [isDeleting] while it is sent, [deleteFailed] when it
 * failed (the sheet stays open), and [isDeleted] once it is done, for the screen to go back.
 *
 * Unpublishing or publishing the own listing: [isChangingStatus] while it is sent, and
 * [statusChangeFailed] when it failed; the listing keeps its status then. When the server did not
 * confirm it in time, [statusMayApplyLater] instead of [statusChangeFailed]: the change stays
 * queued and may still apply later.
 */
data class ListingDetailUiState(
    val listing: Listing? = null,
    val owner: UserProfile? = null,
    val isLoading: Boolean = false,
    val listingNotFound: Boolean = false,
    val errorMsg: String? = null,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val isDatePickerOpen: Boolean = false,
    val isOwnListing: Boolean = false,
    val isSending: Boolean = false,
    val sendError: String? = null,
    val sentRentalId: String? = null,
    val disabledDates: Set<LocalDate> = emptySet(),
    val refusal: RequestRefusal? = null,
    val isOffline: Boolean = false,
    val availableBalance: Int? = null,
    val hasRentalInProgress: Boolean = false,
    val isDeleteConfirmOpen: Boolean = false,
    val pendingRequestCount: Int? = null,
    val isDeleting: Boolean = false,
    val deleteFailed: Boolean = false,
    val isDeleted: Boolean = false,
    val isChangingStatus: Boolean = false,
    val statusChangeFailed: Boolean = false,
    val statusMayApplyLater: Boolean = false,
) {
  /**
   * True when "Delete" works: on the user's own loaded listing, with no rental in progress, online.
   */
  val canDelete: Boolean
    get() = listing != null && isOwnListing && !hasRentalInProgress && !isOffline

  /**
   * True when "Unpublish" or "Publish" works: on the user's own loaded listing, online, not sent.
   */
  val canChangeStatus: Boolean
    get() = listing != null && isOwnListing && !isOffline && !isChangingStatus
}

/** Why a request was refused, each shown with its own message in the date picker. */
enum class RequestRefusal {
  /** The picked days were booked meanwhile, or their start day passed. */
  DATES_TAKEN,
  /** The borrower's available balance cannot cover the price (checked by the server). */
  NOT_ENOUGH_BALANCE,
}

/**
 * Shows one published listing, or the user's own draft, holds the dates the borrower picks and
 * sends the request. It follows the network status from [connectivityRepository], so the screen
 * knows when to replace the map, and requesting stops while offline. [today] gives the phone's
 * date, the same one the date picker uses. The balance the date picker compares the price to comes
 * from [walletRepository].
 */
class ListingDetailViewModel(
    private val listingId: String,
    private val listingRepository: ListingRepository,
    private val rentalRepository: RentalRepository,
    private val authRepository: AuthRepository,
    private val profileRepository: ProfileRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val walletRepository: WalletRepository,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ListingDetailUiState())
  val uiState: StateFlow<ListingDetailUiState> = _uiState.asStateFlow()

  private var observingWallet: Job? = null

  init {
    load()
    observeWallet()
    viewModelScope.launch {
      connectivityRepository.isOnline.collect { online ->
        _uiState.update {
          if (online) it.copy(isOffline = false)
          else it.copy(isOffline = true, sendError = null, refusal = null)
        }
      }
    }
  }

  /** Loads the listing and follows the wallet again, e.g. after an error. */
  fun retry() {
    load()
    observeWallet()
  }

  private fun observeWallet() {
    observingWallet?.cancel()
    _uiState.update { it.copy(availableBalance = null) }
    val uid = authRepository.getCurrentUser()?.uid ?: return
    observingWallet = viewModelScope.launch {
      walletRepository
          .observeWallet(uid)
          .catch { _uiState.update { it.copy(availableBalance = null) } }
          .collect { wallet -> _uiState.update { it.copy(availableBalance = wallet.available) } }
    }
  }

  private fun load() {
    _uiState.update { it.copy(isLoading = true, errorMsg = null, listingNotFound = false) }
    viewModelScope.launch {
      listingRepository
          .getListing(listingId)
          .onSuccess { listing ->
            val uid = authRepository.getCurrentUser()?.uid
            // A draft is shown to its owner only, who can publish it again.
            val shown = listing?.takeIf {
              it.status == ListingStatus.PUBLISHED || it.ownerId == uid
            }
            // Only the listing is required: a missing or unreadable profile must not fail the
            // screen. It is read before isLoading turns false, so the card does not fill in late.
            val owner = shown?.let { profileRepository.getProfile(it.ownerId).getOrNull() }
            val isOwn = uid != null && shown?.ownerId == uid
            val inProgress = uid != null && isOwn && hasRentalInProgress(uid)
            _uiState.update {
              it.copy(
                  isLoading = false,
                  listing = shown,
                  owner = owner,
                  listingNotFound = shown == null,
                  isOwnListing = isOwn,
                  disabledDates = bookedDays(shown?.bookedRanges.orEmpty()),
                  hasRentalInProgress = inProgress,
              )
            }
          }
          .onFailure { e ->
            _uiState.update { it.copy(isLoading = false, errorMsg = e.message ?: "") }
          }
    }
  }

  /**
   * Opens the date picker and clears an earlier send error. Ignored until the listing is loaded,
   * and while offline.
   */
  fun openDatePicker() {
    if (_uiState.value.listing == null || _uiState.value.isOffline) return
    _uiState.update { it.copy(isDatePickerOpen = true, sendError = null, refusal = null) }
  }

  /** Closes the date picker and keeps any previous selection. */
  fun dismissDatePicker() {
    _uiState.update { it.copy(isDatePickerOpen = false) }
  }

  /**
   * Selects the range [start]..[end] (both days included) and closes the date picker. Ignored if
   * the listing is not loaded or the range could not be picked in the date picker (see
   * [isRequestable]).
   */
  fun selectDates(start: LocalDate, end: LocalDate) {
    validListing(start, end) ?: return
    _uiState.update { it.copy(startDate = start, endDate = end, isDatePickerOpen = false) }
  }

  /**
   * Sends a request to rent the listing from [start] to [end] (both days included). It first reads
   * the listing's booked ranges from the server: if the range is no longer free, nothing is sent,
   * [ListingDetailUiState.refusal] is [RequestRefusal.DATES_TAKEN] and the newly booked days are
   * disabled; if the listing was deleted or is no longer published, the picker closes and the
   * listing shows as not found; if they cannot be read, the picker stays open with a blank error
   * (the generic text). On success it closes the date picker and sets the new rental's id; on
   * failure the picker stays open with the error, or with [RequestRefusal.NOT_ENOUGH_BALANCE] when
   * the server finds the balance too low. A range that can no longer be picked (see [selectDates]),
   * e.g. because its start day has passed, also sets [RequestRefusal.DATES_TAKEN] without reading
   * anything. Ignored until the listing is loaded, on the user's own listing, while a request is
   * already being sent, or while offline. The owner's name is the one read with the listing, blank
   * if their profile was missing or could not be read.
   */
  fun sendRequest(start: LocalDate, end: LocalDate) {
    val state = _uiState.value
    // Offline, getBookedRanges below would fail and show the generic error: stop before it.
    if (state.isSending || state.isOffline || state.listing == null || state.isOwnListing) return
    val listing = validListing(start, end)
    if (listing == null) {
      _uiState.update { it.copy(refusal = RequestRefusal.DATES_TAKEN) }
      return
    }
    val borrower = authRepository.getCurrentUser()
    if (borrower == null) {
      _uiState.update { it.copy(sendError = "", refusal = null) }
      return
    }
    _uiState.update { it.copy(isSending = true, sendError = null, refusal = null) }
    viewModelScope.launch {
      val ranges =
          listingRepository.getBookedRanges(listingId).getOrElse {
            // Firestore's message (e.g. offline) is not for users: show the generic text.
            _uiState.update { it.copy(isSending = false, sendError = "") }
            return@launch
          }
      if (ranges == null) {
        showListingNotFound()
        return@launch
      }
      val disabledDates = bookedDays(ranges)
      if (!isRequestable(start, end, listing.window, disabledDates, today())) {
        _uiState.update {
          it.copy(
              isSending = false,
              refusal = RequestRefusal.DATES_TAKEN,
              disabledDates = disabledDates,
          )
        }
        return@launch
      }
      val ownerName = state.owner?.name.orEmpty()
      rentalRepository
          .requestRental(listing, ownerName, borrower, start, end)
          .onSuccess { rental ->
            _uiState.update {
              it.copy(isSending = false, sentRentalId = rental.id, isDatePickerOpen = false)
            }
          }
          .onFailure { e ->
            when (e) {
              // Booked or unpublished between the check above and the server's: same as above.
              is RentalDatesUnavailableException -> showDatesTaken()
              is ListingUnavailableException -> showListingNotFound()
              is InsufficientFundsException ->
                  _uiState.update {
                    it.copy(isSending = false, refusal = RequestRefusal.NOT_ENOUGH_BALANCE)
                  }
              else -> _uiState.update { it.copy(isSending = false, sendError = e.message ?: "") }
            }
          }
    }
  }

  /** Closes the date picker and shows the listing as not found: it was deleted or unpublished. */
  private fun showListingNotFound() {
    _uiState.update {
      it.copy(isSending = false, isDatePickerOpen = false, listing = null, listingNotFound = true)
    }
  }

  /**
   * Shows that the picked days were booked meanwhile, and greys out the booked days read again from
   * the server. If they cannot be read, the days greyed out so far stay.
   */
  private suspend fun showDatesTaken() {
    val disabledDates =
        listingRepository.getBookedRanges(listingId).getOrNull()?.let { bookedDays(it) }
            ?: _uiState.value.disabledDates
    _uiState.update {
      it.copy(
          isSending = false,
          refusal = RequestRefusal.DATES_TAKEN,
          disabledDates = disabledDates,
      )
    }
  }

  /** Clears the send error and the refusal's message, e.g. once the user taps a new day. */
  fun clearSendError() {
    _uiState.update { it.copy(sendError = null, refusal = null) }
  }

  /** Clears the sent rental's id once the screen has opened its chat. */
  fun onRequestSentHandled() {
    _uiState.update { it.copy(sentRentalId = null) }
  }

  /**
   * The loaded listing if [start]..[end] can be requested, or null if the listing is not loaded or
   * the range could not be picked in the date picker, given the days booked so far (see
   * [isRequestable]).
   */
  private fun validListing(start: LocalDate, end: LocalDate): Listing? {
    val state = _uiState.value
    val listing = state.listing ?: return null
    return listing.takeIf {
      isRequestable(start, end, listing.window, state.disabledDates, today())
    }
  }

  private val Listing.window: ClosedRange<LocalDate>
    get() = availableFrom..availableTo

  /** Clears the selected dates. */
  fun clearDates() {
    _uiState.update { it.copy(startDate = null, endDate = null) }
  }

  /**
   * Opens the confirm sheet of "Delete", then reads the listing's rentals again from the server to
   * count the requests waiting on it, which deleting declines (see
   * [ListingDetailUiState.pendingRequestCount]), and to check that none is in progress. Ignored
   * unless [ListingDetailUiState.canDelete].
   */
  fun openDeleteConfirm() {
    if (!_uiState.value.canDelete) return
    _uiState.update {
      it.copy(isDeleteConfirmOpen = true, pendingRequestCount = null, deleteFailed = false)
    }
    val uid = authRepository.getCurrentUser()?.uid ?: return
    viewModelScope.launch {
      val rentals = listingRentals(uid) ?: return@launch
      _uiState.update { state ->
        state.copy(
            pendingRequestCount = rentals.count { it.status == RentalStatus.REQUESTED },
            hasRentalInProgress = rentals.any { it.status in IN_PROGRESS },
        )
      }
    }
  }

  /**
   * The rentals of this listing lent by [uid], read from the server (never the cache, which may
   * miss a recent request), or null when they cannot be read.
   */
  private suspend fun listingRentals(uid: String): List<Rental>? =
      rentalRepository.getListingRentals(listingId, uid).getOrNull()

  /**
   * Whether a rental of this listing, lent by [uid], is in one of [IN_PROGRESS]; false when the
   * rentals cannot be read, so that a failed read never blocks "Delete" (the server checks again).
   */
  private suspend fun hasRentalInProgress(uid: String): Boolean =
      listingRentals(uid).orEmpty().any { it.status in IN_PROGRESS }

  /** Closes the confirm sheet of "Delete" and its error. Ignored while the delete is sent. */
  fun dismissDeleteConfirm() {
    if (_uiState.value.isDeleting) return
    _uiState.update { it.copy(isDeleteConfirmOpen = false, deleteFailed = false) }
  }

  /**
   * Deletes the listing, which declines the requests waiting on it (see
   * [ListingRepository.deleteListing]). On success [ListingDetailUiState.isDeleted] is set; on
   * failure the sheet stays open with [ListingDetailUiState.deleteFailed]. Ignored unless the sheet
   * is open and [ListingDetailUiState.canDelete], or while it is already sent.
   */
  fun deleteListing() {
    val state = _uiState.value
    if (state.isDeleting || !state.isDeleteConfirmOpen || !state.canDelete) return
    _uiState.update { it.copy(isDeleting = true, deleteFailed = false) }
    viewModelScope.launch {
      listingRepository
          .deleteListing(listingId)
          .onSuccess {
            _uiState.update {
              it.copy(isDeleting = false, isDeleteConfirmOpen = false, isDeleted = true)
            }
          }
          .onFailure { _uiState.update { it.copy(isDeleting = false, deleteFailed = true) } }
    }
  }

  private companion object {
    /** The statuses of a rental whose item is promised, out or not settled yet. */
    val IN_PROGRESS =
        setOf(
            RentalStatus.ACCEPTED,
            RentalStatus.ACTIVE,
            RentalStatus.OVERDUE,
            RentalStatus.RETURNED,
            RentalStatus.DISPUTED,
        )
  }

  /**
   * Unpublishes the own listing (it becomes a draft, hidden from Browse, with its rentals and
   * pending requests left as they are) or publishes it again. Ignored unless
   * [ListingDetailUiState.canChangeStatus].
   */
  fun togglePublished() {
    val state = _uiState.value
    val listing = state.listing ?: return
    if (!state.canChangeStatus) return
    val status =
        if (listing.status == ListingStatus.PUBLISHED) ListingStatus.DRAFT
        else ListingStatus.PUBLISHED
    _uiState.update {
      it.copy(isChangingStatus = true, statusChangeFailed = false, statusMayApplyLater = false)
    }
    viewModelScope.launch {
      listingRepository
          .setStatus(listingId, status)
          .onSuccess {
            _uiState.update {
              it.copy(isChangingStatus = false, listing = it.listing?.copy(status = status))
            }
          }
          .onFailure { e ->
            val queued = e is TimeoutException
            _uiState.update {
              it.copy(
                  isChangingStatus = false,
                  statusChangeFailed = !queued,
                  statusMayApplyLater = queued,
              )
            }
          }
    }
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val listingId: String,
      private val listingRepository: ListingRepository,
      private val rentalRepository: RentalRepository,
      private val authRepository: AuthRepository,
      private val profileRepository: ProfileRepository,
      private val connectivityRepository: ConnectivityRepository,
      private val walletRepository: WalletRepository,
      private val today: () -> LocalDate = LocalDate::now,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(ListingDetailViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return ListingDetailViewModel(
          listingId,
          listingRepository,
          rentalRepository,
          authRepository,
          profileRepository,
          connectivityRepository,
          walletRepository,
          today,
      )
          as T
    }
  }
}
