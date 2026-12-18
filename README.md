<!-- Edited with Claude. -->

# PolyLoop

Students often spend money they don't have on things they'll barely use: a tent for one trip, a suit for one gala, a calculator for one exam. Meanwhile, those same items sit idle in dorm rooms nearby.

PolyLoop is a peer-to-peer rental app where students rent out their unused belongings and borrow what they need for exactly as long as they need it, from sports gear and bikes to cameras, instruments, and formal wear.

Our insight is that students need access, not ownership, and that trust is the real barrier to sharing. PolyLoop solves this with verified student profiles, in-app payments, and a deposit that's automatically released upon return.

We target budget-conscious university students:

- Léa, 20, an exchange student who needs a bike for one semester but won't buy one she'll leave behind
- Marco, 23, who wants to earn rent money from the camera and snowboard he rarely uses
- Sofia, 18, a first-year who needs a graphing calculator for exams without blowing her budget

PolyLoop turns every campus into a shared closet.

PolyLoop was built by a team of 7 for EPFL's Software Enterprise course (SwEnt), from September to December 2026. It is an Android app in Kotlin and Jetpack Compose. Firebase is its backend, and Cloud Functions hold the server logic.

**The project is finished.** Development ended with the course in December 2026. The [latest release](https://github.com/SwEnt-PolyLoop/polyloop/releases/latest) holds the final app, and the end of the next section lists what was left out.

## What the app does

A rental goes through these steps:

1. **Request.** A borrower picks the days on a listing and sends a request. The rental price is held from their wallet.
2. **Deposit negotiation.** The lender offers a deposit and gives the pickup and return addresses. The borrower accepts, declines or counters once, and the lender answers a counteroffer. Accepting holds the deposit.
3. **Pickup.** Both people take condition photos, and the borrower scans the lender's QR code. The scan proves they met, and pays the lender. A rental nobody picks up is cancelled once the pickup day and the day after it are over: the lender is paid the rental price, and the deposit goes back to the borrower.
4. **Return.** Both take photos again, and the lender scans the borrower's code, from the last day on, or earlier if the lender accepts an early return. The lender then has 48 hours to check the item: "Item is fine" gives the deposit back, less any late fees, and "Flag damage" opens a dispute. Without an answer, the rental closes as if the item were fine.
5. **Dispute.** The two people propose splits of the deposit. If they don't agree within 30 days, or one of them escalates sooner, Gemini proposes a split from the condition photos. If either person rejects it, an admin decides from the photos, and that decision is final.
6. **Review.** Once the rental closes, or the item is counted as lost, each person rates the other from 1 to 5 stars.

The app's epics, as on the [Scrum board](https://github.com/orgs/SwEnt-PolyLoop/projects/1):

| Epic | What the app does |
| --- | --- |
| Profile and account | Sign-up with a verified `@epfl.ch` email, a profile with a photo taken in the app, editing it, resetting and changing the password |
| Listings | Putting an item up for rent with 3 to 10 photos taken in the app, a price per day, the item's value, the days it is available and the addresses, with real addresses suggested while typing. Editing, unpublishing or deleting it, with at most 10 listings per person |
| Find items nearby | Browse as a list sorted by distance, or as a map with pins on approximate areas. Search, and filters on category, dates and distance, which can be hidden |
| Rentals | Requests, My rentals, Rental detail, cancelling until the day before pickup, and the automatic cancel of a rental whose item isn't back from the previous rental or that nobody picks up |
| Deposit negotiation | The lender's offer, one counteroffer, accepting or declining, offers that expire |
| Messaging | One chat per rental from the request on, with the offer card, a message for each step and unread dots |
| Wallet | PolyPoints (1 CHF = 1 PP), 120 PP to start, simulated recharges, and a history of every payment and hold |
| Handover | Condition photos and QR scans at pickup and return, early returns, and the lender's check within 48 hours of the return |
| Late returns | Each late day takes the price per day + 2 PP from the deposit. After 3 days the item is lost, the rest of the deposit goes to the lender, and the listing is unpublished |
| Disputes | Direct settlement, Gemini's proposal, and the admin's decision on the Admin review screen |
| Reviews and trust | Stars for the other person once a rental closes or the item is lost, shown on profiles and as the lender's rating on a listing |
| Offline | See below |

**Offline.** Current rentals, the items you lend, your own listings, the wallet and recent chats stay readable from Firestore's cache, under an offline banner. Condition photos and the pickup scan go into a local upload queue (WorkManager), which sends them once the phone is back online, even after the app was closed or the phone restarted. A photo still waiting shows a "Not synced" badge. Browsing, requesting, recharging, answering offers and sending messages need a connection, and are disabled offline. The pickup and return days follow the server's clock, which the phone keeps counting offline, so changing the phone's date cannot open a handover early.

**Sensors.** Every photo is taken with the in-app camera (CameraX), never picked from the gallery: listing photos, condition photos and the profile photo. QR codes are scanned with the ML Kit code scanner. The phone's coarse location gives the distances on Browse.

**Cloud services.** Firebase Auth, Firestore, Cloud Storage and Cloud Functions; Google Maps Platform (the Maps SDK and the Places SDK in the app, the Geocoding API from the Functions); Gemini on Vertex AI, from the Functions.

**Not built.** Push notifications and the deadline reminders, condition photos taken mid-rental, and the return scan offline (the pickup scan works offline). `docs/ARCHITECTURE.md` lists the questions left open under "Not decided yet", such as how a borrower contests a missed pickup that the lender caused, or what happens when a lost item comes back.

## Designs 
[Figma mockups, page M3](https://www.figma.com/design/zIY3U7Iz20RxrVlxwa0fzB/SwEnt-PolyLoop?node-id=914-260): the current design, which the app follows. Earlier milestones keep their own pages in the same file: M1 (“Page 1”) and M2.

## Download
The APK of the final version is published under [GitHub Releases](https://github.com/SwEnt-PolyLoop/polyloop/releases/latest). Pushing a `v*` tag on `main` (for example `v1.0.2`) runs `.github/workflows/apk.yml`, builds the APK, and attaches it to the release for that tag (tags with a `-`, such as `v1.0.0-rc1`, are published as prereleases). Running the workflow by hand builds an APK without publishing it.

## Architecture

![PolyLoop architecture: the screens, their ViewModels, the repositories, Firebase, the Cloud Functions and the external services](docs/architecture/polyloop_architecture.png)

The diagram shows `main` on 17 Dec 2026, the app's final state. Its editable source is the [SVG](docs/architecture/polyloop_architecture.svg). Three files hold the details. They are the source of truth, so if this README disagrees with them, they are right:

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md): the layers, the repositories and which ViewModel uses which, every Cloud Function, the Firestore schema, the Security Rules, and the product rules (money, booking, handover, late returns, disputes).
- [`docs/SCREENS.md`](docs/SCREENS.md): what each screen shows and lets the user do.
- [`AGENTS.md`](AGENTS.md): the rules every contributor follows, human or AI agent: the rules that must never be broken, the architecture rules, the definition of done and the test conventions.

[`GLOSSARY.md`](GLOSSARY.md) fixes the words we use for the domain. [`docs/adr/`](docs/adr/) holds one file per decision the team agreed on.

### Layers

PolyLoop follows MVVM, with no domain layer. Paths under `ui/` and `model/` are in `app/src/main/java/com/swent/polyloop/`.

| Layer | What it holds | Where |
| --- | --- | --- |
| UI | 15 Compose screens and the navigation drawer, in a single activity with Navigation Compose | `ui/<screen>/`; `ui/components/` for the composables several screens share, `ui/navigation/`, `ui/theme/` |
| ViewModels | One per screen, plus `DrawerViewModel` for the drawer. Each exposes its screen's state as one `uiState: StateFlow` and calls the repositories it needs through their interfaces | `ui/<screen>/` |
| Data | 10 repositories, one per type of data, plus `ServerClock` (today's date by the server's clock) and the local upload queue (WorkManager, which sends photos and QR scans taken offline) | `model/<feature>/` |
| Backend | Firebase Auth, Firestore, Cloud Storage and Cloud Functions. The app uses the Maps SDK and the Places SDK; the Functions call the Geocoding API and Gemini on Vertex AI | `functions/`, `firestore.rules`, `storage.rules` |

Three rules shape the code:

- **The app expresses intent, Cloud Functions decide.** The app writes only what it owns: listings, profiles, messages and photos. Rental status, held amounts, deposits, wallet balances and dispute outcomes change only in Cloud Functions, and the Security Rules refuse client writes to them.
- **ViewModels never import Firebase.** They depend on repository interfaces, so their tests use fakes (`Fake<Name>Repository`) rather than Firebase. Firebase, the phone's position and its network status are read only in `model/`.
- **Dependencies come through constructors.** `RepositoryProvider` creates one instance of each repository for the whole app, and each ViewModel gets its repositories through a `ViewModelProvider.Factory`. There is no DI framework.

`AGENTS.md` lists the other rules that must never be broken, such as photos from the in-app camera only, chats and exact addresses visible only to a rental's two participants, and what stays usable offline.

### Repositories

| Repository | What it covers |
| --- | --- |
| `AuthRepository` | Sign-up, log-in, email verification, resetting and changing the password, the admin claim |
| `ProfileRepository` | Profiles, profile photos, reviews |
| `ListingRepository` | Listings, their photos and booked days, the limit of 10 listings, deleting a listing |
| `RentalRepository` | Requests, the deposit negotiation, a rental's status, cancelling, early returns, the server's time |
| `ChatRepository` | One conversation per rental, and its unread dot |
| `HandoverRepository` | Condition photos, the QR codes and scans at pickup and return, the lender's return check |
| `DisputeRepository` | Disputes: split proposals, the LLM proposal, the admin's decision |
| `WalletRepository` | The balance, the history and recharges, in PolyPoints |
| `LocationRepository` | The phone's position, for the distances on Browse, and the addresses suggested while typing (Places SDK) |
| `ConnectivityRepository` | Whether the phone is online, for the offline banner and the actions disabled offline |

### Cloud Functions

The server logic is a separate TypeScript project in `functions/`. It runs on Node 22 with `firebase-functions` v2, in the region `europe-west1`, and is tested with Jest. `src/index.ts` exports its 33 functions, which are grouped by feature, one folder per feature in `src/`:

| Folder | Functions |
| --- | --- |
| `rental` | `requestRental`, `cancelRental`; scheduled: `autoCancelRentals` (hourly), `chargeLateFees` (midnight and 1 a.m. in Zurich) |
| `negotiation` | `makeOffer`, `respondToOffer`, `declineRequest`; scheduled: `expireOffers` (hourly); trigger: `declineRequestsOutsideWindow` |
| `handover` | `confirmHandover`, `confirmReturnOk`, `acceptEarlyReturn`; scheduled: `closeUncheckedReturns` (hourly) |
| `dispute` | `openDispute`, `proposeSplit`, `acceptSplit`, `escalateDispute`, `acceptLlmProposal`, `rejectLlmProposal`, `retryLlmProposal`, `applyAdminDecision`, `getAdminReviews`; scheduled: `escalateDisputes` (hourly); trigger: `draftLlmProposal` (asks Gemini for a split) |
| `wallet` | `reserveDeposit`, `payLender`, `rechargeWallet`; trigger: `createWalletOnProfile` |
| `listing` | `deleteListing`; trigger: `geocodeListingAddresses` |
| `profile` | scheduled: `deleteExpiredSignUpsEvery5Minutes` |
| `review` | `submitReview` |
| `shared` | `serverToday`, and the helpers several features use |

The app calls them only from its repositories. `docs/ARCHITECTURE.md` describes each one: who may call it, what it checks, what it writes and how it fails. Their tests are in `functions/test/`, in the same folders (see [Tests](#tests)), and deploying them is described in [Deploying the Cloud Functions](#deploying-the-cloud-functions).

### Repository layout

```
polyloop/
├── app/
│   ├── google-services.json        Firebase config, not in git (see Setup)
│   └── src/
│       ├── main/java/com/swent/polyloop/
│       │   ├── MainActivity.kt         the single activity
│       │   ├── PolyLoopApp.kt          the navigation graph, inside the drawer and the top bar
│       │   ├── model/
│       │   │   ├── <feature>/          data classes, the repository's interface and implementation,
│       │   │   │                       and, for most features, its fake
│       │   │   ├── firestore/          Firestore helpers the repositories share
│       │   │   └── RepositoryProvider.kt   one instance of each repository
│       │   ├── ui/
│       │   │   ├── <screen>/           a screen and its ViewModel
│       │   │   ├── components/         composables several screens share
│       │   │   ├── navigation/         routes, the drawer, the top bar, LeaveGuard
│       │   │   └── theme/              colours, type and theme
│       │   └── resources/C.kt          test tags
│       ├── main/res/                   strings.xml, dimensions, icons
│       ├── test/                       unit tests, mirroring the source packages
│       └── androidTest/                Compose and repository tests, Security Rules (rules/),
│                                       end-to-end tests (e2e/), FirebaseEmulator (utils/)
├── functions/                      Cloud Functions: src/<feature>/, and their tests in test/<feature>/
├── firestore.rules, storage.rules  Security Rules
├── firebase.json, .firebaserc      the Firebase project and the emulators' ports
├── docs/                           ARCHITECTURE.md, SCREENS.md, adr/, architecture/ (the diagram),
│                                   agents/ (the issue tracker and the domain docs, for agents)
├── .github/                        CI (workflows/ci.yml), Build APK (workflows/apk.yml)
├── gradle/libs.versions.toml       dependency versions
└── AGENTS.md, CLAUDE.md, GLOSSARY.md
```

## Setup

### Prerequisites

- **JDK 21**, as on CI. Gradle runs on it, and the Firestore emulator needs Java 21 or later.
- **Android Studio** with the Android SDK. The app compiles against API 37 (`compileSdk`) and runs on Android 9 (API 28) and later.
- **An Android emulator** (an AVD with a Google APIs system image). CI uses API 34, the app's `targetSdk`.
- **Node 22** and the **Firebase CLI** (`npm install -g firebase-tools`; CI uses version 15), for the Cloud Functions and the Firebase emulators.
- **Access to the Firebase project** `polyloop-97543`, to download `google-services.json`. Ask a teammate who manages the project to add you.

### Get the code

```
git clone https://github.com/SwEnt-PolyLoop/polyloop.git
cd polyloop
```

### google-services.json

The app finds the Firebase project through `app/google-services.json`, and the build fails without it. The file is not in git. Download it from the [Firebase console](https://console.firebase.google.com/): in the project `polyloop-97543`, open Project settings, then the Android app `com.swent.polyloop` under "Your apps". Save it as `app/google-services.json`.

`.gitignore` already ignores it. Never commit it, nor its base64 copy (`base64_google_services.txt`). CI writes the file from the `GOOGLE_SERVICES` secret, which holds its base64 (`.github/actions/google-services`).

The app you run from Android Studio talks to the real Firebase project. Only the tests use the local emulators (see [Tests](#tests)).

### Google Maps key

The maps use the Maps SDK for Android, and the address suggestions of Create listing and Review request use the Places SDK for Android, with the same API key. The key stays out of git: put it in `local.properties` (already ignored), as `MAPS_API_KEY=<your key>`. Without it the app still builds and the tests pass, but the maps show no tiles and no address is suggested. This is how CI builds the app.

To get a key, once, in the project's Google Cloud console (the same project as Firebase): enable the **Maps SDK for Android** and **Places API (New)**, then create an API key restricted to Android apps (if the key also lists the APIs it may call, add Places API (New) to them), with the package `com.swent.polyloop` and the SHA-1 of your debug certificate (shown by `./gradlew signingReport`). Each teammate adds their own SHA-1 to the key.

The **Build APK** workflow (`.github/workflows/apk.yml`) reads two repository secrets, so its APK shows the maps: `MAPS_API_KEY`, the key, and `DEBUG_KEYSTORE`, a debug keystore encoded in base64, so that every run signs with the same certificate. Its SHA-1 must be on the key too. Without these secrets, manual runs still build an APK with a warning (whose maps show no tiles), while `v*` tag builds fail so no broken release is published.

### Build and run

Open the project in Android Studio and run the `app` configuration on the emulator. Or, from the command line, with the emulator running:

```
./gradlew installDebug    # builds the debug app and installs it on the emulator
./gradlew assembleDebug   # only builds the APK, in app/build/outputs/apk/debug/
```

On Windows, use `gradlew.bat` instead of `./gradlew`. Signing up needs a real `@epfl.ch` address, since the account must be verified from the email it receives.

## Tests

| Tests | Where | Command | Needs |
| --- | --- | --- | --- |
| Unit tests: ViewModels with fake repositories, and Robolectric tests | `app/src/test` | `./gradlew check` | Nothing else |
| Instrumented tests: Compose screens, repositories, Security Rules, end to end | `app/src/androidTest` | `./gradlew connectedCheck` | An Android emulator and the Firebase emulators |
| Cloud Functions tests | `functions/test` | `firebase emulators:exec --only firestore "npm test"`, in `functions/` | The Firestore emulator |

### Before pushing

The [definition of done](AGENTS.md#definition-of-done) asks for all of these, and CI runs them too:

```
./gradlew ktfmtFormat         # formats the Kotlin code
./gradlew ktfmtCheck check    # formatting, build, lint and unit tests
```

Then the instrumented tests, with an Android emulator running and the Cloud Functions built (see below):

```
firebase emulators:exec --only auth,firestore,storage,functions "./gradlew connectedCheck jacocoTestReport"
```

`jacocoTestReport` writes the coverage of the tests run before it to `app/build/reports/jacoco/jacocoTestReport/html/index.html`. CI sends the same report to SonarCloud, which asks for at least 80% coverage on new code.

A change to the Cloud Functions also passes these, in `functions/`:

```
npm run lint                                          # type-checks the code
firebase emulators:exec --only firestore "npm test"   # runs the Jest tests on the Firestore emulator
```

The Functions tests that read and write Firestore refuse to run without the emulator, so they never touch the real project. External APIs (Geocoding, Gemini) are faked, so no key is needed.

### Firebase emulator (local testing)

Tests that need Firebase run against the **Firebase Emulator Suite**, a local, in-memory copy of Auth, Firestore, Cloud Storage and the Cloud Functions. They never touch the real project, and all data is wiped when the emulators stop.

1. Install the Firebase CLI once: `npm install -g firebase-tools` (the Firestore emulator needs Java 21+).
2. Build the Cloud Functions once, and again after each change to them: in `functions/`, `npm ci` then `npm run build` (Node 22). The Functions emulator runs the compiled code in `functions/lib`.
3. Start the emulators from the repo root: `firebase emulators:start --only auth,firestore,storage,functions`. Ports are in `firebase.json`: Auth 9099, Firestore 8080, Storage 9199, Functions 5001. The tests that call Cloud Functions or wait for a trigger fail at their start without the Functions emulator: the end-to-end tests that extend `EndToEndTestBase`, `DisputeRepositoryFirestoreEmulatorTest`, and `ListingRepositoryFirestoreEmulatorTest`, which waits for the `geocodeListingAddresses` trigger. The other tests (the Security Rules, the other repositories, `AppStartEndToEndTest`) need only Auth, Firestore and Storage, so they run without `functions/` built. The Functions emulator's triggers run on the test data too: `createWalletOnProfile` gives each test profile a wallet, and `geocodeListingAddresses` runs on the listings a test publishes, where it fails for lack of an API key and changes nothing.
4. Open the Emulator UI at http://localhost:4000 to see the test users, documents and uploaded files.
5. With an Android emulator running, run the instrumented tests: `./gradlew connectedCheck`.

Or start the emulators, run the tests and stop them in one command, as CI does: `firebase emulators:exec --only auth,firestore,storage,functions "./gradlew connectedCheck"`. On Windows, if `emulators:exec` cannot find `gradlew.bat`, give its absolute path in the command.

Rules for tests:

- A test that uses Firebase must call `FirebaseEmulator.connect()` first (in `app/src/androidTest/.../utils/FirebaseEmulator.kt`). Without it, the test talks to the **real** project. If the emulators are not running, `connect()` fails the test with a message saying how to start them.
- Use a new email for each test (e.g. `test-<random>@epfl.ch`) so leftover accounts never interfere.
- The emulators enforce `firestore.rules` and `storage.rules`, as listed in `firebase.json` (see "Security rules" in `docs/ARCHITECTURE.md`). Every read, write and upload needs a verified @epfl.ch account, so a test signs one in first with `FirebaseEmulator.signUpVerified()`. Test data that belongs to another user, which the rules refuse, is written with `FirebaseEmulator.createDocumentAsAdmin`, which skips them.
- The emulators are reached at `10.0.2.2`, which only works from the Android emulator, not from a physical phone.

[`AGENTS.md`](AGENTS.md#tests) gives the test conventions: where each test goes, how to name it, test tags, and fakes rather than mocks.

## Deploying the Cloud Functions

`firebase deploy --only functions` deploys them, which needs the project's Blaze plan.

Before the first deploy of `geocodeListingAddresses`, once, in the project's Google Cloud console: enable the **Geocoding API**, create an API key restricted to it, and set a budget alert on the billing account. Then store the key with `firebase functions:secrets:set GEOCODING_API_KEY` and deploy with `firebase deploy --only functions`.

Gemini needs no key, as the Functions call Vertex AI with their service account. Its one-time setup is under "Vertex AI" in `docs/ARCHITECTURE.md`.

Three files in `functions/src/` are not deployed: `listing/sortBookedRanges.ts`, `profile/deleteProfileEmails.ts` and `dispute/renameCourtStage.ts` are one-off scripts that fix data stored by older versions, run by hand after the deploy that needed them. Each file says how to run it. A new Firebase project holds no such data and does not need them.

## Contributing

This is how the team built PolyLoop until the end of the course, and anyone who picks the project up follows the same rules. [`AGENTS.md`](AGENTS.md) holds the full rules, for humans and AI agents alike, and the [wiki's Home page](https://github.com/SwEnt-PolyLoop/polyloop/wiki) the team's process. Here is the short version.

### From issue to merge

1. **Issue.** Every change starts from a GitHub issue, tracked on the [PolyLoop Scrum Board](https://github.com/orgs/SwEnt-PolyLoop/projects/1). A task has its context, its goal, its acceptance criteria as checkboxes, and an estimate in hours in its title. When you close a task, fill in its `Actual Time` (see [`docs/agents/issue-tracker.md`](docs/agents/issue-tracker.md)).
2. **Branch.** Use one branch per issue, named `<type>/<issue>-<short-description>` in lowercase, e.g. `feat/664-browse-distance-filter`. The types are those of the commits: `feat`, `fix`, `refactor`, `test`, `docs`, `build`, `chore`.
3. **Commits.** Follow [Conventional Commits](https://www.conventionalcommits.org/): `feat:`, `fix:`, `refactor:`, `test:`, `chore:`, `build:`, `style:` or `docs:`, then an imperative subject of at most 72 characters, with a body when the subject is not enough. Stage only the files you changed, never with `git add .` or `git add -A`, so `local.properties` and `google-services.json` stay out.
4. **Pull request.** Each PR is one bounded, reviewable change, tied to one issue, with `Closes #<N>` in its description. Aim for under about 800 changed lines, and split larger work. Say what changed, why, and how you tested it, with screenshots for UI changes, compared with their Figma frame. New code comes with tests. A change to the architecture or a product rule also updates `docs/ARCHITECTURE.md`, `docs/SCREENS.md`, the diagram and, if a rule changes, `AGENTS.md`, in the same PR.
5. **CI.** [`ci.yml`](.github/workflows/ci.yml) runs on every PR to `main` and every push to it: Checks (ktfmt, build, lint, unit tests), the instrumented tests in two shards on an API 34 emulator, and the Cloud Functions job. Then the CI job sends the coverage to SonarCloud, whose Quality Gate needs at least 80% coverage on new code and a Security rating of A. Sonar counts every changed line as new code, so touch only what you need. Never lower a threshold, add a Sonar exclusion, disable a test or use `--no-verify` to get green.
6. **Review and merge.** `main` is protected: it needs CI green and one approving review, and a new push dismisses the approvals already given. Reviewers answer within 24 hours on weekdays, read the whole diff, and start their comments with `Important:`, `Question:`, `Suggestion:` or `Nitpick:`. The author merges once the PR is approved and green, which closes the issue.

### How Figma and the diagram drive development

- **The UI is drawn first.** A UI change starts on the Figma page M3. Its issue names the frames its acceptance criteria follow, and when a frame does not exist yet, drawing it comes first (e.g. #577, #728). `docs/SCREENS.md` names the frame of the screen states it describes (e.g. "Figma frame 13.03-overdue"), and the PR compares its screenshots with that frame. When building shows that a frame is wrong, the frame is fixed too (e.g. #590), so Figma always shows what the app shows. The page's note "M3 · what changed" lists every change since M2.
- **The architecture is agreed first.** A new ViewModel or repository is agreed with the team before it is written, and so is any Cloud Function not yet listed in `docs/ARCHITECTURE.md`. The PR that changes the architecture also updates `docs/ARCHITECTURE.md`, `docs/SCREENS.md` and the diagram, so the diagram always shows `main` (e.g. #802).

### Ask first, and never do

- Ask the team before changing dependencies or versions, `.github/workflows/ci.yml`, the Security Rules or the Firestore data model, and before adding a ViewModel or a repository.
- Never commit `google-services.json`, `local.properties`, keystores or tokens, and never force-push to `main`.

### AI use

We built PolyLoop with coding agents (Claude Code), and always said so. Agents read `AGENTS.md` (`CLAUDE.md` imports it), and they make no design or technical decision on their own: when the docs don't say, they ask.

- A file an agent created starts with the comment `Made with Claude.`, and a file it changed with `Edited with Claude.` (`//` in Kotlin and TypeScript, `<!-- -->` in XML and Markdown, `#` in YAML).
- Every text an agent writes or helps write on GitHub (PR descriptions, reviews and each of their inline comments, issues and comments) ends with the line `🤖 Co-authored by [Claude Code](https://claude.com/claude-code)`.
- A commit an agent helped write may end with the trailer `Co-authored-by: Claude <noreply@anthropic.com>`, and has no "generated with" line.
- You own every line you submit, so review an agent's diff as if you wrote it. "The agent wrote it" is not a defence.

The wiki's [Agentic pipeline](https://github.com/SwEnt-PolyLoop/polyloop/wiki/Agentic-pipeline) page walks through the whole loop, and lists what to check before merging.

## Wiki

The [wiki](https://github.com/SwEnt-PolyLoop/polyloop/wiki) holds what is not about the code:

- [Home](https://github.com/SwEnt-PolyLoop/polyloop/wiki): how the team works, with code reviews, merges and conflicts, branch names, stand-ups, the time budget, the Scrum roles, the releases, and the design and architecture links of each milestone.
- [Agentic pipeline](https://github.com/SwEnt-PolyLoop/polyloop/wiki/Agentic-pipeline): the coding agents we use, the issue → branch → PR → review loop, and how AI use is disclosed.
- The hard parts, explained: the [money flow](https://github.com/SwEnt-PolyLoop/polyloop/wiki/Money-flow) of a rental, the [scheduled jobs](https://github.com/SwEnt-PolyLoop/polyloop/wiki/Scheduled-jobs), [disputes](https://github.com/SwEnt-PolyLoop/polyloop/wiki/Disputes), [offline mode and sync](https://github.com/SwEnt-PolyLoop/polyloop/wiki/Offline-and-sync), the [end-to-end tests](https://github.com/SwEnt-PolyLoop/polyloop/wiki/End-to-end-tests), and [what we found difficult](https://github.com/SwEnt-PolyLoop/polyloop/wiki/What-we-found-difficult).
