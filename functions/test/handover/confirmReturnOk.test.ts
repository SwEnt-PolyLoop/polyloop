// Made with Claude.

import { randomUUID } from "node:crypto";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { openDispute } from "../../src/dispute/dispute";
import { confirmReturnOk } from "../../src/handover/handover";
import { confirmReturnOk as confirmReturnOkCallable } from "../../src/index";
import { hasSeenLastMessage } from "../fixtures/readTimes";
import { expectServerTimeSince } from "../fixtures/serverTime";
import { People, asUser, fund, people, rental, rows, wallet } from "../fixtures/walletFixtures";

// Firebase loads this ES module to verify tokens, which Jest cannot load; `run` skips that step.
jest.mock("jose", () => ({}));

// The transaction on the emulator, then the callable as index.ts exports it to Firebase.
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

const NOW = new Date("2026-11-04T10:00:00Z");
const RELEASED = "Item is fine · 40 PP back to the borrower";
const CLOSED_ONLY = "Item is fine · rental closed";

/**
 * A rental with [status] between [who], whose 40 PP deposit (unless [fields] say otherwise) is held
 * in the borrower's wallet with its `deposit_held_<rentalId>` row; returns its id.
 */
async function heldRental(who: People, status: string, fields: object = {}): Promise<string> {
  const id = await rental(who, status, fields);
  await fund(who.borrower, { available: 10, heldAsDeposits: 40, heldForRentals: 0 });
  await db
    .collection("wallets")
    .doc(who.borrower)
    .collection("transactions")
    .doc(`deposit_held_${id}`)
    .set({ type: "DEPOSIT_HELD", amount: -40, itemTitle: "Camping tent", date: NOW });
  return id;
}

async function rentalData(id: string) {
  return (await db.collection("rentals").doc(id).get()).data();
}

async function messages(id: string): Promise<string[]> {
  const snap = await db.collection(`rentals/${id}/messages`).get();
  return snap.docs.map((doc) => doc.get("text"));
}

/** The borrower's history rows other than the hold written by [heldRental]. */
async function newRows(who: People, id: string) {
  return (await rows(who.borrower)).filter((row) => row.id !== `deposit_held_${id}`);
}

describe("confirmReturnOk", () => {
  it("releases the deposit, closes the rental and tells the chat, seen by the lender", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");
    await fund(who.lender, { available: 5, heldAsDeposits: 0, heldForRentals: 0 });
    const before = Date.now();

    await confirmReturnOk(db, who.lender, id);

    const closed = await rentalData(id);
    expect(closed).toMatchObject({ status: "CLOSED", lastMessage: RELEASED });
    expectServerTimeSince(closed?.closedAt, before);
    expect(await messages(id)).toEqual([RELEASED]);
    expect(hasSeenLastMessage(closed, who.lender)).toBe(true);
    expect(hasSeenLastMessage(closed, who.borrower)).toBe(false);
    expect(await wallet(who.borrower)).toEqual({
      available: 50,
      heldAsDeposits: 0,
      heldForRentals: 0,
    });
    expect(await newRows(who, id)).toMatchObject([
      {
        id: `deposit_released_${id}`,
        type: "DEPOSIT_RELEASED",
        amount: 40,
        itemTitle: "Camping tent",
      },
    ]);
    expect(await wallet(who.lender)).toEqual({ available: 5, heldAsDeposits: 0, heldForRentals: 0 });
    expect(await rows(who.lender)).toEqual([]);
  });

  it("gives back the deposit less the late fees", async () => {
    const who = people();
    // The late-fee job took its 10 PP from the held 60 PP deposit, leaving 50 held.
    const id = await heldRental(who, "RETURNED", { deposit: 60, lateFees: 10 });
    await fund(who.borrower, { available: 10, heldAsDeposits: 50, heldForRentals: 0 });

    await confirmReturnOk(db, who.lender, id);

    expect(await wallet(who.borrower)).toMatchObject({ available: 60, heldAsDeposits: 0 });
    expect(await newRows(who, id)).toMatchObject([{ amount: 50 }]);
    expect(await messages(id)).toEqual(["Item is fine · 50 PP back to the borrower"]);
  });

  it("succeeds without a change when the same answer is sent twice", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");
    await confirmReturnOk(db, who.lender, id);
    const firstClosedAt = (await rentalData(id))?.closedAt;
    // Long enough for a second server timestamp to differ from the first.
    await new Promise((resolve) => setTimeout(resolve, 20));

    await confirmReturnOk(db, who.lender, id);

    expect((await rentalData(id))?.closedAt.isEqual(firstClosedAt)).toBe(true);
    expect(await messages(id)).toHaveLength(1);
    expect(await newRows(who, id)).toHaveLength(1);
    expect(await wallet(who.borrower)).toMatchObject({ available: 50, heldAsDeposits: 0 });
  });

  it("refuses the borrower, a stranger and a missing rental, and writes nothing", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");

    for (const caller of [who.borrower, "confirm-return-ok-stranger"]) {
      await expect(confirmReturnOk(db, caller, id)).rejects.toMatchObject({
        code: "permission-denied",
      });
    }
    await expect(confirmReturnOk(db, who.lender, randomUUID())).rejects.toMatchObject({
      code: "not-found",
    });
    const refused = await rentalData(id);
    expect(refused?.status).toBe("RETURNED");
    expect(refused?.closedAt).toBeUndefined();
    expect(await messages(id)).toEqual([]);
    expect(await newRows(who, id)).toEqual([]);
  });

  it("refuses a rental that is no longer RETURNED with RENTAL_CHANGED", async () => {
    for (const status of ["ACTIVE", "DISPUTED", "CLOSED"]) {
      const who = people();
      const id = await heldRental(who, status);
      // A CLOSED rental with a dispute was closed by the dispute's agreement, not by this answer.
      if (status === "CLOSED") await db.collection("disputes").doc(id).set({ stage: "SETTLE" });

      await expect(confirmReturnOk(db, who.lender, id)).rejects.toMatchObject({
        code: "failed-precondition",
        details: { reason: "RENTAL_CHANGED" },
      });
      const refused = await rentalData(id);
      expect(refused?.status).toBe(status);
      // Seeded without closedAt, even the CLOSED one: the refused call wrote nothing.
      expect(refused?.closedAt).toBeUndefined();
      expect(await messages(id)).toEqual([]);
      expect(await newRows(who, id)).toEqual([]);
    }
  });

  it("refuses with internal when the held deposits are below the deposit, and writes nothing", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");
    await fund(who.borrower, { available: 10, heldAsDeposits: 30, heldForRentals: 0 });

    await expect(confirmReturnOk(db, who.lender, id)).rejects.toMatchObject({ code: "internal" });

    const refused = await rentalData(id);
    expect(refused?.status).toBe("RETURNED");
    expect(refused?.closedAt).toBeUndefined();
    expect(await messages(id)).toEqual([]);
    expect(await newRows(who, id)).toEqual([]);
    expect(await wallet(who.borrower)).toEqual({
      available: 10,
      heldAsDeposits: 30,
      heldForRentals: 0,
    });
  });

  it("closes a rental with a deposit of 0 without moving any PolyPoints", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED", { deposit: 0 });

    await confirmReturnOk(db, who.lender, id);

    expect((await rentalData(id))?.status).toBe("CLOSED");
    expect(await messages(id)).toEqual([CLOSED_ONLY]);
    expect(await wallet(who.borrower)).toMatchObject({ available: 10, heldAsDeposits: 40 });
    expect(await newRows(who, id)).toEqual([]);
  });

  it("releases the deposit once when two calls race", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");

    await Promise.all([confirmReturnOk(db, who.lender, id), confirmReturnOk(db, who.lender, id)]);

    expect(await messages(id)).toEqual([RELEASED]);
    expect(await newRows(who, id)).toHaveLength(1);
    expect(await wallet(who.borrower)).toMatchObject({ available: 50, heldAsDeposits: 0 });
  });

  it("lets only one of Item is fine and Flag damage through when they race", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");

    const [fine, damage] = await Promise.allSettled([
      confirmReturnOk(db, who.lender, id),
      openDispute(db, who.lender, id, NOW),
    ]);

    const loser = fine.status === "rejected" ? fine : damage;
    expect([fine.status, damage.status].sort()).toEqual(["fulfilled", "rejected"]);
    expect(loser).toMatchObject({ reason: { details: { reason: "RENTAL_CHANGED" } } });
    const dispute = await db.collection("disputes").doc(id).get();
    const after = await rentalData(id);
    if (fine.status === "fulfilled") {
      expect(after?.status).toBe("CLOSED");
      expect(after?.closedAt).toBeDefined();
      expect(dispute.exists).toBe(false);
      expect(await wallet(who.borrower)).toMatchObject({ available: 50, heldAsDeposits: 0 });
    } else {
      expect(after?.status).toBe("DISPUTED");
      expect(after?.closedAt).toBeUndefined();
      expect(dispute.exists).toBe(true);
      expect(await wallet(who.borrower)).toMatchObject({ available: 10, heldAsDeposits: 40 });
      expect(await newRows(who, id)).toEqual([]);
    }
    expect(await messages(id)).toHaveLength(1);
  });
});

describe("the confirmReturnOk callable", () => {
  it("is exposed to the app in the app's region", () => {
    expect(confirmReturnOkCallable.__endpoint.region).toEqual(["europe-west1"]);
    expect(confirmReturnOkCallable.__endpoint.callableTrigger).toBeDefined();
  });

  it("refuses an unverified caller, one not signed in, and a missing rental id", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");

    await expect(
      confirmReturnOkCallable.run({ data: { rentalId: id } } as never),
    ).rejects.toMatchObject({ code: "unauthenticated" });
    await expect(
      confirmReturnOkCallable.run(asUser(who.lender, { rentalId: id }, undefined, false)),
    ).rejects.toMatchObject({ code: "permission-denied" });
    await expect(confirmReturnOkCallable.run(asUser(who.lender, {}))).rejects.toMatchObject({
      code: "invalid-argument",
    });
    expect((await rentalData(id))?.status).toBe("RETURNED");
  });

  it("closes the rental for its lender and returns an empty object", async () => {
    const who = people();
    const id = await heldRental(who, "RETURNED");

    expect(await confirmReturnOkCallable.run(asUser(who.lender, { rentalId: id }))).toEqual({});

    expect((await rentalData(id))?.status).toBe("CLOSED");
  });
});
