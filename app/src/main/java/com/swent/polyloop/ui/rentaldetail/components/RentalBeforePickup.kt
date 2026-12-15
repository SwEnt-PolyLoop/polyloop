// Made with Claude.

package com.swent.polyloop.ui.rentaldetail.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.rental.DepositOffer
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.PickupMap
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.components.lastAnswerDay
import com.swent.polyloop.ui.rentaldetail.NavigableAddress
import com.swent.polyloop.ui.rentaldetail.PinnedText
import com.swent.polyloop.ui.rentaldetail.RentalDetailLayout
import com.swent.polyloop.ui.rentaldetail.RentalDetailUiState
import java.time.ZoneId
import java.util.Locale

/**
 * A request, and a rental whose status is not known (yet): no stage reached. The status card says
 * where the offer stands (Figma frame 13.10), or when the request was sent without one; the details
 * show the reserved price and the offer or the suggested deposit, and the public pickup area. A
 * request can be cancelled at any time, so it has a cancel row with no date; its lender gets
 * "Review request" while there is no offer.
 */
@Composable
internal fun RequestedRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  val offer = uiState.offer
  val sentAt = uiState.sentAt
  val isRequested = uiState.status == RentalStatus.REQUESTED
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      stageStrip = { StageStrip(reached = 0) },
      headline = stringResource(offerHeadline(offer, uiState.isOfferMine, uiState.isOfferExpired)),
      body =
          when {
            offer != null && uiState.isOfferExpired ->
                stringResource(R.string.rental_detail_offer_body_expired, offer.amount)
            offer != null -> offerBody(offer, uiState.isOfferMine, dates.zone, dates.locale)
            sentAt != null ->
                stringResource(R.string.rental_detail_status_body, dates.format(sentAt))
            else -> null
          },
      returnLabel = R.string.rental_detail_return_label,
      priceText = R.string.rental_detail_price,
      place = {
        PickupArea(
            area = uiState.pickupArea,
            point = uiState.pickupPoint,
            showMap = !uiState.isOffline,
        )
      },
      // A request keeps its button at any date: a request without an offer never expires, so
      // without it the request would stay in My rentals forever.
      showCancelRow = isRequested,
      actionBar = {
        if (isRequested && uiState.canReviewRequest) {
          ActionBarButton(
              text = stringResource(R.string.my_rentals_review_request),
              onClick = actions.onReviewRequestClick,
          )
        }
      },
  )
}

/**
 * An accepted rental (Figma frame 13.01): the pickup day, the deposit held, and the exact pickup
 * point with the drop-off address under it, below a map of the listing's public pickup area (its
 * placeholder offline or without a point). "Start Pickup" opens on the pickup day by the server's
 * date (see [ServerDayButton]). It can be cancelled until the day before pickup, by the server's
 * date too: the cancel row goes from the pickup day on, and shows with its button disabled while
 * that date is unknown or being read.
 */
@Composable
internal fun AcceptedRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  val start = uiState.startDate
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      stageStrip = { StageStrip(reached = 1) },
      headline =
          start?.let { stringResource(R.string.rental_detail_accepted_headline, dates.format(it)) }
              ?: stringResource(
                  offerHeadline(uiState.offer, uiState.isOfferMine, uiState.isOfferExpired)
              ),
      body = stringResource(R.string.rental_detail_accepted_body),
      returnLabel = R.string.rental_detail_return_label,
      priceText = R.string.rental_detail_price,
      depositRows = { HeldDepositRow(uiState) },
      place = {
        PickupPoint(
            label = stringResource(R.string.rental_detail_pickup_point_label),
            labelTag = C.Tag.rental_detail_pickup_point_label,
            area = uiState.pickupArea,
            point = uiState.pickupPoint,
            showMap = !uiState.isOffline,
            mapDescription = stringResource(R.string.rental_detail_pickup_map_description),
            address = uiState.pickupAddress,
            addressTag = C.Tag.rental_detail_pickup_address,
            navigateTag = C.Tag.rental_detail_pickup_navigate,
            errorTag = C.Tag.rental_detail_pickup_navigate_error,
            dropOffAddress = uiState.returnAddress,
        )
      },
      showCancelRow =
          uiState.cancelUntil?.let { uiState.serverToday?.isAfter(it) != true } ?: false,
      actionBar = {
        if (start != null) {
          ServerDayButton(
              uiState = uiState,
              text = stringResource(R.string.rental_detail_start_pickup),
              opensOn = start,
              availableOnText =
                  stringResource(R.string.rental_detail_pickup_available_on, dates.format(start)),
              availableOnTag = C.Tag.rental_detail_pickup_available_on,
              needsConnectionText = stringResource(R.string.rental_detail_pickup_needs_connection),
              needsConnectionTag = C.Tag.rental_detail_pickup_needs_connection,
              onClick = actions.onStartPickupClick,
          )
        }
      },
  )
}

/**
 * A cancelled (Figma frame 13.07-cancelled) or declined (Figma frame 13.06-declined) rental, the
 * same for both roles. It never started, so it has no stage strip, meeting point, cancel row or
 * bottom button. Once cancelled, the status card gives the cancel day and says that the rental
 * price, and the deposit if there was one, are given back; once declined, it says only that the
 * request was declined, with no date. The details show the price as returned and the deposit as
 * released, with no deposit row when it is 0. A missed pickup (cancelled because nobody picked the
 * item up) says instead that the price went to the lender, and shows it as paid to the lender.
 */
@Composable
internal fun EndedRental(
    uiState: RentalDetailUiState,
    actions: RentalDetailActions,
    dates: DateStyle,
    modifier: Modifier = Modifier,
) {
  val isCancelled = uiState.status == RentalStatus.CANCELLED
  RentalDetailLayout(
      uiState = uiState,
      actions = actions,
      dates = dates,
      modifier = modifier,
      headline =
          when {
            // Says only that the request was declined, not by whom: the lender, the borrower
            // (declining the offer), an expired offer or request, or another request accepted can
            // each decline it, and the rental does not record which.
            !isCancelled -> stringResource(R.string.rental_detail_declined_headline)
            else ->
                uiState.cancelledAt?.let {
                  stringResource(R.string.rental_detail_cancelled_headline, dates.format(it))
                } ?: stringResource(R.string.rental_detail_cancelled_headline_no_date)
          },
      body =
          stringResource(
              when {
                !isCancelled -> R.string.rental_detail_declined_body
                uiState.missedPickup -> R.string.rental_detail_missed_pickup_body
                // A rental cancelled while requested had no deposit yet; one cancelled once
                // accepted with a deposit of 0 (unknown) has none to show either.
                uiState.deposit > 0 -> R.string.rental_detail_cancelled_body
                else -> R.string.rental_detail_cancelled_body_no_deposit
              }
          ),
      priceText =
          if (isCancelled && uiState.missedPickup) R.string.rental_detail_price_paid_to_lender
          else R.string.rental_detail_price_returned,
      depositRows = {
        // No row for a deposit of 0: none was held, or it is unknown. A declined rental never had
        // its deposit held, so today it never shows the row.
        if (uiState.deposit > 0) {
          InfoRow(
              label = stringResource(R.string.rental_detail_accepted_deposit_label),
              value = stringResource(R.string.rental_detail_deposit_released, uiState.deposit),
              valueTag = C.Tag.rental_detail_accepted_deposit,
          )
        }
      },
  )
}

/** The headline while requested: where the offer stands, or the default without one. */
@StringRes
internal fun offerHeadline(offer: DepositOffer?, isMine: Boolean, isExpired: Boolean): Int =
    when {
      offer == null -> R.string.rental_detail_status_headline
      isExpired -> R.string.offer_expired
      isMine && offer.isCounter -> R.string.rental_detail_status_counter_sent
      isMine -> R.string.rental_detail_status_offer_sent
      offer.isCounter -> R.string.rental_detail_status_counter_received
      else -> R.string.rental_detail_status_offer_received
    }

/**
 * The amount of the offer, the last day it can be answered (the day in [zone], written in
 * [locale]), and what comes next.
 */
@Composable
private fun offerBody(offer: DepositOffer, isMine: Boolean, zone: ZoneId, locale: Locale): String {
  val answerBy = formatDay(lastAnswerDay(offer.expiresAt, zone), locale = locale)
  return stringResource(
      when {
        isMine && offer.isCounter -> R.string.rental_detail_counter_body_waiting
        isMine -> R.string.rental_detail_offer_body_waiting
        offer.isCounter -> R.string.rental_detail_counter_body_answer
        else -> R.string.rental_detail_offer_body_answer
      },
      offer.amount,
      answerBy,
  )
}

/**
 * An exact meeting point: the [label] (tagged [labelTag]), a small map of the listing's public
 * [area] centered on [point] (see [PickupMap] for when [showMap] and a missing [point] replace it
 * with its placeholder; screen readers read the map as [mapDescription]), a caption under the map
 * saying it shows the listing's area and to meet at the address below (only with the map itself, as
 * the placeholder already names the area, and a known [address]), and the [address] with its
 * "Navigate" button ([NavigableAddress], tagged [addressTag], [navigateTag] and [errorTag]). Once
 * accepted it is the pickup point (Figma frame 13.01), with [dropOffAddress] on a "Drop-off" line
 * under it; once active or overdue, the return point alone (Figma frames 13.02-active and
 * 13.03-overdue), with no [dropOffAddress]. A missing address reads as "not known yet".
 */
@Composable
internal fun PickupPoint(
    label: String,
    labelTag: String,
    area: String,
    point: MapPoint?,
    showMap: Boolean,
    mapDescription: String,
    address: String,
    addressTag: String,
    navigateTag: String,
    errorTag: String,
    dropOffAddress: String? = null,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(labelTag),
    )
    // The listing's rounded public point, not the exact address: a rental stores no point of its
    // own, and geocoding the offer's addresses would change the data model. The exact address is
    // the text under the map, with "Navigate".
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .height(160.dp)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .testTag(C.Tag.rental_detail_map)
    ) {
      PickupMap(area = area, point = point, showMap = showMap, description = mapDescription)
    }
    // Without it, the circle right under the label reads as the meeting place, even when the
    // lender's address is in another town. It names no area: [area] is the copy saved on the
    // rental at request time, while [point] is the listing's now, so after the lender moves the
    // listing the name would not match the map. Hidden without an address, as there is then no
    // address below to meet at.
    if (point != null && showMap && address.isNotBlank()) {
      Text(
          text = stringResource(R.string.rental_detail_map_caption_no_area),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.rental_detail_map_caption),
      )
    }
    NavigableAddress(
        address = address,
        addressTag = addressTag,
        navigateTag = navigateTag,
        errorTag = errorTag,
    )
    dropOffAddress?.let {
      Text(
          text =
              stringResource(
                  R.string.rental_detail_return_address,
                  it.ifBlank { stringResource(R.string.rental_detail_address_placeholder) },
              ),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.rental_detail_return_address),
      )
    }
  }
}

/**
 * The public pickup area: a small map centered on [point] (see [PickupMap] for when [showMap] and a
 * missing [point] replace it), the [area] name (or a placeholder until the listing is geocoded),
 * and a note that the exact address comes after acceptance.
 */
@Composable
private fun PickupArea(area: String, point: MapPoint?, showMap: Boolean) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
        text = stringResource(R.string.rental_detail_pickup_label),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .height(160.dp)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .testTag(C.Tag.rental_detail_map)
    ) {
      PickupMap(
          area = area,
          point = point,
          showMap = showMap,
          description = stringResource(R.string.pickup_map_description),
      )
    }
    PinnedText(
        text = area.ifBlank { stringResource(R.string.rental_detail_area_placeholder) },
        tag = C.Tag.rental_detail_pickup_area,
    )
    Text(
        text = stringResource(R.string.rental_detail_pickup_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(C.Tag.rental_detail_pickup_note),
    )
  }
}
