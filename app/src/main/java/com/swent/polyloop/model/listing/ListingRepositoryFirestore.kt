// Made with Claude.

package com.swent.polyloop.model.listing

import android.net.Uri
import androidx.core.net.toUri
import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.storageMetadata
import com.swent.polyloop.model.RepositoryProvider
import com.swent.polyloop.model.firestore.confirmWrite
import com.swent.polyloop.model.firestore.isValidDocumentId
import com.swent.polyloop.model.firestore.withFirebaseErrors
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.tasks.await

/**
 * [ListingRepository] backed by the Firestore [ListingFields.COLLECTION] collection, with the
 * photos in Cloud Storage under listings/{listingId}/.
 */
class ListingRepositoryFirestore(
    private val db: FirebaseFirestore = Firebase.firestore,
    storageProvider: () -> FirebaseStorage = { RepositoryProvider.storage },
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
    return withFirebaseErrors {
      // The given id makes a retry save the same listing and overwrite the same photos.
      val listings = db.collection(ListingFields.COLLECTION)
      val listingRef =
          if (listing.id.isBlank()) listings.document() else listings.document(listing.id)
      val photoUrls = photos.mapIndexed { index, uri ->
        uploadPhoto(listingRef.id, index, uri, listing.ownerId)
      }
      val saved = listing.copy(id = listingRef.id, photoUrls = photoUrls)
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
      // Offline, a write only completes once the server confirms it. Stop waiting after a while:
      // Firestore still sends it later, and the same id makes a retry overwrite it, not duplicate.
      if (confirmWrite { batch.commit() }) Result.success(listingRef.id)
      else Result.failure(TimeoutException("Listing not confirmed in time"))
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
      return Result.failure(IllegalArgumentException("Invalid listing id"))
    }
    if (!listing.copy(photoUrls = photos).canPublish(addresses)) {
      return Result.failure(IllegalArgumentException("This listing cannot be published"))
    }
    return withFirebaseErrors {
      // Neither a kept photo's slot nor a stored one's, even if removed: the stored listing still
      // shows it until the batch below commits, and rentals may keep its URL.
      val slots = freePhotoSlots(listing.id, listing.photoUrls + photos).iterator()
      val photoUrls = photos.map { photo ->
        if (isUploadedPhoto(photo)) photo
        else uploadPhoto(listing.id, slots.next(), photo.toUri(), listing.ownerId)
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
   * Uploads the photo at [uri] as listings/{listingId}/{index}.jpg and returns its URL. The photo
   * is tagged with the uid of its [uploader], the listing's owner (the signed-in user): the Storage
   * rules refuse it otherwise, and let only that user change it.
   */
  private suspend fun uploadPhoto(
      listingId: String,
      index: Int,
      uri: Uri,
      uploader: String,
  ): String {
    val ref = storage.reference.child("$PHOTOS_FOLDER/$listingId/$index.jpg")
    val metadata = storageMetadata {
      contentType = PHOTO_CONTENT_TYPE
      setCustomMetadata(UPLOADER_METADATA, uploader)
    }
    ref.putFile(uri, metadata).await()
    return ref.downloadUrl.await().toString()
  }

  internal companion object {
    // The Storage folder of listing photos, listings/{listingId}/ (see ARCHITECTURE.md).
    const val PHOTOS_FOLDER = "listings"

    // The photo files a listing's folder may hold, 0.jpg to 19.jpg (see storage.rules): twice
    // [Listing.MAX_PHOTOS], so an edit always finds a slot that no stored photo uses.
    const val PHOTO_SLOTS = 2 * Listing.MAX_PHOTOS

    /**
     * The slots, from 0 to [PHOTO_SLOTS] - 1, that none of [usedUrls] uses in the folder of
     * [listingId], in order: a new photo is uploaded into one, so it never replaces a used one. A
     * download URL holds its path encoded (`/o/listings%2F{listingId}%2F{n}.jpg`); a photo from
     * elsewhere, such as the older `listing_images/` folder, uses no slot.
     */
    fun freePhotoSlots(listingId: String, usedUrls: List<String>): List<Int> {
      val slot = Regex("/o/$PHOTOS_FOLDER%2F${Regex.escape(listingId)}%2F(\\d+)\\.jpg")
      val used = usedUrls.mapNotNull { url -> slot.find(url)?.groupValues?.get(1)?.toInt() }
      return (0 until PHOTO_SLOTS).filterNot { it in used }
    }

    const val PHOTO_CONTENT_TYPE = "image/jpeg"

    // The custom metadata holding the uid of the user who uploaded a photo (see storage.rules).
    const val UPLOADER_METADATA = "uploader"
  }
}
