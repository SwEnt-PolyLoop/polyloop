// Made with Claude.

package com.swent.polyloop.ui.handover

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.swent.polyloop.R
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.handover.PhotoSync
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ListingPhoto
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.dashedOutline
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.createlisting.CameraPermissionMessage
import com.swent.polyloop.ui.createlisting.PolyLoopCamera
import com.swent.polyloop.ui.theme.PolyLoopTheme
import com.swent.polyloop.ui.theme.PositiveGreen
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The Handover screen of one rental, backed by [viewModel]. An empty tile asks for the camera
 * permission, then opens the in-app camera for one photo, which [viewModel] uploads. "Scan QR code"
 * opens Google's scanner and gives the code read to [viewModel].
 */
@Composable
fun HandoverScreen(viewModel: HandoverViewModel) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var cameraPermissionGranted by rememberSaveable { mutableStateOf<Boolean?>(null) }
  val cameraPermissionLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraPermissionGranted = granted
        if (granted) viewModel.openCamera()
      }
  // Back on screen, an unknown server day is read again, in case the server failed to answer.
  LifecycleStartEffect(viewModel) {
    viewModel.retryServerToday()
    onStopOrDispose {}
  }
  HandoverContent(
      uiState = uiState,
      onRetry = viewModel::retry,
      onAddPhoto = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
      onRetryUpload = viewModel::retryUpload,
      onRetryServerToday = viewModel::retryServerToday,
      cameraPermissionGranted = cameraPermissionGranted,
      // The camera closes by itself once the photo's flash is over.
      onPhotoTaken = viewModel::addPhoto,
      onCloseCamera = viewModel::closeCamera,
      onCaptureFailed = viewModel::onCaptureFailed,
      onScan = { scanQrCode(context, viewModel::onCodeScanned, viewModel::onScannerFailed) },
      onArmCheck = viewModel::armCheck,
      onSendCheck = viewModel::sendCheck,
      onDisarmCheck = viewModel::disarmCheck,
  )
}

/**
 * The Handover screen drawn from [uiState]: a spinner while loading, an error with Retry, a missing
 * rental, a rental that takes no photos, the pickup or the return, the lender's check of the
 * returned item, or the borrower waiting for it. [onAddPhoto] is called when an empty photo tile is
 * tapped, [onRetryUpload] when the photo that failed to upload is, and [onRetryServerToday] when
 * "Retry" is tapped under the note asking to connect; photo times are shown in [zone]. While
 * [HandoverUiState.isCameraOpen], the in-app camera fills the screen for one photo, given to
 * [onPhotoTaken], or to [onCaptureFailed] if the shot fails, and [onCloseCamera] closes it;
 * [cameraPermissionGranted] false shows how to allow the camera. [onScan] is called when "Scan QR
 * code" is pressed. On the lender's check, tapping an answer gives it to [onArmCheck], sliding the
 * armed one calls [onSendCheck], and its cancel button or Back calls [onDisarmCheck].
 */
@Composable
fun HandoverContent(
    uiState: HandoverUiState,
    onRetry: () -> Unit,
    onAddPhoto: () -> Unit,
    onRetryUpload: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryServerToday: () -> Unit = {},
    cameraPermissionGranted: Boolean? = null,
    onPhotoTaken: (uri: String) -> Unit = {},
    onCloseCamera: () -> Unit = {},
    onCaptureFailed: (uri: String) -> Unit = {},
    onScan: () -> Unit = {},
    onArmCheck: (ReturnCheck) -> Unit = {},
    onSendCheck: () -> Unit = {},
    onDisarmCheck: () -> Unit = {},
    zone: ZoneId = ZoneId.systemDefault(),
) {
  // The photo shown full screen after a tap, by id; null when none is.
  var enlargedId by rememberSaveable { mutableStateOf<String?>(null) }
  // Leaving would cancel the upload, the scan or the lender's answer being sent and lose its result
  // (the server may still apply it), so Back waits for it to end.
  BackHandler(
      enabled = uiState.isUploading || uiState.isSendingScan || uiState.sendingCheck != null
  ) {}
  // Back first disarms the lender's armed answer, so it is never a trap.
  BackHandler(enabled = uiState.armedCheck != null, onBack = onDisarmCheck)
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.handover_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when {
        uiState.isLoading ->
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).testTag(C.Tag.handover_loading)
            )
        uiState.loadFailed ->
            Column(
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              CenteredMessage(R.string.handover_error, C.Tag.handover_error)
              Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.handover_retry_button)) {
                Text(stringResource(R.string.handover_retry))
              }
            }
        uiState.notFound ->
            CenteredMessage(
                R.string.handover_not_found,
                C.Tag.handover_not_found,
                Modifier.align(Alignment.Center),
            )
        uiState.isReturnCheck ->
            ReturnCheckContent(
                uiState,
                zone,
                onPhotoClick = { enlargedId = it },
                onRetryPhotos = onRetry,
                onArmCheck = onArmCheck,
                onSendCheck = onSendCheck,
                onDisarmCheck = onDisarmCheck,
            )
        uiState.isReturned -> WaitingForCheckContent(uiState)
        uiState.phase == null ->
            CenteredMessage(
                R.string.handover_nothing,
                C.Tag.handover_nothing,
                Modifier.align(Alignment.Center),
            )
        else ->
            Column(modifier = Modifier.fillMaxSize()) {
              Column(
                  modifier =
                      Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                  verticalArrangement = Arrangement.spacedBy(16.dp),
              ) {
                HandoverHeader(uiState)
                // Nothing while the server's day is read: asking to connect would be wrong online.
                if (!uiState.isHandoverDay && !uiState.isReadingServerToday) {
                  NotHandoverDayNote(uiState, onRetryServerToday)
                }
                PhotosCard(
                    uiState,
                    zone,
                    onAddPhoto,
                    onRetryUpload,
                    onPhotoClick = { enlargedId = it },
                    onRetryPhotos = onRetry,
                )
                // Both phases have a code: the person giving the item shows it, the one receiving
                // it scans. Off the handover day, and at midnight while the new day is read (the
                // return days have no end, so the cards come back once it is), neither card is
                // shown, except for a scan sent before midnight, which keeps its card for its
                // answer (the ViewModel clears older messages at midnight), and a pickup scan
                // still in the queue, which the server accepts until the end of the next day.
                if (
                    (uiState.isHandoverDay && !uiState.isDayOver) ||
                        uiState.isSendingScan ||
                        uiState.scanConfirmed ||
                        uiState.scanQueued ||
                        uiState.scanError != null
                ) {
                  if (uiState.showsCode) ShowCodeCard(uiState, onRetry)
                  else ScanCodeCard(uiState, onScan, onRetry)
                }
                CameraPermissionMessage(cameraPermissionGranted)
              }
              DepositFooter(uiState.deposit, uiState.depositHeld, uiState.isLender)
            }
      }
    }
  }
  (uiState.photos + uiState.pickupPhotos)
      .find { it.id == enlargedId }
      ?.let { PhotoViewer(it, zone, onClose = { enlargedId = null }) }
  if (uiState.isCameraOpen) {
    // Its own window, so the camera covers the whole screen, the top bar too; Back closes it.
    Dialog(
        onDismissRequest = onCloseCamera,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
      PolyLoopCamera(
          photoCount = 0,
          onPhotoTaken = onPhotoTaken,
          onClose = onCloseCamera,
          onCaptureFailed = onCaptureFailed,
          maxPhotos = 1,
          // The photo waiting for a retry is still needed, however old.
          keepPhotos = listOfNotNull(uiState.failedPhotoUri),
      )
    }
  }
}

@Composable
private fun CenteredMessage(@StringRes text: Int, tag: String, modifier: Modifier = Modifier) {
  Text(
      text = stringResource(text),
      style = MaterialTheme.typography.bodyLarge,
      textAlign = TextAlign.Center,
      modifier = modifier.padding(16.dp).testTag(tag),
  )
}

/** "Pickup" or "Return" with the role pill on the same row, then the item and the other person. */
@Composable
internal fun HandoverHeader(uiState: HandoverUiState) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
          text =
              stringResource(
                  if (uiState.phase == HandoverPhase.PICKUP) R.string.handover_pickup_title
                  else R.string.handover_return_title
              ),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.handover_title),
      )
      RolePill(isLender = uiState.isLender)
    }
    Text(
        text = uiState.itemTitle,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.testTag(C.Tag.handover_item),
    )
    Text(
        text =
            otherPersonLine(
                isLender = uiState.isLender,
                isPickup = uiState.phase == HandoverPhase.PICKUP,
                name = uiState.otherPersonName,
            ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(C.Tag.handover_other_person),
    )
  }
}

/** "You lend" or "You borrow", in red on a light red pill. */
@Composable
private fun RolePill(isLender: Boolean) {
  val red = MaterialTheme.colorScheme.primary
  Surface(
      shape = CircleShape,
      color = red.copy(alpha = 0.12f),
      contentColor = red,
  ) {
    Text(
        text =
            stringResource(
                if (isLender) R.string.handover_you_lend else R.string.handover_you_borrow
            ),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier =
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp).testTag(C.Tag.handover_role_pill),
    )
  }
}

/**
 * Who the item goes to or comes from: at pickup "with <borrower>" for the lender and "from
 * <lender>" for the borrower, at return "from <borrower>" for the lender and "to <lender>" for the
 * borrower, or the other person's role for a blank name.
 */
@Composable
private fun otherPersonLine(isLender: Boolean, isPickup: Boolean, name: String): String {
  val known = name.isNotBlank()
  return when {
    isPickup && isLender && known -> stringResource(R.string.handover_with, name)
    isPickup && isLender -> stringResource(R.string.handover_with_the_borrower)
    !isPickup && !isLender && known -> stringResource(R.string.handover_to, name)
    !isPickup && !isLender -> stringResource(R.string.handover_to_the_lender)
    known -> stringResource(R.string.handover_from, name)
    isLender -> stringResource(R.string.handover_from_the_borrower)
    else -> stringResource(R.string.handover_from_the_lender)
  }
}

private val TILE_CORNER = 12.dp
private const val TILES_PER_ROW = 4
private val PHOTO_TIME = DateTimeFormatter.ofPattern("HH:mm")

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
private fun PhotosCard(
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
      PhotosLoadError(onRetryPhotos)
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
 * A white card with rounded corners holding [content] in a column, its rows [spacing] apart: the
 * photos card here, and the cards of the return check.
 */
@Composable
internal fun HandoverCard(
    modifier: Modifier = Modifier,
    spacing: Dp = dimensionResource(R.dimen.handover_card_spacing),
    content: @Composable ColumnScope.() -> Unit,
) {
  Surface(
      shape = RoundedCornerShape(dimensionResource(R.dimen.handover_card_corner)),
      color = MaterialTheme.colorScheme.surface,
      modifier = modifier.fillMaxWidth(),
  ) {
    Column(
        modifier = Modifier.padding(dimensionResource(R.dimen.handover_card_padding)),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
      content()
    }
  }
}

/** The text [forReturn] at return, otherwise [pickup]. */
@Composable
internal fun phaseString(
    phase: HandoverPhase?,
    @StringRes pickup: Int,
    @StringRes forReturn: Int,
): String = stringResource(if (phase == HandoverPhase.RETURN) forReturn else pickup)

/** "The photos could not be loaded." in red, then a Retry button calling [onRetry]. */
@Composable
internal fun PhotosLoadError(onRetry: () -> Unit) {
  Text(
      text = stringResource(R.string.handover_photos_error),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.error,
      modifier = Modifier.testTag(C.Tag.handover_photos_error),
  )
  OutlinedButton(
      onClick = onRetry,
      modifier = Modifier.testTag(C.Tag.handover_photos_retry_button),
  ) {
    Text(stringResource(R.string.handover_retry))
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

/**
 * "Pickup is on 15 Oct", or "Return is on 18 Oct" before the return day: photos can only be taken
 * on the pickup day, and from the return day on, by the server's clock. When the server's day is
 * unknown, asks to connect instead of falling back on the phone's date, with "Retry"
 * ([onRetryServerToday]) in case the server failed to answer while online; it is disabled offline,
 * where coming back online reads the day.
 */
@Composable
private fun NotHandoverDayNote(uiState: HandoverUiState, onRetryServerToday: () -> Unit) {
  val note = if (uiState.phase == HandoverPhase.PICKUP) PICKUP_DAY_NOTE else RETURN_DAY_NOTE
  val isDayUnknown = uiState.serverToday == null
  val day = note.day(uiState)
  Text(
      text =
          if (isDayUnknown) stringResource(note.needsConnection)
          else stringResource(note.notTheDay, day?.let { formatDay(it) } ?: ""),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag(if (isDayUnknown) note.needsConnectionTag else note.notTheDayTag),
  )
  if (isDayUnknown) {
    OutlinedButton(
        onClick = onRetryServerToday,
        enabled = !uiState.isOffline,
        modifier = Modifier.testTag(note.retryTag),
    ) {
      Text(stringResource(R.string.handover_retry))
    }
  }
}

/**
 * The texts and tags of [NotHandoverDayNote] for one phase: [notTheDay] names the [day] photos can
 * be taken on, [needsConnection] asks to connect when the server's day is unknown.
 */
private class DayNote(
    val day: (HandoverUiState) -> LocalDate?,
    @StringRes val notTheDay: Int,
    val notTheDayTag: String,
    @StringRes val needsConnection: Int,
    val needsConnectionTag: String,
    val retryTag: String,
)

private val PICKUP_DAY_NOTE =
    DayNote(
        { it.pickupDate },
        R.string.handover_not_pickup_day,
        C.Tag.handover_not_pickup_day,
        R.string.handover_pickup_needs_connection,
        C.Tag.handover_pickup_needs_connection,
        C.Tag.handover_pickup_day_retry,
    )

private val RETURN_DAY_NOTE =
    DayNote(
        { it.returnDate },
        R.string.handover_not_return_day,
        C.Tag.handover_not_return_day,
        R.string.handover_return_needs_connection,
        C.Tag.handover_return_needs_connection,
        C.Tag.handover_return_day_retry,
    )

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

/**
 * [photo] full screen on black, whole (not cropped), with "Pickup · 14:02" or "Return · 16:31"; ✕
 * or Back closes it.
 */
@Composable
private fun PhotoViewer(photo: HandoverPhoto, zone: ZoneId, onClose: () -> Unit) {
  val label =
      stringResource(
          if (photo.phase == HandoverPhase.PICKUP) R.string.handover_photo_label
          else R.string.handover_return_photo_label,
          PHOTO_TIME.format(photo.takenAt.atZone(zone)),
      )
  Dialog(
      onDismissRequest = onClose,
      properties =
          DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
  ) {
    Box(
        modifier =
            Modifier.fillMaxSize().background(Color.Black).testTag(C.Tag.handover_photo_viewer)
    ) {
      AsyncImage(
          model = photo.url,
          contentDescription = label,
          contentScale = ContentScale.Fit,
          modifier = Modifier.fillMaxSize(),
      )
      IconButton(
          onClick = onClose,
          modifier =
              Modifier.align(Alignment.TopEnd)
                  .safeDrawingPadding()
                  .padding(8.dp)
                  .testTag(C.Tag.handover_photo_viewer_close),
      ) {
        Icon(
            Icons.Default.Close,
            contentDescription = stringResource(R.string.handover_close_photo),
            tint = Color.White,
        )
      }
      Text(
          text = label,
          style = MaterialTheme.typography.bodyMedium,
          color = Color.White,
          modifier =
              Modifier.align(Alignment.BottomCenter)
                  .safeDrawingPadding()
                  .padding(16.dp)
                  .testTag(C.Tag.handover_photo_viewer_label),
      )
    }
  }
}

/**
 * The deposit held since acceptance, pinned under the scrolling content, then its amount (Figma
 * frames 14 to 17). [isLender] picks the label: true for the lender ("Deposit held"), false for the
 * borrower ("Your deposit, held"), unless [released]: the lender's "Item is fine" was applied,
 * which released it to the borrower ("Deposit released"). The amount is [held], what is left once
 * late fees are taken from [deposit], which is also what goes back. A [deposit] of 0 shows "—": an
 * accepted deposit is at least 1, so 0 means it is not known.
 */
@Composable
internal fun DepositFooter(deposit: Int, held: Int, isLender: Boolean, released: Boolean = false) {
  Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
          text =
              stringResource(
                  when {
                    released -> R.string.handover_deposit_released
                    isLender -> R.string.handover_deposit_held_lender
                    else -> R.string.handover_deposit_held_borrower
                  }
              ),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f).testTag(C.Tag.handover_deposit_label),
      )
      Text(
          text =
              if (deposit > 0) stringResource(R.string.handover_deposit_amount, held)
              else stringResource(R.string.handover_deposit_unknown),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.handover_deposit),
      )
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun HandoverPreview() {
  val photos =
      List(2) {
        HandoverPhoto("p$it", "u1", HandoverPhase.PICKUP, Instant.parse("2026-10-06T12:02:00Z"), "")
      }
  PolyLoopTheme {
    HandoverContent(
        uiState =
            HandoverUiState(
                isLoading = false,
                itemTitle = "Camping tent, 2 people",
                otherPersonName = "Mara",
                phase = HandoverPhase.PICKUP,
                pickupDate = LocalDate.of(2026, 10, 6),
                serverToday = LocalDate.of(2026, 10, 6),
                photos = photos,
            ),
        onRetry = {},
        onAddPhoto = {},
        onRetryUpload = {},
    )
  }
}
