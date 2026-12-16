// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { toCallableError } from "../shared/callable";
import { acceptEarlyReturn as acceptInTransaction } from "./earlyReturn";
import { parseRentalId, requireVerifiedEpfl } from "../shared/rentalRules";

/**
 * Callable `acceptEarlyReturn` (see docs/ARCHITECTURE.md): the lender of an active rental lets its
 * item be given back before the last day. Input: `{rentalId}`. Returns `{}`, also when the early
 * return was already accepted.
 */
export const acceptEarlyReturn = onCall(async (request) => {
  try {
    const uid = requireVerifiedEpfl(request.auth);
    await acceptInTransaction(getFirestore(), uid, parseRentalId(request.data), new Date());
    return {};
  } catch (error) {
    throw toCallableError(error);
  }
});
