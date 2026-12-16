// Made with Claude.

import { DocumentData, DocumentReference, Firestore, Transaction } from "firebase-admin/firestore";
import { isDateString, withRangeEnd } from "../shared/rentalRules";
import { LISTINGS } from "../shared/firestoreNames";

/**
 * The booked range of a late rental in its listing's `bookedRanges`. While the item is not back,
 * the nightly job extends it to today, so the Security Rules, which lock a listing until its last
 * booked day, keep it locked (#809). At the return scan the range ends on the return day, so a
 * late return is followed by its buffer day like an on-time one; once the item is lost, it goes
 * back to the rental's own days and the listing is unpublished (#839).
 */

/** The status of a listing hidden from Browse, which nobody can request. */
const DRAFT = "DRAFT";

/** What [readLateBooking] read for [writeBookingEnd]. */
export interface LateBooking {
  listingRef: DocumentReference;
  /** The listing's `bookedRanges` as stored. */
  stored: unknown;
  /** The rental's first day, which finds its range. */
  startDate: string;
  /** The rental's last day, before any extension. */
  endDate: string;
}

/**
 * Read step of a rental's booked range, inside the caller's transaction before its writes.
 *
 * @param tx the transaction to read in.
 * @param db the Firestore database.
 * @param rental the rental document's data.
 * @returns the listing's ranges, or null if the rental has no valid listing or dates, or the
 *   listing no longer exists: there is nothing to lock then.
 */
export async function readLateBooking(
  tx: Transaction,
  db: Firestore,
  rental: DocumentData,
): Promise<LateBooking | null> {
  const { listingId, startDate, endDate } = rental;
  if (typeof listingId !== "string" || listingId === "" || listingId.includes("/")) return null;
  if (!isDateString(startDate) || !isDateString(endDate)) return null;
  const listingRef = db.collection(LISTINGS).doc(listingId);
  const listing = await tx.get(listingRef);
  if (!listing.exists) return null;
  return { listingRef, stored: listing.get("bookedRanges"), startDate, endDate };
}

/**
 * Write step, inside the caller's transaction after [readLateBooking]: the rental's range now ends
 * on [end], and no other range changes (`withRangeEnd`).
 *
 * @param tx the transaction to write in.
 * @param booking what [readLateBooking] read in the same transaction.
 * @param end the range's new last day.
 * @returns true if something was written, false if the range is gone or already ends on [end].
 */
export function writeBookingEnd(tx: Transaction, booking: LateBooking, end: string): boolean {
  const ranges = withRangeEnd(booking.stored, booking.startDate, booking.endDate, end);
  if (!ranges) return false;
  tx.update(booking.listingRef, { bookedRanges: ranges });
  return true;
}

/**
 * Write step for a lost item, inside the caller's transaction after [readLateBooking]: the listing
 * becomes a `DRAFT`, so nobody requests an item that is gone, and the rental's range ends on the
 * rental's last day again. The requests already sent stay open, as when the owner unpublishes.
 * Call it once, when the rental becomes LOST: the owner may publish the listing again later.
 *
 * @param tx the transaction to write in.
 * @param booking what [readLateBooking] read in the same transaction.
 */
export function writeLostListing(tx: Transaction, booking: LateBooking): void {
  tx.update(booking.listingRef, { status: DRAFT });
  writeBookingEnd(tx, booking, booking.endDate);
}
