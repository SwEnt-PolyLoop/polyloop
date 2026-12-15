// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.PickupMap
import com.swent.polyloop.ui.components.ProfileAvatar
import com.swent.polyloop.ui.components.RatingLine
import java.time.LocalDate

/** Height of the pickup area, whether it shows the map or its placeholder. */
private val PICKUP_AREA_HEIGHT = 120.dp

/**
 * The lender's photo (or initial), name and rating from [owner]; the whole card opens their
 * profile. A blank name shows a placeholder. A null [owner] (profile missing or unreadable) also
 * hides the rating.
 */
@Composable
internal fun LenderCard(owner: UserProfile?, onClick: () -> Unit) {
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
internal fun InfoCard(listing: Listing, today: LocalDate) {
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
internal fun PickupArea(area: String, point: MapPoint?, showMap: Boolean) {
  Box(
      modifier =
          Modifier.fillMaxWidth()
              .height(PICKUP_AREA_HEIGHT)
              .clip(MaterialTheme.shapes.large)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .testTag(C.Tag.listing_detail_pickup_area)
  ) {
    PickupMap(
        area = area,
        point = point,
        showMap = showMap,
        description = stringResource(R.string.pickup_map_description),
    )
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
