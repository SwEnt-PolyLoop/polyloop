// Made with Claude.

import { Firestore, getFirestore } from "firebase-admin/firestore";
import { EARLY_RETURN_MESSAGE, acceptEarlyReturn } from "../../src/handover/earlyReturn";
import { acceptEarlyReturn as acceptEarlyReturnCallable } from "../../src/index";
import { RENTAL_CHANGED } from "../../src/shared/rentalRules";
import { hasSeenLastMessage } from "../fixtures/readTimes";
import { expectServerTimeSince } from "../fixtures/serverTime";
import { People, asUser, people, rental } from "../fixtures/walletFixtures";

// Firebase loads this ES module to verify tokens, which Jest cannot load; `run` skips that step.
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

// 10:00 in Zurich on 2 December, the day before the rental's last day.
const NOW = new Date("2026-12-02T09:00:00Z");
const LAST_DAY = "2026-12-03";

/** An ACTIVE rental between [who] ending on [LAST_DAY], overridden by [fields]. */
function out(who: People, fields: object = {}): Promise<string> {
  return rental(who, "ACTIVE", {
    startDate: "2026-12-01",
    endDate: LAST_DAY,
    ...fields,
  });
}

async function rentalData(id: string) {
  return (await db.collection("rentals").doc(id).get()).data();
}

async function messages(id: string): Promise<string[]> {
  const snap = await db.collection(`rentals/${id}/messages`).get();
  return snap.docs.map((doc) => doc.get("text"));
}

async function expectNotAccepted(id: string, status = "ACTIVE"): Promise<void> {
  const data = await rentalData(id);
  expect(data?.status).toBe(status);
  expect(data?.earlyReturnAcceptedAt).toBeUndefined();
  expect(await messages(id)).toEqual([]);
}

describe("acceptEarlyReturn", () => {
  it("stores the acceptance and tells the chat, seen by the lender", async () => {
    const who = people();
    const id = await out(who);
    const before = Date.now();

    await acceptEarlyReturn(db, who.lender, id, NOW);

    const data = await rentalData(id);
    expect(data).toMatchObject({
      status: "ACTIVE",
      lastMessage: EARLY_RETURN_MESSAGE,
    });
    expectServerTimeSince(data?.earlyReturnAcceptedAt, before);
    expect(await messages(id)).toEqual([EARLY_RETURN_MESSAGE]);
    expect(hasSeenLastMessage(data, who.lender)).toBe(true);
    expect(hasSeenLastMessage(data, who.borrower)).toBe(false);
  });

  it("succeeds and changes nothing when sent twice", async () => {
    const who = people();
    const id = await out(who);
    await acceptEarlyReturn(db, who.lender, id, NOW);
    const first = (await rentalData(id))?.earlyReturnAcceptedAt;

    await acceptEarlyReturn(db, who.lender, id, NOW);

    expect((await rentalData(id))?.earlyReturnAcceptedAt).toEqual(first);
    expect(await messages(id)).toHaveLength(1);
  });

  it("lets only the lender accept, not the borrower or a stranger", async () => {
    const who = people();
    const id = await out(who);

    for (const caller of [who.borrower, "stranger-uid"]) {
      await expect(acceptEarlyReturn(db, caller, id, NOW)).rejects.toMatchObject({
        code: "permission-denied",
      });
    }
    await expectNotAccepted(id);
  });

  it("refuses a rental that is not active with RENTAL_CHANGED", async () => {
    const who = people();
    for (const status of ["ACCEPTED", "OVERDUE", "RETURNED", "LOST", "CANCELLED"]) {
      const id = await out(who, { status });

      await expect(acceptEarlyReturn(db, who.lender, id, NOW)).rejects.toMatchObject({
        code: "failed-precondition",
        details: { reason: RENTAL_CHANGED },
      });
      await expectNotAccepted(id, status);
    }
  });

  it("refuses from the last day on, with no reason, as the return is open then", async () => {
    const who = people();
    const id = await out(who);

    // 00:30 in Zurich on the last day.
    const error = await acceptEarlyReturn(
      db,
      who.lender,
      id,
      new Date("2026-12-02T23:30:00Z"),
    ).catch((e) => e);

    expect(error).toMatchObject({ code: "failed-precondition" });
    expect(error.details).toBeUndefined();
    await expectNotAccepted(id);
  });

  it("refuses a rental that does not exist", async () => {
    await expect(acceptEarlyReturn(db, "lender-uid", "no-such-rental", NOW)).rejects.toMatchObject({
      code: "not-found",
    });
  });
});

describe("the acceptEarlyReturn callable", () => {
  it("is exposed to the app in the app's region", () => {
    expect(acceptEarlyReturnCallable.__endpoint.region).toEqual(["europe-west1"]);
    expect(acceptEarlyReturnCallable.__endpoint.callableTrigger).toBeDefined();
  });

  it("refuses an unverified caller, one not signed in, and a missing rental id", async () => {
    const who = people();
    const id = await out(who, { endDate: "2099-12-31" });

    await expect(
      acceptEarlyReturnCallable.run({ data: { rentalId: id } } as never),
    ).rejects.toMatchObject({ code: "unauthenticated" });
    await expect(
      acceptEarlyReturnCallable.run(asUser(who.lender, { rentalId: id }, undefined, false)),
    ).rejects.toMatchObject({ code: "permission-denied" });
    await expect(acceptEarlyReturnCallable.run(asUser(who.lender, {}))).rejects.toMatchObject({
      code: "invalid-argument",
    });
    await expectNotAccepted(id);
  });

  it("accepts the early return for its lender and returns an empty object", async () => {
    const who = people();
    const id = await out(who, { endDate: "2099-12-31" });

    expect(await acceptEarlyReturnCallable.run(asUser(who.lender, { rentalId: id }))).toEqual({});

    expect((await rentalData(id))?.earlyReturnAcceptedAt).toBeDefined();
  });
});
