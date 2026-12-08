// Made with Claude.

package com.swent.polyloop.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfferExpiryTest {

  private val start = Instant.parse("2026-11-04T10:00:00Z")

  @Test
  fun emitsAtOnceThenAgainAtEachExpiryToComeAndStops() = runTest {
    val clock = { start.plusMillis(testScheduler.currentTime) }
    val first = start.plusSeconds(10)
    val second = start.plusSeconds(30)
    // The expiry already passed is skipped.
    val expiries = listOf(start.minusSeconds(5), second, first)

    val emitted = flowOf("v").withNowAtExpiries({ expiries }, clock).toList()

    assertEquals(listOf("v" to start, "v" to first, "v" to second), emitted)
  }

  @Test
  fun emitsOnceWhenNothingExpiresLater() = runTest {
    val clock = { start.plusMillis(testScheduler.currentTime) }

    val emitted = flowOf(1).withNowAtExpiries({ emptyList() }, clock).toList()

    assertEquals(listOf(1 to start), emitted)
  }

  @Test
  fun aNewValueReplacesTheOneWaitingForItsExpiry() = runTest {
    val clock = { start.plusMillis(testScheduler.currentTime) }
    val upstream = MutableStateFlow(start.plusSeconds(10))
    val emitted = mutableListOf<Pair<Instant, Instant>>()
    val job = launch { upstream.withNowAtExpiries({ listOf(it) }, clock).collect { emitted += it } }
    runCurrent()

    upstream.value = start.plusSeconds(60)
    runCurrent()
    advanceTimeBy(20_000)
    runCurrent()

    // Nothing at 10 s: that expiry was replaced before it came.
    assertEquals(listOf(start.plusSeconds(10) to start, start.plusSeconds(60) to start), emitted)
    job.cancel()
  }

  @Test
  fun aRecheckReadsTheClockAgainAndPlansTheNextWaitFromThere() = runTest {
    // The phone's clock, which a sleep moves on while the virtual (uptime) time stands still.
    var jump = 0L
    val clock = { start.plusMillis(testScheduler.currentTime + jump) }
    val rechecks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val first = start.plusSeconds(10)
    val second = start.plusSeconds(30)
    val emitted = mutableListOf<Instant>()
    val job = launch {
      val times = flowOf("v").withNowAtExpiries({ listOf(first, second) }, clock, rechecks)
      times.collect { emitted += it.second }
    }
    runCurrent()

    jump = 20_000
    rechecks.tryEmit(Unit)
    runCurrent()
    advanceTimeBy(10_001)
    runCurrent()

    // Back at 20 s, past the first expiry, then the second one 10 s later.
    assertEquals(listOf(start, start.plusSeconds(20), second), emitted)
    job.cancel()
  }

  @Test
  fun anOfferExpiresExactlyAtItsExpiry() {
    assertFalse(isOfferExpired(start, start.minusMillis(1)))
    assertTrue(isOfferExpired(start, start))
    assertTrue(isOfferExpired(start, start.plusMillis(1)))
  }

  // Midnight in Zurich at the start of 28 Nov (UTC+1 in winter), as `expireOffers` sets it.
  private val midnightInZurich = Instant.parse("2026-11-27T23:00:00Z")
  private val zurich = ZoneId.of("Europe/Zurich")

  @Test
  fun anOfferExpiringAtMidnightInZurichCanBeAnsweredUntilTheDayBefore() {
    assertEquals(LocalDate.of(2026, 11, 27), lastAnswerDay(midnightInZurich, zurich))
  }

  @Test
  fun anOfferExpiringSevenDaysAfterItWasSentShowsTheDayBefore() {
    // Sent on 15 Oct at 14:30 in Zurich, so gone from 14:30 on 22 Oct: 22 Oct is not a whole day.
    val sevenDaysLater = Instant.parse("2026-10-22T12:30:00Z")

    assertEquals(LocalDate.of(2026, 10, 21), lastAnswerDay(sevenDaysLater, zurich))
    assertEquals(LocalDate.of(2026, 10, 21), lastAnswerDay(sevenDaysLater, ZoneOffset.UTC))
  }

  @Test
  fun anOfferExpiringJustAfterMidnightStillShowsTheDayBefore() {
    // Gone from 00:00:01 on 28 Nov in Zurich.
    assertEquals(
        LocalDate.of(2026, 11, 27),
        lastAnswerDay(midnightInZurich.plusSeconds(1), zurich),
    )
  }

  @Test
  fun aPhoneInAnotherTimeZoneShowsTheDayBeforeTheExpiryThere() {
    // 23:00 on 27 Nov in London, so 26 Nov is the last whole day there; 08:00 on 28 Nov in Tokyo.
    assertEquals(
        LocalDate.of(2026, 11, 26),
        lastAnswerDay(midnightInZurich, ZoneId.of("Europe/London")),
    )
    assertEquals(
        LocalDate.of(2026, 11, 27),
        lastAnswerDay(midnightInZurich, ZoneId.of("Asia/Tokyo")),
    )
  }
}
