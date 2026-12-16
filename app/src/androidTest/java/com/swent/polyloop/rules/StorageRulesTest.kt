// Made with Claude.

package com.swent.polyloop.rules

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.storage
import com.google.firebase.storage.storageMetadata
import com.swent.polyloop.utils.FirebaseEmulator
import com.swent.polyloop.utils.FirebaseEmulator.MAX_BYTES
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks storage.rules against the Storage emulator, which reads the listings from the Firestore
 * emulator to find their owner. Needs `firebase emulators:start`.
 */
@RunWith(AndroidJUnit4::class)
class StorageRulesTest {

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val listingId = "listing-${UUID.randomUUID()}"
  private val bytes = byteArrayOf(1, 2, 3, 4)

  // Today in Zurich, where rental dates are counted.
  private val today = LocalDate.now(ZoneId.of("Europe/Zurich"))

  // A JPEG tagged with the uid of the user signed in when it is uploaded, as
  // ListingRepositoryFirestore tags listing photos. The profile photo rules ignore the tag.
  private val jpeg
    get() = photoMetadata(uploader = Firebase.auth.currentUser?.uid)

  private lateinit var ownerEmail: String
  private lateinit var ownerUid: String

  @Before
  fun setUp() {
    FirebaseEmulator.connect()
    ownerEmail = "storage-${UUID.randomUUID()}@epfl.ch"
    ownerUid = runBlocking { FirebaseEmulator.signUpVerified(ownerEmail, PASSWORD) }
  }

  @After
  fun tearDown() {
    Firebase.auth.signOut()
  }

  private fun photo(name: String = "0.jpg") =
      Firebase.storage.reference.child("listings/$listingId/$name")

  /** The metadata of a file of [type], tagged with the uid of its [uploader] unless it is null. */
  private fun photoMetadata(uploader: String?, type: String = "image/jpeg") = storageMetadata {
    contentType = type
    uploader?.let { setCustomMetadata(UPLOADER, it) }
  }

  /**
   * The listing document, as the batch in ListingRepositoryFirestore writes it after the upload.
   */
  private fun publishListing() {
    FirebaseEmulator.createDocumentAsAdmin(
        "listings/$listingId",
        mapOf("ownerId" to ownerUid, "title" to "Camping tent"),
    )
  }

  /**
   * Books the listing on [ranges] (first and last day), oldest first, as accepting rentals stores
   * them (Cloud Functions keep `bookedRanges` sorted by last day).
   */
  private fun bookListing(vararg ranges: Pair<LocalDate, LocalDate>) {
    FirebaseEmulator.updateDocumentAsAdmin(
        "listings/$listingId",
        mapOf(
            "bookedRanges" to
                ranges.map { (start, end) -> mapOf("start" to "$start", "end" to "$end") }
        ),
    )
  }

  private suspend fun signInAsOwner() {
    Firebase.auth.signInWithEmailAndPassword(ownerEmail, PASSWORD).await()
  }

  /** Runs [block] and fails unless the rules refuse it, naming the request as [what]. */
  private suspend fun assertDenied(what: String = "this request", block: suspend () -> Unit) {
    try {
      block()
      fail("The rules should have refused $what")
    } catch (e: StorageException) {
      assertEquals(StorageException.ERROR_NOT_AUTHORIZED, e.errorCode)
    }
  }

  /** Uploads a sparse file of [size] bytes (it takes no space on the device) to [ref]. */
  private suspend fun uploadSparseFile(ref: StorageReference, size: Long) {
    val file = File(context.cacheDir, "big-${UUID.randomUUID()}.jpg")
    try {
      RandomAccessFile(file, "rw").use { it.setLength(size) }
      ref.putFile(Uri.fromFile(file), jpeg).await()
    } finally {
      file.delete()
    }
  }

  @Test
  fun photosAreUploadedBeforeTheListingExistsAndReadByAnyVerifiedUser() =
      runBlocking<Unit> {
        photo().putBytes(bytes, jpeg).await()
        publishListing()

        FirebaseEmulator.signUpVerified()
        assertArrayEquals(bytes, photo().getBytes(MAX_BYTES).await())
      }

  @Test
  fun onceTheListingExistsOnlyItsOwnerChangesItsPhotos() =
      runBlocking<Unit> {
        photo().putBytes(bytes, jpeg).await()
        publishListing()

        FirebaseEmulator.signUpVerified()
        assertDenied { photo().putBytes(bytes, jpeg).await() }
        assertDenied { photo("1.jpg").putBytes(bytes, jpeg).await() }
        assertDenied { photo().delete().await() }

        signInAsOwner()
        photo("1.jpg").putBytes(bytes, jpeg).await()
        photo().delete().await()
      }

  @Test
  fun ownerOnlyAddsNewPhotosToABookedListingWhileABookingEndsTodayOrLater() =
      runBlocking<Unit> {
        photo().putBytes(bytes, jpeg).await()
        publishListing()
        bookListing(today.minusDays(30) to today.minusDays(28), today.minusDays(2) to today)

        photo(NEW_NAME).putBytes(bytes, jpeg).await()
        assertDenied { photo().putBytes(byteArrayOf(9), jpeg).await() }
        assertDenied { photo().updateMetadata(jpeg).await() }
        assertDenied { photo().delete().await() }
        assertArrayEquals(bytes, photo().getBytes(MAX_BYTES).await())
      }

  @Test
  fun aLateRentalsExtendedRangeKeepsThePhotosLocked() =
      runBlocking<Unit> {
        photo().putBytes(bytes, jpeg).await()
        publishListing()
        // Extended to today, it runs past the next booking, itself over, and is stored after it.
        bookListing(today.minusDays(2) to today.minusDays(2), today.minusDays(6) to today)

        assertDenied { photo().putBytes(byteArrayOf(9), jpeg).await() }
        assertDenied { photo().delete().await() }
      }

  @Test
  fun ownerChangesThePhotosAgainOnceTheBookingsAreOverOrCancelled() =
      runBlocking<Unit> {
        photo().putBytes(bytes, jpeg).await()
        publishListing()
        val over = today.minusDays(4) to today.minusDays(2)
        bookListing(over, today.plusDays(5) to today.plusDays(7))
        assertDenied { photo().delete().await() }

        // Cancelling a rental removes its range, as cancelRental does.
        bookListing(over)
        photo().putBytes(bytes, jpeg).await()
        photo().delete().await()
      }

  @Test
  fun photosMustBeTaggedWithTheUidOfTheirUploader() =
      runBlocking<Unit> {
        assertDenied { photo().putBytes(bytes, photoMetadata(uploader = null)).await() }
        assertDenied { photo().putBytes(bytes, photoMetadata(uploader = OTHER_UID)).await() }
      }

  @Test
  fun onceTheListingIsDeletedOnlyTheUploaderChangesItsPhotos() =
      runBlocking<Unit> {
        photo().putBytes(bytes, jpeg).await()
        publishListing()
        FirebaseEmulator.deleteDocumentAsAdmin("listings/$listingId")

        FirebaseEmulator.signUpVerified()
        assertDenied { photo().putBytes(bytes, jpeg).await() }
        assertDenied { photo().updateMetadata(jpeg).await() }
        assertDenied { photo().delete().await() }

        signInAsOwner()
        photo().putBytes(bytes, jpeg).await()
        photo().delete().await()
      }

  @Test
  fun theUploaderCannotTagTheirPhotoWithSomeoneElse() =
      runBlocking<Unit> {
        photo().putBytes(bytes, jpeg).await()

        assertDenied { photo().putBytes(bytes, photoMetadata(uploader = OTHER_UID)).await() }
        assertDenied { photo().updateMetadata(photoMetadata(uploader = OTHER_UID)).await() }
        photo().updateMetadata(jpeg).await()
      }

  @Test
  fun onlyPhotosNamed0To9JpgOrAUuidAreAccepted() =
      runBlocking<Unit> {
        photo("9.jpg").putBytes(bytes, jpeg).await()
        photo(NEW_NAME).putBytes(bytes, jpeg).await()

        assertDenied { photo("10.jpg").putBytes(bytes, jpeg).await() }
        assertDenied { photo(NEW_NAME.uppercase()).putBytes(bytes, jpeg).await() }
        assertDenied { photo("01.jpg").putBytes(bytes, jpeg).await() }
        assertDenied { photo("tent.jpg").putBytes(bytes, jpeg).await() }
        assertDenied { photo("0.png").putBytes(bytes, jpeg).await() }
      }

  @Test
  fun onlyImagesAreAccepted() =
      runBlocking<Unit> {
        assertDenied {
          photo().putBytes(bytes, photoMetadata(ownerUid, type = "application/pdf")).await()
        }
      }

  @Test
  fun photosJustUnder10MbAreAccepted() =
      runBlocking<Unit> { uploadSparseFile(photo(), 10L * 1024 * 1024 - 1) }

  @Test
  fun photosOf10MbOrMoreAreRefused() =
      runBlocking<Unit> { assertDenied { uploadSparseFile(photo(), 10L * 1024 * 1024) } }

  @Test
  fun filesOutsideTheListingFoldersAreRefused() =
      runBlocking<Unit> {
        val ref = Firebase.storage.reference.child("listing_images/${UUID.randomUUID()}.jpg")

        assertDenied { ref.putBytes(bytes, jpeg).await() }
      }

  // ---------- profile photos ----------

  private fun profilePhoto(uid: String = ownerUid, name: String = "profile.jpg") =
      Firebase.storage.reference.child("users/$uid/$name")

  @Test
  fun aUserUploadsTheirProfilePhotoAndAnyVerifiedUserReadsIt() =
      runBlocking<Unit> {
        profilePhoto().putBytes(bytes, jpeg).await()

        FirebaseEmulator.signUpVerified()
        assertArrayEquals(bytes, profilePhoto().getBytes(MAX_BYTES).await())
      }

  @Test
  fun aUserReplacesAndDeletesTheirOwnProfilePhoto() =
      runBlocking<Unit> {
        profilePhoto().putBytes(bytes, jpeg).await()
        val newBytes = byteArrayOf(5, 6, 7)

        profilePhoto().putBytes(newBytes, jpeg).await()
        assertArrayEquals(newBytes, profilePhoto().getBytes(MAX_BYTES).await())

        profilePhoto().delete().await()
      }

  @Test
  fun nobodyElseChangesOrDeletesAProfilePhoto() =
      runBlocking<Unit> {
        profilePhoto().putBytes(bytes, jpeg).await()

        FirebaseEmulator.signUpVerified()
        assertDenied { profilePhoto().putBytes(byteArrayOf(9), jpeg).await() }
        assertDenied { profilePhoto().delete().await() }
      }

  @Test
  fun anUnverifiedUserCannotUploadTheirProfilePhoto() =
      runBlocking<Unit> {
        val email = "unverified-${UUID.randomUUID()}@epfl.ch"
        val uid = Firebase.auth.createUserWithEmailAndPassword(email, PASSWORD).await().user!!.uid

        assertDenied { profilePhoto(uid).putBytes(bytes, jpeg).await() }
      }

  @Test
  fun verifiedLookAlikeEpflDomainsAreRefusedButEpflChIsAccepted() =
      runBlocking<Unit> {
        profilePhoto().putBytes(bytes, jpeg).await()

        // The address must end in exactly @epfl.ch: no subdomain, nothing after it.
        for (domain in listOf("epfl.ch.evil.com", "sub.epfl.ch")) {
          val uid =
              FirebaseEmulator.signUpVerified("storage-${UUID.randomUUID()}@$domain", PASSWORD)
          assertDenied("reading a profile photo as @$domain") {
            profilePhoto().getBytes(MAX_BYTES).await()
          }
          assertDenied("uploading a profile photo as @$domain") {
            profilePhoto(uid).putBytes(bytes, jpeg).await()
          }
        }

        val uid = FirebaseEmulator.signUpVerified("storage-${UUID.randomUUID()}@epfl.ch", PASSWORD)
        assertArrayEquals(bytes, profilePhoto().getBytes(MAX_BYTES).await())
        profilePhoto(uid).putBytes(bytes, jpeg).await()
      }

  @Test
  fun onlyTheFileProfileJpgIsAcceptedInAUserFolder() =
      runBlocking<Unit> {
        assertDenied { profilePhoto(name = "other.jpg").putBytes(bytes, jpeg).await() }
      }

  @Test
  fun profilePhotosMustBeImages() =
      runBlocking<Unit> {
        assertDenied {
          profilePhoto()
              .putBytes(bytes, storageMetadata { contentType = "application/pdf" })
              .await()
        }
      }

  @Test
  fun profilePhotosJustUnder5MbAreAccepted() =
      runBlocking<Unit> { uploadSparseFile(profilePhoto(), 5L * 1024 * 1024 - 1) }

  @Test
  fun profilePhotosOf5MbOrMoreAreRefused() =
      runBlocking<Unit> { assertDenied { uploadSparseFile(profilePhoto(), 5L * 1024 * 1024) } }

  // ---------- pickup photos ----------

  /** The file name of a pickup photo: the slot [n] of [uid]. */
  private fun slotName(uid: String, n: Int, phase: String = "PICKUP") = "${uid}_${phase}_$n.jpg"

  // The signed-in user's own first slot, unless a name is given.
  private fun pickupPhoto(rentalId: String, name: String = slotName(ownerUid, 0)) =
      Firebase.storage.reference.child("rentals/$rentalId/photos/$name")

  /**
   * A rental between the owner and [borrowerUid], written as an admin, with the times of its scans
   * in [scans] (e.g. "pickedUpAt"). Returns its id.
   */
  private fun seedRental(
      borrowerUid: String,
      status: String = "ACCEPTED",
      scans: Map<String, Timestamp> = emptyMap(),
  ) =
      "rental-${UUID.randomUUID()}"
          .also {
            val rental = mapOf("participants" to listOf(ownerUid, borrowerUid), "status" to status)
            FirebaseEmulator.createDocumentAsAdmin("rentals/$it", rental + scans)
          }

  @Test
  fun participantsAddAndReadPickupPhotosButNeverReplaceOrDeleteThem() =
      runBlocking<Unit> {
        val borrowerUid = FirebaseEmulator.signUpVerified()
        val rentalId = seedRental(borrowerUid)
        val name = slotName(borrowerUid, 0)

        pickupPhoto(rentalId, name).putBytes(bytes, jpeg).await()
        assertDenied { pickupPhoto(rentalId, name).putBytes(byteArrayOf(9), jpeg).await() }
        assertDenied { pickupPhoto(rentalId, name).delete().await() }

        signInAsOwner()
        assertArrayEquals(bytes, pickupPhoto(rentalId, name).getBytes(MAX_BYTES).await())
      }

  @Test
  fun aPersonAddsAtMost20PickupPhotosOneInEachSlot() =
      runBlocking<Unit> {
        val borrowerUid = FirebaseEmulator.signUpVerified()
        val rentalId = seedRental(borrowerUid)

        repeat(20) {
          pickupPhoto(rentalId, slotName(borrowerUid, it)).putBytes(bytes, jpeg).await()
        }

        // The 21st has no slot.
        assertDenied {
          pickupPhoto(rentalId, slotName(borrowerUid, 20)).putBytes(bytes, jpeg).await()
        }
      }

  @Test
  fun pickupPhotoNamesMustBeTheUsersOwnSlot() =
      runBlocking<Unit> {
        val borrowerUid = FirebaseEmulator.signUpVerified()
        val rentalId = seedRental(borrowerUid)

        listOf(
                "photo-${UUID.randomUUID()}.jpg",
                "0.jpg",
                slotName(ownerUid, 0), // the other participant's slot
                slotName(borrowerUid, 0, phase = "RETURN"),
                "${borrowerUid}_PICKUP_01.jpg",
                "${borrowerUid}_PICKUP_0.png",
                "${borrowerUid}_PICKUP_0",
            )
            .forEach { name ->
              assertDenied { pickupPhoto(rentalId, name).putBytes(bytes, jpeg).await() }
            }
        pickupPhoto(rentalId, slotName(borrowerUid, 19)).putBytes(bytes, jpeg).await()
      }

  @Test
  fun strangersAndRentalsThatAreNotAcceptedGetNoPickupPhotos() =
      runBlocking<Unit> {
        val rentalId = seedRental("someone-else")
        pickupPhoto(rentalId).putBytes(bytes, jpeg).await()
        val requested = seedRental("someone-else", status = "REQUESTED")
        assertDenied { pickupPhoto(requested).putBytes(bytes, jpeg).await() }

        val strangerUid = FirebaseEmulator.signUpVerified()
        assertDenied { pickupPhoto(rentalId, slotName(ownerUid, 0)).getBytes(MAX_BYTES).await() }
        assertDenied {
          pickupPhoto(rentalId, slotName(strangerUid, 0)).putBytes(bytes, jpeg).await()
        }
      }

  @Test
  fun returnPhotosAreAddedWhileTheRentalIsActiveOrOverdueOnly() =
      runBlocking<Unit> {
        // A late item is given back the same way; once returned, the photos are taken.
        val returnSlot = slotName(ownerUid, 0, phase = "RETURN")
        val active = seedRental("someone-else", status = "ACTIVE")
        pickupPhoto(active, returnSlot).putBytes(bytes, jpeg).await()
        val overdue = seedRental("someone-else", status = "OVERDUE")
        pickupPhoto(overdue, returnSlot).putBytes(bytes, jpeg).await()
        val returned = seedRental("someone-else", status = "RETURNED")
        assertDenied { pickupPhoto(returned, returnSlot).putBytes(bytes, jpeg).await() }
        // A pickup slot is not taken once the item is out.
        assertDenied { pickupPhoto(active).putBytes(bytes, jpeg).await() }
      }

  @Test
  fun aPhotoTakenOfflineIsStillUploadedUpToADayAfterItsScan() =
      runBlocking<Unit> {
        fun hoursAgo(hours: Long) = Timestamp(Timestamp.now().seconds - hours * 3600, 0)
        fun scanned(field: String, hours: Long) = mapOf(field to hoursAgo(hours))
        val justPickedUp = seedRental(OTHER_UID, "ACTIVE", scanned("pickedUpAt", 1))
        pickupPhoto(justPickedUp).putBytes(bytes, jpeg).await()
        val pickedUpLongAgo = seedRental(OTHER_UID, "ACTIVE", scanned("pickedUpAt", 25))
        assertDenied { pickupPhoto(pickedUpLongAgo).putBytes(bytes, jpeg).await() }

        val returnPhoto = slotName(ownerUid, 0, phase = "RETURN")
        val justReturned = seedRental(OTHER_UID, "RETURNED", scanned("returnedAt", 1))
        pickupPhoto(justReturned, returnPhoto).putBytes(bytes, jpeg).await()
        val returnedLongAgo = seedRental(OTHER_UID, "RETURNED", scanned("returnedAt", 25))
        assertDenied { pickupPhoto(returnedLongAgo, returnPhoto).putBytes(bytes, jpeg).await() }
      }

  @Test
  fun pickupPhotosMustBeImagesUnder10Mb() =
      runBlocking<Unit> {
        val rentalId = seedRental("someone-else")
        val pdf = storageMetadata { contentType = "application/pdf" }

        assertDenied { pickupPhoto(rentalId).putBytes(bytes, pdf).await() }
        assertDenied { uploadSparseFile(pickupPhoto(rentalId), 10L * 1024 * 1024) }
      }

  private companion object {
    const val PASSWORD = "password123"

    // The custom metadata holding the uid of the user who uploaded a listing photo.
    const val UPLOADER = "uploader"
    const val OTHER_UID = "someone-else"

    // The name an edit gives a new photo: a random UUID.
    const val NEW_NAME = "0f8fad5b-d9cb-469f-a165-70867728950e.jpg"
  }
}
