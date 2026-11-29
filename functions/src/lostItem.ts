// Made with Claude.

import { MAX_LATE_DAYS, dayNumber } from "./rentalRules";
import { zurichDay } from "./serverToday";

/**
 * Lost items (see "Late returns" in docs/ARCHITECTURE.md): a rental still not returned on its
 * [LOST_DAY]th late day becomes LOST, and what the late fees left of the deposit goes to the
 * lender. The nightly job `chargeLateFees` chains it after the late fees, in their transaction;
 * this file imports nothing from lateFees.ts, so that there is no circular import.
 */

/** The late day on which the item is lost: the day after the last late fee. */
const LOST_DAY = MAX_LATE_DAYS + 1;

/** The `type` of the lender's history row of the rest of the deposit; the borrower gets no row. */
export const DEPOSIT_FORFEITED = "DEPOSIT_FORFEITED";

/** The chat message of a rental that becomes LOST. */
export const LOST_MESSAGE = `Lost · the item wasn't returned within ${MAX_LATE_DAYS} days`;

/**
 * The id of the lender's history row of the rest of the deposit, which makes it paid only once.
 *
 * @param rentalId the lost rental.
 * @returns `deposit_forfeited_<rentalId>`.
 */
export function forfeitRowId(rentalId: string): string {
  return `deposit_forfeited_${rentalId}`;
}

/**
 * Whether the item of a rental ending on [endDate] is lost at [now]: from midnight in Zurich on
 * late day [LOST_DAY] on.
 *
 * @param endDate the rental's last day, a valid `YYYY-MM-DD`.
 * @param now the current time.
 * @returns true from late day [LOST_DAY] on.
 */
export function isLostAt(endDate: string, now: Date): boolean {
  return dayNumber(zurichDay(now)) - dayNumber(endDate) >= LOST_DAY;
}
