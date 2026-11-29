// Made with Claude.

package com.swent.polyloop.model.profile

import java.time.Instant

/**
 * A review of a user, stored at `users/{revieweeId}/reviews/{rentalId}`: the other participant of a
 * closed or lost rental rated them once. Written only by the `submitReview` Cloud Function.
 *
 * @property rentalId the rental it is about, also the id of the review: one per rental.
 * @property authorId the uid of the participant who wrote it.
 * @property authorName the author's name, copied from the rental; "" when it was missing there.
 * @property stars a whole number from 1 to 5.
 * @property itemTitle the rented item's title, copied from the rental; "" when it was missing
 *   there.
 * @property createdAt when it was saved, by the server's clock.
 */
data class Review(
    val rentalId: String,
    val authorId: String,
    val authorName: String,
    val stars: Int,
    val itemTitle: String,
    val createdAt: Instant,
)
