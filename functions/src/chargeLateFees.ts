// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { chargeOverdueRentals } from "./lateFees";

/**
 * Charges the late fees at midnight in Zurich, when a new late day starts, and again at 1 a.m. as
 * a second chance if the midnight run failed; a day already paid is never charged again. From late
 * day 4 on, it also marks the item lost and pays the rest of the deposit to the lender. The logged
 * count of updated rentals includes the lost ones.
 */
export const chargeLateFees = onSchedule(
  { schedule: "0 0,1 * * *", timeZone: "Europe/Zurich" },
  async () => {
    const { done: updated, failed } = await chargeOverdueRentals(getFirestore(), new Date());
    if (failed > 0) {
      logger.warn(`Updated ${updated} late rentals; ${failed} could not be updated.`);
    } else {
      logger.info(`Updated ${updated} late rentals.`);
    }
  },
);
