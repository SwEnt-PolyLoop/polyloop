// Made with Claude.

package com.swent.polyloop.model.profile

import kotlinx.coroutines.flow.Flow

/**
 * User profiles, stored at `users/{uid}`.
 *
 * Reading never drops a profile because of missing fields: a missing name, email or photo reads as
 * "", and a missing rating as 0 (profiles created before the rating existed have none).
 */
interface ProfileRepository {

  /**
   * Creates the profile of a verified user the first time they sign in. Called after every
   * successful sign-in; when the profile already exists nothing is written. Reading and writing are
   * not atomic: two first sign-ins at the same moment can both write (with the same data). Fails
   * with the cause if the profile cannot be read or written, with a `TimeoutException` if the
   * server does not confirm the write in time (e.g. the connection dropped), or with an
   * `IllegalArgumentException` if [uid] is blank or contains '/'.
   *
   * @param name the name typed at sign-up (the Firebase Auth display name).
   */
  suspend fun createProfileIfMissing(uid: String, email: String, name: String): Result<Unit>

  /**
   * The profile of [uid], read once, or null if that user has no profile. Fails with the cause if
   * it cannot be read.
   */
  suspend fun getProfile(uid: String): Result<UserProfile?>

  /**
   * The profile of [uid], emitted again every time it changes, or null while that user has no
   * profile. A read error is thrown to the collector, which handles it with `catch`.
   */
  fun observeProfile(uid: String): Flow<UserProfile?>

  /**
   * Changes the name and photo of an existing profile; the other fields are kept. Fails if the
   * profile does not exist or cannot be written, with a `TimeoutException` if the server does not
   * confirm the write in time, or with an `IllegalArgumentException` if [uid] is blank or contains
   * '/'.
   */
  suspend fun updateProfile(uid: String, name: String, photoUrl: String): Result<Unit>

  /**
   * Uploads the photo at [photoUri] to Cloud Storage as the profile photo of [uid], replacing the
   * previous one, and returns its download URL. [photoUri] must be a local JPEG file taken with the
   * in-app camera, the only source of photos (see SCREENS.md). The profile itself is not changed:
   * save the URL with [updateProfile].
   *
   * Replacing the photo makes the URL saved in the profile stop working at once, so call
   * [updateProfile] with the new URL right away, and retry it if it fails: until then the profile
   * points to a photo that no longer loads.
   *
   * Fails with the cause if the photo cannot be uploaded, with a `TimeoutException` if the upload
   * does not finish within 30 seconds (it is then cancelled), or with an `IllegalArgumentException`
   * if [uid] is blank or contains '/'.
   */
  suspend fun uploadProfilePhoto(uid: String, photoUri: String): Result<String>

  /**
   * The reviews of [uid] (see [Review]), newest first, emitted again every time they change. A
   * malformed review is skipped. Empty for an invalid [uid]. A read error is thrown to the
   * collector, which handles it with `catch`.
   *
   * By default, the cache answers first, so a user can read their own reviews offline; an empty
   * list from the cache is not emitted, as it may only mean the cache holds nothing, until the
   * server confirms it. With [fromServer], only lists the server confirmed are emitted, since the
   * cache may hold only some of someone else's reviews. Offline, that flow neither emits nor fails:
   * it waits for the server, and a list it emitted before stays the latest without being marked as
   * old. The caller shows the offline state itself, from `ConnectivityRepository.isOnline`, as
   * ProfileViewModel already does for someone else's listings.
   */
  fun observeReviews(uid: String, fromServer: Boolean = false): Flow<List<Review>>

  /**
   * The review of [revieweeId] for the rental [rentalId], read once, or null if there is none (or
   * it is malformed, or an id is invalid). A user's own review of a rental lives under the other
   * participant, so pass the other participant as [revieweeId] to know whether the user already
   * rated it. It is read from the server only: offline, it fails. Fails with the cause if it cannot
   * be read.
   */
  suspend fun getReview(revieweeId: String, rentalId: String): Result<Review?>

  /**
   * Sends the signed-in user's review of the other participant of the rental [rentalId]: [stars]
   * from 1 to 5. Only the Cloud Function `submitReview` saves it, once the rental is closed or
   * lost; a second review of the same rental by the same person succeeds and changes nothing (the
   * first stars stay). Fails with [RentalNotClosedException] if the rental is not closed or lost,
   * with an `IllegalArgumentException` without calling the server if [rentalId] is blank or
   * contains '/' or [stars] are not from 1 to 5, and with the cause for any other refusal or a lost
   * connection.
   */
  suspend fun submitReview(rentalId: String, stars: Int): Result<Unit>
}

/** The stars a review can give, from 1 to 5, for [ProfileRepository.submitReview]. */
val REVIEW_STARS: IntRange = 1..5

/**
 * Thrown when a review is sent for a rental that is neither closed nor lost: not yet (e.g. still
 * active), or never (cancelled or declined).
 */
class RentalNotClosedException : IllegalStateException("This rental is not closed or lost")
