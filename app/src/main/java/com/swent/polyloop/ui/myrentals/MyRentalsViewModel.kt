// Made with Claude.

package com.swent.polyloop.ui.myrentals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.rental.DepositOffer
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.ui.components.isOfferExpired
import com.swent.polyloop.ui.components.withNowAtExpiries
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The two tabs of My rentals. */
enum class RentalsTab {
  BORROWING,
  LENDING,
}

/**
 * One row of My rentals, ready to display.
 *
 * @property otherPersonName the lender on a borrowed item, the borrower on a lent one; "" when the
 *   name is missing, and the screen then shows a placeholder.
 * @property returnDate the last day of the rental, when the item must be back.
 * @property location the public pickup area until the item is picked up, then the drop-off area.
 * @property totalPrice the rental price in PP, reserved from the borrower while it is requested.
 * @property listingPhotoUrl the listing's first photo; "" for older rentals, and the screen then
 *   shows a grey box.
 * @property offer the deposit offer waiting for an answer, if any.
 * @property isOfferMine true when the signed-in user wrote [offer] and waits for the answer.
 * @property isOfferExpired true once [offer] has expired by the phone's clock, even before the
 *   hourly `expireOffers` job removes it.
 * @property closedAt when the rental closed; null when it is not closed or closed before the close
 *   date was stored, and the card then shows the last day.
 */
data class RentalRow(
    val rentalId: String,
    val itemTitle: String,
    val otherPersonName: String,
    val startDate: LocalDate,
    val returnDate: LocalDate,
    val location: String,
    val status: RentalStatus,
    val totalPrice: Int = 0,
    val listingPhotoUrl: String = "",
    val offer: DepositOffer? = null,
    val isOfferMine: Boolean = false,
    val isOfferExpired: Boolean = false,
    val closedAt: Instant? = null,
)

/**
 * State of the My rentals screen. Both tabs have the same two sections: the requests are newest
 * first; the current rentals put what needs attention first (overdue, then disputed and lost, then
 * active, accepted, finished, and declined or cancelled last), newest first within each group. On
 * an error the last rows are kept. [errorMsg] is non-null when the rentals cannot be loaded (or
 * nobody is signed in); it is blank when there is no message to show, and the screen then shows a
 * generic text.
 *
 * @property borrowingRequests the user's pending requests on other people's listings.
 * @property borrowingCurrent every other rental the user borrows.
 * @property lendingRequests the pending requests on the user's own listings.
 * @property lendingCurrent every other rental the user lends.
 * @property isOffline true while the phone is offline; the screen then shows the offline banner.
 */
data class MyRentalsUiState(
    val selectedTab: RentalsTab = RentalsTab.BORROWING,
    val borrowingRequests: List<RentalRow> = emptyList(),
    val borrowingCurrent: List<RentalRow> = emptyList(),
    val lendingRequests: List<RentalRow> = emptyList(),
    val lendingCurrent: List<RentalRow> = emptyList(),
    val isLoading: Boolean = true,
    val errorMsg: String? = null,
    val isOffline: Boolean = false,
) {
  /** Everything the user borrows: the requests, then the current rentals. */
  val borrowing: List<RentalRow>
    get() = borrowingRequests + borrowingCurrent

  /** Everything the user lends: the requests, then the current rentals. */
  val lending: List<RentalRow>
    get() = lendingRequests + lendingCurrent

  /** The rows of the selected tab. */
  val selectedRows: List<RentalRow>
    get() = if (selectedTab == RentalsTab.BORROWING) borrowing else lending
}

/**
 * Shows what the signed-in user borrows and lends. Both lists follow the repository live, so a new
 * request appears without reloading, and an offer shows as expired once it expires by [clock].
 *
 * @param connectivityRepository tells whether the phone is online, for the offline banner.
 */
class MyRentalsViewModel(
    private val rentalRepository: RentalRepository,
    private val authRepository: AuthRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val clock: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(MyRentalsUiState())
  val uiState: StateFlow<MyRentalsUiState> = _uiState.asStateFlow()

  private var observing: Job? = null

  // Asks to check the offers' expiries again by [clock], when the screen comes back.
  private val offerRechecks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

  init {
    // Apart from observe(), so that retry() never stops following the connection.
    viewModelScope.launch {
      connectivityRepository.isOnline.collect { online ->
        _uiState.update { it.copy(isOffline = !online) }
      }
    }
    observe()
  }

  /**
   * The screen is visible again (opened, or back from another screen or the background). The wait
   * for the next offer expiry stops while the phone sleeps, so the expiries are checked again now.
   */
  fun onScreenResumed() {
    offerRechecks.tryEmit(Unit)
  }

  /** Shows the rows of [tab]. */
  fun selectTab(tab: RentalsTab) = _uiState.update { it.copy(selectedTab = tab) }

  /** Starts following the rentals again, e.g. after an error. */
  fun retry() = observe()

  private fun observe() {
    observing?.cancel()
    _uiState.update { it.copy(isLoading = true, errorMsg = null) }
    val uid = authRepository.getCurrentUser()?.uid
    if (uid == null) {
      _uiState.update {
        it.copy(
            borrowingRequests = emptyList(),
            borrowingCurrent = emptyList(),
            lendingRequests = emptyList(),
            lendingCurrent = emptyList(),
            isLoading = false,
            errorMsg = "",
        )
      }
      return
    }
    observing = viewModelScope.launch {
      combine(
              rentalRepository.observeRentalsAsBorrower(uid),
              rentalRepository.observeRentalsAsLender(uid),
          ) { borrowed, lent ->
            borrowed to lent
          }
          .withNowAtExpiries(
              { (borrowed, lent) -> (borrowed + lent).mapNotNull { it.offer?.expiresAt } },
              clock,
              offerRechecks,
          )
          .map { (rentals, now) ->
            val (borrowed, lent) = rentals
            borrowed.toSections(uid, now) to lent.toSections(uid, now)
          }
          .catch { e -> _uiState.update { it.copy(isLoading = false, errorMsg = e.message ?: "") } }
          .collect { (borrowing, lending) ->
            val (borrowingRequests, borrowingCurrent) = borrowing
            val (lendingRequests, lendingCurrent) = lending
            _uiState.update {
              it.copy(
                  borrowingRequests = borrowingRequests,
                  borrowingCurrent = borrowingCurrent,
                  lendingRequests = lendingRequests,
                  lendingCurrent = lendingCurrent,
                  isLoading = false,
                  errorMsg = null,
              )
            }
          }
    }
  }

  /**
   * Builds the ViewModel with its dependencies (manual constructor injection), including the
   * [connectivityRepository] it reads the offline banner from.
   */
  class Factory(
      private val rentalRepository: RentalRepository,
      private val authRepository: AuthRepository,
      private val connectivityRepository: ConnectivityRepository,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(MyRentalsViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return MyRentalsViewModel(rentalRepository, authRepository, connectivityRepository) as T
    }
  }

  internal companion object {
    /** Statuses in which the item has not been picked up yet: the pickup area is what matters. */
    val BEFORE_PICKUP =
        setOf(
            RentalStatus.REQUESTED,
            RentalStatus.ACCEPTED,
            RentalStatus.DECLINED,
            RentalStatus.CANCELLED,
        )

    /**
     * The order of the CURRENT section on both tabs. Lenders and borrowers worry about the same
     * things first: a late return, a dispute, then what is under way, with what is over last.
     */
    val ATTENTION_ORDER =
        listOf(
            RentalStatus.OVERDUE,
            RentalStatus.DISPUTED,
            RentalStatus.LOST,
            RentalStatus.ACTIVE,
            RentalStatus.ACCEPTED,
            RentalStatus.RETURNED,
            RentalStatus.CLOSED,
            RentalStatus.DECLINED,
            RentalStatus.CANCELLED,
        )

    /**
     * Splits rentals, given newest first, into the REQUESTS and CURRENT sections of a tab, as rows
     * for [uid] at [now]. Both tabs go through here, so that they cannot drift apart.
     *
     * REQUESTS holds pending requests only: they are the rentals still waiting for an answer, and
     * once answered a rental is CURRENT, whatever the answer was. (Figma frame 11 shows an Active
     * card under REQUESTS; that is a confirmed mistake in the frame.)
     */
    fun List<Rental>.toSections(
        uid: String,
        now: Instant,
    ): Pair<List<RentalRow>, List<RentalRow>> {
      val (requests, current) = partition { it.status == RentalStatus.REQUESTED }
      // sortedBy is stable, so each status stays newest first.
      val byAttention = current.sortedBy { ATTENTION_ORDER.indexOf(it.status) }
      return requests.map { it.toRow(uid, now) } to byAttention.map { it.toRow(uid, now) }
    }

    fun Rental.toRow(uid: String, now: Instant) =
        RentalRow(
            rentalId = id,
            itemTitle = listingTitle,
            otherPersonName = otherPersonName(uid),
            startDate = startDate,
            returnDate = endDate,
            location = if (status in BEFORE_PICKUP) pickupArea else dropOffArea,
            status = status,
            totalPrice = totalPrice,
            listingPhotoUrl = listingPhotoUrl,
            offer = offer,
            isOfferMine = offer?.authorId == uid,
            isOfferExpired = offer?.let { isOfferExpired(it.expiresAt, now) } ?: false,
            closedAt = closedAt,
        )
  }
}
