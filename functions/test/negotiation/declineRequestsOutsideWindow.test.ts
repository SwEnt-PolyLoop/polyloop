// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { declineRequestsOutsideWindow as trigger } from "../../src/negotiation/declineRequestsOutsideWindow";
import { declineRequestsOutsideWindow } from "../../src/negotiation/negotiation";
import { fund, heldRental, people, wallet } from "../fixtures/walletFixtures";

// negotiation.ts loads handover code, which loads firebase-functions, which loads an ES module that
// Jest cannot load.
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

const PRICE = 36;

/** A listing of [lender] available from 1 Dec 2026 to 14 Feb 2027; returns its id. */
async function listing(lender: string): Promise<string> {
  const id = randomUUID();
  await db.collection("listings").doc(id).set({
    ownerId: lender,
    availableFrom: "2026-12-01",
    availableTo: "2027-02-14",
    bookedRanges: [],
  });
  return id;
}

const status = async (id: string) => (await db.collection("rentals").doc(id).get()).get("status");

describe("declineRequestsOutsideWindow", () => {
  it("declines only the requests that leave the window, with their prices back", async () => {
    const who = people();
    const listingId = await listing(who.lender);
    const request = (state: string, startDate: string, endDate: string) =>
      heldRental(who, state, { listingId, startDate, endDate, totalPrice: PRICE });
    const inside = await request("REQUESTED", "2026-12-20", "2026-12-22");
    const lastDay = await request("REQUESTED", "2027-02-12", "2027-02-14");
    const after = await request("REQUESTED", "2027-02-14", "2027-02-16");
    const before = await request("REQUESTED", "2026-11-29", "2026-12-01");
    const accepted = await request("ACCEPTED", "2027-03-01", "2027-03-03");
    await fund(who.borrower, { available: 0, heldAsDeposits: 0, heldForRentals: 5 * PRICE });

    const result = await declineRequestsOutsideWindow(db, listingId);

    expect(result).toEqual({ done: 2, failed: 0 });
    expect(await status(after)).toBe("DECLINED");
    expect(await status(before)).toBe("DECLINED");
    for (const id of [inside, lastDay]) expect(await status(id)).toBe("REQUESTED");
    expect(await status(accepted)).toBe("ACCEPTED");
    expect(await wallet(who.borrower)).toEqual({
      available: 2 * PRICE,
      heldAsDeposits: 0,
      heldForRentals: 3 * PRICE,
    });
  });

  it("leaves the requests alone when the listing was deleted", async () => {
    const who = people();
    const listingId = await listing(who.lender);
    const id = await heldRental(who, "REQUESTED", {
      listingId,
      startDate: "2027-03-01",
      endDate: "2027-03-03",
      totalPrice: PRICE,
    });
    await db.collection("listings").doc(listingId).delete();

    expect(await declineRequestsOutsideWindow(db, listingId)).toEqual({ done: 0, failed: 0 });
    expect(await status(id)).toBe("REQUESTED");
  });

  it("listens to listing updates, is retried, and acts only when the window moves", async () => {
    const endpoint = trigger.__endpoint;
    const document = "listings/{listingId}";
    expect(endpoint.eventTrigger?.eventFilterPathPatterns).toEqual({ document });
    expect(endpoint.eventTrigger?.retry).toBe(true);

    const who = people();
    const listingId = await listing(who.lender);
    const id = await heldRental(who, "REQUESTED", {
      listingId,
      startDate: "2027-02-14",
      endDate: "2027-02-16",
      totalPrice: PRICE,
    });
    await fund(who.borrower, { available: 0, heldAsDeposits: 0, heldForRentals: PRICE });
    const window = { availableFrom: "2026-12-01", availableTo: "2027-02-14" };
    const updated = (before: object) =>
      trigger.run({
        params: { listingId },
        data: {
          before: { data: () => before },
          after: { data: () => ({ ...window, title: "Tent" }) },
        },
      } as unknown as Parameters<typeof trigger.run>[0]);

    // Only the title changed: the request outside the window is left for now.
    await updated(window);
    expect(await status(id)).toBe("REQUESTED");

    await updated({ ...window, availableTo: "2027-03-31" });
    const declined = (await db.collection("rentals").doc(id).get()).data();
    expect(declined?.status).toBe("DECLINED");
    expect(declined?.lastMessage).toBe("Dates no longer available · request declined");
    // The lender caused it, so it is not unread for them.
    expect(Object.keys(declined?.lastReadAt ?? {})).toEqual([who.lender]);
  });
});
