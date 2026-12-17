// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.navigation.PolyLoopTopBar
import com.swent.polyloop.ui.rentaldetail.components.AcceptedRental
import com.swent.polyloop.ui.rentaldetail.components.CancelRow
import com.swent.polyloop.ui.rentaldetail.components.ClosedRental
import com.swent.polyloop.ui.rentaldetail.components.ConfirmSheet
import com.swent.polyloop.ui.rentaldetail.components.DateStyle
import com.swent.polyloop.ui.rentaldetail.components.DetailsCard
import com.swent.polyloop.ui.rentaldetail.components.DisputedRental
import com.swent.polyloop.ui.rentaldetail.components.EndedRental
import com.swent.polyloop.ui.rentaldetail.components.InUseRental
import com.swent.polyloop.ui.rentaldetail.components.LostRental
import com.swent.polyloop.ui.rentaldetail.components.PersonCard
import com.swent.polyloop.ui.rentaldetail.components.RentalDetailActions
import com.swent.polyloop.ui.rentaldetail.components.RequestedRental
import com.swent.polyloop.ui.rentaldetail.components.ReturnedRental
import com.swent.polyloop.ui.rentaldetail.components.StatusCard
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The Rental detail screen, showing the rental loaded by [viewModel]. [onChatClick] opens the
 * rental's chat, [onPersonClick] the other person's profile, [onStartPickupClick] the pickup
 * (Handover) of an accepted rental, [onStartReturnClick] the return (Handover) of an active or
 * overdue one, [onViewDisputeClick] the dispute of a disputed one, [onCheckItemClick] the lender's
 * return check (Handover) of a returned one, and [onReviewRequestClick] Review request, for the
 * lender of a request with no offer. Confirming a cancel calls [RentalDetailViewModel.cancel], and
 * the review prompt of a closed or lost rental calls the ViewModel too. The app's top bar is drawn
 * by the navigation scaffold, not here.
 */
@Composable
fun RentalDetailScreen(
    viewModel: RentalDetailViewModel,
    onChatClick: () -> Unit,
    onPersonClick: (uid: String) -> Unit,
    onStartPickupClick: () -> Unit,
    onStartReturnClick: () -> Unit,
    onViewDisputeClick: () -> Unit,
    onCheckItemClick: () -> Unit,
    onReviewRequestClick: () -> Unit = {},
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  // Reads the server's day again each time the screen comes back (e.g. from Handover), so a screen
  // kept in memory across days does not open Start Pickup or Start Return from an old day.
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onScreenResumed() }
  // Split from the stateless content below so that tests and previews can set the state directly,
  // without a ViewModel and its repositories.
  RentalDetailContent(
      uiState = uiState,
      onRetry = viewModel::retry,
      onChatClick = onChatClick,
      onPersonClick = onPersonClick,
      onStartPickupClick = onStartPickupClick,
      onStartReturnClick = onStartReturnClick,
      onViewDisputeClick = onViewDisputeClick,
      onCheckItemClick = onCheckItemClick,
      onCancelClick = viewModel::cancel,
      onAcceptEarlyReturnClick = viewModel::acceptEarlyReturn,
      onReviewRequestClick = onReviewRequestClick,
      onReviewStarClick = viewModel::selectReviewStars,
      onSubmitReview = viewModel::submitReview,
      onReviewLater = viewModel::closeReviewPrompt,
      onRateClick = viewModel::openReviewPrompt,
  )
}

/**
 * Stateless Rental detail content: a loading indicator, an error with a Retry button, a not-found
 * message, or the rental, depending on [uiState]. Each status has its own content in components/,
 * picked by the one `when` below: what its status card, details, meeting point, cancel row and
 * bottom button show. A cancel row's button opens a confirm sheet, whose "Yes" calls
 * [onCancelClick]; the lender's "Accept early return" opens the same sheet, whose "Yes" calls
 * [onAcceptEarlyReturnClick]. A closed or lost rental the user has not rated yet shows the review
 * prompt ([ReviewPromptDialog]): a star calls [onReviewStarClick], "Submit" [onSubmitReview] and
 * "Later" [onReviewLater]; once closed, "Rate [name]" in the status card calls [onRateClick].
 *
 * [today] and [zone] decide how dates are written (whether the year is shown, and the day of a
 * cancel, return or close date), and [locale] the language of month and weekday names; tests pass
 * fixed values so their expected texts do not depend on when and where they run. [today] is the
 * phone's date, so it is only used to write dates: Start Pickup, Start Return, the cancel window
 * and the late day go by [RentalDetailUiState.serverToday]. While [uiState] says the phone is
 * offline, the offline banner shows at the top.
 */
@Composable
fun RentalDetailContent(
    uiState: RentalDetailUiState,
    onRetry: () -> Unit,
    onChatClick: () -> Unit,
    onPersonClick: (uid: String) -> Unit,
    onStartPickupClick: () -> Unit,
    onStartReturnClick: () -> Unit,
    onViewDisputeClick: () -> Unit,
    onCheckItemClick: () -> Unit,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
    onReviewRequestClick: () -> Unit = {},
    onReviewStarClick: (stars: Int) -> Unit = {},
    onSubmitReview: () -> Unit = {},
    onReviewLater: () -> Unit = {},
    onRateClick: () -> Unit = {},
    onAcceptEarlyReturnClick: () -> Unit = {},
    today: LocalDate = LocalToday.current,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = LocalConfiguration.current.locales[0],
) {
  // Kept here rather than in the ViewModel: a sheet is only a question, and nothing happens until
  // "Yes". Saveable, so it stays open across a rotation.
  var isCancelSheetOpen by rememberSaveable { mutableStateOf(false) }
  var isEarlyReturnSheetOpen by rememberSaveable { mutableStateOf(false) }
  // The question no longer applies once cancelling is not possible (e.g. offline, or the pickup
  // day of an accepted rental came), so the sheet closes and does not come back by itself.
  LaunchedEffect(uiState.canCancel) { if (!uiState.canCancel) isCancelSheetOpen = false }
  // Likewise for the early return (e.g. offline, or its last day came).
  LaunchedEffect(uiState.canAcceptEarlyReturn) {
    if (!uiState.canAcceptEarlyReturn) isEarlyReturnSheetOpen = false
  }
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.rental_detail_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    // Loading first, as nothing else in the state is meaningful yet; then an error or a missing
    // rental, which leave no rental to show.
    when {
      uiState.isLoading ->
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.testTag(C.Tag.rental_detail_loading))
          }
      uiState.errorMsg != null -> RentalDetailError(errorMsg = uiState.errorMsg, onRetry = onRetry)
      uiState.notFound -> RentalNotFound()
      else -> {
        val actions =
            RentalDetailActions(
                onChatClick = onChatClick,
                onPersonClick = onPersonClick,
                onStartPickupClick = onStartPickupClick,
                onStartReturnClick = onStartReturnClick,
                onViewDisputeClick = onViewDisputeClick,
                onCheckItemClick = onCheckItemClick,
                onReviewRequestClick = onReviewRequestClick,
                onRateClick = onRateClick,
                onCancelRowClick = { isCancelSheetOpen = true },
                onAcceptEarlyReturnClick = { isEarlyReturnSheetOpen = true },
            )
        val dates = DateStyle(today = today, zone = zone, locale = locale)
        val fill = Modifier.weight(1f)
        // The one place that picks what a status shows: each status's content is in
        // components/RentalBeforePickup.kt or components/RentalAfterPickup.kt.
        when (uiState.status) {
          null,
          RentalStatus.REQUESTED -> RequestedRental(uiState, actions, dates, fill)
          RentalStatus.ACCEPTED -> AcceptedRental(uiState, actions, dates, fill)
          RentalStatus.ACTIVE,
          RentalStatus.OVERDUE -> InUseRental(uiState, actions, dates, fill)
          RentalStatus.RETURNED -> ReturnedRental(uiState, actions, dates, fill)
          RentalStatus.DISPUTED -> DisputedRental(uiState, actions, dates, fill)
          RentalStatus.CANCELLED,
          RentalStatus.DECLINED -> EndedRental(uiState, actions, dates, fill)
          RentalStatus.CLOSED -> ClosedRental(uiState, actions, dates, fill)
          RentalStatus.LOST -> LostRental(uiState, actions, dates, fill)
        }
        if (isCancelSheetOpen && uiState.canCancel) {
          ConfirmSheet(
              title = stringResource(R.string.rental_detail_cancel_confirm_title),
              tag = C.Tag.rental_detail_cancel_sheet,
              onYes = {
                isCancelSheetOpen = false
                onCancelClick()
              },
              onDismiss = { isCancelSheetOpen = false },
          )
        }
        if (isEarlyReturnSheetOpen && uiState.canAcceptEarlyReturn) {
          ConfirmSheet(
              title = stringResource(R.string.rental_detail_early_return_confirm_title),
              tag = C.Tag.rental_detail_early_return_sheet,
              onYes = {
                isEarlyReturnSheetOpen = false
                onAcceptEarlyReturnClick()
              },
              onDismiss = { isEarlyReturnSheetOpen = false },
          )
        }
        val reviewPrompt = uiState.reviewPrompt
        if (reviewPrompt?.isOpen == true) {
          ReviewPromptDialog(
              prompt = reviewPrompt,
              isLender = uiState.isLender,
              name = uiState.otherPerson?.name.orEmpty(),
              itemTitle = uiState.itemTitle,
              isLost = uiState.status == RentalStatus.LOST,
              canSubmit = uiState.canSubmitReview,
              onStarClick = onReviewStarClick,
              onSubmit = onSubmitReview,
              onLater = onReviewLater,
          )
        }
      }
    }
  }
}

/**
 * The page every rental status shares, top to bottom: the title, the [stageStrip] (none for a
 * rental that never started), the status card ([headline], [body], then [statusExtra]), the details
 * card (the dates, a "Return" or "Return by" row when [returnLabel] is given, the price written
 * with [priceText], then [depositRows]), the other person, the [place] where the item is handed
 * over, and the cancel row when [showCancelRow]. The [actionBar] stays at the bottom, outside the
 * scrolling part. Each status fills these in, in components/RentalBeforePickup.kt and
 * components/RentalAfterPickup.kt.
 */
@Composable
internal fun RentalDetailLayout(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    headline: String?,
    body: String?,
    @StringRes priceText: Int,
    modifier: Modifier = Modifier,
    stageStrip: (@Composable () -> Unit)? = null,
    statusExtra: @Composable () -> Unit = {},
    @StringRes returnLabel: Int? = null,
    depositRows: @Composable () -> Unit = {},
    place: @Composable () -> Unit = {},
    showCancelRow: Boolean = false,
    actionBar: @Composable () -> Unit = {},
) {
  Column(modifier = modifier) {
    Column(
        modifier =
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      RentalTitle(title = uiState.itemTitle)
      stageStrip?.invoke()
      StatusCard(
          uiState = uiState,
          headline = headline,
          body = body,
          extra = statusExtra,
          onRateClick = actions.onRateClick,
      )
      DetailsCard(
          uiState = uiState,
          dates = dates,
          returnLabel = returnLabel,
          priceText = priceText,
          depositRows = depositRows,
      )
      uiState.otherPerson?.let { person ->
        PersonCard(
            person = person,
            onClick = { actions.onPersonClick(person.uid) },
            onChatClick = actions.onChatClick,
        )
      }
      place()
      if (showCancelRow) {
        CancelRow(
            status = uiState.status,
            cancelUntil = uiState.cancelUntil,
            serverToday = uiState.serverToday,
            isReadingServerToday = uiState.isReadingServerToday,
            canCancel = uiState.canCancel,
            cancelError = uiState.cancelError,
            onClick = actions.onCancelRowClick,
            today = dates.today,
            locale = dates.locale,
        )
      }
    }
    // Outside the scrolling column, so the main action stays at the bottom of the screen.
    actionBar()
  }
}

@Composable
private fun RentalTitle(title: String) {
  Text(
      text = title,
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.testTag(C.Tag.rental_detail_title),
  )
}

/** The load error ([errorMsg], or a generic text if it is blank) and a Retry button. */
@Composable
internal fun RentalDetailError(errorMsg: String, onRetry: () -> Unit) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = errorMsg.ifBlank { stringResource(R.string.rental_detail_error_fallback) },
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.rental_detail_error),
    )
    Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.rental_detail_retry_button)) {
      Text(stringResource(R.string.rental_detail_retry))
    }
  }
}

@Composable
internal fun RentalNotFound() {
  Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
    Text(
        text = stringResource(R.string.rental_detail_not_found),
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.rental_detail_not_found),
    )
  }
}

/** One preview per status component, from the same rental. */
private class StatusPreviews : PreviewParameterProvider<RentalStatus> {
  override val values =
      sequenceOf(
          RentalStatus.REQUESTED,
          RentalStatus.ACCEPTED,
          RentalStatus.OVERDUE,
          RentalStatus.RETURNED,
          RentalStatus.DISPUTED,
          RentalStatus.CANCELLED,
          RentalStatus.CLOSED,
          RentalStatus.LOST,
      )
}

@Preview(showBackground = true)
@Composable
private fun RentalDetailContentPreview(
    @PreviewParameter(StatusPreviews::class) status: RentalStatus
) {
  PolyLoopTheme {
    Column {
      PolyLoopTopBar(onMenuClick = {}, onProfileClick = {})
      RentalDetailContent(
          uiState =
              RentalDetailUiState(
                  itemTitle = "Ski helmet, size M",
                  status = status,
                  sentAt = Instant.parse("2026-09-28T10:00:00Z"),
                  startDate = LocalDate.of(2026, 10, 1),
                  endDate = LocalDate.of(2026, 10, 8),
                  rentalPrice = 120,
                  suggestedDeposit = 180,
                  deposit = 60,
                  pickupArea = "Ecublens",
                  otherPerson =
                      OtherPerson(uid = "lea", name = "Léa", averageRating = 4.6, reviewCount = 5),
              ),
          onRetry = {},
          onChatClick = {},
          onPersonClick = {},
          onStartPickupClick = {},
          onStartReturnClick = {},
          onViewDisputeClick = {},
          onCheckItemClick = {},
          onCancelClick = {},
          today = LocalDate.of(2026, 10, 10),
      )
    }
  }
}
