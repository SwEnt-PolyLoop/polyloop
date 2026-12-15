// Made with Claude.

package com.swent.polyloop.model.dispute

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * In-memory [DisputeRepository] for tests and previews; the app itself never uses it. It lives in
 * `main` so that unit tests, Compose tests and `@Preview`s can all share it.
 *
 * Holds the disputes in memory and plays the part of the Cloud Functions: accepting settles the
 * dispute, escalating moves it on from direct settlement to the LLM proposal (waiting for its first
 * attempt), and opening one starts it in direct settlement. The answers to the LLM proposal follow
 * `llmProposalAnswers.ts`: accepting it settles the dispute once two different users accepted it
 * (the fake does not read rentals, so it cannot tell who the participants are), rejecting it moves
 * the dispute to admin review, and trying again starts the next attempt; the LLM itself is played
 * by [put]. An admin's decision settles a dispute in admin review, and the same admin sending the
 * same split again changes nothing, as `applyAdminDecision` does; the fake does not check the admin
 * claim, nor that the admin takes no part in the rental. Each call acts as the user [currentUid]
 * gives at that moment (tests usually read it from a `FakeAuthRepository`), and fails when it gives
 * null. Like the Functions, a call made once a dispute's [Dispute.escalatesAt] has passed moves it
 * on as if by itself, then fails with [StageChangedException]. Like `acceptSplit`, accepting checks
 * that the split is still the one on the table before checking its author, so a split the user
 * replaced meanwhile, even with their own, fails with [ProposalChangedException]. Unlike the
 * Functions, it does not check that the user is one of the rental's participants, nor the cap on
 * the number of proposals, and it opens a dispute without checking that the user is the lender or
 * that the rental is Returned, since it does not read rentals. When [failure] is set, every call
 * fails with it; an observer throws it when it subscribes or at the next change. While
 * [disputeFromServer] is false, an observer is not given a missing dispute. [adminReviewsFailure]
 * fails only [getAdminReviews], and wins over [failure] there. When [gate] is set, the suspending
 * calls wait for it to complete, so tests can see a request in progress. [clock] gives the current
 * time, and the time of new proposals, agreements and escalations.
 */
class FakeDisputeRepository(
    disputes: List<Dispute> = emptyList(),
    private val currentUid: () -> String?,
    var failure: Throwable? = null,
    var adminReviewsFailure: Throwable? = null,
    var gate: CompletableDeferred<Unit>? = null,
    private val clock: () -> Instant = { Instant.now() },
    var adminReviews: List<AdminReview> = emptyList(),
) : DisputeRepository {

  private val stored = MutableStateFlow(disputes.associateBy { it.rentalId })

  private val fromServer = MutableStateFlow(true)

  /**
   * Whether the server answers [observeDispute]. While false, a missing dispute is not emitted at
   * all, as Firestore leaves out a "missing" it only read from the phone's cache, so tests can play
   * a phone offline or on a network without internet; a stored dispute is still emitted. Setting it
   * back to true emits again.
   */
  var disputeFromServer: Boolean
    get() = fromServer.value
    set(value) {
      fromServer.value = value
    }

  private val decided = mutableMapOf<String, AdminDecisionSent>()

  /** The admins' decisions applied so far, by rental id, e.g. to check what a ViewModel sent. */
  val adminDecisions: Map<String, AdminDecisionSent>
    get() = decided.toMap()

  /** The disputes currently stored, e.g. to check what a ViewModel sent. */
  val disputes: List<Dispute>
    get() = stored.value.values.toList()

  /**
   * Stores [dispute] as the server would, e.g. after an automatic escalation; observers then see
   * it, or throw [failure] if it is set.
   */
  fun put(dispute: Dispute) {
    stored.value = stored.value + (dispute.rentalId to dispute)
  }

  /** Deletes the dispute of [rentalId], to test a missing dispute; observers then see null. */
  fun remove(rentalId: String) {
    stored.value = stored.value - rentalId
  }

  override fun observeDispute(rentalId: String): Flow<Dispute?> =
      stored
          .combine(fromServer) { disputes, confirmed ->
            failure?.let { throw it }
            disputes[rentalId] to confirmed
          }
          .filter { (dispute, confirmed) -> dispute != null || confirmed }
          .map { (dispute, _) -> dispute }
          .distinctUntilChanged()

  override suspend fun propose(rentalId: String, lenderPercent: Int) =
      change(rentalId) { dispute, uid ->
        check(dispute.latestProposal?.lenderPercent != lenderPercent) { "Already on the table" }
        dispute.copy(proposals = dispute.proposals + Proposal(uid, lenderPercent, clock()))
      }

  override suspend fun accept(rentalId: String, lenderPercent: Int) =
      change(rentalId) { dispute, uid ->
        val latest = checkNotNull(dispute.latestProposal) { "There is no proposal to accept" }
        if (latest.lenderPercent != lenderPercent) throw ProposalChangedException()
        check(latest.authorId != uid) { "$uid cannot accept their own proposal" }
        dispute.copy(agreedAt = clock())
      }

  override suspend fun escalate(rentalId: String) =
      change(rentalId) { dispute, uid -> moveToLlmProposal(dispute, escalatedBy = uid) }

  override suspend fun acceptLlmProposal(rentalId: String, attempt: Int) =
      changeLlm(rentalId) { dispute, proposal, uid ->
        if (proposal.attempt != attempt) throw LlmProposalChangedException()
        check(proposal.status == LlmProposalStatus.READY && !proposal.isMalformed) {
          "The LLM proposal is not ready"
        }
        val acceptedBy = proposal.acceptedBy + uid
        dispute.copy(
            llmProposal = proposal.copy(acceptedBy = acceptedBy),
            agreedAt = if (acceptedBy.size >= 2) clock() else null,
        )
      }

  override suspend fun rejectLlmProposal(rentalId: String) =
      changeLlm(rentalId) { dispute, proposal, uid ->
        if (proposal.status == LlmProposalStatus.PENDING) throw LlmProposalChangedException()
        dispute.copy(stage = DisputeStage.ADMIN_REVIEW, escalatedBy = uid, llmProposal = null)
      }

  override suspend fun retryLlmProposal(rentalId: String) =
      changeLlm(rentalId) { dispute, proposal, _ ->
        // A malformed proposal is stored as ready, which the Cloud Function refuses to retry.
        if (proposal.status != LlmProposalStatus.FAILED || proposal.isMalformed) {
          throw LlmProposalChangedException()
        }
        check(proposal.canRetry) { "No attempt left" }
        dispute.copy(llmProposal = LlmProposal(LlmProposalStatus.PENDING, proposal.attempt + 1))
      }

  /**
   * Settles the dispute of [rentalId], as the current user, on [lenderPercent] while it waits for
   * an admin, or fails like the Cloud Function would: once settled, only the same decision succeeds
   * again, without a change.
   */
  override suspend fun applyAdminDecision(rentalId: String, lenderPercent: Int): Result<Unit> {
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    return runCatching {
      val uid = checkNotNull(currentUid()) { NOT_SIGNED_IN }
      require(lenderPercent in 0..100) { "lenderPercent must be from 0 to 100" }
      val dispute = checkNotNull(stored.value[rentalId]) { "No dispute for rental $rentalId" }
      val decision = AdminDecisionSent(uid, lenderPercent)
      if (dispute.isSettled) {
        val storedDecision = dispute.adminDecision
        val sameDecision =
            decided[rentalId] == decision ||
                (storedDecision != null &&
                    storedDecision.adminId == uid &&
                    storedDecision.lenderPercent == lenderPercent)
        if (!sameDecision) throw StageChangedException()
      } else {
        if (dispute.stage != DisputeStage.ADMIN_REVIEW) throw StageChangedException()
        val now = clock()
        decided[rentalId] = decision
        put(
            dispute.copy(
                agreedAt = now,
                adminDecision = AdminDecision(uid, lenderPercent, now),
            )
        )
      }
    }
  }

  override suspend fun getAdminReviews(): Result<List<AdminReview>> {
    gate?.await()
    (adminReviewsFailure ?: failure)?.let {
      return Result.failure(it)
    }
    return runCatching {
      checkNotNull(currentUid()) { NOT_SIGNED_IN }
      adminReviews.filter { stored.value[it.rentalId]?.isSettled != true }
    }
  }

  /**
   * Opens a dispute in direct settlement, with no proposal, escalating [SETTLE_DAYS] from now.
   * Succeeds without a change if the rental has a dispute already, as the Cloud Function does.
   * Fails if nobody is signed in.
   */
  override suspend fun openDispute(rentalId: String): Result<Unit> {
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    return runCatching {
      checkNotNull(currentUid()) { NOT_SIGNED_IN }
      if (stored.value[rentalId] == null) {
        put(Dispute(rentalId, DisputeStage.SETTLE, emptyList(), clock().plus(SETTLE_DAYS)))
      }
    }
  }

  /**
   * Applies [update], as the current user, to the dispute of [rentalId] while it is still in direct
   * settlement, or fails like the Cloud Functions would. Past its [Dispute.escalatesAt], the
   * dispute moves on by itself instead and the call fails with [StageChangedException].
   */
  private suspend fun change(
      rentalId: String,
      update: (Dispute, uid: String) -> Dispute,
  ): Result<Unit> {
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    return runCatching {
      val uid = checkNotNull(currentUid()) { NOT_SIGNED_IN }
      val dispute = checkNotNull(stored.value[rentalId]) { "No dispute for rental $rentalId" }
      if (dispute.stage != DisputeStage.SETTLE || dispute.isSettled) throw StageChangedException()
      val deadline = dispute.escalatesAt
      if (deadline != null && clock() >= deadline) {
        put(moveToLlmProposal(dispute, escalatedBy = null))
        throw StageChangedException()
      }
      put(update(dispute, uid))
    }
  }

  /**
   * Applies [update], as the current user, to the dispute of [rentalId] and its LLM proposal while
   * it is unsettled and in [DisputeStage.LLM_PROPOSAL], or fails like the Cloud Functions would.
   */
  private suspend fun changeLlm(
      rentalId: String,
      update: (Dispute, LlmProposal, uid: String) -> Dispute,
  ): Result<Unit> {
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    return runCatching {
      val uid = checkNotNull(currentUid()) { NOT_SIGNED_IN }
      val dispute = checkNotNull(stored.value[rentalId]) { "No dispute for rental $rentalId" }
      if (dispute.stage != DisputeStage.LLM_PROPOSAL || dispute.isSettled) {
        throw StageChangedException()
      }
      val proposal = checkNotNull(dispute.llmProposal) { "This dispute has no LLM proposal" }
      put(update(dispute, proposal, uid))
    }
  }

  /** [dispute] moved on to the LLM proposal by [escalatedBy], waiting for its first attempt. */
  private fun moveToLlmProposal(dispute: Dispute, escalatedBy: String?) =
      dispute.copy(
          stage = DisputeStage.LLM_PROPOSAL,
          escalatedBy = escalatedBy,
          llmProposal = LlmProposal(LlmProposalStatus.PENDING, attempt = 1),
      )

  private companion object {
    // Direct settlement escalates by itself after 30 days without agreement.
    val SETTLE_DAYS: Duration = Duration.ofDays(30)
    const val NOT_SIGNED_IN = "Nobody is signed in"
  }
}

/** An admin's decision the fake applied: who decided, and the lender's share in percent. */
data class AdminDecisionSent(val adminId: String, val lenderPercent: Int)
