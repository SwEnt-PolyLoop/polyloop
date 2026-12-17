// Made with Claude.

package com.swent.polyloop.ui.handover

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverRepository
import com.swent.polyloop.model.handover.PhotoSync
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalChangedException
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.createlisting.deletePhotoFile
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shows the handover of the rental [rentalId], followed live: a screen showing the pickup sees it
 * confirmed by the scan (or the rental cancelled) on both phones, and one showing the return moves
 * on by itself when the return is scanned. It uploads the photos taken, reads the code to show or
 * the fingerprint of the one to scan, sends the scanned code, and sends the lender's answer once
 * the item is back. When the rental takes photos, it reads today from [serverClock], so that photos
 * cannot be taken early by changing the phone's date; an unknown day is read again when the phone
 * comes back online, and online with [retryServerToday]. A known day is read again at midnight in
 * Zurich, by the server's time, so a screen left open does not keep yesterday; [elapsedRealtime]
 * (the time since boot, sleep included) tells [retryServerToday] whether that midnight passed while
 * the phone slept, which stops the wait. [deletePhoto] deletes a photo file: once it is uploaded or
 * refused, when its shot failed, or when a photo that failed to upload can no longer be sent or the
 * screen is left. It also opens and closes the in-app camera.
 */
class HandoverViewModel(
    private val rentalId: String,
    private val rentalRepository: RentalRepository,
    private val handoverRepository: HandoverRepository,
    private val disputeRepository: DisputeRepository,
    private val authRepository: AuthRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val serverClock: ServerClock,
    private val deletePhoto: (uri: String) -> Unit = ::deletePhotoFile,
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {

  private val _uiState = MutableStateFlow(HandoverUiState())
  val uiState: StateFlow<HandoverUiState> = _uiState.asStateFlow()

  private val day =
      HandoverDay(viewModelScope, _uiState, serverClock, elapsedRealtime, ::dropStaleFailedPhotos)
  private val scan =
      HandoverScan(rentalId, viewModelScope, _uiState, handoverRepository, serverClock)

  private var rentalJob: Job? = null
  private var addingJob: Job? = null
  // The photo the queue is adding right now, kept when leaving cancels it in the middle.
  private var addingNow: PhotoFile? = null
  private var photosJob: Job? = null

  // The phase whose photos are followed; null when none.
  private var shownPhase: HandoverPhase? = null

  // True while the photos of the lender's check are followed.
  private var showsCheck = false

  // True once the pickup was shown, kept by a reload so a pickup done stays on screen after it.
  private var showedPickup = false

  init {
    viewModelScope.launch {
      var wasOnline: Boolean? = null
      connectivityRepository.isOnline.collect { online ->
        _uiState.update { it.copy(isOffline = !online).disarmedIfCannotSend() }
        // Connecting loads again a rental that could not be read, and reads an unknown day,
        // which the note asks to connect for.
        if (online && wasOnline == false) {
          if (_uiState.value.loadFailed) load()
          day.retry()
        }
        wasOnline = online
        // Back online: a code that could not be read (e.g. no copy on the phone) is read again,
        // so nobody has to press Retry.
        val state = _uiState.value
        if (online && state.codeFailed) state.phase?.let { scan.loadCode(it, state.showsCode) }
      }
    }
    load()
  }

  /**
   * Reads the server's day again if it is unknown or over, or waits again for its end with the time
   * really left (see [HandoverDay.retry]). Called when the screen comes back to the front, and from
   * "Retry" on the note.
   */
  fun retryServerToday() = day.retry()

  /**
   * Follows the rental again after it failed to load; otherwise follows the photos again and reads
   * the code again, each only if it failed to load.
   */
  fun retry() {
    val state = _uiState.value
    if (state.loadFailed) return load()
    if (state.photosFailed) followPhotos(shownPhase, showsCheck)
    val phase = state.phase ?: return
    if (state.codeFailed) scan.loadCode(phase, state.showsCode)
  }

  /** Opens the in-app camera; the screen calls it once the permission is granted. */
  fun openCamera() = _uiState.update { it.copy(isCameraOpen = true) }

  /** Closes the in-app camera: with Back, its close button, or by itself at 20 photos. */
  fun closeCamera() = _uiState.update { it.copy(isCameraOpen = false) }

  /**
   * Adds the photo just taken at [photoUri] to the upload queue, after the ones taken before it. A
   * photo that cannot be added (see [HandoverUiState.canAddPhoto]) is deleted. The camera stays
   * open for the next one.
   */
  fun addPhoto(photoUri: String) {
    val state = _uiState.value
    val phase = state.phase
    if (state.canAddPhoto && phase != null) queue(PhotoFile(photoUri, phase))
    else deletePhoto(photoUri)
  }

  /** Adds again the photo at [photoUri] whose adding failed, after the ones waiting. */
  fun retryUpload(photoUri: String) {
    val failed = _uiState.value.failedPhotos.find { it.uri == photoUri } ?: return
    if (!_uiState.value.canUpload) return
    _uiState.update { it.copy(failedPhotos = it.failedPhotos - failed) }
    queue(failed)
  }

  /** Checks and sends the [code] the user scanned (see [HandoverScan.onCodeScanned]). */
  fun onCodeScanned(code: String) = scan.onCodeScanned(code)

  /**
   * Reports that Google's scanner could not open, so "Scan QR code" does not look broken. Ignored
   * when Scan cannot be pressed (see [HandoverUiState.canScan]).
   */
  fun onScannerFailed() {
    if (!_uiState.value.canScan) return
    _uiState.update { it.copy(scanError = ScanError.SCANNER_UNAVAILABLE) }
  }

  /** Deletes the file the camera prepared for a shot that failed; it was never a photo. */
  fun onCaptureFailed(photoUri: String) = deletePhoto(photoUri)

  /**
   * Arms the lender's [answer], to be confirmed by a slide, in place of the other one if that was
   * armed. Ignored when no answer can be sent (see [HandoverUiState.canSendCheck]).
   */
  fun armCheck(answer: ReturnCheck) {
    if (_uiState.value.canSendCheck) _uiState.update { it.copy(armedCheck = answer) }
  }

  /** Disarms the armed answer, so nothing is sent; an error shown stays until the next send. */
  fun disarmCheck() = _uiState.update { it.copy(armedCheck = null) }

  /**
   * Sends the armed answer: "Item is fine" releases the deposit, "Flag damage" opens a dispute.
   * Ignored when none is armed; an armed answer can always be sent, as it is disarmed as soon as it
   * cannot. An answer that could not be sent is armed again, so the lender only slides again. One
   * refused because the rental moved on is not: the other answer, or the end of the lender's time,
   * which closes the rental as fine, moved it on from Returned (see [ReturnCheck.other]), so the
   * other one counts as sent, and the screen shows what it did to the deposit.
   */
  fun sendCheck() {
    val answer = _uiState.value.armedCheck ?: return
    _uiState.update { it.copy(armedCheck = null, sendingCheck = answer, failedCheck = null) }
    viewModelScope.launch {
      val failure = send(answer).exceptionOrNull()
      val error =
          when (failure) {
            null -> null
            is RentalChangedException -> CheckError.RENTAL_CHANGED
            else -> CheckError.NOT_SENT
          }
      _uiState.update {
        it.copy(
                armedCheck = answer.takeIf { error == CheckError.NOT_SENT },
                sendingCheck = null,
                failedCheck = error?.let { reason -> FailedCheck(answer, reason) },
                checkSent =
                    when (error) {
                      null -> answer
                      CheckError.RENTAL_CHANGED -> answer.other
                      CheckError.NOT_SENT -> null
                    },
            )
            .disarmedIfCannotSend()
      }
    }
  }

  /** Sends the lender's [answer] to the server. */
  private suspend fun send(answer: ReturnCheck): Result<Unit> =
      when (answer) {
        ReturnCheck.ITEM_FINE -> handoverRepository.confirmReturnOk(rentalId)
        ReturnCheck.DAMAGE_FLAGGED -> disputeRepository.openDispute(rentalId)
      }

  /** Puts [photo] after the photos waiting to be added, and starts adding them if none is. */
  private fun queue(photo: PhotoFile) {
    _uiState.update { it.copy(addingPhotos = it.addingPhotos + photo) }
    if (addingJob?.isActive != true) addingJob = viewModelScope.launch { addWaitingPhotos() }
  }

  /**
   * Adds the photos waiting, oldest first, one after another, so the camera never waits for them
   * and each takes its own slot. One that can no longer be sent (see [HandoverUiState.isStale]) is
   * deleted instead; one whose adding fails is kept to try again, and the next ones still go.
   */
  private suspend fun addWaitingPhotos() {
    while (true) {
      val photo = _uiState.value.addingPhotos.firstOrNull() ?: return
      val stale = _uiState.value.isStale(photo)
      val shown = _uiState.value.photos.size
      addingNow = photo
      val added = !stale && add(photo)
      addingNow = null
      // The queue keeps its own copy of an added photo; a stale one is never sent.
      val done = added || stale
      if (done) deletePhoto(photo.uri)
      // An added photo stays counted as being added until the queue's list shows it, so the
      // count behind the cap of 20 never drops by 1 in between (a photo taken then would find
      // every slot taken). A list that is late, or shows another change, stops the wait.
      if (added)
          withTimeoutOrNull(SHOW_ADDED_TIMEOUT_MS) { _uiState.first { it.photos.size > shown } }
      _uiState.update {
        val failed = if (done) it.failedPhotos else it.failedPhotos + photo
        it.copy(addingPhotos = it.addingPhotos - photo, failedPhotos = failed)
      }
      // A scan may have moved the rental on, or midnight the day, while it was added.
      dropStaleFailedPhotos()
    }
  }

  /** Adds [photo] to the upload queue; true when it was. */
  private suspend fun add(photo: PhotoFile): Boolean {
    // Taken now by the server's clock, from the pair saved when Handover read the day, so it
    // needs no network; the queue sends it with this time, even much later.
    val takenAt = serverClock.savedNow() ?: return false
    return handoverRepository.addPhoto(rentalId, photo.phase, photo.uri, takenAt).isSuccess
  }

  /**
   * Deletes the photos whose adding failed once they can no longer be sent (see
   * [HandoverUiState.isStale]).
   */
  private fun dropStaleFailedPhotos() {
    val stale = _uiState.value.failedPhotos.filter { _uiState.value.isStale(it) }
    if (stale.isEmpty()) return
    stale.forEach { deletePhoto(it.uri) }
    _uiState.update { it.copy(failedPhotos = it.failedPhotos - stale.toSet()) }
  }

  private fun load() {
    rentalJob?.cancel()
    scan.cancelCode()
    followPhotos(null)
    scan.followQueued(null)
    show(HandoverUiState())
    val uid = authRepository.getCurrentUser()?.uid
    if (uid == null) {
      show(HandoverUiState(isLoading = false, loadFailed = true))
      return
    }
    rentalJob = viewModelScope.launch {
      rentalRepository
          .observeRental(rentalId)
          .catch {
            followPhotos(null)
            show(HandoverUiState(isLoading = false, loadFailed = true))
          }
          .collect { rental ->
            if (rental == null) {
              // Offline, the phone's cache can miss a rental that still exists: an error to retry,
              // which coming back online loads again, not a deleted rental. Either way the photo
              // waiting for a retry is kept, for a rental that comes back with its phase.
              val isOffline = _uiState.value.isOffline
              followPhotos(null)
              show(
                  HandoverUiState(isLoading = false, loadFailed = isOffline, notFound = !isOffline)
              )
            } else {
              showRental(rental, uid)
            }
          }
    }
  }

  /**
   * Shows [rental] as seen by [uid], keeping the photos, the upload and the lender's answer, and
   * follows other photos and reads another code when its status changed the phase shown. A pickup
   * shown when the rental is picked up stays on screen, marked [HandoverUiState.isPickedUp], even
   * after a reload. A photo that failed to upload and can no longer be sent is deleted.
   */
  private fun showRental(rental: Rental, uid: String) {
    val shown = _uiState.value
    val pickedUp = showedPickup && rental.status in PICKED_UP
    val phase = if (pickedUp) HandoverPhase.PICKUP else HandoverPhase.fromStatus(rental.status)
    if (phase == HandoverPhase.PICKUP) showedPickup = true
    val isLender = uid == rental.ownerId
    val phaseChanged = phase != shown.phase
    _uiState.update {
      val updated =
          it.copy(
              isLoading = false,
              loadFailed = false,
              notFound = false,
              isLender = isLender,
              itemTitle = rental.listingTitle,
              otherPersonName = rental.otherPersonName(uid),
              phase = phase,
              pickupDate = rental.startDate,
              returnDate = rental.endDate,
              earlyReturnAccepted = rental.earlyReturnAccepted,
              isReturned = rental.status == RentalStatus.RETURNED,
              deposit = rental.deposit,
              lateFees = rental.lateFees,
              isPickedUp = pickedUp,
          )
      // The code and the scan belong to one phase.
      (if (phaseChanged) updated.withoutScan() else updated).disarmedIfCannotSend()
    }
    dropStaleFailedPhotos()
    if (phaseChanged) {
      // A code still being read for the phase shown before must not land in this one; loadCode
      // cancels it too, so this matters when no phase is shown any more.
      scan.cancelCode()
      phase?.let { scan.loadCode(it, _uiState.value.showsCode) }
      scan.followQueued(phase)
      // Read after the rental is shown, not awaited with it: the Function can take seconds on a
      // cold start. Only a rental that takes photos needs the day, read when its phase is first
      // shown and kept on later changes; an unknown day is read again by retryServerToday, not on
      // each change (a chat message changes the rental too).
      if (phase != null && _uiState.value.serverToday == null) day.read()
    }
    val check = _uiState.value.isReturnCheck
    if (phase != shownPhase || check != showsCheck) followPhotos(phase, check)
  }

  /**
   * Shows [state] (loading, an error or a missing rental), keeping what is read or followed apart:
   * whether the phone is online, the server's day, the photos being added or waiting for a retry, a
   * scan being sent, and the lender's answer being sent, failed or already applied, so the answer
   * is never sent twice. No answer stays armed, since none can be sent without a rental.
   */
  private fun show(state: HandoverUiState) = _uiState.update {
    state.copy(
        isOffline = it.isOffline,
        serverToday = it.serverToday,
        isReadingServerToday = it.isReadingServerToday,
        isDayOver = it.isDayOver,
        addingPhotos = it.addingPhotos,
        failedPhotos = it.failedPhotos,
        isCameraOpen = it.isCameraOpen,
        isSendingScan = it.isSendingScan,
        sendingCheck = it.sendingCheck,
        failedCheck = it.failedCheck,
        checkSent = it.checkSent,
    )
  }

  /**
   * Deletes the files of the photos not added to the queue yet, waiting or failed: once the screen
   * is left, they are not sent. Leaving waits while photos are being added (see [HandoverScreen]),
   * so this happens only when the app closes the screen itself.
   */
  override fun onCleared() {
    val state = _uiState.value
    // The photo being added may be copied by the queue right now: its file is left, and the
    // camera deletes it with the other leftovers a day later if the copy did not finish.
    (state.addingPhotos - setOfNotNull(addingNow) + state.failedPhotos).forEach {
      deletePhoto(it.uri)
    }
  }

  /**
   * Follows the photos of [phase], or with [check] those of the lender's check of a returned item:
   * the pickup photos in `pickupPhotos` and the return photos in `photos`. None are followed when
   * [phase] is null and [check] is false. The photos shown before are cleared.
   */
  private fun followPhotos(phase: HandoverPhase?, check: Boolean = false) {
    photosJob?.cancel()
    shownPhase = phase
    showsCheck = check
    val phases =
        if (check) listOf(HandoverPhase.RETURN, HandoverPhase.PICKUP) else listOfNotNull(phase)
    _uiState.update {
      it.copy(
          photos = emptyList(),
          pickupPhotos = emptyList(),
          refusedPhotos = 0,
          isLoadingPhotos = phases.isNotEmpty(),
          photosFailed = false,
      )
    }
    if (phases.isEmpty()) return
    photosJob = viewModelScope.launch {
      val read = mutableSetOf<HandoverPhase>()
      phases.forEach { shown ->
        launch {
          handoverRepository
              .observeMyPhotos(rentalId, shown)
              .catch { _uiState.update { it.copy(photosFailed = true, isLoadingPhotos = false) } }
              .collect { all ->
                // A photo the server refused is not one of the user's photos: it is only counted.
                val (refused, photos) = all.partition { it.sync == PhotoSync.REFUSED }
                read += shown
                _uiState.update {
                  val withPhotos =
                      if (check && shown == HandoverPhase.PICKUP) it.copy(pickupPhotos = photos)
                      else it.copy(photos = photos, refusedPhotos = refused.size)
                  withPhotos.copy(isLoadingPhotos = read.size < phases.size)
                }
              }
        }
      }
    }
  }

  /** [this] without the code and the scan of the phase shown before. */
  private fun HandoverUiState.withoutScan(): HandoverUiState =
      copy(
          code = null,
          codeFingerprint = null,
          codeFailed = false,
          scanConfirmed = false,
          scanError = null,
      )

  private companion object {
    /** How long an added photo waits for the queue's list to show it, in milliseconds. */
    const val SHOW_ADDED_TIMEOUT_MS = 2_000L

    /** The statuses of a rental whose item has been picked up. */
    val PICKED_UP =
        setOf(
            RentalStatus.ACTIVE,
            RentalStatus.RETURNED,
            RentalStatus.OVERDUE,
            RentalStatus.DISPUTED,
            RentalStatus.LOST,
            RentalStatus.CLOSED,
        )
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val rentalId: String,
      private val rentalRepository: RentalRepository,
      private val handoverRepository: HandoverRepository,
      private val disputeRepository: DisputeRepository,
      private val authRepository: AuthRepository,
      private val connectivityRepository: ConnectivityRepository,
      private val serverClock: ServerClock,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(HandoverViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return HandoverViewModel(
          rentalId,
          rentalRepository,
          handoverRepository,
          disputeRepository,
          authRepository,
          connectivityRepository,
          serverClock,
      )
          as T
    }
  }
}
