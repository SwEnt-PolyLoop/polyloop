// Made with Claude.

package com.swent.polyloop.ui.authentication

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** AuthScreen at the largest system font size: every text must show whole, none cut. */
@RunWith(AndroidJUnit4::class)
class AuthScreenLargeFontTest {
  @get:Rule val composeTestRule = createComposeRule()

  // Owns the ViewModel so tearDown can clear it.
  private val viewModelStore = ViewModelStore()

  @Before
  fun setUp() {
    val viewModel =
        ViewModelProvider(
            viewModelStore,
            AuthViewModel.Factory(FakeAuthRepository(), FakeProfileRepository()),
        )[AuthViewModel::class.java]
    composeTestRule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(
          LocalDensity provides Density(density.density, fontScale = LARGEST_FONT_SCALE)
      ) {
        PolyLoopTheme { AuthScreen(viewModel = viewModel) }
      }
    }
  }

  @After
  fun tearDown() {
    viewModelStore.clear()
  }

  @Test
  fun logInFormShowsEveryTextWhole() {
    assertNoTextIsCut()
  }

  @Test
  fun signUpFormShowsEveryTextWhole() {
    composeTestRule.onNodeWithTag(C.Tag.auth_signup_tab).performClick()

    assertNoTextIsCut()
  }

  /** Checks that no text on screen is taller than the space its container gives it. */
  private fun assertNoTextIsCut() {
    val texts =
        composeTestRule
            .onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            )
            .fetchSemanticsNodes()
    assertTrue("No text found on the screen", texts.isNotEmpty())
    texts.forEach { node ->
      val layouts = mutableListOf<TextLayoutResult>()
      node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
      layouts.forEach { layout ->
        assertFalse(
            "\"${layout.layoutInput.text}\" is cut at font scale $LARGEST_FONT_SCALE",
            layout.didOverflowHeight,
        )
      }
    }
  }

  private companion object {
    /**
     * The largest font size Android offers in its settings. Here every text is scaled by the same
     * factor, while Android 14 and later scale large text less, so this test is stricter than a
     * real phone.
     */
    const val LARGEST_FONT_SCALE = 2f
  }
}
