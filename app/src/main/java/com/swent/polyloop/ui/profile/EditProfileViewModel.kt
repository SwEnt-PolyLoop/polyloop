// Made with Claude.

package com.swent.polyloop.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.PasswordRule
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.ui.components.cutTo
import com.swent.polyloop.ui.createlisting.deletePhotoFile
import com.swent.polyloop.ui.navigation.LeaveMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State of the Edit profile screen, where the signed-in user changes their name and photo.
 *
 * @property name the name as typed, at most [UserProfile.MAX_NAME_LENGTH] characters; trimmed when
 *   saved.
 * @property photoUrl the saved photo's URL, "" when there is none.
 * @property newPhotoUri the photo just taken with the in-app camera, not uploaded yet; null when
 *   the photo is not being changed. The screen shows it instead of [photoUrl].
 * @property loadFailed true when the profile could not be loaded (or nobody is signed in); the
 *   screen offers to retry.
 * @property nameError true when Save was pressed with a blank name; cleared by typing.
 * @property saveFailed true when saving failed; the edits are kept so Save can be pressed again.
 * @property isSaved true once saved; the screen then goes back to the profile.
 * @property password the "Change password" form, apart from the name and photo.
 * @property isOffline true while the phone is offline; the password cannot be changed then.
 * @property savedName the name the profile holds, as the field showed it once loaded (cut like
 *   [name]) or once saved; null until the profile is loaded. [hasChanges] compares [name] with it.
 */
data class EditProfileUiState(
    val name: String = "",
    val photoUrl: String = "",
    val newPhotoUri: String? = null,
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val isCameraOpen: Boolean = false,
    val isSaving: Boolean = false,
    val nameError: Boolean = false,
    val saveFailed: Boolean = false,
    val isSaved: Boolean = false,
    val password: PasswordChangeState = PasswordChangeState(),
    val isOffline: Boolean = false,
    val savedName: String? = null,
) {
  /** True when Save can be pressed: the profile is loaded and nothing is being saved. */
  val canSave: Boolean
    get() = !isLoading && !loadFailed && !isSaving && !isSaved

  /** True when the password change can be sent: a valid form, online and nothing running. */
  val canChangePassword: Boolean
    get() = password.isValid && !password.isChanging && !isOffline

  /**
   * True when leaving would lose something: a name other than the saved one, a photo taken but not
   * saved yet, or something typed in the "Change password" form. A name typed back to the saved one
   * counts as unchanged, and so do the screen's own flags (an open camera or password form, an
   * error), so a profile still loading, or that failed to load, leaves at once.
   */
  val hasChanges: Boolean
    get() = (savedName != null && name != savedName) || newPhotoUri != null || password.isTyped

  /**
   * What leaving the screen does now: [LeaveMode.WAIT] while the profile is saved or the password
   * changed, so neither is cut, [LeaveMode.ASK] once the form has changes, and [LeaveMode.AT_ONCE]
   * otherwise.
   */
  val leaveMode: LeaveMode
    get() =
        when {
          isSaving || password.isChanging -> LeaveMode.WAIT
          hasChanges -> LeaveMode.ASK
          else -> LeaveMode.AT_ONCE
        }
}

/**
 * State of the "Change password" form. Its three passwords are emptied when it closes.
 *
 * @property isOpen true while the form is shown.
 * @property current the current password, as typed.
 * @property new the new password, as typed.
 * @property confirmation the new password typed again.
 * @property isChanging true while the change is being sent.
 * @property error why the last change failed; null when it did not fail.
 * @property isChanged true after a change succeeded, until the form is opened again.
 */
data class PasswordChangeState(
    val isOpen: Boolean = false,
    val current: String = "",
    val new: String = "",
    val confirmation: String = "",
    val isChanging: Boolean = false,
    val error: AuthError? = null,
    val isChanged: Boolean = false,
) {
  /** The rules the new password breaks, shown under it once something is typed. */
  val failedRules: List<PasswordRule>
    get() = if (new.isEmpty()) emptyList() else PasswordRule.failedRules(new)

  /** True when the confirmation is typed and differs from the new password. */
  val isMismatch: Boolean
    get() = confirmation.isNotEmpty() && confirmation != new

  /** True when all three are typed, the new one follows every rule and both copies match. */
  val isValid: Boolean
    get() = current.isNotEmpty() && new.isNotEmpty() && failedRules.isEmpty() && confirmation == new

  /** True when any of the three passwords is typed, which leaving would lose. */
  val isTyped: Boolean
    get() = current.isNotEmpty() || new.isNotEmpty() || confirmation.isNotEmpty()
}

/**
 * Edits the signed-in user's profile: loads it once, then saves the name and, if one was taken, a
 * new photo (uploaded first, then saved with the name).
 *
 * The new photo's file is deleted through [deletePhoto] when a second photo replaces it, when the
 * screen is left without saving it, and once a Save has uploaded it and saved the profile. It is
 * kept while a Save runs and after one that failed, as the circle still shows it and a retry may
 * upload it; a Save that fails once the screen is left deletes it, as nobody can retry. Deleting
 * touches the disk, so it runs on [fileScope], never on the main thread.
 *
 * @param profileRepository where the profile is loaded and saved.
 * @param authRepository where the signed-in user is read and the password changed.
 * @param connectivityRepository whether the phone is online, as a password change needs it.
 * @param deletePhoto deletes the photo file at a `file:` URI; production uses [deletePhotoFile].
 * @param fileScope the scope the deletions run in. It is the ViewModel's own, not [viewModelScope],
 *   because clearing the ViewModel cancels [viewModelScope] before [onCleared] runs, and the new
 *   photo must be deleted there. It is never cancelled: each job is one deletion and ends by
 *   itself. Production uses a [SupervisorJob] on [Dispatchers.IO]; tests pass a scope on a test
 *   dispatcher to control when the deletions run.
 */
class EditProfileViewModel(
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val deletePhoto: (uri: String) -> Unit = ::deletePhotoFile,
    private val fileScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ViewModel() {

  private val _uiState = MutableStateFlow(EditProfileUiState())
  val uiState: StateFlow<EditProfileUiState> = _uiState.asStateFlow()

  // The photo uploaded by a Save whose profile update then failed, as (photo uri, its URL). The
  // upload already made the old URL stop working, so a retry saves this URL instead of uploading
  // the same photo again.
  private var uploadedPhoto: Pair<String, String>? = null

  // True once the screen is left. A Save still running then deletes its photo's file when it ends,
  // even if it fails, as nobody can press Save again.
  private var cleared = false

  init {
    load()
    viewModelScope.launch {
      connectivityRepository.isOnline.collect { online ->
        _uiState.update { it.copy(isOffline = !online) }
      }
    }
  }

  /**
   * Loads the profile again, after it failed to load. Ignored otherwise, so it never replaces a
   * name being typed with the saved one.
   */
  fun retry() {
    if (_uiState.value.loadFailed) load()
  }

  /**
   * Sets the name as typed, cut to [UserProfile.MAX_NAME_LENGTH] characters, so typing or pasting
   * stops there.
   */
  fun onNameChange(name: String) = _uiState.update {
    it.copy(name = name.cutTo(UserProfile.MAX_NAME_LENGTH), nameError = false, saveFailed = false)
  }

  fun openCamera() = _uiState.update { if (it.canSave) it.copy(isCameraOpen = true) else it }

  /**
   * Deletes the file prepared for a shot that failed, which never became the new photo.
   *
   * @param uri the `file:` URI the camera had prepared for the shot.
   */
  fun onCaptureFailed(uri: String) = deleteFile(uri)

  /** Closes the camera without changing the photo. */
  fun closeCamera() = _uiState.update { it.copy(isCameraOpen = false) }

  /**
   * Keeps the photo taken at [uri] to upload on Save, replacing any earlier one, whose file is
   * deleted. The camera stays open until its flash is over; it then closes through [closeCamera].
   */
  fun onPhotoTaken(uri: String) {
    val replaced = _uiState.value.newPhotoUri
    _uiState.update { it.copy(newPhotoUri = uri, saveFailed = false) }
    replaced?.let(::deleteFile)
  }

  /**
   * Saves the trimmed name and, if a new photo was taken, uploads it first and saves its URL. A
   * photo already uploaded by an earlier Save that failed afterwards is not uploaded again. A blank
   * name is not saved and shows [EditProfileUiState.nameError]. Ignored while loading or saving.
   */
  fun save() {
    val form = _uiState.value
    if (!form.canSave) return
    val name = form.name.trim()
    if (name.isEmpty()) {
      _uiState.update { it.copy(nameError = true) }
      return
    }
    val uid = authRepository.getCurrentUser()?.uid
    if (uid == null) {
      _uiState.update { it.copy(saveFailed = true) }
      return
    }
    _uiState.update { it.copy(isSaving = true, saveFailed = false) }
    // Leaving the screen clears this ViewModel and would cancel the save halfway, after the photo
    // replaced the old one but before the profile points to it, so it runs to the end regardless
    // (at most 30 s for the upload and 10 s for the profile).
    viewModelScope.launch {
      withContext(NonCancellable) {
        // 1. Upload the new photo, if one was taken and not uploaded yet; otherwise keep the saved
        //    one.
        val newPhotoUri = form.newPhotoUri
        val alreadyUploaded = uploadedPhoto?.takeIf { it.first == newPhotoUri }?.second
        val photoUrl =
            when {
              newPhotoUri == null -> form.photoUrl
              alreadyUploaded != null -> alreadyUploaded
              else ->
                  profileRepository.uploadProfilePhoto(uid, newPhotoUri).getOrElse {
                    onSaveFailed(newPhotoUri)
                    return@withContext
                  }
            }
        if (newPhotoUri != null) uploadedPhoto = newPhotoUri to photoUrl
        // 2. Save the name and the photo's URL in the profile.
        profileRepository
            .updateProfile(uid, name, photoUrl)
            .onSuccess {
              _uiState.update {
                it.copy(
                    name = name,
                    photoUrl = photoUrl,
                    newPhotoUri = null,
                    isSaving = false,
                    isSaved = true,
                    savedName = name,
                )
              }
              // The profile now shows the uploaded copy: the file is no longer needed.
              newPhotoUri?.let(::deleteFile)
            }
            .onFailure { onSaveFailed(newPhotoUri) }
      }
    }
  }

  /** Opens the "Change password" form, empty, and hides the message of an earlier change. */
  fun openPasswordForm() = _uiState.update {
    it.copy(password = PasswordChangeState(isOpen = true))
  }

  /** Closes the form and empties its passwords. Ignored while the change is being sent. */
  fun closePasswordForm() = updatePassword { if (it.isChanging) it else PasswordChangeState() }

  fun onCurrentPasswordChange(value: String) = updatePassword {
    it.copy(current = value, error = null)
  }

  fun onNewPasswordChange(value: String) = updatePassword { it.copy(new = value, error = null) }

  fun onPasswordConfirmationChange(value: String) = updatePassword {
    it.copy(confirmation = value, error = null)
  }

  /**
   * Sends the password change. On success the form closes, its passwords are emptied and
   * [PasswordChangeState.isChanged] is set; on failure the passwords are kept, with the error.
   * Ignored unless [EditProfileUiState.canChangePassword].
   */
  fun changePassword() {
    val state = _uiState.value
    if (!state.canChangePassword) return
    val form = state.password
    updatePassword { it.copy(isChanging = true, error = null) }
    viewModelScope.launch {
      // Leaving the screen clears this ViewModel and would cancel the change between its two
      // Firebase calls, so it runs to the end regardless, like save().
      withContext(NonCancellable) {
        when (val result = authRepository.changePassword(form.current, form.new)) {
          is AuthResult.Success -> updatePassword { PasswordChangeState(isChanged = true) }
          is AuthResult.Failure ->
              updatePassword { it.copy(isChanging = false, error = result.error) }
        }
      }
    }
  }

  private fun updatePassword(change: (PasswordChangeState) -> PasswordChangeState) =
      _uiState.update {
        it.copy(password = change(it.password))
      }

  /**
   * Keeps the edits, so Save can be pressed again. Once the screen is left, nobody can, so the new
   * photo's file is deleted instead.
   *
   * @param photo the new photo the failed Save tried to save; null when it kept the saved one.
   */
  private fun onSaveFailed(photo: String?) {
    _uiState.update { it.copy(isSaving = false, saveFailed = true) }
    if (cleared) photo?.let(::deleteFile)
  }

  /**
   * The screen is left: deletes the new photo's file, which was never saved. While a Save runs, its
   * upload may still read the file, so that Save deletes it when it ends instead.
   */
  override fun onCleared() {
    cleared = true
    val state = _uiState.value
    if (!state.isSaving) state.newPhotoUri?.let(::deleteFile)
  }

  /**
   * Deletes the photo file at [uri] on [fileScope], off the main thread. It also works from
   * [onCleared], where [viewModelScope] is already cancelled.
   *
   * @param uri the `file:` URI of the photo to delete.
   */
  private fun deleteFile(uri: String) {
    fileScope.launch { deletePhoto(uri) }
  }

  private fun load() {
    _uiState.update { it.copy(isLoading = true, loadFailed = false) }
    val uid = authRepository.getCurrentUser()?.uid
    if (uid == null) {
      _uiState.update { it.copy(isLoading = false, loadFailed = true) }
      return
    }
    viewModelScope.launch {
      val profile = profileRepository.getProfile(uid).getOrNull()
      // A name saved before the limit may be longer: the field shows it cut, as the Security Rules
      // refuse to save it whole.
      _uiState.update {
        if (profile == null) it.copy(isLoading = false, loadFailed = true)
        else {
          val name = profile.name.cutTo(UserProfile.MAX_NAME_LENGTH)
          // Compared with the name as shown, so a name cut to the limit is not a change by itself.
          it.copy(name = name, photoUrl = profile.photoUrl, isLoading = false, savedName = name)
        }
      }
    }
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val profileRepository: ProfileRepository,
      private val authRepository: AuthRepository,
      private val connectivityRepository: ConnectivityRepository,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(EditProfileViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return EditProfileViewModel(profileRepository, authRepository, connectivityRepository) as T
    }
  }
}
