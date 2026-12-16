// Made with Claude.

import { randomUUID } from "node:crypto";
import { getFirestore } from "firebase-admin/firestore";
import { chargeRentalLateFees } from "../../src/rental/lateFees";
import { People, fund, rental, rows } from "./walletFixtures";

/**
 * Long before every date of the test files that do not use these fixtures, which share the
 * emulator and leave their rentals there: a sweep at these dates finds none of theirs past its
 * endDate. It can find those of the other files that use these fixtures, so sweep tests check
 * their own rentals only.
 */
export const END_DATE = "2001-06-10";

/** Noon in Zurich (summer, UTC+2) on late [day] of a rental ending on [END_DATE]. */
export function onLateDay(day: number): Date {
  return new Date(`2001-06-${10 + day}T10:00:00Z`);
}

/** The chat message of the fee of late [day]. */
export function feeMessage(day: number, amount: number): string {
  return `Late fee for day ${day} · ${amount} PP taken from the deposit`;
}

/** The borrower's wallet of a [lateRental]: its 40 PP deposit held. */
export const HELD = { available: 10, heldAsDeposits: 40, heldForRentals: 0 };

/**
 * An ACTIVE rental between [who] ending on [END_DATE], at 5 PP a day (a fee of 7 PP) with a 40 PP
 * deposit, overridden by [fields]. Its borrower's wallet holds 40 PP, and, unless [held] is false,
 * has the rental's `deposit_held_<rentalId>` row. The lender has no wallet. Returns its id.
 */
export async function lateRental(who: People, fields: object = {}, held = true): Promise<string> {
  const id = await rental(who, "ACTIVE", { pricePerDay: 5, endDate: END_DATE, ...fields });
  await fund(who.borrower, HELD);
  if (held) {
    await getFirestore()
      .collection(`wallets/${who.borrower}/transactions`)
      .doc(`deposit_held_${id}`)
      .set({ type: "DEPOSIT_HELD", amount: -40, itemTitle: "Camping tent" });
  }
  return id;
}

/** The first day of a [bookedLateRental]; it ends on [END_DATE]. */
export const START_DATE = "2001-06-08";

/** The range a [bookedLateRental] books in its listing, before any extension. */
export const BOOKED = { start: START_DATE, end: END_DATE };

/**
 * A [lateRental] from [START_DATE] on a fresh published listing whose `bookedRanges` are [ranges],
 * its own [BOOKED] one by default, with [fields] on the rental. Returns both ids.
 */
export async function bookedLateRental(
  who: People,
  ranges: object[] = [BOOKED],
  fields: object = {},
  held = true,
): Promise<{ id: string; listingId: string }> {
  const listingId = randomUUID();
  await getFirestore()
    .collection("listings")
    .doc(listingId)
    .set({ status: "PUBLISHED", bookedRanges: ranges });
  const id = await lateRental(who, { listingId, startDate: START_DATE, ...fields }, held);
  return { id, listingId };
}

/** The listing's `bookedRanges` as stored. */
export async function bookedRangesOf(listingId: string): Promise<unknown> {
  return (await getFirestore().collection("listings").doc(listingId).get()).get("bookedRanges");
}

/** The listing's `status` as stored, or undefined when it has none or was deleted. */
export async function listingStatusOf(listingId: string): Promise<unknown> {
  return (await getFirestore().collection("listings").doc(listingId).get()).get("status");
}

/** Runs the late-fee job on the rental [id] at [now]. */
export async function charge(id: string, now: Date): Promise<boolean> {
  return chargeRentalLateFees(getFirestore().collection("rentals").doc(id), now);
}

export async function rentalData(id: string) {
  return (await getFirestore().collection("rentals").doc(id).get()).data();
}

/** The chat's texts in the app's order: by `sentAt`, then by id for messages written together. */
export async function messages(id: string): Promise<string[]> {
  const snap = await getFirestore().collection(`rentals/${id}/messages`).orderBy("sentAt").get();
  return snap.docs.map((doc) => doc.get("text"));
}

/** The lender's late-fee rows, by day. */
export async function feeRows(who: People) {
  return (await rows(who.lender)).filter((row) => row.id.startsWith("late_fee_"));
}
