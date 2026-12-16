// Made with Claude.

package com.swent.polyloop.rules

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.listing.listingToDocument
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.utils.FirebaseEmulator
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks firestore.rules against the Firestore emulator, which enforces them (see firebase.json).
 * Each test signs up new accounts, so data left by earlier runs never gets in the way. Data that
 * belongs to someone else, or that only Cloud Functions may write, is seeded as an admin. Needs
 * `firebase emulators:start`.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreRulesTest {

  private val db
    get() = Firebase.firestore

  private val start = LocalDate.of(2026, 11, 2)
  private val end = LocalDate.of(2026, 11, 4)

  // Today in Zurich, where rental dates are counted.
  private val today = LocalDate.now(ZoneId.of("Europe/Zurich"))

  /** An account the test can sign in as again. */
  private data class Account(val uid: String, val email: String)

  @Before
  fun setUp() {
    FirebaseEmulator.connect()
  }

  @After
  fun tearDown() {
    Firebase.auth.signOut()
  }

  /** Signs up a new verified EPFL account and leaves it signed in. */
  private suspend fun newAccount(): Account {
    val email = "rules-${UUID.randomUUID()}@epfl.ch"
    return Account(FirebaseEmulator.signUpVerified(email, PASSWORD), email)
  }

  private suspend fun signInAs(account: Account) {
    Firebase.auth.signInWithEmailAndPassword(account.email, PASSWORD).await()
  }

  /**
   * Signs up a new account with a profile, written as an admin, holding [listingCount] if given,
   * and leaves it signed in: creating a listing raises the count on the owner's profile.
   */
  private suspend fun newOwner(listingCount: Int? = null): Account =
      newAccount().also {
        FirebaseEmulator.createDocumentAsAdmin(
            "users/${it.uid}",
            mapOf("name" to "Ana") + listOfNotNull(listingCount?.let { n -> "listingCount" to n }),
        )
      }

  private fun profileRef(uid: String) = db.collection("users").document(uid)

  /** The signed-in user's profile change that counts the new listing [listingId], by [step]. */
  private fun countChange(listingId: String, step: Long = 1) =
      mapOf("listingCount" to FieldValue.increment(step), "lastListingId" to listingId)

  /**
   * Creates [document] at [listingId] as the app does: in one batch with the signed-in user's
   * profile change counting it.
   */
  private suspend fun createCounted(listingId: String, document: Map<String, Any>) {
    db.batch()
        .set(listingRef(listingId), document)
        .update(profileRef(Firebase.auth.currentUser!!.uid), countChange(listingId))
        .commit()
        .await()
  }

  /** The listing count stored on [uid]'s profile, as the server has it. */
  private suspend fun listingCountOf(uid: String) =
      profileRef(uid).get(Source.SERVER).await().getLong("listingCount")

  /** A listing as the app creates it: its areas stay empty until geocodeListingAddresses runs. */
  private fun listing(ownerId: String, id: String = "listing-${UUID.randomUUID()}") =
      Listing(
          id = id,
          ownerId = ownerId,
          title = "Camping tent",
          description = "Light 2-person tent.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = List(Listing.MIN_PHOTOS) { "https://example.com/$it.jpg" },
          pricePerDay = 5,
          itemValue = 120,
          availableFrom = LocalDate.of(2026, 11, 1),
          availableTo = LocalDate.of(2026, 11, 30),
          status = ListingStatus.PUBLISHED,
      )

  /** A listing of [ownerId], written as an admin. */
  private fun seedListing(ownerId: String) =
      listing(ownerId).also {
        FirebaseEmulator.createDocumentAsAdmin("listings/${it.id}", listingToDocument(it))
      }

  /**
   * A listing of [ownerId] booked on [ranges] (first and last day), oldest first as Cloud Functions
   * keep them, with its exact addresses, all written as an admin.
   */
  private fun seedBookedListing(ownerId: String, vararg ranges: Pair<LocalDate, LocalDate>) =
      listing(ownerId).also {
        FirebaseEmulator.createDocumentAsAdmin(
            "listings/${it.id}",
            // A window around today, holding every booking of these tests.
            listingToDocument(it) +
                bookedRanges(*ranges) +
                mapOf(
                    "availableFrom" to "${today.minusDays(60)}",
                    "availableTo" to "${today.plusDays(60)}",
                ),
        )
        FirebaseEmulator.createDocumentAsAdmin(
            "listings/${it.id}/private/addresses",
            mapOf("pickup" to "Route 1", "dropOff" to "Avenue 2"),
        )
      }

  /** The `bookedRanges` field holding [ranges] (first and last day). */
  private fun bookedRanges(vararg ranges: Pair<LocalDate, LocalDate>) =
      mapOf(
          "bookedRanges" to
              ranges.map { (first, last) -> mapOf("start" to "$first", "end" to "$last") }
      )

  private fun listingRef(id: String) = db.collection("listings").document(id)

  private fun addressesRef(listingId: String) =
      listingRef(listingId).collection("private").document("addresses")

  /** A request from [borrower] for [listing], as the requestRental Cloud Function writes it. */
  private fun request(listing: Listing, borrower: Account): Map<String, Any> =
      mapOf(
          "listingId" to listing.id,
          "listingTitle" to listing.title,
          "listingPhotoUrl" to listing.photoUrls.firstOrNull().orEmpty(),
          "ownerId" to listing.ownerId,
          "ownerName" to "Ana",
          "borrowerId" to borrower.uid,
          "borrowerName" to "Ben",
          "participants" to listOf(listing.ownerId, borrower.uid),
          "startDate" to start.toString(),
          "endDate" to end.toString(),
          "status" to "REQUESTED",
          "pricePerDay" to listing.pricePerDay,
          "totalPrice" to listing.pricePerDay * 3,
          "pickupArea" to listing.pickupArea,
          "dropOffArea" to listing.dropOffArea,
          "pickupAddress" to "",
          "returnAddress" to "",
          "createdAt" to FieldValue.serverTimestamp(),
          "lastMessage" to "",
          "lastMessageAt" to FieldValue.serverTimestamp(),
      )

  /** A rental between [owner] and [borrower], written as an admin. Returns its reference. */
  private fun seedRental(
      owner: String,
      borrower: String,
      status: String = "REQUESTED",
  ): DocumentReference {
    val id = "rental-${UUID.randomUUID()}"
    FirebaseEmulator.createDocumentAsAdmin(
        "rentals/$id",
        mapOf(
            "listingId" to "listing-x",
            "ownerId" to owner,
            "borrowerId" to borrower,
            "participants" to listOf(owner, borrower),
            "status" to status,
            "startDate" to start.toString(),
            "endDate" to end.toString(),
            "lastMessage" to "",
            "lastMessageAt" to Timestamp(1_000, 0),
        ),
    )
    return db.collection("rentals").document(id)
  }

  private fun message(senderId: String, type: String = "USER") =
      mapOf(
          "senderId" to senderId,
          "text" to "Hi",
          "sentAt" to FieldValue.serverTimestamp(),
          "type" to type,
      )

  /** The download URL of [uid]'s profile photo in this project's bucket, as Storage gives it. */
  private fun ownPhotoUrl(
      uid: String,
      bucket: String = "polyloop-97543.firebasestorage.app",
      host: String = "https://firebasestorage.googleapis.com",
  ) =
      "$host/v0/b/$bucket/o/users%2F$uid%2Fprofile.jpg" +
          "?alt=media&token=0a1b2c3d-4e5f-6789-abcd-ef0123456789"

  /** Runs [block] and fails unless the rules refuse it, naming the request as [what]. */
  private suspend fun assertDenied(what: String = "this request", block: suspend () -> Unit) {
    try {
      block()
      fail("The rules should have refused $what")
    } catch (e: FirebaseFirestoreException) {
      assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, e.code)
    }
  }

  // ---------- accounts ----------

  @Test
  fun unverifiedUserCannotReadAnything() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing = seedListing(owner.uid)
        Firebase.auth
            .createUserWithEmailAndPassword("rules-${UUID.randomUUID()}@epfl.ch", PASSWORD)
            .await()

        assertDenied { listingRef(listing.id).get(Source.SERVER).await() }
        assertDenied { db.collection("users").document(owner.uid).get(Source.SERVER).await() }
      }

  @Test
  fun verifiedNonEpflUserCannotReadListings() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing = seedListing(owner.uid)
        FirebaseEmulator.signUpVerified("rules-${UUID.randomUUID()}@gmail.com", PASSWORD)

        assertDenied { listingRef(listing.id).get(Source.SERVER).await() }
      }

  @Test
  fun verifiedLookAlikeEpflDomainsAreRefusedButEpflChIsAccepted() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing = seedListing(owner.uid)
        val profile = mapOf("name" to "Ben", "photoUrl" to "")

        // The address must end in exactly @epfl.ch: no subdomain, nothing after it.
        for (domain in listOf("epfl.ch.evil.com", "sub.epfl.ch")) {
          val uid = FirebaseEmulator.signUpVerified("rules-${UUID.randomUUID()}@$domain", PASSWORD)
          assertDenied("reading a listing as @$domain") {
            listingRef(listing.id).get(Source.SERVER).await()
          }
          assertDenied("creating a profile as @$domain") {
            db.collection("users").document(uid).set(profile).await()
          }
        }

        val me = newAccount()
        assertEquals(
            listing.title,
            listingRef(listing.id).get(Source.SERVER).await().getString("title"),
        )
        db.collection("users").document(me.uid).set(profile).await()
      }

  // ---------- users ----------

  @Test
  fun userCreatesOnlyTheirOwnProfile() =
      runBlocking<Unit> {
        val other = newAccount()
        val me = newAccount()
        val users = db.collection("users")
        val profile = mapOf("name" to "Ben", "photoUrl" to "")

        assertDenied { users.document(other.uid).set(profile).await() }
        assertDenied { users.document(me.uid).set(profile + ("email" to other.email)).await() }
        assertDenied { users.document(me.uid).set(profile + ("averageRating" to 5.0)).await() }
        users.document(me.uid).set(profile).await()

        // Others may read it.
        signInAs(other)
        assertEquals("Ben", users.document(me.uid).get(Source.SERVER).await().getString("name"))
      }

  @Test
  fun olderAppMayStillSendItsOwnEmailWithANewProfile() =
      runBlocking<Unit> {
        val me = newAccount()
        db.collection("users")
            .document(me.uid)
            .set(mapOf("name" to "Ben", "email" to me.email.uppercase(), "photoUrl" to ""))
            .await()
      }

  @Test
  fun userUpdatesOnlyTheirNameAndPhoto() =
      runBlocking<Unit> {
        val me = newAccount()
        FirebaseEmulator.createDocumentAsAdmin(
            "users/${me.uid}",
            mapOf("name" to "Ben", "email" to me.email, "averageRating" to 4.5, "reviewCount" to 2),
        )
        val profile = db.collection("users").document(me.uid)

        profile.update(mapOf("name" to "Benji", "photoUrl" to ownPhotoUrl(me.uid))).await()
        assertDenied { profile.update("averageRating", 5.0).await() }
        assertDenied { profile.update("reviewCount", 3).await() }
        assertDenied { profile.update("email", "someone@epfl.ch").await() }

        newAccount() // someone else
        assertDenied { profile.update("name", "Hacked").await() }
      }

  @Test
  fun userCreatesProfileWithEmptyOrOwnPhotoUrl() =
      runBlocking<Unit> {
        val me = newAccount()
        val profile = db.collection("users").document(me.uid)

        profile.set(mapOf("name" to "Ben", "email" to me.email, "photoUrl" to "")).await()
        profile
            .set(mapOf("name" to "Ben", "email" to me.email, "photoUrl" to ownPhotoUrl(me.uid)))
            .await()
      }

  @Test
  fun userCannotCreateProfileWithAnotherPhotoUrl() =
      runBlocking<Unit> {
        val other = newAccount()
        val me = newAccount()
        val profile = db.collection("users").document(me.uid)

        listOf(
                ownPhotoUrl(other.uid),
                ownPhotoUrl(me.uid, bucket = "another-project.firebasestorage.app"),
                ownPhotoUrl(me.uid, host = "https://example.com"),
                "https://example.com/ben.jpg",
            )
            .forEach { url ->
              assertDenied {
                profile.set(mapOf("name" to "Ben", "email" to me.email, "photoUrl" to url)).await()
              }
            }
      }

  @Test
  fun photoUrlAcceptsProductionAndOwnEmulatorUrlsOnly() =
      runBlocking<Unit> {
        val other = newAccount()
        val me = newAccount()
        FirebaseEmulator.createDocumentAsAdmin(
            "users/${me.uid}",
            mapOf("name" to "Ben", "email" to me.email),
        )
        val profile = db.collection("users").document(me.uid)
        val emulatorHosts =
            listOf("http://10.0.2.2:9199", "http://localhost:9199", "http://127.0.0.1:9199")

        profile.update("photoUrl", ownPhotoUrl(me.uid)).await()
        emulatorHosts.forEach { host ->
          profile
              .update("photoUrl", ownPhotoUrl(me.uid, bucket = "any-bucket", host = host))
              .await()
        }

        listOf(
                // Another user's photo, on each emulator host.
                *emulatorHosts
                    .map { ownPhotoUrl(other.uid, bucket = "any-bucket", host = it) }
                    .toTypedArray(),
                // A bucket part with a slash is not one bucket.
                ownPhotoUrl(me.uid, bucket = "a/b", host = "http://10.0.2.2:9199"),
                // Another port, other hosts, and the production host with the wrong scheme.
                ownPhotoUrl(me.uid, host = "http://10.0.2.2:9198"),
                ownPhotoUrl(me.uid, host = "https://example.com"),
                ownPhotoUrl(me.uid, host = "http://example.com:9199"),
                ownPhotoUrl(me.uid, host = "http://firebasestorage.googleapis.com"),
            )
            .forEach { url -> assertDenied { profile.update("photoUrl", url).await() } }
      }

  @Test
  fun userCannotUpdateTheirPhotoUrlToAnotherUrl() =
      runBlocking<Unit> {
        val other = newAccount()
        val me = newAccount()
        FirebaseEmulator.createDocumentAsAdmin(
            "users/${me.uid}",
            mapOf("name" to "Ben", "email" to me.email),
        )
        val profile = db.collection("users").document(me.uid)

        listOf(
                ownPhotoUrl(other.uid),
                ownPhotoUrl(me.uid, bucket = "another-project.firebasestorage.app"),
                ownPhotoUrl(me.uid, host = "https://example.com"),
                "https://example.com/ben.jpg",
            )
            .forEach { url -> assertDenied { profile.update("photoUrl", url).await() } }
        profile.update("photoUrl", ownPhotoUrl(me.uid)).await()
        profile.update("photoUrl", "").await()
      }

  @Test
  fun userWithAnOldPhotoUrlCanStillChangeTheirName() =
      runBlocking<Unit> {
        val me = newAccount()
        FirebaseEmulator.createDocumentAsAdmin(
            "users/${me.uid}",
            mapOf(
                "name" to "Ben",
                "email" to me.email,
                "photoUrl" to "https://example.com/old.jpg",
            ),
        )
        val profile = db.collection("users").document(me.uid)

        profile.update("name", "Benji").await()
        assertDenied { profile.update("photoUrl", "https://example.com/new.jpg").await() }
      }

  @Test
  fun profileNameCannotBeBlankOrTooLong() =
      runBlocking<Unit> {
        val me = newAccount()
        val profile = db.collection("users").document(me.uid)
        val invalidNames = listOf("", "   ", "a".repeat(UserProfile.MAX_NAME_LENGTH + 1))

        invalidNames.forEach { name ->
          assertDenied { profile.set(mapOf("name" to name, "photoUrl" to "")).await() }
        }
        profile
            .set(mapOf("name" to "a".repeat(UserProfile.MAX_NAME_LENGTH), "photoUrl" to ""))
            .await()

        invalidNames.forEach { name -> assertDenied { profile.update("name", name).await() } }
        profile.update("name", "Ben").await()
      }

  @Test
  fun nameLongerThanTheLimitStaysReadableButMustBeShortenedToChangeTheProfile() =
      runBlocking<Unit> {
        val me = newAccount()
        val long = "a".repeat(UserProfile.MAX_NAME_LENGTH + 10)
        FirebaseEmulator.createDocumentAsAdmin(
            "users/${me.uid}",
            mapOf("name" to long, "photoUrl" to ""),
        )
        val profile = db.collection("users").document(me.uid)

        newAccount() // someone else
        assertEquals(long, profile.get(Source.SERVER).await().getString("name"))

        signInAs(me)
        assertDenied { profile.update("photoUrl", ownPhotoUrl(me.uid)).await() }
        profile.update(mapOf("name" to "Ben", "photoUrl" to ownPhotoUrl(me.uid))).await()
      }

  @Test
  fun aNameTheAppAcceptsIsNotRefusedBecauseOfItsBytes() =
      runBlocking<Unit> {
        val me = newAccount()
        val profile = db.collection("users").document(me.uid)

        // 50 accented letters: 50 UTF-16 units, 100 bytes in UTF-8.
        profile
            .set(mapOf("name" to "é".repeat(UserProfile.MAX_NAME_LENGTH), "photoUrl" to ""))
            .await()
        // 25 emojis: 50 UTF-16 units, the most cutTo keeps.
        profile.update("name", "😀".repeat(UserProfile.MAX_NAME_LENGTH / 2)).await()
      }

  // ---------- reviews ----------

  /** A review of [revieweeId] by [authorId], written as an admin as submitReview writes it. */
  private fun seedReview(revieweeId: String, authorId: String): DocumentReference {
    val rentalId = "rental-${UUID.randomUUID()}"
    FirebaseEmulator.createDocumentAsAdmin(
        "users/$revieweeId/reviews/$rentalId",
        mapOf(
            "rentalId" to rentalId,
            "authorId" to authorId,
            "authorName" to "Ben",
            "stars" to 4,
            "itemTitle" to "Camping tent",
        ),
    )
    return db.collection("users").document(revieweeId).collection("reviews").document(rentalId)
  }

  @Test
  fun anyVerifiedEpflUserReadsReviews() =
      runBlocking<Unit> {
        val reviewee = newAccount()
        val review = seedReview(reviewee.uid, "author")
        newAccount()

        assertEquals(4L, review.get(Source.SERVER).await().getLong("stars"))
        assertEquals(1, review.parent.get(Source.SERVER).await().size())
      }

  @Test
  fun unverifiedNonEpflAndSignedOutUsersCannotReadReviews() =
      runBlocking<Unit> {
        val reviewee = newAccount()
        val review = seedReview(reviewee.uid, "author")

        Firebase.auth
            .createUserWithEmailAndPassword("rules-${UUID.randomUUID()}@epfl.ch", PASSWORD)
            .await()
        assertDenied { review.get(Source.SERVER).await() }
        assertDenied { review.parent.get(Source.SERVER).await() }

        FirebaseEmulator.signUpVerified("rules-${UUID.randomUUID()}@gmail.com", PASSWORD)
        assertDenied { review.get(Source.SERVER).await() }
        assertDenied { review.parent.get(Source.SERVER).await() }

        Firebase.auth.signOut()
        assertDenied { review.get(Source.SERVER).await() }
        assertDenied { review.parent.get(Source.SERVER).await() }
      }

  @Test
  fun noClientWritesAReviewTheRevieweeAndTheAuthorIncluded() =
      runBlocking<Unit> {
        val author = newAccount()
        val reviewee = newAccount()
        val review = seedReview(reviewee.uid, author.uid)
        val newReview = review.parent.document("rental-${UUID.randomUUID()}")
        val fields =
            mapOf(
                "rentalId" to newReview.id,
                "authorId" to author.uid,
                "authorName" to "Ben",
                "stars" to 5,
                "itemTitle" to "Camping tent",
                "createdAt" to FieldValue.serverTimestamp(),
            )

        for (account in listOf(author, reviewee)) {
          signInAs(account)
          assertDenied { newReview.set(fields).await() }
          assertDenied { review.update("stars", 1).await() }
          assertDenied { review.delete().await() }
        }
      }

  // ---------- listings ----------

  @Test
  fun ownerCreatesAListingWithItsAddressesInOneBatch() =
      runBlocking<Unit> {
        val owner = newOwner()
        val listing = listing(owner.uid)

        db.batch()
            .set(listingRef(listing.id), listingToDocument(listing))
            .set(addressesRef(listing.id), mapOf("pickup" to "Route 1", "dropOff" to "Avenue 2"))
            .update(profileRef(owner.uid), countChange(listing.id))
            .commit()
            .await()

        assertEquals(
            "Route 1",
            addressesRef(listing.id).get(Source.SERVER).await().getString("pickup"),
        )
        assertEquals(1L, listingCountOf(owner.uid))
      }

  @Test
  fun deletedListingWhoseAddressesAreLeftCannotBeCreatedAgain() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing = listing(owner.uid)
        // The listing was deleted without its addresses: only they are left.
        FirebaseEmulator.createDocumentAsAdmin(
            "listings/${listing.id}/private/addresses",
            mapOf("pickup" to "Route 1", "dropOff" to "Avenue 2"),
        )
        val other = newOwner()

        val claimed = listing.copy(ownerId = other.uid)
        assertDenied { createCounted(listing.id, listingToDocument(claimed)) }
        assertDenied { addressesRef(listing.id).get(Source.SERVER).await() }
      }

  @Test
  fun listingCannotBeCreatedForSomeoneElse() =
      runBlocking<Unit> {
        val other = newAccount()
        newOwner()
        val listing = listing(other.uid)

        assertDenied { createCounted(listing.id, listingToDocument(listing)) }
      }

  @Test
  fun listingThatTheAppCouldNotPublishIsRefused() =
      runBlocking<Unit> {
        val owner = newOwner()
        val valid = listing(owner.uid)
        val invalid =
            listOf(
                valid.copy(title = " "),
                valid.copy(description = ""),
                valid.copy(photoUrls = valid.photoUrls.take(Listing.MIN_PHOTOS - 1)),
                valid.copy(photoUrls = List(Listing.MAX_PHOTOS + 1) { "https://example.com/$it" }),
                valid.copy(pricePerDay = 0),
                valid.copy(itemValue = Listing.MAX_AMOUNT + 1),
                valid.copy(availableTo = valid.availableFrom),
            )

        invalid.forEach { listing ->
          assertDenied { createCounted(listing.id, listingToDocument(listing)) }
        }
        val document = listingToDocument(valid)
        assertDenied { createCounted(valid.id, document + ("category" to "WEAPONS")) }
        assertDenied { createCounted(valid.id, document + ("status" to "SOLD")) }
        assertDenied { createCounted(valid.id, document + ("unknownField" to 1)) }
        // Photo URLs that are not strings, first and last of 10.
        listOf(listOf<Any>(1, "b", "c"), List<Any>(9) { "url$it" } + 10).forEach { photoUrls ->
          assertDenied { createCounted(valid.id, document + ("photoUrls" to photoUrls)) }
        }
        assertDenied {
          createCounted(
              valid.id,
              document + ("bookedRanges" to listOf(mapOf("start" to "a", "end" to "b"))),
          )
        }
        // The most photos, all strings, is accepted.
        createCounted(valid.id, document + ("photoUrls" to List(Listing.MAX_PHOTOS) { "url$it" }))
      }

  @Test
  fun listingTextsAreCappedOnCreateAndEdit() =
      runBlocking<Unit> {
        val owner = newOwner()
        val atTheCaps =
            listing(owner.uid)
                .copy(
                    title = "t".repeat(Listing.MAX_TITLE_LENGTH),
                    description = "d".repeat(Listing.MAX_DESCRIPTION_LENGTH),
                )

        listOf(
                atTheCaps.copy(title = "t".repeat(Listing.MAX_TITLE_LENGTH + 1)),
                atTheCaps.copy(description = "d".repeat(Listing.MAX_DESCRIPTION_LENGTH + 1)),
            )
            .forEach { listing ->
              assertDenied { createCounted(listing.id, listingToDocument(listing)) }
            }
        val ref = listingRef(atTheCaps.id)
        createCounted(atTheCaps.id, listingToDocument(atTheCaps))
        assertDenied { ref.update("title", "t".repeat(Listing.MAX_TITLE_LENGTH + 1)).await() }
        assertDenied {
          ref.update("description", "d".repeat(Listing.MAX_DESCRIPTION_LENGTH + 1)).await()
        }
      }

  @Test
  fun priceAboveTheItemValueIsRefusedOnCreateAndEdit() =
      runBlocking<Unit> {
        val owner = newOwner()
        val atTheValue = listing(owner.uid).copy(pricePerDay = 120, itemValue = 120)
        val above = listing(owner.uid).copy(pricePerDay = 121, itemValue = 120)

        assertDenied { createCounted(above.id, listingToDocument(above)) }
        val ref = listingRef(atTheValue.id)
        createCounted(atTheValue.id, listingToDocument(atTheValue))
        assertDenied { ref.update("pricePerDay", 121).await() }
        assertDenied { ref.update("itemValue", 119).await() }
        ref.update("pricePerDay", 119).await()
      }

  @Test
  fun listingStoredWithAPriceAboveItsValueMustFixItBeforeAnyOtherEdit() =
      runBlocking<Unit> {
        val owner = newAccount()
        val stored = listing(owner.uid).copy(pricePerDay = 50, itemValue = 30)
        FirebaseEmulator.createDocumentAsAdmin("listings/${stored.id}", listingToDocument(stored))
        val ref = listingRef(stored.id)

        assertEquals(50L, ref.get(Source.SERVER).await().get("pricePerDay"))
        assertDenied { ref.update("title", "Bigger tent").await() }
        ref.update("pricePerDay", 30).await()
        ref.update("title", "Bigger tent").await()
      }

  @Test
  fun ownerEditsTheirListingButNotItsOwnerOrBookings() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing = seedListing(owner.uid)
        val ref = listingRef(listing.id)

        ref.update("title", "Bigger tent").await()
        assertDenied { ref.update("bookedRanges", emptyList<Any>()).await() }
        assertDenied { ref.update("ownerId", "someone-else").await() }
        assertDenied { ref.update("pricePerDay", -1).await() }
      }

  @Test
  fun onlyCloudFunctionsWriteTheAreasAndPoints() =
      runBlocking<Unit> {
        val owner = newOwner()
        val listing = listing(owner.uid)
        val document = listingToDocument(listing)
        val ecublens = GeoPoint(46.52, 6.57)

        // A new listing has empty areas and no points.
        listOf(
                "pickupArea" to "Ecublens",
                "dropOffArea" to "Renens",
                "pickupPoint" to ecublens,
                "dropOffPoint" to ecublens,
            )
            .forEach { field ->
              assertDenied { createCounted("listing-${UUID.randomUUID()}", document + field) }
            }

        // Once geocoded, the owner still edits the listing, but not its areas or points.
        FirebaseEmulator.createDocumentAsAdmin(
            "listings/${listing.id}",
            document +
                mapOf(
                    "pickupArea" to "Ecublens",
                    "pickupPoint" to ecublens,
                    "dropOffArea" to "Renens",
                    "dropOffPoint" to GeoPoint(46.54, 6.59),
                ),
        )
        val ref = listingRef(listing.id)
        ref.update("title", "Bigger tent").await()
        assertDenied { ref.update("pickupArea", "Lausanne").await() }
        assertDenied { ref.update("dropOffPoint", GeoPoint(46.2, 6.1)).await() }
        assertDenied { ref.update("pickupPoint", FieldValue.delete()).await() }
      }

  @Test
  fun onlyTheOwnerEditsAListingAndReadsItsAddressesAndNoClientDeletesThem() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing = seedListing(owner.uid)
        FirebaseEmulator.createDocumentAsAdmin(
            "listings/${listing.id}/private/addresses",
            mapOf("pickup" to "Route 1", "dropOff" to "Avenue 2"),
        )
        newAccount()

        // Anyone verified reads the public listing.
        assertEquals("Camping tent", listingRef(listing.id).get(Source.SERVER).await().get("title"))
        assertDenied { addressesRef(listing.id).get(Source.SERVER).await() }
        assertDenied { addressesRef(listing.id).update("pickup", "Elsewhere").await() }
        assertDenied { listingRef(listing.id).update("title", "Mine now").await() }
        assertDenied { listingRef(listing.id).delete().await() }

        // Only deleteListing deletes them, the owner's included.
        signInAs(owner)
        assertDenied { addressesRef(listing.id).delete().await() }
        assertDenied { listingRef(listing.id).delete().await() }
      }

  @Test
  fun ownerEditsABookedListingButCannotEndItsWindowBeforeTheLastBooking() =
      runBlocking<Unit> {
        val owner = newAccount()
        val over = today.minusDays(30) to today.minusDays(28)

        listOf(today.minusDays(2) to today, today.plusDays(5) to today.plusDays(7)).forEach {
          val listing = seedBookedListing(owner.uid, over, it)
          val ref = listingRef(listing.id)

          ref.update("title", "Bigger tent").await()
          addressesRef(listing.id).update("pickup", "Elsewhere").await()
          ref.update("availableTo", "${it.second}").await()
          assertDenied { ref.update("availableTo", "${it.second.minusDays(1)}").await() }
        }
      }

  @Test
  fun aLateRentalsExtendedRangeKeepsTheWindowOpenUpToToday() =
      runBlocking<Unit> {
        val owner = newAccount()
        // Extended to today, it runs past the next booking, itself over, and is stored after it.
        val next = today.minusDays(2) to today.minusDays(2)
        val extended = today.minusDays(6) to today
        val ref = listingRef(seedBookedListing(owner.uid, next, extended).id)

        assertDenied { ref.update("availableTo", "${today.minusDays(1)}").await() }
        ref.update("availableTo", "$today").await()
      }

  @Test
  fun ownerEditsAListingWhoseBookingsAreOver() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing =
            seedBookedListing(
                owner.uid,
                today.minusDays(30) to today.minusDays(28),
                today.minusDays(4) to today.minusDays(2),
            )

        listingRef(listing.id).update("title", "Bigger tent").await()
        addressesRef(listing.id).update("pickup", "Elsewhere").await()
        addressesRef(listing.id).set(mapOf("pickup" to "A", "dropOff" to "B")).await()
      }

  // ---------- listing count ----------

  @Test
  fun aListingIsCreatedOnlyWithItsOwnersCountRaisedByOne() =
      runBlocking<Unit> {
        val owner = newOwner() // no count yet: it reads as 0
        val listing = listing(owner.uid)
        val document = listingToDocument(listing)

        assertDenied("a listing without its count") { listingRef(listing.id).set(document).await() }
        assertDenied("a count raised by 2") {
          db.batch()
              .set(listingRef(listing.id), document)
              .update(profileRef(owner.uid), countChange(listing.id, step = 2))
              .commit()
              .await()
        }
        assertDenied("a count naming another listing") {
          db.batch()
              .set(listingRef(listing.id), document)
              .update(profileRef(owner.uid), countChange("listing-${UUID.randomUUID()}"))
              .commit()
              .await()
        }
        val second = listing(owner.uid)
        assertDenied("two listings counted once") {
          db.batch()
              .set(listingRef(listing.id), document)
              .set(listingRef(second.id), listingToDocument(second))
              .update(profileRef(owner.uid), countChange(listing.id))
              .commit()
              .await()
        }
        createCounted(listing.id, document)

        assertEquals(1L, listingCountOf(owner.uid))
        assertEquals(listing.id, profileRef(owner.uid).get(Source.SERVER).await()["lastListingId"])
      }

  @Test
  fun aListingCannotBeCreatedWithoutAProfile() =
      runBlocking<Unit> {
        val owner = newAccount() // no profile
        val listing = listing(owner.uid)
        val document = listingToDocument(listing)

        // Merged, as an update of a missing profile could fail before the rules are checked.
        assertDenied("a listing counted on a missing profile") {
          db.batch()
              .set(listingRef(listing.id), document)
              .set(profileRef(owner.uid), countChange(listing.id), SetOptions.merge())
              .commit()
              .await()
        }
        assertDenied("a listing with the profile created in its batch") {
          db.batch()
              .set(profileRef(owner.uid), mapOf("name" to "Ana"))
              .set(listingRef(listing.id), document)
              .commit()
              .await()
        }
      }

  @Test
  fun theTenthListingIsAcceptedAndTheEleventhRefused() =
      runBlocking<Unit> {
        val owner = newOwner(listingCount = Listing.MAX_LISTINGS_PER_USER - 1)
        val tenth = listing(owner.uid)
        val eleventh = listing(owner.uid)

        createCounted(tenth.id, listingToDocument(tenth))
        assertDenied("the 11th listing") { createCounted(eleventh.id, listingToDocument(eleventh)) }

        assertEquals(Listing.MAX_LISTINGS_PER_USER.toLong(), listingCountOf(owner.uid))
      }

  @Test
  fun aNegativeCountCannotBeRaised() =
      runBlocking<Unit> {
        val owner = newOwner(listingCount = -1)
        val listing = listing(owner.uid)

        assertDenied("raising a count of -1") {
          createCounted(listing.id, listingToDocument(listing))
        }

        assertEquals(-1L, listingCountOf(owner.uid))
      }

  @Test
  fun theCountChangesOnlyWithANewListingOfItsOwner() =
      runBlocking<Unit> {
        val other = newOwner()
        val othersNew = listing(other.uid)
        val me = newOwner(listingCount = 3)
        val mine = seedListing(me.uid)
        val profile = profileRef(me.uid)

        assertDenied("raising it with no listing") {
          profile.update(countChange("listing-${UUID.randomUUID()}")).await()
        }
        assertDenied("raising it for a listing that exists") {
          profile.update(countChange(mine.id)).await()
        }
        assertDenied("lowering it") { profile.update("listingCount", 2).await() }
        assertDenied("resetting it") { profile.update("listingCount", FieldValue.delete()).await() }
        // The two cases below are also refused by other rules (only the owner creates a listing,
        // only the user changes their profile); they document the intent of the ownerId check,
        // kept as defence in depth.
        assertDenied("raising it for someone else's new listing") {
          db.batch()
              .set(listingRef(othersNew.id), listingToDocument(othersNew))
              .update(profile, countChange(othersNew.id))
              .commit()
              .await()
        }
        assertDenied("raising someone else's count") {
          db.batch()
              .set(listingRef(othersNew.id), listingToDocument(othersNew))
              .update(profileRef(other.uid), countChange(othersNew.id))
              .commit()
              .await()
        }
        // The name and photo are still edited as before.
        profile.update("name", "Benji").await()

        assertEquals(3L, listingCountOf(me.uid))
      }

  // ---------- rentals ----------

  @Test
  fun noClientCreatesARentalOnlyRequestRentalDoes() =
      runBlocking<Unit> {
        val owner = newAccount()
        val listing = seedListing(owner.uid)
        val borrower = newAccount()
        val rentals = db.collection("rentals")

        // Even a request matching its listing exactly, as the Cloud Function writes it.
        assertDenied { rentals.document().set(request(listing, borrower)).await() }
        signInAs(owner)
        assertDenied { rentals.document().set(request(listing, borrower)).await() }
      }

  @Test
  fun bothParticipantsReadARequestButAStrangerCannot() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid)

        assertEquals("REQUESTED", rental.get(Source.SERVER).await().getString("status"))
        signInAs(owner)
        assertEquals(borrower.uid, rental.get(Source.SERVER).await().getString("borrowerId"))
        newAccount() // a stranger
        assertDenied { rental.get(Source.SERVER).await() }
      }

  @Test
  fun participantsUpdateOnlyTheChatPreview() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid)

        rental
            .update(mapOf("lastMessage" to "Hi", "lastMessageAt" to FieldValue.serverTimestamp()))
            .await()
        assertDenied { rental.update("status", "ACCEPTED").await() }
        // Only the missed-pickup job marks a rental whose price went to the lender.
        assertDenied { rental.update("missedPickup", true).await() }
        assertDenied { rental.update("lastMessageAt", Timestamp(5_000, 0)).await() }
        assertDenied { rental.delete().await() }
        // An empty preview would read as "no message yet" and hide the other person's red dot.
        assertDenied {
          rental
              .update(mapOf("lastMessage" to "", "lastMessageAt" to FieldValue.serverTimestamp()))
              .await()
        }
        // An update that changes nothing is refused too.
        assertDenied { rental.update("lastMessage", "Hi").await() }
        // Longer than a message can be.
        assertDenied {
          rental
              .update(
                  mapOf(
                      "lastMessage" to "a".repeat(1001),
                      "lastMessageAt" to FieldValue.serverTimestamp(),
                  )
              )
              .await()
        }

        newAccount() // a stranger
        assertDenied {
          rental
              .update(
                  mapOf("lastMessage" to "Spam", "lastMessageAt" to FieldValue.serverTimestamp())
              )
              .await()
        }
      }

  @Test
  fun participantsSaveOnlyTheirOwnReadTimeAsTheServerTime() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid) // no lastReadAt yet

        rental.update("lastReadAt.${borrower.uid}", FieldValue.serverTimestamp()).await()
        rental.update("lastReadAt.${borrower.uid}", FieldValue.serverTimestamp()).await() // again
        assertDenied {
          rental.update("lastReadAt.${owner.uid}", FieldValue.serverTimestamp()).await()
        }
        assertDenied { rental.update("lastReadAt.${borrower.uid}", Timestamp(5_000, 0)).await() }
        assertDenied { rental.update("lastReadAt.${borrower.uid}", FieldValue.delete()).await() }
        assertDenied { rental.update("lastReadAt", "yesterday").await() }
        assertDenied {
          rental
              .update(
                  mapOf(
                      "lastReadAt.${borrower.uid}" to FieldValue.serverTimestamp(),
                      "status" to "ACCEPTED",
                  )
              )
              .await()
        }

        // Sending a message also saves the sender's read time, in the same update.
        signInAs(owner)
        rental
            .update(
                mapOf(
                    "lastMessage" to "Hi",
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "lastReadAt.${owner.uid}" to FieldValue.serverTimestamp(),
                )
            )
            .await()

        val stranger = newAccount()
        assertDenied {
          rental.update("lastReadAt.${stranger.uid}", FieldValue.serverTimestamp()).await()
        }
      }

  // ---------- messages ----------

  @Test
  fun onlyParticipantsSendAndReadMessagesAsThemselves() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid)
        val messages = rental.collection("messages")

        messages.document().set(message(borrower.uid)).await()
        assertDenied { messages.document().set(message(owner.uid)).await() } // not the sender
        assertDenied { messages.document().set(message(borrower.uid, type = "SYSTEM")).await() }
        assertDenied { messages.document().set(message(borrower.uid) + ("text" to "")).await() }
        messages.document().set(message(borrower.uid) + ("text" to "a".repeat(1000))).await()
        assertDenied {
          messages.document().set(message(borrower.uid) + ("text" to "a".repeat(1001))).await()
        }

        signInAs(owner)
        // The first message and the one of 1,000 characters.
        assertEquals(2, messages.get(Source.SERVER).await().size())

        val stranger = newAccount()
        assertDenied { messages.get(Source.SERVER).await() }
        assertDenied { messages.document().set(message(stranger.uid)).await() }
      }

  @Test
  fun onlyCloudFunctionsWriteTheOfferTheDepositAndTheAddresses() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid)
        val offer = mapOf("amount" to 1, "authorId" to borrower.uid, "isCounter" to true)

        for (account in listOf(borrower, owner)) {
          signInAs(account)
          assertDenied { rental.update("offer", offer).await() }
          assertDenied { rental.update("deposit", 1).await() }
          assertDenied { rental.update("pickupAddress", "Route Cantonale 1").await() }
          assertDenied { rental.update("returnAddress", "Route Cantonale 1").await() }
        }
      }

  @Test
  fun noClientReadsOrWritesTheAddressesOfAnOffer() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid)
        val addresses = rental.collection("private").document("addresses")
        FirebaseEmulator.createDocumentAsAdmin(addresses.path, mapOf("pickup" to "Secret 1"))
        val stolen = mapOf("pickup" to "Elsewhere 2")

        for (account in listOf(borrower, owner)) {
          signInAs(account)
          assertDenied { addresses.get(Source.SERVER).await() }
          assertDenied { addresses.set(stolen).await() }
          assertDenied { addresses.delete().await() }
        }
      }

  // ---------- handover photos ----------

  /** The id of a condition photo: the slot [n] of [uid] in [phase]. */
  private fun slot(uid: String, n: Int, phase: String = "PICKUP") = "${uid}_${phase}_$n"

  private fun photo(takenBy: String, phase: String = "PICKUP") =
      mapOf(
          "takenBy" to takenBy,
          "phase" to phase,
          "takenAt" to FieldValue.serverTimestamp(),
          "url" to "https://example.com/p.jpg",
      )

  @Test
  fun participantsAddOnlyTheirOwnPickupPhotosAndNeverChangeThem() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val photos = seedRental(owner.uid, borrower.uid, status = "ACCEPTED").collection("photos")

        val mine = photos.document(slot(borrower.uid, 0))
        mine.set(photo(borrower.uid)).await()
        // Someone else's.
        assertDenied { photos.document(slot(owner.uid, 0)).set(photo(owner.uid)).await() }
        assertDenied {
          photos
              .document(slot(borrower.uid, 1))
              .set(photo(borrower.uid) + ("takenAt" to Timestamp(5_000, 0)))
              .await()
        }
        assertDenied {
          photos.document(slot(borrower.uid, 1)).set(photo(borrower.uid) + ("url" to 5)).await()
        }
        assertDenied {
          photos.document(slot(borrower.uid, 1)).set(photo(borrower.uid) + ("extra" to 1)).await()
        }
        assertDenied { mine.update("url", "https://example.com/other.jpg").await() }
        assertDenied { mine.delete().await() }

        signInAs(owner)
        photos.document(slot(owner.uid, 0)).set(photo(owner.uid)).await()
        assertEquals(2, photos.get(Source.SERVER).await().size())

        val stranger = newAccount()
        assertDenied { photos.get(Source.SERVER).await() }
        assertDenied { photos.document(slot(stranger.uid, 0)).set(photo(stranger.uid)).await() }
      }

  @Test
  fun aPersonAddsAtMost20PickupPhotosOneInEachSlot() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val photos = seedRental(owner.uid, borrower.uid, status = "ACCEPTED").collection("photos")

        repeat(20) { photos.document(slot(borrower.uid, it)).set(photo(borrower.uid)).await() }

        // The 21st has no slot.
        assertDenied { photos.document(slot(borrower.uid, 20)).set(photo(borrower.uid)).await() }
        assertEquals(20, photos.get(Source.SERVER).await().size())
        // A slot is written once: a photo is never replaced.
        assertDenied { photos.document(slot(borrower.uid, 19)).set(photo(borrower.uid)).await() }
      }

  @Test
  fun pickupPhotoIdsMustBeTheUsersOwnSlot() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val photos = seedRental(owner.uid, borrower.uid, status = "ACCEPTED").collection("photos")

        listOf(
                "random-${UUID.randomUUID()}",
                slot(owner.uid, 0), // another user's uid, even though the other participant
                slot(borrower.uid, 0, phase = "RETURN"), // not the photo's phase
                slot(borrower.uid, 10) + "0", // 10 is a slot, 100 is not
                "${borrower.uid}_PICKUP_01",
                "${borrower.uid}_PICKUP_-1",
                "${borrower.uid}_PICKUP_",
                "x${slot(borrower.uid, 0)}",
            )
            .forEach { id -> assertDenied { photos.document(id).set(photo(borrower.uid)).await() } }
        // A RETURN photo in a PICKUP slot, and the other way round.
        assertDenied {
          photos.document(slot(borrower.uid, 0)).set(photo(borrower.uid, "RETURN")).await()
        }
        photos.document(slot(borrower.uid, 0)).set(photo(borrower.uid)).await()
        photos.document(slot(borrower.uid, 10)).set(photo(borrower.uid)).await()
      }

  @Test
  fun pickupPhotosAreAddedOnlyWhileTheRentalIsAccepted() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val accepted = seedRental(owner.uid, borrower.uid, status = "ACCEPTED").collection("photos")
        val active = seedRental(owner.uid, borrower.uid, status = "ACTIVE").collection("photos")
        val requested = seedRental(owner.uid, borrower.uid).collection("photos")

        assertDenied {
          accepted
              .document(slot(borrower.uid, 0, phase = "RETURN"))
              .set(photo(borrower.uid, phase = "RETURN"))
              .await()
        }
        // Pickup is over.
        assertDenied { active.document(slot(borrower.uid, 0)).set(photo(borrower.uid)).await() }
        assertDenied { requested.document(slot(borrower.uid, 0)).set(photo(borrower.uid)).await() }
      }

  @Test
  fun aPhotoTakenOfflineKeepsItsTimeAndMayArriveAfterItsScan() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        // Minutes apart, so a small gap between the phone's and the emulator's clocks never
        // matters.
        fun minutesAgo(minutes: Long) = Timestamp(Timestamp.now().seconds - minutes * 60, 0)
        fun takenAt(time: Timestamp, phase: String = "PICKUP") =
            photo(borrower.uid, phase = phase) + ("takenAt" to time)
        val accepted = seedRental(owner.uid, borrower.uid, status = "ACCEPTED").collection("photos")
        val pickedUp = seedRental(owner.uid, borrower.uid, status = "ACTIVE")
        FirebaseEmulator.updateDocumentAsAdmin(pickedUp.path, mapOf("pickedUpAt" to minutesAgo(10)))
        val afterScan = pickedUp.collection("photos")
        val returned = seedRental(owner.uid, borrower.uid, status = "RETURNED")
        FirebaseEmulator.updateDocumentAsAdmin(returned.path, mapOf("returnedAt" to minutesAgo(10)))
        val afterReturn = returned.collection("photos")
        val returnSlot = { n: Int -> slot(borrower.uid, n, phase = "RETURN") }

        // Taken offline an hour ago, sent now: it keeps its time.
        accepted.document(slot(borrower.uid, 0)).set(takenAt(minutesAgo(60))).await()
        // Dated in the future, or taken more than a day ago.
        assertDenied {
          accepted.document(slot(borrower.uid, 1)).set(takenAt(minutesAgo(-60))).await()
        }
        assertDenied {
          accepted.document(slot(borrower.uid, 1)).set(takenAt(minutesAgo(25 * 60))).await()
        }
        // Taken before the scan, sent after it; one taken after the scan is refused.
        afterScan.document(slot(borrower.uid, 0)).set(takenAt(minutesAgo(11))).await()
        assertDenied {
          afterScan.document(slot(borrower.uid, 1)).set(takenAt(minutesAgo(9))).await()
        }
        // The same at return, with the return scan's time.
        afterReturn.document(returnSlot(0)).set(takenAt(minutesAgo(11), "RETURN")).await()
        assertDenied {
          afterReturn.document(returnSlot(1)).set(takenAt(minutesAgo(9), "RETURN")).await()
        }
      }

  @Test
  fun returnPhotosAreAddedOnlyWhileTheRentalIsActiveOrOverdue() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val active = seedRental(owner.uid, borrower.uid, status = "ACTIVE").collection("photos")
        val overdue = seedRental(owner.uid, borrower.uid, status = "OVERDUE").collection("photos")
        val returned = seedRental(owner.uid, borrower.uid, status = "RETURNED").collection("photos")

        val returnPhoto = photo(borrower.uid, phase = "RETURN")
        val returnSlot = slot(borrower.uid, 0, phase = "RETURN")

        active.document(returnSlot).set(returnPhoto).await()
        overdue.document(returnSlot).set(returnPhoto).await() // a late item
        assertDenied { returned.document(returnSlot).set(returnPhoto).await() }
        // The slot is of the photo's own phase, and the phase is a known one.
        assertDenied { active.document(slot(borrower.uid, 1)).set(returnPhoto).await() }
        assertDenied {
          active
              .document(slot(borrower.uid, 1, phase = "OTHER"))
              .set(photo(borrower.uid, phase = "OTHER"))
              .await()
        }
      }

  // ---------- handover codes ----------

  /** The code of [phase] for [rental], written as an admin (only Cloud Functions write it). */
  private fun seedCode(rental: DocumentReference, phase: String): DocumentReference {
    val code = rental.collection("handoverCodes").document(phase)
    FirebaseEmulator.createDocumentAsAdmin(code.path, mapOf("code" to "secret-$phase"))
    return code
  }

  @Test
  fun onlyTheLenderReadsThePickupCode() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val code = seedCode(seedRental(owner.uid, borrower.uid, status = "ACCEPTED"), "PICKUP")

        // borrower is signed in: they get only the fingerprint, never the code
        assertDenied { code.get(Source.SERVER).await() }
        newAccount()
        assertDenied { code.get(Source.SERVER).await() } // a stranger

        signInAs(owner)
        assertEquals("secret-PICKUP", code.get(Source.SERVER).await().getString("code"))
      }

  @Test
  fun onlyTheBorrowerReadsTheReturnCode() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val code = seedCode(seedRental(owner.uid, borrower.uid, status = "ACTIVE"), "RETURN")

        assertEquals("secret-RETURN", code.get(Source.SERVER).await().getString("code"))

        signInAs(owner)
        assertDenied { code.get(Source.SERVER).await() }
      }

  @Test
  fun aCodeNotMadeYetReadsAsMissingForTheLender() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid, status = "ACCEPTED")

        signInAs(owner)
        assertFalse(
            rental
                .collection("handoverCodes")
                .document("PICKUP")
                .get(Source.SERVER)
                .await()
                .exists()
        )
        // Any other phase is nobody's.
        assertDenied {
          rental.collection("handoverCodes").document("OTHER").get(Source.SERVER).await()
        }
      }

  @Test
  fun noClientWritesACodeOrItsFingerprint() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val rental = seedRental(owner.uid, borrower.uid, status = "ACCEPTED")
        val pickup = seedCode(rental, "PICKUP")
        val returnCode = rental.collection("handoverCodes").document("RETURN")

        for (account in listOf(borrower, owner)) {
          signInAs(account)
          assertDenied { pickup.set(mapOf("code" to "mine")).await() }
          assertDenied { pickup.update("code", "mine").await() }
          assertDenied { pickup.delete().await() }
          assertDenied { returnCode.set(mapOf("code" to "mine")).await() }
          assertDenied { rental.update("pickupCodeHash", "0".repeat(64)).await() }
          assertDenied { rental.update("returnCodeHash", "0".repeat(64)).await() }
        }
      }

  // ---------- wallets ----------

  /**
   * A wallet and one transaction of [uid], written as an admin (only Cloud Functions write them).
   */
  private fun seedWallet(uid: String): Pair<DocumentReference, DocumentReference> {
    FirebaseEmulator.createDocumentAsAdmin("wallets/$uid", mapOf("available" to 50))
    FirebaseEmulator.createDocumentAsAdmin(
        "wallets/$uid/transactions/t1",
        mapOf(
            "type" to "RECHARGE",
            "amount" to 50,
            "itemTitle" to "",
            "date" to Timestamp(1_000, 0),
        ),
    )
    val wallet = db.collection("wallets").document(uid)
    return wallet to wallet.collection("transactions").document("t1")
  }

  @Test
  fun userReadsTheirOwnWalletAndTransactions() =
      runBlocking<Unit> {
        val me = newAccount()
        val (wallet, transaction) = seedWallet(me.uid)

        assertEquals(50L, wallet.get(Source.SERVER).await().getLong("available"))
        assertEquals(50L, transaction.get(Source.SERVER).await().getLong("amount"))
        assertEquals(1, wallet.collection("transactions").get(Source.SERVER).await().size())
      }

  @Test
  fun userCannotReadSomeoneElsesWalletOrTransactions() =
      runBlocking<Unit> {
        val owner = newAccount()
        val (wallet, transaction) = seedWallet(owner.uid)
        newAccount() // someone else

        assertDenied { wallet.get(Source.SERVER).await() }
        assertDenied { transaction.get(Source.SERVER).await() }
        assertDenied { wallet.collection("transactions").get(Source.SERVER).await() }
      }

  @Test
  fun unverifiedNonEpflAndSignedOutUsersCannotReadAWallet() =
      runBlocking<Unit> {
        val owner = newAccount()
        val (wallet, transaction) = seedWallet(owner.uid)

        // Accounts that must be refused: an unverified EPFL account, a verified non-EPFL one, and
        // nobody.
        Firebase.auth
            .createUserWithEmailAndPassword("rules-${UUID.randomUUID()}@epfl.ch", PASSWORD)
            .await()
        assertDenied { wallet.get(Source.SERVER).await() }
        assertDenied { transaction.get(Source.SERVER).await() }

        FirebaseEmulator.signUpVerified("rules-${UUID.randomUUID()}@gmail.com", PASSWORD)
        assertDenied { wallet.get(Source.SERVER).await() }
        assertDenied { transaction.get(Source.SERVER).await() }

        Firebase.auth.signOut()
        assertDenied { wallet.get(Source.SERVER).await() }
        assertDenied { transaction.get(Source.SERVER).await() }
      }

  @Test
  fun ownEmailAccountThatIsNotVerifiedCannotReadItsOwnWallet() =
      runBlocking<Unit> {
        val email = "rules-${UUID.randomUUID()}@epfl.ch"
        val uid = Firebase.auth.createUserWithEmailAndPassword(email, PASSWORD).await().user!!.uid
        val (wallet, _) = seedWallet(uid)

        assertDenied { wallet.get(Source.SERVER).await() }
      }

  @Test
  fun noClientWritesAWalletOrATransactionTheOwnerIncluded() =
      runBlocking<Unit> {
        val me = newAccount()
        val (wallet, transaction) = seedWallet(me.uid)

        assertDenied { wallet.set(mapOf("available" to 1_000_000)).await() }
        assertDenied { wallet.update("available", 1_000_000).await() }
        assertDenied { wallet.delete().await() }
        assertDenied { transaction.set(mapOf("amount" to 1)).await() }
        assertDenied { transaction.update("amount", 1).await() }
        assertDenied { transaction.delete().await() }
        assertDenied {
          wallet.collection("transactions").document("t2").set(mapOf("amount" to 1)).await()
        }

        // Nothing changed.
        assertEquals(50L, wallet.get(Source.SERVER).await().getLong("available"))
        assertEquals(50L, transaction.get(Source.SERVER).await().getLong("amount"))
      }

  @Test
  fun newUserWithoutAWalletCannotCreateTheirOwnWalletOrTransaction() =
      runBlocking<Unit> {
        val me = newAccount()
        val wallet = db.collection("wallets").document(me.uid)

        assertDenied { wallet.set(mapOf("available" to 1_000_000)).await() }
        assertDenied {
          wallet.collection("transactions").document("t1").set(mapOf("amount" to 1)).await()
        }

        // Nothing was created.
        assertFalse(wallet.get(Source.SERVER).await().exists())
      }

  // ---------- disputes ----------

  /** The dispute of [rental], written as an admin as the Cloud Functions write it. */
  private fun seedDispute(rental: DocumentReference): DocumentReference {
    FirebaseEmulator.createDocumentAsAdmin(
        "disputes/${rental.id}",
        mapOf(
            "stage" to "SETTLE",
            "proposals" to emptyList<Any>(),
            "escalatesAt" to Timestamp(2_000_000_000, 0),
        ),
    )
    return db.collection("disputes").document(rental.id)
  }

  @Test
  fun onlyTheTwoParticipantsReadTheDispute() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val dispute = seedDispute(seedRental(owner.uid, borrower.uid))
        val noDispute = db.collection("disputes").document(seedRental(owner.uid, borrower.uid).id)

        signInAs(owner)
        dispute.get(Source.SERVER).await()
        signInAs(borrower)
        dispute.get(Source.SERVER).await()
        noDispute.get(Source.SERVER).await() // a rental without a dispute reads as missing
        // A dispute whose rental is missing has no participants, so nobody reads it.
        assertDenied { seedDispute(db.collection("rentals").document()).get(Source.SERVER).await() }
        newAccount()
        assertDenied { dispute.get(Source.SERVER).await() }
      }

  @Test
  fun aParticipantWithoutAVerifiedEpflAccountCannotReadTheDispute() =
      runBlocking<Unit> {
        val owner = newAccount()
        // Each sign-up signs the new account in, so each dispute is read as its borrower.
        val gmail =
            FirebaseEmulator.signUpVerified("rules-${UUID.randomUUID()}@gmail.com", PASSWORD)
        val gmailDispute = seedDispute(seedRental(owner.uid, gmail))
        assertDenied { gmailDispute.get(Source.SERVER).await() }

        val unverified =
            Firebase.auth
                .createUserWithEmailAndPassword("rules-${UUID.randomUUID()}@epfl.ch", PASSWORD)
                .await()
                .user!!
                .uid
        val unverifiedDispute = seedDispute(seedRental(owner.uid, unverified))
        assertDenied { unverifiedDispute.get(Source.SERVER).await() }
      }

  @Test
  fun onlyCloudFunctionsWriteADispute() =
      runBlocking<Unit> {
        val owner = newAccount()
        val borrower = newAccount()
        val dispute = seedDispute(seedRental(owner.uid, borrower.uid))
        val noDispute = db.collection("disputes").document(seedRental(owner.uid, borrower.uid).id)

        for (account in listOf(owner, borrower)) {
          signInAs(account)
          assertDenied { dispute.update("agreedAt", FieldValue.serverTimestamp()).await() }
          assertDenied { dispute.update("stage", "ADMIN_REVIEW").await() }
          // Accepting or retrying the LLM proposal goes through Cloud Functions only.
          assertDenied {
            dispute.update("llmProposal.acceptedBy", FieldValue.arrayUnion(account.uid)).await()
          }
          assertDenied {
            dispute.update("llmProposal", mapOf("status" to "PENDING", "attempt" to 2)).await()
          }
          // An admin's decision goes through applyAdminDecision only.
          assertDenied {
            dispute
                .update("adminDecision", mapOf("adminId" to account.uid, "lenderPercent" to 100))
                .await()
          }
          assertDenied { dispute.delete().await() }
          assertDenied { noDispute.set(mapOf("stage" to "SETTLE")).await() }
        }
      }

  private companion object {
    const val PASSWORD = "password123"
  }
}
