// Made with Claude.

package com.swent.polyloop.model.connectivity

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectivityRepositoryTest {

  /** Collects `onlineFor(1_000)` from [connectivity] into a list, until the test ends. */
  private fun TestScope.onlineForASecond(connectivity: FakeConnectivityRepository): List<Boolean> {
    val emitted = mutableListOf<Boolean>()
    backgroundScope.launch { connectivity.onlineFor(1_000).collect { emitted += it } }
    runCurrent()
    return emitted
  }

  @Test
  fun turnsTrueOnceOnlineForTheWholeTime() = runTest {
    val emitted = onlineForASecond(FakeConnectivityRepository(online = true))

    advanceTimeBy(999)
    runCurrent()
    assertEquals(listOf(false), emitted)
    advanceTimeBy(1)
    runCurrent()
    assertEquals(listOf(false, true), emitted)
  }

  @Test
  fun goingOfflineStartsTheCountAgain() = runTest {
    val connectivity = FakeConnectivityRepository(online = true)
    val emitted = onlineForASecond(connectivity)

    advanceTimeBy(800)
    connectivity.setOnline(false)
    runCurrent()
    connectivity.setOnline(true)
    runCurrent()
    advanceTimeBy(800)
    runCurrent()
    assertEquals(listOf(false), emitted)
    advanceTimeBy(200)
    runCurrent()
    assertEquals(listOf(false, true), emitted)
  }

  @Test
  fun staysFalseOffline() = runTest {
    val emitted = onlineForASecond(FakeConnectivityRepository(online = false))

    advanceTimeBy(5_000)
    runCurrent()
    assertEquals(listOf(false), emitted)
  }

  @Test
  fun turnsFalseWhenThePhoneGoesOffline() = runTest {
    val connectivity = FakeConnectivityRepository(online = true)
    val emitted = onlineForASecond(connectivity)
    advanceTimeBy(1_000)
    runCurrent()

    connectivity.setOnline(false)
    runCurrent()

    assertEquals(listOf(false, true, false), emitted)
  }
}
