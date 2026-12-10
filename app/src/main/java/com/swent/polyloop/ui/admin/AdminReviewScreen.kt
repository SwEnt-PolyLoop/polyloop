// Made with Claude.

package com.swent.polyloop.ui.admin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.dispute.AdminReview
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.ConditionPhoto
import com.swent.polyloop.ui.components.ConditionPhotoGroups
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.PhotoViewer
import com.swent.polyloop.ui.components.conditionPhotoLabel
import com.swent.polyloop.ui.dispute.GetBackRow
import com.swent.polyloop.ui.dispute.InlinePercent
import com.swent.polyloop.ui.dispute.ProposalSplitBar
import com.swent.polyloop.ui.dispute.parsePercent
import com.swent.polyloop.ui.theme.PolyLoopTheme

/** What the Admin review screen sends to its ViewModel. */
data class AdminReviewActions(
    val onRetry: () -> Unit = {},
    val onOpen: (rentalId: String) -> Unit = {},
    val onClose: () -> Unit = {},
    val onLenderPercent: (Int) -> Unit = {},
    val onAskApply: () -> Unit = {},
    val onCancelApply: () -> Unit = {},
    val onConfirmApply: () -> Unit = {},
)

/** The Admin review screen, showing the state held by [viewModel]. */
@Composable
fun AdminReviewScreen(viewModel: AdminReviewViewModel, modifier: Modifier = Modifier) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val actions =
      remember(viewModel) {
        AdminReviewActions(
            onRetry = viewModel::retry,
            onOpen = viewModel::open,
            onClose = viewModel::close,
            onLenderPercent = viewModel::setLenderPercent,
            onAskApply = viewModel::askToApply,
            onCancelApply = viewModel::cancelApply,
            onConfirmApply = viewModel::confirmApply,
        )
      }
  AdminReviewContent(uiState, actions, modifier)
}

/**
 * The queue of disputes waiting for an admin, or, once one is opened, its photos and the split
 * editor (see "Admin review" in docs/SCREENS.md). Back on an opened dispute returns to the queue.
 */
@Composable
fun AdminReviewContent(
    uiState: AdminReviewUiState,
    actions: AdminReviewActions,
    modifier: Modifier = Modifier,
) {
  BackHandler(enabled = uiState.selected != null, onBack = actions.onClose)
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.admin_review_screen)
  ) {
    if (!uiState.isOnline) OfflineBanner()
    val selected = uiState.selected
    if (selected == null) Queue(uiState, actions) else Detail(selected, uiState, actions)
  }
  if (uiState.isConfirming) ConfirmDialog(uiState, actions)
}

@Composable
private fun Queue(uiState: AdminReviewUiState, actions: AdminReviewActions) {
  Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
    when {
      uiState.isLoading && uiState.reviews.isEmpty() ->
          CircularProgressIndicator(
              modifier = Modifier.align(Alignment.Center).testTag(C.Tag.admin_review_loading)
          )
      uiState.loadFailed && uiState.reviews.isEmpty() ->
          Column(
              modifier = Modifier.align(Alignment.Center),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
                text = stringResource(R.string.admin_review_error),
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(C.Tag.admin_review_error),
            )
            Button(
                onClick = actions.onRetry,
                modifier = Modifier.testTag(C.Tag.admin_review_retry_button),
            ) {
              Text(stringResource(R.string.admin_review_retry))
            }
          }
      uiState.reviews.isEmpty() ->
          Text(
              text = stringResource(R.string.admin_review_empty),
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.align(Alignment.Center).testTag(C.Tag.admin_review_empty),
          )
      else ->
          LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(uiState.reviews, key = { it.rentalId }) { review ->
              QueueRow(review, onClick = { actions.onOpen(review.rentalId) })
            }
          }
    }
  }
}

@Composable
private fun QueueRow(review: AdminReview, onClick: () -> Unit) {
  Card(
      modifier =
          Modifier.fillMaxWidth()
              .clickable(onClick = onClick)
              .testTag(C.Tag.admin_review_row_ + review.rentalId)
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
          text = titleOf(review),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
      )
      Text(
          text = stringResource(R.string.admin_review_deposit, review.deposit),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun titleOf(review: AdminReview): String =
    review.itemTitle.ifBlank { stringResource(R.string.admin_review_untitled) }

@Composable
private fun Detail(review: AdminReview, uiState: AdminReviewUiState, actions: AdminReviewActions) {
  var viewed by remember(review.rentalId) { mutableStateOf<String?>(null) }
  Column(
      modifier =
          Modifier.fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(16.dp)
              .testTag(C.Tag.admin_review_detail),
      verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(
          onClick = actions.onClose,
          enabled = !uiState.isApplying,
          modifier = Modifier.testTag(C.Tag.admin_review_back_button),
      ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.admin_review_back),
        )
      }
      Column {
        Text(
            text = titleOf(review),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(C.Tag.admin_review_title),
        )
        Text(
            text = stringResource(R.string.admin_review_deposit, review.deposit),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(C.Tag.admin_review_deposit),
        )
      }
    }
    ConditionPhotoGroups(
        photos = review.photos.map { ConditionPhoto(it.phase, it.role, it.url) },
        onPhoto = { viewed = it.url },
    )
    SplitEditor(uiState, actions)
  }
  // The day each photo was taken is not given to the admin: the label is the phase alone.
  review.photos
      .find { it.url == viewed }
      ?.let {
        PhotoViewer(it.url, conditionPhotoLabel(it.phase, null), onClose = { viewed = null })
      }
}

/**
 * The split editor: the bar and a percent field for each party (the other follows), what each gets
 * in PolyPoints, and "Apply split". Nothing is set until the admin moves the bar or types a share.
 */
@Composable
private fun SplitEditor(uiState: AdminReviewUiState, actions: AdminReviewActions) {
  // A field the admin emptied, until they type a number or leave it; null shows the split.
  var lenderTyped by rememberSaveable(uiState.selected?.rentalId) { mutableStateOf<String?>(null) }
  var borrowerTyped by
      rememberSaveable(uiState.selected?.rentalId) { mutableStateOf<String?>(null) }
  val percent = uiState.lenderPercent
  fun move(lenderPercent: Int) {
    lenderTyped = null
    borrowerTyped = null
    actions.onLenderPercent(lenderPercent)
  }
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
        text = stringResource(R.string.admin_review_split),
        style = MaterialTheme.typography.titleMedium,
    )
    ProposalSplitBar(lenderPercent = percent ?: HALF, onLenderPercent = ::move)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      InlinePercent(
          label = stringResource(R.string.dispute_lender),
          description = stringResource(R.string.dispute_lender_share_description),
          text = lenderTyped ?: percent?.toString().orEmpty(),
          onText = { if (it.isEmpty()) lenderTyped = "" else move(it.toInt()) },
          onBlur = { lenderTyped = null },
          modifier = Modifier.testTag(C.Tag.dispute_split_lender_field),
      )
      InlinePercent(
          label = stringResource(R.string.dispute_borrower),
          description = stringResource(R.string.dispute_borrower_share_description),
          text = borrowerTyped ?: percent?.let { "${100 - it}" }.orEmpty(),
          onText = { typed ->
            if (typed.isEmpty()) borrowerTyped = "" else parsePercent(typed)?.let { move(100 - it) }
          },
          onBlur = { borrowerTyped = null },
          modifier = Modifier.testTag(C.Tag.dispute_split_borrower_field),
      )
    }
    GetBackRow(
        label = stringResource(R.string.admin_review_lender_gets),
        amount = uiState.lenderGets,
        modifier = Modifier.testTag(C.Tag.admin_review_lender_gets),
    )
    GetBackRow(
        label = stringResource(R.string.admin_review_borrower_gets),
        amount = uiState.borrowerGets,
        modifier = Modifier.testTag(C.Tag.admin_review_borrower_gets),
    )
    uiState.applyError?.let { error ->
      Text(
          text =
              stringResource(
                  if (error == ApplyError.ALREADY_DECIDED) R.string.admin_review_already_decided
                  else R.string.admin_review_failed
              ),
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.testTag(C.Tag.admin_review_apply_error),
      )
    }
    Button(
        onClick = actions.onAskApply,
        enabled = uiState.canApply && lenderTyped != "" && borrowerTyped != "",
        modifier = Modifier.fillMaxWidth().testTag(C.Tag.admin_review_apply_button),
    ) {
      if (uiState.isApplying) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            color = MaterialTheme.colorScheme.onPrimary,
            strokeWidth = 2.dp,
        )
      } else {
        Text(stringResource(R.string.admin_review_apply))
      }
    }
    if (!uiState.isOnline) {
      Text(
          text = stringResource(R.string.admin_review_offline),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.admin_review_offline_hint),
      )
    }
  }
}

@Composable
private fun ConfirmDialog(uiState: AdminReviewUiState, actions: AdminReviewActions) {
  AlertDialog(
      onDismissRequest = actions.onCancelApply,
      title = { Text(stringResource(R.string.admin_review_confirm_title)) },
      text = {
        Text(
            stringResource(
                R.string.admin_review_confirm_text,
                uiState.lenderGets ?: 0,
                uiState.borrowerGets ?: 0,
            )
        )
      },
      confirmButton = {
        TextButton(
            onClick = actions.onConfirmApply,
            enabled = uiState.canApply,
            modifier = Modifier.testTag(C.Tag.admin_review_confirm_button),
        ) {
          Text(stringResource(R.string.admin_review_confirm))
        }
      },
      dismissButton = {
        TextButton(
            onClick = actions.onCancelApply,
            modifier = Modifier.testTag(C.Tag.admin_review_cancel_button),
        ) {
          Text(stringResource(R.string.admin_review_cancel))
        }
      },
      modifier = Modifier.testTag(C.Tag.admin_review_confirm_dialog),
  )
}

/** Where the bar sits before the admin sets a split. */
private const val HALF = 50

@Preview(showBackground = true)
@Composable
private fun AdminReviewQueuePreview() {
  PolyLoopTheme {
    AdminReviewContent(
        AdminReviewUiState(
            reviews =
                listOf(
                    AdminReview("tent", "Camping tent", 43, emptyList()),
                    AdminReview("pump", "Bike pump", 20, emptyList()),
                ),
            isLoading = false,
        ),
        AdminReviewActions(),
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun AdminReviewDetailPreview() {
  val review = AdminReview("tent", "Camping tent", 33, emptyList())
  PolyLoopTheme {
    AdminReviewContent(
        AdminReviewUiState(
            reviews = listOf(review),
            isLoading = false,
            selected = review,
            lenderPercent = 50,
        ),
        AdminReviewActions(),
    )
  }
}
