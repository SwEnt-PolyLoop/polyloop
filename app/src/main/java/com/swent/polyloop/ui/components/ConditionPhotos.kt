// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import com.swent.polyloop.R
import com.swent.polyloop.model.dispute.PhotoRole
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.resources.C
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How the time a condition photo was taken is shown, e.g. "14:02". */
internal val PHOTO_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * A condition photo as Dispute and Admin review show it: its [phase], who took it ([role]), its
 * download [url], and when it was taken, or null when that is not known.
 */
data class ConditionPhoto(
    val phase: HandoverPhase,
    val role: PhotoRole,
    val url: String,
    val takenAt: Instant? = null,
)

/** The four photo groups, in the order they are shown, with their labels. */
private val GROUPS =
    listOf(
        Triple(HandoverPhase.PICKUP, PhotoRole.LENDER, R.string.condition_photos_lender_pickup),
        Triple(HandoverPhase.PICKUP, PhotoRole.BORROWER, R.string.condition_photos_borrower_pickup),
        Triple(HandoverPhase.RETURN, PhotoRole.LENDER, R.string.condition_photos_lender_return),
        Triple(HandoverPhase.RETURN, PhotoRole.BORROWER, R.string.condition_photos_borrower_return),
    )

/**
 * Both parties' [photos] in four groups stacked: the lender's pickup photos, the borrower's, then
 * the same at return. A group without photos says "No photos". Each photo shows its time in [zone]
 * under it when known; tapping one calls [onPhoto].
 */
@Composable
fun ConditionPhotoGroups(
    photos: List<ConditionPhoto>,
    zone: ZoneId = ZoneId.systemDefault(),
    onPhoto: (ConditionPhoto) -> Unit,
) {
  Column(
      verticalArrangement =
          Arrangement.spacedBy(dimensionResource(R.dimen.condition_photos_group_spacing))
  ) {
    GROUPS.forEach { (phase, role, label) ->
      PhotoGroup(
          key = "${phase.name}_${role.name}",
          label = stringResource(label),
          photos = photos.filter { it.phase == phase && it.role == role },
          zone = zone,
          onPhoto = onPhoto,
      )
    }
  }
}

/**
 * "Pickup · 14:02" or "Return · 16:31", the label of a photo of [phase] taken at [takenAt], in
 * [zone], shown full screen; null when the time is not known.
 */
@Composable
fun conditionPhotoLabel(phase: HandoverPhase, takenAt: Instant?, zone: ZoneId): String? =
    takenAt?.let {
      stringResource(
          if (phase == HandoverPhase.PICKUP) R.string.photo_label_pickup
          else R.string.photo_label_return,
          PHOTO_TIME.format(it.atZone(zone)),
      )
    }

@Composable
private fun PhotoGroup(
    key: String,
    label: String,
    photos: List<ConditionPhoto>,
    zone: ZoneId,
    onPhoto: (ConditionPhoto) -> Unit,
) {
  val spacing = dimensionResource(R.dimen.condition_photos_spacing)
  Column(
      modifier = Modifier.testTag(C.Tag.condition_photos_group_ + key),
      verticalArrangement = Arrangement.spacedBy(spacing),
  ) {
    Text(text = label, style = MaterialTheme.typography.titleSmall)
    if (photos.isEmpty()) {
      Text(
          text = stringResource(R.string.condition_photos_none),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.condition_photos_no_photos),
      )
    } else {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(spacing)) {
        itemsIndexed(photos) { index, photo ->
          Thumbnail(
              photo = photo,
              description = stringResource(R.string.condition_photos_description, label, index + 1),
              zone = zone,
              tag = "${C.Tag.condition_photos_photo_}${key}_$index",
              onClick = { onPhoto(photo) },
          )
        }
      }
    }
  }
}

/** [photo] cropped to a rounded square, with its time under it when known. */
@Composable
private fun Thumbnail(
    photo: ConditionPhoto,
    description: String,
    zone: ZoneId,
    tag: String,
    onClick: () -> Unit,
) {
  val size = dimensionResource(R.dimen.condition_photos_size)
  Column(
      modifier = Modifier.width(size),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement =
          Arrangement.spacedBy(dimensionResource(R.dimen.condition_photos_time_spacing)),
  ) {
    AsyncImage(
        model = photo.url,
        contentDescription = description,
        contentScale = ContentScale.Crop,
        modifier =
            Modifier.size(size)
                .clip(RoundedCornerShape(dimensionResource(R.dimen.condition_photos_corner)))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onClick)
                .testTag(tag),
    )
    photo.takenAt?.let {
      Text(
          text = PHOTO_TIME.format(it.atZone(zone)),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
