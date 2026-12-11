// Made with Claude.

package com.swent.polyloop.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.auth.PasswordRule
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.ui.navigation.LeaveMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditProfileViewModelTest {

  private val oldPhoto = "https://example.com/old.jpg"
  private val me = UserProfile(uid = "me", name = "John", photoUrl = oldPhoto)
  private val newPhoto = "file:///data/listing_photos/new.jpg"
  private val firstPhoto = "file:///data/listing_photos/first.jpg"
  private val failure = IllegalStateException("offline")

  /** The photo files the test's ViewModels deleted, in order. */
  private val deletedFiles = mutableListOf<String>()

  private lateinit var profiles: FakeProfileRepository
  private lateinit var auth: FakeAuthRepository
  private val connectivity = FakeConnectivityRepository()

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    profiles = FakeProfileRepository(listOf(me))
    auth =
        FakeAuthRepository(
            signedInUser = AuthUser(uid = "me", email = "john@epfl.ch", name = "John")
        )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** A scope that runs each deletion at once, so a test sees it done when the call returns. */
  private fun immediateScope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

  /**
   * A ViewModel that records the photo files it deletes in [deletedFiles] instead of deleting them.
   *
   * @param fileScope where the deletions run; tests that check the timing pass a [TestScope].
   */
  private fun viewModel(fileScope: CoroutineScope = immediateScope()) =
      EditProfileViewModel(profiles, auth, connectivity, { deletedFiles += it }, fileScope)

  /**
   * Like [viewModel], but held by [store], so a test can leave the screen with `store.clear()`, as
   * the navigation does.
   */
  private fun storedViewModel(
      store: ViewModelStore,
      fileScope: CoroutineScope = immediateScope(),
  ): EditProfileViewModel =
      ViewModelProvider(
          store,
          object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = viewModel(fileScope) as T
          },
      )[EditProfileViewModel::class.java]

  private fun savedProfile(): UserProfile = profiles.profiles.single { it.uid == "me" }

  @Test
  fun aFailedCaptureDeletesItsFileOnTheFileScopeAndKeepsThePhoto() {
    val deleted = mutableListOf<String>()
    val fileScope = TestScope(StandardTestDispatcher())
    val vm = EditProfileViewModel(profiles, auth, connectivity, { deleted += it }, fileScope)

    vm.onCaptureFailed("file:///data/listing_photos/failed.jpg")
    assertTrue(deleted.isEmpty())
    fileScope.advanceUntilIdle()

    assertEquals(listOf("file:///data/listing_photos/failed.jpg"), deleted)
    assertNull(vm.uiState.value.newPhotoUri)
  }

  // ---------- loading ----------

  @Test
  fun loadsTheNameAndThePhoto() {
    val state = viewModel().uiState.value

    assertEquals("John", state.name)
    assertEquals(oldPhoto, state.photoUrl)
    assertNull(state.newPhotoUri)
    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertTrue(state.canSave)
  }

  @Test
  fun isLoadingUntilTheProfileArrives() {
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate

    val vm = viewModel()

    assertTrue(vm.uiState.value.isLoading)
    assertFalse(vm.uiState.value.canSave)
    gate.complete(Unit)
    assertFalse(vm.uiState.value.isLoading)
    assertEquals("John", vm.uiState.value.name)
  }

  @Test
  fun nobodySignedInFailsToLoad() {
    auth.signedInUser = null

    val state = viewModel().uiState.value

    assertTrue(state.loadFailed)
    assertFalse(state.isLoading)
    assertFalse(state.canSave)
  }

  @Test
  fun aMissingProfileFailsToLoad() {
    profiles = FakeProfileRepository()

    assertTrue(viewModel().uiState.value.loadFailed)
  }

  @Test
  fun aReadErrorFailsToLoadAndRetryLoadsIt() {
    profiles.failure = failure
    val vm = viewModel()
    assertTrue(vm.uiState.value.loadFailed)

    profiles.failure = null
    vm.retry()

    assertFalse(vm.uiState.value.loadFailed)
    assertEquals("John", vm.uiState.value.name)
  }

  @Test
  fun retryAfterASuccessfulLoadKeepsTheTypedName() {
    val vm = viewModel()
    vm.onNameChange("Johnny")

    vm.retry()

    assertEquals("Johnny", vm.uiState.value.name)
  }

  // ---------- name ----------

  @Test
  fun typingChangesTheNameAndClearsTheErrors() {
    val vm = viewModel()
    vm.onNameChange(" ")
    vm.save()
    assertTrue(vm.uiState.value.nameError)

    vm.onNameChange("Johnny")

    assertEquals("Johnny", vm.uiState.value.name)
    assertFalse(vm.uiState.value.nameError)
    assertFalse(vm.uiState.value.saveFailed)
  }

  @Test
  fun theNameIsCutToTheLimitWhenTypedOrPasted() {
    val vm = viewModel()

    vm.onNameChange("a".repeat(UserProfile.MAX_NAME_LENGTH + 5))

    assertEquals("a".repeat(UserProfile.MAX_NAME_LENGTH), vm.uiState.value.name)
  }

  @Test
  fun aSavedNameLongerThanTheLimitLoadsCutAndIsSavedCut() {
    val long = "a".repeat(UserProfile.MAX_NAME_LENGTH + 5)
    profiles = FakeProfileRepository(listOf(me.copy(name = long)))
    val vm = viewModel()
    assertEquals(long.take(UserProfile.MAX_NAME_LENGTH), vm.uiState.value.name)

    vm.save()

    assertEquals(long.take(UserProfile.MAX_NAME_LENGTH), savedProfile().name)
  }

  // ---------- camera ----------

  @Test
  fun aPhotoTakenIsKeptAndTheCameraStaysOpenForItsFlash() {
    val vm = viewModel()
    vm.openCamera()
    assertTrue(vm.uiState.value.isCameraOpen)

    vm.onPhotoTaken(newPhoto)

    assertEquals(newPhoto, vm.uiState.value.newPhotoUri)
    // The camera closes itself through closeCamera once the flash is over.
    assertTrue(vm.uiState.value.isCameraOpen)
    // Nothing is uploaded before Save.
    assertTrue(profiles.uploadedPhotos.isEmpty())
  }

  @Test
  fun aSecondPhotoReplacesTheFirst() {
    val vm = viewModel()
    vm.onPhotoTaken("file:///first.jpg")

    vm.onPhotoTaken(newPhoto)

    assertEquals(newPhoto, vm.uiState.value.newPhotoUri)
  }

  @Test
  fun closingTheCameraKeepsThePhoto() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)
    vm.openCamera()

    vm.closeCamera()

    assertFalse(vm.uiState.value.isCameraOpen)
    assertEquals(newPhoto, vm.uiState.value.newPhotoUri)
  }

  @Test
  fun theCameraDoesNotOpenBeforeTheProfileIsLoaded() {
    profiles.failure = failure
    val vm = viewModel()

    vm.openCamera()

    assertFalse(vm.uiState.value.isCameraOpen)
  }

  // ---------- saving ----------

  @Test
  fun savingANewNameKeepsTheOldPhotoWithoutUploading() {
    val vm = viewModel()
    vm.onNameChange("Johnny")

    vm.save()

    assertEquals(me.copy(name = "Johnny"), savedProfile())
    assertTrue(profiles.uploadedPhotos.isEmpty())
    assertTrue(vm.uiState.value.isSaved)
    assertFalse(vm.uiState.value.isSaving)
  }

  @Test
  fun theNameIsTrimmedWhenSaved() {
    val vm = viewModel()
    vm.onNameChange("  Johnny  ")

    vm.save()

    assertEquals("Johnny", savedProfile().name)
    assertEquals("Johnny", vm.uiState.value.name)
  }

  @Test
  fun aNewPhotoIsUploadedThenSavedWithTheName() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)

    vm.save()

    val url = FakeProfileRepository.uploadedUrl(newPhoto)
    assertEquals(listOf("me" to newPhoto), profiles.uploadedPhotos)
    assertEquals(me.copy(photoUrl = url), savedProfile())
    assertEquals(url, vm.uiState.value.photoUrl)
    assertNull(vm.uiState.value.newPhotoUri)
    assertTrue(vm.uiState.value.isSaved)
  }

  @Test
  fun aProfileWithoutPhotoGetsItsFirstPhoto() {
    profiles = FakeProfileRepository(listOf(me.copy(photoUrl = "")))
    val vm = viewModel()
    assertEquals("", vm.uiState.value.photoUrl)
    vm.onPhotoTaken(newPhoto)

    vm.save()

    assertEquals(FakeProfileRepository.uploadedUrl(newPhoto), savedProfile().photoUrl)
  }

  @Test
  fun aBlankNameIsNotSaved() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)

    for (blank in listOf("", "   ", "\n\t")) {
      vm.onNameChange(blank)
      vm.save()

      assertTrue(vm.uiState.value.nameError)
      assertFalse(vm.uiState.value.isSaving)
      assertFalse(vm.uiState.value.isSaved)
    }
    assertEquals(me, savedProfile())
    assertTrue(profiles.uploadedPhotos.isEmpty())
  }

  @Test
  fun showsSavingUntilTheSaveEnds() {
    val vm = viewModel()
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate

    vm.save()

    assertTrue(vm.uiState.value.isSaving)
    assertFalse(vm.uiState.value.canSave)
    gate.complete(Unit)
    assertFalse(vm.uiState.value.isSaving)
    assertTrue(vm.uiState.value.isSaved)
  }

  @Test
  fun leavingTheScreenDuringASaveStillSavesTheNameAndThePhoto() {
    // Like Navigation dropping the screen from the back stack: its ViewModelStore is cleared.
    val store = ViewModelStore()
    val vm =
        ViewModelProvider(store, EditProfileViewModel.Factory(profiles, auth, connectivity))[
            EditProfileViewModel::class.java]
    vm.onNameChange("Johnny")
    vm.onPhotoTaken(newPhoto)
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate

    vm.save()
    store.clear()
    gate.complete(Unit)

    assertEquals("Johnny", savedProfile().name)
    assertEquals(FakeProfileRepository.uploadedUrl(newPhoto), savedProfile().photoUrl)
  }

  @Test
  fun pressingSaveTwiceSavesOnce() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate

    vm.save()
    vm.save()
    gate.complete(Unit)

    assertEquals(1, profiles.uploadedPhotos.size)
    assertTrue(vm.uiState.value.isSaved)
  }

  @Test
  fun aFailedUploadSavesNothingAndKeepsTheEdits() {
    val vm = viewModel()
    vm.onNameChange("Johnny")
    vm.onPhotoTaken(newPhoto)
    profiles.uploadFailure = failure

    vm.save()

    val state = vm.uiState.value
    assertTrue(state.saveFailed)
    assertFalse(state.isSaving)
    assertFalse(state.isSaved)
    assertEquals("Johnny", state.name)
    assertEquals(newPhoto, state.newPhotoUri)
    // The name is not saved without its photo.
    assertEquals(me, savedProfile())
  }

  @Test
  fun aFailedProfileUpdateKeepsTheEdits() {
    val vm = viewModel()
    vm.onNameChange("Johnny")
    profiles.failure = failure

    vm.save()

    assertTrue(vm.uiState.value.saveFailed)
    assertFalse(vm.uiState.value.isSaved)
    assertEquals("Johnny", vm.uiState.value.name)
  }

  @Test
  fun saveWorksAgainAfterAFailure() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)
    profiles.uploadFailure = failure
    vm.save()

    profiles.uploadFailure = null
    vm.save()

    assertFalse(vm.uiState.value.saveFailed)
    assertTrue(vm.uiState.value.isSaved)
    assertEquals(FakeProfileRepository.uploadedUrl(newPhoto), savedProfile().photoUrl)
  }

  @Test
  fun aRetryAfterAFailedUpdateSavesTheUploadedPhotoWithoutUploadingItAgain() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)
    profiles.updateFailure = failure
    vm.save()
    assertTrue(vm.uiState.value.saveFailed)
    assertEquals(1, profiles.uploadedPhotos.size)

    profiles.updateFailure = null
    vm.save()

    assertEquals(1, profiles.uploadedPhotos.size)
    assertEquals(FakeProfileRepository.uploadedUrl(newPhoto), savedProfile().photoUrl)
    assertTrue(vm.uiState.value.isSaved)
  }

  @Test
  fun aNewPhotoAfterAFailedUpdateIsUploaded() {
    val vm = viewModel()
    vm.onPhotoTaken("file:///first.jpg")
    profiles.updateFailure = failure
    vm.save()

    profiles.updateFailure = null
    vm.onPhotoTaken(newPhoto)
    vm.save()

    assertEquals(listOf("me" to "file:///first.jpg", "me" to newPhoto), profiles.uploadedPhotos)
    assertEquals(FakeProfileRepository.uploadedUrl(newPhoto), savedProfile().photoUrl)
  }

  @Test
  fun takingAPhotoClearsTheSaveError() {
    val vm = viewModel()
    profiles.failure = failure
    vm.save()

    vm.onPhotoTaken(newPhoto)

    assertFalse(vm.uiState.value.saveFailed)
  }

  @Test
  fun signedOutBeforeSavingFailsWithoutSaving() {
    val vm = viewModel()
    vm.onNameChange("Johnny")
    auth.signedInUser = null

    vm.save()

    assertTrue(vm.uiState.value.saveFailed)
    assertEquals(me, savedProfile())
  }

  @Test
  fun saveIsIgnoredWhenTheProfileFailedToLoad() {
    auth.signedInUser = null
    val vm = viewModel()
    vm.onNameChange("Johnny")
    auth.signedInUser = AuthUser(uid = "me", email = "john@epfl.ch", name = "John")

    vm.save()

    assertFalse(vm.uiState.value.isSaved)
    assertEquals(me, savedProfile())
  }

  @Test
  fun saveIsIgnoredOnceSaved() {
    val vm = viewModel()
    vm.onNameChange("Johnny")
    vm.save()
    vm.onNameChange("Jo")

    vm.save()

    assertEquals("Johnny", savedProfile().name)
  }

  // ---------- photo files ----------

  @Test
  fun aSecondPhotoDeletesTheFileOfTheFirst() {
    val vm = viewModel()
    vm.onPhotoTaken(firstPhoto)
    assertTrue(deletedFiles.isEmpty())

    vm.onPhotoTaken(newPhoto)

    assertEquals(listOf(firstPhoto), deletedFiles)
    assertEquals(newPhoto, vm.uiState.value.newPhotoUri)
  }

  @Test
  fun leavingWithoutSavingDeletesTheNewPhotosFile() {
    val store = ViewModelStore()
    val vm = storedViewModel(store)
    vm.onNameChange("Johnny")
    vm.onPhotoTaken(newPhoto)

    store.clear()

    assertEquals(listOf(newPhoto), deletedFiles)
    assertEquals(me, savedProfile())
  }

  @Test
  fun leavingDeletesTheNewPhotosFileOnTheFileScope() {
    val store = ViewModelStore()
    val fileScope = TestScope(StandardTestDispatcher())
    storedViewModel(store, fileScope).onPhotoTaken(newPhoto)

    store.clear()
    assertTrue(deletedFiles.isEmpty())
    fileScope.advanceUntilIdle()

    assertEquals(listOf(newPhoto), deletedFiles)
  }

  @Test
  fun leavingWithoutANewPhotoDeletesNothing() {
    val store = ViewModelStore()
    storedViewModel(store).onNameChange("Johnny")

    store.clear()

    assertTrue(deletedFiles.isEmpty())
  }

  @Test
  fun aSuccessfulSaveDeletesTheUploadedPhotosFileOnce() {
    val store = ViewModelStore()
    val vm = storedViewModel(store)
    vm.onPhotoTaken(newPhoto)

    vm.save()

    assertTrue(vm.uiState.value.isSaved)
    assertEquals(listOf(newPhoto), deletedFiles)
    // Leaving after the Save finds no new photo left to delete.
    store.clear()
    assertEquals(listOf(newPhoto), deletedFiles)
  }

  @Test
  fun savingOnlyTheNameDeletesNoFile() {
    val vm = viewModel()
    vm.onNameChange("Johnny")

    vm.save()

    assertTrue(vm.uiState.value.isSaved)
    assertTrue(deletedFiles.isEmpty())
  }

  @Test
  fun aRunningSaveKeepsThePhotoFileUntilItSucceeds() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate

    vm.save()
    assertTrue(vm.uiState.value.isSaving)
    assertTrue(deletedFiles.isEmpty())
    gate.complete(Unit)

    assertEquals(listOf(newPhoto), deletedFiles)
  }

  @Test
  fun aFailedSaveKeepsThePhotoFileForARetryThatDeletesIt() {
    val vm = viewModel()
    vm.onPhotoTaken(newPhoto)
    profiles.uploadFailure = failure
    vm.save()
    assertTrue(vm.uiState.value.saveFailed)
    assertTrue(deletedFiles.isEmpty())

    profiles.uploadFailure = null
    profiles.updateFailure = failure
    vm.save()
    assertTrue(vm.uiState.value.saveFailed)
    assertEquals(newPhoto, vm.uiState.value.newPhotoUri)
    assertTrue(deletedFiles.isEmpty())

    profiles.updateFailure = null
    vm.save()
    assertTrue(vm.uiState.value.isSaved)
    assertEquals(listOf(newPhoto), deletedFiles)
  }

  @Test
  fun leavingDuringASaveDeletesThePhotoFileOnlyOnceTheSaveSucceeds() {
    val store = ViewModelStore()
    val vm = storedViewModel(store)
    vm.onPhotoTaken(newPhoto)
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate

    vm.save()
    store.clear()
    assertTrue(deletedFiles.isEmpty())
    gate.complete(Unit)

    assertEquals(FakeProfileRepository.uploadedUrl(newPhoto), savedProfile().photoUrl)
    assertEquals(listOf(newPhoto), deletedFiles)
  }

  @Test
  fun leavingDuringASaveThatFailsDeletesThePhotoFileWhenItEnds() {
    val failWith =
        listOf<(Throwable?) -> Unit>(
            { profiles.uploadFailure = it },
            { profiles.updateFailure = it },
        )
    failWith.forEach { fail ->
      deletedFiles.clear()
      val store = ViewModelStore()
      val vm = storedViewModel(store)
      vm.onPhotoTaken(newPhoto)
      val gate = CompletableDeferred<Unit>()
      profiles.gate = gate
      fail(failure)

      vm.save()
      store.clear()
      assertTrue(deletedFiles.isEmpty())
      gate.complete(Unit)

      assertTrue(vm.uiState.value.saveFailed)
      assertEquals(listOf(newPhoto), deletedFiles)
      fail(null)
    }
  }

  @Test
  fun leavingDuringANameOnlySaveThatFailsDeletesNothing() {
    val store = ViewModelStore()
    val vm = storedViewModel(store)
    vm.onNameChange("Johnny")
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate
    profiles.updateFailure = failure

    vm.save()
    store.clear()
    gate.complete(Unit)

    assertTrue(vm.uiState.value.saveFailed)
    assertTrue(deletedFiles.isEmpty())
  }

  // ---------- change password ----------

  /** Opens the password form and fills it with a valid change. */
  private fun EditProfileViewModel.fillPasswordForm() {
    openPasswordForm()
    onCurrentPasswordChange(OLD_PASSWORD)
    onNewPasswordChange(NEW_PASSWORD)
    onPasswordConfirmationChange(NEW_PASSWORD)
  }

  @Test
  fun thePasswordChangeIsEnabledOnlyForThreePasswordsFollowingTheRulesAndMatching() {
    val vm = viewModel()
    vm.openPasswordForm()
    vm.onCurrentPasswordChange(OLD_PASSWORD)
    assertFalse(vm.uiState.value.canChangePassword)

    vm.onNewPasswordChange("Newsecret")
    vm.onPasswordConfirmationChange("Newsecret")
    assertEquals(
        listOf(PasswordRule.DIGIT, PasswordRule.SPECIAL),
        vm.uiState.value.password.failedRules,
    )
    assertFalse(vm.uiState.value.canChangePassword)

    vm.onNewPasswordChange(NEW_PASSWORD)
    assertTrue(vm.uiState.value.password.isMismatch)
    assertFalse(vm.uiState.value.canChangePassword)

    vm.onPasswordConfirmationChange(NEW_PASSWORD)
    assertFalse(vm.uiState.value.password.isMismatch)
    assertTrue(vm.uiState.value.canChangePassword)
  }

  @Test
  fun aSuccessfulChangeClosesTheFormEmptiesItAndSaysSoUntilItOpensAgain() {
    val vm = viewModel()
    vm.fillPasswordForm()

    vm.changePassword()

    assertEquals(listOf("changePassword($OLD_PASSWORD, $NEW_PASSWORD)"), auth.calls)
    assertEquals(PasswordChangeState(isChanged = true), vm.uiState.value.password)
    vm.openPasswordForm()
    assertEquals(PasswordChangeState(isOpen = true), vm.uiState.value.password)
  }

  @Test
  fun aFailedChangeKeepsThePasswordsWithItsErrorUntilOneIsTyped() {
    auth.changePasswordResult = AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    val vm = viewModel()
    vm.fillPasswordForm()

    vm.changePassword()

    val form = vm.uiState.value.password
    assertEquals(AuthError.WRONG_CREDENTIALS, form.error)
    assertEquals(listOf(OLD_PASSWORD, NEW_PASSWORD), listOf(form.current, form.new))
    assertTrue(form.isOpen)
    assertFalse(form.isChanging)
    vm.onCurrentPasswordChange("OldSecret1?")
    assertNull(vm.uiState.value.password.error)
  }

  @Test
  fun everyOtherFailureOfTheChangeIsShownInTheForm() {
    for (error in listOf(AuthError.TOO_MANY_REQUESTS, AuthError.WEAK_PASSWORD, AuthError.NETWORK)) {
      auth.changePasswordResult = AuthResult.Failure(error)
      val vm = viewModel()
      vm.fillPasswordForm()

      vm.changePassword()

      assertEquals(error, vm.uiState.value.password.error)
      assertFalse(vm.uiState.value.password.isChanging)
    }
  }

  @Test
  fun whileTheChangeRunsItIsNotSentTwiceAndTheFormStaysOpen() {
    val gate = CompletableDeferred<Unit>()
    auth.gate = gate
    val vm = viewModel()
    vm.fillPasswordForm()

    vm.changePassword()
    assertTrue(vm.uiState.value.password.isChanging)
    vm.changePassword()
    vm.closePasswordForm()

    assertEquals(1, auth.calls.count { it.startsWith("changePassword") })
    assertTrue(vm.uiState.value.password.isOpen)
    gate.complete(Unit)
    assertTrue(vm.uiState.value.password.isChanged)
  }

  @Test
  fun leavingTheScreenDuringAPasswordChangeStillFinishesIt() {
    // Like Navigation dropping the screen from the back stack: its ViewModelStore is cleared.
    val store = ViewModelStore()
    val vm =
        ViewModelProvider(store, EditProfileViewModel.Factory(profiles, auth, connectivity))[
            EditProfileViewModel::class.java]
    vm.fillPasswordForm()
    val gate = CompletableDeferred<Unit>()
    auth.gate = gate

    vm.changePassword()
    store.clear()
    gate.complete(Unit)

    assertTrue(vm.uiState.value.password.isChanged)
  }

  @Test
  fun closingTheFormEmptiesItsPasswords() {
    val vm = viewModel()
    vm.fillPasswordForm()

    vm.closePasswordForm()

    assertEquals(PasswordChangeState(), vm.uiState.value.password)
  }

  @Test
  fun offlineThePasswordCannotBeSentUntilThePhoneIsBackOnline() {
    val vm = viewModel()
    vm.fillPasswordForm()
    connectivity.setOnline(false)

    vm.changePassword()

    assertTrue(vm.uiState.value.isOffline)
    assertFalse(vm.uiState.value.canChangePassword)
    assertTrue(auth.calls.none { it.startsWith("changePassword") })
    connectivity.setOnline(true)
    assertTrue(vm.uiState.value.canChangePassword)
  }

  // ---------- leaving ----------

  @Test
  fun anUntouchedProfileLeavesAtOnce() {
    val state = viewModel().uiState.value

    assertFalse(state.hasChanges)
    assertEquals(LeaveMode.AT_ONCE, state.leaveMode)
  }

  @Test
  fun aChangedNameAsksAndANameTypedBackLeavesAtOnce() {
    val vm = viewModel()

    vm.onNameChange("Johnny")
    assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)

    vm.onNameChange("John")
    assertEquals(LeaveMode.AT_ONCE, vm.uiState.value.leaveMode)
  }

  @Test
  fun aBlankNameTypedIsStillAChange() {
    val vm = viewModel()

    vm.onNameChange(" ")

    assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)
  }

  @Test
  fun aNewPhotoAsks() {
    val vm = viewModel()

    vm.onPhotoTaken(newPhoto)

    assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)
  }

  @Test
  fun eachTypedPasswordAsksButAnOpenEmptyFormDoesNot() {
    val vm = viewModel()
    vm.openPasswordForm()
    assertEquals(LeaveMode.AT_ONCE, vm.uiState.value.leaveMode)

    val fields =
        listOf<(String) -> Unit>(
            vm::onCurrentPasswordChange,
            vm::onNewPasswordChange,
            vm::onPasswordConfirmationChange,
        )
    fields.forEach { type ->
      type("x")
      assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)
      type("")
      assertEquals(LeaveMode.AT_ONCE, vm.uiState.value.leaveMode)
    }
  }

  @Test
  fun aSavedNameLongerThanTheLimitIsNoChangeOnceCut() {
    profiles =
        FakeProfileRepository(listOf(me.copy(name = "a".repeat(UserProfile.MAX_NAME_LENGTH + 5))))

    assertEquals(LeaveMode.AT_ONCE, viewModel().uiState.value.leaveMode)
  }

  @Test
  fun aProfileLoadingOrThatFailedToLoadLeavesAtOnce() {
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate
    val loading = viewModel()
    assertEquals(LeaveMode.AT_ONCE, loading.uiState.value.leaveMode)
    gate.complete(Unit)

    profiles.failure = failure
    val failed = viewModel()
    assertTrue(failed.uiState.value.loadFailed)
    assertEquals(LeaveMode.AT_ONCE, failed.uiState.value.leaveMode)
  }

  @Test
  fun savingWaitsThenTheSavedNameIsNoChange() {
    val vm = viewModel()
    vm.onNameChange("  Johnny  ")
    val gate = CompletableDeferred<Unit>()
    profiles.gate = gate

    vm.save()
    assertEquals(LeaveMode.WAIT, vm.uiState.value.leaveMode)
    gate.complete(Unit)

    assertTrue(vm.uiState.value.isSaved)
    assertEquals(LeaveMode.AT_ONCE, vm.uiState.value.leaveMode)
  }

  @Test
  fun aFailedSaveKeepsAsking() {
    val vm = viewModel()
    vm.onNameChange("Johnny")
    profiles.failure = failure

    vm.save()

    assertTrue(vm.uiState.value.saveFailed)
    assertEquals(LeaveMode.ASK, vm.uiState.value.leaveMode)
  }

  @Test
  fun aPasswordChangeWaitsUntilItEnds() {
    val gate = CompletableDeferred<Unit>()
    auth.gate = gate
    val vm = viewModel()
    vm.fillPasswordForm()

    vm.changePassword()
    assertEquals(LeaveMode.WAIT, vm.uiState.value.leaveMode)
    gate.complete(Unit)

    // A changed password empties the form, so nothing is left to lose.
    assertEquals(LeaveMode.AT_ONCE, vm.uiState.value.leaveMode)
  }

  @Test
  fun theScreensOwnFlagsAreNoChange() {
    val flagsOnly =
        EditProfileUiState(
            name = "John",
            savedName = "John",
            isLoading = false,
            isCameraOpen = true,
            nameError = true,
            saveFailed = true,
            password = PasswordChangeState(isOpen = true, error = AuthError.NETWORK),
            isOffline = true,
        )

    assertFalse(flagsOnly.hasChanges)
    assertEquals(LeaveMode.AT_ONCE, flagsOnly.leaveMode)
  }

  // ---------- factory ----------

  @Test
  fun factoryCreatesTheViewModel() {
    val vm =
        EditProfileViewModel.Factory(profiles, auth, connectivity)
            .create(EditProfileViewModel::class.java)

    assertEquals("John", vm.uiState.value.name)
  }

  @Test
  fun factoryRejectsOtherViewModels() {
    class Other : ViewModel()

    assertThrows(IllegalArgumentException::class.java) {
      EditProfileViewModel.Factory(profiles, auth, connectivity).create(Other::class.java)
    }
  }

  private companion object {
    const val OLD_PASSWORD = "OldSecret1!"
    const val NEW_PASSWORD = "NewSecret2!"
  }
}
