// Made with Claude.

import { randomUUID } from "node:crypto";
import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore } from "firebase-admin/firestore";
import { draftLlmProposal } from "../../src/dispute/llmProposal";
import { AdvisorRequest, SplitAdvisor } from "../../src/dispute/splitAdvisor";

jest.mock("firebase-functions/logger");

// The rest of the draft is tested in llmProposal.test.ts; this file covers the deposit sent.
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

const LENDER = "llm-deposit-lender";
const BORROWER = "llm-deposit-borrower";

describe("the deposit sent to the model", () => {
  it("is what is left after the late fees, the amount the split shares out", async () => {
    const id = randomUUID();
    await db.collection("rentals").doc(id).set({
      listingTitle: "Road bike",
      ownerId: LENDER,
      borrowerId: BORROWER,
      participants: [LENDER, BORROWER],
      status: "DISPUTED",
      deposit: 200,
      lateFees: 30,
      startDate: "2026-11-01",
      endDate: "2026-11-03",
    });
    const before = { stage: "SETTLE", proposals: [], escalatedBy: null, agreedAt: null };
    const after = {
      ...before,
      stage: "LLM_PROPOSAL",
      escalatedBy: LENDER,
      llmProposal: { status: "PENDING", attempt: 1 },
    };
    await db.collection("disputes").doc(id).set(after);
    const requests: AdvisorRequest[] = [];
    const advisor: SplitAdvisor = {
      model: "fake-model",
      async advise(request) {
        requests.push(request);
        return { lenderPercent: 50, reasoning: "A scratch on the frame." };
      },
    };

    await draftLlmProposal(db, id, before, after, { advisor, expired: false });

    const facts = (requests[0].parts[0] as { text: string }).text;
    expect(facts).toContain("Deposit: 170 PP");
  });
});
