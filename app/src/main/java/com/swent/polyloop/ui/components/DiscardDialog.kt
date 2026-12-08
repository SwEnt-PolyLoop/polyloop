// Made with Claude.

package com.swent.polyloop.ui.components

import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.swent.polyloop.R
import com.swent.polyloop.resources.C

/**
 * Asks before leaving a form with unsaved changes, the same way on every screen that guards leaving
 * (see [com.swent.polyloop.ui.navigation.GuardLeaving]): "Discard" leaves and the changes are lost,
 * "Keep editing" (or dismissing the dialog) stays.
 *
 * @param title what is asked, e.g. "Discard your changes?".
 * @param text what would be lost.
 */
@Composable
fun DiscardDialog(
    @StringRes title: Int,
    @StringRes text: Int,
    onKeepEditing: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
  AlertDialog(
      onDismissRequest = onKeepEditing,
      title = { Text(stringResource(title)) },
      text = { Text(stringResource(text)) },
      confirmButton = {
        TextButton(onClick = onDiscard, modifier = Modifier.testTag(C.Tag.discard_dialog_confirm)) {
          Text(stringResource(R.string.discard_dialog_discard))
        }
      },
      dismissButton = {
        TextButton(
            onClick = onKeepEditing,
            modifier = Modifier.testTag(C.Tag.discard_dialog_keep_editing),
        ) {
          Text(stringResource(R.string.discard_dialog_keep_editing))
        }
      },
      modifier = modifier.testTag(C.Tag.discard_dialog),
  )
}
