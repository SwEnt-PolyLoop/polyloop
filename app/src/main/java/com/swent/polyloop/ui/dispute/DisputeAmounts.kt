// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.swent.polyloop.R

/** [amount] in PolyPoints, or "—" when it is null: the deposit it is a share of is not known. */
@Composable
internal fun amountText(amount: Int?): String =
    if (amount == null) stringResource(R.string.dispute_amount_unknown)
    else stringResource(R.string.dispute_amount, amount)

/**
 * When [unknown], screen readers say [description] instead of reading the "—" that stands for an
 * amount, which they would announce as "em dash".
 */
@Composable
internal fun Modifier.unknownAmountDescription(
    unknown: Boolean,
    description: String = stringResource(R.string.dispute_amount_unknown_description),
): Modifier = if (unknown) semantics { contentDescription = description } else this
