// Made with Claude.

import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { OVERDUE_MESSAGE } from "../src/lateFees";
import { LOST_MESSAGE, isLostAt } from "../src/lostItem";
import {
  HELD,
  charge,
  feeMessage,
  feeRows,
  lateRental,
  messages,
  onLateDay,
  rentalData,
} from "../src/testing/lateFeeFixtures";
import { People, people, rows, wallet } from "../src/testing/walletFixtures";

jest.mock("firebase-functions/logger");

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
});
