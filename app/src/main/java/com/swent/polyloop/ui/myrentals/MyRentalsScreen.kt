// Made with Claude.

package com.swent.polyloop.ui.myrentals

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.myrentals.components.OfferRequestCard
import com.swent.polyloop.ui.myrentals.components.RentalCard
import com.swent.polyloop.ui.myrentals.components.RequestCard
import com.swent.polyloop.ui.myrentals.components.personLine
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
