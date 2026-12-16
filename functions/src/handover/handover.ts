// Made with Claude.

import {
  DocumentData,
  DocumentReference,
  FieldValue,
  Firestore,
  Transaction,
} from "firebase-admin/firestore";
import {
  CODE_HASH_FIELDS,
  HandoverPhase,
  handoverCodeRef,
  isSameCode,
  writeNewHandoverCode,
} from "./handoverCode";
import { writeWithSystemMessage } from "../negotiation/negotiation";
import {
  PAID_STATUSES,
  isLenderPaid,
  readLenderPayment,
  writeLenderPayment,
} from "../wallet/payLender";
import {
  RENTAL_CHANGED,
  RequestError,
  asFields,
  dayNumber,
  isDateString,
  parseText,
  requireParties,
} from "../shared/rentalRules";
import { zurichDay } from "../shared/serverToday";
import { readLateBooking, writeBookingEnd } from "../rental/lateBooking";
import { readDepositSettlement, writeDepositSettlement } from "../wallet/wallet";
import {
  ACCEPTED,
  ACTIVE,
  CLOSED,
  DISPUTED,
  DISPUTES,
  OVERDUE,
  RENTALS,
  RETURNED,
  RentalStatus,
} from "../shared/firestoreNames";

/**
 * The reason (`details.reason`) of a refused scan whose code is wrong, read by the app, see
 * docs/ARCHITECTURE.md. A rental that changed meanwhile is `RENTAL_CHANGED` (rentalRules.ts).
 */
export const WRONG_CODE = "WRONG_CODE";

/**
 * The reason (`details.reason`) of a refused pickup scan that is not on the rental's first day in
 * Zurich, read by the app. A price the borrower cannot pay is `INSUFFICIENT_FUNDS` (wallet.ts).
 */
export const NOT_PICKUP_DAY = "NOT_PICKUP_DAY";

/**
 * The statuses a rental reaches only once its item is back: a return scan on one of them was
 * already confirmed, so it succeeds and changes nothing.
 */
export const ALREADY_RETURNED_STATUSES: RentalStatus[] = [RETURNED, CLOSED, DISPUTED];

/** The statuses in which the item can be given back: out, late or not. */
export const RETURNABLE_STATUSES: RentalStatus[] = [ACTIVE, OVERDUE];

/** What the receiving person's phone sends once it has scanned the other person's QR code. */
export interface HandoverScan {
  rentalId: string;
  code: string;
  /**
   * When a scan made offline was made, by the server's clock as the phone works it out offline
   * (`ServerClock`); missing for a scan sent at once.
   */
  scannedAt?: Date;
}

/** A scan with the handover it belongs to, as `confirmHandover` receives it. */
export interface PhaseScan extends HandoverScan {
  phase: HandoverPhase;
}

/** The longest code accepted: real codes have 43 characters (see handoverCode.ts). */
const MAX_CODE_LENGTH = 200;

/** How many days after the pickup day a pickup scanned offline on that day may still arrive. */
export const LATE_SCAN_DAYS = 1;

/**
 * The input of `confirmHandover`: `{rentalId, phase, code, scannedAt?}`, with `phase` `PICKUP` or
 * `RETURN` and `scannedAt` in epoch milliseconds. The code is kept exactly as scanned, not trimmed.
 * Throws an `invalid-argument` error if a field is wrong.
 */
export function parseHandoverScan(data: unknown): PhaseScan {
  const fields = asFields(data);
  const rentalId = parseText(fields.rentalId, "rentalId");
  const phase = fields.phase;
  if (phase !== "PICKUP" && phase !== "RETURN") {
    throw new RequestError("invalid-argument", "The phase must be PICKUP or RETURN.");
  }
  const code = fields.code;
  if (typeof code !== "string" || code === "" || code.length > MAX_CODE_LENGTH) {
    throw new RequestError("invalid-argument", "code is required.");
  }
  const scannedAt = fields.scannedAt;
  if (scannedAt == null) return { rentalId, phase, code };
  if (typeof scannedAt !== "number" || !Number.isSafeInteger(scannedAt) || scannedAt < 0) {
    throw new RequestError("invalid-argument", "scannedAt must be a time in milliseconds.");
  }
  return { rentalId, phase, code, scannedAt: new Date(scannedAt) };
}

/**
 * True when a pickup scan of a rental starting on [startDate] may be confirmed at [now]. A scan
 * sent at once ([scannedAt] missing) must arrive on that day, in Zurich. A scan made offline must
 * have been made on that day and not after [now], and may arrive up to [LATE_SCAN_DAYS] later, so
 * a phone that is back online only the next day still confirms it. The code still proves that the
 * two phones met.
 */
export function isPickupOnTime(startDate: unknown, now: Date, scannedAt?: Date): boolean {
  const today = zurichDay(now);
  if (scannedAt === undefined) return today === startDate;
  const scanDay = zurichDay(scannedAt);
  return (
    scanDay === startDate &&
    scannedAt.getTime() <= now.getTime() &&
    dayNumber(today) <= dayNumber(scanDay) + LATE_SCAN_DAYS
  );
}

/**
 * True when [today] (`YYYY-MM-DD`) is a return day of a rental whose last day is [endDate]: that
 * day or any later one, as a late item can still be given back. False for an [endDate] that is not
 * a date.
 */
export function isReturnDay(today: string, endDate: unknown): boolean {
  return isDateString(endDate) && today >= endDate;
}

/**
 * True when the item of [rental] can be given back on [today] (`YYYY-MM-DD`): on a return day
 * ([isReturnDay]), or on any day once its lender accepted an early return (`earlyReturnAcceptedAt`,
 * written by `acceptEarlyReturn`, see earlyReturn.ts).
 */
export function canReturnOn(today: string, rental: DocumentData): boolean {
  return rental.earlyReturnAcceptedAt != null || isReturnDay(today, rental.endDate);
}

/**
 * Confirms the pickup of [scan.rentalId] scanned by [callerId], in one transaction: the rental
 * becomes ACTIVE with `pickedUpAt`, the lender is paid the rental price held at request (see
 * payLender.ts; not again if they already were), a SYSTEM message says it started, and the pickup
 * code and its fingerprint are deleted, as they are used up. The checks run in this order: the
 * rental exists, the caller is its borrower (the person receiving the item), then, if the rental
 * was already picked up, the call succeeds and changes nothing (a second scan, or one sent twice);
 * otherwise the rental is ACCEPTED, the scan is on its first day ([isPickupOnTime]), the code is
 * the one the lender's phone shows, and the price is held. The server trusts the app's order: the
 * photos are not checked. A rental accepted before the return code existed gets it here, in the
 * same transaction, so it can still be given back.
 *
 * @throws RequestError `not-found`; `permission-denied` (not the borrower); `failed-precondition`
 *   with the reason `RENTAL_CHANGED` (no longer ACCEPTED, e.g. cancelled), [NOT_PICKUP_DAY]
 *   (outside the pickup day), `WRONG_CODE`, or `INSUFFICIENT_FUNDS` (the rental price is not held
 *   and `available` does not cover it); `internal` for a rental
 *   with no valid borrower, lender or price. Nothing is written then.
 */
export async function confirmPickup(
  db: Firestore,
  callerId: string,
  scan: HandoverScan,
  now: Date,
): Promise<void> {
  const rentalRef = db.collection(RENTALS).doc(scan.rentalId);
  const codeRef = handoverCodeRef(rentalRef, "PICKUP");
  await db.runTransaction(async (tx) => {
    const rental = (await tx.get(rentalRef)).data();
    if (!rental) {
      throw new RequestError("not-found", "This rental does not exist.");
    }
    if (callerId !== rental.borrowerId) {
      throw new RequestError("permission-denied", "Only the borrower confirms the pickup.");
    }
    if (PAID_STATUSES.includes(rental.status)) return;
    if (rental.status !== ACCEPTED) {
      throw new RequestError("failed-precondition", "This rental can no longer be picked up.", {
        reason: RENTAL_CHANGED,
      });
    }
    if (!isPickupOnTime(rental.startDate, now, scan.scannedAt)) {
      throw new RequestError("failed-precondition", "The pickup is on the rental's first day.", {
        reason: NOT_PICKUP_DAY,
      });
    }
    const code = (await tx.get(codeRef)).get("code");
    if (!isSameCode(scan.code, code)) {
      throw new RequestError("failed-precondition", "This is not the code of this pickup.", {
        reason: WRONG_CODE,
      });
    }
    // The payment's reads, before any write of the transaction.
    const parties = requireParties(rental);
    const payment = (await isLenderPaid(tx, db, parties, scan.rentalId))
      ? null
      : await readLenderPayment(tx, db, rental, parties, scan.rentalId);
    // The return code and its fingerprint are always written together, so a rental with no return
    // fingerprint has no return code: it was accepted before the return code existed.
    const hasReturnCode = typeof rental[CODE_HASH_FIELDS.RETURN] === "string";
    const returnCodeFields = hasReturnCode ? {} : writeNewHandoverCode(tx, rentalRef, "RETURN");
    tx.delete(codeRef);
    writeWithSystemMessage(
      tx,
      rentalRef,
      "Picked up · rental started",
      {
        status: ACTIVE,
        pickedUpAt: FieldValue.serverTimestamp(),
        [CODE_HASH_FIELDS.PICKUP]: FieldValue.delete(),
        ...returnCodeFields,
      },
      callerId,
    );
    if (payment) writeLenderPayment(tx, db, scan.rentalId, payment);
  });
}

/**
 * Confirms the return of [scan.rentalId] scanned by [callerId], in one transaction: the rental
 * becomes RETURNED with `returnedAt`, the booked range of a late return ends on the return day in
 * Zurich (lateBooking.ts; an on-time one already does), a SYSTEM message says it waits for the
 * lender's check, and
 * the return code and its fingerprint are deleted, as they are used up. The checks run in this
 * order: the rental exists, the caller is its lender (the person receiving the item back), then,
 * if the rental was already returned ([ALREADY_RETURNED_STATUSES]), the call succeeds and changes
 * nothing (a second scan, or one sent twice); otherwise the rental is ACTIVE or OVERDUE
 * ([RETURNABLE_STATUSES]), today in Zurich at
 * [now] is a return day or an early return was accepted ([canReturnOn]), and the code is the one
 * the borrower's phone shows. No
 * money moves: the lender's check that follows decides about the deposit. The server trusts the
 * app's order: the photos are not checked.
 *
 * @throws RequestError `not-found`; `permission-denied` (not the lender); `failed-precondition`
 *   with the reason `RENTAL_CHANGED` (neither ACTIVE nor OVERDUE, e.g. lost) or `WRONG_CODE`, or
 *   with no reason before the rental's last day, unless an early return was accepted. Nothing is
 *   written then.
 */
export async function confirmReturn(
  db: Firestore,
  callerId: string,
  scan: HandoverScan,
  now: Date,
): Promise<void> {
  const rentalRef = db.collection(RENTALS).doc(scan.rentalId);
  const codeRef = handoverCodeRef(rentalRef, "RETURN");
  await db.runTransaction(async (tx) => {
    const rental = (await tx.get(rentalRef)).data();
    if (!rental) {
      throw new RequestError("not-found", "This rental does not exist.");
    }
    if (callerId !== rental.ownerId) {
      throw new RequestError("permission-denied", "Only the lender confirms the return.");
    }
    if (ALREADY_RETURNED_STATUSES.includes(rental.status)) return;
    if (!RETURNABLE_STATUSES.includes(rental.status)) {
      throw new RequestError("failed-precondition", "This rental can no longer be returned.", {
        reason: RENTAL_CHANGED,
      });
    }
    if (!canReturnOn(zurichDay(now), rental)) {
      throw new RequestError("failed-precondition", "The return is from the rental's last day on.");
    }
    const code = (await tx.get(codeRef)).get("code");
    if (!isSameCode(scan.code, code)) {
      throw new RequestError("failed-precondition", "This is not the code of this return.", {
        reason: WRONG_CODE,
      });
    }
    const booking = await readLateBooking(tx, db, rental);
    tx.delete(codeRef);
    if (booking) writeBookingEnd(tx, booking, zurichDay(now));
    writeWithSystemMessage(
      tx,
      rentalRef,
      "Returned · waiting for the lender's check",
      {
        status: RETURNED,
        returnedAt: FieldValue.serverTimestamp(),
        [CODE_HASH_FIELDS.RETURN]: FieldValue.delete(),
      },
      callerId,
    );
  });
}

/**
 * Answers "Item is fine" for [rentalId], sent by [callerId], in one transaction: the deposit left
 * after the late fees goes back to the borrower (`writeDepositSettlement`, a release), the rental
 * becomes CLOSED with `closedAt` at the server time, and a SYSTEM message, seen by the lender,
 * says how much came back ("Item is fine · N PP back to the borrower"), or only that the rental
 * closed when nothing moved (a deposit of 0, or one that was never held). The checks run in this
 * order: the rental exists, the caller is its lender, then, if the rental is CLOSED and has no
 * dispute, the call succeeds and changes nothing (the same answer sent twice, which keeps the
 * first `closedAt`); otherwise the rental must be RETURNED. All reads come before the first write.
 *
 * @param db the Firestore database.
 * @param callerId the user answering, who must be the rental's lender.
 * @param rentalId the rental whose returned item is fine.
 * @throws RequestError `not-found`; `permission-denied` (not the lender); `failed-precondition`
 *   with the reason `RENTAL_CHANGED` when the rental is no longer RETURNED (e.g. damage was
 *   flagged first, or it closed through a dispute); `internal` for a rental with no valid borrower
 *   or lender, or when the borrower's held deposits do not cover the deposit. Nothing is written
 *   then.
 */
export async function confirmReturnOk(
  db: Firestore,
  callerId: string,
  rentalId: string,
): Promise<void> {
  const rentalRef = db.collection(RENTALS).doc(rentalId);
  const disputeRef = db.collection(DISPUTES).doc(rentalId);
  await db.runTransaction(async (tx) => {
    const [rentalSnap, disputeSnap] = await Promise.all([tx.get(rentalRef), tx.get(disputeRef)]);
    const rental = rentalSnap.data();
    if (!rental) {
      throw new RequestError("not-found", "This rental does not exist.");
    }
    if (callerId !== rental.ownerId) {
      throw new RequestError("permission-denied", "Only the lender confirms the item is fine.");
    }
    // A rental closed by a dispute has its document: that is not this answer.
    if (rental.status === CLOSED && !disputeSnap.exists) return;
    if (rental.status !== RETURNED) {
      throw new RequestError("failed-precondition", "This rental is no longer returned.", {
        reason: RENTAL_CHANGED,
      });
    }
    await closeReturned(tx, db, rentalRef, rental, "Item is fine", callerId);
  });
}

/**
 * Closes the returned [rental] as if the item were fine, in [tx]: the deposit less its late fees
 * goes back to the borrower, the rental becomes CLOSED with `closedAt`, and a SYSTEM message says
 * "[label] · N PP back to the borrower", or "[label] · rental closed" when nothing moved. Used by
 * "Item is fine" and by the return-check deadline. Reads before it writes, so it must come after
 * every other read of [tx].
 *
 * @param actorId the participant who has seen the message, or null for nobody (a scheduled job).
 * @throws RequestError `internal` when the borrower's `heldAsDeposits` does not cover the deposit.
 */
export async function closeReturned(
  tx: Transaction,
  db: Firestore,
  rentalRef: DocumentReference,
  rental: DocumentData,
  label: string,
  actorId: string | null,
): Promise<void> {
  const parties = requireParties(rental);
  const state = await readDepositSettlement(tx, db, parties, rentalRef.id);
  const shares = writeDepositSettlement(tx, db, parties, rentalRef.id, rental, state, {
    kind: "release",
  });
  const text =
    shares.borrower > 0
      ? `${label} · ${shares.borrower} PP back to the borrower`
      : `${label} · rental closed`;
  writeWithSystemMessage(
    tx,
    rentalRef,
    text,
    { status: CLOSED, closedAt: FieldValue.serverTimestamp() },
    actorId,
  );
}
