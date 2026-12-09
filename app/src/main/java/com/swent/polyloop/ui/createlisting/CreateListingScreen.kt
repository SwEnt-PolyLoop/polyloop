// Made with Claude.

package com.swent.polyloop.ui.createlisting

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.DateRangePickerMode
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.PolyLoopDateRangePicker
import com.swent.polyloop.ui.navigation.GuardLeaving
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.LocalDate

private const val DESCRIPTION_MIN_LINES = 3

/**
 * The Create listing screen, showing the form held by [viewModel]: a new listing, or, when the
 * ViewModel edits one, the Edit listing form. [onListingPublished] gets the listing's id once it is
 * published or saved.
 *
 * Once the form has changes, leaving asks first, with Back ([onNavigateBack] leaves) and with the
 * app's drawer and top bar (through [GuardLeaving]): "Discard" leaves and the form is lost, "Keep
 * editing" stays. While publishing, they do nothing until it ends, so the upload is never cut.
 */
@Composable
fun CreateListingScreen(
    viewModel: CreateListingViewModel,
    onListingPublished: (listingId: String) -> Unit,
    modifier: Modifier = Modifier,
    onNavigateBack: () -> Unit = {},
    onGoToMyListings: () -> Unit = {},
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  // The navigation waiting for the user's answer; the dialog shows while it is set.
  var pendingLeave by remember { mutableStateOf<(() -> Unit)?>(null) }
  val guardsLeaving = uiState.leaveMode != LeaveMode.AT_ONCE
  BackHandler(enabled = guardsLeaving) {
    if (uiState.leaveMode == LeaveMode.ASK) pendingLeave = onNavigateBack
  }
  GuardLeaving(enabled = guardsLeaving) { leave ->
    if (uiState.leaveMode == LeaveMode.ASK) pendingLeave = leave
  }
  var cameraPermissionGranted by rememberSaveable { mutableStateOf<Boolean?>(null) }
  val cameraPermissionLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraPermissionGranted = granted
        if (granted) viewModel.openCamera()
      }
  CreateListingContent(
      uiState = uiState,
      onTitleChange = viewModel::onTitleChange,
      onDescriptionChange = viewModel::onDescriptionChange,
      onCategoryChange = viewModel::onCategoryChange,
      onPricePerDayChange = viewModel::onPricePerDayChange,
      onItemValueChange = viewModel::onItemValueChange,
      onPickupAddressChange = viewModel::onPickupAddressChange,
      onDropOffAddressChange = viewModel::onDropOffAddressChange,
      onPickDates = viewModel::openDatePicker,
      onConfirmDates = viewModel::selectDates,
      onDismissDatePicker = viewModel::dismissDatePicker,
      onAddPhoto = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
      onRemovePhoto = viewModel::onRemovePhoto,
      onPhotoTaken = viewModel::onPhotoTaken,
      onCloseCamera = viewModel::closeCamera,
      onCaptureFailed = viewModel::onCaptureFailed,
      onPublish = viewModel::onPublish,
      modifier = modifier,
      cameraPermissionGranted = cameraPermissionGranted,
      onListingPublished = { id ->
        onListingPublished(id)
        viewModel.onPublishedHandled()
      },
      onMovePhoto = viewModel::movePhoto,
      onRetry = viewModel::retry,
      isConfirmingLeave = pendingLeave != null,
      onKeepEditing = { pendingLeave = null },
      onDiscard = {
        val leave = pendingLeave
        pendingLeave = null
        leave?.invoke()
      },
      onGoToMyListings = onGoToMyListings,
  )
}

/**
 * Stateless Create listing content: the photos card, the form, and a pinned "Publish" button
 * ("Save" when editing). The app's top bar is drawn by the navigation scaffold, not here. When
 * editing, only a spinner shows while the listing loads, and an error with "Retry" ([onRetry]) if
 * it could not be loaded.
 *
 * Like the Sign-up / login screen, an empty required field shows its error only once
 * [CreateListingUiState.hasAttemptedPublish] is true, while a price or item value that is not a
 * whole number from 1 to Listing.MAX_AMOUNT, a price per day above the item value, and dates in the
 * wrong order or on the same day, show theirs right away. While the date picker is open, its sheet
 * is shown over the form, with [today] as the current date. While the camera is open,
 * [PolyLoopCamera] fills the whole screen in a full-screen dialog, over the form, the Publish bar
 * and the top bar; Back closes it. [cameraPermissionGranted] is the answer to the last camera
 * permission request, null if it was never asked; a refusal shows how to allow the camera.
 * [onCaptureFailed] receives the file of a shot that failed, to delete it. [onMovePhoto] receives
 * the index of a photo whose arrow was tapped and its new index. While the user's listing count is
 * read, and once they have Listing.MAX_LISTINGS_PER_USER listings, [ListingLimitContent] shows
 * instead of the form, its button calling [onGoToMyListings].
 */
@Composable
fun CreateListingContent(
    uiState: CreateListingUiState,
    onTitleChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onCategoryChange: (ListingCategory) -> Unit,
    onPricePerDayChange: (String) -> Unit,
    onItemValueChange: (String) -> Unit,
    onPickupAddressChange: (String) -> Unit,
    onDropOffAddressChange: (String) -> Unit,
    onPickDates: () -> Unit,
    onConfirmDates: (start: LocalDate, end: LocalDate) -> Unit,
    onDismissDatePicker: () -> Unit,
    onAddPhoto: () -> Unit,
    onRemovePhoto: (index: Int) -> Unit,
    onPhotoTaken: (uri: String) -> Unit,
    onCloseCamera: () -> Unit,
    onCaptureFailed: (uri: String) -> Unit,
    onPublish: () -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalToday.current,
    cameraPermissionGranted: Boolean? = null,
    onListingPublished: (listingId: String) -> Unit = {},
    onMovePhoto: (from: Int, to: Int) -> Unit = { _, _ -> },
    onRetry: () -> Unit = {},
    isConfirmingLeave: Boolean = false,
    onKeepEditing: () -> Unit = {},
    onDiscard: () -> Unit = {},
    onGoToMyListings: () -> Unit = {},
) {
  if (uiState.isCountLoading || uiState.isAtListingLimit) {
    ListingLimitContent(
        isCountLoading = uiState.isCountLoading,
        isOffline = uiState.isOffline,
        onGoToMyListings = onGoToMyListings,
        modifier = modifier,
    )
    return
  }
  LaunchedEffect(uiState.publishedListingId) { uiState.publishedListingId?.let(onListingPublished) }
  if (uiState.isLoading || uiState.loadFailed) {
    EditListingNotLoaded(
        loadFailed = uiState.loadFailed,
        isOffline = uiState.isOffline,
        onRetry = onRetry,
        modifier = modifier,
    )
    return
  }
  val attempted = uiState.hasAttemptedPublish
  val addressPlaceholder = stringResource(R.string.create_listing_address_placeholder)
  val pp = stringResource(R.string.create_listing_pp_suffix)
  val titleLabel = stringResource(R.string.create_listing_title_label)
  val categoryLabel = stringResource(R.string.create_listing_category_label)
  val descriptionLabel = stringResource(R.string.create_listing_description_label)
  val priceLabel = stringResource(R.string.create_listing_price_label)
  val itemValueLabel = stringResource(R.string.create_listing_item_value_label)
  val availabilityLabel = stringResource(R.string.create_listing_availability_label)
  val pickupLabel = stringResource(R.string.create_listing_pickup_label)
  val dropOffLabel = stringResource(R.string.create_listing_drop_off_label)
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.create_listing_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    Column(
        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
          text =
              stringResource(
                  if (uiState.isEditing) R.string.edit_listing_headline
                  else R.string.create_listing_headline
              ),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
      )
      PhotosCard(
          photos = uiState.photos,
          canAddPhoto = uiState.canAddPhoto,
          missingPhotos = uiState.missingPhotos,
          showError = attempted && !uiState.hasValidPhotoCount,
          isPublishing = uiState.isPublishing,
          onAddPhoto = onAddPhoto,
          onRemovePhoto = onRemovePhoto,
          onMovePhoto = onMovePhoto,
      )
      CameraPermissionMessage(cameraPermissionGranted)
      LabelledField(
          label = titleLabel,
          errorRes =
              if (uiState.isTitleTooLong) R.string.edit_listing_text_too_long
              else
                  requiredError(
                      uiState.isTitleBlank,
                      attempted,
                      R.string.create_listing_title_required,
                  ),
          errorTag = C.Tag.create_listing_title_error,
      ) { isError ->
        FormTextField(
            value = uiState.title,
            onValueChange = onTitleChange,
            isError = isError,
            label = titleLabel,
            tag = C.Tag.create_listing_title_field,
            maxLength = Listing.MAX_TITLE_LENGTH,
            counterTag = C.Tag.create_listing_title_counter,
        )
      }
      LabelledField(
          label = categoryLabel,
          errorRes =
              requiredError(
                  uiState.isCategoryMissing,
                  attempted,
                  R.string.create_listing_category_required,
              ),
          errorTag = C.Tag.create_listing_category_error,
      ) { isError ->
        CategoryDropdown(
            category = uiState.category,
            isError = isError,
            label = categoryLabel,
            onCategoryChange = onCategoryChange,
        )
      }
      LabelledField(
          label = descriptionLabel,
          errorRes =
              if (uiState.isDescriptionTooLong) R.string.edit_listing_text_too_long
              else
                  requiredError(
                      uiState.isDescriptionBlank,
                      attempted,
                      R.string.create_listing_description_required,
                  ),
          errorTag = C.Tag.create_listing_description_error,
      ) { isError ->
        FormTextField(
            value = uiState.description,
            onValueChange = onDescriptionChange,
            isError = isError,
            label = descriptionLabel,
            tag = C.Tag.create_listing_description_field,
            minLines = DESCRIPTION_MIN_LINES,
            maxLength = Listing.MAX_DESCRIPTION_LENGTH,
            counterTag = C.Tag.create_listing_description_counter,
        )
      }
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          LabelledField(
              label = priceLabel,
              errorRes = priceError(uiState),
              errorTag = C.Tag.create_listing_price_error,
              modifier = Modifier.weight(1f),
          ) { isError ->
            FormTextField(
                value = uiState.pricePerDay,
                onValueChange = onPricePerDayChange,
                isError = isError,
                label = priceLabel,
                tag = C.Tag.create_listing_price_field,
                keyboardType = KeyboardType.Number,
                suffix = pp,
            )
          }
          LabelledField(
              label = itemValueLabel,
              errorRes =
                  amountError(
                      uiState.itemValue,
                      uiState.isItemValueValid,
                      attempted,
                      R.string.create_listing_item_value_required,
                      R.string.create_listing_amount_invalid,
                  ),
              errorTag = C.Tag.create_listing_item_value_error,
              modifier = Modifier.weight(1f),
          ) { isError ->
            FormTextField(
                value = uiState.itemValue,
                onValueChange = onItemValueChange,
                isError = isError,
                label = itemValueLabel,
                tag = C.Tag.create_listing_item_value_field,
                keyboardType = KeyboardType.Number,
                suffix = pp,
            )
          }
        }
        HelperText(stringResource(R.string.create_listing_deposit_helper))
      }
      LabelledField(
          label = availabilityLabel,
          errorRes = availabilityError(uiState),
          errorTag = C.Tag.create_listing_availability_error,
          helperText =
              if (uiState.isEditing) stringResource(R.string.edit_listing_window_hint) else null,
      ) { isError ->
        AvailabilityField(
            from = uiState.availableFrom,
            to = uiState.availableTo,
            today = today,
            isError = isError,
            label = availabilityLabel,
            onClick = onPickDates,
        )
      }
      LabelledField(
          label = pickupLabel,
          errorRes =
              requiredError(
                  uiState.isPickupAddressBlank,
                  attempted,
                  R.string.create_listing_pickup_required,
              ),
          errorTag = C.Tag.create_listing_pickup_error,
      ) { isError ->
        FormTextField(
            value = uiState.pickupAddress,
            onValueChange = onPickupAddressChange,
            isError = isError,
            label = pickupLabel,
            tag = C.Tag.create_listing_pickup_field,
            placeholder = addressPlaceholder,
        )
      }
      LabelledField(
          label = dropOffLabel,
          errorRes =
              requiredError(
                  uiState.isDropOffAddressBlank,
                  attempted,
                  R.string.create_listing_drop_off_required,
              ),
          errorTag = C.Tag.create_listing_drop_off_error,
          helperText = stringResource(R.string.create_listing_address_helper),
      ) { isError ->
        FormTextField(
            value = uiState.dropOffAddress,
            onValueChange = onDropOffAddressChange,
            isError = isError,
            label = dropOffLabel,
            tag = C.Tag.create_listing_drop_off_field,
            placeholder = addressPlaceholder,
        )
      }
    }
    if (uiState.publishFailed || uiState.saveMayApplyLater) {
      PublishError(
          text =
              stringResource(
                  when {
                    uiState.saveMayApplyLater -> R.string.edit_listing_save_may_apply_later
                    uiState.isEditing -> R.string.edit_listing_save_error
                    else -> R.string.create_listing_publish_error
                  }
              ),
          tag = C.Tag.create_listing_publish_error,
      )
    }
    if (uiState.publishRefusedAtLimit) {
      PublishError(
          text =
              stringResource(
                  R.string.create_listing_publish_limit_error,
                  Listing.MAX_LISTINGS_PER_USER,
              ),
          tag = C.Tag.create_listing_publish_limit_error,
      )
    }
    PublishBar(
        isPublishing = uiState.isPublishing,
        isOffline = uiState.isOffline,
        onPublish = onPublish,
        label =
            stringResource(
                if (uiState.isEditing) R.string.edit_listing_save
                else R.string.create_listing_publish
            ),
    )
    if (uiState.isDatePickerOpen) {
      PolyLoopDateRangePicker(
          window = today..today.plusYears(1),
          disabledDates = emptySet(),
          mode = DateRangePickerMode.Availability,
          onConfirm = onConfirmDates,
          onDismiss = onDismissDatePicker,
          today = today,
      )
    }
    if (uiState.isCameraOpen) {
      // Its own window, so the camera covers the whole screen: the Publish bar and the top bar too.
      // Back dismisses the dialog, which closes the camera.
      Dialog(
          onDismissRequest = onCloseCamera,
          properties =
              DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
      ) {
        PolyLoopCamera(
            photoCount = uiState.photos.size,
            onPhotoTaken = onPhotoTaken,
            onClose = onCloseCamera,
            keepPhotos = uiState.photos,
            onCaptureFailed = onCaptureFailed,
        )
      }
    }
    if (isConfirmingLeave) {
      DiscardDialog(
          isEditing = uiState.isEditing,
          onKeepEditing = onKeepEditing,
          onDiscard = onDiscard,
      )
    }
  }
}

/**
 * The Edit listing form before its listing is loaded: a spinner while it loads, or, if it could not
 * be loaded, an error with "Retry". The offline banner shows above it while offline.
 */
@Composable
private fun EditListingNotLoaded(
    loadFailed: Boolean,
    isOffline: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier,
) {
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.create_listing_screen)
  ) {
    if (isOffline) OfflineBanner()
    EditListingLoadState(loadFailed = loadFailed, onRetry = onRetry)
  }
}

@Composable
private fun EditListingLoadState(loadFailed: Boolean, onRetry: () -> Unit) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    if (!loadFailed) {
      CircularProgressIndicator(modifier = Modifier.testTag(C.Tag.edit_listing_loading))
    } else {
      Text(
          text = stringResource(R.string.edit_listing_load_error),
          style = MaterialTheme.typography.bodyLarge,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag(C.Tag.edit_listing_load_error),
      )
      Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.edit_listing_retry_button)) {
        Text(stringResource(R.string.edit_listing_retry))
      }
    }
  }
}

/**
 * Asks before leaving a changed form: "Discard" loses it, "Keep editing" stays. When [isEditing],
 * it asks about the changes to the saved listing instead of the whole listing.
 */
@Composable
private fun DiscardDialog(isEditing: Boolean, onKeepEditing: () -> Unit, onDiscard: () -> Unit) {
  AlertDialog(
      onDismissRequest = onKeepEditing,
      title = {
        Text(
            stringResource(
                if (isEditing) R.string.edit_listing_discard_title
                else R.string.create_listing_discard_title
            )
        )
      },
      text = {
        Text(
            stringResource(
                if (isEditing) R.string.edit_listing_discard_text
                else R.string.create_listing_discard_text
            )
        )
      },
      confirmButton = {
        TextButton(
            onClick = onDiscard,
            modifier = Modifier.testTag(C.Tag.create_listing_discard_confirm),
        ) {
          Text(stringResource(R.string.create_listing_discard))
        }
      },
      dismissButton = {
        TextButton(
            onClick = onKeepEditing,
            modifier = Modifier.testTag(C.Tag.create_listing_discard_keep_editing),
        ) {
          Text(stringResource(R.string.create_listing_keep_editing))
        }
      },
      modifier = Modifier.testTag(C.Tag.create_listing_discard_dialog),
  )
}

/** An error above the "Publish" button, found by [tag]. */
@Composable
private fun PublishError(text: String, tag: String) {
  Text(
      text = text,
      color = MaterialTheme.colorScheme.error,
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
  )
}

/** The error of a required field: shown only once the user has pressed "Publish". */
@StringRes
private fun requiredError(isMissing: Boolean, hasAttemptedPublish: Boolean, @StringRes res: Int) =
    if (isMissing && hasAttemptedPublish) res else null

/**
 * A typed amount that is not a whole number from 1 to Listing.MAX_AMOUNT shows its error right
 * away.
 */
@StringRes
private fun amountError(
    text: String,
    isValid: Boolean,
    hasAttemptedPublish: Boolean,
    @StringRes required: Int,
    @StringRes invalid: Int,
): Int? =
    when {
      isValid -> null
      text.isNotEmpty() -> invalid
      else -> requiredError(isMissing = true, hasAttemptedPublish, required)
    }

/** A price per day above the item value shows its error right away, like an invalid amount. */
@StringRes
private fun priceError(uiState: CreateListingUiState): Int? =
    if (uiState.isPriceAboveItemValue) R.string.create_listing_price_above_item_value
    else
        amountError(
            uiState.pricePerDay,
            uiState.isPricePerDayValid,
            uiState.hasAttemptedPublish,
            R.string.create_listing_price_required,
            R.string.create_listing_amount_invalid,
        )

/**
 * Dates in the wrong order or on the same day, or an edited window that leaves out a booking not
 * over yet, show their error right away, missing dates only after "Publish".
 */
@StringRes
private fun availabilityError(uiState: CreateListingUiState): Int? =
    when {
      uiState.isWindowMissingBookings -> R.string.edit_listing_window_missing_bookings
      uiState.isAvailabilityValid -> null
      uiState.availableFrom != null && uiState.availableTo != null ->
          R.string.create_listing_availability_invalid
      else ->
          requiredError(
              isMissing = true,
              uiState.hasAttemptedPublish,
              R.string.create_listing_availability_required,
          )
    }

@Preview(showBackground = true)
@Composable
private fun CreateListingContentPreview() {
  PolyLoopTheme {
    CreateListingContent(
        uiState =
            CreateListingUiState(
                title = "Camping tent, 2 people",
                description = "Light 2-person tent, used three times. Comes with pegs and rainfly.",
                category = ListingCategory.SPORTS_OUTDOOR,
                pricePerDay = "15",
                itemValue = "180",
                availableFrom = LocalDate.of(2026, 10, 6),
                availableTo = LocalDate.of(2026, 10, 5),
                photos = List(2) { "" },
            ),
        onTitleChange = {},
        onDescriptionChange = {},
        onCategoryChange = {},
        onPricePerDayChange = {},
        onItemValueChange = {},
        onPickupAddressChange = {},
        onDropOffAddressChange = {},
        onPickDates = {},
        onConfirmDates = { _, _ -> },
        onDismissDatePicker = {},
        onAddPhoto = {},
        onRemovePhoto = {},
        onPhotoTaken = {},
        onCloseCamera = {},
        onCaptureFailed = {},
        onPublish = {},
    )
  }
}
