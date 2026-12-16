// Made with Claude.

import { DocumentData, DocumentReference, Firestore, Transaction } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { RETURNABLE_STATUSES } from "../handover/handover";
import { LateBooking, readLateBooking, writeBookingEnd, writeLostListing } from "./lateBooking";
import { forfeitRowId, isLostAt, writeLost } from "./lostItem";
import { writeWithSystemMessage } from "../negotiation/negotiation";
import { SweepCounts, runSweep } from "../shared/sweep";
import {
  MAX_LATE_DAYS,
  Parties,
  RequestError,
  isDateString,
  listingTitleOf,
  requireParties,
} from "../shared/rentalRules";
import { zurichDay, zurichDaysAfter } from "../shared/serverToday";
import {
  LATE_FEE,
  Wallet,
  amountOrZero,
  depositRowId,
  depositToSettle,
  hasTransaction,
  readWallet,
  writeWallet,
} from "../wallet/wallet";
import { OVERDUE, RENTALS } from "../shared/firestoreNames";

/**
 * Late returns (see "Late returns" in docs/ARCHITECTURE.md): once a rental's `endDate` has passed,
 * the nightly job `chargeLateFees` marks it OVERDUE and takes one fee per late day from the held
 * deposit, paid to the lender, and extends the rental's booked range to today, so the listing stays
 * locked (lateBooking.ts). From late day 4 on, the same transaction then marks the item lost and
 * pays the rest of the deposit to the lender (lostItem.ts).
 */

/** The PolyPoints added to the price per day for each late day. */
export const LATE_FEE_EXTRA = 2;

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
  return Math.min(MAX_LATE_DAYS, Math.max(0, zurichDaysAfter(endDate, now)));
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

/** What the late-fee job reads of one rental, inside its transaction (see [readLateFees]). */
interface LateFeeState {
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
  /** The rental's range in its listing, or null if there is none to lock. */
  booking: LateBooking | null;
}

/**
 * Read step of the late fees, inside the caller's transaction before its writes: the rental, both
 * wallets, whether the deposit was held, which late days are paid and the listing's booked ranges.
 *
 * @param tx the transaction to read in.
 * @param db the Firestore database.
 * @param rentalRef the rental to read.
 * @returns what was read, or null if the rental is missing or not ACTIVE or OVERDUE (its item was
 *   given back meanwhile, for instance).
 * @throws RequestError `internal` when the rental's `endDate`, `pricePerDay`, borrower or lender is
 *   missing or invalid: its data is broken.
 */
async function readLateFees(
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
  const [borrower, lender, held, paid, booking] = await Promise.all([
    readWallet(tx, db, parties.borrowerId),
    readWallet(tx, db, parties.lenderId),
    hasTransaction(tx, db, parties.borrowerId, depositRowId(rentalRef.id)),
    Promise.all(
      days.map((day) => hasTransaction(tx, db, parties.lenderId, lateFeeRowId(rentalRef.id, day))),
    ),
    readLateBooking(tx, db, rental),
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
    booking,
  };
}

/** What [writeLateFees] leaves, for a caller that writes more in the same transaction. */
interface LateFeeResult {
  /** Whether anything was written. */
  changed: boolean;
  borrower: Wallet;
  lender: Wallet;
  /** The fees taken so far, those of this run included. */
  lateFees: number;
  /** The deposit not taken yet, after the fees of this run; 0 or more. */
  left: number;
}

/** One late day charged by [writeLateFees]. */
interface Fee {
  day: number;
  amount: number;
}

/** The chat message of a rental that becomes OVERDUE. */
export const OVERDUE_MESSAGE = "Return date passed · the rental is now overdue";

/**
 * Write step of the late fees at [now], inside the caller's transaction after [readLateFees]. An
 * ACTIVE rental past its `endDate` becomes OVERDUE, with [OVERDUE_MESSAGE] in the chat. Then each
 * late day due and not paid yet costs [feeOf] (none once the deposit is used up, and none if no
 * deposit was held): `heldAsDeposits -= fee` for the borrower, `available += fee` for the lender
 * (their wallet created if missing) with a `LATE_FEE` row `late_fee_<rentalId>_<day>`, the rental's
 * `lateFees += fee`, and a chat message per fee. The chat messages are seen by nobody and have
 * fixed ids (`late_0_overdue`, then `late_<day>_fee`), so they sort in this order.
 *
 * @param tx the transaction to write in.
 * @param db the Firestore database.
 * @param rentalRef the late rental.
 * @param state what [readLateFees] read in the same transaction.
 * @param now the current time.
 * @returns whether anything was written, and the wallets, late fees and deposit left after it.
 * @throws RequestError `internal` when the borrower's `heldAsDeposits` is below the fees: the data
 *   is broken, and nothing is written, OVERDUE included.
 */
function writeLateFees(
  tx: Transaction,
  db: Firestore,
  rentalRef: DocumentReference,
  state: LateFeeState,
  now: Date,
): LateFeeResult {
  const lateDays = lateDaysAt(state.endDate, now);
  const fees = state.held ? dueFees(state, lateDays) : [];
  const total = fees.reduce((sum, fee) => sum + fee.amount, 0);
  if (state.borrower.heldAsDeposits < total) {
    logger.error("Held deposits do not cover the late fees", {
      rentalId: rentalRef.id,
      total,
      heldAsDeposits: state.borrower.heldAsDeposits,
    });
    throw new RequestError("internal", "The borrower's held deposits do not cover the late fees.");
  }
  const becomesOverdue = lateDays > 0 && state.status !== OVERDUE;
  const borrower = { ...state.borrower, heldAsDeposits: state.borrower.heldAsDeposits - total };
  const lender = writeFees(tx, db, rentalRef.id, state, fees);
  if (total > 0) writeWallet(tx, db, state.parties.borrowerId, borrower);
  const lateFees = state.lateFees + total;
  const messages = [
    ...(becomesOverdue ? [{ id: "late_0_overdue", text: OVERDUE_MESSAGE }] : []),
    ...fees.map((fee) => ({
      id: `late_${fee.day}_fee`,
      text: `Late fee for day ${fee.day} · ${fee.amount} PP taken from the deposit`,
    })),
  ];
  const fields: DocumentData = {
    ...(becomesOverdue ? { status: OVERDUE } : {}),
    ...(total > 0 ? { lateFees } : {}),
  };
  messages.forEach(({ id, text }, index) =>
    writeWithSystemMessage(tx, rentalRef, text, index === 0 ? fields : {}, null, id),
  );
  return { changed: messages.length > 0, borrower, lender, lateFees, left: state.left - total };
}

/**
 * The fees of the late days up to [lateDays] that are not paid yet, each capped at what is left of
 * the deposit after the ones before; none of 0 PP.
 */
function dueFees(state: LateFeeState, lateDays: number): Fee[] {
  const fees: Fee[] = [];
  let left = state.left;
  for (let day = 1; day <= lateDays; day++) {
    const amount = state.paid[day - 1] ? 0 : feeOf(state.pricePerDay, left);
    if (amount > 0) {
      fees.push({ day, amount });
      left -= amount;
    }
  }
  return fees;
}

/** Pays [fees] into the lender's wallet, one `LATE_FEE` row each; returns the lender's wallet. */
function writeFees(
  tx: Transaction,
  db: Firestore,
  rentalId: string,
  state: LateFeeState,
  fees: Fee[],
): Wallet {
  let lender = state.lender;
  for (const fee of fees) {
    lender = { ...lender, available: lender.available + fee.amount };
    writeWallet(tx, db, state.parties.lenderId, lender, {
      id: lateFeeRowId(rentalId, fee.day),
      type: LATE_FEE,
      amount: fee.amount,
      itemTitle: state.itemTitle,
    });
  }
  return lender;
}

/**
 * Charges the late fees of one rental at [now], in one transaction for all the days due, and
 * extends its booked range to today while it is late. From late day 4 on, it instead marks its
 * item lost, unpublishes its listing with its booked range back to the rental's own days
 * (`writeLostListing`) and pays the rest of the deposit to the lender (`writeLost`) in the same
 * transaction, so a catch-up of missed days is all or nothing.
 *
 * @param rentalRef the rental to check.
 * @param now the current time.
 * @returns true if something was written, false if there was nothing to do.
 * @throws RequestError `internal` when the rental's data or the borrower's held deposits are
 *   broken; nothing is written then, LOST included.
 */
export async function chargeRentalLateFees(
  rentalRef: DocumentReference,
  now: Date,
): Promise<boolean> {
  const db = rentalRef.firestore;
  return db.runTransaction(async (tx) => {
    const state = await readLateFees(tx, db, rentalRef);
    if (!state) return false;
    const lost = isLostAt(state.endDate, now);
    const forfeited =
      lost && (await hasTransaction(tx, db, state.parties.lenderId, forfeitRowId(rentalRef.id)));
    const result = writeLateFees(tx, db, rentalRef, state, now);
    if (!lost) {
      // The nightly job only passes late rentals: only direct calls reach this guard.
      const extended =
        lateDaysAt(state.endDate, now) > 0 &&
        state.booking !== null &&
        writeBookingEnd(tx, state.booking, zurichDay(now));
      return result.changed || extended;
    }
    // The item is not coming back: its listing is unpublished, its range the rental's own days.
    if (state.booking) writeLostListing(tx, state.booking);
    writeLost(tx, db, rentalRef, {
      parties: state.parties,
      itemTitle: state.itemTitle,
      held: state.held,
      forfeited,
      rest: result.left,
      borrower: result.borrower,
      lender: result.lender,
    });
    return true;
  });
}

/**
 * Charges the late fees of every rental still ACTIVE or OVERDUE past its `endDate` at [now], and
 * marks lost those from late day 4 on (see [chargeRentalLateFees]). One failure is logged and does
 * not stop the others. The query is on `status` alone, so it needs no composite index; the date is
 * checked here, and a rental whose `endDate` is broken is kept so that it counts as failed.
 *
 * @param db the Firestore database.
 * @param now the current time, passed so that tests can set it.
 * @param charge handles one rental; tests pass one that records the rentals it is given.
 * @returns how many rentals were changed and how many failed.
 */
export async function chargeOverdueRentals(
  db: Firestore,
  now: Date,
  charge: typeof chargeRentalLateFees = chargeRentalLateFees,
): Promise<SweepCounts> {
  const rentals = await db
    .collection(RENTALS)
    .where("status", "in", RETURNABLE_STATUSES)
    .select("endDate")
    .get();
  const due = rentals.docs.filter((doc) => {
    const endDate = doc.get("endDate");
    return !isDateString(endDate) || lateDaysAt(endDate, now) > 0;
  });
  return runSweep(
    due.map((doc) => doc.ref),
    (ref) => charge(ref, now),
    (id) => `Could not charge the late fees of rental ${id}`,
  );
}
