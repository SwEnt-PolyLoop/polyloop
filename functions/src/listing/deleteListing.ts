// Made with Claude.

import { Firestore, getFirestore } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { toCallableError } from "../shared/callable";
import { declineAll, readDeclineReleases } from "../negotiation/negotiation";
import { RequestError, asFields, parseText, requireVerifiedEpfl } from "../shared/rentalRules";

/** A rental in these statuses has its item promised, out or not settled yet: no delete then. */
const IN_PROGRESS = ["ACCEPTED", "ACTIVE", "OVERDUE", "RETURNED", "DISPUTED"];

/**
 * Deletes the owner's listing in one transaction, after declining every request still waiting on
 * it, each borrower getting their held price back (see docs/ARCHITECTURE.md, "Listings"), and
 * lowers the owner's `listingCount` by 1, so the listing no longer counts toward the limit of 10.
 * Rentals in any other status, and the photos in Storage, are left as they are: rentals and chats
 * keep showing the item's title and photo.
 *
 * @param db the Firestore database.
 * @param ownerId the caller, who must own the listing.
 * @param listingId the listing to delete. One already deleted (a call sent again after its answer
 *   was lost) succeeds and changes nothing.
 * @throws RequestError `permission-denied` (not the owner), `failed-precondition` with
 *   `details.reason` `RENTAL_IN_PROGRESS` (a rental of it is accepted, active, overdue, returned or
 *   disputed) or `internal` (a held price is broken). Nothing is written then.
 */
export async function deleteListingInTransaction(
  db: Firestore,
  ownerId: string,
  listingId: string,
): Promise<void> {
  const listingRef = db.collection("listings").doc(listingId);
  await db.runTransaction(async (tx) => {
    const listing = (await tx.get(listingRef)).data();
    if (!listing) return;
    if (listing.ownerId !== ownerId) {
      throw new RequestError("permission-denied", "Only its owner can delete this listing.");
    }
    // One equality filter, so no index is needed; the statuses are checked here.
    const rentals = (
      await tx.get(db.collection("rentals").where("listingId", "==", listingId))
    ).docs;
    if (rentals.some((rental) => IN_PROGRESS.includes(rental.data().status))) {
      throw new RequestError(
        "failed-precondition",
        "This listing has a rental in progress.",
        { reason: "RENTAL_IN_PROGRESS" },
      );
    }
    const pending = rentals.filter((rental) => rental.data().status === "REQUESTED");
    const releases = await readDeclineReleases(tx, pending, new Map());
    const profileRef = db.collection("users").doc(ownerId);
    const count = (await tx.get(profileRef)).get("listingCount");

    declineAll(tx, pending, releases, "Listing deleted · request declined", ownerId);
    tx.delete(listingRef.collection("private").doc("addresses"));
    tx.delete(listingRef);
    // Only a count the app could have raised. A listing from before the count existed (#675) may
    // find it at 0, and a malformed one (only the console could write it) is left as it is.
    if (Number.isInteger(count) && count > 0) tx.update(profileRef, { listingCount: count - 1 });
  });
}

/** Callable `deleteListing`: the owner deletes their listing. Input: `{listingId}`. Returns {}. */
export const deleteListing = onCall(async (request) => {
  try {
    const uid = requireVerifiedEpfl(request.auth);
    const listingId = parseText(asFields(request.data).listingId, "listingId");
    await deleteListingInTransaction(getFirestore(), uid, listingId);
    return {};
  } catch (error) {
    throw toCallableError(error);
  }
});
