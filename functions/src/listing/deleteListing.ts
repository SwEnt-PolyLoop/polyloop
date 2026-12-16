// Made with Claude.

import { Firestore, getFirestore } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { toCallableError } from "../shared/callable";
import { bucketFiles, deleteUnusedPhotos } from "./listingPhotos";
import { declineAll, readDeclineReleases } from "../negotiation/negotiation";
import { RequestError, asFields, parseText, requireVerifiedEpfl } from "../shared/rentalRules";
import {
  ACCEPTED,
  ACTIVE,
  ADDRESSES_DOC,
  DISPUTED,
  LISTINGS,
  OVERDUE,
  PRIVATE,
  RENTALS,
  REQUESTED,
  RETURNED,
  RentalStatus,
  USERS,
} from "../shared/firestoreNames";

/** A rental in these statuses has its item promised, out or not settled yet: no delete then. */
const IN_PROGRESS: RentalStatus[] = [ACCEPTED, ACTIVE, OVERDUE, RETURNED, DISPUTED];

/**
 * Deletes the owner's listing in one transaction, after declining every request still waiting on
 * it, each borrower getting their held price back (see docs/ARCHITECTURE.md, "Listings"), and
 * lowers the owner's `listingCount` by 1, so the listing no longer counts toward the limit of 10.
 * Rentals in any other status are left as they are: rentals and chats keep showing the item's title
 * and photo.
 *
 * @param db the Firestore database.
 * @param ownerId the caller, who must own the listing.
 * @param listingId the listing to delete. One already deleted (a call sent again after its answer
 *   was lost) succeeds and changes nothing.
 * @returns the cover photo URLs its rentals show, any status, to keep in Storage; null when the
 *   listing was already deleted, so nothing was deleted now.
 * @throws RequestError `permission-denied` (not the owner), `failed-precondition` with
 *   `details.reason` `RENTAL_IN_PROGRESS` (a rental of it is accepted, active, overdue, returned or
 *   disputed) or `internal` (a held price is broken). Nothing is written then.
 */
export async function deleteListingInTransaction(
  db: Firestore,
  ownerId: string,
  listingId: string,
): Promise<string[] | null> {
  const listingRef = db.collection(LISTINGS).doc(listingId);
  return db.runTransaction(async (tx) => {
    const listing = (await tx.get(listingRef)).data();
    if (!listing) return null;
    if (listing.ownerId !== ownerId) {
      throw new RequestError("permission-denied", "Only its owner can delete this listing.");
    }
    // One equality filter, so no index is needed; the statuses are checked here.
    const rentals = (
      await tx.get(db.collection(RENTALS).where("listingId", "==", listingId))
    ).docs;
    if (rentals.some((rental) => IN_PROGRESS.includes(rental.data().status))) {
      throw new RequestError(
        "failed-precondition",
        "This listing has a rental in progress.",
        { reason: "RENTAL_IN_PROGRESS" },
      );
    }
    const pending = rentals.filter((rental) => rental.data().status === REQUESTED);
    const releases = await readDeclineReleases(tx, pending, new Map());
    const profileRef = db.collection(USERS).doc(ownerId);
    const count = (await tx.get(profileRef)).get("listingCount");

    declineAll(tx, pending, releases, "Listing deleted · request declined", ownerId);
    tx.delete(listingRef.collection(PRIVATE).doc(ADDRESSES_DOC));
    tx.delete(listingRef);
    // Only a count the app could have raised. A listing from before the count existed (#675) may
    // find it at 0, and a malformed one (only the console could write it) is left as it is.
    if (Number.isInteger(count) && count > 0) tx.update(profileRef, { listingCount: count - 1 });
    const covers = rentals.map((rental) => rental.get("listingPhotoUrl"));
    return covers.filter((url): url is string => typeof url === "string");
  });
}

/**
 * Callable `deleteListing`: the owner deletes their listing, then its photos that no rental shows.
 * Input: `{listingId}`. Returns {}. Only the call that deleted the listing deletes its photos: a
 * call on a listing already gone must not touch the folder, which could hold the photos of a new
 * listing, uploaded before its document exists.
 */
export const deleteListing = onCall(async (request) => {
  try {
    const uid = requireVerifiedEpfl(request.auth);
    const listingId = parseText(asFields(request.data).listingId, "listingId");
    const covers = await deleteListingInTransaction(getFirestore(), uid, listingId);
    if (covers) await deleteUnusedPhotos(bucketFiles, listingId, covers);
    return {};
  } catch (error) {
    throw toCallableError(error);
  }
});
