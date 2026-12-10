// Made with Claude.

package com.swent.polyloop.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.dispute.AdminReview
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.dispute.StageChangedException
import com.swent.polyloop.ui.dispute.splitDeposit
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the admin's decision was not applied. */
enum class ApplyError {
  /** Another admin decided the dispute first; nothing was applied. */
  ALREADY_DECIDED,
  /** It could not be sent, or the server refused it for another reason. */
  FAILED,
}

/**
 * The Admin review screen: the queue of disputes waiting for an admin, and, once one is opened, its
 * photos and the split the admin is setting.
 *
 * @property reviews the queue, oldest first, as last read.
 * @property isLoading whether the queue is being read.
 * @property loadFailed whether the last read failed.
 * @property selected the dispute opened in the detail view, or null on the queue.
 * @property lenderPercent the lender's share the admin set, or null until they set one.
 * @property isConfirming whether the confirmation of "Apply split" is shown.
 * @property isApplying whether the decision is being sent.
 * @property applyError why the last decision was not applied, or null.
 * @property isOnline whether the phone is online; sending is disabled offline.
 */
data class AdminReviewUiState(
    val reviews: List<AdminReview> = emptyList(),
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val selected: AdminReview? = null,
    val lenderPercent: Int? = null,
    val isConfirming: Boolean = false,
    val isApplying: Boolean = false,
    val applyError: ApplyError? = null,
    val isOnline: Boolean = true,
) {
  /** Whether "Apply split" can be pressed: a split is set, nothing is sent, and online. */
  val canApply: Boolean
    get() =
        selected != null &&
            lenderPercent != null &&
            !isApplying &&
            isOnline &&
            applyError != ApplyError.ALREADY_DECIDED

  /** What the lender gets of the opened dispute's deposit, or null until a split is set. */
  val lenderGets: Int?
    get() = share(toLender = true)

  /** What the borrower gets of the opened dispute's deposit, or null until a split is set. */
  val borrowerGets: Int?
    get() = share(toLender = false)

  private fun share(toLender: Boolean): Int? {
    val deposit = selected?.deposit ?: return null
    val percent = lenderPercent ?: return null
    return splitDeposit(deposit, percent, toLender)
  }
}

/**
 * The Admin review screen's state (see "Admin review" in docs/SCREENS.md). The queue is read when
 * the ViewModel is created, again after each decision and on [retry]; it does not update by itself.
 * Each decision goes through [DisputeRepository.applyAdminDecision], behind a confirmation.
 */
class AdminReviewViewModel(
    private val disputeRepository: DisputeRepository,
    connectivityRepository: ConnectivityRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AdminReviewUiState())
  val uiState: StateFlow<AdminReviewUiState> = _uiState.asStateFlow()

  private var loadJob: Job? = null

  init {
    viewModelScope.launch {
      connectivityRepository.isOnline.collect { online ->
        _uiState.update { it.copy(isOnline = online) }
      }
    }
    load()
  }

  /** Reads the queue again, e.g. after it failed to load. */
  fun retry() = load()

  /** Opens the dispute of [rentalId] from the queue, with no split set. */
  fun open(rentalId: String) {
    val review = _uiState.value.reviews.firstOrNull { it.rentalId == rentalId } ?: return
    _uiState.update {
      it.copy(selected = review, lenderPercent = null, isConfirming = false, applyError = null)
    }
  }

  /** Goes back to the queue, unless a decision is being sent. */
  fun close() {
    if (_uiState.value.isApplying) return
    _uiState.update {
      it.copy(selected = null, lenderPercent = null, isConfirming = false, applyError = null)
    }
  }

  /** Sets the lender's share to [lenderPercent], kept from 0 to 100. */
  fun setLenderPercent(lenderPercent: Int) {
    _uiState.update { it.copy(lenderPercent = lenderPercent.coerceIn(0, 100)) }
  }

  /** Shows the confirmation of "Apply split", if it can be pressed. */
  fun askToApply() {
    if (_uiState.value.canApply) _uiState.update { it.copy(isConfirming = true) }
  }

  /** Closes the confirmation without applying anything. */
  fun cancelApply() {
    _uiState.update { it.copy(isConfirming = false) }
  }

  /**
   * Applies the split once confirmed. On success, the decided dispute leaves the queue at once,
   * even if the reload that follows fails, and the queue opens again. If another admin decided the
   * dispute first, the detail stays with [ApplyError.ALREADY_DECIDED] and the queue is read again;
   * any other failure keeps the split, so it can be sent again.
   */
  fun confirmApply() {
    val state = _uiState.value
    val review = state.selected
    val percent = state.lenderPercent
    if (!state.canApply || review == null || percent == null) return
    _uiState.update { it.copy(isConfirming = false, isApplying = true, applyError = null) }
    viewModelScope.launch {
      val error = disputeRepository.applyAdminDecision(review.rentalId, percent).exceptionOrNull()
      _uiState.update {
        when {
          error == null ->
              it.copy(
                  reviews = it.reviews.filterNot { r -> r.rentalId == review.rentalId },
                  isApplying = false,
                  selected = null,
                  lenderPercent = null,
              )
          error is StageChangedException ->
              it.copy(isApplying = false, applyError = ApplyError.ALREADY_DECIDED)
          else -> it.copy(isApplying = false, applyError = ApplyError.FAILED)
        }
      }
      if (error == null || error is StageChangedException) load()
    }
  }

  private fun load() {
    loadJob?.cancel()
    _uiState.update { it.copy(isLoading = true, loadFailed = false) }
    loadJob = viewModelScope.launch {
      val result = disputeRepository.getAdminReviews()
      _uiState.update { state ->
        result.fold(
            onSuccess = { state.copy(reviews = it, isLoading = false, loadFailed = false) },
            onFailure = { state.copy(isLoading = false, loadFailed = true) },
        )
      }
    }
  }

  /** Creates the ViewModel with the app's repositories. */
  class Factory(
      private val disputeRepository: DisputeRepository,
      private val connectivityRepository: ConnectivityRepository,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(AdminReviewViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return AdminReviewViewModel(disputeRepository, connectivityRepository) as T
    }
  }
}
