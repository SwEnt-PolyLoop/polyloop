// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.dispute.LlmProposal
import com.swent.polyloop.model.dispute.LlmProposalStatus
import com.swent.polyloop.model.handover.FakeHandoverRepository
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DisputeLlmCardsTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val reasoning = "The return photos show a new crack in the hose."
  private val ready =
      LlmProposalRow(
          status = LlmProposalStatus.READY,
          attempt = 1,
          lenderPercent = 55,
          reasoning = reasoning,
      )

  // I borrow the lender's bike pump with a 60 PP deposit; the LLM proposes 55/45.
  private val atLlm =
      DisputeUiState(
          itemTitle = "Bike pump",
          otherPersonName = "Lender",
          deposit = 60,
          stage = DisputeStage.LLM_PROPOSAL,
          llmProposal = ready,
          isLoading = false,
      )

  /** Every callback called, by name. */
  private val calls = mutableListOf<String>()

  private fun setContent(uiState: DisputeUiState) {
    composeTestRule.setContent {
      PolyLoopTheme {
        DisputeContent(
            uiState = uiState,
            actions =
                DisputeActions(
                    onAcceptLlm = { calls += "acceptLlm" },
                    onAskReject = { calls += "askReject" },
                    onDismissReject = { calls += "dismissReject" },
                    onReject = { calls += "reject" },
                    onRetryLlm = { calls += "retryLlm" },
                ),
            today = LocalDate.of(2026, 10, 31),
        )
      }
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

  private fun textIn(tag: String, text: String, substring: Boolean = false) =
      composeTestRule.onNode(hasText(text, substring) and hasAnyAncestor(hasTestTag(tag)))

  // ---------- ready ----------

  @Test
  fun unknownDepositShowsADashForWhatEachPartyGets() {
    setContent(atLlm.copy(deposit = null))

    textIn(C.Tag.dispute_llm_shares, string(R.string.dispute_llm_lender_share, 55))
        .assertIsDisplayed()
    node(C.Tag.dispute_llm_lender_gets).assertTextEquals(string(R.string.dispute_amount_unknown))
    node(C.Tag.dispute_llm_borrower_gets).assertTextEquals(string(R.string.dispute_amount_unknown))
    node(C.Tag.dispute_llm_lender_gets)
        .assert(hasContentDescription(string(R.string.dispute_amount_unknown_description)))
    node(C.Tag.dispute_llm_borrower_gets)
        .assert(hasContentDescription(string(R.string.dispute_amount_unknown_description)))
  }

  @Test
  fun aReadyProposalShowsTheSplitWhatEachPartyGetsTheReasoningAndTheAiNote() {
    setContent(atLlm)

    node(C.Tag.dispute_llm_title).assertTextEquals(string(R.string.dispute_llm_title))
    textIn(C.Tag.dispute_llm_shares, string(R.string.dispute_llm_lender_share, 55))
        .assertIsDisplayed()
    textIn(C.Tag.dispute_llm_shares, string(R.string.dispute_llm_borrower_share, 45))
        .assertIsDisplayed()
    // 45% of 60 PP is 27 PP for the borrower; the lender gets the rest.
    node(C.Tag.dispute_llm_lender_gets).assertTextEquals(string(R.string.dispute_amount, 33))
    node(C.Tag.dispute_llm_borrower_gets).assertTextEquals(string(R.string.dispute_amount, 27))
    node(C.Tag.dispute_llm_reasoning).assertTextEquals(reasoning)
    node(C.Tag.dispute_llm_ai_note).assertTextEquals(string(R.string.dispute_llm_ai_note))
    node(C.Tag.dispute_llm_footnote).assertTextEquals(string(R.string.dispute_llm_footnote))
    node(C.Tag.dispute_admin_card).assertDoesNotExist()
    node(C.Tag.dispute_evidence_card).assertDoesNotExist()
  }

  @Test
  fun theAnswersCardShowsWhoAcceptedTheOtherPersonFirst() {
    setContent(atLlm.copy(llmProposal = ready.copy(acceptedByOther = true)))

    textIn(C.Tag.dispute_llm_answer_other, "Lender").assertIsDisplayed()
    textIn(C.Tag.dispute_llm_answer_other, string(R.string.dispute_llm_accepted))
        .assertIsDisplayed()
    textIn(C.Tag.dispute_llm_answer_me, string(R.string.dispute_history_you)).assertIsDisplayed()
    textIn(C.Tag.dispute_llm_answer_me, string(R.string.dispute_llm_waiting)).assertIsDisplayed()
    val otherTop = node(C.Tag.dispute_llm_answer_other).getUnclippedBoundsInRoot().top
    val meTop = node(C.Tag.dispute_llm_answer_me).getUnclippedBoundsInRoot().top
    assertTrue("the other person comes before the user", otherTop < meTop)
  }

  @Test
  fun aReadyProposalWithoutASplitShowsAsFailedWithOnlyReject() {
    setContent(atLlm.copy(llmProposal = ready.copy(lenderPercent = null)))

    node(C.Tag.dispute_llm_failed).assertIsDisplayed()
    textIn(C.Tag.dispute_llm_failed, string(R.string.dispute_llm_no_retry)).assertIsDisplayed()
    node(C.Tag.dispute_llm_shares).assertDoesNotExist()
    node(C.Tag.dispute_llm_answers).assertDoesNotExist()
    node(C.Tag.dispute_llm_accept).assertDoesNotExist()
    node(C.Tag.dispute_llm_retry).assertDoesNotExist()
    node(C.Tag.dispute_llm_reject).assertIsEnabled()
  }

  @Test
  fun rejectAndAcceptPassOnTheirTaps() {
    setContent(atLlm)

    node(C.Tag.dispute_llm_reject).assertTextEquals(string(R.string.dispute_llm_reject))
    node(C.Tag.dispute_llm_reject).performClick()
    node(C.Tag.dispute_llm_accept).performClick()

    assertEquals(listOf("askReject", "acceptLlm"), calls)
    node(C.Tag.dispute_llm_retry).assertDoesNotExist()
  }

  @Test
  fun onceIAcceptedTheCardSaysIWaitAndOnlyRejectIsLeft() {
    setContent(atLlm.copy(llmProposal = ready.copy(acceptedByMe = true)))

    node(C.Tag.dispute_llm_waiting_note)
        .assertTextEquals(string(R.string.dispute_llm_waiting_for_other, "Lender"))
    textIn(C.Tag.dispute_llm_answer_me, string(R.string.dispute_llm_accepted)).assertIsDisplayed()
    node(C.Tag.dispute_llm_accept).assertDoesNotExist()
    node(C.Tag.dispute_llm_reject).assertIsEnabled()
  }

  @Test
  fun aSettledProposalShowsTheAgreedSplitWithoutButtonsOrFootnote() {
    setContent(
        atLlm.copy(
            llmProposal = ready.copy(acceptedByMe = true, acceptedByOther = true),
            isSettled = true,
        )
    )

    node(C.Tag.dispute_llm_title).assertTextEquals(string(R.string.dispute_agreed))
    node(C.Tag.dispute_settled_pill).assertIsDisplayed()
    node(C.Tag.dispute_settled_footer).assertIsDisplayed()
    node(C.Tag.dispute_llm_waiting_note).assertDoesNotExist()
    node(C.Tag.dispute_llm_footnote).assertDoesNotExist()
    node(C.Tag.dispute_llm_reject).assertDoesNotExist()
    node(C.Tag.dispute_llm_accept).assertDoesNotExist()
  }

  // ---------- pending and failed ----------

  @Test
  fun whileTheLlmWorksOnlyTheSpinnerShows() {
    setContent(atLlm.copy(llmProposal = LlmProposalRow(LlmProposalStatus.PENDING, attempt = 1)))

    textIn(C.Tag.dispute_llm_pending, string(R.string.dispute_llm_pending)).assertIsDisplayed()
    node(C.Tag.dispute_llm_shares).assertDoesNotExist()
    node(C.Tag.dispute_llm_answers).assertDoesNotExist()
    node(C.Tag.dispute_llm_reject).assertDoesNotExist()
    node(C.Tag.dispute_llm_accept).assertDoesNotExist()
  }

  @Test
  fun aFailedProposalWithAttemptsLeftOffersTryAgainAndReject() {
    setContent(
        atLlm.copy(
            llmProposal = LlmProposalRow(LlmProposalStatus.FAILED, attempt = 1, canRetry = true)
        )
    )

    textIn(C.Tag.dispute_llm_failed, string(R.string.dispute_llm_failed)).assertIsDisplayed()
    textIn(C.Tag.dispute_llm_failed, string(R.string.dispute_llm_no_retry)).assertDoesNotExist()
    node(C.Tag.dispute_llm_answers).assertDoesNotExist()
    node(C.Tag.dispute_llm_accept).assertDoesNotExist()
    node(C.Tag.dispute_llm_retry)
        .assertTextEquals(string(R.string.dispute_llm_try_again))
        .performClick()
    node(C.Tag.dispute_llm_reject).performClick()
    assertEquals(listOf("retryLlm", "askReject"), calls)
  }

  @Test
  fun aFailedProposalThatCannotBeAskedAgainOffersOnlyReject() {
    // No attempt left, or a malformed proposal: both read as failed without a retry.
    setContent(atLlm.copy(llmProposal = LlmProposalRow(LlmProposalStatus.FAILED, attempt = 3)))

    textIn(C.Tag.dispute_llm_failed, string(R.string.dispute_llm_no_retry)).assertIsDisplayed()
    node(C.Tag.dispute_llm_retry).assertDoesNotExist()
    node(C.Tag.dispute_llm_reject).assertIsEnabled()
  }

  // ---------- reject confirmation, errors and offline ----------

  @Test
  fun theRejectConfirmationNamesTheAdminAndRejectsOrDismisses() {
    setContent(atLlm.copy(isConfirmingReject = true))

    textIn(C.Tag.dispute_reject_dialog, string(R.string.dispute_reject_title)).assertIsDisplayed()
    textIn(C.Tag.dispute_reject_dialog, string(R.string.dispute_reject_text)).assertIsDisplayed()
    node(C.Tag.dispute_reject_confirm).performClick()
    node(C.Tag.dispute_reject_dismiss).performClick()
    assertEquals(listOf("reject", "dismissReject"), calls)
  }

  @Test
  fun aProposalThatChangedIsToldAboveTheButtons() {
    setContent(atLlm.copy(actionError = DisputeActionError.LLM_PROPOSAL_CHANGED))

    node(C.Tag.dispute_llm_error).assertTextEquals(string(R.string.dispute_proposal_changed))
  }

  @Test
  fun aRejectRefusedWhileTheLlmWorksIsToldUnderTheCard() {
    // The other person asked again just before my reject: the bar is gone, the error is not.
    setContent(
        atLlm.copy(
            llmProposal = LlmProposalRow(LlmProposalStatus.PENDING, attempt = 2),
            actionError = DisputeActionError.LLM_PROPOSAL_CHANGED,
        )
    )

    node(C.Tag.dispute_llm_error).assertTextEquals(string(R.string.dispute_proposal_changed))
    composeTestRule.onAllNodesWithTag(C.Tag.dispute_llm_reject).assertCountEquals(0)
  }

  @Test
  fun aFailedRetryIsToldAboveTheButtons() {
    setContent(
        atLlm.copy(
            llmProposal = LlmProposalRow(LlmProposalStatus.FAILED, attempt = 1, canRetry = true),
            actionError = DisputeActionError.LLM_RETRY,
        )
    )

    node(C.Tag.dispute_llm_error).assertTextEquals(string(R.string.dispute_llm_retry_failed))
  }

  @Test
  fun offlineShowsTheBannerAndDisablesEveryAnswer() {
    setContent(atLlm.copy(isOnline = false))

    node(C.Tag.offline_banner).assertIsDisplayed()
    node(C.Tag.dispute_llm_accept).assertIsNotEnabled()
    node(C.Tag.dispute_llm_reject).assertIsNotEnabled()
  }

  @Test
  fun theEscalationConfirmationSaysThePhotosGoToGemini() {
    setContent(
        DisputeUiState(otherPersonName = "Lender", isLoading = false, isConfirmingEscalation = true)
    )

    textIn(C.Tag.dispute_escalate_dialog, "Google's Gemini", substring = true).assertIsDisplayed()
  }

  // ---------- whole paths ----------

  private val pump =
      Rental(
          id = "pump",
          listingId = "listing",
          listingTitle = "Bike pump",
          ownerId = "lender",
          ownerName = "Lender",
          borrowerId = "me",
          borrowerName = "Me",
          startDate = LocalDate.of(2026, 9, 20),
          endDate = LocalDate.of(2026, 9, 25),
          status = RentalStatus.DISPUTED,
          pricePerDay = 2,
          totalPrice = 12,
          deposit = 60,
          pickupArea = "Ecublens",
          dropOffArea = "Ecublens",
          createdAt = Instant.parse("2026-09-01T10:00:00Z"),
      )

  /** The user the disputes repository acts as: me, unless the lender's move is being played. */
  private var actingUid = "me"

  /** Shows the real screen for me, the borrower, on the LLM's 55/45 proposal. */
  private fun setScreen(): FakeDisputeRepository {
    val disputes =
        FakeDisputeRepository(
            listOf(
                Dispute(
                    rentalId = "pump",
                    stage = DisputeStage.LLM_PROPOSAL,
                    proposals = emptyList(),
                    escalatesAt = null,
                    escalatedBy = "me",
                    llmProposal =
                        LlmProposal(
                            LlmProposalStatus.READY,
                            attempt = 1,
                            lenderPercent = 55,
                            reasoning = reasoning,
                        ),
                )
            ),
            currentUid = { actingUid },
        )
    val viewModel =
        DisputeViewModel(
            "pump",
            disputes,
            FakeRentalRepository(listOf(pump)),
            FakeHandoverRepository(currentUid = "me"),
            FakeAuthRepository(signedInUser = AuthUser("me", "me@epfl.ch", "Me")),
            FakeConnectivityRepository(),
        )
    composeTestRule.setContent { PolyLoopTheme { DisputeScreen(viewModel) } }
    return disputes
  }

  @Test
  fun borrowerAcceptsThenTheLenderAcceptsAndTheDisputeSettles() {
    val disputes = setScreen()

    node(C.Tag.dispute_llm_accept).performClick()
    node(C.Tag.dispute_llm_waiting_note).assertIsDisplayed()

    actingUid = "lender"
    runBlocking { disputes.acceptLlmProposal("pump", 1) }
    actingUid = "me"

    node(C.Tag.dispute_settled_pill).assertIsDisplayed()
    node(C.Tag.dispute_llm_title).assertTextEquals(string(R.string.dispute_agreed))
    node(C.Tag.dispute_llm_reject).assertDoesNotExist()
  }

  @Test
  fun borrowerConfirmsARejectAndTheDisputeGoesToAdminReview() {
    setScreen()

    node(C.Tag.dispute_llm_reject).performClick()
    node(C.Tag.dispute_reject_confirm).performClick()

    node(C.Tag.dispute_reject_dialog).assertDoesNotExist()
    node(C.Tag.dispute_admin_card).assertIsDisplayed()
    node(C.Tag.dispute_admin_waiting_pill)
        .assertTextEquals(string(R.string.dispute_admin_waiting_pill))
    node(C.Tag.dispute_llm_card).assertDoesNotExist()
    node(C.Tag.dispute_llm_reject).assertDoesNotExist()
  }
}
