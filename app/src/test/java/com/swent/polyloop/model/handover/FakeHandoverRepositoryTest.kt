// Made with Claude.

package com.swent.polyloop.model.handover

import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeHandoverRepositoryTest {

  private val repository = FakeHandoverRepository(currentUid = "u1")

  /** Adds a photo taken at [NOW]. */
  private suspend fun FakeHandoverRepository.add(
      rentalId: String,
      phase: HandoverPhase,
      uri: String,
  ) = addPhoto(rentalId, phase, uri, NOW)

  private fun photoIds(phase: HandoverPhase = HandoverPhase.PICKUP) = runBlocking {
    repository.observeMyPhotos("r1", phase).first().map { it.id }
  }

  @Test
  fun addedPhotosGetTheLowestFreeSlots() = runBlocking {
    repeat(3) { repository.add("r1", HandoverPhase.PICKUP, "file://$it") }

    assertEquals(listOf("u1_PICKUP_0", "u1_PICKUP_1", "u1_PICKUP_2"), photoIds())
  }

  @Test
  fun eachPhaseAndEachRentalCountsItsOwnSlots() = runBlocking {
    repository.add("r1", HandoverPhase.PICKUP, "file://a")
    repository.add("r1", HandoverPhase.RETURN, "file://b")
    repository.add("r2", HandoverPhase.PICKUP, "file://c")

    assertEquals(listOf("u1_PICKUP_0"), photoIds(HandoverPhase.PICKUP))
    assertEquals(listOf("u1_RETURN_0"), photoIds(HandoverPhase.RETURN))
    assertEquals(
        listOf("u1_PICKUP_0"),
        repository.observeMyPhotos("r2", HandoverPhase.PICKUP).first().map { it.id },
    )
  }

  @Test
  fun photosWithOtherIdsUseNoSlot() = runBlocking {
    repository.photos =
        listOf(
            FakeHandoverRepository.StoredPhoto(
                "r1",
                HandoverPhoto("random-id", "u1", HandoverPhase.PICKUP, NOW, "file://old"),
            )
        )

    repository.add("r1", HandoverPhase.PICKUP, "file://new")

    assertEquals(listOf("random-id", "u1_PICKUP_0"), photoIds())
  }

  @Test
  fun aFreedSlotIsTakenAgain() = runBlocking {
    repeat(3) { repository.add("r1", HandoverPhase.PICKUP, "file://$it") }
    repository.photos = repository.photos.filter { it.photo.id != "u1_PICKUP_1" }

    repository.add("r1", HandoverPhase.PICKUP, "file://again")

    assertTrue("u1_PICKUP_1" in photoIds())
  }

  @Test
  fun withAllSlotsUsedAddPhotoFailsAndAddsNothing() = runBlocking {
    repeat(HandoverPhoto.MAX_PHOTOS) { repository.add("r1", HandoverPhase.PICKUP, "file://$it") }

    val result = repository.add("r1", HandoverPhase.PICKUP, "file://extra")

    assertTrue(result.exceptionOrNull() is IllegalStateException)
    assertEquals(HandoverPhoto.MAX_PHOTOS, photoIds().size)
  }

  // ---------- every photo of a rental ----------

  /** A photo [id] of [rentalId] by [takenBy], taken [minutes] after [NOW]. */
  private fun stored(
      id: String,
      takenBy: String,
      phase: HandoverPhase,
      minutes: Long,
      rentalId: String = "r1",
      sync: PhotoSync = PhotoSync.SENT,
  ) =
      FakeHandoverRepository.StoredPhoto(
          rentalId,
          HandoverPhoto(id, takenBy, phase, NOW.plusSeconds(60 * minutes), "url-$id", sync),
      )

  @Test
  fun everySentPhotoOfTheRentalIsObservedOldestFirst() = runTest {
    repository.photos =
        listOf(
            stored("b-return", "u2", HandoverPhase.RETURN, 5),
            stored("b-pickup", "u2", HandoverPhase.PICKUP, 1),
            stored("a-pickup", "u1", HandoverPhase.PICKUP, 0),
            stored("other-rental", "u1", HandoverPhase.PICKUP, 0, rentalId = "r2"),
            stored("waiting", "u1", HandoverPhase.RETURN, 2, sync = PhotoSync.WAITING),
            stored("refused", "u2", HandoverPhase.RETURN, 3, sync = PhotoSync.REFUSED),
        )

    val photos = repository.observeRentalPhotos("r1").first().photos

    assertEquals(listOf("a-pickup", "b-pickup", "b-return"), photos.map { it.id })
    assertEquals(listOf("u1", "u2", "u2"), photos.map { it.takenBy })
  }

  @Test
  fun aRentalWithoutPhotosGivesAnEmptyList() = runTest {
    assertEquals(
        RentalPhotos(emptyList(), fromServer = true),
        repository.observeRentalPhotos("r1").first(),
    )
  }

  @Test
  fun aListNotConfirmedByTheServerIsFlaggedUntilItIs() = runTest {
    repository.photos = listOf(stored("mine", "u1", HandoverPhase.PICKUP, 0))
    repository.rentalPhotosFromServer = false
    val seen = mutableListOf<RentalPhotos>()
    // One collection, so the flag set below must reach a flow already collected.
    backgroundScope.launch { repository.observeRentalPhotos("r1").collect { seen += it } }
    runCurrent()

    repository.rentalPhotosFromServer = true
    runCurrent()

    assertEquals(listOf(false, true), seen.map { it.fromServer })
    assertEquals(listOf("mine"), seen.last().photos.map { it.id })
  }

  @Test
  fun anEmptyListIsGivenUnconfirmedOnlyAfterTheServerGaveOne() = runTest {
    repository.rentalPhotosFromServer = false
    val seen = mutableListOf<RentalPhotos>()
    backgroundScope.launch { repository.observeRentalPhotos("r1").collect { seen += it } }
    runCurrent()
    // Never confirmed: the empty copy is not taken for "no photos".
    assertEquals(emptyList<RentalPhotos>(), seen)

    repository.rentalPhotosFromServer = true
    runCurrent()
    repository.rentalPhotosFromServer = false
    runCurrent()

    assertEquals(listOf(true, false), seen.map { it.fromServer })
    assertTrue(seen.all { it.photos.isEmpty() })
  }

  @Test
  fun everyPhotoFailsWithTheFailureOrWhenNobodyIsSignedIn() = runTest {
    val error = IOException("offline")
    val failing = FakeHandoverRepository(failure = error)
    assertEquals(error, runCatching { failing.observeRentalPhotos("r1").first() }.exceptionOrNull())
    val signedOut = FakeHandoverRepository(currentUid = null)
    assertTrue(
        runCatching { signedOut.observeRentalPhotos("r1").first() }.exceptionOrNull()
            is IllegalStateException
    )
  }

  @Test
  fun everyPhotoFailsForAnInvalidRentalId() = runTest {
    val error = runCatching { repository.observeRentalPhotos("a/b").first() }.exceptionOrNull()
    assertTrue(error is IllegalArgumentException)
  }

  private val phase = HandoverPhase.PICKUP

  @Test
  fun theCodeIsShownAsItIs() = runTest {
    assertEquals("secret-code", FakeHandoverRepository().getCodeToShow("r1", phase).getOrThrow())
  }

  @Test
  fun theFingerprintMatchesTheCodeShown() = runTest {
    val fingerprint = FakeHandoverRepository().getCodeFingerprint("r1", phase).getOrThrow()!!
    assertTrue(HandoverCode.matches("secret-code", fingerprint))
  }

  @Test
  fun withoutACodeBothReadsGiveNull() = runTest {
    val repository = FakeHandoverRepository(code = null)
    assertNull(repository.getCodeToShow("r1", phase).getOrThrow())
    assertNull(repository.getCodeFingerprint("r1", phase).getOrThrow())
  }

  @Test
  fun readsFailWithTheCodeFailure() = runTest {
    val error = IOException("offline")
    val repository = FakeHandoverRepository(codeFailure = error)
    assertEquals(error, repository.getCodeToShow("r1", phase).exceptionOrNull())
    assertEquals(error, repository.getCodeFingerprint("r1", phase).exceptionOrNull())
  }

  @Test
  fun readsFailWhenNobodyIsSignedIn() = runTest {
    val repository = FakeHandoverRepository(currentUid = null)
    assertTrue(repository.getCodeToShow("r1", phase).exceptionOrNull() is IllegalStateException)
    assertTrue(
        repository.getCodeFingerprint("r1", phase).exceptionOrNull() is IllegalStateException
    )
  }

  @Test
  fun theRightCodeIsConfirmedAndRecorded() = runTest {
    val repository = FakeHandoverRepository()
    assertTrue(repository.confirmScan("r1", phase, "secret-code").isSuccess)
    assertEquals(listOf("secret-code"), repository.scannedCodes)
  }

  @Test
  fun aWrongCodeFailsButIsRecorded() = runTest {
    val repository = FakeHandoverRepository()
    val result = repository.confirmScan("r1", phase, "other")
    assertTrue(result.exceptionOrNull() is WrongCodeException)
    assertEquals(listOf("other"), repository.scannedCodes)
  }

  @Test
  fun anyCodeIsWrongWhenThereIsNone() = runTest {
    val result = FakeHandoverRepository(code = null).confirmScan("r1", phase, "secret-code")
    assertTrue(result.exceptionOrNull() is WrongCodeException)
  }

  @Test
  fun theRightCodeFailsWithTheScanFailure() = runTest {
    val repository = FakeHandoverRepository(scanFailure = RentalChangedException())
    val result = repository.confirmScan("r1", phase, "secret-code")
    assertTrue(result.exceptionOrNull() is RentalChangedException)
  }

  @Test
  fun aWrongCodeIsReportedBeforeTheScanFailure() = runTest {
    val repository = FakeHandoverRepository(scanFailure = IOException("offline"))
    val result = repository.confirmScan("r1", phase, "other")
    assertTrue(result.exceptionOrNull() is WrongCodeException)
  }

  @Test
  fun scanningFailsWhenNobodyIsSignedIn() = runTest {
    val result = FakeHandoverRepository(currentUid = null).confirmScan("r1", phase, "secret-code")
    assertTrue(result.exceptionOrNull() is IllegalStateException)
  }

  @Test
  fun theScanWaitsForTheGate() = runTest {
    val gate = CompletableDeferred<Unit>()
    val repository = FakeHandoverRepository(gate = gate)
    var done = false
    launch {
      repository.confirmScan("r1", phase, "secret-code")
      done = true
    }
    runCurrent()
    assertFalse(done)
    assertEquals(1, repository.scannedCodes.size) // recorded as soon as it is sent

    gate.complete(Unit)
    runCurrent()
    assertTrue(done)
  }

  // ---------- photos added at once, on different threads ----------

  /** [count] calls of addPhoto at once on real threads: runTest would run them one at a time. */
  private fun addAtOnce(repository: FakeHandoverRepository, count: Int): List<Result<Unit>> =
      runBlocking {
        coroutineScope {
          List(count) {
                async(Dispatchers.Default) {
                  repository.add("r1", HandoverPhase.PICKUP, "file://$it")
                }
              }
              .awaitAll()
        }
      }

  private fun slots(count: Int) = List(count) { "u1_PICKUP_$it" }

  @Test
  fun twoPhotosAddedAtOnceGetDifferentSlots() {
    var badRounds = 0
    repeat(200) {
      val repository = FakeHandoverRepository()

      val results = addAtOnce(repository, 2)

      val ids = repository.photos.map { it.photo.id }
      if (!results.all { it.isSuccess } || ids.sorted() != slots(2)) badRounds++
    }

    assertEquals("rounds out of 200 where two photos got the same slot", 0, badRounds)
  }

  @Test
  fun theMaximumNumberOfPhotosAddedAtOnceGetOneSlotEach() {
    var badRounds = 0
    repeat(100) {
      val repository = FakeHandoverRepository()

      val results = addAtOnce(repository, HandoverPhoto.MAX_PHOTOS)

      val ids = repository.photos.map { it.photo.id }
      if (
          !results.all { it.isSuccess } || ids.sorted() != slots(HandoverPhoto.MAX_PHOTOS).sorted()
      ) {
        badRounds++
      }
    }

    assertEquals("rounds out of 100 where the photos did not get one slot each", 0, badRounds)
  }

  @Test
  fun morePhotosThanTheMaximumAddedAtOnceFailTheExtraOnes() {
    var badRounds = 0
    repeat(100) {
      val repository = FakeHandoverRepository()

      val results = addAtOnce(repository, HandoverPhoto.MAX_PHOTOS + 5)

      val ids = repository.photos.map { it.photo.id }
      val refused = results.filter { it.isFailure }
      if (
          results.count { it.isSuccess } != HandoverPhoto.MAX_PHOTOS ||
              refused.size != 5 ||
              refused.any { it.exceptionOrNull() !is IllegalStateException } ||
              ids.sorted() != slots(HandoverPhoto.MAX_PHOTOS).sorted()
      ) {
        badRounds++
      }
    }

    assertEquals("rounds out of 100 that did not keep the cap exactly", 0, badRounds)
  }

  @Test
  fun confirmingAReturnRecordsItsRental() = runTest {
    val repository = FakeHandoverRepository()
    assertTrue(repository.confirmReturnOk("r1").isSuccess)
    assertEquals(listOf("r1"), repository.confirmedReturns)
  }

  @Test
  fun confirmingAReturnFailsWithTheConfirmFailureOrWhenNobodyIsSignedIn() = runTest {
    val refused = FakeHandoverRepository(confirmFailure = IOException("offline"))
    assertTrue(refused.confirmReturnOk("r1").exceptionOrNull() is IOException)
    val signedOut = FakeHandoverRepository(currentUid = null)
    assertTrue(signedOut.confirmReturnOk("r1").exceptionOrNull() is IllegalStateException)
    assertEquals(emptyList<String>(), refused.confirmedReturns + signedOut.confirmedReturns)
  }

  private companion object {
    val NOW: Instant = Instant.parse("2026-10-13T15:00:00Z")
  }
}
