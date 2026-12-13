// Edited with Claude.

package com.swent.polyloop.ui.browse

import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.location.hasCoarseLocationPermission
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.DateRangePickerMode
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.PolyLoopDateRangePicker
import com.swent.polyloop.ui.components.firstRequestDay
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.LocalDate

/** Space around the row of cards under the map. */
private val PIN_CARDS_PADDING = 16.dp

/** Space between two cards in the row under the map. */
private val PIN_CARDS_SPACING = 12.dp

/**
 * Width of each card under the map, as a share of the row, when the pin holds several listings: the
 * next card shows at the edge, so the user sees the row scrolls. A single card takes the full row.
 */
private const val PIN_CARD_WIDTH_FRACTION = 0.85f

/**
 * The Browse screen, showing the published listings loaded by [viewModel]. Offline, its button
 * calls [onOpenMyRentals].
 */
@Composable
fun BrowseScreen(
    viewModel: BrowseViewModel,
    onListingClick: (String) -> Unit = {},
    onOpenMyRentals: () -> Unit = {},
    hasLocationPermission: (Context) -> Boolean = ::hasCoarseLocationPermission,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  // Ask for the coarse location when Browse opens and it is not granted, not again after a refusal
  // while it stays in the back stack (`locationPermissionAsked`). The answer and each resume read
  // the position again (LifecycleResumeEffect below); a refusal leaves no distances.
  val context = LocalContext.current
  val locationPermissionLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.refreshLocation(hasPermission = granted)
      }
  var locationPermissionAsked by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    if (!hasLocationPermission(context) && !locationPermissionAsked) {
      locationPermissionAsked = true
      locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
  }
  // Read the position each time Browse comes back on screen.
  LifecycleResumeEffect(Unit) {
    viewModel.refreshLocation(hasPermission = hasLocationPermission(context))
    onPauseOrDispose {}
  }
  // Leave out the listings that ended and check the days against today's date each time it changes
  // (at midnight, or when the app comes back after one) and each time Browse comes back on screen.
  val today = LocalToday.current
  LaunchedEffect(today) { viewModel.refreshToday() }
  BrowseContent(
      uiState = uiState,
      onListingClick = onListingClick,
      onRetry = viewModel::refresh,
      onQueryChange = viewModel::setQuery,
      onCategoryClick = viewModel::toggleCategory,
      onAllClick = viewModel::clearCategories,
      onRadiusClick = viewModel::setRadius,
      onToggleFilters = viewModel::toggleFilters,
      onOpenMyRentals = onOpenMyRentals,
      onShowMap = viewModel::showMap,
      onShowList = viewModel::showList,
      onPinClick = viewModel::selectPin,
      onMapClick = viewModel::clearSelection,
      onDatesClick = viewModel::openDatePicker,
      onClearDates = viewModel::clearDates,
      onDatesPicked = viewModel::setDates,
      onDismissDatePicker = viewModel::dismissDatePicker,
      today = today,
  )
}

/**
 * Stateless Browse content: the header with the search bar, the button that hides and shows the
 * filters (calling [onToggleFilters]), the filters while [BrowseUiState.filtersShown] (category
 * chips, dates chip, distance chips calling [onRadiusClick], greyed out until the position is
 * known) and Map | List toggle, then a loading indicator, an error with a Retry button, an empty
 * state, or the listings passing the filter and the dates as a list or on a map, depending on
 * [uiState]. The toggle calls [onShowMap] and [onShowList]. Offline, browsing needs a connection:
 * the offline banner, the title and the offline state replace the rest, so the map never shows
 * offline.
 *
 * On the map, tapping a pin calls [onPinClick] with its point and tapping elsewhere calls
 * [onMapClick]; the listings of [BrowseUiState.selectedPin] show as cards under the map.
 *
 * The dates chip calls [onDatesClick] and its cross [onClearDates]. While
 * [BrowseUiState.isDatePickerOpen] and online, the date picker offers the days from the day after
 * [today] to a year from [today]; it calls [onDatesPicked] with the days chosen, or
 * [onDismissDatePicker] when closed without them.
 */
@Composable
fun BrowseContent(
    uiState: BrowseUiState,
    onListingClick: (String) -> Unit,
    onRetry: () -> Unit,
    onQueryChange: (String) -> Unit = {},
    onCategoryClick: (ListingCategory) -> Unit = {},
    onAllClick: () -> Unit = {},
    onRadiusClick: (DistanceRadius) -> Unit = {},
    onToggleFilters: () -> Unit = {},
    onOpenMyRentals: () -> Unit = {},
    onShowMap: () -> Unit = {},
    onShowList: () -> Unit = {},
    onPinClick: (MapPoint) -> Unit = {},
    onMapClick: () -> Unit = {},
    onDatesClick: () -> Unit = {},
    onClearDates: () -> Unit = {},
    onDatesPicked: (start: LocalDate, end: LocalDate) -> Unit = { _, _ -> },
    onDismissDatePicker: () -> Unit = {},
    today: LocalDate = LocalToday.current,
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.browse_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
          text = stringResource(R.string.browse_title),
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.browse_title),
      )
      if (!uiState.isOffline) {
        BrowseFilters(
            filter = uiState.filter,
            onQueryChange = onQueryChange,
            onCategoryClick = onCategoryClick,
            onAllClick = onAllClick,
            dates = uiState.dates,
            onDatesClick = onDatesClick,
            onClearDates = onClearDates,
            today = today,
            radius = uiState.radius,
            hasPosition = uiState.hasPosition,
            isLocating = uiState.isLocating,
            onRadiusClick = onRadiusClick,
            filtersShown = uiState.filtersShown,
            activeFilterCount = uiState.activeFilterCount,
            onToggleFilters = onToggleFilters,
        )
        BrowseViewToggle(view = uiState.view, onShowMap = onShowMap, onShowList = onShowList)
      }
    }
    when {
      uiState.isOffline -> BrowseOffline(onOpenMyRentals = onOpenMyRentals)
      // Listings already loaded stay visible while a reload runs, e.g. after reconnecting.
      uiState.isLoading && uiState.listings.isEmpty() ->
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.testTag(C.Tag.browse_loading))
          }
      uiState.errorMsg != null -> BrowseError(errorMsg = uiState.errorMsg, onRetry = onRetry)
      uiState.visibleListings.isEmpty() ->
          Box(
              modifier = Modifier.fillMaxSize().padding(16.dp),
              contentAlignment = Alignment.Center,
          ) {
            Text(
                text =
                    stringResource(
                        if (uiState.listings.isEmpty()) R.string.browse_empty
                        else R.string.browse_no_results
                    ),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(C.Tag.browse_empty),
            )
          }
      uiState.view == BrowseView.MAP ->
          Column(modifier = Modifier.fillMaxSize()) {
            BrowseMap(
                pins = uiState.pins,
                selectedPoint = uiState.selectedPin?.point,
                onPinClick = onPinClick,
                onMapClick = onMapClick,
                modifier = Modifier.weight(1f),
            )
            uiState.selectedPin?.let { pin ->
              BrowsePinListings(
                  pin = pin,
                  distancesMeters = uiState.distancesMeters,
                  onListingClick = onListingClick,
              )
            }
          }
      else ->
          LazyColumn(
              modifier = Modifier.fillMaxWidth().testTag(C.Tag.browse_list),
              contentPadding = PaddingValues(16.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            items(uiState.visibleListings, key = { it.id }) { listing ->
              ListingCard(
                  listing = listing,
                  distanceMeters = uiState.distancesMeters[listing.id],
                  onClick = { onListingClick(listing.id) },
              )
            }
          }
    }
  }
  // Hidden offline, like the dates chip; it stays open in the ViewModel, so it comes back with the
  // connection.
  if (uiState.isDatePickerOpen && !uiState.isOffline) {
    // No booked day: any day from tomorrow, the first one a rental can start, to a year from today,
    // the end of the longest window Create listing offers.
    PolyLoopDateRangePicker(
        window = firstRequestDay(today)..today.plusYears(1),
        disabledDates = emptySet(),
        mode = DateRangePickerMode.Availability,
        onConfirm = onDatesPicked,
        onDismiss = onDismissDatePicker,
        today = today,
    )
  }
}

/**
 * The listings of [pin], the pin selected on the map, as cards in a row under the map, which
 * scrolls sideways when there are several, each with its distance from [distancesMeters] when it
 * has one. Tapping a card calls [onListingClick] with its id. The cards' text keeps to one line, so
 * they all have the same height and the map above does not jump while the user swipes.
 */
@Composable
private fun BrowsePinListings(
    pin: BrowsePin,
    distancesMeters: Map<String, Double>,
    onListingClick: (String) -> Unit,
) {
  val cardWidthFraction = if (pin.listings.size == 1) 1f else PIN_CARD_WIDTH_FRACTION
  LazyRow(
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.browse_pin_listings),
      contentPadding = PaddingValues(PIN_CARDS_PADDING),
      horizontalArrangement = Arrangement.spacedBy(PIN_CARDS_SPACING),
  ) {
    items(pin.listings, key = { it.id }) { listing ->
      ListingCard(
          listing = listing,
          distanceMeters = distancesMeters[listing.id],
          modifier = Modifier.fillParentMaxWidth(cardWidthFraction),
          singleLineText = true,
          onClick = { onListingClick(listing.id) },
      )
    }
  }
}

/** The load error ([errorMsg], or a generic text if it is blank) and a Retry button. */
@Composable
private fun BrowseError(errorMsg: String, onRetry: () -> Unit) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = errorMsg.ifBlank { stringResource(R.string.browse_error_fallback) },
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.browse_error),
    )
    Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.browse_retry_button)) {
      Text(stringResource(R.string.browse_retry))
    }
  }
}

/**
 * Shown instead of the listings while offline: browsing needs a connection, but My rentals works
 * offline, so a button leads there.
 */
@Composable
private fun BrowseOffline(onOpenMyRentals: () -> Unit) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp).testTag(C.Tag.browse_offline),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(
        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
          modifier =
              Modifier.size(84.dp)
                  .background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape),
          contentAlignment = Alignment.Center,
      ) {
        Icon(
            painter = painterResource(R.drawable.ic_wifi_off),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.size(36.dp),
        )
      }
      Spacer(Modifier.height(20.dp))
      Text(
          text = stringResource(R.string.browse_offline_title),
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(12.dp))
      Text(
          text = stringResource(R.string.browse_offline_body),
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
      )
    }
    OutlinedButton(
        onClick = onOpenMyRentals,
        modifier =
            Modifier.fillMaxWidth().height(56.dp).testTag(C.Tag.browse_offline_my_rentals_button),
    ) {
      Icon(
          painter = painterResource(R.drawable.ic_package),
          contentDescription = null,
          modifier = Modifier.size(20.dp),
      )
      Spacer(Modifier.width(12.dp))
      Text(stringResource(R.string.browse_offline_open_my_rentals))
    }
  }
}

/**
 * Map | List toggle, with the button of [view] selected. Pressing Map calls [onShowMap], and
 * pressing List calls [onShowList].
 */
@Composable
private fun BrowseViewToggle(view: BrowseView, onShowMap: () -> Unit, onShowList: () -> Unit) {
  SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
    SegmentedButton(
        selected = view == BrowseView.MAP,
        onClick = onShowMap,
        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
        icon = {},
        modifier = Modifier.testTag(C.Tag.browse_map_toggle),
    ) {
      Text(stringResource(R.string.browse_map))
    }
    SegmentedButton(
        selected = view == BrowseView.LIST,
        onClick = onShowList,
        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
        icon = {},
        modifier = Modifier.testTag(C.Tag.browse_list_toggle),
    ) {
      Text(stringResource(R.string.browse_list))
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun BrowseContentPreview() {
  PolyLoopTheme { BrowseContent(uiState = BrowseUiState(), onListingClick = {}, onRetry = {}) }
}

@Preview(showBackground = true)
@Composable
private fun BrowseOfflinePreview() {
  PolyLoopTheme {
    BrowseContent(uiState = BrowseUiState(isOffline = true), onListingClick = {}, onRetry = {})
  }
}
