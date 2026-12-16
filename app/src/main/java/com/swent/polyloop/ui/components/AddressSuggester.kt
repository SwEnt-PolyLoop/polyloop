// Made with Claude.

package com.swent.polyloop.ui.components

import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.model.location.LocationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One of the two address fields of a form: where the item is picked up, or given back. */
enum class AddressKind {
  PICKUP,
  DROP_OFF,
}

/** The suggestions under each address field of a form; empty while its list is closed. */
data class AddressSuggestions(
    val pickup: List<AddressSuggestion> = emptyList(),
    val dropOff: List<AddressSuggestion> = emptyList(),
) {
  operator fun get(kind: AddressKind): List<AddressSuggestion> =
      when (kind) {
        AddressKind.PICKUP -> pickup
        AddressKind.DROP_OFF -> dropOff
      }

  fun with(kind: AddressKind, list: List<AddressSuggestion>): AddressSuggestions =
      when (kind) {
        AddressKind.PICKUP -> copy(pickup = list)
        AddressKind.DROP_OFF -> copy(dropOff = list)
      }
}

/**
 * The UI state of a form with a pickup and a drop-off address field (Create listing, Review
 * request), which [AddressSuggester] reads and updates.
 */
interface AddressFormState<S : AddressFormState<S>> {
  val isOffline: Boolean
  val addressSuggestions: AddressSuggestions

  fun withAddress(kind: AddressKind, address: String): S

  fun withSuggestions(suggestions: AddressSuggestions): S
}

/**
 * The address fields of a form, for its ViewModel, which only wires its [state] to it.
 *
 * A typed text is looked up once the user stops typing for [DEBOUNCE_MILLIS], when it has at least
 * [MIN_QUERY_LENGTH] characters (trimmed) and the phone is online. A newer text cancels the lookup
 * still running in the same field, so only the latest one is shown. A failed lookup shows no
 * suggestion and no error: the address can always be typed freely. A picked suggestion never opens
 * a list.
 *
 * @param scope where the lookups run, the ViewModel's scope.
 */
class AddressSuggester<S : AddressFormState<S>>(
    private val scope: CoroutineScope,
    private val locationRepository: LocationRepository,
    private val state: MutableStateFlow<S>,
) {

  private val lookups = mutableMapOf<AddressKind, Job>()

  /** The user typed [text] in the [kind] field: sets it and looks it up (see the class). */
  fun type(kind: AddressKind, text: String) {
    setAddress(kind, text)
    val query = text.trim()
    if (query.length < MIN_QUERY_LENGTH || state.value.isOffline) {
      close(kind)
      return
    }
    lookups.remove(kind)?.cancel()
    lookups[kind] = scope.launch {
      delay(DEBOUNCE_MILLIS)
      setSuggestions(kind, locationRepository.suggestAddresses(query).getOrDefault(emptyList()))
    }
  }

  fun pick(kind: AddressKind, suggestion: AddressSuggestion) {
    close(kind)
    setAddress(kind, suggestion.fullText)
  }

  /** Cancels the lookup still running in the [kind] field and closes its list. */
  fun close(kind: AddressKind) {
    lookups.remove(kind)?.cancel()
    setSuggestions(kind, emptyList())
  }

  fun closeAll() = AddressKind.entries.forEach(::close)

  private fun setAddress(kind: AddressKind, address: String) = state.update {
    it.withAddress(kind, address)
  }

  private fun setSuggestions(kind: AddressKind, list: List<AddressSuggestion>) = state.update {
    it.withSuggestions(it.addressSuggestions.with(kind, list))
  }

  companion object {
    const val MIN_QUERY_LENGTH = 3
    const val DEBOUNCE_MILLIS = 300L
  }
}
