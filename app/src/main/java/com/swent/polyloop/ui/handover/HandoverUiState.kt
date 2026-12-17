// Made with Claude.

package com.swent.polyloop.ui.handover

import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.rental.Rental
import java.time.LocalDate

/** Why a scanned code was not confirmed. */
enum class ScanError {
  /** The code is not the one of this rental and phase. */
  WRONG_CODE,
  /** The scan could not be sent (e.g. the connection dropped); scanning again sends it again. */
  NOT_SENT,
  /**
   * The server refused the pickup scan: it is not the pickup day by its clock. Scan is only
   * possible on that day, so the day ended before the server got the scan (sent across midnight, or
   * queued too long), and the pickup can no longer be confirmed.
   */
  NOT_PICKUP_DAY,
  /**
   * The server refused the scan for a reason it does not name (e.g. before the return day, by its
   * clock, or, at pickup, a price that cannot be paid for a rental sent before requests held their
   * price); scanning again only helps once that is fixed.
   */
  REFUSED,
  /** The rental can no longer take the scan, e.g. it was cancelled meanwhile. */
  RENTAL_CHANGED,
  /** Google's scanner could not open, e.g. while it is being downloaded; scanning again retries. */
  SCANNER_UNAVAILABLE,
}

/**
 * The photo file at [uri], taken in [phase], the only phase it can be sent in, not in the upload
 * queue yet: waiting to be added to it, or whose adding failed.
 */
data class PhotoFile(val uri: String, val phase: HandoverPhase)

/** The lender's answer once the item is back: it came back fine, or it is damaged. */
enum class ReturnCheck {
  ITEM_FINE,
  DAMAGE_FLAGGED;

  /**
   * The other answer, whose effect a Returned rental shows when this one is refused: either the
   * other answer was sent first, or the lender's time was up (`RETURN_CHECK_HOURS`) and the server
   * closed the rental as fine. The second only refuses [DAMAGE_FLAGGED], as "Item is fine" succeeds
   * on a rental already closed as fine, so the other answer is right in both cases. A Function that
   * would move a Returned rental on in any other way must change how [CheckError.RENTAL_CHANGED] is
   * shown.
   */
  val other: ReturnCheck
    get() = if (this == ITEM_FINE) DAMAGE_FLAGGED else ITEM_FINE
}

/** Why the lender's answer to the return check was not sent. */
enum class CheckError {
  /**
   * The answer could not be sent (e.g. the connection dropped, or a refusal the server does not
   * name); sending the same answer again may work, and succeeds if the server had applied it.
   */
  NOT_SENT,
  /**
   * The rental moved on: the other answer was applied first (e.g. its reply was lost, or it was
   * sent from another phone), or the lender's time was up and the rental closed as fine. The other
   * answer then counts as sent and no answer can be sent any more.
   */
  RENTAL_CHANGED,
}

/** The lender's [answer] that was not sent, and why. */
data class FailedCheck(val answer: ReturnCheck, val error: CheckError)

/**
 * State of the Handover screen for one rental, as seen by the signed-in user.
 *
 * @property loadFailed true when the rental could not be read, is missing from the phone's cache
 *   while offline, or nobody is signed in.
 * @property notFound true when there is no such rental, as the phone can tell only online.
 * @property otherPersonName the borrower for the lender, the owner for the borrower; can be "".
 * @property phase the phase photos are taken in, or null when the rental's status takes none.
 * @property pickupDate the rental's first day, the only day the pickup can be done.
 * @property returnDate the rental's last day, from which the item can be returned.
 * @property earlyReturnAccepted true once the lender accepted an early return: the item can be
 *   returned before [returnDate] then.
 * @property serverToday today by the server's clock, read only when photos are taken in [phase];
 *   null until it is read, when it is unknown (the server was not reached since the phone booted),
 *   and from midnight on once the rental no longer takes photos. A pickup done keeps its day, which
 *   is not read again.
 * @property isReadingServerToday true while [serverToday] is being read, so the screen can tell a
 *   read still running from an unknown day.
 * @property isDayOver true once the end of [serverToday] is noticed (at midnight, or when the
 *   screen comes back after the phone slept past it) until the new day is read: the day stays
 *   shown, so its note does not blink, but no photo, QR code or scan is taken on it any more.
 * @property isReturned true once the return was scanned and the lender has not checked the item.
 * @property deposit the deposit accepted, in PolyPoints; 0 when it is not known.
 * @property lateFees the late fees already taken from [deposit], in PolyPoints.
 * @property photos the photos the signed-in user took in [phase], oldest first; on the lender's
 *   check of a returned item, their return photos.
 * @property pickupPhotos on the lender's check of a returned item, their pickup photos, oldest
 *   first; empty otherwise.
 * @property isLoadingPhotos true until the photos followed are read for the first time; only the
 *   lender's check shows it.
 * @property photosFailed true when the photos could not be loaded.
 * @property refusedPhotos how many of the user's photos of [phase] the server refused; they are not
 *   in [photos].
 * @property addingPhotos the photos taken and not in the upload queue yet, oldest first: the first
 *   one is being added, the others wait for their turn, so each takes its own slot.
 * @property failedPhotos the photos that could not be added to the queue, oldest first, each kept
 *   to try again on its own.
 * @property isCameraOpen true while the in-app camera is shown. It stays open after each photo and
 *   closes with its close button or Back, or by itself at 20 photos, through
 *   [HandoverViewModel.closeCamera]. A reload, a load error or a missing rental does not close it.
 * @property isOffline true while the phone has no connection; photos still go into the upload
 *   queue, which sends them once it is back.
 * @property code the secret code the user shows as a QR code, when they show it (see [showsCode]);
 *   null until read.
 * @property codeFingerprint the fingerprint of the code the user scans, when they scan; null until
 *   read.
 * @property codeFailed true when the code or its fingerprint could not be read, or does not exist
 *   yet; [HandoverViewModel.retry] reads it again, and so does the phone coming back online.
 * @property isSendingScan true while a scanned code is being sent to the server.
 * @property scanConfirmed true once the server confirmed the scan.
 * @property scanQueued true while a scan checked offline waits in the upload queue, which sends it
 *   once the phone is back online: the user is done, as after [scanConfirmed].
 * @property scanError why the last scan was not confirmed, or null; for a queued scan the server
 *   refused, the reason it gave.
 * @property isPickedUp true once the rental is picked up (ACTIVE or later) while the screen shows
 *   its pickup, seen live on both phones: no more photos, no QR and no scan. A screen opened on a
 *   picked-up rental shows its return instead.
 * @property armedCheck the lender's answer tapped and waiting to be confirmed by a slide, or null;
 *   only one at a time, and none while it cannot be sent (see [canSendCheck]).
 * @property sendingCheck the lender's answer being sent, or null when none is.
 * @property failedCheck the lender's last answer that was not sent, kept until the next one is.
 * @property checkSent the lender's answer the server applied, so none is sent twice: the one sent,
 *   or the other one when the server refused it as the rental moved on.
 */
data class HandoverUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val notFound: Boolean = false,
    val isLender: Boolean = false,
    val itemTitle: String = "",
    val otherPersonName: String = "",
    val phase: HandoverPhase? = null,
    val pickupDate: LocalDate? = null,
    val returnDate: LocalDate? = null,
    val earlyReturnAccepted: Boolean = false,
    val serverToday: LocalDate? = null,
    val isReadingServerToday: Boolean = false,
    val isDayOver: Boolean = false,
    val isReturned: Boolean = false,
    val deposit: Int = 0,
    val lateFees: Int = 0,
    val photos: List<HandoverPhoto> = emptyList(),
    val pickupPhotos: List<HandoverPhoto> = emptyList(),
    val isLoadingPhotos: Boolean = false,
    val photosFailed: Boolean = false,
    val refusedPhotos: Int = 0,
    val addingPhotos: List<PhotoFile> = emptyList(),
    val failedPhotos: List<PhotoFile> = emptyList(),
    val isCameraOpen: Boolean = false,
    val isOffline: Boolean = false,
    val code: String? = null,
    val codeFingerprint: String? = null,
    val codeFailed: Boolean = false,
    val isSendingScan: Boolean = false,
    val scanConfirmed: Boolean = false,
    val scanQueued: Boolean = false,
    val scanError: ScanError? = null,
    val isPickedUp: Boolean = false,
    val armedCheck: ReturnCheck? = null,
    val sendingCheck: ReturnCheck? = null,
    val failedCheck: FailedCheck? = null,
    val checkSent: ReturnCheck? = null,
) {
  /** True while a photo is being added to the upload queue. */
  val isUploading: Boolean
    get() = addingPhotos.isNotEmpty()

  /**
   * The user's photos of [phase], counting the ones still being added and the ones that failed,
   * which take a slot once they are added: what the cap of 20 and the camera's count go by.
   */
  val photoCount: Int
    get() = photos.size + addingPhotos.size + failedPhotos.size

  /** What is left of the deposit once the late fees are taken from it, never below 0. */
  val depositHeld: Int
    get() = Rental.depositLeft(deposit, lateFees)

  /**
   * True on the pickup day by the server's clock, never by the phone's, whose date the user can
   * change. False while the server's day is unknown.
   */
  val isPickupDay: Boolean
    get() = pickupDate != null && pickupDate == serverToday

  /**
   * True from the rental's last day on, by the server's clock, never by the phone's, and false
   * while the server's day is unknown; or on any day, even unknown, once the lender accepted an
   * early return, as the server then accepts the scan whatever the day.
   */
  val isReturnDay: Boolean
    get() =
        earlyReturnAccepted ||
            (returnDate != null && serverToday != null && !serverToday.isBefore(returnDate))

  /** How many more photos are needed before the handover can go on; 0 once there are enough. */
  val photosNeeded: Int
    get() = (HandoverPhoto.MIN_PHOTOS - photos.size).coerceAtLeast(0)

  /** True on the day photos of [phase] can be taken: the pickup day, or from the return day on. */
  val isHandoverDay: Boolean
    get() =
        when (phase) {
          HandoverPhase.PICKUP -> isPickupDay
          HandoverPhase.RETURN -> isReturnDay
          null -> false
        }

  /**
   * True when a photo can be added to the upload queue, online or offline: on the handover day and
   * not past its end, before the pickup is confirmed or its scan queued. A failed photo can then be
   * tried again, as it is already counted.
   */
  val canUpload: Boolean
    get() = isHandoverDay && !isDayOver && !isPickedUp && !scanQueued

  /** True when a new photo can be taken: one can be uploaded, and fewer than 20 are counted. */
  val canAddPhoto: Boolean
    get() = canUpload && photoCount < HandoverPhoto.MAX_PHOTOS

  /**
   * True when [photo] can no longer be sent: the phase shown is not the one it was taken in, the
   * pickup was confirmed (the rules refuse it), or the server's day is known and photos of that
   * phase are not taken on it. False while no rental is shown (loading, failed or missing) or the
   * day is unknown, as neither tells.
   */
  fun isStale(photo: PhotoFile): Boolean {
    if (isLoading || loadFailed || notFound) return false
    val isOffDay = serverToday != null && !isHandoverDay
    return photo.phase != phase || isPickedUp || isOffDay
  }

  /**
   * True when the user shows the QR code in [phase]: the person giving the item, so the lender at
   * pickup and the borrower at return. The other person scans it.
   */
  val showsCode: Boolean
    get() = phase != null && isLender == (phase == HandoverPhase.PICKUP)

  /**
   * True when the QR code is shown: on the handover day and not past its end, before the pickup is
   * confirmed, once the user has 3 photos and the code.
   */
  val canShowCode: Boolean
    get() =
        showsCode && isHandoverDay && !isDayOver && !isPickedUp && photosNeeded == 0 && code != null

  /**
   * True when "Scan QR code" can be pressed: on the handover day and not past its end, once the
   * user has 3 photos and the fingerprint, and not while a scan is being sent, once one is
   * confirmed, queued or the rental is picked up, or once the server said the rental changed.
   * Offline, only the pickup can be scanned (into the upload queue); the return needs a connection.
   */
  val canScan: Boolean
    get() =
        phase != null &&
            (phase == HandoverPhase.PICKUP || !isOffline) &&
            !showsCode &&
            isHandoverDay &&
            !isDayOver &&
            photosNeeded == 0 &&
            codeFingerprint != null &&
            !isSendingScan &&
            !scanConfirmed &&
            !scanQueued &&
            scanError != ScanError.RENTAL_CHANGED &&
            !isPickedUp

  /**
   * True when the lender checks the returned item; the borrower only waits for them. It stays true
   * while their answer is sent, once it is, and once it failed, even if the rental moves on
   * meanwhile: an answer the server applied but whose reply was lost moves the rental on, and the
   * lender then sees the error and sends it again, which the server accepts as already done.
   */
  val isReturnCheck: Boolean
    get() =
        isLender && (isReturned || sendingCheck != null || checkSent != null || failedCheck != null)

  /** True when the lender can answer: online, with no answer being sent or already applied. */
  val canSendCheck: Boolean
    get() = isReturnCheck && !isOffline && sendingCheck == null && checkSent == null

  /** [this] without its armed answer once that answer cannot be sent, e.g. offline. */
  internal fun disarmedIfCannotSend(): HandoverUiState =
      if (armedCheck != null && !canSendCheck) copy(armedCheck = null) else this
}
