// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import com.swent.polyloop.R
import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.resources.C

/** What the address fields of a form send to its ViewModel besides the typed text. */
data class AddressActions(
    val onSuggestionPicked: (AddressKind, AddressSuggestion) -> Unit = { _, _ -> },
    val onDismissSuggestions: (AddressKind) -> Unit = {},
)

/**
 * The [kind] address field of a form, with its [suggestions] in a list floating under it (Figma
 * 09f) that ends with the Google Maps attribution, shown while the field is [enabled] and focused.
 * A picked [value] puts the cursor at its end. Losing the focus dismisses the list, and a tap
 * outside it takes the focus away, so the list never stays over a drawer or a dialog; closing the
 * keyboard keeps it. The first composition dismisses it too, so a list kept by the ViewModel does
 * not reopen after a rotation.
 *
 * @param tag the field's test tag; the rows are tagged [C.Tag.address_suggestion_] + their index.
 * @param label read by screen readers as the field's description.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddressField(
    kind: AddressKind,
    value: String,
    onValueChange: (String) -> Unit,
    suggestions: AddressSuggestions,
    actions: AddressActions,
    tag: String,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    enabled: Boolean = true,
) {
  val list = suggestions[kind]
  val dismiss = { actions.onDismissSuggestions(kind) }
  var isFocused by remember { mutableStateOf(false) }
  val focusManager = LocalFocusManager.current
  // Kept here for the cursor; a text the app sets (not typed) shows with the cursor at its end.
  var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
  val shown = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length))
  val expanded = enabled && isFocused && list.isNotEmpty()
  LaunchedEffect(isFocused) { if (!isFocused) dismiss() }
  ExposedDropdownMenuBox(
      expanded = expanded,
      // The list opens only with the user's typing, never with a tap on the field.
      onExpandedChange = {},
      modifier = modifier,
  ) {
    OutlinedTextField(
        value = shown,
        onValueChange = {
          typed = it
          if (it.text != value) onValueChange(it.text)
        },
        enabled = enabled,
        singleLine = true,
        isError = isError,
        placeholder = { Text(placeholder) },
        shape = MaterialTheme.shapes.medium,
        modifier =
            Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, enabled)
                .fillMaxWidth()
                .onFocusChanged { isFocused = it.isFocused }
                .testTag(tag)
                .semantics { contentDescription = label },
    )
    ExposedDropdownMenu(
        expanded = expanded,
        // A tap outside leaves the field, which closes the list; closing the keyboard keeps it.
        onDismissRequest = { focusManager.clearFocus() },
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.surface,
        shadowElevation = dimensionResource(R.dimen.address_suggestions_shadow),
    ) {
      list.forEachIndexed { index, suggestion ->
        DropdownMenuItem(
            text = { SuggestionLines(suggestion) },
            onClick = { actions.onSuggestionPicked(kind, suggestion) },
            contentPadding =
                PaddingValues(
                    horizontal = dimensionResource(R.dimen.address_suggestion_padding_horizontal),
                    vertical = dimensionResource(R.dimen.address_suggestion_padding_vertical),
                ),
            modifier = Modifier.testTag(C.Tag.address_suggestion_ + index),
        )
      }
      // Required by the Places policies when their results show without a Google map.
      Text(
          text = stringResource(R.string.address_suggestions_attribution),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          modifier =
              Modifier.padding(
                      horizontal = dimensionResource(R.dimen.address_suggestion_padding_horizontal),
                      vertical = dimensionResource(R.dimen.address_suggestion_padding_vertical),
                  )
                  .testTag(C.Tag.address_suggestions_attribution),
      )
    }
  }
}

/** A suggestion's place or street in bold, then where it is in grey, each on one line. */
@Composable
private fun SuggestionLines(suggestion: AddressSuggestion) {
  Column(
      verticalArrangement =
          Arrangement.spacedBy(dimensionResource(R.dimen.address_suggestion_line_spacing))
  ) {
    Text(
        text = suggestion.primary,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (suggestion.secondary.isNotBlank()) {
      Text(
          text = suggestion.secondary,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/**
 * The pickup then the drop-off [AddressField] of a form (Create listing, Review request). Each
 * screen puts a field in its own frame with [wrap], given the field's kind, its label and the
 * field, which takes whether to show it in the error colour. Not [enabled] locks both fields.
 */
@Composable
fun AddressFieldPair(
    pickupAddress: String,
    dropOffAddress: String,
    onPickupAddressChange: (String) -> Unit,
    onDropOffAddressChange: (String) -> Unit,
    suggestions: AddressSuggestions,
    actions: AddressActions,
    pickupLabel: String,
    dropOffLabel: String,
    placeholder: String,
    pickupTag: String,
    dropOffTag: String,
    enabled: Boolean,
    wrap:
        @Composable
        (kind: AddressKind, label: String, field: @Composable (isError: Boolean) -> Unit) -> Unit,
) {
  val fields =
      listOf(
          Triple(AddressKind.PICKUP, pickupAddress, onPickupAddressChange),
          Triple(AddressKind.DROP_OFF, dropOffAddress, onDropOffAddressChange),
      )
  fields.forEach { (kind, value, onValueChange) ->
    val isPickup = kind == AddressKind.PICKUP
    val label = if (isPickup) pickupLabel else dropOffLabel
    wrap(kind, label) { isError ->
      AddressField(
          kind = kind,
          value = value,
          onValueChange = onValueChange,
          suggestions = suggestions,
          actions = actions,
          tag = if (isPickup) pickupTag else dropOffTag,
          label = label,
          placeholder = placeholder,
          isError = isError,
          enabled = enabled,
      )
    }
  }
}
