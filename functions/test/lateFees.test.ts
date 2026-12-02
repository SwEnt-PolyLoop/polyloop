// Made with Claude.

import { Firestore, getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { confirmReturn, confirmReturnOk } from "../src/handover";
import * as lateFees from "../src/lateFees";
import {
  OVERDUE_MESSAGE,
  chargeOverdueRentals,
  chargeRentalLateFees,
  feeOf,
  lateDaysAt,
} from "../src/lateFees";
import { chargeLateFees } from "../src/index";
import { hasSeenLastMessage } from "../src/testing/readTimes";
import { People, fund, people, rental, rows, wallet } from "../src/testing/walletFixtures";
import { LATE_FEE } from "../src/wallet";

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
  db = getFirestore();
});

// Long before every date of the other test files, which share the emulator and leave their rentals
// there: a sweep at these dates finds none of theirs past its endDate.
const END_DATE = "2001-06-10";

/** Noon in Zurich (summer, UTC+2) on late [day] of a rental ending on [END_DATE]. */
function onLateDay(day: number): Date {
  return new Date(`2001-06-${10 + day}T10:00:00Z`);
}

/** The chat message of the fee of late [day]. */
function feeMessage(day: number, amount: number): string {
  return `Late fee for day ${day} · ${amount} PP taken from the deposit`;
}

const HELD = { available: 10, heldAsDeposits: 40, heldForRentals: 0 };

/**
 * An ACTIVE rental between [who] ending on [END_DATE], at 5 PP a day (a fee of 7 PP) with a 40 PP
 * deposit, overridden by [fields]. Its borrower's wallet holds 40 PP, and, unless [held] is false,
 * has the rental's `deposit_held_<rentalId>` row. The lender has no wallet. Returns its id.
 */
async function lateRental(who: People, fields: object = {}, held = true): Promise<string> {
  const id = await rental(who, "ACTIVE", { pricePerDay: 5, endDate: END_DATE, ...fields });
  await fund(who.borrower, HELD);
  if (held) {
    await db
      .collection(`wallets/${who.borrower}/transactions`)
      .doc(`deposit_held_${id}`)
      .set({ type: "DEPOSIT_HELD", amount: -40, itemTitle: "Camping tent" });
  }
  return id;
}

async function charge(id: string, now: Date): Promise<boolean> {
  return chargeRentalLateFees(db.collection("rentals").doc(id), now);
}

async function rentalData(id: string) {
  return (await db.collection("rentals").doc(id).get()).data();
}

/** The chat's texts in the app's order: by `sentAt`, then by id for messages written together. */
async function messages(id: string): Promise<string[]> {
  const snap = await db.collection(`rentals/${id}/messages`).orderBy("sentAt").get();
  return snap.docs.map((doc) => doc.get("text"));
}

/** The lender's late-fee rows, by day. */
async function feeRows(who: People) {
  return (await rows(who.lender)).filter((row) => row.id.startsWith("late_fee_"));
}

describe("lateDaysAt", () => {
  it("counts no late day before endDate", () => {
    expect(lateDaysAt("2026-11-10", new Date("2026-11-05T12:00:00Z"))).toBe(0);
  });

  it("counts no late day on endDate itself, up to midnight in Zurich", () => {
    expect(lateDaysAt("2026-11-10", new Date("2026-11-10T22:59:00Z"))).toBe(0);
  });

  it("starts day 1 at midnight in Zurich in winter, still the day before in UTC", () => {
    expect(lateDaysAt("2026-11-10", new Date("2026-11-10T23:00:00Z"))).toBe(1);
  });

  it("starts day 1 at midnight in Zurich in summer", () => {
    expect(lateDaysAt("2026-07-10", new Date("2026-07-10T21:59:00Z"))).toBe(0);
    expect(lateDaysAt("2026-07-10", new Date("2026-07-10T22:00:00Z"))).toBe(1);
  });

  it("counts at most 3 late days", () => {
    expect(lateDaysAt("2026-11-10", new Date("2026-11-15T12:00:00Z"))).toBe(3);
  });
});

describe("feeOf", () => {
  it("is the price per day plus 2 PP, capped at what is left of the deposit", () => {
    expect(feeOf(5, 40)).toBe(7);
    expect(feeOf(5, 3)).toBe(3);
    expect(feeOf(5, 0)).toBe(0);
  });
});

describe("deployment", () => {
  it("runs chargeLateFees at midnight and 1 a.m., Zurich time, in the app's region", () => {
    expect(chargeLateFees.__endpoint.region).toEqual(["europe-west1"]);
    expect(chargeLateFees.__endpoint.scheduleTrigger).toMatchObject({
      schedule: "0 0,1 * * *",
      timeZone: "Europe/Zurich",
    });
  });

  it("logs how many late rentals the run updated", async () => {
    const sweep = jest
      .spyOn(lateFees, "chargeOverdueRentals")
      .mockResolvedValueOnce({ done: 2, failed: 0 });
    jest.mocked(logger.info).mockClear();
    try {
      await chargeLateFees.run({} as never);
    } finally {
      sweep.mockRestore();
    }

    expect(logger.info).toHaveBeenCalledWith("Updated 2 late rentals.");
  });

  it("warns when some late rentals could not be updated", async () => {
    const sweep = jest
      .spyOn(lateFees, "chargeOverdueRentals")
      .mockResolvedValueOnce({ done: 1, failed: 2 });
    jest.mocked(logger.warn).mockClear();
    try {
      await chargeLateFees.run({} as never);
    } finally {
      sweep.mockRestore();
    }

    expect(logger.warn).toHaveBeenCalledWith("Updated 1 late rentals; 2 could not be updated.");
  });
});

describe("chargeRentalLateFees", () => {
  it("does nothing on endDate itself", async () => {
    const who = people();
    const id = await lateRental(who);

    expect(await charge(id, onLateDay(0))).toBe(false);

    expect(await rentalData(id)).toMatchObject({ status: "ACTIVE" });
    expect((await rentalData(id))?.lateFees).toBeUndefined();
    expect(await messages(id)).toEqual([]);
    expect(await wallet(who.borrower)).toEqual(HELD);
  });

  it("on day 1, marks the rental overdue and pays the first fee to the lender", async () => {
    const who = people();
    const id = await lateRental(who);

    expect(await charge(id, onLateDay(1))).toBe(true);

    const late = await rentalData(id);
    expect(late).toMatchObject({ status: "OVERDUE", lateFees: 7, lastMessage: feeMessage(1, 7) });
    expect(await messages(id)).toEqual([OVERDUE_MESSAGE, feeMessage(1, 7)]);
    expect(hasSeenLastMessage(late, who.lender)).toBe(false);
    expect(hasSeenLastMessage(late, who.borrower)).toBe(false);
    expect(await wallet(who.borrower)).toEqual({ ...HELD, heldAsDeposits: 33 });
    // The lender had no wallet: it is created.
    expect(await wallet(who.lender)).toEqual({
      available: 7,
      heldAsDeposits: 0,
      heldForRentals: 0,
    });
    expect(await feeRows(who)).toMatchObject([
      { id: `late_fee_${id}_1`, type: LATE_FEE, amount: 7, itemTitle: "Camping tent" },
    ]);
    expect(await rows(who.borrower)).toHaveLength(1);
  });

  it("charges days 2 and 3 once each, on their own day", async () => {
    const who = people();
    const id = await lateRental(who);

    for (const day of [1, 2, 3]) expect(await charge(id, onLateDay(day))).toBe(true);

    expect(await rentalData(id)).toMatchObject({ status: "OVERDUE", lateFees: 21 });
    expect(await messages(id)).toEqual([
      OVERDUE_MESSAGE,
      feeMessage(1, 7),
      feeMessage(2, 7),
      feeMessage(3, 7),
    ]);
    expect((await feeRows(who)).map((row) => row.id)).toEqual(
      [1, 2, 3].map((day) => `late_fee_${id}_${day}`),
    );
    expect(await wallet(who.borrower)).toEqual({ ...HELD, heldAsDeposits: 19 });
    expect(await wallet(who.lender)).toMatchObject({ available: 21 });
  });

  it("charges nothing more when it runs again the same day, even twice at once", async () => {
    const who = people();
    const id = await lateRental(who);
    await charge(id, onLateDay(1));

    expect(await charge(id, onLateDay(1))).toBe(false);
    const results = await Promise.all([charge(id, onLateDay(2)), charge(id, onLateDay(2))]);

    expect(results.sort()).toEqual([false, true]);
    expect(await rentalData(id)).toMatchObject({ lateFees: 14 });
    expect(await feeRows(who)).toHaveLength(2);
    expect(await messages(id)).toEqual([OVERDUE_MESSAGE, feeMessage(1, 7), feeMessage(2, 7)]);
    expect(await wallet(who.lender)).toMatchObject({ available: 14 });
  });

  it("catches up every missed day at once, at most 3, in order", async () => {
    const who = people();
    const id = await lateRental(who);

    expect(await charge(id, onLateDay(5))).toBe(true);

    expect(await rentalData(id)).toMatchObject({
      status: "OVERDUE",
      lateFees: 21,
      lastMessage: feeMessage(3, 7),
    });
    expect(await messages(id)).toEqual([
      OVERDUE_MESSAGE,
      feeMessage(1, 7),
      feeMessage(2, 7),
      feeMessage(3, 7),
    ]);
    expect(await wallet(who.borrower)).toEqual({ ...HELD, heldAsDeposits: 19 });
    expect(await wallet(who.lender)).toMatchObject({ available: 21 });
  });

  it("caps the fees at the deposit left, with no row or message of 0 PP", async () => {
    const who = people();
    const id = await lateRental(who, { deposit: 10 });

    expect(await charge(id, onLateDay(3))).toBe(true);
    expect(await charge(id, onLateDay(4))).toBe(false);

    expect(await rentalData(id)).toMatchObject({ lateFees: 10, lastMessage: feeMessage(2, 3) });
    expect(await feeRows(who)).toMatchObject([{ amount: 7 }, { amount: 3 }]);
    expect(await messages(id)).toEqual([OVERDUE_MESSAGE, feeMessage(1, 7), feeMessage(2, 3)]);
    expect(await wallet(who.borrower)).toEqual({ ...HELD, heldAsDeposits: 30 });
  });

  it("leaves a rental the return scan reached first alone", async () => {
    const who = people();
    const id = await lateRental(who);
    await db.collection("rentals").doc(id).update({ status: "RETURNED" });

    expect(await charge(id, onLateDay(2))).toBe(false);

    expect(await rentalData(id)).toMatchObject({ status: "RETURNED" });
    expect(await messages(id)).toEqual([]);
    expect(await wallet(who.borrower)).toEqual(HELD);
    expect(await wallet(who.lender)).toBeUndefined();
  });

  it("only marks overdue a rental whose deposit was never held", async () => {
    const who = people();
    const id = await lateRental(who, {}, false);

    expect(await charge(id, onLateDay(1))).toBe(true);
    expect(await charge(id, onLateDay(2))).toBe(false);

    const late = await rentalData(id);
    expect(late).toMatchObject({ status: "OVERDUE", lastMessage: OVERDUE_MESSAGE });
    expect(late?.lateFees).toBeUndefined();
    expect(await messages(id)).toEqual([OVERDUE_MESSAGE]);
    expect(await wallet(who.borrower)).toEqual(HELD);
    expect(await wallet(who.lender)).toBeUndefined();
  });

  it("refuses a broken pricePerDay or endDate as internal, writing nothing", async () => {
    const noPrice = await lateRental(people(), { pricePerDay: "5" });
    const noEndDate = await lateRental(people(), { endDate: "2001-02-30" });

    for (const id of [noPrice, noEndDate]) {
      await expect(charge(id, onLateDay(1))).rejects.toMatchObject({ code: "internal" });
      expect(await rentalData(id)).toMatchObject({ status: "ACTIVE" });
      expect(await messages(id)).toEqual([]);
    }
  });

  it("refuses a rental whose borrower is its lender as internal, writing nothing", async () => {
    const who = people();
    const id = await lateRental(who, { ownerId: who.borrower });

    await expect(charge(id, onLateDay(1))).rejects.toMatchObject({ code: "internal" });

    const stored = await rentalData(id);
    expect(stored).toMatchObject({ status: "ACTIVE" });
    expect(stored).not.toHaveProperty("lateFees");
    expect(await messages(id)).toEqual([]);
    expect(await wallet(who.borrower)).toEqual(HELD);
    // Only the deposit_held row: no late-fee row paid to themselves.
    expect(await rows(who.borrower)).toHaveLength(1);
  });

  it("takes no fee after a return scanned at the same time as the run", async () => {
    const who = people();
    const id = await lateRental(who);
    await db.doc(`rentals/${id}/handoverCodes/RETURN`).set({ code: "return-code" });

    await Promise.all([
      charge(id, onLateDay(1)),
      confirmReturn(db, who.lender, { rentalId: id, code: "return-code" }, onLateDay(1)),
    ]);

    // Whichever ran first, the item is back, and any fee was taken before the return.
    expect(await charge(id, onLateDay(2))).toBe(false);
    const returned = await rentalData(id);
    expect(returned).toMatchObject({ status: "RETURNED" });
    const taken = returned?.lateFees ?? 0;
    expect([0, 7]).toContain(taken);
    expect(await feeRows(who)).toHaveLength(taken / 7);
    expect(await wallet(who.borrower)).toEqual({ ...HELD, heldAsDeposits: 40 - taken });
  });
});

describe("chargeOverdueRentals", () => {
  it("fails only the rental whose held deposits are broken, writing nothing on it", async () => {
    const who = people();
    const fine = await lateRental(who);
    const poor = people();
    const broken = await lateRental(poor);
    await fund(poor.borrower, { ...HELD, heldAsDeposits: 5 });

    const { failed } = await chargeOverdueRentals(db, onLateDay(1));

    expect(failed).toBeGreaterThanOrEqual(1);
    expect(await rentalData(fine)).toMatchObject({ status: "OVERDUE", lateFees: 7 });
    expect(await rentalData(broken)).toMatchObject({ status: "ACTIVE" });
    expect(await messages(broken)).toEqual([]);
    expect(await wallet(poor.borrower)).toEqual({ ...HELD, heldAsDeposits: 5 });
    expect(await wallet(poor.lender)).toBeUndefined();
    expect(logger.error).toHaveBeenCalledWith(
      `Could not charge the late fees of rental ${broken}`,
      expect.objectContaining({ code: "internal" }),
    );
  });

  it("hands over the late rentals and those with a broken endDate only", async () => {
    const late = await lateRental(people());
    const broken = await lateRental(people(), { endDate: "soon" });
    const onTime = await lateRental(people(), { endDate: "2001-06-11" });
    const returned = await rental(people(), "RETURNED", { pricePerDay: 5, endDate: END_DATE });
    const handed: string[] = [];

    await chargeOverdueRentals(db, onLateDay(1), async (ref) => {
      handed.push(ref.id);
      return false;
    });

    expect(handed).toEqual(expect.arrayContaining([late, broken]));
    expect(handed).not.toContain(onTime);
    expect(handed).not.toContain(returned);
  });
});

describe("late fees then a clean return", () => {
  it("gives the borrower back only the deposit the fees left", async () => {
    const who = people();
    const id = await lateRental(who);
    await charge(id, onLateDay(2));
    await db.collection("rentals").doc(id).update({ status: "RETURNED" });

    await confirmReturnOk(db, who.lender, id);

    expect(await rentalData(id)).toMatchObject({
      status: "CLOSED",
      lastMessage: "Item is fine · 26 PP back to the borrower",
    });
    expect(await wallet(who.borrower)).toEqual({ ...HELD, available: 36, heldAsDeposits: 0 });
    expect(await wallet(who.lender)).toMatchObject({ available: 14 });
  });
});
