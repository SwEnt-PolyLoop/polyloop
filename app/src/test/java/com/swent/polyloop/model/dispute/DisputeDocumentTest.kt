// Made with Claude.

package com.swent.polyloop.model.dispute

import com.google.firebase.Timestamp
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DisputeDocumentTest {

  private val at = Instant.parse("2026-10-14T10:00:00Z")

  private fun proposal(lenderPercent: Any? = 70L): Map<String, Any?> =
      mapOf("authorId" to "lender", "lenderPercent" to lenderPercent, "createdAt" to Timestamp(at))

  /** A ready LLM proposal as the Cloud Functions store it, with [changes] applied. */
  private fun llm(vararg changes: Pair<String, Any?>): Map<String, Any?> =
      mapOf(
          "status" to "READY",
          "attempt" to 2L,
          "lenderPercent" to 55L,
          "reasoning" to "A new scratch on the frame.",
          "model" to "gemini",
          "photoIds" to listOf("p1"),
          "createdAt" to Timestamp(at),
          "acceptedBy" to listOf("lender"),
      ) + changes

  /** The LLM proposal read from a dispute in LLM_PROPOSAL that stores [value]. */
  private fun llmRead(value: Any?): LlmProposal? =
      disputeFromDocument("r1", stored(DisputeFields.LLM_PROPOSAL to value)).llmProposal

  /** A dispute as the Cloud Functions store it, with [changes] applied (null removes a field). */
  private fun stored(vararg changes: Pair<String, Any?>): Map<String, Any?> =
      (mapOf(
              DisputeFields.STAGE to "LLM_PROPOSAL",
              DisputeFields.PROPOSALS to listOf(proposal()),
              DisputeFields.ESCALATES_AT to Timestamp(at),
              DisputeFields.ESCALATED_BY to "borrower",
              DisputeFields.AGREED_AT to Timestamp(at),
              DisputeFields.LLM_PROPOSAL to llm(),
          ) + changes)
          .filterValues { it != null }

  @Test
  fun readsEveryField() {
    assertEquals(
        Dispute(
            rentalId = "r1",
            stage = DisputeStage.LLM_PROPOSAL,
            proposals = listOf(Proposal("lender", 70, at)),
            escalatesAt = at,
            agreedAt = at,
            escalatedBy = "borrower",
            llmProposal =
                LlmProposal(
                    status = LlmProposalStatus.READY,
                    attempt = 2,
                    lenderPercent = 55,
                    reasoning = "A new scratch on the frame.",
                    acceptedBy = setOf("lender"),
                ),
        ),
        disputeFromDocument("r1", stored()),
    )
  }

  @Test
  fun missingOptionalFieldsReadAsNone() {
    val dispute =
        disputeFromDocument(
            "r1",
            stored(
                DisputeFields.PROPOSALS to null,
                DisputeFields.ESCALATES_AT to null,
                DisputeFields.AGREED_AT to null,
                DisputeFields.ESCALATED_BY to null,
                DisputeFields.LLM_PROPOSAL to null,
            ),
        )

    assertEquals(
        Dispute(
            "r1",
            DisputeStage.LLM_PROPOSAL,
            emptyList(),
            null,
            llmProposal = LlmProposal(LlmProposalStatus.PENDING, attempt = 1),
        ),
        dispute,
    )
  }

  @Test
  fun aDocumentThatBreaksTheSchemaIsAnError() {
    val broken =
        listOf(
            stored(DisputeFields.STAGE to "ARBITRATION"),
            stored(DisputeFields.STAGE to null),
            stored(DisputeFields.ESCALATES_AT to "2026-10-14"),
            stored(DisputeFields.PROPOSALS to "70"),
            stored(DisputeFields.PROPOSALS to listOf("70")),
            stored(DisputeFields.PROPOSALS to listOf(proposal(lenderPercent = 101L))),
            stored(DisputeFields.PROPOSALS to listOf(proposal(lenderPercent = 12.5))),
            stored(DisputeFields.PROPOSALS to listOf(proposal() - "authorId")),
            stored(DisputeFields.PROPOSALS to listOf(proposal() - "createdAt")),
        )

    broken.forEach { data ->
      assertThrows(IllegalStateException::class.java) { disputeFromDocument("r1", data) }
    }
  }

  @Test
  fun aDisputeStillStoredInTheOldCourtStageIsAnError() {
    // The app does not read COURT: renameCourtStage moves those disputes to ADMIN_REVIEW.
    assertThrows(IllegalStateException::class.java) {
      disputeFromDocument("r1", stored(DisputeFields.STAGE to "COURT"))
    }
  }

  @Test
  fun theLlmProposalIsReadOnlyInTheLlmProposalStage() {
    listOf("SETTLE", "ADMIN_REVIEW").forEach { stage ->
      assertNull(disputeFromDocument("r1", stored(DisputeFields.STAGE to stage)).llmProposal)
    }
  }

  @Test
  fun aMissingOrMalformedLlmProposalWaitsForTheLlm() {
    listOf(null, "READY", listOf("READY"), llm("status" to "THINKING"), llm("status" to null))
        .forEach { value -> assertEquals(LlmProposalStatus.PENDING, llmRead(value)?.status) }
  }

  @Test
  fun aPendingProposalKeepsItsAttemptOnly() {
    assertEquals(
        LlmProposal(LlmProposalStatus.PENDING, attempt = 2),
        llmRead(llm("status" to "PENDING")),
    )
  }

  @Test
  fun aFailedProposalCanBeRetriedWhileAttemptsAreLeft() {
    val failed = llmRead(llm("status" to "FAILED"))

    assertEquals(LlmProposal(LlmProposalStatus.FAILED, attempt = 2), failed)
    assertTrue(failed!!.canRetry)
    assertFalse(llmRead(llm("status" to "FAILED", "attempt" to 3L))!!.canRetry)
  }

  @Test
  fun aReadyProposalWithoutAValidSplitReadsAsMalformedAndFailed() {
    listOf(null, 101L, -1L, 55.5, "55").forEach { lenderPercent ->
      val read = llmRead(llm("lenderPercent" to lenderPercent))

      assertEquals(
          LlmProposal(LlmProposalStatus.FAILED, attempt = 2, isMalformed = true),
          read,
      )
      assertFalse(read!!.canRetry)
    }
  }

  @Test
  fun aMissingOrInvalidAttemptReadsAsTheFirst() {
    listOf(null, 0L, -2L, "2", 2.5).forEach { attempt ->
      assertEquals(1, llmRead(llm("attempt" to attempt))?.attempt)
    }
  }

  @Test
  fun acceptedByKeepsItsStringsOnlyAndAMissingReasoningIsEmpty() {
    val read = llmRead(llm("acceptedBy" to listOf("lender", 3L, null), "reasoning" to null))

    assertEquals(setOf("lender"), read?.acceptedBy)
    assertEquals("", read?.reasoning)
    assertEquals(emptySet<String>(), llmRead(llm("acceptedBy" to "lender"))?.acceptedBy)
  }

  /** An admin decision as the Cloud Functions store it, with [changes] applied. */
  private fun adminDecision(vararg changes: Pair<String, Any?>): Map<String, Any?> =
      mapOf(
          DisputeFields.ADMIN_DECISION_ADMIN_ID to "admin",
          DisputeFields.ADMIN_DECISION_LENDER_PERCENT to 65L,
          DisputeFields.ADMIN_DECISION_DECIDED_AT to Timestamp(at),
      ) + changes

  /** The admin decision read from a dispute in ADMIN_REVIEW that stores [value]. */
  private fun adminDecisionRead(value: Any?): AdminDecision? =
      disputeFromDocument(
              "r1",
              stored(
                  DisputeFields.STAGE to "ADMIN_REVIEW",
                  DisputeFields.ADMIN_DECISION to value,
              ),
          )
          .adminDecision

  @Test
  fun readsAdminDecisionInAdminReviewStage() {
    assertEquals(
        AdminDecision(adminId = "admin", lenderPercent = 65, decidedAt = at),
        adminDecisionRead(adminDecision()),
    )
  }

  @Test
  fun adminDecisionIsReadOnlyInTheAdminReviewStage() {
    listOf("SETTLE", "LLM_PROPOSAL").forEach { stage ->
      assertNull(
          disputeFromDocument(
                  "r1",
                  stored(
                      DisputeFields.STAGE to stage,
                      DisputeFields.ADMIN_DECISION to adminDecision(),
                  ),
              )
              .adminDecision
      )
    }
  }

  @Test
  fun missingOrMalformedAdminDecisionReadsAsNull() {
    listOf(
            null,
            "65",
            listOf(65L),
            adminDecision(DisputeFields.ADMIN_DECISION_LENDER_PERCENT to null),
            adminDecision(DisputeFields.ADMIN_DECISION_LENDER_PERCENT to -1L),
            adminDecision(DisputeFields.ADMIN_DECISION_LENDER_PERCENT to 101L),
            adminDecision(DisputeFields.ADMIN_DECISION_LENDER_PERCENT to 65.5),
            adminDecision(DisputeFields.ADMIN_DECISION_LENDER_PERCENT to "65"),
        )
        .forEach { value -> assertNull(adminDecisionRead(value)) }
  }

  @Test
  fun adminDecisionWithMissingOptionalFieldsKeepsItsSplit() {
    assertEquals(
        AdminDecision(adminId = "", lenderPercent = 0, decidedAt = null),
        adminDecisionRead(
            adminDecision(
                DisputeFields.ADMIN_DECISION_ADMIN_ID to null,
                DisputeFields.ADMIN_DECISION_LENDER_PERCENT to 0L,
                DisputeFields.ADMIN_DECISION_DECIDED_AT to "not-a-timestamp",
            )
        ),
    )
  }

  @Test
  fun adminDecisionRejectsOutOfRangeLenderPercent() {
    listOf(-1, 101).forEach { invalid ->
      assertThrows(IllegalArgumentException::class.java) { AdminDecision("admin", invalid, at) }
    }
  }
}
