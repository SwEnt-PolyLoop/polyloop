// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { logger } from "firebase-functions/v2";
import { deleteListingInTransaction } from "../../src/listing/deleteListing";
import { deleteListing } from "../../src/index";
import * as listingPhotos from "../../src/listing/listingPhotos";
import { PhotoFiles, deleteUnusedPhotos, storagePath } from "../../src/listing/listingPhotos";
import { makeOffer } from "../../src/negotiation/negotiation";
import {
  People,
  asUser,
  fund,
  heldRental,
  people,
  rental,
  rows,
  wallet,
} from "../fixtures/walletFixtures";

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
  if (getApps().length === 0) initializeApp({ projectId: process.env.GCLOUD_PROJECT });
  db = getFirestore();
});

const PRICE = 36;
// 11:00 in Zurich on 4 November.
const NOW = new Date("2026-11-04T10:00:00Z");
const DECLINED_TEXT = "Listing deleted · request declined";

/** A listing of [lender] booked on [bookedRanges], with its exact addresses; returns its id. */
async function listing(lender: string, bookedRanges: object[] = []): Promise<string> {
  const id = randomUUID();
  // The window holds every request's days, as makeOffer checks.
  const window = { availableFrom: "2026-11-01", availableTo: "2026-12-31" };
  await db.doc(`listings/${id}`).set({ ownerId: lender, bookedRanges, ...window });
  await db.doc(`listings/${id}/private/addresses`).set({ pickup: "Route Cantonale 1, Ecublens" });
  return id;
}

/** A REQUESTED rental of [listingId] whose 36 PP price was held. */
const heldRequest = (
  who: People,
  listingId: string,
  startDate = "2026-12-01",
  endDate = "2026-12-03",
) =>
  heldRental(who, "REQUESTED", { listingId, startDate, endDate, totalPrice: PRICE });

const exists = async (path: string) => (await db.doc(path).get()).exists;
const rentalData = async (id: string) => (await db.doc(`rentals/${id}`).get()).data();
const remove = (who: string, listingId: string) => deleteListingInTransaction(db, who, listingId);

describe("deleteListing", () => {
  it("declines each waiting request, offer or not, and gives each price back", async () => {
    const who = people();
    const id = await listing(who.lender);
    const noOffer = await heldRequest(who, id);
    const withOffer = await heldRequest(who, id, "2026-12-10", "2026-12-12");
    // The same borrower, so the second price must go back on the balances the first one left.
    await fund(who.borrower, { available: 28, heldAsDeposits: 0, heldForRentals: 2 * PRICE });
    await makeOffer(
      db,
      who.lender,
      { rentalId: withOffer, deposit: 50, pickupAddress: "A", returnAddress: "B" },
      NOW,
    );

    await remove(who.lender, id);

    for (const rentalId of [noOffer, withOffer]) {
      const declined = await rentalData(rentalId);
      expect(declined).toMatchObject({ status: "DECLINED", lastMessage: DECLINED_TEXT });
      expect(declined?.offer).toBeUndefined();
      expect(await exists(`rentals/${rentalId}/private/addresses`)).toBe(false);
    }
    expect(await wallet(who.borrower)).toEqual({
      available: 100,
      heldAsDeposits: 0,
      heldForRentals: 0,
    });
    const released = (await rows(who.borrower)).filter((row) =>
      row.id.startsWith("rental_price_released_"),
    );
    expect(released).toHaveLength(2);
    expect(await exists(`listings/${id}`)).toBe(false);
    expect(await exists(`listings/${id}/private/addresses`)).toBe(false);
  });

  it("leaves rentals in other statuses, and other listings' requests, as they are", async () => {
    const who = people();
    const id = await listing(who.lender, [{ start: "2026-10-01", end: "2026-10-03" }]);
    const closed = await rental(who, "CLOSED", { listingId: id });
    const lost = await rental(who, "LOST", { listingId: id });
    const otherListing = await heldRequest(who, await listing(who.lender));
    await fund(who.borrower, { available: 0, heldAsDeposits: 0, heldForRentals: PRICE });

    await remove(who.lender, id);

    expect((await rentalData(closed))?.status).toBe("CLOSED");
    expect((await rentalData(lost))?.status).toBe("LOST");
    expect((await rentalData(otherListing))?.status).toBe("REQUESTED");
    expect((await wallet(who.borrower))?.heldForRentals).toBe(PRICE);
    expect(await exists(`listings/${id}`)).toBe(false);
  });

  it.each(["ACCEPTED", "ACTIVE", "OVERDUE", "RETURNED", "DISPUTED"])(
    "refuses while a rental of it is %s, even past its booked days, and writes nothing",
    async (status) => {
      const who = people();
      // No booked range left: an item returned late is still out after its last booked day.
      const id = await listing(who.lender);
      await rental(who, status, { listingId: id });
      const request = await heldRequest(who, id);

      await expect(remove(who.lender, id)).rejects.toMatchObject({
        code: "failed-precondition",
        details: { reason: "RENTAL_IN_PROGRESS" },
      });
      expect(await exists(`listings/${id}`)).toBe(true);
      expect((await rentalData(request))?.status).toBe("REQUESTED");
    },
  );

  it("gives the owner's slot back, once, and never takes the count below 0", async () => {
    const who = people();
    const counted = await listing(who.lender);
    const profile = db.doc(`users/${who.lender}`);
    const listingCount = async () => (await profile.get()).get("listingCount");
    await profile.set({ listingCount: 3 });

    await remove(who.lender, counted);
    await remove(who.lender, counted);
    expect(await listingCount()).toBe(2);

    // Not counted (created before the count existed), or malformed: left as it is.
    for (const stored of [0, 2.5]) {
      await profile.set({ listingCount: stored });
      await remove(who.lender, await listing(who.lender));
      expect(await listingCount()).toBe(stored);
    }
  });

  it("refuses someone else's listing, and writes nothing", async () => {
    const who = people();
    const id = await listing(who.lender);

    await expect(remove(who.borrower, id)).rejects.toMatchObject({ code: "permission-denied" });
    expect(await exists(`listings/${id}`)).toBe(true);
  });

  it("succeeds and changes nothing when sent again after the listing is gone", async () => {
    const who = people();
    const id = await listing(who.lender);
    await expect(remove(who.lender, id)).resolves.toEqual([]);

    // null: this call deleted nothing, so it must not delete any photo either.
    await expect(remove(who.lender, id)).resolves.toBeNull();
  });

  it("refuses an unverified caller and a missing listingId", async () => {
    const who = people();
    const id = await listing(who.lender);

    await expect(
      deleteListing.run(asUser(who.lender, { listingId: id }, `${who.lender}@epfl.ch`, false)),
    ).rejects.toMatchObject({ code: "permission-denied" });
    await expect(deleteListing.run(asUser(who.lender, {}))).rejects.toMatchObject({
      code: "invalid-argument",
    });
    expect(await exists(`listings/${id}`)).toBe(true);
  });
});

/** Storage files kept in memory; deleting one of [refused] fails. */
function fakeFiles(paths: string[], refused: string[] = []) {
  const stored = new Set(paths);
  const files: PhotoFiles = {
    list: async (prefix) => [...stored].filter((path) => path.startsWith(prefix)),
    delete: async (path) => {
      if (refused.includes(path)) throw new Error("refused");
      stored.delete(path);
    },
  };
  return { files, stored };
}

/** The download URL the emulator gives the file at [path]. */
const downloadUrl = (path: string) =>
  `http://10.0.2.2:9199/v0/b/demo/o/${encodeURIComponent(path)}?alt=media&token=t`;

describe("the deleted listing's photos", () => {
  it("are deleted, except the covers its rentals show, and other listings' are left", async () => {
    const who = people();
    const id = await listing(who.lender);
    // 0.jpg from the creation, a UUID one from an edit that made it the cover, 1.jpg unused.
    const edited = `listings/${id}/${randomUUID()}.jpg`;
    const other = `listings/${await listing(who.lender)}/0.jpg`;
    const first = `listings/${id}/0.jpg`;
    const { files, stored } = fakeFiles([first, `listings/${id}/1.jpg`, edited, other]);
    await rental(who, "CLOSED", { listingId: id, listingPhotoUrl: downloadUrl(first) });
    await rental(who, "LOST", { listingId: id, listingPhotoUrl: downloadUrl(edited) });
    // A listing without photos when it was requested.
    await rental(who, "DECLINED", { listingId: id, listingPhotoUrl: "" });

    await deleteUnusedPhotos(() => files, id, (await remove(who.lender, id)) ?? []);

    expect([...stored].sort()).toEqual([first, edited, other].sort());
  });

  it("are deleted by the call that deleted the listing, and not by a call sent again", async () => {
    const who = people();
    const id = await listing(who.lender);
    const photo = `listings/${id}/0.jpg`;
    const { files, stored } = fakeFiles([photo]);
    const bucket = jest.spyOn(listingPhotos, "bucketFiles").mockReturnValue(files);

    await deleteListing.run(asUser(who.lender, { listingId: id }));
    expect(stored.size).toBe(0);

    stored.add(photo); // a new listing's upload, before its document exists
    await deleteListing.run(asUser(who.lender, { listingId: id }));
    expect([...stored]).toEqual([photo]);
    bucket.mockRestore();
  });

  it("leaves a file it cannot delete, or a folder it cannot list, and never throws", async () => {
    const errors = jest.spyOn(logger, "error").mockImplementation(() => undefined);
    const refused = "listings/x/0.jpg";
    const { files, stored } = fakeFiles([refused, "listings/x/1.jpg"], [refused]);

    await deleteUnusedPhotos(() => files, "x", []);
    expect([...stored]).toEqual([refused]);

    files.list = async () => {
      throw new Error("Storage is down");
    };
    await expect(deleteUnusedPhotos(() => files, "x", [])).resolves.toBeUndefined();
    const noBucket = () => {
      throw new Error("No bucket configured");
    };
    await expect(deleteUnusedPhotos(noBucket, "x", [])).resolves.toBeUndefined();
    expect(errors).toHaveBeenCalledTimes(3);
    errors.mockRestore();
  });
});

describe("storagePath", () => {
  it.each([
    [
      "https://firebasestorage.googleapis.com/v0/b/p.appspot.com/o/listings%2Fa%2F0.jpg?alt=media",
      "listings/a/0.jpg",
    ],
    ["http://10.0.2.2:9199/v0/b/demo/o/listings%2Fa%2F0.jpg?alt=media&token=t", "listings/a/0.jpg"],
    ["", null],
    ["https://example.com/o/listings%2Fa%2F0.jpg", null],
    ["http://10.0.2.2:9199/v0/b/demo/o/listings%E0", null],
  ])("reads %j as %j", (url, path) => {
    expect(storagePath(url)).toBe(path);
  });
});
