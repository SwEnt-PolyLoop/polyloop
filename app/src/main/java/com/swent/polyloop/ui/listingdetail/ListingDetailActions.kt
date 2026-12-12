// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.resources.C

/**
 * The pinned bottom bar with one wide button ("Request dates", or "Edit" on the own listing, then
 * without its [icon]), [leading] before it when there is one ("Delete" and "Unpublish"), and each
 * of [notes] (a text and its test tag) above them, such as why "Delete" is disabled. While
 * [needsConnection] (the phone is offline), a line under the button says that requesting needs a
 * connection.
 */
@Composable
internal fun ActionBar(
    label: String,
    icon: ImageVector?,
    tag: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    needsConnection: Boolean = false,
    notes: List<Pair<String, String>> = emptyList(),
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
  Surface(color = MaterialTheme.colorScheme.surface) {
    Column {
      HorizontalDivider()
      Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        notes.forEach { (text, noteTag) ->
          Text(
              text = text,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag(noteTag),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          leading?.invoke(this)
          Button(
              onClick = onClick,
              enabled = enabled,
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier.weight(1f).height(48.dp).testTag(tag),
          ) {
            if (icon != null) {
              Icon(
                  icon,
                  contentDescription = null,
                  modifier = Modifier.size(ButtonDefaults.IconSize),
              )
              Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            }
            Text(label, maxLines = 1)
          }
        }
        if (needsConnection) {
          Text(
              text = stringResource(R.string.listing_detail_request_needs_connection),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier =
                  Modifier.fillMaxWidth().testTag(C.Tag.listing_detail_request_needs_connection),
          )
        }
      }
    }
  }
}

/** "Delete" on the own listing, outlined in red, as wide as each button next to it. */
@Composable
internal fun RowScope.DeleteButton(enabled: Boolean, onClick: () -> Unit) {
  val red = MaterialTheme.colorScheme.error
  OutlinedButton(
      onClick = onClick,
      enabled = enabled,
      shape = MaterialTheme.shapes.medium,
      border = BorderStroke(1.dp, if (enabled) red else red.copy(alpha = 0.38f)),
      colors = ButtonDefaults.outlinedButtonColors(contentColor = red),
      contentPadding = PaddingValues(horizontal = 8.dp),
      modifier = Modifier.weight(1f).height(48.dp).testTag(C.Tag.listing_detail_delete_button),
  ) {
    Text(stringResource(R.string.listing_detail_delete), maxLines = 1)
  }
}

/**
 * The lines above the own listing's buttons, each with its test tag: that it is a draft, that its
 * status could not be changed or is not confirmed yet, and why "Delete" is disabled. None for
 * someone else's listing.
 */
@Composable
internal fun ownListingNotes(uiState: ListingDetailUiState): List<Pair<String, String>> {
  if (!uiState.isOwnListing) return emptyList()
  return listOfNotNull(
      (stringResource(R.string.listing_detail_draft) to C.Tag.listing_detail_draft_note).takeIf {
        uiState.listing?.status == ListingStatus.DRAFT
      },
      (stringResource(R.string.listing_detail_status_error) to C.Tag.listing_detail_status_error)
          .takeIf { uiState.statusChangeFailed },
      (stringResource(R.string.listing_detail_status_may_apply_later) to
              C.Tag.listing_detail_status_error)
          .takeIf { uiState.statusMayApplyLater },
      (stringResource(R.string.listing_detail_delete_blocked) to
              C.Tag.listing_detail_delete_blocked)
          .takeIf { uiState.hasRentalInProgress },
  )
}
