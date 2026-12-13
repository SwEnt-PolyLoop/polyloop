// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ExpandableText
import com.swent.polyloop.ui.components.PriceText
import java.time.LocalDate

/** How many lines a long title shows before it is cut behind "See more". */
private const val TITLE_COLLAPSED_LINES = 2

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
internal fun ListingDetailLoaded(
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
