// Made with Claude.

package com.swent.polyloop.ui.myrentals

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.DepositOffer
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ListingPhoto
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.badgeColors
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.components.lastAnswerDay
import com.swent.polyloop.ui.listingdetail.formatRangeEnds
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.LocalDate
import java.time.ZoneId

/**
 * The My rentals screen, showing what the signed-in user borrows and lends (Figma frames 10, 11).
 * [onReviewRequest] receives the rental id of a request whose "Review request" button is tapped.
 * [onRentalClick] receives the one of any other tapped card: a Borrowing request or a CURRENT card.
 * [onOpenChat] receives the one of a request with an offer, whose button opens its chat.
 */
@Composable
fun MyRentalsScreen(
    viewModel: MyRentalsViewModel,
    onRentalClick: (String) -> Unit = {},
    onReviewRequest: (String) -> Unit = {},
    onOpenChat: (String) -> Unit = {},
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onScreenResumed() }
  MyRentalsContent(
      uiState = uiState,
      onTabSelected = viewModel::selectTab,
      onRentalClick = onRentalClick,
      onRetry = viewModel::retry,
      onReviewRequest = onReviewRequest,
      onOpenChat = onOpenChat,
  )
}

/**
 * Stateless My rentals content: the title and the Borrowing / Lending tabs, then a loading
 * indicator, an error with a Retry button, the empty state of the tab or its rows, depending on
 * [uiState]. Both tabs show their rows in two sections, REQUESTS and CURRENT, each only when it has
 * rows. [zone] turns the close date into a day; tests pass a fixed one. While [uiState] says the
 * phone is offline, the offline banner shows at the top.
 */
@Composable
fun MyRentalsContent(
    uiState: MyRentalsUiState,
    onTabSelected: (RentalsTab) -> Unit,
    onRentalClick: (String) -> Unit,
    onRetry: () -> Unit,
    onReviewRequest: (String) -> Unit = {},
    today: LocalDate = LocalToday.current,
    zone: ZoneId = ZoneId.systemDefault(),
    onOpenChat: (String) -> Unit = {},
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.my_rentals_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    Text(
        text = stringResource(R.string.my_rentals_title),
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp).testTag(C.Tag.my_rentals_title),
    )
    PrimaryTabRow(selectedTabIndex = uiState.selectedTab.ordinal) {
      RentalsTab.entries.forEach { tab ->
        Tab(
            selected = tab == uiState.selectedTab,
            onClick = { onTabSelected(tab) },
            text = { Text(stringResource(tab.labelRes)) },
            modifier = Modifier.testTag(tab.testTag),
        )
      }
    }
    when {
      uiState.isLoading && uiState.selectedRows.isEmpty() ->
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.testTag(C.Tag.my_rentals_loading))
          }
      uiState.errorMsg != null && uiState.selectedRows.isEmpty() ->
          MyRentalsError(
              errorMsg = uiState.errorMsg,
              onRetry = onRetry,
              modifier = Modifier.fillMaxSize(),
          )
      uiState.selectedRows.isEmpty() ->
          Box(
              modifier = Modifier.fillMaxSize().padding(16.dp),
              contentAlignment = Alignment.Center,
          ) {
            Text(
                text = stringResource(uiState.selectedTab.emptyRes),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(C.Tag.my_rentals_empty),
            )
          }
      else -> {
        // The last rows stay visible while reloading and under the error, e.g. offline
        // (docs/SCREENS.md)
        if (uiState.isLoading) {
          LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth().testTag(C.Tag.my_rentals_loading)
          )
        }
        uiState.errorMsg?.let {
          MyRentalsError(errorMsg = it, onRetry = onRetry, modifier = Modifier.fillMaxWidth())
        }
        val tab = uiState.selectedTab
        val isBorrowing = tab == RentalsTab.BORROWING
        val requests = if (isBorrowing) uiState.borrowingRequests else uiState.lendingRequests
        val current = if (isBorrowing) uiState.borrowingCurrent else uiState.lendingCurrent
        LazyColumn(
            modifier = Modifier.fillMaxWidth().testTag(C.Tag.my_rentals_list),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (requests.isNotEmpty()) {
            item(key = C.Tag.my_rentals_section_requests) {
              SectionHeader(
                  R.string.my_rentals_section_requests,
                  C.Tag.my_rentals_section_requests,
              )
            }
            items(requests, key = { it.rentalId }) { row ->
              // Only the request card differs: the lender has a request to answer, while the
              // borrower can only wait, so a plain card is enough. On Borrowing, a request opens
              // Rental detail like a CURRENT card, with or without an offer; that screen links to
              // the chat and lets the borrower cancel the request. On Lending, only the card's
              // button reacts.
              if (row.offer != null) {
                OfferRequestCard(
                    row = row,
                    offer = row.offer,
                    personLine = row.personLine(tab),
                    today = today,
                    onOpenChat = { onOpenChat(row.rentalId) },
                    onClick = if (isBorrowing) ({ onRentalClick(row.rentalId) }) else null,
                )
              } else if (isBorrowing) {
                RentalCard(
                    row = row,
                    personLine = row.personLine(tab),
                    today = today,
                    zone = zone,
                    onClick = { onRentalClick(row.rentalId) },
                )
              } else {
                RequestCard(
                    row = row,
                    today = today,
                    onReviewRequest = { onReviewRequest(row.rentalId) },
                )
              }
            }
          }
          if (current.isNotEmpty()) {
            item(key = C.Tag.my_rentals_section_current) {
              SectionHeader(R.string.my_rentals_section_current, C.Tag.my_rentals_section_current)
            }
            items(current, key = { it.rentalId }) { row ->
              RentalCard(
                  row = row,
                  personLine = row.personLine(tab),
                  today = today,
                  zone = zone,
                  onClick = { onRentalClick(row.rentalId) },
              )
            }
          }
        }
      }
    }
  }
}

/** The title of a section of My rentals, e.g. "REQUESTS". */
@Composable
private fun SectionHeader(@StringRes textRes: Int, testTag: String) {
  Text(
      text = stringResource(textRes),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag(testTag),
  )
}

/**
 * A pending request on one of the user's listings (Figma frame 10): the listing photo, the title
 * and a "New request" badge, the borrower and the dates, the reserved price, and a "Review request"
 * button calling [onReviewRequest]. Only the button reacts: the card itself is not clickable.
 */
@Composable
private fun RequestCard(row: RentalRow, today: LocalDate, onReviewRequest: () -> Unit) {
  val (from, to) = formatRangeEnds(row.startDate, row.returnDate, today = today)
  OutlinedCard(
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.my_rentals_request_ + row.rentalId),
  ) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      RentalCardTop(
          row = row,
          isNewRequest = true,
          personLine =
              stringResource(
                  R.string.my_rentals_person_and_dates,
                  row.personOrPlaceholder(),
                  stringResource(R.string.my_rentals_date_range, from, to),
              ),
      )
      Text(
          text = stringResource(R.string.my_rentals_reserved, row.totalPrice),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.my_rentals_row_reserved),
      )
      Button(
          onClick = onReviewRequest,
          modifier = Modifier.fillMaxWidth().testTag(C.Tag.my_rentals_review_request_button),
      ) {
        Text(stringResource(R.string.my_rentals_review_request))
      }
    }
  }
}

/**
 * A pending request with a deposit offer waiting for an answer (Figma frames 10.10 and 11.10): the
 * listing photo, the title and where the offer stands, the other person and the dates, the offer,
 * and a button calling [onOpenChat], where it is answered. Tapping the card calls [onClick]; when
 * it is null, as on Lending, only the button reacts.
 */
@Composable
private fun OfferRequestCard(
    row: RentalRow,
    offer: DepositOffer,
    personLine: String,
    today: LocalDate,
    onOpenChat: () -> Unit,
    onClick: (() -> Unit)?,
) {
  val locale = LocalConfiguration.current.locales[0]
  val (from, to) = formatRangeEnds(row.startDate, row.returnDate, today = today)
  val answerBy = formatDay(lastAnswerDay(offer.expiresAt, ZoneId.systemDefault()), locale = locale)
  val badge =
      when {
        row.isOfferExpired -> R.string.offer_expired
        row.isOfferMine && offer.isCounter -> R.string.my_rentals_badge_counter_sent
        row.isOfferMine -> R.string.my_rentals_badge_offer_sent
        offer.isCounter -> R.string.my_rentals_badge_counter_received
        else -> R.string.my_rentals_badge_offer_received
      }
  val line =
      when {
        row.isOfferExpired -> stringResource(R.string.my_rentals_offer_expired_line, offer.amount)
        offer.isCounter -> stringResource(R.string.my_rentals_counter_line, offer.amount, answerBy)
        row.isOfferMine ->
            stringResource(R.string.my_rentals_offer_sent_line, row.totalPrice, offer.amount)
        else -> stringResource(R.string.my_rentals_offer_received_line, offer.amount, answerBy)
      }
  val modifier = Modifier.fillMaxWidth().testTag(C.Tag.my_rentals_request_ + row.rentalId)
  val content: @Composable ColumnScope.() -> Unit = {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      RentalCardTop(
          row = row,
          isNewRequest = false,
          personLine =
              stringResource(
                  R.string.my_rentals_person_and_dates,
                  personLine,
                  stringResource(R.string.my_rentals_date_range, from, to),
              ),
          offerBadge = badge,
      )
      Text(
          text = line,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.my_rentals_row_offer),
      )
      OutlinedButton(
          onClick = onOpenChat,
          modifier = Modifier.fillMaxWidth().testTag(C.Tag.my_rentals_open_chat_button),
      ) {
        Text(
            stringResource(
                if (row.isOfferMine) R.string.my_rentals_open_chat
                else R.string.my_rentals_answer_in_chat
            )
        )
      }
    }
  }
  if (onClick != null) {
    OutlinedCard(onClick = onClick, modifier = modifier, content = content)
  } else {
    OutlinedCard(modifier = modifier, content = content)
  }
}

/**
 * A rental on either tab (Figma frames 10, 11), for every row but the lender's requests: the
 * listing photo, the title and the status badge, [personLine], and a line saying what comes next
 * (see [currentLine]). Tapping it calls [onClick].
 */
@Composable
private fun RentalCard(
    row: RentalRow,
    personLine: String,
    today: LocalDate,
    zone: ZoneId,
    onClick: () -> Unit,
) {
  OutlinedCard(
      onClick = onClick,
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.my_rentals_row_ + row.rentalId),
  ) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      RentalCardTop(row = row, isNewRequest = false, personLine = personLine)
      row.currentLine(today, zone)?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(C.Tag.my_rentals_row_line),
        )
      }
    }
  }
}

/**
 * The top of a card: the listing photo (a grey box when there is none), the title with the status
 * badge ("New request" with [isNewRequest]), and [personLine] under them.
 */
@Composable
private fun RentalCardTop(
    row: RentalRow,
    isNewRequest: Boolean,
    personLine: String,
    @StringRes offerBadge: Int? = null,
) {
  Row {
    ListingPhoto(
        url = row.listingPhotoUrl.ifBlank { null },
        contentDescription = null,
        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
    )
    Column(
        modifier = Modifier.weight(1f).padding(start = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row {
        Text(
            text = row.itemTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag(C.Tag.my_rentals_row_title),
        )
        StatusBadge(row.status, isNewRequest = isNewRequest, offerBadge = offerBadge)
      }
      Text(
          text = personLine,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.my_rentals_row_person),
      )
    }
  }
}

/** The other person's name, or the placeholder when it is missing. */
@Composable
private fun RentalRow.personOrPlaceholder(): String = otherPersonName.ifBlank {
  stringResource(R.string.my_rentals_unknown_person)
}

/**
 * The person line of a [RentalCard]. On Lending the card is about the borrower, so the name stands
 * alone; on Borrowing the item comes from someone, so it reads "from Loca".
 */
@Composable
private fun RentalRow.personLine(tab: RentalsTab): String =
    when (tab) {
      RentalsTab.BORROWING -> stringResource(R.string.my_rentals_from, personOrPlaceholder())
      RentalsTab.LENDING -> personOrPlaceholder()
    }

/**
 * What comes next for a rental, on both tabs: the dates while requested, "Pickup 22 Oct · area"
 * once accepted, "Return by 9 Oct · area" while active or overdue, the drop-off area alone while
 * disputed or lost, "Closed 2 Oct" once closed (the close date in [zone], or the last day for
 * rentals closed before it was stored), and null when returned, declined or cancelled. The area
 * part is left out when the area is blank, and the line is null when nothing is left.
 */
@Composable
private fun RentalRow.currentLine(today: LocalDate, zone: ZoneId): String? {
  val date =
      when (status) {
        RentalStatus.REQUESTED -> {
          val (from, to) = formatRangeEnds(startDate, returnDate, today = today)
          stringResource(R.string.my_rentals_date_range, from, to)
        }
        RentalStatus.ACCEPTED ->
            stringResource(
                R.string.my_rentals_pickup_on,
                formatDay(startDate, withYear = startDate.year != today.year),
            )
        RentalStatus.ACTIVE,
        RentalStatus.OVERDUE ->
            stringResource(
                R.string.my_rentals_return_by,
                formatDay(returnDate, withYear = returnDate.year != today.year),
            )
        // Rentals closed before closedAt was stored have none, so their last day stands in for it.
        RentalStatus.CLOSED -> {
          val closedDay = closedAt?.atZone(zone)?.toLocalDate() ?: returnDate
          stringResource(
              R.string.my_rentals_closed_on,
              formatDay(closedDay, withYear = closedDay.year != today.year),
          )
        }
        else -> null
      }
  // location is the pickup area while accepted and the drop-off area once picked up.
  val area = location.takeIf { status in STATUSES_WITH_AREA && it.isNotBlank() }
  return when {
    date != null && area != null -> stringResource(R.string.my_rentals_date_and_area, date, area)
    else -> date ?: area
  }
}

/** Statuses whose [RentalCard] names the area where the item is handed over. */
private val STATUSES_WITH_AREA =
    setOf(
        RentalStatus.ACCEPTED,
        RentalStatus.ACTIVE,
        RentalStatus.OVERDUE,
        RentalStatus.DISPUTED,
        RentalStatus.LOST,
    )

/**
 * The status of a rental as a small coloured label, "New request" with [isNewRequest], or where its
 * offer stands with [offerBadge].
 */
@Composable
private fun StatusBadge(
    status: RentalStatus,
    isNewRequest: Boolean = false,
    @StringRes offerBadge: Int? = null,
) {
  val colors = MaterialTheme.colorScheme
  val (container, content) =
      if (isNewRequest || offerBadge != null) colors.primaryContainer to colors.onPrimaryContainer
      else status.badgeColors()
  Surface(
      shape = CircleShape,
      color = container,
      contentColor = content,
      modifier = Modifier.padding(start = 8.dp),
  ) {
    Text(
        text =
            stringResource(
                offerBadge
                    ?: if (isNewRequest) R.string.my_rentals_badge_new_request else status.labelRes
            ),
        style = MaterialTheme.typography.labelMedium,
        modifier =
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag(C.Tag.my_rentals_row_status),
    )
  }
}

/**
 * The load error ([errorMsg], or a generic text if it is blank) and a Retry button: on the whole
 * screen when there are no rows, above them otherwise.
 */
@Composable
private fun MyRentalsError(errorMsg: String, onRetry: () -> Unit, modifier: Modifier) {
  Column(
      modifier = modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = errorMsg.ifBlank { stringResource(R.string.my_rentals_error_fallback) },
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.my_rentals_error),
    )
    Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.my_rentals_retry_button)) {
      Text(stringResource(R.string.my_rentals_retry))
    }
  }
}

@get:StringRes
private val RentalsTab.labelRes: Int
  get() =
      when (this) {
        RentalsTab.BORROWING -> R.string.my_rentals_tab_borrowing
        RentalsTab.LENDING -> R.string.my_rentals_tab_lending
      }

@get:StringRes
private val RentalsTab.emptyRes: Int
  get() =
      when (this) {
        RentalsTab.BORROWING -> R.string.my_rentals_empty_borrowing
        RentalsTab.LENDING -> R.string.my_rentals_empty_lending
      }

private val RentalsTab.testTag: String
  get() =
      when (this) {
        RentalsTab.BORROWING -> C.Tag.my_rentals_tab_borrowing
        RentalsTab.LENDING -> C.Tag.my_rentals_tab_lending
      }

@get:StringRes
internal val RentalStatus.labelRes: Int
  get() =
      when (this) {
        RentalStatus.REQUESTED -> R.string.rental_status_requested
        RentalStatus.ACCEPTED -> R.string.rental_status_accepted
        RentalStatus.ACTIVE -> R.string.rental_status_active
        RentalStatus.RETURNED -> R.string.rental_status_returned
        RentalStatus.CLOSED -> R.string.rental_status_closed
        RentalStatus.DECLINED -> R.string.rental_status_declined
        RentalStatus.CANCELLED -> R.string.rental_status_cancelled
        RentalStatus.OVERDUE -> R.string.rental_status_overdue
        RentalStatus.LOST -> R.string.rental_status_lost
        RentalStatus.DISPUTED -> R.string.rental_status_disputed
      }

@Preview(showBackground = true)
@Composable
private fun MyRentalsContentPreview() {
  val row =
      RentalRow(
          rentalId = "1",
          itemTitle = "2-person camping tent",
          otherPersonName = "Loca",
          startDate = LocalDate.of(2026, 10, 20),
          returnDate = LocalDate.of(2026, 10, 22),
          location = "Renens",
          status = RentalStatus.REQUESTED,
      )
  PolyLoopTheme {
    MyRentalsContent(
        uiState = MyRentalsUiState(borrowingRequests = listOf(row), isLoading = false),
        onTabSelected = {},
        onRentalClick = {},
        onRetry = {},
    )
  }
}
