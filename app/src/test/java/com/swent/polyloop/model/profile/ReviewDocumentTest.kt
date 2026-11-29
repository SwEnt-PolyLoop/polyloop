// Made with Claude.

package com.swent.polyloop.model.profile

import com.google.firebase.Timestamp
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReviewDocumentTest {

  private val createdAt = Instant.parse("2026-11-20T10:15:00Z")

  private val data: Map<String, Any?> =
      mapOf(
          ReviewFields.AUTHOR_ID to "author",
          ReviewFields.AUTHOR_NAME to "Alice",
          ReviewFields.STARS to 4L,
          ReviewFields.ITEM_TITLE to "Drill",
          ReviewFields.CREATED_AT to Timestamp(createdAt.epochSecond, createdAt.nano),
      )

  private val expected = Review("r1", "author", "Alice", 4, "Drill", createdAt)

  private fun review(data: Map<String, Any?>) = reviewFromDocument("r1", data)

  @Test fun validReviewIsMapped() = assertEquals(expected, review(data))

  @Test
  fun missingNameAndTitleReadEmpty() =
      assertEquals(
          expected.copy(authorName = "", itemTitle = ""),
          review(data - ReviewFields.AUTHOR_NAME + (ReviewFields.ITEM_TITLE to 3L)),
      )

  @Test
  fun reviewWithoutARequiredFieldIsRejected() {
    for (field in listOf(ReviewFields.AUTHOR_ID, ReviewFields.STARS, ReviewFields.CREATED_AT)) {
      assertNull("Missing $field", review(data - field))
      assertNull("Null $field", review(data + (field to null)))
    }
  }

  @Test fun blankAuthorIsRejected() = assertNull(review(data + (ReviewFields.AUTHOR_ID to " ")))

  @Test
  fun authorThatIsNotTextIsRejected() = assertNull(review(data + (ReviewFields.AUTHOR_ID to 42L)))

  @Test
  fun starsOutsideOneToFiveAreRejected() {
    for (stars in listOf(0L, 6L, -1L)) assertNull(
        "$stars",
        review(data + (ReviewFields.STARS to stars)),
    )
  }

  @Test
  fun starsThatAreNotWholeAreRejected() {
    assertNull(review(data + (ReviewFields.STARS to 4.5)))
    assertNull(review(data + (ReviewFields.STARS to "4")))
  }

  @Test
  fun everyValidStarCountIsAccepted() {
    for (stars in 1..5) assertEquals(
        stars,
        review(data + (ReviewFields.STARS to stars.toLong()))?.stars,
    )
  }

  @Test
  fun createdAtThatIsNotATimestampIsRejected() =
      assertNull(review(data + (ReviewFields.CREATED_AT to "2026-11-20")))
}
