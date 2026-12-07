// Made with Claude.

package com.swent.polyloop.model.profile

/**
 * A user's profile, stored in Firestore at `users/{uid}` and visible to other users.
 *
 * [averageRating] and [reviewCount] are written only by Cloud Functions when a review is added; the
 * app never writes them. The email is not stored here, as every profile is public (#623).
 */
data class UserProfile(
    val uid: String,
    val name: String,
    val photoUrl: String = "", // empty until the user adds a photo in Edit profile
    val averageRating: Double = 0.0,
    val reviewCount: Int = 0,
) {
  companion object {
    /**
     * Longest name, in characters (UTF-16 units, as [String.length] counts them). The Security
     * Rules count characters too, never more than this, so a name the app accepts always passes. A
     * name stored before the limit stays readable, but the rules refuse any change to the profile
     * until it fits.
     */
    const val MAX_NAME_LENGTH = 50
  }
}
