// Made with Claude.

package com.swent.polyloop.model.profile

import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FakeProfileRepositoryTest {

  private val john = UserProfile(uid = "u1", name = "John", email = "john@epfl.ch")
  private val failure = IllegalStateException("offline")

  // ---------- getProfile ----------

  @Test
  fun getProfileReturnsTheStoredProfile() = runTest {
    val repository = FakeProfileRepository(listOf(john))

    assertEquals(Result.success(john), repository.getProfile("u1"))
  }

  @Test
  fun getProfileReturnsNullForAUserWithoutProfile() = runTest {
    val repository = FakeProfileRepository(listOf(john))

    assertEquals(Result.success(null), repository.getProfile("someone-else"))
  }

  // ---------- createProfileIfMissing ----------

  @Test
  fun createProfileIfMissingStoresANewProfile() = runTest {
    val repository = FakeProfileRepository()

    val result = repository.createProfileIfMissing("u1", "john@epfl.ch", "John")

    assertEquals(Result.success(Unit), result)
    assertEquals(listOf(john), repository.profiles)
  }

  @Test
  fun createProfileIfMissingKeepsAnExistingProfile() = runTest {
    val rated = john.copy(averageRating = 4.5, reviewCount = 2)
    val repository = FakeProfileRepository(listOf(rated))

    repository.createProfileIfMissing("u1", "john@epfl.ch", "Johnny")

    assertEquals(listOf(rated), repository.profiles)
  }

  // ---------- updateProfile ----------

  @Test
  fun updateProfileChangesNameAndPhotoAndKeepsTheRest() = runTest {
    val rated = john.copy(averageRating = 4.5, reviewCount = 2)
    val repository = FakeProfileRepository(listOf(rated))

    val result = repository.updateProfile("u1", "Johnny", "https://example.com/john.jpg")

    assertEquals(Result.success(Unit), result)
    assertEquals(
        rated.copy(name = "Johnny", photoUrl = "https://example.com/john.jpg"),
        repository.getProfile("u1").getOrNull(),
    )
  }

  @Test
  fun updateProfileFailsWhenTheProfileIsMissing() = runTest {
    val repository = FakeProfileRepository()

    val result = repository.updateProfile("u1", "John", "")

    assertTrue(result.exceptionOrNull() is NoSuchElementException)
    assertTrue(repository.profiles.isEmpty())
  }

  // ---------- observeProfile ----------

  @Test
  fun observeProfileEmitsTheProfileAndEachChange() = runTest {
    val repository = FakeProfileRepository(listOf(john))
    val emitted = mutableListOf<UserProfile?>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      repository.observeProfile("u1").toList(emitted)
    }

    repository.updateProfile("u1", "Johnny", "")

    assertEquals(listOf(john, john.copy(name = "Johnny")), emitted)
  }

  @Test
  fun observeProfileEmitsNullUntilTheProfileIsCreated() = runTest {
    val repository = FakeProfileRepository()
    val emitted = mutableListOf<UserProfile?>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      repository.observeProfile("u1").toList(emitted)
    }

    repository.createProfileIfMissing("u1", "john@epfl.ch", "John")

    assertEquals(listOf(null, john), emitted)
  }

  @Test
  fun observeProfileIgnoresChangesToOtherProfiles() = runTest {
    val jane = UserProfile(uid = "u2", name = "Jane", email = "jane@epfl.ch")
    val repository = FakeProfileRepository(listOf(john, jane))
    val emitted = mutableListOf<UserProfile?>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      repository.observeProfile("u1").toList(emitted)
    }

    repository.updateProfile("u2", "Janet", "")

    assertEquals(listOf(john), emitted)
  }

  // ---------- failure and gate ----------

  @Test
  fun failureMakesEveryCallFail() = runTest {
    val repository = FakeProfileRepository(listOf(john), failure = failure)

    assertSame(failure, repository.getProfile("u1").exceptionOrNull())
    assertSame(failure, repository.createProfileIfMissing("u2", "a@epfl.ch", "A").exceptionOrNull())
    assertSame(failure, repository.updateProfile("u1", "John", "").exceptionOrNull())
    assertSame(failure, runCatching { repository.observeProfile("u1").first() }.exceptionOrNull())
    assertEquals(listOf(john), repository.profiles)
  }

  @Test
  fun gateHoldsObserversBeforeTheirFirstValue() = runTest {
    val gate = CompletableDeferred<Unit>()
    val repository = FakeProfileRepository(listOf(john), gate = gate)
    val emitted = mutableListOf<UserProfile?>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      repository.observeProfile("u1").toList(emitted)
    }
    assertTrue(emitted.isEmpty())

    gate.complete(Unit)

    assertEquals(listOf(john), emitted)
  }

  @Test
  fun gateHoldsCallsUntilItIsCompleted() = runTest {
    val gate = CompletableDeferred<Unit>()
    val repository = FakeProfileRepository(listOf(john), gate = gate)
    var result: Result<UserProfile?>? = null

    val call =
        launch(UnconfinedTestDispatcher(testScheduler)) { result = repository.getProfile("u1") }
    assertFalse(call.isCompleted)
    assertNull(result)

    gate.complete(Unit)
    call.join()

    assertEquals(Result.success(john), result)
  }

  // ---------- uploadProfilePhoto ----------

  @Test
  fun uploadProfilePhotoRecordsThePhotoAndReturnsItsUrl() = runTest {
    val repository = FakeProfileRepository(listOf(john))

    val result = repository.uploadProfilePhoto("u1", "file:///photo.jpg")

    assertEquals(Result.success(FakeProfileRepository.uploadedUrl("file:///photo.jpg")), result)
    assertEquals(listOf("u1" to "file:///photo.jpg"), repository.uploadedPhotos)
    // Uploading does not change the profile; updateProfile saves the URL.
    assertEquals(listOf(john), repository.profiles)
  }

  @Test
  fun uploadFailureFailsOnlyUploads() = runTest {
    val repository = FakeProfileRepository(listOf(john), uploadFailure = failure)

    val upload = repository.uploadProfilePhoto("u1", "file:///photo.jpg")
    val update = repository.updateProfile("u1", "Johnny", "")

    assertSame(failure, upload.exceptionOrNull())
    assertTrue(repository.uploadedPhotos.isEmpty())
    assertEquals(Result.success(Unit), update)
  }

  @Test
  fun failureAlsoFailsUploads() = runTest {
    val repository = FakeProfileRepository(listOf(john), failure = failure)

    assertSame(failure, repository.uploadProfilePhoto("u1", "file:///photo.jpg").exceptionOrNull())
    assertTrue(repository.uploadedPhotos.isEmpty())
  }

  @Test
  fun gateHoldsUploadsUntilItIsCompleted() = runTest {
    val gate = CompletableDeferred<Unit>()
    val repository = FakeProfileRepository(listOf(john), gate = gate)

    val call =
        launch(UnconfinedTestDispatcher(testScheduler)) {
          repository.uploadProfilePhoto("u1", "file:///photo.jpg")
        }
    assertFalse(call.isCompleted)

    gate.complete(Unit)
    call.join()

    assertEquals(1, repository.uploadedPhotos.size)
  }

  @Test
  fun updateFailureFailsOnlyProfileUpdates() = runTest {
    val repository = FakeProfileRepository(listOf(john), updateFailure = failure)

    val upload = repository.uploadProfilePhoto("u1", "file:///photo.jpg")
    val update = repository.updateProfile("u1", "Johnny", "")

    assertTrue(upload.isSuccess)
    assertSame(failure, update.exceptionOrNull())
    assertEquals(listOf(john), repository.profiles)
  }

  // ---------- reviews ----------

  private val older = Review("r1", "a1", "Ana", 5, "Drill", Instant.parse("2026-11-01T10:00:00Z"))
  private val newer = Review("r2", "a2", "Ben", 3, "Tent", Instant.parse("2026-11-02T10:00:00Z"))

  @Test
  fun observeReviewsEmitsNewestFirstAndEachChange() = runTest {
    val repository = FakeProfileRepository(reviews = mapOf("u1" to listOf(older)))
    val emitted = mutableListOf<List<Review>>()

    val collector =
        launch(UnconfinedTestDispatcher(testScheduler)) {
          repository.observeReviews("u1", fromServer = true).toList(emitted)
        }
    repository.setReviews("u1", listOf(older, newer))
    collector.cancel()

    assertEquals(listOf(listOf(older), listOf(newer, older)), emitted)
    assertEquals(listOf("u1" to true), repository.reviewObservations)
  }

  @Test
  fun observeReviewsIsEmptyForAUserWithoutReviews() = runTest {
    assertEquals(emptyList<Review>(), FakeProfileRepository().observeReviews("u1").first())
  }

  @Test
  fun observeReviewsThrowsTheFailure() = runTest {
    val repository = FakeProfileRepository(failure = failure)
    var caught: Throwable? = null

    repository.observeReviews("u1").catch { caught = it }.collect {}

    assertSame(failure, caught)
  }

  @Test
  fun observeReviewsIsEmptyForAnInvalidUid() = runTest {
    for (uid in listOf("", " ", "a/b")) {
      val repository =
          FakeProfileRepository(failure = failure, reviews = mapOf(uid to listOf(older)))

      assertEquals(emptyList<Review>(), repository.observeReviews(uid, fromServer = true).first())
      assertEquals(listOf(uid to true), repository.reviewObservations)
    }
  }

  @Test
  fun getReviewIsNullForAnInvalidId() = runTest {
    for ((revieweeId, rentalId) in
        listOf("" to "r1", " " to "r1", "a/b" to "r1", "u1" to "", "u1" to " ", "u1" to "a/b")) {
      val repository =
          FakeProfileRepository(failure = failure, reviews = mapOf(revieweeId to listOf(older)))

      assertEquals(Result.success(null), repository.getReview(revieweeId, rentalId))
    }
  }

  @Test
  fun gateDoesNotHoldReviewsOfAnInvalidId() = runTest {
    val repository = FakeProfileRepository(gate = CompletableDeferred())

    val review = async(UnconfinedTestDispatcher(testScheduler)) { repository.getReview("u1", "") }
    val reviews =
        async(UnconfinedTestDispatcher(testScheduler)) { repository.observeReviews("a/b").first() }

    assertTrue(review.isCompleted)
    assertTrue(reviews.isCompleted)
    assertEquals(Result.success(null), review.await())
    assertEquals(emptyList<Review>(), reviews.await())
  }

  @Test
  fun getReviewFindsTheReviewOfTheRental() = runTest {
    val repository = FakeProfileRepository(reviews = mapOf("u1" to listOf(older, newer)))

    assertEquals(Result.success(newer), repository.getReview("u1", "r2"))
    assertEquals(Result.success(null), repository.getReview("u1", "r3"))
    assertEquals(Result.success(null), repository.getReview("u2", "r2"))
  }

  @Test
  fun getReviewFailsWithTheFailure() = runTest {
    val repository = FakeProfileRepository(failure = failure)

    assertSame(failure, repository.getReview("u1", "r1").exceptionOrNull())
  }

  @Test
  fun gateHoldsGetReviewUntilItIsCompleted() = runTest {
    val gate = CompletableDeferred<Unit>()
    val repository = FakeProfileRepository(gate = gate, reviews = mapOf("u1" to listOf(older)))

    val call = async(UnconfinedTestDispatcher(testScheduler)) { repository.getReview("u1", "r1") }
    assertFalse(call.isCompleted)

    gate.complete(Unit)

    assertEquals(Result.success(older), call.await())
  }

  // ---------- submitReview ----------

  @Test
  fun submitReviewRecordsEachReview() = runTest {
    val repository = FakeProfileRepository()

    assertEquals(Result.success(Unit), repository.submitReview("r1", 5))
    repository.submitReview("r2", 2)

    assertEquals(listOf("r1" to 5, "r2" to 2), repository.submittedReviews)
  }

  @Test
  fun submitReviewRefusesInvalidInputAndRecordsNothing() = runTest {
    val repository = FakeProfileRepository()

    for ((rentalId, stars) in listOf("" to 4, " " to 4, "a/b" to 4, "r1" to 0, "r1" to 6)) {
      val error = repository.submitReview(rentalId, stars).exceptionOrNull()

      assertTrue("$rentalId, $stars", error is IllegalArgumentException)
    }
    assertTrue(repository.submittedReviews.isEmpty())
  }

  @Test
  fun submitReviewAcceptsOneAndFiveStars() = runTest {
    val repository = FakeProfileRepository()

    assertEquals(Result.success(Unit), repository.submitReview("r1", 1))
    assertEquals(Result.success(Unit), repository.submitReview("r2", 5))

    assertEquals(listOf("r1" to 1, "r2" to 5), repository.submittedReviews)
  }

  @Test
  fun submitFailureFailsOnlyReviewsSent() = runTest {
    val repository = FakeProfileRepository(listOf(john), submitFailure = failure)

    assertSame(failure, repository.submitReview("r1", 5).exceptionOrNull())
    assertEquals(Result.success(john), repository.getProfile("u1"))
    assertTrue(repository.submittedReviews.isEmpty())
  }

  @Test
  fun failureAlsoFailsReviewsSent() = runTest {
    val repository = FakeProfileRepository(failure = failure)

    assertSame(failure, repository.submitReview("r1", 5).exceptionOrNull())
    assertTrue(repository.submittedReviews.isEmpty())
  }
}
