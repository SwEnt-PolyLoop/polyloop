// Made with Claude.

package com.swent.polyloop.model.location

/**
 * A real address suggested while the user types one, shown on two lines.
 *
 * @property primary the place or the street and number, e.g. "Rolex Learning Center".
 * @property secondary where it is, e.g. "Ecublens, Switzerland"; may be blank.
 */
data class AddressSuggestion(val primary: String, val secondary: String) {

  /** The text put in the field when the suggestion is picked: both lines, comma-separated. */
  val fullText: String
    get() = if (secondary.isBlank()) primary else "$primary, $secondary"
}
