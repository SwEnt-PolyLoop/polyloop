// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.DateRangePickerMode
import com.swent.polyloop.ui.components.ExpandableText
import com.swent.polyloop.ui.components.ListingPhoto
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.PickupMap
import com.swent.polyloop.ui.components.PolyLoopDateRangePicker
import com.swent.polyloop.ui.components.PriceText
import com.swent.polyloop.ui.components.ProfileAvatar
import com.swent.polyloop.ui.components.RatingLine
import com.swent.polyloop.ui.navigation.PolyLoopTopBar
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.LocalDate

/** Height of the pickup area, whether it shows the map or its placeholder. */
private val PICKUP_AREA_HEIGHT = 120.dp

/** How many lines a long title shows before it is cut behind "See more". */
private const val TITLE_COLLAPSED_LINES = 2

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

/**
 * The loaded listing: photos, title, price, description, the lender, the suggested deposit and
 * availability, the pickup area, and a pinned "Request dates" button, or "Delete", "Unpublish" (or
 * "Publish" on a draft) and "Edit" in a row on the user's own listing ([isOwnListing]), with
 * [notes] above them. "Request dates" is disabled unless [requestEnabled], i.e. while the user's
 * balance is not known or the phone is offline; while [needsConnection] (offline), a line under it
 * says why. "Delete" is disabled unless [deleteEnabled], and "Unpublish" unless [statusEnabled]
 * (both also offline). The pickup area is a map only if [showMap] is true (the phone is online) and
 * the listing has a pickup point; see [PickupArea]. [today] decides whether the availability
 * window's year is written.
 */
@Composable
private fun ListingDetailLoaded(
    listing: Listing,
    owner: UserProfile?,
    isOwnListing: Boolean,
    requestEnabled: Boolean,
    needsConnection: Boolean,
    deleteEnabled: Boolean,
    statusEnabled: Boolean,
    notes: List<Pair<String, String>>,
    showMap: Boolean,
    today: LocalDate,
    onRequestDates: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTogglePublished: () -> Unit,
    onLenderClick: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      PhotoPager(photoUrls = listing.photoUrls)
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ExpandableText(
            text = listing.title,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.testTag(C.Tag.listing_detail_title),
            collapsedLines = TITLE_COLLAPSED_LINES,
            toggleTag = C.Tag.listing_detail_title_toggle,
        )
        PriceText(
            pricePerDay = listing.pricePerDay,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag(C.Tag.listing_detail_price),
        )
      }
      ExpandableText(
          text = listing.description,
          style = MaterialTheme.typography.bodyLarge,
          modifier = Modifier.testTag(C.Tag.listing_detail_description),
          toggleTag = C.Tag.listing_detail_description_toggle,
      )
      LenderCard(owner = owner, onClick = onLenderClick)
      InfoCard(listing = listing, today = today)
      PickupArea(area = listing.pickupArea, point = listing.pickupPoint, showMap = showMap)
    }
    if (isOwnListing) {
      ActionBar(
          label = stringResource(R.string.listing_detail_edit),
          icon = null,
          tag = C.Tag.listing_detail_edit_button,
          onClick = onEdit,
          notes = notes,
          leading = {
            DeleteButton(enabled = deleteEnabled, onClick = onDelete)
            OutlinedButton(
                onClick = onTogglePublished,
                enabled = statusEnabled,
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier =
                    Modifier.weight(1f).height(48.dp).testTag(C.Tag.listing_detail_status_button),
            ) {
              Text(
                  stringResource(
                      if (listing.status == ListingStatus.PUBLISHED)
                          R.string.listing_detail_unpublish
                      else R.string.listing_detail_publish
                  ),
                  maxLines = 1,
              )
            }
          },
      )
    } else {
      ActionBar(
          label = stringResource(R.string.listing_detail_request_dates),
          icon = Icons.Default.Add,
          enabled = requestEnabled,
          tag = C.Tag.listing_detail_request_button,
          onClick = onRequestDates,
          needsConnection = needsConnection,
      )
    }
  }
}

/** Swipeable listing photos with a "current / total" badge. */
@Composable
private fun PhotoPager(photoUrls: List<String>) {
  // One grey page even without photos, so the area keeps its size.
  val pagerState = rememberPagerState { maxOf(photoUrls.size, 1) }
  Box(modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(MaterialTheme.shapes.large)) {
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize().testTag(C.Tag.listing_detail_photos),
    ) { page ->
      ListingPhoto(
          url = photoUrls.getOrNull(page),
          contentDescription =
              if (photoUrls.isEmpty()) null
              else
                  stringResource(
                      R.string.listing_detail_photo_description,
                      page + 1,
                      photoUrls.size,
                  ),
          modifier = Modifier.fillMaxSize().testTag(C.Tag.listing_detail_photo_ + page),
      )
    }
    if (photoUrls.isNotEmpty()) {
      Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
      ) {
        Text(
            text =
                stringResource(
                    R.string.listing_detail_photo_count,
                    pagerState.currentPage + 1,
                    photoUrls.size,
                ),
            style = MaterialTheme.typography.labelMedium,
            modifier =
                Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    .testTag(C.Tag.listing_detail_photo_badge),
        )
      }
    }
  }
}

/**
 * The lender's photo (or initial), name and rating from [owner]; the whole card opens their
 * profile. A blank name shows a placeholder. A null [owner] (profile missing or unreadable) also
 * hides the rating.
 */
@Composable
private fun LenderCard(owner: UserProfile?, onClick: () -> Unit) {
  val name = owner?.name.orEmpty()
  OutlinedCard(
      onClick = onClick,
      shape = RoundedCornerShape(16.dp),
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.listing_detail_lender_card),
  ) {
    Row(
        modifier = Modifier.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      ProfileAvatar(
          photo = owner?.photoUrl.orEmpty(),
          name = name,
          size = 44.dp,
          initialStyle = MaterialTheme.typography.titleMedium,
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = name.ifBlank { stringResource(R.string.profile_name_placeholder) },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(C.Tag.listing_detail_lender_name),
        )
        // Without a profile the rating is unknown: "No reviews yet" would be a claim we cannot
        // make.
        if (owner != null) {
          RatingLine(
              averageRating = owner.averageRating,
              reviewCount = owner.reviewCount,
              modifier = Modifier.testTag(C.Tag.listing_detail_lender_rating),
          )
        }
      }
      Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
  }
}

/**
 * Suggested deposit, availability window (with its year only when it is not [today]'s), and a note
 * that the deposit is agreed in chat.
 */
@Composable
private fun InfoCard(listing: Listing, today: LocalDate) {
  val locale = LocalConfiguration.current.locales[0]
  val (from, to) = formatRangeEnds(listing.availableFrom, listing.availableTo, locale, today)
  OutlinedCard(modifier = Modifier.fillMaxWidth()) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      InfoRow(
          label = stringResource(R.string.listing_detail_suggested_deposit),
          value = stringResource(R.string.listing_card_price, listing.itemValue),
          valueTag = C.Tag.listing_detail_deposit,
      )
      InfoRow(
          label = stringResource(R.string.listing_detail_available),
          value = stringResource(R.string.listing_detail_date_range, from, to),
          valueTag = C.Tag.listing_detail_availability,
      )
      Text(
          text = stringResource(R.string.listing_detail_deposit_note),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.listing_detail_deposit_note),
      )
    }
  }
}

@Composable
private fun InfoRow(label: String, value: String, valueTag: String) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
    )
    Text(
        text = value,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(valueTag),
    )
  }
}

/**
 * The pickup area, with a caption chip saying the exact address comes after acceptance. It shows a
 * small map centered on [point] if [showMap] is true; without a [point] (the address is not
 * geocoded yet, or its geocoding failed) or when [showMap] is false (offline, since the map tiles
 * need a connection), it shows a placeholder with the [area] name instead. The caption sits at the
 * top: the Maps SDK draws the Google logo at the bottom-left, and its terms forbid covering it.
 */
@Composable
private fun PickupArea(area: String, point: MapPoint?, showMap: Boolean) {
  Box(
      modifier =
          Modifier.fillMaxWidth()
              .height(PICKUP_AREA_HEIGHT)
              .clip(MaterialTheme.shapes.large)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .testTag(C.Tag.listing_detail_pickup_area)
  ) {
    PickupMap(area = area, point = point, showMap = showMap)
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
    ) {
      Text(
          text = stringResource(R.string.listing_detail_pickup_caption),
          style = MaterialTheme.typography.labelSmall,
          modifier =
              Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                  .testTag(C.Tag.listing_detail_pickup_caption),
      )
    }
  }
}

/**
 * The pinned bottom bar with one wide button ("Request dates", or "Edit" on the own listing, then
 * without its [icon]), [leading] before it when there is one ("Delete" and "Unpublish"), and each
 * of [notes] (a text and its test tag) above them, such as why "Delete" is disabled. While
 * [needsConnection] (the phone is offline), a line under the button says that requesting needs a
 * connection.
 */
@Composable
private fun ActionBar(
    label: String,
    icon: ImageVector?,
    tag: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    needsConnection: Boolean = false,
    notes: List<Pair<String, String>> = emptyList(),
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
  Surface(color = MaterialTheme.colorScheme.surface) {
    Column {
      HorizontalDivider()
      Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        notes.forEach { (text, noteTag) ->
          Text(
              text = text,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag(noteTag),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          leading?.invoke(this)
          Button(
              onClick = onClick,
              enabled = enabled,
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier.weight(1f).height(48.dp).testTag(tag),
          ) {
            if (icon != null) {
              Icon(
                  icon,
                  contentDescription = null,
                  modifier = Modifier.size(ButtonDefaults.IconSize),
              )
              Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            }
            Text(label, maxLines = 1)
          }
        }
        if (needsConnection) {
          Text(
              text = stringResource(R.string.listing_detail_request_needs_connection),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier =
                  Modifier.fillMaxWidth().testTag(C.Tag.listing_detail_request_needs_connection),
          )
        }
      }
    }
  }
}

/** "Delete" on the own listing, outlined in red, as wide as each button next to it. */
@Composable
private fun RowScope.DeleteButton(enabled: Boolean, onClick: () -> Unit) {
  val red = MaterialTheme.colorScheme.error
  OutlinedButton(
      onClick = onClick,
      enabled = enabled,
      shape = MaterialTheme.shapes.medium,
      border = BorderStroke(1.dp, if (enabled) red else red.copy(alpha = 0.38f)),
      colors = ButtonDefaults.outlinedButtonColors(contentColor = red),
      contentPadding = PaddingValues(horizontal = 8.dp),
      modifier = Modifier.weight(1f).height(48.dp).testTag(C.Tag.listing_detail_delete_button),
  ) {
    Text(stringResource(R.string.listing_detail_delete), maxLines = 1)
  }
}

/**
 * The lines above the own listing's buttons, each with its test tag: that it is a draft, that its
 * status could not be changed or is not confirmed yet, and why "Delete" is disabled. None for
 * someone else's listing.
 */
@Composable
private fun ownListingNotes(uiState: ListingDetailUiState): List<Pair<String, String>> {
  if (!uiState.isOwnListing) return emptyList()
  return listOfNotNull(
      (stringResource(R.string.listing_detail_draft) to C.Tag.listing_detail_draft_note).takeIf {
        uiState.listing?.status == ListingStatus.DRAFT
      },
      (stringResource(R.string.listing_detail_status_error) to C.Tag.listing_detail_status_error)
          .takeIf { uiState.statusChangeFailed },
      (stringResource(R.string.listing_detail_status_may_apply_later) to
              C.Tag.listing_detail_status_error)
          .takeIf { uiState.statusMayApplyLater },
      (stringResource(R.string.listing_detail_delete_blocked) to
              C.Tag.listing_detail_delete_blocked)
          .takeIf { uiState.hasRentalInProgress },
  )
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
