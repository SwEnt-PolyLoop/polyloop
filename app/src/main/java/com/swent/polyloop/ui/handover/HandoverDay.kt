// Made with Claude.

package com.swent.polyloop.ui.handover

import com.swent.polyloop.model.rental.ServerClock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The server's day on Handover, which [HandoverViewModel] owns. It reads today from [serverClock]
 * for a rental that takes photos, so photos cannot be taken early by changing the phone's date, and
 * reads it again at midnight in Zurich, by the server's time, so a screen left open does not keep
 * yesterday. [elapsedRealtime] (the time since boot, sleep included) tells [retry] whether that
 * midnight passed while the phone slept, which stops the wait. It writes the day into [state], runs
 * in [scope], and calls [onDayRead] after each read. Ending the day also clears the scan's message
 * of that day ([HandoverUiState.scanError]), so a change to the scan's messages must keep this.
 */
internal class HandoverDay(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<HandoverUiState>,
    private val serverClock: ServerClock,
    private val elapsedRealtime: () -> Long,
    private val onDayRead: () -> Unit,
) {

  private var serverTodayRead: Job? = null
  private var midnightRead: Job? = null

  // When the server's day shown ends, in [elapsedRealtime] time; null while the day is unknown.
  private var dayEndsAt: Long? = null

  /**
   * Reads today from [serverClock] for the handover, unless a read is already running. A known day
   * stays shown while it is read again, so its note does not blink.
   */
  fun read() {
    if (serverTodayRead?.isActive == true) return
    if (state.value.serverToday == null) state.update { it.copy(isReadingServerToday = true) }
    serverTodayRead = scope.launch {
      val now = serverClock.now()
      val today = now?.let { ServerClock.dayOf(it) }
      state.update { it.copy(serverToday = today, isReadingServerToday = false, isDayOver = false) }
      onDayRead()
      if (now != null) readAgainAtMidnight(now) else forgetDayEnd()
    }
  }

  /**
   * Reads the server's day again when the rental takes photos and the day is unknown, e.g. after
   * the server failed to answer while the phone was online, or over: its midnight passed while the
   * phone slept, which stops the wait for it. A day not over yet is waited for again with the time
   * really left, which a sleep shifted. An unknown day is not read offline, where coming back
   * online reads it; a day that is over is, as [serverClock] works it out from its last answer. A
   * pickup done keeps its day (see [waitForDayEnd]).
   */
  fun retry() {
    val shown = state.value
    if (shown.phase == null || shown.isPickedUp) return
    val isDayOver = dayEndsAt?.let { elapsedRealtime() >= it } == true
    when {
      isDayOver -> {
        endDay()
        read()
      }
      shown.serverToday == null -> if (!shown.isOffline) read()
      else -> waitForDayEnd()
    }
  }

  /**
   * Reads the day again at the next midnight in Zurich after the server's time [now], so a phone
   * whose clock is wrong still reads it once. The wait is counted on [elapsedRealtime], which the
   * user cannot change (see [waitForDayEnd]).
   */
  private fun readAgainAtMidnight(now: Instant) {
    val midnight = ServerClock.dayOf(now).plusDays(1).atStartOfDay(ServerClock.ZURICH).toInstant()
    dayEndsAt = elapsedRealtime() + Duration.between(now, midnight).toMillis()
    waitForDayEnd()
  }

  /**
   * Waits until [dayEndsAt], then reads the day again; a rental that no longer takes photos needs
   * no day, so it is forgotten instead, and read again if photos are taken again. A pickup done
   * keeps its day, so the screen still shows it as done, not as a pickup on another day. [delay]
   * stops while the phone sleeps, so a sleep shifts the wait: [retry] starts it again with the time
   * really left when the screen comes back.
   */
  private fun waitForDayEnd() {
    val endsAt = dayEndsAt ?: return
    midnightRead?.cancel()
    midnightRead = scope.launch {
      delay(endsAt - elapsedRealtime())
      if (state.value.isPickedUp) return@launch
      if (state.value.phase != null) {
        endDay()
        read()
      } else {
        dayEndsAt = null
        state.update { it.copy(serverToday = null) }
      }
    }
  }

  /**
   * Marks the day as over. A scan message from that day goes with it, so a message shown afterwards
   * can only be the answer to a scan still being sent at midnight, which the screen keeps showing.
   */
  private fun endDay() = state.update { it.copy(isDayOver = true, scanError = null) }

  private fun forgetDayEnd() {
    midnightRead?.cancel()
    dayEndsAt = null
  }
}
