// Made with Claude.

import {
  MAX_DEPOSIT,
  RequestError,
  conflicts,
  firstDayStart,
  isDateString,
  offerExpiry,
  isValidDeposit,
  listingTitleOf,
  parseDeposit,
  parseOfferAnswer,
  parseOfferInput,
  parseRentalId,
  readRange,
  requirePerson,
  requireVerifiedEpfl,
  sortedRanges,
  withBooking,
} from "../../src/shared/rentalRules";

/** Runs [fn] and returns the RequestError code it throws, or "other" for any other error. */
function errorCode(fn: () => unknown): string | null {
  try {
    fn();
    return null;
  } catch (error) {
    return error instanceof RequestError ? error.code : "other";
  }
}

describe("conflicts (buffer day included)", () => {
  const booked = { start: "2026-11-10", end: "2026-11-12" };

  it("is true for an overlapping range", () => {
    expect(conflicts(booked, { start: "2026-11-11", end: "2026-11-15" })).toBe(true);
  });

  it("is true for a range that starts on the buffer day after the booking", () => {
    expect(conflicts(booked, { start: "2026-11-13", end: "2026-11-15" })).toBe(true);
  });

  it("is true for a range that ends on the buffer day before the booking", () => {
    expect(conflicts(booked, { start: "2026-11-07", end: "2026-11-09" })).toBe(true);
  });

  it("is false with one free day between the two rentals", () => {
    expect(conflicts(booked, { start: "2026-11-14", end: "2026-11-15" })).toBe(false);
    expect(conflicts(booked, { start: "2026-11-06", end: "2026-11-08" })).toBe(false);
  });

  it("is true for a range inside the booking", () => {
    expect(conflicts(booked, { start: "2026-11-11", end: "2026-11-11" })).toBe(true);
  });

  it("counts month and year boundaries as consecutive days", () => {
    const newYear = { start: "2026-12-31", end: "2026-12-31" };
    expect(conflicts(newYear, { start: "2027-01-01", end: "2027-01-02" })).toBe(true);
    expect(conflicts(newYear, { start: "2027-01-02", end: "2027-01-03" })).toBe(false);
  });
});

describe("isDateString", () => {
  it("accepts a real calendar date", () => {
    expect(isDateString("2026-02-28")).toBe(true);
  });

  it("refuses a wrong format or an impossible date", () => {
    expect(isDateString("2026-2-28")).toBe(false);
    expect(isDateString("2026-02-30")).toBe(false);
    expect(isDateString(20261128)).toBe(false);
  });
});

describe("readRange", () => {
  it("returns a valid stored range", () => {
    expect(readRange({ start: "2026-11-10", end: "2026-11-12" })).toEqual({
      start: "2026-11-10",
      end: "2026-11-12",
    });
  });

  it("refuses a range that ends before it starts or is malformed", () => {
    expect(readRange({ start: "2026-11-12", end: "2026-11-10" })).toBeNull();
    expect(readRange({ start: "2026-11-10" })).toBeNull();
    expect(readRange("2026-11-10")).toBeNull();
  });
});

describe("sortedRanges", () => {
  const november = { start: "2026-11-20", end: "2026-11-22" };
  const december = { start: "2026-12-01", end: "2026-12-03" };

  it("sorts the valid ranges by last day and leaves out malformed entries", () => {
    expect(sortedRanges([december, "malformed", november])).toEqual([november, december]);
  });

  it("is empty for a listing with no list at all", () => {
    expect(sortedRanges(undefined)).toEqual([]);
  });

  it("puts an extended range that runs past the next booking after it, so it ends last", () => {
    const extended = { start: "2026-11-20", end: "2026-12-05" };

    expect(sortedRanges([extended, december])).toEqual([december, extended]);
  });

  it("sorts ranges ending on the same day by first day", () => {
    const extended = { start: "2026-11-20", end: "2026-12-03" };

    expect(sortedRanges([december, extended])).toEqual([extended, december]);
  });
});

describe("withBooking", () => {
  const december = { start: "2026-12-01", end: "2026-12-03" };
  const january = { start: "2027-01-10", end: "2027-01-12" };

  it("adds the first booking of a listing with none, or with no list at all", () => {
    expect(withBooking([], december)).toEqual([december]);
    expect(withBooking(undefined, december)).toEqual([december]);
  });

  it("puts a booking that starts earlier before the later ones, so the last one ends last", () => {
    const november = { start: "2026-11-20", end: "2026-11-22" };

    expect(withBooking([december, january], november)).toEqual([november, december, january]);
    expect(withBooking([november, january], december)).toEqual([november, december, january]);
    expect(withBooking([november, december], january)).toEqual([november, december, january]);
  });

  it("sorts a list stored out of order, and leaves out malformed entries", () => {
    const november = { start: "2026-11-20", end: "2026-11-22" };

    expect(withBooking([january, "malformed", november], december)).toEqual([
      november,
      december,
      january,
    ]);
  });
});

describe("offerExpiry", () => {
  const now = new Date("2026-11-04T10:00:00Z");

  it("is one week later when the rental starts after that", () => {
    expect(offerExpiry(now, "2026-12-01")).toEqual(new Date("2026-11-11T10:00:00Z"));
  });

  it("is the rental's first day when that comes sooner", () => {
    expect(offerExpiry(now, "2026-11-08")).toEqual(new Date("2026-11-07T23:00:00Z"));
  });
});

describe("firstDayStart", () => {
  it("is midnight in Zurich, 23:00 UTC the day before, in winter", () => {
    expect(firstDayStart("2026-12-01")).toBe(Date.parse("2026-11-30T23:00:00Z"));
  });

  it("is midnight in Zurich, 22:00 UTC the day before, in summer", () => {
    expect(firstDayStart("2026-07-01")).toBe(Date.parse("2026-06-30T22:00:00Z"));
  });

  it("uses winter time on the day summer time starts", () => {
    expect(firstDayStart("2026-03-29")).toBe(Date.parse("2026-03-28T23:00:00Z"));
  });

  it("uses summer time on the day summer time ends", () => {
    expect(firstDayStart("2026-10-25")).toBe(Date.parse("2026-10-24T22:00:00Z"));
  });
});

describe("isValidDeposit", () => {
  it("accepts a whole amount from 1 to the cap", () => {
    expect(isValidDeposit(1)).toBe(true);
    expect(isValidDeposit(MAX_DEPOSIT)).toBe(true);
  });

  it("refuses anything else", () => {
    for (const deposit of [0, -5, 2.5, MAX_DEPOSIT + 1, "50", null, undefined]) {
      expect(isValidDeposit(deposit)).toBe(false);
    }
  });
});

describe("parseDeposit", () => {
  it("accepts a whole amount from 1 to the cap", () => {
    expect(parseDeposit(1)).toBe(1);
    expect(parseDeposit(MAX_DEPOSIT)).toBe(MAX_DEPOSIT);
  });

  it("refuses anything else", () => {
    for (const deposit of [0, -5, 2.5, MAX_DEPOSIT + 1, "50", null, undefined]) {
      expect(errorCode(() => parseDeposit(deposit))).toBe("invalid-argument");
    }
  });
});

describe("parseOfferInput", () => {
  const valid = {
    rentalId: "r1",
    deposit: 50,
    pickupAddress: "  Route Cantonale 1  ",
    returnAddress: "Rue de Lausanne 10",
  };

  it("returns the input, with the addresses trimmed", () => {
    expect(parseOfferInput(valid)).toEqual({
      rentalId: "r1",
      deposit: 50,
      pickupAddress: "Route Cantonale 1",
      returnAddress: "Rue de Lausanne 10",
    });
  });

  it("refuses a wrong deposit, a blank address or rental id, or no input", () => {
    for (const data of [
      { ...valid, deposit: 0 },
      { ...valid, pickupAddress: "   " },
      { ...valid, returnAddress: undefined },
      { ...valid, rentalId: "" },
      undefined,
    ]) {
      expect(errorCode(() => parseOfferInput(data))).toBe("invalid-argument");
    }
  });
});

describe("parseOfferAnswer", () => {
  it("reads ACCEPT and DECLINE without a deposit", () => {
    expect(parseOfferAnswer({ rentalId: "r1", action: "ACCEPT" })).toEqual({
      rentalId: "r1",
      action: "ACCEPT",
    });
    expect(parseOfferAnswer({ rentalId: "r1", action: "DECLINE", deposit: 5 })).toEqual({
      rentalId: "r1",
      action: "DECLINE",
    });
  });

  it("reads COUNTER with its deposit", () => {
    expect(parseOfferAnswer({ rentalId: "r1", action: "COUNTER", deposit: 40 })).toEqual({
      rentalId: "r1",
      action: "COUNTER",
      deposit: 40,
    });
  });

  it("refuses COUNTER without a valid deposit, an unknown action, or no rental id", () => {
    for (const data of [
      { rentalId: "r1", action: "COUNTER" },
      { rentalId: "r1", action: "NEGOTIATE" },
      { action: "ACCEPT" },
    ]) {
      expect(errorCode(() => parseOfferAnswer(data))).toBe("invalid-argument");
    }
  });
});

describe("parseRentalId", () => {
  it("returns the rental id, or refuses a missing one", () => {
    expect(parseRentalId({ rentalId: "r1" })).toBe("r1");
    expect(errorCode(() => parseRentalId({}))).toBe("invalid-argument");
  });
});

describe("requireVerifiedEpfl", () => {
  it("returns the uid of a verified @epfl.ch account", () => {
    const auth = { uid: "u1", token: { email: "Ana.B@epfl.ch", email_verified: true } };
    expect(requireVerifiedEpfl(auth)).toBe("u1");
  });

  it("refuses a signed-out caller", () => {
    expect(errorCode(() => requireVerifiedEpfl(undefined))).toBe("unauthenticated");
  });

  it("refuses an unverified account or another domain", () => {
    const unverified = { uid: "u1", token: { email: "a@epfl.ch", email_verified: false } };
    const other = { uid: "u1", token: { email: "a@gmail.com", email_verified: true } };
    expect(errorCode(() => requireVerifiedEpfl(unverified))).toBe("permission-denied");
    expect(errorCode(() => requireVerifiedEpfl(other))).toBe("permission-denied");
  });
});

describe("requirePerson", () => {
  it("returns the id of the person", () => {
    expect(requirePerson("user-1", "borrower")).toBe("user-1");
  });

  it("refuses a missing, blank or non-string id with an internal error naming the role", () => {
    for (const value of [undefined, null, "", 42, {}]) {
      expect(errorCode(() => requirePerson(value, "lender"))).toBe("internal");
    }
    expect(() => requirePerson("", "lender")).toThrow("The rental has no lender.");
  });
});

describe("listingTitleOf", () => {
  it("returns the title, or an empty text when the rental has none or a bad one", () => {
    expect(listingTitleOf({ listingTitle: "Camping tent" })).toBe("Camping tent");
    for (const listingTitle of [undefined, null, 42, {}]) {
      expect(listingTitleOf({ listingTitle })).toBe("");
    }
    expect(listingTitleOf({})).toBe("");
  });
});
