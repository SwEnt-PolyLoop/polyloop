// Made with Claude.

package com.swent.polyloop.model.handover

import com.swent.polyloop.model.rental.RentalStatus
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** When a condition photo is taken: at pickup or at return. */
enum class HandoverPhase {
  PICKUP,
  RETURN;

  companion object {
    /**
     * The phase photos are taken in for a rental in [status], or null if none can be taken: the
     * pickup while it is accepted, the return while the item is out, late or not.
     */
    fun fromStatus(status: RentalStatus): HandoverPhase? =
        when (status) {
          RentalStatus.ACCEPTED -> PICKUP
          RentalStatus.ACTIVE,
          RentalStatus.OVERDUE -> RETURN
          else -> null
        }
  }
}

/**
 * A condition photo, stored at `rentals/{rentalId}/photos/{id}`, taken by the user [takenBy] (their
 * uid); [url] is its download URL, or the phone's copy while it waits in the upload queue. [sync]
 * tells where it stands.
 */
data class HandoverPhoto(
    val id: String,
    val takenBy: String,
    val phase: HandoverPhase,
    val takenAt: Instant,
    val url: String,
    val sync: PhotoSync = PhotoSync.SENT,
) {
  companion object {
    /** Each person takes 3 to 20 photos per phase. */
    const val MIN_PHOTOS = 3
    const val MAX_PHOTOS = 20
  }
}

/**
 * Every condition photo of a rental, as [HandoverRepository.observeRentalPhotos] gives it.
 * [fromServer] is false while the list comes from this phone's copy, not confirmed by the server
 * (offline, online until the server answers, or connected to a network without internet access): it
 * may then be only some of the photos.
 */
data class RentalPhotos(val photos: List<HandoverPhoto>, val fromServer: Boolean)

/**
 * Leaves out an empty list from the phone's copy until the server has given a list on this
 * collection: before that, an empty copy cannot be told from one that never read these photos.
 * Afterwards it is given, flagged as not confirmed, as the photos may have changed on the server
 * since. Shared by the Firestore repository and its fake, so both give the same lists.
 */
internal fun Flow<RentalPhotos>.withoutUnknownEmptyLists(): Flow<RentalPhotos> = flow {
  var serverAnswered = false
  collect {
    serverAnswered = serverAnswered || it.fromServer
    if (serverAnswered || it.photos.isNotEmpty()) emit(it)
  }
}

/** Where a condition photo stands: on the server, waiting in the upload queue, or refused. */
enum class PhotoSync {
  SENT,
  WAITING,
  REFUSED,
}

/**
 * A QR scan checked offline and made at [scannedAt]: waiting in the upload queue, or refused by the
 * server with [refusal], one of the errors of [HandoverRepository.confirmScan].
 */
data class QueuedScan(val scannedAt: Instant, val refusal: Exception? = null)
