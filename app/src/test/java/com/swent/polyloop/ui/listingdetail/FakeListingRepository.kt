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

  // The addresses of each created listing, by listing id.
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

  override suspend fun getListingsByOwner(
      ownerId: String,
      fromServer: Boolean,
  ): Result<List<Listing>> {
    gate?.await()
    return failure?.let { Result.failure(it) }
        ?: Result.success(listings.filter { it.ownerId == ownerId })
  }
}
