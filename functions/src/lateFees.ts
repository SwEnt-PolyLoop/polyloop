// Made with Claude.

import { dayNumber } from "./rentalRules";
import { zurichDay } from "./serverToday";

/**
 * Late returns (see "Late returns" in docs/ARCHITECTURE.md): once a rental's `endDate` has passed,
 * the nightly job `chargeLateFees` marks it OVERDUE and takes one fee per late day from the held
 * deposit, paid to the lender. The read and write steps are exported so that the job that marks
 * an item lost can chain them in its own transaction.
 */

/** The PolyPoints added to the price per day for each late day. */
export const LATE_FEE_EXTRA = 2;

/** The late days that cost a fee: day 1 is the day after `endDate`. */
export const MAX_LATE_DAYS = 3;

/**
 * The id of the lender's history row of the fee of late [day], which makes the fee idempotent.
 *
 * @param rentalId the late rental.
 * @param day the late day, from 1 to [MAX_LATE_DAYS].
 * @returns `late_fee_<rentalId>_<day>`.
 */
export function lateFeeRowId(rentalId: string, day: number): string {
  return `late_fee_${rentalId}_${day}`;
}

/**
 * How many late days have started at [now]: 0 on `endDate` itself and before, then 1 from midnight
 * in Zurich on the next day, up to [MAX_LATE_DAYS].
 *
 * @param endDate the rental's last day, a valid `YYYY-MM-DD`.
 * @param now the current time.
 * @returns the late days, from 0 to [MAX_LATE_DAYS].
 */
export function lateDaysAt(endDate: string, now: Date): number {
  const late = dayNumber(zurichDay(now)) - dayNumber(endDate);
  return Math.min(MAX_LATE_DAYS, Math.max(0, late));
}

/**
 * The fee of one late day: the price per day + [LATE_FEE_EXTRA], capped at what is left of the
 * deposit.
 *
 * @param pricePerDay the rental's price per day.
 * @param left the deposit not taken yet, 0 or more.
 * @returns the fee, 0 once nothing is left.
 */
export function feeOf(pricePerDay: number, left: number): number {
  return Math.max(0, Math.min(pricePerDay + LATE_FEE_EXTRA, left));
}
