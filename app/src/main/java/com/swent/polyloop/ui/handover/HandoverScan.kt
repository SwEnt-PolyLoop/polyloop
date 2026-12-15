// Made with Claude.

package com.swent.polyloop.ui.handover

import com.swent.polyloop.model.handover.HandoverCode
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverRepository
import com.swent.polyloop.model.handover.NotPickupDayException
import com.swent.polyloop.model.handover.RentalChangedException
import com.swent.polyloop.model.handover.ScanRefusedException
import com.swent.polyloop.model.handover.WrongCodeException
import com.swent.polyloop.model.rental.ServerClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The QR part of the handover of the rental [rentalId], which [HandoverViewModel] owns: it reads
 * the code to show or the fingerprint of the one to scan, checks and sends a scanned code, and
 * follows a scan waiting in the upload queue. It writes what it reads into [state] and runs in
 * [scope].
 */
internal class HandoverScan(
    private val rentalId: String,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<HandoverUiState>,
    private val handoverRepository: HandoverRepository,
    private val serverClock: ServerClock,
) {

  private var codeJob: Job? = null
  private var queuedScanJob: Job? = null

  /**
   * Checks the [code] the user scanned against its fingerprint, then sends it to the server, or,
   * offline, puts it in the upload queue with the time it was scanned by [serverClock]. A wrong
   * code is refused on the phone and not sent. Ignored when Scan cannot be pressed (see
   * [HandoverUiState.canScan]).
   */
  fun onCodeScanned(code: String) {
    val shown = state.value
    val phase = shown.phase ?: return
    val fingerprint = shown.codeFingerprint ?: return
    if (!shown.canScan) return
    if (!HandoverCode.matches(code, fingerprint)) {
      state.update { it.copy(scanError = ScanError.WRONG_CODE) }
      return
    }
    state.update { it.copy(isSendingScan = true, scanError = null) }
    scope.launch {
      if (shown.isOffline) {
        // The queue sends it later; followQueued shows it as queued, then its outcome. Its time
        // comes from the saved pair, like a photo's, so it never waits for the server.
        val scannedAt = serverClock.savedNow()
        val queued =
            scannedAt != null &&
                handoverRepository.queueScan(rentalId, phase, code, scannedAt).isSuccess
        val error = ScanError.NOT_SENT.takeUnless { queued }
        state.update { it.copy(isSendingScan = false, scanError = error) }
        return@launch
      }
      val failure = handoverRepository.confirmScan(rentalId, phase, code).exceptionOrNull()
      state.update {
        it.copy(
            isSendingScan = false,
            scanConfirmed = failure == null,
            scanError = failure?.let(::scanErrorOf),
        )
      }
    }
  }

  /**
   * Follows the scan of [phase] waiting in the upload queue, if any: [HandoverUiState.scanQueued]
   * while it waits, then nothing once it is sent (the rental then moves on), or its refusal as the
   * scan's error, which also shows a refusal that came while the screen was closed. Follows none
   * when [phase] is null.
   */
  fun followQueued(phase: HandoverPhase?) {
    queuedScanJob?.cancel()
    state.update { it.copy(scanQueued = false) }
    if (phase == null) return
    queuedScanJob = scope.launch {
      handoverRepository.observeQueuedScan(rentalId, phase).collect { queued ->
        val refusal = queued?.refusal
        state.update {
          it.copy(
              scanQueued = queued != null && refusal == null,
              scanError = refusal?.let(::scanErrorOf) ?: it.scanError,
          )
        }
      }
    }
  }

  /**
   * Reads the code to show if the user [shows] it, otherwise the fingerprint of the one to scan.
   */
  fun loadCode(phase: HandoverPhase, shows: Boolean) {
    codeJob?.cancel()
    state.update { it.copy(codeFailed = false) }
    codeJob = scope.launch {
      val result =
          if (shows) handoverRepository.getCodeToShow(rentalId, phase)
          else handoverRepository.getCodeFingerprint(rentalId, phase)
      // A code not made yet cannot be used either, so it is reported the same way, with Retry.
      // The server makes the code when the offer is accepted, so only a pickup rental accepted
      // before #435, or a rental already active before #489, has none.
      val value = result.getOrNull()
      state.update {
        when {
          value == null -> it.copy(codeFailed = true)
          shows -> it.copy(code = value)
          else -> it.copy(codeFingerprint = value)
        }
      }
    }
  }

  /** Stops reading a code, so a code read for the phase shown before never lands in another one. */
  fun cancelCode() {
    codeJob?.cancel()
  }

  /** The message for a scan [failure] of [HandoverRepository.confirmScan]. */
  private fun scanErrorOf(failure: Throwable): ScanError =
      when (failure) {
        is WrongCodeException -> ScanError.WRONG_CODE
        is RentalChangedException -> ScanError.RENTAL_CHANGED
        is NotPickupDayException -> ScanError.NOT_PICKUP_DAY
        is ScanRefusedException -> ScanError.REFUSED
        else -> ScanError.NOT_SENT
      }
}
