// Made with Claude.

package com.swent.polyloop.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.swent.polyloop.R
import com.swent.polyloop.model.wallet.WalletRepository
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.theme.OfflineBrown
import com.swent.polyloop.ui.theme.OfflineOrange
import java.math.BigInteger

/** Why the text typed in the recharge sheet is not a valid amount. */
internal enum class RechargeInputError {
  /** Nothing typed. */
  EMPTY,

  /** Not a whole number (a decimal, a sign alone, letters). */
  NOT_WHOLE,

  /** Below [WalletRepository.MIN_RECHARGE]. */
  TOO_LOW,

  /** Above [WalletRepository.MAX_RECHARGE]. */
  TOO_HIGH,
}

/**
 * What is wrong with [text] as a recharge amount, or null when it is a whole number from
 * [WalletRepository.MIN_RECHARGE] to [WalletRepository.MAX_RECHARGE]. Surrounding spaces are
 * ignored. A number too long for an `Int` is [RechargeInputError.TOO_HIGH], not a crash.
 */
internal fun rechargeInputError(text: String): RechargeInputError? {
  val trimmed = text.trim()
  if (trimmed.isEmpty()) return RechargeInputError.EMPTY
  val number = trimmed.toBigIntegerOrNull() ?: return RechargeInputError.NOT_WHOLE
  return when {
    number < BigInteger.valueOf(WalletRepository.MIN_RECHARGE.toLong()) ->
        RechargeInputError.TOO_LOW
    number > BigInteger.valueOf(WalletRepository.MAX_RECHARGE.toLong()) ->
        RechargeInputError.TOO_HIGH
    else -> null
  }
}

/**
 * [text] without the whitespace and apostrophes people paste as thousands separators ("1 000",
 * "1'000"). Any other character stays, so a pasted "12.50" is shown and refused as not whole
 * instead of becoming 1250.
 */
internal fun filterRechargeInput(text: String): String = text.filterNot {
  it.isWhitespace() || it == '\'' || it == '\u2019'
}

/** The amount [text] stands for, or null when [rechargeInputError] finds it invalid. */
internal fun rechargeAmount(text: String): Int? =
    if (rechargeInputError(text) == null) text.trim().toInt() else null

/**
 * The recharge sheet (Figma frame 28): an amount in whole CHF, a summary of what the user gets and
 * of the balance afterwards, a notice that the payment is simulated and the confirm button. It
 * holds only the typed text, so the amount stays after a failure; it never changes a balance.
 *
 * The error under the field shows once the user has typed something or pressed "Done" on the
 * keyboard, not before.
 *
 * @param available the available balance in PP, or null while unknown ("—").
 * @param status where the recharge stands: [RechargeStatus.SENDING] shows a spinner and blocks the
 *   button and keeps the sheet open, [RechargeStatus.ERROR] shows the failure under the notice.
 * @param failure why the recharge failed; each kind has its own translated text, and null shows the
 *   generic one.
 * @param enabled whether a recharge can be sent; false while offline or unreachable.
 * @param onConfirm called with the valid amount when the user confirms.
 * @param onEdit called each time the user edits the amount, to hide an earlier failure.
 * @param onDismiss called when the sheet is closed by the user.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RechargeSheet(
    available: Int?,
    status: RechargeStatus,
    failure: RechargeFailure?,
    enabled: Boolean,
    onConfirm: (Int) -> Unit,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
) {
  var text by rememberSaveable { mutableStateOf("") }
  var touched by rememberSaveable { mutableStateOf(false) }
  val amount = rechargeAmount(text)
  val sending = status == RechargeStatus.SENDING
  val canConfirm = amount != null && enabled && !sending
  val inputError = if (touched) rechargeInputError(text) else null

  // Read when a drag ends, not when the state is made, so it must see the latest value.
  val sendingNow by rememberUpdatedState(sending)
  ModalBottomSheet(
      // The scrim and Back come here too: nothing closes the sheet while a recharge is sending,
      // that is until the server answers or the call times out (70 s with the SDK's default
      // callable timeout), so a longer timeout would also keep the sheet locked for longer.
      onDismissRequest = { if (!sendingNow) onDismiss() },
      sheetState =
          rememberModalBottomSheetState(
              skipPartiallyExpanded = true,
              confirmValueChange = { !(sendingNow && it == SheetValue.Hidden) },
          ),
      modifier = Modifier.testTag(C.Tag.wallet_recharge_sheet),
      contentWindowInsets = { WindowInsets.navigationBars },
  ) {
    Column(
        modifier =
            Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
          text = stringResource(R.string.wallet_recharge),
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
      )
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.wallet_recharge_amount_label),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = text,
            onValueChange = {
              text = filterRechargeInput(it)
              touched = true
              onEdit()
            },
            enabled = !sending,
            singleLine = true,
            isError = inputError != null,
            suffix = { Text(stringResource(R.string.wallet_recharge_currency)) },
            supportingText =
                inputError?.let { error ->
                  { Text(rechargeErrorText(error), Modifier.testTag(C.Tag.wallet_recharge_error)) }
                },
            keyboardOptions =
                KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions =
                KeyboardActions(
                    onDone = {
                      touched = true
                      amount?.let { if (enabled && !sending) onConfirm(it) }
                    }
                ),
            modifier = Modifier.fillMaxWidth().testTag(C.Tag.wallet_recharge_amount_field),
        )
      }
      RechargeSummary(available = available, amount = amount)
      Notice()
      if (!enabled) {
        Text(
            text = stringResource(R.string.wallet_recharge_offline),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(C.Tag.wallet_recharge_offline),
        )
      }
      // Offline, the line above already says it.
      if (status == RechargeStatus.ERROR && failure != RechargeFailure.OFFLINE) {
        Text(
            text = rechargeFailureText(failure),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag(C.Tag.wallet_recharge_failed),
        )
      }
      Button(
          onClick = { amount?.let(onConfirm) },
          enabled = canConfirm,
          modifier = Modifier.fillMaxWidth().testTag(C.Tag.wallet_recharge_confirm),
      ) {
        if (sending) {
          CircularProgressIndicator(
              modifier = Modifier.size(20.dp).testTag(C.Tag.wallet_recharge_sending),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
          )
        } else {
          Text(
              text =
                  amount?.let { stringResource(R.string.wallet_recharge_confirm, it) }
                      ?: stringResource(R.string.wallet_recharge),
              fontWeight = FontWeight.Bold,
          )
        }
      }
    }
  }
}

/** The text for a failed recharge: one string per kind, the generic one for anything else. */
@Composable
private fun rechargeFailureText(failure: RechargeFailure?): String =
    when (failure) {
      RechargeFailure.OFFLINE -> stringResource(R.string.wallet_recharge_offline)
      RechargeFailure.AMOUNT_REFUSED ->
          stringResource(
              R.string.wallet_recharge_error_refused,
              WalletRepository.MIN_RECHARGE,
              WalletRepository.MAX_RECHARGE,
          )
      RechargeFailure.OVERFLOW -> stringResource(R.string.wallet_recharge_error_overflow)
      RechargeFailure.OTHER,
      null -> stringResource(R.string.wallet_recharge_failed)
    }

/** The message under the amount field for [error]. */
@Composable
private fun rechargeErrorText(error: RechargeInputError): String =
    when (error) {
      RechargeInputError.EMPTY -> stringResource(R.string.wallet_recharge_error_empty)
      RechargeInputError.NOT_WHOLE -> stringResource(R.string.wallet_recharge_error_not_whole)
      RechargeInputError.TOO_LOW ->
          stringResource(R.string.wallet_recharge_error_too_low, WalletRepository.MIN_RECHARGE)
      RechargeInputError.TOO_HIGH ->
          stringResource(R.string.wallet_recharge_error_too_high, WalletRepository.MAX_RECHARGE)
    }

/**
 * The summary card: what the user gets and the available balance afterwards. Without a valid
 * [amount] it shows "0 PolyPoints" and the current balance, never a made-up number; an unknown
 * [available] shows "—" for the balance.
 */
@Composable
private fun RechargeSummary(available: Int?, amount: Int?) {
  val gets = amount ?: 0
  OutlinedCard(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SummaryRow(
          label = stringResource(R.string.wallet_recharge_you_get),
          value = pluralStringResource(R.plurals.wallet_recharge_polypoints, gets, gets),
          valueTag = C.Tag.wallet_recharge_you_get,
      )
      SummaryRow(
          label = stringResource(R.string.wallet_recharge_new_balance),
          value =
              available?.let { stringResource(R.string.wallet_pp_amount, it.toLong() + gets) }
                  ?: stringResource(R.string.wallet_amount_unknown),
          valueTag = C.Tag.wallet_recharge_new_balance,
      )
    }
  }
}

/** One line of the summary: [label] on the left, [value] in bold on the right. */
@Composable
private fun SummaryRow(label: String, value: String, valueTag: String) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        text = value,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(valueTag),
    )
  }
}

/** The light amber notice saying the payment is simulated. */
@Composable
private fun Notice() {
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .background(OfflineOrange, RoundedCornerShape(12.dp))
              .padding(horizontal = 14.dp, vertical = 12.dp)
              .testTag(C.Tag.wallet_recharge_notice),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
        imageVector = Icons.Filled.Info,
        contentDescription = null,
        tint = OfflineBrown,
        modifier = Modifier.size(18.dp),
    )
    Text(
        text = stringResource(R.string.wallet_recharge_notice),
        style = MaterialTheme.typography.bodySmall,
        color = OfflineBrown,
    )
  }
}
