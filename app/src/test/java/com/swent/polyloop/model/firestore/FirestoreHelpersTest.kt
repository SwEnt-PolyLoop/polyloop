// Made with Claude.

package com.swent.polyloop.model.firestore

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.functions.FirebaseFunctionsException
import com.swent.polyloop.model.location.MapPoint
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FirestoreHelpersTest {

  private enum class Color {
    RED,
    BLUE,
  }

  private val firestoreError =
      FirebaseFirestoreException("unavailable", FirebaseFirestoreException.Code.UNAVAILABLE)

  // ---------- ids and field readers ----------

  @Test
  fun isValidDocumentIdRejectsBlankIdsAndSlashes() {
    assertTrue(isValidDocumentId("rental-1"))
    assertFalse(isValidDocumentId(""))
    assertFalse(isValidDocumentId("  "))
    assertFalse(isValidDocumentId("rentals/1"))
  }

  @Test
  fun intOrNullAcceptsOnlyLongsThatFitInAnInt() {
    assertEquals(15, intOrNull(15L))
    assertNull(intOrNull(12.5))
    assertNull(intOrNull("15"))
    assertNull(intOrNull(Int.MAX_VALUE.toLong() + 1))
    assertNull(intOrNull(null))
  }

  @Test
  fun enumOrNullFindsTheConstantByName() {
    assertEquals(Color.BLUE, enumOrNull<Color>("BLUE"))
    assertNull(enumOrNull<Color>("blue"))
    assertNull(enumOrNull<Color>(null))
  }

  @Test
  fun dateOrNullParsesIsoDatesOnly() {
    assertEquals(LocalDate.of(2026, 10, 20), dateOrNull("2026-10-20"))
    assertNull(dateOrNull("20.10.2026"))
    assertNull(dateOrNull(20261020L))
    assertNull(dateOrNull(null))
  }

  @Test
  fun instantOrNullReadsTimestampsOnly() {
    val instant = Instant.parse("2026-10-14T10:00:00Z")

    assertEquals(instant, instantOrNull(Timestamp(instant)))
    assertNull(instantOrNull("2026-10-14T10:00:00Z"))
    assertNull(instantOrNull(null))
  }

  @Test
  fun mapPointOrNullReadsGeoPointsOnly() {
    assertEquals(MapPoint(46.52, 6.57), mapPointOrNull(GeoPoint(46.52, 6.57)))
    assertNull(mapPointOrNull(mapOf("latitude" to 46.52, "longitude" to 6.57)))
    assertNull(mapPointOrNull("46.52, 6.57"))
    assertNull(mapPointOrNull(null))
  }

  // ---------- withFirebaseErrors ----------

  @Test
  fun withFirebaseErrorsReturnsTheResultOfTheBlock() = runTest {
    assertEquals(Result.success(1), withFirebaseErrors { Result.success(1) })
  }

  @Test
  fun withFirebaseErrorsTurnsFirebaseExceptionsIntoFailures() = runTest {
    val result = withFirebaseErrors<Int> { throw firestoreError }

    assertSame(firestoreError, result.exceptionOrNull())
  }

  @Test
  fun withFirebaseErrorsTurnsACancelledTaskIntoAFailure() = runTest {
    val cancelled = CancellationException("task cancelled by Firebase")

    val result = withFirebaseErrors<Int> { throw cancelled }

    assertSame(cancelled, result.exceptionOrNull())
  }

  @Test
  fun withFirebaseErrorsRethrowsWhenTheCallerIsCancelled() = runTest {
    var returned = false
    val job = launch {
      withFirebaseErrors<Int> { awaitCancellation() }
      returned = true
    }
    runCurrent()

    job.cancel()
    runCurrent()

    assertTrue(job.isCancelled)
    assertFalse(returned)
  }

  @Test(expected = IllegalStateException::class)
  fun withFirebaseErrorsDoesNotHideBugs() = runTest {
    withFirebaseErrors<Int> { throw IllegalStateException("bug") }
  }

  // ---------- confirmWrite ----------

  @Test
  fun confirmWriteIsTrueWhenTheServerConfirms() = runTest {
    assertTrue(confirmWrite { Tasks.forResult<Void>(null) })
  }

  @Test
  fun confirmWriteIsFalseWhenTheServerNeverConfirms() = runTest {
    assertFalse(confirmWrite { TaskCompletionSource<Void>().task })
  }

  // ---------- snapshotsAsFlow ----------

  private val query = mockk<Query>()
  private val registration = mockk<ListenerRegistration>(relaxed = true)
  private val listener = slot<EventListener<QuerySnapshot>>()

  private fun listenToQuery() {
    every { query.addSnapshotListener(capture(listener)) } returns registration
  }

  @Test
  fun snapshotsAsFlowEmitsEverySnapshotAndStopsListeningAfterwards() = runTest {
    listenToQuery()
    val first = mockk<QuerySnapshot> { every { size() } returns 1 }
    val second = mockk<QuerySnapshot> { every { size() } returns 2 }

    val sizes = async { query.snapshotsAsFlow { it.size() }.take(2).toList() }
    runCurrent()
    listener.captured.onEvent(first, null)
    listener.captured.onEvent(second, null)

    assertEquals(listOf(1, 2), sizes.await())
    verify { registration.remove() }
  }

  @Test
  fun snapshotsAsFlowThrowsReadErrorsToTheCollector() = runTest {
    listenToQuery()

    val error = async {
      var caught: Throwable? = null
      query.snapshotsAsFlow { it.size() }.catch { caught = it }.toList()
      caught
    }
    runCurrent()
    listener.captured.onEvent(null, firestoreError)

    assertSame(firestoreError, error.await())
  }

  @Test
  fun snapshotsAsFlowIgnoresAnEventWithoutSnapshotOrError() = runTest {
    listenToQuery()
    val snapshot = mockk<QuerySnapshot> { every { size() } returns 3 }

    val size = async { query.snapshotsAsFlow { it.size() }.first() }
    runCurrent()
    listener.captured.onEvent(null, null)
    listener.captured.onEvent(snapshot, null)

    assertEquals(3, size.await())
  }

  // ---------- snapshotsAsFlow on a document ----------

  private val document = mockk<DocumentReference>()
  private val documentListener = slot<EventListener<DocumentSnapshot>>()

  private fun listenToDocument() {
    every { document.addSnapshotListener(capture(documentListener)) } returns registration
  }

  @Test
  fun documentSnapshotsAsFlowEmitsEveryChangeAndStopsListeningAfterwards() = runTest {
    listenToDocument()
    val first = mockk<DocumentSnapshot> { every { id } returns "u1" }
    val second = mockk<DocumentSnapshot> { every { id } returns "u2" }

    val ids = async { document.snapshotsAsFlow { it.id }.take(2).toList() }
    runCurrent()
    documentListener.captured.onEvent(first, null)
    documentListener.captured.onEvent(second, null)

    assertEquals(listOf("u1", "u2"), ids.await())
    verify { registration.remove() }
  }

  @Test
  fun documentSnapshotsAsFlowThrowsReadErrorsToTheCollector() = runTest {
    listenToDocument()

    val error = async {
      var caught: Throwable? = null
      document.snapshotsAsFlow { it.id }.catch { caught = it }.toList()
      caught
    }
    runCurrent()
    documentListener.captured.onEvent(null, firestoreError)

    assertSame(firestoreError, error.await())
  }

  @Test
  fun documentSnapshotsAsFlowIgnoresAnEventWithoutSnapshotOrError() = runTest {
    listenToDocument()
    val snapshot = mockk<DocumentSnapshot> { every { id } returns "u9" }

    val id = async { document.snapshotsAsFlow { it.id }.first() }
    runCurrent()
    documentListener.captured.onEvent(null, null)
    documentListener.captured.onEvent(snapshot, null)

    assertEquals("u9", id.await())
  }

  // ---------- serverOnlySnapshotsAsFlow ----------

  private fun listenToQueryWithMetadata() {
    every { query.addSnapshotListener(MetadataChanges.INCLUDE, capture(listener)) } returns
        registration
  }

  private fun querySnapshot(size: Int, fromCache: Boolean) =
      mockk<QuerySnapshot> {
        every { size() } returns size
        every { metadata } returns
            mockk<SnapshotMetadata> { every { isFromCache } returns fromCache }
      }

  @Test
  fun snapshotsWithMetadataAsFlowGivesEverySnapshotTheCacheIncluded() = runTest {
    listenToQueryWithMetadata()

    val seen = async {
      query.snapshotsWithMetadataAsFlow { it.size() to it.metadata.isFromCache }.take(3).toList()
    }
    runCurrent()
    listener.captured.onEvent(querySnapshot(0, fromCache = true), null)
    listener.captured.onEvent(querySnapshot(1, fromCache = false), null)
    listener.captured.onEvent(querySnapshot(1, fromCache = true), null)

    // Unlike the server-confirmed flows, an empty result from the cache is given too.
    assertEquals(listOf(0 to true, 1 to false, 1 to true), seen.await())
  }

  @Test
  fun serverOnlySnapshotsAsFlowSkipsCachedResultsAndStopsListeningAfterwards() = runTest {
    listenToQueryWithMetadata()

    val sizes = async { query.serverOnlySnapshotsAsFlow { it.size() }.take(2).toList() }
    runCurrent()
    listener.captured.onEvent(querySnapshot(1, fromCache = true), null)
    listener.captured.onEvent(querySnapshot(2, fromCache = false), null)
    listener.captured.onEvent(querySnapshot(0, fromCache = true), null)
    listener.captured.onEvent(querySnapshot(0, fromCache = false), null)

    // A cached result is skipped whether it is empty or not.
    assertEquals(listOf(2, 0), sizes.await())
    verify { registration.remove() }
  }

  @Test
  fun serverOnlySnapshotsAsFlowThrowsReadErrorsToTheCollector() = runTest {
    listenToQueryWithMetadata()

    val error = async {
      var caught: Throwable? = null
      query.serverOnlySnapshotsAsFlow { it.size() }.catch { caught = it }.toList()
      caught
    }
    runCurrent()
    listener.captured.onEvent(null, firestoreError)

    assertSame(firestoreError, error.await())
  }

  /** A Cloud Function's refusal with [code] and [details]; its constructor is internal. */
  private fun refusal(
      details: Any?,
      code: FirebaseFunctionsException.Code = FirebaseFunctionsException.Code.FAILED_PRECONDITION,
  ): FirebaseFunctionsException =
      mockk(relaxed = true) {
        every { this@mockk.code } returns code
        every { this@mockk.details } returns details
      }

  @Test
  fun refusalReasonReadsTheReasonOfAFailedPrecondition() {
    assertEquals("WRONG_CODE", refusalReason(refusal(mapOf("reason" to "WRONG_CODE"))))
    assertEquals("ANYTHING", refusalReason(refusal(mapOf("reason" to "ANYTHING", "more" to 1))))
  }

  @Test
  fun refusalReasonIsNullWithoutAReason() {
    assertNull(refusalReason(refusal(details = null)))
    assertNull(refusalReason(refusal(details = "WRONG_CODE")))
    assertNull(refusalReason(refusal(mapOf("other" to "WRONG_CODE"))))
  }

  @Test
  fun refusalReasonIsNullForOtherErrors() {
    val denied =
        refusal(mapOf("reason" to "WRONG_CODE"), FirebaseFunctionsException.Code.PERMISSION_DENIED)
    assertNull(refusalReason(denied))
    assertNull(refusalReason(IllegalStateException("not a Function's refusal")))
  }
}
