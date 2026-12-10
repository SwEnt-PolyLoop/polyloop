// Made with Claude.

import {
  DocumentData,
  DocumentReference,
  DocumentSnapshot,
  FieldValue,
  Firestore,
  QueryDocumentSnapshot,
  Timestamp,
  Transaction,
} from "firebase-admin/firestore";
import {
  DateRange,
  OfferAnswer,
  OfferInput,
  RequestError,
  bookedRanges,
  conflicts,
  firstDayStart,
  isDateString,
  isValidDeposit,
  listingTitleOf,
  offerExpiry,
  readRange,
  requirePerson,
  withBooking,
} from "../shared/rentalRules";
import { writeNewHandoverCode } from "../handover/handoverCode";
import { SweepCounts, runSweep } from "../shared/sweep";
import {
  PriceRelease,
  Wallet,
  readPriceRelease,
  readWallet,
  releasePrice,
  requireFunds,
  writeDepositHold,
  writePriceRelease,
} from "../wallet/wallet";

/** Firestore names, as in "Firestore schema" in docs/ARCHITECTURE.md. */
const RENTALS = "rentals";
const LISTINGS = "listings";
const REQUESTED = "REQUESTED";
const DECLINED = "DECLINED";

/** The offer stored on a rental, once read back. */
interface StoredOffer {
  amount: number;
  authorId: string;
  isCounter: boolean;
  expiresAt: Timestamp;
}

/** A declined request's held price, and the borrower's balances once it is given back. */
interface DeclineRelease {
  release: PriceRelease;
  wallet: Wallet;
}

/** What a sweep did: the offers it expired, and those it could not, which the next sweep retries. */
export interface SweepResult {
  expired: number;
  failed: number;
}

/**
 * Sends the lender's first offer on the request [input.rentalId], in one transaction. The amount
 * goes on the rental, and the exact addresses in `private/addresses`, which only Cloud Functions
 * read, so the borrower sees them only once the rental is accepted.
 *
 * @param db the Firestore database.
 * @param lenderId the caller, who must be the rental's lender.
 * @param input the rental, the deposit and both addresses, already checked by `parseOfferInput`.
 * @param now the current time, passed so that tests can set it.
 * @throws RequestError `not-found`, `permission-denied` (not the lender) or `failed-precondition`
 *   (not requested, an offer already exists, the rental's first day has come, or the dates are no
 *   longer free). Nothing is written then.
 */
export async function makeOffer(
  db: Firestore,
  lenderId: string,
  input: OfferInput,
  now: Date = new Date(),
): Promise<void> {
  const rentalRef = db.collection(RENTALS).doc(input.rentalId);
  await db.runTransaction(async (tx) => {
    const rental = requireRequest(await tx.get(rentalRef));
    requireLender(rental, lenderId);
    if (rental.offer) {
      throw new RequestError("failed-precondition", "An offer was already sent for this request.");
    }
    const dates = requireDates(rental);
    const expiresAt = offerExpiry(now, dates.start);
    if (expiresAt.getTime() <= now.getTime()) {
      throw new RequestError("failed-precondition", "This rental's first day has already come.");
    }
    await requireFreeListing(tx, rentalRef, rental, dates);

    tx.set(addressesRef(rentalRef), { pickup: input.pickupAddress, dropOff: input.returnAddress });
    writeWithSystemMessage(
      tx,
      rentalRef,
      `Offer sent · ${input.deposit} PP deposit`,
      {
        offer: {
          amount: input.deposit,
          authorId: lenderId,
          isCounter: false,
          createdAt: FieldValue.serverTimestamp(),
          expiresAt: Timestamp.fromDate(expiresAt),
        },
      },
      lenderId,
    );
  });
}

/**
 * Answers the offer waiting on a rental, in one transaction. Only the participant who did not write
 * the offer can answer it, and only the lender's first offer can be countered.
 *
 * Accepting makes the rental ACCEPTED with the offered deposit and the exact addresses, adds its
 * dates to the listing's `bookedRanges` (kept sorted by first day, see `withBooking`), and declines
 * every other REQUESTED rental of the listing whose dates overlap (buffer day included). It also
 * holds the deposit, the offered amount (the counter amount after a counteroffer), in the borrower's
 * wallet, whoever accepts. Its own rental price stays held (since the request) until the pickup;
 * the declined requests' prices go back to their borrowers in the same transaction.
 *
 * @param db the Firestore database.
 * @param callerId the participant answering.
 * @param answer the answer, already checked by `parseOfferAnswer`.
 * @param now the current time, passed so that tests can set it.
 * @throws RequestError `not-found`, `permission-denied` (not a participant, or the offer's author),
 *   `failed-precondition` (no offer waiting, expired, already countered, dates no longer free, or,
 *   on ACCEPT or COUNTER, the borrower's available balance is below the deposit) or `internal` (the
 *   stored rental or offer is broken: no valid dates, borrower, addresses or deposit; or, on ACCEPT
 *   or DECLINE, a held price to give back is broken or not covered by `heldForRentals`). Nothing is
 *   written then.
 */
export async function respondToOffer(
  db: Firestore,
  callerId: string,
  answer: OfferAnswer,
  now: Date = new Date(),
): Promise<void> {
  const rentalRef = db.collection(RENTALS).doc(answer.rentalId);
  await db.runTransaction(async (tx) => {
    const rental = await requireAnswerableRental(tx, rentalRef, callerId);
    const offer = requireLiveOffer(rental, callerId, now);

    switch (answer.action) {
      case "ACCEPT":
        await accept(tx, rentalRef, rental, offer, callerId);
        return;
      case "DECLINE": {
        const release = await readDeclineRelease(tx, rentalRef, rental);
        decline(tx, rentalRef, "Offer declined", callerId, release);
        return;
      }
      case "COUNTER":
        if (offer.isCounter) {
          throw new RequestError("failed-precondition", "A counteroffer cannot be countered.");
        }
        // Only the borrower counters, so this is the caller's own wallet.
        requireFunds(await readWallet(tx, rentalRef.firestore, callerId), answer.deposit);
        writeWithSystemMessage(
          tx,
          rentalRef,
          `Counteroffer · ${answer.deposit} PP`,
          {
            offer: {
              amount: answer.deposit,
              previousAmount: offer.amount,
              authorId: callerId,
              isCounter: true,
              createdAt: FieldValue.serverTimestamp(),
              expiresAt: Timestamp.fromDate(offerExpiry(now, requireDates(rental).start)),
            },
          },
          callerId,
        );
    }
  });
}

/**
 * Declines a request that has no offer yet, in one transaction. Once an offer exists, the lender
 * waits for the borrower's answer.
 *
 * @param db the Firestore database.
 * @param lenderId the caller, who must be the rental's lender.
 * @param rentalId the request to decline.
 * @throws RequestError `not-found`, `permission-denied` (not the lender), `failed-precondition`
 *   (not requested, or an offer exists) or `internal` (the held price to give back is broken or not
 *   covered by `heldForRentals`). Nothing is written then.
 */
export async function declineRequest(
  db: Firestore,
  lenderId: string,
  rentalId: string,
): Promise<void> {
  const rentalRef = db.collection(RENTALS).doc(rentalId);
  await db.runTransaction(async (tx) => {
    const rental = requireRequest(await tx.get(rentalRef));
    requireLender(rental, lenderId);
    if (rental.offer) {
      throw new RequestError("failed-precondition", "An offer is waiting for an answer.");
    }
    const release = await readDeclineRelease(tx, rentalRef, rental);
    decline(tx, rentalRef, "Request declined", lenderId, release);
  });
}

/**
 * Declines every rental whose offer has expired at [now]. One failure is logged and does not stop
 * the others. A finished negotiation has no `offer` left, so the query, on one field and needing no
 * composite index, only finds offers still waiting.
 *
 * @param db the Firestore database.
 * @param now the current time, passed so that tests can set it.
 * @param expire handles one rental; tests pass one that fails.
 * @returns how many offers were expired and how many could not be.
 */
export async function expireOverdueOffers(
  db: Firestore,
  now: Date,
  expire: typeof expireOffer = expireOffer,
): Promise<SweepResult> {
  const overdue = await db
    .collection(RENTALS)
    .where("offer.expiresAt", "<=", Timestamp.fromDate(now))
    .select()
    .get();
  const { done, failed } = await runSweep(
    overdue.docs.map((doc) => doc.ref),
    (ref) => expire(ref, now),
    (id) => `Could not expire the offer of rental ${id}`,
  );
  return { expired: done, failed };
}

/**
 * Declines one rental if its offer has still expired at [now], in one transaction. The check is
 * made again because the offer may have been answered or countered since the query.
 *
 * @param rentalRef the rental to check.
 * @param now the current time.
 * @returns true if the rental was declined, false if there was nothing to do.
 */
export async function expireOffer(rentalRef: DocumentReference, now: Date): Promise<boolean> {
  return rentalRef.firestore.runTransaction(async (tx) => {
    const rental = (await tx.get(rentalRef)).data();
    const offer = rental?.offer as StoredOffer | undefined;
    if (rental?.status !== REQUESTED || !offer || !isExpired(offer, now)) {
      return false;
    }
    const release = await readDeclineRelease(tx, rentalRef, rental);
    decline(tx, rentalRef, "Offer expired · request declined", null, release);
    return true;
  });
}

/**
 * Declines every request still without an offer once its first day has come at [now], as the lender
 * can no longer make one then (see makeOffer). One failure is logged and does not stop the others.
 * The query is on `status` alone, so it needs no composite index; the offer and the dates are
 * checked here.
 *
 * @param db the Firestore database.
 * @param now the current time, passed so that tests can set it.
 * @param expire handles one rental; tests pass one that fails.
 * @returns how many requests were expired and how many could not be.
 */
export async function expireUnansweredRequests(
  db: Firestore,
  now: Date,
  expire: typeof expireRequest = expireRequest,
): Promise<SweepResult> {
  const requests = await db
    .collection(RENTALS)
    .where("status", "==", REQUESTED)
    .select("startDate", "offer")
    .get();
  const due = requests.docs.filter((doc) => isUnansweredAt(doc.data(), now));
  const { done, failed } = await runSweep(
    due.map((doc) => doc.ref),
    (ref) => expire(ref, now),
    (id) => `Could not expire the request ${id}`,
  );
  return { expired: done, failed };
}

/**
 * Declines one request if it still has no offer and its first day has come at [now], in one
 * transaction. The check is made again because the lender may have answered since the query.
 *
 * @param rentalRef the rental to check.
 * @param now the current time.
 * @returns true if the rental was declined, false if there was nothing to do.
 */
export async function expireRequest(rentalRef: DocumentReference, now: Date): Promise<boolean> {
  return rentalRef.firestore.runTransaction(async (tx) => {
    const rental = (await tx.get(rentalRef)).data();
    if (rental?.status !== REQUESTED || !isUnansweredAt(rental, now)) {
      return false;
    }
    const release = await readDeclineRelease(tx, rentalRef, rental);
    decline(tx, rentalRef, "Request expired · no offer sent", null, release);
    return true;
  });
}

/**
 * Declines every request of [listingId] whose days are no longer all inside the listing's
 * availability window, once its owner moved or shortened it (an accepted rental always stays
 * inside, see firestore.rules). Each request is declined in its own transaction, which reads the
 * listing and the request again, so a request answered meanwhile, or a window changed back, is
 * left alone. A failure is logged and does not stop the others.
 *
 * @returns how many requests were declined and how many could not be.
 */
export async function declineRequestsOutsideWindow(
  db: Firestore,
  listingId: string,
): Promise<SweepCounts> {
  const requests = await db
    .collection(RENTALS)
    .where("listingId", "==", listingId)
    .where("status", "==", REQUESTED)
    .get();
  return runSweep(
    requests.docs.map((doc) => doc.ref),
    (ref) => declineIfOutsideWindow(db.collection(LISTINGS).doc(listingId), ref),
    (id) => `Could not decline the request ${id} outside its listing's window`,
  );
}

/** Declines [rentalRef] if it is still a request whose days leave [listingRef]'s window. */
async function declineIfOutsideWindow(
  listingRef: DocumentReference,
  rentalRef: DocumentReference,
): Promise<boolean> {
  return rentalRef.firestore.runTransaction(async (tx) => {
    const listing = (await tx.get(listingRef)).data();
    const rental = (await tx.get(rentalRef)).data();
    if (rental?.status !== REQUESTED || !listing || !isOutsideWindow(rental, listing)) {
      return false;
    }
    const release = await readDeclineRelease(tx, rentalRef, rental);
    decline(tx, rentalRef, "Dates no longer available · request declined", rental.ownerId, release);
    return true;
  });
}

/** True if a day of [rental] is outside [listing]'s window; nothing invalid is ever outside. */
function isOutsideWindow(rental: DocumentData, listing: DocumentData): boolean {
  const days = [rental.startDate, rental.endDate, listing.availableFrom, listing.availableTo];
  if (!days.every(isDateString)) return false;
  return rental.startDate < listing.availableFrom || rental.endDate > listing.availableTo;
}

/** True if [rental] has no offer and its first day has come at [now]; invalid dates never come. */
function isUnansweredAt(rental: DocumentData, now: Date): boolean {
  return (
    !rental.offer &&
    isDateString(rental.startDate) &&
    firstDayStart(rental.startDate) <= now.getTime()
  );
}

/**
 * The acceptance by [callerId]: reads the listing, the addresses, the other requests and the
 * wallets (the borrower's, and those of the declined requests whose price goes back), then writes
 * it all, holding the deposit last.
 */
async function accept(
  tx: Transaction,
  rentalRef: DocumentReference,
  rental: DocumentData,
  offer: StoredOffer,
  callerId: string,
): Promise<void> {
  const dates = requireDates(rental);
  const db = rentalRef.firestore;

  const listing = await requireFreeListing(tx, rentalRef, rental, dates);

  const addresses = (await tx.get(addressesRef(rentalRef))).data();
  if (!addresses) {
    throw new RequestError("internal", "The addresses of this offer are missing.");
  }

  // Equality filters only, so no composite index is needed; the date check is done here.
  const pending = await tx.get(
    db
      .collection(RENTALS)
      .where("listingId", "==", rental.listingId)
      .where("status", "==", REQUESTED),
  );
  const overlapping = pending.docs.filter(
    (doc) => doc.id !== rentalRef.id && overlapsRequest(doc, dates),
  );

  // The borrower pays, whoever accepts. The amount is the offer's: `deposit` is set only below.
  const borrowerId = requirePerson(rental.borrowerId, "borrower");
  if (!isValidDeposit(offer.amount)) {
    throw new RequestError("internal", "The offer has no valid deposit.");
  }
  // Every wallet this acceptance moves, read once. This rental's own borrower may also have one of
  // the overlapping requests (dates next to these, inside the buffer).
  const wallets = new Map<string, Wallet>([[borrowerId, await readWallet(tx, db, borrowerId)]]);
  const releases = await readDeclineReleases(tx, overlapping, wallets);
  // Checked on the balance once those prices are back, which is the balance the hold is written on.
  const wallet = wallets.get(borrowerId) as Wallet;
  requireFunds(wallet, offer.amount);

  tx.delete(addressesRef(rentalRef));
  // The QR codes of both handovers (docs/ARCHITECTURE.md, "Handover"): the pickup's, which the
  // lender shows, and the return's, which the borrower shows. The return's is made now too, so
  // the borrower's phone can keep a copy before the return, in case it is offline then.
  const pickupCodeFields = writeNewHandoverCode(tx, rentalRef, "PICKUP");
  const returnCodeFields = writeNewHandoverCode(tx, rentalRef, "RETURN");
  writeWithSystemMessage(
    tx,
    rentalRef,
    `Accepted · ${offer.amount} PP deposit`,
    {
      status: "ACCEPTED",
      deposit: offer.amount,
      pickupAddress: addresses.pickup,
      returnAddress: addresses.dropOff,
      ...pickupCodeFields,
      ...returnCodeFields,
      offer: FieldValue.delete(),
    },
    callerId,
  );
  // The other requests have the same lender. A lender accepting a counteroffer declines them
  // themselves; a borrower accepting takes no part in them, so for the lender they are news.
  const decliner = callerId === rental.ownerId ? callerId : null;
  // The whole list, sorted, rather than arrayUnion, which appends: the Security Rules read only its
  // last range to lock the listing.
  tx.update(listing.ref, { bookedRanges: withBooking(listing.get("bookedRanges"), dates) });
  declineAll(tx, overlapping, releases, "Dates booked · request declined", decliner);
  // No hasTransaction read: a REQUESTED rental cannot have its deposit row yet. Written last, on
  // the balances after the releases above, so it keeps them when this borrower's price went back.
  writeDepositHold(tx, db, borrowerId, wallet, offer.amount, rentalRef.id, listingTitleOf(rental));
}

/**
 * Read step of a decline: the rental's held price, if any is left to give back (see
 * `readPriceRelease`), and the borrower's balances once it is.
 *
 * @throws RequestError `internal` when the held price is broken or `heldForRentals` does not cover
 *   it; nothing is written then.
 */
async function readDeclineRelease(
  tx: Transaction,
  rentalRef: DocumentReference,
  rental: DocumentData,
): Promise<DeclineRelease | null> {
  const db = rentalRef.firestore;
  const release = await readPriceRelease(tx, db, rentalRef.id, rental);
  if (!release) return null;
  return { release, wallet: releasePrice(await readWallet(tx, db, release.borrowerId), release) };
}

/**
 * Read step of declining several [requests] at once: each one's held price, by rental id. One
 * borrower may have several of them, so each price is given back on the balances left by the ones
 * before it. [wallets] holds the balances this transaction already read, and receives the new ones.
 *
 * @throws RequestError `internal`, as readDeclineRelease; nothing is written then.
 */
export async function readDeclineReleases(
  tx: Transaction,
  requests: QueryDocumentSnapshot[],
  wallets: Map<string, Wallet>,
): Promise<Map<string, DeclineRelease>> {
  const releases = new Map<string, DeclineRelease>();
  for (const doc of requests) {
    const db = doc.ref.firestore;
    const release = await readPriceRelease(tx, db, doc.id, doc.data());
    if (!release) continue;
    const before =
      wallets.get(release.borrowerId) ?? (await readWallet(tx, db, release.borrowerId));
    const wallet = releasePrice(before, release);
    wallets.set(release.borrowerId, wallet);
    releases.set(doc.id, { release, wallet });
  }
  return releases;
}

/** Declines each of [requests] (see decline), with its release read by readDeclineReleases. */
export function declineAll(
  tx: Transaction,
  requests: QueryDocumentSnapshot[],
  releases: Map<string, DeclineRelease>,
  text: string,
  actorId: string | null,
): void {
  for (const doc of requests) {
    decline(tx, doc.ref, text, actorId, releases.get(doc.id) ?? null);
  }
}

/**
 * Ends a negotiation with no rental: DECLINED, with no offer and no addresses left, and [text] in
 * the chat, seen by [actorId] (see writeWithSystemMessage). The price held at request goes back to
 * the borrower in the same transaction, from [release] (null when there is nothing to give back).
 * Runs inside the caller's transaction, after its reads, [release]'s included.
 */
function decline(
  tx: Transaction,
  rentalRef: DocumentReference,
  text: string,
  actorId: string | null,
  release: DeclineRelease | null,
): void {
  if (release) writePriceRelease(tx, rentalRef.firestore, release.release, release.wallet);
  tx.delete(addressesRef(rentalRef));
  writeWithSystemMessage(
    tx,
    rentalRef,
    text,
    { status: DECLINED, offer: FieldValue.delete() },
    actorId,
  );
}

/**
 * Updates the rental with [fields], and adds [text] to its chat as a SYSTEM message. [actorId] is
 * the participant whose action this message reports: their read time is set to the message's, as
 * when they send a message, so the chat list shows no red dot for their own action. It is null
 * when the message is news for both participants: a scheduled job, a deadline that passed, or
 * another rental's acceptance. It has no default, so each caller says who acted. [messageId] gives
 * the message a fixed id: messages written in one transaction share their `sentAt`, and a chat
 * query ordered by `sentAt` sorts them by id then. Without it, the id is random.
 */
export function writeWithSystemMessage(
  tx: Transaction,
  rentalRef: DocumentReference,
  text: string,
  fields: DocumentData,
  actorId: string | null,
  messageId?: string,
): void {
  tx.update(rentalRef, {
    ...fields,
    lastMessage: text,
    lastMessageAt: FieldValue.serverTimestamp(),
    ...(actorId ? { [`lastReadAt.${actorId}`]: FieldValue.serverTimestamp() } : {}),
  });
  const messages = rentalRef.collection("messages");
  tx.set(messageId ? messages.doc(messageId) : messages.doc(), {
    senderId: "",
    text,
    sentAt: FieldValue.serverTimestamp(),
    type: "SYSTEM",
  });
}

function addressesRef(rentalRef: DocumentReference): DocumentReference {
  return rentalRef.collection("private").doc("addresses");
}

/** The data of a REQUESTED rental, or a refusal. */
function requireRequest(snapshot: DocumentSnapshot): DocumentData {
  const rental = snapshot.data();
  if (!rental) {
    throw new RequestError("not-found", "This rental does not exist.");
  }
  if (rental.status !== REQUESTED) {
    throw new RequestError("failed-precondition", "This request was already answered.");
  }
  return rental;
}

/** Same as [requireRequest], but a caller who takes no part in the rental is refused first. */
async function requireAnswerableRental(
  tx: Transaction,
  rentalRef: DocumentReference,
  callerId: string,
): Promise<DocumentData> {
  const snapshot = await tx.get(rentalRef);
  const isParticipant =
    callerId === snapshot.get("ownerId") || callerId === snapshot.get("borrowerId");
  if (snapshot.exists && !isParticipant) {
    throw new RequestError("permission-denied", "Only the two participants can answer an offer.");
  }
  return requireRequest(snapshot);
}

function requireLender(rental: DocumentData, callerId: string): void {
  if (rental.ownerId !== callerId) {
    throw new RequestError("permission-denied", "Only the lender can do this.");
  }
}

/** The rental's dates, or a refusal if they are invalid. */
function requireDates(rental: DocumentData): DateRange {
  const dates = readRange({ start: rental.startDate, end: rental.endDate });
  if (!dates) {
    throw new RequestError("internal", "The rental has no valid dates.");
  }
  return dates;
}

/**
 * The listing of [rental], or a refusal if it is gone, [dates] conflict with a booking or they
 * leave its availability window.
 */
async function requireFreeListing(
  tx: Transaction,
  rentalRef: DocumentReference,
  rental: DocumentData,
  dates: DateRange,
): Promise<DocumentSnapshot> {
  const listingRef = rentalRef.firestore.collection(LISTINGS).doc(rental.listingId);
  const listing = await tx.get(listingRef);
  if (!listing.exists) {
    throw new RequestError("not-found", "The listing of this rental does not exist.");
  }
  const booked = bookedRanges(listing.get("bookedRanges")).some((range) => conflicts(range, dates));
  // The owner may have moved the window since the request; declineRequestsOutsideWindow may not
  // have declined it yet.
  if (booked || isOutsideWindow(rental, listing.data() ?? {})) {
    throw new RequestError("failed-precondition", "These dates are no longer free.");
  }
  return listing;
}

/** True once [offer] can no longer be accepted, and `expireOffers` may decline its rental. */
function isExpired(offer: StoredOffer, now: Date): boolean {
  return offer.expiresAt.toMillis() <= now.getTime();
}

/** The offer that [callerId] may answer at [now], or a refusal. */
function requireLiveOffer(rental: DocumentData, callerId: string, now: Date): StoredOffer {
  const offer = rental.offer as StoredOffer | undefined;
  if (!offer) {
    throw new RequestError("failed-precondition", "No offer is waiting for an answer.");
  }
  if (offer.authorId === callerId) {
    throw new RequestError("permission-denied", "You cannot answer your own offer.");
  }
  if (isExpired(offer, now)) {
    throw new RequestError("failed-precondition", "This offer has expired.");
  }
  return offer;
}

/** True if a stored request's dates conflict with [dates], buffer days included. */
function overlapsRequest(doc: QueryDocumentSnapshot, dates: DateRange): boolean {
  const range = readRange({ start: doc.get("startDate"), end: doc.get("endDate") });
  return range !== null && conflicts(range, dates);
}
