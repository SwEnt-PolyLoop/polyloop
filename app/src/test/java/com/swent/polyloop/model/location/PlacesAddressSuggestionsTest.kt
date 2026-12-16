// Made with Claude.

package com.swent.polyloop.model.location

import android.os.Bundle
import android.text.SpannableString
import androidx.test.core.app.ApplicationProvider
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.places.api.model.AutocompletePrediction
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsResponse
import com.google.android.libraries.places.api.net.PlacesClient
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlacesAddressSuggestionsTest {

  private val requests = mutableListOf<FindAutocompletePredictionsRequest>()

  private fun prediction(
      primary: String,
      secondary: String,
      distanceMeters: Int? = null,
  ): AutocompletePrediction = mockk {
    every { getPrimaryText(null) } returns SpannableString(primary)
    every { getSecondaryText(null) } returns SpannableString(secondary)
    every { this@mockk.distanceMeters } returns distanceMeters
  }

  /** A client that answers every lookup with [predictions]. */
  private fun answering(predictions: List<AutocompletePrediction>): PlacesClient = mockk {
    every { findAutocompletePredictions(any()) } answers
        {
          requests += firstArg<FindAutocompletePredictionsRequest>()
          Tasks.forResult(
              mockk<FindAutocompletePredictionsResponse> {
                every { autocompletePredictions } returns predictions
              }
          )
        }
  }

  private fun suggestions(client: PlacesClient) = PlacesAddressSuggestions({ client })

  @Test
  fun predictionsBecomeSuggestionsWithTheirTwoLines() = runTest {
    val client = answering(listOf(prediction("Rolex Learning Center", "Ecublens, Switzerland")))

    val result = suggestions(client).suggest("epfl")

    assertEquals(
        listOf(AddressSuggestion("Rolex Learning Center", "Ecublens, Switzerland")),
        result.getOrThrow(),
    )
  }

  @Test
  fun lookupIsInSwitzerlandAroundEpfl() = runTest {
    suggestions(answering(emptyList())).suggest("chemin Bonjour 1")

    val request = requests.single()
    assertEquals("chemin Bonjour 1", request.query)
    assertEquals(listOf("CH"), request.countries)
    val bias = request.locationBias as CircularBounds
    assertEquals(EPFL_CENTER.latitude, bias.center.latitude, 1e-9)
    assertEquals(EPFL_CENTER.longitude, bias.center.longitude, 1e-9)
    assertEquals(PlacesAddressSuggestions.BIAS_RADIUS_METERS, bias.radius, 1e-9)
    assertEquals(EPFL_CENTER.latitude, request.origin!!.latitude, 1e-9)
    assertEquals(EPFL_CENTER.longitude, request.origin!!.longitude, 1e-9)
  }

  @Test
  fun closestToEpflComeFirstAndPlacesWithoutADistanceLast() = runTest {
    val distances = listOf(null, 8_000, 500, 3_000, 12_000, 1_000)
    val client = answering(distances.map { prediction("At $it", "Vaud", it) })

    val result = suggestions(client).suggest("chemin")

    assertEquals(
        listOf("At 500", "At 1000", "At 3000", "At 8000", "At 12000"),
        result.getOrThrow().map { it.primary },
    )
  }

  @Test
  fun atMostFiveSuggestionsAreKept() = runTest {
    val client = answering(List(7) { prediction("Chemin Bonjour $it", "Lausanne") })

    val result = suggestions(client).suggest("chemin Bonjour")

    assertEquals(PlacesAddressSuggestions.MAX_SUGGESTIONS, result.getOrThrow().size)
    assertEquals("Chemin Bonjour 0", result.getOrThrow().first().primary)
  }

  @Test
  fun refusedLookupIsAFailure() = runTest {
    val client =
        mockk<PlacesClient> {
          every { findAutocompletePredictions(any()) } returns
              Tasks.forException(IllegalStateException("API key not valid"))
        }

    assertTrue(suggestions(client).suggest("epfl").isFailure)
  }

  @Test
  fun lookupWithNoAnswerTimesOutAsAFailure() = runTest {
    val client =
        mockk<PlacesClient> {
          every { findAutocompletePredictions(any()) } returns
              TaskCompletionSource<FindAutocompletePredictionsResponse>().task
        }

    assertTrue(suggestions(client).suggest("epfl").isFailure)
  }

  @Test
  fun clientThatCannotBeBuiltFailsAndIsTriedAgain() = runTest {
    var builds = 0
    val client = answering(emptyList())
    val suggestions =
        PlacesAddressSuggestions({
          builds++
          if (builds == 1) throw IllegalArgumentException("No key") else client
        })

    assertTrue(suggestions.suggest("epfl").isFailure)
    assertTrue(suggestions.suggest("epfl").isSuccess)
  }

  private fun keyInManifest(key: String?): String {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    shadowOf(context.packageManager)
        .getInternalMutablePackageInfo(context.packageName)
        .applicationInfo!!
        .metaData =
        key?.let {
          Bundle().apply { putString(PlacesAddressSuggestions.API_KEY_META_DATA, it) }
        }
    return PlacesAddressSuggestions.apiKey(context)
  }

  @Test
  fun apiKeyIsReadFromTheManifest() {
    assertEquals("key", keyInManifest("key"))
  }

  @Test
  fun missingApiKeyIsBlank() {
    assertEquals("", keyInManifest(null))
  }
}
