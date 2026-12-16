// Made with Claude.

import { DocumentReference, FieldValue, Firestore, Transaction } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { CODE_HASH_FIELDS } from "../handover/handoverCode";
import { writeWithSystemMessage } from "../negotiation/negotiation";
import { MAX_LATE_DAYS, Parties, RequestError } from "../shared/rentalRules";
import { zurichDaysAfter } from "../shared/serverToday";
import { DEPOSIT_FORFEITED, Wallet, writeWallet } from "../wallet/wallet";
import { HANDOVER_CODES, LOST } from "../shared/firestoreNames";

/**
 * Lost items (see "Late returns" in docs/ARCHITECTURE.md): a rental still not returned on its
 * [LOST_DAY]th late day becomes LOST, and what the late fees left of the deposit goes to the
 * lender. The nightly job `chargeLateFees` chains it after the late fees, in their transaction;
 * this file imports nothing from lateFees.ts, so that there is no circular import.
 */

/** The late day on which the item is lost: the day after the last late fee. */
const LOST_DAY = MAX_LATE_DAYS + 1;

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
  return zurichDaysAfter(endDate, now) >= LOST_DAY;
}

/** What [writeLost] needs, read or computed in the caller's transaction before its writes. */
interface LostInput {
  parties: Parties;
  itemTitle: string;
  /** Whether the borrower's `deposit_held_<rentalId>` row exists: a deposit was really held. */
  held: boolean;
  /** Whether the lender's [forfeitRowId] row already exists: the rest was already paid. */
  forfeited: boolean;
  /** The deposit the late fees left, those of the same transaction included; 0 or more. */
  rest: number;
  /** The borrower's wallet, after the late fees of the same transaction. */
  borrower: Wallet;
  /** The lender's wallet, after the late fees of the same transaction. */
  lender: Wallet;
}

/**
 * The PolyPoints [writeLost] pays to the lender: the rest of the deposit, or 0 when no deposit was
 * held or the rest was already paid.
 */
function forfeitOf(input: LostInput): number {
  return input.held && !input.forfeited ? input.rest : 0;
}

/**
 * Write step of a lost item, inside the caller's transaction after its reads and the late fees.
 * The rental becomes LOST with [LOST_MESSAGE] in the chat (id `late_4_lost`), and its return code
 * (`handoverCodes/RETURN` and `returnCodeHash`) is deleted. Then [forfeitOf] goes from the
 * borrower's `heldAsDeposits` to the lender's `available`, with no balance cap, with a
 * `DEPOSIT_FORFEITED` row [forfeitRowId] and a chat message (id `late_5_forfeit`); nothing moves
 * and there is no second message when it is 0. `deposit` and `lateFees` stay as they are, and
 * `readDepositSettlement` does not know the forfeit row, which does not matter as nothing settles a
 * LOST rental.
 *
 * @param tx the transaction to write in.
 * @param db the Firestore database.
 * @param rentalRef the lost rental.
 * @param input what the caller read and computed in the same transaction.
 * @throws RequestError `internal` when the borrower's `heldAsDeposits` is below the rest: the data
 *   is broken, and the caller's transaction writes nothing, its late fees and LOST included.
 */
export function writeLost(
  tx: Transaction,
  db: Firestore,
  rentalRef: DocumentReference,
  input: LostInput,
): void {
  const forfeit = forfeitOf(input);
  if (input.borrower.heldAsDeposits < forfeit) {
    logger.error("Held deposits do not cover the rest of the deposit", {
      rentalId: rentalRef.id,
      forfeit,
      heldAsDeposits: input.borrower.heldAsDeposits,
    });
    throw new RequestError("internal", "The borrower's held deposits do not cover the deposit.");
  }
  if (input.forfeited) {
    logger.warn("The rest of the deposit was already paid: marked lost only", {
      rentalId: rentalRef.id,
    });
  }
  tx.delete(rentalRef.collection(HANDOVER_CODES).doc("RETURN"));
  const fields = { status: LOST, [CODE_HASH_FIELDS.RETURN]: FieldValue.delete() };
  writeWithSystemMessage(tx, rentalRef, LOST_MESSAGE, fields, null, "late_4_lost");
  if (forfeit <= 0) return;
  const { borrower, lender } = input;
  writeWallet(tx, db, input.parties.borrowerId, {
    ...borrower,
    heldAsDeposits: borrower.heldAsDeposits - forfeit,
  });
  writeWallet(
    tx,
    db,
    input.parties.lenderId,
    { ...lender, available: lender.available + forfeit },
    {
      id: forfeitRowId(rentalRef.id),
      type: DEPOSIT_FORFEITED,
      amount: forfeit,
      itemTitle: input.itemTitle,
    },
  );
  const text = `The rest of the deposit · ${forfeit} PP paid to the lender`;
  writeWithSystemMessage(tx, rentalRef, text, {}, null, "late_5_forfeit");
}
