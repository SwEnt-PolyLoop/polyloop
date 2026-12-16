// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { DocumentReference, Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import * as autoCancel from "../../src/rental/autoCancel";
import * as missedPickup from "../../src/rental/missedPickup";
import {
  AUTO_CANCEL_TEXT,
  autoCancelBlockedRentals,
  autoCancelRental,
  isAutoCancelDueAt,
} from "../../src/rental/autoCancel";
import { CANCELLED } from "../../src/shared/firestoreNames";
import { autoCancelRentals } from "../../src/index";
import { hasSeenLastMessage } from "../fixtures/readTimes";
import { People, fund, people, rows, wallet } from "../fixtures/walletFixtures";

jest.mock("firebase-functions/logger");
// Firebase loads this ES module to verify tokens, which Jest cannot load; serverToday.ts and
// index.ts need it.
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

// Far from every date of the other test files, which share the emulator and leave their rentals
// there: a sweep at these times finds none of theirs on its pickup day. Rentals and listings of
// this file are deleted after each test, so that a sweep finds only those of its own test and its
// counts are exact.
const PICKUP = "2001-12-10";
const END = "2001-12-12";
// Winter, UTC+1: noon in Zurich is 11:00 UTC.
const BEFORE_NOON = new Date("2001-12-10T10:59:59Z");
const NOON = new Date("2001-12-10T11:00:00Z");
const LAST_MINUTE = new Date("2001-12-10T22:59:00Z");
const DAY_BEFORE_AFTERNOON = new Date("2001-12-09T15:00:00Z");
const DAY_AFTER = new Date("2001-12-11T11:00:00Z");
// Summer, UTC+2: noon in Zurich is 10:00 UTC.
const SUMMER_PICKUP = "2001-07-10";
const SUMMER_BEFORE_NOON = new Date("2001-07-10T09:59:59Z");
const SUMMER_NOON = new Date("2001-07-10T10:00:00Z");

const OTHER_RANGE = { start: "2002-01-05", end: "2002-01-07" };
const READ_BEFORE = Timestamp.fromDate(new Date("2001-12-01T10:00:00Z"));
const BORROWER_WALLET = { available: 10, heldAsDeposits: 40, heldForRentals: 15 };
const LENDER_WALLET = { available: 7, heldAsDeposits: 0, heldForRentals: 0 };

const created: DocumentReference[] = [];

afterEach(async () => {
  await Promise.all(created.splice(0).map((ref) => ref.delete()));
  jest.clearAllMocks();
});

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
 * the offer's addresses, and, unless [withListing] is false, a listing that books its days and
 * another range. Both participants read the chat before. Overridden by [fields].
 */
async function accepted({
  startDate = PICKUP,
  fields = {},
  withListing = true,
  listingId = randomUUID(),
} = {}): Promise<Accepted> {
  const who = people();
  if (withListing) {
    const listing = db.doc(`listings/${listingId}`);
    created.push(listing);
    await listing.set({ bookedRanges: [{ start: startDate, end: END }, OTHER_RANGE] });
  }
  await fund(who.borrower, BORROWER_WALLET);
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
    pickupAddress: "Rolex",
    returnAddress: "BC",
    pickupCodeHash: "pickup-fingerprint",
    returnCodeHash: "return-fingerprint",
    lastReadAt: { [who.lender]: READ_BEFORE, [who.borrower]: READ_BEFORE },
    ...fields,
  });
  await ref.collection("handoverCodes").doc("PICKUP").set({ code: "pickup-secret" });
  await ref.collection("handoverCodes").doc("RETURN").set({ code: "return-secret" });
  await ref.collection("private").doc("addresses").set({ pickup: "Rolex", dropOff: "BC" });
  const transactions = db.collection(`wallets/${who.borrower}/transactions`);
  await transactions
    .doc(`deposit_held_${ref.id}`)
    .set({ type: "DEPOSIT_HELD", amount: -40, itemTitle: "Camping tent" });
  await transactions
    .doc(`rental_price_held_${ref.id}`)
    .set({ type: "RENTAL_PAYMENT", amount: -15, itemTitle: "Camping tent" });
  return { who, ref, listingId };
}

/** The previous rental of [listingId], between other people, with [status]. */
async function previous(listingId: string, status: string): Promise<DocumentReference> {
  const who = people();
  return writeRental({
    ownerId: who.lender,
    borrowerId: who.borrower,
    status,
    listingId,
    // Before both pickup days, winter and summer: only an earlier rental blocks the item.
    startDate: "2001-07-01",
    endDate: "2001-07-08",
    deposit: 30,
  });
}

const messages = async (ref: DocumentReference) =>
  (await ref.collection("messages").get()).docs.map((doc) => doc.data());
const exists = async (ref: DocumentReference) => (await ref.get()).exists;
const bookedRanges = async (listingId: string) =>
  (await db.doc(`listings/${listingId}`).get()).get("bookedRanges");

// The emulator's clock may be a little off from the test's.
const CLOCK_SLACK_MS = 5000;

/** Checks that the borrower got the price and the deposit back, and the lender nothing. */
async function expectMoneyBack({ who, ref }: Accepted) {
  expect(await wallet(who.borrower)).toEqual({
    available: 65,
    heldAsDeposits: 0,
    heldForRentals: 0,
  });
  expect(await rows(who.borrower)).toEqual(
    expect.arrayContaining([
      expect.objectContaining({
        id: `rental_price_released_${ref.id}`,
        type: "RENTAL_PRICE_RELEASED",
        amount: 15,
      }),
      expect.objectContaining({
        id: `deposit_released_${ref.id}`,
        type: "DEPOSIT_RELEASED",
        amount: 40,
      }),
    ]),
  );
  expect(await wallet(who.lender)).toEqual(LENDER_WALLET);
  expect(await rows(who.lender)).toEqual([]);
}

/** Checks that [rental] was cancelled by the job, with every write of a cancel. */
async function expectAutoCancelled(rental: Accepted, before: number) {
  const { who, ref } = rental;
  const data = (await ref.get()).data();
  expect(data?.status).toBe(CANCELLED);
  expect(data?.missedPickup).toBeUndefined();
  expect(data?.cancelledAt).toBeInstanceOf(Timestamp);
  const cancelledAt = (data?.cancelledAt as Timestamp).toMillis();
  expect(cancelledAt).toBeGreaterThanOrEqual(before - CLOCK_SLACK_MS);
  expect(cancelledAt).toBeLessThanOrEqual(Date.now() + CLOCK_SLACK_MS);
  expect(data?.offer).toBeUndefined();
  expect(data?.pickupCodeHash).toBeUndefined();
  expect(data?.returnCodeHash).toBeUndefined();
  expect(await exists(ref.collection("private").doc("addresses"))).toBe(false);
  expect(await exists(ref.collection("handoverCodes").doc("PICKUP"))).toBe(false);
  expect(await exists(ref.collection("handoverCodes").doc("RETURN"))).toBe(false);
  expect(await messages(ref)).toEqual([
    expect.objectContaining({ text: AUTO_CANCEL_TEXT, type: "SYSTEM" }),
  ]);
  expect(data?.lastMessage).toBe(AUTO_CANCEL_TEXT);
  expect(hasSeenLastMessage(data, who.lender)).toBe(false);
  expect(hasSeenLastMessage(data, who.borrower)).toBe(false);
  await expectMoneyBack(rental);
}

/** Checks that [rental] is still as [accepted] wrote it. */
async function expectUntouched({ who, ref, listingId }: Accepted, startDate = PICKUP) {
  const data = (await ref.get()).data();
  expect(data?.status).toBe("ACCEPTED");
  expect(data?.cancelledAt).toBeUndefined();
  expect(data?.pickupCodeHash).toBe("pickup-fingerprint");
  expect(await exists(ref.collection("handoverCodes").doc("PICKUP"))).toBe(true);
  expect(await exists(ref.collection("private").doc("addresses"))).toBe(true);
  expect(await messages(ref)).toEqual([]);
  expect(await wallet(who.borrower)).toEqual(BORROWER_WALLET);
  expect(await wallet(who.lender)).toEqual(LENDER_WALLET);
  expect((await rows(who.borrower)).map((row) => row.id).sort()).toEqual(
    [`deposit_held_${ref.id}`, `rental_price_held_${ref.id}`].sort(),
  );
  expect(await bookedRanges(listingId)).toEqual([{ start: startDate, end: END }, OTHER_RANGE]);
}

describe("isAutoCancelDueAt", () => {
  it("is the pickup day from noon in Zurich, in winter and in summer", () => {
    expect(isAutoCancelDueAt(PICKUP, BEFORE_NOON)).toBe(false);
    expect(isAutoCancelDueAt(PICKUP, NOON)).toBe(true);
    expect(isAutoCancelDueAt(PICKUP, LAST_MINUTE)).toBe(true);
    expect(isAutoCancelDueAt(SUMMER_PICKUP, SUMMER_BEFORE_NOON)).toBe(false);
    expect(isAutoCancelDueAt(SUMMER_PICKUP, SUMMER_NOON)).toBe(true);
  });

  it("is never before the pickup day, and always after it", () => {
    expect(isAutoCancelDueAt(PICKUP, DAY_BEFORE_AFTERNOON)).toBe(false);
    expect(isAutoCancelDueAt(PICKUP, DAY_AFTER)).toBe(true);
  });

  it("is never an invalid date", () => {
    for (const startDate of [undefined, null, "", "2001-02-30", "10.12.2001", 20011210]) {
      expect(isAutoCancelDueAt(startDate, NOON)).toBe(false);
    }
  });
});

describe("autoCancelBlockedRentals", () => {
  for (const status of ["ACTIVE", "OVERDUE", "LOST"]) {
    it(`cancels the rental when the previous one is ${status}, and gives the money back`, async () => {
      const rental = await accepted();
      const blocking = await previous(rental.listingId, status);
      const blockingBefore = (await blocking.get()).data();
      const before = Date.now();

      expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 1, failed: 0 });

      await expectAutoCancelled(rental, before);
      expect(await bookedRanges(rental.listingId)).toEqual([OTHER_RANGE]);
      expect((await blocking.get()).data()).toEqual(blockingBefore);
    });
  }

  for (const status of ["RETURNED", "CLOSED"]) {
    it(`leaves the rental alone when the previous one is ${status}`, async () => {
      const rental = await accepted();
      await previous(rental.listingId, status);

      expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 0, failed: 0 });

      await expectUntouched(rental);
    });
  }

  it("leaves the rental alone when its listing has no other rental", async () => {
    const rental = await accepted();

    expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 0, failed: 0 });

    await expectUntouched(rental);
  });

  it("leaves the rental alone when only a later rental of the listing has its item out", async () => {
    const rental = await accepted();
    const next = people();
    await writeRental({
      ownerId: next.lender,
      borrowerId: next.borrower,
      status: "ACTIVE",
      listingId: rental.listingId,
      startDate: END,
      endDate: "2001-12-14",
      deposit: 30,
    });

    expect(await autoCancelBlockedRentals(db, DAY_AFTER)).toEqual({ done: 0, failed: 0 });

    await expectUntouched(rental);
  });

  it("cancels the rental when a previous rental with no valid start date has its item out", async () => {
    const rental = await accepted();
    const before = people();
    await writeRental({
      ownerId: before.lender,
      borrowerId: before.borrower,
      status: "ACTIVE",
      listingId: rental.listingId,
    });

    expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 1, failed: 0 });
  });

  it("leaves the rental alone when only rentals of another listing have their item out", async () => {
    const rental = await accepted();
    const otherListing = randomUUID();
    for (const status of ["ACTIVE", "OVERDUE", "LOST"]) {
      await previous(otherListing, status);
    }

    expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 0, failed: 0 });

    await expectUntouched(rental);
  });

  it("cancels the rental the day after its pickup day when the previous one is OVERDUE", async () => {
    const rental = await accepted();
    await previous(rental.listingId, "OVERDUE");
    const before = Date.now();

    expect(await autoCancelBlockedRentals(db, DAY_AFTER)).toEqual({ done: 1, failed: 0 });

    await expectAutoCancelled(rental, before);
  });

  it("leaves the rental alone the day after its pickup day when the previous one is RETURNED", async () => {
    const rental = await accepted();
    await previous(rental.listingId, "RETURNED");

    expect(await autoCancelBlockedRentals(db, DAY_AFTER)).toEqual({ done: 0, failed: 0 });

    await expectUntouched(rental);
  });

  for (const [name, now] of [
    ["the afternoon of the day before", DAY_BEFORE_AFTERNOON],
    ["one second before noon", BEFORE_NOON],
  ] as const) {
    it(`leaves the rental alone on ${name}`, async () => {
      const rental = await accepted();
      await previous(rental.listingId, "ACTIVE");

      expect(await autoCancelBlockedRentals(db, now)).toEqual({ done: 0, failed: 0 });

      await expectUntouched(rental);
    });
  }

  for (const [name, now] of [
    ["at noon", NOON],
    ["at 23:59", LAST_MINUTE],
  ] as const) {
    it(`cancels the rental ${name} in Zurich in winter`, async () => {
      const rental = await accepted();
      await previous(rental.listingId, "ACTIVE");
      const before = Date.now();

      expect(await autoCancelBlockedRentals(db, now)).toEqual({ done: 1, failed: 0 });

      await expectAutoCancelled(rental, before);
    });
  }

  it("waits until noon in Zurich in summer", async () => {
    const rental = await accepted({ startDate: SUMMER_PICKUP });
    await previous(rental.listingId, "ACTIVE");

    expect(await autoCancelBlockedRentals(db, SUMMER_BEFORE_NOON)).toEqual({ done: 0, failed: 0 });
    await expectUntouched(rental, SUMMER_PICKUP);

    const before = Date.now();
    expect(await autoCancelBlockedRentals(db, SUMMER_NOON)).toEqual({ done: 1, failed: 0 });
    await expectAutoCancelled(rental, before);
  });

  it("still cancels the rental and gives the money back when its listing was deleted", async () => {
    const rental = await accepted({ withListing: false });
    await previous(rental.listingId, "ACTIVE");
    const before = Date.now();

    expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 1, failed: 0 });

    await expectAutoCancelled(rental, before);
    expect(await exists(db.doc(`listings/${rental.listingId}`))).toBe(false);
  });

  it("cancels once and moves the money once when run twice", async () => {
    const rental = await accepted();
    await previous(rental.listingId, "OVERDUE");
    const before = Date.now();

    expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 1, failed: 0 });
    expect(await autoCancelBlockedRentals(db, LAST_MINUTE)).toEqual({ done: 0, failed: 0 });

    await expectAutoCancelled(rental, before);
  });

  it("cancels once and moves the money once when two runs go at once", async () => {
    const rental = await accepted();
    await previous(rental.listingId, "ACTIVE");
    const before = Date.now();

    const runs = await Promise.all([
      autoCancelBlockedRentals(db, NOON),
      autoCancelBlockedRentals(db, NOON),
    ]);

    expect(runs.map((run) => run.done).sort()).toEqual([0, 1]);
    expect(runs.map((run) => run.failed)).toEqual([0, 0]);
    await expectAutoCancelled(rental, before);
  });

  for (const status of ["ACTIVE", "CANCELLED", "REQUESTED"]) {
    it(`never touches a ${status} rental on its first day`, async () => {
      const listingId = randomUUID();
      await previous(listingId, "LOST");
      const other = await writeRental({
        status,
        listingId,
        startDate: PICKUP,
        endDate: END,
        deposit: 40,
      });
      const otherBefore = (await other.get()).data();

      expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 0, failed: 0 });

      expect((await other.get()).data()).toEqual(otherBefore);
      expect(await messages(other)).toEqual([]);
    });
  }

  it("counts a broken rental as failed, writes nothing and still cancels the others", async () => {
    const broken = await accepted({ fields: { deposit: null } });
    await previous(broken.listingId, "ACTIVE");
    const rental = await accepted();
    await previous(rental.listingId, "ACTIVE");
    const before = Date.now();

    expect(await autoCancelBlockedRentals(db, NOON)).toEqual({ done: 1, failed: 1 });

    await expectUntouched(broken);
    await expectAutoCancelled(rental, before);
    expect(logger.error).toHaveBeenCalledWith(
      `Could not auto-cancel the rental ${broken.ref.id}`,
      expect.anything(),
    );
  });
});

describe("autoCancelRental", () => {
  it("does nothing for a rental picked up since the query", async () => {
    const rental = await accepted();
    await previous(rental.listingId, "ACTIVE");
    await rental.ref.update({ status: "ACTIVE" });

    expect(await autoCancelRental(rental.ref, NOON)).toBe(false);

    expect((await rental.ref.get()).get("status")).toBe("ACTIVE");
    expect(await messages(rental.ref)).toEqual([]);
    expect(await wallet(rental.who.borrower)).toEqual(BORROWER_WALLET);
    expect(await wallet(rental.who.lender)).toEqual(LENDER_WALLET);
  });
});

describe("deployment", () => {
  it("runs autoCancelRentals every hour, Zurich time, in the app's region", () => {
    expect(autoCancelRentals.__endpoint.region).toEqual(["europe-west1"]);
    expect(autoCancelRentals.__endpoint.scheduleTrigger).toMatchObject({
      schedule: "every 60 minutes",
      timeZone: "Europe/Zurich",
    });
  });

  it("runs the sweep at the current time and logs how many rentals it cancelled", async () => {
    const sweep = jest
      .spyOn(autoCancel, "autoCancelBlockedRentals")
      .mockResolvedValueOnce({ done: 2, failed: 0 });
    // The missed-pickup sweep runs in the same job; see missedPickup.test.ts.
    const missed = jest
      .spyOn(missedPickup, "cancelMissedPickups")
      .mockResolvedValueOnce({ done: 0, failed: 0 });
    try {
      await autoCancelRentals.run({} as never);
      expect(sweep).toHaveBeenCalledWith(db, expect.any(Date));
    } finally {
      sweep.mockRestore();
      missed.mockRestore();
    }

    expect(logger.info).toHaveBeenCalledWith("Auto-cancelled 2 rentals.");
  });

  it("warns when some rentals could not be cancelled", async () => {
    const sweep = jest
      .spyOn(autoCancel, "autoCancelBlockedRentals")
      .mockResolvedValueOnce({ done: 1, failed: 2 });
    const missed = jest
      .spyOn(missedPickup, "cancelMissedPickups")
      .mockResolvedValueOnce({ done: 0, failed: 0 });
    try {
      await autoCancelRentals.run({} as never);
    } finally {
      sweep.mockRestore();
      missed.mockRestore();
    }

    expect(logger.warn).toHaveBeenCalledWith(
      "Auto-cancelled 1 rentals; 2 could not be cancelled.",
    );
  });
});
