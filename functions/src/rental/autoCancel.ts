// Made with Claude.

import { DocumentReference, Firestore, Transaction } from "firebase-admin/firestore";
import { readAcceptedCancel, readCancel, writeCancel } from "./cancel";
import { RequestError, isDateString, readRange, requirePerson } from "../shared/rentalRules";
import { zurichDay } from "../shared/serverToday";
import { SweepCounts, runSweep } from "../shared/sweep";
import { ACCEPTED, ACTIVE, LOST, OVERDUE, RENTALS, RentalStatus } from "../shared/firestoreNames";

/** The SYSTEM message of a rental cancelled because the item is not back. */
export const AUTO_CANCEL_TEXT = "Cancelled · the item isn't back from the previous rental";

/** The statuses of another rental of the listing that mean the item is not back yet. */
export const BLOCKING_STATUSES: RentalStatus[] = [ACTIVE, OVERDUE, LOST];

/**
 * The hour in Zurich from which the job cancels on the pickup day. It waits until noon, as decided
 * with the team, so that a return scanned offline in the morning can still sync and unblock the
 * rental.
 */
export const AUTO_CANCEL_HOUR = 12;

// The hour in Zurich, not in UTC: noon in Zurich is 11:00 UTC in winter and 10:00 UTC in summer.
const zurichHour = new Intl.DateTimeFormat("en-US", {
  timeZone: "Europe/Zurich",
  hour: "numeric",
  hourCycle: "h23",
});

/**
 * True when the auto-cancel is due at [now] for a rental starting on [startDate]: that day is
 * before today in Zurich, or is today and it is [AUTO_CANCEL_HOUR] or later there. An invalid date
 * is never due.
 *
 * @param startDate the rental's first day, as stored.
 * @param now the current time.
 */
export function isAutoCancelDueAt(startDate: unknown, now: Date): boolean {
  if (!isDateString(startDate)) return false;
  const today = zurichDay(now);
  // A missed run must not leave the money held, and a rental still blocked after its pickup day
  // was already blocked on it.
  if (startDate < today) return true;
  if (startDate !== today) return false;
  const hour = zurichHour.formatToParts(now).find((part) => part.type === "hour")?.value;
  return Number(hour) >= AUTO_CANCEL_HOUR;
}

/**
 * Cancels every ACCEPTED rental whose auto-cancel is due at [now] and whose item is not back from
 * another rental of the same listing. One failure is logged and does not stop the others; the next
 * run retries it. The query is on `status` alone; the day is checked here.
 *
 * @param db the Firestore database.
 * @param now the current time, passed so that tests can set it.
 * @param cancel handles one rental; tests pass one that records the rentals it is given.
 * @returns how many rentals were cancelled and how many failed.
 */
export async function autoCancelBlockedRentals(
  db: Firestore,
  now: Date,
  cancel: typeof autoCancelRental = autoCancelRental,
): Promise<SweepCounts> {
  // `startDate <= today` would be a range, which with `status ==` needs a composite index we don't
  // have; ACCEPTED rentals are few and only two fields are read.
  const rentals = await db
    .collection(RENTALS)
    .where("status", "==", ACCEPTED)
    .select("startDate", "listingId")
    .get();
  const due = rentals.docs.filter((doc) => isAutoCancelDueAt(doc.get("startDate"), now));
  return runSweep(
    due.map((doc) => doc.ref),
    (ref) => cancel(ref, now),
    (id) => `Could not auto-cancel the rental ${id}`,
  );
}

/**
 * Cancels one rental, in one transaction, if it is still ACCEPTED, its auto-cancel is due at [now],
 * and another rental of its listing is ACTIVE, OVERDUE or LOST. It does what a participant's cancel
 * of an accepted rental does (`writeCancel`): the price and the deposit go back to the borrower,
 * with the SYSTEM message [AUTO_CANCEL_TEXT], seen by nobody. All reads come before any write.
 *
 * @param rentalRef the rental to check.
 * @param now the current time.
 * @returns true if the rental was cancelled, false if there was nothing to do; nothing is written
 *   then, so a second run, or two runs at once, cancel once.
 * @throws RequestError `internal` for a rental with no listing, no valid dates, parties or deposit,
 *   or a wallet that does not cover the money to give back. Nothing is written then.
 */
export async function autoCancelRental(
  rentalRef: DocumentReference,
  now: Date,
): Promise<boolean> {
  const db = rentalRef.firestore;
  return db.runTransaction(async (tx) => {
    // Read again, with the listing's other rentals below: a pickup or a return scanned since the
    // query must stop the cancel.
    const rental = (await tx.get(rentalRef)).data();
    if (rental?.status !== ACCEPTED || !isAutoCancelDueAt(rental.startDate, now)) return false;
    // requirePerson checks any id that must be a non-empty string, not only a person's.
    const listingId = requirePerson(rental.listingId, "listing");
    if (!(await isItemOut(tx, db, listingId, rentalRef.id, rental.startDate))) return false;
    const dates = readRange({ start: rental.startDate, end: rental.endDate });
    if (!dates) {
      throw new RequestError("internal", "The rental has no valid dates.");
    }
    const accepted = await readAcceptedCancel(tx, db, rentalRef.id, rental, dates);
    const reads = await readCancel(tx, db, rentalRef.id, rental, accepted);
    writeCancel(tx, db, rentalRef, rental, reads, AUTO_CANCEL_TEXT, null);
    return true;
  });
}

/**
 * True if an earlier rental of [listingId], other than [rentalId], still has the item: one that is
 * ACTIVE, OVERDUE or LOST and does not start on or after [startDate], this rental's first day. A
 * later rental picked up meanwhile (a one-day rental's successor can start two days after it) does
 * not count; one with no valid start date does, as before dates were checked.
 */
export async function isItemOut(
  tx: Transaction,
  db: Firestore,
  listingId: string,
  rentalId: string,
  startDate: string,
): Promise<boolean> {
  // An equality filter on `listingId` alone, so no composite index is needed; the status and the
  // day are checked here.
  const rentals = await tx.get(db.collection(RENTALS).where("listingId", "==", listingId));
  return rentals.docs.some((doc) => {
    const otherStart = doc.get("startDate");
    const startsLater = isDateString(otherStart) && otherStart >= startDate;
    return doc.id !== rentalId && BLOCKING_STATUSES.includes(doc.get("status")) && !startsLater;
  });
}
