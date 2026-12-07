// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R

/**
 * A person's rating on a card: five stars of [starSize], as many gold as the average rounded to the
 * nearest whole star (see [toStarCount]), as on the Profile, then "4.6 · 5 reviews", or just "No
 * reviews yet" when [reviewCount] is 0. [modifier] goes on the text, so that a test tag finds the
 * node holding it. [textStyle] styles the text.
 */
@Composable
fun RatingLine(
    averageRating: Double,
    reviewCount: Int,
    modifier: Modifier = Modifier,
    starSize: Dp = 12.dp,
    textStyle: TextStyle = MaterialTheme.typography.bodySmall,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    if (reviewCount > 0) {
      Stars(stars = averageRating.toStarCount(), starSize = starSize)
      Spacer(Modifier.width(4.dp))
    }
    Text(
        text =
            if (reviewCount > 0)
                pluralStringResource(
                    R.plurals.profile_rating,
                    reviewCount,
                    averageRating,
                    reviewCount,
                )
            else stringResource(R.string.profile_no_reviews),
        style = textStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
  }
}
