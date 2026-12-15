// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { autoCancelBlockedRentals } from "./autoCancel";
import { cancelMissedPickups } from "./missedPickup";

/**
 * Cancels, every hour, the accepted rentals whose pickup day has come (from noon in Zurich) while
 * the item is not back from another rental of the same listing, then those whose pickup was missed
 * (the day after the last day a pickup scanned offline can sync), paying their lender the rental
 * price. The item-not-back cancels run first, so a rental blocked by the previous one is never
 * charged. A rental cancelled by an earlier run is no longer ACCEPTED, so it is never cancelled
 * twice.
 */
export const autoCancelRentals = onSchedule(
  { schedule: "every 60 minutes", timeZone: "Europe/Zurich" },
  async () => {
    const db = getFirestore();
    const now = new Date();
    const { done: cancelled, failed } = await autoCancelBlockedRentals(db, now);
    if (failed > 0) {
      logger.warn(`Auto-cancelled ${cancelled} rentals; ${failed} could not be cancelled.`);
    } else {
      logger.info(`Auto-cancelled ${cancelled} rentals.`);
    }
    const missed = await cancelMissedPickups(db, now);
    if (missed.failed > 0) {
      logger.warn(`Cancelled ${missed.done} missed pickups; ${missed.failed} could not be cancelled.`);
    } else {
      logger.info(`Cancelled ${missed.done} missed pickups.`);
    }
  },
);
