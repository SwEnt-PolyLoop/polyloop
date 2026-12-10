// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.swent.polyloop.R
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.Sand
import com.swent.polyloop.ui.theme.Stone

/**
 * The admin review stage (Figma frames 23 and 23b): while an admin has not decided yet, a card
 * saying their decision is final with a "Waiting for an admin" pill; once settled with a valid
 * decision, "Admin's decision" with the split bar and what each party gets in whole PolyPoints; if
 * settled without a readable decision, a fallback line so the card is never empty.
 */
@Composable
internal fun AdminReviewCard(uiState: DisputeUiState, modifier: Modifier = Modifier) {
  val split = uiState.adminDecisionLenderPercent
  when {
    !uiState.isSettled ->
        DisputeCard(
            title = stringResource(R.string.dispute_step_admin_review),
            modifier = modifier.testTag(C.Tag.dispute_admin_card),
            titleModifier = Modifier.testTag(C.Tag.dispute_admin_title),
            trailing = {
              Pill(
                  text = stringResource(R.string.dispute_admin_waiting_pill),
                  background = Sand,
                  content = Stone,
                  modifier = Modifier.testTag(C.Tag.dispute_admin_waiting_pill),
              )
            },
        ) {
          Text(
              text = stringResource(R.string.dispute_admin_waiting_body),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag(C.Tag.dispute_admin_waiting_body),
          )
        }
    split != null ->
        DisputeCard(
            title = stringResource(R.string.dispute_admin_decision_title),
            modifier = modifier.testTag(C.Tag.dispute_admin_card),
            titleModifier = Modifier.testTag(C.Tag.dispute_admin_title),
        ) {
          DisputeSplitShares(
              lenderPercent = split,
              lenderGets = uiState.adminLenderGets,
              borrowerGets = uiState.adminBorrowerGets,
              sharesTag = C.Tag.dispute_admin_shares,
              lenderGetsTag = C.Tag.dispute_admin_lender_gets,
              borrowerGetsTag = C.Tag.dispute_admin_borrower_gets,
          )
        }
    else ->
        DisputeCard(
            title = stringResource(R.string.dispute_admin_decision_title),
            modifier = modifier.testTag(C.Tag.dispute_admin_card),
            titleModifier = Modifier.testTag(C.Tag.dispute_admin_title),
        ) {
          Text(
              text = stringResource(R.string.dispute_admin_decision_unavailable),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag(C.Tag.dispute_admin_decision_fallback),
          )
        }
  }
}
