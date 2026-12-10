// Made with Claude.

import { Firestore, Timestamp } from "firebase-admin/firestore";
import { ADMIN_REVIEW } from "./disputeRules";
import { Phase, Role, StoredPhoto, choosePhotos } from "./llmProposalRules";
import { listingTitleOf } from "../shared/rentalRules";
import { depositToSettle } from "../wallet/wallet";

/** Firestore names, as in "Firestore schema" in docs/ARCHITECTURE.md. */
const DISPUTES = "disputes";
const RENTALS = "rentals";
const PHOTOS = "photos";
const DISPUTED = "DISPUTED";

/** One condition photo an admin looks at: its phase, who took it, and its download URL. */
export interface AdminReviewPhoto {
  phase: Phase;
  role: Role;
  url: string;
}

/** A dispute waiting for an admin, with what the Admin review screen shows of it. */
export interface AdminReview {
  rentalId: string;
  itemTitle: string;
  /** The deposit left after any late fees, the one the decision splits. */
  deposit: number;
  /** Both parties' pickup and return photos, as `choosePhotos` picks and orders them. */
  photos: AdminReviewPhoto[];
}

/**
 * The disputes waiting for an admin, for the admin [adminId]: every dispute in `ADMIN_REVIEW` not
 * settled yet whose rental is DISPUTED, except those of rentals the admin takes part in, which
 * another admin decides. Oldest dispute first, by `escalatesAt` (30 days after it opened), those
 * without one last. Each comes with the item's title as copied on the rental, the deposit left
 * after late fees, and both parties' condition photos (at most 20 per party per phase, oldest
 * first). A photo is returned by the download URL stored on its document, so the app shows it
 * without reading Storage; a photo without one is left out.
 *
 * @param db the Firestore database.
 * @param adminId the admin asking, already checked by `requireAdmin`.
 */
export async function listAdminReviews(db: Firestore, adminId: string): Promise<AdminReview[]> {
  const waiting = await db
    .collection(DISPUTES)
    .where("stage", "==", ADMIN_REVIEW)
    .where("agreedAt", "==", null)
    .get();
  const open = waiting.docs.sort(
    (a, b) => escalationMillis(a.get("escalatesAt")) - escalationMillis(b.get("escalatesAt")),
  );
  const reviews = await Promise.all(open.map((doc) => reviewOf(db, doc.id, adminId)));
  return reviews.filter((review): review is AdminReview => review !== null);
}

/** The review of the dispute of [rentalId], or null when the admin cannot decide it. */
async function reviewOf(
  db: Firestore,
  rentalId: string,
  adminId: string,
): Promise<AdminReview | null> {
  const rentalRef = db.collection(RENTALS).doc(rentalId);
  const [rentalSnap, photosSnap] = await Promise.all([
    rentalRef.get(),
    rentalRef.collection(PHOTOS).get(),
  ]);
  const rental = rentalSnap.data();
  if (rental?.status !== DISPUTED) return null;
  if (adminId === rental.ownerId || adminId === rental.borrowerId) return null;
  const urls = new Map<string, string>();
  const stored: StoredPhoto[] = [];
  for (const doc of photosSnap.docs) {
    const url = doc.get("url");
    if (typeof url !== "string" || url === "") continue;
    urls.set(doc.id, url);
    const takenAt = doc.get("takenAt");
    stored.push({
      id: doc.id,
      phase: doc.get("phase"),
      takenBy: doc.get("takenBy"),
      takenAt: takenAt instanceof Timestamp ? takenAt.toDate() : null,
    });
  }
  const photos = choosePhotos(stored, rental.ownerId, rental.borrowerId).map(
    ({ id, phase, role }) => ({ phase, role, url: urls.get(id) as string }),
  );
  return {
    rentalId,
    itemTitle: listingTitleOf(rental),
    deposit: depositToSettle(rental),
    photos,
  };
}

/** When a dispute escalates by itself, in ms, or the largest number when it never does. */
function escalationMillis(escalatesAt: unknown): number {
  return escalatesAt instanceof Timestamp ? escalatesAt.toMillis() : Number.MAX_SAFE_INTEGER;
}
