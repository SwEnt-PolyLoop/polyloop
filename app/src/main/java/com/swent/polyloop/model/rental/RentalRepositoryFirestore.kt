// Made with Claude.

package com.swent.polyloop.model.rental

import com.google.firebase.Firebase
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.firestore.FUNCTIONS_REGION
import com.swent.polyloop.model.firestore.RENTAL_CHANGED
import com.swent.polyloop.model.firestore.callCloudFunction
import com.swent.polyloop.model.firestore.isValidDocumentId
import com.swent.polyloop.model.firestore.refusalReason
import com.swent.polyloop.model.firestore.snapshotsAsFlow
import com.swent.polyloop.model.firestore.withFirebaseErrors
import com.swent.polyloop.model.listing.Listing
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await

/**
 * [RentalRepository] backed by Firestore, one document per rental at `rentals/{id}`. The deposit
 * negotiation goes through the Cloud Functions in [FUNCTIONS_REGION], the only writers of those
 * fields, and so does reading the server's time.
 *
 * @param db the Firestore database.
 * @param functions gives the Cloud Functions client. A provider, not an instance, so that Firebase
 *   is only touched when a Function is called.
 */
class RentalRepositoryFirestore(
    private val db: FirebaseFirestore = Firebase.firestore,
    private val functions: () -> FirebaseFunctions = {
      FirebaseFunctions.getInstance(FUNCTIONS_REGION)
    },
) : RentalRepository {

  private val rentals: CollectionReference
    get() = db.collection(RentalFields.COLLECTION)

  override suspend fun requestRental(
      listing: Listing,
      ownerName: String,
      borrower: AuthUser,
      startDate: LocalDate,
      endDate: LocalDate,
  ): Result<Rental> {
    if (endDate.isBefore(startDate)) {
      return Result.failure(
          IllegalArgumentException("endDate $endDate is before startDate $startDate")
      )
    }
    val input =
        mapOf(
            "listingId" to listing.id,
            "startDate" to startDate.toString(),
            "endDate" to endDate.toString(),
        )
    val result = withFirebaseErrors {
      val data = functions().getHttpsCallable(REQUEST_RENTAL).call(input).await().data
      val id = (data as? Map<*, *>)?.get("rentalId") as? String
      if (id == null || !isValidDocumentId(id)) {
        return@withFirebaseErrors Result.failure(
            IllegalStateException("$REQUEST_RENTAL returned no rental id")
        )
      }
      // The Function has written it, so it is read from the server, createdAt included.
      readRental(rentals.document(id))?.let { Result.success(it) }
          ?: Result.failure(IllegalStateException("Rental $id cannot be read"))
    }
    return result.exceptionOrNull()?.let(::requestRefusal)?.let { Result.failure(it) } ?: result
  }

  /**
   * The exception the app expects when [error] is `requestRental`'s refusal of the days or of the
   * listing, or null. Read from the code and `details.reason`, never from the message. A pending
   * request of the same borrower for other days in common (`already-exists`) also makes these days
   * unavailable to them, so it reads as [RentalDatesUnavailableException] too. A balance that
   * cannot cover the price reads as [InsufficientFundsException]. The same request sent again is
   * not refused: the Function returns the first rental.
   */
  private fun requestRefusal(error: Throwable): Exception? {
    val refusal = error as? FirebaseFunctionsException ?: return null
    return when (refusal.code) {
      FirebaseFunctionsException.Code.NOT_FOUND -> ListingUnavailableException()
      FirebaseFunctionsException.Code.ALREADY_EXISTS -> RentalDatesUnavailableException()
      FirebaseFunctionsException.Code.FAILED_PRECONDITION ->
          when (refusalReason(error)) {
            DATES_UNAVAILABLE -> RentalDatesUnavailableException()
            INSUFFICIENT_FUNDS -> InsufficientFundsException()
            // The only other refusal of this code: the listing is no longer published.
            else -> ListingUnavailableException()
          }
      else -> null
    }
  }

  override fun observeRentalsAsBorrower(uid: String): Flow<List<Rental>> =
      observeWhere(RentalFields.BORROWER_ID, uid)

  override fun observeRentalsAsLender(uid: String): Flow<List<Rental>> =
      observeWhere(RentalFields.OWNER_ID, uid)

  override suspend fun getRental(id: String): Result<Rental?> {
    if (!isValidDocumentId(id)) return Result.success(null)
    return withFirebaseErrors { Result.success(readRental(rentals.document(id))) }
  }

  override suspend fun getListingRentals(
      listingId: String,
      ownerId: String,
  ): Result<List<Rental>> {
    if (!isValidDocumentId(listingId) || ownerId.isBlank()) {
      return Result.failure(IllegalArgumentException("Invalid listing or owner"))
    }
    return withFirebaseErrors {
      // Equality filters only, so no index is needed; ownerId lets the rules allow the query.
      val snapshot =
          rentals
              .whereEqualTo(RentalFields.OWNER_ID, ownerId)
              .whereEqualTo(RentalFields.LISTING_ID, listingId)
              .get(Source.SERVER)
              .await()
      Result.success(snapshot.documents.mapNotNull(::toRental))
    }
  }

  override fun observeRental(id: String): Flow<Rental?> =
      if (isValidDocumentId(id)) {
        rentals.document(id).snapshotsAsFlow(::toRental).distinctUntilChanged()
      } else {
        flowOf(null)
      }

  override suspend fun makeOffer(
      rentalId: String,
      deposit: Int,
      pickupAddress: String,
      returnAddress: String,
  ): Result<Unit> =
      callFunction(
          "makeOffer",
          mapOf(
              "rentalId" to rentalId,
              "deposit" to deposit,
              "pickupAddress" to pickupAddress,
              "returnAddress" to returnAddress,
          ),
      )

  override suspend fun acceptOffer(rentalId: String): Result<Unit> =
      callFunction("respondToOffer", mapOf("rentalId" to rentalId, "action" to "ACCEPT"))

  override suspend fun declineOffer(rentalId: String): Result<Unit> =
      callFunction("respondToOffer", mapOf("rentalId" to rentalId, "action" to "DECLINE"))

  override suspend fun counterOffer(rentalId: String, deposit: Int): Result<Unit> =
      callFunction(
          "respondToOffer",
          mapOf("rentalId" to rentalId, "action" to "COUNTER", "deposit" to deposit),
      )

  override suspend fun declineRequest(rentalId: String): Result<Unit> =
      callFunction("declineRequest", mapOf("rentalId" to rentalId))

  override suspend fun cancelRental(rentalId: String): Result<Unit> {
    val result = callFunction("cancelRental", mapOf("rentalId" to rentalId))
    return result.exceptionOrNull()?.let(::cancelRefusal)?.let { Result.failure(it) } ?: result
  }

  /** The exception the app expects when [error] is a refusal of the cancel it can name, or null. */
  private fun cancelRefusal(error: Throwable): Exception? =
      when (refusalReason(error)) {
        RENTAL_CHANGED -> RentalChangedException()
        TOO_LATE -> CancelTooLateException()
        else -> null
      }

  override suspend fun acceptEarlyReturn(rentalId: String): Result<Unit> =
      callFunction("acceptEarlyReturn", mapOf("rentalId" to rentalId))

  override suspend fun serverNow(): Result<Instant> = withFirebaseErrors {
    val data = functions().getHttpsCallable(SERVER_TODAY).call().await().data
    // Callable results come back as JSON numbers, decoded as Integer, Long or Double.
    val now = (data as? Map<*, *>)?.get("now") as? Number
    if (now != null) {
      Result.success(Instant.ofEpochMilli(now.toLong()))
    } else {
      Result.failure(IllegalStateException("$SERVER_TODAY returned no time"))
    }
  }

  /** Calls the Cloud Function [name] with [data]; a refusal or a lost connection is a failure. */
  private suspend fun callFunction(name: String, data: Map<String, Any>): Result<Unit> =
      callCloudFunction(functions(), name, data)

  /**
   * The rentals whose [field] is [uid], newest first. Sorted here rather than by the query, so no
   * composite index is needed (see "Firestore schema" in docs/ARCHITECTURE.md).
   */
  private fun observeWhere(field: String, uid: String): Flow<List<Rental>> =
      rentals
          .whereEqualTo(field, uid)
          .snapshotsAsFlow { snapshot ->
            snapshot.documents.mapNotNull(::toRental).sortedByDescending { it.createdAt }
          }
          .distinctUntilChanged()

  private suspend fun readRental(document: DocumentReference): Rental? =
      toRental(document.get().await())

  /** Null if the rental does not exist or is malformed. */
  private fun toRental(snapshot: DocumentSnapshot): Rental? =
      snapshot.getData(ServerTimestampBehavior.ESTIMATE)?.let {
        rentalFromDocument(snapshot.id, it)
      }

  companion object {
    private const val SERVER_TODAY = "serverToday"
    private const val REQUEST_RENTAL = "requestRental"

    /** A refusal's `details.reason` for days that cannot be requested (`rentalRequest.ts`). */
    private const val DATES_UNAVAILABLE = "DATES_UNAVAILABLE"
    /** A refusal's `details.reason` for a balance below the price (`wallet.ts`). */
    private const val INSUFFICIENT_FUNDS = "INSUFFICIENT_FUNDS"
    /** A refusal's `details.reason` for an accepted rental on its first day (`cancel.ts`). */
    private const val TOO_LATE = "TOO_LATE"
  }
}
