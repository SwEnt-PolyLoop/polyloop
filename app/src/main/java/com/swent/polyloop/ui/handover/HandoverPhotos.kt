// Made with Claude.

package com.swent.polyloop.ui.handover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.polyloop.R
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.handover.PhotoSync
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ListingPhoto
import com.swent.polyloop.ui.components.PhotosLoadError
import com.swent.polyloop.ui.components.dashedOutline
import com.swent.polyloop.ui.theme.PositiveGreen
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TILE_CORNER = 12.dp
private const val TILES_PER_ROW = 4
internal val PHOTO_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * How many dashed camera tiles follow the [shownCount] photos (uploaded, uploading or failed):
 * enough to reach the 3 needed, and at least one while another photo fits. None outside the
 * handover day, when no photo can be added.
 */
internal fun emptyTileCount(shownCount: Int, isHandoverDay: Boolean): Int =
    if (!isHandoverDay || shownCount >= HandoverPhoto.MAX_PHOTOS) 0
    else maxOf(HandoverPhoto.MIN_PHOTOS - shownCount, 1)

/**
 * The "Condition photos" card: the user's photos, oldest first, the one uploading or whose upload
 * failed, then the dashed camera tiles, and whether enough photos were taken.
 */
@Composable
internal fun PhotosCard(
    uiState: HandoverUiState,
    zone: ZoneId,
    onAddPhoto: () -> Unit,
    onRetryUpload: () -> Unit,
    onPhotoClick: (id: String) -> Unit,
    onRetryPhotos: () -> Unit,
) {
  val photoTiles: List<@Composable () -> Unit> =
      uiState.photos.map { photo ->
        { PhotoTile(photo, zone, onClick = { onPhotoClick(photo.id) }) }
      }
  val pendingTiles: List<@Composable () -> Unit> = buildList {
    if (uiState.isUploading) add { UploadingTile() }
    uiState.failedPhotoUri?.let { add { FailedTile(it, onRetryUpload) } }
  }
  val shownCount = photoTiles.size + pendingTiles.size
  // No camera tile while a photo has failed: it must be uploaded again before the next one.
  val cameraTileCount =
      if (uiState.failedPhotoUri != null) 0 else emptyTileCount(shownCount, uiState.isHandoverDay)
  val emptyTiles: List<@Composable () -> Unit> =
      List(cameraTileCount) { { EmptyTile(enabled = uiState.canAddPhoto, onClick = onAddPhoto) } }
  HandoverCard(
      modifier = Modifier.testTag(C.Tag.handover_photos_card),
      spacing = dimensionResource(R.dimen.handover_photos_card_spacing),
  ) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
          text = stringResource(R.string.handover_photos_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.handover_photos_title),
      )
      Text(
          text =
              stringResource(
                  R.string.handover_photos_range,
                  HandoverPhoto.MIN_PHOTOS,
                  HandoverPhoto.MAX_PHOTOS,
              ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.handover_photos_range),
      )
    }
    if (uiState.photosFailed) {
      PhotosLoadError(stringResource(R.string.handover_photos_error), onRetryPhotos)
    } else {
      TileGrid(photoTiles + pendingTiles + emptyTiles)
      if (uiState.isHandoverDay) {
        val waitsOffline = uiState.isOffline && uiState.photos.any { it.sync == PhotoSync.WAITING }
        PhotosStatus(uiState.photosNeeded, uiState.phase, waitsOffline)
      }
      if (uiState.refusedPhotos > 0) RefusedPhotos(uiState.refusedPhotos)
    }
  }
}

/**
 * A green check with "Pickup photos done" or "Return photos done" ([phase]), saying they upload
 * once back online when some still wait offline ([waitsOffline]), or a red warning with how many
 * photos are missing.
 */
@Composable
private fun PhotosStatus(photosNeeded: Int, phase: HandoverPhase?, waitsOffline: Boolean) {
  val done = photosNeeded == 0
  val isPickup = phase == HandoverPhase.PICKUP
  val doneText =
      when {
        waitsOffline && isPickup -> R.string.handover_photos_done_offline
        waitsOffline -> R.string.handover_return_photos_done_offline
        isPickup -> R.string.handover_photos_done
        else -> R.string.handover_return_photos_done
      }
  StatusLine(
      text =
          if (done) stringResource(doneText)
          else pluralStringResource(R.plurals.handover_photos_missing, photosNeeded, photosNeeded),
      icon = if (done) Icons.Default.CheckCircle else Icons.Default.Warning,
      color = if (done) PositiveGreen else MaterialTheme.colorScheme.error,
      tag = C.Tag.handover_photos_status,
  )
}

/** "1 photo couldn't be saved." in red: [count] photos the server refused, gone from the grid. */
@Composable
private fun RefusedPhotos(count: Int) =
    StatusLine(
        text = pluralStringResource(R.plurals.handover_photos_refused, count, count),
        icon = Icons.Default.Info,
        color = MaterialTheme.colorScheme.error,
        tag = C.Tag.handover_photos_refused,
    )

/** One line of the photos card: [icon] then [text], both in [color]; [tag] is the text's tag. */
@Composable
private fun StatusLine(text: String, icon: ImageVector, color: Color, tag: String) {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(18.dp),
    )
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.testTag(tag),
    )
  }
}

/** The tile of the photo being uploaded: a spinner in a dashed tile. */
@Composable
private fun UploadingTile() {
  Box(
      modifier =
          Modifier.fillMaxSize()
              .dashedOutline(MaterialTheme.colorScheme.outline, TILE_CORNER)
              .testTag(C.Tag.handover_uploading),
      contentAlignment = Alignment.Center,
  ) {
    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
  }
}

/** The photo at [uri] whose upload failed, dimmed with a retry icon; tapping it calls [onRetry]. */
@Composable
private fun FailedTile(uri: String, onRetry: () -> Unit) {
  Box(
      modifier =
          Modifier.fillMaxSize()
              .clip(RoundedCornerShape(TILE_CORNER))
              .clickable(onClick = onRetry)
              .testTag(C.Tag.handover_failed_photo),
      contentAlignment = Alignment.Center,
  ) {
    ListingPhoto(url = uri, contentDescription = null, modifier = Modifier.fillMaxSize())
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
    Icon(
        imageVector = Icons.Default.Refresh,
        contentDescription = stringResource(R.string.handover_upload_failed),
        tint = Color.White,
    )
  }
}

/** [tiles] as square tiles, [TILES_PER_ROW] per row; a short last row keeps the same tile size. */
@Composable
internal fun TileGrid(tiles: List<@Composable () -> Unit>) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    tiles.chunked(TILES_PER_ROW).forEach { row ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        row.forEach { tile -> Box(modifier = Modifier.weight(1f).aspectRatio(1f)) { tile() } }
        repeat(TILES_PER_ROW - row.size) { Spacer(modifier = Modifier.weight(1f)) }
      }
    }
  }
}

/**
 * A photo, cropped to fill its tile, with the time it was taken; tapping it calls [onClick]. [tag]
 * is its test tag.
 */
@Composable
internal fun PhotoTile(
    photo: HandoverPhoto,
    zone: ZoneId,
    onClick: () -> Unit,
    tag: String = C.Tag.handover_photo,
) {
  val time = PHOTO_TIME.format(photo.takenAt.atZone(zone))
  Box(
      modifier =
          Modifier.fillMaxSize()
              .clip(RoundedCornerShape(TILE_CORNER))
              .clickable(onClick = onClick)
              .testTag(tag)
  ) {
    ListingPhoto(
        url = photo.url,
        contentDescription =
            stringResource(
                if (photo.phase == HandoverPhase.PICKUP) R.string.handover_photo_description
                else R.string.handover_return_photo_description,
                time,
            ),
        modifier = Modifier.fillMaxSize(),
    )
    Text(
        text = time,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier =
            Modifier.align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
    // In the offline banner's colours, as the photo waits for the connection.
    if (photo.sync == PhotoSync.WAITING) {
      Text(
          text = stringResource(R.string.handover_photo_not_synced),
          // Smaller than the time below it, so it stays on one line on a 4-per-row tile.
          style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
          color = MaterialTheme.colorScheme.onTertiaryContainer,
          maxLines = 1,
          modifier =
              Modifier.align(Alignment.TopStart)
                  .padding(4.dp)
                  .background(
                      MaterialTheme.colorScheme.tertiaryContainer,
                      RoundedCornerShape(4.dp),
                  )
                  .padding(horizontal = 4.dp, vertical = 1.dp)
                  .testTag(C.Tag.handover_photo_not_synced),
      )
    }
  }
}

/** A dashed tile with a camera icon, which opens the in-app camera when [enabled]. */
@Composable
private fun EmptyTile(enabled: Boolean, onClick: () -> Unit) {
  Box(
      modifier =
          Modifier.fillMaxSize()
              .clip(RoundedCornerShape(TILE_CORNER))
              .dashedOutline(MaterialTheme.colorScheme.outline, TILE_CORNER)
              .clickable(enabled = enabled, onClick = onClick)
              .testTag(C.Tag.handover_add_photo),
      contentAlignment = Alignment.Center,
  ) {
    Icon(
        painter = painterResource(R.drawable.ic_camera),
        contentDescription = stringResource(R.string.handover_take_photo),
        tint = MaterialTheme.colorScheme.primary,
    )
  }
}
