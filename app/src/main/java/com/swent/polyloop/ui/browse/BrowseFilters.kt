// Made with claude
package com.swent.polyloop.ui.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingFilter
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.listingdetail.formatRangeEnds
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.LocalDate

/**
 * The search bar, the button that hides and shows the filters, and the filters: the category chips,
 * the dates chip and the distance chips of the Browse screen. Stateless: it only draws [filter],
 * [dates] and [radius] and reports the user's actions, the ViewModel decides what they do.
 *
 * The filters show under the search bar only while [filtersShown]; the button right of it calls
 * [onToggleFilters]. While they are hidden, a badge on the button shows [activeFilterCount] when it
 * is above 0.
 *
 * "All" is selected when no category is selected, matching [ListingFilter.categories] being empty.
 * The dates chip calls [onDatesClick], and its cross, shown once [dates] are chosen,
 * [onClearDates]; [today] decides whether their year is written. The distance chips, with [radius]
 * selected, call [onRadiusClick]; while the phone's position is unknown ([hasPosition] false) they
 * are greyed out, with a line under them saying the position is being read ([isLocating]) or that
 * location must be turned on.
 */
@Composable
fun BrowseFilters(
    filter: ListingFilter,
    onQueryChange: (String) -> Unit,
    onCategoryClick: (ListingCategory) -> Unit,
    onAllClick: () -> Unit,
    modifier: Modifier = Modifier,
    dates: BrowseDates? = null,
    onDatesClick: () -> Unit = {},
    onClearDates: () -> Unit = {},
    today: LocalDate = LocalToday.current,
    radius: DistanceRadius = DistanceRadius.ANY,
    hasPosition: Boolean = false,
    isLocating: Boolean = false,
    onRadiusClick: (DistanceRadius) -> Unit = {},
    // Shown by default, so that the previews and the tests of the filters alone see them,
    // unlike the screen, which opens with them hidden (BrowseUiState.filtersShown).
    filtersShown: Boolean = true,
    activeFilterCount: Int = 0,
    onToggleFilters: () -> Unit = {},
) {
  Column(modifier = modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SearchField(filter.query, onQueryChange, Modifier.weight(1f))
      FiltersButton(
          shown = filtersShown,
          activeCount = activeFilterCount,
          onClick = onToggleFilters,
      )
    }

    AnimatedVisibility(
        visible = filtersShown,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
      // The space above is inside, so no gap is left under the search bar once they are hidden.
      Column(
          modifier = Modifier.padding(top = 12.dp).testTag(C.Tag.browse_filters_panel),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.testTag(C.Tag.browse_category_chips),
        ) {
          item {
            FilterBubble(
                label = stringResource(R.string.browse_category_all),
                selected = filter.categories.isEmpty(),
                onClick = onAllClick,
                testTag = C.Tag.browse_category_all,
            )
          }
          items(ListingCategory.entries) { category ->
            FilterBubble(
                label = category.label,
                selected = category in filter.categories,
                onClick = { onCategoryClick(category) },
                testTag = C.Tag.browseCategoryChip(category),
            )
          }
        }

        DatesChip(dates = dates, onClick = onDatesClick, onClear = onClearDates, today = today)

        DistanceFilter(radius, hasPosition, isLocating, onRadiusClick)
      }
    }
  }
}

/**
 * The square button right of the search bar that hides and shows the filters: white with a border
 * while they are hidden, tinted while [shown]. A tap calls [onClick]. While hidden with
 * [activeCount] kinds of filter on, a badge shows that count, so the user knows some still apply.
 */
@Composable
private fun FiltersButton(shown: Boolean, activeCount: Int, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val showBadge = !shown && activeCount > 0
  val description =
      when {
        shown -> stringResource(R.string.browse_filters_hide)
        showBadge ->
            pluralStringResource(R.plurals.browse_filters_show_active, activeCount, activeCount)
        else -> stringResource(R.string.browse_filters_show)
      }
  BadgedBox(
      badge = {
        if (showBadge) {
          // The button's description already says how many are on.
          Badge(
              containerColor = colors.primary,
              contentColor = colors.onPrimary,
              modifier = Modifier.semantics { hideFromAccessibility() },
          ) {
            Text("$activeCount", modifier = Modifier.testTag(C.Tag.browse_filters_badge))
          }
        }
      }
  ) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (shown) colors.primary.copy(alpha = 0.12f) else colors.surface,
        border = if (shown) null else BorderStroke(1.dp, colors.outlineVariant),
        // As tall as the search bar beside it.
        modifier =
            Modifier.size(OutlinedTextFieldDefaults.MinHeight)
                .semantics {
                  contentDescription = description
                  role = Role.Button
                }
                .testTag(C.Tag.browse_filters_button),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(R.drawable.ic_tune),
            contentDescription = null,
            tint = if (shown) colors.primary else colors.onSurfaceVariant,
        )
      }
    }
  }
}

/**
 * The distance chips, with [radius] selected; a tap calls [onRadiusClick]. While the position is
 * unknown ([hasPosition] false) they stay in place, greyed out, and a line under them says why: the
 * position is being read ([isLocating]), or it could not be read (permission refused, location off,
 * no fix).
 */
@Composable
private fun DistanceFilter(
    radius: DistanceRadius,
    hasPosition: Boolean,
    isLocating: Boolean,
    onRadiusClick: (DistanceRadius) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag(C.Tag.browse_distance_chips),
    ) {
      items(DistanceRadius.entries) { option ->
        FilterBubble(
            label = distanceLabel(option),
            selected = option == radius,
            onClick = { onRadiusClick(option) },
            testTag = C.Tag.browseDistanceChip(option),
            enabled = hasPosition,
        )
      }
    }
    if (!hasPosition) {
      val (text, tag) =
          if (isLocating) R.string.browse_distance_locating to C.Tag.browse_distance_locating
          else R.string.browse_distance_unavailable to C.Tag.browse_distance_unavailable
      Text(
          text = stringResource(text),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(tag),
      )
    }
  }
}

/** The chip's text: "1 km" to "10 km", or "Any". */
@Composable
private fun distanceLabel(radius: DistanceRadius): String =
    radius.meters?.let { stringResource(R.string.browse_distance_km, it / METERS_PER_KM) }
        ?: stringResource(R.string.browse_distance_any)

private const val METERS_PER_KM = 1_000

/**
 * "Dates" with a calendar, or once [dates] are chosen, the days, selected, with a cross that calls
 * [onClear]. A tap elsewhere on the chip calls [onClick], which opens the date picker.
 */
@Composable
private fun DatesChip(
    dates: BrowseDates?,
    onClick: () -> Unit,
    onClear: () -> Unit,
    today: LocalDate,
) {
  val colors = MaterialTheme.colorScheme
  val iconModifier = Modifier.size(FilterChipDefaults.IconSize)
  FilterChip(
      selected = dates != null,
      onClick = onClick,
      label = {
        Text(
            text = dates?.let { formatDates(it, today) } ?: stringResource(R.string.browse_dates),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
      },
      leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null, iconModifier) },
      trailingIcon =
          dates?.let {
            {
              // The cross takes taps in a square as tall as the chip, not only on its 18 dp icon: a
              // near miss would otherwise land on the chip and open the picker.
              Box(
                  contentAlignment = Alignment.Center,
                  modifier =
                      Modifier.size(FilterChipDefaults.Height)
                          .clickable(role = Role.Button, onClick = onClear)
                          .testTag(C.Tag.browse_clear_dates),
              ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.browse_clear_dates),
                    modifier = iconModifier,
                )
              }
            }
          },
      shape = CircleShape,
      border = null,
      colors =
          FilterChipDefaults.filterChipColors(
              containerColor = colors.surfaceVariant,
              labelColor = colors.onSurface,
              iconColor = colors.onSurface,
              selectedContainerColor = colors.primary.copy(alpha = 0.12f),
              selectedLabelColor = colors.primary,
              selectedLeadingIconColor = colors.primary,
              selectedTrailingIconColor = colors.primary,
          ),
      modifier = Modifier.testTag(C.Tag.browse_dates_chip),
  )
}

/**
 * The chosen days, e.g. "15 – 17 Oct", or "15 Oct" for a single day, with the year only when it is
 * not [today]'s.
 */
@Composable
private fun formatDates(dates: BrowseDates, today: LocalDate): String {
  val locale = LocalConfiguration.current.locales[0]
  if (dates.start == dates.end) {
    return formatDay(dates.start, withYear = dates.start.year != today.year, locale)
  }
  val (from, to) = formatRangeEnds(dates.start, dates.end, locale, today)
  return stringResource(R.string.browse_date_range, from, to)
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  val focusManager = LocalFocusManager.current
  OutlinedTextField(
      value = query,
      onValueChange = onQueryChange,
      placeholder = {
        Text(
            stringResource(R.string.browse_search_hint),
            color = colors.onSurfaceVariant,
            fontSize = 17.sp,
        )
      },
      leadingIcon = {
        Icon(Icons.Default.Search, contentDescription = null, tint = colors.onSurfaceVariant)
      },
      trailingIcon = {
        if (query.isNotEmpty()) {
          IconButton(
              onClick = { onQueryChange("") },
              modifier = Modifier.testTag(C.Tag.browse_clear_search),
          ) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.browse_clear_search),
            )
          }
        }
      },
      singleLine = true,
      shape = RoundedCornerShape(16.dp),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      // The filter already applies while typing, so the Search key only closes the keyboard.
      keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
      textStyle = TextStyle(fontSize = 17.sp, color = colors.onSurface),
      colors =
          OutlinedTextFieldDefaults.colors(
              focusedContainerColor = colors.surface,
              unfocusedContainerColor = colors.surface,
              focusedBorderColor = colors.onSurface,
              unfocusedBorderColor = colors.outlineVariant,
              cursorColor = colors.primary,
          ),
      modifier = modifier.testTag(C.Tag.browse_search_bar),
  )
}

/**
 * One rounded chip: tinted with the primary color when selected, grey otherwise. Unless [enabled],
 * it ignores taps and is greyed out as a whole, keeping its colours.
 */
@Composable
private fun FilterBubble(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true,
) {
  val colors = MaterialTheme.colorScheme
  FilterChip(
      selected = selected,
      onClick = onClick,
      label = { Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium) },
      enabled = enabled,
      shape = CircleShape,
      border = null,
      colors =
          FilterChipDefaults.filterChipColors(
              containerColor = colors.surfaceVariant,
              labelColor = colors.onSurface,
              selectedContainerColor = colors.primary.copy(alpha = 0.12f),
              selectedLabelColor = colors.primary,
              disabledContainerColor = colors.surfaceVariant,
              disabledSelectedContainerColor = colors.primary.copy(alpha = 0.12f),
              disabledLabelColor = if (selected) colors.primary else colors.onSurface,
          ),
      modifier = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA).testTag(testTag),
  )
}

/** The opacity of a disabled chip, as Material's disabled content. */
private const val DISABLED_ALPHA = 0.38f

@Preview(showBackground = true)
@Composable
private fun BrowseFiltersPreview() {
  PolyLoopTheme {
    BrowseFilters(
        filter = ListingFilter(),
        onQueryChange = {},
        onCategoryClick = {},
        onAllClick = {},
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun BrowseFiltersSelectedPreview() {
  PolyLoopTheme {
    BrowseFilters(
        filter =
            ListingFilter(
                query = "tent",
                categories = setOfNotNull(ListingCategory.entries.getOrNull(1)),
            ),
        onQueryChange = {},
        onCategoryClick = {},
        onAllClick = {},
        radius = DistanceRadius.KM_1,
        hasPosition = true,
    )
  }
}
