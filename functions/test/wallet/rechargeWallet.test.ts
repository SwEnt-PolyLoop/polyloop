// Made with Claude.

import { Timestamp, getFirestore } from "firebase-admin/firestore";
import { randomUUID } from "node:crypto";
import { rechargeWallet } from "../../src/index";
import { MAX_BALANCE } from "../../src/wallet/rechargeWallet";
import { asUser, fund, people, rows, wallet } from "../fixtures/walletFixtures";

// Firebase loads this ES module to verify tokens, which Jest cannot load; `run` skips that step.
jest.mock("jose", () => ({}));

// rechargeWallet as index.ts exports it, called with what the app sends, on the Firestore emulator.
beforeAll(() => {
  // Without the emulator, the Admin SDK would write to the real project.
  if (!process.env.FIRESTORE_EMULATOR_HOST) {
    throw new Error(
      "These tests need the Firestore emulator. In functions/, run: " +
        'firebase emulators:exec --only firestore "npm test"',
    );
  }
  getFirestore();
});

/** A new user of their own, so tests do not share wallets. */
const someone = () => people().borrower;

const recharge = (uid: string, data: object) => rechargeWallet.run(asUser(uid, data));

/** Checks that [run] fails with [code] and that the wallet and history of [uid] did not change. */
async function refusedUnchanged(uid: string, run: () => Promise<unknown>, code: object) {
  const before = [await wallet(uid), await rows(uid)];
  await expect(run()).rejects.toMatchObject(code);
  expect([await wallet(uid), await rows(uid)]).toEqual(before);
}

describe("rechargeWallet", () => {
  it("adds the amount to available, with one RECHARGE row, and returns the wallet", async () => {
    const uid = someone();
    await fund(uid, { available: 120, heldAsDeposits: 40, heldForRentals: 15 });
    const requestId = randomUUID();

    const result = await recharge(uid, { amount: 50, requestId });

    expect(result).toEqual({ available: 170, heldAsDeposits: 40, heldForRentals: 15 });
    expect(await wallet(uid)).toEqual({ available: 170, heldAsDeposits: 40, heldForRentals: 15 });
    const history = await rows(uid);
    expect(history).toHaveLength(1);
    expect(history[0]).toMatchObject({
      id: `recharge_${requestId}`,
      type: "RECHARGE",
      amount: 50,
      itemTitle: "",
    });
    expect((history[0] as { date?: unknown }).date).toBeInstanceOf(Timestamp);
  });

  it("creates a wallet that does not exist yet", async () => {
    const uid = someone();

    const result = await recharge(uid, { amount: 99_999, requestId: randomUUID() });

    expect(result).toEqual({ available: 99_999, heldAsDeposits: 0, heldForRentals: 0 });
    expect(await wallet(uid)).toEqual({ available: 99_999, heldAsDeposits: 0, heldForRentals: 0 });
    expect(await rows(uid)).toHaveLength(1);
  });

  it("adds a recharge sent twice once, and returns the wallet as it is", async () => {
    const uid = someone();
    await fund(uid, { available: 10 });
    const data = { amount: 5, requestId: randomUUID() };

    await recharge(uid, data);
    const again = await recharge(uid, data);

    expect(again).toEqual({ available: 15, heldAsDeposits: 0, heldForRentals: 0 });
    expect((await wallet(uid))?.available).toBe(15);
    expect(await rows(uid)).toHaveLength(1);
  });

  it("adds a recharge sent twice at once only once", async () => {
    const uid = someone();
    await fund(uid, { available: 10 });
    const data = { amount: 7, requestId: randomUUID() };

    await Promise.all([recharge(uid, data), recharge(uid, data)]);

    expect((await wallet(uid))?.available).toBe(17);
    expect(await rows(uid)).toHaveLength(1);
  });

  it("adds two recharges with different ids both", async () => {
    const uid = someone();

    await recharge(uid, { amount: 3, requestId: randomUUID() });
    await recharge(uid, { amount: 4, requestId: randomUUID() });

    expect((await wallet(uid))?.available).toBe(7);
    expect(await rows(uid)).toHaveLength(2);
  });

  it("changes only the caller's wallet", async () => {
    const uid = someone();
    const other = someone();
    await fund(other, { available: 1 });

    await recharge(uid, { amount: 9, requestId: randomUUID(), uid: other });

    expect((await wallet(uid))?.available).toBe(9);
    expect(await wallet(other)).toEqual({ available: 1 });
    expect(await rows(other)).toEqual([]);
  });

  it("refuses with OVERFLOW a recharge past the highest balance and writes nothing", async () => {
    const uid = someone();
    await fund(uid, { available: MAX_BALANCE - 9 });

    await refusedUnchanged(uid, () => recharge(uid, { amount: 10, requestId: randomUUID() }), {
      code: "failed-precondition",
      details: { reason: "OVERFLOW" },
    });
  });

  it("returns a repeated recharge as it is, before the overflow check", async () => {
    const uid = someone();
    const data = { amount: 10, requestId: randomUUID() };
    await recharge(uid, data);
    await fund(uid, { available: MAX_BALANCE - 9, heldAsDeposits: 3, heldForRentals: 4 });
    const before = [await wallet(uid), await rows(uid)];

    const again = await recharge(uid, data);

    expect(again).toEqual({ available: MAX_BALANCE - 9, heldAsDeposits: 3, heldForRentals: 4 });
    expect([await wallet(uid), await rows(uid)]).toEqual(before);
    expect(await rows(uid)).toHaveLength(1);
  });

  it("accepts a recharge up to the highest balance exactly", async () => {
    const uid = someone();
    await fund(uid, { available: MAX_BALANCE - 10 });

    const result = await recharge(uid, { amount: 10, requestId: randomUUID() });

    expect(result).toMatchObject({ available: MAX_BALANCE });
  });

  it.each([0, -5, 2.5, "50", 100_000, null, undefined])(
    "refuses an amount of %p",
    async (amount) => {
      const uid = someone();
      await fund(uid, { available: 10 });

      await refusedUnchanged(uid, () => recharge(uid, { amount, requestId: randomUUID() }), {
        code: "invalid-argument",
      });
    },
  );

  it.each(["", "   ", "a/b", "x".repeat(129), 42, null, undefined])(
    "refuses a requestId of %p",
    async (requestId) => {
      const uid = someone();
      await fund(uid, { available: 10 });

      await refusedUnchanged(uid, () => recharge(uid, { amount: 5, requestId }), {
        code: "invalid-argument",
      });
    },
  );

  it("accepts a requestId of 128 characters", async () => {
    const uid = someone();

    await recharge(uid, { amount: 5, requestId: "x".repeat(128) });

    expect((await wallet(uid))?.available).toBe(5);
  });

  it("refuses a caller not signed in, not verified or not from EPFL, first", async () => {
    const uid = someone();
    await fund(uid, { available: 10 });

    for (const data of [{ amount: 5, requestId: randomUUID() }, { amount: 0 }]) {
      for (const [request, code] of [
        [{ data }, "unauthenticated"],
        [asUser(uid, data, `${uid}@epfl.ch`, false), "permission-denied"],
        [asUser(uid, data, "someone@gmail.com"), "permission-denied"],
      ] as const) {
        await refusedUnchanged(uid, () => rechargeWallet.run(request as never), { code });
      }
    }
  });

  it("runs in the app's region", () => {
    expect(rechargeWallet.__endpoint.region).toEqual(["europe-west1"]);
  });
});
