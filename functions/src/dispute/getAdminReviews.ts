// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { requireAdmin } from "./adminDecision";
import { listAdminReviews } from "./adminReviews";
import { toCallableError } from "../shared/callable";

/**
 * Callable `getAdminReviews` (see docs/ARCHITECTURE.md): the disputes waiting for an admin, for
 * the Admin review screen. No input; returns `{reviews}`.
 */
export const getAdminReviews = onCall(async (request) => {
  try {
    const uid = requireAdmin(request.auth);
    return { reviews: await listAdminReviews(getFirestore(), uid) };
  } catch (error) {
    throw toCallableError(error);
  }
});
