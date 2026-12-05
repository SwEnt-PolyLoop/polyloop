// Made with Claude.

import { Firestore, getFirestore } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { toCallableError } from "./callable";
import { declineAll, readDeclineReleases } from "./negotiation";
import {
  RequestError,
  asFields,
  parseText,
  requireVerifiedEpfl,
  sortedRanges,
} from "./rentalRules";
import { zurichDay } from "./serverToday";

/**
 * Deletes the owner's listing in one transaction, after declining every request still waiting on
 * it, each borrower getting their held price back (see docs/ARCHITECTURE.md, "Listings"). Rentals
 * in any other status, and the photos in Storage, are left as they are: rentals and chats keep
 * showing the item's title and photo.
 *
 * @param db the Firestore database.
 * @param ownerId the caller, who must own the listing.
 * @param listingId the listing to delete. One already deleted (a call sent again after its answer
 *   was lost) succeeds and changes nothing.
 * @param now the current time, passed so that tests can set it.
 * @throws RequestError `permission-denied` (not the owner), `failed-precondition` with
 *   `details.reason` `LISTING_LOCKED` (an accepted rental of it ends today or later, as the
 *   Security Rules check) or `internal` (a held price is broken). Nothing is written then.
 */
export async function deleteListingInTransaction(
  db: Firestore,
  ownerId: string,
  listingId: string,
  now: Date,
): Promise<void> {
  const listingRef = db.collection("listings").doc(listingId);
  await db.runTransaction(async (tx) => {
    const listing = (await tx.get(listingRef)).data();
    if (!listing) return;
    if (listing.ownerId !== ownerId) {
      throw new RequestError("permission-denied", "Only its owner can delete this listing.");
    }
    const lastBooking = sortedRanges(listing.bookedRanges).at(-1);
    if (lastBooking && lastBooking.end >= zurichDay(now)) {
      throw new RequestError(
        "failed-precondition",
        "This listing has a rental accepted or under way.",
        { reason: "LISTING_LOCKED" },
      );
    }
    // Equality filters only, so no composite index is needed.
    const pending = await tx.get(
      db
        .collection("rentals")
        .where("listingId", "==", listingId)
        .where("status", "==", "REQUESTED"),
    );
    const releases = await readDeclineReleases(tx, pending.docs, new Map());

    declineAll(tx, pending.docs, releases, "Listing deleted · request declined", ownerId);
    tx.delete(listingRef.collection("private").doc("addresses"));
    tx.delete(listingRef);
  });
}

/** Callable `deleteListing`: the owner deletes their listing. Input: `{listingId}`. Returns {}. */
export const deleteListing = onCall(async (request) => {
  try {
    const uid = requireVerifiedEpfl(request.auth);
    const listingId = parseText(asFields(request.data).listingId, "listingId");
    await deleteListingInTransaction(getFirestore(), uid, listingId, new Date());
    return {};
  } catch (error) {
    throw toCallableError(error);
  }
});
