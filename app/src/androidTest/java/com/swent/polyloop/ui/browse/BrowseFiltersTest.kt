// Made with Claude
package com.swent.polyloop.ui.browse

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingFilter
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * UI tests of [BrowseFilters]: what it shows for a given filter and which callback each action
 * calls. What the actions do to the filter is tested in `BrowseViewModelTest`.
 *
 * Nodes are found by test tag, so the tests do not depend on the device language; only the dates
 * shown on the dates chip are compared as written in English, as elsewhere in the app's tests. The
 * category row is lazy, so the tests scroll it to a chip before using it. Every category is checked
 * for its chip; the interactions use two categories, since every chip is built and handled the same
 * way.
 */
@RunWith(AndroidJUnit4::class)
class BrowseFiltersTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val electronics = ListingCategory.ELECTRONICS
  private val sports = ListingCategory.SPORTS_OUTDOOR

  /** The filter drawn by [BrowseFilters]; tests change it to check that the screen follows. */
  private var filter by mutableStateOf(ListingFilter())
  private val queries = mutableListOf<String>()
  private val clickedCategories = mutableListOf<ListingCategory>()
  private var allClicks = 0
  private var radius by mutableStateOf(DistanceRadius.ANY)
  private val clickedRadii = mutableListOf<DistanceRadius>()

  /** The days drawn by [BrowseFilters], like [filter]. */
  private var dates by mutableStateOf<BrowseDates?>(null)
  private var datesClicks = 0
  private var clearDatesClicks = 0
  private val today = LocalDate.of(2026, 10, 13)

  /** The position and the filters' visibility drawn by [BrowseFilters], like [filter]. */
  private var hasPosition by mutableStateOf(false)
  private var isLocating by mutableStateOf(false)
  private var filtersShown by mutableStateOf(true)
  private var activeFilterCount by mutableStateOf(0)
  private var toggleClicks = 0

  private fun setFilters(initial: ListingFilter = ListingFilter(), hasPosition: Boolean = false) {
    filter = initial
    this.hasPosition = hasPosition
    composeTestRule.setContent {
      PolyLoopTheme {
        BrowseFilters(
            filter = filter,
            onQueryChange = { queries.add(it) },
            onCategoryClick = { clickedCategories.add(it) },
            onAllClick = { allClicks++ },
            dates = dates,
            onDatesClick = { datesClicks++ },
            onClearDates = { clearDatesClicks++ },
            today = today,
            radius = radius,
            // The property, not the parameter, so that tests can change it.
            hasPosition = this.hasPosition,
            isLocating = isLocating,
            onRadiusClick = { clickedRadii.add(it) },
            filtersShown = filtersShown,
            activeFilterCount = activeFilterCount,
            onToggleFilters = { toggleClicks++ },
        )
      }
    }
  }

  private fun distanceChip(radius: DistanceRadius) =
      composeTestRule.onNodeWithTag(C.Tag.browseDistanceChip(radius))

  /**
   * Scrolls the chip row to the chip with [tag] and returns it. The row is lazy, so a chip off
   * screen does not exist until the row is scrolled to it.
   */
  private fun chipWithTag(tag: String): SemanticsNodeInteraction {
    composeTestRule.onNodeWithTag(C.Tag.browse_category_chips).performScrollToNode(hasTestTag(tag))
    return composeTestRule.onNodeWithTag(tag)
  }

  private fun chip(category: ListingCategory) = chipWithTag(C.Tag.browseCategoryChip(category))

  private fun allChip() = chipWithTag(C.Tag.browse_category_all)

  // --- Search field ---

  @Test
  fun searchFieldShowsTheQuery() {
    setFilters(ListingFilter(query = "tent"))

    composeTestRule.onNodeWithTag(C.Tag.browse_search_bar).assertTextEquals("tent")
  }

  @Test
  fun typingInTheSearchFieldReportsTheQuery() {
    setFilters()

    composeTestRule.onNodeWithTag(C.Tag.browse_search_bar).performTextInput("tent")

    assertEquals(listOf("tent"), queries)
  }

  @Test
  fun searchKeyClosesTheKeyboard() {
    setFilters()
    val searchBar = composeTestRule.onNodeWithTag(C.Tag.browse_search_bar)
    searchBar.performClick()
    searchBar.assertIsFocused()

    searchBar.performImeAction()

    searchBar.assertIsNotFocused()
  }

  @Test
  fun clearButtonIsShownOnlyWhileTheQueryIsNotEmpty() {
    setFilters()
    composeTestRule.onNodeWithTag(C.Tag.browse_clear_search).assertDoesNotExist()

    filter = ListingFilter(query = "tent")
    composeTestRule.onNodeWithTag(C.Tag.browse_clear_search).assertIsDisplayed()
  }

  @Test
  fun clearButtonReportsAnEmptyQuery() {
    setFilters(ListingFilter(query = "tent"))

    composeTestRule.onNodeWithTag(C.Tag.browse_clear_search).performClick()

    assertEquals(listOf(""), queries)
  }

  // --- Chips ---

  @Test
  fun everyCategoryHasAChipShowingItsLabel() {
    setFilters()

    ListingCategory.entries.forEach { chip(it).assertTextEquals(it.label) }
  }

  @Test
  fun allChipIsSelectedOnlyWhenNoCategoryIsSelected() {
    setFilters()
    allChip().assertIsSelected()

    filter = ListingFilter(categories = setOf(sports))
    allChip().assertIsNotSelected()
  }

  @Test
  fun exactlyTheChipsOfTheSelectedCategoriesAreSelected() {
    setFilters(ListingFilter(categories = setOf(sports)))
    chip(electronics).assertIsNotSelected()
    chip(sports).assertIsSelected()

    filter = ListingFilter(categories = setOf(electronics, sports))
    chip(electronics).assertIsSelected()
    chip(sports).assertIsSelected()
  }

  @Test
  fun clickingCategoryChipsReportsEachCategoryInOrder() {
    // Sports is already selected: clicking it is still reported, the caller deselects it.
    setFilters(ListingFilter(categories = setOf(sports)))

    chip(sports).performClick()
    chip(electronics).performClick()

    assertEquals(listOf(sports, electronics), clickedCategories)
    assertEquals(0, allClicks)
  }

  @Test
  fun clickingAllChipCallsOnlyOnAllClick() {
    setFilters(ListingFilter(categories = setOf(sports)))

    allChip().performClick()

    assertEquals(1, allClicks)
    assertEquals(emptyList<ListingCategory>(), clickedCategories)
  }

  // --- Distance chips ---

  private fun locatingLine() = composeTestRule.onNodeWithTag(C.Tag.browse_distance_locating)

  private fun unavailableLine() = composeTestRule.onNodeWithTag(C.Tag.browse_distance_unavailable)

  @Test
  fun withoutAPositionTheDistanceChipsAreGreyedOutAndSayToTurnOnLocation() {
    setFilters(hasPosition = false)

    DistanceRadius.entries.forEach { distanceChip(it).assertIsDisplayed().assertIsNotEnabled() }
    distanceChip(DistanceRadius.ANY).assertIsSelected()
    unavailableLine()
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.browse_distance_unavailable))
    locatingLine().assertDoesNotExist()
  }

  @Test
  fun whileThePositionIsReadTheGreyedOutChipsSaySo() {
    isLocating = true
    setFilters(hasPosition = false)

    DistanceRadius.entries.forEach { distanceChip(it).assertIsNotEnabled() }
    locatingLine()
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.browse_distance_locating))
    unavailableLine().assertDoesNotExist()
  }

  @Test
  fun greyedOutDistanceChipsIgnoreTaps() {
    setFilters(hasPosition = false)

    distanceChip(DistanceRadius.KM_1).performClick()

    assertEquals(emptyList<DistanceRadius>(), clickedRadii)
  }

  @Test
  fun onceThePositionIsKnownTheChipsAreEnabledWithoutASentence() {
    isLocating = true
    setFilters(hasPosition = false)

    isLocating = false
    hasPosition = true

    DistanceRadius.entries.forEach { distanceChip(it).assertIsEnabled() }
    locatingLine().assertDoesNotExist()
    unavailableLine().assertDoesNotExist()
  }

  @Test
  fun distanceChipsShowTheirLabelsWithAnySelected() {
    setFilters(hasPosition = true)

    distanceChip(DistanceRadius.KM_1)
        .assertTextEquals(context.getString(R.string.browse_distance_km, 1))
        .assertIsNotSelected()
    distanceChip(DistanceRadius.KM_5)
        .assertTextEquals(context.getString(R.string.browse_distance_km, 5))
        .assertIsNotSelected()
    distanceChip(DistanceRadius.KM_10)
        .assertTextEquals(context.getString(R.string.browse_distance_km, 10))
        .assertIsNotSelected()
    distanceChip(DistanceRadius.ANY)
        .assertTextEquals(context.getString(R.string.browse_distance_any))
        .assertIsSelected()
  }

  @Test
  fun theSelectionFollowsTheRadius() {
    setFilters(hasPosition = true)

    radius = DistanceRadius.KM_5

    distanceChip(DistanceRadius.KM_5).assertIsSelected()
    distanceChip(DistanceRadius.ANY).assertIsNotSelected()
  }

  @Test
  fun clickingADistanceChipReportsItsRadius() {
    setFilters(hasPosition = true)

    distanceChip(DistanceRadius.KM_10).performClick()
    distanceChip(DistanceRadius.KM_1).performClick()

    assertEquals(listOf(DistanceRadius.KM_10, DistanceRadius.KM_1), clickedRadii)
  }

  // --- Dates chip ---

  private fun oct(day: Int) = LocalDate.of(2026, 10, day)

  private fun datesChip() = composeTestRule.onNodeWithTag(C.Tag.browse_dates_chip)

  private fun clearDatesButton() = composeTestRule.onNodeWithTag(C.Tag.browse_clear_dates)

  @Test
  fun datesChipShowsDatesWithoutACrossBeforeAnyDayIsChosen() {
    setFilters()

    val label =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.browse_dates)
    datesChip().assertTextEquals(label).assertIsNotSelected()
    clearDatesButton().assertDoesNotExist()
  }

  @Test
  fun datesChipShowsTheChosenDaysSelectedWithACross() {
    setFilters()

    dates = BrowseDates(oct(15), oct(17), today)

    datesChip().assertTextEquals("15 – 17 Oct").assertIsSelected()
    clearDatesButton().assertIsDisplayed()
  }

  @Test
  fun datesChipShowsASingleDayOnceAndTheYearOnlyWhenItIsNotThisYears() {
    setFilters()

    dates = BrowseDates(oct(15), oct(15), today)
    datesChip().assertTextEquals("15 Oct")

    dates = BrowseDates(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 6), today)
    datesChip().assertTextEquals("4 – 6 Jan 2027")

    dates = BrowseDates(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 4), today)
    datesChip().assertTextEquals("4 Jan 2027")
  }

  @Test
  fun clickingTheDatesChipCallsOnDatesClick() {
    setFilters()

    datesChip().performClick()

    assertEquals(1, datesClicks)
    assertEquals(0, clearDatesClicks)
  }

  @Test
  fun clickingTheCrossClearsTheDaysWithoutOpeningThePicker() {
    dates = BrowseDates(oct(15), oct(17), today)
    setFilters()

    clearDatesButton().performClick()

    assertEquals(1, clearDatesClicks)
    assertEquals(0, datesClicks)
  }

  @Test
  fun aTapNextToTheCrossIconStillClearsTheDays() {
    dates = BrowseDates(oct(15), oct(17), today)
    setFilters()

    // The icon is 18 dp; the cross takes taps in a square as tall as the chip around it.
    clearDatesButton()
        .assertWidthIsAtLeast(FilterChipDefaults.Height)
        .assertHeightIsAtLeast(FilterChipDefaults.Height)
        .performTouchInput { click(centerRight) }

    assertEquals(1, clearDatesClicks)
    assertEquals(0, datesClicks)
  }

  // --- Hiding the filters ---

  private fun filtersButton() = composeTestRule.onNodeWithTag(C.Tag.browse_filters_button)

  private fun badge() = composeTestRule.onNodeWithTag(C.Tag.browse_filters_badge)

  @Test
  fun tappingTheFiltersButtonReportsEachTap() {
    setFilters()

    filtersButton().assertIsDisplayed().performClick()
    filtersButton().performClick()

    assertEquals(2, toggleClicks)
  }

  @Test
  fun hiddenFiltersLeaveOnlyTheSearchBarAndTheButton() {
    filtersShown = false
    setFilters(hasPosition = true)

    composeTestRule.onNodeWithTag(C.Tag.browse_search_bar).assertIsDisplayed()
    filtersButton()
        .assertIsDisplayed()
        .assertContentDescriptionEquals(context.getString(R.string.browse_filters_show))
    listOf(
            C.Tag.browse_filters_panel,
            C.Tag.browse_category_chips,
            C.Tag.browse_dates_chip,
            C.Tag.browse_distance_chips,
        )
        .forEach { composeTestRule.onNodeWithTag(it).assertDoesNotExist() }
  }

  @Test
  fun showingTheFiltersAgainShowsThemWithTheirChoices() {
    filtersShown = false
    setFilters(ListingFilter(categories = setOf(sports)), hasPosition = true)
    radius = DistanceRadius.KM_5

    filtersShown = true

    composeTestRule.onNodeWithTag(C.Tag.browse_filters_panel).assertIsDisplayed()
    filtersButton().assertContentDescriptionEquals(context.getString(R.string.browse_filters_hide))
    chip(sports).assertIsSelected()
    distanceChip(DistanceRadius.KM_5).assertIsSelected()
  }

  @Test
  fun whileHiddenTheBadgeCountsTheKindsOfFilterOn() {
    filtersShown = false
    activeFilterCount = 2
    setFilters()

    badge().assertTextEquals("2")
    filtersButton()
        .assertContentDescriptionEquals(
            context.resources.getQuantityString(R.plurals.browse_filters_show_active, 2, 2)
        )

    activeFilterCount = 1
    badge().assertTextEquals("1")
  }

  @Test
  fun noBadgeShowsWithoutAFilterOnOrWhileTheFiltersShow() {
    filtersShown = false
    setFilters()
    badge().assertDoesNotExist()

    activeFilterCount = 2
    filtersShown = true
    badge().assertDoesNotExist()
  }
}
