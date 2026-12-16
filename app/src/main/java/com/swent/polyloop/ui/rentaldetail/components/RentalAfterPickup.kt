// Made with Claude.

package com.swent.polyloop.ui.rentaldetail.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.RETURN_CHECK_HOURS
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.rentaldetail.ClosedBy
import com.swent.polyloop.ui.rentaldetail.OVERDUE_GRACE_DAYS
import com.swent.polyloop.ui.rentaldetail.RentalDetailLayout
import com.swent.polyloop.ui.rentaldetail.RentalDetailUiState
import java.time.Duration

/**
 * A rental in use: active (Figma frame 13.02-active) or overdue (Figma frame 13.03-overdue), the
 * same for both roles. Active, the status card gives the return day; overdue, how many days late it
 * is (from the server's day, hidden while it is unknown), the day it was due and what each late day
 * costs, then the late-day bar ([LateDayProgress]). Both show the "Return by" day, the price as
 * paid, the deposit as held and the return point, under a map of the listing's public drop-off area
 * (its placeholder offline or without a point); overdue adds the late fees so far. "Start Return"
 * opens on the return day by the server's date while active; overdue, the rental is past its last
 * day by definition, so it is always enabled, and so is an active one whose lender accepted an
 * early return; until then, the lender is offered "Accept early return" under it
 * ([EarlyReturnOffer]). Neither can be cancelled.
 */
@Composable
internal fun InUseRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  val isOverdue = uiState.status == RentalStatus.OVERDUE
  val end = uiState.endDate
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      // A late item is still in use.
      stageStrip = { StageStrip(reached = 2) },
      headline =
          if (isOverdue) {
            // From the server's day, like the bar: no count is better than one guessed from the
            // phone.
            uiState.daysLate?.let {
              pluralStringResource(R.plurals.rental_detail_overdue_headline, it, it)
            }
          } else {
            end?.let { stringResource(R.string.rental_detail_active_headline, dates.format(it)) }
                ?: stringResource(
                    offerHeadline(uiState.offer, uiState.isOfferMine, uiState.isOfferExpired)
                )
          },
      body =
          if (isOverdue) {
            end?.let { stringResource(R.string.rental_detail_overdue_body, dates.format(it)) }
          } else if (uiState.earlyReturnAccepted) {
            stringResource(R.string.rental_detail_early_return_accepted_body)
          } else {
            stringResource(R.string.rental_detail_active_body)
          },
      statusExtra = {
        if (isOverdue) {
          LateDayProgress(
              lateDay = uiState.overdueDay,
              endText =
                  stringResource(R.string.rental_detail_overdue_lost_after, OVERDUE_GRACE_DAYS),
              endTag = C.Tag.rental_detail_overdue_lost_after,
          )
        }
      },
      returnLabel = R.string.rental_detail_return_by_label,
      priceText = R.string.rental_detail_price_paid,
      depositRows = {
        HeldDepositRow(uiState)
        if (isOverdue) LateFeesRow(uiState, soFar = true)
      },
      // The item is with the borrower, so only where it goes back matters now: the return address
      // alone, without a second "Drop-off" line. A late item goes back there too.
      place = {
        PickupPoint(
            label = stringResource(R.string.rental_detail_return_point_label),
            labelTag = C.Tag.rental_detail_return_point_label,
            // The item goes back to the listing's drop-off address, so the map shows the drop-off
            // area and point, not the pickup ones.
            area = uiState.dropOffArea,
            point = uiState.dropOffPoint,
            showMap = !uiState.isOffline,
            mapDescription = stringResource(R.string.rental_detail_return_map_description),
            address = uiState.returnAddress,
            addressTag = C.Tag.rental_detail_return_address,
            navigateTag = C.Tag.rental_detail_return_navigate,
            errorTag = C.Tag.rental_detail_return_navigate_error,
        )
      },
      actionBar = {
        if (isOverdue || uiState.earlyReturnAccepted) {
          // Not a ServerDayButton: the return is already open and never waits for the server's
          // day, even while it is unknown or being read. Nor does it need endDate. An accepted
          // early return opens it too, whatever the day, as the server then accepts the scan.
          ActionBarButton(
              text = stringResource(R.string.rental_detail_start_return),
              onClick = actions.onStartReturnClick,
          )
        } else if (end != null) {
          // From endDate, the "Return by" day: the item was picked up on startDate, and the return
          // is due on the rental's last day.
          ServerDayButton(
              uiState = uiState,
              text = stringResource(R.string.rental_detail_start_return),
              opensOn = end,
              availableOnText =
                  stringResource(R.string.rental_detail_return_available_on, dates.format(end)),
              availableOnTag = C.Tag.rental_detail_return_available_on,
              needsConnectionText = stringResource(R.string.rental_detail_return_needs_connection),
              needsConnectionTag = C.Tag.rental_detail_return_needs_connection,
              onClick = actions.onStartReturnClick,
              extra = {
                if (uiState.canOfferEarlyReturn) {
                  EarlyReturnOffer(
                      enabled = uiState.canAcceptEarlyReturn,
                      error = uiState.earlyReturnError,
                      onClick = actions.onAcceptEarlyReturnClick,
                  )
                }
              },
          )
        }
      },
  )
}

/**
 * A returned rental (Figma frames 13.04b-returned-lender and 13.04-returned): the day the item came
 * back, then a line asking the lender to check it against their pickup photos, or telling the
 * borrower it is being checked, each with the time the lender's check ends ([RETURN_CHECK_HOURS]
 * after the return scan; left out when the return time is unknown). The item is back and the
 * deposit still held, so the details show the price as paid, the deposit as held and the late fees,
 * with no "Return" row and no meeting point. Only the lender has a button, "Check the item", which
 * opens their return check on Handover; it is never disabled, offline included, as Handover shows
 * its own offline state.
 */
@Composable
internal fun ReturnedRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      stageStrip = { StageStrip(reached = 3) },
      headline =
          uiState.returnedAt?.let {
            stringResource(R.string.rental_detail_returned_headline, dates.format(it))
          } ?: stringResource(R.string.rental_detail_returned_headline_no_date),
      body =
          uiState.returnedAt?.let {
            // The server closes the rental as fine once the lender's time is up.
            val deadline = dates.formatWithTime(it.plus(Duration.ofHours(RETURN_CHECK_HOURS)))
            stringResource(
                if (uiState.isLender) R.string.rental_detail_returned_body_deadline
                else R.string.rental_detail_returned_body_borrower_deadline,
                deadline,
            )
          }
              ?: stringResource(
                  if (uiState.isLender) R.string.rental_detail_returned_body
                  else R.string.rental_detail_returned_body_borrower
              ),
      priceText = R.string.rental_detail_price_paid,
      depositRows = {
        HeldDepositRow(uiState)
        LateFeesRow(uiState)
      },
      actionBar = {
        if (uiState.isLender) {
          ActionBarButton(
              text = stringResource(R.string.rental_detail_check_item),
              onClick = actions.onCheckItemClick,
          )
        }
      },
  )
}

/**
 * A disputed rental (Figma frame 13.09): damage was flagged and the deposit stays held. Its rows
 * are those of a returned rental, and "View Dispute" is never disabled, so both roles can follow
 * the dispute at every stage.
 */
@Composable
internal fun DisputedRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      stageStrip = { StageStrip(reached = 3) },
      headline = stringResource(R.string.rental_detail_disputed_headline),
      body = stringResource(R.string.rental_detail_disputed_body),
      priceText = R.string.rental_detail_price_paid,
      depositRows = {
        HeldDepositRow(uiState)
        LateFeesRow(uiState)
      },
      actionBar = {
        ActionBarButton(
            text = stringResource(R.string.rental_detail_view_dispute),
            onClick = actions.onViewDisputeClick,
        )
      },
  )
}

/**
 * A closed rental (Figma frame 13.05-closed and its dispute variant), the same for both roles: the
 * close day, then how it closed, the deposit released or the dispute settled (no line while it is
 * not known yet: a guessed "released" would be wrong for one closed by a dispute). The details show
 * the price as paid and the closed deposit rows ([ClosedDepositRows]); nothing is left to do, so it
 * has no meeting point or bottom button.
 */
@Composable
internal fun ClosedRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      stageStrip = { StageStrip(reached = 4) },
      headline =
          uiState.closedAt?.let {
            stringResource(R.string.rental_detail_closed_headline, dates.format(it))
          } ?: stringResource(R.string.rental_detail_closed_headline_no_date),
      body =
          when (uiState.closedBy) {
            ClosedBy.RETURN_OK -> stringResource(R.string.rental_detail_closed_body_released)
            ClosedBy.DISPUTE -> stringResource(R.string.rental_detail_closed_body_settled)
            null -> null
          },
      priceText = R.string.rental_detail_price_paid,
      depositRows = { ClosedDepositRows(uiState) },
  )
}

/**
 * A lost rental (Figma frame 13.08-lost), the same for both roles: its strip ends at "Lost", the
 * status card says the item was not returned in time and the deposit was paid, then shows the
 * late-day bar full (a rental is lost once its last late day is over, so the server's date is not
 * needed). The details show the "Return by" day, the price as paid and the whole deposit as paid
 * ([LostDepositRow]). No meeting point or bottom button.
 */
@Composable
internal fun LostRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      stageStrip = { StageStrip(reached = 3, endsLost = true) },
      headline = stringResource(R.string.rental_detail_lost_headline),
      body =
          pluralStringResource(
              R.plurals.rental_detail_lost_body,
              OVERDUE_GRACE_DAYS,
              OVERDUE_GRACE_DAYS,
          ),
      statusExtra = {
        LateDayProgress(
            lateDay = OVERDUE_GRACE_DAYS,
            endText = stringResource(R.string.rental_status_lost),
            endTag = C.Tag.rental_detail_lost_end,
        )
      },
      // "Return by": a lost item was due that day too.
      returnLabel = R.string.rental_detail_return_by_label,
      priceText = R.string.rental_detail_price_paid,
      depositRows = { LostDepositRow(deposit = uiState.deposit) },
  )
}

/**
 * The late-fee and deposit rows of a closed rental, in the details card, in the order of Figma
 * frame 13.05-closed: the late fees, then the deposit left after them, as released after "Item is
 * fine", as split after a dispute agreement, or as the amount alone while it is not known how the
 * rental closed. A deposit stored as 0 is unknown and shows "—".
 */
@Composable
private fun ClosedDepositRows(uiState: RentalDetailUiState) {
  // Shown even at 0, so both sides see that nothing was taken from the deposit for lateness.
  InfoRow(
      label = stringResource(R.string.rental_detail_late_fees_label),
      value = stringResource(R.string.rental_detail_late_fees, uiState.lateFees),
      valueTag = C.Tag.rental_detail_late_fees,
  )
  // What was left after the late fees, since that is what was released or split: the late-fee job
  // already paid the fees to the lender, and depositToSettle in functions/src/wallet/wallet.ts
  // settles only the rest. A deposit fully taken by late fees still shows "0 PP · released": it is
  // known, only nothing was left of it.
  val left = uiState.depositLeft
  InfoRow(
      label = stringResource(R.string.rental_detail_accepted_deposit_label),
      value =
          when {
            uiState.deposit <= 0 -> stringResource(R.string.rental_detail_deposit_unknown)
            uiState.closedBy == ClosedBy.RETURN_OK ->
                stringResource(R.string.rental_detail_deposit_released, left)
            uiState.closedBy == ClosedBy.DISPUTE ->
                stringResource(R.string.rental_detail_deposit_split, left)
            // Not known yet how it closed: the amount alone, as a guessed "released" could be
            // wrong.
            else -> stringResource(R.string.rental_detail_deposit_amount, left)
          },
      valueTag = C.Tag.rental_detail_accepted_deposit,
  )
}

/**
 * The deposit row of a lost rental, in the details card: the whole [deposit] as paid (Figma frame
 * 13.08-lost). The late fees and the rest of the deposit both went to the lender, so the row shows
 * the deposit itself, not what was left after the fees, and there is no late-fee row. A deposit
 * stored as 0 is unknown and shows "—".
 */
@Composable
private fun LostDepositRow(deposit: Int) {
  InfoRow(
      label = stringResource(R.string.rental_detail_accepted_deposit_label),
      value =
          if (deposit > 0) stringResource(R.string.rental_detail_deposit_paid, deposit)
          else stringResource(R.string.rental_detail_deposit_unknown),
      valueTag = C.Tag.rental_detail_accepted_deposit,
  )
}

/**
 * The late-day bar of an overdue or a lost rental: a grey track whose red part fills [lateDay] out
 * of [OVERDUE_GRACE_DAYS], with "Day n of 3" under it on the left and [endText] (tagged [endTag])
 * on the right: "Lost after day 3" while overdue, "Lost" once lost.
 */
@Composable
private fun LateDayProgress(lateDay: Int?, endText: String, endTag: String) {
  // Null while the server's day is unknown or being read: the bar and "Day n of 3" are hidden
  // rather than guessed from the phone's date, which can be wrong or changed by the user. The text
  // on the right does not depend on the day, so it stays.
  lateDay?.let { day ->
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .height(8.dp)
                .background(MaterialTheme.colorScheme.outline, CircleShape)
                .testTag(C.Tag.rental_detail_overdue_bar)
    ) {
      Box(
          modifier =
              Modifier.fillMaxWidth(day.toFloat() / OVERDUE_GRACE_DAYS)
                  .height(8.dp)
                  .background(MaterialTheme.colorScheme.primary, CircleShape)
      )
    }
  }
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    lateDay?.let {
      Text(
          text = stringResource(R.string.rental_detail_overdue_day, it, OVERDUE_GRACE_DAYS),
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.rental_detail_overdue_day),
      )
    }
    // Keeps the text on the right, with or without "Day n of 3".
    Spacer(Modifier.weight(1f))
    Text(
        text = endText,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(endTag),
    )
  }
}
