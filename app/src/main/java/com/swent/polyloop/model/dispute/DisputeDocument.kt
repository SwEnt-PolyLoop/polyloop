// Made with Claude.

package com.swent.polyloop.model.dispute

import com.swent.polyloop.model.firestore.enumOrNull
import com.swent.polyloop.model.firestore.instantOrNull
import com.swent.polyloop.model.firestore.intOrNull

/** Firestore names for disputes (see "Firestore schema" in docs/ARCHITECTURE.md). */
internal object DisputeFields {
  const val COLLECTION = "disputes"
  const val STAGE = "stage"
  const val PROPOSALS = "proposals"
  const val PROPOSAL_AUTHOR_ID = "authorId"
  const val PROPOSAL_LENDER_PERCENT = "lenderPercent"
  const val PROPOSAL_CREATED_AT = "createdAt"
  const val ESCALATES_AT = "escalatesAt"
  const val ESCALATED_BY = "escalatedBy"
  const val AGREED_AT = "agreedAt"
  const val LLM_PROPOSAL = "llmProposal"
  const val LLM_STATUS = "status"
  const val LLM_ATTEMPT = "attempt"
  const val LLM_LENDER_PERCENT = "lenderPercent"
  const val LLM_REASONING = "reasoning"
  const val LLM_ACCEPTED_BY = "acceptedBy"
  const val ADMIN_DECISION = "adminDecision"
  const val ADMIN_DECISION_ADMIN_ID = "adminId"
  const val ADMIN_DECISION_LENDER_PERCENT = "lenderPercent"
  const val ADMIN_DECISION_DECIDED_AT = "decidedAt"
}

/**
 * The dispute of the rental [rentalId] stored as [data]. Only Cloud Functions write disputes, so a
 * document that breaks the schema is a bug, not a state to show: it throws an
 * [IllegalStateException] (an unknown or missing `stage`, an `escalatesAt` that is not a date, or a
 * proposal without an author, a date or a whole `lenderPercent` from 0 to 100). As in the Cloud
 * Functions, missing `proposals` read as none, and a missing `escalatesAt` reads as null: the
 * dispute never moves on by itself. A missing `agreedAt` or `escalatedBy` reads as null. The LLM
 * proposal is read only in [DisputeStage.LLM_PROPOSAL] and never throws (see
 * [llmProposalFromDocument]); the admin's decision is read only in [DisputeStage.ADMIN_REVIEW] and
 * never throws (see [adminDecisionFromDocument]).
 */
internal fun disputeFromDocument(rentalId: String, data: Map<String, Any?>): Dispute {
  val proposals = data[DisputeFields.PROPOSALS]?.let { it as? List<*> ?: malformed("proposals") }
  val stage = enumOrNull<DisputeStage>(data[DisputeFields.STAGE]) ?: malformed("stage")
  return Dispute(
      rentalId = rentalId,
      stage = stage,
      proposals = proposals.orEmpty().map(::proposalFromDocument),
      escalatesAt =
          data[DisputeFields.ESCALATES_AT]?.let { instantOrNull(it) ?: malformed("escalatesAt") },
      agreedAt = instantOrNull(data[DisputeFields.AGREED_AT]),
      escalatedBy = data[DisputeFields.ESCALATED_BY] as? String,
      llmProposal =
          if (stage == DisputeStage.LLM_PROPOSAL)
              llmProposalFromDocument(data[DisputeFields.LLM_PROPOSAL])
          else null,
      adminDecision =
          if (stage == DisputeStage.ADMIN_REVIEW)
              adminDecisionFromDocument(data[DisputeFields.ADMIN_DECISION])
          else null,
  )
}

/**
 * The LLM proposal stored as [value] on a dispute in [DisputeStage.LLM_PROPOSAL]. It never throws:
 * the dispute waits for the LLM ([LlmProposalStatus.PENDING]) when the map is missing or malformed,
 * or when its status is unknown. A `READY` one without a whole `lenderPercent` from 0 to 100 reads
 * as [LlmProposalStatus.FAILED] and [LlmProposal.isMalformed], so the parties can still reject it
 * instead of waiting forever. A missing or invalid `attempt` reads as 1, `acceptedBy` keeps its
 * strings only, and a missing `reasoning` reads as "". `model`, `photoIds` and `createdAt` are not
 * read.
 */
internal fun llmProposalFromDocument(value: Any?): LlmProposal {
  val fields = value as? Map<*, *> ?: return LlmProposal(LlmProposalStatus.PENDING, attempt = 1)
  val attempt = intOrNull(fields[DisputeFields.LLM_ATTEMPT])?.takeIf { it >= 1 } ?: 1
  val acceptedBy =
      (fields[DisputeFields.LLM_ACCEPTED_BY] as? List<*>)
          .orEmpty()
          .filterIsInstance<String>()
          .toSet()
  val lenderPercent = intOrNull(fields[DisputeFields.LLM_LENDER_PERCENT])?.takeIf { it in 0..100 }
  val status = enumOrNull<LlmProposalStatus>(fields[DisputeFields.LLM_STATUS])
  return when {
    status == LlmProposalStatus.READY && lenderPercent != null ->
        LlmProposal(
            status = LlmProposalStatus.READY,
            attempt = attempt,
            lenderPercent = lenderPercent,
            reasoning = fields[DisputeFields.LLM_REASONING] as? String ?: "",
            acceptedBy = acceptedBy,
        )
    status == LlmProposalStatus.READY ->
        LlmProposal(LlmProposalStatus.FAILED, attempt, isMalformed = true)
    status == LlmProposalStatus.FAILED -> LlmProposal(LlmProposalStatus.FAILED, attempt)
    else -> LlmProposal(LlmProposalStatus.PENDING, attempt)
  }
}

/**
 * The admin's decision stored as [value] on a dispute in [DisputeStage.ADMIN_REVIEW]. It never
 * throws: a missing or non-map value, or one without a whole `lenderPercent` from 0 to 100, reads
 * as null so the UI falls back safely. A missing or non-string `adminId` reads as `""`, and a
 * missing or invalid `decidedAt` reads as null.
 */
internal fun adminDecisionFromDocument(value: Any?): AdminDecision? {
  val fields = value as? Map<*, *> ?: return null
  val lenderPercent =
      intOrNull(fields[DisputeFields.ADMIN_DECISION_LENDER_PERCENT])?.takeIf { it in 0..100 }
          ?: return null
  return AdminDecision(
      adminId = fields[DisputeFields.ADMIN_DECISION_ADMIN_ID] as? String ?: "",
      lenderPercent = lenderPercent,
      decidedAt = instantOrNull(fields[DisputeFields.ADMIN_DECISION_DECIDED_AT]),
  )
}

/** One entry of `proposals`; throws an [IllegalStateException] if it breaks the schema. */
private fun proposalFromDocument(value: Any?): Proposal {
  val fields = value as? Map<*, *> ?: malformed("proposals")
  val lenderPercent =
      intOrNull(fields[DisputeFields.PROPOSAL_LENDER_PERCENT])?.takeIf { it in 0..100 }
  return Proposal(
      authorId = fields[DisputeFields.PROPOSAL_AUTHOR_ID] as? String ?: malformed("authorId"),
      lenderPercent = lenderPercent ?: malformed("lenderPercent"),
      createdAt =
          instantOrNull(fields[DisputeFields.PROPOSAL_CREATED_AT]) ?: malformed("createdAt"),
  )
}

private fun malformed(field: String): Nothing =
    throw IllegalStateException("The dispute has a malformed $field")
