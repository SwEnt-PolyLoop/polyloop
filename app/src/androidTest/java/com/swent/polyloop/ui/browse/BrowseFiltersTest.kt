// Made with Claude
package com.swent.polyloop.ui.browse

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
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

  private val electronics = ListingCategory.ELECTRONICS
  private val sports = ListingCategory.SPORTS_OUTDOOR

  /** The filter drawn by [BrowseFilters]; tests change it to check that the screen follows. */
  private var filter by mutableStateOf(ListingFilter())
  private val queries = mutableListOf<String>()
  private val clickedCategories = mutableListOf<ListingCategory>()
  private var allClicks = 0

  /** The days drawn by [BrowseFilters], like [filter]. */
  private var dates by mutableStateOf<BrowseDates?>(null)
  private var datesClicks = 0
  private var clearDatesClicks = 0
  private val today = LocalDate.of(2026, 10, 13)

  private fun setFilters(initial: ListingFilter = ListingFilter()) {
    filter = initial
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
        )
      }
    }
  }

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
}
