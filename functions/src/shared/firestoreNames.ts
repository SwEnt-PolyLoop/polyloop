// Made with Claude.

/**
 * The Firestore names the Cloud Functions share: the collections, and the statuses of a rental (see
 * "Firestore schema" and "Rental statuses" in docs/ARCHITECTURE.md). Each is written here only, as
 * a misspelt collection reads as empty instead of failing. The app has its own copies in Kotlin, so
 * a name changed here must change there too.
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
