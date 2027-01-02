# Development

Commands, what a computer needs, and how a version gets out. "Plan 01, 2.4" and the like point to a working paper that is not published (`architecture.md`, "The plan").

## Commands

The maintainers' builds run through a job queue that their computers share, from inside the worktree. The queue is no part of this repo: elsewhere run what stands in the quotes
by itself. A job that boots no emulator is a build job:

```sh
PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-<worktree> 'scripts/check.sh --lint'
```

- `scripts/check.sh --lint`: the layer rules, the dependency table, licences, source rules, Android lint, every source set of every module
  compiled (`compileAll`: Kotlin itself refuses a module that uses another one's HTTP client), and the tests of `build-logic`,
  with real builds of a small app among them (`:build-logic:appTest`: packaging, signing, R8, Kotlin's opt-in).
  `:app` is compiled with WebView, without ML Kit and Cast; code that needs another switch is compiled by a build with that switch.
  It begins with `scripts/lint-contract.sh`, which takes seconds, needs no Gradle and may run on its own: the slot lines, `contract/`
  against its hashes, the three parity checks, the words and the help ("Words"), and the tests of those tools (`tools/tests/`).
- `scripts/lint-rules.sh`: the source rules and the layer rules alone, which compile no app code. A lane runs it on a build machine before it names a head.
- The other tiers come with the test harness.

`JAVA_HOME` and `ANDROID_HOME` must be set. There is no `local.properties`: the lint fails when one exists.

## Building the app

A build is `<env><Edition><Type>`: `dev` or `prod`, `Full` or `Browser`, `Debug`, `Traffic`, `Benchmark` or `Release`. `prod` has no Traffic and no Benchmark.

```sh
./gradlew :app:assembleDevFullDebug
```

| Switch | Values |
|---|---|
| `plain.mlkit`, `plain.cast` | `false` in `gradle.properties`; `true` adds the closed libraries of ML Kit or Cast |
| `plain.referrerSpike` | `true` adds the Play install referrer to a `browser` build, for its spike alone |
| `plain.phone` | `true` signs `dev…Benchmark` with the Dev key, for a phone that has Plain Dev |
| `plain.uitests` | the build that `:uitests` tests: `debug` (without it), `benchmark` for the classes with `@Measured`, or `traffic` |
| `plain.releaseTests` | `true` runs the tests on a phone against the release build of a library ("Tests on an emulator") |
| `plain.trafficFixture` | `true` puts one good and one bad caller of each kind into the `traffic` build, under an app id of its own, to prove the traffic session on (`testing.md`) |
| `plain.profile` | `true` leaves R8 out of `benchmark`, so that a profile is recorded with the names of the source ("The Baseline Profile") |
| `plain.withoutTiming` | `true` leaves out the unit tests of a time limit (`@Tag("timing")`): the mutant runs do (`testing.md`) |
| `plain.walkSeeds` | How many random walks `StoredWindowsWalkTests`, `KeyCustodyWalkTests` and `AccountLifeWalkTests` take; without it the number of every run. For `EveryWordTests` see docs/testing.md |
| `plain.tabOrders` | How many events of a tab `TabFileOrders` puts into every order, from each of its bare starts: 3 without it. Whoever changes `TabFile`, `TabHistory`, `TabStates` or `TabStateFiles` takes 4 on the final head |
| `plain.eventOrders` | How many events `EnginePoolTests` plays in every order, for what lies over a page that is not drawn; without it 3. Whoever changes `PageCover`, `PageSlot` or what puts a view before the eyes takes 5 once, on the final head |
| `plain.loadOrders` | Of how many pairs of loads `LoadWayTests` takes one, with all its orders; without it 17, and other pairs each day. Each release takes 1, and so does whoever changes `LoadWay`, once, on the final head |
| `plain.fuzz` | The long run of the made files of `:engine:import`: so many texts for the JSON tests, a 20th or a 40th of it for each other reader. Without it a short run (`testing.md`) |
| `plain.pages` | How many pages of history `HistorySearchTests` counts with what a search reads, and prints it; without it a small number, and only the limit is checked |
| `plain.blocker` | Not needed: every build finds the content blocker's files by itself ("The content blocker's Rust"). A folder made by `engine/content-blocking/rust/build.sh` is taken instead. `none` makes a debug build that blocks nothing and says so in its log (`Plain`); every other build refuses it |
| `plain.blockerMadeOn` | `linux` for the workflow of Google Play, which builds the blocker's files itself; without it every build but debug takes a Mac's |
| `plain.versionName`, `plain.versionCode` | the coming version; the workflow of Google Play passes the real number |
| `plain.playEdition` | `Browser` or `Full`: what goes to Google Play. No build reads it, only the workflow |

**Signing.** Debug, Traffic, Benchmark and Preview use the machine's own debug key. `dev…Release` needs the Dev key, which is never in the repo: the four `PLAIN_DEV_…` lines of `scripts/local.env.example`, in the environment (`source` the file first). The last one is the key's fingerprint; another key and a debug key are refused, and the finished APK is checked. No key exists yet, so such a build fails and says so. `prod…Release` comes out unsigned: it is signed outside Gradle (`scripts/play-sign.sh`). Only `prod…Release` makes a bundle; every other `bundle…` task is refused.

**Preview.** `:app:assembleDevBrowserPreview` is for looking at Plain on a phone while there is no Dev key: the code of `devBrowserRelease`, held to the same look for test code, with the id `com.plainbrowser.app.dev.preview` and the name "Plain Preview". It stands beside Plain Dev and the test scripts do not meet it. Its version ends in `-preview-not-for-release`; it makes no bundle and is never uploaded. `scripts/preview-phone.py` tries it on a phone, also beside another phone script.

**What a build may hold.** `verifyComposition<Build>` runs inside every release, preview, benchmark and traffic build. It adds up the lists in `build-logic/composition/`: `<edition>-mlkit-<on|off>.txt`, plus `cast.txt` and `referrer-spike.txt` when their switch is on. A line is `group:artifact`, `:module`, `file:<name>` for a JAR or AAR from a folder, or `native:<name>.so`. A missing list fails the build. Each app has its answers in `assets/composition.json`.

## The Baseline Profile

`app/src/main/baselineProfiles/` holds two lists of code that Android compiles when Plain is installed: `baseline-prof.txt`, and `startup-prof.txt`, by which R8 also puts the code of a start into
the first DEX file. Android's plugin packs them by itself. They are made, never edited:

```sh
./gradlew --no-watch-fs -Pplain.profile=true :app:assembleDevBrowserBenchmark :baselineprofile:assembleDevBrowserBenchmark
mkdir -p carry/profile      # app.apk and drives.apk
scripts/avd-set.sh --run phone:37.2 scripts/profile.sh carry/profile      # a job of the queue
cp carry/profile/*-prof.txt app/src/main/baselineProfiles/
```

- **A step that builds an interaction of plan 01, 2.13, adds its drive:** a test in `Drives.kt` of `:baselineprofile` with the name that `drives.tsv` gives it, and records again. The lint fails when a
  step of that table is done and has no drive.
- **On each release branch** both are recorded again and committed.
- **Without the profile a measurement fails** (`Journeys`). The libraries bring profiles of their own, so the test asks Android for a method of Plain.
- **Installing on a phone:** `adb install` compiles nothing (`verify`). As the store does it: `profgen extractProfile --apk app.apk --output-dex-metadata app.dm --profile-format v0_1_5_s`, then
  `adb install-multiple app.apk app.dm`. `dumpsys package dexopt` must say `speed-profile` and `install-dm`.

## Google Play

`.github/workflows/play.yml` builds and uploads, on GitHub's machines. **Uploads are off until the switch below is on.**

| Job | Holds | What it does |
|---|---|---|
| plan | a read-only token | Ship, nothing to ship, switched off, or stop with the reason (`scripts/lib/play_rules.py`) |
| build | nothing | The blocker's files, the unsigned bundle, and a look into it (`scripts/lib/play_bundle.py`) |
| upload | the upload key in its signing step; the way to Google | Looks into the bundle again, signs (`scripts/play-sign.sh`) and uploads (`scripts/lib/play_upload.py`). It compiles nothing |
| record | a token that can write to the repository | The tag on the commit: `play/test/<number>` from `dev`, `play/store/<number>` from a release |

- **Which app:** `plain.playEdition` in `gradle.properties`. `Browser` is for the test tracks until Messages is ready. Production takes `Full` alone, and `Full` goes nowhere without `plain.mlkit=true`. Both have the id `com.plainbrowser.android`.
- **The number** (`versionCode`) is the time in UTC, years since 2020 and then MMddHHmm, or more than the highest number of a tag if that is higher. From `dev` it is even, from a release odd, so two runs of one minute differ. A higher one on any track of Google Play stops the upload, for people get the highest number of the tracks they are on: start a new run. It fits under Google's 2,100,000,000 until the end of 2040. **The version** is `plain.versionName`.
- **The checks of a build** are those of the bundle task (`verifyComposition`, `nativeTrafficCheck`, the manifest), then the finished file is opened: id, number, version, edition, no debug build, arm64 alone, the blocker, R8's mapping, which Google Play reads from the bundle. The lint and the tests are not in it: they run before a merge.

### Test builds, from `dev`

- **Every push to `dev` that changes the app** goes to Google Play's internal testing. One that changed only docs, tools, scripts or tests makes none; `play_rules.py` has the list, and a path it does not know ships. `python3 scripts/lib/play_rules.py before` says what a push would do.
- One run at a time, never stopped half way. GitHub keeps one waiting, the newest, and its build holds everything since the last one. A run whose commit is not `dev`'s head any more, at its start or right before the upload, ends green without a build: newer code is there, its own run ships.
- **Again, by hand:** "Re-run all jobs", or `gh workflow run play.yml --ref dev`. "Re-run failed jobs" is only for the tag: a build needs a new number. A commit older than a build that testers have stops.
- Builds use the production server. A build must not reach testers before the server it needs; nothing here checks that.

### Play Store build, from `release/<version>`

```sh
gh workflow run play.yml --ref release/<version>                    # a draft in production
gh workflow run play.yml --ref release/<version> -f track=closed    # a draft in closed testing (alpha)
```

- The branch's name must be the version in `gradle.properties`, and the run must be of the branch's pushed head.
- The owner approves it on GitHub, once a build: **Review deployments**, tick `production`, **Approve and deploy**. An approval may take up to 14 days; then the branch must still be where it was, and a newer number at Google Play asks for a new run. **Reject a run that waits before you start another build:** until then the new one does not begin. A `dry-run` or `access` does not wait for it.
- **It ends as a draft, always.** It takes the place of a draft that is there, and the releases that people have stay as they are. The roll-out and the review are started in the Play Console, by the owner.
- The commit sets `changesNotSentForReview`. In Google's words: "When a rejection happens, the parameter will make sure that the changes in this edit won't be reviewed until they are explicitly sent for review from within the Google Play Console UI." If Google Play refuses the word, the run stops and nothing is changed; no switch goes around it ("When it does not go through"). Managed publishing in the Play Console is the second lock.
- People get the highest number of the tracks they are on. After the roll-out an internal tester may have the release in place of a newer test build; the next push to `dev` brings them forward.
- Once it is live: `AGENTS.md`, "Git", steps 5 and 6.

### Notes

`docs/releases/next.md`, each sentence in English and in Spanish (`en-US`, `es-419`). A merge that testers can notice adds its sentence under Testers; a build tells those that the last one did not have. The Store part is what the release says. Google Play takes 500 characters in each language: a longer list for testers ends with "And more small changes.", a longer Store part fails the lint. After a release both parts are emptied, with the new `plain.versionName`.

### When it does not go through

- **Google Play changes only at the commit,** the last step. An edit that ended too early, or an answer that did not arrive: the script begins a new edit and first looks whether the build has arrived. So a build that arrived is not sent again by the same run. A new run is a new build with its own number.
- **While Google reviews a change of the app** an upload stops, for it would take that change out of the review. Re-run all jobs when it is over.
- **An app whose set-up in the Play Console is not finished** may take only drafts. Then the build goes up as a draft, the run warns, and somebody starts it in the Play Console.
- **Google Play would review a release by itself:** make it by hand. Load the unsigned bundle of the run (`gh run download <run> -n unsigned`), sign it on the Mac that has the key (`scripts/play-sign.sh --keychain unsigned.aab signed.aab`), and make the draft in the Play Console. Look under "Publishing overview" first. Then set its tag: `git push origin <commit>:refs/tags/play/store/<number>`.
- **If the tag is missing** no other build goes up until it is set; the run says by which command. A run of the other branch may be setting it just now. What the internal track holds needs a tag `play/test/<number>`, whatever a release has. Without it nobody knows which code the testers have, and an older commit could go out after a newer one.

### The switch

The repository's variable `PLAY_UPLOADS` (Settings, Secrets and variables, Actions, Variables). `test` lets `dev` upload, `test production` both. Without the word a run ends green with a notice, and nothing is built. Only the owner's account can change it. It is asked again after an approval.

Two things work without it, started by hand:

```sh
gh workflow run play.yml --ref dev -f mode=dry-run   # builds and checks; needs no environment. Its unsigned bundle is at the run for 3 days
gh workflow run play.yml --ref dev -f mode=access    # does Google Play let the workflow in? Changes nothing
```

### The keys, and who may reach them

- **Google holds the key that signs what people install** (Play App Signing). Ours is the **upload key**: a lost one is replaced in the Play Console. It and its password are the only secrets, `PLAY_UPLOAD_KEY` and `PLAY_UPLOAD_PASSWORD`.
- **Two GitHub environments and nowhere else:** `play-test`, open to the branch `dev` alone, and `production`, open to `release/*` alone with the owner as required reviewer. Never a repository secret: any workflow on any branch could read one. GitHub would make a missing environment, open to every branch, for the first job that names it, so `plan` looks first and refuses one without its limits.
- **No key for Google.** The upload job gets GitHub's signed word about itself (OIDC), and Google changes it for a token of 15 minutes if the repository's number, the environment, the branch, the event and the workflow file are the right ones (Workload Identity Federation). The token stays in one process, and each try of an upload takes a new one.
- **The bundle goes up in one piece** (`uploadType=media`), which Google allows for its size. A broken upload begins again from its start; an upload in parts would be more code that holds the token.
- **Two service accounts, one for each environment:** Google Play has no permission for production drafts alone, whoever may make one may also roll out. So the account of `dev` has no right to production at all. That the other one only makes drafts is a property of our code and of the approval.
- **What a leak would allow:** the upload key alone nothing, without a way into Google Play.
- **Who can reach it:** whoever can push to `dev`, and for production the one who approves.
- **The log is public,** and so is the unsigned bundle of a run. Java's signing tool names the key's owner, so its words stay on the runner. The names of the secrets and variables are no secret: the workflow names them in public.
- **`scripts/lib/play_lint.py`** holds the sum of `play.yml`. After a change it is red until somebody has read the file again and sets the new sum, which it prints. Beside it a few rules say why: no pull request trigger, actions pinned to a commit, who may see a secret, write or ask for a token. It is part of the lint. It stops slips, not a person who may push to `dev`.
- **The upload job signs with the Java that GitHub's runner brings** (`JAVA_HOME_17_X64` of `ubuntu-24.04`).
- The keys of development are apart from these ("Building the app", "Signing").

### Setting it up, once

**1. GitHub.** Settings, Environments: `play-test` with "Selected branches and tags", the branch `dev`; `production` with the branch `release/*` and the owner as required reviewer. Under Rules, Rulesets: the tags `play/*` may not be changed or deleted. GitHub starts a workflow by hand only when its file is on the default branch too, so `play.yml` goes to `main` once, as a commit of its own; what runs is the file of the branch that is named. It is the one file on `main` that is not of a live version (`AGENTS.md`, "Git").

**2. The upload key.** The owner runs `scripts/play-secrets-setup.sh` on a Mac. It asks nothing, makes the key if there is none, and sends it to both environments without showing it.

**3. The first bundle, by hand.** Google's API needs an app that has one. Take the unsigned bundle of a dry run (`gh run download <run> -n unsigned`), sign it on the same Mac with `scripts/play-sign.sh --keychain unsigned.aab signed.aab`, and upload it in the Play Console under Internal testing. Its certificate is from then on the upload key that Google expects. Then set its tag, or the first upload stops: `git push origin <commit of the dry run>:refs/tags/play/test/<number>`. In the store's listing add the translation "Spanish (Latin America)", or Google Play may refuse the Spanish notes.

**4. Google Cloud.** A project of its own, and a service account for each environment. Their names are free: here `play-uploader` for `dev` and `play-production` for the releases. `gcloud` in the Cloud Shell:

```sh
P=<project id>
TEST=play-uploader STORE=play-production
S=<owner>/<repository>             # as GitHub writes it
R=<number of the repository>       # gh api repos/{owner}/{repo} -q .id
O=<number of its owner>            # gh api repos/{owner}/{repo} -q .owner.id
N=$(gcloud projects describe $P --format='value(projectNumber)')
gcloud config set project $P
gcloud services enable androidpublisher.googleapis.com iamcredentials.googleapis.com sts.googleapis.com iam.googleapis.com

gcloud iam workload-identity-pools create github --location=global --display-name="GitHub Actions"
gcloud iam workload-identity-pools providers create-oidc play --location=global --workload-identity-pool=github \
  --issuer-uri="https://token.actions.githubusercontent.com" \
  --attribute-mapping="google.subject=assertion.sub,attribute.environment=assertion.environment" \
  --attribute-condition="assertion.repository_id=='$R' && assertion.repository_owner_id=='$O' && assertion.workflow_ref=='$S/.github/workflows/play.yml@'+assertion.ref && (has(assertion.job_workflow_ref) ? assertion.job_workflow_ref==assertion.workflow_ref : true) && ((assertion.environment=='play-test' && assertion.ref=='refs/heads/dev' && assertion.event_name in ['push','workflow_dispatch']) || (assertion.environment=='production' && assertion.ref.startsWith('refs/heads/release/') && assertion.event_name=='workflow_dispatch'))"

for a in $TEST $STORE; do gcloud iam service-accounts describe $a@$P.iam.gserviceaccount.com >/dev/null 2>&1 || gcloud iam service-accounts create $a; done
bind() { gcloud iam service-accounts add-iam-policy-binding $1@$P.iam.gserviceaccount.com --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/projects/$N/locations/global/workloadIdentityPools/github/attribute.environment/$2"; }
bind $TEST play-test
bind $STORE production
echo "projects/$N/locations/global/workloadIdentityPools/github/providers/play"
```

The accounts get no other role in the project, and no key is ever made for them. The condition compares the whole name of the workflow file with the run's own branch: a branch whose name holds the path of `play.yml` does not pass. GitHub documents `job_workflow_ref` only for a reusable workflow, so it is compared where it is there. After a rename of the repository the condition needs the new name. **No second provider ever goes into this pool:** the accounts trust the whole pool by the environment's name, so another provider's `production` would be let in too.

**5. Play Console.** Publishing overview: turn **Managed publishing on**, so nothing that Google approves goes live by itself. Google does not allow it while the app's set-up in the Play Console is not finished ("You can't turn on managed publishing right now"). Turn it on as soon as it does, and before the first change is sent to Google's review; until then a test build's commit has nothing that could go live, for "Send app for review" is closed too. It does not cover internal testing. A test build's commit does not set `changesNotSentForReview`, so changes that wait in the Play Console unsent may go to review with it; with Managed publishing on they still do not go live. Then Users and permissions, Invite new users, the address of each service account. Nothing under Account permissions. Under App permissions, Plain alone:

| Account | Permissions |
|---|---|
| of `play-test` | View app information (read-only); Release apps to testing tracks |
| of `production` | the same, and Release to production, exclude devices, and use Play App Signing |

**6. GitHub again.** In each environment two variables, no secrets: `PLAY_PROVIDER`, the last line that step 4 printed, and `PLAY_ACCOUNT`, the whole address of its service account.

**7. Try it:** the run with `mode=access` from `dev`. Then the switch.

### Other workflows

There is none. The iPhone repo's `ci.yml` is a job for its own test queue on GitHub's Macs, started by hand; nothing here would use a twin of it. A check on pull requests would be a new workflow with a
read-only token and no secret, apart from the one above, and a trigger that `play_lint.py` must learn to allow for it alone. `scripts/check.sh --lint` is what fits.

## Adding a module

One line in `gradle/modules.tsv` (kind, what it may use, who may use it) and a build file with its `plain.*` plugin. `settings.gradle.kts` reads the list from that table, and `checkLayers` holds the module against it. `gradle/http-clients.tsv` says which module may ask for which HTTP client; the build then opts it in, and no code writes `@OptIn` for one.

## Build times (2026-12-27, 52 modules, all but empty)

One run each, build cache off, libraries already downloaded. Test Mac 2 was busy with other work (load above 22).

| `./gradlew …` | This Mac | Test Mac 2 |
|---|---|---|
| `assembleDebug` after `clean`, new daemon | 8.5 s | 26.4 s |
| `assembleDebug`, nothing changed | 0.8 s | 4.1 s |
| `assembleDebug`, one line changed in `:core:browser-core` | 0.9 s | 3.5 s |
| `:app:assembleDevFullDebug`, nothing changed | 0.6 s | 1.9 s |
| `:app:assembleDevFullDebug`, one line changed in `:core:browser-core` | 0.8 s | 2.0 s |

`scripts/check.sh --lint` from nothing, without the build cache, on this Mac: 130 s.

The marks are 5 s with nothing changed and 30 s after one line. These numbers are the cost of the module graph alone; the modules have no code yet, so measure again when they do.

## The pinned iOS files

`contract/` is a copy of iOS files at one commit, and `contract.lock` holds the commit and the hashes. Nobody edits it by hand, except
`contract/manifest.tsv`, which says what is copied. Plan 01, 2.9 and 4.2.

1. Copy `scripts/local.env.example` to `scripts/local.env` in the main checkout and fill it in, once per machine.
2. `scripts/contract-sync.sh [<iOS commit>]` writes everything again and prints what changed. Without a commit it takes the pin.
3. It leaves a full copy of the iOS tree in `.ios-ref/<commit>/` for the steps that need one. When your lane is done:
   `scripts/contract-sync.sh --clean`.

Each file has a row of its own in the manifest. A new file in one of its `folder` rows stops the sync until it has one. If a sync is
killed, run it or `--clean` again: that finishes or drops its work.

After a sync with a newer public suffix list run `tools/parity/public-suffix.py`; `PublicSuffixListTests` fails until you do. After a pin whose system has a newer Unicode run
`tools/parity/idna-data.py` (its head says which files it wants), and compare with the iPhone's answers again: `AddressTraceTests`.
The numerals of every script come from what Swift itself answers: record `whole-numbers.txt` again (the decision "Small rules (C1.6)"), then `tools/parity/whole-numbers.py`.

When a new pin changes a file of `contract/` and our code follows in a later step, the old file stays for its tests in `parity/held/`, under the same path, with a row in
`parity/held/held.tsv`: the iOS commit, the SHA-256 and the step that ends it. That step takes the file and the row away and points its tests at `contract/` again. The
lint refuses a held file that was edited, or that is the pinned one.

A generator that stops with a file and a line met Swift in a form it does not know. Teach it the form, with a test in `tools/tests/`.
A value that differs from iOS on purpose goes in `parity/*-overrides.json` with its reason. A plain number on iOS that is a length of time, and so a `Duration` here, is marked
there under `time` with its unit. A word that iOS translates is `Localized("Settings")` in the Kotlin `FixedChoices`.

### Files that our own tests write (the overlay)

Some test data exists only as Swift code on iOS. Our export tests in `tools/ios-overlay/` run inside the copy in `.ios-ref/` and write it:
`Tests/<Target>/` goes into that test target, `Shared/` into each of them. Every file name there begins with `PlainContract`.

1. `scripts/contract-sync.sh <iOS commit>` makes the copy. It stops and names the files that are not made yet, and leaves `contract/` alone.
2. The run is a job of the queue. It writes everything twice, and fails when a file is missing, is empty, has no row or is not the same twice:

   ```sh
   PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-<worktree> 'scripts/ios-overlay.sh mac <iOS commit>'
   ```

3. `scripts/contract-sync.sh <iOS commit>` again takes the files into `contract/vectors/`. Do not start it while the run goes on.
   A run also counts for a later commit when nothing that it reads has changed: for the Swift runs all but `docs`, `scripts`, `server` and `tools`
   (for `mac` also but `PlainUITests`), for the server's run its own folder. Both copies have to be in `.ios-ref/`; the sync says so.

A new file needs a row in the manifest (source `overlay`, writer `mac <Target>`). A changed export test fails the lint until the run was
done again. The keys in these files come from a fixed text and are for tests only. CryptoKit's signatures and ephemeral keys are random:
the run keeps those in `contract/` as long as the pinned Swift accepts them, so the bytes change only when they must.

`scripts/ios-overlay.sh pages` is a run of the same kind, for `contract/test-pages/`: the answers of the iOS UI tests' server to every route, for
`TestServer.kt`. `index.json` lists them and explains itself: the exact header lines of each kind of request, the answers, some requests in turn to
one server (`in_turn`, for what pages count together), and what only `TestServer.swift` in the copy can show (`by_hand`: delays and releases).
Each file has a row (kind `asset`, writer `pages PlainUITests`). For a new route the run names the missing rows. `tools/ios-overlay/pages.json`
is kept by hand and says which requests are asked and which of them have an answer of their own. The run and the lint compare the index with it,
so an answer that gets lost does not go unseen; add a new route there too.

What needs UIKit or WebKit comes from `scripts/ios-overlay.sh simulator` (writer `simulator <Target>`). It runs our export suites through the pinned
`scripts/test.sh`, which takes one of the Mac's standing simulators, resets it and shuts it down. So it is a simulator job, without
`PLAIN_REMOTE_KIND`. `scripts/ios-overlay.sh compile` builds the same tests and touches no simulator: do it first, as a build job.

`contract/web-scripts/` holds the JavaScript that iOS injects, one file per script. `scripts.json` and `cookie-banners.json` say for each file its row in
the table of docs/plan/02, 3.7, its world, when and in which frames it runs, its handler and its arguments. A value that iOS puts in at run
time stands there as `{{name}}` or is listed under `values`. `install-order.json` has the order in which iOS adds the scripts of a tab, for each
kind of tab. `autoconsent.js` is the app's own file and is in `contract/blocklists/`; the list names it with its hash.

### Files that hold rules as text (tabs, launch, controls)

These three are in `contract/vectors/browser/`. A Kotlin test prints its own value in the same words and compares the text, so a failure reads
as a difference of lines. Members keep the names of iOS.

`tools/ios-overlay/rules.json` is kept by hand and says how much is in them: the steps of each script and of each call, the names of the answers, the
size of each table and list. The run and the lint compare, so cases do not get lost unseen. Change a number there only for a change you mean.

`scripts/ios-overlay.sh mutants` shows that the cases see a wrong port. It breaks the pinned rules in about 1870 small ways, one at a time (a condition
that is always true or false, a comparison turned where both sides are the same, a statement left out, a limit one off, an argument ignored), and exports again. Each break has to change a file, or
`tools/ios-overlay/mutants.json` names it with the reason why its behaviour is the same. It is a build job of its own, after `mac`; `mutants 1/4` tries a
quarter of the breaks and `mutants list` prints them. Run it when an export test of these files or the pin changes.

Every step of `ios-overlay.sh` runs beside a keeper (`tools/contract/keeper.py`). `swift test` starts its test helper in a process group of its own, and a
break can loop without an end, so a signal to the group alone left helpers that ran for hours. The keeper ends the whole tree when the step is over, takes too
long or loses the program that started it. A run also fails when a test helper of its own package is there before or after it. It compiles with four
cores at most and tries two breaks at a time.

#### launch-rules.json

A list for each function of `LaunchRules`, `LaunchSaveRules` and `NewTabRule`, with its arguments and its answer; times are seconds, as decimal text. `hold`
is `LaunchHoldRules`: the key is the state as `name=value` and names of flags, with a space between them. A time that is not there is null, a flag that is
not there is false. The value is the step (`hold`, `start load`, `drop <reason>`), and `, eased` after it when `isEased` is true.

#### control-rules.json

`chrome` (`ControlRules`) and `gallery` (`GalleryRules`) have four parts:

- `members`: each member of the state as `name: value, value`. The first value is the one of a new state.
- `new`: every answer in a new state. A word behind the point is the argument: `resting.dimmed` is `resting(.dimmed)`, `siteComments.key` has the host key
  `example.com` and `siteComments.none` has none, `.unread` is `MessagesUnread(3)` and `.none` `MessagesUnread(0)`, `reopenToastAfterClose.page` has `cardHasPage` true.
- `cases`: the key is what the state has other than a new one (a name alone is true), the value the answers that are other than in `new`. Compare all answers
  each time, so an answer that should not have changed is seen too.
- `tables`: each answer for all combinations of `inputs`, the members its rule reads. All other members are as in a new state. Count through them like
  digits: the last input changes at every step, the first one slowest, each through its values in the order of `members`. The sign at that place in `table` is the
  number of the answer in `answers` (`0` to `9`, then `a` to `z`).

The other parts are lists of calls with arguments and answers. `wording` and `spoken` are the English of the source with en_US numbers; Android's words come from
`strings.json`, so compare them there and use these for which sentence it is.

#### tab-rules.json

`scripts` is a list of `name` and `steps`. Each script has a `TabStore` and a clock of its own. A step has `do` (the call), its arguments by name, `answer` (or
`answers`, only in `ask`), `sent` and `after`. **Do the call, then compare all three.**

**Names.** Every id is a name. The names in the arguments are free: give each a random id of your own the first time you see it, whatever it stands for.
`personal` is `Profile.defaultID`. Only profiles need the real id, which stands beside them as `id`: names that clash are settled in the order of the ids. An id that the
store makes itself gets its name where it is first read: first in `answer`, then in `after` from the top, then in `sent`. The names are counted for each script:
`new1`, `new2` for tabs, `w-new1` for windows, `s1` for splits, `c1` for closed batches, `p-new1` for profiles. In a text no id is `-`. `nobody` is an id that nothing has.

**Values.** A `url` in an argument is a host only: `a` is `https://a.example/`, null is no URL. A `picture` is a number: `3` for the tab `t1` is
`TabThumbnail("t1.jpg", 3)`. Times are whole seconds from the start of the script. An argument that is null is not given, or nil.

**`after`** is the whole store, one line each, in this order. Every line begins with its kind:

```text
window <window>: profile <profile>, panes [<tab> <tab>] focus <focusedPane>, tabs [<tabIDs>], private [<privateTabIDs>], splits [<split>(<left>+<right> focus <n>) …]
tab <tab>: url <whole URL>, title <title>, opener <tab>, profile <profile>, made <createdAt>, seen <lastActiveAt>[, picture <file> <revision>][, pinned][, private][, fallback][, empty half]
closed <batch> at <closedAt>: <tab> in <window> place <index> after <previousTabID> pane <n or ->[ focused][ split <split> side <n>[ its focus]]; <next tab> …
closed tab …                      one for each tab of that batch, as a tab line
profiles: <profile> "<name>", …
besides: tabs held <tabs.count>, archive revision <n>, to announce [<profile> <count>, …], named [<profiles>], deleted [<profiles>]
```

Windows, tabs (window by window, regular ones before private ones), batches and profiles are in the store's order. Three things have an order of the text only: the
splits of a window stand in the order of their left tabs in the window's lists (regular, then private); `to announce`, `named` and `deleted` are sorted as text.

**`sent`** is what went to persistence during the step, in order. `{"session": […]}` has the lines of the session: windows without `private`, tabs, closed batches,
profiles, in the form above. `{"archive": […], "at": "<time>"}` has the archived tabs as tab lines. The others are text: `unarchive [<tabs>]`,
`delete archived [<tabs>]` or `delete archived all`, `prune archive before <time>`, `delete profile <profile>`, and `flush` when the store waits for persistence.

**The calls.** The answer is null where the Swift function gives nothing back. A list of tabs is `[t1 t2]`.

| `do` | Swift | Arguments and answer |
|---|---|---|
| `launch` | `TabStore(session:persistence:now:)` | The session: `windows`, `tabs`, `closed`, `profiles`. A tab was made and seen `seen_before` seconds before the start, a batch closed `closed_before` seconds before it. `focused` of a split is set as it is, also when it is no 0 or 1. `keeps_early`: the store until now is kept as the early one. The clock goes on |
| `relaunch` | the same | The session is **the last one in `sent`**, or that of the last `launch` or `relaunch` when none was sent since. Not what the store holds now |
| `wait` | | The clock goes on by `seconds` |
| `engine` | `isTabInUse`, `isLoadWaiting`, `holdsContent` | Each is true for exactly the tabs of `in_use`, `waiting`, `holding`, from now on and for the next stores too |
| `open` | `open(_:title:in:opener:inBackground:isPrivate:pane:profile:id:)` | The new tab has the id of `tab`. Answers the tab |
| `open_fallback` | `openFallback(in:private:profile:)` | Answers the tab |
| `mark_fallback`, `end_fallback`, `forget_opener` | `markFallback`, `endFallback`, `forgetOpener(of:)` | |
| `select` | `select(_:pane:pickingProfile:)` | |
| `close` | `close(_: TabID)` for one tab, `close(_: [TabID])` for none or more | |
| `discard` | `discard(_:refillingPane:)` | |
| `close_all` | `closeAllTabs(in:private:profile:)` | |
| `close_others` | `closeOtherTabs(keeping:confirmed:)` | Answers the closed tabs |
| `move` | `move(_:to:)`, with `among` `move(_:to:among:)` | `to` below zero is text |
| `pin` | `setPinned(_:for:)` | |
| `page` | `updatePage(_:url:title:)` | |
| `set_thumbnail` | `setThumbnail(_:for:)` | |
| `split` | `split(_:showing:)` | |
| `close_pane`, `focus_pane`, `swap_panes` | `closePane(_:in:touching:)`, `focusPane(_:in:)`, `swapPanes(in:)` | |
| `pair` | `pair(_:_:focused:in:show:id:)` | The new split has the id of `split`. Answers `true` or `false` |
| `separate`, `swap_split`, `move_split` | `separate(_:in:)`, `swapSplit(_:in:)`, `moveSplit(_:in:to:among:)` | |
| `add_window`, `close_window`, `merge_window` | `addWindow(id:)`, `closeWindow`, `mergeWindow(_:into:)` | `add_window` answers the window |
| `reopen_last` | `reopenLastClosed(in:window:)` | Answers the tabs that came back |
| `reopen` | `reopenClosed(_:fallbackWindow:profile:inBackground:)` | The same |
| `clear_closed` | `clearRecentlyClosed` | |
| `archive_idle` | `archiveIdleTabs(after:room:)` | `room` null is no limit. Tabs that were last seen at the same moment go in the order of the lists. Answers the tabs |
| `close_idle_empty` | `closeIdleEmptyTabs(after:)` | Answers the tabs |
| `take_archive_notice` | `takeArchiveNotice(for:)` | Answers the number |
| `restore_archived` | `restoreArchived(_:archivedAt:in:inBackground:)` | The archived tab has `url`, `title`, `picture` and `profile` of the step, and always: pinned, the opener `t1`, made and seen 50 seconds before the start. `archived_at` counts from the start. Answers the tab, or null |
| `delete_archived`, `prune_archive`, `clear_archive` | `deleteArchived`, `pruneArchive`, `clearArchive` | |
| `add_profile` | `addProfile(named:)` | Answers the profile, or null |
| `rename_profile` | `renameProfile(_:to:)` | Answers `true` or `false` |
| `delete_profile` | `deleteProfile` | Answers the closed tabs |
| `remote_profiles` | `applyRemoteProfiles` | Answers `true` or `false` |
| `restore_private` | `restorePrivateTabs(_:in:)` | Tabs as in `launch` |
| `adopt_private` | `adoptPrivateTabs(of:from:into:homes:)` | From the early store and its `early_window` |
| `keep_empty_halves` | `keepEmptyHalves(of:)` | Of the early store |
| `save`, `flush` | `save()`, `flush()` | |
| `ask` | every question of the store | Below |

**`ask`** changes nothing. Its `answers` are lines, in this order:

```text
window <w>: there <yes|no>, profile <profileID(of:)>, selected <selectedTabID(in:)>
in <w>, <regular|private>, <p>: tabs <tabs(in:private:profile:)>, entries [<entries(…): t1 or s1(t2+t3 focus 0)> …], lone fallback <loneFallback(…)>, tabs of the user <userTabCount(…)>
tab <t>: window <windowID(of:)>, entry <entry(of:)>, fallback <isFallback>, close others keeps <tabsKept(byCloseOthersOn:)> and closes <otherTabs(closedByCloseOthersOn:)>, beside the one shown in <w> <canPairWithShown(t, in: w)>, …
gone <t> window <windowID(of:)> fallback <isFallback>, …
profile <p>: name <profile(p)?.name>, last closed <lastClosedBatch(in:)>, has tabs in [<batches with closedBatch(_:holds:)>]
name "<name>": taken <isProfileNameTaken(name)>, besides personal <isProfileNameTaken(name, besides: personal)>
visible [<visibleTabIDs>], one more profile <canAddProfile>
```

Each window has its own line and its `in` lines before the next window: regular with `no profile` (no argument), with each profile and with `nobody`, then private with
`no profile` and with `nobody`. After the last window, tab, profile and closed batch, `nobody` is asked for too. Tabs and `visible` are in the order of `after`. `gone` has the tabs
that were in `after` since the last `launch` or `relaunch` and are open no more, sorted by name as text: nothing of them may stay behind. The five names are
`Personal`, ` pérsonal ` (with the spaces), `WORK`, `Nobody` and a space with a line break.

The scripts called `walk` and `batches` were chosen by a fixed seed; every step is written out, so a reader needs no random numbers.

### Files for Messages

They are in `contract/vectors/messages/`, and each explains itself in `_note`. Rules that hold for all of them:

- Bytes are hex. Where a case holds a text, the bytes are its UTF-8.
- `json`, `reads` and the like are what iOS read, not what it was given. Compare them as JSON, not as text.
- A refused case says only that iOS refuses it. The Kotlin error may have another name.
- Signatures are random on iOS and kept between runs (see above). A test checks that they hold; it does not make the same bytes.
- `scripts/messages-bytes-mutants.py`, `scripts/messages-trust-mutants.py`, `scripts/messages-envelope-mutants.py`, `scripts/messages-outgoing-mutants.py`, `scripts/messages-bodies-mutants.py`, `scripts/messages-ledger-mutants.py` and `scripts/messages-proofs-mutants.py`, `scripts/messages-client-mutants.py` and, for the queue and the store, `scripts/messages-receive-mutants.py`, `scripts/messages-rows-mutants.py`, `scripts/messages-open-mutants.py`, `scripts/messages-waiting-mutants.py` and `scripts/messages-limits-mutants.py` break the rules of `:core:messages-core` one by one and name each that no test notices. Run them when they change; a word such as `json` runs a part of them (all together take longer than one job may).
- `store/secure-delete.json` is about the file on disk. The Kotlin test runs the same SQL on a real file, and looks for the same words in it.

### Files that Kotlin writes and the pinned Swift opens (the import run)

Kotlin's own seals are only right when iOS opens them. A Kotlin test writes them to `contract-android/`, with the path of the file of the
same name in `contract/vectors/`, and the import run gives them to the pinned Swift:

| File | Same shape as | What the pinned Swift does with it |
|---|---|---|
| `contract-android/messages/hpke-seal.json` | `contract/vectors/messages/hpke-seal.json` | opens each of the 9 `envelopes`, compares it with the message it should be, verifies `sig`, then changes it and must refuse it |
| `contract-android/messages/device-join.json` | `contract/vectors/messages/device-join.json` | reads each of `codes`, opens the answers `fixed ephemeral key, phone`, `fixed ephemeral key, tablet` and `sealed by the app's own code`, then changes them and must refuse them |

The rules for both files:

- **The same cases with the same `name`, keys, ids, header, body and payload** as the Swift file. Read them from there. What Kotlin makes
  itself is `sig`, `enc`, `ct` or `blob`, and for a code `text`, `commit` and `info`. A missing or unknown case fails. The answer that Go
  sealed is no work of Kotlin's: leave it out.
- **Members of an envelope:** `name`, `resend`, `h`, `body` (hex, or `byte` and `count`), `sig`, `bucket`, `p_sha256`, `enc`, `ct`, and
  `ephemeral_private` in the six with a fixed ephemeral key.
- **Members of an answer:** `name`, `code`, `recipient_private`, `enc`, `blob`, `plaintext`, and `ephemeral_private` in the two fixed ones.
- **Members of a code:** `name`, `text`, `account_id`, `join_id`, `secret`, `recipient`, `device_key`, `kind`, `commit`, `info`.
- At the top: `suite`, and `psk_id` in the join file, as in the Swift file. Other members are allowed and nobody reads them.
- With `ephemeral_private` the run seals again and wants the same bytes. **Without it the seal comes from the code the app will ship, with its
  own randomness**, under the names that end in "sealed by the app's own code". Its `enc` and `ct` or `blob`, and every `sig`, are in no file of
  `contract/vectors/`, under any name, and no two seals of Kotlin's are the same.
- Bytes are lowercase hex, numbers are whole. Fixed cases give the same file on every run; keep the random ones that are in the file as long
  as they are right.

Run it after `scripts/contract-sync.sh`, as a job of the queue:

```sh
PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-<worktree> 'scripts/ios-overlay.sh import'
```

`import --from <folder>` reads another folder and records nothing: `--from contract/vectors` tries the run itself with the Swift files.

The run writes `contract-android/opened-by-ios.json`: the pin and the hash of each file that was opened. Commit it with them. The lint fails when
a file of Kotlin's is missing, is not the one the pinned Swift opened, or holds a copied seal. The record cannot prove a run to somebody
who writes it by hand: the proof is to run the import again, and the full test run of a release does that.

Before Kotlin wrote its files their rows say `pending SP-2`. Set them to `ready` in the same commit as the files, then run
`scripts/contract-sync.sh`.

## Design tokens

`Palette`, `Look`, `TextStyle`, `Glyph`, `Paper` and the themes are in `:ui:design-system`. Plain Dev's debug build opens with all of them.

| To change | Run | Then |
|---|---|---|
| Colours, after a new pin | `scripts/contract-sync.sh` | change `Palette.kt` until `PaletteTests` passes |
| Motion, after a new pin | `scripts/contract-sync.sh` | change `Motion.kt` until `MotionTests` passes |
| A glyph | its row in `scripts/glyphs.tsv`, then `python3 scripts/gen_glyphs.py` | `Glyph.kt`; `GlyphTests` compares them |
| The launcher icon | `python3 scripts/gen_android_icon.py [<proof folder>]`, on a Mac with Icon Composer, Pillow and numpy | look at the picture it leaves in the proof folder |
| The serif | `scripts/gen_serif.py`; its head has the command | - |

Pictures of every token, in a simulator job after one that built the app:

```sh
scripts/avd-set.sh --run phone:37.2 scripts/token-shots.sh build/tokens/phone day night night-contrast day-contrast day-private day-mirrored day-large
scripts/avd-set.sh --run phone:37.2 scripts/token-shots.sh --window 2076x2152@390 build/tokens/wide day night     # a wide window, not a fold
scripts/avd-set.sh --run phone:37.2 ./gradlew :ui:design-system-compose:connectedDebugAndroidTest
```

The last line is for what only a phone can say: the private look in dialogs and sheets, glyphs beside larger text, arrows in Arabic, and paper that
follows the phone while its window stays. Motion too: the display's own frames, the vote for its rate, and "Remove animations" switched while the app is open.

No test, script or probe sends an address longer than 20,000 characters to a person's phone. Android copies the address of an activity's intent into its
lists of tasks, and they are not made for such sizes. What is
longer is tested on the JVM, or on an emulator that ends with that one run.

A person's own phone is used only when they allow it. `token-shots.sh` and these tests read what they change and put it back
(`scripts/lib/phone-state.zsh`): the phone must be awake and unlocked, nobody unlocks it by command, and a picture is taken only while our
own screen is the one that shows. A script taps, swipes, types or presses a key only through `phone_input <package> …` (in Python `Phone.input`):
the phone itself looks before each touch whether that app is in front, and sends nothing when it is not. `test_phone_state.py` finds a script that goes round it.

## Words

Every text a person sees is the iPhone app's, in English and Spanish. Nobody writes one in Kotlin or XML, and nobody edits the generated files.

| What | File |
|---|---|
| iOS's texts by resource name; search the English here | `contract/generated/strings.json` |
| Texts that must differ on Android, Android's own, and iOS's that Android does not have, each with its reason | `tools/strings/android.json` |
| Texts in Kotlin that nobody sees | `tools/strings/not-shown.txt` |
| Generated | `platform/strings/src/main/` |
| What Android does with each help article | `tools/help/android-overrides.json` |
| Generated | `ui/feature/sheets/src/main/res/raw/help.json` |

- After an edit, a new `Localized("…")` or a new pin: `tools/strings/strings.py make` and `tools/help/help.py make`. The lint fails on a stale file.
- **A `Localized`:** `word.read(context::localizedString)`. A text with a number in it is `Localized("Tab %lld", 3)`, with another text
  `Localized("Save %@?", card.title)`; what is the same in every language is `Localized.asWritten("Visa")`. The lint counts the arguments.
- **A count** (`count` under `arguments`): `getQuantityString(R.plurals.s_…, count, count)`.
- **A sentence with a counted part:** the part first, then the sentence with the finished part in the count's place:
  `getString(R.string.s_…, getQuantityString(R.plurals.s_…_tabs, count, count))`.
- `*…*` marks the styled words. `StyledText` of the design system will read them.
- **An iOS text that Android does not have** goes under `not on Android` with iOS's text in both languages and the reason. When iOS changes it, the
  lint asks somebody to read it again.
- **What the lint takes for a visible text:** every literal that reads as words, and any literal at all in `Text(…)`, `contentDescription = …` and
  the like (`SHOWN_CALL` and `VISIBLE` in `tools/strings/kotlin_words.py`). A new composable that shows a text belongs in that list.
- **A text iOS does not have, or that names an iPhone:** an entry in `android.json` with `"owner": "proposed"`, both languages, and the
  reason. `tools/strings/strings.py owner` lists what is still a proposal.
- **A help article:** `tools/help/help.py show <id>` prints it with the fingerprint that its override carries. Until it has one it is not in the app.

## Adding or updating a dependency

1. It needs a row in the table of plan 01, 2.8, the same row in `gradle/dependency-table.tsv`, and a line in `docs/decisions.md`.
2. Write its version in `gradle/libs.versions.toml`, and nowhere else.
   If `licenseCheck` names a library that it brings along, that one needs a row in `gradle/brought-along.tsv`, with a reason.
3. Write the locks and checksums again, then read the diff of both before you commit:

   ```sh
   ./gradlew plainLint assembleDebug :app:bundleProdBrowserRelease :app:assembleProdBrowserRelease \
     :benchmark:assembleDevBrowserBenchmark :baselineprofile:assembleDevBrowserBenchmark test :build-logic:test :build-logic:appTest \
     :engine:web-webview:assembleDebugAndroidTest \
     --write-locks --write-verification-metadata sha256
   ```

   Then once more for the UI tests of the measured build (`MeasuredLaunchTests`), which the line leaves out and whose rows in `uitests/gradle.lockfile` are no dead ones:
   `./gradlew -Pplain.uitests=benchmark :uitests:assembleDevBrowserBenchmark --write-locks`.

   A library has one version in every build type, or `plainLint` fails: the tests would run on something people do not get. After you gave it
   one (a constraint in the convention plugin), run the line once without `plainLint`, which reads the old locks.

   The line builds everything because the build tools fetch files of their own (AAPT2, R8, lint) and those need checksums too.
   A task that is not in the line and fetches something new (instrumented tests, a benchmark) is added to it once.
   AAPT2 is another file on Linux: its checksum is added when a Linux machine builds.
   Gradle only adds checksums; delete the lines of a version that is gone.
   A Gradle home that knows a module already does not load its descriptions again, so a missing checksum shows on a new machine alone, as at the build for
   Google Play: build once with `GRADLE_USER_HOME` set to an empty folder and `--dependency-verification lenient`, let `scripts/lib/dependency_sums.py <that folder>` name
   the files without a checksum, compare each with the repository's own file and the checksum published beside it, and delete the folder.

| File | What it holds |
|---|---|
| `gradle/libs.versions.toml` | every version |
| `gradle/dependency-table.tsv` | which library is allowed, closed (quarantined) or rejected, in which modules and for what |
| `gradle/brought-along.tsv` | the rejected or closed libraries that others may bring along, and which ones |
| `gradle/plugins.txt` | the plugins a build file may apply |
| `gradle/modules.tsv` | every module, its kind, what it may use and who may use it |
| `gradle/http-clients.tsv` | which module may ask for which of the nine HTTP clients |
| `build-logic/composition/` | the closed libraries and listed modules that each composition of the app may hold |
| `gradle/licenses.tsv` | the licences linked code may have, and how POM files name them |
| `gradle/verification-metadata.xml` | the SHA-256 of every file Gradle downloads |
| `gradle.lockfile` in each module, `buildscript-gradle.lockfile` in both builds | the resolved versions |

## Firefox's files for the import tests (`tools/firefox-fixtures/`)

`fetch-and-make.sh` fetches the current Firefox and Firefox ESR from Mozilla, checks their signature, runs each without a window in a new profile, puts made-up data in, and prints the files as text (base64 of a tar) between `FILES` and `END`. Run it on a test Mac through the queue. It installs nothing and deletes its folder. The files belong in `engine/import/src/test/resources/firefox/<current or esr>/`.

## Page scripts (`tools/web-scripts/`)

The scripts that Plain puts into pages are the iPhone's, from `contract/web-scripts/`. The tool changes what docs/plan/02, 3.7 names and nothing else, and checks
each one in a JavaScript engine before an app gets it.

```sh
python3 tools/web-scripts/web-scripts.py check                           # in the lint; under a second
python3 tools/web-scripts/web-scripts.py build --out build/page-scripts   # what the app gets; Gradle's task webScripts does this
```

- **A new file from the iPhone** fails the check until `TABLE` has its row: world, when it runs, handler. A changed file fails when one of `CHANGES` no longer finds its place.
- **`stand-in.js`** is a page just good enough for each script to run once. It holds the first message that each has to send. Whether a script does its work is
  shown on the engine alone.
- **`bridge.js` and `page.js`** are Plain's own scripts: the bridges to the app, for our worlds and for the page's.
- **`ground.js`** is Plain's own too, a document script that iOS does not need (`OURS` in the tool). It runs after the iPhone's in every tab. `ofAGroundThatChangesAtEveryFrame` in `WebViewCosts`
  measures its bad case.
- **The contract cases** (`:testing:web-contract`) run on a phone or an emulator, in the test app of `:engine:web-webview`:

  ```sh
  ./gradlew :engine:web-webview:assembleDebugAndroidTest
  ```

  Facts and numbers are the lines of the run that begin with `# `. `EngineContractTests` asks through the seam alone, with the one engine of `EngineRule`; `WebViewContractTests` is the
  page scripts and frames. For the second, `-e private true` runs every case in a private tab, `-e optional missing` takes away what Plain can do without, and
  `-e only frames` (`open`, `scripts`, or cases by name) is a part of them.
- **The page view itself** (`WebViewPageTests`, `WebViewTabStateTests`, `WebViewGroundTests`, the same test app): `scripts/engine-pages-phone.sh <apk>` installs it, runs it and takes it away again; with `contract` as the second word the
  contract cases run too, with `ground` the measurement of `ground.js`, and with `WebViewDownloadsTests` what the engine says of files.
- **Pages in an app that R8 has been through:** `scripts/shrunk-pages-phone.py <app-dev-browser-benchmark.apk>` does and sees everything from outside, against a server on this
  computer: an address, the bridge's word for a sound, a second page, the one before. The tests that run inside the app do not fit a shrunk one.
- **The picture of a tab in an app without a test's values:** `scripts/copied-pages-phone.py <app-dev-browser-benchmark.apk>` sees in Android's trace that the window's pixels were copied.
- **Mutants:** `scripts/page-scripts-mutants.py` for the scripts, `scripts/engine-pool-mutants.py` for the pool of pages, `scripts/tab-pictures-mutants.py` for the pictures of tabs, `scripts/page-asks-mutants.py` for what pages ask of the phone and for links of apps, `scripts/held-popups-mutants.py` for pop-ups that were held back, `scripts/address-corrections-mutants.py` for typed addresses whose site is not found, `scripts/downloads-mutants.py` for files, `scripts/desktop-mutants.py` for Desktop Site. Build jobs; the second takes about four minutes, and the first word of the names (`pool:`) narrows it.

## The engine spike (`spikes/engine/`)

SP-1 (plan 02, 6.1). A Gradle build of its own with the repository's catalog and its own checksums. Gate G1 was passed with it; since then it has
WebView alone, and what is still asked of the engine is asked here (7.13, SP-44, probe 3 on a foldable). `Engine.kt` of the flavor is the only file
that names the engine.

| Module | What it holds |
|---|---|
| `:seam` | The first form of the seam, and the ground a tab shows until the page's first drawing |
| `:webview` | One thin host. Only public calls: the column "ships today" |
| `:app` | The start (ground, first frame, the engine's preparation, probe) and the probes. A new probe is a class in `Probes.kt` |
| `:server` | The counting server. Each run gets a port of its own, so an origin nobody has seen. It writes a request down at its headers, counts by method and address, marks the pages it is told to, and gives a run's log only when its last answer has ended. Its pages are folders with an `index.json` in the overlay's form |
| `:eye` | Looks at the screen from outside the app: a small mirror of the display, every frame with its time, and how much of each named area has its colour. The shell runs it (`app_process`); nothing is installed |
| `driver/` | `run.py` drives a device over adb, `judge.py` judges the records. The pages, and what each must ask for, are in `reference-pages.tsv` |

**The one number that counts is `content`:** the first frame on the screen that holds the page's own content and the mark of the server's answer
to this very request. The mark is a strip of four coloured cells, another one for each answer; it only says which answer is on the screen. The page's
own content is one or two areas with a colour and a share, in `reference-pages.tsv`. They were set from the pages' CSS and checked in a picture of each
page; `reference` takes such pictures on the device and prints what the eye finds. The engine's own calls (`postVisualStateCallback`, `startUpWebView`) mean other moments:
they are printed under their own names.
**How exact it is** is measured with each series, before and after its runs: patches that the app puts up for two frames, and one page
that the server holds back by 400 ms and by 800 ms. Without both there are no numbers. Beside each time stands its uncertainty: a frame of the display, how much the
eye's lag varies, how far off the held page came out, and half the range of the runs. A difference smaller than that is called "no difference". A few
pixels in the corner change with every frame, so a frame that the eye missed shows; a run that misses one at its content is done again, and counted. So is a run whose own first frame Android did not confirm: the counts stand beside the times, `run.py` keeps what the system said of it, and more than 5 % of the runs, two at least, fail the series.

**A fault and a finding are two things.** A fault (`FAIL`) means that the run cannot be used: another engine or version, a feature of the floor missing,
content never seen, a request too many, too few or not whole, a kind of start that was not one. A finding is what a sound run says about an engine, for
example a private word left on the disk. `cover` gives no number at all when one of its runs has a fault or the order is not ABBA.

Build and check (no device), then run on an emulator. `run.py` says what its parts are:

```sh
PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-<worktree> \
  './gradlew -p spikes/engine checkSpike :server:installDist :app:assembleWebviewMeasure; ./gradlew -p spikes/engine --stop'
python3 -B -m unittest discover -s spikes/engine/driver
# inside simulator jobs; each part in a job of its own stays far under 15 minutes
scripts/avd-set.sh --run phone:37.2 python3 spikes/engine/driver/run.py --build measure eye pages extras ground download private
scripts/avd-set.sh --run phone:37.2 python3 spikes/engine/driver/run.py --build measure cover      # --rounds <n>
scripts/avd-set.sh --run phone:37.2 python3 spikes/engine/driver/run.py --build measure controls
```

- **A borrowed phone** is used through `driver/phone.py <serial | usb>` alone. It refuses a phone that is locked, not charging, warm or nearly full, runs
  the parts in the order of their value, stops when the phone gets warm, and leaves it as it was, also after an error or TERM. Its serial is never
  written. `--clean` puts back what a killed session left. The database lane's measurement (gate G4) runs in it from finished files: `--database <folder>`.
- **Nobody touches the phone while a session runs.** Before each run the driver looks whether the shade or a system window lies over the app, says so,
  waits a minute and then ends the session (exit 2). A program on the Mac that asks the spike's server before a browser runs ends it too.
- **On test Mac 2** `ticket.sh` keeps a place in line for the emulator, before there is anything to run: `ticket.sh send` brings finished apps there,
  `ticket.sh built` ends a build job there, and without either the place ends at once with 3. `ticket.sh fetch` brings the apps back.
- **A run waits until the device rests** (three looks with at most 15 % of its cores in use) and measures nothing when that does not come within 4 minutes.
- The pages are iOS's, in `contract/test-pages/`; `-Pspike.pages=<folder>` and `--pages <folder>` name another place. Without them `run.py` still does
  all parts but `pages`, `extras`, `ways`, `trial` and `reference`, and the server's test of the exported pages is skipped.
- `measure` is shrunk and not debuggable: sizes and times come from it, never from `debug`.
- The app says itself what kind of start it was (cold, or warm in a running process), and the judge refuses another. A fresh port is a fresh
  origin for storage and cache; cookies know no ports.
- Negative controls: `controls` makes one fault for each check on the device, `test_judge.py` one for each rule.
- The search of the disk finds plain and UTF-16 text in the app's own folder, not what the engine has compressed. `controls` shows that it
  finds the word of a regular tab.
- A device run writes its records to `spikes/engine/build/runs/`. Copy what is worth keeping to `build/<name>-proof/`.
- `on-mac2.sh` sets test Mac 2's paths for a Gradle job. Or build on this Mac and bring the finished app there.

## The content blocker's Rust (`engine/content-blocking/rust/`)

Gradle does not build it. `build.sh` does, into `build/blocker/` (not in git), and when all three parts are whole it puts them into
`build/blocker-store/<checksum>` of the main checkout, where every worktree finds them. The checksum is over all that they were built from: the lists, the tool, the
Rust. So they are built once for each change of those, and the others do nothing. `tools/blocklists/store.py find` says which folder a checkout gets.

- **No app is packaged without them.** `requireBlocker…` stops the build and names what is missing; `verifyBlocker…` holds that the engines are in the APK without compression.
  Unit tests and the lint work without them, and `BlockerNativeTests` then count as skipped: say so.
- **On another computer** there is no main checkout: `store.py carry` puts them into `carry/blocker`, which goes along. `scripts/linux/job.py` does it by itself.
- **This Mac or the Linux box may build them.** The box has the same Rust in `~/plain-android/rust` (`scripts/linux/setup.sh`), and `BlockerNativeTests` run there with its library:
  `scripts/linux/job.py --back build/blocker <lane> 'engine/content-blocking/rust/build.sh'`, then `python3 tools/blocklists/store.py put <the folder that it names>/build/blocker`.
  **What ships takes the files of the computer that builds it.** For Google Play the workflow makes them on its runner (`-Pplain.blockerMadeOn=linux`). For a build on a Mac run `build.sh` there first; its files take the place of the box's in the store, never the other way around.
  `made-on.txt` beside the engines says `mac` or `linux`, and without that switch every build but debug refuses the box's.
- An old folder of the store may be deleted when no branch has its lists any more; it is about 30 MB.

```sh
# build jobs of a line (on a Mac with the toolchain's bin on the PATH); exactly the Rust that Cargo.toml names as `compiler`, with aarch64-linux-android and x86_64-linux-android
export CARGO_TARGET_DIR=$PWD/build/cargo
engine/content-blocking/rust/build.sh                                       # host library, Android libraries, engine files; or name one: host phone assets
(cd engine/content-blocking/rust && cargo test --locked -j 4)               # the rules, the set in use, the JNI edge
./gradlew :engine:content-blocking:testDebugUnitTest
python3 scripts/blocker-mutants.py; python3 scripts/blocker-rust-mutants.py # break the Kotlin, break the Rust
build/cargo/release/blocklists left tools/blocklists/raw                    # lines that no engine has, by reason
build/cargo/release/blocklists bench tools/blocklists/raw                   # times here
build/cargo/release/blocklists memory build/blocker/assets
# where threads wait for each other, and what the first match of an address costs: cargo build --release -p blocklists --examples, then
build/cargo/release/examples/threads build/blocker/assets
build/cargo/release/examples/first tools/blocklists/raw contract/vectors/browser/blocking-cases.json
```

- **Two proofs that are never mixed.** The raw lists in `tools/blocklists/raw` are of another day than the iPhone's, so the iPhone's answers cannot be
  asked of them. `tests/parity.rs` turns the iPhone's compiled rules back into lines and asks engines built from those. It needs an iPhone checkout once:
  `tools/blocklists/compiled.sh <iOS checkout>`, then `cargo test --profile quick -p blocklists --test parity -- --ignored --nocapture`.
- **A new list, a new crate version:** `snapshot.py check` and `crates.py check` run in the lint. `crates.py write` writes the licences anew, after `cargo fetch`.
- **A new or changed library, crate, font, sound or file of somebody else:** the lint says what has no entry. `python3 tools/licences/licences.py write` makes the files of the app anew, once a build has fetched the library; what is no library and no crate gets a row in `tools/licences/own.tsv`.
  Nothing here downloads a list. A refresh follows plan 02, 2.4.
- **After any change to the Rust, its tool or the lists build all three parts again.** They carry one name (`tools/blocklists/identity.py`), and Gradle refuses
  a library and engine files that are not of the checkout. `identity.py check build/blocker` says which part is old.
- **On a device:** the engine spike has the dispatch. `spikes/engine/driver/blocker.py` serves its own pages and judges what reached
  its server. Each page is opened with nothing blocked first, and a load counts as stopped only when the app was asked about it: a fixture that does nothing fails.

```sh
engine/content-blocking/rust/build.sh
./gradlew -p spikes/engine :app:assembleWebviewMeasure
scripts/avd-set.sh --run phone:37.2 python3 -B spikes/engine/driver/blocker.py --build measure --times      # a simulator job
# a phone, 6 to 8 minutes (an estimate from the first run); its app is installed and removed again
ANDROID_SERIAL=<the phone> python3 -B spikes/engine/driver/blocker.py --build measure --times --out build/blocker-proof/run-2
```

## What a Mac needs

- **JDK 17** (Homebrew's `openjdk@17`), and **the Android SDK** with the command-line tools, `platform-tools`, `platforms;android-37.2` and `build-tools;36.0.0`, licences accepted.
- **`JAVA_HOME` and `ANDROID_HOME`**, set for every shell.
- For the libraries in C and Rust also what "Native code" names.

Gradle is not installed: the wrapper fetches it and checks its SHA-256. Its daemons end after 60 seconds without work.
After a failed build look with `pgrep -fl GradleDaemon`, and stop your own only.

## Native code

`:core:sqlite-native` holds SQLite's source, checked by its hash, and one CMake project for four libraries. Gradle builds the one that a task needs:

| Library | Task | For |
|---|---|---|
| `host` | `:core:sqlite:test` | the tests on a Mac |
| `sanitized` | `:core:sqlite:sanitizedTest` | the same tests with AddressSanitizer and UndefinedBehaviorSanitizer. The Java that runs them must allow a foreign library: Homebrew's does, Zulu's does not |
| `arm64-v8a` | any app | phones, and the emulators of our Macs |
| `x86_64` | a debug app | emulators on Linux |

`:platform:android` puts them into every app. The app keeps the folders of these two processors alone, `arm64-v8a` in every
build and `x86_64` in debug builds too (`AppVariants.kt`), whatever a library brings along. A module that needs one asks for it by the attribute `plain.library`. A library for a phone whose
segments are not made for 16 KB pages fails its build. Another version of SQLite: put its two files in, and their hashes in `CMakeLists.txt`.

What it needs. `ANDROID_HOME` and `JAVA_HOME` say where. The Rust core needs all three.

| What | Where | Remove it |
|---|---|---|
| NDK 28.2.13676358, 2.8 GB | `~/Library/Android/sdk/ndk` | `sdkmanager --uninstall "ndk;28.2.13676358"` |
| CMake 4.1.2 with Ninja, 117 MB | `~/Library/Android/sdk/cmake` | `sdkmanager --uninstall "cmake;4.1.2"` |
| Rust target `aarch64-linux-android`, 128 MB | in the stable toolchain under `~/.rustup` | `rustup target remove aarch64-linux-android` |

Where `rustc` is not found, put the toolchain itself first for `engine/content-blocking/rust/build.sh`:
`PATH=$HOME/.rustup/toolchains/stable-aarch64-apple-darwin/bin:$PATH`. All three parts took 59 s from nothing (2026-12-28).

## A test Mac

A job sets the paths itself and keeps Gradle's files apart from those of others who use the machine:

```sh
export JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home
export ANDROID_HOME=$HOME/Library/Android/sdk
export GRADLE_USER_HOME=$HOME/Library/Caches/plain-android-gradle
```

It stops its own Gradle and Kotlin daemons before it ends. To remove Plain's part, delete `~/Library/Caches/plain-android-gradle`
and `~/plain-lanes/android-*` there, and the emulators with `scripts/avd-set.sh --remove all` in a build job. What is left then are the lock files
and the logs in `/tmp/plain-avd/`, which a restart clears.

## Emulators

Every Mac keeps one standing set per test slot: `plain-<profile>-<api>` on port 5554, for slot 2 the same names with `-2` on port 5556. The scripts
make, start, stop and delete them; nobody does it by hand. Profiles are rows of `scripts/lib/avd-profiles.tsv`: `phone` (API 37.2 and 35) and `fold`
always stand, the others (`slow`, `small`, `large`, `tablet`, `tablet-small`, `flip`) are made when a job first asks for them, in under a minute.

No script asks `lsof`: where one file hangs, `lsof` hangs with it and only a restart ends it. Who listens on a port comes
from `netstat`, who holds a set from the pid in its lock file, and whether it is held from `lockf -s -t 0 -k <file> true`. Every question to the
system goes through `scripts/lib/avd-limit.pl`: after 20 s the job says which one was not answered and ends.

A job that starts an emulator is a simulator job, the queue's default kind. Outside the queue and in a build job the scripts refuse.

```sh
~/.claude/scripts/plain-remote.zsh mac2 android-<worktree> 'scripts/avd-set.sh --run phone:37.2 <command>'
```

- `--run` starts the emulator from its clean snapshot, sets `ANDROID_SERIAL` for the command, stops the emulator and ends as the command ended.
  Whatever the job did to the emulator is gone at the next start; each start proves it by a setting that only the clean state has. When the
  emulator ended before the command did, the job fails. A script that needs more control sources `scripts/lib/avd.zsh`; its head says how.
- `--make` makes what is missing or out of date, `--list` shows what stands and whether it is clean, `--remove <name>... | all` deletes.
  An emulator is made again by itself when its profile, the image, the emulator program or one of its files has changed.
- Ours are the emulators whose folder holds the file `plain-owner`. `--list` calls any other with such a name `foreign`: the scripts do not start,
  make again or delete it. Look at it and delete it by hand, with `avdmanager delete avd -n <name>`.
- 24 GB must stay free, when an emulator is made and when one is started, with 1 GB more for the job. A new `phone:37.2` needs about 5 GB, so 29 free are enough.
- **`phone:35` opens no page of Plain:** its image has WebView 124, and the floor is 147 (docs/plan/02, 2.2). Whatever opens one asks `scripts/lib/web_floor.py` before it
  installs anything, and is refused there. So these never run on it: `traffic-session.py` with the part `page`, `shrunk-pages-phone.py`, `copied-pages-phone.py`, `pages-phone.sh`, `engine-pages-phone.sh`
  with and without `contract`, the drivers of `spikes/engine/`, and any UI test that opens a page. Its class has the mark `@OpensPages`, and the larger sets of
  `scripts/check.sh` keep it off `phone:35`. What needs no page does run there: `:core:sqlite`, `:platform:android`, `smoke.sh`, the UI tests without `@OpensPages`.
- Our locks and the emulators' logs are in `/tmp/plain-avd/`, which only we can write in.
- Two emulators in one job (`--run phone:37.2,phone:37.2`) need both slots, so test Mac 1: `PLAIN_REMOTE_SLOTS=2`.
  Never add `PLAIN_REMOTE_KIND=build` to such a job: with both slots the queue leaves no mark of the kind, so the scripts cannot refuse it.
  Nothing runs beside it all the same, because it holds both slots.
- A port that another program holds is a refusal, never a kill: the job fails and is run again later.
- The emulator's helper `netsimd` can outlive a killed job for a short time (once seen just after; gone at the next look, 2 minutes later).
- Every `adb` call names its serial. The adb server is shared with whoever else uses the machine: it stays up after a job, and nobody runs `adb kill-server`.
  When a server of another version runs, the job fails and leaves it alone, because `adb` would end it.

### Tests on an emulator

A module's tests in `src/androidTest` run with Gradle's own task, inside `--run`, with the three lines of "A test Mac":

```sh
scripts/avd-set.sh --run phone:37.2 ./gradlew :platform:android:connectedDebugAndroidTest
scripts/avd-set.sh --run phone:37.2 ./gradlew :platform:android:connectedReleaseAndroidTest -Pplain.releaseTests=true
```

`WindowOnAFoldTest` of `:ui:shell` needs a hinge. Only the emulator's console moves one, so these two run inside `--run fold:37.2`, with 90 and with 180:

```sh
adb -s $ANDROID_SERIAL emu sensor set hinge-angle0 90
./gradlew :ui:shell:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.hinge=90
```

`connectedReleaseAndroidTest` is for what a call costs, and to see that debug-only code is gone. Results and each test's log are in the module's
`build/outputs/androidTest-results/`. When the tests of a module get a new library, its lock file needs both forms:
run `assembleDebugAndroidTest`, then `assembleReleaseAndroidTest -Pplain.releaseTests=true`, each with `--write-locks`.

Measured on test Mac 2 (16 GB, 10 cores), 2026-12-27, emulator 37.3.10, one emulator at a time:

| | |
|---|---|
| Up from the clean snapshot | 3.1 to 4.7 s |
| A whole short job around it, start to stop | 11 to 12 s, 5 s of them the measuring itself |
| First boot | 12 to 17 s |
| Made new, with settling and the snapshot | 44 to 58 s each; the three together 2 min 26 s |
| Memory of the emulator | phone 5.0 GB, fold 5.8 GB, `slow` (3 GB guest) 4.1 GB |
| Gone after its job was killed | the shell alone: 1 s; the queue's client: 5 s |
| Free memory of the Mac beside it | 82 to 85%, without one 86% (`memory_pressure`) |
| Swap | 1.14 GB before, during and after: none added |
| Disk | 3.0 to 3.6 GB each when made, 3.7 to 3.9 GB after a job that wrote 300 MB; 11.3 GB for the three |

### The database's tests on an emulator

The tests of `:core:sqlite` run on the phone's library too, inside the test app of `:platform:android`. The app may be built on one Mac, which has the
NDK, and run on another, which has the emulators. `carry/` is the folder for it: git ignores it, and the queue takes it along (it leaves `build/` behind).

```sh
PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-<worktree> './gradlew --no-daemon :platform:android:assembleDebugAndroidTest'
mkdir -p carry; cp platform/android/build/outputs/apk/androidTest/debug/android-debug-androidTest.apk carry/sqlite.apk
~/.claude/scripts/plain-remote.zsh mac2 android-<worktree> 'scripts/avd-set.sh --run phone:37.2 scripts/apk-tests.sh carry/sqlite.apk && scripts/avd-set.sh --run phone:35 scripts/apk-tests.sh carry/sqlite.apk'
```

- `scripts/locked-secrets-emulator.sh <the test APK of :platform:android>` sets a PIN, restarts the emulator, looks at the secrets of Messages before the first unlock and after it, and takes the PIN away. 35 s.
- `scripts/card-key-kit.sh <new folder>` builds the tests of the cards' key from the last commit, and `<folder>/card-key-emulator.sh [rules | many | owner | <one test>]` sets a PIN, runs the tests of the cards' key with Android's own prompt (`owner`: what a window goes through while Android asks for the private tabs), takes the PIN away and fails when a lock is left. One part for each ticket.
- `scripts/private-lock-emulator.sh <folder with Plain Dev's two APKs>` sets a PIN, opens the locked private tabs of a real window with it, takes it away and fails when a lock is left.
- `scripts/apk-tests.sh` installs a test app, runs it, prints the failures and the count, and takes it off again. It works for any module's test app.
- They are JUnit 6 tests. `JupiterRunner` gives them to Android's own test runner, class by class from the list `device-tests.txt` that Gradle writes.
- A test with `@Tag("host")` stays on the Mac: it needs the library with faults, a class file or `contract/`.
- Delete `carry/` when your lane is done.
