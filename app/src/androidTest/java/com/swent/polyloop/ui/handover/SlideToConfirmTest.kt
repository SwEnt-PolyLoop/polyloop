// Made with Claude.

package com.swent.polyloop.ui.handover

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.resources.C
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The slide of an armed answer: only a knob dragged to the end, or a double tap, confirms. */
@RunWith(AndroidJUnit4::class)
class SlideToConfirmTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var confirmed = 0
  private var cancelled = 0

  @Before
  fun setUp() {
    composeTestRule.setContent {
      SlideToConfirm(
          detail = "Closes the rental, deposit is released",
          confirmLabel = "Confirm Item is fine",
          knobContentColor = Color.Black,
          onConfirm = { confirmed++ },
          onCancel = { cancelled++ },
      )
    }
  }

  private val track
    get() = composeTestRule.onNodeWithTag(C.Tag.handover_slide_track)

  private val knob
    get() = composeTestRule.onNodeWithTag(C.Tag.handover_slide_knob, useUnmergedTree = true)

  /** Drags the knob right by [fraction] of the whole slide, then releases it. */
  private fun slide(fraction: Float) {
    val width = composeTestRule.onNodeWithTag(C.Tag.handover_slide).fetchSemanticsNode().size.width
    knob.performTouchInput { swipeRight(startX = centerX, endX = centerX + width * fraction) }
  }

  @Test
  fun draggingTheKnobToTheEndConfirmsOnceAndPutsItBackAtTheStart() {
    val start = knob.getUnclippedBoundsInRoot().left

    slide(fraction = 1f)
    composeTestRule.runOnIdle { assertEquals(1, confirmed) }
    // Back at the start, in case the answer is armed again at once after failing to be sent.
    assertEquals(start, knob.getUnclippedBoundsInRoot().left)
  }

  @Test
  fun aKnobReleasedBeforeTheEndSlidesBackAndConfirmsNothing() {
    val start = knob.getUnclippedBoundsInRoot().left

    slide(fraction = 0.4f)
    composeTestRule.waitForIdle()
    assertEquals(start, knob.getUnclippedBoundsInRoot().left)
    assertEquals(0, confirmed)
  }

  @Test
  fun aTapOnTheTrackConfirmsNothing() {
    track.performClick()

    composeTestRule.runOnIdle { assertEquals(0, confirmed) }
  }

  @Test
  fun aScreenReadersDoubleTapConfirmsUnderItsLabel() {
    val action = track.fetchSemanticsNode().config[SemanticsActions.OnClick]
    assertEquals("Confirm Item is fine", action.label)

    track.performSemanticsAction(SemanticsActions.OnClick)
    composeTestRule.runOnIdle { assertEquals(1, confirmed) }
  }

  @Test
  fun theCancelButtonCancelsWithoutConfirming() {
    composeTestRule.onNodeWithTag(C.Tag.handover_slide_cancel).performClick()

    composeTestRule.runOnIdle {
      assertEquals(1, cancelled)
      assertEquals(0, confirmed)
    }
  }
}
