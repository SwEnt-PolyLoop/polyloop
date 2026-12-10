// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { deleteProfileEmails } from "../../src/profile/deleteProfileEmails";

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

// The cleanup reads every profile, so each test starts from none.
beforeEach(async () => {
  await db.recursiveDelete(db.collection("users"));
});

/** A fresh profile with these fields, as stored before the cleanup. */
async function profile(fields: object): Promise<string> {
  const uid = randomUUID();
  await db.doc(`users/${uid}`).set(fields);
  return uid;
}

async function stored(uid: string) {
  return (await db.doc(`users/${uid}`).get()).data();
}

describe("deleteProfileEmails", () => {
  it("deletes the email and keeps every other field", async () => {
    const fields = {
      name: "Ben",
      photoUrl: "",
      averageRating: 4.5,
      reviewCount: 2,
    };
    const uid = await profile({ ...fields, email: "ben@epfl.ch" });

    expect(await deleteProfileEmails(db)).toBe(1);

    expect(await stored(uid)).toEqual(fields);
  });

  it("leaves profiles without an email untouched, so a second run cleans none", async () => {
    const without = await profile({ name: "Ada" });
    const before = (await db.doc(`users/${without}`).get()).updateTime;
    await profile({ name: "Ben", email: "ben@epfl.ch" });

    expect(await deleteProfileEmails(db)).toBe(1);
    expect(await deleteProfileEmails(db)).toBe(0);

    expect((await db.doc(`users/${without}`).get()).updateTime).toEqual(before);
  });
});
