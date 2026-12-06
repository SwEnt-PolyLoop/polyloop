// Made with Claude.

import { Timestamp } from "firebase-admin/firestore";

/** How far a server timestamp may stray from the test's own clock. */
const CLOCK_SLACK_MS = 5000;

/**
 * Checks that [value] is a Timestamp between [before], taken just before the call, and now. The
 * tests pass a `now` far from the real time, so this also proves the date is not taken from it.
 */
export function expectServerTimeSince(value: unknown, before: number): void {
  expect(value).toBeInstanceOf(Timestamp);
  const millis = (value as Timestamp).toMillis();
  expect(millis).toBeGreaterThanOrEqual(before - CLOCK_SLACK_MS);
  expect(millis).toBeLessThanOrEqual(Date.now() + CLOCK_SLACK_MS);
}
