// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { closeUncheckedReturns as sweep } from "./returnCheckDeadline";

/**
 * Closes, every hour, the returned rentals whose lender has not answered the return check within
 * 48 hours of the return scan, giving the deposit, less any late fees, back to the borrower.
 */
export const closeUncheckedReturns = onSchedule(
  { schedule: "every 60 minutes", timeZone: "Europe/Zurich" },
  async () => {
    const { done, failed } = await sweep(getFirestore(), new Date());
    if (failed > 0) {
      logger.warn(`Closed ${done} unchecked returns; ${failed} could not be closed.`);
    } else {
      logger.info(`Closed ${done} unchecked returns.`);
    }
  },
);
