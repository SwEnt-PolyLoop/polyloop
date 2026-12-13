// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ListingPhoto

/** Swipeable listing photos with a "current / total" badge. */
@Composable
internal fun PhotoPager(photoUrls: List<String>) {
  // One grey page even without photos, so the area keeps its size.
  val pagerState = rememberPagerState { maxOf(photoUrls.size, 1) }
  Box(modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(MaterialTheme.shapes.large)) {
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize().testTag(C.Tag.listing_detail_photos),
    ) { page ->
      ListingPhoto(
          url = photoUrls.getOrNull(page),
          contentDescription =
              if (photoUrls.isEmpty()) null
              else
                  stringResource(
                      R.string.listing_detail_photo_description,
                      page + 1,
                      photoUrls.size,
                  ),
          modifier = Modifier.fillMaxSize().testTag(C.Tag.listing_detail_photo_ + page),
      )
    }
    if (photoUrls.isNotEmpty()) {
      Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
      ) {
        Text(
            text =
                stringResource(
                    R.string.listing_detail_photo_count,
                    pagerState.currentPage + 1,
                    photoUrls.size,
                ),
            style = MaterialTheme.typography.labelMedium,
            modifier =
                Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    .testTag(C.Tag.listing_detail_photo_badge),
        )
      }
    }
  }
}
