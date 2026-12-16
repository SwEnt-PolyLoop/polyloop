// Made with Claude.

import { getApps, initializeApp } from "firebase-admin/app";
import { DocumentReference, Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import * as deadline from "../../src/handover/returnCheckDeadline";
import {
  RETURN_CHECK_TIMEOUT_LABEL,
  closeUncheckedReturn,
  closeUncheckedReturns,
  isReturnCheckDueAt,
} from "../../src/handover/returnCheckDeadline";
import { confirmReturnOk } from "../../src/handover/handover";
import { openDispute } from "../../src/dispute/dispute";
import { closeUncheckedReturns as job } from "../../src/index";
import { hasSeenLastMessage } from "../fixtures/readTimes";
import { People, fund, people, rental, rows, wallet } from "../fixtures/walletFixtures";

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

// Long before the return scans of the other test files, which share the emulator and stamp
// `returnedAt` with the real time: a sweep at these times finds only this file's rentals, which
// are deleted after each test.
const RETURNED_AT = Timestamp.fromDate(new Date("1999-11-02T14:30:00Z"));
const ONE_SECOND_BEFORE = new Date("1999-11-04T14:29:59Z");
const DUE = new Date("1999-11-04T14:30:00Z");
const LATER = new Date("1999-11-10T09:00:00Z");
const RELEASED = `${RETURN_CHECK_TIMEOUT_LABEL} · 40 PP back to the borrower`;

const created: DocumentReference[] = [];

afterEach(async () => {
  await Promise.all(created.splice(0).map((ref) => ref.delete()));
  jest.clearAllMocks();
});

/**
 * A RETURNED rental between new people, scanned back at [RETURNED_AT] unless [fields] say
 * otherwise, whose 40 PP deposit is held in the borrower's wallet with its `deposit_held_<id>` row.
 */
async function returned(fields: object = {}): Promise<{ who: People; ref: DocumentReference }> {
  const who = people();
  const id = await rental(who, "RETURNED", { returnedAt: RETURNED_AT, ...fields });
  const ref = db.collection("rentals").doc(id);
  created.push(ref);
  await fund(who.borrower, { available: 10, heldAsDeposits: 40, heldForRentals: 0 });
  await fund(who.lender, { available: 5, heldAsDeposits: 0, heldForRentals: 0 });
  await db
    .doc(`wallets/${who.borrower}/transactions/deposit_held_${id}`)
    .set({ type: "DEPOSIT_HELD", amount: -40, itemTitle: "Camping tent" });
  return { who, ref };
}

async function messages(ref: DocumentReference): Promise<string[]> {
  return (await ref.collection("messages").get()).docs.map((doc) => doc.get("text"));
}

async function expectStillReturned({ who, ref }: { who: People; ref: DocumentReference }) {
  expect((await ref.get()).get("status")).toBe("RETURNED");
  expect(await messages(ref)).toEqual([]);
  expect(await wallet(who.borrower)).toEqual({
    available: 10,
    heldAsDeposits: 40,
    heldForRentals: 0,
  });
}

describe("isReturnCheckDueAt", () => {
  it("is due 48 hours after the return scan, not a second before", () => {
    expect(isReturnCheckDueAt(RETURNED_AT, ONE_SECOND_BEFORE)).toBe(false);
    expect(isReturnCheckDueAt(RETURNED_AT, DUE)).toBe(true);
    expect(isReturnCheckDueAt(RETURNED_AT, LATER)).toBe(true);
  });

  it("is never due without a known return time", () => {
    for (const returnedAt of [undefined, null, "1999-11-02", 941553000000]) {
      expect(isReturnCheckDueAt(returnedAt, LATER)).toBe(false);
    }
  });
});

describe("closeUncheckedReturns", () => {
  it("closes an unchecked return and gives the deposit back, seen by nobody", async () => {
    const { who, ref } = await returned();

    expect(await closeUncheckedReturns(db, DUE)).toEqual({ done: 1, failed: 0 });

    const data = (await ref.get()).data();
    expect(data).toMatchObject({ status: "CLOSED", lastMessage: RELEASED });
    expect(data?.closedAt).toBeInstanceOf(Timestamp);
    expect(await messages(ref)).toEqual([RELEASED]);
    expect(hasSeenLastMessage(data, who.lender)).toBe(false);
    expect(hasSeenLastMessage(data, who.borrower)).toBe(false);
    expect(await wallet(who.borrower)).toEqual({
      available: 50,
      heldAsDeposits: 0,
      heldForRentals: 0,
    });
    expect(await rows(who.borrower)).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: `deposit_released_${ref.id}`,
          type: "DEPOSIT_RELEASED",
          amount: 40,
        }),
      ]),
    );
    expect(await wallet(who.lender)).toEqual({ available: 5, heldAsDeposits: 0, heldForRentals: 0 });
  });

  it("gives back the deposit less the late fees", async () => {
    const { who, ref } = await returned({ deposit: 60, lateFees: 10 });
    await fund(who.borrower, { available: 10, heldAsDeposits: 50, heldForRentals: 0 });

    expect(await closeUncheckedReturns(db, DUE)).toEqual({ done: 1, failed: 0 });

    expect(await wallet(who.borrower)).toMatchObject({ available: 60, heldAsDeposits: 0 });
    expect(await messages(ref)).toEqual([`${RETURN_CHECK_TIMEOUT_LABEL} · 50 PP back to the borrower`]);
  });

  it("leaves the rental alone while the lender still has time", async () => {
    const rental = await returned();

    expect(await closeUncheckedReturns(db, ONE_SECOND_BEFORE)).toEqual({ done: 0, failed: 0 });

    await expectStillReturned(rental);
  });

  it("leaves alone a rental returned before its return time was stored", async () => {
    const rental = await returned({ returnedAt: null });

    expect(await closeUncheckedReturns(db, LATER)).toEqual({ done: 0, failed: 0 });

    await expectStillReturned(rental);
  });

  it("never touches a rental the lender already answered", async () => {
    const fine = await returned();
    await confirmReturnOk(db, fine.who.lender, fine.ref.id);
    const flagged = await returned();
    await openDispute(db, flagged.who.lender, flagged.ref.id, ONE_SECOND_BEFORE);
    created.push(db.doc(`disputes/${flagged.ref.id}`));

    expect(await closeUncheckedReturns(db, LATER)).toEqual({ done: 0, failed: 0 });

    expect(await messages(fine.ref)).toEqual(["Item is fine · 40 PP back to the borrower"]);
    expect((await flagged.ref.get()).get("status")).toBe("DISPUTED");
    expect(await wallet(flagged.who.borrower)).toMatchObject({ heldAsDeposits: 40 });
  });

  it("closes once when it runs again", async () => {
    const { who, ref } = await returned();

    expect(await closeUncheckedReturns(db, DUE)).toEqual({ done: 1, failed: 0 });
    expect(await closeUncheckedReturns(db, LATER)).toEqual({ done: 0, failed: 0 });
    expect(await closeUncheckedReturn(ref, LATER)).toBe(false);

    expect(await messages(ref)).toEqual([RELEASED]);
    expect(await wallet(who.borrower)).toMatchObject({ available: 50, heldAsDeposits: 0 });
  });

  it("writes nothing and counts a failure when the held deposit is not covered", async () => {
    const { who, ref } = await returned();
    await fund(who.borrower, { available: 10, heldAsDeposits: 5, heldForRentals: 0 });

    expect(await closeUncheckedReturns(db, DUE)).toEqual({ done: 0, failed: 1 });

    expect((await ref.get()).get("status")).toBe("RETURNED");
    expect(logger.error).toHaveBeenCalledWith(
      `Could not close the unchecked return ${ref.id}`,
      expect.anything(),
    );
  });

  it("hands each due rental to the given close", async () => {
    const { ref } = await returned();
    const close = jest.fn().mockResolvedValue(true);

    expect(await closeUncheckedReturns(db, DUE, close)).toEqual({ done: 1, failed: 0 });

    expect(close).toHaveBeenCalledWith(expect.objectContaining({ id: ref.id }), DUE);
  });
});

describe("Flag damage around the deadline", () => {
  async function disputeExists(ref: DocumentReference): Promise<boolean> {
    return (await db.doc(`disputes/${ref.id}`).get()).exists;
  }

  it("still opens the dispute a second before", async () => {
    const { who, ref } = await returned();
    created.push(db.doc(`disputes/${ref.id}`));

    await openDispute(db, who.lender, ref.id, ONE_SECOND_BEFORE);

    expect((await ref.get()).get("status")).toBe("DISPUTED");
    expect(await disputeExists(ref)).toBe(true);
  });

  it("closes the rental as the job would and refuses, when the job has not run yet", async () => {
    const { who, ref } = await returned();

    await expect(openDispute(db, who.lender, ref.id, DUE)).rejects.toMatchObject({
      code: "failed-precondition",
      details: { reason: "RENTAL_CHANGED" },
    });

    const data = (await ref.get()).data();
    expect(data).toMatchObject({ status: "CLOSED", lastMessage: RELEASED });
    expect(data?.closedAt).toBeInstanceOf(Timestamp);
    expect(hasSeenLastMessage(data, who.lender)).toBe(false);
    expect(await messages(ref)).toEqual([RELEASED]);
    expect(await disputeExists(ref)).toBe(false);
    expect(await wallet(who.borrower)).toMatchObject({ available: 50, heldAsDeposits: 0 });
    // The job finds nothing left to close.
    expect(await closeUncheckedReturns(db, LATER)).toEqual({ done: 0, failed: 0 });
  });

  it("only lets the lender close it that way", async () => {
    const rental = await returned();

    await expect(
      openDispute(db, rental.who.borrower, rental.ref.id, DUE),
    ).rejects.toMatchObject({ code: "permission-denied" });

    await expectStillReturned(rental);
  });

  it("succeeds without a change when the dispute was opened in time", async () => {
    const { who, ref } = await returned();
    created.push(db.doc(`disputes/${ref.id}`));
    await openDispute(db, who.lender, ref.id, ONE_SECOND_BEFORE);

    await openDispute(db, who.lender, ref.id, LATER);

    expect((await ref.get()).get("status")).toBe("DISPUTED");
    expect(await wallet(who.borrower)).toMatchObject({ heldAsDeposits: 40 });
  });

  it("still opens the dispute when the return time is unknown", async () => {
    const { who, ref } = await returned({ returnedAt: null });
    created.push(db.doc(`disputes/${ref.id}`));

    await openDispute(db, who.lender, ref.id, LATER);

    expect((await ref.get()).get("status")).toBe("DISPUTED");
  });
});

describe("closeUncheckedReturns job", () => {
  it("runs every hour, Zurich time, in the app's region", () => {
    expect(job.__endpoint.region).toEqual(["europe-west1"]);
    expect(job.__endpoint.scheduleTrigger).toMatchObject({
      schedule: "every 60 minutes",
      timeZone: "Europe/Zurich",
    });
  });

  async function runJob(counts: { done: number; failed: number }) {
    const sweep = jest.spyOn(deadline, "closeUncheckedReturns").mockResolvedValueOnce(counts);
    try {
      await job.run({} as never);
      expect(sweep).toHaveBeenCalledWith(db, expect.any(Date));
    } finally {
      sweep.mockRestore();
    }
  }

  it("runs the sweep at the current time and logs how many it closed", async () => {
    await runJob({ done: 2, failed: 0 });

    expect(logger.info).toHaveBeenCalledWith("Closed 2 unchecked returns.");
  });

  it("warns when some could not be closed", async () => {
    await runJob({ done: 1, failed: 2 });

    expect(logger.warn).toHaveBeenCalledWith("Closed 1 unchecked returns; 2 could not be closed.");
  });
});
