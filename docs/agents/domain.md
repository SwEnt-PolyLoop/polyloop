<!-- Made with Claude. -->
# Domain Docs

How agents should use this repo's domain documentation when exploring the codebase.

## Before exploring, read these

- **`GLOSSARY.md`** at the repo root: the agreed words for the domain, and the ones to avoid.
- **`docs/adr/`**: one file per decision the team agreed (`NNNN-<short-title>.md`). Read the ADRs that touch the area you're about to work in.
- **`docs/ARCHITECTURE.md`** and **`docs/SCREENS.md`**: the source of truth for the architecture, the product rules and every screen (see `AGENTS.md`). Treat a conflict with them like an ADR conflict (below).

The repo has a single context: one glossary and one ADR folder for the whole app and its Cloud Functions.

## The domain at a glance

Where each core concept is defined. This list only points at the rules; it does not restate them, so read the section it names before changing the behaviour.

| Concept | In short | Rules |
| --- | --- | --- |
| Rental statuses | `REQUESTED` → `ACCEPTED` → `ACTIVE` → `RETURNED` → `CLOSED`, plus `DECLINED`, `CANCELLED`, `OVERDUE`, `LOST` and `DISPUTED`. Only Cloud Functions change a status. | ARCHITECTURE.md, "Rental statuses" and "Core rule"; `RentalStatus` in `model/rental/Rental.kt` |
| Request and deposit negotiation | A request holds the rental price; the lender offers a deposit and the addresses, the borrower accepts, declines or counters once, the lender answers. An offer expires after a week or on the first day. | GLOSSARY.md (Deposit negotiation, Offer); ARCHITECTURE.md, "Product rules" → "Money" |
| Cancelling | Either party until the day before pickup; a request can be withdrawn at any time; a rental whose item is not back is cancelled on its pickup day. | ARCHITECTURE.md, "Product rules" → "Cancelling" |
| Handover | Condition photos and a QR scan at pickup and at return; then the lender answers "Item is fine" or "Flag damage". | ARCHITECTURE.md, "Product rules" → "Handover" |
| Late fees | From the day after `endDate`, each late day takes the price per day + 2 PP from the deposit and pays it to the lender, for at most 3 days (`chargeLateFees`). | ARCHITECTURE.md, "Product rules" → "Late returns" and "Money" |
| Lost items | An item still not back 3 days after `endDate` is `LOST`, and the rest of the deposit goes to the lender. | ARCHITECTURE.md, "Product rules" → "Late returns" and "Money"; "Not decided yet" (a lost item that comes back) |
| Reviews | 1 to 5 stars, no text, from each participant about the other, once the rental is closed or lost (`submitReview`). | ARCHITECTURE.md, `submitReview` and "Firestore schema"; SCREENS.md, "Profile & reviews" |
| Disputes | Opened when the lender flags damage. Three stages: direct settlement (split proposals, escalates after 30 days), LLM proposal (Gemini, up to 3 attempts), then admin review (an admin decides the split from the condition photos). | GLOSSARY.md (Disputes); ARCHITECTURE.md, "Product rules" → "Disputes" and "Firestore schema" → "Disputes"; `docs/adr/` |
| Wallet and PolyPoints | 1 CHF = 1 PP; `available`, plus amounts held for rentals and deposits. Only Cloud Functions write wallets. | ARCHITECTURE.md, "Product rules" → "Money"; the wiki page "Money flow" |

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name), use the term as defined in `GLOSSARY.md`. Don't drift to synonyms the glossary explicitly avoids.

If the concept you need isn't in the glossary yet, that's a signal: either you're inventing language the project doesn't use (reconsider) or there's a real gap: add the term to `GLOSSARY.md` in the same pull request, so the review agrees on it.

## Flag ADR conflicts

If your output contradicts an existing ADR, surface it explicitly rather than silently overriding:

> _Contradicts ADR-0002 (the LLM proposal ignores the split history), but worth reopening because…_
