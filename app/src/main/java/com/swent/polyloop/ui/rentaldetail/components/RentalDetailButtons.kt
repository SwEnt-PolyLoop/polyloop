// Made with Claude.

package com.swent.polyloop.ui.rentaldetail.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.rentaldetail.RentalDetailUiState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A bottom button that opens on [opensOn] by the server's date ([RentalDetailUiState.serverToday]),
 * shared by Start Pickup and Start Return so both follow the same rule. While that date is being
 * read, it is grey with nothing under it. Before [opensOn], it is grey with [availableOnText]
 * (tagged [availableOnTag]) under it; when the server's date is unknown, with [needsConnectionText]
 * (tagged [needsConnectionTag]). Once open, nothing is under it and a tap calls [onClick]. [extra]
 * comes last, in the same bar, open or not.
 */
@Composable
internal fun ServerDayButton(
    uiState: RentalDetailUiState,
    text: String,
    opensOn: LocalDate,
    availableOnText: String,
    availableOnTag: String,
    needsConnectionText: String,
    needsConnectionTag: String,
    onClick: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
  // From the server's day, never the phone's: the user can change the phone's date to open the
  // pickup or the return early. An unknown server day keeps it closed, as falling back on the
  // phone's date would let airplane mode plus a changed date open it.
  val serverToday = uiState.serverToday
  val isReading = uiState.isReadingServerToday
  val open = !isReading && (serverToday?.let { !it.isBefore(opensOn) } ?: false)
  ActionBarSurface {
    ActionButton(text = text, enabled = open, onClick = onClick)
    // Shown disabled rather than hidden before the day, so the user sees what comes next and from
    // when. Nothing is written while the date is being read: it is not known yet, and asking to
    // connect would be wrong online.
    if (!open && !isReading) {
      val (note, tag) =
          if (serverToday == null) needsConnectionText to needsConnectionTag
          else availableOnText to availableOnTag
      Text(
          text = note,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth().testTag(tag),
      )
    }
    extra()
  }
}

/**
 * The lender's "Accept early return" under a Start Return that is not open yet: a note saying the
 * item can then be given back at once, and the button, enabled when [enabled], calling [onClick].
 * Under it, a generic error when the last answer failed ([error] not null), as for a cancel.
 */
@Composable
internal fun EarlyReturnOffer(enabled: Boolean, error: String?, onClick: () -> Unit) {
  Text(
      text = stringResource(R.string.rental_detail_early_return_note),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_early_return_note),
  )
  OutlinedButton(
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_accept_early_return),
  ) {
    Text(stringResource(R.string.rental_detail_accept_early_return))
  }
  if (error != null) {
    // The generic text, never the raw Firebase message, as in CancelRow.
    Text(
        text = stringResource(R.string.rental_detail_early_return_error),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_early_return_error),
    )
  }
}

/**
 * A bottom bar with one always-enabled button, [text], calling [onClick]: Start Return of an
 * overdue rental, "Check the item", "View Dispute" and "Review request".
 */
@Composable
internal fun ActionBarButton(text: String, onClick: () -> Unit) {
  ActionBarSurface { ActionButton(text = text, enabled = true, onClick = onClick) }
}

@Composable
private fun ActionBarSurface(content: @Composable () -> Unit) {
  Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      content()
    }
  }
}

@Composable
private fun ActionButton(text: String, enabled: Boolean, onClick: () -> Unit) {
  Button(
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_action_button),
  ) {
    Text(text)
  }
}

/**
 * The cancel button, on the right: "Cancel request" on a Requested rental, "Cancel rental" on an
 * Accepted one, enabled only when [canCancel], calling [onClick]. On its left, for an accepted
 * rental only: "You can cancel until" [cancelUntil], written in [locale] ("Wed 30 Sep" in English),
 * with the year when it is not [today]'s, while [serverToday] is known and not after [cancelUntil];
 * "Connect to the internet to check the cancel day." while [serverToday] is unknown and not being
 * read; nothing while it is being read. [today] is the phone's date and only decides the year.
 * Under the row, a generic error when the last cancel failed ([cancelError] not null).
 */
@Composable
internal fun CancelRow(
    status: RentalStatus?,
    cancelUntil: LocalDate?,
    serverToday: LocalDate?,
    isReadingServerToday: Boolean,
    canCancel: Boolean,
    cancelError: String?,
    onClick: () -> Unit,
    today: LocalDate,
    locale: Locale,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      // A request has no deadline, so no date is written for it: one would read as a deadline.
      val lastDay = cancelUntil?.takeIf { status == RentalStatus.ACCEPTED }
      when {
        lastDay != null && serverToday != null && !serverToday.isAfter(lastDay) -> {
          val pattern = if (lastDay.year != today.year) "EEE d MMM yyyy" else "EEE d MMM"
          Text(
              text =
                  stringResource(
                      R.string.rental_detail_cancel_until,
                      lastDay.format(DateTimeFormatter.ofPattern(pattern, locale)),
                  ),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.weight(1f).testTag(C.Tag.rental_detail_cancel_until),
          )
        }
        // Like Start Pickup: nothing while the day is being read, as asking to connect would be
        // wrong online.
        lastDay != null && serverToday == null && !isReadingServerToday ->
            Text(
                text = stringResource(R.string.rental_detail_cancel_needs_connection),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).testTag(C.Tag.rental_detail_cancel_needs_connection),
            )
        // Keeps the button on the right when no text is written.
        else -> Spacer(Modifier.weight(1f))
      }
      TextButton(
          onClick = onClick,
          enabled = canCancel,
          // Through the button's colours rather than on the Text, so the disabled state is grey.
          colors =
              ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
          modifier = Modifier.testTag(C.Tag.rental_detail_cancel_button),
      ) {
        Text(
            text =
                stringResource(
                    if (status == RentalStatus.ACCEPTED) R.string.rental_detail_cancel_rental
                    else R.string.rental_detail_cancel_request
                ),
            fontWeight = FontWeight.Bold,
        )
      }
    }
    if (cancelError != null) {
      // Always the generic text, never cancelError's message: it is a raw Firebase text the user
      // cannot act on. It does not say "Try again" either, as some refusals are final (e.g. an
      // accepted rental whose pickup day has come by the server's clock). #429 sends RENTAL_CHANGED
      // and TOO_LATE in details.reason; the repository should read them and the screen show a
      // matching message, as DisputeRepositoryFirestore does. The app does not read them yet.
      Text(
          text = stringResource(R.string.rental_detail_cancel_error_fallback),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.testTag(C.Tag.rental_detail_cancel_error),
      )
    }
  }
}

/**
 * The confirm sheet of a cancel, over the dimmed screen: "Are you sure you want to cancel this
 * rental?" with "No" and "Yes". [onYes] confirms; "No", a swipe down, Back or a tap on the dimmed
 * screen call [onDismiss].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CancelConfirmSheet(onYes: () -> Unit, onDismiss: () -> Unit) {
  val red = MaterialTheme.colorScheme.primary
  val white = MaterialTheme.colorScheme.onPrimary
  ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      modifier = Modifier.testTag(C.Tag.rental_detail_cancel_sheet),
      containerColor = red,
      contentColor = white,
      dragHandle = null,
      // Keeps the buttons above the navigation bar.
      contentWindowInsets = { WindowInsets.navigationBars },
  ) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
          text = stringResource(R.string.rental_detail_cancel_confirm_title),
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          color = white,
      )
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        OutlinedButton(
            onClick = onDismiss,
            border = BorderStroke(1.dp, white),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = white),
            modifier = Modifier.weight(1f).testTag(C.Tag.rental_detail_cancel_no),
        ) {
          Text(stringResource(R.string.rental_detail_cancel_no), fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = onYes,
            colors = ButtonDefaults.buttonColors(containerColor = white, contentColor = red),
            modifier = Modifier.weight(1f).testTag(C.Tag.rental_detail_cancel_yes),
        ) {
          Text(stringResource(R.string.rental_detail_cancel_yes), fontWeight = FontWeight.Bold)
        }
      }
    }
  }
}
