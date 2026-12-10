// Made with Claude.

import { Firestore, getFirestore } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { toCallableError } from "../shared/callable";
import { RequestError, asFields, requireVerifiedEpfl } from "../shared/rentalRules";
import { Wallet, hasTransaction, readWallet, writeWallet } from "./wallet";

/** The lowest recharge, in whole PolyPoints (1 CHF = 1 PP). */
export const MIN_RECHARGE = 1;

/** The highest recharge, in whole PolyPoints: the same cap as a listing price. */
export const MAX_RECHARGE = 99_999;

/** The longest `requestId`; the app sends a UUID (36 characters). */
export const MAX_REQUEST_ID_LENGTH = 128;

/** The highest balance the app can read: it reads balances as a Kotlin `Int`. */
export const MAX_BALANCE = 2_147_483_647;

/**
 * The reason (`details.reason`) of a refusal because the recharge would take `available` above
 * [MAX_BALANCE]. The app reads it, never the message.
 */
export const OVERFLOW = "OVERFLOW";

/** What the app sends: the amount, and an id it makes once per recharge. */
export interface RechargeInput {
  amount: number;
  requestId: string;
}

/**
 * The input of a recharge: a whole [RechargeInput.amount] from [MIN_RECHARGE] to [MAX_RECHARGE],
 * and a [RechargeInput.requestId] that is a non-blank string of at most [MAX_REQUEST_ID_LENGTH]
 * characters with no `/`, so it can be part of a document id. Any other field is ignored.
 *
 * @param data the callable's input, as the app sent it.
 * @returns the amount and the request's id, the id unchanged (not trimmed).
 * @throws RequestError `invalid-argument`, naming the first field that is wrong, when `amount` is
 *   not a number, not whole, or outside [MIN_RECHARGE]..[MAX_RECHARGE], or when `requestId` is not
 *   a string, is blank, is longer than [MAX_REQUEST_ID_LENGTH] characters or contains `/`.
 */
export function parseRechargeInput(data: unknown): RechargeInput {
  const { amount, requestId } = asFields(data);
  if (
    typeof amount !== "number" ||
    !Number.isInteger(amount) ||
    amount < MIN_RECHARGE ||
    amount > MAX_RECHARGE
  ) {
    throw new RequestError(
      "invalid-argument",
      `amount must be a whole number from ${MIN_RECHARGE} to ${MAX_RECHARGE}.`,
    );
  }
  if (
    typeof requestId !== "string" ||
    requestId.trim() === "" ||
    requestId.length > MAX_REQUEST_ID_LENGTH ||
    requestId.includes("/")
  ) {
    throw new RequestError(
      "invalid-argument",
      `requestId must be a non-blank text of at most ${MAX_REQUEST_ID_LENGTH} characters, ` +
        "without '/'.",
    );
  }
  return { amount, requestId };
}

/** The id of the history row of a recharge, which makes the recharge idempotent. */
export function rechargeRowId(requestId: string): string {
  return `recharge_${requestId}`;
}

/**
 * Adds [RechargeInput.amount] PolyPoints to the wallet of [uid], in one transaction: `available +=
 * amount`, and one `RECHARGE` row of `+amount` with no item at the id `recharge_<requestId>`. A
 * wallet that does not exist yet is created. If that row already exists, nothing is written, so a
 * recharge sent again after a lost answer adds the PolyPoints once.
 *
 * @param db the Firestore database.
 * @param uid the caller, whose own wallet is recharged.
 * @param input the amount and the request's id, checked by [parseRechargeInput].
 * @returns the wallet after the recharge, or as it is now if the recharge was already made.
 * @throws RequestError `failed-precondition` with the reason [OVERFLOW] when `available` would go
 *   above [MAX_BALANCE]; nothing is written then.
 */
export async function rechargeInTransaction(
  db: Firestore,
  uid: string,
  { amount, requestId }: RechargeInput,
): Promise<Wallet> {
  return db.runTransaction(async (tx) => {
    const rowId = rechargeRowId(requestId);
    const [wallet, done] = await Promise.all([
      readWallet(tx, db, uid),
      hasTransaction(tx, db, uid, rowId),
    ]);
    if (done) return wallet;
    if (wallet.available + amount > MAX_BALANCE) {
      throw new RequestError("failed-precondition", "This recharge would overflow the balance.", {
        reason: OVERFLOW,
      });
    }
    const recharged: Wallet = { ...wallet, available: wallet.available + amount };
    writeWallet(tx, db, uid, recharged, { id: rowId, type: "RECHARGE", amount, itemTitle: "" });
    return recharged;
  });
}

/**
 * Callable `rechargeWallet` (see docs/ARCHITECTURE.md): adds PolyPoints to the caller's own wallet,
 * the payment being simulated. Input: `{amount, requestId}`; the wallet is the caller's, never one
 * named in the request. Returns the caller's balances after the recharge, `{available,
 * heldAsDeposits, heldForRentals}`. A recharge with a `requestId` already used succeeds and changes
 * nothing.
 */
export const rechargeWallet = onCall(async (request) => {
  try {
    const uid = requireVerifiedEpfl(request.auth);
    const input = parseRechargeInput(request.data);
    const wallet = await rechargeInTransaction(getFirestore(), uid, input);
    return {
      available: wallet.available,
      heldAsDeposits: wallet.heldAsDeposits,
      heldForRentals: wallet.heldForRentals,
    };
  } catch (error) {
    throw toCallableError(error);
  }
});
