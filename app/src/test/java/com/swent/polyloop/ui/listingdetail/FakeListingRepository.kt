// Made with Claude.

package com.swent.polyloop.ui.listingdetail

import android.net.Uri
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import kotlinx.coroutines.CompletableDeferred

/**
 * In-memory [ListingRepository] for tests. Holds [listings], including the ones created through it,
 * or fails every call with [failure] when it is set. When [gate] is set, calls wait for it to
 * complete, so tests can see the loading state.
 */
class FakeListingRepository(
    // The listings the fake "stores".
    var listings: List<Listing> = emptyList(),
    // When set, every call fails with this error.
    var failure: Throwable? = null,
    // When set, calls wait until it is completed.
    var gate: CompletableDeferred<Unit>? = null,
) : ListingRepository {

  // What getListingCount gives; it ignores [failure] and [gate], so a test of a failing publish
  // still sees the form.
  var listingCount: Result<Int> = Result.success(0)

  // When set, getListingCount waits until it is completed, so tests can see the count loading.
  var countGate: CompletableDeferred<Unit>? = null

  // The owners whose count was asked for, in order, e.g. to check it is the signed-in user's.
  val countOwners = mutableListOf<String>()

  override suspend fun getListingCount(ownerId: String): Result<Int> {
    countOwners += ownerId
    countGate?.await()
    return listingCount
  }

  // How many times getListing was called, e.g. to check that retry loads again.
  var getListingCalls = 0
    private set

  override suspend fun getAllListings(): Result<List<Listing>> {
    gate?.await()
    return failure?.let { Result.failure(it) }
        ?: Result.success(listings.filter { it.status == ListingStatus.PUBLISHED })
  }

  override suspend fun getListing(id: String): Result<Listing?> {
    getListingCalls++
    gate?.await()
    return failure?.let { Result.failure(it) } ?: Result.success(listings.find { it.id == id })
  }

  override suspend fun getBookedRanges(id: String): Result<List<BookedRange>?> {
    gate?.await()
    return failure?.let { Result.failure(it) }
        ?: Result.success(
            listings.find { it.id == id && it.status == ListingStatus.PUBLISHED }?.bookedRanges
        )
  }

  // The addresses of each listing, by listing id: those created or updated through the fake, and
  // any a test puts here.
  val createdAddresses = mutableMapOf<String, ListingAddresses>()

  // The id of every createListing call, in order, as received (blank when none was given), also for
  // the calls that failed.
  val receivedIds = mutableListOf<String>()

  /**
   * Stores the listing at the id it is given, replacing a listing already saved there as the real
   * repository does, or at the next "created-N" id when it is blank; the photo URIs are its URLs.
   */
  override suspend fun createListing(
      listing: Listing,
      addresses: ListingAddresses,
      photos: List<Uri>,
  ): Result<String> {
    receivedIds += listing.id
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    val id = listing.id.ifBlank { "created-${createdAddresses.size}" }
    val saved = listing.copy(id = id, photoUrls = photos.map(Uri::toString))
    if (!saved.canPublish(addresses)) {
      return Result.failure(IllegalArgumentException("This listing cannot be published"))
    }
    listings = listings.filter { it.id != saved.id } + saved
    createdAddresses[saved.id] = addresses
    return Result.success(saved.id)
  }

  // When set, only getAddresses fails, with this error, so the listing itself still loads.
  var addressesFailure: Throwable? = null

  override suspend fun getAddresses(id: String): Result<ListingAddresses?> {
    gate?.await()
    return (failure ?: addressesFailure)?.let { Result.failure(it) }
        ?: Result.success(createdAddresses[id])
  }

  // When set, only updateListing fails, with this error, so the listing still loads.
  var updateFailure: Throwable? = null

  // The listing the last updateListing call received, as the caller sent it, before the fake keeps
  // the stored owner, status and booked ranges.
  var lastUpdated: Listing? = null
    private set

  /**
   * Replaces the stored listing with the same id by [listing] with [photos] as its URLs, keeping
   * its owner, status and booked ranges, as the real repository does.
   */
  override suspend fun updateListing(
      listing: Listing,
      addresses: ListingAddresses,
      photos: List<String>,
  ): Result<Unit> {
    gate?.await()
    lastUpdated = listing
    (failure ?: updateFailure)?.let {
      return Result.failure(it)
    }
    val stored =
        listings.find { it.id == listing.id }
            ?: return Result.failure(NoSuchElementException("No listing ${listing.id}"))
    val saved =
        listing.copy(
            ownerId = stored.ownerId,
            status = stored.status,
            bookedRanges = stored.bookedRanges,
            photoUrls = photos,
        )
    if (!saved.canPublish(addresses)) {
      return Result.failure(IllegalArgumentException("This listing cannot be published"))
    }
    listings = listings.map { if (it.id == saved.id) saved else it }
    createdAddresses[saved.id] = addresses
    return Result.success(Unit)
  }

  /** Sets the stored listing's status, as the Firestore update does; nothing for a missing id. */
  override suspend fun setStatus(id: String, status: ListingStatus): Result<Unit> {
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    listings = listings.map { if (it.id == id) it.copy(status = status) else it }
    return Result.success(Unit)
  }

  // The ids passed to deleteListing, oldest first.
  val deletedIds = mutableListOf<String>()

  /** Removes the listing with this [id], if any, as the deleteListing Cloud Function does. */
  override suspend fun deleteListing(id: String): Result<Unit> {
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    deletedIds += id
    listings = listings.filterNot { it.id == id }
    createdAddresses.remove(id)
    return Result.success(Unit)
  }

  override suspend fun getListingsByOwner(
      ownerId: String,
      fromServer: Boolean,
  ): Result<List<Listing>> {
    gate?.await()
    return failure?.let { Result.failure(it) }
        ?: Result.success(listings.filter { it.ownerId == ownerId })
  }
}
