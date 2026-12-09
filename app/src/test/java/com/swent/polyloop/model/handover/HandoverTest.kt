// Made with Claude.

package com.swent.polyloop.model.handover

import com.swent.polyloop.model.rental.RentalStatus
import java.time.Instant
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HandoverTest {

  @Test
  fun acceptedRentalTakesPickupPhotos() =
      assertEquals(HandoverPhase.PICKUP, HandoverPhase.fromStatus(RentalStatus.ACCEPTED))

  @Test
  fun anItemOutOnLoanLateOrNotTakesReturnPhotos() {
    assertEquals(HandoverPhase.RETURN, HandoverPhase.fromStatus(RentalStatus.ACTIVE))
    assertEquals(HandoverPhase.RETURN, HandoverPhase.fromStatus(RentalStatus.OVERDUE))
  }

  @Test
  fun everyOtherStatusTakesNoPhotos() {
    val others =
        RentalStatus.entries - RentalStatus.ACCEPTED - RentalStatus.ACTIVE - RentalStatus.OVERDUE
    others.forEach { assertNull("$it", HandoverPhase.fromStatus(it)) }
  }

  private val emptyFromCache = RentalPhotos(emptyList(), fromServer = false)

  @Test
  fun anEmptyCopyIsHeldBackUntilTheServerGivesAList() = runTest {
    val emptyFromServer = RentalPhotos(emptyList(), fromServer = true)
    assertEquals(
        listOf(emptyFromServer, emptyFromCache),
        flowOf(emptyFromCache, emptyFromServer, emptyFromCache).withoutUnknownEmptyLists().toList(),
    )
  }

  @Test
  fun aCopyHoldingPhotosIsGivenBeforeTheServerAnswers() = runTest {
    val photo = HandoverPhoto("p", "u1", HandoverPhase.PICKUP, Instant.EPOCH, "url")
    val mine = RentalPhotos(listOf(photo), fromServer = false)
    assertEquals(
        listOf(mine),
        flowOf(emptyFromCache, mine, emptyFromCache).withoutUnknownEmptyLists().toList(),
    )
  }
}
