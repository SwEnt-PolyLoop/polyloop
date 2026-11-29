// Made with Claude.

import { isLostAt } from "../src/lostItem";

describe("isLostAt", () => {
  it("is not lost on late day 3, up to midnight in Zurich in winter", () => {
    expect(isLostAt("2026-11-10", new Date("2026-11-13T22:59:00Z"))).toBe(false);
  });

  it("is lost from midnight in Zurich on late day 4 in winter, still the day before in UTC", () => {
    expect(isLostAt("2026-11-10", new Date("2026-11-13T23:00:00Z"))).toBe(true);
  });

  it("is lost from midnight in Zurich on late day 4 in summer", () => {
    expect(isLostAt("2026-07-10", new Date("2026-07-13T21:59:00Z"))).toBe(false);
    expect(isLostAt("2026-07-10", new Date("2026-07-13T22:00:00Z"))).toBe(true);
  });

  it("stays lost on later days", () => {
    expect(isLostAt("2026-11-10", new Date("2026-11-20T12:00:00Z"))).toBe(true);
  });
});
