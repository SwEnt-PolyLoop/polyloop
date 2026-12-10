<!-- Edited with Claude. -->
# AGENTS.md

Durable rules for any AI agent (and human) working in this repository. Read this before acting.

## The app

**PolyLoop** is a peer-to-peer rental app for EPFL students (`com.swent.polyloop`): students rent out unused belongings and borrow what they need, protected by verified profiles, an in-app wallet (PolyPoints) and a refundable deposit. EPFL SwEnt course project, team of 7, 10 weeks.

- Android, Kotlin, Jetpack Compose, Material 3. minSdk 28.
- Backend is Firebase: Auth (email/password, verified `@epfl.ch` only), Firestore, Cloud Storage (photos), Cloud Functions (trusted logic; Gemini for dispute proposals), Cloud Messaging.
- Rental flow: request (rental price reserved) -> lender offers a deposit and gives the addresses -> borrower accepts, declines or counters once -> lender answers a counteroffer -> accepted (deposit reserved) -> pickup: condition photos + QR scan -> return: condition photos + QR scan -> lender confirms or flags damage -> direct settlement (auto-escalates after 30 days) -> Gemini proposes a split -> if either party rejects it, an admin decides the split from the condition photos. Late items are lost after a 3-day grace period.

Before writing any code, read `docs/ARCHITECTURE.md` and `docs/SCREENS.md`. They are the source of truth for the architecture, the product rules and every screen.

Diagram: [`docs/architecture/polyloop_architecture.png`](docs/architecture/polyloop_architecture.png) (its editable source: [`polyloop_architecture.svg`](docs/architecture/polyloop_architecture.svg)).

## Rules for agents

1. **Do not make design or technical decisions on your own.** If something you need is not in `docs/`, or the docs are ambiguous, stop and ask. The "Not decided yet" list in ARCHITECTURE.md names known gaps.
2. **Respect the layers.** Each screen (Compose) only talks to its own ViewModel. ViewModels call the repositories they need directly; they never call each other, and there is no domain/use-case layer.
3. **One ViewModel per screen, one repository per feature.** There are 15 screens, each with its own ViewModel (plus DrawerViewModel for the navigation drawer shared by every screen), and 10 repositories, one per type of data (Auth, Profile, Listing, Rental, Chat, Handover, Dispute, Wallet, Location, Connectivity). `docs/ARCHITECTURE.md` lists the repositories each ViewModel uses; keep that list up to date. Do not create new ViewModels or repositories without asking.
4. **If the architecture changes**, update `docs/ARCHITECTURE.md`, `docs/SCREENS.md`, the diagram and, if a rule changes, this file in the same pull request as the code.

## Rules that must never be broken

- **Rental status, reserved amounts, deposits, wallet balances and dispute outcomes change only in Cloud Functions.** The client never writes them, and the Firestore Security Rules block it.
- The EPFL domain and email verification are enforced in the Security Rules too, not only in the app.
- A rental's chat and exact pickup location are visible only to its two participants, and the location only once the rental is accepted. Browsing shows approximate areas only.
- A listing can be edited, unpublished or deleted only by its owner. While a rental of it is accepted, active, overdue, returned or disputed, it cannot be deleted, and an edit must keep every booked day inside its availability window.
- All photos (listing and condition photos) come only from the in-app camera, never from the gallery.
- Offline mode: current rentals, lent items, own listings, the wallet and recent chats stay readable; photos and QR scans are stored in the local upload queue and synced later; show the offline banner; disable browsing, recharging, payments and messaging while offline.

## Architecture rules

- Keep the **MVVM** separation. **ViewModels never import Firebase** or a repository implementation; they depend on repository interfaces. Firebase lives only in the `model/` repositories (and the local upload queue). The same goes for every data source: GPS and network status are read only through LocationRepository and ConnectivityRepository.
- **UI state.** Each ViewModel exposes its screen state through one `uiState: StateFlow<…UiState>` (several only for unrelated data). Screens collect it with `collectAsStateWithLifecycle()` and send user actions as method calls. Don't send one-off events from a ViewModel to the UI: handle them in the ViewModel and update the state.
- **Coroutines and flows between layers.** Repositories expose `suspend` functions for one-shot calls and `Flow` for data that changes over time; ViewModels call them from `viewModelScope`.
- **Dependency injection by constructor.** Repositories and ViewModels receive their dependencies as constructor parameters (with production defaults), ViewModels through a `ViewModelProvider.Factory`. No DI framework.
- `model/` holds data and repositories (one folder per feature, the shared Firestore helpers in `model/firestore/`), `ui/` holds screens and their ViewModels (one folder per screen), `ui/components/` the composables shared by several screens, `ui/theme/` the theme, and `resources/C.kt` the test tags. The Cloud Functions are a separate TypeScript project in `functions/`: their code in `functions/src/`, their tests in `functions/test/` (see Tests).
- User-facing text goes in `strings.xml`, not hardcoded in composables.
- Do not edit generated code.

## Definition of done

- The feature matches the acceptance criteria of its GitHub issue.
- **All new code comes with tests.**
- Run before pushing: `./gradlew ktfmtFormat`, then `./gradlew ktfmtCheck` and `./gradlew check`.
- UI and instrumented tests must pass `./gradlew connectedCheck jacocoTestReport` with an Android emulator running (CI uses API 34) and the Firebase emulators started with `--only auth,firestore,storage,functions`, the Cloud Functions built first (see "Firebase emulator" in README.md).
- A change to the Cloud Functions also passes, in `functions/`, `npm run lint` and `firebase emulators:exec --only firestore "npm test"`.
- CI must be green, including the **SonarCloud Quality Gate**: at least 80% coverage on new code and Security rating A. Sonar treats every changed line as new code, even formatting or import changes, so touch only what you need.
- CI (`.github/workflows/ci.yml`) runs on every PR to `main` and every push to it: the Cloud Functions job, Checks (ktfmt, build, lint, unit tests), the instrumented tests in two shards, then CI, which builds the coverage report and sends it to SonarCloud. `main` needs CI green and one approving review, and a new push dismisses the approvals already given.

## Tests

- Unit tests go in `app/src/test`, instrumented and Compose tests in `app/src/androidTest`. Mirror the source package and name the file `<Thing>Test.kt`.
- Compose tests use `v2.createComposeRule()` with `@get:Rule val composeTestRule`, find nodes by test tag (constants in `resources/C.kt`, object `C.Tag`) and use descriptive camelCase names like `displayHasCorrectDefaultValue`.
- Changes to Firestore or Storage Security Rules come with tests.
- A test that uses Firebase runs on the emulators and calls `FirebaseEmulator.connect()` first (`app/src/androidTest/.../utils/FirebaseEmulator.kt`); without it, it talks to the real project. End-to-end tests live in `app/src/androidTest/.../e2e/` and drive the real app on the emulators, as a user would; most extend `EndToEndTestBase`, which signs up a new account for each test and deletes what it wrote afterwards.
- ViewModel tests use fake repositories (`Fake<Name>Repository`, implementing the repository interface), not mocks. Mocks are only for APIs we don't own, such as Firebase in repository tests.
- Fakes shared by unit tests, Compose tests and previews live in `main`, next to their interface (e.g. `model/profile/FakeProfileRepository`), because `androidTest` cannot see `app/src/test`. The app itself never uses them.
- Cloud Functions code is grouped by feature, one folder per feature in `functions/src/` (`shared/` holds what several features use); only `index.ts` stays at its top. Their tests go in the same folder under `functions/test/` (`functions/test/<feature>/<thing>.test.ts`, importing the code from `../../src/<feature>/`), never in `functions/src/`, and the fixtures several tests share in `functions/test/fixtures/`. They run on the Firestore emulator (`firebase emulators:exec --only firestore "npm test"` in `functions/`), and external APIs such as Geocoding are faked, never called.

## How to work

- One **bounded, reviewable** change per PR, tied to one GitHub issue. Read the issue first (`gh issue view <N>`) and put `Closes #<N>` in the PR description. If the change sprawls across unrelated files, split it.
- Branch names: `<type>/<issue>-<short-description>`, e.g. `chore/26-cleanup-template-leftovers`.
- Commits follow Conventional Commits: `feat:`, `fix:`, `refactor:`, `test:`, `chore:`, `build:`, `style:`, `docs:`, then an imperative subject of at most 72 characters. Add a body when the subject is not enough.
- **AI use on GitHub**: every text an agent posts on GitHub (PR descriptions, reviews and each of their inline comments, issues and comments) ends with one short line saying it was co-authored by Claude: `🤖 Co-authored by [Claude Code](https://claude.com/claude-code)`. A commit an agent helped write may end with a `Co-authored-by: Claude <noreply@anthropic.com>` trailer, which a squash merge keeps; no "generated with" line.
- Stage only the files you changed; never `git add .` or `git add -A` (it can pull in local config like `local.properties`).
- Read failing tests and CI logs carefully and iterate until everything passes.

## Never do, ask first

- **Never** commit `google-services.json`, tokens, keystores or `local.properties`. CI reads the secrets `GOOGLE_SERVICES` and `SONAR_TOKEN`; the Build APK workflow also reads `MAPS_API_KEY` and `DEBUG_KEYSTORE`.
- **Never** lower coverage thresholds, add Sonar exclusions, disable lint or tests, use `--no-verify`, or force-push to `main` just to get green.
- **Ask first** before changing dependencies or versions, `.github/workflows/ci.yml`, Security Rules, or the Firestore data model.

## Your role (for the human)

You provide the goal, the context, the acceptance criteria and the permissions. The agent plans, acts and observes. **You review the diff, and you own every line you submit.** "The agent wrote it" is not a defence.

## Agent docs

### Issue tracker

Issues live in GitHub Issues for `SwEnt-PolyLoop/polyloop`, used through the `gh` CLI, and are tracked on the PolyLoop Scrum Board (org project 1). See `docs/agents/issue-tracker.md` for the commands and the board's rules (fields, Actual Time, closing user stories).

### Domain docs

Single-context: `GLOSSARY.md` at the repo root (the agreed terms) and `docs/adr/` (one file per decision), alongside `docs/ARCHITECTURE.md` and `docs/SCREENS.md`. See `docs/agents/domain.md`, which also says where the rules of each core concept live (rental statuses, late fees, lost items, reviews, disputes).

### Team process

The wiki holds what is not about the code: reviews, merges, branch names, stand-ups and the time budget on its Home page, and the whole agent workflow, from the issue to the merge, on its "Agentic pipeline" page.
