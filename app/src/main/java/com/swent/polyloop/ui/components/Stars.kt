// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.StarGold
import com.swent.polyloop.ui.theme.StarPale
import kotlin.math.roundToInt

// The gap of the stars in Figma frame 25 (Profile), whose colours are StarGold and StarPale in the
// theme; the size is the caller's: 13 dp in the rows of a review, 15 dp in the header of the
// profile and 12 dp in RatingLine.
private val STAR_GAP = 2.dp

/**
 * How many of the five stars are filled for an average rating: the average rounded to the nearest
 * whole star, from 0 to 5. A value that is not a number or is infinite, which a bad stored rating
 * can be, fills none, and never throws.
 */
fun Double.toStarCount(): Int = if (isFinite()) roundToInt().coerceIn(0, 5) else 0

/**
 * Five stars, [stars] of them filled and the rest pale, read out as one "n out of 5 stars". Shared
 * by the rows of a review, the header of the profile and [RatingLine].
 *
 * @param stars how many stars are filled, from 0 to 5.
 * @param starSize the width and height of each star.
 */
@Composable
fun Stars(stars: Int, starSize: Dp, modifier: Modifier = Modifier) {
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
