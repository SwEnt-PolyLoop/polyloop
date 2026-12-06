// Made with Claude.

import { getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { onDocumentUpdated } from "firebase-functions/v2/firestore";
import { declineRequestsOutsideWindow as declineOutside } from "./negotiation";

/**
 * When an owner moves or shortens a listing's availability window, declines its requests whose
 * days are no longer inside it, giving their held prices back (see "Listings and booking" in
 * docs/ARCHITECTURE.md). Other changes to the listing, and its deletion, do nothing here.
 */
export const declineRequestsOutsideWindow = onDocumentUpdated(
  "listings/{listingId}",
  async (event) => {
    const before = event.data?.before.data();
    const after = event.data?.after.data();
    if (
      before?.availableFrom === after?.availableFrom &&
      before?.availableTo === after?.availableTo
    ) {
      return;
    }
    const { expired, failed } = await declineOutside(getFirestore(), event.params.listingId);
    logger.info(`Declined ${expired} requests outside the window, ${failed} failed`);
  },
);
