// Made with Claude.

package com.swent.polyloop.model.profile

/**
 * Firestore names for profiles, kept in one place so they are easy to change. Proposed in #45, not
 * agreed by the team yet.
 */
internal object ProfileFields {
  const val COLLECTION = "users"
  const val NAME = "name"
  const val PHOTO_URL = "photoUrl"
  const val AVERAGE_RATING = "averageRating"
  const val REVIEW_COUNT = "reviewCount"

  /** How many listings the user created, raised only by the batch that creates one (#675). */
  const val LISTING_COUNT = "listingCount"

  /** The id of the user's newest listing, written with [LISTING_COUNT] (see firestore.rules). */
  const val LAST_LISTING_ID = "lastListingId"
}

/**
 * Builds the [UserProfile] of [uid] from its Firestore document. Never drops a profile: a missing
 * or wrongly typed field gets its default ("" for text, 0 for the rating), e.g. for profiles
 * created before the rating fields existed.
 */
internal fun profileFromDocument(uid: String, data: Map<String, Any?>): UserProfile =
    UserProfile(
        uid = uid,
        name = data[ProfileFields.NAME] as? String ?: "",
        photoUrl = data[ProfileFields.PHOTO_URL] as? String ?: "",
        // Firestore returns whole numbers as Long and others as Double, so accept any number, but
        // not NaN or infinity, which are no rating.
        averageRating =
            (data[ProfileFields.AVERAGE_RATING] as? Number)?.toDouble()?.takeIf { it.isFinite() }
                ?: 0.0,
        reviewCount = (data[ProfileFields.REVIEW_COUNT] as? Number)?.toInt() ?: 0,
    )
