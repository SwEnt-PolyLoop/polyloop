// Made with Claude.

package com.swent.polyloop.model.handover

import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [HandoverRepository] for tests and previews; the app itself never uses it. Tests set
 * [photos] to make [observeMyPhotos] emit, like Firestore would, and read [confirmedReturns] to see
 * what the lender confirmed.
 */
class FakeHandoverRepository(
    // The signed-in user; null when nobody is signed in.
    var currentUid: String? = "u1",
    // When set, the flow and addPhoto fail with this error.
    var failure: Throwable? = null,
    // When set, addPhoto, confirmScan and confirmReturnOk wait until it is completed, so tests can
    // see them run.
    var gate: CompletableDeferred<Unit>? = null,
    // The secret code of every rental and phase: shown as it is, scanned against its fingerprint.
    var code: String? = "secret-code",
    // When set, getCodeToShow and getCodeFingerprint fail with this error.
    var codeFailure: Throwable? = null,
    // When set, confirmReturnOk fails with this error.
    var confirmFailure: Throwable? = null,
    // When set, confirmScan fails with this error once the code is right.
    var scanFailure: Throwable? = null,
) : HandoverRepository {

  /** A photo of the rental [rentalId]. */
  data class StoredPhoto(val rentalId: String, val photo: HandoverPhoto)

  private val stored = MutableStateFlow<List<StoredPhoto>>(emptyList())

  // Every photo of every rental. Setting it makes observeMyPhotos emit.
  var photos: List<StoredPhoto>
    get() = stored.value
    set(value) {
      stored.value = value
    }

  // How many times addPhoto was called, including the calls that failed.
  var addPhotoCalls = 0
    private set

  // The rentals confirmReturnOk succeeded for, in order.
  val confirmedReturns = mutableListOf<String>()

  override fun observeMyPhotos(rentalId: String, phase: HandoverPhase): Flow<List<HandoverPhoto>> {
    val error = failure ?: IllegalStateException(NOT_SIGNED_IN).takeIf { currentUid == null }
    if (error != null) return flow { throw error }
    return stored.map { all ->
      all.filter {
            it.rentalId == rentalId && it.photo.takenBy == currentUid && it.photo.phase == phase
          }
          .map { it.photo }
          .sortedBy { it.takenAt }
    }
  }

  override suspend fun addPhoto(
      rentalId: String,
      phase: HandoverPhase,
      photoUri: String,
      takenAt: Instant,
  ): Result<Unit> {
    addPhotoCalls++
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    val uid = currentUid ?: return Result.failure(IllegalStateException(NOT_SIGNED_IN))
    // As the real repository: the id is the lowest free slot of the user, and nothing is added
    // when all are used. A photo with another id, such as a random one, uses no slot. The slot is
    // picked inside update, which retries on a concurrent change, so two calls at once never get
    // the same id. The lambda must stay free of side effects other than `full`, which each retry
    // overwrites.
    var full = false
    stored.update { all ->
      val slot =
          lowestFreeSlot(
              uid,
              phase,
              all.filter {
                    it.rentalId == rentalId && it.photo.takenBy == uid && it.photo.phase == phase
                  }
                  .map { it.photo.id },
          )
      full = slot == null
      if (slot == null) all
      else
          all +
              StoredPhoto(
                  rentalId,
                  HandoverPhoto(photoSlotId(uid, phase, slot), uid, phase, takenAt, photoUri),
              )
    }
    if (full) {
      return Result.failure(
          IllegalStateException(
              "All ${HandoverPhoto.MAX_PHOTOS} ${phase.name} photos are already taken"
          )
      )
    }
    return Result.success(Unit)
  }

  // The codes sent to confirmScan, in order, including the wrong ones.
  val scannedCodes = mutableListOf<String>()

  // The scannedAt sent with each of them: null for a scan sent at once.
  val scanTimes = mutableListOf<Instant?>()

  override suspend fun getCodeToShow(rentalId: String, phase: HandoverPhase): Result<String?> =
      readCode {
        code
      }

  override suspend fun getCodeFingerprint(
      rentalId: String,
      phase: HandoverPhase,
  ): Result<String?> = readCode { code?.let(HandoverCode::fingerprint) }

  override suspend fun confirmScan(
      rentalId: String,
      phase: HandoverPhase,
      code: String,
      scannedAt: Instant?,
  ): Result<Unit> {
    scannedCodes += code
    scanTimes += scannedAt
    gate?.await()
    return when {
      currentUid == null -> Result.failure(IllegalStateException(NOT_SIGNED_IN))
      code != this.code -> Result.failure(WrongCodeException())
      else -> scanFailure?.let { Result.failure(it) } ?: Result.success(Unit)
    }
  }

  // The scan waiting in the queue, for any rental and phase. Setting it makes observeQueuedScan
  // emit, e.g. with a refusal, as the queue would once the server refused it.
  var queuedScan: QueuedScan?
    get() = queued.value
    set(value) {
      queued.value = value
    }

  private val queued = MutableStateFlow<QueuedScan?>(null)

  // Like the queue, a new scan replaces only a refused one.
  override suspend fun queueScan(
      rentalId: String,
      phase: HandoverPhase,
      code: String,
      scannedAt: Instant,
  ): Result<Unit> {
    if (currentUid == null) return Result.failure(IllegalStateException(NOT_SIGNED_IN))
    queued.update { if (it == null || it.refusal != null) QueuedScan(scannedAt) else it }
    return Result.success(Unit)
  }

  override fun observeQueuedScan(rentalId: String, phase: HandoverPhase): Flow<QueuedScan?> = queued

  private fun readCode(read: () -> String?): Result<String?> {
    codeFailure?.let {
      return Result.failure(it)
    }
    if (currentUid == null) return Result.failure(IllegalStateException(NOT_SIGNED_IN))
    return Result.success(read())
  }

  // Only records the call: the rental's status is not changed, as the Cloud Function would.
  override suspend fun confirmReturnOk(rentalId: String): Result<Unit> {
    gate?.await()
    confirmFailure?.let {
      return Result.failure(it)
    }
    if (currentUid == null) return Result.failure(IllegalStateException(NOT_SIGNED_IN))
    confirmedReturns += rentalId
    return Result.success(Unit)
  }
}

/** The error of every call made while nobody is signed in. */
private const val NOT_SIGNED_IN = "Nobody is signed in"
