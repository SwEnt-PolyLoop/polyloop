// Made with Claude.

package com.swent.polyloop.ui.components

import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.model.location.FakeLocationRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddressSuggesterTest {

  private data class Form(
      override val isOffline: Boolean = false,
      val pickupAddress: String = "",
      val dropOffAddress: String = "",
      override val addressSuggestions: AddressSuggestions = AddressSuggestions(),
  ) : AddressFormState<Form> {
    override fun withAddress(kind: AddressKind, address: String) =
        when (kind) {
          AddressKind.PICKUP -> copy(pickupAddress = address)
          AddressKind.DROP_OFF -> copy(dropOffAddress = address)
        }

    override fun withSuggestions(suggestions: AddressSuggestions) =
        copy(addressSuggestions = suggestions)
  }

  private val rolex = AddressSuggestion("Rolex Learning Center", "Ecublens, Switzerland")
  private val repository = FakeLocationRepository().apply { suggestions = listOf(rolex) }
  private val state = MutableStateFlow(Form())

  private val pickupList: List<AddressSuggestion>
    get() = state.value.addressSuggestions.pickup

  private fun TestScope.suggester() = AddressSuggester(this, repository, state)

  @Test
  fun textShorterThanThreeCharactersIsNotLookedUp() = runTest {
    suggester().type(AddressKind.PICKUP, " ep ")
    advanceUntilIdle()

    assertEquals(" ep ", state.value.pickupAddress)
    assertTrue(repository.suggestionQueries.isEmpty())
  }

  @Test
  fun lookupWaitsUntilTheUserStopsTyping() = runTest {
    suggester().type(AddressKind.PICKUP, "epfl")
    advanceTimeBy(AddressSuggester.DEBOUNCE_MILLIS - 1)
    runCurrent()
    assertTrue(repository.suggestionQueries.isEmpty())

    advanceTimeBy(1)
    runCurrent()
    assertEquals(listOf("epfl"), repository.suggestionQueries)
    assertEquals(listOf(rolex), pickupList)
  }

  @Test
  fun fastTypingLooksUpOnlyTheLastText() = runTest {
    val suggester = suggester()
    suggester.type(AddressKind.PICKUP, "epf")
    advanceTimeBy(100)
    suggester.type(AddressKind.PICKUP, "epfl")
    advanceUntilIdle()

    assertEquals(listOf("epfl"), repository.suggestionQueries)
  }

  @Test
  fun slowLookupIsDroppedOnceTheUserTypesAgain() = runTest {
    repository.suggestionDelayMillis = 2_000
    val suggester = suggester()
    suggester.type(AddressKind.PICKUP, "epfl")
    advanceTimeBy(AddressSuggester.DEBOUNCE_MILLIS + 500)
    suggester.type(AddressKind.PICKUP, "epfl rolex")
    // The first lookup would have answered by now.
    advanceTimeBy(2_000)
    runCurrent()
    assertTrue(pickupList.isEmpty())

    advanceUntilIdle()
    assertEquals(listOf("epfl", "epfl rolex"), repository.suggestionQueries)
    assertEquals(listOf(rolex), pickupList)
  }

  @Test
  fun queryIsTrimmed() = runTest {
    suggester().type(AddressKind.PICKUP, "  epfl ")
    advanceUntilIdle()

    assertEquals(listOf("epfl"), repository.suggestionQueries)
  }

  @Test
  fun nothingIsLookedUpOffline() = runTest {
    state.value = Form(isOffline = true)
    suggester().type(AddressKind.PICKUP, "epfl")
    advanceUntilIdle()

    assertEquals("epfl", state.value.pickupAddress)
    assertTrue(repository.suggestionQueries.isEmpty())
  }

  @Test
  fun lookupWithNoMatchClosesTheList() = runTest {
    val suggester = suggester()
    suggester.type(AddressKind.PICKUP, "epfl")
    advanceUntilIdle()
    repository.suggestions = emptyList()
    suggester.type(AddressKind.PICKUP, "epfl zzzz")
    advanceUntilIdle()

    assertTrue(pickupList.isEmpty())
  }

  @Test
  fun failedLookupClosesTheList() = runTest {
    val suggester = suggester()
    suggester.type(AddressKind.PICKUP, "epfl")
    advanceUntilIdle()
    repository.suggestionError = IllegalStateException("API key not valid")
    suggester.type(AddressKind.PICKUP, "epfl r")
    advanceUntilIdle()

    assertEquals("epfl r", state.value.pickupAddress)
    assertTrue(pickupList.isEmpty())
  }

  @Test
  fun closeCancelsTheWaitingLookup() = runTest {
    val suggester = suggester()
    suggester.type(AddressKind.PICKUP, "epfl")
    suggester.close(AddressKind.PICKUP)
    advanceUntilIdle()

    assertTrue(repository.suggestionQueries.isEmpty())
    assertTrue(pickupList.isEmpty())
  }

  @Test
  fun closeDropsALookupAlreadySent() = runTest {
    repository.suggestionDelayMillis = 2_000
    val suggester = suggester()
    suggester.type(AddressKind.PICKUP, "epfl")
    advanceTimeBy(AddressSuggester.DEBOUNCE_MILLIS + 500)
    suggester.close(AddressKind.PICKUP)
    advanceUntilIdle()

    assertEquals(listOf("epfl"), repository.suggestionQueries)
    assertTrue(pickupList.isEmpty())
  }

  @Test
  fun eachFieldKeepsItsOwnListUntilAllAreClosed() = runTest {
    val suggester = suggester()
    suggester.type(AddressKind.PICKUP, "epfl")
    suggester.type(AddressKind.DROP_OFF, "rolex")
    advanceUntilIdle()
    assertEquals(listOf("epfl", "rolex"), repository.suggestionQueries)

    suggester.close(AddressKind.DROP_OFF)
    assertEquals(AddressSuggestions(pickup = listOf(rolex)), state.value.addressSuggestions)

    suggester.closeAll()
    assertEquals(AddressSuggestions(), state.value.addressSuggestions)
  }

  @Test
  fun pickingFillsTheFieldAndClosesItsListWithoutANewLookup() = runTest {
    val suggester = suggester()
    suggester.type(AddressKind.DROP_OFF, "epfl")
    advanceUntilIdle()

    suggester.pick(AddressKind.DROP_OFF, rolex)
    advanceUntilIdle()

    assertEquals(rolex.fullText, state.value.dropOffAddress)
    assertTrue(state.value.addressSuggestions.dropOff.isEmpty())
    assertEquals(listOf("epfl"), repository.suggestionQueries)
  }
}
