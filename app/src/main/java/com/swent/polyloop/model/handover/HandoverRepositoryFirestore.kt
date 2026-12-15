// Made with Claude.

package com.swent.polyloop.model.handover

import androidx.core.net.toUri
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.swent.polyloop.model.RepositoryProvider
import com.swent.polyloop.model.firestore.FUNCTIONS_REGION
import com.swent.polyloop.model.firestore.INSUFFICIENT_FUNDS
import com.swent.polyloop.model.firestore.RENTAL_CHANGED
import com.swent.polyloop.model.firestore.callCloudFunction
import com.swent.polyloop.model.firestore.isValidDocumentId
import com.swent.polyloop.model.firestore.refusalReason
import com.swent.polyloop.model.firestore.snapshotsAsFlow
import com.swent.polyloop.model.firestore.snapshotsWithMetadataAsFlow
import com.swent.polyloop.model.firestore.withFirebaseErrors
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [HandoverRepository] backed by Firebase: each photo's file is in Cloud Storage and its document
 * in Firestore, both at `rentals/{rentalId}/photos/{photoId}` (the file with `.jpg`). The id is the
 * photo's slot, see [photoSlotId]. The code to show is at
 * `rentals/{rentalId}/handoverCodes/{phase}`, readable only by the person who shows it; the
 * fingerprint of the code to scan is on the rental. A scan goes to the Cloud Function
 * `confirmHandover`, and "Item is fine" to `confirmReturnOk`: only Cloud Functions move the rental
 * on.
 *
 * A photo is not uploaded here: [addPhoto] picks its slot and hands it to the
 * [HandoverUploadQueue], whose [HandoverPhotoWorker] sends it once the phone is online.
 *
 * @param functions gives the Cloud Functions client. A provider, not an instance, so that Firebase
 *   is only touched when a Function is called.
 * @param uploadQueueProvider gives the upload queue, a provider so that WorkManager is only touched
 *   when photos are used.
 */
class HandoverRepositoryFirestore(
    private val db: FirebaseFirestore = Firebase.firestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val functions: () -> FirebaseFunctions = {
      FirebaseFunctions.getInstance(FUNCTIONS_REGION)
    },
    uploadQueueProvider: () -> HandoverUploadQueue = { RepositoryProvider.handoverUploadQueue },
) : HandoverRepository {

  private val uploadQueue by lazy(uploadQueueProvider)

  // One lock per rental, so that two photos added at once never pick the same slot.
  private val slotLocks = ConcurrentHashMap<String, Mutex>()

  /** The user's own photos of [phase], the query behind [observeMyPhotos] and the slots. */
  private fun myPhotos(rentalId: String, uid: String, phase: HandoverPhase) =
      photos(rentalId)
          .whereEqualTo(HandoverFields.TAKEN_BY, uid)
          .whereEqualTo(HandoverFields.PHASE, phase.name)

  override fun observeMyPhotos(rentalId: String, phase: HandoverPhase): Flow<List<HandoverPhoto>> {
    val uid = auth.currentUser?.uid ?: return flow { throw IllegalStateException(SIGNED_OUT) }
    if (!isValidDocumentId(rentalId)) return flowOf(emptyList())
    // Sorted here: sorting on a third field in Firestore would need a composite index.
    val sent = myPhotos(rentalId, uid, phase).snapshotsAsFlow { photosOf(it.documents) }
    return combine(sent, uploadQueue.observe(rentalId, phase)) { sentPhotos, queued ->
          val sentIds = sentPhotos.map { it.id }.toSet()
          val notSent =
              queued
                  .filter { it.slotId !in sentIds }
                  .map {
                    val sync = if (it.refused) PhotoSync.REFUSED else PhotoSync.WAITING
                    HandoverPhoto(
                        it.slotId,
                        uid,
                        phase,
                        it.takenAt,
                        it.file.toUri().toString(),
                        sync,
                    )
                  }
          (sentPhotos + notSent).sortedBy { it.takenAt }
        }
        .distinctUntilChanged()
  }

  // Sorted here by takenAt, as observeMyPhotos; Firestore gives the documents by id, so photos
  // taken at the same time stay in id order. A document this phone's upload queue is still writing
  // is left out until the server accepts it: the rules may refuse it, and it would then vanish.
  override fun observeRentalPhotos(rentalId: String): Flow<RentalPhotos> {
    if (!isValidDocumentId(rentalId))
        return flow { throw IllegalArgumentException(INVALID_RENTAL_ID) }
    if (auth.currentUser == null) return flow { throw IllegalStateException(SIGNED_OUT) }
    return photos(rentalId)
        .snapshotsWithMetadataAsFlow { snapshot ->
          RentalPhotos(
              photosOf(snapshot.documents.filterNot { it.metadata.hasPendingWrites() }).sortedBy {
                it.takenAt
              },
              fromServer = !snapshot.metadata.isFromCache,
          )
        }
        .withoutUnknownEmptyLists()
        .distinctUntilChanged()
  }

  /** The well-formed photos of [documents], with the server's estimate of pending times. */
  private fun photosOf(documents: List<DocumentSnapshot>): List<HandoverPhoto> =
      documents.mapNotNull { doc ->
        doc.getData(ServerTimestampBehavior.ESTIMATE)?.let { photoFromDocument(doc.id, it) }
      }

  override suspend fun addPhoto(
      rentalId: String,
      phase: HandoverPhase,
      photoUri: String,
      takenAt: Instant,
  ): Result<Unit> {
    if (!isValidDocumentId(rentalId)) {
      return Result.failure(IllegalArgumentException(INVALID_RENTAL_ID))
    }
    val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException(SIGNED_OUT))
    return withFirebaseErrors {
      // The lowest slot neither sent (the local snapshot includes writes still waiting to be sent)
      // nor in the queue. Queued inside the lock, so the next call sees it.
      slotLocks
          .getOrPut(rentalId) { Mutex() }
          .withLock {
            val sent =
                myPhotos(rentalId, uid, phase)
                    .snapshotsAsFlow { it.documents.map { d -> d.id } }
                    .first()
            val queued = uploadQueue.observe(rentalId, phase).first().map { it.slotId }
            val slot =
                lowestFreeSlot(uid, phase, sent + queued)
                    ?: return@withLock Result.failure(
                        IllegalStateException(
                            "All ${HandoverPhoto.MAX_PHOTOS} ${phase.name} photos are already taken"
                        )
                    )
            val file =
                photoUri.toUri().path?.let(::File)
                    ?: return@withLock Result.failure(IllegalArgumentException("Not a file"))
            try {
              val slotId = photoSlotId(uid, phase, slot)
              uploadQueue.enqueue(rentalId, phase, uid, slotId, takenAt, file)
              Result.success(Unit)
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              // The photo could not be copied (e.g. the phone is full) or its job saved.
              Result.failure(e)
            }
          }
    }
  }

  // A plain get() asks the server and, offline, gives the copy the phone keeps from the last read.
  override suspend fun getCodeToShow(rentalId: String, phase: HandoverPhase): Result<String?> =
      readText(rentalId) {
        rental(rentalId)
            .collection(HandoverFields.CODES)
            .document(phase.name)
            .get()
            .await()
            .get(HandoverFields.CODE)
      }

  override suspend fun getCodeFingerprint(
      rentalId: String,
      phase: HandoverPhase,
  ): Result<String?> =
      readText(rentalId) {
        rental(rentalId).get().await().get(HandoverFields.fingerprintField(phase))
      }

  override suspend fun confirmScan(
      rentalId: String,
      phase: HandoverPhase,
      code: String,
      scannedAt: Instant?,
  ): Result<Unit> {
    val data = buildMap {
      put("rentalId", rentalId)
      put("phase", phase.name)
      put("code", code)
      if (scannedAt != null) put("scannedAt", scannedAt.toEpochMilli())
    }
    // Back waits for the answer, and a stalled call would only fail after about 70 s, so stop
    // waiting sooner. Sending it again is safe: a pickup already confirmed changes nothing.
    val result =
        withTimeoutOrNull(SCAN_TIMEOUT_MS) {
          callCloudFunction(functions(), CONFIRM_HANDOVER, data)
        } ?: return Result.failure(TimeoutException("Scan not sent in time"))
    return result.exceptionOrNull()?.let(::scanRefusal)?.let { Result.failure(it) } ?: result
  }

  override suspend fun queueScan(
      rentalId: String,
      phase: HandoverPhase,
      code: String,
      scannedAt: Instant,
  ): Result<Unit> {
    if (!isValidDocumentId(rentalId)) {
      return Result.failure(IllegalArgumentException(INVALID_RENTAL_ID))
    }
    if (auth.currentUser == null) return Result.failure(IllegalStateException(SIGNED_OUT))
    uploadQueue.enqueueScan(rentalId, phase, code, scannedAt)
    return Result.success(Unit)
  }

  override fun observeQueuedScan(rentalId: String, phase: HandoverPhase): Flow<QueuedScan?> =
      if (isValidDocumentId(rentalId)) uploadQueue.observeScan(rentalId, phase) else flowOf(null)

  /**
   * Reads one text field with [read], for a signed-in user and a valid [rentalId]. A missing or
   * blank field, or one that is not text, gives null.
   */
  private suspend fun readText(rentalId: String, read: suspend () -> Any?): Result<String?> {
    if (!isValidDocumentId(rentalId)) {
      return Result.failure(IllegalArgumentException(INVALID_RENTAL_ID))
    }
    if (auth.currentUser == null) return Result.failure(IllegalStateException(SIGNED_OUT))
    return withFirebaseErrors { Result.success((read() as? String)?.takeIf { it.isNotBlank() }) }
  }

  /**
   * The exception the app expects when [error] is a refusal by the server: its own exception for a
   * known reason, [ScanRefusedException] for any other refusal, or null when the scan did not get
   * an answer (e.g. the connection dropped), which sending it again may fix.
   */
  private fun scanRefusal(error: Throwable): Exception? =
      when (refusalReason(error)) {
        WRONG_CODE -> WrongCodeException()
        RENTAL_CHANGED -> RentalChangedException()
        NOT_PICKUP_DAY -> NotPickupDayException()
        INSUFFICIENT_FUNDS -> PickupFundsException()
        else ->
            ScanRefusedException().takeIf {
              (error as? FirebaseFunctionsException)?.code in REFUSAL_CODES
            }
      }

  private fun rental(rentalId: String) = db.collection(HandoverFields.RENTALS).document(rentalId)

  /**
   * Calls the Cloud Function `confirmReturnOk`. A refusal whose reason is `RENTAL_CHANGED` becomes
   * [RentalChangedException]; any other failure is passed on as it comes.
   */
  override suspend fun confirmReturnOk(rentalId: String): Result<Unit> {
    if (!isValidDocumentId(rentalId)) {
      return Result.failure(IllegalArgumentException(INVALID_RENTAL_ID))
    }
    if (auth.currentUser == null) return Result.failure(IllegalStateException(SIGNED_OUT))
    val result = callCloudFunction(functions(), CONFIRM_RETURN_OK, mapOf("rentalId" to rentalId))
    val changed = result.exceptionOrNull()?.let { refusalReason(it) == RENTAL_CHANGED } == true
    return if (changed) Result.failure(RentalChangedException()) else result
  }

  private fun photos(rentalId: String) =
      db.collection(HandoverFields.RENTALS).document(rentalId).collection(HandoverFields.PHOTOS)

  private companion object {
    const val SCAN_TIMEOUT_MS = 30_000L
    const val CONFIRM_HANDOVER = "confirmHandover"
    const val CONFIRM_RETURN_OK = "confirmReturnOk"

    // The message of the failure returned before anything is sent while nobody is signed in.
    const val SIGNED_OUT = "Signed out"

    // The reason of a refusal by `confirmHandover` for a wrong code (see `refusalReason`).
    const val WRONG_CODE = "WRONG_CODE"

    // The reason of a refusal by `confirmHandover` for a pickup scan outside the pickup day.
    const val NOT_PICKUP_DAY = "NOT_PICKUP_DAY"

    /** The codes of a refusal by `confirmHandover`'s checks, which sending again would not fix. */
    val REFUSAL_CODES =
        setOf(
            FirebaseFunctionsException.Code.FAILED_PRECONDITION,
            FirebaseFunctionsException.Code.PERMISSION_DENIED,
            FirebaseFunctionsException.Code.NOT_FOUND,
            FirebaseFunctionsException.Code.INVALID_ARGUMENT,
            FirebaseFunctionsException.Code.UNAUTHENTICATED,
        )
  }
}
