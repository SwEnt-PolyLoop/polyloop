// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The split editor shared by Dispute and Admin review, on its own. */
class SplitPercentFieldsTest {

  @get:Rule val composeTestRule = createComposeRule()

  /** The lender's share, held here as a screen's ViewModel does; null while no split is set. */
  private var lenderPercent by mutableStateOf<Int?>(null)

  private val state = SplitFieldsState()

  private fun setFields(start: Int?) {
    lenderPercent = start
    composeTestRule.setContent {
      PolyLoopTheme {
        SplitPercentFields(
            lenderPercent = lenderPercent,
            onLenderPercent = { lenderPercent = it },
            state = state,
        )
      }
    }
  }

  private val lenderField
    get() = composeTestRule.onNodeWithTag(C.Tag.dispute_split_lender_field)

  private val borrowerField
    get() = composeTestRule.onNodeWithTag(C.Tag.dispute_split_borrower_field)

  private fun assertFields(lender: String, borrower: String) {
    lenderField.assertTextEquals(lender)
    borrowerField.assertTextEquals(borrower)
  }

  @Test
  fun withoutASplitBothFieldsAreEmptyAndNothingIsSet() {
    setFields(start = null)

    assertFields(lender = "", borrower = "")
    assertNull(lenderPercent)
    assertFalse(state.hasEmptiedField)
  }

  @Test
  fun typingTheLendersShareMovesTheBorrowers() {
    setFields(start = null)

    lenderField.performTextReplacement("70")

    assertFields(lender = "70", borrower = "30")
    assertEquals(70, lenderPercent)
  }

  @Test
  fun typingTheBorrowersShareMovesTheLenders() {
    setFields(start = 70)

    borrowerField.performTextReplacement("45")

    assertFields(lender = "55", borrower = "45")
    assertEquals(55, lenderPercent)
  }

  @Test
  fun anEmptiedLenderFieldStaysEmptyAndKeepsTheSplitUntilANumberIsTyped() {
    setFields(start = 70)

    lenderField.performTextClearance()

    assertFields(lender = "", borrower = "30")
    assertEquals(70, lenderPercent)
    assertTrue(state.hasEmptiedField)

    lenderField.performTextInput("5")

    assertFields(lender = "5", borrower = "95")
    assertEquals(5, lenderPercent)
    assertFalse(state.hasEmptiedField)
  }

  @Test
  fun anEmptiedBorrowerFieldStaysEmptyAndKeepsTheSplitUntilANumberIsTyped() {
    setFields(start = 70)

    borrowerField.performTextClearance()

    assertFields(lender = "70", borrower = "")
    assertEquals(70, lenderPercent)
    assertTrue(state.hasEmptiedField)

    borrowerField.performTextInput("5")

    assertFields(lender = "95", borrower = "5")
    assertEquals(95, lenderPercent)
    assertFalse(state.hasEmptiedField)
  }

  @Test
  fun leavingAnEmptiedFieldShowsTheSplitAgain() {
    setFields(start = 70)
    lenderField.performClick()
    lenderField.performTextClearance()

    borrowerField.performClick()

    assertFields(lender = "70", borrower = "30")
    assertFalse(state.hasEmptiedField)
  }

  @Test
  fun anInvalidPercentageIsNotTyped() {
    setFields(start = 70)

    lenderField.performTextReplacement("101")
    borrowerField.performTextReplacement("2.5")

    assertFields(lender = "70", borrower = "30")
    assertEquals(70, lenderPercent)
  }

  @Test
  fun tappingTheBarSetsTheSplitAndFillsAnEmptiedField() {
    setFields(start = 70)
    lenderField.performTextClearance()

    composeTestRule.onNodeWithTag(C.Tag.dispute_split_slider).performTouchInput { click(center) }

    assertFields(lender = "50", borrower = "50")
    assertEquals(50, lenderPercent)
    assertFalse(state.hasEmptiedField)
  }

  @Test
  fun anEmptiedFieldIsForgottenForAnotherDispute() {
    var rentalId by mutableStateOf("tent")
    lateinit var remembered: SplitFieldsState
    lenderPercent = 70
    composeTestRule.setContent {
      PolyLoopTheme {
        remembered = rememberSplitFieldsState(rentalId)
        SplitPercentFields(
            lenderPercent = lenderPercent,
            onLenderPercent = { lenderPercent = it },
            state = remembered,
        )
      }
    }
    borrowerField.performTextClearance()
    assertFields(lender = "70", borrower = "")

    composeTestRule.runOnIdle { rentalId = "pump" }

    assertFields(lender = "70", borrower = "30")
    assertFalse(remembered.hasEmptiedField)
  }
}
