// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { ADMIN_REVIEW, LLM_PROPOSAL, SETTLE } from "../../src/dispute/disputeRules";
import { LEGACY_COURT, renameCourtStage } from "../../src/dispute/renameCourtStage";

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

// The rename reads every dispute, so each test starts from none.
beforeEach(async () => {
  await db.recursiveDelete(db.collection("disputes"));
});

/** A fresh dispute with these fields, as stored before the rename. */
async function dispute(fields: object): Promise<string> {
  const id = randomUUID();
  await db.doc(`disputes/${id}`).set(fields);
  return id;
}

async function stored(id: string) {
  return (await db.doc(`disputes/${id}`).get()).data();
}

describe("renameCourtStage", () => {
  it("moves a COURT dispute to ADMIN_REVIEW and keeps every other field", async () => {
    const fields = {
      proposals: [{ authorId: "lender", lenderPercent: 70 }],
      escalatedBy: "borrower",
      agreedAt: null,
    };
    const id = await dispute({ ...fields, stage: LEGACY_COURT });

    expect(await renameCourtStage(db)).toBe(1);

    expect(await stored(id)).toEqual({ ...fields, stage: ADMIN_REVIEW });
  });

  it("leaves disputes in another stage untouched, so a second run renames none", async () => {
    const others = await Promise.all(
      [SETTLE, LLM_PROPOSAL, ADMIN_REVIEW].map((stage) => dispute({ stage })),
    );
    const before = await Promise.all(
      others.map(async (id) => (await db.doc(`disputes/${id}`).get()).updateTime),
    );
    await dispute({ stage: LEGACY_COURT });

    expect(await renameCourtStage(db)).toBe(1);
    expect(await renameCourtStage(db)).toBe(0);

    const after = await Promise.all(
      others.map(async (id) => (await db.doc(`disputes/${id}`).get()).updateTime),
    );
    expect(after).toEqual(before);
  });
});
