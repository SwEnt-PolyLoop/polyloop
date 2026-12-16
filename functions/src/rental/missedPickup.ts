// Made with Claude.

import { DocumentData, DocumentReference, Firestore, Transaction } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { LATE_SCAN_DAYS } from "../handover/handover";
import {
  LenderPayment,
  isLenderPaid,
  readLenderPayment,
  writeLenderPayment,
} from "../wallet/payLender";
import { isItemOut } from "./autoCancel";
import { AcceptedCancel, readAcceptedCancel, readCancel, writeCancel } from "./cancel";
import { RequestError, dayNumber, isDateString, readRange } from "../shared/rentalRules";
import { zurichDay } from "../shared/serverToday";
import { SweepCounts, runSweep } from "../shared/sweep";
import { Wallet } from "../wallet/wallet";
import { ACCEPTED, RENTALS } from "../shared/firestoreNames";

/** The SYSTEM message of a rental cancelled because nobody picked the item up. */
export const MISSED_PICKUP_TEXT =
  "Cancelled · the item wasn't picked up · the rental price was paid to the lender";

/**
 * The SYSTEM message of a missed pickup cancelled with everything given back: its pickup day came
 * before [MISSED_PICKUP_CHARGED_FROM], or a price never held that the borrower cannot pay.
 */
export const MISSED_PICKUP_REFUND_TEXT =
  "Cancelled · the item wasn't picked up · the rental price and the deposit were given back";

/**
 * The first pickup day whose missed pickup charges the borrower: the day this rule was deployed.
 * Rentals accepted while what happens to a missed pickup was not decided yet, and stuck in
 * ACCEPTED since, are cancelled with everything given back instead of charged retroactively.
 */
export const MISSED_PICKUP_CHARGED_FROM = "2026-12-16";

/** Set to true on a rental cancelled as a missed pickup; only this job writes it. */
export const MISSED_PICKUP_FIELD = "missedPickup";

/**
 * True when a rental starting on [startDate] is a missed pickup at [now]: the last day on which a
 * pickup scanned offline on its first day can still sync ([LATE_SCAN_DAYS] after it) is over, in
 * Zurich. Waiting for that day keeps the job from cancelling a rental picked up offline whose scan
 * has not reached the server yet. An invalid date is never due.
 *
 * @param startDate the rental's first day, as stored.
 * @param now the current time.
 */
export function isMissedPickupDueAt(startDate: unknown, now: Date): boolean {
  if (!isDateString(startDate)) return false;
  return dayNumber(zurichDay(now)) > dayNumber(startDate) + LATE_SCAN_DAYS;
}

/**
 * Cancels every ACCEPTED rental whose pickup was missed at [now] ([isMissedPickupDueAt]). One
 * failure is logged and does not stop the others; the next run retries it. The query is on
 * `status` alone; the day is checked here.
 *
 * @param db the Firestore database.
 * @param now the current time, passed so that tests can set it.
 * @param chargedFrom the first pickup day that is charged; tests set it.
 * @param cancel handles one rental; tests pass one that records the rentals it is given.
 * @returns how many rentals were cancelled and how many failed.
 */
export async function cancelMissedPickups(
  db: Firestore,
  now: Date,
  chargedFrom: string = MISSED_PICKUP_CHARGED_FROM,
  cancel: typeof cancelMissedPickup = cancelMissedPickup,
): Promise<SweepCounts> {
  // Like the auto-cancel: `startDate <` a day would be a range, which with `status ==` needs a
  // composite index; ACCEPTED rentals are few and one field is read.
  const rentals = await db
    .collection(RENTALS)
    .where("status", "==", ACCEPTED)
    .select("startDate")
    .get();
  const due = rentals.docs.filter((doc) => isMissedPickupDueAt(doc.get("startDate"), now));
  return runSweep(
    due.map((doc) => doc.ref),
    (ref) => cancel(ref, now, chargedFrom),
    (id) => `Could not cancel the missed pickup ${id}`,
  );
}

/**
 * Cancels one missed pickup, in one transaction, if the rental is still ACCEPTED, its pickup was
 * missed at [now] and its item is not out with an earlier rental of the listing (the auto-cancel
 * gives everything back for those, as the borrower could not pick it up).
 *
 * When its pickup day is on or after [chargedFrom] ([MISSED_PICKUP_CHARGED_FROM]), the borrower kept the days
 * blocked, so the lender is paid the rental price held since the request, as the pickup scan would
 * have paid it (`writeLenderPayment`, the `RENTAL_PAYMENT` row `rental_payment_<rentalId>`), and
 * only the deposit goes back (`DEPOSIT_RELEASED`). The rental gets [MISSED_PICKUP_FIELD] and the
 * SYSTEM message [MISSED_PICKUP_TEXT]. An earlier pickup day, or a price never held that the
 * borrower's `available` does not cover, is cancelled like any accepted rental instead, with the
 * held price and the deposit given back and [MISSED_PICKUP_REFUND_TEXT]: otherwise the rental would
 * fail every hour and keep the deposit held. Either way it is a cancel of an accepted rental
 * (`writeCancel`): CANCELLED with `cancelledAt`, no offer, no addresses, both handover codes
 * deleted, and the days back in the listing; the message is seen by nobody. All reads come before
 * any write.
 *
 * @param rentalRef the rental to check.
 * @param now the current time.
 * @param chargedFrom the first pickup day that is charged; tests set it.
 * @returns true if the rental was cancelled, false if there was nothing to do; nothing is written
 *   then, so a second run, or two runs at once, cancel and pay once.
 * @throws RequestError `internal` for a rental with no listing, no valid dates, parties, price or
 *   deposit, or a held price or deposit the wallet does not cover. Nothing is written then.
 */
export async function cancelMissedPickup(
  rentalRef: DocumentReference,
  now: Date,
  chargedFrom: string = MISSED_PICKUP_CHARGED_FROM,
): Promise<boolean> {
  const db = rentalRef.firestore;
  return db.runTransaction(async (tx) => {
    // Read again: a pickup scan that synced since the query must stop the cancel.
    const rental = (await tx.get(rentalRef)).data();
    if (rental?.status !== ACCEPTED || !isMissedPickupDueAt(rental.startDate, now)) return false;
    const dates = readRange({ start: rental.startDate, end: rental.endDate });
    if (!dates) {
      throw new RequestError("internal", "The rental has no valid dates.");
    }
    const accepted = await readAcceptedCancel(tx, db, rentalRef.id, rental, dates);
    if (await isItemOut(tx, db, accepted.listingId, rentalRef.id, rental.startDate)) return false;
    const charged = rental.startDate >= chargedFrom;
    const payment = charged ? await readPayment(tx, db, rentalRef.id, rental, accepted) : null;
    if (payment === undefined || !charged) {
      const reads = await readCancel(tx, db, rentalRef.id, rental, accepted);
      writeCancel(tx, db, rentalRef, rental, reads, MISSED_PICKUP_REFUND_TEXT, null);
      return true;
    }
    // The deposit is released on the borrower's balances once the price has left them, so both
    // moves land in the one wallet the settlement writes last.
    const borrower = payment ? afterPayment(payment) : accepted.settlement.borrower;
    if (payment) writeLenderPayment(tx, db, rentalRef.id, payment);
    writeCancel(
      tx,
      db,
      rentalRef,
      rental,
      {
        accepted: { ...accepted, settlement: { ...accepted.settlement, borrower } },
        priceBack: null,
      },
      MISSED_PICKUP_TEXT,
      null,
      // Tells the app that the price went to the lender, not back to the borrower.
      { [MISSED_PICKUP_FIELD]: true },
    );
    return true;
  });
}

/**
 * The lender's payment for a missed pickup: null when the lender's row already exists (paid by an
 * earlier run), and undefined when the price was never held and the borrower's `available` does
 * not cover it, so the rental is cancelled with nothing to pay.
 */
async function readPayment(
  tx: Transaction,
  db: Firestore,
  rentalId: string,
  rental: DocumentData,
  accepted: AcceptedCancel,
): Promise<LenderPayment | null | undefined> {
  if (await isLenderPaid(tx, db, accepted.parties, rentalId)) return null;
  try {
    return await readLenderPayment(tx, db, rental, accepted.parties, rentalId);
  } catch (error) {
    if (!(error instanceof RequestError) || error.code !== "failed-precondition") throw error;
    logger.warn("Missed pickup cancelled without paying the lender", { rentalId });
    return undefined;
  }
}

/** The borrower's balances once [payment] has paid the lender (see `writeLenderPayment`). */
function afterPayment(payment: LenderPayment): Wallet {
  const { borrower, price } = payment;
  return payment.fromHeld
    ? { ...borrower, heldForRentals: borrower.heldForRentals - price }
    : { ...borrower, available: borrower.available - price };
}
