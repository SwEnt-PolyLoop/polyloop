// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import com.swent.polyloop.R
import com.swent.polyloop.resources.C

/**
 * [text], saying photos could not be loaded, in red, then a Retry button calling [onRetry], stacked
 * in their own column so any parent can hold them. Shared by Handover and Dispute.
 */
@Composable
fun PhotosLoadError(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
  Column(
      modifier = modifier,
      verticalArrangement =
          Arrangement.spacedBy(dimensionResource(R.dimen.photos_load_error_spacing)),
  ) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.testTag(C.Tag.photos_load_error),
    )
    OutlinedButton(onClick = onRetry, modifier = Modifier.testTag(C.Tag.photos_retry_button)) {
      Text(stringResource(R.string.photos_retry))
    }
  }
}
