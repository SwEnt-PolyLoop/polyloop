// Made with Claude.

package com.swent.polyloop.ui.rentaldetail.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.RatingLine
import com.swent.polyloop.ui.components.badgeColors
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.listingdetail.formatRangeEnds
import com.swent.polyloop.ui.myrentals.labelRes
import com.swent.polyloop.ui.rentaldetail.OtherPerson
import com.swent.polyloop.ui.rentaldetail.RentalDetailUiState
import com.swent.polyloop.ui.rentaldetail.reviewName
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the user can tap on Rental detail, passed together to each status's content: the chat, the
 * other person's profile, Start Pickup, Start Return, the dispute, the lender's return check,
 * Review request, "Rate [name]", the cancel row's button, which opens the confirm sheet, and the
 * lender's "Accept early return".
 */
internal class RentalDetailActions(
    val onChatClick: () -> Unit,
    val onPersonClick: (uid: String) -> Unit,
    val onStartPickupClick: () -> Unit,
    val onStartReturnClick: () -> Unit,
    val onViewDisputeClick: () -> Unit,
    val onCheckItemClick: () -> Unit,
    val onReviewRequestClick: () -> Unit,
    val onRateClick: () -> Unit,
    val onCancelRowClick: () -> Unit,
    val onAcceptEarlyReturnClick: () -> Unit,
)

/**
 * How Rental detail writes a day: in [locale], with its year only when it is not [today]'s year. An
 * instant (when a rental was sent, cancelled, returned or closed) is first read as a day in [zone].
 * [today] is the phone's date, so it only decides how days are written, never what is allowed.
 */
internal class DateStyle(val today: LocalDate, val zone: ZoneId, val locale: Locale) {
  fun format(day: LocalDate): String =
      formatDay(day, withYear = day.year != today.year, locale = locale)

  fun format(instant: Instant): String = format(instant.atZone(zone).toLocalDate())

  /** The day of [instant], then its time in [zone], e.g. "16 Dec, 14:30". */
  fun formatWithTime(instant: Instant): String =
      "${format(instant)}, ${DateTimeFormatter.ofPattern("HH:mm", locale).format(instant.atZone(zone))}"
}

/**
 * The status badge and the [headline] (none when null), the [body] under them, then [extra] (the
 * late-day bar of an overdue or lost rental). While the user has not rated the other person and
 * "Later" closed the review prompt (a closed or lost rental), it ends with "Rate [name]", which
 * calls [onRateClick]: a closed or lost rental has no bottom button to hold it.
 */
@Composable
internal fun StatusCard(
    uiState: RentalDetailUiState,
    headline: String?,
    body: String?,
    extra: @Composable () -> Unit,
    onRateClick: () -> Unit,
) {
  OutlinedCard(modifier = Modifier.fillMaxWidth()) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        uiState.status?.let { StatusBadge(it) }
        headline?.let {
          Text(
              text = it,
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.testTag(C.Tag.rental_detail_status_headline),
          )
        }
      }
      body?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(C.Tag.rental_detail_status_body),
        )
      }
      extra()
      if (uiState.reviewPrompt?.isOpen == false) {
        OutlinedButton(
            onClick = onRateClick,
            modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_review_rate_button),
        ) {
          Text(
              stringResource(
                  R.string.rental_detail_review_rate,
                  reviewName(uiState.otherPerson?.name.orEmpty(), uiState.isLender),
              )
          )
        }
      }
    }
  }
}

@Composable
private fun StatusBadge(status: RentalStatus) {
  val (container, content) = status.badgeColors()
  Surface(shape = CircleShape, color = container, contentColor = content) {
    Text(
        text = stringResource(status.labelRes),
        style = MaterialTheme.typography.labelMedium,
        modifier =
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag(C.Tag.rental_detail_status),
    )
  }
}

/**
 * The details: the dates, the [returnLabel] row with the rental's last day (none when null), the
 * rental price written with [priceText] ("reserved", "paid" or "returned"), the status's
 * [depositRows], then, whatever the status, the offer waiting for an answer and, on a request
 * without an offer, the suggested deposit.
 */
@Composable
internal fun DetailsCard(
    uiState: RentalDetailUiState,
    dates: DateStyle,
    @StringRes returnLabel: Int?,
    @StringRes priceText: Int,
    depositRows: @Composable () -> Unit,
) {
  OutlinedCard(modifier = Modifier.fillMaxWidth()) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
          text = stringResource(R.string.rental_detail_details_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
      )
      val start = uiState.startDate
      val end = uiState.endDate
      if (start != null && end != null) {
        val (from, to) = formatRangeEnds(start, end, dates.locale, dates.today)
        InfoRow(
            label = stringResource(R.string.rental_detail_dates_label),
            value = stringResource(R.string.listing_detail_date_range, from, to),
            valueTag = C.Tag.rental_detail_dates,
        )
        returnLabel?.let {
          InfoRow(
              label = stringResource(it),
              value = dates.format(end),
              valueTag = C.Tag.rental_detail_return,
          )
        }
      }
      InfoRow(
          label = stringResource(R.string.rental_detail_price_label),
          value = stringResource(priceText, uiState.rentalPrice),
          valueTag = C.Tag.rental_detail_price,
      )
      depositRows()
      uiState.offer?.let {
        InfoRow(
            label = stringResource(R.string.rental_detail_offer_label),
            value = stringResource(R.string.listing_card_price, it.amount),
            valueTag = C.Tag.rental_detail_offer,
        )
      }
      // Null means the listing could not be read, not that the deposit is 0: "0 PP" would be
      // wrong, so the row is left out instead.
      uiState.suggestedDeposit
          ?.takeIf { uiState.offer == null && uiState.status == RentalStatus.REQUESTED }
          ?.let {
            InfoRow(
                label = stringResource(R.string.rental_detail_deposit_label),
                value = stringResource(R.string.listing_card_price, it),
                valueTag = C.Tag.rental_detail_deposit,
                isBold = false,
            )
          }
    }
  }
}

/**
 * The deposit held since acceptance, less any late fees, as "held". An accepted deposit is at least
 * 1, so one stored as 0 is unknown and shows "—", not "0 PP · held".
 */
@Composable
internal fun HeldDepositRow(uiState: RentalDetailUiState) {
  // What is left once the late fees are taken, since the late-fee job already paid them to the
  // lender, as Handover's footer shows.
  InfoRow(
      label = stringResource(R.string.rental_detail_accepted_deposit_label),
      value =
          if (uiState.deposit > 0) {
            stringResource(R.string.rental_detail_deposit_held, uiState.depositLeft)
          } else {
            stringResource(R.string.rental_detail_deposit_unknown)
          },
      valueTag = C.Tag.rental_detail_accepted_deposit,
  )
}

/**
 * The late fees taken from the deposit, shown even at 0 so both sides see that nothing was taken
 * for lateness; "so far" ([soFar]) while overdue, as more are taken each late day.
 */
@Composable
internal fun LateFeesRow(uiState: RentalDetailUiState, soFar: Boolean = false) {
  InfoRow(
      label =
          stringResource(
              if (soFar) R.string.rental_detail_late_fees_so_far_label
              else R.string.rental_detail_late_fees_label
          ),
      value = stringResource(R.string.rental_detail_late_fees, uiState.lateFees),
      valueTag = C.Tag.rental_detail_late_fees,
  )
}

/** A label on the left and its value on the right, bold unless [isBold] is false. */
@Composable
internal fun InfoRow(label: String, value: String, valueTag: String, isBold: Boolean = true) {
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
        fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
        color =
            if (isBold) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(valueTag),
    )
  }
}

/**
 * The other person, built like the Profile header: their initial, their name and their rating. The
 * card opens their profile; the Chat button opens the chat and, being its own clickable, does not
 * also open the profile.
 */
@Composable
internal fun PersonCard(person: OtherPerson, onClick: () -> Unit, onChatClick: () -> Unit) {
  OutlinedCard(
      onClick = onClick,
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_person_card),
  ) {
    Row(
        modifier = Modifier.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
          modifier =
              Modifier.size(40.dp)
                  .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
          contentAlignment = Alignment.Center,
      ) {
        Text(
            text = person.name.trim().firstOrNull()?.uppercase() ?: "?",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(C.Tag.rental_detail_person_initial),
        )
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = person.name.ifBlank { stringResource(R.string.profile_name_placeholder) },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(C.Tag.rental_detail_person_name),
        )
        // Null means their profile could not be read, so the rating is unknown: "No reviews yet"
        // would be a claim we cannot make. 0 reviews is known, and says so.
        if (person.averageRating != null && person.reviewCount != null) {
          RatingLine(
              averageRating = person.averageRating,
              reviewCount = person.reviewCount,
              modifier = Modifier.testTag(C.Tag.rental_detail_person_rating),
          )
        }
      }
      OutlinedButton(
          onClick = onChatClick,
          modifier = Modifier.testTag(C.Tag.rental_detail_chat_button),
      ) {
        Icon(
            painterResource(R.drawable.ic_chat),
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.rental_detail_chat))
      }
    }
  }
}

/**
 * The stages after the request, one bar each; the first [reached] are red and the last of them has
 * a bold label. A request has reached none, an accepted rental 1, one in use 2, a returned or
 * disputed one 3 and a closed one all 4. A lost item never came back, so with [endsLost] the strip
 * ends at "Lost" instead of Returned and Closed: three bars, the last as wide as the two it
 * replaces (Figma frame 13.08-lost).
 */
@Composable
internal fun StageStrip(reached: Int, endsLost: Boolean = false) {
  val labels =
      listOf(R.string.rental_detail_stage_accepted, R.string.rental_detail_stage_in_use) +
          if (endsLost) {
            listOf(R.string.rental_status_lost)
          } else {
            listOf(R.string.rental_detail_stage_returned, R.string.rental_detail_stage_closed)
          }
  Row(
      modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_stage_strip),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    labels.forEachIndexed { index, label ->
      val isReached = index < reached
      val isCurrent = index == reached - 1
      val weight = if (endsLost && index == labels.lastIndex) 2f else 1f
      Column(
          modifier = Modifier.weight(weight),
          verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .height(4.dp)
                    .then(
                        if (isReached) Modifier.testTag(C.Tag.rental_detail_stage_reached)
                        else Modifier
                    )
                    .background(
                        if (isReached) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                        CircleShape,
                    )
        )
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isCurrent) FontWeight.Bold else null,
            color =
                if (isCurrent) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                if (isCurrent) Modifier.testTag(C.Tag.rental_detail_stage_current) else Modifier,
        )
      }
    }
  }
}
