// Made with Claude.

import {
  DocumentData,
  DocumentReference,
  FieldValue,
  Firestore,
  Transaction,
} from "firebase-admin/firestore";
import { RENTAL_CHANGED } from "../shared/rentalRules";
import { CODE_HASH_FIELDS, HANDOVER_CODES } from "../handover/handoverCode";
import { writeWithSystemMessage } from "../negotiation/negotiation";
import {
  DateRange,
  RequestError,
  firstDayStart,
  Parties,
  isValidDeposit,
  readRange,
  requireParties,
  requirePerson,
} from "../shared/rentalRules";
import {
  DepositSettlement,
  PriceRelease,
  Wallet,
  readDepositSettlement,
  readPriceRelease,
  readWallet,
  releasePrice,
  writeDepositSettlement,
  writePriceRelease,
} from "../wallet/wallet";

/** The status of a cancelled rental. */
export const CANCELLED = "CANCELLED";

/** The reason the app reads (`details.reason`) when an accepted rental's first day has come. */
export const TOO_LATE = "TOO_LATE";

const REQUESTED = "REQUESTED";
const ACCEPTED = "ACCEPTED";

/** What cancelling an accepted rental undoes, read before any write of the transaction. */
export interface AcceptedCancel {
  dates: DateRange;
  /** False when the listing was deleted: its booked days are gone with it. */
  listingExists: boolean;
  listingId: string;
  parties: Parties;
  /** The wallets, and whether the deposit was held and already given back. */
  settlement: DepositSettlement;
}

/** Everything a cancel reads ([readCancel]) before [writeCancel] writes it. */
export interface CancelReads {
  /** What an accepted rental's cancel undoes, or null for a request. */
  accepted: AcceptedCancel | null;
  /** The held price to give back, with the borrower's balances once it is back, or null. */
  priceBack: { release: PriceRelease; wallet: Wallet } | null;
}

/**
 * Cancels the rental [rentalId] for [callerId], one of its two participants, in one transaction:
 * the rental becomes CANCELLED, with `cancelledAt` set to the server time, no waiting offer and no
 * offer addresses left, and a SYSTEM message "Cancelled", seen by the caller. An accepted rental
 * also gets back what its acceptance set up: its days leave the listing's `bookedRanges`, both
 * handover codes and their fingerprints are deleted, and the deposit goes back to the borrower
 * through `writeDepositSettlement` (`DEPOSIT_RELEASED`), only if it was held
 * (`deposit_held_<rentalId>` exists). Requested or accepted, the rental price held since the
 * request goes back to the borrower too (`writePriceRelease`, row
 * `rental_price_released_<rentalId>`), only if it was held and not given back yet. The checks run
 * in this order: the rental exists, the caller is a participant, then, if it is already cancelled,
 * the call succeeds and changes nothing, so the first `cancelledAt` stays; otherwise it is
 * REQUESTED (at any time) or ACCEPTED until the day before its first day, in Zurich at [now].
 * The caller and day checks are made here; the reads and writes are the shared steps
 * [readAcceptedCancel], [readCancel] and [writeCancel], which the auto-cancel uses too.
 *
 * @param db the Firestore database.
 * @param callerId the participant cancelling.
 * @param rentalId the rental to cancel.
 * @param now the current time, passed so that tests can set it.
 * @throws RequestError `not-found`; `permission-denied` (not a participant); `failed-precondition`
 *   with the reason `RENTAL_CHANGED` (neither REQUESTED nor ACCEPTED) or `TOO_LATE` (an accepted
 *   rental on or after its first day); `internal` for an accepted rental with no valid dates,
 *   listing, parties or deposit, a held deposit that the borrower's `heldAsDeposits` does not cover
 *   (`writeDepositSettlement`), or a held price that their `heldForRentals` does not cover
 *   (`releasePrice`). Nothing is written then.
 */
export async function cancelInTransaction(
  db: Firestore,
  callerId: string,
  rentalId: string,
  now: Date = new Date(),
): Promise<void> {
  const rentalRef = db.collection("rentals").doc(rentalId);
  await db.runTransaction(async (tx) => {
    const rental = (await tx.get(rentalRef)).data();
    if (!rental) {
      throw new RequestError("not-found", "This rental does not exist.");
    }
    if (callerId !== rental.ownerId && callerId !== rental.borrowerId) {
      throw new RequestError("permission-denied", "Only the two participants can cancel a rental.");
    }
    // Before the status check: a cancel sent twice (a retry after a lost answer) finds the rental
    // already cancelled, and must succeed rather than fail as if the rental had changed.
    if (rental.status === CANCELLED) return;
    if (rental.status !== REQUESTED && rental.status !== ACCEPTED) {
      throw new RequestError("failed-precondition", "This rental can no longer be cancelled.", {
        reason: RENTAL_CHANGED,
      });
    }
    // A request blocks no day, so it can be withdrawn at any time, even on or after its first day
    // (its held price goes back below). An accepted rental is locked from its first day: the 1-day
    // buffer before it gives the lender time to cancel it if the previous rental went wrong.
    const accepted =
      rental.status === ACCEPTED
        ? await readAcceptedCancel(tx, db, rentalId, rental, requireCancelWindow(rental, now))
        : null;
    const reads = await readCancel(tx, db, rentalId, rental, accepted);
    writeCancel(tx, db, rentalRef, rental, reads, "Cancelled", callerId);
  });
}

/**
 * The dates of an accepted rental that a participant may still cancel at [now]: until the day
 * before its first day, in Zurich.
 *
 * @throws RequestError `internal` when the rental has no valid dates; `failed-precondition` with
 *   the reason `TOO_LATE` from its first day on.
 */
function requireCancelWindow(rental: DocumentData, now: Date): DateRange {
  const dates = readRange({ start: rental.startDate, end: rental.endDate });
  if (!dates) {
    throw new RequestError("internal", "The rental has no valid dates.");
  }
  if (now.getTime() >= firstDayStart(dates.start)) {
    throw new RequestError(
      "failed-precondition",
      "An accepted rental can only be cancelled until the day before pickup.",
      { reason: TOO_LATE },
    );
  }
  return dates;
}

/**
 * Read step of an accepted rental's cancel, inside the caller's transaction before any write: the
 * listing (whether it still exists), the parties, the deposit check and the deposit's settlement
 * state (whether it was held and whether it is already released or split). It has no caller and
 * no day check: `cancelInTransaction` refuses a participant from the first day on, while the
 * auto-cancel runs exactly on that day, with nobody calling it. Each caller checks what it needs
 * first.
 *
 * @param tx the transaction to read in.
 * @param db the Firestore database.
 * @param rentalId the rental to cancel.
 * @param rental the rental document's data, ACCEPTED.
 * @param dates the rental's dates, already checked by the caller.
 * @returns what the cancel undoes.
 * @throws RequestError `internal` when the rental has no listing, no valid parties or no valid
 *   deposit. Nothing is written then.
 */
export async function readAcceptedCancel(
  tx: Transaction,
  db: Firestore,
  rentalId: string,
  rental: DocumentData,
  dates: DateRange,
): Promise<AcceptedCancel> {
  // requirePerson checks any id that must be a non-empty string, not only a person's.
  const listingId = requirePerson(rental.listingId, "listing");
  const listingExists = (await tx.get(db.collection("listings").doc(listingId))).exists;
  const parties = requireParties(rental);
  if (!isValidDeposit(rental.deposit)) {
    throw new RequestError("internal", "The rental has no valid deposit.");
  }
  const settlement = await readDepositSettlement(tx, db, parties, rentalId);
  return { dates, listingExists, listingId, parties, settlement };
}

/**
 * Read step of every cancel, requested or accepted, inside the caller's transaction after
 * [readAcceptedCancel] and before any write: the held price to give back, and the borrower's
 * balances once it is back. It has no caller and no day check.
 *
 * @param tx the transaction to read in.
 * @param db the Firestore database.
 * @param rentalId the rental to cancel.
 * @param rental the rental document's data.
 * @param accepted what [readAcceptedCancel] read, or null for a request.
 * @returns everything [writeCancel] writes.
 * @throws RequestError `internal` when the held price row is broken (`readPriceRelease`) or the
 *   borrower's `heldForRentals` does not cover it (`releasePrice`). Nothing is written then.
 */
export async function readCancel(
  tx: Transaction,
  db: Firestore,
  rentalId: string,
  rental: DocumentData,
  accepted: AcceptedCancel | null,
): Promise<CancelReads> {
  const release = await readPriceRelease(tx, db, rentalId, rental);
  if (!release) return { accepted, priceBack: null };
  // An accepted rental's deposit is settled on these same balances in writeCancel, so both moves
  // land in the wallet; its wallet was already read with the settlement.
  const borrower = accepted
    ? accepted.settlement.borrower
    : await readWallet(tx, db, release.borrowerId);
  return { accepted, priceBack: { release, wallet: releasePrice(borrower, release) } };
}

/**
 * Write step of every cancel, inside the caller's transaction after [readCancel]: the rental
 * becomes CANCELLED with `cancelledAt` at the server time and no offer, its offer addresses are
 * deleted, a SYSTEM message [text] is added, and the held price goes back. An accepted rental also
 * loses both handover codes and their fingerprints, its range in the listing's `bookedRanges` (if
 * the listing still exists), and its held deposit goes back to the borrower. It has no caller and
 * no day check.
 *
 * @param tx the transaction to write in.
 * @param db the Firestore database.
 * @param rentalRef the rental to cancel.
 * @param rental the rental document's data, as read in the same transaction.
 * @param reads what [readCancel] read.
 * @param text the SYSTEM message.
 * @param actorId the participant who has seen the message, or null for nobody (a scheduled job).
 * @param extraFields more fields set on the rental with the status (the missed pickup's flag).
 * @throws RequestError `internal` when the borrower's `heldAsDeposits` does not cover the deposit
 *   (`writeDepositSettlement`): the transaction then writes nothing.
 */
export function writeCancel(
  tx: Transaction,
  db: Firestore,
  rentalRef: DocumentReference,
  rental: DocumentData,
  reads: CancelReads,
  text: string,
  actorId: string | null,
  extraFields: { missedPickup?: true } = {},
): void {
  const { accepted, priceBack } = reads;
  tx.delete(rentalRef.collection("private").doc("addresses"));
  writeWithSystemMessage(
    tx,
    rentalRef,
    text,
    {
      // First, so it can never replace the status or the cancel's own fields.
      ...extraFields,
      status: CANCELLED,
      // The server's time, never the `now` of the checks, which only lets tests set the day.
      cancelledAt: FieldValue.serverTimestamp(),
      offer: FieldValue.delete(),
      ...(accepted
        ? {
            [CODE_HASH_FIELDS.PICKUP]: FieldValue.delete(),
            [CODE_HASH_FIELDS.RETURN]: FieldValue.delete(),
          }
        : {}),
    },
    actorId,
  );
  if (priceBack) writePriceRelease(tx, db, priceBack.release, priceBack.wallet);
  if (accepted) writeAcceptedUndo(tx, db, rentalRef, rental, accepted, priceBack?.wallet);
}

/**
 * The writes only an accepted rental's cancel makes: the handover codes, the booked range and the
 * deposit, released on [borrower], the balances after the price went back, when it did.
 */
function writeAcceptedUndo(
  tx: Transaction,
  db: Firestore,
  rentalRef: DocumentReference,
  rental: DocumentData,
  accepted: AcceptedCancel,
  borrower: Wallet | undefined,
): void {
  // Both handover codes are made at acceptance, so a cancel removes both.
  tx.delete(rentalRef.collection(HANDOVER_CODES).doc("PICKUP"));
  tx.delete(rentalRef.collection(HANDOVER_CODES).doc("RETURN"));
  if (accepted.listingExists) {
    // The same object `accept` added, so arrayRemove finds it.
    // arrayRemove keeps the order the Security Rules rely on (#341).
    tx.update(db.collection("listings").doc(accepted.listingId), {
      bookedRanges: FieldValue.arrayRemove({
        start: accepted.dates.start,
        end: accepted.dates.end,
      }),
    });
  }
  // Before pickup no late fee exists yet, so the whole deposit goes back.
  const settlement = borrower ? { ...accepted.settlement, borrower } : accepted.settlement;
  writeDepositSettlement(tx, db, accepted.parties, rentalRef.id, rental, settlement, {
    kind: "release",
  });
}
