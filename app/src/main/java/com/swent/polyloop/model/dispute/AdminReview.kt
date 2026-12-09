// Made with Claude.

package com.swent.polyloop.model.dispute

import com.swent.polyloop.model.handover.HandoverPhase

/** Who took a condition photo, from the rental's point of view. */
enum class PhotoRole {
  LENDER,
  BORROWER,
}

/** A condition photo an admin looks at: its phase, who took it, and its download URL. */
data class AdminReviewPhoto(val phase: HandoverPhase, val role: PhotoRole, val url: String)

/**
 * A dispute waiting for an admin, as the `getAdminReviews` Cloud Function returns it (see
 * "Disputes" in docs/ARCHITECTURE.md).
 *
 * @property rentalId the rental, which is also the dispute's id.
 * @property itemTitle the item's title as copied on the rental, or "" when it has none.
 * @property deposit the deposit left after any late fees, in PolyPoints: the one the decision
 *   splits.
 * @property photos both parties' pickup and return photos: by phase, the lender's before the
 *   borrower's, each oldest first.
 */
data class AdminReview(
    val rentalId: String,
    val itemTitle: String,
    val deposit: Int,
    val photos: List<AdminReviewPhoto>,
)

/**
 * The reviews in the answer [data] of `getAdminReviews`, `{reviews: [...]}`, or null when it has no
 * list of reviews. A review without a rental id or a whole deposit of 0 or more is left out, and so
 * is a photo with an unknown phase or role or without a URL, rather than failing the whole list.
 */
internal fun adminReviewsFromAnswer(data: Any?): List<AdminReview>? {
  val reviews = (data as? Map<*, *>)?.get("reviews") as? List<*> ?: return null
  return reviews.mapNotNull(::adminReviewOf)
}

private fun adminReviewOf(entry: Any?): AdminReview? {
  val fields = entry as? Map<*, *> ?: return null
  val rentalId = (fields["rentalId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
  val deposit = wholeAmount(fields["deposit"]) ?: return null
  val photos = (fields["photos"] as? List<*>).orEmpty().mapNotNull(::photoOf)
  return AdminReview(rentalId, fields["itemTitle"] as? String ?: "", deposit, photos)
}

private fun photoOf(entry: Any?): AdminReviewPhoto? {
  val fields = entry as? Map<*, *> ?: return null
  val phase = HandoverPhase.entries.firstOrNull { it.name == fields["phase"] } ?: return null
  val role = PhotoRole.entries.firstOrNull { it.name.lowercase() == fields["role"] } ?: return null
  val url = (fields["url"] as? String)?.takeIf { it.isNotBlank() } ?: return null
  return AdminReviewPhoto(phase, role, url)
}

/** [value] as a whole number of PolyPoints, 0 or more, or null when it is not one. */
private fun wholeAmount(value: Any?): Int? {
  val number = value as? Number ?: return null
  val amount = number.toDouble()
  return if (amount >= 0 && amount <= Int.MAX_VALUE && amount == Math.floor(amount)) amount.toInt()
  else null
}
