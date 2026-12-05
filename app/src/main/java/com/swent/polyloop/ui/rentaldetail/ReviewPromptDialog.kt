// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.swent.polyloop.R
import com.swent.polyloop.model.profile.REVIEW_STARS
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ProfileAvatar
import com.swent.polyloop.ui.theme.StarGold
import com.swent.polyloop.ui.theme.StarPale

/**
 * The prompt to rate the other person of a closed or lost rental (Figma frames 13.12 and 13.12b):
 * their initial, "How was renting from [Lender]?" for the borrower or "How was lending to
 * [Borrower]?" for the lender, the item's [itemTitle] with "rental closed", or "item lost" when
 * [isLost], 5 stars, "Later" and "Submit". A blank [name] reads as "the lender" or "the borrower".
 * A star calls [onStarClick] with its number. "Submit" calls [onSubmit] and is enabled only when
 * [canSubmit]. While [ReviewPrompt.isSending], it shows a spinner, every button and star is
 * disabled, and Back or a tap outside does nothing; otherwise "Later", Back and a tap outside call
 * [onLater]. A failed send shows an error above the buttons.
 */
@Composable
internal fun ReviewPromptDialog(
    prompt: ReviewPrompt,
    isLender: Boolean,
    name: String,
    itemTitle: String,
    isLost: Boolean,
    canSubmit: Boolean,
    onStarClick: (stars: Int) -> Unit,
    onSubmit: () -> Unit,
    onLater: () -> Unit,
) {
  val isSending = prompt.isSending
  Dialog(
      onDismissRequest = onLater,
      properties =
          DialogProperties(dismissOnBackPress = !isSending, dismissOnClickOutside = !isSending),
  ) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().testTag(C.Tag.rental_detail_review_dialog),
    ) {
      Column(
          modifier = Modifier.padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // The other person has no photo on Rental detail, so the avatar shows their initial.
        ProfileAvatar(
            photo = "",
            name = name,
            size = 64.dp,
            initialStyle = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text =
                stringResource(
                    if (isLender) R.string.rental_detail_review_title_lender
                    else R.string.rental_detail_review_title_borrower,
                    reviewName(name, isLender),
                ),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag(C.Tag.rental_detail_review_title),
        )
        Text(
            text =
                stringResource(
                    if (isLost) R.string.rental_detail_review_lost
                    else R.string.rental_detail_review_closed,
                    itemTitle,
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag(C.Tag.rental_detail_review_item),
        )
        StarRow(stars = prompt.stars, enabled = !isSending, onStarClick = onStarClick)
        if (prompt.failed) {
          Text(
              text = stringResource(R.string.rental_detail_review_error),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
              textAlign = TextAlign.Center,
              modifier = Modifier.testTag(C.Tag.rental_detail_review_error),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          OutlinedButton(
              onClick = onLater,
              enabled = !isSending,
              modifier = Modifier.testTag(C.Tag.rental_detail_review_later),
          ) {
            Text(stringResource(R.string.rental_detail_review_later), fontWeight = FontWeight.Bold)
          }
          Button(
              onClick = onSubmit,
              enabled = canSubmit,
              modifier = Modifier.testTag(C.Tag.rental_detail_review_submit),
          ) {
            if (isSending) {
              CircularProgressIndicator(
                  color = LocalContentColor.current,
                  strokeWidth = 2.dp,
                  modifier =
                      Modifier.size(ButtonDefaults.IconSize)
                          .testTag(C.Tag.rental_detail_review_sending),
              )
            } else {
              Text(
                  stringResource(R.string.rental_detail_review_submit),
                  fontWeight = FontWeight.Bold,
              )
            }
          }
        }
      }
    }
  }
}

/**
 * The 5 stars, the first [stars] of them gold. Each one, read out as "3 stars", gives its number to
 * [onStarClick] and is marked selected when it is gold. Disabled unless [enabled]; the stars keep
 * their colours, so the choice stays visible while it is sent.
 */
@Composable
private fun StarRow(stars: Int, enabled: Boolean, onStarClick: (Int) -> Unit) {
  Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
    for (star in REVIEW_STARS) {
      val isChosen = star <= stars
      IconButton(
          onClick = { onStarClick(star) },
          enabled = enabled,
          modifier =
              Modifier.size(40.dp)
                  .semantics { selected = isChosen }
                  .testTag(C.Tag.rentalDetailReviewStar(star)),
      ) {
        Icon(
            Icons.Default.Star,
            contentDescription =
                pluralStringResource(R.plurals.rental_detail_review_star, star, star),
            tint = if (isChosen) StarGold else StarPale,
            modifier = Modifier.size(34.dp),
        )
      }
    }
  }
}

/**
 * The other person's [name] as the review prompt and "Rate [name]" write it, or "the lender" (for
 * the borrower) or "the borrower" (for the lender) when it is blank.
 */
@Composable
internal fun reviewName(name: String, isLender: Boolean): String = name.ifBlank {
  stringResource(
      if (isLender) R.string.rental_detail_review_unknown_borrower
      else R.string.rental_detail_review_unknown_lender
  )
}
