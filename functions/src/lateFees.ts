// Made with Claude.

import { DocumentReference, Firestore, Transaction } from "firebase-admin/firestore";
import { RETURNABLE_STATUSES } from "./handover";
import {
  Parties,
  RequestError,
  dayNumber,
  isDateString,
  listingTitleOf,
  requireParties,
} from "./rentalRules";
import { zurichDay } from "./serverToday";
import {
  Wallet,
  amountOrZero,
  depositRowId,
  depositToSettle,
  hasTransaction,
  readWallet,
} from "./wallet";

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

const OVERDUE = "OVERDUE";

/** What the late-fee job reads of one rental, inside its transaction (see [readLateFees]). */
export interface LateFeeState {
  /** `ACTIVE` or `OVERDUE`. */
  status: string;
  endDate: string;
  pricePerDay: number;
  parties: Parties;
  itemTitle: string;
  /** The fees taken so far. */
  lateFees: number;
  /** The deposit not taken yet, 0 or more. */
  left: number;
  borrower: Wallet;
  lender: Wallet;
  /** Whether the borrower's `deposit_held_<rentalId>` row exists: a deposit was really held. */
  held: boolean;
  /** For each late day from 1 to [MAX_LATE_DAYS], whether its fee row exists: it is paid. */
  paid: boolean[];
}

/**
 * Read step of the late fees, inside the caller's transaction before its writes: the rental, both
 * wallets, whether the deposit was held and which late days are paid.
 *
 * @param tx the transaction to read in.
 * @param db the Firestore database.
 * @param rentalRef the rental to read.
 * @returns what was read, or null if the rental is missing or not ACTIVE or OVERDUE (its item was
 *   given back meanwhile, for instance).
 * @throws RequestError `internal` when the rental's `endDate`, `pricePerDay`, borrower or lender is
 *   missing or invalid: its data is broken.
 */
export async function readLateFees(
  tx: Transaction,
  db: Firestore,
  rentalRef: DocumentReference,
): Promise<LateFeeState | null> {
  const rental = (await tx.get(rentalRef)).data();
  if (!rental || !RETURNABLE_STATUSES.includes(rental.status)) return null;
  const { endDate, pricePerDay } = rental;
  if (!isDateString(endDate)) {
    throw new RequestError("internal", "The rental has no valid endDate.");
  }
  if (!Number.isInteger(pricePerDay) || pricePerDay <= 0) {
    throw new RequestError("internal", "The rental has no valid pricePerDay.");
  }
  const parties = requireParties(rental);
  const days = Array.from({ length: MAX_LATE_DAYS }, (_, index) => index + 1);
  const [borrower, lender, held, paid] = await Promise.all([
    readWallet(tx, db, parties.borrowerId),
    readWallet(tx, db, parties.lenderId),
    hasTransaction(tx, db, parties.borrowerId, depositRowId(rentalRef.id)),
    Promise.all(
      days.map((day) => hasTransaction(tx, db, parties.lenderId, lateFeeRowId(rentalRef.id, day))),
    ),
  ]);
  return {
    status: rental.status,
    endDate,
    pricePerDay,
    parties,
    itemTitle: listingTitleOf(rental),
    lateFees: amountOrZero(rental.lateFees),
    left: depositToSettle(rental),
    borrower,
    lender,
    held,
    paid,
  };
}
