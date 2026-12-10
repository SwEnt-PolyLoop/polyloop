// Made with Claude.

package com.swent.polyloop.model.dispute

import java.time.Instant

/**
 * A disagreement about how to split a rental's deposit, opened when the lender flags damage after
 * the return. There is at most one per rental, so it is identified by [rentalId]. Only Cloud
 * Functions change its [stage], [escalatesAt], [agreedAt] and [escalatedBy]; the app sends
 * proposals and requests.
 *
 * @property proposals every split proposed so far, oldest first.
 * @property escalatesAt when the dispute moves on from direct settlement to the LLM proposal on its
 *   own if nobody agrees, or null when it never moves on by itself (as for the Cloud Functions); it
 *   no longer applies once the dispute left [DisputeStage.SETTLE].
 * @property agreedAt when a split, the LLM proposal or an admin's decision settled the dispute, or
 *   null while it is still open.
 * @property escalatedBy the user who moved the dispute on to its current [stage], or null when it
 *   moved on by itself (and in [DisputeStage.SETTLE], where nobody escalated yet).
 * @property llmProposal the split proposed by the LLM while the dispute is in
 *   [DisputeStage.LLM_PROPOSAL], or null at the other stages.
 * @property adminDecision the split decided by an admin while the dispute is in
 *   [DisputeStage.ADMIN_REVIEW], or null until an admin decides (and at the other stages).
 */
data class Dispute(
    val rentalId: String,
    val stage: DisputeStage,
    val proposals: List<Proposal>,
    val escalatesAt: Instant?,
    val agreedAt: Instant? = null,
    val escalatedBy: String? = null,
    val llmProposal: LlmProposal? = null,
    val adminDecision: AdminDecision? = null,
) {
  /** The proposal on the table: the last one sent, or null when nobody has proposed yet. */
  val latestProposal: Proposal?
    get() = proposals.lastOrNull()

  /** True once a split, the LLM proposal or an admin's decision settled the dispute. */
  val isSettled: Boolean
    get() = agreedAt != null
}

/** The three stages of a dispute, in order; see "Disputes" in docs/ARCHITECTURE.md. */
enum class DisputeStage {
  /** The parties propose splits to each other. */
  SETTLE,
  /** Gemini proposes a split from the pickup and return photos. */
  LLM_PROPOSAL,
  /** An admin decides the split from the pickup and return photos. */
  ADMIN_REVIEW,
}

/**
 * A split of the deposit proposed by [authorId]: [lenderPercent] percent goes to the lender, the
 * rest to the borrower.
 */
data class Proposal(val authorId: String, val lenderPercent: Int, val createdAt: Instant) {
  init {
    require(lenderPercent in 0..100) { "lenderPercent $lenderPercent is not between 0 and 100" }
  }
}

/** How many times the LLM is asked for a proposal at most, as in the Cloud Functions. */
const val MAX_LLM_ATTEMPTS = 3

/**
 * The split proposed by the LLM on attempt [attempt] (from 1 to [MAX_LLM_ATTEMPTS]). Only Cloud
 * Functions write it.
 *
 * @property lenderPercent the percentage of the deposit proposed for the lender, set only when
 *   [status] is [LlmProposalStatus.READY].
 * @property reasoning why the LLM proposes that split, in English, set only when [status] is
 *   [LlmProposalStatus.READY].
 * @property acceptedBy the participants who accepted it; both settle the dispute.
 * @property isMalformed true when it was stored as ready without a valid split, which the Cloud
 *   Functions never write: it reads as [LlmProposalStatus.FAILED], so it can still be rejected, but
 *   not tried again, since the Cloud Functions refuse to retry a ready proposal.
 */
data class LlmProposal(
    val status: LlmProposalStatus,
    val attempt: Int,
    val lenderPercent: Int? = null,
    val reasoning: String? = null,
    val acceptedBy: Set<String> = emptySet(),
    val isMalformed: Boolean = false,
) {
  init {
    require(lenderPercent == null || lenderPercent in 0..100) {
      "lenderPercent $lenderPercent is not between 0 and 100"
    }
  }

  /** True when the participants can ask for another attempt: it failed and attempts are left. */
  val canRetry: Boolean
    get() = status == LlmProposalStatus.FAILED && !isMalformed && attempt < MAX_LLM_ATTEMPTS
}

/** Where the LLM proposal stands. */
enum class LlmProposalStatus {
  /** The LLM is working on it. */
  PENDING,
  /** The split and its reasoning are ready to be answered. */
  READY,
  /** The LLM could not propose a split; the participants can try again or reject. */
  FAILED,
}

/**
 * The final split decided by an admin in [DisputeStage.ADMIN_REVIEW]. Only Cloud Functions write it
 * (`applyAdminDecision`).
 *
 * @property adminId the uid of the admin who decided, or `""` when missing in stored data.
 * @property lenderPercent the percentage of the deposit awarded to the lender (0 to 100).
 * @property decidedAt when the admin applied the decision, or null when missing in stored data.
 */
data class AdminDecision(
    val adminId: String,
    val lenderPercent: Int,
    val decidedAt: Instant? = null,
) {
  init {
    require(lenderPercent in 0..100) { "lenderPercent $lenderPercent is not between 0 and 100" }
  }
}
