// Made with Claude.

package com.swent.polyloop.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.profile.Review
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.ProfileAvatar
import com.swent.polyloop.ui.components.formatDay
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The reviews card of a profile, own or someone else's: the title "Reviews", then a spinner while
 * they load, the error with "Retry", the text saying they are unavailable offline, an empty text,
 * or one row per review, in the order given (newest first). The header keeps the profile's review
 * count, so the card shows no count of its own.
 *
 * @param hasError true when the reviews could not be loaded; the card then shows a generic text.
 * @param isOffline true when the reviews are unavailable because the phone is offline; the card
 *   then shows only a text saying so.
 * @param today the date the year of a review is compared to; the year is shown only when it
 *   differs. Tests and previews pass a fixed date.
 * @param zone the zone the review's day is worked out in.
 * @param locale the language of the day's text.
 */
@Composable
fun ReviewsCard(
    reviews: List<Review>,
    isLoading: Boolean,
    hasError: Boolean,
    isOffline: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalToday.current,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = LocalConfiguration.current.locales[0],
) {
  OutlinedCard(modifier = modifier.fillMaxWidth().testTag(C.Tag.profile_reviews_card)) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
          text = stringResource(R.string.profile_reviews),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.profile_reviews_title),
      )
      when {
        isOffline ->
            Text(
                text = stringResource(R.string.profile_reviews_offline),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(C.Tag.profile_reviews_offline),
            )
        isLoading ->
            CircularProgressIndicator(
                modifier =
                    Modifier.align(Alignment.CenterHorizontally)
                        .size(24.dp)
                        .testTag(C.Tag.profile_reviews_loading)
            )
        hasError -> ReviewsError(onRetry)
        reviews.isEmpty() ->
            Text(
                text = stringResource(R.string.profile_no_reviews),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(C.Tag.profile_reviews_empty),
            )
        else ->
            Column { reviews.forEach { key(it.rentalId) { ReviewRow(it, today, zone, locale) } } }
      }
    }
  }
}

@Composable
private fun ReviewsError(onRetry: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
        text = stringResource(R.string.profile_reviews_error),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(1f).testTag(C.Tag.profile_reviews_error),
    )
    TextButton(
        onClick = onRetry,
        modifier = Modifier.testTag(C.Tag.profile_reviews_retry_button),
    ) {
      Text(stringResource(R.string.profile_retry))
    }
  }
}

/**
 * One review: the author's avatar (their initial, "?" without a name, as on the profile header),
 * their name ("No name yet" without one), "item · date" under it (only the date without an item),
 * and the stars on the right, with a divider under the row.
 */
@Composable
private fun ReviewRow(review: Review, today: LocalDate, zone: ZoneId, locale: Locale) {
  val day = review.createdAt.atZone(zone).toLocalDate()
  val date = formatDay(day, withYear = day.year != today.year, locale = locale)
  val detail =
      if (review.itemTitle.isBlank()) date
      else stringResource(R.string.profile_review_item_date, review.itemTitle, date)
  Column(modifier = Modifier.fillMaxWidth().testTag(C.Tag.profile_review_ + review.rentalId)) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      ProfileAvatar(
          photo = "",
          name = review.authorName,
          size = 38.dp,
          initialStyle = MaterialTheme.typography.titleMedium,
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
            text = review.authorName.ifBlank { stringResource(R.string.profile_name_placeholder) },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(C.Tag.profile_review_name_ + review.rentalId),
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(C.Tag.profile_review_detail_ + review.rentalId),
        )
      }
      Stars(stars = review.stars, rentalId = review.rentalId)
    }
    HorizontalDivider()
  }
}

// The size, gap and colours of the stars of a review row in Figma frame 25 (Profile).
private val STAR_SIZE = 13.dp
private val STAR_GAP = 2.dp
private val STAR_FILLED = Color(0xFFE8A317)
private val STAR_EMPTY = Color(0xFFDAD7CE)

/** Five small stars, [stars] of them filled, read out as one "n out of 5 stars". */
@Composable
private fun Stars(stars: Int, rentalId: String) {
  val description = stringResource(R.string.profile_review_stars, stars)
  Row(
      horizontalArrangement = Arrangement.spacedBy(STAR_GAP),
      modifier =
          Modifier.semantics { contentDescription = description }
              .testTag(C.Tag.profile_review_stars_ + rentalId),
  ) {
    repeat(5) { index ->
      Icon(
          Icons.Default.Star,
          contentDescription = null,
          tint = if (index < stars) STAR_FILLED else STAR_EMPTY,
          modifier = Modifier.size(STAR_SIZE).clearAndSetSemantics {},
      )
    }
  }
}
