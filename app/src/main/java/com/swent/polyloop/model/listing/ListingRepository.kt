// Made with Claude.

package com.swent.polyloop.model.listing

import android.net.Uri

/** Listings that borrowers can browse. */
interface ListingRepository {
  /**
   * All published listings, including the current user's own (the ViewModel hides those). Fails
   * with the cause if they cannot be loaded.
   */
  suspend fun getAllListings(): Result<List<Listing>>

  /**
   * The listing with this [id], whatever its status. Null if there is no listing with that id
   * (including a blank id or one containing "/") or its document cannot be mapped. Fails with the
   * cause if it cannot be loaded.
   */
  suspend fun getListing(id: String): Result<Listing?>

  /**
   * The booked ranges of the listing with this [id], as the server has them now (not from the
   * cache), to check a request just before sending it. Null if there is no published listing with
   * that id (deleted, back to a draft, or a blank id or one containing "/"). Fails with the cause
   * if they cannot be read, e.g. offline.
   */
  suspend fun getBookedRanges(id: String): Result<List<BookedRange>?>

  /**
   * Uploads [photos] in order, then saves [listing] with their URLs and its exact [addresses], and
   * returns the listing's id. The listing's photoUrls are ignored; its ownerId and status are saved
   * as given.
   *
   * The listing is saved at [Listing.id] when it is given, so calling again with the same id (a
   * retry) overwrites the same photos and documents instead of creating a second listing. A blank
   * id gets a new one. An id that is not a valid document id fails with an
   * IllegalArgumentException.
   *
   * A new listing raises its owner's listing count in the same write, as the Security Rules
   * require; a retry of a listing already saved at its id does not count it again.
   *
   * Fails with an IllegalArgumentException, before anything is uploaded, if the listing cannot be
   * published (see [Listing.canPublish]) or its ownerId is blank or contains "/". Before anything
   * is uploaded, a listing with a given id is read from the server, to tell a retry of a listing
   * already saved (or whose earlier save still waits on the phone, which that read shows too) from
   * a new one, and fails with the cause if it cannot be read. For a new listing, the owner's
   * profile is then read from the server: fails with the cause if it cannot be read, with a
   * [ListingCountUnreadableException] if there is none or its count is not stored as an integer
   * from 0 up, and with a [ListingLimitReachedException] if the owner already has
   * [Listing.MAX_LISTINGS_PER_USER] listings. Fails with the cause if a photo cannot be uploaded or
   * the listing cannot be saved, and with a TimeoutException if the server has not confirmed the
   * save in time (offline, or the connection dropped): Firestore still sends it later, so a retry
   * must use the same id. If the server refuses a new listing, the uploaded photos are deleted
   * (once; a photo that cannot be deleted, or whose listing cannot be read again, stays in
   * Storage), and it fails with a [ListingLimitReachedException] if the owner reached the limit
   * meanwhile, else with the cause. A retry whose earlier save, still waiting when the retry read
   * it, was refused later (e.g. another phone published the 10th listing meanwhile) is refused too,
   * as it does not count the listing, and its photos are deleted the same way. The photos are kept
   * if a listing exists at that id when read again, such as someone else's: they are its own.
   * Photos uploaded before a photo upload fails stay in Storage.
   */
  suspend fun createListing(
      listing: Listing,
      addresses: ListingAddresses,
      photos: List<Uri>,
  ): Result<String>

  /**
   * How many listings [ownerId] has created, as counted in their profile, to tell them before they
   * fill in the form that they reached [Listing.MAX_LISTINGS_PER_USER]. Read from the server, or
   * from the cache when the server cannot be reached, so it may be out of date: [createListing]
   * checks the count again on the server. A missing count is 0. Fails with an
   * IllegalArgumentException for a blank id or one containing "/", with a
   * [ListingCountUnreadableException] if there is no profile or its count is not stored as an
   * integer from 0 up, with a TimeoutException if the read takes too long, and with the cause if it
   * cannot be read, e.g. offline with nothing in the cache.
   */
  suspend fun getListingCount(ownerId: String): Result<Int>

  /**
   * The exact addresses of the listing with this [id], which only its owner can read. Null if it
   * has none, or for a blank id or one containing "/". Fails with the cause if they cannot be read,
   * e.g. for someone else's listing. Fails by default, for the test repositories that do not
   * implement it.
   */
  suspend fun getAddresses(id: String): Result<ListingAddresses?> =
      Result.failure(UnsupportedOperationException("getAddresses"))

  /**
   * Saves the owner's changes to the existing [listing], found by its id, and its exact
   * [addresses]. [photos] are its photos in order: those already uploaded (see [isUploadedPhoto])
   * keep their URL, and those still on the phone are uploaded first, each under a new random name,
   * so no file the stored listing or a rental still shows is ever replaced. Only the fields the
   * owner may change are written: never the owner, the status, the areas, the points or the booked
   * ranges.
   *
   * Fails with an IllegalArgumentException, before anything is uploaded, if the listing cannot be
   * published (see [Listing.canPublish]). Fails with the cause if a photo cannot be uploaded or the
   * listing cannot be saved, e.g. when its window ends before its last booked day; nothing is saved
   * then, but photos already uploaded stay in Storage. Fails with a `TimeoutException` when the
   * server does not confirm the save in time (e.g. the connection dropped): the phone keeps it
   * queued, so it may still be saved once it is back online. Fails by default, for the test
   * repositories that do not implement it.
   */
  suspend fun updateListing(
      listing: Listing,
      addresses: ListingAddresses,
      photos: List<String>,
  ): Result<Unit> = Result.failure(UnsupportedOperationException("updateListing"))

  /**
   * Sets the status of the owner's listing with this [id] and changes nothing else:
   * [ListingStatus.DRAFT] hides it from Browse and stops new requests, while its rentals and
   * pending requests carry on; [ListingStatus.PUBLISHED] shows it again. Fails with the cause if
   * the server refuses it or has not confirmed it within the write timeout (it may still be saved
   * later). Fails by default, for the test repositories that do not implement it.
   */
  suspend fun setStatus(id: String, status: ListingStatus): Result<Unit> =
      Result.failure(UnsupportedOperationException("setStatus"))

  /**
   * Deletes the owner's listing with this [id] through the `deleteListing` Cloud Function, which
   * also declines every request waiting on it and gives their held prices back. A listing already
   * deleted succeeds. Fails with the cause if the server refuses it (someone else's listing, or a
   * booked one, whose accepted rental ends today or later) or cannot be reached; nothing changes
   * then. Fails by default, for the test repositories that do not implement it.
   */
  suspend fun deleteListing(id: String): Result<Unit> =
      Result.failure(UnsupportedOperationException("deleteListing"))

  /**
   * The listings put up by [ownerId], whatever their status (their owner also sees drafts), in no
   * particular order. A document that cannot be mapped is skipped. Empty for a blank id. Fails with
   * the cause if they cannot be loaded.
   *
   * By default, the cache answers when the server cannot be reached, so an owner can read their own
   * listings offline, but it may hold only some of them, or none. With [fromServer], only the
   * server answers, so the result is complete, and the read fails if it cannot be reached, e.g.
   * offline.
   */
  suspend fun getListingsByOwner(
      ownerId: String,
      fromServer: Boolean = false,
  ): Result<List<Listing>>
}
