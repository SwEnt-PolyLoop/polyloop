// Edited with Claude.

package com.swent.polyloop.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingFilter
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.listing.bookedDays
import com.swent.polyloop.model.listing.search
import com.swent.polyloop.model.location.LocationRepository
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.location.distanceMeters
import com.swent.polyloop.model.location.shownMeters
import com.swent.polyloop.ui.components.cutTo
import com.swent.polyloop.ui.components.firstRequestDay
import com.swent.polyloop.ui.components.isRequestable
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How the Browse screen shows the listings. */
enum class BrowseView {
  /** As cards in a list, the default. */
  LIST,
  /** As pins on a map. */
  MAP,
}

/**
 * How far from the phone a listing may be to show on Browse.
 *
 * @property meters the farthest distance kept, as the card shows it ([shownMeters]), inclusive, or
 *   null to keep every listing, those without a distance included.
 */
enum class DistanceRadius(val meters: Int?) {
  KM_1(1_000),
  KM_5(5_000),
  KM_10(10_000),
  ANY(null),
}

/**
 * One pin on the Browse map, at [point], a listing's pickup point rounded by `blurPoint`
 * (`functions/src/listing/blur.ts`) to a 0.01° grid, about 1.1 × 0.8 km around EPFL. That rounding
 * gives every listing in the same cell exactly the same point, so a pin holds all of them:
 * [listings] is never empty, in the order of the list.
 */
data class BrowsePin(val point: MapPoint, val listings: List<Listing>)

/**
 * The days the borrower needs on Browse, from [start] to [end], both included, checked against
 * [today], the phone's date when they were picked or last read again.
 */
data class BrowseDates(val start: LocalDate, val end: LocalDate, val today: LocalDate) {
  /**
   * True if [listing] could be requested for these days, by the same rule as the date picker of
   * Listing detail ([isRequestable]): the days are inside its availability window, none of them is
   * booked or a buffer day, and [start] comes after [today].
   */
  fun allow(listing: Listing): Boolean =
      isRequestable(
          start,
          end,
          listing.availableFrom..listing.availableTo,
          bookedDays(listing.bookedRanges),
          today,
      )
}

/**
 * State of the Browse screen: the published listings whose availability has not ended and the
 * search, categories and days chosen by the user. [errorMsg] is non-null when loading failed; it is
 * blank when the failure carried no message, and the screen then shows a generic text. While
 * [isOffline], the screen shows its offline state instead; the listings already loaded are kept for
 * when the connection comes back. [view] is whether the listings show as a list or on a map; both
 * follow the same [filter], [dates] and [radius]. [selectedPoint] is the point of the pin the user
 * tapped on the map, or null when none is; [BrowseViewModel] only keeps it while a pin is at that
 * point. [listings] are sorted by distance from the phone, those without a distance last;
 * [distancesMeters] maps the id of each listing that has a distance to that distance in meters, and
 * is empty while the position is unknown. [dates] are the days the borrower picked, or null to show
 * the listings of every day, and [isDatePickerOpen] is true while the date picker is shown.
 * [hasPosition] is true once the phone's position is known; only then can the user pick a [radius]
 * other than [DistanceRadius.ANY], which hides the listings farther than it, as their card shows
 * the distance ([shownMeters]), and those without a distance. [isLocating] is true while the
 * position is read and none is known yet. [filtersShown] is whether the filters under the search
 * bar show; Browse opens with them hidden, and hiding them changes nothing to what they keep.
 */
data class BrowseUiState(
    val isLoading: Boolean = false,
    val listings: List<Listing> = emptyList(),
    val errorMsg: String? = null,
    val filter: ListingFilter = ListingFilter(),
    val isOffline: Boolean = false,
    val view: BrowseView = BrowseView.LIST,
    val selectedPoint: MapPoint? = null,
    val distancesMeters: Map<String, Double> = emptyMap(),
    val hasPosition: Boolean = false,
    val radius: DistanceRadius = DistanceRadius.ANY,
    val dates: BrowseDates? = null,
    val isDatePickerOpen: Boolean = false,
    val isLocating: Boolean = false,
    val filtersShown: Boolean = false,
) {
  // The values below are computed from the fields above, once per state: being declared in the
  // body, they are not part of equals or copy, and each copy computes its own on first use.

  /**
   * The listings within [radius], that can be requested for [dates] and pass [filter], best match
   * first: the ones the screen shows, in the list and on the map.
   */
  val visibleListings: List<Listing> by lazy {
    val maxMeters = radius.meters
    listings
        .filter { listing ->
          maxMeters == null ||
              distancesMeters[listing.id]?.let { shownMeters(it) }?.let { it <= maxMeters } == true
        }
        .filter { dates == null || dates.allow(it) }
        .search(filter)
  }

  /**
   * The pins of the map: the [visibleListings] that have a pickup point, one pin per point, in the
   * order of each point's first listing. A listing without a point (not geocoded yet, or its
   * address was not found) gets no pin; empty when no visible listing has a point.
   */
  val pins: List<BrowsePin> by lazy {
    visibleListings
        .mapNotNull { listing -> listing.pickupPoint?.let { point -> point to listing } }
        .groupBy(keySelector = { it.first }, valueTransform = { it.second })
        .map { (point, listings) -> BrowsePin(point, listings) }
  }

  /**
   * The pin at [selectedPoint], whose listings show under the map, or null when no pin is selected
   * or no visible listing is at that point.
   */
  val selectedPin: BrowsePin? by lazy { pins.find { it.point == selectedPoint } }

  /**
   * How many kinds of filter are on, from 0 to 3: categories, [dates] and a [radius] other than
   * [DistanceRadius.ANY]. The search is left out, as its bar always shows.
   */
  val activeFilterCount: Int by lazy {
    listOf(filter.categories.isNotEmpty(), dates != null, radius != DistanceRadius.ANY).count { it }
  }
}

/**
 * True if a rental of this listing can still be requested on [today], booked days aside: a rental
 * starts on [firstRequestDay] (tomorrow) at the earliest and can end on the window's last day, so
 * the window must reach tomorrow. One whose last day is today or earlier has ended, and Browse
 * leaves it out.
 */
private fun Listing.isStillAvailable(today: LocalDate): Boolean =
    !availableTo.isBefore(firstRequestDay(today))

/**
 * Loads the published listings shown on the Browse screen and keeps the user's filter and days. The
 * signed-in user's own listings are left out. So are the listings whose availability ended: those
 * whose last day is today or earlier, since a rental starts tomorrow at the earliest.
 *
 * The listings are sorted by the straight-line distance from the phone to their pickup point (a
 * point rounded to about 1 km, so the distance is approximate). Without a position, or for a
 * listing without a point, there is no distance and the listing keeps its place (last, when others
 * have one).
 *
 * Browsing needs a connection: the listings are loaded each time the phone is online, at start and
 * again whenever the connection comes back, and nothing is loaded while it is offline.
 *
 * [today] gives the phone's date, read when the ViewModel is created, when the borrower picks their
 * days and again by [refreshToday].
 */
class BrowseViewModel(
    private val listingRepository: ListingRepository,
    private val authRepository: AuthRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val locationRepository: LocationRepository,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

  // Loading until the first network status arrives, so the empty state never flashes at start.
  private val _uiState = MutableStateFlow(BrowseUiState(isLoading = true))
  val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

  // The load in progress, cancelled when a new one starts or the phone goes offline.
  private var loadJob: Job? = null

  // The published listings of the last load, in the repository's order, and the phone's position
  // (null without permission or fix); the state's listings are these sorted by distance.
  private var loaded: List<Listing> = emptyList()
  private var position: MapPoint? = null

  // Today's date as last read, by which the listings that ended are left out.
  private var currentDay: LocalDate = today()

  // The position read in progress, cancelled when a newer one starts so the latest read wins.
  private var locationJob: Job? = null

  // Whether the app may read the position, as the screen last said; kept for the reads that follow
  // a load, which the screen does not start.
  private var mayLocate = true

  init {
    viewModelScope.launch {
      connectivityRepository.isOnline.collect { online ->
        if (online) {
          _uiState.update { it.copy(isOffline = false) }
          load()
        } else {
          loadJob?.cancel()
          _uiState.update { it.copy(isOffline = true, isLoading = false) }
        }
      }
    }
  }

  /**
   * Loads the listings again, e.g. after an error. The filter, the radius and the days are kept.
   */
  fun refresh() = load()

  /**
   * Reads the phone's position again and sorts the listings by it if it changed, e.g. after the
   * user answered the location permission or when Browse comes back on screen. A position that
   * cannot be read (null) means no distances. While no position is known, the state is
   * [BrowseUiState.isLocating] until the read ends; a position already known stays in use
   * meanwhile.
   *
   * [hasPermission] is whether the app may read the position, which the screen knows. Without it
   * the read gives null at once, so the state is not locating, and "Getting your position…" never
   * flashes before "Turn on location…". It is kept for the reads that follow each load.
   */
  fun refreshLocation(hasPermission: Boolean = mayLocate) {
    mayLocate = hasPermission
    locationJob?.cancel()
    _uiState.update { it.copy(isLocating = position == null && hasPermission) }
    locationJob = viewModelScope.launch {
      val read = locationRepository.currentPosition()
      // Sorted again only when the position changed, so an equal one costs nothing.
      if (read != position) {
        position = read
        _uiState.update { it.withLoadedListings() }
      }
      _uiState.update { it.copy(isLocating = false) }
    }
  }

  /** Shows the filters under the search bar if they are hidden, hides them otherwise. */
  fun toggleFilters() = _uiState.update { it.copy(filtersShown = !it.filtersShown) }

  /**
   * Shows only the listings matching [query], cut to [ListingFilter.MAX_QUERY_LENGTH] characters,
   * so typing or pasting stops there.
   */
  fun setQuery(query: String) = updateFilter {
    it.copy(query = query.cutTo(ListingFilter.MAX_QUERY_LENGTH))
  }

  /** Selects [category] if it is not selected, deselects it otherwise. */
  fun toggleCategory(category: ListingCategory) = updateFilter {
    val categories = it.categories
    it.copy(
        categories = if (category in categories) categories - category else categories + category
    )
  }

  /** Deselects every category, so listings of all categories are shown ("All"). */
  fun clearCategories() = updateFilter { it.copy(categories = emptySet()) }

  /**
   * Shows only the listings within [radius], dropping the selection if it hides the selected pin.
   * Ignored while the position is unknown, as no listing has a distance then.
   */
  fun setRadius(radius: DistanceRadius) = _uiState.update {
    if (it.hasPosition) it.copy(radius = radius).withoutStaleSelection() else it
  }

  /** Shows the date picker, to choose the days the borrower needs. */
  fun openDatePicker() = _uiState.update { it.copy(isDatePickerOpen = true) }

  /** Hides the date picker, keeping the days already chosen. */
  fun dismissDatePicker() = _uiState.update { it.copy(isDatePickerOpen = false) }

  /**
   * Shows only the listings that can be requested from [start] to [end], both included, and hides
   * the date picker, dropping the selection if it hides the selected pin. Today's date is read now:
   * [start] must come after it.
   */
  fun setDates(start: LocalDate, end: LocalDate) = _uiState.update {
    it.copy(dates = BrowseDates(start, end, today()), isDatePickerOpen = false)
        .withoutStaleSelection()
  }

  /** Shows the listings of every day again. */
  fun clearDates() = _uiState.update { it.copy(dates = null) }

  /**
   * Reads today's date again, e.g. once the day changed while Browse was open or hidden: leaves out
   * the listings that ended and checks the days against it, dropping the selection if it hides the
   * selected pin.
   */
  fun refreshToday() {
    currentDay = today()
    _uiState.update { it.copy(dates = it.dates?.copy(today = currentDay)).withLoadedListings() }
  }

  /** Shows the listings as pins on a map. The filter, the radius and the days are kept. */
  fun showMap() = _uiState.update { it.copy(view = BrowseView.MAP) }

  /**
   * Shows the listings as a list, the default. The filter, the radius and the days are kept, and
   * the selected pin is cleared, so going back to the map starts with no cards under it.
   */
  fun showList() = _uiState.update { it.copy(view = BrowseView.LIST, selectedPoint = null) }

  /**
   * Selects the pin at [point], so its listings show under the map. Nothing is selected if no pin
   * is at [point].
   */
  fun selectPin(point: MapPoint) = _uiState.update {
    it.copy(selectedPoint = point).withoutStaleSelection()
  }

  /** Unselects the pin, e.g. when the user taps the map elsewhere. */
  fun clearSelection() = _uiState.update { it.copy(selectedPoint = null) }

  /** Changes the filter with [change], dropping the selection if it hides the selected pin. */
  private fun updateFilter(change: (ListingFilter) -> ListingFilter) {
    _uiState.update { it.copy(filter = change(it.filter)).withoutStaleSelection() }
  }

  /**
   * This state without its selection if no pin is at [BrowseUiState.selectedPoint] any more, e.g.
   * after a filter, the days or a reload hid every listing there. The selection is dropped for
   * good: it does not come back when those listings do.
   */
  private fun BrowseUiState.withoutStaleSelection() =
      if (selectedPin == null) copy(selectedPoint = null) else this

  /**
   * This state with the [loaded] listings sorted by distance from the [position], and their
   * distances in meters. The sort is stable and the listings without a distance come last, so ties
   * keep the repository's order; `search` is stable too, so equal matches keep the distance order.
   * Listings whose availability ended by [currentDay] are left out. Without a position the radius
   * goes back to [DistanceRadius.ANY], since the screen disables its chips and it would otherwise
   * hide every listing.
   */
  private fun BrowseUiState.withLoadedListings(): BrowseUiState {
    val here = position
    val sorted =
        loaded
            .filter { it.isStillAvailable(currentDay) }
            .map { listing ->
              listing to
                  here?.let { from -> listing.pickupPoint?.let { to -> distanceMeters(from, to) } }
            }
            .sortedWith(compareBy(nullsLast<Double>()) { it.second })
    return copy(
            listings = sorted.map { it.first },
            distancesMeters =
                sorted.mapNotNull { (listing, meters) -> meters?.let { listing.id to it } }.toMap(),
            hasPosition = here != null,
            radius = if (here != null) radius else DistanceRadius.ANY,
        )
        .withoutStaleSelection()
  }

  private fun load() {
    loadJob?.cancel()
    _uiState.update { it.copy(isLoading = true, errorMsg = null) }
    loadJob = viewModelScope.launch {
      listingRepository
          .getAllListings()
          .onSuccess { listings ->
            val uid = authRepository.getCurrentUser()?.uid
            loaded = listings.filter { it.status == ListingStatus.PUBLISHED && it.ownerId != uid }
            _uiState.update { it.copy(isLoading = false).withLoadedListings() }
            // Published first with the position known so far; sorted again once it is read.
            refreshLocation()
          }
          .onFailure { e ->
            _uiState.update { it.copy(isLoading = false, errorMsg = e.message ?: "") }
          }
    }
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val listingRepository: ListingRepository,
      private val authRepository: AuthRepository,
      private val connectivityRepository: ConnectivityRepository,
      private val locationRepository: LocationRepository,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(BrowseViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return BrowseViewModel(
          listingRepository,
          authRepository,
          connectivityRepository,
          locationRepository,
      )
          as T
    }
  }
}
