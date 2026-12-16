// Made with Claude.

package com.swent.polyloop.ui.components

import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.test.espresso.Espresso
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tap
import androidx.test.espresso.matcher.ViewMatchers
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AddressFieldTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val rolex = AddressSuggestion("Rolex Learning Center", "Ecublens, Switzerland")
  private val bonjour = AddressSuggestion("Chemin Bonjour 1", "Lausanne, Switzerland")

  private var suggestions by mutableStateOf(emptyList<AddressSuggestion>())
  private var value by mutableStateOf("")
  private var enabled by mutableStateOf(true)
  private var picked: AddressSuggestion? = null
  private var dismissals = 0

  /**
   * Shows the field, focused, then its suggestions as a lookup would. Unless [focused]: then the
   * suggestions are there before the field, as after a rotation.
   */
  private fun setContent(focused: Boolean = true) {
    if (!focused) suggestions = listOf(rolex, bonjour)
    composeTestRule.setContent {
      PolyLoopTheme {
        Column {
          AddressField(
              kind = AddressKind.PICKUP,
              value = value,
              onValueChange = { value = it },
              suggestions = AddressSuggestions(pickup = suggestions),
              actions =
                  AddressActions(
                      onSuggestionPicked = { _, suggestion ->
                        picked = suggestion
                        value = suggestion.fullText
                        suggestions = emptyList()
                      },
                      onDismissSuggestions = {
                        dismissals++
                        suggestions = emptyList()
                      },
                  ),
              tag = FIELD,
              label = "Pickup address",
              placeholder = "Street, number, town",
              enabled = enabled,
          )
          TextField(value = "", onValueChange = {}, modifier = Modifier.testTag(OTHER_FIELD))
        }
      }
    }
    if (!focused) return
    composeTestRule.onNodeWithTag(FIELD).requestFocus()
    composeTestRule.waitForIdle()
    // The first composition, still unfocused, closes any list; only later dismissals count.
    dismissals = 0
    suggestions = listOf(rolex, bonjour)
  }

  @Test
  fun suggestionsShowWithTheirTwoLines() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 1).assertIsDisplayed()
    composeTestRule.onNodeWithText("Rolex Learning Center").assertIsDisplayed()
    composeTestRule.onNodeWithText("Ecublens, Switzerland").assertIsDisplayed()
    composeTestRule.onNodeWithText("Chemin Bonjour 1").assertIsDisplayed()
    composeTestRule.onNodeWithText("Lausanne, Switzerland").assertIsDisplayed()
  }

  @Test
  fun theListEndsWithTheGoogleMapsAttribution() {
    setContent()

    composeTestRule
        .onNodeWithTag(C.Tag.address_suggestions_attribution)
        .assertIsDisplayed()
        .assertTextEquals("Google Maps")
  }

  @Test
  fun tappingASuggestionPicksIt() {
    setContent()

    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 1).performClick()

    assertEquals(bonjour, picked)
  }

  @Test
  fun losingTheFocusDismissesTheList() {
    // Focus moves without a tap, which the list would take as a tap outside it.
    setContent()

    composeTestRule.onNodeWithTag(OTHER_FIELD).requestFocus()

    composeTestRule.waitForIdle()
    assertEquals(1, dismissals)
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).assertDoesNotExist()
  }

  @Test
  fun tappingOutsideTheListDismissesIt() {
    // E.g. the drawer's menu button, which takes no focus: the list stayed over the drawer.
    setContent()

    // The keyboard covers the bottom of the screen and would take the tap.
    Espresso.closeSoftKeyboard()
    Espresso.onView(ViewMatchers.isRoot()).perform(tapNearTheBottom())

    composeTestRule.waitForIdle()
    assertEquals(1, dismissals)
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).assertDoesNotExist()
  }

  @Test
  fun closingTheKeyboardKeepsTheList() {
    setContent()

    Espresso.closeSoftKeyboard()

    composeTestRule.waitForIdle()
    assertEquals(0, dismissals)
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).assertExists()
  }

  @Test
  fun unfocusedFieldDismissesTheListItIsGivenInsteadOfShowingIt() {
    setContent(focused = false)

    composeTestRule.waitForIdle()
    assertEquals(1, dismissals)
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).assertDoesNotExist()
  }

  @Test
  fun leavingTheFieldBeforeAnyListShowsStillDismissesIt() {
    // A lookup may still be waiting: the dismissal cancels it.
    setContent()
    suggestions = emptyList()

    composeTestRule.onNodeWithTag(OTHER_FIELD).requestFocus()

    composeTestRule.waitForIdle()
    assertEquals(1, dismissals)
  }

  @Test
  fun typingAfterAPickGoesOnAtTheEndOfThePickedAddress() {
    setContent()
    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).performClick()

    composeTestRule.onNodeWithTag(FIELD).performTextInput(" 2")

    assertEquals("Rolex Learning Center, Ecublens, Switzerland 2", value)
  }

  @Test
  fun lockingTheFieldHidesTheList() {
    setContent()

    enabled = false

    composeTestRule.onNodeWithTag(C.Tag.address_suggestion_ + 0).assertDoesNotExist()
  }

  /**
   * A real tap, sent through the system like a finger, below the field and its list: a Compose test
   * click stays in the form's window, so the list's own window never sees it.
   */
  private fun tapNearTheBottom() =
      GeneralClickAction(
          Tap.SINGLE,
          { view ->
            val origin = IntArray(2).also { view.getLocationOnScreen(it) }
            floatArrayOf(origin[0] + view.width / 2f, origin[1] + view.height * 0.9f)
          },
          Press.FINGER,
          InputDevice.SOURCE_TOUCHSCREEN,
          MotionEvent.BUTTON_PRIMARY,
      )

  private companion object {
    const val FIELD = "address_field"
    const val OTHER_FIELD = "other_field"
  }
}
