// Made with Claude.

package com.swent.polyloop.model.location

import kotlinx.coroutines.delay

/**
 * In-memory [LocationRepository] for tests and previews; the app itself never uses it. It lives in
 * `main` so that unit tests, Compose tests and `@Preview`s can all share it.
 *
 * Reports [position] (none by default, as when the permission is refused); set it to simulate a fix
 * or a lost one. Suggests [suggestions] for any address, or fails with [suggestionError] when it is
 * set, after [suggestionDelayMillis]; the queries are kept in [suggestionQueries].
 */
class FakeLocationRepository(var position: MapPoint? = null) : LocationRepository {

  /** How many times the position was read. */
  var reads = 0
    private set

  override suspend fun currentPosition(): MapPoint? {
    reads++
    return position
  }

  var suggestions: List<AddressSuggestion> = emptyList()

  var suggestionError: Throwable? = null

  var suggestionDelayMillis = 0L

  val suggestionQueries = mutableListOf<String>()

  override suspend fun suggestAddresses(query: String): Result<List<AddressSuggestion>> {
    suggestionQueries += query
    delay(suggestionDelayMillis)
    return suggestionError?.let { Result.failure(it) } ?: Result.success(suggestions)
  }
}
