// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { codeFingerprint } from "../../src/handover/handoverCode";
import { declineRequest, makeOffer, respondToOffer } from "../../src/negotiation/negotiation";
import { reserveRentalDeposit } from "../../src/wallet/reserveDeposit";
import { hasSeenLastMessage } from "../fixtures/readTimes";
import { fund, people, rows, wallet } from "../fixtures/walletFixtures";

// reserveDeposit.ts loads firebase-functions, which loads an ES module that Jest cannot load.
jest.mock("jose", () => ({}));

// The transactions are tested on the emulator; the pure rules are in rentalRules.test.ts.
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

const LENDER = "lender-uid";
const STRANGER = "stranger-uid";
const NOW = new Date("2026-11-04T10:00:00Z");
const ONE_WEEK_LATER = new Date("2026-11-11T10:00:00Z");
const ADDRESSES = {
  pickupAddress: "Route Cantonale 1, Ecublens",
  returnAddress: "Rue de Lausanne 10, Renens",
};

/** A fresh listing with [bookedRanges] (accepted rentals only), owned by LENDER. */
async function listing(bookedRanges: object[] = []): Promise<string> {
  const id = randomUUID();
  await db.collection("listings").doc(id).set({ ownerId: LENDER, bookedRanges });
  return id;
}

/** A wallet with [available] PP and nothing held. */
const funds = (available: number) => ({ available, heldAsDeposits: 0, heldForRentals: 0 });

/** The borrower of the rental [id]. */
async function borrowerOf(id: string): Promise<string> {
  return (await rental(id))?.borrowerId;
}

/**
 * A request on [listingId] for [start] to [end], as the app writes it, from a fresh borrower whose
 * wallet holds 1000 PP, enough for every deposit of these tests.
 */
async function request(
  listingId: string,
  start = "2026-12-01",
  end = "2026-12-03",
  status = "REQUESTED",
): Promise<string> {
  const id = randomUUID();
  const { borrower } = people();
  await fund(borrower, funds(1000));
  await db.collection("rentals").doc(id).set({
    listingId,
    listingTitle: "Camping tent",
    ownerId: LENDER,
    borrowerId: borrower,
    startDate: start,
    endDate: end,
    status,
    pickupAddress: "",
    returnAddress: "",
  });
  return id;
}

/** A request with the lender's offer of 180 PP already sent. */
async function offered(listingId: string, start?: string, end?: string): Promise<string> {
  const id = await request(listingId, start, end);
  await makeOffer(db, LENDER, { rentalId: id, deposit: 180, ...ADDRESSES }, NOW);
  return id;
}

/** A request with the lender's offer and the borrower's counteroffer of 120 PP. */
async function countered(listingId: string): Promise<string> {
  const id = await offered(listingId);
  await respondToOffer(
    db,
    await borrowerOf(id),
    { rentalId: id, action: "COUNTER", deposit: 120 },
    NOW,
  );
  return id;
}

async function rental(id: string) {
  return (await db.collection("rentals").doc(id).get()).data();
}

async function addresses(id: string) {
  return (await db.doc(`rentals/${id}/private/addresses`).get()).data();
}

/** The chat's messages, oldest first, all of which must be SYSTEM messages. */
async function systemMessages(id: string): Promise<string[]> {
  const snap = await db.collection(`rentals/${id}/messages`).orderBy("sentAt").get();
  expect(snap.docs.every((doc) => doc.get("type") === "SYSTEM")).toBe(true);
  return snap.docs.map((doc) => doc.get("text"));
}

describe("makeOffer", () => {
  it("stores the offer on the rental and the addresses out of the borrower's reach", async () => {
    const id = await request(await listing());

    await makeOffer(db, LENDER, { rentalId: id, deposit: 180, ...ADDRESSES }, NOW);

    const data = await rental(id);
    expect(data).toMatchObject({
      status: "REQUESTED",
      pickupAddress: "",
      returnAddress: "",
      lastMessage: "Offer sent · 180 PP deposit",
    });
    expect(data?.offer).toMatchObject({ amount: 180, authorId: LENDER, isCounter: false });
    expect(data?.offer.expiresAt.toDate()).toEqual(ONE_WEEK_LATER);
    expect(await addresses(id)).toEqual({
      pickup: ADDRESSES.pickupAddress,
      dropOff: ADDRESSES.returnAddress,
    });
    expect(await systemMessages(id)).toEqual(["Offer sent · 180 PP deposit"]);
  });

  it("expires on the rental's first day when that comes before one week", async () => {
    const id = await request(await listing(), "2026-11-08", "2026-11-09");

    await makeOffer(db, LENDER, { rentalId: id, deposit: 180, ...ADDRESSES }, NOW);

    expect((await rental(id))?.offer.expiresAt.toDate()).toEqual(new Date("2026-11-07T23:00:00Z"));
  });

  it("refuses a rental whose first day has come, and writes nothing", async () => {
    const id = await request(await listing(), "2026-11-04", "2026-11-05");

    await expect(
      makeOffer(db, LENDER, { rentalId: id, deposit: 180, ...ADDRESSES }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    expect((await rental(id))?.offer).toBeUndefined();
    expect(await addresses(id)).toBeUndefined();
  });

  it("refuses dates already booked, buffer day included, and writes nothing", async () => {
    const id = await request(await listing([{ start: "2026-12-04", end: "2026-12-05" }]));

    await expect(
      makeOffer(db, LENDER, { rentalId: id, deposit: 180, ...ADDRESSES }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    expect((await rental(id))?.offer).toBeUndefined();
    expect(await addresses(id)).toBeUndefined();
    expect(await systemMessages(id)).toEqual([]);
  });

  it("accepts dates with one free day before the next booking", async () => {
    const id = await request(await listing([{ start: "2026-12-05", end: "2026-12-06" }]));

    await makeOffer(db, LENDER, { rentalId: id, deposit: 180, ...ADDRESSES }, NOW);

    expect((await rental(id))?.offer.amount).toBe(180);
  });

  it("refuses a request whose listing is gone, and writes nothing", async () => {
    const id = await request(randomUUID());

    await expect(
      makeOffer(db, LENDER, { rentalId: id, deposit: 180, ...ADDRESSES }, NOW),
    ).rejects.toMatchObject({ code: "not-found" });
    expect((await rental(id))?.offer).toBeUndefined();
  });

  it("refuses the borrower", async () => {
    const id = await request(await listing());

    await expect(
      makeOffer(db, await borrowerOf(id), { rentalId: id, deposit: 180, ...ADDRESSES }, NOW),
    ).rejects.toMatchObject({ code: "permission-denied" });
    expect((await rental(id))?.offer).toBeUndefined();
  });

  it("refuses a second offer, keeping the first", async () => {
    const id = await offered(await listing());

    await expect(
      makeOffer(db, LENDER, { rentalId: id, deposit: 50, ...ADDRESSES }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    expect((await rental(id))?.offer.amount).toBe(180);
  });

  it("refuses a rental that is not requested, or a missing one", async () => {
    const declined = await request(await listing(), "2026-12-01", "2026-12-02", "DECLINED");

    await expect(
      makeOffer(db, LENDER, { rentalId: declined, deposit: 180, ...ADDRESSES }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    await expect(
      makeOffer(db, LENDER, { rentalId: randomUUID(), deposit: 180, ...ADDRESSES }, NOW),
    ).rejects.toMatchObject({ code: "not-found" });
  });
});

describe("respondToOffer: accepting", () => {
  it("makes the rental accepted, with the deposit and addresses, and books the dates", async () => {
    const listingId = await listing();
    const id = await offered(listingId);

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW);

    const data = await rental(id);
    expect(data).toMatchObject({
      status: "ACCEPTED",
      deposit: 180,
      ...ADDRESSES,
      lastMessage: "Accepted · 180 PP deposit",
    });
    expect(data?.offer).toBeUndefined();
    expect(await addresses(id)).toBeUndefined();
    const listingData = (await db.collection("listings").doc(listingId).get()).data();
    expect(listingData?.bookedRanges).toEqual([{ start: "2026-12-01", end: "2026-12-03" }]);
  });

  it("keeps the booked ranges sorted by last day when an earlier one is accepted", async () => {
    const later = { start: "2027-01-10", end: "2027-01-12" };
    const listingId = await listing([later]);
    const id = await offered(listingId);

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW);

    const listingData = (await db.collection("listings").doc(listingId).get()).data();
    expect(listingData?.bookedRanges).toEqual([{ start: "2026-12-01", end: "2026-12-03" }, later]);
  });

  it("keeps a late rental's extended range last when accepting another booking", async () => {
    // Extended past the next booking, it is stored after it.
    const next = { start: "2027-01-01", end: "2027-01-03" };
    const extended = { start: "2026-12-20", end: "2027-01-05" };
    const listingId = await listing([next, extended]);
    const id = await offered(listingId);

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW);

    const listingData = (await db.collection("listings").doc(listingId).get()).data();
    expect(listingData?.bookedRanges).toEqual([
      { start: "2026-12-01", end: "2026-12-03" },
      next,
      extended,
    ]);
  });

  it("refuses to accept days a late rental's extended range now covers", async () => {
    const listingId = await listing();
    const id = await offered(listingId);
    await db.doc(`listings/${listingId}`).update({
      bookedRanges: [{ start: "2026-11-20", end: "2026-12-01" }],
    });

    await expect(
      respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });

    expect(await rental(id)).toMatchObject({ status: "REQUESTED" });
  });

  it("holds the deposit in the borrower's wallet, with one history row", async () => {
    const id = await offered(await listing());
    const borrower = await borrowerOf(id);

    await respondToOffer(db, borrower, { rentalId: id, action: "ACCEPT" }, NOW);

    expect(await wallet(borrower)).toEqual({
      available: 820,
      heldAsDeposits: 180,
      heldForRentals: 0,
    });
    const history = await rows(borrower);
    expect(history).toHaveLength(1);
    expect(history[0]).toMatchObject({
      id: `deposit_held_${id}`,
      type: "DEPOSIT_HELD",
      amount: -180,
      itemTitle: "Camping tent",
    });
    expect((history[0] as { date?: unknown }).date).toBeDefined();
  });

  it("accepts when the balance exactly covers the deposit", async () => {
    const id = await offered(await listing());
    const borrower = await borrowerOf(id);
    await fund(borrower, funds(180));

    await respondToOffer(db, borrower, { rentalId: id, action: "ACCEPT" }, NOW);

    expect((await rental(id))?.status).toBe("ACCEPTED");
    expect(await wallet(borrower)).toEqual({
      available: 0,
      heldAsDeposits: 180,
      heldForRentals: 0,
    });
  });

  it("refuses when the balance is too low, and changes nothing", async () => {
    const listingId = await listing();
    const id = await offered(listingId, "2026-12-10", "2026-12-12");
    const overlapping = await request(listingId, "2026-12-11", "2026-12-13");
    const borrower = await borrowerOf(id);
    await fund(borrower, funds(179));

    await expect(
      respondToOffer(db, borrower, { rentalId: id, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({
      code: "failed-precondition",
      message: "Insufficient funds to hold the deposit.",
    });

    const data = await rental(id);
    expect(data).toMatchObject({ status: "REQUESTED", pickupAddress: "" });
    expect(data?.deposit).toBeUndefined();
    expect(data?.offer).toMatchObject({ amount: 180 });
    expect(await addresses(id)).toBeDefined();
    expect((await rental(overlapping))?.status).toBe("REQUESTED");
    const listingData = (await db.collection("listings").doc(listingId).get()).data();
    expect(listingData?.bookedRanges).toEqual([]);
    expect(await wallet(borrower)).toEqual(funds(179));
    expect(await rows(borrower)).toEqual([]);
    expect(await systemMessages(id)).toEqual(["Offer sent · 180 PP deposit"]);
  });

  it("refuses a stored offer with an invalid amount, and writes nothing", async () => {
    const listingId = await listing();
    const id = await offered(listingId);
    const borrower = await borrowerOf(id);
    await db.collection("rentals").doc(id).update({ "offer.amount": 0 });

    await expect(
      respondToOffer(db, borrower, { rentalId: id, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "internal" });

    const data = await rental(id);
    expect(data?.status).toBe("REQUESTED");
    expect(data?.offer).toBeDefined();
    expect(await addresses(id)).toBeDefined();
    const listingData = (await db.collection("listings").doc(listingId).get()).data();
    expect(listingData?.bookedRanges).toEqual([]);
    expect(await wallet(borrower)).toEqual(funds(1000));
    expect(await rows(borrower)).toEqual([]);
  });

  it("lets the lender accept a counteroffer, charging the borrower its amount", async () => {
    const id = await countered(await listing());
    const borrower = await borrowerOf(id);

    await respondToOffer(db, LENDER, { rentalId: id, action: "ACCEPT" }, NOW);

    expect(await rental(id)).toMatchObject({ status: "ACCEPTED", deposit: 120 });
    expect(await systemMessages(id)).toEqual([
      "Offer sent · 180 PP deposit",
      "Counteroffer · 120 PP",
      "Accepted · 120 PP deposit",
    ]);
    expect(await wallet(borrower)).toEqual({
      available: 880,
      heldAsDeposits: 120,
      heldForRentals: 0,
    });
    expect(await rows(borrower)).toMatchObject([{ id: `deposit_held_${id}`, amount: -120 }]);
    expect(await wallet(LENDER)).toBeUndefined();
  });

  it("accepts only one of two offers a borrower cannot afford together", async () => {
    const first = await offered(await listing());
    const second = await offered(await listing());
    const borrower = await borrowerOf(first);
    await db.collection("rentals").doc(second).update({ borrowerId: borrower });
    await fund(borrower, funds(200));

    const results = await Promise.allSettled([
      respondToOffer(db, borrower, { rentalId: first, action: "ACCEPT" }, NOW),
      respondToOffer(db, borrower, { rentalId: second, action: "ACCEPT" }, NOW),
    ]);

    expect(results.map((result) => result.status).sort()).toEqual(["fulfilled", "rejected"]);
    const statuses = [(await rental(first))?.status, (await rental(second))?.status].sort();
    expect(statuses).toEqual(["ACCEPTED", "REQUESTED"]);
    expect(await wallet(borrower)).toEqual({
      available: 20,
      heldAsDeposits: 180,
      heldForRentals: 0,
    });
    expect(await rows(borrower)).toHaveLength(1);
  });

  it("leaves a later reserveDeposit call a success that charges nothing more", async () => {
    const id = await offered(await listing());
    const borrower = await borrowerOf(id);
    await respondToOffer(db, borrower, { rentalId: id, action: "ACCEPT" }, NOW);

    await reserveRentalDeposit(db, LENDER, id);

    expect(await wallet(borrower)).toEqual({
      available: 820,
      heldAsDeposits: 180,
      heldForRentals: 0,
    });
    expect(await rows(borrower)).toHaveLength(1);
  });

  it("declines overlapping requests, buffer day included, with or without an offer", async () => {
    const listingId = await listing();
    const accepted = await offered(listingId, "2026-12-10", "2026-12-12");
    const touching = await request(listingId, "2026-12-13", "2026-12-14");
    const beforeBuffer = await offered(listingId, "2026-12-08", "2026-12-09");
    const free = await request(listingId, "2026-12-14", "2026-12-15");

    await respondToOffer(
      db,
      await borrowerOf(accepted),
      { rentalId: accepted, action: "ACCEPT" },
      NOW,
    );

    expect((await rental(touching))?.status).toBe("DECLINED");
    expect(await rental(beforeBuffer)).toMatchObject({
      status: "DECLINED",
      lastMessage: "Dates booked · request declined",
    });
    expect((await rental(beforeBuffer))?.offer).toBeUndefined();
    expect(await addresses(beforeBuffer)).toBeUndefined();
    expect((await rental(free))?.status).toBe("REQUESTED");
  });

  it("leaves requests on other listings alone", async () => {
    const id = await offered(await listing());
    const elsewhere = await request(await listing());

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW);

    expect((await rental(elsewhere))?.status).toBe("REQUESTED");
  });

  it.each([
    ["booked", { bookedRanges: [{ start: "2026-12-04", end: "2026-12-05" }] }],
    ["left out of the window", { availableFrom: "2026-11-01", availableTo: "2026-12-02" }],
  ])("refuses dates %s since the offer, and writes nothing", async (_, change) => {
    const listingId = await listing();
    const id = await offered(listingId);
    await db.collection("listings").doc(listingId).update(change);

    await expect(
      respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    expect((await rental(id))?.status).toBe("REQUESTED");
  });

  it("refuses an offer at its expiry, even if expireOffers has not run yet", async () => {
    const id = await offered(await listing());

    await expect(
      respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, ONE_WEEK_LATER),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    expect((await rental(id))?.status).toBe("REQUESTED");
  });

  it("refuses an offer that expired on the rental's first day", async () => {
    const id = await offered(await listing(), "2026-11-08", "2026-11-09");

    await expect(
      respondToOffer(
        db,
        await borrowerOf(id),
        { rentalId: id, action: "ACCEPT" },
        new Date("2026-11-07T23:00:00Z"),
      ),
    ).rejects.toMatchObject({ code: "failed-precondition" });
  });
});

describe("respondToOffer: the handover codes", () => {
  async function pickupCode(id: string) {
    return (await db.doc(`rentals/${id}/handoverCodes/PICKUP`).get()).data();
  }

  /** Expects [id] to have no handover code, nor any fingerprint. */
  async function expectNoCodes(id: string): Promise<void> {
    for (const phase of ["PICKUP", "RETURN"]) {
      expect((await db.doc(`rentals/${id}/handoverCodes/${phase}`).get()).exists).toBe(false);
    }
    const data = await rental(id);
    expect(data?.pickupCodeHash).toBeUndefined();
    expect(data?.returnCodeHash).toBeUndefined();
  }

  it("makes the pickup code on acceptance, with its fingerprint on the rental", async () => {
    const id = await offered(await listing());

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW);

    const code = (await pickupCode(id))?.code;
    expect(code).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect((await rental(id))?.pickupCodeHash).toBe(codeFingerprint(code));
  });

  it("makes it too when the lender accepts a counteroffer", async () => {
    const id = await countered(await listing());

    await respondToOffer(db, LENDER, { rentalId: id, action: "ACCEPT" }, NOW);

    const code = (await pickupCode(id))?.code;
    expect((await rental(id))?.pickupCodeHash).toBe(codeFingerprint(code));
  });

  it("makes the return code too, different from the pickup one", async () => {
    const id = await offered(await listing());

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW);

    const code = (await db.doc(`rentals/${id}/handoverCodes/RETURN`).get()).get("code");
    expect(code).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(code).not.toBe((await pickupCode(id))?.code);
    expect((await rental(id))?.returnCodeHash).toBe(codeFingerprint(code));
  });

  it("gives each rental its own code", async () => {
    const first = await offered(await listing());
    const second = await offered(await listing());

    await respondToOffer(db, await borrowerOf(first), { rentalId: first, action: "ACCEPT" }, NOW);
    await respondToOffer(db, await borrowerOf(second), { rentalId: second, action: "ACCEPT" }, NOW);

    expect((await pickupCode(first))?.code).not.toBe((await pickupCode(second))?.code);
  });

  it("makes no code when the acceptance fails", async () => {
    const id = await offered(await listing());
    const borrower = await borrowerOf(id);
    await fund(borrower, funds(10)); // below the 180 PP deposit

    await expect(
      respondToOffer(db, borrower, { rentalId: id, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });

    await expectNoCodes(id);
  });

  it("makes no code when the offer is declined or countered", async () => {
    const declined = await offered(await listing());
    const counteredId = await offered(await listing());

    await respondToOffer(
      db,
      await borrowerOf(declined),
      { rentalId: declined, action: "DECLINE" },
      NOW,
    );
    await respondToOffer(
      db,
      await borrowerOf(counteredId),
      { rentalId: counteredId, action: "COUNTER", deposit: 120 },
      NOW,
    );

    await expectNoCodes(declined);
    await expectNoCodes(counteredId);
  });
});

describe("respondToOffer: declining", () => {
  it("makes the rental declined and removes the offer and the addresses", async () => {
    const id = await offered(await listing());

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "DECLINE" }, NOW);

    const data = await rental(id);
    expect(data).toMatchObject({
      status: "DECLINED",
      pickupAddress: "",
      lastMessage: "Offer declined",
    });
    expect(data?.offer).toBeUndefined();
    expect(await addresses(id)).toBeUndefined();
  });

  it("lets the lender decline a counteroffer", async () => {
    const id = await countered(await listing());

    await respondToOffer(db, LENDER, { rentalId: id, action: "DECLINE" }, NOW);

    expect((await rental(id))?.status).toBe("DECLINED");
  });
});

describe("respondToOffer: countering", () => {
  it("replaces the offer with the borrower's, restarting the week", async () => {
    const id = await offered(await listing());
    const later = new Date("2026-11-06T10:00:00Z");

    await respondToOffer(
      db,
      await borrowerOf(id),
      { rentalId: id, action: "COUNTER", deposit: 120 },
      later,
    );

    const data = await rental(id);
    expect(data).toMatchObject({ status: "REQUESTED", lastMessage: "Counteroffer · 120 PP" });
    expect(data?.offer).toMatchObject({
      amount: 120,
      previousAmount: 180,
      authorId: await borrowerOf(id),
      isCounter: true,
    });
    expect(data?.offer.expiresAt.toDate()).toEqual(new Date("2026-11-13T10:00:00Z"));
    expect(await addresses(id)).toBeDefined();
  });

  it("refuses a counteroffer the balance cannot cover, and changes nothing", async () => {
    const id = await offered(await listing());
    const borrower = await borrowerOf(id);
    await fund(borrower, funds(119));

    await expect(
      respondToOffer(db, borrower, { rentalId: id, action: "COUNTER", deposit: 120 }, NOW),
    ).rejects.toMatchObject({
      code: "failed-precondition",
      message: "Insufficient funds to hold the deposit.",
    });

    const data = await rental(id);
    expect(data).toMatchObject({
      status: "REQUESTED",
      lastMessage: "Offer sent · 180 PP deposit",
    });
    expect(data?.offer).toMatchObject({ amount: 180, authorId: LENDER, isCounter: false });
    expect(data?.offer.previousAmount).toBeUndefined();
    expect(await systemMessages(id)).toEqual(["Offer sent · 180 PP deposit"]);
    expect(await wallet(borrower)).toEqual(funds(119));
    expect(await rows(borrower)).toEqual([]);
  });

  it("accepts a counteroffer the balance exactly covers", async () => {
    const id = await offered(await listing());
    const borrower = await borrowerOf(id);
    await fund(borrower, funds(120));

    await respondToOffer(db, borrower, { rentalId: id, action: "COUNTER", deposit: 120 }, NOW);

    expect((await rental(id))?.offer).toMatchObject({ amount: 120, isCounter: true });
    expect(await wallet(borrower)).toEqual(funds(120));
  });

  it("refuses a further round", async () => {
    const id = await countered(await listing());

    await expect(
      respondToOffer(db, LENDER, { rentalId: id, action: "COUNTER", deposit: 150 }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    expect((await rental(id))?.offer.amount).toBe(120);
  });
});

describe("respondToOffer: who and when", () => {
  it("refuses the offer's author, on the first offer and on a counteroffer", async () => {
    const first = await offered(await listing());
    const counter = await countered(await listing());

    await expect(
      respondToOffer(db, LENDER, { rentalId: first, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "permission-denied" });
    await expect(
      respondToOffer(db, await borrowerOf(counter), { rentalId: counter, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "permission-denied" });
  });

  it("refuses someone who takes no part in the rental", async () => {
    const id = await offered(await listing());

    await expect(
      respondToOffer(db, STRANGER, { rentalId: id, action: "DECLINE" }, NOW),
    ).rejects.toMatchObject({ code: "permission-denied" });
  });

  it("refuses a request without an offer, an answered offer, and a missing rental", async () => {
    const noOffer = await request(await listing());
    const answered = await offered(await listing());
    await respondToOffer(
      db,
      await borrowerOf(answered),
      { rentalId: answered, action: "DECLINE" },
      NOW,
    );

    await expect(
      respondToOffer(db, await borrowerOf(noOffer), { rentalId: noOffer, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    await expect(
      respondToOffer(db, await borrowerOf(answered), { rentalId: answered, action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "failed-precondition" });
    await expect(
      respondToOffer(db, people().borrower, { rentalId: randomUUID(), action: "ACCEPT" }, NOW),
    ).rejects.toMatchObject({ code: "not-found" });
  });
});

describe("who has seen each system message", () => {
  /** Whether the lender and the borrower of [id] have seen its last message, in that order. */
  async function seenBy(id: string): Promise<[boolean, boolean]> {
    const data = await rental(id);
    return [hasSeenLastMessage(data, LENDER), hasSeenLastMessage(data, data?.borrowerId)];
  }

  it("the lender who sends an offer or declines a request, not the borrower", async () => {
    const offer = await offered(await listing());
    const declined = await request(await listing());
    await declineRequest(db, LENDER, declined);

    for (const id of [offer, declined]) {
      expect(await seenBy(id)).toEqual([true, false]);
    }
  });

  it("the borrower who accepts, declines or counters, not the lender", async () => {
    const accepted = await offered(await listing());
    const declined = await offered(await listing());
    const countered = await offered(await listing());

    for (const [id, answer] of [
      [accepted, { action: "ACCEPT" }],
      [declined, { action: "DECLINE" }],
      [countered, { action: "COUNTER", deposit: 1 }],
    ] as const) {
      await respondToOffer(db, await borrowerOf(id), { rentalId: id, ...answer }, NOW);
      expect(await seenBy(id)).toEqual([false, true]);
    }
  });

  it("the lender who declines overlapping requests by accepting a counteroffer", async () => {
    const listingId = await listing();
    const id = await countered(listingId);
    const overlapping = await request(listingId);

    await respondToOffer(db, LENDER, { rentalId: id, action: "ACCEPT" }, NOW);

    expect(await rental(overlapping)).toMatchObject({ status: "DECLINED" });
    expect(await seenBy(overlapping)).toEqual([true, false]);
  });

  it("nobody, on requests declined because a borrower accepted another offer", async () => {
    const listingId = await listing();
    const id = await offered(listingId);
    const overlapping = await offered(listingId);

    await respondToOffer(db, await borrowerOf(id), { rentalId: id, action: "ACCEPT" }, NOW);

    expect(await rental(overlapping)).toMatchObject({ status: "DECLINED" });
    expect(await seenBy(overlapping)).toEqual([false, false]);
  });
});

describe("declineRequest", () => {
  it("declines a request without an offer", async () => {
    const id = await request(await listing());

    await declineRequest(db, LENDER, id);

    expect(await rental(id)).toMatchObject({
      status: "DECLINED",
      lastMessage: "Request declined",
    });
    expect(await systemMessages(id)).toEqual(["Request declined"]);
  });

  it("refuses the borrower", async () => {
    const id = await request(await listing());

    await expect(declineRequest(db, await borrowerOf(id), id)).rejects.toMatchObject({
      code: "permission-denied",
    });
    expect((await rental(id))?.status).toBe("REQUESTED");
  });

  it("refuses a request with an offer waiting", async () => {
    const id = await offered(await listing());

    await expect(declineRequest(db, LENDER, id)).rejects.toMatchObject({
      code: "failed-precondition",
    });
    expect((await rental(id))?.status).toBe("REQUESTED");
  });

  it("refuses a rental that is not requested", async () => {
    const id = await request(await listing(), "2026-12-01", "2026-12-02", "ACCEPTED");

    await expect(declineRequest(db, LENDER, id)).rejects.toMatchObject({
      code: "failed-precondition",
    });
  });
});
