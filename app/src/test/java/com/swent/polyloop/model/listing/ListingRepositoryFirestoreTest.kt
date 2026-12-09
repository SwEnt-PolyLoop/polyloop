// Made with Claude.

package com.swent.polyloop.model.listing

import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.HttpsCallableReference
import com.google.firebase.functions.HttpsCallableResult
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.UploadTask
import com.swent.polyloop.model.profile.ProfileFields
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import java.time.LocalDate
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ListingRepositoryFirestoreTest {

  private val db = mockk<FirebaseFirestore>()
  private val collection = mockk<CollectionReference>()
  private val publishedQuery = mockk<Query>()
  private val documentRef = mockk<DocumentReference>()
  private val repository = ListingRepositoryFirestore(db, storageProvider = { mockk() })

  private val photoUrls = List(3) { "https://example.com/photo$it.jpg" }

  private val validData: Map<String, Any> =
      mapOf(
          ListingFields.OWNER_ID to "user1",
          ListingFields.TITLE to "Camping tent, 2 people",
          ListingFields.DESCRIPTION to "Light 2-person tent, used three times.",
          ListingFields.CATEGORY to "SPORTS_OUTDOOR",
          ListingFields.PHOTO_URLS to photoUrls,
          ListingFields.PRICE_PER_DAY to 15L,
          ListingFields.ITEM_VALUE to 180L,
          ListingFields.AVAILABLE_FROM to "2026-10-06",
          ListingFields.AVAILABLE_TO to "2026-10-20",
          ListingFields.STATUS to "PUBLISHED",
          ListingFields.PICKUP_AREA to "Ecublens",
          ListingFields.DROP_OFF_AREA to "Ecublens",
      )

  private val brokenData: Map<String, Any> = validData - ListingFields.TITLE

  private val firestoreError =
      FirebaseFirestoreException("unavailable", FirebaseFirestoreException.Code.UNAVAILABLE)

  private fun expectedListing(id: String) =
      Listing(
          id = id,
          ownerId = "user1",
          title = "Camping tent, 2 people",
          description = "Light 2-person tent, used three times.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = photoUrls,
          pricePerDay = 15,
          itemValue = 180,
          availableFrom = LocalDate.of(2026, 10, 6),
          availableTo = LocalDate.of(2026, 10, 20),
          status = ListingStatus.PUBLISHED,
          pickupArea = "Ecublens",
          dropOffArea = "Ecublens",
      )

  private fun document(docId: String, data: Map<String, Any>?): DocumentSnapshot = mockk {
    every { id } returns docId
    every { this@mockk.data } returns data
  }

  private fun stubPublishedQuery(vararg documents: DocumentSnapshot) {
    val snapshot =
        mockk<QuerySnapshot> { every { this@mockk.documents } returns documents.toList() }
    every { publishedQuery.get() } returns Tasks.forResult(snapshot)
  }

  private fun stubDocument(id: String, data: Map<String, Any>?) {
    every { collection.document(id) } returns documentRef
    every { documentRef.get() } returns Tasks.forResult(document(id, data))
  }

  @Before
  fun setUp() {
    every { db.collection(ListingFields.COLLECTION) } returns collection
    every { collection.whereEqualTo(ListingFields.STATUS, ListingStatus.PUBLISHED.name) } returns
        publishedQuery
  }

  @Test
  fun getAllListingsReturnsMappedListings() = runTest {
    stubPublishedQuery(document("listing1", validData), document("listing2", validData))

    val result = repository.getAllListings()

    assertEquals(
        listOf(expectedListing("listing1"), expectedListing("listing2")),
        result.getOrThrow(),
    )
  }

  @Test
  fun getAllListingsSkipsBrokenDocument() = runTest {
    stubPublishedQuery(document("listing1", validData), document("broken", brokenData))

    val result = repository.getAllListings()

    assertEquals(listOf(expectedListing("listing1")), result.getOrThrow())
  }

  @Test
  fun getAllListingsReturnsFailureOnFirestoreError() = runTest {
    every { publishedQuery.get() } returns Tasks.forException(firestoreError)

    val result = repository.getAllListings()

    assertSame(firestoreError, result.exceptionOrNull())
  }

  @Test
  fun getAllListingsQueriesOnlyPublishedListings() = runTest {
    stubPublishedQuery()

    repository.getAllListings()

    verify(exactly = 1) { collection.whereEqualTo(ListingFields.STATUS, "PUBLISHED") }
  }

  @Test
  fun getListingReturnsListingWhenFound() = runTest {
    stubDocument("listing1", validData)

    val result = repository.getListing("listing1")

    assertEquals(expectedListing("listing1"), result.getOrThrow())
  }

  @Test
  fun getListingReturnsNullWhenNotFound() = runTest {
    stubDocument("missing", null)

    val result = repository.getListing("missing")

    assertNull(result.getOrThrow())
  }

  @Test
  fun getListingReturnsNullForUnmappableDocument() = runTest {
    stubDocument("broken", brokenData)

    val result = repository.getListing("broken")

    assertNull(result.getOrThrow())
  }

  @Test
  fun getListingReturnsFailureOnFirestoreError() = runTest {
    every { collection.document("listing1") } returns documentRef
    every { documentRef.get() } returns Tasks.forException(firestoreError)

    val result = repository.getListing("listing1")

    assertSame(firestoreError, result.exceptionOrNull())
  }

  @Test
  fun getListingReturnsFailureWhenFirebaseCancelsTheRead() = runTest {
    every { collection.document("listing1") } returns documentRef
    every { documentRef.get() } returns Tasks.forCanceled()
    assertTrue(repository.getListing("listing1").isFailure)
  }

  @Test
  fun getAllListingsReturnsFailureWhenFirebaseCancelsTheRead() = runTest {
    every { publishedQuery.get() } returns Tasks.forCanceled()
    assertTrue(repository.getAllListings().isFailure)
  }

  @Test
  fun getListingReturnsNullForBlankIdWithoutCallingFirestore() = runTest {
    val result = repository.getListing("  ")

    assertNull(result.getOrThrow())
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun getListingReturnsNullForIdWithSlashWithoutCallingFirestore() = runTest {
    val result = repository.getListing("listings/listing1")

    assertNull(result.getOrThrow())
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun getListingReturnsDraftListing() = runTest {
    stubDocument("draft1", validData + (ListingFields.STATUS to "DRAFT"))

    val result = repository.getListing("draft1")

    assertEquals(
        expectedListing("draft1").copy(status = ListingStatus.DRAFT),
        result.getOrThrow(),
    )
  }

  private fun range(start: String, end: String) =
      mapOf(ListingFields.RANGE_START to start, ListingFields.RANGE_END to end)

  @Test
  fun getListingReadsBookedRanges() = runTest {
    val ranges = listOf(range("2026-10-06", "2026-10-08"), range("2026-10-12", "2026-10-12"))
    stubDocument("listing1", validData + (ListingFields.BOOKED_RANGES to ranges))

    val result = repository.getListing("listing1")

    assertEquals(
        listOf(
            BookedRange(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 8)),
            BookedRange(LocalDate.of(2026, 10, 12), LocalDate.of(2026, 10, 12)),
        ),
        result.getOrThrow()?.bookedRanges,
    )
  }

  @Test
  fun getListingSkipsMalformedBookedRangesAndKeepsTheListing() = runTest {
    val ranges =
        listOf(
            range("2026-10-06", "2026-10-08"),
            range("hello", "2026-10-08"), // malformed date
            range("2026-10-10", "2026-10-09"), // ends before it starts
            mapOf(ListingFields.RANGE_START to "2026-10-12"), // no end
            "2026-10-14", // not a map
        )
    stubDocument("listing1", validData + (ListingFields.BOOKED_RANGES to ranges))

    val result = repository.getListing("listing1")

    assertEquals(
        listOf(BookedRange(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 8))),
        result.getOrThrow()?.bookedRanges,
    )
  }

  @Test
  fun getBookedRangesReadsTheServerNotTheCache() = runTest {
    val ranges = listOf(range("2026-10-06", "2026-10-08"))
    every { collection.document("listing1") } returns documentRef
    every { documentRef.get(Source.SERVER) } returns
        Tasks.forResult(document("listing1", validData + (ListingFields.BOOKED_RANGES to ranges)))

    val result = repository.getBookedRanges("listing1")

    assertEquals(
        listOf(BookedRange(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 8))),
        result.getOrThrow(),
    )
  }

  @Test
  fun getBookedRangesReturnsFailureOnFirestoreError() = runTest {
    every { collection.document("listing1") } returns documentRef
    every { documentRef.get(Source.SERVER) } returns Tasks.forException(firestoreError)

    assertSame(firestoreError, repository.getBookedRanges("listing1").exceptionOrNull())
  }

  @Test
  fun getBookedRangesReturnsFailureWhenFirebaseCancelsTheRead() = runTest {
    every { collection.document("listing1") } returns documentRef
    every { documentRef.get(Source.SERVER) } returns Tasks.forCanceled()

    assertTrue(repository.getBookedRanges("listing1").isFailure)
  }

  @Test
  fun getBookedRangesIsNullForMissingListingOrInvalidId() = runTest {
    every { collection.document("missing") } returns documentRef
    every { documentRef.get(Source.SERVER) } returns Tasks.forResult(document("missing", null))

    assertNull(repository.getBookedRanges("missing").getOrThrow())
    assertNull(repository.getBookedRanges("listings/listing1").getOrThrow())
  }

  @Test
  fun getBookedRangesIsNullForDraftListing() = runTest {
    val draft = validData + (ListingFields.STATUS to "DRAFT")
    every { collection.document("listing1") } returns documentRef
    every { documentRef.get(Source.SERVER) } returns Tasks.forResult(document("listing1", draft))

    assertNull(repository.getBookedRanges("listing1").getOrThrow())
  }

  @Test
  fun getBookedRangesIgnoresOtherMalformedFields() = runTest {
    val ranges = listOf(range("2026-10-06", "2026-10-08"))
    every { collection.document("listing1") } returns documentRef
    every { documentRef.get(Source.SERVER) } returns
        Tasks.forResult(document("listing1", brokenData + (ListingFields.BOOKED_RANGES to ranges)))

    assertEquals(
        listOf(BookedRange(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 8))),
        repository.getBookedRanges("listing1").getOrThrow(),
    )
  }

  @Test
  fun createListingRejectsInvalidListingWithoutCallingFirebase() = runTest {
    var storageCalls = 0
    val repository =
        ListingRepositoryFirestore(
            db,
            storageProvider = {
              storageCalls++
              mockk()
            },
        )
    val addresses = ListingAddresses(pickup = "Ecublens", dropOff = "Ecublens")

    // Two photos, one fewer than Listing.MIN_PHOTOS.
    val result = repository.createListing(expectedListing(""), addresses, List(2) { mockk<Uri>() })

    assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    assertEquals(0, storageCalls)
    verify(exactly = 0) { db.collection(any()) }
    verify(exactly = 0) { db.batch() }
  }

  // ---------- updateListing ----------

  /** A batch on the listing and its addresses, whose commit completes when [commit] does. */
  private fun stubEditBatch(commit: Task<Void>) {
    val addressesRef = mockk<DocumentReference>()
    every { collection.document("l1") } returns documentRef
    every {
      documentRef
          .collection(ListingAddressFields.COLLECTION)
          .document(ListingAddressFields.DOCUMENT)
    } returns addressesRef
    val batch = mockk<WriteBatch>()
    every { db.batch() } returns batch
    every { batch.update(documentRef, any<Map<String, Any>>()) } returns batch
    every { batch.set(addressesRef, any()) } returns batch
    every { batch.commit() } returns commit
  }

  @Test
  fun updateListingSucceedsOnceTheServerConfirmsIt() = runTest {
    stubEditBatch(Tasks.forResult(null))

    val result = repository.updateListing(expectedListing("l1"), addresses, photoUrls)

    assertTrue(result.isSuccess)
  }

  @Test
  fun updateListingFailsWithATimeoutWhenTheServerNeverConfirmsIt() = runTest {
    // Offline: the write stays queued and its task never completes.
    stubEditBatch(TaskCompletionSource<Void>().task)

    val result = repository.updateListing(expectedListing("l1"), addresses, photoUrls)

    assertTrue(result.exceptionOrNull() is TimeoutException)
  }

  @Test
  fun updateListingFailsWithTheCauseWhenTheServerRefusesTheEdit() = runTest {
    // E.g. the rules refuse a window that now ends before the last booking.
    val refused =
        FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
    stubEditBatch(Tasks.forException(refused))

    val result = repository.updateListing(expectedListing("l1"), addresses, photoUrls)

    assertSame(refused, result.exceptionOrNull())
  }

  // ---------- setStatus ----------

  @Test
  fun setStatusUpdatesOnlyTheStatusAndWaitsForTheServer() = runTest {
    every { collection.document("l1") } returns documentRef
    every { documentRef.update(ListingFields.STATUS, "DRAFT") } returns Tasks.forResult(null)

    assertTrue(repository.setStatus("l1", ListingStatus.DRAFT).isSuccess)

    every { documentRef.update(ListingFields.STATUS, "PUBLISHED") } returns
        TaskCompletionSource<Void>().task
    val unconfirmed = repository.setStatus("l1", ListingStatus.PUBLISHED)
    assertTrue(unconfirmed.exceptionOrNull() is TimeoutException)
  }

  @Test
  fun setStatusRefusesAnInvalidIdWithoutCallingFirestore() = runTest {
    assertTrue(repository.setStatus("a/b", ListingStatus.DRAFT).isFailure)

    verify(exactly = 0) { collection.document(any()) }
  }

  @Test
  fun updateListingUploadsANewPhotoUnderANewNameAndSavesNothingIfItFails() = runTest {
    val newPhoto = "file:///data/listing_photos/new.jpg"
    // Uri is an Android class, empty in unit tests, so its parsing is replaced.
    mockkStatic(Uri::class)
    every { Uri.parse(newPhoto) } returns mockk()
    val storage = mockk<FirebaseStorage>()
    val slot = mockk<StorageReference>()
    val path = slot<String>()
    every { storage.reference.child(capture(path)) } returns slot
    val failedUpload =
        mockk<UploadTask> {
          every { isComplete } returns true
          every { isCanceled } returns false
          every { exception } returns firestoreError
        }
    every { slot.putFile(any(), any()) } returns failedUpload
    val repository = ListingRepositoryFirestore(db, storageProvider = { storage })

    val result =
        try {
          repository.updateListing(expectedListing("l1"), addresses, photoUrls + newPhoto)
        } finally {
          unmockkStatic(Uri::class)
        }

    assertTrue(result.isFailure)
    // A random name, never a slot a stored photo or a rental's cover may use.
    assertTrue(path.captured, path.captured.matches(Regex("listings/l1/[0-9a-f-]{36}\\.jpg")))
    verify { slot.putFile(any(), any()) }
    verify(exactly = 0) { db.batch() }
  }

  @Test
  fun updateListingRejectsInvalidListingWithoutCallingFirebase() = runTest {
    val tooFewPhotos = repository.updateListing(expectedListing("l1"), addresses, photoUrls.take(2))
    val noId = repository.updateListing(expectedListing(""), addresses, photoUrls)

    assertTrue(tooFewPhotos.exceptionOrNull() is IllegalArgumentException)
    assertTrue(noId.exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { db.batch() }
  }

  // ---------- createListing: id and write timeout ----------

  private val addresses = ListingAddresses(pickup = "Ecublens", dropOff = "Ecublens")
  private val storage = mockk<FirebaseStorage>()
  private val storageRoot = mockk<StorageReference>()
  private val photoRef = mockk<StorageReference>()
  private val addressesCollection = mockk<CollectionReference>()
  private val addressesRef = mockk<DocumentReference>()
  private val batch = mockk<WriteBatch>()
  private val photoPaths = mutableListOf<String>()
  private val savedListing = slot<Map<String, Any>>()
  private val usersCollection = mockk<CollectionReference>()
  private val profileRef = mockk<DocumentReference>()
  private val countChange = slot<Map<String, Any>>()

  /** A document read from the server, missing if [exists] is false, with [fields]. */
  private fun serverDocument(exists: Boolean, fields: Map<String, Any> = emptyMap()) =
      Tasks.forResult(
          mockk<DocumentSnapshot> {
            every { exists() } returns exists
            every { this@mockk.get(any<String>()) } answers { fields[firstArg<String>()] }
            every { getString(any<String>()) } answers { fields[firstArg<String>()] as? String }
          }
      )

  /** The owner's profile, as the server has it, holding [listingCount] if given. */
  private fun stubProfile(listingCount: Long? = null) {
    val fields = listingCount?.let { mapOf(ProfileFields.LISTING_COUNT to it) }.orEmpty()
    every { profileRef.get(Source.SERVER) } returns serverDocument(true, fields)
  }

  /**
   * A repository whose uploads succeed, and whose listing document gets the id [refId]. The listing
   * is not on the server yet and its owner's profile holds no count, unless the test stubs them
   * again.
   */
  private fun createRepository(refId: String, commit: Task<Void>): ListingRepositoryFirestore {
    every { documentRef.id } returns refId
    every { documentRef.get(Source.SERVER) } returns serverDocument(false)
    every { db.collection(ProfileFields.COLLECTION) } returns usersCollection
    every { usersCollection.document("user1") } returns profileRef
    every { profileRef.id } returns "user1"
    stubProfile()
    every { batch.update(profileRef, capture(countChange)) } returns batch
    every { photoRef.delete() } returns Tasks.forResult(null)
    every { documentRef.collection(ListingAddressFields.COLLECTION) } returns addressesCollection
    every { addressesCollection.document(ListingAddressFields.DOCUMENT) } returns addressesRef
    every { storage.reference } returns storageRoot
    every { storageRoot.child(capture(photoPaths)) } returns photoRef
    every { photoRef.putFile(any(), any()) } returns
        mockk<UploadTask> {
          every { isComplete } returns true
          every { isCanceled } returns false
          every { exception } returns null
          every { result } returns mockk()
        }
    val downloadUrl = mockk<Uri>()
    every { downloadUrl.toString() } returns "https://example.com/p.jpg"
    every { photoRef.downloadUrl } returns Tasks.forResult(downloadUrl)
    every { db.batch() } returns batch
    every { batch.set(documentRef, capture(savedListing), SetOptions.merge()) } returns batch
    every { batch.set(addressesRef, any<Map<String, Any>>()) } returns batch
    every { batch.commit() } returns commit
    return ListingRepositoryFirestore(db, storageProvider = { storage })
  }

  private fun photos() = List(3) { mockk<Uri>() }

  @Test
  fun createListingKeepsAValidGivenIdAndSavesPhotosAndDocumentsThere() = runTest {
    every { collection.document("my-listing") } returns documentRef
    val repository = createRepository("my-listing", Tasks.forResult(null))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertEquals("my-listing", result.getOrThrow())
    verify(exactly = 0) { collection.document() }
    assertEquals(List(3) { "listings/my-listing/$it.jpg" }, photoPaths)
    assertEquals(
        List(3) { "https://example.com/p.jpg" },
        savedListing.captured[ListingFields.PHOTO_URLS],
    )
    verify(exactly = 1) { batch.commit() }
  }

  @Test
  fun createListingGeneratesAnIdWhenTheGivenOneIsBlank() = runTest {
    every { collection.document() } returns documentRef
    val repository = createRepository("generated-id", Tasks.forResult(null))

    val result = repository.createListing(expectedListing(""), addresses, photos())

    assertEquals("generated-id", result.getOrThrow())
    verify(exactly = 1) { collection.document() }
    verify(exactly = 0) { collection.document(any<String>()) }
    assertEquals(List(3) { "listings/generated-id/$it.jpg" }, photoPaths)
  }

  @Test
  fun createListingRefusesAnIdThatIsNotAValidDocumentIdWithoutTouchingFirebase() = runTest {
    val repository = createRepository("unused", Tasks.forResult(null))

    val result = repository.createListing(expectedListing("a/b"), addresses, photos())

    assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { db.collection(any()) }
    verify(exactly = 0) { db.batch() }
    assertTrue(photoPaths.isEmpty())
  }

  @Test
  fun createListingFailsWithATimeoutWhenTheServerDoesNotConfirmTheWrite() = runTest {
    every { collection.document("my-listing") } returns documentRef
    val repository =
        createRepository("my-listing", TaskCompletionSource<Void>().task) // never completes

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertTrue(result.exceptionOrNull() is TimeoutException)
    verify(exactly = 1) { batch.commit() }
    // The write is still queued and may land later: its photos stay.
    verify(exactly = 0) { photoRef.delete() }
  }

  @Test
  fun createListingPassesOnTheCauseWhenTheWriteFails() = runTest {
    every { collection.document("my-listing") } returns documentRef
    val repository = createRepository("my-listing", Tasks.forException(firestoreError))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(firestoreError, result.exceptionOrNull())
  }

  // ---------- createListing: the listing count ----------

  private val refused =
      FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)

  /** A repository saving at "my-listing", whose batch [commit] gives that result. */
  private fun createAtMyListing(commit: Task<Void>): ListingRepositoryFirestore {
    every { collection.document("my-listing") } returns documentRef
    return createRepository("my-listing", commit)
  }

  @Test
  fun aNewListingRaisesItsOwnersCountInTheSameBatch() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    // The SDK's increment has no equals: stand in a marker for increment(1) alone.
    val incrementByOne = FieldValue.delete()
    mockkStatic(FieldValue::class)
    try {
      every { FieldValue.increment(1L) } returns incrementByOne

      repository.createListing(expectedListing("my-listing"), addresses, photos()).getOrThrow()
    } finally {
      unmockkStatic(FieldValue::class)
    }

    assertEquals(
        setOf(ProfileFields.LISTING_COUNT, ProfileFields.LAST_LISTING_ID),
        countChange.captured.keys,
    )
    assertSame(incrementByOne, countChange.captured[ProfileFields.LISTING_COUNT])
    assertEquals("my-listing", countChange.captured[ProfileFields.LAST_LISTING_ID])
    verifyOrder {
      profileRef.get(Source.SERVER)
      photoRef.putFile(any(), any())
      batch.commit()
    }
  }

  @Test
  fun aRetryOfAListingAlreadySavedIsNotCountedAgain() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    every { documentRef.get(Source.SERVER) } returns serverDocument(true)
    stubProfile(listingCount = Listing.MAX_LISTINGS_PER_USER.toLong())

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertEquals("my-listing", result.getOrThrow())
    verify(exactly = 0) { profileRef.get(any<Source>()) }
    verify(exactly = 0) { batch.update(any<DocumentReference>(), any<Map<String, Any>>()) }
  }

  @Test
  fun anOwnerAtTheLimitIsRefusedBeforeAnyUpload() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    stubProfile(listingCount = Listing.MAX_LISTINGS_PER_USER.toLong())

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertTrue(result.exceptionOrNull() is ListingLimitReachedException)
    assertTrue(photoPaths.isEmpty())
    verify(exactly = 0) { batch.commit() }
  }

  @Test
  fun anOwnerOneBelowTheLimitStillPublishes() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    stubProfile(listingCount = Listing.MAX_LISTINGS_PER_USER - 1L)

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertEquals("my-listing", result.getOrThrow())
  }

  @Test
  fun aProfileThatCannotBeReadFailsBeforeAnyUpload() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    every { profileRef.get(Source.SERVER) } returns Tasks.forException(firestoreError)

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(firestoreError, result.exceptionOrNull())
    assertTrue(photoPaths.isEmpty())
  }

  @Test
  fun aMissingProfileFailsBeforeAnyUpload() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    every { profileRef.get(Source.SERVER) } returns serverDocument(false)

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertTrue(result.exceptionOrNull() is ListingCountUnreadableException)
    assertTrue(photoPaths.isEmpty())
  }

  @Test
  fun aMalformedCountFailsBeforeAnyUpload() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    // Only the console can store a count that is not an integer from 0 up, such as 3.0 or -1.
    for (count in listOf<Any>(3.0, -1L)) {
      every { profileRef.get(Source.SERVER) } returns
          serverDocument(true, mapOf(ProfileFields.LISTING_COUNT to count))

      val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

      assertTrue("$count", result.exceptionOrNull() is ListingCountUnreadableException)
    }
    assertTrue(photoPaths.isEmpty())
  }

  @Test
  fun anOwnerIdThatIsNotAValidDocumentIdIsRefusedWithoutTouchingFirebase() = runTest {
    val repository = createRepository("unused", Tasks.forResult(null))

    for (ownerId in listOf(" ", "a/b")) {
      val result =
          repository.createListing(
              expectedListing("my-listing").copy(ownerId = ownerId),
              addresses,
              photos(),
          )

      assertTrue(ownerId, result.exceptionOrNull() is IllegalArgumentException)
    }
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun aRefusedSaveDeletesItsPhotosAndReturnsTheCause() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(refused, result.exceptionOrNull())
    verify(exactly = 3) { photoRef.delete() }
  }

  @Test
  fun aSaveRefusedOnceTheLimitIsReachedFailsWithLimitReached() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    // Another phone published the 10th listing between the check and the save.
    every { profileRef.get(Source.SERVER) } returnsMany
        listOf(
            serverDocument(true, mapOf(ProfileFields.LISTING_COUNT to 9L)),
            serverDocument(true, mapOf(ProfileFields.LISTING_COUNT to 10L)),
        )

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertTrue(result.exceptionOrNull() is ListingLimitReachedException)
    verify(exactly = 3) { photoRef.delete() }
  }

  @Test
  fun aPhotoThatCannotBeDeletedAfterARefusalDoesNotHideTheCause() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    every { photoRef.delete() } returns Tasks.forException(firestoreError)

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(refused, result.exceptionOrNull())
    verify(exactly = 3) { photoRef.delete() }
  }

  /** The listing at "my-listing" as the server has it, saved by [ownerId]. */
  private fun savedBy(ownerId: String) =
      serverDocument(true, mapOf(ListingFields.OWNER_ID to ownerId))

  @Test
  fun aRefusedSaveAtAnIdSomeoneElseTookFailsAndKeepsTheirPhotos() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    every { documentRef.get(Source.SERVER) } returnsMany
        listOf(serverDocument(false), savedBy("someone-else"))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(refused, result.exceptionOrNull())
    verify(exactly = 0) { photoRef.delete() }
  }

  @Test
  fun aRefusedSaveKeepsThePhotosWhenTheListingCannotBeReadAgain() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    every { documentRef.get(Source.SERVER) } returnsMany
        listOf(serverDocument(false), Tasks.forException(firestoreError))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(refused, result.exceptionOrNull())
    verify(exactly = 0) { photoRef.delete() }
  }

  @Test
  fun aRefusedSaveReturnsTheCauseWhenTheCountCannotBeReadAgain() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    every { profileRef.get(Source.SERVER) } returnsMany
        listOf(serverDocument(true), Tasks.forException(firestoreError))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(refused, result.exceptionOrNull())
  }

  @Test
  fun aListingThatCannotBeReadFailsBeforeAnyUpload() = runTest {
    val repository = createAtMyListing(Tasks.forResult(null))
    every { documentRef.get(Source.SERVER) } returns Tasks.forException(firestoreError)

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(firestoreError, result.exceptionOrNull())
    assertTrue(photoPaths.isEmpty())
  }

  @Test
  fun aRefusedRetryOfASavedListingReturnsTheCauseAndKeepsItsPhotos() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    every { documentRef.get(Source.SERVER) } returns serverDocument(true)
    stubProfile(listingCount = Listing.MAX_LISTINGS_PER_USER.toLong())

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(refused, result.exceptionOrNull())
    verify(exactly = 0) { photoRef.delete() }
  }

  @Test
  fun aRefusedRetryWhoseEarlierSaveWasRefusedDeletesThePhotos() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    // The earlier save still waited on the phone when the retry read the listing, then the server
    // refused it (e.g. the 10th listing came from another phone), and this uncounted retry too.
    every { documentRef.get(Source.SERVER) } returnsMany
        listOf(serverDocument(true), serverDocument(false))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertSame(refused, result.exceptionOrNull())
    verify(exactly = 3) { photoRef.delete() }
    // Read once before the upload and once after the refusal, not a third time to clean up.
    verify(exactly = 2) { documentRef.get(Source.SERVER) }
  }

  @Test
  fun aRefusedRetryWhoseListingCannotBeReadAgainReturnsTheCauseAndKeepsItsPhotos() = runTest {
    val repository = createAtMyListing(Tasks.forException(refused))
    every { documentRef.get(Source.SERVER) } returnsMany
        listOf(serverDocument(true), Tasks.forException(firestoreError))

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    // The listing may still be there: its photos are its own.
    assertSame(refused, result.exceptionOrNull())
    verify(exactly = 0) { photoRef.delete() }
  }

  @Test
  fun aCancelledSaveDeletesNoPhoto() = runTest {
    val repository = createAtMyListing(Tasks.forCanceled())

    val result = repository.createListing(expectedListing("my-listing"), addresses, photos())

    assertTrue(result.exceptionOrNull() is CancellationException)
    verify(exactly = 0) { photoRef.delete() }
  }

  // ---------- getListingsByOwner ----------

  private val ownerQuery = mockk<Query>()

  private fun stubOwnerQuery(vararg documents: DocumentSnapshot) {
    val snapshot =
        mockk<QuerySnapshot> { every { this@mockk.documents } returns documents.toList() }
    every { collection.whereEqualTo(ListingFields.OWNER_ID, "user1") } returns ownerQuery
    every { ownerQuery.get() } returns Tasks.forResult(snapshot)
  }

  @Test
  fun getListingsByOwnerReturnsTheOwnersListingsWhateverTheirStatus() = runTest {
    stubOwnerQuery(
        document("listing1", validData),
        document("draft1", validData + (ListingFields.STATUS to "DRAFT")),
    )

    val result = repository.getListingsByOwner("user1")

    assertEquals(
        listOf(
            expectedListing("listing1"),
            expectedListing("draft1").copy(status = ListingStatus.DRAFT),
        ),
        result.getOrThrow(),
    )
    verify(exactly = 0) { collection.whereEqualTo(ListingFields.STATUS, "PUBLISHED") }
  }

  @Test
  fun getListingsByOwnerSkipsBrokenDocument() = runTest {
    stubOwnerQuery(document("listing1", validData), document("broken", brokenData))

    assertEquals(
        listOf(expectedListing("listing1")),
        repository.getListingsByOwner("user1").getOrThrow(),
    )
  }

  @Test
  fun getListingsByOwnerReturnsFailureOnFirestoreError() = runTest {
    stubOwnerQuery()
    every { ownerQuery.get() } returns Tasks.forException(firestoreError)

    assertSame(firestoreError, repository.getListingsByOwner("user1").exceptionOrNull())
  }

  @Test
  fun getListingsByOwnerFromServerReadsTheServerNotTheCache() = runTest {
    // What the cache would answer: nothing.
    stubOwnerQuery()
    val fromServer =
        mockk<QuerySnapshot> { every { documents } returns listOf(document("listing1", validData)) }
    every { ownerQuery.get(Source.SERVER) } returns Tasks.forResult(fromServer)

    assertEquals(
        listOf(expectedListing("listing1")),
        repository.getListingsByOwner("user1", fromServer = true).getOrThrow(),
    )
  }

  @Test
  fun getListingsByOwnerFromServerFailsEvenWhenTheCacheHasListings() = runTest {
    stubOwnerQuery(document("listing1", validData))
    every { ownerQuery.get(Source.SERVER) } returns Tasks.forException(firestoreError)

    assertSame(
        firestoreError,
        repository.getListingsByOwner("user1", fromServer = true).exceptionOrNull(),
    )
  }

  @Test
  fun getListingsByOwnerReturnsNothingForBlankIdWithoutCallingFirestore() = runTest {
    assertEquals(emptyList<Listing>(), repository.getListingsByOwner(" ").getOrThrow())
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun deleteListingCallsTheCloudFunctionWithTheListingId() = runTest {
    val (repository, callable) = repositoryWithFunctions()
    every { callable.call(mapOf("listingId" to "listing1")) } returns
        Tasks.forResult(mockk<HttpsCallableResult>())

    assertTrue(repository.deleteListing("listing1").isSuccess)
  }

  @Test
  fun deleteListingFailsWithTheServersRefusal() = runTest {
    val (repository, callable) = repositoryWithFunctions()
    val refusal = mockk<FirebaseFunctionsException>()
    every { callable.call(any()) } returns Tasks.forException(refusal)

    assertSame(refusal, repository.deleteListing("listing1").exceptionOrNull())
  }

  @Test
  fun deleteListingFailsForAnInvalidIdWithoutCallingTheServer() = runTest {
    val functions = mockk<FirebaseFunctions>()
    val repository = ListingRepositoryFirestore(db, storageProvider = { mockk() }) { functions }

    assertTrue(repository.deleteListing("a/b").exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { functions.getHttpsCallable(any()) }
  }

  /** A repository whose deleteListing reaches the returned callable. */
  private fun repositoryWithFunctions(): Pair<ListingRepositoryFirestore, HttpsCallableReference> {
    val callable = mockk<HttpsCallableReference>()
    val functions =
        mockk<FirebaseFunctions> { every { getHttpsCallable("deleteListing") } returns callable }
    return ListingRepositoryFirestore(db, storageProvider = { mockk() }) { functions } to callable
  }

  /** The owner's profile as [getListingCount] reads it, server or cache: [profile]. */
  private fun stubCountRead(profile: Task<DocumentSnapshot>) {
    every { db.collection(ProfileFields.COLLECTION) } returns usersCollection
    every { usersCollection.document("user1") } returns profileRef
    every { profileRef.get() } returns profile
  }

  @Test
  fun getListingCountReadsTheProfileWithoutForcingTheServer() = runTest {
    // Offline, the default source answers from the cache, so the form can still say the limit.
    stubCountRead(serverDocument(true, mapOf(ProfileFields.LISTING_COUNT to 7L)))

    assertEquals(7, repository.getListingCount("user1").getOrThrow())
    verify(exactly = 0) { profileRef.get(any<Source>()) }
  }

  @Test
  fun getListingCountIsZeroForAProfileWithoutACount() = runTest {
    stubCountRead(serverDocument(true))

    assertEquals(0, repository.getListingCount("user1").getOrThrow())
  }

  @Test
  fun getListingCountFailsWithoutAProfile() = runTest {
    stubCountRead(serverDocument(false))

    assertTrue(
        repository.getListingCount("user1").exceptionOrNull() is ListingCountUnreadableException
    )
  }

  @Test
  fun getListingCountFailsOnAMalformedCount() = runTest {
    // Only the console could store these; the rules never raise them, so neither is a count.
    for (count in listOf<Any>(3.0, -1L)) {
      stubCountRead(serverDocument(true, mapOf(ProfileFields.LISTING_COUNT to count)))

      assertTrue(
          "count $count",
          repository.getListingCount("user1").exceptionOrNull() is ListingCountUnreadableException,
      )
    }
  }

  @Test
  fun getListingCountFailsWhenTheReadHangs() = runTest {
    // The form shows a spinner until it is read, so a read that never ends must not keep it there.
    stubCountRead(TaskCompletionSource<DocumentSnapshot>().task) // never completes

    assertTrue(repository.getListingCount("user1").exceptionOrNull() is TimeoutException)
  }

  @Test
  fun getListingCountFailsWithTheCauseWhenTheProfileCannotBeRead() = runTest {
    stubCountRead(Tasks.forException(firestoreError))

    assertSame(firestoreError, repository.getListingCount("user1").exceptionOrNull())
  }

  @Test
  fun getListingCountRefusesAnInvalidIdWithoutTouchingFirebase() = runTest {
    assertTrue(repository.getListingCount("a/b").exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { db.collection(any()) }
  }
}
