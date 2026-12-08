// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RatingLineTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private fun setContent(averageRating: Double, reviewCount: Int) {
    composeTestRule.setContent {
      PolyLoopTheme { RatingLine(averageRating, reviewCount, Modifier.testTag(TAG)) }
    }
  }

  @Test
  fun showsTheAverageAndTheNumberOfReviews() {
    setContent(averageRating = 4.6, reviewCount = 5)

    composeTestRule
        .onNodeWithTag(TAG)
        .assertTextEquals(context.resources.getQuantityString(R.plurals.profile_rating, 5, 4.6, 5))
  }

  @Test
  fun noReviewsShowsNoReviewsYet() {
    setContent(averageRating = 0.0, reviewCount = 0)

    composeTestRule
        .onNodeWithTag(TAG)
        .assertTextEquals(context.getString(R.string.profile_no_reviews))
  }

  private fun assertStars(filled: Int, empty: Int) {
    composeTestRule
        .onAllNodesWithTag(C.Tag.profile_star_filled, useUnmergedTree = true)
        .assertCountEquals(filled)
    composeTestRule
        .onAllNodesWithTag(C.Tag.profile_star_empty, useUnmergedTree = true)
        .assertCountEquals(empty)
  }

  @Test
  fun showsFiveStarsAsManyGoldAsTheRoundedAverage() {
    setContent(averageRating = 4.6, reviewCount = 5)

    assertStars(filled = 5, empty = 0)
  }

  @Test
  fun noReviewsShowsNoStars() {
    setContent(averageRating = 0.0, reviewCount = 0)

    assertStars(filled = 0, empty = 0)
  }

  @Test
  fun anAverageThatIsNotANumberShowsFiveEmptyStarsWithoutCrashing() {
    setContent(averageRating = Double.NaN, reviewCount = 3)

    assertStars(filled = 0, empty = 5)
  }

  @Test
  fun anInfiniteAverageShowsFiveEmptyStarsWithoutCrashing() {
    setContent(averageRating = Double.POSITIVE_INFINITY, reviewCount = 3)

    assertStars(filled = 0, empty = 5)
  }

  @Test
  fun aGivenStarSizeIsUsed() {
    composeTestRule.setContent {
      PolyLoopTheme {
        RatingLine(
            averageRating = 3.0,
            reviewCount = 2,
            modifier = Modifier.testTag(TAG),
            starSize = 16.dp,
        )
      }
    }

    listOf(C.Tag.profile_star_filled, C.Tag.profile_star_empty).forEach { tag ->
      composeTestRule
          .onAllNodesWithTag(tag, useUnmergedTree = true)
          .onFirst()
          .assertWidthIsEqualTo(16.dp)
          .assertHeightIsEqualTo(16.dp)
    }
  }

  private companion object {
    const val TAG = "rating_line"
  }
}
