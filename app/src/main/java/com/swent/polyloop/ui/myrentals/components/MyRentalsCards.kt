// Made with Claude.

package com.swent.polyloop.ui.myrentals.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.rental.DepositOffer
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ListingPhoto
import com.swent.polyloop.ui.components.badgeColors
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.components.lastAnswerDay
import com.swent.polyloop.ui.listingdetail.formatRangeEnds
import com.swent.polyloop.ui.myrentals.RentalRow
import com.swent.polyloop.ui.myrentals.RentalsTab
import com.swent.polyloop.ui.myrentals.labelRes
import java.time.LocalDate
import java.time.ZoneId

/**
 * A pending request on one of the user's listings (Figma frame 10): the listing photo, the title
 * and a "New request" badge, the borrower and the dates, the reserved price, and a "Review request"
 * button calling [onReviewRequest]. Only the button reacts: the card itself is not clickable.
 */
@Composable
internal fun RequestCard(row: RentalRow, today: LocalDate, onReviewRequest: () -> Unit) {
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
internal fun OfferRequestCard(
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
internal fun RentalCard(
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
internal fun RentalCardTop(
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
internal fun RentalRow.personLine(tab: RentalsTab): String =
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
internal fun StatusBadge(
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
