# Plain for Android

Plain is a web browser built for speed and feel. This repo is the Android app: a feature-for-feature twin of [Plain for iPhone](https://github.com/theabecaster/plainbrowser), native to Android, designed for foldables first while working on every phone and tablet. People on Android and on iPhone meet in every shared feature (Messages, Site Comments, friends, People Nearby, shared links).

**Status: in the making.** Nothing is on Google Play. The pinned iPhone app that this repo is built against is the commit in `contract.lock`.

## Layout

- `app/`: the application, thin. `core/`, `engine/`, `ui/`, `platform/`, `google/`: its modules; the list, with what each may use, is `gradle/modules.tsv`.
- `contract/`: files of the iPhone app and the server at one commit, copied by a script and never edited by hand: test vectors, wording, scripts, docs. `contract-android/`: what Kotlin writes and the iPhone's code opens. `parity/`: where a value differs on purpose, with its reason.
- `build-logic/`, `gradle/`: convention plugins, build checks, the version catalog and the allowed dependencies.
- `scripts/`: the test tiers and the lint (`check.sh`), emulators (`avd-set.sh`), captures, smoke run and speed gates. `tools/`: generators and their tests.
- `testing/`, `uitests/`, `benchmark/`, `baselineprofile/`: test support, UI tests, speed. `perf/`: budgets. `spikes/`: small trial builds that answered a question about Android; no app uses them.
- `docs/`: `architecture.md` (modules, owners, data flow, and what "plan 01, 2.3" in a comment means), `decisions.md` (what was chosen and why, licences), `development.md` (commands, what a computer needs, Google Play), `porting.md` (how a feature is ported), `workflow.md` (the build loop), `testing.md`, `perf-log.md` (speed numbers), `ui-reference.md` (where the interface rules are), `state-rules.md` (where the rules for which control shows are), `device-matrix.md` (the screens every UI change is checked on), `data-safety/` (which code talks to whom).

## The iPhone app is the reference

- Behavior, wording, numbers and product decisions come from the iPhone app. When a paper and its code disagree, the code wins.
- Product values Plain decides (`FixedChoices`) carry over unless `parity/` gives an Android value with a reason.
- The server (`server/` in the iPhone repo, Go) and the Messages protocol are shared. Anything on the wire is byte-identical on both platforms, proven by shared test vectors that both apps run.
- Nothing here edits the iPhone repo, and nothing for Android goes into it.
- **The iPhone app stays as it is for the person who uses it.** Work for Android brings it no new or changed screen, wording, setting, motion or timing, and makes nothing slower. What Android needs from the iPhone app or the server is a change of its own in the iPhone repo, by that repo's rules and after the owner's yes.

## Rules

- **Parity.** Every feature of the iPhone app has an Android answer: exact, adapted (with a reason) or a gap the owner accepted.
- **Native, not a port.** Follow Android conventions where the platform has one (system back and predictive back, edge-to-edge, insets, permissions, notifications). Keep Plain's identity: palette, wording, motion character, haptic character, sound.
- **Opinionated and simple.** Plain makes the decisions. Users get the fewest possible settings. Add a setting only when no single default can be right for most people, and prefer a smart automatic behavior over a toggle. Per-site choices are remembered automatically. Options live in menus on the thing they act on. Every value Plain decides goes in one `FixedChoices` place with a reason.
- **Every control earns its place in the current state.** See `docs/state-rules.md`.
- **Concise text, motion over words.** Every string earns its place. Show state with motion and symbols. No nags.
- **Tests gate every change.** A lane (one piece of work, in a worktree of its own) runs the suites its change touches; the full set runs once, on the release branch after the cut. A failing test blocks the change; a flaky one is reported, never ignored.
- **Performance is a requirement, and it never holds a release.** Nothing slower stays on `dev`. A lane ships when its tests pass; a budget it misses is logged in `docs/perf-log.md` and fixed in the perf pass at the end of the work. Budgets live in `perf/budgets.json`.
- **Layers point one way:** UI → WebEngine/ContentBlocking/Reader → Storage → BrowserCore. `BrowserCore` and `Storage` never import Android UI or the web engine.
- **One owner per piece of state.** One tab store owns tabs. Each tab owns its own state. One pool owns every web view; UI code never creates one.
- **The main thread is for UI only.** No disk, network, database or decoding work on it.
- **Every user-visible interaction gets a trace section** with the same name as its iOS signpost.
- **No frameworks for architecture.** No DI, navigation, MVI or reactive libraries. Plain types, constructor injection, coroutines. Every dependency needs a reason in `docs/decisions.md` and a license compatible with AGPL-3.0.
- **Comments and docs stay lean.** A comment gives the reason, limit or trap the code cannot show. Docs say what holds today: change them in the same commit as the code.
- **Every screen we support.** Layout comes from window size classes, bounds and fold state. Never use device model or brand. Every UI change is checked on the screens in `docs/device-matrix.md`.
- **Emulators:** made, reset and booted only by the scripts, named `plain-*`. Never create, boot or delete one by hand, and never touch other emulators or devices.
- **Clean up when you finish.** Remove build output, test results, traces and screenshots you made. Remove your worktrees and merged branches. Leave the repo and the machine clean.

## Git

The same model as the iPhone repo.

- **Branches.** `main` is production: what is live on Google Play, nothing else. `dev` is what is on the test track and the work after it. `release/<version>` is one Play version, named with the full version number, made when its store build is cut. Only one release is in the making at a time: a bug found in production is fixed in `dev` and ships with the next release. No separate patch line, unless the owner asks for one.
- **How a release goes:**
  1. **Build it.** Work lands on `dev`, and every push that changes the app goes to internal testing.
  2. **Cut.** When everything planned is on `dev` and the owner says it is ready, create `release/<version>` from `dev` at the commit the store build is made of, not before. It takes only fixes the release needs, and each goes back to `dev` at once. New features go to `dev`, for the release after.
  3. **Test everything.** The full regression runs on the release branch, on the commit that will be submitted: all tests (`scripts/check.sh --all`), the full screen matrix, the speed comparison and the device pass. What it finds is fixed there, and only what the fix can reach is tested again.
  4. **Build and submit.** The store build is started by hand on `release/<version>`, and the owner approves it on GitHub. It ends as a draft in production, or first in closed testing. Starting its roll-out and sending it to Google's review are a separate step in the Play Console, after the owner's yes. A fix from review is committed on the release branch and goes back to `dev`.
  5. **Release.** Once the version is live on Google Play, merge `release/<version>` into `main` and tag `main` `v<version>`. `main` never moves before the version is out.
  6. **Bring it back.** Merge `main` into `dev`, and raise `plain.versionName` in `gradle.properties` **in the same push**.
- **Google Play:** `.github/workflows/play.yml` builds and uploads, once it is switched on. `docs/development.md`, "Google Play", says how, and what is set up once.
- A change made on `main` itself (a link, a doc) goes back to `dev` at once.
- The release branch and its tag stay after the release: they are the record of what shipped. Until the first release `main` holds no version. One file there is no part of a live version: `.github/workflows/play.yml`, for GitHub starts a workflow by hand only if its file is on the default branch.
- **Signing and upload keys live in GitHub environments only,** limited to their branches. Never as a repository secret, and never put a secret, a cache or a pull request trigger near a workflow that uses them.
- Work branches start from `dev`, merge back into `dev`, and are deleted, with their worktrees, once merged. They stay local: only `dev` and release branches are pushed, and `main` at a release, by the lead (the maintainer who merges).
- Commit small and often.
- Never commit secrets, keystores, device IDs or machine names. Local values go in the gitignored `scripts/local.env`. The SDK is found through `ANDROID_HOME`; no `local.properties`, because the job queue would copy it to other Macs. Docs call the test machines test Mac 1, test Mac 2 and the Linux test box.
- A weakness found in somebody else's product (Android, the web engine, a library) is reported to its maker, not described here.
- No AI attribution in commits.
- License: AGPL-3.0-only. Code from other projects must use a compatible license, recorded in `docs/decisions.md`.
