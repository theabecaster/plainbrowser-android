# Testing

The one place for test rules. The method for a port is `porting.md`, and commands are in `development.md`.
"Plan 01, 2.10" and the like point to a working paper that is not published (`architecture.md`, "The plan").

## The rule

- Every build, test and perf job goes through the shared job queue (`~/.claude/scripts/plain-remote.zsh`). Nothing runs outside it.
- Lanes are named `android-<worktree>`. Fleet limits: `workflow.md`, "Machines".
- A lane runs tier 1 every fix round and is READY when it passes. The lead merges READY lanes into `dev` in batches.
- A lane whose files do not overlap `dev`'s new commits merges without a retest. Nothing is tested twice on the same code.
- The full set runs once per release, on `release/<version>` after the freeze.

## What runs today

- `scripts/check.sh`: the tiers below.
- `scripts/check.sh --lint`: dependencies, licences, source rules, Android lint, the tests of `build-logic`. It is a build job (`development.md`).
- A check that reads the maintainers' plan says that it was skipped where the plan is not, and ends well (`architecture.md`, "The plan").

- `:platform:android` has tests that need an emulator (`src/androidTest`): what ends a debug app, what a mark leaves in a real system
  trace, what a mark costs, what the idle probe sees. Commands: `development.md`, "Tests on an emulator".
- Those tests are tests of the debug build. `-Pplain.releaseTests=true` runs them on the release build: it proves that the debug-only
  guards are gone, and only its costs count.
- A test of a time limit has `@Tag("timing")`. It runs with every test of its module and not in the mutant runs (`-Pplain.withoutTiming=true`): a slow
  machine must not look like a broken rule that was noticed. There only a failed assertion in the tests of the broken file counts,
  and a wait that ended for nothing, marked as such in the list. A run stops at its first failed test.
- A check for a crash runs the deed in a process of its own (`GuardedService`; one per case,
  because Android makes a crashed process wait before it runs again) and has a control: the same deed without the guard lives.

## The words

- `tools/tests/test_strings.py` shows every text of the pinned catalogs twice, as iOS and as Android would, and compares. The Android half
  shares nothing with the generator. A new form of text gets its case there first.
- `tools/strings/compiled.py` reads the words back from what aapt2 made of them, sign by sign. The lint runs it; with an APK behind it, it
  reads a finished debug app.
- For a release, `tools/strings/strings.py check --complete` and `tools/help/help.py check --complete` must pass too: no text without a use
  or a reason, no help article unread, no word that is still a proposal.

## Tiers

| Tier | Command | When |
|---|---|---|
| 1 | `scripts/check.sh` | every fix round |
| 1, with the head | `scripts/check.sh --head` | once, for the commit a lane hands over |
| 2 | `scripts/check.sh --merge` | a merge the lead judges risky |
| 3 | `scripts/check.sh --all`, and the long run of the made files of an import: `./gradlew :engine:import:test --tests "*FuzzTests" --tests "*HeldTests" -Pplain.fuzz=200000`, ten minutes; all orders of two loads: `./gradlew :engine:web:testDebugUnitTest --tests "*LoadWayTests" -Pplain.loadOrders=1`, some minutes | once per release |

`scripts/check.sh` is started from the worktree, not inside a job: it picks the tests, queues one job on test Mac 2, and brings the results back.
`--dry-run` says what would run and why. `--status` says whether a commit has a green tier 2 or 3. What each tier runs and each iOS gate's
twin: plan 01, 2.10.

- **Which module tests:** a changed file selects its module and every module that uses it, also through others. The modules stand in
  `gradle/module-graph.json`, which `./gradlew moduleGraph` writes and the lint compares. A file under `contract/`,
  `parity/` or `gradle/` selects the modules whose build file names its folder.
- **Which UI tests:** `uitests/features.json` maps paths to test classes. App or UI code that no feature claims selects the Check plan. Add
  each new feature, source file and test class there.
- **Plans** (`uitests/plans/*.txt`) hold the iPhone's plans as far as their tests are ported. The lint compares them with `contract/generated/ui-tests.json`.
- **Suites** (`uitests/plans/suites.tsv`): each case with the step that builds what it needs. That step's lane turns it `on`. The lint fails when
  a case waits though its step is on the line "Steps done" of plan 06. Tier 3 does not start while one waits.
  The suite `Contract` lists module tests that recorded cases wait for: `CaseFilesTests` reads those files whole but checks no rule.
  A row that is `on` fails the lint when no tier runs its test.
- **Tests inside the app** (`app/src/androidTest`) need processes in a fixed order, which scripts give them. `uitests/plans/app-phone.tsv` lists the scripts with their phones
  and seconds, and as many as fit under 290 s share an emulator. Tiers 1 and 2 run the scripts that a touched file selects (`features.json`, `inside`), tier 1 on `phone:37.2` alone,
  and say how many they left out. Tier 3 runs all. The lint fails for a test that none of these scripts names, and for a script that no feature has.
  A round expects of a script every case that it names, so a part that needs a word of its own is a script of its own, or stands behind `${2:-} == <word>` and has a row with that word. `scripts/pages-phone.sh` runs on 37.2 alone:
  no page opens on `phone:35` (`development.md`, "Emulators").
- **Behind every batch of merges** the lead runs `scripts/check.sh --phone` beside the whole check: all these scripts but the engine's contract, on 37.2 and 35, in jobs of the queue that each
  run to their end and take about five minutes at most: the plans hold what each script takes, and the round says `TOO LONG` of a job that took more than it may. A case that is red, that was skipped without a reason or that did not run makes it red, whatever its script says, and there is no second try. The last line counts per script and emulator. A case that needs another form of phone than this one says so as its reason: none is left out in silence.
  A job that finds the disk too full goes to the end of the line and is asked again for half an hour. If it never starts and nothing is red, the end is NOT RUN (exit 3).
  `--kit <folder>` takes apps that were built elsewhere (`app.apk`, `app-test.apk`, `uitests.apk`, and a text file `commit` with the commit they were made of, which the last line repeats).
- **The Android 15 set** runs on `phone:35` once for a lane, with its head, not in each fix round: `uitests/android-15.txt` and `scripts/first-window-phone.sh`. A change needs it that ships code or
  resources in `app`, `ui`, `platform/android` or `engine/web-webview`, or touches a manifest or a library's version (`ANDROID_15` in `scripts/lib/select_tests.py`). Without `--head` tier 1 says that it is missing.
  Its reason: `phone:37.2` was green while Plain ended on Android 15 before a window had its content.
- **The engine contract** (`:testing:web-contract`) runs with the module tests of `:engine:web-webview`, in ordinary tabs. A change of the page scripts, and tier 3, also run its cases
  in a private tab and with the engine's optional features missing: the rows of `scripts/engine-pages-phone.sh` in `app-phone.tsv`.
- **The engine's profiles** (`scripts/engine-profiles-phone.sh`): each person's profile is found again, a wipe takes what it says, a private session leaves nothing, also after a kill, and the content blocker stops the loads of workers that an earlier launch left (`blocking`). Each case is a process of its own.
  A change of the gate or the blocker and tier 3 run it.
- **With each new WebView,** which comes without an update of Plain: the rows of these two scripts, and `WebViewFileOwnersTests` with `scripts/engine-pages-phone.sh` (`LoadWay` relies on the order in which the engine tells of redirects), on an emulator or a phone that has it. They rest on what one version of the engine does. The scripts print the version they ran on.
- **A UI test that opens a page** stands in a class with the mark `@OpensPages`. The larger sets keep such a class off `phone:35`, where no page opens, and say so. The pool's cases
  (`EnginePoolTests`) are of this kind: the page counts its loads at the test's server, so a load that nobody saw shows in the number of the next one.
- **What no tier runs:** the costs, idle and smoothness that count only on a phone in the hand (`MEASURES` in `scripts/lib/run_tests.py` names those of the engine's module). `scripts/perf-phone.sh` runs them there, and `scripts/app-services-phone.sh` what
  Android does to works and receivers at its own pace. None of the tests in `app/src/androidTest` is one of these.
- **What a UI test cannot do or see from outside yet** goes through `TestDoor` (`app/src/devFullDebug`): a private tab, a window made anew in its place, the tabs, tabs that go to another window, a second pool, and
  the bytes that Android took. It answers in an isolated run alone and asks for DUMP, so a person's Plain Dev says nothing. The lint refuses it in every other build. A step that builds the control
  for one of these takes it out of the door.

## The Linux test box

A PC with x86_64 processors beside the test Macs, for JVM tests, mutants and tickets on an emulator. `scripts/linux/job.py --help` says how to hand in; `scripts/check.sh --host linux` runs tier 1 or 2 there.

- **Jobs:** four at once, in the order of arrival, never two of one lane, 840 s unless `--limit` says more (1140 at most). They go through the shared queue's host `linux`.
  `build/lead/linux-emulators` holds one number: with `2` two emulator jobs and two builds (8 cores each) run, with `1` or without the file one and three.
- **Closing it:** the file `build/lead/linux-closed` stops what runs there within seconds, and each such job ends with 3, NOT RUN: hand it in again. Tickets that wait keep their place until the file is gone.
- **The second emulator job** starts only with 20 GB free and a load under 32 (one for each core), and not while a simulator job runs or a measuring one (`server-load`) runs or waits. It has an
  emulator set, ports and an adb server of its own. In the queue it has the kind `build` and `-emulator` behind its lane's name: for the box alone; on a Mac an emulator in a build job is refused.
  When a job finds under 10 GB free, the number goes back to `1` by itself, and `build/lead/linux-memory.log` says so.
- **A third one, for a while:** beside the number `2`, `build/lead/linux-third` holds a time (`2026-12-31 08:45`). Until then a third emulator job runs when the two places are taken and no more than one build runs;
  then no second build starts. One that could still run at that time does not begin. It needs the same memory and load, and waits while any job of the iPhone project runs or waits there. Its set, number 3, has
  `phone:37.2` alone, so only a job that names that emulator and no other (in its words or in a script of its kit that they name) takes it; the first such job makes the emulator. Under 12 GB free, or after a minute
  above a load of 40, the file goes by itself, with a line in `linux-memory.log`. Afterwards `--remove plain-phone-37.2-3` takes the emulator away.
- **`check.sh --host linux`** is for a change of few modules. All 22 modules' JVM tests take 8 minutes there, `:ui:shell` and `:engine:web-webview` 9 to 11 on an emulator each: tier 1 of a change that touches every module goes over the limit and ends red. The UI test suites have not run to their end there yet.
- **What is tested:** the last commit, and what `--with` or `--carry` names, frozen when it is handed in. Open changes are not, and the job says so.
- **No pass** are the ends 3 (the box is away, or was closed while the job ran), 124 (over the limit) and 125 (the last line did not come back).
- **A job** is one unit of systemd with a home, a `/tmp` and running Gradles of its own. All it started ends with it, also when its client is gone. It sees no other project's files.
- **Emulators** have x86_64 images with the same web views as the Macs' (124 on 35, 149 on 37.2) and ports from 5600. A job may run two side by side (`--run` twice through `scripts/linux/side-by-side.sh`, or `--run <one>,<other>`); it then has both places, known by these words or by `--both`. They draw in software and take about 10 cores each: motion is slower, and a loaded box may miss frames.
- **Only debug builds** hold x86_64. A kit's APK with arm64 code alone is taken out of the copy, and the job names it.
- **A red test there** runs once more on a test Mac before it counts as a fault of the code. A green one counts, but not for these, which stay on the Macs or the phone:
  - the tests in `scripts/linux/mac-only.txt`; every emulator job names them at its end. A test is there only for a cause that was seen;
  - release, preview and benchmark builds, and so the smoke run and what R8 or arm64 code does;
  - every number of speed, cost or frames, and pictures compared by the pixel with a Mac's;
  - `check.sh --lint`, which was not tried. `BlockerNativeTests` run there with files that were built there, and are skipped with a Mac's.
- **Set-up:** `ssh <box> bash -s < scripts/linux/setup.sh`. All of it lies in `~/plain-android` there; `ssh <box> 'chmod -R u+w ~/plain-android; rm -rf ~/plain-android'` removes everything, when no job runs.

## Results

- Green needs a normal end, an exit code of 0 and a result for every test that was asked for. The same rule holds for each retry. Anything
  else is red and says why, a compile error beside a failing test too.
- A failing test blocks the change. One retry, alone, decides: a pass is FLAKY and is reported.
- Flaky twice in a week goes to `uitests/quarantine.txt` with date, reason and owner.
- A crash of Plain, a native one and "not responding" too, fails the run, whatever its tests say. It is named with the test it fell in.
- When Android's own bars stop answering, they are started again once and the summary names it.
- A crash is never flaky. A skipped test never counts as a pass.
- "Done" comes with the command, its result line and the revision.

## Writing tests

- Tests first for rules, state and protocol (`porting.md`). Keep the Swift test's name.
- Find controls by id, never by English text, so every test also runs in Spanish.
- No sleeps. Wait on identified nodes. `scripts/lib/test-sleeps.txt` counts the few there are, and the lint fails on one more. A UI test has
  none, and it clicks what it found, never a place on the screen.
- A test returns nothing: `= assertEquals(...)` is fine, a block whose last line is a value is not. JUnit leaves such a method out, so the build fails and names it
  (`junit.platform.discovery.issue.severity.critical`, from the convention plugin).
- A test of a deed must fail when the deed is left out. `LifecycleNoOpTests` proves it, and `PageNoOpTests` for tests that open a page: a new one wraps its
  deed in `Deeds.act("...")` and gets its line there.
- **A page for a test comes from `TestServer`** (`:testing:support`): the iPhone's routes with the answers of `contract/test-pages/`. It runs in the
  test's own process on the device, so the app reaches it as `localhost` with no `adb reverse`. That is for a server on the Mac.
- **Every UI test starts Plain through `IsolatedApp`** (`:uitests`). It refuses a start without `-PlainInMemoryStore` or `-PlainTestStore`, and
  ends the app when the marker `plainTestIsolation` does not come. Arguments: plan 01, 2.11.
- **What a run may not touch is a table,** `gradle/isolation.tsv`: settings, files, cookies, clipboard, shortcuts, notifications and more. Code
  that ships and reaches one of them must ask `TestIsolation`, and its file is named there. The lint fails otherwise.
- **A command goes through `PhoneShell`** (`:testing:phone`): one that Android refuses fails the test. `executeShellCommand` drops the refusal, and the lint fails for it.
- **Only `PhoneSettings` changes the phone** (`:testing:phone`): a setting, night mode, battery saver, the rotation, the screen lock, the language of an app. Tests run on a person's phone too, and one
  that ends in the middle puts nothing back. So on anything but an emulator such a change skips the test and says why. What comes after a test stands in
  `PhoneSettings.putBack { }`. The lint fails for such a command anywhere else in the tests.
  It stands in the case that needs it, never in a set-up: what every case of a suite needs, `PhoneByDay` and `PhoneInMotion` give without a setting. Emulator only,
  since every case walks through all looks of the phone: `PartPicturesTest`, `SheetPicturesTest`.
- **`EveryWordTests` has three sizes.** Every run takes about 2,000 cases; whoever changes what signs in, signs out or deletes an account adds `-Pplain.walkSeeds=1`; the final head of that change and each release take all of them, `-Pplain.walkSeeds=1000`.
- **A case that measures a motion runs in `SteadyFrames.judge { }`** (`:testing:phone`): an emulator loses frames for a while after its start. It waits for 60 frames in a row in time and
  fails after 30 s without them. The case takes the place at each frame and judges it by the frame's time (`StepsInTime`, `MovingFrames`): after a stall it may be far on, with frames in
  time that is a jump.
- `TestIsolation.note("...")` counts a moment, in debug builds. A test waits for it with `waitForNote`, instead of a guess about time.
- A test that wants the app to end uses `startThatEnds`: it tells the run the process and the text of the crash. That takes one
  crash away; every other one of Plain fails the run. At a second crash within a minute Android
  asks before it ends the process; `startThatEnds` waits until no window of Plain is left, and then answers.
- **"Hidden" means hidden from TalkBack.** UiAutomator finds a covered view too, until the test calls `setCompressedLayoutHierarchy(true)`.
- **The made files of an import** (`ReaderFuzzTests`) find a file of any shape that breaks a reader, takes more than its limits or does not end. They are not relied
  on for hidden pages of `places.sqlite` in memory, its slow worked-out columns, names in two spellings, or files of a zip in one place:
  each of these has a test of its own, and a new rule of a reader gets one too. Every run reads a few hundred, always with the seeds that found a fault once (a seed that finds one is
  added there); the long run belongs to a release and to a change of a reader.
- A test of the measured build carries `@Measured` and runs with `-Pplain.uitests=benchmark`.

## Which requests Plain makes: `nativeTrafficCheck`

Plan 01, 2.4, and plan 06, 5.3.2. Two halves, both read `gradle/native-traffic.tsv`.

- **The map,** in the lint: a class that calls a client of `PlainHttp`, looks a name up or opens a socket needs its line in `docs/data-safety/native-calls.txt`. The message says which.
- **The upload:** `./gradlew nativeTrafficCheck` refuses a store build that holds a caller whose part waits, or test code. It is the last task of every bundle: what it refuses never reaches `app/build/outputs/bundle`.
- **The session:** `scripts/traffic-session.py <apk> --edition browser` plays each part that is `on` on a `traffic` build and judges the app's log and the servers' counts. The app says what it is, and the script compares. `--record <file>` keeps that, the APK's SHA-256 and the results. It needs `ANDROID_SERIAL`; for Plain's own server also `scripts/contract-sync.sh`, Go and Postgres.
- **The step that builds the first caller of a part** does four things in one change: the caller's line, `on` in the table, the part's piece in `PIECES` of the script, and a run of the session.
- **A page that the engine loads** writes no line of the log, because no client of `PlainHttp` asks. The counting server alone is its witness, and a start that opens no page may bring no request to it.
- **A file of a page** (`webContent`) is asked for twice: by the engine, which hands it back, and by Plain. Two starts play it, in a regular tab and in a private one, each beside a tab of the other kind, with files of this computer alone:
  from a link, led on by a redirect before the engine has it and after, cut in the middle, and led to where nobody may connect. Plain asks for each once, with the cookies and the user agent of its page, and names that page; a file that the engine was led to hears its site alone. For a file that was cut it does not ask
  again by itself within 15 s. Not played, because it takes two secure sites: a redirect to another host, and https first. `WebClientsTests` and `WebDownloadsTests` hold those. A new caller of a part that is on needs a play of its own (`PLAYED` in the script).
- **Its own proof:** `tools/tests/test_traffic.py` in the lint; `scripts/traffic-session.py --double` for the stand-in of Plain's server; `scripts/traffic-session.py <apk> --fixture` on a phone, with an APK of
  `:app:assembleDevBrowserTraffic -Pplain.trafficFixture=true`; `scripts/traffic-mutants.py map` and `session`.

## The smoke run

R8 takes away and renames what it sees nobody use. What C, Rust, Android or a library finds by name it does not see, and unit tests and debug builds have no R8.
So Plain once ended at its first look at the database in every shrunk build, with all tests green.

- **`scripts/smoke.sh <app.apk>`,** on a phone or an emulator (`ANDROID_SERIAL`), with the APK of `:app:assembleDevBrowserBenchmark` or `:app:assembleDevFullBenchmark`. Plain
  starts, opens its store, saves a setting, is ended, reads the setting after a new start, and is alive 5 s later without a crash. About 20 s.
- **Every merge that touches native code, keep rules or reflection runs it,** and so does one that brings a library that has any of these, or raises its version.
- **It proves what a start reaches, and no more.** The step that first makes the app call something found by name adds that call to the run. Still to come: the content
  blocker's library (`BlockerNative`), WorkManager's worker (`OwedWorker`), a sealed file under a key of the Keystore (03 P3-17) and Messages' cryptography.
- Names that C looks up stand in the module's `META-INF/proguard/*.pro`, those alone. `tools/tests/test_native_names.py` holds them against the C file, in the lint.

## Speed

Speed never holds a build. It runs beside the merge. A worse or inconclusive metric gets a quick follow-up build.
A lane whose purpose is speed proves its own gain. Why it is built so: `decisions.md`, "Measuring" (F5.2, F5.3).

- **What is measured** stands in `perf/budgets.json`: the iPhone's 20 metrics and Android's `launchDisplayMs` and `launchWarmMs`, with test, section and budget. A metric with
  `waits` has no interaction yet. The step that builds it takes `waits` out and adds the test to `PerfTests` (`:benchmark`) in the same change,
  by one helper of `Journeys`: `start`, `interaction` or `motion`. The lint fails when the named step is done and `waits` is still there.
- **`scripts/perf-ab.sh <base> [<candidate>] --host mac1|mac2|local`:** two commits on an emulator, only what the change can move. Not proved on an emulator yet.
- **`scripts/perf-ab.sh --device <base folder> [<candidate folder>]`:** two finished builds, `app.apk` and `benchmark.apk` in each folder. The same
  folder is an A/A: its table also says how often swapped sides come out worse or better, and only "same" for every metric is "no difference".
- **`scripts/perf-gate.sh --device <folder>`:** once per release. Budgets, the ratchet, the frames' deadlines, one row in `perf-log.md`. It names what is
  not built with its step, and its verdict counts only what was measured ("pass, 2 of 22").
- **`scripts/perf-phone.sh <folder> <part>`:** proves the readers on work of a known length in the reference window (`MadeUpWork`), each way of the harness on the browser's own window (`window`), the scroll of a page (`scroll`), the first paint after a tapped link (`linkPaint`), and a build against itself.
- **The first time and the later times are two numbers.** A first number that hides behind a warm one is no number: the first opening after an installation
  compiles its drawing programs in the middle of the motion, and three runs with one first among them say neither. A proof of a first time empties the
  store before each run (`Journeys.motion(isFirst = true)`); one of a later time plays the motion once before it is measured. How the proofs begin:

  | Proof | Begins |
  |---|---|
  | `launchDisplay` | first: store and file cache emptied before each start |
  | `launchWarm` | later, on purpose |
  | `SearchProofs#openFirst` | first, once Plain has made the search's drawings ahead (`SearchAhead`) |
  | `SearchProofs#openAtOnce` | first, before them: a person who taps at once |
  | `SearchProofs#open`, `openWhileAPageLoads`, `close`, `drag`, `openHeld` | later: the search was open once before |
  | `linkTapToFirstPaint`, `lateLinkPaint` | later: there and back once before, as on the iPhone. The first is not measured |
  | `WindowProofs` (the sheet), `pageScrollHitches` | mixed: only the first run after an installation is a first one. To be split when the sheet has its content, and before the scroll runs again |
  | The menus and the bar's own motions | have no proof on a phone: `FrameTimesTest` is a debug build's list to read |

- **What a run said and made** is kept beside its result (`kept/`): the instrument output, the logcat of our apps and the tool, the files; for a proof its traces too. Also when it was cut off.
- **Exit codes:** 0 good, 1 worse or failed, 2 cannot start, 3 busy or too late, 4 inconclusive, 5 not finished (call it again).
- **A result belongs to** one build, one device, its Android and the settings in `budgets.json`. With another one of these the measurement begins anew.
- **The device is left as it was,** also when a run is stopped (`scripts/lib/perf_phone.py`): both apps gone, the background compile job on its plan,
  no helper of the tool running, none of its files left. `perf.drop_caches` is the one property that stays: `0` until the next restart, where a phone that was not measured yet has nothing. What had to be put back is said; what could not be fails the run.
  Only what is the tool's own is ended or deleted: a reader by the file it runs from (`/proc/<pid>/exe`), a recording by its whole command, both only if they started
  after the run began, a file by its name. Other new things are named and stay. A reader or recording of the tool that runs already refuses the run. A note in `build/perf-run/` lets the
  next run tidy up first when one could not, for example after a pulled cable. After each test, everything is ended and uninstalled before the next one.
  A device that has one of the two apps is refused, and so is one that does not answer, or on which another run measures. Never pass Macrobenchmark's `SideEffectRunListener`: it switches 40 apps off and takes the compile
  job off its plan, and a killed run would leave both so.
- **No numbers from an emulator** go into a budget. `EMULATOR` is the only error of Macrobenchmark that is ever passed over, and only there.
- **Proofs:** `tools/tests/test_perf_rules.py` and `test_perf.py` in the lint (the phone is a file, `adb_double.py`), `TraceRulesTests` in
  `:testing:support`, `scripts/perf-mutants.py trace` and `scripts`.
