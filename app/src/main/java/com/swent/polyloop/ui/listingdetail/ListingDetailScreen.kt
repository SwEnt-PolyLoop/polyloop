// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.DateRangePickerMode
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.PolyLoopDateRangePicker
import com.swent.polyloop.ui.navigation.PolyLoopTopBar
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.LocalDate

/**
 * The Listing detail screen, showing the listing loaded by [viewModel]. The owner card calls
 * [onLenderClick] with the owner's id, or [onOwnProfileClick] on the user's own listing. Once a
 * request is sent, [onRequestSent] opens the new rental's chat. On the user's own listing, [onEdit]
 * opens its Edit listing form, and [onDeleted] is called once it is deleted. The app's top bar is
 * drawn by the navigation scaffold, not here.
 */
@Composable
fun ListingDetailScreen(
    viewModel: ListingDetailViewModel,
    onLenderClick: (ownerId: String) -> Unit,
    onOwnProfileClick: () -> Unit,
    onRequestSent: (rentalId: String) -> Unit,
    onEdit: (listingId: String) -> Unit,
    onDeleted: () -> Unit,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  ListingDetailContent(
      uiState = uiState,
      onRequestDates = viewModel::openDatePicker,
      onConfirmDates = viewModel::sendRequest,
      onDismissDatePicker = viewModel::dismissDatePicker,
      onLenderClick = onLenderClick,
      onRetry = viewModel::retry,
      onOwnProfileClick = onOwnProfileClick,
      onDayPicked = viewModel::clearSendError,
      onRequestSent = { rentalId ->
        onRequestSent(rentalId)
        viewModel.onRequestSentHandled()
      },
      onEdit = onEdit,
      onDelete = viewModel::openDeleteConfirm,
      onConfirmDelete = viewModel::deleteListing,
      onDismissDelete = viewModel::dismissDeleteConfirm,
      onDeleted = onDeleted,
      onTogglePublished = viewModel::togglePublished,
  )
}

/**
 * Stateless Listing detail content: a loading indicator, an error with a Retry button, a not-found
 * message or the loaded listing, depending on [uiState]. While [ListingDetailUiState.isOffline] is
 * true, the offline banner shows above everything. While the date picker is open, its sheet is
 * shown over the loaded listing, with [today] as the current date, and [onDayPicked] is called on
 * each tap on a day. Offline, "Request dates" and the sheet's "Send request" are disabled, each
 * with a line saying a connection is needed. When a request has been sent, the sheet closes and
 * [onRequestSent] is called with the new rental's id. The owner card calls [onOwnProfileClick]
 * instead of [onLenderClick] on the user's own listing. "Edit" calls [onEdit] with its id, and
 * "Delete" calls [onDelete], which opens the confirm pop-up (see [DeleteListingDialog]) that calls
 * [onConfirmDelete] or [onDismissDelete]; [onDeleted] is called once the listing is deleted.
 * "Unpublish", or "Publish" on the user's own draft, calls [onTogglePublished].
 */
@Composable
fun ListingDetailContent(
    uiState: ListingDetailUiState,
    onRequestDates: () -> Unit,
    onConfirmDates: (start: LocalDate, end: LocalDate) -> Unit,
    onDismissDatePicker: () -> Unit,
    onLenderClick: (ownerId: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalToday.current,
    onOwnProfileClick: () -> Unit = {},
    onDayPicked: () -> Unit = {},
    onRequestSent: (rentalId: String) -> Unit = {},
    onEdit: (listingId: String) -> Unit = {},
    onDelete: () -> Unit = {},
    onConfirmDelete: () -> Unit = {},
    onDismissDelete: () -> Unit = {},
    onDeleted: () -> Unit = {},
    onTogglePublished: () -> Unit = {},
) {
  LaunchedEffect(uiState.sentRentalId) { uiState.sentRentalId?.let(onRequestSent) }
  LaunchedEffect(uiState.isDeleted) { if (uiState.isDeleted) onDeleted() }
  val listing = uiState.listing
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.listing_detail_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    when {
      uiState.isLoading ->
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.testTag(C.Tag.listing_detail_loading))
          }
      uiState.errorMsg != null -> ListingDetailError(errorMsg = uiState.errorMsg, onRetry = onRetry)
      uiState.listingNotFound || listing == null ->
          Box(
              modifier = Modifier.fillMaxSize().padding(16.dp),
              contentAlignment = Alignment.Center,
          ) {
            Text(
                text = stringResource(R.string.listing_detail_not_found),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(C.Tag.listing_detail_not_found),
            )
          }
      else -> {
        ListingDetailLoaded(
            listing = listing,
            owner = uiState.owner,
            isOwnListing = uiState.isOwnListing,
            requestEnabled = uiState.availableBalance != null && !uiState.isOffline,
            needsConnection = uiState.isOffline,
            deleteEnabled = uiState.canDelete,
            statusEnabled = uiState.canChangeStatus,
            notes = ownListingNotes(uiState),
            showMap = !uiState.isOffline,
            today = today,
            onRequestDates = onRequestDates,
            onEdit = { onEdit(listing.id) },
            onDelete = onDelete,
            onTogglePublished = onTogglePublished,
            onLenderClick = {
              if (uiState.isOwnListing) onOwnProfileClick() else onLenderClick(listing.ownerId)
            },
        )
        if (uiState.isDeleteConfirmOpen) {
          DeleteListingDialog(
              pendingRequestCount = uiState.pendingRequestCount,
              isDeleting = uiState.isDeleting,
              deleteFailed = uiState.deleteFailed,
              canDelete = uiState.canDelete,
              onConfirm = onConfirmDelete,
              onDismiss = onDismissDelete,
          )
        }
        val balance = uiState.availableBalance
        if (balance != null && uiState.isDatePickerOpen && uiState.sentRentalId == null) {
          PolyLoopDateRangePicker(
              window = listing.availableFrom..listing.availableTo,
              disabledDates = uiState.disabledDates,
              mode =
                  DateRangePickerMode.Request(
                      pricePerDay = listing.pricePerDay,
                      balance = balance,
                      balanceRefused = uiState.refusal == RequestRefusal.NOT_ENOUGH_BALANCE,
                  ),
              onConfirm = onConfirmDates,
              onDismiss = onDismissDatePicker,
              today = today,
              isSending = uiState.isSending,
              canSend = !uiState.isOffline,
              errorMsg =
                  when {
                    uiState.isOffline ->
                        stringResource(R.string.listing_detail_send_needs_connection)
                    uiState.refusal == RequestRefusal.DATES_TAKEN ->
                        stringResource(R.string.listing_detail_dates_taken)
                    // Shown by the picker's own balance line, so it never shows twice.
                    uiState.refusal == RequestRefusal.NOT_ENOUGH_BALANCE -> null
                    else -> uiState.sendError
                  },
              onDayPicked = onDayPicked,
          )
        }
      }
    }
  }
}

/** The load error ([errorMsg], or a generic text if it is blank) and a Retry button. */
@Composable
private fun ListingDetailError(errorMsg: String, onRetry: () -> Unit) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = errorMsg.ifBlank { stringResource(R.string.listing_detail_error_fallback) },
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.listing_detail_error),
    )
    Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.listing_detail_retry_button)) {
      Text(stringResource(R.string.listing_detail_retry))
    }
  }
}

private val previewListing =
    Listing(
        id = "sample-tent",
        ownerId = "sample-owner",
        title = "Camping tent, 2 people",
        description = "Light 2-person tent, used three times. Comes with pegs and a rain cover.",
        category = ListingCategory.SPORTS_OUTDOOR,
        photoUrls = List(5) { "" },
        pricePerDay = 15,
        itemValue = 180,
        availableFrom = LocalDate.of(2026, 10, 6),
        availableTo = LocalDate.of(2026, 10, 20),
        status = ListingStatus.PUBLISHED,
        pickupArea = "Ecublens",
    )

private val previewOwner =
    UserProfile(
        uid = "sample-owner",
        name = "Mara",
        averageRating = 4.8,
        reviewCount = 12,
    )

@Preview(showBackground = true)
@Composable
private fun ListingDetailContentPreview() {
  PolyLoopTheme {
    Column {
      PolyLoopTopBar(onMenuClick = {}, onProfileClick = {})
      ListingDetailContent(
          uiState = ListingDetailUiState(listing = previewListing, owner = previewOwner),
          onRequestDates = {},
          onConfirmDates = { _, _ -> },
          onDismissDatePicker = {},
          onLenderClick = {},
          onRetry = {},
      )
    }
  }
}
