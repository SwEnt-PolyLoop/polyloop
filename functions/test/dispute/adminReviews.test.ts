// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import { AdminReview, listAdminReviews } from "../../src/dispute/adminReviews";
import { getAdminReviews } from "../../src/index";
import { People, asUser, people } from "../fixtures/walletFixtures";

// Firebase loads this ES module to verify tokens, which Jest cannot load; `run` skips that step.
jest.mock("jose", () => ({}));

// The query is tested on the emulator, and the callable for its caller check. Other test files
// write disputes to the same emulator, so each test only looks at the rentals it wrote.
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

const ESCALATES_AT = new Date("2026-12-01T10:00:00Z");

/** An admin of their own, so tests do not share people. */
const anAdmin = () => `admin-${randomUUID()}`;

/** A request of [uid] with the `admin` claim set to [admin], as the callable receives it. */
function asAdmin(uid: string, admin: unknown = true) {
  const request = asUser(uid, {}) as { auth: { token: Record<string, unknown> } };
  request.auth.token.admin = admin;
  return request as never;
}

/**
 * A disputed rental of [who] with a 60 PP deposit, its dispute in `ADMIN_REVIEW`.
 *
 * @param who the rental's people.
 * @param dispute overrides of the dispute's fields.
 * @param rentalFields overrides of the rental's fields.
 * @returns the rental id.
 */
async function waiting(who: People = people(), dispute: object = {}, rentalFields: object = {}) {
  const id = randomUUID();
  await db
    .collection("rentals")
    .doc(id)
    .set({
      ownerId: who.lender,
      borrowerId: who.borrower,
      status: "DISPUTED",
      listingTitle: "Camping tent",
      deposit: 60,
      ...rentalFields,
    });
  await db
    .collection("disputes")
    .doc(id)
    .set({
      stage: "ADMIN_REVIEW",
      proposals: [],
      escalatesAt: Timestamp.fromDate(ESCALATES_AT),
      escalatedBy: who.borrower,
      agreedAt: null,
      ...dispute,
    });
  return id;
}

/** Adds a condition photo to [rentalId], taken by [takenBy] at [phase], [minutes] after noon. */
async function photo(
  rentalId: string,
  takenBy: string,
  phase: string,
  minutes: number,
  url: unknown = `https://photos.test/${rentalId}/${phase}/${takenBy}/${minutes}`,
) {
  await db
    .collection(`rentals/${rentalId}/photos`)
    .doc()
    .set({
      takenBy,
      phase,
      url,
      takenAt: Timestamp.fromDate(new Date(Date.UTC(2026, 10, 20, 12, minutes))),
    });
}

/** The reviews [adminId] gets for the rentals of [ids] only, in the order returned. */
async function reviewsOf(adminId: string, ids: string[]): Promise<AdminReview[]> {
  return (await listAdminReviews(db, adminId)).filter((review) => ids.includes(review.rentalId));
}

describe("listAdminReviews", () => {
  it("returns a waiting dispute with its item, its deposit after late fees and both parties' photos", async () => {
    const who = people();
    const id = await waiting(who, {}, { lateFees: 17 });
    const url = (phase: string, by: string, minutes: number) =>
      `https://photos.test/${id}/${phase}/${by}/${minutes}`;
    await photo(id, who.borrower, "RETURN", 1);
    await photo(id, who.lender, "PICKUP", 2);
    await photo(id, who.lender, "PICKUP", 1);
    await photo(id, who.borrower, "PICKUP", 1);
    await photo(id, who.lender, "RETURN", 1);

    expect(await reviewsOf(anAdmin(), [id])).toEqual([
      {
        rentalId: id,
        itemTitle: "Camping tent",
        deposit: 43,
        // By phase, then the lender's before the borrower's, each oldest first.
        photos: [
          { phase: "PICKUP", role: "lender", url: url("PICKUP", who.lender, 1) },
          { phase: "PICKUP", role: "lender", url: url("PICKUP", who.lender, 2) },
          { phase: "PICKUP", role: "borrower", url: url("PICKUP", who.borrower, 1) },
          { phase: "RETURN", role: "lender", url: url("RETURN", who.lender, 1) },
          { phase: "RETURN", role: "borrower", url: url("RETURN", who.borrower, 1) },
        ],
      },
    ]);
  });

  it("leaves out a photo without a URL and one taken by someone else", async () => {
    const who = people();
    const id = await waiting(who);
    await photo(id, who.lender, "PICKUP", 1, "");
    await photo(id, who.lender, "PICKUP", 2, 42);
    await photo(id, "stranger", "PICKUP", 3);
    await photo(id, who.borrower, "PICKUP", 4);

    const [review] = await reviewsOf(anAdmin(), [id]);

    expect(review.photos).toEqual([
      { phase: "PICKUP", role: "borrower", url: `https://photos.test/${id}/PICKUP/${who.borrower}/4` },
    ]);
  });

  it("lists the oldest dispute first, and one without escalatesAt last", async () => {
    const later = await waiting(people(), {
      escalatesAt: Timestamp.fromDate(new Date("2026-12-05T10:00:00Z")),
    });
    const never = await waiting(people(), { escalatesAt: null });
    const earlier = await waiting(people());

    const reviews = await reviewsOf(anAdmin(), [later, never, earlier]);

    expect(reviews.map((review) => review.rentalId)).toEqual([earlier, later, never]);
  });

  it("leaves out disputes at another stage, settled, or whose rental is not disputed or missing", async () => {
    const ids = [
      await waiting(people(), { stage: "SETTLE" }),
      await waiting(people(), { stage: "LLM_PROPOSAL" }),
      await waiting(people(), { agreedAt: Timestamp.fromDate(ESCALATES_AT) }),
      await waiting(people(), {}, { status: "CLOSED" }),
    ];
    const missing = await waiting();
    await db.collection("rentals").doc(missing).delete();

    expect(await reviewsOf(anAdmin(), [...ids, missing])).toEqual([]);
  });

  it("leaves out the disputes of the admin's own rentals, which another admin decides", async () => {
    const admin = anAdmin();
    const asLender = await waiting({ lender: admin, borrower: people().borrower });
    const asBorrower = await waiting({ lender: people().lender, borrower: admin });

    expect(await reviewsOf(admin, [asLender, asBorrower])).toEqual([]);
    expect(await reviewsOf(anAdmin(), [asLender, asBorrower])).toHaveLength(2);
  });

  it("gives an empty title and a deposit of 0 when the rental has none", async () => {
    const id = await waiting(people(), {}, { listingTitle: null, deposit: null });

    expect(await reviewsOf(anAdmin(), [id])).toEqual([
      { rentalId: id, itemTitle: "", deposit: 0, photos: [] },
    ]);
  });
});

describe("getAdminReviews callable", () => {
  it("returns the waiting disputes to an admin", async () => {
    const id = await waiting();

    const result = (await getAdminReviews.run(asAdmin(anAdmin()))) as { reviews: AdminReview[] };

    expect(result.reviews.map((review) => review.rentalId)).toContain(id);
  });

  it("refuses a caller who is not a verified EPFL admin", async () => {
    const uid = anAdmin();

    for (const [request, code] of [
      [{ data: {} }, "unauthenticated"],
      [asUser(uid, {}, `${uid}@epfl.ch`, false), "permission-denied"],
      [asUser(uid, {}, "someone@gmail.com"), "permission-denied"],
      [asUser(uid, {}), "permission-denied"],
      [asAdmin(uid, "true"), "permission-denied"],
    ] as const) {
      await expect(getAdminReviews.run(request as never)).rejects.toMatchObject({ code });
    }
  });

  it("runs in the app's region", () => {
    expect(getAdminReviews.__endpoint.region).toEqual(["europe-west1"]);
  });
});
