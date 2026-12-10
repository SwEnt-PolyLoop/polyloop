// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { applyAdminDecision as applyInTransaction, requireAdmin } from "./adminDecision";
import { toCallableError } from "../shared/callable";
import { parseSplitInput } from "./disputeRules";

/**
 * Callable `applyAdminDecision` (see docs/ARCHITECTURE.md): an admin decides the split of a dispute
 * in admin review, which settles it. Input: `{rentalId, lenderPercent}`.
 */
export const applyAdminDecision = onCall(async (request) => {
  try {
    const uid = requireAdmin(request.auth);
    await applyInTransaction(getFirestore(), uid, parseSplitInput(request.data));
    return {};
  } catch (error) {
    throw toCallableError(error);
  }
});
