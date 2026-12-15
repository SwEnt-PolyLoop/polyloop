// Made with Claude.

package com.swent.polyloop.model.listing

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.google.firebase.storage.storage
import com.swent.polyloop.model.location.MapPoint
import com.swent.polyloop.utils.FirebaseEmulator
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real [ListingRepositoryFirestore] against the Firestore and Storage emulators (not
 * mocks), so these tests see how Firebase really behaves. Needs `firebase emulators:start`.
 */
@RunWith(AndroidJUnit4::class)
class ListingRepositoryFirestoreEmulatorTest {

  // Created here (not in setUp): creating it does not contact Firebase yet, so connect() can still
  // switch it to the emulators.
  private val repository = ListingRepositoryFirestore(storageProvider = { Firebase.storage })

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  // A new owner for each test, so listings left by earlier runs never get in the way. The signed-in
  // user: the rules let only them create their listings.
  private lateinit var ownerId: String

  private val listing
    get() =
        Listing(
            id = "",
            ownerId = ownerId,
            title = "Camping tent, 2 people",
            description = "Light 2-person tent, used three times.",
            category = ListingCategory.SPORTS_OUTDOOR,
            photoUrls = emptyList(),
            pricePerDay = 15,
            itemValue = 180,
            availableFrom = LocalDate.of(2026, 10, 6),
            availableTo = LocalDate.of(2026, 10, 20),
            status = ListingStatus.PUBLISHED,
        )

  private val addresses =
      ListingAddresses(
          pickup = "Route Cantonale 1, Ecublens",
          dropOff = "Avenue Piccard 2, Lausanne",
      )

  // The addresses of a retry, other than the first create's: see settleGeocoding.
  private val retryAddresses =
      ListingAddresses(
          pickup = "Chemin des Triaudes 4, Ecublens",
          dropOff = "Rue du Lac 6, Lausanne",
      )

  private val createdIds = mutableListOf<String>()

  @Before
  fun setUp() {
    // settleGeocoding waits for the geocodeListingAddresses trigger, which runs only in the
    // Functions emulator.
    FirebaseEmulator.connect(withFunctions = true)
    // The rules only accept writes from a verified @epfl.ch user.
    ownerId = runBlocking { FirebaseEmulator.signUpVerified() }
    // A new listing raises the count on its owner's profile, so the owner needs one.
    FirebaseEmulator.createDocumentAsAdmin("users/$ownerId", mapOf("name" to "Ana"))
  }

  @After
  fun tearDown() {
    runBlocking {
      createdIds.forEach { id ->
        runCatching {
          Firebase.storage.reference.child("listings/$id").listAll().await().items.forEach {
            it.delete().await()
          }
        }
      }
    }
    Firebase.auth.signOut()
  }

  /** [count] small files in the app's cache, as the camera would leave them. */
  private fun photos(count: Int): List<Uri> =
      List(count) {
        val file = File(context.cacheDir, "photo-${UUID.randomUUID()}.jpg")
        file.writeBytes(byteArrayOf(it.toByte(), 1, 2, 3))
        Uri.fromFile(file)
      }

  private suspend fun create(photos: List<Uri>): Result<String> =
      repository.createListing(listing, addresses, photos).onSuccess { createdIds += it }

  private suspend fun listingCountForOwner(): Int =
      Firebase.firestore
          .collection(ListingFields.COLLECTION)
          .whereEqualTo(ListingFields.OWNER_ID, ownerId)
          .get()
          .await()
          .size()

  /** The listing count on the owner's profile, as the server has it. */
  private suspend fun storedListingCount(): Long? =
      Firebase.firestore
          .collection("users")
          .document(ownerId)
          .get(Source.SERVER)
          .await()
          .getLong("listingCount")

  @Test
  fun createdListingReadsBackWithItsPhotoUrls() {
    runBlocking {
      val id = create(photos(Listing.MIN_PHOTOS)).getOrThrow()

      val saved = repository.getListing(id).getOrThrow()!!

      assertEquals(listing.copy(id = id, photoUrls = saved.photoUrls), saved)
      assertEquals(Listing.MIN_PHOTOS, saved.photoUrls.size)
      saved.photoUrls.forEachIndexed { index, url ->
        // Download URLs encode the Storage path, "/" included.
        assertTrue(url, url.contains("listings%2F$id%2F$index.jpg"))
      }
    }
  }

  @Test
  fun anEditKeepsUploadedPhotosAndNeverReplacesAStoredOne() {
    runBlocking {
      val id = create(photos(Listing.MIN_PHOTOS)).getOrThrow()
      val before = repository.getListing(id).getOrThrow()!!
      val newPhoto = photos(1).single().toString()
      val moved = ListingAddresses("Avenue Piccard 3, Lausanne", "Route Cantonale 2, Ecublens")
      // The first photo is removed, but its file stays: a rental may show it as its cover.
      val photos = before.photoUrls.drop(1) + newPhoto

      repository.updateListing(before.copy(title = "Bigger tent"), moved, photos).getOrThrow()

      val after = repository.getListing(id).getOrThrow()!!
      assertEquals("Bigger tent", after.title)
      assertEquals(listing.status, after.status)
      assertEquals(before.photoUrls.drop(1), after.photoUrls.take(2))
      // The new photo has a name of its own, and the removed one's file is still there.
      assertTrue(after.photoUrls[2], after.photoUrls[2].contains("listings%2F$id%2F"))
      assertTrue(
          before.photoUrls.none {
            it.substringBefore('?') == after.photoUrls[2].substringBefore('?')
          }
      )
      Firebase.storage.reference.child("listings/$id/0.jpg").metadata.await()
      assertEquals(moved, repository.getAddresses(id).getOrThrow())
    }
  }

  @Test
  fun photosAreTaggedWithTheUidOfTheirUploader() {
    runBlocking {
      val id = create(photos(Listing.MIN_PHOTOS)).getOrThrow()

      repeat(Listing.MIN_PHOTOS) { index ->
        val metadata = Firebase.storage.reference.child("listings/$id/$index.jpg").metadata.await()
        assertEquals(ownerId, metadata.getCustomMetadata("uploader"))
      }
    }
  }

  @Test
  fun addressesAreOnlyInThePrivateDocument() {
    runBlocking {
      val id = create(photos(Listing.MIN_PHOTOS)).getOrThrow()
      val listingRef = Firebase.firestore.collection(ListingFields.COLLECTION).document(id)

      val public = listingRef.get().await().data!!
      val private =
          listingRef
              .collection(ListingAddressFields.COLLECTION)
              .document(ListingAddressFields.DOCUMENT)
              .get()
              .await()
              .data

      assertFalse(public.containsKey(ListingAddressFields.PICKUP))
      assertFalse(public.containsKey(ListingAddressFields.DROP_OFF))
      assertFalse(public.values.contains(addresses.pickup))
      assertFalse(public.values.contains(addresses.dropOff))
      assertEquals(
          mapOf(
              ListingAddressFields.PICKUP to addresses.pickup,
              ListingAddressFields.DROP_OFF to addresses.dropOff,
          ),
          private,
      )
    }
  }

  @Test
  fun pickupPointStoredByTheCloudFunctionIsRead() {
    runBlocking {
      val id = "listing-${UUID.randomUUID()}"
      // The name geocodeListingAddresses writes, not ListingFields.PICKUP_POINT, so this test also
      // fails if the two drift apart.
      FirebaseEmulator.createDocumentAsAdmin(
          "${ListingFields.COLLECTION}/$id",
          listingToDocument(listing.copy(id = id)) + ("pickupPoint" to GeoPoint(46.52, 6.57)),
      )

      assertEquals(MapPoint(46.52, 6.57), repository.getListing(id).getOrThrow()?.pickupPoint)
    }
  }

  /**
   * Leaves the addresses of listing [id] as [stored], with no run of the real
   * geocodeListingAddresses trigger left that could change the listing's areas afterwards. Without
   * a Geocoding key, as on CI, each run fails and deletes the areas, so a run still pending from
   * the first create would wipe areas the test writes. Deleting a field that is not there changes
   * nothing in the document, so the end of such a run cannot be seen; this makes it one that can:
   * 1. Delete the addresses. A run writes areas only while the address still has the text it looked
   *    up (see writeAreas), so every run of the first create can no longer write, and the run for
   *    the deletion itself does nothing.
   * 2. Put placeholder areas on the listing. No run can remove them yet.
   * 3. Write [stored], which must differ from the first create's addresses so that its runs stay
   *    dead. The one run this write starts is the only one left: it deletes the placeholders (or
   *    replaces them, with a key), so they change once it has finished.
   * 4. Wait for that change. A retry with the same [stored] then starts no lookup: no address
   *    changed.
   */
  private suspend fun settleGeocoding(id: String, stored: ListingAddresses) {
    val listingPath = "${ListingFields.COLLECTION}/$id"
    val addressesPath =
        "$listingPath/${ListingAddressFields.COLLECTION}/${ListingAddressFields.DOCUMENT}"
    FirebaseEmulator.deleteDocumentAsAdmin(addressesPath)
    FirebaseEmulator.updateDocumentAsAdmin(
        listingPath,
        mapOf(
            ListingFields.PICKUP_AREA to PENDING_AREA,
            ListingFields.DROP_OFF_AREA to PENDING_AREA,
        ),
    )
    FirebaseEmulator.setDocumentAsAdmin(
        addressesPath,
        mapOf(
            ListingAddressFields.PICKUP to stored.pickup,
            ListingAddressFields.DROP_OFF to stored.dropOff,
        ),
    )
    withTimeout(TIMEOUT_MS) { while (pickupAreaOnServer(id) == PENDING_AREA) delay(POLL_MS) }
  }

  private suspend fun pickupAreaOnServer(id: String): String? =
      Firebase.firestore
          .collection(ListingFields.COLLECTION)
          .document(id)
          .get(Source.SERVER)
          .await()
          .getString(ListingFields.PICKUP_AREA)

  @Test
  fun aRetryAfterTheCloudFunctionSetTheAreasSucceedsAndKeepsThem() {
    runBlocking {
      val id = "listing-${UUID.randomUUID()}"
      repository
          .createListing(listing.copy(id = id), addresses, photos(Listing.MIN_PHOTOS))
          .onSuccess { createdIds += it }
          .getOrThrow()
      settleGeocoding(id, retryAddresses)
      // What geocodeListingAddresses writes once the first attempt reached the server.
      FirebaseEmulator.updateDocumentAsAdmin(
          "${ListingFields.COLLECTION}/$id",
          mapOf(
              ListingFields.PICKUP_AREA to "Ecublens",
              ListingFields.DROP_OFF_AREA to "Lausanne",
              "pickupPoint" to GeoPoint(46.52, 6.57),
          ),
      )

      val retried =
          repository.createListing(
              listing.copy(id = id),
              retryAddresses,
              photos(Listing.MIN_PHOTOS),
          )

      assertEquals(id, retried.getOrThrow())
      assertEquals(1, listingCountForOwner())
      // The retry is not counted a second time.
      assertEquals(1L, storedListingCount())
      val saved = repository.getListing(id).getOrThrow()!!
      assertEquals("Ecublens", saved.pickupArea)
      assertEquals("Lausanne", saved.dropOffArea)
      assertEquals(MapPoint(46.52, 6.57), saved.pickupPoint)
    }
  }

  @Test
  fun eachNewListingRaisesItsOwnersCount() {
    runBlocking {
      create(photos(Listing.MIN_PHOTOS)).getOrThrow()
      create(photos(Listing.MIN_PHOTOS)).getOrThrow()

      assertEquals(2L, storedListingCount())
    }
  }

  @Test
  fun aSaveTheRulesRefuseDeletesItsUploadedPhotosAndCountsNothing() {
    runBlocking {
      // Addresses left over at this id make the rules refuse the listing, after its photos are up.
      val id = "refused-${UUID.randomUUID()}"
      createdIds += id
      FirebaseEmulator.createDocumentAsAdmin(
          "listings/$id/private/addresses",
          mapOf("pickup" to "Old address"),
      )

      val result =
          repository.createListing(listing.copy(id = id), addresses, photos(Listing.MIN_PHOTOS))

      assertTrue(result.isFailure)
      assertTrue(Firebase.storage.reference.child("listings/$id").listAll().await().items.isEmpty())
      assertEquals(null, storedListingCount())
    }
  }

  @Test
  fun theFirstCreateLeavesTheAreasOutAndTheyReadAsEmpty() {
    runBlocking {
      val id = create(photos(Listing.MIN_PHOTOS)).getOrThrow()

      val raw = Firebase.firestore.collection(ListingFields.COLLECTION).document(id).get().await()

      assertFalse(raw.contains(ListingFields.PICKUP_AREA))
      assertFalse(raw.contains(ListingFields.DROP_OFF_AREA))
      assertEquals("", repository.getListing(id).getOrThrow()!!.pickupArea)
    }
  }

  @Test
  fun invalidListingFailsAndWritesNothing() {
    runBlocking {
      val result = create(photos(Listing.MIN_PHOTOS - 1))

      assertTrue(result.exceptionOrNull() is IllegalArgumentException)
      assertEquals(0, listingCountForOwner())
    }
  }

  @Test
  fun missingPhotoFileFailsAndWritesNothing() {
    runBlocking {
      val missing = Uri.fromFile(File(context.cacheDir, "missing-${UUID.randomUUID()}.jpg"))

      val result = create(photos(Listing.MIN_PHOTOS - 1) + missing)

      assertTrue(result.isFailure)
      assertEquals(0, listingCountForOwner())
    }
  }

  @Test
  fun listingsByOwnerAreTheOnesTheyCreated() {
    runBlocking {
      val first = create(photos(Listing.MIN_PHOTOS)).getOrThrow()
      val second = create(photos(Listing.MIN_PHOTOS)).getOrThrow()

      val owned = repository.getListingsByOwner(ownerId).getOrThrow()

      assertEquals(setOf(first, second), owned.map { it.id }.toSet())
    }
  }

  @Test
  fun ownerWithoutListingsGetsAnEmptyList() {
    runBlocking {
      val owned = repository.getListingsByOwner("test-${UUID.randomUUID()}").getOrThrow()

      assertTrue(owned.isEmpty())
    }
  }

  private companion object {
    const val TIMEOUT_MS = 10_000L
    const val POLL_MS = 50L
    const val PENDING_AREA = "waiting for the geocoding trigger"
  }
}
