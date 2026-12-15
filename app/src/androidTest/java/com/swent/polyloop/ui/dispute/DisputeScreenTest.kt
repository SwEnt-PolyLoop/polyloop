// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChildAt
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.dispute.PhotoRole
import com.swent.polyloop.model.dispute.Proposal
import com.swent.polyloop.model.handover.FakeHandoverRepository
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ConditionPhoto
import com.swent.polyloop.ui.components.formatDay
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DisputeScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val at = Instant.parse("2026-10-02T12:00:00Z")
  private val today = LocalDate.of(2026, 10, 31)
  private val theirs = ProposalRow(byMe = false, lenderPercent = 70, createdAt = at)
  private val mine =
      ProposalRow(byMe = true, lenderPercent = 40, createdAt = at.minusSeconds(86_400))

  // I borrow the lender's bike pump with a 60 PP deposit; the lender proposes 70/30 after my 40/60.
  private val open =
      DisputeUiState(
          itemTitle = "Bike pump",
          otherPersonName = "Lender",
          deposit = 60,
          history = listOf(theirs, mine),
          daysUntilEscalation = 28,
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
                    onStartEditing = { calls += "startEditing" },
                    onDraft = { calls += "draft $it" },
                    onCancelEditing = { calls += "cancel" },
                    onSendDraft = { calls += "send" },
                    onAccept = { calls += "accept" },
                    onAskEscalate = { calls += "askEscalate" },
                    onDismissEscalate = { calls += "dismissEscalate" },
                    onEscalate = { calls += "escalate" },
                    onRetry = { calls += "retry" },
                    onRetryEvidence = { calls += "retryEvidence" },
                ),
            today = today,
        )
      }
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

  /** The day the screen shows for [instant], whatever the phone's time zone. */
  private fun dayOf(instant: Instant) = instant.atZone(ZoneId.systemDefault()).toLocalDate()

  /** The number that screen readers name with the string [descriptionId]. */
  private fun share(descriptionId: Int) =
      composeTestRule.onNode(hasContentDescription(string(descriptionId)))

  private fun textIn(tag: String, text: String, substring: Boolean = false) =
      composeTestRule.onNode(hasText(text, substring) and hasAnyAncestor(hasTestTag(tag)))

  // ---------- proposal card ----------

  @Test
  fun theirProposalShowsTheSplitWhatIGetBackCounterAndAccept() {
    setContent(open)

    node(C.Tag.dispute_role_pill)
        .assertTextEquals(context.getString(R.string.dispute_role_borrower))
    node(C.Tag.dispute_item_deposit)
        .assertTextEquals(string(R.string.dispute_item_deposit, "Bike pump", 60))
    node(C.Tag.dispute_proposal_title)
        .assertTextEquals(string(R.string.dispute_they_propose, "Lender"))
    share(R.string.dispute_lender_share_description).assertTextEquals("70")
    share(R.string.dispute_borrower_share_description).assertTextEquals("30")
    textIn(C.Tag.dispute_get_back, string(R.string.dispute_amount, 18)).assertIsDisplayed()
    node(C.Tag.dispute_counter_button)
        .assertTextEquals(string(R.string.dispute_counter))
        .performClick()
    node(C.Tag.dispute_accept_button).performClick()
    assertEquals(listOf("startEditing", "accept"), calls)
  }

  @Test
  fun myProposalShowsUpdateAndWhoItWaitsForWithoutAccept() {
    setContent(open.copy(history = listOf(mine)))

    node(C.Tag.dispute_proposal_title).assertTextEquals(string(R.string.dispute_you_propose))
    node(C.Tag.dispute_counter_button).assertTextEquals(string(R.string.dispute_update))
    node(C.Tag.dispute_waiting).assertTextEquals(string(R.string.dispute_waiting, "Lender"))
    node(C.Tag.dispute_accept_button).assertDoesNotExist()
  }

  @Test
  fun noProposalOffersToProposeASplitWithoutHistory() {
    setContent(open.copy(history = emptyList()))

    node(C.Tag.dispute_proposal_title).assertTextEquals(string(R.string.dispute_no_proposal))
    node(C.Tag.dispute_counter_button).assertTextEquals(string(R.string.dispute_propose))
    node(C.Tag.dispute_history_card).assertDoesNotExist()
  }

  @Test
  fun settledDisputeShowsThePillTheAgreedSplitAndNoAction() {
    setContent(open.copy(isSettled = true))

    node(C.Tag.dispute_settled_pill).assertIsDisplayed()
    node(C.Tag.dispute_proposal_title).assertTextEquals(string(R.string.dispute_agreed))
    textIn(C.Tag.dispute_get_back, string(R.string.dispute_you_get_back)).assertIsDisplayed()
    node(C.Tag.dispute_counter_button).assertDoesNotExist()
    node(C.Tag.dispute_accept_button).assertDoesNotExist()
    node(C.Tag.dispute_escalate_button).assertDoesNotExist()
    node(C.Tag.dispute_settled_footer)
        .performScrollTo()
        .assertTextEquals(string(R.string.dispute_settled_footer))
  }

  @Test
  fun historyIsNewestFirstWithAuthorDayAndSplit() {
    setContent(open)

    // The day follows the phone's language: "2 Oct" in English, "2 oct." in French.
    val you = string(R.string.dispute_history_you)
    val rows = composeTestRule.onAllNodesWithTag(C.Tag.dispute_history_row)
    rows[0]
        .onChildAt(0)
        .assertTextEquals(string(R.string.dispute_history_author, "Lender", formatDay(dayOf(at))))
    rows[0].onChildAt(1).assertTextEquals(string(R.string.dispute_history_split, 70, 30))
    rows[1]
        .onChildAt(0)
        .assertTextEquals(
            string(R.string.dispute_history_author, you, formatDay(dayOf(mine.createdAt)))
        )
  }

  @Test
  fun historyShowsTheYearOfAnotherYear() {
    val lastYear = at.minus(Duration.ofDays(365))
    setContent(open.copy(history = listOf(theirs.copy(createdAt = lastYear))))

    composeTestRule
        .onAllNodesWithTag(C.Tag.dispute_history_row)[0]
        .onChildAt(0)
        .assertTextEquals(
            string(
                R.string.dispute_history_author,
                "Lender",
                formatDay(dayOf(lastYear), withYear = true),
            )
        )
  }

  // ---------- editing the split ----------

  @Test
  fun editorShowsTheDraftAndPassesOnTypingTappingSendAndCancel() {
    setContent(open.copy(draftLenderPercent = 25))

    node(C.Tag.dispute_proposal_title).assertTextEquals(string(R.string.dispute_your_proposal))
    node(C.Tag.dispute_split_lender_field)
        .assertTextEquals("25")
        .assert(hasContentDescription(context.getString(R.string.dispute_lender_share_description)))
    node(C.Tag.dispute_split_borrower_field)
        .assertTextEquals("75")
        .assert(
            hasContentDescription(context.getString(R.string.dispute_borrower_share_description))
        )
    textIn(C.Tag.dispute_get_back, string(R.string.dispute_amount, 45)).assertIsDisplayed()
    node(C.Tag.dispute_split_borrower_field).performTextClearance()
    node(C.Tag.dispute_split_borrower_field).performTextInput("40")
    node(C.Tag.dispute_split_slider).performTouchInput { click(center) }
    node(C.Tag.dispute_split_send).performClick()
    node(C.Tag.dispute_split_cancel).performClick()

    assertEquals(listOf("draft 60", "draft 50", "send", "cancel"), calls)
  }

  @Test
  fun emptiedFieldDisablesSendUntilTheUserLeavesIt() {
    setContent(open.copy(draftLenderPercent = 60))
    node(C.Tag.dispute_split_send).assertIsEnabled()

    node(C.Tag.dispute_split_lender_field).performClick()
    node(C.Tag.dispute_split_lender_field).performTextClearance()

    node(C.Tag.dispute_split_send).assertIsNotEnabled()
    node(C.Tag.dispute_split_lender_field).assertTextEquals("")

    // Tapping the other field takes the focus away: the emptied field shows the draft again.
    node(C.Tag.dispute_split_borrower_field).performClick()

    node(C.Tag.dispute_split_lender_field).assertTextEquals("60")
    node(C.Tag.dispute_split_send).assertIsEnabled()
  }

  // ---------- stages and escalation ----------

  @Test
  fun escalateNowShowsTheDaysLeftAndAsksToConfirm() {
    setContent(open)

    node(C.Tag.dispute_escalation)
        .performScrollTo()
        .assertTextEquals(
            context.resources.getQuantityString(R.plurals.dispute_auto_escalates, 28, 28)
        )
    node(C.Tag.dispute_escalate_button).performClick()
    assertEquals(listOf("askEscalate"), calls)
  }

  @Test
  fun noDaysLeftShowsThatItEscalatesToday() {
    setContent(open.copy(daysUntilEscalation = 0))

    node(C.Tag.dispute_escalation)
        .performScrollTo()
        .assertTextEquals(string(R.string.dispute_auto_escalates_today))
  }

  @Test
  fun noDeadlineHidesTheDaysLeftButKeepsEscalateNow() {
    setContent(open.copy(daysUntilEscalation = null))

    node(C.Tag.dispute_escalation).assertDoesNotExist()
    node(C.Tag.dispute_escalate_button).performScrollTo().assertIsEnabled()
  }

  @Test
  fun confirmationNamesTheLlmStageAndEscalatesOrDismisses() {
    setContent(open.copy(isConfirmingEscalation = true))

    textIn(C.Tag.dispute_escalate_dialog, context.getString(R.string.dispute_escalate_text))
        .assertIsDisplayed()
    node(C.Tag.dispute_escalate_confirm).performClick()
    node(C.Tag.dispute_escalate_dismiss).performClick()
    assertEquals(listOf("escalate", "dismissEscalate"), calls)
  }

  @Test
  fun stepperSelectsOnlyTheCurrentStage() {
    setContent(open.copy(stage = DisputeStage.LLM_PROPOSAL))

    node(C.Tag.dispute_step_ + DisputeStage.SETTLE.name).assertIsNotSelected()
    node(C.Tag.dispute_step_ + DisputeStage.LLM_PROPOSAL.name).assertIsSelected()
    node(C.Tag.dispute_step_ + DisputeStage.ADMIN_REVIEW.name).assertIsNotSelected()
  }

  @Test
  fun llmStageShowsTheLlmProposalWithoutCountdownOrEscalation() {
    setContent(open.copy(stage = DisputeStage.LLM_PROPOSAL))

    node(C.Tag.dispute_llm_card).assertIsDisplayed()
    node(C.Tag.dispute_admin_card).assertDoesNotExist()
    node(C.Tag.dispute_proposal_card).assertDoesNotExist()
    node(C.Tag.dispute_escalation).assertDoesNotExist()
    node(C.Tag.dispute_escalate_button).assertDoesNotExist()
  }

  @Test
  fun headerSaysWhenLateFeesWereDeductedFromTheDeposit() {
    setContent(open.copy(deposit = 26, afterLateFees = true))

    node(C.Tag.dispute_item_deposit)
        .assertTextEquals(string(R.string.dispute_item_deposit_after_late_fees, "Bike pump", 26))
  }

  @Test
  fun unknownDepositShowsADashInsteadOfPolyPoints() {
    setContent(open.copy(deposit = null))

    node(C.Tag.dispute_item_deposit)
        .assertTextEquals(string(R.string.dispute_item_deposit_unknown, "Bike pump"))
        .assert(
            hasContentDescription(
                string(R.string.dispute_item_deposit_unknown_description, "Bike pump")
            )
        )
    textIn(C.Tag.dispute_get_back, string(R.string.dispute_amount_unknown))
        .assertIsDisplayed()
        .assert(hasContentDescription(string(R.string.dispute_amount_unknown_description)))
  }

  @Test
  fun unknownDepositShowsADashInTheSplitEditor() {
    setContent(open.copy(deposit = null, draftLenderPercent = 60))

    textIn(C.Tag.dispute_get_back, string(R.string.dispute_amount_unknown))
        .assertIsDisplayed()
        .assert(hasContentDescription(string(R.string.dispute_amount_unknown_description)))
  }

  @Test
  fun adminReviewWaitingShowsFinalityNoticeAndPillWithoutCountdownOrEscalation() {
    setContent(open.copy(stage = DisputeStage.ADMIN_REVIEW))

    node(C.Tag.dispute_step_ + DisputeStage.ADMIN_REVIEW.name).assertIsSelected()
    node(C.Tag.dispute_admin_card).assertIsDisplayed()
    node(C.Tag.dispute_admin_title).assertTextEquals(string(R.string.dispute_step_admin_review))
    node(C.Tag.dispute_admin_waiting_pill)
        .assertTextEquals(string(R.string.dispute_admin_waiting_pill))
    node(C.Tag.dispute_admin_waiting_body)
        .assertTextEquals(string(R.string.dispute_admin_waiting_body))
    node(C.Tag.dispute_admin_shares).assertDoesNotExist()
    node(C.Tag.dispute_settled_pill).assertDoesNotExist()
    node(C.Tag.dispute_settled_footer).assertDoesNotExist()
    node(C.Tag.dispute_proposal_card).assertDoesNotExist()
    node(C.Tag.dispute_escalation).assertDoesNotExist()
    node(C.Tag.dispute_escalate_button).assertDoesNotExist()
  }

  @Test
  fun adminReviewDecidedShowsSplitSharesAndSettledFooter() {
    setContent(
        open.copy(
            stage = DisputeStage.ADMIN_REVIEW,
            isSettled = true,
            adminDecisionLenderPercent = 55,
        )
    )

    node(C.Tag.dispute_settled_pill).assertIsDisplayed()
    node(C.Tag.dispute_admin_title).assertTextEquals(string(R.string.dispute_admin_decision_title))
    textIn(C.Tag.dispute_admin_shares, string(R.string.dispute_llm_lender_share, 55))
        .assertIsDisplayed()
    textIn(C.Tag.dispute_admin_shares, string(R.string.dispute_llm_borrower_share, 45))
        .assertIsDisplayed()
    node(C.Tag.dispute_admin_lender_gets).assertTextEquals(string(R.string.dispute_amount, 33))
    node(C.Tag.dispute_admin_borrower_gets).assertTextEquals(string(R.string.dispute_amount, 27))
    node(C.Tag.dispute_admin_waiting_pill).assertDoesNotExist()
    node(C.Tag.dispute_admin_waiting_body).assertDoesNotExist()
    node(C.Tag.dispute_settled_footer)
        .performScrollTo()
        .assertTextEquals(string(R.string.dispute_settled_footer_admin))
  }

  @Test
  fun adminReviewDecidedWithUnknownDepositShowsDashesAndUnknownDescription() {
    setContent(
        open.copy(
            deposit = null,
            stage = DisputeStage.ADMIN_REVIEW,
            isSettled = true,
            adminDecisionLenderPercent = 55,
        )
    )

    textIn(C.Tag.dispute_admin_shares, string(R.string.dispute_llm_lender_share, 55))
        .assertIsDisplayed()
    textIn(C.Tag.dispute_admin_shares, string(R.string.dispute_llm_borrower_share, 45))
        .assertIsDisplayed()
    node(C.Tag.dispute_admin_lender_gets)
        .assertTextEquals(string(R.string.dispute_amount_unknown))
        .assert(hasContentDescription(string(R.string.dispute_amount_unknown_description)))
    node(C.Tag.dispute_admin_borrower_gets)
        .assertTextEquals(string(R.string.dispute_amount_unknown))
        .assert(hasContentDescription(string(R.string.dispute_amount_unknown_description)))
  }

  @Test
  fun adminReviewSettledWithoutStoredDecisionShowsFallbackInsteadOfEmptyCard() {
    setContent(
        open.copy(
            stage = DisputeStage.ADMIN_REVIEW,
            isSettled = true,
            adminDecisionLenderPercent = null,
        )
    )

    node(C.Tag.dispute_settled_pill).assertIsDisplayed()
    node(C.Tag.dispute_admin_title).assertTextEquals(string(R.string.dispute_admin_decision_title))
    node(C.Tag.dispute_admin_decision_fallback)
        .assertTextEquals(string(R.string.dispute_admin_decision_unavailable))
    node(C.Tag.dispute_admin_shares).assertDoesNotExist()
    node(C.Tag.dispute_admin_waiting_pill).assertDoesNotExist()
    node(C.Tag.dispute_settled_footer)
        .performScrollTo()
        .assertTextEquals(string(R.string.dispute_settled_footer_admin))
  }

  // ---------- offline and errors ----------

  @Test
  fun offlineShowsTheBannerAndDisablesTheActions() {
    setContent(open.copy(isOnline = false))

    node(C.Tag.offline_banner).assertIsDisplayed()
    node(C.Tag.dispute_accept_button).assertIsNotEnabled()
    node(C.Tag.dispute_counter_button).assertIsNotEnabled()
    node(C.Tag.dispute_escalate_button).performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun aProposalThatChangedIsToldInTheProposalCard() {
    setContent(open.copy(actionError = DisputeActionError.PROPOSAL_CHANGED))

    textIn(C.Tag.dispute_proposal_card, context.getString(R.string.dispute_proposal_changed))
        .assertIsDisplayed()
    node(C.Tag.dispute_escalate_error).assertDoesNotExist()
  }

  @Test
  fun aFailedAcceptanceIsToldInTheProposalCard() {
    setContent(open.copy(actionError = DisputeActionError.ACCEPT))

    node(C.Tag.dispute_proposal_error).assertTextEquals(string(R.string.dispute_accept_failed))
  }

  @Test
  fun loadingShowsOnlyTheSpinner() {
    setContent(DisputeUiState(isLoading = true))

    node(C.Tag.dispute_loading).assertIsDisplayed()
    node(C.Tag.dispute_proposal_card).assertDoesNotExist()
    node(C.Tag.dispute_error).assertDoesNotExist()
  }

  @Test
  fun loadErrorShowsTheGenericTextAndRetries() {
    setContent(DisputeUiState(isLoading = false, loadFailed = true))

    node(C.Tag.dispute_error).assertTextEquals(context.getString(R.string.dispute_error_fallback))
    node(C.Tag.dispute_retry_button).performClick()
    assertEquals(listOf("retry"), calls)
  }

  @Test
  fun offlineWithNoDisputeShowsTheOfflineStateWithoutRetry() {
    setContent(DisputeUiState(isOnline = false))

    node(C.Tag.offline_banner).assertIsDisplayed()
    node(C.Tag.dispute_offline)
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.dispute_unavailable_offline))
    node(C.Tag.dispute_loading).assertDoesNotExist()
    node(C.Tag.dispute_retry_button).assertDoesNotExist()
    node(C.Tag.dispute_unreachable).assertDoesNotExist()
  }

  @Test
  fun offlineWinsOverAFailedLoad() {
    setContent(DisputeUiState(isOnline = false, isLoading = false, loadFailed = true))

    node(C.Tag.dispute_offline).assertIsDisplayed()
    node(C.Tag.dispute_error).assertDoesNotExist()
  }

  @Test
  fun unreachableShowsTheTextAndRetryWithoutTheOfflineBanner() {
    setContent(DisputeUiState(isUnreachable = true))

    node(C.Tag.dispute_unreachable)
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.dispute_unavailable_unreachable))
    node(C.Tag.dispute_loading).assertDoesNotExist()
    node(C.Tag.offline_banner).assertDoesNotExist()
    node(C.Tag.dispute_retry_button).performClick()
    assertEquals(listOf("retry"), calls)
  }

  @Test
  fun offlineAndUnreachableUsesTheOfflineState() {
    setContent(DisputeUiState(isOnline = false, isUnreachable = true))

    node(C.Tag.dispute_offline).assertIsDisplayed()
    node(C.Tag.dispute_unreachable).assertDoesNotExist()
    node(C.Tag.dispute_retry_button).assertDoesNotExist()
  }

  @Test
  fun aLoadedDisputeIgnoresUnreachable() {
    setContent(open.copy(isUnreachable = true))

    node(C.Tag.dispute_proposal_card).assertIsDisplayed()
    node(C.Tag.dispute_unreachable).assertDoesNotExist()
  }

  @Test
  fun failedRefreshKeepsTheDisputeWithANoteAndRetry() {
    setContent(open.copy(refreshFailed = true))

    node(C.Tag.dispute_refresh_failed).assertIsDisplayed()
    node(C.Tag.dispute_proposal_card).assertIsDisplayed()
    node(C.Tag.dispute_retry_button).performClick()
    assertEquals(listOf("retry"), calls)
  }

  // ---------- what the other person did ----------

  @Test
  fun theirNewOfferIsToldWithItsSplitWhileEditing() {
    setContent(open.copy(offerUpdated = true, draftLenderPercent = 50))

    node(C.Tag.dispute_proposal_notice)
        .assertTextEquals(string(R.string.dispute_offer_changed_to, "Lender", 70, 30))
  }

  @Test
  fun theirAcceptanceIsToldInTheCard() {
    setContent(open.copy(history = listOf(mine), isSettled = true, acceptedByOther = true))

    node(C.Tag.dispute_proposal_notice)
        .assertTextEquals(string(R.string.dispute_accepted_by_other, "Lender"))
  }

  @Test
  fun theirEscalationIsToldOnTheNextStage() {
    setContent(
        open.copy(
            stage = DisputeStage.LLM_PROPOSAL,
            escalationNotice = EscalationNotice.BY_OTHER,
        )
    )

    node(C.Tag.dispute_escalation_notice)
        .assertTextEquals(string(R.string.dispute_escalated_by_other, "Lender"))
  }

  @Test
  fun anAutomaticEscalationIsToldOnTheNextStage() {
    setContent(
        open.copy(
            stage = DisputeStage.LLM_PROPOSAL,
            escalationNotice = EscalationNotice.AUTOMATIC,
        )
    )

    node(C.Tag.dispute_escalation_notice)
        .assertTextEquals(string(R.string.dispute_escalated_automatically))
  }

  // ---------- role and missing name ----------

  @Test
  fun lenderSeesTheirRoleAndTheirShare() {
    setContent(open.copy(isLender = true))

    node(C.Tag.dispute_role_pill).assertTextEquals(string(R.string.dispute_role_lender))
    textIn(C.Tag.dispute_get_back, string(R.string.dispute_amount, 42)).assertIsDisplayed()
  }

  @Test
  fun aMissingNameShowsThePlaceholder() {
    setContent(open.copy(otherPersonName = ""))

    node(C.Tag.dispute_proposal_title)
        .assertTextEquals(
            string(R.string.dispute_they_propose, string(R.string.dispute_unknown_person))
        )
  }

  // ---------- evidence card ----------

  private val lenderPickup =
      ConditionPhoto(HandoverPhase.PICKUP, PhotoRole.LENDER, "https://photos.test/1", at)
  private val borrowerReturn =
      ConditionPhoto(HandoverPhase.RETURN, PhotoRole.BORROWER, "https://photos.test/2", at)
  private val withPhotos =
      open.copy(evidence = EvidenceState(listOf(lenderPickup, borrowerReturn), isLoading = false))

  @Test
  fun evidenceShowsBothPartiesPhotosByPhase() {
    setContent(withPhotos)

    node(C.Tag.condition_photos_photo_ + "PICKUP_LENDER_0").performScrollTo().assertIsDisplayed()
    node(C.Tag.condition_photos_photo_ + "RETURN_BORROWER_0").performScrollTo().assertIsDisplayed()
    node(C.Tag.dispute_evidence_incomplete).assertDoesNotExist()
  }

  @Test
  fun evidenceThatMayBeIncompleteSaysSoAboveThePhotos() {
    setContent(withPhotos.copy(evidence = withPhotos.evidence.copy(mayBeIncomplete = true)))

    node(C.Tag.dispute_evidence_incomplete)
        .performScrollTo()
        .assertTextEquals(string(R.string.dispute_evidence_incomplete))
    node(C.Tag.condition_photos_photo_ + "PICKUP_LENDER_0").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun evidenceShowsASpinnerWhileLoading() {
    setContent(open.copy(evidence = EvidenceState()))

    node(C.Tag.dispute_evidence_loading).assertIsDisplayed()
    node(C.Tag.condition_photos_group_ + "PICKUP_LENDER").assertDoesNotExist()
  }

  @Test
  fun aFailedLoadOffersRetry() {
    setContent(withPhotos.copy(evidence = withPhotos.evidence.copy(loadFailed = true)))

    node(C.Tag.photos_load_error).performScrollTo().assertIsDisplayed()
    node(C.Tag.condition_photos_group_ + "PICKUP_LENDER").assertDoesNotExist()
    node(C.Tag.photos_retry_button).performScrollTo().performClick()
    assertEquals(listOf("retryEvidence"), calls)
  }

  @Test
  fun offlineWithNothingCachedSaysUnavailable() {
    setContent(open.copy(isOnline = false, evidence = EvidenceState(unavailableOffline = true)))

    node(C.Tag.dispute_evidence_offline).assertTextEquals(string(R.string.dispute_evidence_offline))
    node(C.Tag.dispute_evidence_loading).assertDoesNotExist()
    node(C.Tag.photos_retry_button).assertDoesNotExist()
  }

  @Test
  fun tappingAPhotoShowsItFullScreen() {
    setContent(withPhotos)

    node(C.Tag.condition_photos_photo_ + "PICKUP_LENDER_0").performScrollTo().performClick()
    node(C.Tag.photo_viewer).assertIsDisplayed()
    node(C.Tag.photo_viewer_close).performClick()

    node(C.Tag.photo_viewer).assertDoesNotExist()
  }

  @Test
  fun aPhotoGoneFromTheListIsNotReopenedWhenItComesBack() {
    val state = mutableStateOf(withPhotos)
    composeTestRule.setContent {
      PolyLoopTheme { DisputeContent(state.value, DisputeActions(), today) }
    }
    node(C.Tag.condition_photos_photo_ + "PICKUP_LENDER_0").performScrollTo().performClick()
    node(C.Tag.photo_viewer).assertExists()

    // The photos fail to load, then load again after Retry.
    state.value = withPhotos.copy(evidence = EvidenceState(isLoading = false, loadFailed = true))
    node(C.Tag.photo_viewer).assertDoesNotExist()
    state.value = withPhotos

    node(C.Tag.photo_viewer).assertDoesNotExist()
  }

  @Test
  fun evidenceIsOnlyShownWhileSettling() {
    val state = mutableStateOf(withPhotos.copy(isSettled = true))
    composeTestRule.setContent {
      PolyLoopTheme { DisputeContent(state.value, DisputeActions(), today) }
    }
    node(C.Tag.dispute_evidence_card).assertExists()

    state.value = withPhotos.copy(stage = DisputeStage.ADMIN_REVIEW)
    node(C.Tag.dispute_evidence_card).assertDoesNotExist()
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
          createdAt = at,
      )

  /** The user the disputes repository acts as: me, unless the lender's move is being played. */
  private var actingUid = "me"

  /**
   * Shows the real screen for me, the borrower, with the lender's 70/30 on the table in [disputes].
   */
  private fun setScreen(): FakeDisputeRepository {
    val disputes =
        FakeDisputeRepository(
            listOf(
                Dispute(
                    rentalId = "pump",
                    stage = DisputeStage.SETTLE,
                    proposals = listOf(Proposal("lender", 70, at)),
                    escalatesAt = Instant.now().plus(Duration.ofDays(10)),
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
  fun borrowerCountersRetriesAfterAFailureSeesTheNewOfferAndAcceptsIt() {
    val disputes = setScreen()
    fun counterWithHalf() {
      node(C.Tag.dispute_counter_button).performClick()
      node(C.Tag.dispute_split_lender_field).performTextClearance()
      node(C.Tag.dispute_split_lender_field).performTextInput("50")
      node(C.Tag.dispute_split_send).performClick()
    }

    disputes.failure = IOException("offline")
    val gate = CompletableDeferred<Unit>()
    disputes.gate = gate
    counterWithHalf()
    // Cancel waits for the answer, so a failure is never left on a closed editor.
    node(C.Tag.dispute_split_cancel).assertIsNotEnabled()
    gate.complete(Unit)
    node(C.Tag.dispute_proposal_error)
        .assertTextEquals(context.getString(R.string.dispute_propose_failed))
    // The editor stays open on the draft, so the first tap on Send never lands on Accept.
    node(C.Tag.dispute_split_lender_field).assertTextEquals("50")

    disputes.failure = null
    node(C.Tag.dispute_split_send).performClick()
    node(C.Tag.dispute_proposal_error).assertDoesNotExist()
    node(C.Tag.dispute_waiting).assertTextEquals(string(R.string.dispute_waiting, "Lender"))

    actingUid = "lender"
    runBlocking { disputes.propose("pump", 60) }
    actingUid = "me"
    node(C.Tag.dispute_proposal_notice)
        .assertTextEquals(string(R.string.dispute_offer_updated, "Lender"))
    node(C.Tag.dispute_accept_button).performClick()

    node(C.Tag.dispute_settled_pill).assertIsDisplayed()
    node(C.Tag.dispute_proposal_notice).assertDoesNotExist()
    share(R.string.dispute_lender_share_description).assertTextEquals("60")
  }

  @Test
  fun borrowerConfirmsAnEscalationThatFailsThenRetries() {
    val disputes = setScreen()
    fun confirmEscalation() {
      node(C.Tag.dispute_escalate_button).performScrollTo().performClick()
      node(C.Tag.dispute_escalate_confirm).performClick()
    }

    disputes.failure = IOException("offline")
    confirmEscalation()
    node(C.Tag.dispute_escalate_dialog).assertDoesNotExist()
    node(C.Tag.dispute_escalate_error).performScrollTo().assertIsDisplayed()

    disputes.failure = null
    confirmEscalation()

    node(C.Tag.dispute_escalate_error).assertDoesNotExist()
    node(C.Tag.dispute_llm_card).assertIsDisplayed()
    node(C.Tag.dispute_escalation_notice).assertDoesNotExist()
  }

  @Test
  fun adminReviewUpdatesLiveFromWaitingToAdminsDecision() {
    val disputes = setScreen()
    disputes.put(
        Dispute(
            rentalId = "pump",
            stage = DisputeStage.ADMIN_REVIEW,
            proposals = emptyList(),
            escalatesAt = null,
            escalatedBy = "lender",
        )
    )

    node(C.Tag.dispute_admin_waiting_pill)
        .assertTextEquals(string(R.string.dispute_admin_waiting_pill))

    actingUid = "admin"
    runBlocking { disputes.applyAdminDecision("pump", 55) }
    actingUid = "me"

    node(C.Tag.dispute_settled_pill).assertIsDisplayed()
    node(C.Tag.dispute_admin_title).assertTextEquals(string(R.string.dispute_admin_decision_title))
    node(C.Tag.dispute_admin_lender_gets).assertTextEquals(string(R.string.dispute_amount, 33))
    node(C.Tag.dispute_admin_borrower_gets).assertTextEquals(string(R.string.dispute_amount, 27))
    node(C.Tag.dispute_settled_footer)
        .performScrollTo()
        .assertTextEquals(string(R.string.dispute_settled_footer_admin))
  }
}
