// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.REVIEW_STARS
import com.swent.polyloop.model.profile.Review
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The prompt to rate the other person of a closed or lost rental (Figma frames 13.12 and 13.12b):
 * reads whether the user already rated them, chooses the stars, sends the review, closes the prompt
 * ("Later") and opens it again ("Rate [name]").
 *
 * It is created by [RentalDetailViewModel] and shares its state: it writes only
 * [RentalDetailUiState.reviewPrompt] in [state], so the ViewModel's `uiState` shows each change as
 * soon as it is made.
 *
 * @param rentalId the closed or lost rental whose review is read and sent.
 * @param profileRepository reads whether the user already rated the other person, and sends the
 *   review.
 * @param scope where the reads and the sends run: the ViewModel's `viewModelScope`, so they stop
 *   when the ViewModel is cleared.
 * @param state the ViewModel's state, shared with it.
 */
internal class ReviewPromptController(
    private val rentalId: String,
    private val profileRepository: ProfileRepository,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<RentalDetailUiState>,
) {

  private var reviewRead: Job? = null
  // Set once the review is sent. Not the same as no prompt, which also means not read yet or
  // unreadable: a read that started before the send can still answer "not rated", and must not
  // bring the prompt back.
  private var isReviewSent = false
  // Set when the review could not be read, so it is read again on reconnection; cleared once read.
  private var hasReviewReadFailed = false

  /** Chooses [stars] in the review prompt (see [RentalDetailViewModel.selectReviewStars]). */
  fun select(stars: Int) {
    if (stars !in REVIEW_STARS) return
    updateReviewPrompt { if (it.isSending) it else it.copy(stars = stars) }
  }

  /** Sends the review with the stars chosen (see [RentalDetailViewModel.submitReview]). */
  fun submit() {
    val current = state.value
    if (!current.canSubmitReview) return
    val stars = current.reviewPrompt?.stars ?: return
    updateReviewPrompt { it.copy(isSending = true, failed = false) }
    scope.launch {
      val sent = profileRepository.submitReview(rentalId, stars).isSuccess
      if (sent) {
        isReviewSent = true
        state.update { it.copy(reviewPrompt = null) }
      } else {
        updateReviewPrompt { it.copy(isSending = false, failed = true) }
      }
    }
  }

  /** "Later": closes the review prompt (see [RentalDetailViewModel.closeReviewPrompt]). */
  fun close() {
    if (state.value.reviewPrompt?.isSending != false) return
    updateReviewPrompt { it.copy(isOpen = false, failed = false) }
  }

  /**
   * "Rate [name]": opens the review prompt again (see [RentalDetailViewModel.openReviewPrompt]).
   */
  fun open() {
    updateReviewPrompt { it.copy(isOpen = true) }
  }

  /** Applies [change] to the review prompt, if there is one. */
  private fun updateReviewPrompt(change: (ReviewPrompt) -> ReviewPrompt) {
    state.update { state -> state.copy(reviewPrompt = state.reviewPrompt?.let(change)) }
  }

  /**
   * Reads once whether the user already rated [otherUid] for this closed or lost rental. When they
   * have not, it creates [RentalDetailUiState.reviewPrompt] if there is none yet, and keeps the one
   * a reload carried over (its stars, and closed if "Later" closed it). When they have, it removes
   * the prompt. Only a closed or lost rental needs this, so no other status reads it. The review is
   * read from the server only, so offline, like after any failed read, nothing changes: no prompt
   * on a first read rather than one for a rental the user may have rated already, and the last
   * answer kept on a reload. A failed read is tried again when the phone comes back online. Nothing
   * is read once the review is sent. [RentalDetailViewModel.load] cancels a running read, so an old
   * answer cannot land after a reload.
   */
  fun read(otherUid: String) {
    reviewRead?.cancel()
    if (isReviewSent) return
    reviewRead = scope.launch {
      val review: Review? =
          profileRepository.getReview(otherUid, rentalId).getOrElse {
            hasReviewReadFailed = true
            return@launch
          }
      hasReviewReadFailed = false
      state.update {
        // A review sent while this read ran is not asked for again.
        val isRated = review != null || isReviewSent
        it.copy(reviewPrompt = if (isRated) null else it.reviewPrompt ?: ReviewPrompt())
      }
    }
  }

  /**
   * Reads whether the user already rated [otherUid] again, only if the last read failed: called
   * when the phone comes back online.
   */
  fun readAgainIfFailed(otherUid: String) {
    if (hasReviewReadFailed) read(otherUid)
  }

  /** Cancels a running read and forgets that the last one failed: called by each load. */
  fun onReload() {
    reviewRead?.cancel()
    // The new load reads the review again if the rental is still closed or lost.
    hasReviewReadFailed = false
  }
}
