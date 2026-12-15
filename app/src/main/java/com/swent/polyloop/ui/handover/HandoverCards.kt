// Made with Claude.

package com.swent.polyloop.ui.handover

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.resources.C

/** "Pickup" or "Return" with the role pill on the same row, then the item and the other person. */
@Composable
internal fun HandoverHeader(uiState: HandoverUiState) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
          text =
              stringResource(
                  if (uiState.phase == HandoverPhase.PICKUP) R.string.handover_pickup_title
                  else R.string.handover_return_title
              ),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.handover_title),
      )
      RolePill(isLender = uiState.isLender)
    }
    Text(
        text = uiState.itemTitle,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.testTag(C.Tag.handover_item),
    )
    Text(
        text =
            otherPersonLine(
                isLender = uiState.isLender,
                isPickup = uiState.phase == HandoverPhase.PICKUP,
                name = uiState.otherPersonName,
            ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(C.Tag.handover_other_person),
    )
  }
}

/** "You lend" or "You borrow", in red on a light red pill. */
@Composable
private fun RolePill(isLender: Boolean) {
  val red = MaterialTheme.colorScheme.primary
  Surface(
      shape = CircleShape,
      color = red.copy(alpha = 0.12f),
      contentColor = red,
  ) {
    Text(
        text =
            stringResource(
                if (isLender) R.string.handover_you_lend else R.string.handover_you_borrow
            ),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier =
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp).testTag(C.Tag.handover_role_pill),
    )
  }
}

/**
 * Who the item goes to or comes from: at pickup "with <borrower>" for the lender and "from
 * <lender>" for the borrower, at return "from <borrower>" for the lender and "to <lender>" for the
 * borrower, or the other person's role for a blank name.
 */
@Composable
private fun otherPersonLine(isLender: Boolean, isPickup: Boolean, name: String): String {
  val known = name.isNotBlank()
  return when {
    isPickup && isLender && known -> stringResource(R.string.handover_with, name)
    isPickup && isLender -> stringResource(R.string.handover_with_the_borrower)
    !isPickup && !isLender && known -> stringResource(R.string.handover_to, name)
    !isPickup && !isLender -> stringResource(R.string.handover_to_the_lender)
    known -> stringResource(R.string.handover_from, name)
    isLender -> stringResource(R.string.handover_from_the_borrower)
    else -> stringResource(R.string.handover_from_the_lender)
  }
}

/**
 * A white card with rounded corners holding [content] in a column, its rows [spacing] apart: the
 * photos card here, and the cards of the return check.
 */
@Composable
internal fun HandoverCard(
    modifier: Modifier = Modifier,
    spacing: Dp = dimensionResource(R.dimen.handover_card_spacing),
    content: @Composable ColumnScope.() -> Unit,
) {
  Surface(
      shape = RoundedCornerShape(dimensionResource(R.dimen.handover_card_corner)),
      color = MaterialTheme.colorScheme.surface,
      modifier = modifier.fillMaxWidth(),
  ) {
    Column(
        modifier = Modifier.padding(dimensionResource(R.dimen.handover_card_padding)),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
      content()
    }
  }
}

/** The text [forReturn] at return, otherwise [pickup]. */
@Composable
internal fun phaseString(
    phase: HandoverPhase?,
    @StringRes pickup: Int,
    @StringRes forReturn: Int,
): String = stringResource(if (phase == HandoverPhase.RETURN) forReturn else pickup)

/**
 * The deposit held since acceptance, pinned under the scrolling content, then its amount (Figma
 * frames 14 to 17). [isLender] picks the label: true for the lender ("Deposit held"), false for the
 * borrower ("Your deposit, held"), unless [released]: the lender's "Item is fine" was applied,
 * which released it to the borrower ("Deposit released"). The amount is [held], what is left once
 * late fees are taken from [deposit], which is also what goes back. A [deposit] of 0 shows "—": an
 * accepted deposit is at least 1, so 0 means it is not known.
 */
@Composable
internal fun DepositFooter(deposit: Int, held: Int, isLender: Boolean, released: Boolean = false) {
  Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
          text =
              stringResource(
                  when {
                    released -> R.string.handover_deposit_released
                    isLender -> R.string.handover_deposit_held_lender
                    else -> R.string.handover_deposit_held_borrower
                  }
              ),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f).testTag(C.Tag.handover_deposit_label),
      )
      Text(
          text =
              if (deposit > 0) stringResource(R.string.handover_deposit_amount, held)
              else stringResource(R.string.handover_deposit_unknown),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag(C.Tag.handover_deposit),
      )
    }
  }
}
