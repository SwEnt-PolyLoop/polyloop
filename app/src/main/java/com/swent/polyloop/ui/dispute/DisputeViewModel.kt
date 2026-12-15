// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.connectivity.UNREACHABLE_AFTER_MS
import com.swent.polyloop.model.connectivity.onlineFor
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.LlmProposal
import com.swent.polyloop.model.dispute.LlmProposalChangedException
import com.swent.polyloop.model.dispute.LlmProposalStatus
import com.swent.polyloop.model.dispute.PhotoRole
import com.swent.polyloop.model.dispute.ProposalChangedException
import com.swent.polyloop.model.dispute.StageChangedException
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.handover.HandoverRepository
import com.swent.polyloop.model.handover.RentalPhotos
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.ui.components.ConditionPhoto
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One proposed split, ready to display.
 *
 * @property byMe true when the signed-in user sent it.
 * @property lenderPercent the percentage of the deposit that goes to the lender.
 */
data class ProposalRow(val byMe: Boolean, val lenderPercent: Int, val createdAt: Instant) {
  /** The percentage of the deposit that goes back to the borrower. */
  val borrowerPercent: Int
    get() = 100 - lenderPercent
}

/**
 * The LLM proposal, ready to display.
 *
 * @property lenderPercent the percentage of the deposit proposed for the lender, set only when
 *   [status] is [LlmProposalStatus.READY].
 * @property reasoning why the LLM proposes that split; "" unless [status] is
 *   [LlmProposalStatus.READY].
 * @property canRetry true when it failed and the parties can ask the LLM again.
 */
data class LlmProposalRow(
    val status: LlmProposalStatus,
    val attempt: Int,
    val lenderPercent: Int? = null,
    val reasoning: String = "",
    val acceptedByMe: Boolean = false,
    val acceptedByOther: Boolean = false,
    val canRetry: Boolean = false,
) {
  /** The percentage of the deposit proposed for the borrower, or null until it is ready. */
  val borrowerPercent: Int?
    get() = lenderPercent?.let { 100 - it }

  /**
   * True when the proposal is ready and carries a split. A ready one without a split, which no
   * Cloud Function writes, is shown as failed with no retry, so nobody accepts a split they never
   * saw.
   */
  val hasSplit: Boolean
    get() = status == LlmProposalStatus.READY && lenderPercent != null
}

/** What the user tried and could not do; the screen shows it next to the part concerned. */
enum class DisputeActionError {
  /** The proposal could not be sent. */
  PROPOSE,
  /** The proposal could not be accepted. */
  ACCEPT,
  /** The proposal changed just before the user accepted it, so nothing was accepted. */
  PROPOSAL_CHANGED,
  /** The dispute could not be moved on to the next stage. */
  ESCALATE,
  /** The LLM proposal could not be accepted. */
  LLM_ACCEPT,
  /**
   * The LLM proposal changed just before the user accepted or rejected it, so nothing was sent on.
   */
  LLM_PROPOSAL_CHANGED,
  /** The LLM proposal could not be rejected. */
  LLM_REJECT,
  /** The LLM could not be asked again. */
  LLM_RETRY,
}

/**
 * Both parties' pickup and return photos, shown as evidence.
 *
 * @property photos the photos taken by the lender or the borrower; one taken by anyone else is left
 *   out.
 * @property isLoading true until a list is given, unless [loadFailed]; offline,
 *   [unavailableOffline] takes precedence.
 * @property loadFailed true when they could not be read (e.g. the rules refused), or when no list
 *   came after the phone was online for [UNREACHABLE_AFTER_MS] (the server is not answering; a list
 *   that arrives later replaces it); a retry loads them again.
 * @property unavailableOffline true while offline with no list given, since the phone has no copy
 *   of them; they load once back online.
 * @property mayBeIncomplete true while [photos] are the phone's copy, not confirmed by the server,
 *   so some may be missing: at once offline, after a second online, then until the server confirms
 *   them.
 */
data class EvidenceState(
    val photos: List<ConditionPhoto> = emptyList(),
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val unavailableOffline: Boolean = false,
    val mayBeIncomplete: Boolean = false,
)

/** How the dispute moved on to its current stage while the screen was open. */
enum class EscalationNotice {
  /** The other person escalated it. */
  BY_OTHER,
  /** It escalated by itself, at the end of the time left. */
  AUTOMATIC,
}

/**
 * State of the Dispute screen.
 *
 * [history] holds every proposal, newest first; the first one is the proposal on the table.
 * [otherPersonName] is "" when the name is missing; the screen then shows a placeholder.
 * [daysUntilEscalation] is the number of days, rounded up, before the dispute moves on to the next
 * stage on its own, kept up to date while the screen is shown; 0 once it has passed, and after
 * direct settlement or once settled, where it never moves on by itself; null in direct settlement
 * when the dispute has no [Dispute.escalatesAt], so it never moves on by itself. [loadFailed] is
 * true when the dispute cannot be loaded (or nobody is signed in, or the user does not take part in
 * the rental) and nothing was shown yet, and offline the screen shows the offline state instead, as
 * the dispute loads again by itself once the phone is back online; [refreshFailed] is true when it
 * could not be loaded again after it was shown, which keeps the last state on screen.
 * [isUnreachable] is true when no dispute is known yet after the phone has been online for
 * [UNREACHABLE_AFTER_MS], with no error: the server is not answering although the phone reports a
 * connection (captive Wi-Fi, a router without internet). A dispute that arrives later replaces it,
 * and it is never set once a dispute is shown. The wait restarts on retry and each time the phone
 * comes back online. [actionError] is what the last proposal, acceptance or escalation could not
 * do; the next action, opening the split editor, a new stage or an agreement clears it, since the
 * action it names then no longer applies. [draftLenderPercent] is the split the user is editing, as
 * the lender's percentage, or null when the editor is closed. [isConfirmingEscalation] is true
 * while the user is asked to confirm moving the dispute on to the LLM proposal.
 *
 * [deposit] is what is left of the rental's deposit after its late fees, never below 0: the amount
 * a split shares out, as the server settles it. It is null while it is not known: before the rental
 * is read, or when the rental has no deposit, since an accepted deposit is at least 1 PP (0 left
 * after late fees is known). [afterLateFees] is true when late fees were taken from it, so the
 * header says why it is below the deposit agreed.
 *
 * [llmProposal] is the LLM proposal while the dispute is in [DisputeStage.LLM_PROPOSAL], with who
 * accepted it, and null at the other stages. [isConfirmingReject] is true while the user is asked
 * to confirm rejecting it, which sends the dispute to admin review.
 *
 * [adminDecisionLenderPercent] is the lender's share decided by an admin once a dispute in
 * [DisputeStage.ADMIN_REVIEW] is settled, or null while waiting for an admin, at other stages, or
 * if the stored decision is missing or malformed.
 *
 * [evidence] holds both parties' condition photos, loaded once the rental is read.
 *
 * What the other person did while the screen is open, never what the user did or what was there
 * when the screen opened: [offerUpdated] is true when they sent a new proposal, until the user
 * opens the split editor or sends something, or the dispute leaves direct settlement;
 * [acceptedByOther] is true once they accepted the user's proposal, until the screen is opened
 * again; and [escalationNotice] says how the dispute moved on to its current stage, until it moves
 * on again (null when the user moved it on).
 */
data class DisputeUiState(
    val itemTitle: String = "",
    val otherPersonName: String = "",
    val isLender: Boolean = false,
    val deposit: Int? = null,
    val afterLateFees: Boolean = false,
    val stage: DisputeStage = DisputeStage.SETTLE,
    val history: List<ProposalRow> = emptyList(),
    val isSettled: Boolean = false,
    val daysUntilEscalation: Int? = 0,
    val isOnline: Boolean = true,
    val isSending: Boolean = false,
    val draftLenderPercent: Int? = null,
    val isConfirmingEscalation: Boolean = false,
    val offerUpdated: Boolean = false,
    val acceptedByOther: Boolean = false,
    val escalationNotice: EscalationNotice? = null,
    val llmProposal: LlmProposalRow? = null,
    val adminDecisionLenderPercent: Int? = null,
    val isConfirmingReject: Boolean = false,
    val evidence: EvidenceState = EvidenceState(),
    val actionError: DisputeActionError? = null,
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val refreshFailed: Boolean = false,
    val isUnreachable: Boolean = false,
) {
  /** The proposal on the table, or null when nobody has proposed yet. */
  val latestProposal: ProposalRow?
    get() = history.firstOrNull()

  /**
   * What the user would get back from the deposit if [latestProposal] were applied, in PolyPoints,
   * or null without a proposal or while [deposit] is not known. See [splitDeposit].
   */
  val youGetBack: Int?
    get() = latestProposal?.let { shareOf(it.lenderPercent, isLender) }

  /** True when the user can send a proposal: loaded, online, not sending, still settling. */
  val canPropose: Boolean
    get() = isLoaded && isOnline && !isSending && !isSettled && stage == DisputeStage.SETTLE

  /** True while the user edits a split. */
  val isEditing: Boolean
    get() = draftLenderPercent != null

  /**
   * What the user would get back if the draft were applied, in PolyPoints, or null while [deposit]
   * is not known.
   */
  val draftGetBack: Int?
    get() = draftLenderPercent?.let { shareOf(it, isLender) }

  /** True when the draft can be sent: the user can propose and it is not the split on the table. */
  val canSend: Boolean
    get() =
        canPropose &&
            draftLenderPercent != null &&
            draftLenderPercent != latestProposal?.lenderPercent

  /** True when the user can accept the proposal on the table: it exists and is the other's. */
  val canAccept: Boolean
    get() = canPropose && latestProposal?.byMe == false

  /**
   * True when the screen says the other person updated their offer: not when the user's acceptance
   * failed because of it, whose error already says so.
   */
  val showsOfferUpdated: Boolean
    get() = offerUpdated && actionError != DisputeActionError.PROPOSAL_CHANGED

  /**
   * True when the user can move the dispute on to the LLM proposal: loaded, online, not sending,
   * unsettled, and in direct settlement, the only stage that can be escalated.
   */
  val canEscalate: Boolean
    get() = canPropose

  /**
   * What the lender would get from the deposit if the LLM proposal were applied, in PolyPoints, or
   * null until it is ready or while [deposit] is not known. See [splitDeposit].
   */
  val llmLenderGets: Int?
    get() = llmProposal?.lenderPercent?.let { shareOf(it, toLender = true) }

  /** What the borrower would get back if the LLM proposal were applied; see [llmLenderGets]. */
  val llmBorrowerGets: Int?
    get() = llmProposal?.lenderPercent?.let { shareOf(it, toLender = false) }

  /**
   * The borrower's share of the deposit in percent from the admin's decision, or null until an
   * admin decides (or when the stored decision has no valid split).
   */
  val adminDecisionBorrowerPercent: Int?
    get() = adminDecisionLenderPercent?.let { 100 - it }

  /**
   * What the lender gets from the deposit under the admin's decision, in PolyPoints, or null until
   * an admin decides or while [deposit] is not known. See [splitDeposit].
   */
  val adminLenderGets: Int?
    get() = adminDecisionLenderPercent?.let { shareOf(it, toLender = true) }

  /** What the borrower gets back under the admin's decision; see [adminLenderGets]. */
  val adminBorrowerGets: Int?
    get() = adminDecisionLenderPercent?.let { shareOf(it, toLender = false) }

  /** True when the user can accept the LLM proposal: it is ready and they have not accepted it. */
  val canAcceptLlm: Boolean
    get() = canAnswerLlm && llmProposal?.hasSplit == true && !llmProposal.acceptedByMe

  /**
   * True when the user can reject the LLM proposal: ready (even once accepted) or failed, the way
   * to admin review once no attempt is left.
   */
  val canRejectLlm: Boolean
    get() = canAnswerLlm && llmProposal?.status != LlmProposalStatus.PENDING

  /** True when the user can ask the LLM again: it failed and attempts are left. */
  val canRetryLlm: Boolean
    get() = canAnswerLlm && llmProposal?.canRetry == true

  /**
   * True when the user can answer the LLM proposal: loaded, online, not sending, unsettled, and in
   * [DisputeStage.LLM_PROPOSAL] with a proposal.
   */
  private val canAnswerLlm: Boolean
    get() =
        isLoaded &&
            isOnline &&
            !isSending &&
            !isSettled &&
            stage == DisputeStage.LLM_PROPOSAL &&
            llmProposal != null

  /** The share of [deposit] given by [splitDeposit], or null while [deposit] is not known. */
  private fun shareOf(lenderPercent: Int, toLender: Boolean): Int? = deposit?.let {
    splitDeposit(it, lenderPercent, toLender)
  }

  /** True once a dispute is shown: not while it first loads, nor when that load failed. */
  private val isLoaded: Boolean
    get() = !isLoading && !loadFailed
}

/**
 * The share of a [deposit] that goes to the lender (if [toLender]) or to the borrower when the
 * lender gets [lenderPercent] percent, in whole PolyPoints.
 *
 * The borrower's share is rounded down and the lender gets the rest, so the two shares always add
 * up to the deposit: 33 PP at 50% gives 16 PP to the borrower and 17 PP to the lender. The Cloud
 * Function that applies a split must round the same way (see "Disputes" in ARCHITECTURE.md).
 */
internal fun splitDeposit(deposit: Int, lenderPercent: Int, toLender: Boolean): Int {
  val borrower = deposit * (100 - lenderPercent) / 100
  return if (toLender) deposit - borrower else borrower
}

/**
 * The dispute of one rental, live, as seen by the signed-in user, who takes part in the rental as
 * lender or borrower. [clock] gives the current time, to count the days left before escalation.
 */
class DisputeViewModel(
    private val rentalId: String,
    private val disputeRepository: DisputeRepository,
    private val rentalRepository: RentalRepository,
    private val handoverRepository: HandoverRepository,
    private val authRepository: AuthRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val clock: () -> Instant = { Instant.now() },
) : ViewModel() {

  private val _uiState = MutableStateFlow(DisputeUiState())
  val uiState: StateFlow<DisputeUiState> = _uiState.asStateFlow()

  private var observing: Job? = null

  /** Keeps [DisputeUiState.daysUntilEscalation] up to date while the screen is shown. */
  private var ticking: Job? = null

  /** The last dispute shown, or null until one is loaded. */
  private var shown: Dispute? = null

  /** The other participant of the rental, once it is read. */
  private var otherUid: String? = null

  /** The rental, once it is read: its lender and borrower sort the evidence photos. */
  private var rental: Rental? = null

  /** Collects the evidence photos while the dispute is in direct settlement. */
  private var evidenceJob: Job? = null

  init {
    viewModelScope.launch {
      connectivityRepository.isOnline.collect { online ->
        val backOnline = online && !_uiState.value.isOnline
        _uiState.update { it.copy(isOnline = online) }
        // A failed load, usually a rental the phone never read while offline, is tried again by
        // itself once the phone is back online; any other failure just fails again.
        if (backOnline && shown == null && _uiState.value.loadFailed) observe()
      }
    }
    observe()
  }

  /**
   * Loads the dispute again, e.g. after an error, and starts the wait for the server again. Leaves
   * the evidence photos as they are.
   */
  fun retry() = observe()

  /**
   * Loads the evidence photos again, e.g. after an error. Does nothing outside direct settlement,
   * where they are not shown.
   */
  fun retryEvidence() {
    if (shown?.stage == DisputeStage.SETTLE) observeEvidence()
  }

  /**
   * Opens the split editor on the proposal on the table, or on 50/50 without one. Does nothing
   * unless [DisputeUiState.canPropose].
   */
  fun startEditing() {
    if (!_uiState.value.canPropose) return
    _uiState.update {
      it.copy(
          draftLenderPercent = it.latestProposal?.lenderPercent ?: 50,
          actionError = null,
          offerUpdated = false,
      )
    }
  }

  /** Moves the draft to [lenderPercent] percent for the lender, kept between 0 and 100. */
  fun setDraft(lenderPercent: Int) = _uiState.update {
    if (it.isEditing) it.copy(draftLenderPercent = lenderPercent.coerceIn(0, 100)) else it
  }

  /**
   * Closes the split editor without sending the draft, and drops the error of a proposal that
   * failed, which no longer applies once the draft is gone. Does nothing while a proposal is being
   * sent, so the editor stays open to show whether it went through.
   */
  fun cancelEditing() {
    if (_uiState.value.isSending) return
    _uiState.update {
      it.copy(
          draftLenderPercent = null,
          actionError = it.actionError.takeUnless { error -> error == DisputeActionError.PROPOSE },
      )
    }
  }

  /**
   * Sends the draft as a first proposal, a counter-proposal or an update of the user's own. The
   * editor closes once the proposal goes through, and stays open with the draft if it fails, so the
   * user can send it again. Does nothing unless [DisputeUiState.canSend], so the split already on
   * the table is never sent again.
   */
  fun sendDraft() {
    val draft = _uiState.value.draftLenderPercent
    if (!_uiState.value.canSend || draft == null) return
    send(DisputeActionError.PROPOSE, closesEditor = true) {
      disputeRepository.propose(rentalId, draft)
    }
  }

  /** Accepts the other person's proposal. Does nothing unless [DisputeUiState.canAccept]. */
  fun accept() {
    val seen = _uiState.value.latestProposal
    if (!_uiState.value.canAccept || seen == null) return
    send(DisputeActionError.ACCEPT) { disputeRepository.accept(rentalId, seen.lenderPercent) }
  }

  /**
   * Asks the user to confirm moving the dispute on to the LLM proposal. Does nothing unless
   * [DisputeUiState.canEscalate].
   */
  fun askEscalate() {
    if (!_uiState.value.canEscalate) return
    _uiState.update { it.copy(isConfirmingEscalation = true) }
  }

  /** Closes the confirmation without escalating. */
  fun dismissEscalate() = _uiState.update { it.copy(isConfirmingEscalation = false) }

  /**
   * Closes the confirmation and moves the dispute on to the LLM proposal. Does nothing else unless
   * the confirmation is still open (a new stage closes it) and [DisputeUiState.canEscalate]. If the
   * dispute already moved on meanwhile, nothing changes and no error is shown: the new stage and
   * its notice are shown instead, after loading the dispute again if it could not be refreshed.
   */
  fun escalate() {
    val confirmed = _uiState.value.isConfirmingEscalation
    dismissEscalate()
    if (!confirmed || !_uiState.value.canEscalate) return
    send(DisputeActionError.ESCALATE) { disputeRepository.escalate(rentalId) }
  }

  /**
   * Accepts the LLM proposal on the attempt the user sees. Does nothing unless
   * [DisputeUiState.canAcceptLlm].
   */
  fun acceptLlm() {
    val seen = _uiState.value.llmProposal
    if (!_uiState.value.canAcceptLlm || seen == null) return
    send(DisputeActionError.LLM_ACCEPT) {
      disputeRepository.acceptLlmProposal(rentalId, seen.attempt)
    }
  }

  /**
   * Asks the user to confirm rejecting the LLM proposal. Does nothing unless
   * [DisputeUiState.canRejectLlm].
   */
  fun askReject() {
    if (!_uiState.value.canRejectLlm) return
    _uiState.update { it.copy(isConfirmingReject = true) }
  }

  /** Closes the confirmation without rejecting. */
  fun dismissReject() = _uiState.update { it.copy(isConfirmingReject = false) }

  /**
   * Closes the confirmation and rejects the LLM proposal, which sends the dispute to admin review.
   * Does nothing else unless the confirmation is still open (a new stage or LLM proposal closes it)
   * and [DisputeUiState.canRejectLlm]. If a new attempt reached the server but not yet the screen,
   * nothing changes and the error asks to check the new proposal, as for an acceptance.
   */
  fun reject() {
    val confirmed = _uiState.value.isConfirmingReject
    dismissReject()
    if (!confirmed || !_uiState.value.canRejectLlm) return
    send(DisputeActionError.LLM_REJECT) { disputeRepository.rejectLlmProposal(rentalId) }
  }

  /**
   * Asks the LLM again after its proposal failed. Does nothing unless [DisputeUiState.canRetryLlm].
   * If another attempt started meanwhile, no error is shown: that attempt is shown instead.
   */
  fun retryLlm() {
    if (!_uiState.value.canRetryLlm) return
    send(DisputeActionError.LLM_RETRY) { disputeRepository.retryLlmProposal(rentalId) }
  }

  /**
   * Runs [request], which the repository sends as the signed-in user, with
   * [DisputeUiState.isSending] set meanwhile so no second action starts. Nothing is sent when
   * nobody is signed in. The new dispute arrives through the observer; a failure (or nobody signed
   * in) sets [DisputeUiState.actionError] to [error], or to [DisputeActionError.PROPOSAL_CHANGED]
   * when the proposal accepted was no longer the one on the table, and to
   * [DisputeActionError.LLM_PROPOSAL_CHANGED] when the LLM proposal accepted or rejected was on
   * another attempt. An action refused because the dispute was settled or moved on meanwhile sets
   * none, nor a retry refused because another attempt started: the new state shows instead. After
   * either refusal, the dispute is loaded again if it could not be refreshed, so the new proposal
   * or stage shows. If [closesEditor], the split editor closes whenever no error is set: on a
   * success, and on a refusal because the dispute was settled or moved on, since the draft no
   * longer applies.
   */
  private fun send(
      error: DisputeActionError,
      closesEditor: Boolean = false,
      request: suspend () -> Result<Unit>,
  ) {
    val uid = authRepository.getCurrentUser()?.uid
    _uiState.update { it.copy(isSending = true, actionError = null, offerUpdated = false) }
    viewModelScope.launch {
      val failure = if (uid == null) null else request().exceptionOrNull()
      val actionError =
          when {
            failure is ProposalChangedException -> DisputeActionError.PROPOSAL_CHANGED
            failure is LlmProposalChangedException ->
                // A retry that lost the race got what it asked for: a new attempt.
                DisputeActionError.LLM_PROPOSAL_CHANGED.takeIf {
                  error != DisputeActionError.LLM_RETRY
                }
            failure is StageChangedException -> null
            uid == null || failure != null -> error
            else -> null
          }
      _uiState.update {
        val nothingToShow = actionError == null
        it.copy(
            isSending = false,
            actionError = actionError,
            draftLenderPercent = if (closesEditor && nothingToShow) null else it.draftLenderPercent,
        )
      }
      val changedMeanwhile =
          failure is ProposalChangedException ||
              failure is StageChangedException ||
              failure is LlmProposalChangedException
      if (changedMeanwhile && _uiState.value.refreshFailed) observe()
    }
  }

  private fun observe() {
    observing?.cancel()
    // Once a dispute is shown, loading it again keeps it on screen.
    if (shown == null) {
      _uiState.update { it.copy(isLoading = true, loadFailed = false, isUnreachable = false) }
    }
    val uid = authRepository.getCurrentUser()?.uid
    if (uid == null) {
      fail()
      return
    }
    observing = viewModelScope.launch {
      // A child of this job, so a retry cancels it and starts a new wait. It starts before the
      // rental is read, so a read that never ends counts too.
      launch {
        // Counts only while online, and starts again each time the phone comes back online.
        connectivityRepository.onlineFor(UNREACHABLE_AFTER_MS).collect { unreachable ->
          _uiState.update {
            it.copy(isUnreachable = unreachable && shown == null && !it.loadFailed)
          }
        }
      }
      // A rental that cannot be read fails like a missing one.
      val rental = rentalRepository.getRental(rentalId).getOrNull()
      if (rental == null || uid !in rental.participants) {
        fail()
        return@launch
      }
      otherUid = if (uid == rental.ownerId) rental.borrowerId else rental.ownerId
      this@DisputeViewModel.rental = rental
      _uiState.update {
        it.copy(
            itemTitle = rental.listingTitle,
            otherPersonName = rental.otherPersonName(uid),
            isLender = uid == rental.ownerId,
            deposit = rental.depositLeft.takeIf { rental.deposit > 0 },
            afterLateFees = rental.lateFees > 0,
        )
      }
      disputeRepository
          .observeDispute(rentalId)
          .catch { fail() }
          .collect { dispute -> if (dispute == null) fail() else show(dispute, uid) }
    }
  }

  /**
   * Collects both parties' photos into [DisputeUiState.evidence], from scratch, with the
   * connection: see [evidenceState]. The waits start again with each call.
   */
  private fun observeEvidence() {
    val rental = rental ?: return
    evidenceJob?.cancel()
    evidenceJob = viewModelScope.launch {
      // Once shown, the note stays until the server confirms the list, so it does not flash when
      // the phone comes back online.
      var noteShown = false
      combine(
              handoverRepository
                  .observeRentalPhotos(rentalId)
                  .map<RentalPhotos, RentalPhotos?> { it }
                  // Silent until it has a list (e.g. offline with nothing cached).
                  .onStart { emit(null) },
              connectivityRepository.isOnline,
              connectivityRepository.onlineFor(INCOMPLETE_NOTE_AFTER_MS),
              connectivityRepository.onlineFor(UNREACHABLE_AFTER_MS),
          ) { given, online, noteDue, unreachable ->
            noteShown = given?.fromServer == false && (noteShown || !online || noteDue)
            evidenceState(given, rental, online, unreachable, noteShown)
          }
          .catch { emit(EvidenceState(isLoading = false, loadFailed = true)) }
          .collect(::setEvidence)
    }
  }

  /**
   * The evidence for [given], the photos as the repository gives them (null until a list):
   * - the photos once given, with the note when [mayBeIncomplete];
   * - "unavailable offline" while offline without a list, as the phone has none of them;
   * - the error once [unreachable] without a list, as the server is not answering; a list that
   *   arrives later replaces it;
   * - a spinner otherwise.
   */
  private fun evidenceState(
      given: RentalPhotos?,
      rental: Rental,
      online: Boolean,
      unreachable: Boolean,
      mayBeIncomplete: Boolean,
  ): EvidenceState =
      when {
        given != null ->
            EvidenceState(
                photos = given.photos.mapNotNull { evidenceOf(it, rental) },
                isLoading = false,
                mayBeIncomplete = mayBeIncomplete,
            )
        !online -> EvidenceState(unavailableOffline = true)
        unreachable -> EvidenceState(isLoading = false, loadFailed = true)
        else -> EvidenceState()
      }

  private fun setEvidence(evidence: EvidenceState) = _uiState.update {
    it.copy(evidence = evidence)
  }

  /** [photo] as evidence, by who took it in [rental]; null when neither party took it. */
  private fun evidenceOf(photo: HandoverPhoto, rental: Rental): ConditionPhoto? {
    val role =
        when (photo.takenBy) {
          rental.ownerId -> PhotoRole.LENDER
          rental.borrowerId -> PhotoRole.BORROWER
          else -> return null
        }
    return ConditionPhoto(photo.phase, role, photo.url, photo.takenAt)
  }

  private fun show(dispute: Dispute, uid: String) {
    // Changes are told only against a dispute already shown, so not when the screen opens.
    val before = shown
    shown = dispute
    val stillSettling = !dispute.isSettled && dispute.stage == DisputeStage.SETTLE
    val change = changeSince(before, dispute, uid)
    val llmChanged = change.llmChanged
    _uiState.update {
      it.copy(
          offerUpdated = (it.offerUpdated || change.theirNewOffer) && stillSettling,
          acceptedByOther = it.acceptedByOther || change.acceptsMyProposal,
          actionError = it.actionError.takeUnless(change::outdates),
          escalationNotice =
              if (change.stageChanged) escalationNoticeFor(dispute, uid) else it.escalationNotice,
          stage = dispute.stage,
          // An agreement or a new stage ends the editing and the confirmation, which was for
          // another stage.
          isConfirmingEscalation =
              it.isConfirmingEscalation && !dispute.isSettled && dispute.stage == it.stage,
          // A new LLM proposal ends it too: rejecting sends no attempt, so confirming would
          // reject a proposal the user never saw.
          isConfirmingReject =
              it.isConfirmingReject &&
                  !dispute.isSettled &&
                  dispute.stage == it.stage &&
                  !llmChanged,
          llmProposal = dispute.llmProposal?.let { llm -> llmRow(llm, uid) },
          adminDecisionLenderPercent = adminDecisionPercentOf(dispute),
          draftLenderPercent = it.draftLenderPercent.takeIf { stillSettling },
          history =
              dispute.proposals.reversed().map { p ->
                ProposalRow(p.authorId == uid, p.lenderPercent, p.createdAt)
              },
          isSettled = dispute.isSettled,
          daysUntilEscalation = if (stillSettling) dispute.escalatesAt?.let(::daysUntil) else 0,
          isLoading = false,
          loadFailed = false,
          refreshFailed = false,
          isUnreachable = false,
      )
    }
    restartCountdown(dispute, stillSettling)
    // The photos show only in direct settlement, which a dispute never comes back to.
    if (dispute.stage != DisputeStage.SETTLE) evidenceJob?.cancel()
    else if (evidenceJob == null) observeEvidence()
  }

  /** The admin's split once [dispute] is settled in admin review, or null otherwise. */
  private fun adminDecisionPercentOf(dispute: Dispute): Int? =
      dispute.adminDecision?.lenderPercent?.takeIf {
        dispute.stage == DisputeStage.ADMIN_REVIEW && dispute.isSettled
      }

  /**
   * What changed in [dispute] since [before], the dispute shown until now (null when the screen
   * opens, where nothing counts as changed), as seen by [uid].
   */
  private fun changeSince(before: Dispute?, dispute: Dispute, uid: String): DisputeChange {
    if (before == null) return DisputeChange()
    val justSettled = !before.isSettled && dispute.isSettled
    return DisputeChange(
        theirNewOffer =
            dispute.proposals.size > before.proposals.size &&
                dispute.latestProposal?.authorId != uid,
        stageChanged = dispute.stage != before.stage,
        justSettled = justSettled,
        // Only an agreement in direct settlement accepts the user's proposal.
        acceptsMyProposal =
            justSettled &&
                dispute.stage == DisputeStage.SETTLE &&
                dispute.latestProposal?.authorId == uid,
        llmChanged =
            dispute.llmProposal?.attempt != before.llmProposal?.attempt ||
                dispute.llmProposal?.status != before.llmProposal?.status,
    )
  }

  /** [llm] as seen by [uid]. */
  private fun llmRow(llm: LlmProposal, uid: String) =
      LlmProposalRow(
          status = llm.status,
          attempt = llm.attempt,
          lenderPercent = llm.lenderPercent,
          reasoning = llm.reasoning.orEmpty(),
          acceptedByMe = uid in llm.acceptedBy,
          acceptedByOther = otherUid?.let { it in llm.acceptedBy } == true,
          canRetry = llm.canRetry,
      )

  /** Counts down to [dispute]'s automatic escalation while it is still settling and has a date. */
  private fun restartCountdown(dispute: Dispute, stillSettling: Boolean) {
    ticking?.cancel()
    val deadline = dispute.escalatesAt
    if (stillSettling && deadline != null) countDownTo(deadline)
  }

  /** How [dispute] moved on to its current stage, as seen by [uid]; null when they moved it on. */
  private fun escalationNoticeFor(dispute: Dispute, uid: String): EscalationNotice? =
      when (dispute.escalatedBy) {
        null -> EscalationNotice.AUTOMATIC
        uid -> null
        else -> EscalationNotice.BY_OTHER
      }

  /** The whole days left until [deadline], rounded up; 0 once it has passed. */
  private fun daysUntil(deadline: Instant): Int {
    val seconds = Duration.between(clock(), deadline).seconds
    return if (seconds <= 0) 0 else ((seconds + SECONDS_PER_DAY - 1) / SECONDS_PER_DAY).toInt()
  }

  /**
   * Updates the days left until [deadline] once a minute while the screen collects [uiState], until
   * the deadline passes. It pauses while nobody collects it (e.g. the screen is in the back stack)
   * and updates them as soon as the screen is shown again.
   */
  private fun countDownTo(deadline: Instant) {
    ticking = viewModelScope.launch {
      while (clock() < deadline) {
        _uiState.subscriptionCount.first { it > 0 }
        _uiState.update { it.copy(daysUntilEscalation = daysUntil(deadline)) }
        delay(MILLIS_PER_MINUTE)
      }
      _uiState.update { it.copy(daysUntilEscalation = 0) }
    }
  }

  /**
   * A failed load: the whole screen shows the error, not the unreachable state, if no dispute was
   * shown yet; otherwise the last one stays, with a note.
   */
  private fun fail() = _uiState.update {
    if (shown == null) it.copy(isLoading = false, loadFailed = true, isUnreachable = false)
    else it.copy(refreshFailed = true)
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val rentalId: String,
      private val disputeRepository: DisputeRepository,
      private val rentalRepository: RentalRepository,
      private val handoverRepository: HandoverRepository,
      private val authRepository: AuthRepository,
      private val connectivityRepository: ConnectivityRepository,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(DisputeViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return DisputeViewModel(
          rentalId,
          disputeRepository,
          rentalRepository,
          handoverRepository,
          authRepository,
          connectivityRepository,
      )
          as T
    }
  }

  /** What changed in a dispute since the one shown before, as seen by the user. */
  private data class DisputeChange(
      val theirNewOffer: Boolean = false,
      val stageChanged: Boolean = false,
      val justSettled: Boolean = false,
      val acceptsMyProposal: Boolean = false,
      val llmChanged: Boolean = false,
  ) {
    /**
     * Whether [error] was for a stage, an offer or an LLM proposal that is gone, so retrying its
     * action is wrong; "check the new one" stays, as it is about the new proposal.
     */
    fun outdates(error: DisputeActionError?): Boolean =
        stageChanged ||
            justSettled ||
            (llmChanged && error != DisputeActionError.LLM_PROPOSAL_CHANGED)
  }

  private companion object {
    const val SECONDS_PER_DAY = 86_400L
    const val MILLIS_PER_MINUTE = 60_000L

    /**
     * How long photos not confirmed by the server show online before the note says some may be
     * missing: the server's list usually follows the phone's copy within a moment, so the note
     * would only flash.
     */
    const val INCOMPLETE_NOTE_AFTER_MS = 1_000L
  }
}
