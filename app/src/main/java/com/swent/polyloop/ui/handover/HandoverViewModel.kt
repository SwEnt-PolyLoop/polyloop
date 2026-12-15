// Made with Claude.

package com.swent.polyloop.ui.handover

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.handover.HandoverCode
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverRepository
import com.swent.polyloop.model.handover.PhotoSync
import com.swent.polyloop.model.handover.RentalChangedException
import com.swent.polyloop.model.handover.ScanRefusedException
import com.swent.polyloop.model.handover.WrongCodeException
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.createlisting.deletePhotoFile
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

  private var rentalJob: Job? = null
  private var photosJob: Job? = null
  private var codeJob: Job? = null
  private var queuedScanJob: Job? = null
  private var serverTodayRead: Job? = null
  private var midnightRead: Job? = null

  // The phase whose photos are followed; null when none.
  private var shownPhase: HandoverPhase? = null

  // True while the photos of the lender's check are followed.
  private var showsCheck = false

  // When the server's day shown ends, in [elapsedRealtime] time; null while the day is unknown.
  private var dayEndsAt: Long? = null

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
          retryServerToday()
        }
        wasOnline = online
        // Back online: a code that could not be read (e.g. no copy on the phone) is read again,
        // so nobody has to press Retry.
        val state = _uiState.value
        if (online && state.codeFailed) state.phase?.let { loadCode(it, state.showsCode) }
      }
    }
    load()
  }

  /**
   * Reads today from [serverClock] for the handover, unless a read is already running. A known day
   * stays shown while it is read again, so its note does not blink.
   */
  private fun readServerToday() {
    if (serverTodayRead?.isActive == true) return
    if (_uiState.value.serverToday == null) _uiState.update { it.copy(isReadingServerToday = true) }
    serverTodayRead = viewModelScope.launch {
      val now = serverClock.now()
      val today = now?.let { ServerClock.dayOf(it) }
      _uiState.update {
        it.copy(serverToday = today, isReadingServerToday = false, isDayOver = false)
      }
      dropStaleFailedPhoto()
      if (now != null) readAgainAtMidnight(now) else forgetDayEnd()
    }
  }

  /**
   * Reads the day again at the next midnight in Zurich after the server's time [now], so a phone
   * whose clock is wrong still reads it once. The wait is counted on [elapsedRealtime], which the
   * user cannot change (see [waitForDayEnd]).
   */
  private fun readAgainAtMidnight(now: Instant) {
    val midnight = ServerClock.dayOf(now).plusDays(1).atStartOfDay(ServerClock.ZURICH).toInstant()
    dayEndsAt = elapsedRealtime() + Duration.between(now, midnight).toMillis()
    waitForDayEnd()
  }

  /**
   * Waits until [dayEndsAt], then reads the day again; a rental that no longer takes photos needs
   * no day, so it is forgotten instead, and read again if photos are taken again. A pickup done
   * keeps its day, so the screen still shows it as done, not as a pickup on another day. [delay]
   * stops while the phone sleeps, so a sleep shifts the wait: [retryServerToday] starts it again
   * with the time really left when the screen comes back.
   */
  private fun waitForDayEnd() {
    val endsAt = dayEndsAt ?: return
    midnightRead?.cancel()
    midnightRead = viewModelScope.launch {
      delay(endsAt - elapsedRealtime())
      if (_uiState.value.isPickedUp) return@launch
      if (_uiState.value.phase != null) {
        endDay()
        readServerToday()
      } else {
        dayEndsAt = null
        _uiState.update { it.copy(serverToday = null) }
      }
    }
  }

  /**
   * Marks the day as over. A scan message from that day goes with it, so a message shown afterwards
   * can only be the answer to a scan still being sent at midnight, which the screen keeps showing.
   */
  private fun endDay() = _uiState.update { it.copy(isDayOver = true, scanError = null) }

  private fun forgetDayEnd() {
    midnightRead?.cancel()
    dayEndsAt = null
  }

  /**
   * Reads the server's day again when the rental takes photos and the day is unknown, e.g. after
   * the server failed to answer while the phone was online, or over: its midnight passed while the
   * phone slept, which stops the wait for it. A day not over yet is waited for again with the time
   * really left, which a sleep shifted. Called when the screen comes back to the front, and from
   * "Retry" on the note. An unknown day is not read offline, where coming back online reads it; a
   * day that is over is, as [serverClock] works it out from its last answer. A pickup done keeps
   * its day (see [waitForDayEnd]).
   */
  fun retryServerToday() {
    val state = _uiState.value
    if (state.phase == null || state.isPickedUp) return
    val isDayOver = dayEndsAt?.let { elapsedRealtime() >= it } == true
    when {
      isDayOver -> {
        endDay()
        readServerToday()
      }
      state.serverToday == null -> if (!state.isOffline) readServerToday()
      else -> waitForDayEnd()
    }
  }

  /**
   * Follows the rental again after it failed to load; otherwise follows the photos again and reads
   * the code again, each only if it failed to load.
   */
  fun retry() {
    val state = _uiState.value
    if (state.loadFailed) return load()
    if (state.photosFailed) followPhotos(shownPhase, showsCheck)
    val phase = state.phase ?: return
    if (state.codeFailed) loadCode(phase, state.showsCode)
  }

  /** Opens the in-app camera for one photo; the screen calls it once the permission is granted. */
  fun openCamera() = _uiState.update { it.copy(isCameraOpen = true) }

  /** Closes the in-app camera: with Back, its close button, or by itself after a photo's flash. */
  fun closeCamera() = _uiState.update { it.copy(isCameraOpen = false) }

  /**
   * Uploads the photo just taken at [photoUri]. A photo that cannot be added (see
   * [HandoverUiState.canAddPhoto]) is deleted. The camera stays open: it closes itself once the
   * photo's flash is over, through [closeCamera].
   */
  fun addPhoto(photoUri: String) {
    if (_uiState.value.canAddPhoto) upload(photoUri) else deletePhoto(photoUri)
  }

  /** Uploads again the photo whose upload failed. */
  fun retryUpload() {
    val uri = _uiState.value.failedPhotoUri ?: return
    if (_uiState.value.canUpload) upload(uri)
  }

  /**
   * Checks the [code] the user scanned against its fingerprint, then sends it to the server, or,
   * offline, puts it in the upload queue with the time it was scanned by [serverClock]. A wrong
   * code is refused on the phone and not sent. Ignored when Scan cannot be pressed (see
   * [HandoverUiState.canScan]).
   */
  fun onCodeScanned(code: String) {
    val state = _uiState.value
    val phase = state.phase ?: return
    val fingerprint = state.codeFingerprint ?: return
    if (!state.canScan) return
    if (!HandoverCode.matches(code, fingerprint)) {
      _uiState.update { it.copy(scanError = ScanError.WRONG_CODE) }
      return
    }
    _uiState.update { it.copy(isSendingScan = true, scanError = null) }
    viewModelScope.launch {
      if (state.isOffline) {
        // The queue sends it later; followQueuedScan shows it as queued, then its outcome. Its
        // time comes from the saved pair, like a photo's, so it never waits for the server.
        val scannedAt = serverClock.savedNow()
        val queued =
            scannedAt != null &&
                handoverRepository.queueScan(rentalId, phase, code, scannedAt).isSuccess
        val error = ScanError.NOT_SENT.takeUnless { queued }
        _uiState.update { it.copy(isSendingScan = false, scanError = error) }
        return@launch
      }
      val failure = handoverRepository.confirmScan(rentalId, phase, code).exceptionOrNull()
      _uiState.update {
        it.copy(
            isSendingScan = false,
            scanConfirmed = failure == null,
            scanError = failure?.let(::scanErrorOf),
        )
      }
    }
  }

  /** The message for a scan [failure] of [HandoverRepository.confirmScan]. */
  private fun scanErrorOf(failure: Throwable): ScanError =
      when (failure) {
        is WrongCodeException -> ScanError.WRONG_CODE
        is RentalChangedException -> ScanError.RENTAL_CHANGED
        is ScanRefusedException -> ScanError.REFUSED
        else -> ScanError.NOT_SENT
      }

  /**
   * Follows the scan of [phase] waiting in the upload queue, if any: [HandoverUiState.scanQueued]
   * while it waits, then nothing once it is sent (the rental then moves on), or its refusal as the
   * scan's error, which also shows a refusal that came while the screen was closed. Follows none
   * when [phase] is null.
   */
  private fun followQueuedScan(phase: HandoverPhase?) {
    queuedScanJob?.cancel()
    _uiState.update { it.copy(scanQueued = false) }
    if (phase == null) return
    queuedScanJob = viewModelScope.launch {
      handoverRepository.observeQueuedScan(rentalId, phase).collect { queued ->
        val refusal = queued?.refusal
        _uiState.update {
          it.copy(
              scanQueued = queued != null && refusal == null,
              scanError = refusal?.let(::scanErrorOf) ?: it.scanError,
          )
        }
      }
    }
  }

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
   * refused because the rental moved on is not: only the other answer can have moved it on from
   * Returned, so that one counts as sent, and the screen shows what it did to the deposit.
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

  private fun upload(photoUri: String) {
    val phase = _uiState.value.phase ?: return
    _uiState.update { it.copy(isUploading = true, failedPhoto = null) }
    viewModelScope.launch {
      // Taken now by the server's clock, from the pair saved when Handover read the day, so it
      // needs no network; the queue sends it with this time, even much later.
      val takenAt = serverClock.savedNow()
      val uploaded =
          takenAt != null &&
              handoverRepository.addPhoto(rentalId, phase, photoUri, takenAt).isSuccess
      if (uploaded) deletePhoto(photoUri) // the queue keeps its own copy
      _uiState.update {
        it.copy(
            isUploading = false,
            failedPhoto = FailedPhoto(photoUri, phase).takeUnless { uploaded },
        )
      }
      // A scan may have moved the rental on, or midnight the day, while it uploaded.
      dropStaleFailedPhoto()
    }
  }

  /**
   * Deletes the photo whose upload failed once it can no longer be sent: the phase shown is not the
   * one it was taken in, the pickup was confirmed (the rules refuse it), or the server's day is
   * known and photos of that phase are not taken on it. It is kept while no rental is shown
   * (loading, failed or missing) or the day is unknown, as neither tells.
   */
  private fun dropStaleFailedPhoto() {
    val state = _uiState.value
    val failed = state.failedPhoto ?: return
    if (state.isLoading || state.loadFailed || state.notFound) return
    val isOffDay = state.serverToday != null && !state.isHandoverDay
    if (failed.phase == state.phase && !state.isPickedUp && !isOffDay) return
    deletePhoto(failed.uri)
    _uiState.update { it.copy(failedPhoto = null) }
  }

  private fun load() {
    rentalJob?.cancel()
    codeJob?.cancel()
    followPhotos(null)
    followQueuedScan(null)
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
              isReturned = rental.status == RentalStatus.RETURNED,
              deposit = rental.deposit,
              lateFees = rental.lateFees,
              isPickedUp = pickedUp,
          )
      // The code and the scan belong to one phase.
      (if (phaseChanged) updated.withoutScan() else updated).disarmedIfCannotSend()
    }
    dropStaleFailedPhoto()
    if (phaseChanged) {
      // A code still being read for the phase shown before must not land in this one; loadCode
      // cancels it too, so this matters when no phase is shown any more.
      codeJob?.cancel()
      phase?.let { loadCode(it, _uiState.value.showsCode) }
      followQueuedScan(phase)
      // Read after the rental is shown, not awaited with it: the Function can take seconds on a
      // cold start. Only a rental that takes photos needs the day, read when its phase is first
      // shown and kept on later changes; an unknown day is read again by retryServerToday, not on
      // each change (a chat message changes the rental too).
      if (phase != null && _uiState.value.serverToday == null) readServerToday()
    }
    val check = _uiState.value.isReturnCheck
    if (phase != shownPhase || check != showsCheck) followPhotos(phase, check)
  }

  /**
   * Shows [state] (loading, an error or a missing rental), keeping what is read or followed apart:
   * whether the phone is online, the server's day, the upload running or the photo waiting for a
   * retry, a scan being sent, and the lender's answer being sent, failed or already applied, so the
   * answer is never sent twice. No answer stays armed, since none can be sent without a rental.
   */
  private fun show(state: HandoverUiState) = _uiState.update {
    state.copy(
        isOffline = it.isOffline,
        serverToday = it.serverToday,
        isReadingServerToday = it.isReadingServerToday,
        isDayOver = it.isDayOver,
        isUploading = it.isUploading,
        failedPhoto = it.failedPhoto,
        isCameraOpen = it.isCameraOpen,
        isSendingScan = it.isSendingScan,
        sendingCheck = it.sendingCheck,
        failedCheck = it.failedCheck,
        checkSent = it.checkSent,
    )
  }

  /** Deletes the file of the photo waiting for a retry: once the screen is left, it is not sent. */
  override fun onCleared() {
    _uiState.value.failedPhotoUri?.let(deletePhoto)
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

  /**
   * Reads the code to show if the user [shows] it, otherwise the fingerprint of the one to scan.
   */
  private fun loadCode(phase: HandoverPhase, shows: Boolean) {
    codeJob?.cancel()
    _uiState.update { it.copy(codeFailed = false) }
    codeJob = viewModelScope.launch {
      val result =
          if (shows) handoverRepository.getCodeToShow(rentalId, phase)
          else handoverRepository.getCodeFingerprint(rentalId, phase)
      // A code not made yet cannot be used either, so it is reported the same way, with Retry.
      // The server makes the code when the offer is accepted, so only a pickup rental accepted
      // before #435, or a rental already active before #489, has none.
      val value = result.getOrNull()
      _uiState.update {
        when {
          value == null -> it.copy(codeFailed = true)
          shows -> it.copy(code = value)
          else -> it.copy(codeFingerprint = value)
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
