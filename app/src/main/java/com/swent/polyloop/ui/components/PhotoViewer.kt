// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.swent.polyloop.R
import com.swent.polyloop.resources.C

/**
 * The photo at [url] full screen on black, whole (not cropped), with [label] under it when there is
 * one, e.g. "Pickup · 14:02". ✕ or Back calls [onClose]. Shared by Handover, Dispute and Admin
 * review.
 */
@Composable
fun PhotoViewer(url: String, label: String?, onClose: () -> Unit) {
  Dialog(
      onDismissRequest = onClose,
      properties =
          DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
  ) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black).testTag(C.Tag.photo_viewer)) {
      AsyncImage(
          model = url,
          contentDescription = label,
          contentScale = ContentScale.Fit,
          modifier = Modifier.fillMaxSize(),
      )
      IconButton(
          onClick = onClose,
          modifier =
              Modifier.align(Alignment.TopEnd)
                  .safeDrawingPadding()
                  .padding(dimensionResource(R.dimen.photo_viewer_close_padding))
                  .testTag(C.Tag.photo_viewer_close),
      ) {
        Icon(
            Icons.Default.Close,
            contentDescription = stringResource(R.string.close_photo),
            tint = Color.White,
        )
      }
      label?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(dimensionResource(R.dimen.photo_viewer_label_padding))
                    .testTag(C.Tag.photo_viewer_label),
        )
      }
    }
  }
}
