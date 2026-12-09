// Made with Claude.

package com.swent.polyloop.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaveGuardTest {

  private val guard = LeaveGuard()

  /** What happened, in order. */
  private val events = mutableListOf<String>()

  private fun leave() = guard.leave { events += "left" }

  @Test
  fun withNoScreenGuardingItLeavesAtOnce() {
    leave()

    assertEquals(listOf("left"), events)
  }

  @Test
  fun aGuardingScreenGetsTheNavigationInstead() {
    var pending: (() -> Unit)? = null
    guard.guard { pending = it }

    leave()
    assertEquals(emptyList<String>(), events)
    pending?.invoke()

    assertEquals(listOf("left"), events)
  }

  @Test
  fun releasingTheGuardLeavesAtOnceAgain() {
    val handler: (() -> Unit) -> Unit = { events += "asked" }
    guard.guard(handler)

    guard.release(handler)
    leave()

    assertEquals(listOf("left"), events)
  }

  @Test
  fun anotherScreensReleaseKeepsTheGuard() {
    guard.guard { events += "asked" }

    guard.release { events += "other" }
    leave()

    assertEquals(listOf("asked"), events)
  }

  // ---------- LeaveConfirmation ----------

  @Test
  fun aConfirmationAsksOnlyWhileANavigationWaits() {
    val confirmation = LeaveConfirmation()
    assertFalse(confirmation.isAsking)

    confirmation.ask { events += "left" }

    assertTrue(confirmation.isAsking)
    assertEquals(emptyList<String>(), events)
  }

  @Test
  fun discardRunsTheWaitingNavigationOnce() {
    val confirmation = LeaveConfirmation()
    confirmation.ask { events += "left" }

    confirmation.discard()
    confirmation.discard()

    assertFalse(confirmation.isAsking)
    assertEquals(listOf("left"), events)
  }

  @Test
  fun keepEditingDropsTheWaitingNavigation() {
    val confirmation = LeaveConfirmation()
    confirmation.ask { events += "left" }

    confirmation.keepEditing()
    confirmation.discard()

    assertFalse(confirmation.isAsking)
    assertEquals(emptyList<String>(), events)
  }
}
