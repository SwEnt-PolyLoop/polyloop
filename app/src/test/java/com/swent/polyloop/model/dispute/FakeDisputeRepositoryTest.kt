// Made with Claude.

package com.swent.polyloop.model.dispute

import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeDisputeRepositoryTest {

  private val now = Instant.parse("2026-10-02T10:00:00Z")
  private val proposal = Proposal("lender", 70, now.minusSeconds(3600))
  private val open =
      Dispute("rental", DisputeStage.SETTLE, listOf(proposal), now.plusSeconds(86_400))

  /** The user each call acts as; null when nobody is signed in. */
  private var uid: String? = "borrower"

  private fun repository(dispute: Dispute = open) =
      FakeDisputeRepository(listOf(dispute), currentUid = { uid }, clock = { now })

  private suspend fun FakeDisputeRepository.current() = observeDispute("rental").first()!!

  @Test
  fun observeDisputeGivesNullForARentalWithoutDispute() = runTest {
    assertNull(repository().observeDispute("other").first())
  }

  @Test
  fun observersSeeWhatIsPutAndRemoved() = runTest {
    val repository = repository()
    val settled = open.copy(agreedAt = now)

    repository.put(settled)
    assertEquals(settled, repository.observeDispute("rental").first())

    repository.remove("rental")
    assertNull(repository.observeDispute("rental").first())
  }

  @Test
  fun proposeAddsTheLatestProposal() = runTest {
    val repository = repository()

    assertTrue(repository.propose("rental", 40).isSuccess)

    assertEquals(listOf(proposal, Proposal("borrower", 40, now)), repository.current().proposals)
  }

  @Test
  fun acceptSettlesTheDispute() = runTest {
    val repository = repository()

    assertTrue(repository.accept("rental", 70).isSuccess)

    assertEquals(now, repository.current().agreedAt)
  }

  @Test
  fun acceptFailsOnTheUsersOwnProposal() = runTest {
    val repository = repository()
    uid = "lender"

    assertTrue(repository.accept("rental", 70).isFailure)
    assertNull(repository.current().agreedAt)
  }

  @Test
  fun acceptFailsAndSettlesNothingWhenTheProposalChanged() = runTest {
    val repository = repository()

    val result = repository.accept("rental", 60)

    assertTrue(result.exceptionOrNull() is ProposalChangedException)
    assertNull(repository.current().agreedAt)
  }

  @Test
  fun acceptingASplitTheUserReplacedWithTheirOwnIsAProposalChange() = runTest {
    val repository = repository()
    repository.propose("rental", 60)

    val result = repository.accept("rental", 70)

    assertTrue(result.exceptionOrNull() is ProposalChangedException)
    assertNull(repository.current().agreedAt)
  }

  @Test
  fun acceptFailsWithoutAProposal() = runTest {
    assertTrue(repository(open.copy(proposals = emptyList())).accept("rental", 70).isFailure)
  }

  @Test
  fun proposeFailsOnTheSplitAlreadyOnTheTable() = runTest {
    val repository = repository()

    assertTrue(repository.propose("rental", 70).isFailure)
    assertEquals(listOf(proposal), repository.current().proposals)
  }

  @Test
  fun proposeOnceSettledIsAStageChange() = runTest {
    val result = repository(open.copy(agreedAt = now)).propose("rental", 50)

    assertTrue(result.exceptionOrNull() is StageChangedException)
  }

  @Test
  fun aCallPastEscalatesAtMovesTheDisputeOnByItselfAndIsAStageChange() = runTest {
    val repository = repository(open.copy(escalatesAt = now))

    val result = repository.accept("rental", 70)

    assertTrue(result.exceptionOrNull() is StageChangedException)
    val dispute = repository.current()
    assertEquals(DisputeStage.LLM_PROPOSAL, dispute.stage)
    assertNull(dispute.escalatedBy)
    assertNull(dispute.agreedAt)
  }

  @Test
  fun aDisputeWithoutEscalatesAtNeverMovesOnByItself() = runTest {
    val repository = repository(open.copy(escalatesAt = null))

    assertTrue(repository.accept("rental", 70).isSuccess)
    assertEquals(DisputeStage.SETTLE, repository.current().stage)
  }

  @Test
  fun callsFailWhenNobodyIsSignedIn() = runTest {
    val repository = repository()
    uid = null

    assertTrue(repository.propose("rental", 40).isFailure)
    assertEquals(listOf(proposal), repository.current().proposals)
  }

  @Test
  fun escalateMovesOnToTheLlmProposalAndRecordsWhoEscalated() = runTest {
    val repository = repository()
    uid = "lender"

    assertTrue(repository.escalate("rental").isSuccess)

    val dispute = repository.current()
    assertEquals(DisputeStage.LLM_PROPOSAL, dispute.stage)
    assertEquals("lender", dispute.escalatedBy)
    assertEquals(LlmProposal(LlmProposalStatus.PENDING, attempt = 1), dispute.llmProposal)
  }

  @Test
  fun escalateOutsideDirectSettlementIsAStageChangeAndChangesNothing() = runTest {
    val repository = repository(open.copy(stage = DisputeStage.LLM_PROPOSAL))

    val result = repository.escalate("rental")

    assertTrue(result.exceptionOrNull() is StageChangedException)
    assertEquals(DisputeStage.LLM_PROPOSAL, repository.current().stage)
  }

  @Test
  fun openDisputeStartsDirectSettlementFor30Days() = runTest {
    val repository = FakeDisputeRepository(currentUid = { uid }, clock = { now })

    assertTrue(repository.openDispute("rental").isSuccess)

    assertEquals(
        Dispute("rental", DisputeStage.SETTLE, emptyList(), now.plus(Duration.ofDays(30))),
        repository.current(),
    )
  }

  @Test
  fun openDisputeKeepsAnOpenDisputeAndFailsWhenNobodyIsSignedIn() = runTest {
    val repository = repository()
    assertTrue(repository.openDispute("rental").isSuccess)
    assertEquals(open, repository.current())

    uid = null
    assertTrue(repository.openDispute("other").isFailure)
    assertNull(repository.observeDispute("other").first())
  }

  @Test
  fun callsFailForAMissingDispute() = runTest {
    assertTrue(repository().propose("other", 50).isFailure)
  }

  @Test
  fun failureMakesCallsAndObserversFail() = runTest {
    val repository = repository()
    repository.failure = IOException("offline")

    assertTrue(repository.escalate("rental").isFailure)
    try {
      repository.observeDispute("rental").first()
      fail("The observer should throw the failure")
    } catch (e: IOException) {
      assertEquals("offline", e.message)
    }
  }

  // ---------- LLM proposal ----------

  private val ready = LlmProposal(LlmProposalStatus.READY, attempt = 2, lenderPercent = 55)

  /** [open] moved on to the LLM proposal, with [llm] as its proposal. */
  private fun atLlm(llm: LlmProposal? = ready) =
      open.copy(stage = DisputeStage.LLM_PROPOSAL, escalatedBy = "lender", llmProposal = llm)

  @Test
  fun anAutomaticEscalationAlsoWaitsForTheFirstAttempt() = runTest {
    val repository = repository(open.copy(escalatesAt = now.minusSeconds(1)))

    repository.propose("rental", 40)

    assertEquals(
        LlmProposal(LlmProposalStatus.PENDING, attempt = 1),
        repository.current().llmProposal,
    )
  }

  @Test
  fun acceptingTheLlmProposalOnceRecordsTheUserWithoutSettling() = runTest {
    val repository = repository(atLlm())

    assertTrue(repository.acceptLlmProposal("rental", 2).isSuccess)
    assertTrue(repository.acceptLlmProposal("rental", 2).isSuccess)

    val dispute = repository.current()
    assertEquals(setOf("borrower"), dispute.llmProposal?.acceptedBy)
    assertNull(dispute.agreedAt)
  }

  @Test
  fun bothAcceptancesSettleTheDispute() = runTest {
    val repository = repository(atLlm(ready.copy(acceptedBy = setOf("lender"))))

    assertTrue(repository.acceptLlmProposal("rental", 2).isSuccess)

    val dispute = repository.current()
    assertEquals(setOf("lender", "borrower"), dispute.llmProposal?.acceptedBy)
    assertEquals(now, dispute.agreedAt)
  }

  @Test
  fun acceptingAnotherAttemptIsAnLlmProposalChange() = runTest {
    val repository = repository(atLlm())

    val result = repository.acceptLlmProposal("rental", 1)

    assertTrue(result.exceptionOrNull() is LlmProposalChangedException)
    assertEquals(atLlm(), repository.current())
  }

  @Test
  fun anLlmProposalThatIsNotReadyCannotBeAccepted() = runTest {
    listOf(
            LlmProposal(LlmProposalStatus.PENDING, attempt = 2),
            LlmProposal(LlmProposalStatus.FAILED, attempt = 2),
            LlmProposal(LlmProposalStatus.FAILED, attempt = 2, isMalformed = true),
        )
        .forEach { llm ->
          val repository = repository(atLlm(llm))

          val result = repository.acceptLlmProposal("rental", 2)

          assertTrue(result.isFailure)
          assertTrue(result.exceptionOrNull() !is LlmProposalChangedException)
          assertEquals(atLlm(llm), repository.current())
        }
  }

  @Test
  fun rejectingAReadyOrFailedProposalGoesToAdminReview() = runTest {
    listOf(
            ready.copy(acceptedBy = setOf("borrower")),
            LlmProposal(LlmProposalStatus.FAILED, attempt = 3),
            LlmProposal(LlmProposalStatus.FAILED, attempt = 1, isMalformed = true),
        )
        .forEach { llm ->
          val repository = repository(atLlm(llm))

          assertTrue(repository.rejectLlmProposal("rental").isSuccess)

          val dispute = repository.current()
          assertEquals(DisputeStage.ADMIN_REVIEW, dispute.stage)
          assertEquals("borrower", dispute.escalatedBy)
          assertNull(dispute.agreedAt)
        }
  }

  @Test
  fun rejectingAPendingProposalIsAnLlmProposalChange() = runTest {
    val pending = atLlm(LlmProposal(LlmProposalStatus.PENDING, attempt = 2))
    val repository = repository(pending)

    val result = repository.rejectLlmProposal("rental")

    assertTrue(result.exceptionOrNull() is LlmProposalChangedException)
    assertEquals(pending, repository.current())
  }

  @Test
  fun retryStartsTheNextAttemptOfAFailedProposal() = runTest {
    val repository = repository(atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = 2)))

    assertTrue(repository.retryLlmProposal("rental").isSuccess)

    assertEquals(
        LlmProposal(LlmProposalStatus.PENDING, attempt = 3),
        repository.current().llmProposal,
    )
  }

  @Test
  fun retryingAPendingReadyOrMalformedProposalIsAnLlmProposalChange() = runTest {
    listOf(
            LlmProposal(LlmProposalStatus.PENDING, attempt = 2),
            ready,
            LlmProposal(LlmProposalStatus.FAILED, attempt = 1, isMalformed = true),
        )
        .forEach { llm ->
          val repository = repository(atLlm(llm))

          val result = repository.retryLlmProposal("rental")

          assertTrue(result.exceptionOrNull() is LlmProposalChangedException)
          assertEquals(atLlm(llm), repository.current())
        }
  }

  @Test
  fun retryFailsWithNoAttemptLeft() = runTest {
    val failed = atLlm(LlmProposal(LlmProposalStatus.FAILED, attempt = MAX_LLM_ATTEMPTS))
    val repository = repository(failed)

    val result = repository.retryLlmProposal("rental")

    assertTrue(result.isFailure)
    assertTrue(result.exceptionOrNull() !is LlmProposalChangedException)
    assertEquals(failed, repository.current())
  }

  @Test
  fun answeringOutsideTheLlmStageOrOnceSettledIsAStageChange() = runTest {
    listOf(open, atLlm().copy(stage = DisputeStage.ADMIN_REVIEW), atLlm().copy(agreedAt = now))
        .forEach { dispute ->
          val repository = repository(dispute)

          listOf(
                  repository.acceptLlmProposal("rental", 2),
                  repository.rejectLlmProposal("rental"),
                  repository.retryLlmProposal("rental"),
              )
              .forEach { assertTrue(it.exceptionOrNull() is StageChangedException) }
          assertEquals(dispute, repository.current())
        }
  }

  @Test
  fun answeringFailsWithoutAProposalOrWhenNobodyIsSignedIn() = runTest {
    val repository = repository(atLlm(llm = null))
    assertTrue(repository.acceptLlmProposal("rental", 1).isFailure)

    uid = null
    val signedOut = repository(atLlm())
    assertTrue(signedOut.acceptLlmProposal("rental", 2).isFailure)
    assertTrue(signedOut.rejectLlmProposal("rental").isFailure)
    assertTrue(signedOut.retryLlmProposal("rental").isFailure)
    assertEquals(atLlm(), signedOut.current())
  }

  @Test
  fun failureMakesTheLlmAnswersFail() = runTest {
    val error = IOException("offline")
    val repository = repository(atLlm())
    repository.failure = error

    assertEquals(error, repository.acceptLlmProposal("rental", 2).exceptionOrNull())
    assertEquals(error, repository.rejectLlmProposal("rental").exceptionOrNull())
    assertEquals(error, repository.retryLlmProposal("rental").exceptionOrNull())
  }

  // ---------- applyAdminDecision ----------

  private val inAdminReview = atLlm(llm = null).copy(stage = DisputeStage.ADMIN_REVIEW)

  @Test
  fun anAdminDecisionSettlesADisputeInAdminReview() = runTest {
    uid = "admin"
    val repository = repository(inAdminReview)

    assertTrue(repository.applyAdminDecision("rental", 55).isSuccess)

    assertEquals(
        inAdminReview.copy(agreedAt = now, adminDecision = AdminDecision("admin", 55, now)),
        repository.current(),
    )
    assertEquals(mapOf("rental" to AdminDecisionSent("admin", 55)), repository.adminDecisions)
  }

  @Test
  fun theSameDecisionSentAgainSucceedsWithoutAChange() = runTest {
    uid = "admin"
    var time = now
    val repository =
        FakeDisputeRepository(listOf(inAdminReview), currentUid = { uid }, clock = { time })
    repository.applyAdminDecision("rental", 55)
    time = now.plusSeconds(60)

    assertTrue(repository.applyAdminDecision("rental", 55).isSuccess)

    assertEquals(now, repository.current().agreedAt)
    assertEquals(AdminDecision("admin", 55, now), repository.current().adminDecision)
    assertEquals(mapOf("rental" to AdminDecisionSent("admin", 55)), repository.adminDecisions)
  }

  @Test
  fun anotherSplitOrAnotherAdminOnADecidedDisputeIsAStageChange() = runTest {
    uid = "admin"
    val repository = repository(inAdminReview)
    repository.applyAdminDecision("rental", 55)

    assertTrue(
        repository.applyAdminDecision("rental", 60).exceptionOrNull() is StageChangedException
    )
    uid = "another admin"
    assertTrue(
        repository.applyAdminDecision("rental", 55).exceptionOrNull() is StageChangedException
    )

    assertEquals(mapOf("rental" to AdminDecisionSent("admin", 55)), repository.adminDecisions)
  }

  @Test
  fun aStoredDecisionSentAgainByItsAdminSucceeds() = runTest {
    uid = "admin"
    val decided =
        inAdminReview.copy(agreedAt = now, adminDecision = AdminDecision("admin", 55, now))
    val repository = repository(decided)

    assertTrue(repository.applyAdminDecision("rental", 55).isSuccess)
    assertTrue(
        repository.applyAdminDecision("rental", 60).exceptionOrNull() is StageChangedException
    )
    assertEquals(decided, repository.current())
  }

  @Test
  fun anAdminDecisionOutsideAdminReviewOrOnASettledDisputeIsAStageChange() = runTest {
    uid = "admin"
    listOf(open, atLlm(), inAdminReview.copy(agreedAt = now)).forEach { dispute ->
      val repository = repository(dispute)

      val result = repository.applyAdminDecision("rental", 55)

      assertTrue(result.exceptionOrNull() is StageChangedException)
      assertEquals(dispute, repository.current())
      assertTrue(repository.adminDecisions.isEmpty())
    }
  }

  @Test
  fun anAdminDecisionFailsOutOfRangeForAMissingDisputeOnFailureOrSignedOut() = runTest {
    uid = "admin"
    val repository = repository(inAdminReview)
    assertTrue(repository.applyAdminDecision("rental", -1).isFailure)
    assertTrue(repository.applyAdminDecision("rental", 101).isFailure)
    assertTrue(repository.applyAdminDecision("missing", 55).isFailure)
    val error = IOException("offline")
    repository.failure = error
    assertEquals(error, repository.applyAdminDecision("rental", 55).exceptionOrNull())
    repository.failure = null
    uid = null
    assertTrue(repository.applyAdminDecision("rental", 55).isFailure)

    assertEquals(inAdminReview, repository.current())
    assertTrue(repository.adminDecisions.isEmpty())
  }

  // ---------- getAdminReviews ----------

  private val review = AdminReview("rental", "Camping tent", 60, emptyList())

  @Test
  fun getAdminReviewsGivesTheReviewsUntilTheirDisputeIsSettled() = runTest {
    uid = "admin"
    val other = review.copy(rentalId = "other")
    val repository = repository(inAdminReview)
    repository.adminReviews = listOf(review, other)

    assertEquals(listOf(review, other), repository.getAdminReviews().getOrThrow())

    repository.applyAdminDecision("rental", 55)
    assertEquals(listOf(other), repository.getAdminReviews().getOrThrow())
  }

  @Test
  fun getAdminReviewsFailsSignedOutOrOnFailure() = runTest {
    val repository = repository(inAdminReview)
    repository.adminReviews = listOf(review)
    val error = IOException("offline")
    repository.failure = error
    assertEquals(error, repository.getAdminReviews().exceptionOrNull())

    repository.failure = null
    val readError = IOException("reload failed")
    repository.adminReviewsFailure = readError
    assertEquals(readError, repository.getAdminReviews().exceptionOrNull())

    repository.adminReviewsFailure = null
    uid = null
    assertTrue(repository.getAdminReviews().isFailure)
  }
}
