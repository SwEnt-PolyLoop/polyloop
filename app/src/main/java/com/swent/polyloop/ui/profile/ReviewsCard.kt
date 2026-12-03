// Made with Claude.

package com.swent.polyloop.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.profile.Review
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.ProfileAvatar
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.theme.StarGold
import com.swent.polyloop.ui.theme.StarPale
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
    val showsRows = !isOffline && !isLoading && !hasError && reviews.isNotEmpty()
    // Measured from the card's outer edge, as in Figma frame 25: the content is 17 dp from the
    // sides and the bottom, and the title's line (22.95 dp) starts 16.5 dp from the top.
    Column(modifier = Modifier.padding(start = 17.dp, top = 16.5.dp, end = 17.dp, bottom = 17.dp)) {
      Text(
          text = stringResource(R.string.profile_reviews),
          style = MaterialTheme.typography.titleMedium.withFullLineHeight(),
          // The first row starts 0.47 dp under the title's line in Figma; the other states have a
          // text under it, with the usual 8 dp.
          modifier =
              Modifier.padding(bottom = if (showsRows) TITLE_TO_ROWS_GAP else 8.dp)
                  .testTag(C.Tag.profile_reviews_title),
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
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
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
            style = MaterialTheme.typography.titleSmall.withFullLineHeight(),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(C.Tag.profile_review_name_ + review.rentalId),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall.withFullLineHeight(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(C.Tag.profile_review_detail_ + review.rentalId),
        )
      }
      Stars(
          stars = review.stars,
          starSize = ROW_STAR_SIZE,
          modifier = Modifier.testTag(C.Tag.profile_review_stars_ + review.rentalId),
      )
    }
    HorizontalDivider()
  }
}

/**
 * This style with its whole line height, as in Figma: by default a single line is cut down to the
 * font's own height, so a 20.25 dp line (15 sp at 1.35) would measure only about 18 dp.
 */
private fun TextStyle.withFullLineHeight(): TextStyle =
    copy(
        lineHeightStyle =
            LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    )

/** The gap between the title's line and the first row, from Figma frame 25. */
private val TITLE_TO_ROWS_GAP = 0.47.dp

// The gap of the stars in Figma frame 25 (Profile), whose colours are StarGold and StarPale in the
// theme; the size is the caller's: 13 dp in the rows of a review, 15 dp in the header.
private val STAR_GAP = 2.dp

/** The size of the stars of a review row. */
private val ROW_STAR_SIZE = 13.dp

/**
 * Five stars, [stars] of them filled and the rest pale, read out as one "n out of 5 stars". Shared
 * by the rows of a review and the header of the profile.
 *
 * @param stars how many stars are filled, from 0 to 5.
 * @param starSize the width and height of each star.
 */
@Composable
internal fun Stars(stars: Int, starSize: Dp, modifier: Modifier = Modifier) {
  val description = pluralStringResource(R.plurals.profile_review_stars, stars, stars)
  Row(
      horizontalArrangement = Arrangement.spacedBy(STAR_GAP),
      modifier = modifier.semantics { contentDescription = description },
  ) {
    repeat(5) { index ->
      val filled = index < stars
      Icon(
          Icons.Default.Star,
          contentDescription = null,
          tint = if (filled) StarGold else StarPale,
          // Tagged for tests only: the row keeps its single "n out of 5 stars" description.
          modifier =
              Modifier.size(starSize).clearAndSetSemantics {
                testTag = if (filled) C.Tag.profile_star_filled else C.Tag.profile_star_empty
              },
      )
    }
  }
}
