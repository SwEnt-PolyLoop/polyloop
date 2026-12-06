// Made with Claude.

package com.swent.polyloop.ui.chatlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.chat.Conversation
import com.swent.polyloop.model.chat.FakeChatRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.myrentals.labelRes
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatListScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  // The expected times are built with formatMessageTime too, so the tests pass in any time zone.
  private val now = Instant.parse("2026-10-13T12:00:00Z")
  private val today = now.atZone(ZoneId.systemDefault()).toLocalDate()

  private val tent =
      ChatListRow("tent", "Ana", "Camping tent", "See you at 5?", now, RentalStatus.ACCEPTED)
  private val drill =
      ChatListRow(
          "drill",
          "",
          "Electric drill",
          "",
          now.minusSeconds(3 * 86_400),
          RentalStatus.REQUESTED,
      )

  private var clicked: String? = null
  private var retries = 0

  private fun setContent(uiState: ChatListUiState) {
    composeTestRule.setContent {
      PolyLoopTheme {
        ChatListContent(
            uiState = uiState,
            onConversationClick = { clicked = it },
            onRetry = { retries++ },
            today = today,
        )
      }
    }
  }

  // For a test that changes the state after setContent; the screen follows it.
  private fun setContent(state: () -> ChatListUiState) {
    composeTestRule.setContent {
      PolyLoopTheme {
        ChatListContent(
            uiState = state(),
            onConversationClick = { clicked = it },
            onRetry = { retries++ },
            today = today,
        )
      }
    }
  }

  private fun rowNode(rentalId: String, tag: String) =
      composeTestRule.onNode(
          hasTestTag(tag) and hasAnyAncestor(hasTestTag(C.Tag.chat_list_row_ + rentalId)),
          useUnmergedTree = true,
      )

  @Test
  fun loadingShowsOnlyTheSpinner() {
    setContent(ChatListUiState(isLoading = true))

    composeTestRule.onNodeWithTag(C.Tag.chat_list_title).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.chat_list_loading).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.chat_list_list).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.chat_list_empty).assertDoesNotExist()
  }

  @Test
  fun errorShowsItsMessageAndRetryCallsBack() {
    setContent(ChatListUiState(isLoading = false, errorMsg = "offline"))

    composeTestRule.onNodeWithTag(C.Tag.chat_list_error).assertTextEquals("offline")
    composeTestRule.onNodeWithTag(C.Tag.chat_list_retry_button).performClick()
    assertEquals(1, retries)
  }

  @Test
  fun blankErrorShowsTheGenericText() {
    setContent(ChatListUiState(isLoading = false, errorMsg = ""))

    composeTestRule
        .onNodeWithTag(C.Tag.chat_list_error)
        .assertTextEquals(context.getString(R.string.chat_list_error_fallback))
  }

  @Test
  fun noConversationsShowsTheEmptyState() {
    setContent(ChatListUiState(isLoading = false))

    composeTestRule
        .onNodeWithTag(C.Tag.chat_list_empty)
        .assertTextEquals(context.getString(R.string.chat_list_empty))
    composeTestRule.onNodeWithTag(C.Tag.chat_list_list).assertDoesNotExist()
  }

  @Test
  fun offlineBannerShowsOnlyWhileOffline() {
    val loaded = ChatListUiState(rows = listOf(tent, drill), isLoading = false)
    var uiState by mutableStateOf(loaded.copy(isOffline = true))
    setContent { uiState }

    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertIsDisplayed()
    val banner = composeTestRule.onNodeWithTag(C.Tag.offline_banner).getBoundsInRoot()
    val under = composeTestRule.onNodeWithTag(C.Tag.chat_list_title).getBoundsInRoot()
    assertTrue(banner.bottom <= under.top)
    composeTestRule.onNodeWithTag(C.Tag.chat_list_row_ + "tent").assertIsDisplayed()

    uiState = loaded

    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertDoesNotExist()
  }

  @Test
  fun rowShowsThePersonTheItemTheLastMessageAndTheTime() {
    setContent(ChatListUiState(rows = listOf(tent), isLoading = false))

    rowNode("tent", C.Tag.chat_list_row_avatar).assertIsDisplayed()
    rowNode("tent", C.Tag.chat_list_row_name).assertTextEquals("Ana")
    rowNode("tent", C.Tag.chat_list_row_item)
        .assertTextEquals(
            context.getString(
                R.string.chat_list_item_status,
                "Camping tent",
                context.getString(R.string.rental_status_accepted),
            )
        )
    rowNode("tent", C.Tag.chat_list_row_message).assertTextEquals("See you at 5?")
    rowNode("tent", C.Tag.chat_list_row_time).assertTextEquals(formatMessageTime(now, today))
  }

  @Test
  fun blankNameAndNoMessageShowPlaceholders() {
    setContent(ChatListUiState(rows = listOf(drill), isLoading = false))

    rowNode("drill", C.Tag.chat_list_row_name)
        .assertTextEquals(context.getString(R.string.chat_list_unknown_person))
    rowNode("drill", C.Tag.chat_list_row_message)
        .assertTextEquals(context.getString(R.string.chat_list_no_messages))
    rowNode("drill", C.Tag.chat_list_row_time)
        .assertTextEquals(formatMessageTime(drill.lastMessageAt, today))
  }

  @Test
  fun everyStatusIsShownWithItsLabel() {
    val rows =
        RentalStatus.entries.map { status -> tent.copy(rentalId = status.name, status = status) }
    setContent(ChatListUiState(rows = rows, isLoading = false))

    for (status in RentalStatus.entries) {
      composeTestRule.onNodeWithTag(C.Tag.chat_list_list).performScrollToKey(status.name)
      rowNode(status.name, C.Tag.chat_list_row_item)
          .assertTextEquals(
              context.getString(
                  R.string.chat_list_item_status,
                  "Camping tent",
                  context.getString(status.labelRes),
              )
          )
    }
  }

  @Test
  fun tappingARowOpensItsConversation() {
    setContent(ChatListUiState(rows = listOf(tent, drill), isLoading = false))

    composeTestRule.onNodeWithTag(C.Tag.chat_list_row_ + "drill").performClick()

    assertEquals("drill", clicked)
  }

  @Test
  fun screenShowsTheViewModelsConversations() {
    val chat = FakeChatRepository(currentUid = "me")
    chat.conversations =
        listOf(
            Conversation(
                "tent",
                "Camping tent",
                "ana",
                "Ana",
                "me",
                "Me",
                "Hi",
                now,
                RentalStatus.ACCEPTED,
                LocalDate.of(2026, 10, 20),
                LocalDate.of(2026, 10, 22),
            )
        )
    val auth =
        object : AuthRepository {
          override suspend fun signUp(name: String, email: String, password: String) =
              AuthResult.Success(Unit)

          override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> =
              AuthResult.Success(AuthUser("me", email, "Me"))

          override suspend fun resendVerificationEmail(email: String, password: String) =
              AuthResult.Success(Unit)

          override fun getCurrentUser() = AuthUser("me", "me@epfl.ch", "Me")

          override fun signOut() = Unit
        }

    val viewModel = ChatListViewModel(chat, auth, FakeConnectivityRepository())

    composeTestRule.setContent {
      PolyLoopTheme { ChatListScreen(viewModel, onConversationClick = { clicked = it }) }
    }

    rowNode("tent", C.Tag.chat_list_row_name).assertTextEquals("Ana")
    composeTestRule.onNodeWithTag(C.Tag.chat_list_row_ + "tent").performClick()
    assertEquals("tent", clicked)
  }

  @Test
  fun redDotShowsOnlyOnUnreadConversations() {
    val read = tent.copy(rentalId = "read")
    setContent(
        ChatListUiState(rows = listOf(tent.copy(isUnread = true), read, drill), isLoading = false)
    )

    rowNode("tent", C.Tag.chat_list_row_unread)
        .assertIsDisplayed()
        .assertContentDescriptionEquals(context.getString(R.string.chat_list_unread))
    rowNode("read", C.Tag.chat_list_row_unread).assertDoesNotExist()
    rowNode("drill", C.Tag.chat_list_row_unread).assertDoesNotExist()
    // The message is still shown next to the dot.
    rowNode("tent", C.Tag.chat_list_row_message).assertTextEquals("See you at 5?")
  }
}
