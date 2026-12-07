// Made with Claude.

package com.swent.polyloop.model.handover

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.firestore
import com.swent.polyloop.utils.FirebaseEmulator
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real [HandoverRepositoryFirestore] against the Firebase emulators and their rules. */
@RunWith(AndroidJUnit4::class)
class HandoverRepositoryFirestoreEmulatorTest {

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private lateinit var repository: HandoverRepositoryFirestore
  private lateinit var uid: String

  @Before
  fun setUp() {
    FirebaseEmulator.connect()
    // A test WorkManager, whose jobs run only when a test says so (sendQueuedPhotos).
    WorkManagerTestInitHelper.initializeTestWorkManager(
        context,
        Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
    )
    repository = HandoverRepositoryFirestore(uploadQueueProvider = { HandoverUploadQueue(context) })
    uid = runBlocking { FirebaseEmulator.signUpVerified() }
  }

  @After
  fun tearDown() {
    Firebase.auth.signOut()
  }

  /** A rental between the signed-in user and someone else, written as an admin. */
  private fun seedRental(status: String = "ACCEPTED") =
      "rental-${UUID.randomUUID()}"
          .also {
            FirebaseEmulator.createDocumentAsAdmin(
                "rentals/$it",
                mapOf("participants" to listOf(uid, "someone"), "status" to status),
            )
          }

  /** A photo document written as an admin, skipping Storage. */
  private fun seedPhoto(
      rentalId: String,
      takenBy: String,
      phase: String,
      seconds: Long,
      id: String = UUID.randomUUID().toString(),
  ) =
      FirebaseEmulator.createDocumentAsAdmin(
          "rentals/$rentalId/photos/$id",
          mapOf(
              "takenBy" to takenBy,
              "phase" to phase,
              "takenAt" to Timestamp(seconds, 0),
              "url" to "https://example.com/$seconds.jpg",
          ),
      )

  /** A small file in the app's cache, as the camera would leave a photo. */
  private fun photoFile(): String {
    val file = File(context.cacheDir, "photo-${UUID.randomUUID()}.jpg")
    file.writeBytes(byteArrayOf(1, 2, 3))
    return Uri.fromFile(file).toString()
  }

  /** Runs every queued photo's job, as WorkManager does once the phone is online. */
  private suspend fun sendQueuedPhotos() {
    val driver = WorkManagerTestInitHelper.getTestDriver(context)!!
    WorkManager.getInstance(context)
        .getWorkInfosByTagFlow(HandoverPhotoWorker::class.java.name)
        .first()
        .forEach { driver.setAllConstraintsMet(it.id) }
  }

  /**
   * Adds a pickup photo to [rentalId], taken 5 minutes ago: the rules refuse a photo from the
   * future by the emulator's clock, and the device's may run a little ahead of it.
   */
  private suspend fun addPhoto(rentalId: String, photoUri: String = photoFile()) =
      repository.addPhoto(rentalId, HandoverPhase.PICKUP, photoUri, Instant.now().minusSeconds(300))

  @Test
  fun anAddedPhotoShowsAtOnceAndThenWithItsUrlOnceTheQueueSentIt() =
      runBlocking<Unit> {
        val rentalId = seedRental()

        assertTrue(addPhoto(rentalId).isSuccess)

        val photos = repository.observeMyPhotos(rentalId, HandoverPhase.PICKUP)
        // Waiting in the queue: shown from the phone's copy.
        val waiting = photos.first().single()
        assertTrue(waiting.url.startsWith("file:"))
        assertEquals(PhotoSync.WAITING, waiting.sync)
        // Sent by the queue's job, once the phone is online.
        sendQueuedPhotos()
        val sent =
            withTimeout(20_000) {
              photos.first { it.singleOrNull()?.url?.startsWith("http") == true }
            }
        assertEquals(PhotoSync.SENT, sent.single().sync)
      }

  @Test
  fun aPhotoTheServerRefusesIsListedAsRefused() =
      runBlocking<Unit> {
        // A requested rental takes no photos, so the rules refuse it when the queue sends it.
        val rentalId = seedRental(status = "REQUESTED")

        assertTrue(addPhoto(rentalId).isSuccess)

        val photos = repository.observeMyPhotos(rentalId, HandoverPhase.PICKUP)
        sendQueuedPhotos()
        withTimeout(20_000) { photos.first { it.singleOrNull()?.sync == PhotoSync.REFUSED } }
      }

  @Test
  fun onlyMyPhotosOfThePhaseAreObservedOldestFirst() = runBlocking {
    val rentalId = seedRental()
    seedPhoto(rentalId, uid, "PICKUP", seconds = 2_000)
    seedPhoto(rentalId, uid, "PICKUP", seconds = 1_000)
    seedPhoto(rentalId, "someone", "PICKUP", seconds = 1_500)
    seedPhoto(rentalId, uid, "RETURN", seconds = 1_200)

    val photos =
        withTimeout(10_000) { repository.observeMyPhotos(rentalId, HandoverPhase.PICKUP).first() }
    assertEquals(
        listOf("https://example.com/1000.jpg", "https://example.com/2000.jpg"),
        photos.map { it.url },
    )
  }

  @Test
  fun anInvalidIdOrNobodySignedInFails() = runBlocking {
    val invalid = addPhoto("a/b")
    assertTrue(invalid.exceptionOrNull() is IllegalArgumentException)
    assertEquals(
        emptyList<HandoverPhoto>(),
        repository.observeMyPhotos("", HandoverPhase.PICKUP).first(),
    )

    Firebase.auth.signOut()
    val signedOut = addPhoto(seedRental())
    assertTrue(signedOut.exceptionOrNull() is IllegalStateException)
    val flowError = runCatching { repository.observeMyPhotos("r1", HandoverPhase.PICKUP).first() }
    assertTrue(flowError.exceptionOrNull() is IllegalStateException)
  }

  // ---------- every photo of the rental ----------

  @Test
  fun everyPhotoOfBothPeopleAndPhasesIsObservedOldestFirst() = runBlocking {
    val rentalId = seedRental()
    seedPhoto(rentalId, "someone", "RETURN", seconds = 3_000, id = "d")
    seedPhoto(rentalId, uid, "RETURN", seconds = 2_000, id = "c")
    seedPhoto(rentalId, "someone", "PICKUP", seconds = 1_000, id = "b")
    seedPhoto(rentalId, uid, "PICKUP", seconds = 1_000, id = "a") // same time: ordered by id

    val photos = withTimeout(TIMEOUT_MS) { repository.observeRentalPhotos(rentalId).first() }.photos

    assertEquals(
        listOf(
            Triple("a", uid, HandoverPhase.PICKUP),
            Triple("b", "someone", HandoverPhase.PICKUP),
            Triple("c", uid, HandoverPhase.RETURN),
            Triple("d", "someone", HandoverPhase.RETURN),
        ),
        photos.map { Triple(it.id, it.takenBy, it.phase) },
    )
    assertTrue(photos.all { it.sync == PhotoSync.SENT })
  }

  @Test
  fun aMalformedPhotoDocumentIsSkipped() = runBlocking {
    val rentalId = seedRental()
    seedPhoto(rentalId, uid, "PICKUP", seconds = 1_000, id = "valid")
    seedPhoto(rentalId, uid, "IN_USE", seconds = 1_000, id = "unknown-phase")
    FirebaseEmulator.createDocumentAsAdmin(
        "rentals/$rentalId/photos/no-author",
        mapOf("phase" to "PICKUP", "takenAt" to Timestamp(1_000, 0), "url" to "https://e.com"),
    )

    val photos = withTimeout(TIMEOUT_MS) { repository.observeRentalPhotos(rentalId).first() }.photos

    assertEquals(listOf("valid"), photos.map { it.id })
  }

  @Test
  fun photosStillInTheUploadQueueAreLeftOut() = runBlocking {
    val rentalId = seedRental()
    assertTrue(addPhoto(rentalId).isSuccess)
    val photos = repository.observeRentalPhotos(rentalId)

    assertEquals(emptyList<HandoverPhoto>(), withTimeout(TIMEOUT_MS) { photos.first() }.photos)

    sendQueuedPhotos()
    val sent = withTimeout(SEND_TIMEOUT_MS) { photos.first { it.photos.isNotEmpty() } }.photos
    assertEquals(listOf("${uid}_PICKUP_0" to uid), sent.map { it.id to it.takenBy })
  }

  @Test
  fun aNonParticipantIsRefused() = runBlocking {
    val rentalId = "rental-${UUID.randomUUID()}"
    FirebaseEmulator.createDocumentAsAdmin(
        "rentals/$rentalId",
        mapOf("participants" to listOf("someone", "someone-else"), "status" to "ACCEPTED"),
    )
    seedPhoto(rentalId, "someone", "PICKUP", seconds = 1_000)

    val error =
        withTimeout(TIMEOUT_MS) {
          runCatching { repository.observeRentalPhotos(rentalId).first() }.exceptionOrNull()
        }

    assertEquals(
        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        (error as? FirebaseFirestoreException)?.code,
    )
  }

  @Test
  fun aPhotoIsLeftOutUntilTheServerAcceptsIt() = runBlocking {
    val rentalId = seedRental()
    seedPhoto(rentalId, "someone", "PICKUP", seconds = 1_000, id = "a")
    // Read once online, so the cache holds it.
    val online = withTimeout(TIMEOUT_MS) { repository.observeRentalPhotos(rentalId).first() }
    assertTrue(online.fromServer)

    Firebase.firestore.disableNetwork().await()
    val write =
        try {
          // Written as the upload queue's job does, offline so the server cannot accept it yet.
          // Taken 5 minutes ago, so the rules accept it once it is sent.
          val write =
              Firebase.firestore
                  .document("rentals/$rentalId/photos/${uid}_PICKUP_0")
                  .set(
                      mapOf(
                          "takenBy" to uid,
                          "phase" to "PICKUP",
                          "takenAt" to Timestamp(Instant.now().minusSeconds(300).epochSecond, 0),
                          "url" to "https://example.com/mine.jpg",
                      )
                  )
          val offline = withTimeout(TIMEOUT_MS) { repository.observeRentalPhotos(rentalId).first() }
          assertEquals(RentalPhotos(online.photos, fromServer = false), offline)
          write
        } finally {
          Firebase.firestore.enableNetwork().await()
        }

    withTimeout(SEND_TIMEOUT_MS) { write.await() }
    val accepted =
        withTimeout(TIMEOUT_MS) {
          repository.observeRentalPhotos(rentalId).first { it.fromServer && it.photos.size == 2 }
        }
    assertEquals(listOf("a", "${uid}_PICKUP_0"), accepted.photos.map { it.id })
  }

  /**
   * Collects the photos of [rentalId] once, and returns what that one collection gives first
   * online, then once the network is gone.
   */
  private fun onlineThenOffline(rentalId: String) = runBlocking {
    val seen = Channel<RentalPhotos>(Channel.UNLIMITED)
    val collecting = launch { repository.observeRentalPhotos(rentalId).collect { seen.send(it) } }
    try {
      val online = withTimeout(TIMEOUT_MS) { seen.receive() }
      Firebase.firestore.disableNetwork().await()
      online to withTimeout(TIMEOUT_MS) { seen.receive() }
    } finally {
      Firebase.firestore.enableNetwork().await()
      collecting.cancel()
    }
  }

  @Test
  fun aFlowAlreadyCollectedIsFlaggedOnceTheConnectionIsLost() {
    val rentalId = seedRental()
    seedPhoto(rentalId, "someone", "PICKUP", seconds = 1_000, id = "a")

    val (online, offline) = onlineThenOffline(rentalId)

    assertEquals(listOf("a"), online.photos.map { it.id })
    assertTrue(online.fromServer)
    assertEquals(RentalPhotos(online.photos, fromServer = false), offline)
  }

  @Test
  fun anEmptyListTheServerGaveIsFlaggedOnceTheConnectionIsLost() {
    val rentalId = seedRental()

    val (online, offline) = onlineThenOffline(rentalId)

    assertEquals(RentalPhotos(emptyList(), fromServer = true), online)
    assertEquals(RentalPhotos(emptyList(), fromServer = false), offline)
  }

  @Test
  fun anEmptyCacheGivesNothingUntilTheServerAnswers() = runBlocking {
    val rentalId = seedRental()
    seedPhoto(rentalId, "someone", "PICKUP", seconds = 1_000, id = "a")

    Firebase.firestore.disableNetwork().await()
    val first = async { repository.observeRentalPhotos(rentalId).first() }
    try {
      // Never read on this phone: the empty cache is not taken for "no photos".
      assertNull(withTimeoutOrNull(OFFLINE_WAIT_MS) { first.await() })
    } finally {
      Firebase.firestore.enableNetwork().await()
    }
    val photos = withTimeout(TIMEOUT_MS) { first.await() }

    assertEquals(listOf("a"), photos.photos.map { it.id })
    assertTrue(photos.fromServer)
  }

  @Test
  fun aCacheHoldingOnlyTheUsersOwnPhotosIsFlaggedUntilTheServerGivesEveryPhoto() = runBlocking {
    val rentalId = seedRental()
    seedPhoto(rentalId, uid, "PICKUP", seconds = 1_000, id = "mine")
    seedPhoto(rentalId, "someone", "PICKUP", seconds = 2_000, id = "theirs")
    // Handover read the user's own photos, so the cache holds them and not the other person's.
    assertEquals(listOf("mine"), myPhotoIds(rentalId))

    Firebase.firestore.disableNetwork().await()
    val confirmed = async { repository.observeRentalPhotos(rentalId).first { it.fromServer } }
    try {
      val offline = withTimeout(TIMEOUT_MS) { repository.observeRentalPhotos(rentalId).first() }
      // Only some of the photos, flagged as not confirmed by the server.
      assertEquals(listOf("mine"), offline.photos.map { it.id })
      assertFalse(offline.fromServer)
    } finally {
      Firebase.firestore.enableNetwork().await()
    }

    // The same flow gives every photo once the server answers.
    val online = withTimeout(TIMEOUT_MS) { confirmed.await() }
    assertEquals(listOf("mine", "theirs"), online.photos.map { it.id })
  }

  @Test
  fun everyPhotoFailsForAnInvalidIdOrWhenNobodyIsSignedIn() = runBlocking {
    val invalid = runCatching { repository.observeRentalPhotos("a/b").first() }
    assertTrue(invalid.exceptionOrNull() is IllegalArgumentException)

    Firebase.auth.signOut()
    val signedOut = runCatching { repository.observeRentalPhotos("r1").first() }
    assertTrue(signedOut.exceptionOrNull() is IllegalStateException)
  }

  private fun myPhotoIds(rentalId: String) = runBlocking {
    withTimeout(10_000) {
      repository.observeMyPhotos(rentalId, HandoverPhase.PICKUP).first().map { it.id }.sorted()
    }
  }

  @Test
  fun addedPhotosTakeTheLowestFreeSlots() = runBlocking {
    val rentalId = seedRental()

    assertTrue(addPhoto(rentalId).isSuccess)
    assertTrue(addPhoto(rentalId).isSuccess)

    assertEquals(listOf("${uid}_PICKUP_0", "${uid}_PICKUP_1"), myPhotoIds(rentalId))
  }

  @Test
  fun photosWithRandomIdsUseNoSlot() = runBlocking {
    val rentalId = seedRental()
    seedPhoto(rentalId, uid, "PICKUP", seconds = 1_000) // an old photo, with a random id

    assertTrue(addPhoto(rentalId).isSuccess)

    assertTrue("${uid}_PICKUP_0" in myPhotoIds(rentalId))
  }

  @Test
  fun withAllSlotsUsedAddPhotoFailsAndAddsNothing() = runBlocking {
    val rentalId = seedRental()
    repeat(HandoverPhoto.MAX_PHOTOS) {
      seedPhoto(rentalId, uid, "PICKUP", seconds = it.toLong(), id = "${uid}_PICKUP_$it")
    }

    val result = addPhoto(rentalId)

    assertTrue(result.exceptionOrNull() is IllegalStateException)
    assertEquals(HandoverPhoto.MAX_PHOTOS, myPhotoIds(rentalId).size)
  }

  @Test
  fun photosAddedAtOnceGetDifferentSlots() = runBlocking {
    val rentalId = seedRental()

    val results = List(3) { async { addPhoto(rentalId) } }.awaitAll()

    assertTrue(results.all { it.isSuccess })
    assertEquals(List(3) { "${uid}_PICKUP_$it" }, myPhotoIds(rentalId))
  }

  private companion object {
    // How long a read may take, and a send through the upload queue.
    const val TIMEOUT_MS = 10_000L
    const val SEND_TIMEOUT_MS = 20_000L

    // How long an offline read is watched to check that it gives nothing.
    const val OFFLINE_WAIT_MS = 2_000L
  }
}
