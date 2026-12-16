// Made with Claude.

import { initializeApp } from "firebase-admin/app";
import { FieldValue, Firestore, getFirestore } from "firebase-admin/firestore";
import { USERS } from "../shared/firestoreNames";

/**
 * One-off cleanup for #623: deletes the `email` field from every profile (`users/{uid}`). Every
 * verified user can read every profile, so the email stored there by older app versions was
 * readable by anyone; nothing reads it, as Firebase Auth keeps its own copy. The other fields are
 * kept, and profiles without an email are not written. Returns the number of profiles cleaned; a
 * second run cleans none, unless an older app version created a profile with an email meanwhile.
 *
 * Run it against the project after the app update is out. In functions/: `npm run build`, then
 * `node lib/profile/deleteProfileEmails.js`, with GOOGLE_CLOUD_PROJECT set to the project id and
 * GOOGLE_APPLICATION_CREDENTIALS to a service account key of the project (never committed).
 */
export async function deleteProfileEmails(db: Firestore): Promise<number> {
  const profiles = await db.collection(USERS).get();
  const withEmail = profiles.docs.filter((profile) => profile.get("email") !== undefined);
  await Promise.all(withEmail.map((profile) => profile.ref.update({ email: FieldValue.delete() })));
  return withEmail.length;
}

// Run from the command line only, never when imported (by the tests).
if (require.main === module) {
  initializeApp();
  deleteProfileEmails(getFirestore()).then(
    (cleaned) => console.log(`Deleted the email of ${cleaned} profile(s).`),
    (error) => {
      console.error(error);
      process.exitCode = 1;
    },
  );
}
