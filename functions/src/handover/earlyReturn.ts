// Made with Claude.

import { FieldValue, Firestore } from "firebase-admin/firestore";
import { isReturnDay } from "./handover";
import { writeWithSystemMessage } from "../negotiation/negotiation";
import { RENTAL_CHANGED, RequestError } from "../shared/rentalRules";
import { zurichDay } from "../shared/serverToday";
import { ACTIVE, RENTALS } from "../shared/firestoreNames";

/** The SYSTEM message added to the chat when the lender accepts an early return. */
export const EARLY_RETURN_MESSAGE = "Early return accepted · the item can be given back now";

/**
 * Accepts an early return of [rentalId], sent by [callerId], in one transaction: the rental gets
 * `earlyReturnAcceptedAt` at the server time, so the return scan (`confirmReturn`, through
 * `canReturnOn`) is accepted before its last day, and a SYSTEM message, seen by the lender, says so.
 * The checks run in this order: the rental exists, the caller is its lender, then, if an early
 * return was already accepted, the call succeeds and changes nothing (sent twice); otherwise the
 * rental must be ACTIVE and today in Zurich at [now] before its last day, as the return is open
 * from that day on anyway. No money moves, and the price of the unused days is not given back.
 *
 * @param db the Firestore database.
 * @param callerId the user accepting, who must be the rental's lender.
 * @param rentalId the rental whose item may come back early.
 * @param now the server's time.
 * @throws RequestError `not-found`; `permission-denied` (not the lender); `failed-precondition`
 *   with the reason `RENTAL_CHANGED` when the rental is not ACTIVE (e.g. already returned), or with
 *   no reason from its last day on. Nothing is written then.
 */
export async function acceptEarlyReturn(
  db: Firestore,
  callerId: string,
  rentalId: string,
  now: Date,
): Promise<void> {
  const rentalRef = db.collection(RENTALS).doc(rentalId);
  await db.runTransaction(async (tx) => {
    const rental = (await tx.get(rentalRef)).data();
    if (!rental) {
      throw new RequestError("not-found", "This rental does not exist.");
    }
    if (callerId !== rental.ownerId) {
      throw new RequestError("permission-denied", "Only the lender accepts an early return.");
    }
    if (rental.earlyReturnAcceptedAt != null) return;
    if (rental.status !== ACTIVE) {
      throw new RequestError(
        "failed-precondition",
        "This rental can no longer be returned early.",
        {
          reason: RENTAL_CHANGED,
        },
      );
    }
    if (isReturnDay(zurichDay(now), rental.endDate)) {
      throw new RequestError("failed-precondition", "The return is already open.");
    }
    writeWithSystemMessage(
      tx,
      rentalRef,
      EARLY_RETURN_MESSAGE,
      { earlyReturnAcceptedAt: FieldValue.serverTimestamp() },
      callerId,
    );
  });
}
