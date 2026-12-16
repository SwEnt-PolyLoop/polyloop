// Made with Claude.

import { initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { ADMIN_REVIEW } from "./disputeRules";
import { DISPUTES } from "../shared/firestoreNames";

/** The name the last stage of a dispute was stored under while a court ruling was planned. */
export const LEGACY_COURT = "COURT";

/**
 * One-off rename: moves every dispute stored in the `COURT` stage to `ADMIN_REVIEW`, the stage's
 * name since an admin decides the split instead of a court (docs/adr/0003). Only `stage` changes;
 * the other fields are kept, and disputes in another stage are not written. Without it, the app
 * cannot read those disputes, as it refuses an unknown stage. Returns the number of disputes
 * renamed; a second run renames none, as the Functions no longer write `COURT`.
 *
 * Run it against the project once the Functions that write `ADMIN_REVIEW` are deployed. In
 * functions/: `npm run build`, then `node lib/dispute/renameCourtStage.js`, with
 * GOOGLE_CLOUD_PROJECT set to the project id and GOOGLE_APPLICATION_CREDENTIALS to a service
 * account key of the project (never committed).
 */
export async function renameCourtStage(db: Firestore): Promise<number> {
  const inCourt = await db.collection(DISPUTES).where("stage", "==", LEGACY_COURT).get();
  await Promise.all(inCourt.docs.map((dispute) => dispute.ref.update({ stage: ADMIN_REVIEW })));
  return inCourt.size;
}

// Run from the command line only, never when imported (by the tests).
if (require.main === module) {
  initializeApp();
  renameCourtStage(getFirestore()).then(
    (renamed) => console.log(`Moved ${renamed} dispute(s) from COURT to ADMIN_REVIEW.`),
    (error) => {
      console.error(error);
      process.exitCode = 1;
    },
  );
}
