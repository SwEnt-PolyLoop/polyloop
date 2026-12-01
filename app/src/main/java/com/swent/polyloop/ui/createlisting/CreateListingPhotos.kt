// Made with Claude.

package com.swent.polyloop.ui.createlisting

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ListingPhoto
import com.swent.polyloop.ui.components.dashedOutline
import com.swent.polyloop.ui.theme.PolyLoopTheme

private val PHOTO_TILE_SIZE = 88.dp
private val PHOTO_TILE_CORNER = 12.dp
// Ends 8 dp before the remove button, which starts 60 dp into the tile.
private val COVER_MARK_MAX_WIDTH = 48.dp

/**
 * The photo row with a remove button and move arrows on each photo, the "Add photo" tile while more
 * photos fit, and the number of photos still needed to publish. With [showError] (the user pressed
 * "Publish" without enough photos), that hint is also marked as an error for accessibility. While
 * [isPublishing] the remove buttons, the arrows and the "Add photo" tile are disabled.
 *
 * @param photos the URIs of the photos taken so far, in display order; the first one is the cover.
 * @param canAddPhoto whether another photo still fits, which shows the "Add photo" tile.
 * @param missingPhotos how many more photos are needed to publish; the hint shows when above 0.
 * @param showError whether the missing-photos hint is also marked as an error.
 * @param isPublishing whether a publish is running, which disables the buttons and the tile.
 * @param onAddPhoto called when the user taps the "Add photo" tile.
 * @param onRemovePhoto called with the index of the photo whose remove button was tapped.
 * @param onMovePhoto called with the index of the photo whose arrow was tapped and its new index.
 */
@Composable
internal fun PhotosCard(
    photos: List<String>,
    canAddPhoto: Boolean,
    missingPhotos: Int,
    showError: Boolean,
    isPublishing: Boolean,
    onAddPhoto: () -> Unit,
    onRemovePhoto: (index: Int) -> Unit,
    onMovePhoto: (from: Int, to: Int) -> Unit,
) {
  OutlinedCard(modifier = Modifier.fillMaxWidth()) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.create_listing_photos),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text =
                stringResource(
                    R.string.create_listing_photo_count,
                    photos.size,
                    Listing.MAX_PHOTOS,
                    Listing.MIN_PHOTOS,
                ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(C.Tag.create_listing_photos_counter),
        )
      }
      Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        photos.forEachIndexed { index, uri ->
          // Keyed by its photo's URI (each photo is its own file), so a moved tile moves with its
          // photo: its image is not loaded again, and TalkBack's focus follows it.
          key(uri) {
            PhotoTile(
                uri = uri,
                index = index,
                isLast = index == photos.lastIndex,
                enabled = !isPublishing,
                onRemove = { onRemovePhoto(index) },
                onMove = { to -> onMovePhoto(index, to) },
            )
          }
        }
        if (canAddPhoto) {
          AddPhotoTile(enabled = !isPublishing, onClick = onAddPhoto)
        }
      }
      if (missingPhotos > 0) {
        val hint =
            pluralStringResource(
                R.plurals.create_listing_missing_photos,
                missingPhotos,
                missingPhotos,
            )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
              painter = painterResource(R.drawable.ic_error_outline),
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(16.dp),
          )
          Text(
              text = hint,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
              modifier =
                  Modifier.testTag(C.Tag.create_listing_photos_hint).semantics {
                    if (showError) error(hint)
                  },
          )
        }
      }
    }
  }
}

/**
 * Explains, once the user refused the camera permission ([permissionGranted] is false), that photos
 * are taken in the app and how to allow the camera in Settings. Shows nothing while the permission
 * was not asked yet (null) or was granted.
 */
@Composable
internal fun CameraPermissionMessage(permissionGranted: Boolean?, modifier: Modifier = Modifier) {
  if (permissionGranted != false) return
  Text(
      text = stringResource(R.string.create_listing_camera_permission_denied),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
      modifier = modifier.testTag(C.Tag.create_listing_camera_permission_message),
  )
}

/**
 * A square photo with a small remove button in its top corner, and arrows in its bottom corners
 * that move it one place left or right: the first photo has no left arrow, the last one no right
 * arrow. The first photo is the listing's cover and carries a "Cover" mark.
 *
 * Only the photo is clipped to the rounded corners, not the tile, so that each button takes taps in
 * a 48 dp square around it, even past the tile's edge.
 *
 * @param uri the photo to show.
 * @param index the photo's position in the row, starting at 0; used in descriptions and test tags.
 * @param isLast whether it is the last photo of the row, which has no right arrow.
 * @param enabled whether the buttons react to taps.
 * @param onRemove called when the remove button is tapped.
 * @param onMove called with the photo's new position when an arrow is tapped.
 */
@Composable
private fun PhotoTile(
    uri: String,
    index: Int,
    isLast: Boolean,
    enabled: Boolean,
    onRemove: () -> Unit,
    onMove: (to: Int) -> Unit,
) {
  Box(modifier = Modifier.size(PHOTO_TILE_SIZE)) {
    ListingPhoto(
        url = uri,
        contentDescription = stringResource(R.string.create_listing_photo_description, index + 1),
        modifier =
            Modifier.fillMaxSize()
                .clip(RoundedCornerShape(PHOTO_TILE_CORNER))
                .testTag(C.Tag.create_listing_photo_ + index),
    )
    if (index == 0) CoverMark(Modifier.align(Alignment.TopStart))
    TileButton(
        icon = Icons.Default.Close,
        contentDescription = stringResource(R.string.create_listing_remove_photo, index + 1),
        enabled = enabled,
        onClick = onRemove,
        tag = C.Tag.create_listing_remove_photo_ + index,
        modifier = Modifier.align(Alignment.TopEnd),
    )
    if (index > 0) {
      TileButton(
          icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
          contentDescription = stringResource(R.string.create_listing_move_photo_left, index + 1),
          enabled = enabled,
          onClick = { onMove(index - 1) },
          tag = C.Tag.create_listing_move_photo_left_ + index,
          modifier = Modifier.align(Alignment.BottomStart),
      )
    }
    if (!isLast) {
      TileButton(
          icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
          contentDescription = stringResource(R.string.create_listing_move_photo_right, index + 1),
          enabled = enabled,
          onClick = { onMove(index + 1) },
          tag = C.Tag.create_listing_move_photo_right_ + index,
          modifier = Modifier.align(Alignment.BottomEnd),
      )
    }
  }
}

/**
 * A small round button over a photo tile, drawn at 24 dp; Compose takes taps in a 48 dp square
 * around it.
 *
 * @param icon the button's icon.
 * @param contentDescription what the button does, read by screen readers.
 * @param enabled whether the button reacts to taps.
 * @param onClick called when the button is tapped.
 * @param tag the button's test tag.
 * @param modifier places the button in the tile.
 */
@Composable
private fun TileButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
  Surface(
      onClick = onClick,
      enabled = enabled,
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surface,
      modifier = modifier.padding(4.dp).size(24.dp).testTag(tag),
  ) {
    Icon(icon, contentDescription = contentDescription, modifier = Modifier.padding(4.dp))
  }
}

/**
 * The "Cover" mark on the first photo, the one shown on Browse, My rentals and in Profile. It is at
 * most 48 dp wide, cut with an ellipsis beyond, so a large font size never runs it under the remove
 * button.
 */
@Composable
private fun CoverMark(modifier: Modifier = Modifier) {
  Text(
      text = stringResource(R.string.create_listing_cover_photo),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier =
          modifier
              .padding(4.dp)
              .widthIn(max = COVER_MARK_MAX_WIDTH)
              .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(4.dp))
              .padding(horizontal = 4.dp, vertical = 1.dp)
              .testTag(C.Tag.create_listing_cover_photo),
  )
}

/**
 * The dashed "Add photo" tile, which opens the in-app camera.
 *
 * @param enabled whether the tile reacts to taps.
 * @param onClick called when the tile is tapped.
 */
@Composable
private fun AddPhotoTile(enabled: Boolean, onClick: () -> Unit) {
  val borderColor = MaterialTheme.colorScheme.outline
  val contentColor = MaterialTheme.colorScheme.primary
  Column(
      modifier =
          Modifier.size(PHOTO_TILE_SIZE)
              .clip(RoundedCornerShape(PHOTO_TILE_CORNER))
              .dashedOutline(borderColor, PHOTO_TILE_CORNER)
              .clickable(enabled = enabled, onClick = onClick)
              .testTag(C.Tag.create_listing_add_photo),
      verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
        painter = painterResource(R.drawable.ic_camera),
        contentDescription = null,
        tint = contentColor,
    )
    Text(
        text = stringResource(R.string.create_listing_add_photo),
        style = MaterialTheme.typography.labelMedium,
        color = contentColor,
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun PhotosCardPreview() {
  val uiState = CreateListingUiState(photos = List(2) { "" })
  PolyLoopTheme {
    PhotosCard(
        photos = uiState.photos,
        canAddPhoto = uiState.canAddPhoto,
        missingPhotos = uiState.missingPhotos,
        showError = false,
        isPublishing = false,
        onAddPhoto = {},
        onRemovePhoto = {},
        onMovePhoto = { _, _ -> },
    )
  }
}
