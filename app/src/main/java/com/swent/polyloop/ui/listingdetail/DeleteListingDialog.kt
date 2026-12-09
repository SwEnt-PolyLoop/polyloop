// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.resources.C

/**
 * The pop-up asking to confirm deleting the own listing: what happens to the [pendingRequestCount]
 * requests waiting on it (a general text while it is null, i.e. unknown), then "No" and "Delete".
 * [onConfirm] deletes it; "No", Back or a tap outside call [onDismiss]. While [isDeleting],
 * "Delete" shows a spinner and both buttons are disabled; [deleteFailed] shows the error above
 * them. "Delete" is also disabled unless [canDelete] (e.g. the phone went offline meanwhile).
 */
@Composable
internal fun DeleteListingDialog(
    pendingRequestCount: Int?,
    isDeleting: Boolean,
    deleteFailed: Boolean,
    canDelete: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      modifier = Modifier.testTag(C.Tag.listing_detail_delete_dialog),
      title = { Text(stringResource(R.string.listing_detail_delete_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(
              text =
                  when (pendingRequestCount) {
                    null -> stringResource(R.string.listing_detail_delete_requests_unknown)
                    0 -> stringResource(R.string.listing_detail_delete_no_requests)
                    else ->
                        pluralStringResource(
                            R.plurals.listing_detail_delete_requests,
                            pendingRequestCount,
                            pendingRequestCount,
                        )
                  },
              modifier = Modifier.testTag(C.Tag.listing_detail_delete_requests),
          )
          if (deleteFailed) {
            Text(
                text = stringResource(R.string.listing_detail_delete_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(C.Tag.listing_detail_delete_error),
            )
          }
        }
      },
      confirmButton = {
        TextButton(
            onClick = onConfirm,
            enabled = canDelete && !isDeleting,
            colors =
                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag(C.Tag.listing_detail_delete_confirm),
        ) {
          if (isDeleting) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
          } else {
            Text(stringResource(R.string.listing_detail_delete), fontWeight = FontWeight.Bold)
          }
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDismiss,
            enabled = !isDeleting,
            modifier = Modifier.testTag(C.Tag.listing_detail_delete_dismiss),
        ) {
          Text(stringResource(R.string.listing_detail_delete_no))
        }
      },
  )
}
