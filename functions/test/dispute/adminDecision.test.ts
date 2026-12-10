// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import { applyAdminDecision } from "../../src/dispute/adminDecision";
import { applyAdminDecision as applyAdminDecisionCallable } from "../../src/index";
import { hasSeenLastMessage } from "../fixtures/readTimes";
import { expectServerTimeSince } from "../fixtures/serverTime";
import { People, asUser, fund, people, rows, wallet } from "../fixtures/walletFixtures";

// Firebase loads this ES module to verify tokens, which Jest cannot load; `run` skips that step.
jest.mock("jose", () => ({}));

// The transaction is tested on the emulator, and the callable for what it checks before it: the
// caller and the input.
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

const NOW = new Date("2026-12-10T10:00:00Z");
const DEPOSIT = 33;

/** An admin of their own, so tests do not share people. */
const anAdmin = () => `admin-${randomUUID()}`;

/** A request of [uid] with the `admin` claim set to [admin], as the callable receives it. */
function asAdmin(uid: string, data: object, admin: unknown = true) {
  const request = asUser(uid, data) as { auth: { token: Record<string, unknown> } };
  request.auth.token.admin = admin;
  return request as never;
}

/**
 * A disputed rental of its own people, its dispute in `ADMIN_REVIEW` (the borrower rejected the
 * LLM proposal), and [DEPOSIT] PP held in the borrower's wallet with its hold row.
 *
 * @param dispute overrides of the dispute's fields.
 * @param rentalFields overrides of the rental's fields.
 * @param held whether the deposit was held, with its hold row.
 * @returns the rental id and its people.
 */
async function inAdminReview(dispute: object = {}, rentalFields: object = {}, held = true) {
  const who = people();
  const id = randomUUID();
  await db.collection("rentals").doc(id).set({
    ownerId: who.lender,
    borrowerId: who.borrower,
    participants: [who.lender, who.borrower],
    status: "DISPUTED",
    listingTitle: "Camping tent",
    deposit: DEPOSIT,
    ...rentalFields,
  });
  await db
    .collection("disputes")
    .doc(id)
    .set({
      stage: "ADMIN_REVIEW",
      proposals: [],
      escalatesAt: Timestamp.fromDate(new Date("2026-11-30T10:00:00Z")),
      escalatedBy: who.borrower,
      agreedAt: null,
      llmProposal: { status: "FAILED", attempt: 3 },
      ...dispute,
    });
  await fund(who.borrower, { available: 10, heldAsDeposits: held ? DEPOSIT : 0 });
  await fund(who.lender, { available: 5, heldAsDeposits: 0 });
  if (held) {
    await db
      .collection(`wallets/${who.borrower}/transactions`)
      .doc(`deposit_held_${id}`)
      .set({ type: "DEPOSIT_HELD", amount: -DEPOSIT, itemTitle: "Camping tent" });
  }
  return { id, who };
}

async function rental(id: string) {
  return (await db.collection("rentals").doc(id).get()).data();
}

async function dispute(id: string) {
  return (await db.collection("disputes").doc(id).get()).data();
}

/** The texts of the rental's chat, oldest first, all of which must be SYSTEM messages. */
async function systemMessages(id: string): Promise<string[]> {
  const snap = await db.collection(`rentals/${id}/messages`).orderBy("sentAt").get();
  expect(snap.docs.every((doc) => doc.get("type") === "SYSTEM")).toBe(true);
  return snap.docs.map((doc) => doc.get("text"));
}

/** Both wallets' available and held deposits, to compare as a whole. */
async function balances(who: People) {
  const [borrower, lender] = [await wallet(who.borrower), await wallet(who.lender)];
  return {
    borrower: [borrower?.available, borrower?.heldAsDeposits],
    lender: [lender?.available, lender?.heldAsDeposits],
  };
}

/** Expects the dispute of [id] still waiting for an admin, with nothing written. */
async function expectUndecided(id: string, who: People) {
  const waiting = await dispute(id);
  expect(waiting).toMatchObject({ stage: "ADMIN_REVIEW", agreedAt: null });
  expect(waiting?.adminDecision).toBeUndefined();
  expect((await rental(id))?.status).toBe("DISPUTED");
  expect((await rental(id))?.closedAt).toBeUndefined();
  expect(await balances(who)).toEqual({ borrower: [10, DEPOSIT], lender: [5, 0] });
  expect(await systemMessages(id)).toEqual([]);
}

describe("applyAdminDecision", () => {
  it("settles on the admin's split: decision stored, rental closed, deposit split, shares in the chat", async () => {
    const { id, who } = await inAdminReview();
    const admin = anAdmin();
    const before = Date.now();

    await applyAdminDecision(db, admin, { rentalId: id, lenderPercent: 50 }, NOW);

    const decided = await dispute(id);
    expect(decided?.agreedAt.toDate()).toEqual(NOW);
    expect(decided?.stage).toBe("ADMIN_REVIEW");
    expect(decided?.adminDecision).toEqual({
      adminId: admin,
      lenderPercent: 50,
      decidedAt: Timestamp.fromDate(NOW),
    });
    expectServerTimeSince((await rental(id))?.closedAt, before);
    const message = "Dispute settled · 17 PP to the lender, 16 PP back to the borrower";
    expect(await rental(id)).toMatchObject({ status: "CLOSED", lastMessage: message });
    expect(await systemMessages(id)).toEqual([message]);
    // 50% of 33 PP: 16 PP back to the borrower (rounded down), 17 PP to the lender.
    expect(await balances(who)).toEqual({ borrower: [26, 0], lender: [22, 0] });
    expect((await rows(who.lender)).map((row) => row.id)).toEqual([`deposit_split_${id}`]);
  });

  it("marks the chat message as seen by neither party, as the admin is not in the chat", async () => {
    const { id, who } = await inAdminReview();

    await applyAdminDecision(db, anAdmin(), { rentalId: id, lenderPercent: 100 }, NOW);

    expect(hasSeenLastMessage(await rental(id), who.borrower)).toBe(false);
    expect(hasSeenLastMessage(await rental(id), who.lender)).toBe(false);
  });

  it("gives the whole deposit to one side at 0% or 100%", async () => {
    for (const [lenderPercent, expected] of [
      [0, { borrower: [43, 0], lender: [5, 0] }],
      [100, { borrower: [10, 0], lender: [38, 0] }],
    ] as const) {
      const { id, who } = await inAdminReview();

      await applyAdminDecision(db, anAdmin(), { rentalId: id, lenderPercent }, NOW);

      expect(await balances(who)).toEqual(expected);
    }
  });

  it("says only the percentage when no deposit was held, and moves no money", async () => {
    const { id, who } = await inAdminReview({}, {}, false);

    await applyAdminDecision(db, anAdmin(), { rentalId: id, lenderPercent: 50 }, NOW);

    expect(await systemMessages(id)).toEqual(["Dispute settled · 50% to the lender"]);
    expect(await balances(who)).toEqual({ borrower: [10, 0], lender: [5, 0] });
    expect((await rental(id))?.status).toBe("CLOSED");
  });

  it("changes nothing when the same admin sends the same split again", async () => {
    const { id, who } = await inAdminReview();
    const admin = anAdmin();
    await applyAdminDecision(db, admin, { rentalId: id, lenderPercent: 50 }, NOW);
    const first = await rental(id);
    // Long enough for a second server timestamp to differ from the first.
    await new Promise((resolve) => setTimeout(resolve, 20));

    await applyAdminDecision(db, admin, { rentalId: id, lenderPercent: 50 }, new Date());

    expect((await rental(id))?.closedAt.isEqual(first?.closedAt)).toBe(true);
    expect((await dispute(id))?.adminDecision.decidedAt.toDate()).toEqual(NOW);
    expect(await systemMessages(id)).toHaveLength(1);
    expect(await balances(who)).toEqual({ borrower: [26, 0], lender: [22, 0] });
  });

  it("refuses another split, another admin, or a dispute settled by an agreement, as STAGE_CHANGED", async () => {
    const { id, who } = await inAdminReview();
    const admin = anAdmin();
    await applyAdminDecision(db, admin, { rentalId: id, lenderPercent: 50 }, NOW);
    const agreed = await inAdminReview({
      stage: "LLM_PROPOSAL",
      agreedAt: Timestamp.fromDate(NOW),
    });

    for (const [adminId, rentalId, lenderPercent] of [
      [admin, id, 60],
      [anAdmin(), id, 50],
      [admin, agreed.id, 50],
    ] as const) {
      await expect(
        applyAdminDecision(db, adminId, { rentalId, lenderPercent }, NOW),
      ).rejects.toMatchObject({
        code: "failed-precondition",
        details: { reason: "STAGE_CHANGED" },
      });
    }

    expect((await dispute(id))?.adminDecision).toMatchObject({ adminId: admin, lenderPercent: 50 });
    expect(await balances(who)).toEqual({ borrower: [26, 0], lender: [22, 0] });
    expect(await systemMessages(id)).toHaveLength(1);
  });

  it("applies only the first of two admins deciding at once", async () => {
    const { id, who } = await inAdminReview();
    const [first, second] = [anAdmin(), anAdmin()];

    const results = await Promise.allSettled([
      applyAdminDecision(db, first, { rentalId: id, lenderPercent: 0 }, NOW),
      applyAdminDecision(db, second, { rentalId: id, lenderPercent: 100 }, NOW),
    ]);

    const refused = results.filter((result) => result.status === "rejected");
    expect(refused).toHaveLength(1);
    expect((refused[0] as PromiseRejectedResult).reason).toMatchObject({
      details: { reason: "STAGE_CHANGED" },
    });
    const winner = (await dispute(id))?.adminDecision.lenderPercent;
    expect(await balances(who)).toEqual(
      winner === 0
        ? { borrower: [43, 0], lender: [5, 0] }
        : { borrower: [10, 0], lender: [38, 0] },
    );
    expect(await systemMessages(id)).toHaveLength(1);
  });

  it("refuses a dispute not yet in admin review, as STAGE_CHANGED", async () => {
    for (const stage of ["SETTLE", "LLM_PROPOSAL"]) {
      const { id, who } = await inAdminReview({ stage });

      await expect(
        applyAdminDecision(db, anAdmin(), { rentalId: id, lenderPercent: 50 }, NOW),
      ).rejects.toMatchObject({
        code: "failed-precondition",
        details: { reason: "STAGE_CHANGED" },
      });

      expect((await dispute(id))?.stage).toBe(stage);
      expect((await dispute(id))?.adminDecision).toBeUndefined();
      expect(await balances(who)).toEqual({ borrower: [10, DEPOSIT], lender: [5, 0] });
    }
  });

  it("refuses an admin who is the rental's lender or borrower", async () => {
    const { id, who } = await inAdminReview();

    for (const adminId of [who.lender, who.borrower]) {
      await expect(
        applyAdminDecision(db, adminId, { rentalId: id, lenderPercent: 50 }, NOW),
      ).rejects.toMatchObject({ code: "permission-denied" });
    }

    await expectUndecided(id, who);
  });

  it("refuses a rental that is not disputed, without the race reason", async () => {
    const { id, who } = await inAdminReview({}, { status: "RETURNED" });

    const error = await applyAdminDecision(db, anAdmin(), { rentalId: id, lenderPercent: 50 }, NOW)
      .then(() => null)
      .catch((e) => e);

    expect(error).toMatchObject({ code: "failed-precondition" });
    expect(error.details).toBeUndefined();
    expect((await rental(id))?.status).toBe("RETURNED");
    expect((await dispute(id))?.agreedAt).toBeNull();
    expect(await balances(who)).toEqual({ borrower: [10, DEPOSIT], lender: [5, 0] });
  });

  it("refuses a rental without a dispute", async () => {
    const { id } = await inAdminReview();
    await db.collection("disputes").doc(id).delete();

    await expect(
      applyAdminDecision(db, anAdmin(), { rentalId: id, lenderPercent: 50 }, NOW),
    ).rejects.toMatchObject({ code: "not-found" });
    expect((await rental(id))?.status).toBe("DISPUTED");
  });

  it("writes nothing when the held deposits are below the deposit", async () => {
    const { id, who } = await inAdminReview();
    await fund(who.borrower, { available: 10, heldAsDeposits: 5 });

    await expect(
      applyAdminDecision(db, anAdmin(), { rentalId: id, lenderPercent: 50 }, NOW),
    ).rejects.toMatchObject({ code: "internal" });

    expect((await dispute(id))?.agreedAt).toBeNull();
    expect((await dispute(id))?.adminDecision).toBeUndefined();
    expect((await rental(id))?.status).toBe("DISPUTED");
    expect(await systemMessages(id)).toEqual([]);
  });
});

describe("applyAdminDecision callable", () => {
  it("lets an admin decide and returns an empty object", async () => {
    const { id, who } = await inAdminReview();
    const admin = anAdmin();

    const result = await applyAdminDecisionCallable.run(
      asAdmin(admin, { rentalId: id, lenderPercent: 50 }),
    );

    expect(result).toEqual({});
    expect((await dispute(id))?.adminDecision).toMatchObject({ adminId: admin, lenderPercent: 50 });
    expect(await balances(who)).toEqual({ borrower: [26, 0], lender: [22, 0] });
  });

  it("refuses a caller who is not a verified EPFL admin, first", async () => {
    const { id, who } = await inAdminReview();
    const uid = anAdmin();

    for (const data of [{ rentalId: id, lenderPercent: 50 }, { lenderPercent: 500 }]) {
      for (const [request, code] of [
        [{ data }, "unauthenticated"],
        [asUser(uid, data, `${uid}@epfl.ch`, false), "permission-denied"],
        [asUser(uid, data, "someone@gmail.com"), "permission-denied"],
        [asUser(uid, data), "permission-denied"],
        [asAdmin(uid, data, false), "permission-denied"],
        [asAdmin(uid, data, "true"), "permission-denied"],
      ] as const) {
        await expect(applyAdminDecisionCallable.run(request as never)).rejects.toMatchObject({
          code,
        });
      }
    }

    await expectUndecided(id, who);
  });

  it("refuses a split that is not a whole percentage from 0 to 100, or no rental", async () => {
    const { id, who } = await inAdminReview();

    for (const data of [
      { rentalId: id, lenderPercent: -1 },
      { rentalId: id, lenderPercent: 101 },
      { rentalId: id, lenderPercent: 50.5 },
      { rentalId: id, lenderPercent: "50" },
      { rentalId: id },
      { lenderPercent: 50 },
    ]) {
      await expect(applyAdminDecisionCallable.run(asAdmin(anAdmin(), data))).rejects.toMatchObject(
        { code: "invalid-argument" },
      );
    }

    await expectUndecided(id, who);
  });

  it("runs in the app's region", () => {
    expect(applyAdminDecisionCallable.__endpoint.region).toEqual(["europe-west1"]);
  });
});
