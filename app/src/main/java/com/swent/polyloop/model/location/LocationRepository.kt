// Made with Claude.

package com.swent.polyloop.model.location

/**
 * The phone's position and address suggestions. The app reads the GPS only through this repository,
 * to sort Browse by distance, and looks up addresses only through it, on Create listing and Review
 * request.
 */
interface LocationRepository {

  /**
   * The phone's current position, or null when the coarse location permission is not granted or
   * there is no fix (no provider, a timeout, or no known location).
   */
  suspend fun currentPosition(): MapPoint?

  /**
   * Up to 5 real addresses in Switzerland matching [query], closest to EPFL first. Never throws: no
   * connection, a timeout or a lookup the server refused gives a failure, which the app shows as no
   * suggestion.
   *
   * @param query the text typed so far; the caller sends only one of at least 3 characters.
   */
  suspend fun suggestAddresses(query: String): Result<List<AddressSuggestion>>
}
