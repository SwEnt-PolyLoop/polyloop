// Made with Claude.

package com.swent.polyloop.model.dispute

import com.swent.polyloop.model.handover.RentalChangedException
import kotlinx.coroutines.flow.Flow

/**
 * The disputes of the rentals the signed-in user takes part in, and an admin's decision on the
 * disputes waiting for one. The app only sends proposals and requests; Cloud Functions open and
 * move the dispute on and split the deposit. Every action but [openDispute] also fails if the
 * rental is no longer disputed.
 */
interface DisputeRepository {

  /**
   * The dispute of the rental [rentalId], emitted again every time it changes, or null if the
   * rental has none. Null is emitted only once the server confirms there is none: until then, for
   * example offline for a dispute the phone never read, nothing is emitted. A read error is thrown
   * to the collector, which handles it with `catch`.
   */
  fun observeDispute(rentalId: String): Flow<Dispute?>

  /**
   * Sends a new split from the signed-in user, giving [lenderPercent] percent of the deposit to the
   * lender. It becomes the latest proposal, the one the other party can accept. Fails with
   * [StageChangedException] if the dispute is settled or no longer in [DisputeStage.SETTLE], or if
   * its [Dispute.escalatesAt] has passed (the dispute then moves on to the next stage instead).
   * Also fails if nobody is signed in, the user does not take part in the rental, the dispute does
   * not exist, the split is the latest proposal already, or it cannot be sent.
   */
  suspend fun propose(rentalId: String, lenderPercent: Int): Result<Unit>

  /**
   * Accepts, as the signed-in user, the latest proposal of the dispute, which settles it.
   * [lenderPercent] is the split the user saw: if the latest proposal gives the lender anything
   * else (it changed meanwhile), nothing is accepted and the call fails with
   * [ProposalChangedException]. Fails with [StageChangedException] like [propose]. Also fails if
   * nobody is signed in, the user does not take part in the rental, the dispute does not exist, has
   * no proposal, if the latest proposal is the user's own, or if it cannot be sent.
   */
  suspend fun accept(rentalId: String, lenderPercent: Int): Result<Unit>

  /**
   * Moves the dispute on from direct settlement to the LLM proposal right away, as the signed-in
   * user; it is the only stage that can be escalated. If the dispute is settled or no longer in
   * [DisputeStage.SETTLE] (it moved on meanwhile), nothing changes and the call fails with
   * [StageChangedException], so two escalations sent at once never skip a stage. Once its
   * [Dispute.escalatesAt] has passed, it moves on as if by itself ([Dispute.escalatedBy] null) and
   * the call fails with [StageChangedException] too. Also fails if nobody is signed in, the user
   * does not take part in the rental, the dispute does not exist, or it cannot be sent.
   */
  suspend fun escalate(rentalId: String): Result<Unit>

  /**
   * Opens a dispute, as the signed-in lender, on the returned rental [rentalId] whose item came
   * back damaged; the deposit stays held. Succeeds without a change if the rental has a dispute
   * already, whatever its status by now. Fails with [RentalChangedException] if the rental is no
   * longer Returned (e.g. "Item is fine" was sent first). Also fails, with the cause, if nobody is
   * signed in, the user is not the lender, or it cannot be sent.
   */
  suspend fun openDispute(rentalId: String): Result<Unit>

  /**
   * Accepts, as the signed-in user, the LLM proposal of the dispute. [attempt] is the one the user
   * saw: if the proposal is on another attempt (a new one started meanwhile), nothing is accepted
   * and the call fails with [LlmProposalChangedException]. Once both participants accepted it, the
   * dispute is settled on its split; accepting it again before that changes nothing. Fails with
   * [StageChangedException] if the dispute is settled or no longer in [DisputeStage.LLM_PROPOSAL].
   * Also fails if nobody is signed in, the user does not take part in the rental, the dispute does
   * not exist, its proposal is not [LlmProposalStatus.READY], or it cannot be sent.
   */
  suspend fun acceptLlmProposal(rentalId: String, attempt: Int): Result<Unit>

  /**
   * Rejects, as the signed-in user, the LLM proposal of the dispute, which moves it to
   * [DisputeStage.ADMIN_REVIEW] with the user as [Dispute.escalatedBy]; the deposit stays held. A
   * ready proposal can be rejected even after an acceptance, and a failed one too (the way out once
   * no attempt is left). Fails with [LlmProposalChangedException] if the proposal is
   * [LlmProposalStatus.PENDING] (a new attempt started meanwhile), and with [StageChangedException]
   * like [acceptLlmProposal]. Also fails if nobody is signed in, the user does not take part in the
   * rental, the dispute does not exist, or it cannot be sent.
   */
  suspend fun rejectLlmProposal(rentalId: String): Result<Unit>

  /**
   * Asks the LLM again, as the signed-in user, after its proposal failed: the proposal becomes
   * [LlmProposalStatus.PENDING] on the next attempt. Fails with [LlmProposalChangedException] if
   * the proposal is pending or ready (another attempt started meanwhile, maybe the user's own whose
   * answer was lost), and with [StageChangedException] like [acceptLlmProposal]. Also fails if
   * nobody is signed in, the user does not take part in the rental, the dispute does not exist, no
   * attempt is left ([MAX_LLM_ATTEMPTS]), or it cannot be sent.
   */
  suspend fun retryLlmProposal(rentalId: String): Result<Unit>

  /**
   * Decides, as the signed-in admin, the split of a dispute waiting for an admin
   * ([DisputeStage.ADMIN_REVIEW]), giving [lenderPercent] percent of the deposit to the lender: the
   * dispute is settled, the rental closes and the deposit is split, as after an agreement. The
   * decision is final. The same admin sending the same split again succeeds without a change, so a
   * retry after a lost answer is harmless. Fails with [StageChangedException] if the dispute is not
   * in admin review, or is settled otherwise (e.g. another admin decided it meanwhile). Also fails
   * if nobody is signed in, the user is not an admin or takes part in the rental, [lenderPercent]
   * is not from 0 to 100, the dispute does not exist, or it cannot be sent.
   */
  suspend fun applyAdminDecision(rentalId: String, lenderPercent: Int): Result<Unit>

  /**
   * The disputes waiting for an admin, read once from the server for the signed-in admin: every
   * unsettled dispute in [DisputeStage.ADMIN_REVIEW], except those of rentals the admin takes part
   * in, oldest first, with what the Admin review screen shows of each. Fails if nobody is signed
   * in, the user is not an admin, or the server cannot be reached; it is not read from the cache.
   */
  suspend fun getAdminReviews(): Result<List<AdminReview>>
}

/** Thrown when the user accepts a proposal that is no longer the one on the table. */
class ProposalChangedException : IllegalStateException("The proposal on the table changed")

/**
 * Thrown when the user answers an LLM proposal that is no longer the one they saw: another attempt
 * started, or the proposal is still being prepared.
 */
class LlmProposalChangedException : IllegalStateException("The LLM proposal changed")

/**
 * Thrown when the user acts on a dispute that is settled or no longer in direct settlement, e.g.
 * because the other person escalated it or it moved on by itself meanwhile.
 */
class StageChangedException : IllegalStateException("The dispute is no longer at that stage")
