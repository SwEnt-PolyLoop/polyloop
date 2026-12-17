// Made with Claude.

/**
 * The Firestore names the Cloud Functions share: the collections, and the statuses of a listing and
 * of a rental (see "Firestore schema" and "Rental statuses" in docs/ARCHITECTURE.md). Each is
 * written here only, as a misspelt collection reads as empty instead of failing.
 *
 * The app has its own copies, under app/src/main/java/com/swent/polyloop/model/: the statuses are
 * the enums `ListingStatus` in listing/Listing.kt and `RentalStatus` in rental/Rental.kt, and the
 * collections are in the `...Document.kt` file of each feature (e.g. rental/RentalDocument.kt). A
 * name changed here must change there too.
 *
 * The folders of Cloud Storage (`rentals/{rentalId}/photos`, `listings/{listingId}`) are not
 * Firestore names, even where they look the same: the code that uses them writes them itself.
 */

/** Top-level collections. */
export const USERS = "users";
export const LISTINGS = "listings";
export const RENTALS = "rentals";
export const DISPUTES = "disputes";
export const WALLETS = "wallets";

/** `users/{uid}/reviews`: the reviews of a user, one per rental. */
export const REVIEWS = "reviews";

/** `wallets/{uid}/transactions`: the rows of a wallet's history. */
export const TRANSACTIONS = "transactions";

/** `rentals/{rentalId}/messages`: the rental's chat. */
export const MESSAGES = "messages";

/** `rentals/{rentalId}/photos`: the condition photos. */
export const PHOTOS = "photos";

/** `rentals/{rentalId}/handoverCodes`: the codes of the QR, one document per phase. */
export const HANDOVER_CODES = "handoverCodes";

/** `private/addresses`, under a listing or a rental: the one document with the exact addresses. */
export const PRIVATE = "private";
export const ADDRESSES_DOC = "addresses";

/**
 * The statuses of a listing, as stored in `listings/{listingId}.status`: a draft is hidden from
 * Browse and nobody can request it.
 */
export const DRAFT = "DRAFT";
export const PUBLISHED = "PUBLISHED";

/** The statuses of a rental, as stored in `rentals/{rentalId}.status`. */
export const REQUESTED = "REQUESTED";
export const ACCEPTED = "ACCEPTED";
export const ACTIVE = "ACTIVE";
export const RETURNED = "RETURNED";
export const CLOSED = "CLOSED";
export const DECLINED = "DECLINED";
export const CANCELLED = "CANCELLED";
export const OVERDUE = "OVERDUE";
export const LOST = "LOST";
export const DISPUTED = "DISPUTED";

/**
 * A rental's status. Give it to lists of statuses and to values already known to be one, so that a
 * misspelt status does not compile. A field read from Firestore has no type (`any`), so comparing
 * one needs the constants above.
 */
export type RentalStatus =
  | typeof REQUESTED
  | typeof ACCEPTED
  | typeof ACTIVE
  | typeof RETURNED
  | typeof CLOSED
  | typeof DECLINED
  | typeof CANCELLED
  | typeof OVERDUE
  | typeof LOST
  | typeof DISPUTED;
