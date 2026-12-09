// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { autoCancelBlockedRentals } from "./autoCancel";

/**
 * Cancels, every hour, the accepted rentals whose pickup day has come (from noon in Zurich) while
 * the item is not back from another rental of the same listing. A rental cancelled by an earlier
 * run is no longer ACCEPTED, so it is never cancelled twice.
 */
export const autoCancelRentals = onSchedule(
  { schedule: "every 60 minutes", timeZone: "Europe/Zurich" },
  async () => {
    const { done: cancelled, failed } = await autoCancelBlockedRentals(getFirestore(), new Date());
    if (failed > 0) {
      logger.warn(`Auto-cancelled ${cancelled} rentals; ${failed} could not be cancelled.`);
    } else {
      logger.info(`Auto-cancelled ${cancelled} rentals.`);
    }
  },
);
