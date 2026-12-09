// Made with Claude.

package com.swent.polyloop.ui.createlisting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.theme.PolyLoopTheme

/**
 * What Create listing shows instead of the form while the user's listing count is read
 * ([isCountLoading]: a spinner), and once they have [Listing.MAX_LISTINGS_PER_USER] listings: the
 * "New listing" headline and a card saying so, whose button [onGoToMyListings] opens their profile
 * (Figma frame 09b). When the count can never be read as stored ([countFailed]), an error and
 * "Retry", which calls [onRetryCount], take the card's place. The offline banner shows above any of
 * them while [isOffline]; the buttons stay enabled, as the profile reads the listings from the
 * cache, and a retry offline answers from it too.
 */
@Composable
internal fun ListingLimitContent(
    isCountLoading: Boolean,
    isOffline: Boolean,
    onGoToMyListings: () -> Unit,
    modifier: Modifier = Modifier,
    countFailed: Boolean = false,
    onRetryCount: () -> Unit = {},
) {
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.create_listing_screen)
  ) {
    if (isOffline) OfflineBanner()
    if (isCountLoading) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.testTag(C.Tag.create_listing_count_loading))
      }
    } else {
      Column(
          // Scrolls like the form, so the button stays reachable in landscape or with large text.
          // The form's padding, so the headline does not move when the card replaces the form.
          modifier =
              Modifier.verticalScroll(rememberScrollState())
                  .padding(dimensionResource(R.dimen.create_listing_padding)),
          verticalArrangement =
              Arrangement.spacedBy(dimensionResource(R.dimen.create_listing_padding)),
      ) {
        Text(
            text = stringResource(R.string.create_listing_headline),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        if (countFailed) CountError(onRetryCount) else ListingLimitCard(onGoToMyListings)
      }
    }
  }
}

/** Why the form does not show, and "Retry", which reads the count again with [onRetry]. */
@Composable
private fun CountError(onRetry: () -> Unit) {
  Text(
      text = stringResource(R.string.create_listing_count_error),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.error,
      modifier = Modifier.testTag(C.Tag.create_listing_count_error),
  )
  Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.create_listing_count_retry)) {
    Text(stringResource(R.string.edit_listing_retry))
  }
}

/** The card of Figma frame 09b: an error icon, the limit, why, and "Go to my listings". */
@Composable
private fun ListingLimitCard(onGoToMyListings: () -> Unit) {
  val spacing = dimensionResource(R.dimen.create_listing_limit_spacing)
  OutlinedCard(modifier = Modifier.fillMaxWidth().testTag(C.Tag.create_listing_limit_card)) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(dimensionResource(R.dimen.create_listing_limit_padding)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
      Box(
          modifier =
              Modifier.size(dimensionResource(R.dimen.create_listing_limit_icon_circle))
                  .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
          contentAlignment = Alignment.Center,
      ) {
        Icon(
            painter = painterResource(R.drawable.ic_error_outline),
            // The title says it all.
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(dimensionResource(R.dimen.create_listing_limit_icon_size)),
        )
      }
      Text(
          text =
              pluralStringResource(
                  R.plurals.create_listing_limit_title,
                  Listing.MAX_LISTINGS_PER_USER,
                  Listing.MAX_LISTINGS_PER_USER,
              ),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
      )
      Text(
          text = stringResource(R.string.create_listing_limit_body),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
      )
      Button(
          onClick = onGoToMyListings,
          shape = MaterialTheme.shapes.medium,
          modifier =
              Modifier.fillMaxWidth()
                  .height(dimensionResource(R.dimen.create_listing_limit_button_height))
                  .testTag(C.Tag.create_listing_limit_button),
      ) {
        Text(
            text = stringResource(R.string.create_listing_limit_button),
            fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun ListingLimitContentPreview() {
  PolyLoopTheme {
    ListingLimitContent(isCountLoading = false, isOffline = false, onGoToMyListings = {})
  }
}
