// Made with Claude.

package com.swent.polyloop.ui.components

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

/**
 * Pairs each value of this flow with the current time from [clock], and emits the value again at
 * each of its [expiries] still to come, so a screen left open shows an offer as expired right when
 * it expires, without waiting for the hourly `expireOffers` job to remove it. A new value replaces
 * the waiting one.
 *
 * The wait runs on the uptime clock, which stops while the phone sleeps, so after a sleep it can
 * end late. Each emission of [rechecks] emits the latest value again with the time from [clock] and
 * plans the next wait from there; screens send one when they come back to the front.
 *
 * @param expiries the times at which the value must be shown again, e.g. its offers' expiries.
 * @param clock the current time; the phone's clock, as the server refuses an expired offer anyway.
 * @param rechecks asks to read [clock] again, e.g. when the screen comes back after a sleep.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> Flow<T>.withNowAtExpiries(
    expiries: (T) -> List<Instant>,
    clock: () -> Instant,
    rechecks: Flow<Unit> = emptyFlow(),
): Flow<Pair<T, Instant>> =
    combine(this, rechecks.onStart { emit(Unit) }) { value, _ -> value }
        .nowAtExpiries(expiries, clock)

@OptIn(ExperimentalCoroutinesApi::class)
private fun <T> Flow<T>.nowAtExpiries(
    expiries: (T) -> List<Instant>,
    clock: () -> Instant,
): Flow<Pair<T, Instant>> = transformLatest { value ->
  while (true) {
    val now = clock()
    emit(value to now)
    val next = expiries(value).filter { it.isAfter(now) }.minOrNull() ?: break
    // At least 1 ms, so a clock that has not moved yet cannot make this spin.
    delay(Duration.between(now, next).toMillis().coerceAtLeast(1))
  }
}

/**
 * True once an offer expiring at [expiresAt] can no longer be answered at [now], as on the server.
 */
fun isOfferExpired(expiresAt: Instant, now: Instant): Boolean = !expiresAt.isAfter(now)

/**
 * The last whole day in [zone] on which an offer expiring at [expiresAt] can still be answered: the
 * day before the day it expires. An offer expires at midnight in Zurich at the start of the
 * rental's first day, or 7 days after it was sent at the same time of day if that comes sooner
 * (`offerExpiry` in `functions/src/shared/rentalRules.ts`), so the day it expires is never one it
 * lasts all of. An offer that expires at midnight in Zurich on 28 Nov gives 27 Nov in Zurich, and
 * one that expires on 22 Oct at 14:30 gives 21 Oct: the morning of 22 Oct is not shown, but the day
 * shown is always one the offer lasts until its end. A phone in another time zone reads the day
 * there the same way.
 *
 * @param expiresAt when the offer expires, the first moment it can no longer be answered.
 * @param zone the time zone the day is shown in, the phone's.
 * @return the last day the offer can be answered all day long.
 */
fun lastAnswerDay(expiresAt: Instant, zone: ZoneId): LocalDate =
    expiresAt.atZone(zone).toLocalDate().minusDays(1)
