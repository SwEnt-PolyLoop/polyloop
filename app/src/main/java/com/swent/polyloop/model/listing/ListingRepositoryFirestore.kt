// Made with Claude.

package com.swent.polyloop.model.listing

import android.net.Uri
import androidx.core.net.toUri
import com.google.firebase.Firebase
import com.google.firebase.FirebaseException
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.storageMetadata
import com.swent.polyloop.model.RepositoryProvider
import com.swent.polyloop.model.firestore.FUNCTIONS_REGION
import com.swent.polyloop.model.firestore.callCloudFunction
import com.swent.polyloop.model.firestore.confirmWrite
import com.swent.polyloop.model.firestore.intOrNull
import com.swent.polyloop.model.firestore.isValidDocumentId
import com.swent.polyloop.model.firestore.withFirebaseErrors
import com.swent.polyloop.model.profile.ProfileFields
import java.util.UUID
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [ListingRepository] backed by the Firestore [ListingFields.COLLECTION] collection, with the
 * photos in Cloud Storage under listings/{listingId}/. Deleting goes through the `deleteListing`
 * Cloud Function, in [FUNCTIONS_REGION]: [functions] gives its client, a provider so that Firebase
 * is only touched when it is called.
 */
class ListingRepositoryFirestore(
    private val db: FirebaseFirestore = Firebase.firestore,
    storageProvider: () -> FirebaseStorage = { RepositoryProvider.storage },
    private val functions: () -> FirebaseFunctions = {
      FirebaseFunctions.getInstance(FUNCTIONS_REGION)
    },
) : ListingRepository {

  // Lazy, so creating the repository does not touch Storage; only createListing's uploads do.
  private val storage by lazy(storageProvider)

  override suspend fun getAllListings(): Result<List<Listing>> = withFirebaseErrors {
    val snapshot =
        db.collection(ListingFields.COLLECTION)
            .whereEqualTo(ListingFields.STATUS, ListingStatus.PUBLISHED.name)
            .get()
            .await()
    Result.success(
        snapshot.documents.mapNotNull { doc -> doc.data?.let { listingFromDocument(doc.id, it) } }
    )
  }

  override suspend fun getListing(id: String): Result<Listing?> {
    if (!isValidDocumentId(id)) return Result.success(null)
    return withFirebaseErrors {
      val doc = db.collection(ListingFields.COLLECTION).document(id).get().await()
      Result.success(doc.data?.let { listingFromDocument(id, it) })
    }
  }

  override suspend fun getBookedRanges(id: String): Result<List<BookedRange>?> {
    if (!isValidDocumentId(id)) return Result.success(null)
    return withFirebaseErrors {
      val doc = db.collection(ListingFields.COLLECTION).document(id).get(Source.SERVER).await()
      Result.success(doc.data?.let(::publishedBookedRangesOrNull))
    }
  }

  override suspend fun createListing(
      listing: Listing,
      addresses: ListingAddresses,
      photos: List<Uri>,
  ): Result<String> {
    // canPublish only counts the photos, so the local URIs stand in for the URLs not uploaded yet.
    if (!listing.copy(photoUrls = photos.map(Uri::toString)).canPublish(addresses)) {
      return Result.failure(IllegalArgumentException("This listing cannot be published"))
    }
    if (listing.id.isNotBlank() && !isValidDocumentId(listing.id)) {
      return Result.failure(IllegalArgumentException("Invalid listing id \"${listing.id}\""))
    }
    if (!isValidDocumentId(listing.ownerId)) {
      return Result.failure(IllegalArgumentException("Invalid owner id \"${listing.ownerId}\""))
    }
    return withFirebaseErrors {
      // The given id makes a retry save the same listing and overwrite the same photos.
      val listings = db.collection(ListingFields.COLLECTION)
      val listingRef =
          if (listing.id.isBlank()) listings.document() else listings.document(listing.id)
      val profileRef = db.collection(ProfileFields.COLLECTION).document(listing.ownerId)
      val isNew =
          checkBeforeUpload(listingRef, profileRef, isGivenId = listing.id.isNotBlank()).getOrElse {
            return@withFirebaseErrors Result.failure(it)
          }
      val photoUrls = photos.mapIndexed { index, uri ->
        uploadPhoto(listingRef.id, index.toString(), uri, listing.ownerId)
      }
      val saved = listing.copy(id = listingRef.id, photoUrls = photoUrls)
      val batch = saveBatch(listingRef, saved, addresses, profileRef.takeIf { isNew })
      // Offline, a write only completes once the server confirms it. Stop waiting after a while:
      // Firestore still sends it later, and the same id makes a retry overwrite it, not duplicate.
      val confirmed =
          try {
            confirmWrite { batch.commit() }
          } catch (e: FirebaseException) {
            val stored = orNull { listingRef.get(Source.SERVER).await() }
            // A listing saved before keeps its photos and its count: nothing to undo, unless it is
            // not there: the earlier save, still waiting when this retry read it, was refused
            // later, leaving the photos just uploaded to its id.
            if (!isNew && stored?.exists() != false) throw e
            return@withFirebaseErrors refusedSave(stored, listingRef, profileRef, photos.size, e)
          }
      confirmedOrTimeout(listingRef.id, confirmed)
    }
  }

  override suspend fun getListingCount(ownerId: String): Result<Int> {
    if (!isValidDocumentId(ownerId)) {
      return Result.failure(IllegalArgumentException("Invalid owner id \"$ownerId\""))
    }
    return withFirebaseErrors {
      // The server when it can be reached, else the cache: the form only uses it as a guide. Its
      // spinner replaces the whole form, so a read that hangs is cut short.
      val profile =
          withTimeoutOrNull(COUNT_READ_TIMEOUT_MS) {
            db.collection(ProfileFields.COLLECTION).document(ownerId).get().await()
          } ?: return@withFirebaseErrors Result.failure(TimeoutException("Count not read in time"))
      listingCountIn(profile, ownerId)
    }
  }

  override suspend fun getAddresses(id: String): Result<ListingAddresses?> {
    if (!isValidDocumentId(id)) return Result.success(null)
    return withFirebaseErrors {
      val doc = addressesDocument(id).get().await()
      Result.success(doc.data?.let(::addressesFromDocument))
    }
  }

  override suspend fun updateListing(
      listing: Listing,
      addresses: ListingAddresses,
      photos: List<String>,
  ): Result<Unit> {
    if (!isValidDocumentId(listing.id)) {
      return Result.failure(IllegalArgumentException(INVALID_LISTING_ID))
    }
    if (!listing.copy(photoUrls = photos).canPublish(addresses)) {
      return Result.failure(IllegalArgumentException("This listing cannot be published"))
    }
    return withFirebaseErrors {
      // Each new photo gets a name never used before, so no file is replaced: the stored listing
      // shows its photos until the batch below commits, and rentals keep their cover's URL.
      val photoUrls = photos.map { photo ->
        if (isUploadedPhoto(photo)) photo
        else uploadPhoto(listing.id, UUID.randomUUID().toString(), photo.toUri(), listing.ownerId)
      }
      // Offline, a write's task only completes once the server confirms it, which may never come.
      val confirmed = confirmWrite {
        db.batch()
            .update(
                db.collection(ListingFields.COLLECTION).document(listing.id),
                editableFields(listing.copy(photoUrls = photoUrls)),
            )
            .set(addressesDocument(listing.id), addressesToDocument(addresses))
            .commit()
      }
      if (confirmed) Result.success(Unit)
      else Result.failure(TimeoutException("Edit not confirmed in time"))
    }
  }

  private fun addressesDocument(listingId: String) =
      db.collection(ListingFields.COLLECTION)
          .document(listingId)
          .collection(ListingAddressFields.COLLECTION)
          .document(ListingAddressFields.DOCUMENT)

  override suspend fun setStatus(id: String, status: ListingStatus): Result<Unit> {
    if (!isValidDocumentId(id)) {
      return Result.failure(IllegalArgumentException(INVALID_LISTING_ID))
    }
    return withFirebaseErrors {
      val confirmed = confirmWrite {
        db.collection(ListingFields.COLLECTION)
            .document(id)
            .update(ListingFields.STATUS, status.name)
      }
      if (confirmed) Result.success(Unit)
      else Result.failure(TimeoutException("Status change not confirmed in time"))
    }
  }

  override suspend fun deleteListing(id: String): Result<Unit> {
    if (!isValidDocumentId(id)) return Result.failure(IllegalArgumentException(INVALID_LISTING_ID))
    return callCloudFunction(functions(), DELETE_LISTING, mapOf("listingId" to id))
  }

  /** Succeeds with [id] if the server [confirmed] the save, else fails with a TimeoutException. */
  private fun confirmedOrTimeout(id: String, confirmed: Boolean): Result<String> =
      if (confirmed) Result.success(id)
      else Result.failure(TimeoutException("Listing not confirmed in time"))

  /**
   * Checks, before anything is uploaded, that the listing at [listingRef] may be saved, and returns
   * whether it is new. A listing at a given id ([isGivenId]) is not new if an earlier attempt saved
   * it, or if that save still waits on the phone: the server read shows the phone's pending writes
   * too. That save raises the count, unless the server refuses it later. A new one fails if its
   * owner's profile at [profileRef] is missing or holds a malformed count
   * ([ListingCountUnreadableException]), or already counts [Listing.MAX_LISTINGS_PER_USER] listings
   * ([ListingLimitReachedException]). Both are read from the server; a read that fails throws.
   */
  private suspend fun checkBeforeUpload(
      listingRef: DocumentReference,
      profileRef: DocumentReference,
      isGivenId: Boolean,
  ): Result<Boolean> {
    if (isGivenId && listingRef.get(Source.SERVER).await().exists()) return Result.success(false)
    // From the server: the rules refuse the listing past the limit anyway, but a stale count from
    // the cache would upload its photos for nothing, or, once the count can go down (#588), refuse
    // a listing the owner made room for. A malformed count is refused here for the same reason:
    // only the console could store one, and the rules refuse to raise one that is not an integer
    // from 0 up.
    val count =
        listingCountIn(profileRef.get(Source.SERVER).await(), profileRef.id).getOrElse {
          return Result.failure(it)
        }
    if (count >= Listing.MAX_LISTINGS_PER_USER)
        return Result.failure(ListingLimitReachedException())
    return Result.success(true)
  }

  /**
   * The batch that saves [saved] and its [addresses], and, for a new listing, raises the count in
   * its owner's profile at [countedIn], which the rules require (#675).
   */
  private fun saveBatch(
      listingRef: DocumentReference,
      saved: Listing,
      addresses: ListingAddresses,
      countedIn: DocumentReference?,
  ): WriteBatch {
    // Without the areas, and merged: if an earlier attempt reached the server, the geocoding
    // function has set them since, and the rules refuse an update that changes them.
    val document =
        listingToDocument(saved) - listOf(ListingFields.PICKUP_AREA, ListingFields.DROP_OFF_AREA)
    val batch =
        db.batch()
            .set(listingRef, document, SetOptions.merge())
            .set(
                listingRef
                    .collection(ListingAddressFields.COLLECTION)
                    .document(ListingAddressFields.DOCUMENT),
                addressesToDocument(addresses),
            )
    countedIn?.let {
      batch.update(
          it,
          mapOf(
              ProfileFields.LISTING_COUNT to FieldValue.increment(1),
              ProfileFields.LAST_LISTING_ID to listingRef.id,
          ),
      )
    }
    return batch
  }

  /**
   * The listing count of [ownerId] stored in their [profile]: fails with a
   * [ListingCountUnreadableException] if there is no profile or its count is malformed (see
   * [storedCount]).
   */
  private fun listingCountIn(profile: DocumentSnapshot, ownerId: String): Result<Int> {
    if (!profile.exists()) {
      return Result.failure(ListingCountUnreadableException(ownerId, "No profile"))
    }
    val count =
        storedCount(profile)
            ?: return Result.failure(ListingCountUnreadableException(ownerId, "Malformed count"))
    return Result.success(count)
  }

  /**
   * The listing count stored in [profile]: 0 when missing, null when it is not stored as an integer
   * from 0 up.
   */
  private fun storedCount(profile: DocumentSnapshot): Int? {
    val count = profile.get(ProfileFields.LISTING_COUNT) ?: return 0
    return intOrNull(count)?.takeIf { it >= 0 }
  }

  /**
   * The failure of the listing at [listingRef], whose save the server refused with [error], read
   * again from the server as [stored] (null if that read failed). Deletes the [photoCount] photos
   * uploaded for it, unless the listing could not be read or exists (the photos at its id are then
   * its own), then fails with a [ListingLimitReachedException] if the owner at [profileRef] reached
   * the limit meanwhile (another phone published at the same time), else with [error]. A read or a
   * delete that fails is skipped, so [error] is never hidden by it; a photo left then stays in
   * Storage.
   */
  private suspend fun refusedSave(
      stored: DocumentSnapshot?,
      listingRef: DocumentReference,
      profileRef: DocumentReference,
      photoCount: Int,
      error: Exception,
  ): Result<String> {
    if (stored?.exists() == false) {
      repeat(photoCount) { index ->
        orNull { photoRef(listingRef.id, index.toString()).delete().await() }
      }
    }
    val profile = orNull { profileRef.get(Source.SERVER).await() }
    val atLimit =
        profile
            ?.takeIf { it.exists() }
            ?.let(::storedCount)
            ?.let { it >= Listing.MAX_LISTINGS_PER_USER } == true
    return Result.failure(if (atLimit) ListingLimitReachedException() else error)
  }

  /** Runs [block], or returns null if it fails (a cancellation still cancels). */
  private suspend fun <T> orNull(block: suspend () -> T): T? =
      try {
        block()
      } catch (e: FirebaseException) {
        null
      }

  override suspend fun getListingsByOwner(
      ownerId: String,
      fromServer: Boolean,
  ): Result<List<Listing>> {
    if (ownerId.isBlank()) return Result.success(emptyList())
    return withFirebaseErrors {
      val query =
          db.collection(ListingFields.COLLECTION).whereEqualTo(ListingFields.OWNER_ID, ownerId)
      val snapshot = (if (fromServer) query[Source.SERVER] else query.get()).await()
      Result.success(
          snapshot.documents.mapNotNull { doc -> doc.data?.let { listingFromDocument(doc.id, it) } }
      )
    }
  }

  /**
   * Uploads the photo at [uri] as listings/{listingId}/{name}.jpg and returns its URL. The photo is
   * tagged with the uid of its [uploader], the listing's owner (the signed-in user): the Storage
   * rules refuse it otherwise, and let only that user change it.
   */
  private suspend fun uploadPhoto(
      listingId: String,
      name: String,
      uri: Uri,
      uploader: String,
  ): String {
    val ref = photoRef(listingId, name)
    val metadata = storageMetadata {
      contentType = PHOTO_CONTENT_TYPE
      setCustomMetadata(UPLOADER_METADATA, uploader)
    }
    ref.putFile(uri, metadata).await()
    return ref.downloadUrl.await().toString()
  }

  /** Where the photo named [name] of the listing [listingId] is stored. */
  private fun photoRef(listingId: String, name: String): StorageReference =
      storage.reference.child("$PHOTOS_FOLDER/$listingId/$name.jpg")

  internal companion object {
    // The Cloud Function that deletes a listing and declines its waiting requests.
    const val DELETE_LISTING = "deleteListing"

    // The Storage folder of listing photos, listings/{listingId}/ (see ARCHITECTURE.md).
    const val PHOTOS_FOLDER = "listings"

    const val PHOTO_CONTENT_TYPE = "image/jpeg"

    // The message of the failure for an id that is not a valid Firestore document id.
    const val INVALID_LISTING_ID = "Invalid listing id"

    // The custom metadata holding the uid of the user who uploaded a photo (see storage.rules).
    const val UPLOADER_METADATA = "uploader"

    // How long Create listing waits for the count before showing the form (see getListingCount).
    const val COUNT_READ_TIMEOUT_MS = 10_000L
  }
}
