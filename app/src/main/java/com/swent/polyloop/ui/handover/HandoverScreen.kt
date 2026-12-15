// Made with Claude.

package com.swent.polyloop.ui.handover

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.PhotoViewer
import com.swent.polyloop.ui.components.conditionPhotoLabel
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.createlisting.CameraPermissionMessage
import com.swent.polyloop.ui.createlisting.PolyLoopCamera
import com.swent.polyloop.ui.navigation.GuardLeaving
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The Handover screen of one rental, backed by [viewModel]. An empty tile asks for the camera
 * permission, then opens the in-app camera, whose photos [viewModel] uploads. "Scan QR code" opens
 * Google's scanner and gives the code read to [viewModel].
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
 * tapped, [onRetryUpload] with a photo that failed to be added when it is, and [onRetryServerToday]
 * when "Retry" is tapped under the note asking to connect; photo times are shown in [zone]. While
 * [HandoverUiState.isCameraOpen], the in-app camera fills the screen, each photo given to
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
    onRetryUpload: (uri: String) -> Unit,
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
  // Leaving would cancel the photos being added, the scan or the lender's answer being sent and
  // lose its result (the server may still apply it), so Back, the drawer's items and the top bar's
  // profile button wait for it to end.
  val waits = uiState.isUploading || uiState.isSendingScan || uiState.sendingCheck != null
  BackHandler(enabled = waits) {}
  GuardLeaving(enabled = waits) {}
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
      ?.let {
        PhotoViewer(
            it.url,
            conditionPhotoLabel(it.phase, PHOTO_TIME.format(it.takenAt.atZone(zone))),
            onClose = { enlargedId = null },
        )
      }
  if (uiState.isCameraOpen) {
    // Its own window, so the camera covers the whole screen, the top bar too; Back closes it.
    Dialog(
        onDismissRequest = onCloseCamera,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
      PolyLoopCamera(
          photoCount = uiState.photoCount,
          onPhotoTaken = onPhotoTaken,
          onClose = onCloseCamera,
          onCaptureFailed = onCaptureFailed,
          maxPhotos = HandoverPhoto.MAX_PHOTOS,
          // The photos not in the queue yet are still needed, however old.
          keepPhotos = (uiState.addingPhotos + uiState.failedPhotos).map { it.uri },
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
