// Made with Claude.

package com.swent.polyloop.model.firestore

import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.swent.polyloop.model.location.MapPoint
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

// Tools shared by the Firestore repositories, so they all read fields, handle errors and call the
// Cloud Functions the same way. Rental, Listing, Profile, Chat, Handover, Wallet and Dispute use
// them.

/** How long a write waits for the server to confirm it; see [confirmWrite]. */
internal const val WRITE_TIMEOUT_MS = 10_000L

/** Firestore throws on these ids instead of failing the task, and no document can have them. */
internal fun isValidDocumentId(id: String): Boolean = id.isNotBlank() && '/' !in id

/** Firestore returns whole numbers as Long; anything else (e.g. 12.5) or too large gives null. */
internal fun intOrNull(value: Any?): Int? =
    (value as? Long)?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()

/** The constant of [T] named [value], or null if there is none. */
internal inline fun <reified T : Enum<T>> enumOrNull(value: Any?): T? =
    enumValues<T>().firstOrNull { it.name == value }

/** A date stored as a `YYYY-MM-DD` string, or null if it is missing or malformed. */
internal fun dateOrNull(value: Any?): LocalDate? =
    try {
      (value as? String)?.let(LocalDate::parse)
    } catch (e: DateTimeParseException) {
      null
    }

/**
 * A date-time stored as a Firestore Timestamp, or null. Read the document with
 * `ServerTimestampBehavior.ESTIMATE`: otherwise a server timestamp that the server has not
 * confirmed yet reads as null.
 */
internal fun instantOrNull(value: Any?): Instant? = (value as? Timestamp)?.toInstant()

/**
 * A point stored as a Firestore GeoPoint, or null if it is missing or has another type. It comes
 * back as a [MapPoint], so that code outside `model/` never sees Firebase types.
 */
internal fun mapPointOrNull(value: Any?): MapPoint? =
    (value as? GeoPoint)?.let { MapPoint(it.latitude, it.longitude) }

/**
 * Runs [block] and returns Firebase errors as failures. A cancellation is rethrown only if the
 * caller was cancelled (e.g. the screen closed); a task that Firebase cancelled itself is an
 * ordinary failure. Other exceptions are bugs and are not hidden.
 */
internal suspend fun <T> withFirebaseErrors(block: suspend () -> Result<T>): Result<T> =
    try {
      block()
    } catch (e: CancellationException) {
      currentCoroutineContext().ensureActive()
      Result.failure(e)
    } catch (e: FirebaseException) {
      Result.failure(e)
    }

/** Region of the Cloud Functions, next to the Firestore database (see docs/ARCHITECTURE.md). */
internal const val FUNCTIONS_REGION = "europe-west1"

/** Calls the Cloud Function [name] with [data]; a refusal or a lost connection is a failure. */
internal suspend fun callCloudFunction(
    functions: FirebaseFunctions,
    name: String,
    data: Map<String, Any>,
): Result<Unit> = withFirebaseErrors {
  functions.getHttpsCallable(name).call(data).await()
  Result.success(Unit)
}

/**
 * The `details.reason` of a Cloud Function's refusal when the rental is no longer in the status the
 * request needs (see `RENTAL_CHANGED` in `rentalRules.ts`, functions/src).
 */
internal const val RENTAL_CHANGED = "RENTAL_CHANGED"

/**
 * The `details.reason` of a Cloud Function's refusal when the borrower's available balance cannot
 * cover what it holds or pays (see `INSUFFICIENT_FUNDS` in `wallet.ts`, functions/src).
 */
internal const val INSUFFICIENT_FUNDS = "INSUFFICIENT_FUNDS"

/**
 * The `details.reason` of a Cloud Function's `failed-precondition` refusal, e.g. `WRONG_CODE`, or
 * null for any other error. The app reads the reason, never the message.
 */
internal fun refusalReason(error: Throwable): Any? {
  val refusal = error as? FirebaseFunctionsException ?: return null
  if (refusal.code != FirebaseFunctionsException.Code.FAILED_PRECONDITION) return null
  return (refusal.details as? Map<*, *>)?.get("reason")
}

/**
 * Runs [write] and returns whether the server confirmed it within [timeoutMs]. A write only
 * completes once the server confirms it, which never happens if the connection drops, so stop
 * waiting after a while. Firestore still sends the queued write later.
 */
internal suspend fun confirmWrite(
    timeoutMs: Long = WRITE_TIMEOUT_MS,
    write: () -> Task<*>,
): Boolean =
    withTimeoutOrNull(timeoutMs) {
      write().await()
      true // await() on a write returns null even on success
    } ?: false

/**
 * Listens to this query and emits [transform] of every snapshot. A read error closes the flow with
 * that error, so the collector's `catch` sees it (Firestore's own `snapshots()` cancels the flow
 * instead, which `catch` does not report as an error).
 */
internal fun <T> Query.snapshotsAsFlow(transform: (QuerySnapshot) -> T): Flow<T> =
    listenAsFlow({ listener -> addSnapshotListener { s, e -> listener(s, e) } }, transform)

/**
 * Like [snapshotsAsFlow], but also emits when only a snapshot's metadata changes, such as whether
 * it comes from the cache ([MetadataChanges.INCLUDE]), for a collector that tells the two apart.
 * Every snapshot is emitted, an empty one from the cache included. Metadata-only events can repeat
 * a value, so collectors should apply `distinctUntilChanged()`.
 */
internal fun <T> Query.snapshotsWithMetadataAsFlow(transform: (QuerySnapshot) -> T): Flow<T> =
    listenAsFlow(
        { listener -> addSnapshotListener(MetadataChanges.INCLUDE) { s, e -> listener(s, e) } },
        transform,
    )

/**
 * Listens to this document and emits [transform] of every snapshot. A read error closes the flow
 * with that error, so the collector's `catch` sees it, as with [snapshotsAsFlow].
 */
internal fun <T> DocumentReference.snapshotsAsFlow(transform: (DocumentSnapshot) -> T): Flow<T> =
    listenAsFlow({ listener -> addSnapshotListener { s, e -> listener(s, e) } }, transform)

/**
 * Like [snapshotsAsFlow] for a document, but ignores a snapshot of a missing document that comes
 * from the local cache. Such a snapshot cannot be told from a real empty document: after a
 * reinstall, or on a first launch offline, the cache holds nothing, so Firestore reports "missing"
 * even if the document exists on the server. A document that exists is emitted from the cache as
 * usual, so offline reads keep working. Once the server confirms the document is missing, that is
 * emitted.
 *
 * The listener uses [MetadataChanges.INCLUDE]: the server's confirmation of a missing document
 * changes no data, so without it Firestore would not deliver it and the flow would stay silent
 * forever. Metadata-only events can repeat a value, so collectors that care should apply
 * `distinctUntilChanged()`. A read error closes the flow, as with [snapshotsAsFlow].
 */
internal fun <T> DocumentReference.serverConfirmedSnapshotsAsFlow(
    transform: (DocumentSnapshot) -> T
): Flow<T> =
    listenAsFlow(
        { listener -> addSnapshotListener(MetadataChanges.INCLUDE) { s, e -> listener(s, e) } },
        transform,
        accept = { it.exists() || !it.metadata.isFromCache },
    )

/**
 * Like [snapshotsAsFlow] for a query, but ignores an empty result that comes from the local cache.
 * Such a result cannot be told from a real empty one: after a reinstall, or on a first launch
 * offline, the cache holds nothing, so Firestore reports "no documents" even if the server has
 * some. A non-empty result from the cache is emitted as usual, so offline reads keep working. Once
 * the server confirms the result is empty, that is emitted.
 *
 * The listener uses [MetadataChanges.INCLUDE]: the server's confirmation of an empty result changes
 * no data, so without it Firestore would not deliver it and the flow would stay silent forever.
 * Metadata-only events can repeat a value, so collectors should apply `distinctUntilChanged()`. A
 * read error closes the flow, as with [snapshotsAsFlow].
 */
internal fun <T> Query.serverConfirmedSnapshotsAsFlow(transform: (QuerySnapshot) -> T): Flow<T> =
    listenAsFlow(
        { listener -> addSnapshotListener(MetadataChanges.INCLUDE) { s, e -> listener(s, e) } },
        transform,
        accept = { !it.isEmpty || !it.metadata.isFromCache },
    )

/**
 * Like [snapshotsAsFlow] for a query, but ignores every result that comes from the local cache, for
 * a query whose cached result may be incomplete: the cache holds only the documents the phone has
 * read before, so it may list only some of them. Offline, nothing is emitted until the server
 * answers again; a result emitted before stays the collector's latest.
 *
 * The listener uses [MetadataChanges.INCLUDE]: when the server confirms a result already served
 * from the cache, only its metadata changes, so without it Firestore would not deliver it.
 * Metadata-only events can repeat a value, so collectors should apply `distinctUntilChanged()`. A
 * read error closes the flow, as with [snapshotsAsFlow].
 */
internal fun <T> Query.serverOnlySnapshotsAsFlow(transform: (QuerySnapshot) -> T): Flow<T> =
    listenAsFlow(
        { listener -> addSnapshotListener(MetadataChanges.INCLUDE) { s, e -> listener(s, e) } },
        transform,
        accept = { !it.metadata.isFromCache },
    )

/**
 * The shared body of the flows above: [register] starts a listener that gives each event as a
 * snapshot or an error. An event with neither is ignored, and so is a snapshot that [accept]
 * refuses.
 */
private fun <S, T> listenAsFlow(
    register: ((S?, FirebaseFirestoreException?) -> Unit) -> ListenerRegistration,
    transform: (S) -> T,
    accept: (S) -> Boolean = { true },
): Flow<T> = callbackFlow {
  val registration = register { snapshot, error ->
    if (error != null) close(error)
    else if (snapshot != null && accept(snapshot)) trySend(transform(snapshot))
  }
  awaitClose { registration.remove() }
}
