// Made with Claude.

package com.swent.polyloop.model.profile

import com.swent.polyloop.model.firestore.instantOrNull
import com.swent.polyloop.model.firestore.intOrNull

/** Firestore names for reviews (see "Firestore schema" in docs/ARCHITECTURE.md). */
internal object ReviewFields {
  const val COLLECTION = "reviews" // under users/{uid}
  const val AUTHOR_ID = "authorId"
  const val AUTHOR_NAME = "authorName"
  const val STARS = "stars"
  const val ITEM_TITLE = "itemTitle"
  const val CREATED_AT = "createdAt"
}

/**
 * Builds the [Review] stored at `reviews/{rentalId}`, or returns null if it is malformed: a blank
 * or missing `authorId`, `stars` that are not a whole number from 1 to 5, or a missing `createdAt`.
 * A missing `authorName` or `itemTitle` reads as "". The rental id is the document's id.
 *
 * @param rentalId the id of the review document, the rental it is about.
 * @param data the fields of the review document.
 * @return the review, or null if the document is malformed.
 */
internal fun reviewFromDocument(rentalId: String, data: Map<String, Any?>): Review? =
    Review(
        rentalId = rentalId,
        authorId =
            (data[ReviewFields.AUTHOR_ID] as? String)?.takeIf { it.isNotBlank() } ?: return null,
        authorName = data[ReviewFields.AUTHOR_NAME] as? String ?: "",
        stars = intOrNull(data[ReviewFields.STARS])?.takeIf { it in 1..5 } ?: return null,
        itemTitle = data[ReviewFields.ITEM_TITLE] as? String ?: "",
        createdAt = instantOrNull(data[ReviewFields.CREATED_AT]) ?: return null,
    )
