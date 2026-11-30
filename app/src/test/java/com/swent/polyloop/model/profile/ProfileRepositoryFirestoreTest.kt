// Made with Claude.

package com.swent.polyloop.model.profile

import android.net.Uri
import com.google.android.gms.tasks.OnCompleteListener
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QueryDocumentSnapshot
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.HttpsCallableReference
import com.google.firebase.functions.HttpsCallableResult
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.UploadTask
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import java.time.Instant
import java.util.concurrent.Executor
import java.util.concurrent.TimeoutException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileRepositoryFirestoreTest {

  private lateinit var db: FirebaseFirestore
  private lateinit var document: DocumentReference
  private lateinit var repository: ProfileRepositoryFirestore

  @Before
  fun setUp() {
    db = mockk()
    document = mockk()
    val users = mockk<CollectionReference>()
    every { db.collection("users") } returns users
    every { users.document("uid123") } returns document
    every { document.set(any(), any()) } returns Tasks.forResult(null)

    repository = ProfileRepositoryFirestore(db)
  }

  @After
  fun tearDown() {
    unmockkStatic(Uri::class)
  }

  private fun profileExists(exists: Boolean) {
    val snapshot = mockk<DocumentSnapshot>()
    every { snapshot.exists() } returns exists
    every { document.get() } returns Tasks.forResult(snapshot)
  }

  private val unavailable =
      FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)

  private val john = UserProfile(uid = "uid123", name = "John", email = "john@epfl.ch")

  private fun snapshotWith(data: Map<String, Any?>?): DocumentSnapshot {
    val snapshot = mockk<DocumentSnapshot>()
    every { snapshot.data } returns data
    return snapshot
  }

  private val johnData = mapOf<String, Any?>("name" to "John", "email" to "john@epfl.ch")

  @Test
  fun createsProfileWithOnlyAppOwnedFieldsWhenMissing() = runTest {
    profileExists(false)

    val result = repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")

    assertEquals(Result.success(Unit), result)
    // Merged, so the fields Cloud Functions write (e.g. the rating) are kept.
    verify {
      document.set(
          mapOf("name" to "John", "email" to "john@epfl.ch", "photoUrl" to ""),
          SetOptions.merge(),
      )
    }
  }

  @Test
  fun doesNotWriteWhenProfileAlreadyExists() = runTest {
    profileExists(true)

    val result = repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")

    assertEquals(Result.success(Unit), result)
    verify(exactly = 0) { document.set(any(), any()) }
  }

  @Test
  fun failsWithCauseWhenProfileCannotBeRead() = runTest {
    every { document.get() } returns Tasks.forException(unavailable)

    val result = repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")

    assertSame(unavailable, result.exceptionOrNull())
  }

  @Test
  fun failsWithCauseWhenProfileCannotBeWritten() = runTest {
    profileExists(false)
    every { document.set(any(), any()) } returns Tasks.forException(unavailable)

    val result = repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")

    assertSame(unavailable, result.exceptionOrNull())
  }

  @Test
  fun failsWithTimeoutWhenTheWriteIsNeverConfirmed() = runTest {
    profileExists(false)
    // Like a write saved on the phone whose confirmation never comes (connection dropped).
    every { document.set(any(), any()) } returns TaskCompletionSource<Void>().task

    val result = repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")

    assertTrue(result.exceptionOrNull() is TimeoutException)
  }

  @Test
  fun taskCancelledByFirebaseIsReportedAsFailure() = runTest {
    every { document.get() } returns Tasks.forCanceled()

    val result = repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")

    assertTrue(result.exceptionOrNull() is CancellationException)
  }

  @Test
  fun callerCancellationIsRethrownInsteadOfReportedAsFailure() = runTest {
    // A read that never answers, so the call is still waiting when the caller is cancelled.
    every { document.get() } returns TaskCompletionSource<DocumentSnapshot>().task
    var result: Result<Unit>? = null

    val caller =
        launch(start = CoroutineStart.UNDISPATCHED) {
          result = repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")
        }
    caller.cancel()
    caller.join()

    assertTrue(caller.isCancelled)
    assertNull(result)
  }

  @Test
  fun errorsOtherThanFirebaseAreNotHidden() = runTest {
    val bug = IllegalArgumentException("Invalid document reference")
    every { document.get() } throws bug

    val thrown = runCatching {
      repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")
    }
        .exceptionOrNull()

    assertSame(bug, thrown)
  }

  @Test
  fun createProfileIfMissingFailsForAnInvalidIdWithoutCallingFirestore() = runTest {
    val blank = repository.createProfileIfMissing("", "john@epfl.ch", "John")
    val withSlash = repository.createProfileIfMissing("users/uid123", "john@epfl.ch", "John")

    assertTrue(blank.exceptionOrNull() is IllegalArgumentException)
    assertTrue(withSlash.exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { db.collection(any()) }
  }

  // ---------- getProfile ----------

  @Test
  fun getProfileReadsTheDocument() = runTest {
    every { document.get() } returns Tasks.forResult(snapshotWith(johnData))

    assertEquals(Result.success(john), repository.getProfile("uid123"))
  }

  @Test
  fun getProfileReturnsNullWhenThereIsNoProfile() = runTest {
    every { document.get() } returns Tasks.forResult(snapshotWith(null))

    assertEquals(Result.success(null), repository.getProfile("uid123"))
  }

  @Test
  fun getProfileReturnsNullForAnInvalidIdWithoutCallingFirestore() = runTest {
    assertEquals(Result.success(null), repository.getProfile(""))
    assertEquals(Result.success(null), repository.getProfile("users/uid123"))
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun getProfileFailsWithCauseWhenItCannotBeRead() = runTest {
    every { document.get() } returns Tasks.forException(unavailable)

    assertSame(unavailable, repository.getProfile("uid123").exceptionOrNull())
  }

  // ---------- observeProfile ----------

  @Test
  fun observeProfileEmitsEachChangeAndStopsListeningWhenCollectionStops() = runTest {
    val listener = slot<EventListener<DocumentSnapshot>>()
    val registration = mockk<ListenerRegistration>(relaxed = true)
    every { document.addSnapshotListener(capture(listener)) } returns registration
    val emitted = mutableListOf<UserProfile?>()

    val collector =
        launch(UnconfinedTestDispatcher(testScheduler)) {
          repository.observeProfile("uid123").toList(emitted)
        }
    listener.captured.onEvent(snapshotWith(johnData), null)
    listener.captured.onEvent(snapshotWith(johnData), null) // same data: not emitted again
    listener.captured.onEvent(snapshotWith(johnData + ("name" to "Johnny")), null)
    listener.captured.onEvent(snapshotWith(null), null) // profile deleted
    collector.cancelAndJoin()

    assertEquals(listOf(john, john.copy(name = "Johnny"), null), emitted)
    verify { registration.remove() }
  }

  @Test
  fun observeProfileThrowsTheReadErrorToTheCollector() = runTest {
    val listener = slot<EventListener<DocumentSnapshot>>()
    every { document.addSnapshotListener(capture(listener)) } returns mockk(relaxed = true)
    var caught: Throwable? = null

    launch(UnconfinedTestDispatcher(testScheduler)) {
      repository.observeProfile("uid123").catch { caught = it }.collect {}
    }
    listener.captured.onEvent(null, unavailable)

    assertSame(unavailable, caught)
  }

  @Test
  fun observeProfileEmitsNullForAnInvalidId() = runTest {
    assertNull(repository.observeProfile("").first())
    verify(exactly = 0) { db.collection(any()) }
  }

  // ---------- updateProfile ----------

  @Test
  fun updateProfileFailsForAnInvalidIdWithoutCallingFirestore() = runTest {
    val blank = repository.updateProfile(" ", "John", "")
    val withSlash = repository.updateProfile("users/uid123", "John", "")

    assertTrue(blank.exceptionOrNull() is IllegalArgumentException)
    assertTrue(withSlash.exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun updateProfileWritesOnlyNameAndPhoto() = runTest {
    every { document.update(any<Map<String, Any>>()) } returns Tasks.forResult(null)

    val result = repository.updateProfile("uid123", "Johnny", "https://example.com/john.jpg")

    assertEquals(Result.success(Unit), result)
    verify {
      document.update(mapOf("name" to "Johnny", "photoUrl" to "https://example.com/john.jpg"))
    }
  }

  @Test
  fun updateProfileFailsWithCauseWhenTheProfileIsMissing() = runTest {
    val notFound =
        FirebaseFirestoreException("no profile", FirebaseFirestoreException.Code.NOT_FOUND)
    every { document.update(any<Map<String, Any>>()) } returns Tasks.forException(notFound)

    assertSame(notFound, repository.updateProfile("uid123", "John", "").exceptionOrNull())
  }

  @Test
  fun updateProfileFailsWithTimeoutWhenTheWriteIsNeverConfirmed() = runTest {
    every { document.update(any<Map<String, Any>>()) } returns TaskCompletionSource<Void>().task

    val result = repository.updateProfile("uid123", "John", "")

    assertTrue(result.exceptionOrNull() is TimeoutException)
  }

  // ---------- uploadProfilePhoto ----------

  private val storage = mockk<FirebaseStorage>()
  private val photoRef = mockk<StorageReference>()
  private val localPhoto = mockk<Uri>()
  private val photoUri = "file:///data/profile_photos/photo.jpg"
  private val photoUrl = "https://storage.test/users/uid123/profile.jpg"

  private var storageAccesses = 0

  /** A repository whose Storage holds `users/uid123/profile.jpg`; counts each Storage access. */
  private fun uploadRepository(): ProfileRepositoryFirestore {
    // Uri is an Android class, empty in unit tests, so its parsing is replaced.
    mockkStatic(Uri::class)
    every { Uri.parse(photoUri) } returns localPhoto
    val root = mockk<StorageReference>()
    every { storage.reference } returns root
    every { root.child("users/uid123/profile.jpg") } returns photoRef
    val downloadUrl = mockk<Uri>()
    every { downloadUrl.toString() } returns photoUrl
    every { photoRef.downloadUrl } returns Tasks.forResult(downloadUrl)
    return ProfileRepositoryFirestore(
        db,
        storageProvider = {
          storageAccesses++
          storage
        },
    )
  }

  /** A finished upload, failed with [error] if it is set. */
  private fun finishedUpload(error: Exception? = null): UploadTask = mockk {
    every { isComplete } returns true
    every { isCanceled } returns false
    every { exception } returns error
    every { result } returns mockk()
    // Cancelling a finished upload does nothing, as in the real SDK.
    every { cancel() } returns false
  }

  private val storageError = FirebaseNetworkException("offline")

  /**
   * True when [error] is [storageError]. Coroutines rethrow a copy of an error that crosses the
   * upload's timeout, so the type and message are compared, not the object.
   */
  private fun isStorageError(error: Throwable?): Boolean =
      error is FirebaseNetworkException && error.message == storageError.message

  @Test
  fun uploadProfilePhotoUploadsAJpegAndReturnsItsDownloadUrl() = runTest {
    val repository = uploadRepository()
    val metadata = slot<StorageMetadata>()
    every { photoRef.putFile(localPhoto, capture(metadata)) } returns finishedUpload()

    val result = repository.uploadProfilePhoto("uid123", photoUri)

    assertEquals(Result.success(photoUrl), result)
    assertEquals("image/jpeg", metadata.captured.contentType)
  }

  @Test
  fun uploadProfilePhotoDoesNotChangeTheProfile() = runTest {
    val repository = uploadRepository()
    every { photoRef.putFile(any(), any()) } returns finishedUpload()

    repository.uploadProfilePhoto("uid123", photoUri)

    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun uploadProfilePhotoFailsWithTheCauseWhenTheUploadFails() = runTest {
    val repository = uploadRepository()
    every { photoRef.putFile(any(), any()) } returns finishedUpload(storageError)

    val result = repository.uploadProfilePhoto("uid123", photoUri)

    assertTrue(isStorageError(result.exceptionOrNull()))
    verify(exactly = 0) { photoRef.downloadUrl }
  }

  @Test
  fun uploadProfilePhotoFailsWithTheCauseWhenTheUrlCannotBeRead() = runTest {
    val repository = uploadRepository()
    every { photoRef.putFile(any(), any()) } returns finishedUpload()
    every { photoRef.downloadUrl } returns Tasks.forException(storageError)

    assertTrue(isStorageError(repository.uploadProfilePhoto("uid123", photoUri).exceptionOrNull()))
  }

  @Test
  fun uploadProfilePhotoFailsForAnInvalidIdWithoutCallingStorage() = runTest {
    val repository = uploadRepository()

    val blank = repository.uploadProfilePhoto(" ", photoUri)
    val withSlash = repository.uploadProfilePhoto("users/uid123", photoUri)

    assertTrue(blank.exceptionOrNull() is IllegalArgumentException)
    assertTrue(withSlash.exceptionOrNull() is IllegalArgumentException)
    assertEquals(0, storageAccesses)
  }

  @Test
  fun onlyUploadsTouchStorage() = runTest {
    val repository = uploadRepository()
    profileExists(true)
    every { document.update(any<Map<String, Any>>()) } returns Tasks.forResult(null)

    repository.createProfileIfMissing("uid123", "john@epfl.ch", "John")
    repository.updateProfile("uid123", "John", "")

    assertEquals(0, storageAccesses)
  }

  /** An upload that never finishes, as when offline; records whether it was cancelled. */
  private var uploadCancelled = false

  private fun neverEndingUpload(): UploadTask = mockk {
    every { isComplete } returns false
    every {
      addOnCompleteListener(any<Executor>(), any<OnCompleteListener<UploadTask.TaskSnapshot>>())
    } returns this
    every { cancel() } answers
        {
          uploadCancelled = true
          true
        }
  }

  @Test
  fun uploadProfilePhotoTimesOutAndCancelsAnUploadThatNeverEnds() = runTest {
    val repository = uploadRepository()
    every { photoRef.putFile(any(), any()) } returns neverEndingUpload()

    val result = repository.uploadProfilePhoto("uid123", photoUri)

    assertTrue(result.exceptionOrNull() is TimeoutException)
    assertTrue(uploadCancelled)
    verify(exactly = 0) { photoRef.downloadUrl }
  }

  @Test
  fun uploadProfilePhotoTimesOutWhenTheUrlIsNeverRead() = runTest {
    val repository = uploadRepository()
    every { photoRef.putFile(any(), any()) } returns finishedUpload()
    every { photoRef.downloadUrl } returns TaskCompletionSource<Uri>().task

    val result = repository.uploadProfilePhoto("uid123", photoUri)

    assertTrue(result.exceptionOrNull() is TimeoutException)
  }

  // ---------- reviews ----------

  private val reviewDate = Instant.parse("2026-11-20T10:15:00Z")
  private val review = Review("rental1", "author", "Alice", 4, "Drill", reviewDate)
  private val reviewData =
      mapOf(
          "authorId" to "author",
          "authorName" to "Alice",
          "stars" to 4L,
          "itemTitle" to "Drill",
          "createdAt" to Timestamp(reviewDate.epochSecond, reviewDate.nano),
      )

  private val reviews = mockk<CollectionReference>()
  private val reviewsQuery = mockk<Query>()
  private val reviewsListener = slot<EventListener<QuerySnapshot>>()

  private fun reviewsAreObserved() {
    every { document.collection("reviews") } returns reviews
    every { reviews.orderBy("createdAt", Query.Direction.DESCENDING) } returns reviewsQuery
    every {
      reviewsQuery.addSnapshotListener(MetadataChanges.INCLUDE, capture(reviewsListener))
    } returns mockk(relaxed = true)
  }

  private fun reviewDocument(id: String, data: Map<String, Any?>) =
      mockk<QueryDocumentSnapshot> {
        every { this@mockk.id } returns id
        every { getData(ServerTimestampBehavior.ESTIMATE) } returns data
      }

  private fun reviewsSnapshot(fromCache: Boolean, vararg documents: QueryDocumentSnapshot) =
      mockk<QuerySnapshot> {
        every { this@mockk.documents } returns documents.toList()
        every { isEmpty } returns documents.isEmpty()
        every { metadata } returns
            mockk<SnapshotMetadata> { every { isFromCache } returns fromCache }
      }

  /** Collects [observeReviews] while [events] are sent to its listener. */
  private fun TestScope.observedReviews(
      fromServer: Boolean,
      vararg events: QuerySnapshot,
  ): List<List<Review>> {
    reviewsAreObserved()
    val emitted = mutableListOf<List<Review>>()
    val collector =
        launch(UnconfinedTestDispatcher(testScheduler)) {
          repository.observeReviews("uid123", fromServer).toList(emitted)
        }
    events.forEach { reviewsListener.captured.onEvent(it, null) }
    collector.cancel()
    return emitted
  }

  @Test
  fun observeReviewsSkipsAMalformedReview() = runTest {
    val emitted =
        observedReviews(
            fromServer = false,
            reviewsSnapshot(
                fromCache = false,
                reviewDocument("rental1", reviewData),
                reviewDocument("rental2", reviewData - "stars"),
            ),
        )

    assertEquals(listOf(listOf(review)), emitted)
  }

  @Test
  fun observeReviewsByDefaultEmitsCachedReviewsButNotACachedEmptyList() = runTest {
    val emitted =
        observedReviews(
            fromServer = false,
            reviewsSnapshot(fromCache = true),
            reviewsSnapshot(fromCache = true, reviewDocument("rental1", reviewData)),
            reviewsSnapshot(fromCache = false, reviewDocument("rental1", reviewData)),
        )

    // The server's confirmation of the same list is not emitted again.
    assertEquals(listOf(listOf(review)), emitted)
  }

  @Test
  fun observeReviewsFromServerEmitsOnlyServerResults() = runTest {
    val emitted =
        observedReviews(
            fromServer = true,
            reviewsSnapshot(fromCache = true, reviewDocument("rental1", reviewData)),
            reviewsSnapshot(fromCache = false),
            reviewsSnapshot(fromCache = false, reviewDocument("rental1", reviewData)),
        )

    assertEquals(listOf(emptyList(), listOf(review)), emitted)
  }

  @Test
  fun observeReviewsThrowsTheReadErrorToTheCollector() = runTest {
    reviewsAreObserved()
    var caught: Throwable? = null

    launch(UnconfinedTestDispatcher(testScheduler)) {
      repository.observeReviews("uid123", fromServer = true).catch { caught = it }.collect {}
    }
    reviewsListener.captured.onEvent(null, unavailable)

    assertSame(unavailable, caught)
  }

  @Test
  fun observeReviewsIsEmptyForAnInvalidId() = runTest {
    assertEquals(emptyList<Review>(), repository.observeReviews("a/b").first())
    verify(exactly = 0) { db.collection(any()) }
  }

  private fun reviewIsRead(result: Task<DocumentSnapshot>) {
    val reviewRef = mockk<DocumentReference>()
    every { document.collection("reviews") } returns reviews
    every { reviews.document("rental1") } returns reviewRef
    every { reviewRef.get(Source.SERVER) } returns result
  }

  private fun reviewSnapshot(data: Map<String, Any?>?) =
      mockk<DocumentSnapshot> { every { getData(ServerTimestampBehavior.ESTIMATE) } returns data }

  @Test
  fun getReviewReadsTheReview() = runTest {
    reviewIsRead(Tasks.forResult(reviewSnapshot(reviewData)))

    assertEquals(Result.success(review), repository.getReview("uid123", "rental1"))
  }

  @Test
  fun getReviewIsNullWhenThereIsNoReviewOrItIsMalformed() = runTest {
    reviewIsRead(Tasks.forResult(reviewSnapshot(null)))
    assertEquals(Result.success(null), repository.getReview("uid123", "rental1"))

    reviewIsRead(Tasks.forResult(reviewSnapshot(reviewData + ("stars" to 9L))))
    assertEquals(Result.success(null), repository.getReview("uid123", "rental1"))
  }

  @Test
  fun getReviewFailsWithTheCauseWhenItCannotBeRead() = runTest {
    reviewIsRead(Tasks.forException(unavailable))

    assertSame(unavailable, repository.getReview("uid123", "rental1").exceptionOrNull())
  }

  @Test
  fun getReviewIsNullForInvalidIdsWithoutCallingFirestore() = runTest {
    assertEquals(Result.success(null), repository.getReview("", "rental1"))
    assertEquals(Result.success(null), repository.getReview("uid123", "a/b"))
    verify(exactly = 0) { db.collection(any()) }
  }

  // ---------- submitReview ----------

  private val functions = mockk<FirebaseFunctions>()
  private val callable = mockk<HttpsCallableReference>()
  private val sent = slot<Any>()

  private fun functionsRepository(): ProfileRepositoryFirestore {
    every { functions.getHttpsCallable(any()) } returns callable
    every { callable.call(capture(sent)) } returns Tasks.forResult(mockk<HttpsCallableResult>())
    return ProfileRepositoryFirestore(db, functionsProvider = { functions })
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
  fun submitReviewSendsTheRentalAndTheStars() = runTest {
    val repository = functionsRepository()

    assertEquals(Result.success(Unit), repository.submitReview("rental1", 4))

    verify { functions.getHttpsCallable("submitReview") }
    assertEquals(mapOf("rentalId" to "rental1", "stars" to 4), sent.captured)
  }

  @Test
  fun submitReviewOfARentalNotClosedFailsWithItsOwnException() = runTest {
    val repository = functionsRepository()
    refusedWith(mapOf("reason" to "NOT_CLOSED"))

    assertTrue(repository.submitReview("rental1", 4).exceptionOrNull() is RentalNotClosedException)
  }

  @Test
  fun submitReviewPassesAnyOtherFailureOnAsItIs() = runTest {
    val repository = functionsRepository()
    val refusals =
        listOf(
            refusedWith(details = null),
            refusedWith(mapOf("reason" to "SOMETHING_ELSE")),
            refusedWith(
                mapOf("reason" to "NOT_CLOSED"),
                code = FirebaseFunctionsException.Code.PERMISSION_DENIED,
            ),
            refusedWith(null, code = FirebaseFunctionsException.Code.INVALID_ARGUMENT),
        )

    refusals.forEach { refusal ->
      every { callable.call(any()) } returns Tasks.forException(refusal)
      assertSame(refusal, repository.submitReview("rental1", 4).exceptionOrNull())
    }

    val offline = FirebaseNetworkException("offline")
    every { callable.call(any()) } returns Tasks.forException(offline)
    assertSame(offline, repository.submitReview("rental1", 4).exceptionOrNull())
  }

  @Test
  fun submitReviewRefusesInvalidInputWithoutCallingTheServer() = runTest {
    val repository = functionsRepository()

    for ((rentalId, stars) in
        listOf("" to 4, " " to 4, "a/b" to 4, "rental1" to 0, "rental1" to 6)) {
      val error = repository.submitReview(rentalId, stars).exceptionOrNull()
      assertTrue("$rentalId, $stars", error is IllegalArgumentException)
    }
    verify(exactly = 0) { functions.getHttpsCallable(any()) }
  }

  @Test
  fun submitReviewSendsOneAndFiveStars() = runTest {
    val repository = functionsRepository()

    for (stars in listOf(1, 5)) {
      assertEquals(Result.success(Unit), repository.submitReview("rental1", stars))
      assertEquals(mapOf("rentalId" to "rental1", "stars" to stars), sent.captured)
    }
  }

  @Test
  fun onlySubmitReviewTouchesCloudFunctions() = runTest {
    var created = false
    val repository =
        ProfileRepositoryFirestore(
            db,
            functionsProvider = {
              created = true
              functions
            },
        )
    repository.getProfile("")
    assertFalse(created)

    every { functions.getHttpsCallable(any()) } returns callable
    every { callable.call(any()) } returns Tasks.forResult(mockk<HttpsCallableResult>())
    repository.submitReview("rental1", 5)
    assertTrue(created)
  }
}
