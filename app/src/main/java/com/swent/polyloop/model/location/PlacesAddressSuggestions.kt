// Made with Claude.

package com.swent.polyloop.model.location

import android.content.Context
import android.content.pm.PackageManager
import com.google.android.gms.maps.model.LatLng
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.PlacesClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/**
 * Address suggestions from the Places SDK (Autocomplete), for [LocationRepositoryAndroid]: in
 * Switzerland only, leaning towards a circle of [BIAS_RADIUS_METERS] around [EPFL_CENTER], the
 * [MAX_SUGGESTIONS] closest to EPFL first (a place without a distance last). It never throws: a
 * missing key, no connection, a refusal or no answer within [timeoutMillis] gives a failure.
 *
 * @param clientProvider builds the Places client on the first lookup, so creating this class does
 *   not touch the SDK; if it throws, the lookup fails and the next one tries again.
 * @param timeoutMillis how long a lookup may take.
 */
class PlacesAddressSuggestions(
    clientProvider: () -> PlacesClient,
    private val timeoutMillis: Long = TIMEOUT_MILLIS,
) {

  private val client by lazy(clientProvider)

  suspend fun suggest(query: String): Result<List<AddressSuggestion>> =
      try {
        val request =
            FindAutocompletePredictionsRequest.builder()
                .setQuery(query)
                .setCountries(COUNTRY)
                .setLocationBias(CircularBounds.newInstance(EPFL_LAT_LNG, BIAS_RADIUS_METERS))
                .setOrigin(EPFL_LAT_LNG)
                .build()
        val response =
            withTimeout(timeoutMillis) { client.findAutocompletePredictions(request).await() }
        Result.success(
            response.autocompletePredictions
                .sortedBy { it.distanceMeters ?: Int.MAX_VALUE }
                .take(MAX_SUGGESTIONS)
                .map {
                  AddressSuggestion(
                      it.getPrimaryText(null).toString(),
                      it.getSecondaryText(null).toString(),
                  )
                }
        )
      } catch (e: TimeoutCancellationException) {
        Result.failure(e)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Result.failure(e)
      }

  companion object {
    const val TIMEOUT_MILLIS = 5_000L
    const val MAX_SUGGESTIONS = 5
    const val BIAS_RADIUS_METERS = 10_000.0
    private const val COUNTRY = "CH"
    private val EPFL_LAT_LNG = LatLng(EPFL_CENTER.latitude, EPFL_CENTER.longitude)

    internal const val API_KEY_META_DATA = "com.google.android.geo.API_KEY"

    /**
     * A Places client for the app, set up on first use with the key of the manifest (from
     * `MAPS_API_KEY`). Without a real key, it is built but every lookup fails.
     */
    fun createClient(context: Context): PlacesClient {
      if (!Places.isInitialized()) {
        Places.initializeWithNewPlacesApiEnabled(context, apiKey(context))
      }
      return Places.createClient(context)
    }

    /** The key the manifest's meta-data holds, or blank when it has none. */
    @Suppress("DEPRECATION") // the replacement needs API 33, the app runs from API 28
    internal fun apiKey(context: Context): String =
        context.packageManager
            .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
            .metaData
            ?.getString(API_KEY_META_DATA)
            .orEmpty()
  }
}
