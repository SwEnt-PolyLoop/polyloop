// Made with Claude.

/**
 * Pure rules for the deposit negotiation: the buffer-day overlap, the offer expiry, the input checks
 * and the caller checks. No Firestore and no Firebase SDK here, so they are tested without the
 * emulator. A refusal is a RequestError; the callable wrappers turn it into the HttpsError the
 * client gets (see callable.ts).
 */

/** The error codes a refusal can carry; the same names as Firebase's HttpsError codes. */
export type RequestErrorCode =
  | "invalid-argument"
  | "unauthenticated"
  | "permission-denied"
  | "not-found"
  | "already-exists"
  | "failed-precondition"
  | "internal";

/**
 * The reason (`details.reason`) of a refusal because the rental's status changed meanwhile, e.g. it
 * was cancelled, or "Item is fine" was sent first. The app reads it, never the message.
 */
export const RENTAL_CHANGED = "RENTAL_CHANGED";

/**
 * A refused request: a code, a message for the user, and, when the request lost a race, the reason
 * the app reads in `details` (e.g. `{reason: "STAGE_CHANGED"}`, see disputeRules.ts).
 */
export class RequestError extends Error {
  constructor(
    readonly code: RequestErrorCode,
    message: string,
    readonly details?: { reason: string },
  ) {
    super(message);
    this.name = "RequestError";
  }
}

/**
 * The late days that cost a fee: day 1 is the day after `endDate`. Shared by the late fees and the
 * lost items, which start the day after.
 */
export const MAX_LATE_DAYS = 3;

/** The 1-day buffer before and after every booking (ARCHITECTURE.md, "Product rules"). */
export const BUFFER_DAYS = 1;

/** The highest deposit, in PolyPoints: the same cap as a listing price. */
export const MAX_DEPOSIT = 99_999;

/** How long an offer waits for an answer, unless the rental starts sooner. */
export const OFFER_LIFETIME_DAYS = 7;

const MILLISECONDS_PER_DAY = 86_400_000;

/** A stretch of days, both included, as YYYY-MM-DD strings (the format of the rental documents). */
export interface DateRange {
  start: string;
  end: string;
}

/** The fields the lender sends with an offer. */
export interface OfferInput {
  rentalId: string;
  deposit: number;
  pickupAddress: string;
  returnAddress: string;
}

/** An answer to an offer. */
export type OfferAnswer =
  | { rentalId: string; action: "ACCEPT" | "DECLINE" }
  | { rentalId: string; action: "COUNTER"; deposit: number };

/** True for a YYYY-MM-DD string that is a real calendar date. */
export function isDateString(value: unknown): value is string {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const day = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(day.getTime()) && day.toISOString().startsWith(value);
}

/** The day number of a YYYY-MM-DD string, counted from 1970-01-01 (UTC). */
export function dayNumber(date: string): number {
  return Date.parse(`${date}T00:00:00Z`) / MILLISECONDS_PER_DAY;
}

/**
 * True if [a] and [b] cannot both be booked: their days, each widened by the buffer day on both
 * sides, share at least one day. Two rentals that touch only through a buffer day conflict; two
 * rentals with one free day between them do not.
 */
export function conflicts(a: DateRange, b: DateRange): boolean {
  return (
    dayNumber(a.start) - BUFFER_DAYS <= dayNumber(b.end) &&
    dayNumber(b.start) <= dayNumber(a.end) + BUFFER_DAYS
  );
}

/** The valid ranges of a listing's `bookedRanges`; malformed entries are ignored. */
export function bookedRanges(value: unknown): DateRange[] {
  if (!Array.isArray(value)) return [];
  return value.map(readRange).filter((range): range is DateRange => range !== null);
}

/**
 * A listing's `bookedRanges` as Cloud Functions store them: its valid ranges, sorted by last day,
 * then by first day, so the last one ends last; the Security Rules, which cannot loop over a list,
 * read only that one to lock the listing (docs/ARCHITECTURE.md, "Security rules"). Accepted ranges
 * never overlap, but the range of a late rental is extended and can run past the next booking.
 * Malformed entries, ignored everywhere, are left out.
 */
export function sortedRanges(stored: unknown): DateRange[] {
  return bookedRanges(stored).sort(compareRanges);
}

/** The stored order of `bookedRanges`: by last day, then by first day (see [sortedRanges]). */
export function compareRanges(a: DateRange, b: DateRange): number {
  return dayNumber(a.end) - dayNumber(b.end) || dayNumber(a.start) - dayNumber(b.start);
}

/** A listing's `bookedRanges` once [range] is booked too, stored as by [sortedRanges]. */
export function withBooking(stored: unknown, range: DateRange): DateRange[] {
  return sortedRanges([...bookedRanges(stored), range]);
}

/**
 * A listing's `bookedRanges` once the range of one rental ends on [end], stored as by
 * [sortedRanges]. That range is the one starting on [start] and ending on [originalEnd] or later (it
 * may be extended already); accepted ranges never share a first day. Returns null if there is
 * nothing to write: the range is gone, or already ends on [end].
 */
export function withRangeEnd(
  stored: unknown,
  start: string,
  originalEnd: string,
  end: string,
): DateRange[] | null {
  const ranges = bookedRanges(stored);
  const own = ranges.find(
    (range) => range.start === start && dayNumber(range.end) >= dayNumber(originalEnd),
  );
  if (!own || own.end === end) return null;
  return sortedRanges(ranges.map((range) => (range === own ? { start, end } : range)));
}

/**
 * Reads a stored date range (`{start, end}`, as in `bookedRanges`), or returns null if it is not
 * one. A range whose end is before its start is refused too.
 */
export function readRange(value: unknown): DateRange | null {
  if (typeof value !== "object" || value === null) return null;
  const { start, end } = value as Record<string, unknown>;
  if (!isDateString(start) || !isDateString(end)) return null;
  if (dayNumber(end) < dayNumber(start)) return null;
  return { start, end };
}

/**
 * When an offer made at [now] expires: after [OFFER_LIFETIME_DAYS], or at the start of the rental's
 * first day ([startDate], midnight in Zurich) if that comes sooner.
 */
export function offerExpiry(now: Date, startDate: string): Date {
  const afterLifetime = now.getTime() + OFFER_LIFETIME_DAYS * MILLISECONDS_PER_DAY;
  return new Date(Math.min(afterLifetime, firstDayStart(startDate)));
}

// The time in Zurich, part by part. h23 so that midnight reads as 00, not 24.
const zurichClock = new Intl.DateTimeFormat("en-US", {
  timeZone: "Europe/Zurich",
  hourCycle: "h23",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
});

/** How far Zurich's clock is ahead of UTC at [instant], in ms: 1 hour in winter, 2 in summer. */
function zurichOffset(instant: number): number {
  const parts = Object.fromEntries(
    zurichClock.formatToParts(new Date(instant)).map((part) => [part.type, Number(part.value)]),
  );
  const zurichAsUtc = Date.UTC(
    parts.year,
    parts.month - 1,
    parts.day,
    parts.hour,
    parts.minute,
    parts.second,
  );
  return zurichAsUtc - Math.floor(instant / 1000) * 1000;
}

/**
 * The start of the rental's first day [startDate], midnight in Zurich, in epoch ms. Rental dates
 * are Swiss days, as in `serverToday` and the app's `ServerClock`, so the first day starts 1 hour
 * (2 in summer) before midnight UTC.
 */
export function firstDayStart(startDate: string): number {
  const midnightUtc = Date.parse(`${startDate}T00:00:00Z`);
  // Summer time starts and ends between 1 and 3 a.m., never between midnight in Zurich and
  // midnight UTC, so the offset at midnight UTC is the one at midnight in Zurich.
  return midnightUtc - zurichOffset(midnightUtc);
}

/** True for a whole deposit from 1 to [MAX_DEPOSIT]. */
export function isValidDeposit(value: unknown): value is number {
  return typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= MAX_DEPOSIT;
}

/** A whole deposit from 1 to [MAX_DEPOSIT], or an `invalid-argument` error. */
export function parseDeposit(value: unknown): number {
  if (!isValidDeposit(value)) {
    throw new RequestError(
      "invalid-argument",
      `The deposit must be a whole number from 1 to ${MAX_DEPOSIT}.`,
    );
  }
  return value;
}

/**
 * The input of an offer: a rental id, a valid deposit and two non-blank addresses (trimmed). Throws
 * an `invalid-argument` error naming the first field that is wrong.
 */
export function parseOfferInput(data: unknown): OfferInput {
  const fields = asFields(data);
  return {
    rentalId: parseText(fields.rentalId, "rentalId"),
    deposit: parseDeposit(fields.deposit),
    pickupAddress: parseText(fields.pickupAddress, "pickupAddress"),
    returnAddress: parseText(fields.returnAddress, "returnAddress"),
  };
}

/**
 * The input of an answer to an offer: a rental id, an action, and a valid deposit for `COUNTER`
 * only. Throws an `invalid-argument` error if one is wrong.
 */
export function parseOfferAnswer(data: unknown): OfferAnswer {
  const fields = asFields(data);
  const rentalId = parseText(fields.rentalId, "rentalId");
  switch (fields.action) {
    case "ACCEPT":
    case "DECLINE":
      return { rentalId, action: fields.action };
    case "COUNTER":
      return { rentalId, action: "COUNTER", deposit: parseDeposit(fields.deposit) };
    default:
      throw new RequestError("invalid-argument", "The action must be ACCEPT, DECLINE or COUNTER.");
  }
}

/** The input of a decline: only the rental id. */
export function parseRentalId(data: unknown): string {
  return parseText(asFields(data).rentalId, "rentalId");
}

/** A non-blank string, trimmed, or an `invalid-argument` error naming [field]. */
export function parseText(value: unknown, field: string): string {
  const text = typeof value === "string" ? value.trim() : "";
  if (text === "") {
    throw new RequestError("invalid-argument", `${field} is required.`);
  }
  return text;
}

/**
 * Same rule as the Security Rules' `isVerifiedEpfl()`: a signed-in user whose email is verified and
 * ends in @epfl.ch. Returns the user id, or throws `unauthenticated` / `permission-denied`.
 */
export function requireVerifiedEpfl(
  auth: { uid: string; token: Record<string, unknown> } | undefined,
): string {
  if (!auth) {
    throw new RequestError("unauthenticated", "Sign in to negotiate a rental.");
  }
  const email = typeof auth.token.email === "string" ? auth.token.email.toLowerCase() : "";
  if (auth.token.email_verified !== true || !/^[a-z0-9._-]+@epfl\.ch$/.test(email)) {
    throw new RequestError("permission-denied", "Verify your @epfl.ch email to negotiate a rental.");
  }
  return auth.uid;
}

/** The id of the rental's [role] (e.g. "borrower"), or an `internal` error if the rental has none. */
export function requirePerson(value: unknown, role: string): string {
  if (typeof value !== "string" || value === "") {
    throw new RequestError("internal", `The rental has no ${role}.`);
  }
  return value;
}

/** The borrower and the lender of a rental. */
export interface Parties {
  borrowerId: string;
  lenderId: string;
}

/**
 * The rental's borrower and lender, two different valid users, or an `internal` refusal: the
 * rental's data is broken then.
 */
export function requireParties(rental: Record<string, unknown>): Parties {
  const borrowerId = requirePerson(rental.borrowerId, "borrower");
  const lenderId = requirePerson(rental.ownerId, "lender");
  if (borrowerId === lenderId) {
    throw new RequestError("internal", "The rental has the same borrower and lender.");
  }
  return { borrowerId, lenderId };
}

/** The rental's item title, or "" when it has none. */
export function listingTitleOf(rental: Record<string, unknown>): string {
  return typeof rental.listingTitle === "string" ? rental.listingTitle : "";
}

/** The fields of a callable's input, or none if it is not an object. */
export function asFields(data: unknown): Record<string, unknown> {
  return (typeof data === "object" && data !== null ? data : {}) as Record<string, unknown>;
}
