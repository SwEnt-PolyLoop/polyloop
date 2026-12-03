// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Balance
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.swent.polyloop.R
import com.swent.polyloop.model.dispute.LlmProposalStatus
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.MintGreen
import com.swent.polyloop.ui.theme.PositiveGreen
import com.swent.polyloop.ui.theme.Sand
import com.swent.polyloop.ui.theme.Stone

/**
 * The LLM proposal (Figma frame 22): while the LLM prepares it, a spinner; once it failed, why, and
 * whether it can be asked again; once ready, the split, what each party gets in PolyPoints, the
 * reasoning and a note that an AI wrote it. Titled "Agreed split" once both parties accepted it.
 */
@Composable
internal fun LlmProposalCard(uiState: DisputeUiState) {
  val llm = uiState.llmProposal
  val ready = llm?.takeIf { it.status == LlmProposalStatus.READY }
  DisputeCard(
      title =
          stringResource(
              if (uiState.isSettled) R.string.dispute_agreed else R.string.dispute_llm_title
          ),
      modifier = Modifier.testTag(C.Tag.dispute_llm_card),
      titleModifier = Modifier.testTag(C.Tag.dispute_llm_title),
      leading = { ScaleIcon() },
  ) {
    when {
      llm == null || llm.status == LlmProposalStatus.PENDING -> LlmPending()
      llm.status == LlmProposalStatus.FAILED -> LlmFailed(llm.canRetry)
      ready?.lenderPercent != null -> LlmSplit(uiState, ready.lenderPercent, ready.reasoning)
    }
  }
}

/** The spinner shown while the LLM prepares its proposal. */
@Composable
private fun LlmPending() {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.dispute_card_spacing)),
      modifier = Modifier.testTag(C.Tag.dispute_llm_pending),
  ) {
    CircularProgressIndicator(
        modifier = Modifier.size(dimensionResource(R.dimen.dispute_llm_icon_size))
    )
    Text(
        text = stringResource(R.string.dispute_llm_pending),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/** Why there is no split, and, when the LLM cannot be asked again, that only rejecting is left. */
@Composable
private fun LlmFailed(canRetry: Boolean) {
  Column(modifier = Modifier.testTag(C.Tag.dispute_llm_failed)) {
    Text(
        text = stringResource(R.string.dispute_llm_failed),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (!canRetry) {
      Text(
          text = stringResource(R.string.dispute_llm_no_retry),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** The split of a ready proposal, what each party gets, the reasoning and the AI note. */
@Composable
private fun LlmSplit(uiState: DisputeUiState, lenderPercent: Int, reasoning: String) {
  ProposalSplitBar(lenderPercent = lenderPercent)
  Column(modifier = Modifier.testTag(C.Tag.dispute_llm_shares)) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(
          text = stringResource(R.string.dispute_llm_lender_share, lenderPercent),
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Bold,
      )
      Text(
          text = stringResource(R.string.dispute_llm_borrower_share, 100 - lenderPercent),
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Bold,
      )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(
          text = stringResource(R.string.dispute_amount, uiState.llmLenderGets ?: 0),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.dispute_llm_lender_gets),
      )
      Text(
          text = stringResource(R.string.dispute_amount, uiState.llmBorrowerGets ?: 0),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.dispute_llm_borrower_gets),
      )
    }
  }
  if (reasoning.isNotBlank()) {
    Text(
        text = reasoning,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag(C.Tag.dispute_llm_reasoning),
    )
  }
  Text(
      text = stringResource(R.string.dispute_llm_ai_note),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag(C.Tag.dispute_llm_ai_note),
  )
  if (uiState.llmProposal?.acceptedByMe == true && !uiState.isSettled) {
    Text(
        text = stringResource(R.string.dispute_llm_waiting_for_other, otherName(uiState)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.testTag(C.Tag.dispute_llm_waiting_note),
    )
  }
}

/** Who accepted the ready proposal: the other person first, then the user. */
@Composable
internal fun LlmAnswersCard(row: LlmProposalRow, otherName: String) {
  DisputeCard(
      title = stringResource(R.string.dispute_llm_answers),
      modifier = Modifier.testTag(C.Tag.dispute_llm_answers),
  ) {
    AnswerRow(otherName, row.acceptedByOther, Modifier.testTag(C.Tag.dispute_llm_answer_other))
    HorizontalDivider()
    AnswerRow(
        stringResource(R.string.dispute_history_you),
        row.acceptedByMe,
        Modifier.testTag(C.Tag.dispute_llm_answer_me),
    )
  }
}

/** One party and their "Accepted" or "Waiting" pill. */
@Composable
private fun AnswerRow(name: String, accepted: Boolean, modifier: Modifier = Modifier) {
  Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(
        text = name,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.weight(1f),
    )
    Pill(
        text =
            stringResource(
                if (accepted) R.string.dispute_llm_accepted else R.string.dispute_llm_waiting
            ),
        background = if (accepted) MintGreen else Sand,
        content = if (accepted) PositiveGreen else Stone,
    )
  }
}

/** The reminder that rejecting freezes the deposit until a court ruling. */
@Composable
internal fun LlmFootnote() {
  Text(
      text = stringResource(R.string.dispute_llm_footnote),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag(C.Tag.dispute_llm_footnote),
  )
}

/**
 * The answers to the LLM proposal, pinned under the scrolling content: "Reject", then "Accept" on a
 * ready proposal the user has not accepted yet, or "Try again" on a failed one that can be asked
 * again. The error of a failed answer shows above them.
 */
@Composable
internal fun LlmBottomBar(
    uiState: DisputeUiState,
    onAccept: () -> Unit,
    onAskReject: () -> Unit,
    onRetry: () -> Unit,
) {
  val llm = uiState.llmProposal ?: return
  val showsAccept = llm.status == LlmProposalStatus.READY && !llm.acceptedByMe
  val showsRetry = llm.status == LlmProposalStatus.FAILED && llm.canRetry
  Surface(shadowElevation = dimensionResource(R.dimen.dispute_header_spacing)) {
    Column(
        modifier =
            Modifier.fillMaxWidth().padding(dimensionResource(R.dimen.dispute_screen_padding)),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.dispute_card_spacing)),
    ) {
      LlmError(uiState.actionError)
      Row(
          horizontalArrangement =
              Arrangement.spacedBy(dimensionResource(R.dimen.dispute_card_spacing))
      ) {
        OutlinedButton(
            onClick = onAskReject,
            enabled = uiState.canRejectLlm,
            modifier = Modifier.weight(1f).testTag(C.Tag.dispute_llm_reject),
        ) {
          Text(stringResource(R.string.dispute_llm_reject))
        }
        if (showsAccept) {
          Button(
              onClick = onAccept,
              enabled = uiState.canAcceptLlm,
              modifier = Modifier.weight(1f).testTag(C.Tag.dispute_llm_accept),
          ) {
            Text(stringResource(R.string.dispute_accept))
          }
        }
        if (showsRetry) {
          Button(
              onClick = onRetry,
              enabled = uiState.canRetryLlm,
              modifier = Modifier.weight(1f).testTag(C.Tag.dispute_llm_retry),
          ) {
            Text(stringResource(R.string.dispute_llm_try_again))
          }
        }
      }
    }
  }
}

/** The error of a failed answer to the LLM proposal, if [error] is one. */
@Composable
private fun LlmError(error: DisputeActionError?) {
  val text =
      when (error) {
        DisputeActionError.LLM_ACCEPT -> R.string.dispute_accept_failed
        DisputeActionError.LLM_PROPOSAL_CHANGED -> R.string.dispute_proposal_changed
        DisputeActionError.LLM_REJECT -> R.string.dispute_llm_reject_failed
        DisputeActionError.LLM_RETRY -> R.string.dispute_llm_retry_failed
        // About direct settlement, shown in its own cards.
        DisputeActionError.PROPOSE,
        DisputeActionError.ACCEPT,
        DisputeActionError.PROPOSAL_CHANGED,
        DisputeActionError.ESCALATE,
        null -> return
      }
  ErrorText(stringResource(text), Modifier.testTag(C.Tag.dispute_llm_error))
}

/** The other person's name, or a placeholder when it is missing. */
@Composable
internal fun otherName(uiState: DisputeUiState): String =
    uiState.otherPersonName.ifBlank { stringResource(R.string.dispute_unknown_person) }

/** The Material "Balance" icon (a pair of scales) in a tinted square. */
@Composable
private fun ScaleIcon() {
  Box(
      modifier =
          Modifier.size(dimensionResource(R.dimen.dispute_llm_icon_box))
              .background(
                  MaterialTheme.colorScheme.primaryContainer,
                  RoundedCornerShape(dimensionResource(R.dimen.dispute_llm_icon_box_corner)),
              ),
      contentAlignment = Alignment.Center,
  ) {
    // Decorative: the card's title already says what it is.
    Icon(
        imageVector = Icons.Outlined.Balance,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(dimensionResource(R.dimen.dispute_llm_icon_size)),
    )
  }
}
