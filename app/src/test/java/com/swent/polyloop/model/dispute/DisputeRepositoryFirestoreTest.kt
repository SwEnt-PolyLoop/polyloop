// Made with Claude.

package com.swent.polyloop.model.dispute

import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.HttpsCallableReference
import com.google.firebase.functions.HttpsCallableResult
import com.swent.polyloop.model.handover.RentalChangedException
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [DisputeRepositoryFirestore] with Firebase mocked: each action calls the right Cloud Function
 * with the right data and turns a lost race into the exception the app expects. The Functions
 * themselves are tested in functions/test, on the emulator.
 */
class DisputeRepositoryFirestoreTest {

  private val db = mockk<FirebaseFirestore>()
  private val functions = mockk<FirebaseFunctions>()
  private val callable = mockk<HttpsCallableReference>()
  private val sent = slot<Any>()
  private val repository = DisputeRepositoryFirestore(db = db, functions = { functions })

  @Before
  fun setUp() {
    every { functions.getHttpsCallable(any()) } returns callable
    every { callable.call(capture(sent)) } returns Tasks.forResult(mockk<HttpsCallableResult>())
  }

  private fun assertCalled(name: String, data: Map<String, Any>) {
    verify { functions.getHttpsCallable(name) }
    assertEquals(data, sent.captured)
  }

  // ---------- actions ----------

  @Test
  fun proposeSendsTheSplit() = runTest {
    assertTrue(repository.propose("r1", 40).isSuccess)
    assertCalled("proposeSplit", mapOf("rentalId" to "r1", "lenderPercent" to 40))
  }

  @Test
  fun acceptSendsTheSplitTheUserSaw() = runTest {
    assertTrue(repository.accept("r1", 70).isSuccess)
    assertCalled("acceptSplit", mapOf("rentalId" to "r1", "lenderPercent" to 70))
  }

  @Test
  fun escalateSendsTheRentalId() = runTest {
    assertTrue(repository.escalate("r1").isSuccess)
    assertCalled("escalateDispute", mapOf("rentalId" to "r1"))
  }

  @Test
  fun openDisputeSendsTheRentalId() = runTest {
    assertTrue(repository.openDispute("r1").isSuccess)
    assertCalled("openDispute", mapOf("rentalId" to "r1"))
  }

  @Test
  fun acceptLlmProposalSendsTheAttemptTheUserSaw() = runTest {
    assertTrue(repository.acceptLlmProposal("r1", 2).isSuccess)
    assertCalled("acceptLlmProposal", mapOf("rentalId" to "r1", "attempt" to 2))
  }

  @Test
  fun rejectLlmProposalSendsTheRentalId() = runTest {
    assertTrue(repository.rejectLlmProposal("r1").isSuccess)
    assertCalled("rejectLlmProposal", mapOf("rentalId" to "r1"))
  }

  @Test
  fun retryLlmProposalSendsTheRentalId() = runTest {
    assertTrue(repository.retryLlmProposal("r1").isSuccess)
    assertCalled("retryLlmProposal", mapOf("rentalId" to "r1"))
  }

  @Test
  fun applyAdminDecisionSendsTheSplit() = runTest {
    assertTrue(repository.applyAdminDecision("r1", 55).isSuccess)
    assertCalled("applyAdminDecision", mapOf("rentalId" to "r1", "lenderPercent" to 55))
  }

  /** `getAdminReviews` answers with [data], as the Cloud Function returns it. */
  private fun adminReviewsAnswer(data: Any?) {
    // A real result: data is a field MockK can't stub, and the constructor isn't public.
    val result =
        HttpsCallableResult::class
            .java
            .getDeclaredConstructor(Any::class.java)
            .apply { isAccessible = true }
            .newInstance(data)
    every { callable.call() } returns Tasks.forResult(result)
  }

  @Test
  fun getAdminReviewsCallsTheFunctionAndReadsItsAnswer() = runTest {
    adminReviewsAnswer(
        mapOf(
            "reviews" to listOf(mapOf("rentalId" to "r1", "itemTitle" to "Tent", "deposit" to 60))
        )
    )

    val reviews = repository.getAdminReviews().getOrThrow()

    verify { functions.getHttpsCallable("getAdminReviews") }
    assertEquals(listOf(AdminReview("r1", "Tent", 60, emptyList())), reviews)
  }

  @Test
  fun getAdminReviewsFailsOnAnAnswerWithoutAListOrARefusal() = runTest {
    adminReviewsAnswer(null)
    assertTrue(repository.getAdminReviews().exceptionOrNull() is IllegalStateException)

    val refusal = mockk<FirebaseFunctionsException>(relaxed = true)
    every { callable.call() } returns Tasks.forException(refusal)
    assertSame(refusal, repository.getAdminReviews().exceptionOrNull())
  }

  /** Makes the next call refused with [code] and [details], as an HttpsError from a Function. */
  private fun refusedWith(
      details: Any?,
      code: FirebaseFunctionsException.Code = FirebaseFunctionsException.Code.FAILED_PRECONDITION,
  ): FirebaseFunctionsException {
    // Its constructor is internal to the SDK, so the error is a mock of the same class.
    val refusal = mockk<FirebaseFunctionsException>(relaxed = true)
    every { refusal.code } returns code
    every { refusal.details } returns details
    every { callable.call(any()) } returns Tasks.forException(refusal)
    return refusal
  }

  @Test
  fun aLostRaceIsReadFromTheReasonOfTheRefusal() = runTest {
    refusedWith(mapOf("reason" to "PROPOSAL_CHANGED"))
    assertTrue(repository.accept("r1", 70).exceptionOrNull() is ProposalChangedException)

    refusedWith(mapOf("reason" to "STAGE_CHANGED"))
    assertTrue(repository.propose("r1", 40).exceptionOrNull() is StageChangedException)
    assertTrue(repository.accept("r1", 70).exceptionOrNull() is StageChangedException)
    assertTrue(repository.escalate("r1").exceptionOrNull() is StageChangedException)
    assertTrue(repository.rejectLlmProposal("r1").exceptionOrNull() is StageChangedException)

    refusedWith(mapOf("reason" to "LLM_PROPOSAL_CHANGED"))
    listOf(
            repository.acceptLlmProposal("r1", 1),
            repository.rejectLlmProposal("r1"),
            repository.retryLlmProposal("r1"),
        )
        .forEach { assertTrue(it.exceptionOrNull() is LlmProposalChangedException) }
  }

  @Test
  fun anAdminDecisionOnADisputeDecidedMeanwhileIsAStageChange() = runTest {
    // E.g. another admin decided it first.
    refusedWith(mapOf("reason" to "STAGE_CHANGED"))

    assertTrue(repository.applyAdminDecision("r1", 55).exceptionOrNull() is StageChangedException)
  }

  @Test
  fun openDisputeOnARentalThatChangedIsARentalChangedException() = runTest {
    // E.g. "Item is fine" was sent first.
    refusedWith(mapOf("reason" to "RENTAL_CHANGED"))

    assertTrue(repository.openDispute("r1").exceptionOrNull() is RentalChangedException)
  }

  @Test
  fun anyOtherRefusalStaysAsItIs() = runTest {
    val refusals =
        listOf(
            refusedWith(details = null),
            refusedWith(mapOf("reason" to "SOMETHING_ELSE")),
            refusedWith(null, code = FirebaseFunctionsException.Code.UNAVAILABLE),
            refusedWith(
                mapOf("reason" to "STAGE_CHANGED"),
                code = FirebaseFunctionsException.Code.PERMISSION_DENIED,
            ),
        )

    refusals.forEach { refusal ->
      every { callable.call(any()) } returns Tasks.forException(refusal)
      assertSame(refusal, repository.propose("r1", 40).exceptionOrNull())
      assertSame(refusal, repository.openDispute("r1").exceptionOrNull())
      assertSame(refusal, repository.retryLlmProposal("r1").exceptionOrNull())
    }
  }

  // ---------- observeDispute ----------

  private val at = Instant.parse("2026-10-14T10:00:00Z")
  private val listener = slot<EventListener<DocumentSnapshot>>()

  /** A snapshot of `disputes/r1` holding [data] (null: no document). */
  private fun snapshot(data: Map<String, Any>?, fromCache: Boolean = false): DocumentSnapshot =
      mockk {
        every { getData(ServerTimestampBehavior.ESTIMATE) } returns data
        every { exists() } returns (data != null)
        every { metadata } returns
            mockk<SnapshotMetadata> { every { isFromCache } returns fromCache }
      }

  /** Mocks `disputes/r1` and returns it. */
  private fun disputeDocument(): DocumentReference {
    val collection = mockk<CollectionReference>()
    val document = mockk<DocumentReference>()
    every { db.collection(DisputeFields.COLLECTION) } returns collection
    every { collection.document("r1") } returns document
    return document
  }

  /** Observes `disputes/r1`, whose listener the test calls itself through [listener]. */
  private fun disputeIsObserved() {
    val document = disputeDocument()
    every { document.addSnapshotListener(MetadataChanges.INCLUDE, capture(listener)) } returns
        mockk<ListenerRegistration>(relaxed = true)
  }

  /**
   * Observes `disputes/r1`, whose listener receives [data] (null: no document) from the server on
   * subscribing.
   */
  private fun documentHolds(data: Map<String, Any>?) {
    val document = disputeDocument()
    every { document.addSnapshotListener(MetadataChanges.INCLUDE, capture(listener)) } answers
        {
          listener.captured.onEvent(snapshot(data), null)
          mockk(relaxed = true)
        }
  }

  @Test
  fun observeDisputeReadsTheDocument() = runTest {
    documentHolds(mapOf("stage" to "SETTLE", "escalatesAt" to Timestamp(at)))

    assertEquals(
        Dispute("r1", DisputeStage.SETTLE, emptyList(), at),
        repository.observeDispute("r1").first(),
    )
  }

  @Test
  fun observeDisputeGivesNullWithoutDocumentOrForAnInvalidId() = runTest {
    documentHolds(null)

    assertNull(repository.observeDispute("r1").first())
    // Only "r1" is mocked, so reaching Firestore for "a/b" would throw.
    assertNull(repository.observeDispute("a/b").first())
  }

  @Test
  fun observeDisputeEmitsNothingForAMissingDisputeFromTheCache() = runTest {
    disputeIsObserved()

    val dispute = async { repository.observeDispute("r1").first() }
    runCurrent()
    listener.captured.onEvent(snapshot(null, fromCache = true), null)
    runCurrent()

    assertTrue(dispute.isActive)
    dispute.cancel()
  }

  @Test
  fun observeDisputeEmitsNullForAMissingDisputeConfirmedByTheServer() = runTest {
    disputeIsObserved()

    val dispute = async { repository.observeDispute("r1").first() }
    runCurrent()
    listener.captured.onEvent(snapshot(null, fromCache = true), null)
    listener.captured.onEvent(snapshot(null, fromCache = false), null)

    assertNull(dispute.await())
  }

  @Test
  fun aDocumentThatBreaksTheSchemaEndsTheFlowWithAnError() = runTest {
    documentHolds(mapOf("stage" to "SETTLE", "escalatesAt" to "not a date"))
    var error: Throwable? = null

    val emitted = repository.observeDispute("r1").catch { error = it }.toList()

    assertTrue(emitted.isEmpty())
    assertTrue(error is IllegalStateException)
  }
}
