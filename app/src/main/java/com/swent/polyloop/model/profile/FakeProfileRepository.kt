// Made with Claude.

package com.swent.polyloop.model.profile

import com.swent.polyloop.model.firestore.isValidDocumentId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/**
 * In-memory [ProfileRepository] for tests and previews; the app itself never uses it. It lives in
 * `main` so that unit tests, Compose tests and `@Preview`s can all share it.
 *
 * Holds the profiles and the reviews in memory: every change is emitted by [observeProfile] and
 * [observeReviews] (set reviews with [setReviews]; `fromServer` is only recorded, in
 * [reviewObservations]). When [failure] is set, every call fails with it; an observer throws it
 * when it subscribes or at the next change, not as soon as it is set. When [gate] is set, every
 * call waits for it to complete (an observer before its first value), so tests can see a loading
 * state. Like the real repository, a blank or '/' id reads as no reviews ([observeReviews]) or no
 * review ([getReview]) at once, without the gate or the failure.
 *
 * [uploadProfilePhoto] stores nothing: it records the photo in [uploadedPhotos] and returns
 * [uploadedUrl] of it. When [uploadFailure] is set, only uploads fail with it, so a test can fail
 * the photo while the name still saves; [updateFailure] likewise fails only [updateProfile], so a
 * test can fail the save after the photo was uploaded.
 *
 * [submitReview] saves nothing, as the fake does not know who the rental's other participant is: it
 * records each review in [submittedReviews]. Like the real repository, it refuses a blank or '/'
 * rental id and stars not from 1 to 5 with an `IllegalArgumentException`, recording nothing. When
 * [submitFailure] is set, only it fails, with that failure.
 */
class FakeProfileRepository(
    profiles: List<UserProfile> = emptyList(),
    var failure: Throwable? = null,
    var gate: CompletableDeferred<Unit>? = null,
    var uploadFailure: Throwable? = null,
    var updateFailure: Throwable? = null,
    reviews: Map<String, List<Review>> = emptyMap(),
    var submitFailure: Throwable? = null,
) : ProfileRepository {

  private val storedReviews = MutableStateFlow(reviews)

  private val observations = mutableListOf<Pair<String, Boolean>>()

  /** Each call to [observeReviews] so far, as (uid, fromServer), oldest first. */
  val reviewObservations: List<Pair<String, Boolean>>
    get() = observations.toList()

  /** Replaces the reviews of [uid] (in any order), e.g. to show a new one live. */
  fun setReviews(uid: String, reviews: List<Review>) {
    storedReviews.update { it + (uid to reviews) }
  }

  private val submissions = mutableListOf<Pair<String, Int>>()

  /** Each review sent with [submitReview] so far, as (rentalId, stars), oldest first. */
  val submittedReviews: List<Pair<String, Int>>
    get() = submissions.toList()

  private val uploads = mutableListOf<Pair<String, String>>()

  /** Each upload so far, as (uid, photoUri), oldest first. */
  val uploadedPhotos: List<Pair<String, String>>
    get() = uploads.toList()

  private val stored = MutableStateFlow(profiles.associateBy { it.uid })

  /** The profiles currently stored, e.g. to check what a ViewModel saved. */
  val profiles: List<UserProfile>
    get() = stored.value.values.toList()

  override suspend fun createProfileIfMissing(
      uid: String,
      email: String,
      name: String,
  ): Result<Unit> {
    gate?.await()
    failure?.let {
      return Result.failure(it)
    }
    stored.update { if (uid in it) it else it + (uid to UserProfile(uid, name, email)) }
    return Result.success(Unit)
  }

  override suspend fun getProfile(uid: String): Result<UserProfile?> {
    gate?.await()
    return failure?.let { Result.failure(it) } ?: Result.success(stored.value[uid])
  }

  override fun observeProfile(uid: String): Flow<UserProfile?> =
      stored
          .onStart { gate?.await() }
          .map { profiles ->
            failure?.let { throw it }
            profiles[uid]
          }
          .distinctUntilChanged()

  override suspend fun updateProfile(uid: String, name: String, photoUrl: String): Result<Unit> {
    gate?.await()
    (failure ?: updateFailure)?.let {
      return Result.failure(it)
    }
    val profile =
        stored.value[uid] ?: return Result.failure(NoSuchElementException("No profile for $uid"))
    stored.update { it + (uid to profile.copy(name = name, photoUrl = photoUrl)) }
    return Result.success(Unit)
  }

  override suspend fun uploadProfilePhoto(uid: String, photoUri: String): Result<String> {
    gate?.await()
    (failure ?: uploadFailure)?.let {
      return Result.failure(it)
    }
    uploads += uid to photoUri
    return Result.success(uploadedUrl(photoUri))
  }

  override fun observeReviews(uid: String, fromServer: Boolean): Flow<List<Review>> {
    observations += uid to fromServer
    if (!isValidDocumentId(uid)) return flowOf(emptyList())
    return storedReviews
        .onStart { gate?.await() }
        .map { reviews ->
          failure?.let { throw it }
          reviews[uid].orEmpty().sortedByDescending { it.createdAt }
        }
        .distinctUntilChanged()
  }

  override suspend fun getReview(revieweeId: String, rentalId: String): Result<Review?> {
    if (!isValidDocumentId(revieweeId) || !isValidDocumentId(rentalId)) return Result.success(null)
    gate?.await()
    return failure?.let { Result.failure(it) }
        ?: Result.success(storedReviews.value[revieweeId]?.firstOrNull { it.rentalId == rentalId })
  }

  override suspend fun submitReview(rentalId: String, stars: Int): Result<Unit> {
    gate?.await()
    if (!isValidDocumentId(rentalId) || stars !in REVIEW_STARS) {
      return Result.failure(
          IllegalArgumentException("Invalid review of \"$rentalId\": $stars stars")
      )
    }
    (failure ?: submitFailure)?.let {
      return Result.failure(it)
    }
    submissions += rentalId to stars
    return Result.success(Unit)
  }

  companion object {
    /** The download URL [uploadProfilePhoto] returns for [photoUri]. */
    fun uploadedUrl(photoUri: String): String = "https://storage.example/$photoUri"
  }
}
