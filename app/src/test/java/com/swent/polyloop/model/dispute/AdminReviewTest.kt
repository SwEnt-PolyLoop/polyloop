// Made with Claude.

package com.swent.polyloop.model.dispute

import com.swent.polyloop.model.handover.HandoverPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdminReviewTest {

  private val photo = mapOf("phase" to "PICKUP", "role" to "lender", "url" to "https://p/1")
  private val review =
      mapOf(
          "rentalId" to "r1",
          "itemTitle" to "Camping tent",
          "deposit" to 43,
          "photos" to
              listOf(photo, mapOf("phase" to "RETURN", "role" to "borrower", "url" to "u2")),
      )

  @Test
  fun readsEachReviewWithItsPhotos() {
    assertEquals(
        listOf(
            AdminReview(
                "r1",
                "Camping tent",
                43,
                listOf(
                    AdminReviewPhoto(HandoverPhase.PICKUP, PhotoRole.LENDER, "https://p/1"),
                    AdminReviewPhoto(HandoverPhase.RETURN, PhotoRole.BORROWER, "u2"),
                ),
            )
        ),
        adminReviewsFromAnswer(mapOf("reviews" to listOf(review))),
    )
  }

  @Test
  fun anAnswerWithoutAListOfReviewsIsNull() {
    assertNull(adminReviewsFromAnswer(null))
    assertNull(adminReviewsFromAnswer("reviews"))
    assertNull(adminReviewsFromAnswer(mapOf("reviews" to "none")))
    assertEquals(
        emptyList<AdminReview>(),
        adminReviewsFromAnswer(mapOf("reviews" to emptyList<Any>())),
    )
  }

  @Test
  fun leavesOutAReviewWithoutARentalIdOrAWholeDepositOfZeroOrMore() {
    val broken =
        listOf(
            "not a map",
            review - "rentalId",
            review + ("rentalId" to " "),
            review + ("deposit" to -1),
            review + ("deposit" to 4.5),
            review + ("deposit" to "43"),
            review - "deposit",
        )

    assertEquals(emptyList<AdminReview>(), adminReviewsFromAnswer(mapOf("reviews" to broken)))
  }

  @Test
  fun readsAMissingTitleOrPhotoListAsEmptyAndADoubleDepositAsWhole() {
    val answer = mapOf("reviews" to listOf(review - "itemTitle" - "photos" + ("deposit" to 43.0)))

    assertEquals(listOf(AdminReview("r1", "", 43, emptyList())), adminReviewsFromAnswer(answer))
  }

  @Test
  fun leavesOutAPhotoWithAnUnknownPhaseOrRoleOrWithoutAUrl() {
    val photos =
        listOf(
            photo + ("phase" to "MIDWAY"),
            photo + ("role" to "stranger"),
            photo + ("role" to "LENDER"),
            photo + ("url" to ""),
            photo - "url",
            "not a map",
            photo,
        )

    val read = adminReviewsFromAnswer(mapOf("reviews" to listOf(review + ("photos" to photos))))

    assertEquals(
        listOf(AdminReviewPhoto(HandoverPhase.PICKUP, PhotoRole.LENDER, "https://p/1")),
        read?.single()?.photos,
    )
  }
}
