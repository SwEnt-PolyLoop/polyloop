// Made with Claude.

import { Firestore, Timestamp } from "firebase-admin/firestore";
import { readDispute, requireDisputed, settle, stageChanged, toOpenDispute } from "./dispute";
import { ADMIN_REVIEW, SplitInput } from "./disputeRules";
import { RequestError, requireVerifiedEpfl } from "../shared/rentalRules";

/**
 * The admin's decision, as stored in `disputes/{rentalId}.adminDecision`: who decided, the split
 * they chose and when.
 */
interface StoredAdminDecision {
  adminId?: unknown;
  lenderPercent?: unknown;
}

/**
 * Same as `requireVerifiedEpfl`, and the user must also be an admin: the custom claim `admin` set
 * to true (see "Accounts" in docs/ARCHITECTURE.md). Returns the admin's id, or throws
 * `unauthenticated` / `permission-denied`.
 */
export function requireAdmin(
  auth: { uid: string; token: Record<string, unknown> } | undefined,
): string {
  const uid = requireVerifiedEpfl(auth);
  if (auth?.token.admin !== true) {
    throw new RequestError("permission-denied", "Only an admin can decide a dispute.");
  }
  return uid;
}

/**
 * Applies the decision of [adminId] on the dispute of [input.rentalId], in one transaction: the
 * dispute is settled on [input.lenderPercent] as an agreement settles it (see `settle` in
 * dispute.ts: `agreedAt`, the rental CLOSED with `closedAt`, the held deposit split between the two
 * wallets and the shares in the chat, seen by nobody), and the decision is stored as
 * `adminDecision: {adminId, lenderPercent, decidedAt}`.
 *
 * The same admin sending the same split again, such as a retry after a lost answer, succeeds and
 * changes nothing. Any other request on a settled dispute is refused with `STAGE_CHANGED`, so of
 * two admins deciding at once only the first counts and the second is told the dispute moved on.
 *
 * @param db the Firestore database.
 * @param adminId the admin deciding, already checked by `requireAdmin`.
 * @param input the rental and the lender's share, already checked by `parseSplitInput`.
 * @param now the current time, stored as `agreedAt` and `decidedAt`; passed so that tests can set
 *   it.
 * @throws RequestError `not-found`, `permission-denied` (the admin is the rental's borrower or
 *   lender: another admin decides) or `failed-precondition` (settled, unless by this same
 *   decision, or not in `ADMIN_REVIEW`: `STAGE_CHANGED`; the rental not DISPUTED), or the refusals
 *   of `settle`. Nothing is written then.
 */
export async function applyAdminDecision(
  db: Firestore,
  adminId: string,
  input: SplitInput,
  now: Date = new Date(),
): Promise<void> {
  await db.runTransaction(async (tx) => {
    const read = await readDispute(tx, db, input.rentalId);
    const { dispute, rental } = read;
    if (adminId === rental.ownerId || adminId === rental.borrowerId) {
      throw new RequestError(
        "permission-denied",
        "An admin cannot decide a dispute of their own rental.",
      );
    }
    if (dispute.agreedAt) {
      if (isSameDecision(dispute.adminDecision, adminId, input.lenderPercent)) return;
      throw stageChanged("This dispute is already settled.");
    }
    if (dispute.stage !== ADMIN_REVIEW) {
      throw stageChanged("This dispute is not waiting for an admin.");
    }
    requireDisputed(rental);
    await settle(tx, db, toOpenDispute(read), input.lenderPercent, now, null, {
      adminDecision: {
        adminId,
        lenderPercent: input.lenderPercent,
        decidedAt: Timestamp.fromDate(now),
      },
    });
  });
}

/** Whether [stored] is the decision of [adminId] on [lenderPercent]. */
function isSameDecision(stored: unknown, adminId: string, lenderPercent: number): boolean {
  const decision = (stored ?? {}) as StoredAdminDecision;
  return decision.adminId === adminId && decision.lenderPercent === lenderPercent;
}
