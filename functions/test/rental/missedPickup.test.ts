// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { DocumentReference, Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import * as autoCancel from "../../src/rental/autoCancel";
import * as missedPickup from "../../src/rental/missedPickup";
import {
  MISSED_PICKUP_REFUND_TEXT,
  MISSED_PICKUP_TEXT,
  cancelMissedPickup,
  cancelMissedPickups,
  isMissedPickupDueAt,
} from "../../src/rental/missedPickup";
import { CANCELLED } from "../../src/shared/firestoreNames";
import { autoCancelRentals } from "../../src/index";
import { hasSeenLastMessage } from "../fixtures/readTimes";
import { People, fund, people, rows, wallet } from "../fixtures/walletFixtures";

jest.mock("firebase-functions/logger");
// Firebase loads this ES module to verify tokens, which Jest cannot load; index.ts needs it.
jest.mock("jose", () => ({}));

let db: Firestore;

beforeAll(() => {
  // Without the emulator, the Admin SDK would write to the real project.
  if (!process.env.FIRESTORE_EMULATOR_HOST) {
    throw new Error(
      "These tests need the Firestore emulator. In functions/, run: " +
        'firebase emulators:exec --only firestore "npm test"',
    );
  }
  if (getApps().length === 0) initializeApp({ projectId: process.env.GCLOUD_PROJECT });
  db = getFirestore();
});

// Before every date of the other test files, which share the emulator and leave their rentals
// there: the sweep takes every ACCEPTED rental that started before its time, so at these times it
// finds only the rentals of this file, which are deleted after each test.
const PICKUP = "1999-12-10";
const END = "1999-12-12";
// Winter, UTC+1. The day after the pickup day is the last one a pickup scanned offline can sync,
// so the pickup is missed from midnight in Zurich at the start of 12 Dec (11 Dec, 23:00 UTC).
const PICKUP_EVENING = new Date("1999-12-10T20:00:00Z");
const SYNC_DAY_LAST_SECOND = new Date("1999-12-11T22:59:59Z");
const MISSED = new Date("1999-12-11T23:00:00Z");
const LATER = new Date("1999-12-20T10:00:00Z");
// Summer, UTC+2: midnight in Zurich at the start of 12 Jul is 11 Jul, 22:00 UTC.
const SUMMER_PICKUP = "1999-07-10";
const SUMMER_SYNC_DAY_LAST_SECOND = new Date("1999-07-11T21:59:59Z");
const SUMMER_MISSED = new Date("1999-07-11T22:00:00Z");

// These rentals start long before the real cutoff, so the tests charge from a day before them;
// "the cutoff" tests use the real one.
const CHARGED_FROM = "1999-01-01";

const OTHER_RANGE = { start: "2000-01-05", end: "2000-01-07" };
const READ_BEFORE = Timestamp.fromDate(new Date("1999-12-01T10:00:00Z"));
const BORROWER_WALLET = { available: 10, heldAsDeposits: 40, heldForRentals: 15 };
const LENDER_WALLET = { available: 7, heldAsDeposits: 0, heldForRentals: 0 };

const created: DocumentReference[] = [];

afterEach(async () => {
  await Promise.all(created.splice(0).map((ref) => ref.delete()));
  jest.clearAllMocks();
});

/** The missed-pickup sweep at [now], charging the rentals of this file. */
const sweep = (now: Date) => cancelMissedPickups(db, now, CHARGED_FROM);

/** Writes a rental with its own id, deleted after the test; returns its reference. */
async function writeRental(fields: object): Promise<DocumentReference> {
  const ref = db.collection("rentals").doc(randomUUID());
  created.push(ref);
  await ref.set(fields);
  return ref;
}

interface Accepted {
  who: People;
  ref: DocumentReference;
  listingId: string;
}

/**
 * An ACCEPTED rental from [startDate] to [END] at 15 PP with its 40 PP deposit held: both wallets,
 * the `deposit_held_<id>` and `rental_price_held_<id>` rows, both handover codes and their hashes,
 * the offer's addresses, and a listing that books its days and another range. Both participants
 * read the chat before. Overridden by [fields]; [borrowerWallet] replaces the borrower's balances;
 * [priceHeld], [depositHeld] and [withListing] false leave out the price row, the deposit row and
 * the listing.
 */
async function accepted({
  startDate = PICKUP,
  fields = {},
  borrowerWallet = BORROWER_WALLET,
  priceHeld = true,
  depositHeld = true,
  withListing = true,
} = {}): Promise<Accepted> {
  const who = people();
  const listingId = randomUUID();
  const listing = db.doc(`listings/${listingId}`);
  created.push(listing);
  if (withListing) {
    await listing.set({ bookedRanges: [{ start: startDate, end: END }, OTHER_RANGE] });
  }
  await fund(who.borrower, borrowerWallet);
  await fund(who.lender, LENDER_WALLET);
  const ref = await writeRental({
    ownerId: who.lender,
    borrowerId: who.borrower,
    participants: [who.lender, who.borrower],
    status: "ACCEPTED",
    listingId,
    listingTitle: "Camping tent",
    startDate,
    endDate: END,
    deposit: 40,
    totalPrice: 15,
    pickupCodeHash: "pickup-fingerprint",
    returnCodeHash: "return-fingerprint",
    lastReadAt: { [who.lender]: READ_BEFORE, [who.borrower]: READ_BEFORE },
    ...fields,
  });
  await ref.collection("handoverCodes").doc("PICKUP").set({ code: "pickup-secret" });
  await ref.collection("handoverCodes").doc("RETURN").set({ code: "return-secret" });
  await ref.collection("private").doc("addresses").set({ pickup: "Rolex", dropOff: "BC" });
  const transactions = db.collection(`wallets/${who.borrower}/transactions`);
  if (depositHeld) {
    await transactions
      .doc(`deposit_held_${ref.id}`)
      .set({ type: "DEPOSIT_HELD", amount: -40, itemTitle: "Camping tent" });
  }
  if (priceHeld) {
    await transactions
      .doc(`rental_price_held_${ref.id}`)
      .set({ type: "RENTAL_PAYMENT", amount: -15, itemTitle: "Camping tent" });
  }
  return { who, ref, listingId };
}

const messages = async (ref: DocumentReference) =>
  (await ref.collection("messages").get()).docs.map((doc) => doc.data());
const exists = async (ref: DocumentReference) => (await ref.get()).exists;
const bookedRanges = async (listingId: string) =>
  (await db.doc(`listings/${listingId}`).get()).get("bookedRanges");

/** Checks that [rental] was cancelled as a missed pickup: price to the lender, deposit back. */
async function expectMissedPickupCancelled({ who, ref, listingId }: Accepted) {
  const data = (await ref.get()).data();
  expect(data?.status).toBe(CANCELLED);
  expect(data?.missedPickup).toBe(true);
  expect(data?.cancelledAt).toBeInstanceOf(Timestamp);
  expect(data?.pickupCodeHash).toBeUndefined();
  expect(data?.returnCodeHash).toBeUndefined();
  expect(await exists(ref.collection("private").doc("addresses"))).toBe(false);
  expect(await exists(ref.collection("handoverCodes").doc("PICKUP"))).toBe(false);
  expect(await exists(ref.collection("handoverCodes").doc("RETURN"))).toBe(false);
  expect(await messages(ref)).toEqual([
    expect.objectContaining({ text: MISSED_PICKUP_TEXT, type: "SYSTEM" }),
  ]);
  expect(hasSeenLastMessage(data, who.lender)).toBe(false);
  expect(hasSeenLastMessage(data, who.borrower)).toBe(false);
  expect(await bookedRanges(listingId)).toEqual([OTHER_RANGE]);
  // The price held since the request is paid to the lender; only the deposit goes back.
  expect(await wallet(who.borrower)).toEqual({
    available: 50,
    heldAsDeposits: 0,
    heldForRentals: 0,
  });
  expect((await rows(who.borrower)).map((row) => row.id).sort()).toEqual(
    [`deposit_held_${ref.id}`, `deposit_released_${ref.id}`, `rental_price_held_${ref.id}`].sort(),
  );
  expect(await rows(who.borrower)).toEqual(
    expect.arrayContaining([
      expect.objectContaining({
        id: `deposit_released_${ref.id}`,
        type: "DEPOSIT_RELEASED",
        amount: 40,
      }),
    ]),
  );
  expect(await wallet(who.lender)).toEqual({ ...LENDER_WALLET, available: 22 });
  expect(await rows(who.lender)).toEqual([
    expect.objectContaining({
      id: `rental_payment_${ref.id}`,
      type: "RENTAL_PAYMENT",
      amount: 15,
      itemTitle: "Camping tent",
    }),
  ]);
}

/**
 * Checks that [rental] was cancelled with the price and deposit given back ([borrower] are the
 * borrower's balances then), the lender unpaid and no missed-pickup flag.
 */
async function expectRefunded({ who, ref }: Accepted, borrower: object) {
  const data = (await ref.get()).data();
  expect(data?.status).toBe(CANCELLED);
  expect(data?.missedPickup).toBeUndefined();
  expect(await messages(ref)).toEqual([
    expect.objectContaining({ text: MISSED_PICKUP_REFUND_TEXT, type: "SYSTEM" }),
  ]);
  expect(await wallet(who.borrower)).toEqual(borrower);
  expect(await wallet(who.lender)).toEqual(LENDER_WALLET);
  expect(await rows(who.lender)).toEqual([]);
}

/** Checks that [rental] is still as [accepted] wrote it. */
async function expectUntouched({ who, ref, listingId }: Accepted) {
  const data = (await ref.get()).data();
  expect(data?.status).toBe("ACCEPTED");
  expect(data?.cancelledAt).toBeUndefined();
  expect(await exists(ref.collection("handoverCodes").doc("PICKUP"))).toBe(true);
  expect(await messages(ref)).toEqual([]);
  expect(await wallet(who.borrower)).toEqual(BORROWER_WALLET);
  expect(await wallet(who.lender)).toEqual(LENDER_WALLET);
  expect(await rows(who.lender)).toEqual([]);
  expect(await bookedRanges(listingId)).toEqual([{ start: PICKUP, end: END }, OTHER_RANGE]);
}

describe("isMissedPickupDueAt", () => {
  it("waits until the day a pickup scanned offline can still sync is over, in winter and summer", () => {
    expect(isMissedPickupDueAt(PICKUP, PICKUP_EVENING)).toBe(false);
    expect(isMissedPickupDueAt(PICKUP, SYNC_DAY_LAST_SECOND)).toBe(false);
    expect(isMissedPickupDueAt(PICKUP, MISSED)).toBe(true);
    expect(isMissedPickupDueAt(PICKUP, LATER)).toBe(true);
    expect(isMissedPickupDueAt(SUMMER_PICKUP, SUMMER_SYNC_DAY_LAST_SECOND)).toBe(false);
    expect(isMissedPickupDueAt(SUMMER_PICKUP, SUMMER_MISSED)).toBe(true);
  });

  it("is never an invalid date", () => {
    for (const startDate of [undefined, null, "", "1999-02-30", "10.12.1999", 19991210]) {
      expect(isMissedPickupDueAt(startDate, LATER)).toBe(false);
    }
  });
});

describe("cancelMissedPickups", () => {
  it("cancels a missed pickup, pays the lender the price and gives the deposit back", async () => {
    const rental = await accepted();

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });

    await expectMissedPickupCancelled(rental);
  });

  it("leaves the rental alone while a pickup scanned offline can still sync", async () => {
    const rental = await accepted();

    expect(await sweep(SYNC_DAY_LAST_SECOND)).toEqual({ done: 0, failed: 0 });

    await expectUntouched(rental);
  });

  for (const status of ["ACTIVE", "OVERDUE", "LOST"]) {
    it(`leaves it to the auto-cancel when the previous rental is ${status}`, async () => {
      const rental = await accepted();
      const previous = people();
      await writeRental({
        ownerId: previous.lender,
        borrowerId: previous.borrower,
        status,
        listingId: rental.listingId,
        startDate: "1999-12-01",
        endDate: "1999-12-08",
        deposit: 30,
      });

      expect(await sweep(MISSED)).toEqual({ done: 0, failed: 0 });

      await expectUntouched(rental);
    });
  }

  it("never touches a picked-up rental", async () => {
    const who = people();
    const ref = await writeRental({
      ownerId: who.lender,
      borrowerId: who.borrower,
      status: "ACTIVE",
      startDate: PICKUP,
      endDate: END,
    });

    expect(await sweep(MISSED)).toEqual({ done: 0, failed: 0 });

    expect((await ref.get()).get("status")).toBe("ACTIVE");
  });

  it("cancels and pays once when it runs again", async () => {
    const rental = await accepted();

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });
    expect(await sweep(LATER)).toEqual({ done: 0, failed: 0 });
    expect(await cancelMissedPickup(rental.ref, LATER, CHARGED_FROM)).toBe(false);

    await expectMissedPickupCancelled(rental);
  });

  it("takes the price from the available balance for a rental sent before prices were held", async () => {
    const rental = await accepted({
      priceHeld: false,
      borrowerWallet: { available: 25, heldAsDeposits: 40, heldForRentals: 0 },
    });

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });

    expect(await wallet(rental.who.borrower)).toEqual({
      available: 50,
      heldAsDeposits: 0,
      heldForRentals: 0,
    });
    expect(await rows(rental.who.borrower)).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ id: `rental_payment_${rental.ref.id}`, amount: -15 }),
      ]),
    );
    expect(await wallet(rental.who.lender)).toEqual({ ...LENDER_WALLET, available: 22 });
  });

  it("writes nothing and counts a failure when the held price is not covered", async () => {
    const rental = await accepted({
      borrowerWallet: { available: 10, heldAsDeposits: 40, heldForRentals: 5 },
    });

    expect(await sweep(MISSED)).toEqual({ done: 0, failed: 1 });

    expect((await rental.ref.get()).get("status")).toBe("ACCEPTED");
    expect(await wallet(rental.who.lender)).toEqual(LENDER_WALLET);
    expect(logger.error).toHaveBeenCalledWith(
      `Could not cancel the missed pickup ${rental.ref.id}`,
      expect.anything(),
    );
  });

  it("cancels without paying the lender a price never held that the borrower cannot pay", async () => {
    const rental = await accepted({
      priceHeld: false,
      borrowerWallet: { available: 5, heldAsDeposits: 40, heldForRentals: 0 },
    });

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });

    await expectRefunded(rental, { available: 45, heldAsDeposits: 0, heldForRentals: 0 });
    expect(logger.warn).toHaveBeenCalledWith("Missed pickup cancelled without paying the lender", {
      rentalId: rental.ref.id,
    });
  });

  it("pays the lender once when their row already exists", async () => {
    const rental = await accepted({
      borrowerWallet: { available: 10, heldAsDeposits: 40, heldForRentals: 0 },
    });
    await fund(rental.who.lender, { ...LENDER_WALLET, available: 22 });
    await db
      .doc(`wallets/${rental.who.lender}/transactions/rental_payment_${rental.ref.id}`)
      .set({ type: "RENTAL_PAYMENT", amount: 15, itemTitle: "Camping tent" });

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });

    await expectMissedPickupCancelled(rental);
  });

  it("pays the lender and moves no deposit when none was held", async () => {
    const rental = await accepted({
      depositHeld: false,
      borrowerWallet: { available: 10, heldAsDeposits: 0, heldForRentals: 15 },
    });

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });

    expect((await rental.ref.get()).get("missedPickup")).toBe(true);
    expect(await wallet(rental.who.borrower)).toEqual({
      available: 10,
      heldAsDeposits: 0,
      heldForRentals: 0,
    });
    expect(await wallet(rental.who.lender)).toEqual({ ...LENDER_WALLET, available: 22 });
  });

  it("still cancels and pays when the listing was deleted", async () => {
    const rental = await accepted({ withListing: false });

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });

    expect((await rental.ref.get()).get("missedPickup")).toBe(true);
    expect(await exists(db.doc(`listings/${rental.listingId}`))).toBe(false);
    expect(await wallet(rental.who.lender)).toEqual({ ...LENDER_WALLET, available: 22 });
  });

  it("charges the rental when only a later rental of the listing has the item", async () => {
    const rental = await accepted();
    const next = people();
    // A one-day rental's successor may start two days later and be picked up before this run.
    await writeRental({
      ownerId: next.lender,
      borrowerId: next.borrower,
      status: "ACTIVE",
      listingId: rental.listingId,
      startDate: "1999-12-12",
      endDate: "1999-12-13",
      deposit: 30,
    });

    expect(await sweep(MISSED)).toEqual({ done: 1, failed: 0 });

    await expectMissedPickupCancelled(rental);
  });

  it("gives everything back for a pickup day before the cutoff", async () => {
    const rental = await accepted();

    // The real cutoff, long after this rental's pickup day.
    expect(await cancelMissedPickup(rental.ref, MISSED)).toBe(true);

    await expectRefunded(rental, { available: 65, heldAsDeposits: 0, heldForRentals: 0 });
  });

  it("charges from the cutoff day on, and gives back before it", async () => {
    const before = await accepted({ startDate: "1999-12-09" });
    const onTheDay = await accepted();

    expect(await cancelMissedPickups(db, MISSED, PICKUP)).toEqual({ done: 2, failed: 0 });

    await expectRefunded(before, { available: 65, heldAsDeposits: 0, heldForRentals: 0 });
    await expectMissedPickupCancelled(onTheDay);
  });

  it("hands each due rental to the given cancel", async () => {
    const rental = await accepted();
    const cancel = jest.fn().mockResolvedValue(true);

    expect(await cancelMissedPickups(db, MISSED, CHARGED_FROM, cancel)).toEqual({
      done: 1,
      failed: 0,
    });

    expect(cancel).toHaveBeenCalledWith(
      expect.objectContaining({ id: rental.ref.id }),
      MISSED,
      CHARGED_FROM,
    );
  });
});

describe("autoCancelRentals, missed pickups", () => {
  async function runJob(missed: { done: number; failed: number }) {
    const blocked = jest
      .spyOn(autoCancel, "autoCancelBlockedRentals")
      .mockResolvedValueOnce({ done: 0, failed: 0 });
    const sweep = jest.spyOn(missedPickup, "cancelMissedPickups").mockResolvedValueOnce(missed);
    try {
      await autoCancelRentals.run({} as never);
      // The item-not-back cancel first, at the same time: a rental it refunds is never charged.
      expect(blocked.mock.invocationCallOrder[0]).toBeLessThan(sweep.mock.invocationCallOrder[0]);
      expect(sweep).toHaveBeenCalledWith(db, blocked.mock.calls[0][1]);
    } finally {
      blocked.mockRestore();
      sweep.mockRestore();
    }
  }

  it("runs the missed-pickup sweep and logs how many it cancelled", async () => {
    await runJob({ done: 3, failed: 0 });

    expect(logger.info).toHaveBeenCalledWith("Cancelled 3 missed pickups.");
  });

  it("warns when some missed pickups could not be cancelled", async () => {
    await runJob({ done: 1, failed: 2 });

    expect(logger.warn).toHaveBeenCalledWith(
      "Cancelled 1 missed pickups; 2 could not be cancelled.",
    );
  });
});
