// Made with Claude.

import { DocumentReference, Firestore, Timestamp } from "firebase-admin/firestore";
import { closeReturned } from "./handover";
import { SweepCounts, runSweep } from "../shared/sweep";
import { RENTALS, RETURNED } from "../shared/firestoreNames";

/** How long the lender has, from the return scan, to answer the return check. */
export const RETURN_CHECK_HOURS = 48;

/** The label of the SYSTEM message when the return check closes by itself. */
export const RETURN_CHECK_TIMEOUT_LABEL = `No damage flagged in ${RETURN_CHECK_HOURS} hours`;

const HOUR_MS = 60 * 60 * 1000;

/**
 * Whether the return check of a rental returned at [returnedAt] is over at [now]: from
 * [RETURN_CHECK_HOURS] hours after the return scan. A missing or malformed `returnedAt` (a rental
 * returned before it was stored) is never due, as its deadline is not known.
 */
export function isReturnCheckDueAt(returnedAt: unknown, now: Date): boolean {
  if (!(returnedAt instanceof Timestamp)) return false;
  return now.getTime() >= returnedAt.toMillis() + RETURN_CHECK_HOURS * HOUR_MS;
}

/**
 * Closes every RETURNED rental whose lender has not answered the return check in time, as if they
 * had answered "Item is fine" (see [closeUncheckedReturn]). Each rental runs in its own
 * transaction; one that fails is logged and retried at the next run.
 *
 * @param close closes one rental; replaced in tests.
 */
export async function closeUncheckedReturns(
  db: Firestore,
  now: Date,
  close: (ref: DocumentReference, now: Date) => Promise<boolean> = closeUncheckedReturn,
): Promise<SweepCounts> {
  const returned = await db
    .collection(RENTALS)
    .where("status", "==", RETURNED)
    .select("returnedAt")
    .get();
  const due = returned.docs
    .filter((doc) => isReturnCheckDueAt(doc.get("returnedAt"), now))
    .map((doc) => doc.ref);
  return runSweep(
    due,
    (ref) => close(ref, now),
    (id) => `Could not close the unchecked return ${id}`,
  );
}

/**
 * Closes [rentalRef] if it is still RETURNED and its return check is over at [now]: the deposit
 * less its late fees goes back to the borrower, the rental becomes CLOSED with `closedAt`, and a
 * SYSTEM message, seen by nobody, says "[RETURN_CHECK_TIMEOUT_LABEL] · N PP back to the borrower".
 * A rental the lender answered meanwhile ("Item is fine" or "Flag damage") is no longer RETURNED
 * and is left alone, so it never closes twice.
 *
 * @returns true if it closed the rental.
 * @throws RequestError `internal` when the borrower's `heldAsDeposits` does not cover the deposit:
 *   the transaction then writes nothing.
 */
export async function closeUncheckedReturn(
  rentalRef: DocumentReference,
  now: Date,
): Promise<boolean> {
  const db = rentalRef.firestore;
  return db.runTransaction(async (tx) => {
    const rental = (await tx.get(rentalRef)).data();
    if (rental?.status !== RETURNED || !isReturnCheckDueAt(rental.returnedAt, now)) return false;
    await closeReturned(tx, db, rentalRef, rental, RETURN_CHECK_TIMEOUT_LABEL, null);
    return true;
  });
}
