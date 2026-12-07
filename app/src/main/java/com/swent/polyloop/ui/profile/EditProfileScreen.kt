// Made with Claude.

package com.swent.polyloop.ui.profile

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.DiscardDialog
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.ProfileAvatar
import com.swent.polyloop.ui.createlisting.CameraLens
import com.swent.polyloop.ui.createlisting.CameraPermissionMessage
import com.swent.polyloop.ui.createlisting.PolyLoopCamera
import com.swent.polyloop.ui.navigation.GuardLeaving
import com.swent.polyloop.ui.navigation.LeaveMode

/**
 * The Edit profile screen, showing the form held by [viewModel].
 *
 * Once the form has changes, leaving asks first, with Back ([onNavigateBack] leaves) and with the
 * app's drawer and top bar (through [GuardLeaving]): "Discard" leaves and the changes are lost,
 * "Keep editing" stays. While a save or a password change runs, they do nothing until it ends, so
 * the user sees whether it worked and can try again if not.
 *
 * @param onSaved called once the profile is saved, to go back to the profile.
 * @param onNavigateBack leaves the screen without saving, once the user agreed to discard.
 */
@Composable
fun EditProfileScreen(
    viewModel: EditProfileViewModel,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateBack: () -> Unit = {},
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
  EditProfileContent(
      uiState = uiState,
      onNameChange = viewModel::onNameChange,
      onTakePhoto = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
      onPhotoTaken = viewModel::onPhotoTaken,
      onCloseCamera = viewModel::closeCamera,
      onCaptureFailed = viewModel::onCaptureFailed,
      onSave = viewModel::save,
      onRetry = viewModel::retry,
      onSaved = onSaved,
      cameraPermissionGranted = cameraPermissionGranted,
      changePasswordActions =
          ChangePasswordActions(
              onOpen = viewModel::openPasswordForm,
              onClose = viewModel::closePasswordForm,
              onCurrentChange = viewModel::onCurrentPasswordChange,
              onNewChange = viewModel::onNewPasswordChange,
              onConfirmationChange = viewModel::onPasswordConfirmationChange,
              onSend = viewModel::changePassword,
          ),
      modifier = modifier,
      isConfirmingLeave = pendingLeave != null,
      onKeepEditing = { pendingLeave = null },
      onDiscard = {
        val leave = pendingLeave
        pendingLeave = null
        leave?.invoke()
      },
  )
}

/**
 * Stateless Edit profile content: the avatar with "Take photo", the name field and "Save". While
 * the profile loads it shows a spinner, and if it cannot be loaded, an error with "Retry". The new
 * photo, once taken, replaces the saved one in the avatar. While the camera is open, it fills the
 * whole screen in a full-screen dialog, like in Create listing; Back closes it.
 * [cameraPermissionGranted] is the answer to the last camera permission request, null if it was
 * never asked; a refusal shows how to allow the camera. Leaving anyway does not cut a save off.
 * Under "Save", "Change password" opens its own form (see [ChangePasswordSection]). While
 * [isConfirmingLeave], it asks "Discard your changes?": "Discard" calls [onDiscard], "Keep editing"
 * [onKeepEditing].
 */
@Composable
fun EditProfileContent(
    uiState: EditProfileUiState,
    onNameChange: (String) -> Unit,
    onTakePhoto: () -> Unit,
    onPhotoTaken: (uri: String) -> Unit,
    onCloseCamera: () -> Unit,
    onCaptureFailed: (uri: String) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    cameraPermissionGranted: Boolean? = null,
    changePasswordActions: ChangePasswordActions = ChangePasswordActions(),
    isConfirmingLeave: Boolean = false,
    onKeepEditing: () -> Unit = {},
    onDiscard: () -> Unit = {},
) {
  LaunchedEffect(uiState.isSaved) { if (uiState.isSaved) onSaved() }
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.edit_profile_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when {
        uiState.isLoading ->
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).testTag(C.Tag.edit_profile_loading)
            )
        uiState.loadFailed -> EditProfileLoadError(onRetry = onRetry)
        else ->
            EditProfileForm(
                uiState = uiState,
                onNameChange = onNameChange,
                onTakePhoto = onTakePhoto,
                onSave = onSave,
                cameraPermissionGranted = cameraPermissionGranted,
                changePasswordActions = changePasswordActions,
            )
      }
    }
    if (uiState.isCameraOpen) {
      // Its own window, so the camera covers the whole screen, the top bar too. Back dismisses the
      // dialog, which closes the camera.
      Dialog(
          onDismissRequest = onCloseCamera,
          properties =
              DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
      ) {
        // One photo: the camera closes itself once the photo's flash is over. A profile photo is
        // usually a selfie, so it opens on the front camera.
        PolyLoopCamera(
            photoCount = 0,
            maxPhotos = 1,
            onPhotoTaken = onPhotoTaken,
            onClose = onCloseCamera,
            onCaptureFailed = onCaptureFailed,
            keepPhotos = listOfNotNull(uiState.newPhotoUri),
            initialLens = CameraLens.FRONT,
        )
      }
    }
    if (isConfirmingLeave) {
      DiscardDialog(
          title = R.string.edit_profile_discard_title,
          text = R.string.edit_profile_discard_text,
          onKeepEditing = onKeepEditing,
          onDiscard = onDiscard,
      )
    }
  }
}

@Composable
private fun EditProfileLoadError(onRetry: () -> Unit) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = stringResource(R.string.edit_profile_load_error),
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.edit_profile_load_error),
    )
    Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.edit_profile_retry_button)) {
      Text(stringResource(R.string.profile_retry))
    }
  }
}

/** The loaded form; everything is disabled while saving. */
@Composable
private fun EditProfileForm(
    uiState: EditProfileUiState,
    onNameChange: (String) -> Unit,
    onTakePhoto: () -> Unit,
    onSave: () -> Unit,
    cameraPermissionGranted: Boolean?,
    changePasswordActions: ChangePasswordActions,
) {
  val enabled = !uiState.isSaving
  Column(
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    ProfileAvatar(
        photo = uiState.newPhotoUri ?: uiState.photoUrl,
        name = uiState.name,
        size = 120.dp,
    )
    OutlinedButton(
        onClick = onTakePhoto,
        enabled = enabled,
        modifier = Modifier.testTag(C.Tag.edit_profile_take_photo_button),
    ) {
      Text(stringResource(R.string.edit_profile_take_photo))
    }
    CameraPermissionMessage(cameraPermissionGranted)
    OutlinedTextField(
        value = uiState.name,
        onValueChange = onNameChange,
        label = { Text(stringResource(R.string.edit_profile_name_label)) },
        singleLine = true,
        enabled = enabled,
        isError = uiState.nameError,
        supportingText = {
          // The error, if any, on the left, and the character counter on the right.
          Row(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.weight(1f)) {
              if (uiState.nameError) {
                Text(
                    text = stringResource(R.string.edit_profile_name_required),
                    modifier = Modifier.testTag(C.Tag.edit_profile_name_error),
                )
              }
            }
            Text(
                text =
                    stringResource(
                        R.string.name_character_count,
                        uiState.name.length,
                        UserProfile.MAX_NAME_LENGTH,
                    ),
                modifier = Modifier.padding(start = 8.dp).testTag(C.Tag.edit_profile_name_counter),
            )
          }
        },
        modifier = Modifier.fillMaxWidth().testTag(C.Tag.edit_profile_name_field),
    )
    if (uiState.saveFailed) {
      Text(
          text = stringResource(R.string.edit_profile_save_error),
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodyMedium,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag(C.Tag.edit_profile_save_error),
      )
    }
    Button(
        onClick = onSave,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag(C.Tag.edit_profile_save_button),
    ) {
      if (uiState.isSaving) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp).testTag(C.Tag.edit_profile_saving),
            strokeWidth = 2.dp,
        )
      } else {
        Text(stringResource(R.string.edit_profile_save))
      }
    }
    ChangePasswordSection(uiState = uiState, actions = changePasswordActions)
  }
}
