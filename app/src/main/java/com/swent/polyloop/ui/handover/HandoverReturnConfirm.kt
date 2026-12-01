// Made with Claude.

package com.swent.polyloop.ui.handover

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.swent.polyloop.R
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import com.swent.polyloop.ui.theme.PositiveGreen
import java.time.Instant
import java.time.ZoneId

/**
 * The lender's check of the returned item (Figma 17, 17a–17c): the header, that the return was
 * scanned, their pickup and return photos side by side, and "Item is fine" or "Flag damage" over
 * the deposit footer. Tapping an answer gives it to [onArmCheck]; sliding the armed one calls
 * [onSendCheck], and its cancel button [onDisarmCheck]. Tapping a photo gives its id to
 * [onPhotoClick]; [onRetryPhotos] loads the photos again after they failed to load.
 */
@Composable
internal fun ReturnCheckContent(
    uiState: HandoverUiState,
    zone: ZoneId,
    onPhotoClick: (id: String) -> Unit,
    onRetryPhotos: () -> Unit,
    onArmCheck: (ReturnCheck) -> Unit,
    onSendCheck: () -> Unit,
    onDisarmCheck: () -> Unit,
) {
  ReturnedScaffold(uiState, Modifier.testTag(C.Tag.handover_return_check)) {
    ReturnScannedCard(uiState)
    BeforeAfterCard(uiState, zone, onPhotoClick, onRetryPhotos)
    CheckButtons(uiState, onArmCheck, onSendCheck, onDisarmCheck)
  }
}

/**
 * What the borrower sees once the return is scanned: the header, then that the lender checks the
 * item against the pickup photos, and the deposit footer.
 */
@Composable
internal fun WaitingForCheckContent(uiState: HandoverUiState) {
  ReturnedScaffold(uiState) {
    HandoverCard {
      Text(
          text =
              if (uiState.otherPersonName.isBlank()) {
                stringResource(R.string.handover_waiting_check_no_name)
              } else {
                stringResource(R.string.handover_waiting_check, uiState.otherPersonName)
              },
          style = MaterialTheme.typography.bodyLarge,
          modifier = Modifier.testTag(C.Tag.handover_waiting_check),
      )
    }
  }
}

/**
 * The header and [content] scrolling over the deposit footer pinned at the bottom, which says the
 * deposit was released once the lender's "Item is fine" was applied.
 */
@Composable
private fun ReturnedScaffold(
    uiState: HandoverUiState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
  Column(modifier = modifier.fillMaxSize()) {
    Column(
        modifier =
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(dimensionResource(R.dimen.handover_check_padding)),
        verticalArrangement =
            Arrangement.spacedBy(dimensionResource(R.dimen.handover_check_spacing)),
    ) {
      HandoverHeader(uiState)
      content()
    }
    DepositFooter(
        uiState.deposit,
        uiState.depositHeld,
        uiState.isLender,
        released = uiState.checkSent == ReturnCheck.ITEM_FINE,
    )
  }
}

/**
 * A green check with "Return scanned" and "The deposit stays held until you decide.", or, once the
 * lender's answer was applied (see [HandoverUiState.checkSent]), that the deposit was released to
 * the borrower or stays held until the dispute is settled. The time of the scan is not shown until
 * rentals store it.
 */
@Composable
private fun ReturnScannedCard(uiState: HandoverUiState) {
  HandoverCard {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement =
            Arrangement.spacedBy(dimensionResource(R.dimen.handover_check_icon_spacing)),
    ) {
      Surface(
          shape = CircleShape,
          color = PositiveGreen.copy(alpha = 0.12f),
          contentColor = PositiveGreen,
          modifier = Modifier.size(dimensionResource(R.dimen.handover_check_icon_size)),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(Icons.Default.Check, contentDescription = null)
        }
      }
      Column {
        Text(
            text = stringResource(R.string.handover_return_scanned),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(C.Tag.handover_return_scanned),
        )
        val subtitle =
            when {
              uiState.checkSent == null -> stringResource(R.string.handover_deposit_stays_held)
              uiState.checkSent == ReturnCheck.DAMAGE_FLAGGED ->
                  stringResource(R.string.handover_deposit_held_until_settled)
              uiState.otherPersonName.isBlank() ->
                  stringResource(R.string.handover_deposit_released_to_no_name)
              else -> stringResource(R.string.handover_deposit_released_to, uiState.otherPersonName)
            }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(C.Tag.handover_return_subtitle),
        )
      }
    }
  }
}

/**
 * "Before and after": the lender's pickup photos, then their return photos, 4 per row; a spinner
 * until both are read, or an error with Retry when they could not be loaded.
 */
@Composable
private fun BeforeAfterCard(
    uiState: HandoverUiState,
    zone: ZoneId,
    onPhotoClick: (id: String) -> Unit,
    onRetryPhotos: () -> Unit,
) {
  HandoverCard {
    Text(
        text = stringResource(R.string.handover_before_after),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
    )
    when {
      uiState.photosFailed -> PhotosLoadError(onRetryPhotos)
      // "No photos" before they are read would tell the lender they took none.
      uiState.isLoadingPhotos ->
          CircularProgressIndicator(
              modifier =
                  Modifier.align(Alignment.CenterHorizontally)
                      .testTag(C.Tag.handover_check_photos_loading)
          )
      else -> {
        PhotoSection(
            R.string.handover_pickup_title,
            uiState.pickupPhotos,
            zone,
            onPhotoClick,
            C.Tag.handover_before_photo,
            C.Tag.handover_no_before_photos,
        )
        PhotoSection(
            R.string.handover_return_title,
            uiState.photos,
            zone,
            onPhotoClick,
            C.Tag.handover_after_photo,
            C.Tag.handover_no_after_photos,
        )
      }
    }
  }
}

/**
 * The [label] "Pickup" or "Return", in capitals, then [photos] tagged [photoTag], or "No photos"
 * tagged [emptyTag] when there are none.
 */
@Composable
private fun PhotoSection(
    @StringRes label: Int,
    photos: List<HandoverPhoto>,
    zone: ZoneId,
    onPhotoClick: (id: String) -> Unit,
    photoTag: String,
    emptyTag: String,
) {
  Text(
      text = stringResource(label).uppercase(),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  if (photos.isEmpty()) {
    Text(
        text = stringResource(R.string.handover_no_photos),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(emptyTag),
    )
  } else {
    TileGrid(
        photos.map { photo ->
          { PhotoTile(photo, zone, onClick = { onPhotoClick(photo.id) }, tag = photoTag) }
        },
    )
  }
}

/**
 * "Is the item in the same condition?", then "Item is fine" and "Flag damage", each with what it
 * does, and under the one that failed, why (see [CheckAnswer]).
 */
@Composable
private fun CheckButtons(
    uiState: HandoverUiState,
    onArmCheck: (ReturnCheck) -> Unit,
    onSendCheck: () -> Unit,
    onDisarmCheck: () -> Unit,
) {
  Column(
      verticalArrangement =
          Arrangement.spacedBy(dimensionResource(R.dimen.handover_check_button_spacing))
  ) {
    Text(
        text = stringResource(R.string.handover_same_condition),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
    )
    ReturnCheck.entries.forEach { answer ->
      CheckAnswer(answer, uiState, { onArmCheck(answer) }, onSendCheck, onDisarmCheck)
    }
  }
}

/**
 * The button of the lender's [answer], tapped to arm it with [onArm]. Armed, it shows the slide
 * that calls [onSend], or [onDisarm] from its cancel button. While the answer is sent it spins, and
 * once applied (see [HandoverUiState.checkSent]) it says what it did ("Deposit released", "Dispute
 * opened"). Under it, the reason the answer was not sent, if it failed.
 */
@Composable
private fun CheckAnswer(
    answer: ReturnCheck,
    uiState: HandoverUiState,
    onArm: () -> Unit,
    onSend: () -> Unit,
    onDisarm: () -> Unit,
) {
  val isFine = answer == ReturnCheck.ITEM_FINE
  val title =
      stringResource(if (isFine) R.string.handover_item_fine else R.string.handover_flag_damage)
  val detail =
      stringResource(
          if (isFine) R.string.handover_item_fine_detail else R.string.handover_flag_damage_detail
      )
  val sent =
      stringResource(
          if (isFine) R.string.handover_deposit_released else R.string.handover_dispute_opened
      )
  val tag = if (isFine) C.Tag.handover_item_fine_button else C.Tag.handover_flag_damage_button
  val shape = RoundedCornerShape(dimensionResource(R.dimen.handover_check_button_corner))
  val colors = MaterialTheme.colorScheme
  // "Item is fine" is filled, "Flag damage" outlined (Figma 17).
  val container = if (isFine) colors.primary else Color.Transparent
  val content = if (isFine) colors.onPrimary else colors.secondary
  // The answer being sent or applied keeps its colours (Figma 17c), though it can no longer be
  // tapped; the other one is greyed out.
  val chosen = answer == uiState.sendingCheck || answer == uiState.checkSent
  val border =
      if (uiState.canSendCheck || chosen)
          BorderStroke(dimensionResource(R.dimen.handover_check_button_border), content)
      else ButtonDefaults.outlinedButtonBorder(enabled = false)
  // At least the same height in every state, so at the default font size the button does not
  // resize when armed, sent or sending.
  val modifier =
      Modifier.fillMaxWidth()
          .heightIn(min = dimensionResource(R.dimen.handover_check_button_height))
          .testTag(tag)
  when {
    uiState.armedCheck == answer ->
        Surface(
            shape = shape,
            color = container,
            contentColor = content,
            border = border.takeUnless { isFine },
            modifier = modifier,
        ) {
          SlideToConfirm(
              detail =
                  stringResource(
                      if (isFine) R.string.handover_item_fine_slide_detail
                      else R.string.handover_flag_damage_slide_detail
                  ),
              confirmLabel = stringResource(R.string.handover_slide_confirm, title),
              knobContentColor = if (isFine) colors.primary else colors.onSecondary,
              onConfirm = onSend,
              onCancel = onDisarm,
          )
        }
    isFine ->
        Button(
            onClick = onArm,
            enabled = uiState.canSendCheck,
            shape = shape,
            colors =
                if (chosen)
                    ButtonDefaults.buttonColors(
                        disabledContainerColor = container,
                        disabledContentColor = content,
                    )
                else ButtonDefaults.buttonColors(),
            modifier = modifier,
        ) {
          CheckButtonContent(answer, uiState, title, detail, sent)
        }
    else ->
        OutlinedButton(
            onClick = onArm,
            enabled = uiState.canSendCheck,
            shape = shape,
            border = border,
            colors =
                ButtonDefaults.outlinedButtonColors(
                    contentColor = content,
                    disabledContentColor =
                        if (chosen) content
                        else ButtonDefaults.outlinedButtonColors().disabledContentColor,
                ),
            modifier = modifier,
        ) {
          CheckButtonContent(answer, uiState, title, detail, sent)
        }
  }
  val error = uiState.failedCheck?.takeIf { it.answer == answer }?.error ?: return
  Text(
      text =
          stringResource(
              when (error) {
                CheckError.NOT_SENT -> R.string.handover_check_failed
                CheckError.RENTAL_CHANGED -> R.string.handover_check_rental_changed
              }
          ),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.error,
      modifier = Modifier.testTag(C.Tag.handover_check_error),
  )
}

/**
 * The content of the button of [answer]: a spinner while it is sent, which screen readers announce
 * as the answer being sent; [sent] once it was; otherwise its [title] above its [detail].
 */
@Composable
private fun CheckButtonContent(
    answer: ReturnCheck,
    uiState: HandoverUiState,
    title: String,
    detail: String,
    sent: String,
) {
  val padding =
      Modifier.padding(vertical = dimensionResource(R.dimen.handover_check_button_padding))
  when (answer) {
    uiState.sendingCheck -> {
      val sending = stringResource(R.string.handover_check_sending)
      CircularProgressIndicator(
          color = LocalContentColor.current,
          strokeWidth = dimensionResource(R.dimen.handover_check_spinner_stroke),
          modifier =
              Modifier.padding(dimensionResource(R.dimen.handover_check_button_padding))
                  .size(dimensionResource(R.dimen.handover_check_spinner_size))
                  .testTag(C.Tag.handover_check_progress)
                  .semantics { contentDescription = sending },
      )
    }
    uiState.checkSent ->
        Text(
            text = sent,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = padding,
        )
    else ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = padding) {
          Text(
              text = title,
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
          )
          Text(
              text = detail,
              style = MaterialTheme.typography.bodyMedium,
              textAlign = TextAlign.Center,
          )
        }
  }
}

@Preview(showBackground = true)
@Composable
private fun ReturnCheckPreview() {
  fun photos(phase: HandoverPhase) =
      List(3) { HandoverPhoto("$phase$it", phase, Instant.parse("2026-10-06T12:02:00Z"), "") }
  PolyLoopTheme {
    HandoverContent(
        uiState =
            HandoverUiState(
                isLoading = false,
                isLender = true,
                itemTitle = "Camping tent, 2 people",
                otherPersonName = "Borrower",
                isReturned = true,
                deposit = 150,
                photos = photos(HandoverPhase.RETURN),
                pickupPhotos = photos(HandoverPhase.PICKUP),
            ),
        onRetry = {},
        onAddPhoto = {},
        onRetryUpload = {},
    )
  }
}
