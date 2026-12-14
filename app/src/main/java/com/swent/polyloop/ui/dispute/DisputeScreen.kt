// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.LlmProposalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.theme.PolyLoopTheme
import java.time.Instant
import java.time.LocalDate

/** What the user can do on the Dispute screen; each one is a [DisputeViewModel] method. */
class DisputeActions(
    val onStartEditing: () -> Unit = {},
    val onDraft: (lenderPercent: Int) -> Unit = {},
    val onCancelEditing: () -> Unit = {},
    val onSendDraft: () -> Unit = {},
    val onAccept: () -> Unit = {},
    val onAskEscalate: () -> Unit = {},
    val onDismissEscalate: () -> Unit = {},
    val onEscalate: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRetryEvidence: () -> Unit = {},
    val onAcceptLlm: () -> Unit = {},
    val onAskReject: () -> Unit = {},
    val onDismissReject: () -> Unit = {},
    val onReject: () -> Unit = {},
    val onRetryLlm: () -> Unit = {},
)

/** The Dispute screen of one rental, backed by [viewModel]. */
@Composable
fun DisputeScreen(viewModel: DisputeViewModel) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val actions =
      remember(viewModel) {
        DisputeActions(
            onStartEditing = viewModel::startEditing,
            onDraft = viewModel::setDraft,
            onCancelEditing = viewModel::cancelEditing,
            onSendDraft = viewModel::sendDraft,
            onAccept = viewModel::accept,
            onAskEscalate = viewModel::askEscalate,
            onDismissEscalate = viewModel::dismissEscalate,
            onEscalate = viewModel::escalate,
            onRetry = viewModel::retry,
            onRetryEvidence = viewModel::retryEvidence,
            onAcceptLlm = viewModel::acceptLlm,
            onAskReject = viewModel::askReject,
            onDismissReject = viewModel::dismissReject,
            onReject = viewModel::reject,
            onRetryLlm = viewModel::retryLlm,
        )
      }
  DisputeContent(uiState = uiState, actions = actions)
}

/**
 * Stateless Dispute content: the offline banner, then, while no dispute is shown, the offline
 * state, the unreachable state with a Retry button, a loading indicator or an error with a Retry
 * button, in that order of precedence; otherwise the header and the current stage. The settle stage
 * shows the evidence, the proposal and the history. The LLM proposal stage shows the proposal, who
 * accepted it and what rejecting does, with its answers pinned at the bottom until the dispute is
 * settled. The admin review stage shows that an admin will decide the split, then the admin's
 * decision once settled. Both later stages then tell how the dispute got there when the user did
 * not move it on. A failed refresh is told under the header. [today] decides which dates show their
 * year.
 */
@Composable
fun DisputeContent(
    uiState: DisputeUiState,
    actions: DisputeActions,
    today: LocalDate = LocalToday.current,
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.dispute_screen)
  ) {
    if (!uiState.isOnline) OfflineBanner()
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val noDisputeYet = uiState.isLoading || uiState.loadFailed
      when {
        noDisputeYet && !uiState.isOnline ->
            DisputeUnavailable(
                text = stringResource(R.string.dispute_unavailable_offline),
                tag = C.Tag.dispute_offline,
                onRetry = null,
            )
        noDisputeYet && uiState.isUnreachable ->
            DisputeUnavailable(
                text = stringResource(R.string.dispute_unavailable_unreachable),
                tag = C.Tag.dispute_unreachable,
                onRetry = actions.onRetry,
            )
        uiState.isLoading ->
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).testTag(C.Tag.dispute_loading)
            )
        uiState.loadFailed ->
            DisputeUnavailable(
                text = stringResource(R.string.dispute_error_fallback),
                tag = C.Tag.dispute_error,
                onRetry = actions.onRetry,
            )
        else -> DisputeBody(uiState, actions, today)
      }
    }
    if (showsLlmAnswers(uiState)) {
      LlmBottomBar(
          uiState,
          onAccept = actions.onAcceptLlm,
          onAskReject = actions.onAskReject,
          onRetry = actions.onRetryLlm,
      )
    }
  }
  if (uiState.isConfirmingEscalation) EscalateDialog(uiState, actions)
  if (uiState.isConfirmingReject) RejectDialog(uiState, actions)
}

/**
 * The loaded dispute, scrolling: the header, a note if it could not be refreshed, the cards of its
 * stage, and the escalation footer with its error.
 */
@Composable
private fun DisputeBody(uiState: DisputeUiState, actions: DisputeActions, today: LocalDate) {
  Column(
      modifier =
          Modifier.verticalScroll(rememberScrollState())
              .padding(
                  start = dimensionResource(R.dimen.dispute_screen_padding),
                  top = dimensionResource(R.dimen.dispute_screen_padding_top),
                  end = dimensionResource(R.dimen.dispute_screen_padding),
                  bottom = dimensionResource(R.dimen.dispute_screen_padding),
              ),
      verticalArrangement =
          Arrangement.spacedBy(dimensionResource(R.dimen.dispute_section_spacing)),
  ) {
    DisputeHeader(uiState)
    if (uiState.refreshFailed) RefreshFailed(actions.onRetry)
    when (uiState.stage) {
      DisputeStage.SETTLE -> SettleCards(uiState, actions, today)
      DisputeStage.LLM_PROPOSAL -> LlmProposalCards(uiState)
      DisputeStage.ADMIN_REVIEW -> {
        EscalationNoticeText(uiState)
        AdminReviewCard(uiState)
      }
    }
    EscalationFooter(uiState, actions.onAskEscalate)
    if (uiState.actionError == DisputeActionError.ESCALATE) {
      ErrorText(
          text = stringResource(R.string.dispute_escalate_failed),
          modifier = Modifier.testTag(C.Tag.dispute_escalate_error),
      )
    }
  }
}

/** Direct settlement: the evidence, the proposal card and, once there is one, the history. */
@Composable
private fun SettleCards(uiState: DisputeUiState, actions: DisputeActions, today: LocalDate) {
  EvidenceCard(uiState.evidence, actions.onRetryEvidence)
  ProposalCard(
      uiState,
      onStartEditing = actions.onStartEditing,
      onDraft = actions.onDraft,
      onCancel = actions.onCancelEditing,
      onSend = actions.onSendDraft,
      onAccept = actions.onAccept,
  )
  if (uiState.history.isNotEmpty()) HistoryCard(uiState, today)
}

/**
 * The LLM proposal: who escalated, the proposal, its error while the LLM works, the answers once it
 * has a split, and the footnote.
 */
@Composable
private fun LlmProposalCards(uiState: DisputeUiState) {
  EscalationNoticeText(uiState)
  LlmProposalCard(uiState)
  // Without the bottom bar (while the LLM works), its errors show here, so an answer refused
  // because a new attempt started is not silently lost.
  if (!showsLlmAnswers(uiState)) LlmError(uiState.actionError)
  val llm = uiState.llmProposal
  if (llm?.hasSplit == true) {
    LlmAnswersCard(llm, otherName(uiState))
  }
  if (!uiState.isSettled) LlmFootnote()
}

/**
 * True when the answers to the LLM proposal are pinned at the bottom: the dispute is shown, waits
 * for them, and the LLM is not still preparing its proposal.
 */
private fun showsLlmAnswers(uiState: DisputeUiState): Boolean =
    !uiState.isLoading &&
        !uiState.loadFailed &&
        !uiState.isSettled &&
        uiState.stage == DisputeStage.LLM_PROPOSAL &&
        uiState.llmProposal != null &&
        uiState.llmProposal.status != LlmProposalStatus.PENDING

/** The note that the dispute could not be loaded again, with a Retry button. */
@Composable
private fun RefreshFailed(onRetry: () -> Unit) {
  Row(
      modifier = Modifier.testTag(C.Tag.dispute_refresh_failed),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    ErrorText(
        text = stringResource(R.string.dispute_refresh_failed),
        modifier = Modifier.weight(1f),
    )
    TextButton(onClick = onRetry, modifier = Modifier.testTag(C.Tag.dispute_retry_button)) {
      Text(stringResource(R.string.dispute_retry))
    }
  }
}

/** Who moved the dispute on to its current stage, if it was not the user. */
@Composable
private fun EscalationNoticeText(uiState: DisputeUiState) {
  val text =
      when (uiState.escalationNotice) {
        EscalationNotice.BY_OTHER ->
            stringResource(
                R.string.dispute_escalated_by_other,
                uiState.otherPersonName.ifBlank { stringResource(R.string.dispute_unknown_person) },
            )
        EscalationNotice.AUTOMATIC -> stringResource(R.string.dispute_escalated_automatically)
        null -> return
      }
  Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.testTag(C.Tag.dispute_escalation_notice),
  )
}

/**
 * Asks to confirm rejecting the LLM proposal, which sends the dispute to admin review and keeps the
 * deposit held.
 */
@Composable
private fun RejectDialog(uiState: DisputeUiState, actions: DisputeActions) {
  AlertDialog(
      onDismissRequest = actions.onDismissReject,
      title = { Text(stringResource(R.string.dispute_reject_title)) },
      text = { Text(stringResource(R.string.dispute_reject_text)) },
      confirmButton = {
        TextButton(
            onClick = actions.onReject,
            enabled = uiState.canRejectLlm,
            modifier = Modifier.testTag(C.Tag.dispute_reject_confirm),
        ) {
          Text(stringResource(R.string.dispute_llm_reject))
        }
      },
      dismissButton = {
        TextButton(
            onClick = actions.onDismissReject,
            modifier = Modifier.testTag(C.Tag.dispute_reject_dismiss),
        ) {
          Text(stringResource(R.string.dispute_cancel))
        }
      },
      modifier = Modifier.testTag(C.Tag.dispute_reject_dialog),
  )
}

/** Asks to confirm moving the dispute on from direct settlement to the LLM proposal. */
@Composable
private fun EscalateDialog(uiState: DisputeUiState, actions: DisputeActions) {
  AlertDialog(
      onDismissRequest = actions.onDismissEscalate,
      title = { Text(stringResource(R.string.dispute_escalate_title)) },
      text = { Text(stringResource(R.string.dispute_escalate_text)) },
      confirmButton = {
        TextButton(
            onClick = actions.onEscalate,
            enabled = uiState.canEscalate,
            modifier = Modifier.testTag(C.Tag.dispute_escalate_confirm),
        ) {
          Text(stringResource(R.string.dispute_escalate_confirm))
        }
      },
      dismissButton = {
        TextButton(
            onClick = actions.onDismissEscalate,
            modifier = Modifier.testTag(C.Tag.dispute_escalate_dismiss),
        ) {
          Text(stringResource(R.string.dispute_cancel))
        }
      },
      modifier = Modifier.testTag(C.Tag.dispute_escalate_dialog),
  )
}

/**
 * Under the cards: the settled text once settled (as agreed, or as the admin decided in admin
 * review); otherwise, in direct settlement, the only stage that escalates, the days left before it
 * escalates on its own and "Escalate now", which asks to confirm.
 */
@Composable
private fun EscalationFooter(uiState: DisputeUiState, onAskEscalate: () -> Unit) {
  when {
    uiState.isSettled ->
        Text(
            text =
                stringResource(
                    if (uiState.stage == DisputeStage.ADMIN_REVIEW) {
                      R.string.dispute_settled_footer_admin
                    } else {
                      R.string.dispute_settled_footer
                    }
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().testTag(C.Tag.dispute_settled_footer),
        )
    uiState.stage == DisputeStage.SETTLE ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          val days = uiState.daysUntilEscalation
          // Without a deadline, the dispute never moves on by itself: no days left to show.
          if (days == null) Spacer(Modifier.weight(1f))
          else
              Text(
                  text =
                      if (days <= 0) stringResource(R.string.dispute_auto_escalates_today)
                      else pluralStringResource(R.plurals.dispute_auto_escalates, days, days),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.weight(1f).testTag(C.Tag.dispute_escalation),
              )
          TextButton(
              onClick = onAskEscalate,
              enabled = uiState.canEscalate,
              modifier = Modifier.testTag(C.Tag.dispute_escalate_button),
          ) {
            Text(stringResource(R.string.dispute_escalate_now), fontWeight = FontWeight.Bold)
          }
        }
  }
}

/**
 * Why no dispute can be shown yet, as [text] tagged [tag], filling the screen: offline, unreachable
 * or a load error. A Retry button follows when [onRetry] is given; offline has none, as the dispute
 * loads by itself once the phone is back online.
 */
@Composable
private fun DisputeUnavailable(text: String, tag: String, onRetry: (() -> Unit)?) {
  Column(
      modifier = Modifier.fillMaxSize().padding(dimensionResource(R.dimen.dispute_screen_padding)),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(tag),
    )
    if (onRetry != null) {
      Button(
          onClick = onRetry,
          modifier =
              Modifier.padding(top = dimensionResource(R.dimen.dispute_section_spacing))
                  .testTag(C.Tag.dispute_retry_button),
      ) {
        Text(stringResource(R.string.dispute_retry))
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun DisputeContentPreview() {
  val at = Instant.parse("2026-10-02T10:00:00Z")
  PolyLoopTheme {
    DisputeContent(
        uiState =
            DisputeUiState(
                itemTitle = "Bike pump",
                otherPersonName = "Lender",
                deposit = 60,
                history =
                    listOf(
                        ProposalRow(byMe = false, lenderPercent = 70, createdAt = at),
                        ProposalRow(
                            byMe = true,
                            lenderPercent = 40,
                            createdAt = at.minusSeconds(86_400),
                        ),
                    ),
                daysUntilEscalation = 28,
                isLoading = false,
            ),
        actions = DisputeActions(),
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun DisputeLlmProposalPreview() {
  PolyLoopTheme {
    DisputeContent(
        uiState =
            DisputeUiState(
                itemTitle = "Bike pump",
                otherPersonName = "Lender",
                deposit = 60,
                stage = DisputeStage.LLM_PROPOSAL,
                llmProposal =
                    LlmProposalRow(
                        status = LlmProposalStatus.READY,
                        attempt = 1,
                        lenderPercent = 55,
                        reasoning =
                            "The return photos show a new crack in the hose that the pickup " +
                                "photos do not.",
                        acceptedByOther = true,
                    ),
                isLoading = false,
            ),
        actions = DisputeActions(),
    )
  }
}
