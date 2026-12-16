// Made with Claude.

import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { confirmReturn } from "../../src/handover/handover";
import { OVERDUE_MESSAGE } from "../../src/rental/lateFees";
import { LOST_MESSAGE, isLostAt } from "../../src/rental/lostItem";
import {
  BOOKED,
  HELD,
  START_DATE,
  bookedLateRental,
  bookedRangesOf,
  charge,
  feeMessage,
  feeRows,
  lateRental,
  listingStatusOf,
  messages,
  onLateDay,
  rentalData,
} from "../fixtures/lateFeeFixtures";
import { RENTAL_CHANGED } from "../../src/shared/rentalRules";
import { People, fund, people, rows, wallet } from "../fixtures/walletFixtures";

jest.mock("firebase-functions/logger");
// Firebase loads this ES module to verify tokens, which Jest cannot load; handover.ts needs it.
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

/** The chat message of the rest of the deposit paid to the lender. */
function forfeitMessage(amount: number): string {
  return `The rest of the deposit · ${amount} PP paid to the lender`;
}

/** The lender's row of the rest of the deposit of rental [id], if any. */
async function forfeitRow(who: People, id: string) {
  return (await rows(who.lender)).find((row) => row.id === `deposit_forfeited_${id}`);
}

/** A [lateRental] whose return code is ready: its `handoverCodes/RETURN` and `returnCodeHash`. */
async function withReturnCode(who: People, fields: object = {}): Promise<string> {
  const id = await lateRental(who, { returnCodeHash: "return-fingerprint", ...fields });
  await db.doc(`rentals/${id}/handoverCodes/RETURN`).set({ code: "return-code" });
  return id;
}

describe("isLostAt", () => {
  it("is not lost on late day 3, up to midnight in Zurich in winter", () => {
    expect(isLostAt("2026-11-10", new Date("2026-11-13T22:59:00Z"))).toBe(false);
  });

  it("is lost from midnight in Zurich on late day 4 in winter, still the day before in UTC", () => {
    expect(isLostAt("2026-11-10", new Date("2026-11-13T23:00:00Z"))).toBe(true);
  });

  it("is lost from midnight in Zurich on late day 4 in summer", () => {
    expect(isLostAt("2026-07-10", new Date("2026-07-13T21:59:00Z"))).toBe(false);
    expect(isLostAt("2026-07-10", new Date("2026-07-13T22:00:00Z"))).toBe(true);
  });

  it("stays lost on later days", () => {
    expect(isLostAt("2026-11-10", new Date("2026-11-20T12:00:00Z"))).toBe(true);
  });
});

describe("chargeRentalLateFees on a lost item", () => {
  it("on late day 4, marks it lost, pays the rest and drops the return code", async () => {
    const who = people();
    const id = await withReturnCode(who);
    await charge(id, onLateDay(3));
    // Late day 3 is not lost yet.
    expect(await rentalData(id)).toMatchObject({ status: "OVERDUE", lateFees: 21 });
    expect(await forfeitRow(who, id)).toBeUndefined();

    expect(await charge(id, onLateDay(4))).toBe(true);

    const lost = await rentalData(id);
    expect(lost).toMatchObject({
      status: "LOST",
      deposit: 40,
      lateFees: 21,
      lastMessage: forfeitMessage(19),
    });
    expect(lost?.returnCodeHash).toBeUndefined();
    expect((await db.doc(`rentals/${id}/handoverCodes/RETURN`).get()).exists).toBe(false);
    expect((await messages(id)).slice(-2)).toEqual([LOST_MESSAGE, forfeitMessage(19)]);
    expect(await wallet(who.borrower)).toEqual({ ...HELD, heldAsDeposits: 0 });
    expect(await wallet(who.lender)).toMatchObject({ available: 40 });
    expect(await forfeitRow(who, id)).toMatchObject({
      type: "DEPOSIT_FORFEITED",
      amount: 19,
      itemTitle: "Camping tent",
    });
    // The borrower gets no row: their only one is the deposit held.
    expect(await rows(who.borrower)).toHaveLength(1);
  });

  it("on an active rental with no fee, charges the 3 days then the rest, in order", async () => {
    const who = people();
    const id = await lateRental(who);

    expect(await charge(id, onLateDay(6))).toBe(true);

    expect(await rentalData(id)).toMatchObject({ status: "LOST", lateFees: 21 });
    expect(await messages(id)).toEqual([
      OVERDUE_MESSAGE,
      feeMessage(1, 7),
      feeMessage(2, 7),
      feeMessage(3, 7),
      LOST_MESSAGE,
      forfeitMessage(19),
    ]);
    expect(await feeRows(who)).toHaveLength(3);
    expect(await wallet(who.lender)).toMatchObject({ available: 40 });
  });

  it("changes nothing more when it runs again, even twice at once", async () => {
    const who = people();
    const id = await lateRental(who);
    await charge(id, onLateDay(4));

    expect(await charge(id, onLateDay(4))).toBe(false);
    const other = people();
    const twice = await lateRental(other);
    const results = await Promise.all([charge(twice, onLateDay(5)), charge(twice, onLateDay(5))]);

    expect(results.sort()).toEqual([false, true]);
    for (const [person, rentalId] of [
      [who, id],
      [other, twice],
    ] as const) {
      expect((await messages(rentalId)).filter((text) => text === LOST_MESSAGE)).toHaveLength(1);
      expect(await wallet(person.borrower)).toEqual({ ...HELD, heldAsDeposits: 0 });
      expect(await wallet(person.lender)).toMatchObject({ available: 40 });
    }
  });

  it("marks lost with no forfeit when the fees used the deposit up", async () => {
    const who = people();
    const id = await lateRental(who, { deposit: 10 });

    expect(await charge(id, onLateDay(4))).toBe(true);

    expect(await rentalData(id)).toMatchObject({
      status: "LOST",
      lateFees: 10,
      lastMessage: LOST_MESSAGE,
    });
    expect(await messages(id)).toEqual([
      OVERDUE_MESSAGE,
      feeMessage(1, 7),
      feeMessage(2, 3),
      LOST_MESSAGE,
    ]);
    expect(await forfeitRow(who, id)).toBeUndefined();
    expect(await wallet(who.lender)).toMatchObject({ available: 10 });
  });

  it("only marks lost a rental whose deposit was never held", async () => {
    const who = people();
    const id = await lateRental(who, {}, false);
    await charge(id, onLateDay(1));

    expect(await charge(id, onLateDay(4))).toBe(true);

    expect(await rentalData(id)).toMatchObject({ status: "LOST", lastMessage: LOST_MESSAGE });
    expect(await messages(id)).toEqual([OVERDUE_MESSAGE, LOST_MESSAGE]);
    expect(await wallet(who.borrower)).toEqual(HELD);
    expect(await wallet(who.lender)).toBeUndefined();
  });

  it("marks lost without paying again when the forfeit row is already there", async () => {
    const who = people();
    const id = await lateRental(who);
    await charge(id, onLateDay(3));
    const row = { type: "DEPOSIT_FORFEITED", amount: 19, itemTitle: "Camping tent" };
    await db.doc(`wallets/${who.lender}/transactions/deposit_forfeited_${id}`).set(row);

    expect(await charge(id, onLateDay(4))).toBe(true);

    expect(await rentalData(id)).toMatchObject({ status: "LOST", lastMessage: LOST_MESSAGE });
    expect((await messages(id)).slice(-2)).toEqual([feeMessage(3, 7), LOST_MESSAGE]);
    expect(await wallet(who.borrower)).toEqual({ ...HELD, heldAsDeposits: 19 });
    expect(await wallet(who.lender)).toMatchObject({ available: 21 });
    expect(logger.warn).toHaveBeenCalledWith(
      "The rest of the deposit was already paid: marked lost only",
      { rentalId: id },
    );
  });

  it("refuses held deposits below the fees and the rest as internal, writing nothing", async () => {
    const who = people();
    const id = await withReturnCode(who);
    // Enough for the 21 PP of fees, not for the 19 PP left after them.
    const poor = { ...HELD, heldAsDeposits: 25 };
    await fund(who.borrower, poor);

    await expect(charge(id, onLateDay(4))).rejects.toMatchObject({ code: "internal" });

    const kept = await rentalData(id);
    expect(kept).toMatchObject({ status: "ACTIVE", returnCodeHash: "return-fingerprint" });
    expect(kept?.lateFees).toBeUndefined();
    expect((await db.doc(`rentals/${id}/handoverCodes/RETURN`).get()).exists).toBe(true);
    expect(await messages(id)).toEqual([]);
    expect(await wallet(who.borrower)).toEqual(poor);
    expect(await wallet(who.lender)).toBeUndefined();
    expect(logger.error).toHaveBeenCalledWith(
      "Held deposits do not cover the rest of the deposit",
      { rentalId: id, forfeit: 19, heldAsDeposits: 4 },
    );
  });
});

describe("a return scan after the item is lost", () => {
  it("is refused as RENTAL_CHANGED, the deposit staying with the lender", async () => {
    const who = people();
    const id = await withReturnCode(who);
    await charge(id, onLateDay(4));

    await expect(
      confirmReturn(db, who.lender, { rentalId: id, code: "return-code" }, onLateDay(4)),
    ).rejects.toMatchObject({ code: "failed-precondition", details: { reason: RENTAL_CHANGED } });

    expect(await rentalData(id)).toMatchObject({ status: "LOST" });
    expect(await wallet(who.lender)).toMatchObject({ available: 40 });
  });

  it("either returns the item or loses it when both run on late day 4 at once", async () => {
    const who = people();
    const id = await withReturnCode(who);

    const [charged, scanned] = await Promise.allSettled([
      charge(id, onLateDay(4)),
      confirmReturn(db, who.lender, { rentalId: id, code: "return-code" }, onLateDay(4)),
    ]);

    // The order is not controlled; each order has its own test (above, and in lateFees.test.ts).
    // This one checks that whichever ran first wins whole: a returned item keeps its deposit held,
    // a lost one pays it.
    const { status } = (await rentalData(id)) ?? {};
    expect(["RETURNED", "LOST"]).toContain(status);
    const lost = status === "LOST";
    if (lost) {
      expect(charged).toEqual({ status: "fulfilled", value: true });
      expect(scanned).toMatchObject({
        status: "rejected",
        reason: { code: "failed-precondition", details: { reason: RENTAL_CHANGED } },
      });
    } else {
      expect(charged).toEqual({ status: "fulfilled", value: false });
      expect(scanned.status).toBe("fulfilled");
    }
    expect(await wallet(who.borrower)).toEqual(lost ? { ...HELD, heldAsDeposits: 0 } : HELD);
    expect((await wallet(who.lender))?.available).toBe(lost ? 40 : undefined);
    expect(await charge(id, onLateDay(5))).toBe(false);
  });
});

describe("the booked range of a lost item", () => {
  it("goes back to the rental's own days, leaving the others", async () => {
    const next = { start: "2001-06-12", end: "2001-06-12" };
    const { id, listingId } = await bookedLateRental(people(), [BOOKED, next]);
    await charge(id, onLateDay(3));
    expect(await bookedRangesOf(listingId)).toEqual([
      next,
      { start: START_DATE, end: "2001-06-13" },
    ]);

    await charge(id, onLateDay(4));

    expect(await bookedRangesOf(listingId)).toEqual([BOOKED, next]);
  });

  it("is not added back to a listing that no longer holds it", async () => {
    const other = { start: "2001-06-20", end: "2001-06-22" };
    const { id, listingId } = await bookedLateRental(people(), [other]);

    await charge(id, onLateDay(4));

    expect(await bookedRangesOf(listingId)).toEqual([other]);
  });
});

describe("the listing of a lost item", () => {
  it("is unpublished when the item is lost, not while it is only late", async () => {
    const { id, listingId } = await bookedLateRental(people());
    await charge(id, onLateDay(3));
    expect(await listingStatusOf(listingId)).toBe("PUBLISHED");

    await charge(id, onLateDay(4));

    expect(await rentalData(id)).toMatchObject({ status: "LOST" });
    expect(await listingStatusOf(listingId)).toBe("DRAFT");
  });

  it("stays published when its owner publishes it again", async () => {
    const { id, listingId } = await bookedLateRental(people());
    await charge(id, onLateDay(4));
    await db.doc(`listings/${listingId}`).update({ status: "PUBLISHED" });

    expect(await charge(id, onLateDay(5))).toBe(false);

    expect(await listingStatusOf(listingId)).toBe("PUBLISHED");
  });

  it("stays published, like its rental stays late, when the deposit cannot be paid", async () => {
    const who = people();
    const { id, listingId } = await bookedLateRental(who);
    await fund(who.borrower, { ...HELD, heldAsDeposits: 25 });

    await expect(charge(id, onLateDay(4))).rejects.toMatchObject({ code: "internal" });

    expect(await rentalData(id)).toMatchObject({ status: "ACTIVE" });
    expect(await listingStatusOf(listingId)).toBe("PUBLISHED");
  });

  it("is not created again when it was deleted, and the item is still lost", async () => {
    const { id, listingId } = await bookedLateRental(people());
    await db.doc(`listings/${listingId}`).delete();

    expect(await charge(id, onLateDay(4))).toBe(true);

    expect(await rentalData(id)).toMatchObject({ status: "LOST" });
    expect((await db.doc(`listings/${listingId}`).get()).exists).toBe(false);
  });
});
