// Made with Claude.

package com.swent.polyloop.model.profile

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.firestore
import com.google.firebase.storage.storage
import com.swent.polyloop.utils.FirebaseEmulator
import com.swent.polyloop.utils.FirebaseEmulator.MAX_BYTES
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real [ProfileRepositoryFirestore] against the Firestore and Storage emulators (not
 * mocks), so these tests see how Firebase really behaves. Needs `firebase emulators:start`.
 */
@RunWith(AndroidJUnit4::class)
class ProfileRepositoryFirestoreEmulatorTest {

  // Created here (not in setUp): creating it does not contact Firestore yet, so connect() can still
  // switch it to the emulator.
  private val repository = ProfileRepositoryFirestore()

  // A new signed-in user for each test, so documents left by earlier runs never get in the way.
  // The rules let a user write only their own profile.
  private val email = "profile-${UUID.randomUUID()}@epfl.ch"
  private lateinit var uid: String

  @Before
  fun setUp() {
    FirebaseEmulator.connect()
    uid = runBlocking { FirebaseEmulator.signUpVerified(email) }
  }

  @After
  fun tearDown() {
    runBlocking { runCatching { photoRef().delete().await() } }
    photoFiles.forEach { it.delete() }
    Firebase.auth.signOut()
  }

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  // The photo files this test wrote in the app's cache, deleted after it.
  private val photoFiles = mutableListOf<File>()

  private fun photoRef() = Firebase.storage.reference.child("users/$uid/profile.jpg")

  /** A small file in the app's cache holding [bytes], as the camera would leave a photo. */
  private fun photoFile(bytes: ByteArray): String {
    val file = File(context.cacheDir, "photo-${UUID.randomUUID()}.jpg")
    file.writeBytes(bytes)
    photoFiles += file
    return Uri.fromFile(file).toString()
  }

  /** Writes a profile document as it is, like the seeded profiles, bypassing the repository. */
  private fun writeRawProfile(uid: String, fields: Map<String, Any>) {
    FirebaseEmulator.createDocumentAsAdmin("users/$uid", fields)
  }

  @Test
  fun getProfileReadsAProfileCreatedOnSignIn() {
    runBlocking {
      repository.createProfileIfMissing(uid, "John").getOrThrow()

      val profile = repository.getProfile(uid).getOrThrow()

      assertEquals(UserProfile(uid = uid, name = "John"), profile)
    }
  }

  @Test
  fun getProfileReturnsNullWhenThereIsNoProfile() {
    runBlocking { assertNull(repository.getProfile("test-${UUID.randomUUID()}").getOrThrow()) }
  }

  @Test
  fun getProfileKeepsAProfileWithoutRatingFields() {
    runBlocking {
      writeRawProfile(uid, mapOf("name" to "Vida", "photoUrl" to "https://example.com/vida.jpg"))

      val profile = repository.getProfile(uid).getOrThrow()

      assertEquals(UserProfile(uid, "Vida", "https://example.com/vida.jpg", 0.0, 0), profile)
    }
  }

  @Test
  fun updateProfileChangesNameAndPhotoAndKeepsTheRest() {
    runBlocking {
      writeRawProfile(
          uid,
          mapOf("name" to "John", "email" to email, "averageRating" to 4.5, "reviewCount" to 2),
      )

      // The rules accept only the user's own photo URL (or ""): the one a real upload to the
      // Storage emulator returns, used as it comes back.
      val photoUrl =
          repository.uploadProfilePhoto(uid, photoFile(byteArrayOf(1, 2, 3))).getOrThrow()

      repository.updateProfile(uid, "Johnny", photoUrl).getOrThrow()

      assertEquals(
          UserProfile(uid, "Johnny", photoUrl, 4.5, 2),
          repository.getProfile(uid).getOrThrow(),
      )
    }
  }

  @Test
  fun updateProfileFailsWhenThereIsNoProfile() {
    runBlocking {
      val error = repository.updateProfile(uid, "John", "").exceptionOrNull()

      // PERMISSION_DENIED rather than NOT_FOUND: the rules refuse an update with no profile.
      assertEquals(
          FirebaseFirestoreException.Code.PERMISSION_DENIED,
          (error as FirebaseFirestoreException).code,
      )
      assertNull(repository.getProfile(uid).getOrThrow())
    }
  }

  @Test
  fun observeProfileEmitsTheProfileAgainAfterAnUpdate() {
    runBlocking {
      writeRawProfile(uid, mapOf("name" to "John", "email" to email))
      val emitted = mutableListOf<UserProfile?>()
      val firstReceived = CompletableDeferred<Unit>()

      val collector = launch {
        repository.observeProfile(uid).collect {
          emitted += it
          firstReceived.complete(Unit)
        }
      }
      withTimeout(TIMEOUT_MS) { firstReceived.await() }
      repository.updateProfile(uid, "Johnny", "").getOrThrow()
      withTimeout(TIMEOUT_MS) { while (emitted.size < 2) delay(50) }
      collector.cancel()

      assertEquals(listOf("John", "Johnny"), emitted.map { it?.name })
    }
  }

  // ---------- uploadProfilePhoto ----------

  @Test
  fun uploadProfilePhotoStoresThePhotoUnderTheUserFolder() {
    runBlocking {
      val bytes = byteArrayOf(1, 2, 3)

      val url = repository.uploadProfilePhoto(uid, photoFile(bytes)).getOrThrow()

      assertArrayEquals(bytes, photoRef().getBytes(MAX_BYTES).await())
      assertEquals("image/jpeg", photoRef().metadata.await().contentType)
      // Download URLs encode the Storage path, "/" included.
      assertTrue(url.contains("users%2F$uid%2Fprofile.jpg"))
    }
  }

  @Test
  fun uploadProfilePhotoReplacesThePreviousPhoto() {
    runBlocking {
      val first = repository.uploadProfilePhoto(uid, photoFile(byteArrayOf(1))).getOrThrow()
      val second = repository.uploadProfilePhoto(uid, photoFile(byteArrayOf(2, 2))).getOrThrow()

      assertArrayEquals(byteArrayOf(2, 2), photoRef().getBytes(MAX_BYTES).await())
      // A new token in the URL, so an image cache keyed by URL shows the new photo.
      assertNotEquals(first, second)
    }
  }

  @Test
  fun uploadProfilePhotoFailsForAMissingFile() {
    runBlocking {
      val missing = Uri.fromFile(File(context.cacheDir, "missing-${UUID.randomUUID()}.jpg"))

      assertTrue(repository.uploadProfilePhoto(uid, missing.toString()).isFailure)
    }
  }

  @Test
  fun uploadProfilePhotoFailsForSomeoneElsesFolder() {
    runBlocking {
      val result = repository.uploadProfilePhoto("someone-else", photoFile(byteArrayOf(1)))

      assertTrue(result.isFailure)
    }
  }

  // ---------- reviews ----------

  private val day = Instant.parse("2026-11-20T10:00:00Z")

  /** A review of [revieweeId] for [rentalId], written as submitReview writes it. */
  private fun seedReview(
      revieweeId: String,
      rentalId: String,
      createdAt: Instant,
      fields: Map<String, Any?> = emptyMap(),
  ): Review {
    FirebaseEmulator.createDocumentAsAdmin(
        "users/$revieweeId/reviews/$rentalId",
        mapOf(
            "rentalId" to rentalId,
            "authorId" to "author-$rentalId",
            "authorName" to "Ana",
            "stars" to 4,
            "itemTitle" to "Camping tent",
            "createdAt" to Timestamp(createdAt.epochSecond, createdAt.nano),
        ) + fields,
    )
    return Review(rentalId, "author-$rentalId", "Ana", 4, "Camping tent", createdAt)
  }

  /** Seeds three reviews of [uid] and a malformed one; returns the valid ones, newest first. */
  private fun seedReviews(uid: String): List<Review> {
    val oldest = seedReview(uid, "rental-a", day)
    val newest = seedReview(uid, "rental-b", day.plusSeconds(7_200))
    val middle = seedReview(uid, "rental-c", day.plusSeconds(3_600))
    seedReview(uid, "rental-bad", day.plusSeconds(10_800), mapOf("stars" to 9))
    return listOf(newest, middle, oldest)
  }

  @Test
  fun observeReviewsReadsTheValidReviewsNewestFirst() {
    runBlocking {
      val expected = seedReviews(uid)

      withTimeout(TIMEOUT_MS) {
        assertEquals(expected, repository.observeReviews(uid).first { it.isNotEmpty() })
        assertEquals(expected, repository.observeReviews(uid, fromServer = true).first())
      }
    }
  }

  @Test
  fun observeReviewsEmitsAnEmptyListOnceTheServerConfirmsIt() {
    runBlocking {
      withTimeout(TIMEOUT_MS) {
        assertEquals(emptyList<Review>(), repository.observeReviews(uid).first())
        assertEquals(emptyList<Review>(), repository.observeReviews(uid, true).first())
      }
    }
  }

  @Test
  fun observeReviewsEmitsANewReviewLive() {
    runBlocking {
      val older = seedReview(uid, "rental-a", day)
      var newer: Review? = null

      val emitted =
          withTimeout(TIMEOUT_MS) {
            repository
                .observeReviews(uid, fromServer = true)
                .onEach {
                  // Added once the first list is shown, so that it reaches the flow as a change.
                  if (newer == null) newer = seedReview(uid, "rental-b", day.plusSeconds(60))
                }
                .first { it.size == 2 }
          }

      assertEquals(listOf(newer, older), emitted)
    }
  }

  @Test
  fun offlineOnlyTheDefaultReadAnswersFromTheCache() {
    runBlocking {
      val expected = seedReviews(uid)
      // Read once online, so the cache holds them.
      withTimeout(TIMEOUT_MS) { repository.observeReviews(uid, fromServer = true).first() }

      Firebase.firestore.disableNetwork().await()
      try {
        withTimeout(TIMEOUT_MS) { assertEquals(expected, repository.observeReviews(uid).first()) }
        assertNull(
            withTimeoutOrNull(OFFLINE_WAIT_MS) {
              repository.observeReviews(uid, fromServer = true).first()
            }
        )
      } finally {
        Firebase.firestore.enableNetwork().await()
      }
    }
  }

  @Test
  fun getReviewReadsTheReviewOfARental() {
    runBlocking {
      val review = seedReview(uid, "rental-a", day)
      seedReview(uid, "rental-bad", day, mapOf("authorId" to ""))

      assertEquals(review, repository.getReview(uid, "rental-a").getOrThrow())
      assertNull(repository.getReview(uid, "rental-bad").getOrThrow())
      assertNull(repository.getReview(uid, "rental-none").getOrThrow())
    }
  }

  @Test
  fun getReviewFailsForASignedOutUser() {
    runBlocking {
      seedReview(uid, "rental-a", day)
      Firebase.auth.signOut()

      val error = repository.getReview(uid, "rental-a").exceptionOrNull()

      assertEquals(
          FirebaseFirestoreException.Code.PERMISSION_DENIED,
          (error as FirebaseFirestoreException).code,
      )
    }
  }

  private companion object {
    const val TIMEOUT_MS = 10_000L
    // How long an offline read from the server is given to (wrongly) answer.
    const val OFFLINE_WAIT_MS = 2_000L
  }
}
