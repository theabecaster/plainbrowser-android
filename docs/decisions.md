# Decisions

What was chosen and why, newest last. Product decisions made for iOS are in the iPhone repo's `docs/decisions.md` (https://github.com/theabecaster/plainbrowser) and apply here unless an entry below says otherwise.

## Licences of what others made

Plain is AGPL-3.0-only. These files come from others or are made from their work, and each licence allows that:

| What | Where | Licence |
|---|---|---|
| SQLite 3 | `core/sqlite-native/src/main/c/sqlite/` | public domain |
| GRDB.swift 7.12, parts, by way of Plain for iOS | `StatementArguments.kt` (with the notice), `DateCoding.kt`, `Migrator.kt` | MIT |
| Public Suffix List | `contract/`, and the Kotlin table made from it | MPL-2.0 (`contract/blocklists/MPL-2.0.txt`) |
| Unicode's tables, and what is made from them | `IdnaData.kt`, `GraphemeData.kt`; `WholeNumbers.kt`, `SentenceBreaks.kt` and their test tables | Unicode-3.0 (`core/browser-core/licenses/unicode.txt`) |
| Readability, autoconsent and the other page scripts | `contract/web-scripts/`, `contract/blocklists/` (`NOTICE.txt` and `rules-NOTICE.txt` there) | Apache-2.0 (`contract/web-scripts/Apache-2.0.txt`), MPL-2.0 (`contract/blocklists/MPL-2.0.txt`) |
| EasyList, EasyPrivacy, EasyList Cookie List and the rules of the iPhone app | `tools/blocklists/raw/`, `contract/blocklists/` (`NOTICE.txt` there) | GPL-3.0-or-later (`tools/blocklists/GPL-3.0.txt`, for both folders), [CC-BY-3.0](https://creativecommons.org/licenses/by/3.0/), and what the notices name |
| `adblock` and the crates it brings | not in the repo; `engine/content-blocking/rust/crates.tsv` | MPL-2.0 and what the table names |
| Source Serif, cut to what Plain shows and named Plain Serif | `ui/design-system/src/main/res/font/` | OFL-1.1 (`ui/design-system/src/main/assets/licenses/source-serif.txt`) |
| Material Symbols | the glyphs of `ui/design-system` | Apache-2.0 (`ui/design-system/src/main/assets/licenses/material-symbols.txt`) |
| The intro's music, rendered from samples | `contract/soundtrack/` (`NOTICE.txt` there) | [CC0-1.0](https://creativecommons.org/publicdomain/zero/1.0/), [CC-BY-4.0](https://creativecommons.org/licenses/by/4.0/) |
| 12 cases of ed25519-speccheck | `contract/vectors/messages/signatures.json` | Apache-2.0 (the text as above) |
| Gradle's wrapper | `gradlew`, `gradlew.bat`, `gradle/wrapper/` | Apache-2.0 (the text as above) |

**The app carries the texts and notices as files** (`assets/licenses`, `licenses.txt` is the list): of each library in a release, each crate of the blocker, and what this table names. No screen shows them. `tools/licences/licences.py` makes them from the lock files and `tools/licences/own.tsv`, and the lint fails when something in the app has no entry. Of a choice of licences the app takes Apache-2.0, or else MIT. A release without Google's parts has no file about them.

Libraries that Gradle fetches are not in the repo: `gradle/dependency-table.tsv` and `gradle/licenses.tsv` say which may be linked. The web pages, files and pictures that tests use are made up for the tests.

## 2026-12-07: Android lives in its own repo

The Android app and its docs live in this repo. Nothing Android goes in the iOS repo.

## 2026-12-07: Plan first

The work starts with a full inventory of the iOS app's features and a plan for each piece. Both are working papers of the maintainers and not published (`architecture.md`, "The plan").

## 2026-12-26: The plan follows iOS 1.1.0, and iOS stays as it is

The plan is rewritten against iOS `3c617c6c9`. Android matches the iPhone app; the iPhone app gets no changes for it. The Git model is the iOS repo's. Owner decisions.

## 2026-12-27: Building may start

The plan is approved. This replaces "plan first" of 2026-12-07.

## 2026-12-27: Architecture, before the modules are built

From a check of the architecture against what Android offers, and its review:

- **The design system is two modules.** `:ui:design-system` has no Compose, and neither do the shell and the tab gallery. `:ui:design-system-compose` stands on top of it. Reason: the module graph, not a review, keeps Compose out of the hot paths. The intro's first frame is a plain View, and a test proves that no browser window starts a Compose host before its own first frame, also in a process that started without a window.
- **Springs run on `SpringDriver`, on the UI thread, taps included.** `ViewPropertyAnimator` is for plain fades. Reason: it runs on the UI thread too, and Android has no public way to run a spring on a View's properties anywhere else. So the main thread is kept free during a motion, and real frame overruns at the refresh rate in use decide whether a motion passes.
- **Background preparation is an optional ability of an engine.** WebView has it, GeckoView does not and is measured on its own. No engine view and no main-thread work of an engine comes before the first frame, and feature checks wait for the preparation. The one exception is background preparation from `BrowserActivity.onCreate`. SP-4 chooses between that and "all after the first frame", without a profile; F5.4 measures it again with one. Starting everything from `onCreate` is measured as a diagnosis and can never be chosen.
- **Code for measuring is in `:app` only,** in its `measure` source set, behind interfaces of the libraries. Libraries have `debug` and `release`, nothing else.
- **Database connections are leased.** Each has a serial view of the shared thread pool instead of a thread, a lease never suspends, and commits are numbered by the writer. The database of an idle profile closes, but only after its last lease; the 60 s before that are a proposal.
- **A durable checkpoint waits up to 2 s for readers. This is a deliberate difference from iOS,** which waits 0 s and fails at once as busy. Reason: a long read should not make "Added" fail. Routine checkpoints never wait, as on iOS. The 2 s are still to be measured.

Details: plan 01, 2.2, 2.3, 2.5 and 2.13; plan 02, 2.14; plan 03, 2.5; plan 04, D6.

## 2026-12-27: The toolchain, proved (F0.1)

A throwaway project (a JVM module, a library with a Compose screen, an app) built debug and R8 release with **AGP 9.5.3, Kotlin 2.5.0, Gradle 9.8.1, `compileSdk` 37.2**, build tools 36.0.0, JDK 17. `View.setBackdropRenderEffect` and `VibrationEffect.Builder`, both new in 37.2, compile. So AGP 9.4.1 is not needed.

- Kotlin's support table for 2.5.0 ends at AGP 9.4.1, and AGP 9.5's ends at API 37. Neither printed a warning in these builds. Look here first when a build fails in a strange way.
- The one warning, once per build type: "Unable to strip the following libraries, packaging them as they are: libandroidx.graphics.path.so". There is no NDK on the Mac yet; part C of plan 01, 7.1 brings it. With every library of the table in one app it names eight files, ML Kit's and CameraX's among them.
- The wrapper was made with a downloaded Gradle whose SHA-256 is the published one. The wrapper checks the same sum, and `gradle-wrapper.jar` has its published one too.

## 2026-12-27: Dependencies are checked by the build (F0.2)

- **The table of plan 01, 2.8 is `gradle/dependency-table.tsv`.** `licenseCheck` runs in every module, on compile and runtime classpaths, tests, KSP and annotation processors. A dependency that a build file names must have a row, in a module and a scope that the row allows. Tests keep the module restriction.
- **What a library brings along** needs no row. It must not be rejected, closed, or meant for tests, unless `gradle/brought-along.tsv` names it together with the library that brings it. One coordinate a row, no wildcards.
- **Licences** come from the POM or its parent, and must be in `gradle/licenses.tsv`. Google's closed groups (`closed-group` there) and the table's `closed` rows count as closed whatever their POM says, so Firebase's Apache-2.0 helpers need an approval too. Closed code may be only in the module of the library that brings it and in `:app`. Which build may carry which is `verifyComposition`'s question (F0.4, F3.1).
- **Test classpaths have no licence check,** because they are not linked: JUnit is under the EPL, which is not on the allowlist.
- **Libraries that we reject and still ship, because allowed ones are built with them:** DataStore (Glance, Firebase Messaging), AndroidX SQLite (WorkManager, and Glance through it), **Material Components (`androidx.pdf`) and Dagger (CameraX)**. No code of ours may name them. Plan 01, 2.8 does not mention the last two, and gives Material's 1.5 MB as a reason against it.
- **`kotlin-stdlib` has a row** that the plan's table does not have: the Kotlin plugin adds it to every module. Apache-2.0.
- **Bouncy Castle's own licence counts as MIT,** as plan 01, 2.8 has it.
- **Settled in the plan, to be tested by SP-1 probe 15 (01 2.4: excluded): GeckoView 162 brings `play-services-fido` and three more Play services libraries, closed code.** `licenseCheck` refuses them in `:engine:web-gecko`. Plan 01, 2.4 says that GeckoView adds no closed Google library. It resolves and builds as a library with the group `com.google.android.gms` excluded; whether passkeys and the engine still work then was not tried. To settle before SP-1.
- **Locks are strict** for everything `licenseCheck` looks at, for `build-logic`, and for the buildscript classpaths of both builds. `kotlin-stdlib-common`, empty since Kotlin 2.0, is left out: Gradle 9.8.1 writes no lock for it in Firebase's graph and then fails on it.
- **Checksums cover the files too.** `licenseCheck` fetches every jar and AAR it looks at, so a changed file fails the lint, not only a build that happens to use it.
- **Build tools have no licence table.** They are not shipped. The three that `build-logic` names have rows with the scope `build`, and `gradle/plugins.txt` lists the plugins that a build file may apply.
- **`plainLint` fails on a build file or a source file that no `plain.*` convention plugin watches over.** `spikes/` is left out: throwaway builds of their own.
- **Android lint fails on a version check that `minSdk` 35 makes needless.** `sourceRules` fails on `SDK_INT_FULL` outside `PlatformLevel`, on `System.load(`, on a version written outside the catalog, and on a `local.properties`.
- **Gradle's project cache is under `build/`,** set in `gradle.properties`. Kotlin's session files stay in `.kotlin`, their default place. A relative `kotlin.project.persistent.dir` broke every clean checkout: Kotlin's plugin makes the folder in the daemon's own working folder and then opens the file in the build's (seen with 2.4.10, the version in Gradle 9.8.1's `kotlin-dsl`).

Proved with a throwaway project that had 18 modules and nearly every library of the catalog: lint, debug, release and unit tests pass with locks and checksums on. One changed digit in a checksum fails the build, for a library and for a build tool.

## 2026-12-27: Every module, and the layers between them (F0.3)

- **`gradle/modules.tsv` is the one list of the 52 modules.** The settings read it, and `checkLayers` holds every module against it. An edge needs both sides: what the module may use, and who may use the other one. Test edges count too.
- **It judges the resolved graph and the applied plugins,** not what a build file says about itself. On a compile classpath every module counts, so an `api` edge counts for everybody who sees through it. `checkModules` holds the table against the build.
- **`checkLayers` also reads the sources:** `android.webkit` and GeckoView only in their engine module (the phone tests of `:app`, which look into the real page, and `MimeTypeMap`, which loads no engine, are let through), and no `android.*` or `androidx.*` in a JVM module.
- **The compiler keeps the nine HTTP clients to their owners (lead decision).** `:core:http` has an opt-in marker per client, and `build-logic` opts in the modules of `gradle/http-clients.tsv`. `checkLayers` guards the rest: `PlainHttp` holds the nine with their markers and nothing else, nobody extends it, no other code names a marker, and Java does not name it, because Java ignores opt-ins. An owner can still hand its client on in a variable: that is for the review.
- **The lint compiles every source set of every module** (`compileAll`), tests and release code included, because a caller is refused only when it is compiled.
- **No Compose on the class path of core, engine, shell, tab gallery and Views design system, with one exception:** `androidx.compose.runtime:runtime-annotation`. Checked with the real libraries: AndroidX's View libraries bring it into ten of these modules. It holds annotations and no code.
- **`:core:sqlite-native` is a JVM module for now.** There is no NDK on the Macs yet; the step that builds SQLite changes its kind.
- **A module has only the project edges that the plan names.** Libraries come with the step that needs them.

## 2026-12-27: What the app is built as (F0.4)

- **Flavors, build types, switches and signing are in `build-logic` (`AppVariants.kt`), for `:app` and the three modules that test it.** Libraries have none. There are 12 builds of the app.
- **`composition.json` is made by the check itself** and goes into the assets, so no release, benchmark or traffic APK or bundle exists that was not checked. Debug builds only write down what they are.
- **The lists add up:** the edition's list, plus Cast's, plus the referrer spike's. Only `browser` without ML Kit has its list, which is empty. Until F3.1 writes the others, no `full` release, benchmark or traffic build is possible.
- **`com.google.android.datatransport` is a closed group,** although its code is open: it sends the data of ML Kit, Firebase and Cast. `licenseCheck` and `verifyComposition` share one answer to "is this closed".
- **Files and native libraries need a line in a list too,** as `file:<name>` and `native:<name>.so`. That includes our own: `:core:sqlite-native`'s library needs its line when it comes, and so do AndroidX's.
- **`composition.json` names each list with the SHA-256 of its file,** because a build can be held against more than one. Plan 01, 2.4 speaks of one.
- **What needs the Dev key proves it twice:** the key's certificate must have the fingerprint in `PLAIN_DEV_CERT_SHA256`, and the finished APK is read with `apksigner`. **Only `prod…Release` makes a bundle:** bundles are for the store, and a Dev bundle's signature would be a second thing to check. A debug certificate, `android.injected.signing.*` and `android.enableR8.fullMode=false` are refused, and so is a `plain.*` property that the build does not know.
- **R8 runs through AGP's `optimization` block,** in full mode, its default. There is no keep rule of ours.
- **The measuring modules are self-instrumenting,** as AndroidX asks: otherwise AGP refuses a shrunk app under a test that is not shrunk.
- **`android:hasCode="false"` stands in the app's manifest until its first class,** because R8 leaves an empty app without code and a bundle must say so.
- **For F3.1: locks.** Strict locks hold one graph per configuration. When a switch adds closed libraries, `:app` needs a lock file per composition.

Proved on the real app: 5 APKs and a bundle build, with the right package, key and `composition.json`, and both engines. Eight builds fail as they should, each with its own sentence, ML Kit's barcode library in a `browser` build among them. No build prints a warning. With the real libraries of ML Kit and Cast in a throwaway copy, `licenseCheck` and `checkLayers` pass, and `verifyComposition` names every closed library, seven native ones and `MlKitInitProvider`. That output is the start of F3.1's lists.

### Where the plan did not fit

Six points, now in the plan as they are built (01, 2.4 and 2.5; 03, 2.8; 05, 2.15; 06, 4.1):

1. **`SecretStore` is built in `:engine:messages-android`,** not in `:platform:android`, which is below the engine and cannot see the seam. Reason: that module has Messages' other Android halves already. Moving the seam down into core would show Messages' secrets to every module.
2. **`HandoffPublisher` and `HandoffOffers` are declared in `:core:browser-core`,** beside `HandoffRules`. Reason: the shell is in both editions and `:engine:handoff` only in `full`. They name a page and an offer, nothing of Messages. The shell may not list `:engine:handoff`.
3. **`:core:signposts` is below all other modules,** because `:core:sqlite` and `:core:http` call its `MainThreadGuard`. It depends on nothing, so nothing looks upward. A guard module of its own would be one more module for one function.
4. **The composition lists add up:** a base per edition and ML Kit switch, plus Cast's, plus the spike's. Reason: one file for each combination would repeat Cast's list four times. `composition.json` has a hash per file.
5. **`com.google.android.odml` is a closed group:** ML Kit brings its `image`. `com.google.android.play` and all of `com.google.android.libraries` count too.
6. **Gradle leaves `prodRelease` unsigned.** It is signed after the build (`scripts/play-sign.sh`), so no build needs the upload key.

## 2026-12-27: The pinned iOS files and lists (F2.1, F1.1, F1.3)

- **`contract/manifest.tsv` has a column more than plan 01, 4.2 names,** the iOS path, and two kinds more. `folder` copies nothing: every file of that iOS folder must have a row. `source` is an iOS file that is not copied, only watched through its hash in `contract.lock` (the two Readability files).
- **Copied beyond the list of plan 01, 2.9:** the notices of the block lists and of autoconsent's rules with the MPL-2.0 text, because licences ask for them, and the public suffix list, which 2.9 names in its table. iOS has that list as a Swift file, so that file is what we copy.
- **The 627 signposts are 626 constants of `Signposts` and `db.writeFailed` of `WriteFailures`.** Two more names are written at their calls, `storage.compact` and `storage.maintenance`. They are listed apart; Android may use them and does not have to.
- **A UI test is "capture" when it always skips without `PLAIN_CAPTURE=1`,** whatever its name: 359 of 1,528. Some tests with Capture in their name run in the ordinary plans and count as behavior.
- **Functions, computed values and inner types of `FixedChoices` are compared by name only.** The ported iOS tests judge what they do. The list keeps a hash of their code, so a bump reports a change.
- **What the parity scripts do not fully understand is an error, not a guess.** That covers Kotlin overflow, `FixedChoices.x` inside `FixedChoices`, a length of time between two nanoseconds, and a skip in a UI test that may or may not happen or that stands inside `#if`. Write the plain form.
- **`Localized("Settings")` holds the English text,** because `FixedChoices` sits below the modules that have string resources. The class is in `:core:browser-core`.
- **The parity checks say "not yet" while the Kotlin side does not exist.** They look for `object FixedChoices` and `object Signposts` in every module, not at a path, so they start by themselves.

## 2026-12-27: The emulator sets (F2.2)

- **The set follows the queue's slot, read from the queue's lock holder above the job.** The queue tells a job nothing about its slot. Outside the queue and in a build job the scripts start nothing.
- **Clean means a named snapshot, `plain-clean`, loaded with `-force-snapshot-load -no-snapshot-save`.** Loading puts the disk and the memory back, also after a KILL of the emulator. A stamp, written last, holds what the emulator was made from and the size and time of its snapshot, so a half-made or changed one is made again.
- **A small guard process runs the emulator and stops it when the job's shell is gone.** A trap alone does nothing after a KILL. What a killed guard leaves is stopped by the next job on that slot, by exact pid, and only when its name, its port, its SDK and its start time are the ones just read.
- **A name proves nothing; a mark does.** The file `plain-owner` is written when the emulator is made. Only a marked one is made again or deleted, and only when its `.ini` names its own folder, because `avdmanager` deletes whatever folder the `.ini` names.
- **The serial is used only when the listener on the port is the guard's child** and the console says our name. `emulator-5554` alone may be another project's.
- **The adb server's version is asked before `adb` is used,** because `adb` ends a server of another version, also with `ADB_REJECT_KILL_SERVER=1` set for the client (tried). A server of our own on another port was not chosen: the emulator and every later script would have to be told of it.
- **The snapshot's memory is compressed** (`ANDROID_SNAPSHOT_COMPRESS=1`): 1.9 GB on disk, not 3.9, and the same start time. Without it the three standing emulators leave less than 30 GB free on test Mac 2. The variable is in the emulator's own messages but not in Google's documents: if an update drops it, the snapshots grow again and the 30 GB check refuses.
- **Less than 4 GB of memory needs `-lowram`.** Without it the emulator raises the memory to 4 GB and says so only in its log (seen with `slow`, API 37.2). With it the guest has 3 GB, and `ro.config.low_ram` stays unset, so Android does not behave as on a low-memory phone. The memory is checked when an emulator is made.
- **The GPU of the Mac draws (`-gpu host`), with no window.** Google calls snapshots unreliable with software rendering.
- **We stay with `emulator` and `avdmanager`,** though Google's pages now call both deprecated in favour of `android emulator`. Its documented commands (create, start, stop, list, remove) name no port, no snapshot and no flag to leave one unsaved.
- **Fixed ports can be taken by another project,** because an emulator without `-port` starts at 5554. The job then fails and touches nothing.

## 2026-12-27: FixedChoices (C1.1)

- **One Kotlin file for each Swift file, and the iPhone's reasons with it.** Long reasons are shortened; their document names and sections are the iPhone repo's. Outside `FixedChoices.kt` a value is an extension with a getter, the form plan 01, 2.6 names.
- **No value is built on each read.** A list, a range or another object outside `FixedChoices.kt` stands in a private value directly behind its property (`listenSpeeds`, `listenSpeedsValue`) and is built once, when its file is first used. The parity check knows this one form: it refuses a getter that builds an object, any other value of its own in such a file, and a private value that reads one which may not be built yet.
- **`MessagesServer` and `PlainTeamAnchor` stand in `FixedChoices.kt`,** not in the files that have them on iOS: Kotlin nests a type in an object only in the object itself.
- **`MessagesServer.of(host)` reads the build's own word, `BuildConfig.SERVER_HOST`** (2026-12-29). The iPhone's `resolve` reads the app's id, and Android's builds have ids with an ending that it does not know (`.dev.traffic`, `.dev.preview`): it called them production. Now the host has one source, `prodRelease` alone names production, and `AppVariantsTest` holds every build with its id, host and store.
- **A plain iOS number that is a length of time is marked under `time` in `parity/fixed-choices-overrides.json`.** What stays a number: counts of calendar days, beats, and seconds inside a tuple that also holds other things (`progressCreep`, `splashBurstHaptic`, `introHapticsEnding`), because the check marks whole values only.
- **Sizes of files, transfers and caches are `Long`,** and so is `importMaxVisitCount`, which is multiplied by a count of records. Other counts are `Int`.
- **Addresses are `String`.** `passportUpdateURLs` is Google Play's page (plan 05, MS-116). `appStoreID` is not on Android: Google Play knows the app by its ID, `com.plainbrowser.android` (`AppVariants.kt`; `AppVariantsTest` holds the links to it). Plain Dev is `com.plainbrowser.app.dev`.
- **Only the server decides who Plain Team is.** iOS takes another account from `-PlainTeamAnchor` in debug builds. This module is in every build, so it has neither the parser nor a way to hand an account in. F4.1 makes both in the `debug` source set of `:app`.
- **`FixedChoicesTypes.kt` holds seven types with their cases only,** which the values name (`TabLayout`, `SearchEngine` and others). The step that ports each type moves it to its own file.

## 2026-12-27: Strings and help (F1.4)

- **The generated files are committed, and the lint makes them again and compares.** Gradle then needs no Python, and a changed text shows in the diff.
- **A form of text the generator does not know is a fault,** never a guess: another kind of plural, a count written `%d`, a style mark without its second.
- **`tools/strings/compiled.py` has a small reader for `resources.arsc`.** What `aapt2 dump` prints is made for people and has no fixed form.
- **A count is `%1$,d`, not `%1$d` as the plan said.** iOS writes "1,000 tabs" (measured on 27.2). One difference stays: in Spain iOS writes
  "1000" and "12.345", and Java's formatter "1.000". Four digits only.
- **A `Localized` without a string throws only in a debuggable build.** Elsewhere the person reads the English text: a crash over one word is worse.
- **`compiled.py` reads the pinned catalogs with its own code.** The generator's code cannot judge its own mistakes.
- **Every text says who decided it.** A sentence that iOS does not have is `proposed` until the owner has seen it, and a release fails while one is left.
- **An iOS text without a use is counted, not a fault, until a release.** The screens come step by step.
- **"este %@" becomes "tu %@" in seven Spanish sentences.** iOS puts "iPhone" or "iPad" there, both masculine. "Tableta" is not.
- **Help ships no article until somebody read it for Android.** The generated file says `build: 0` and has no `since` or `changed`: they count iOS builds.
- **What a person may type stays iOS's,** also when it names an iPhone (`keys`, `asks`, `phrases`): it is searched, not shown.
- **The app has two languages and no other** (`localeFilters`): a library's Spanish or French would stand beside words we do not have.

## 2026-12-27: Signature checks may take variable time (SP-2)

- **`verify` does not run in constant time,** neither in Bouncy Castle nor in `OddSignatures`. No private key takes part in it. What reaches the branches is `S` and `k`, and `k` is a hash with the envelope's decrypted header in it.
- **What could leak:** how long a check takes depends a little on `k`. Somebody who already guesses a whole header could try to confirm the guess from many such times.
- **Why that is accepted:** for an account whose devices nobody has verified, the server can name the devices. A server that lies there can name a device of its own and read what is sent to it, which gives far more than a noisy time. Verification of the contact is the protection against both.
- **What was wrong before:** the first reason, that the maker of an odd signature always knows the header, does not hold when the server plants the key.
- **When to look again:** if a private key or a message's text ever reaches `verify`, or if the device list of an unverified account stops being the server's word.

## 2026-12-27: The engine spike (step 7.0)

- **One app per engine, not one app with both.** The sources above the hosts are the same. An app with both engines would give neither its own size, start or memory.
- **Both engines get the same cover.** A plain view in the tab's ground lies over the engine's view until the page's first drawing. GeckoView needs its own `coverUntilFirstPaint` in the same colour beside it: it tells the paint up to 60 ms before its surface has it, and on its defaults that surface was white for two or three frames (seen in two runs on the emulator, 2026-12-27). None of its calls marks the moment.
- **The server is Kotlin and reads the overlay's index.** It answers what iOS's test server answers, so F4.2 can take it as a start. It does not do what `in_turn` and `by_hand` describe.
- **Google's closed group stays out, and R8 is told so** (`-dontwarn com.google.android.gms.**`). Without that line a shrunk GeckoView build fails, because it names Google's FIDO classes.
- **Engines are compared by what the screen shows, not by what they say.** `postVisualStateCallback` tells that a page is ready to be drawn, `onFirstContentfulPaint` that it was: two moments. So a program outside both apps mirrors the display and reads every frame, and the server gives each answer a mark of its own to look for. Not `PixelCopy`: it would read WebView's window and GeckoView's surface in two ways, from inside the app that is measured. Not `screencap`: a picture takes longer than what is measured. The mirror uses the hidden call that screen mirroring over adb uses; it works for the shell alone, and the spike never ships.
- **The rule for the known wait was changed after its data had been seen** (Pixel, 2026-12-27). Only pages that a page of their own kind came before are compared now; the limit of 60 ms is the same. GeckoView's 400 ms page comes about 110 ms later after an 800 ms page, in its own commit too, so the old median measured the order of the pages. By the old rule both comparisons of that session fail: 339.7 cold, 308.5 and 309.9 warm, for a known 400. So that session proves nothing for G1. Both figures stand side by side in `docs/research/engine-spike-2026-12-27.md`, and the rules for the next session are fixed there before it.
- **The spike's server is no child of the terminal it was started from.** A terminal app asked every new local server below it for `/`, and each part failed on that request. The judge stays strict; the server has its own session, launchd as its parent and none of the terminal's variables, and still ends with the driver. A server that no browser knows yet is up while the phone comes to rest: whoever asks it ends the session.
- **Before each run the driver looks whether something lies over the app,** waits a minute for the person to put it away, and then ends the session. The name of another app is never written down.
- **What is left on the disk is a finding, not a fault.** The spike fails when a run proves nothing. What an engine does badly goes into the G1 record.
- **The engines take turns at going first, and a run waits until the device is quiet.** In the first run WebView always came first on a phone that had just started, and looked slower for it.
- **No new dependency.** Versions read in the official Maven repositories the same day: GeckoView 162.0.20261218144139 and `androidx.webkit` 1.18.0 are the newest stable ones, as pinned.

## 2026-12-27: SQLite as a module (C2.1)

- **SQLite's source is in the repo** (`core/sqlite-native/src/main/c/sqlite`, public domain), and CMake refuses a file whose hash is not the known one. The spike downloaded it: then a build depends on a server, and a new machine cannot build without the net.
- **CMake and the NDK are called by a small Gradle task,** not by the Android plugin. The module is a JVM module, because the host tests and the phone use one project and one set of flags. The versions of both are in `gradle/libs.versions.toml`.
- **A library is asked for by the attribute `plain.library`.** So no module reads another one's `build/` folder, and a module that builds none needs no NDK: the lint and the other tests run on test Mac 2.
- **An `arm64-v8a` release app has no `x86_64` library.** A debug app has both, for emulators on Linux.
- **The phone runs the very tests of the host,** not a second set. JUnit 6 has no runner for Android that we may use (the dependency table), so `JupiterRunner`, a JUnit 4 runner of 60 lines, hands them over.
- **`secure_delete` is FAST in the library, and the store of Messages turns it ON itself.** So the pinned iPhone code answers on a simulator, for the writer and the readers. For the browser's store that is the default of the simulator's own SQLite: **what a real iPhone answers is open.** `SecureDeleteTests` holds both stores against `contract/vectors/storage/secure-delete-pragma.json`.

## 2026-12-27: SQLite in Kotlin (C2.2)

- **`DatabasePool.open` and `close` suspend.** What is called `bootstrap…` blocks its caller, and is for the start of the app and for tests. A cancelled `open` closes again what it had opened; a cancel does not cut a `close` or a migration short.
- **Whoever holds something of a database is refused at once when he would wait for more of it.** That is every operation, also a `close`, inside the block of any other one of the same database: a read in a write, a write in a read, anything in the setup of a reader. Five reads that each ask for another one would wait for each other for good. What blocks is also refused in the rest of a connection's turn, where an unconfined caller goes on. A block that waits for another thread, which asks for a write, is not found out, as on iOS.
- **An interruption ends no wait of this layer.** The thread stays marked as interrupted. Otherwise the connection that comes later would belong to nobody, and a close would wait for it for good.
- **A function in SQL is refused the database,** as an observer is. It runs inside a statement's step, and could free that very statement. Swift forbids the same with its types.
- **A migration in which SQLite rolled back by itself fails, and is not marked as applied** (`INSERT OR ROLLBACK`, a full disk). That holds also when the migration caught the error. The SQL of a migration that works is the iPhone's.
- **A reset ends the cursor.** Its next step would run the statement again, and write a second row. iOS checks this for reading a column only.
- **`makeDurable()` waits at most `durableCheckpointWait` (2 s),** then fails as busy. The commits are safe from a crash all the same, and only this step is due again.
- **Observing is a cold `Flow`:** `database.observe(setOf("t")) { db -> ... }`. Each collector observes on its own. A read that fails for a passing reason (busy, full disk, input or output, no memory) is tried again after `observerRetryWait` (1 s) and hands over nothing meanwhile. Any other error ends the flow with it.
- **A file's observer may get the same value twice in a row, as on the iPhone; a list on a screen must not.** A commit between the wake-up and the read's snapshot is in the value and wakes one more read. The iPhone says so (`NativeWriters.swift:141-144`) and allows it in its test (`FuzzStressTests.swift:511`: values never go back, equal ones pass; `ObservationTests.swift:113-114`). A database in memory does not repeat for this reason, there or here. Its callers choose: `removeDuplicates: true` for the favorites (`Favorites.swift:93`), `false` for the sync outbox (`Sync.swift:856`). Here the same choice is `distinctUntilChanged()`: **whoever draws or writes out what it gets adds it** (04, E5).
- **A database that closes ends its flows without an error,** also one that waits for a change. An operation on a closed database fails with a kind of its own, `CLOSED`, so nobody takes it for a fault in the file. When the fetch itself reads another database and that one closed, the flow ends with that error. The idle close of a `RestingDatabase` ends no flow: a collector keeps it open.
- **A collector is woken on `Dispatchers.Default`,** never inside the writer's operation, where an unconfined one would be refused its next read. Its values still come where it collects.
- **`RestingDatabase` is the database of a profile.** Its first use opens it, and it closes after `idleDatabaseClose` (60 s, unmeasured) without an operation, a waiting one, an observer or a `keepOpen { }` around a pass. `whileOpen { }` is no use: it does nothing while the file rests, and the idle time goes on. One function opens it each time, so settings, functions and hooks are always the same. The databases of Personal and of Messages are plain pools and stay open.
- **`RestingDatabase` cannot see a cursor or a `Database` that a block kept.** Neither can iOS; both are forbidden. Nor does it know that it is being opened: the setup of its database must not use it.
- **A record's columns are written down, not reflected.** `Records` makes GRDB's SQL from a list of names. Where assertions are on, as in tests, a query of one's own is checked once for the right columns.
- **`DatabaseType` says how a column becomes a value.** Under a cursor SQLite converts, from a copied row only what iOS converts there. The recorded answers of GRDB (`contract/vectors/sqlite`) hold both, for eight types: an address is text on Android, so iOS's ninth, URL, has no twin.
- **A date is compared to the millisecond.** iOS counts seconds in a `Double`, Kotlin's `Instant` in nanoseconds. A number beyond `Instant`'s ends becomes the end.
- **Not ported:** iOS's binding taps (a tool of its tests; `trace` gives the SQL with its values) and `sqliteConnection` (the handle stays inside the layer).

## 2026-12-27: Tabs and windows (C1.2)

- **`TabStore` tells observers what changed, not that something did.** `observe` gives each changed tab and window with its value before and after, once per call on the store. A list that moves a row needs to know which row. `StateFlow` is not in the store, and this module has no coroutines library: one adapter in `AppServices`, the store's owner, makes the flows (plan 01, 2.3; step A1.3).
- **The store checks its thread, it does not lock.** The thread that makes it owns it, and every public member refuses another one, in a release build too: one comparison, too little to measure on the JVM (a look up takes 2 to 4 ns with it and without). iOS has the compiler for this (`@MainActor`).
- **What goes in is copied and what comes out never changes.** A Swift array is a value, a Kotlin `List` may be somebody's. `TabStore.tabs` alone follows the store, and checks the thread on each read.
- **`open` refuses the id of an open tab.** Taken twice, a private tab would stand in the regular list and be saved. `savedSession` leaves private tabs out of every list besides.
- **A private tab is taken in from no list of a saved session,** the closed list too. No app writes one there. It is the one place where a script of `tab-rules.json` differs on purpose; `ContractRulesTests.withoutPrivateClosed` says exactly in what.
- **An observer that throws goes to the thread's uncaught exception handler,** after every observer has heard every change, and the call gives its answer. In the app that ends the process, as for a database observer (SP-3).
- **`archiveIdle` finds the tabs that are due through `BackgroundWork`,** then checks every rule again on the store's thread, as iOS does after its hop.
- **A window's splits are JSON with the keys always in the order id, tabs, focused.** iOS writes them with an encoder that does not sort keys, so its own text changes from one launch to the next. The texts are the same bytes once the keys stand in the same order. Never compare the raw text of a row iOS wrote.
- **Profile names are compared as Foundation folds them,** not with `Normalizer` alone: Japanese voicing marks, Hebrew points and Indic vowel signs count as iOS counts them, or two phones could disagree on whether a name is taken.
- **Texts are equal as in Swift: two spellings of one letter are one.** `sameText` for a name or a title, NFC for a name's key.
- **Closing many tabs counts its work in tests.** The limits are steps per tab, not milliseconds, so they hold on any machine.
- **`GalleryRules`, the words of Close Other Tabs and its place in `ControlRules` came with C1.3,** and four of the 200 iOS tests of this step with them.

## 2026-12-27: Control rules (C1.3)

- **System Back has one order, in `BackRules`.** iOS has no such rule: there each surface has its own button or swipe. The order is the table of plan 03, 2.1 item 4. No step means that Back is the system's, and a surface that keeps Back for the system (the shield of locked private tabs, the intro's first page) hides everything under it.
- **A predictive Back holds on to what it began with.** The step, the thing it acts on, where that leads, the tab's navigation count and the window's layout count must all be the same when the finger lifts, or nothing happens. Each surface has an id that is new at every opening, a surface with pages also its page and a count of its moves, and the post viewer the tab and navigations of its own. The shell gives the ids and raises the counts. A check makes no garbage: it runs with every progress event.
- **Keyboard shortcuts:** the iPhone's Command and Control are Ctrl, Option and Control+Command are Ctrl+Alt (plan 03, 2.2 item 15): Meta is the system's key on Android. AltGr never counts as Alt. The rules of when a key acts are the iPhone's.
- **The unlock button always says "Unlock", with one lock glyph.** iOS names Face ID or Touch ID. Android does not tell an app whether a face or a finger will be asked for (plan 04, D8).
- **`opensSavedCopy` takes a `LoadFailure`, not an error code.** `NSURLError` codes do not exist here. The five failures that open the copy cover the same codes. The sentences of `LoadFailure` and the mapping of each engine's errors come with step 7.5.
- **No Android window has the iPhone Duo's vertical bar** (SH-052). `usesVerticalBar` stays in `ChromeState` for the shared cases, and the shell never sets it. So `barRestsForMessages` is always false in the app (MS-387).
- **The intro's row about unfolding asks for a `FoldingFeature`** (FE-029), not for size classes: a tablet is wide and does not fold.
- **The answer to the page appearance suggestion is a value** (`DarkPagesSuggestionRecord`). iOS keeps it in a store over its user defaults. Here the settings of `:core:storage` write it (plan 04, D8).
- **There is no rule for Handoff in `ControlRules`,** on iOS neither. The rows "From your phone" and "From your tablet" belong to `HandoffRules`.
- **`Localized` can carry a count.** The rules give the text and its number, and `localizedString(english, count)` picks the plural form. The lint checks every call: a missing number, a number too much and a text with any other argument are faults.

## 2026-12-27: The HTTP factory and the api client (C5.1)

- **One file makes clients.** `ClientFactory.kt` alone names OkHttp's client, and `sourceRules` refuses that name, and the system's own HTTP
  classes, everywhere else that ships. `ClientRules` has a row for each of the nine: which addresses, which headers, how many redirects. `PlainHttp` offers
  each in a shape of its own.
- **A header that a client's row does not name is refused,** not sent. So a new header is a decision, and a session cannot end up with a favicon.
- **`api` follows no redirect.** The iPhone lets the system do it. The server sends none, and a session must not travel with one (plan 01, 2.5).
- **What may change something goes out once,** with a body or without: every method but GET and HEAD. OkHttp repeats a request that a dead connection
  swallowed; for the others the engine decides, with its idempotency key. OkHttp also asks again by itself after a 408 and after a 503 with `Retry-After: 0`; it is kept from both, so every status is an answer.
- **A client of `api` lives as long as one account is signed in** (lead decision). The account's session makes it and closes it; the next account has other connections and
  another TLS context, so nothing on the line joins the two. Closing ends its calls with `CLOSED`.
- **The time of a call begins when somebody asks,** also while it waits for one of the library's 64 places, whose own limit begins later. An open stream takes no place.
- **An answer's limit counts twice:** on the wire, before it is unpacked, and unpacked.
- **Private tabs, and each profile, have connections of their own for what reads web content** (`GroupedClient`; the clients themselves come with C5.2). Private tabs ask for no suggestions.
- **The owner of a redirecting client is asked for every address,** the first too, and an icon that began with `https:` never goes on with `http:`, as on the iPhone.
- **The stream is pulled.** Nobody reads ahead of the caller: what is unread
  stays with the server, so there is no number of unread lines at which a stream fails. Lines come out as on the iPhone, one line feed at each end.
- **An ordinary answer has a limit of 32 MiB** (`messagesAnswerMaxBytes`, Android's own). The largest answer is a page of 500 queue rows.
- **`HttpFailure` has a kind and no words of the library,** whose messages name hosts and quote header values.
- **The test server's exception is a class that a release loses.** `LoopbackServer` takes `127.0.0.1` and `10.0.2.2`, the emulator's name for its machine, and
  nothing else, no name either. The source set `testServer` alone may name it; `debug` and `traffic` have that set, `benchmark` and `release` have `ownServer` in its
  place. `verifyTestCode` looks for the class in every finished release.
- **OkHttp's start-up initializer is taken out.** It loads a list of public suffixes at every launch, for a cookie jar that Plain never has. The manifest
  removes that one entry, and `verifyComposition` refuses a release that has it.
- **A name that takes long to look up** is bounded by the 60 s of the whole call, not by the 20 s of silence: OkHttp has no limit for it alone.
- **What it costs,** on the JVM of a Mac, against a server on the same machine: making the client 24 µs the first time in a process and 2 µs after that, so the start of the
  app pays nothing. The first call of a process 1.4 ms, which builds the library's client; a call on a kept connection 0.17 ms (95 %: 0.26 ms).
  No phone has measured it yet. The release has no code of OkHttp until something calls `api`.

### The other eight clients (C5.2)

- **Each has a shape that can do its row of plan 01, 2.5, and no more.** Nobody gets a client that takes any header. `transfer` alone takes headers, those the
  server returned, and refuses Plain's own names among them.
- **What is asked, and how, is the iPhone's:** the user agent of a link's card and of an embed's document to the letter, the `Accept` of an icon, two icons at a time from one
  site, 8 s for a card, 6 s for an embed, 8 s of silence and 16 s in all for an icon, 15 s of silence for comments and reports. Where the iPhone's system sends
  `Accept: */*` by itself, so does Plain. It also sends the phone's languages by itself; Plain sends them only with a page's files, as the engine says them.
- **Limits of Android's own:** a read of comments and a report end after 45 s in all (three times the silence, as `api`); an answer of a suggestion service has 1 MiB
  (`suggestionAnswerMaxBytes`); a read of comments has the 32 MiB of `api`.
- **An address is asked about as it is written and as it is reached,** the first one and every hop. "a.%6cocal" and a host in letters outside ASCII read differently in the
  two, and a host is public only if both readings are (the rule of icons, C1.6). The clients call the rule they are given for each of the two texts, when they differ.
- **Cookies and the referrer are made anew at each hop** of a page's file. The policy is the page's; a policy that a redirect itself names is not read. A cookie may hold letters outside
  ASCII, as a site may set it; every other header is plain ASCII.
- **A private session is a group of its own,** `Private(id)` with the name of the web engine's profile for it. A group that was closed stays closed: a request that comes late is refused, so it
  can never leave a connection to the next session. The same holds for a deleted profile. The engine makes the ids and uses none twice.
- **Closing a group ends its icons and its looks at embeds, and lets its downloads end.** A private download goes on when the last private tab closes, on the client it began with; its connections go with its end.
- **What comes over the wire has a limit too** for an icon, a document, a card (8 MiB) and an object of the store. An object is asked for with `Accept-Encoding: identity`: it is sealed, and the signature of its
  address names the host alone. A page's file has no limit, as in any browser.
- **Why a call was ended comes first.** After a time limit or a close, what its reader or writer met while it was torn away is not told.
- **A closed client's threads end with their work,** not a minute later, and closing starts none when there is nothing to close.
- **When a fetch returns, its reader is over,** after a cancel and a time limit too, and so are an upload's writer and its progress. So whoever cancels may delete the file.
- **One deadline for all of a fetch.** It begins when somebody asks: making the library's client, the headers and every hop are part of it.
- **An upload tells its progress as the iPhone does,** by a clock: every 250 ms, the first time after 250 ms, and not at its end. A download tells of its first piece and its end.
- **A download is a whole file, written through to the disk, or none.** What the storage refuses comes out as the storage's own error, never as a broken connection, for a page's
  file too.
- **The network log is a class that a release loses,** like the test server's exception. `NetworkLog` writes one line for each address asked or refused:
  `part=icons client=favicon host=example.com route=- hop=0 cookie=no authorization=no plain-client=no asked`. The host, and the first word of a route of Plain's own server, is all it says of an address;
  there is never a path of a site, a query, a value or a body. A private tab's line says `host=private`. Only the source set `traffic` may name it (`sourceRules`), and
  `verifyTestCode` looks for it in every finished release. The lines go to the system's log under the tag `PlainNet`. Whoever has `adb` on that emulator reads them, and Android shows an app's lines to no other
  ordinary app. No other build writes any.
- **What it costs,** measured as above (C5.1), on the JVM of a Mac: making all eight takes 1 µs; the very first time in a process 21 ms, which is the loading of their classes. The first icon of a
  process 88 ms, which builds the library's client with the system's certificates; the next ones 0.10 ms (95 %: 0.18 ms), with the network log open no more. Nothing makes them when the app starts:
  whoever needs one first makes it, off the main thread. Not measured on a phone.
- **OkHttp's list of public suffixes is left out of the app** (`ignoreAssetsPatterns`), 42 KB packed. Only its cookie parser and `topPrivateDomain` read it; `sourceRules` refuses both, and
  `verifyTestCode` refuses an app that holds the list.

### nativeTrafficCheck (C5.3)

- **The map reads compiled classes,** each module's own, before R8 (`NativeTraffic.kt`, with the ASM that Android's plugin brings along). So an alias, a lambda, a method that is handed on and Java are all seen. A
  caller is named by its outermost class, because lambdas and coroutines have numbers for names. Not seen: Java's reflection, native code, and what a library does by itself (2.8 and `verifyComposition` hold those).
- **What the map does not know is loud.** A call into a package where networking lives (`java.net`, `javax.net`, `java.nio.channels`, `android.net`, media3, ExoPlayer, Coil, Glide, Picasso), a call that takes or gives a `java.net.URL`, and Android's own loaders
  (`MediaPlayer`, `VideoView`, `MediaMetadataRetriever`, `MediaExtractor`) fail until somebody has looked the call up and written it down in `NativeTraffic.kt`: as harmless, or as a call that needs a row. A page that Plain tells the engine to load needs a row too
  (17, or 6 for a page that nobody sees). A call is judged before doubles are left out, because two constructors of one name need not do the same.
- **Two tasks.** `nativeTrafficMap<Build>` needs no R8 and is part of the lint, for both editions of `prod…Release`: a new caller without its row fails the lane that wrote it. `nativeTrafficCheck<Build>` is the last task of a store build. `nativeTrafficCheck` is both editions.
- **A bundle is looked at first and handed out then.** The check is the last transform of Android's plugin for the bundle (`SingleArtifact.BUNDLE`), so only what it lets through is written to `outputs/bundle`, byte for byte, because the bundle is signed already. It takes an older
  bundle away before it looks. The record names the bundle's SHA-256. The look for test code is part of the same task: with two of them in a row, a refusal of the first would leave the older bundle of the second lying there.
- **"In the app" is what R8 left,** not what a module holds: a client that is built and not reached yet blocks nobody. A caller whose part waits passes only when R8's `usage.txt` lists it as removed **and** `mapping.txt` names it nowhere, no class inside it and no line of its code.
  The first alone is not enough: "removed" there means that the class is gone, while its code may live on in another one. In the fixture's build that was so for 142 of 12,995 classes, `PlainHttp` among them. The map gives R8 a rule for each such caller
  (`-keep,allowshrinking,allowobfuscation`): it may go, but its code may not move into another class. This is a precaution: in the test's build `mapping.txt` named all six kinds of caller without the rule as well (inlined, in a lambda, a reference, a coroutine, with a name past ASCII). The rule costs a shipped app nothing, because there each of them is gone. A caller that neither list names, a list that is missing or empty, and a build without R8 are refused.
  When a client is in the app and none of its callers is, the build is refused as well, because then the map has missed somebody.
- **`usage.txt` has no name in the API of Android's plugin.** With 9.5.3 it lies beside the mapping file, and the check takes it from there. If a later version moves it, every store build fails and names the file it looked for.
- **`gradle/native-traffic.tsv` has the parts** with their row, builds, state and step; `docs/data-safety/native-calls.txt` has the callers, each with its part. Both halves of the check read the same table, a test holds it against the table of plan 06, 5.3.2, and the
  lint fails when a part waits though its step is done.
- **A line without its call fails too:** it would excuse the next class of that name.
- **A shipped build names its server as a constant.** Each `PlainServer.of` must get the text `api.plainbrowser.com` right where it is called.
- **A part has three answers:** passed, failed, and not proved, when its own client was not seen or one of the requests that its piece names (client, server, method, path) did not arrive. Only the first is a pass.
- **Silence is a record only when somebody listened.** The log's first line says that it is open, for which run, and what the app is by its own `composition.json` and build type; its last one, which the app writes when the shell asks for it, says how many lines came between.
  Without both, with a line lost, or with an app of another edition, the part fails. The session's record has the SHA-256 of the APK and what that APK said it is.
- **A request counts before anybody looks at its method,** and one that the session does not know fails, as does what is no request at all.
- **A part that plays a private tab wants its client private,** each time: a line with a host there is a fault.
- **The session installs its own app and refuses to run where that app is already,** so it never takes somebody's data away. It clears no log: each start has a time from which it reads.
- **The front is one address for `/v1` and the file store.** The pinned server's own requests to the store are told apart by their signature in the header and are not counted. The front does not check a signature of an address; the pinned server's tests do that.
- **The session's own proof is a source set of the app,** `trafficFixture`, joined to `traffic` by `-Pplain.trafficFixture=true` alone, under an app id of its own. Only that build's compilation gets every client; any other with the switch is refused as without it. It has good and bad callers; two of the bad ones pass by every client of Plain, so that only the servers can see them.
- **A request at a site is given to a client by its path,** and judged by that client's rules, whichever part is played. A line of the log holds no path of a site, on purpose, and a site cannot tell who asks; but each path that the stand-in's pages
  offer is offered to one client, and the part's piece says to which. So a part that never showed is "not proved", whatever another client did meanwhile, and a client whose request arrives without a line in the log is a fault. What code outside the
  clients asks at such a path is seen when it carries what that client may not, or when the client itself has no line; else it passes for the client's own.

### Redirects as the iPhone's system follows them

Measured with `URLSession` on macOS against a server on 127.0.0.1, for the clients that follow any (300 and 305 are answers, not redirects):

| Status | GET | HEAD | POST | PUT, PATCH, DELETE | The body |
|---|---|---|---|---|---|
| 301, 302 | GET | HEAD | GET | as it was | goes on with PUT and PATCH |
| 303 | GET | GET | GET | GET | is left out |
| 307, 308 | GET | HEAD | POST | as it was | goes on |

It follows 20 and gives up at the next. An empty or missing `Location` makes the 30x the answer. It takes `Authorization` away at every hop, to its own origin too, and
sends every other header on, `Plain-Client` among them. Here nothing goes on: each address gets headers made for it. It takes a name and password in a `Location`; here that is
refused. A GET whose connection breaks it asks up to three times, a POST once. OkHttp asks again only when the connection was a kept one, and the engine
decides the rest.

## 2026-12-27: Signposts, guards and probes (F5.1)

- **`android.os.Trace` and not `androidx.tracing`.** Checked 2026-12-27 against the sources of 2.0.5 and Google's pages: from API 29 on the
  library's old calls only pass to `android.os.Trace`. Its new in-process tracer writes a file of its own, which no system trace holds, and
  our metrics read the system trace. The library stays allowed and unused.
- **An event is a section that ends at once.** Neither API has a public instant event.
- **The app marks through `Signposter`, never through the tracing API.** `sourceRules` refuses the tracing API outside
  `TraceSink.kt`. Every interval has a number of its own, so it may end on another thread, and two of one name do not mix.
- **An interval that began before the recording has no end in it.** `begin` gives `Interval.None` then, and its `end` does nothing.
  `CheckedSink` hears of every interval, so it remembers which beginnings it sent on, and sends no other end.
- **No free text can reach a trace or the log.** A name is a `Signpost`, a failed write's place a `WriteSite`: value classes that only
  `:core:signposts` can make, and there only in the lists `Signposts.kt` and `WriteSites.kt`, from plain texts. A detail is an enum's
  constant. An error's domain comes from the list `ErrorDomain`; every other error is "other", its class and its message are not said.
- **The names are getters (`val launch get() = Signpost("launch")`).** A stored value would build all 627 when the first one is used.
- **`OpenIntervals.arrived` wants the interval that `begin` gave,** so a late keyboard does not end the next interval of that name.
- **Marks, `HardwareProbe` and `WriteFailures` stay in a release build,** as on iOS. The guards, `CheckedSink` and `IdleProbe` are in the
  `debug` source set, so a release has no code of theirs.
- **StrictMode ends the app after the looper message that did the work,** not at the call. A failed check of ours throws at the call.
- **Starting an app with the address of a saved file may read the disk on the main thread, and only that call may.** Within it Android asks the file's owner for the right, who reads a
  database in a process of its own; StrictMode counts that as the caller's.
- **An app that was not guarded still dies of network work on the main thread,** in every build: Android's own rule.
- **`plain.releaseTests` exists because a debug build says nothing about cost:** there a mark costs five to eight times as much.
  Measured on test Mac 2's arm64 emulator, API 37.2 and 35, 2026-12-27, release build, the median of 9 rounds:

| | no recording | while a trace records |
|---|---|---|
| `begin` and `end` | 7 to 9 ns | 0.7 to 0.9 µs |
| `event` | 5 to 8 ns | 0.8 to 0.9 µs |
| `MainThreadGuard.check()` | 2 to 3 ns | the same |

  An empty round costs 2 to 3 ns of that. No mark makes an object (counted per thread, with a control that makes one). A phone's numbers come
  with the device pass.

## 2026-12-27: Shared commands and links (C3.1)

- **A link is read by a small parser of our own, `LinkText`.** On iOS the system's `URL` stands between a link and Plain: it repairs some damage and refuses other. `java.net.URI` refuses pages that the iPhone opens, and `android.net.Uri` refuses nothing. The parser does what `URL` does on macOS 27, found by asking the pinned Swift: 57,614 links and 367 searches gave the same answer. 2,430 of the links and the searches are in `plain-link-answers.json` and run with every test.
- **A host with letters outside ASCII goes through a seam, `HostNames`.** iOS opens `bücher.de` as `xn--bcher-kva.de` and refuses names like one with a right-to-left mark. The table for this is in Android's ICU, which a JVM module cannot call. The router hands in our own table, `Idna`, which gives the answers under `hosts` in the same file.
- **An id with a zero byte in it is refused.** No chat has such an id and no app of ours writes one.
- **A tag may hold a letter of any script, as on iOS, but the newest letters depend on the Unicode table of the phone.** Plain's own tags are base64url.
- **A tag that is there but cannot be read (`a=%FF`) opens the Messages list,** as every unreadable tag does (plan 01, 2.3). No app of ours writes one.
- **Links with a user name, percent escapes or brackets in the host open.** Plain shows and decides by the host the engine committed (plan 01, 2.3), never by the text of a link. A backslash before `@` is where an engine and `URL` read two different hosts: `PlainLink` gives out the address with `%5C`, which both read alike.
- **`from=app` counts in a debug build only,** as on iOS. The module cannot see the build, so the app tells `PlainLink`.
- **A damaged `plain-row:` address opens the Messages list; only an address of another scheme is no command.** `PlainRow` checks the form of every field. Whether a site can have comments, and whether the account is the one signed in, is asked when the command runs.
- **The operation of a tap is called `open`** in a `plain-row:` address. The plan had no name for it.
- **A command says its kind and nothing else when it is printed.** `toString` gives the signpost name, so no address, word or id of a link can reach a log by accident.
- **A broken rule counts as noticed only by a failed assertion in the tests of its file.** A time limit that ran out, an exception and a failure elsewhere do not count (`scripts/lib/mutants.py`).
- **The lint holds each break to its line** (`scripts/lib/mutant_rows.py`): a line that has moved on would leave its rule without a proof, and nobody would hear of it before the next run.

## 2026-12-27: Small rules (C1.6)

- **What the pinned iPhone code answers for made-up text decides, not only its tests.** A small Swift program was compiled together with the pinned sources and wrote its answers down; `SmallRulesTraceTests` compares ours with them. A sample is in the test resources, the long files are read from the folder in `SMALL_RULES_PROOF`.
- **Listen cuts sentences with rules of our own** (`SentenceBreaks`): Unicode's sentence rules, less the breaks after an abbreviation. iOS leaves that to Foundation, and Android's `BreakIterator` has the Unicode version and the lists of the phone and is not there in a JVM module. The abbreviations are those of the language that Plain speaks, not of the page, as on the iPhone. The longest abbreviation at the end of a word counts, and only where no letter stands before it (24,000 made-up paragraphs answered by the iPhone).
- **The words of a person's phone come from outside** (`PhoneWords`: months and countries). The English names of the countries are a list of our own (`RegionNames`, as the iPhone has them), because phones differ in them. Everything else that a form gets has the digits 0 to 9 in every language.
- **A card has no place for a security code,** and `toString` of a card, an address, a field, a capture or a reading names no detail. A date of a card is a `java.time.YearMonth`: a card is good through its month, so no day and no time zone take part. Today's comes from outside.
- **Addresses of numbers are read by code of ours** (`IpAddress.kt`), as the C functions of the iPhone read them. `InetAddress` may ask the network for a name.
- **A digit of a card number is whatever Unicode knows as a whole number** (`WholeNumbers`, a table of what Swift answered for all of Unicode): raised, circled, Roman, of any script, of China too. Java's own digits missed most of them, so a card typed as "424242424242424²" stayed in an address, and addresses sync. The table is ours because a phone's Unicode may be older. After a pin whose system has a newer Unicode, record it again and run `tools/parity/whole-numbers.py`.
- **One difference from the iPhone stays.** An icon's key for a host typed in Unicode is its ASCII form here and percent-encoded there; pages have the ASCII form in both, so no key changes. The trace test compares both forms. Characters are counted as Swift counts them (`Graphemes`, C1.5), Indic letters bound by a sign too.
- **An icon is downloaded only from a host that is public in every reading:** as it is written, up to its first letter outside ASCII, and as the download reaches it, in ASCII and with its percent escapes read. The trace test names the lines for which that decides ("an icon of a local name") and takes no other difference.
- **Listen compares a title with the text's beginning as Foundation does:** marks after a letter do not count, marks at the very start do. One thing is not copied: Foundation takes the old sign U+0344 at the start of a text for any of its parts.
- **`ShortTitles` uses coroutines** for the one queue of the model. A writer that throws has no answer for its own title, which is not asked for again, as after a refusal on the iPhone; the titles behind it have their turn. Only the end of the scope ends the queue. Two spellings of one title share an entry (`ShortTitleKey`).
- **The words of countdowns are in `:core:browser-core`,** though the iPhone has them in its UI: `CountdownWording` takes names, times and written dates, and knows no chat. `CountdownAnswer` stands beside it with the ids that are sent.
- **`Localized` takes texts as arguments** beside whole numbers, so that a rule can say "Save Visa •••• 4242?" without knowing a language.

## 2026-12-27: Messages: bytes, JSON, ids and texts (M1.1, M1.3, M2.1)

- **Every refusal is a `MessagesRefusal`.** It names its reason and never what was refused, and has no cause. None of the types prints its content: `JSONValue`, `Bytes32` and the keys say only their name.
- **Reading and the check of the numbers are one step** (`StrictJSON.parseWire`). The iPhone has a second pass over the bytes (`validate`). A number that the wire may not carry has a reason of its own, `BadNumber`, which comes after every other fault.
- **Base64url is read by a few lines of our own, strictly.** The JDK's decoders take a missing padding and stray bits at the end, and their input and output would be more copies of a secret. The padded form, which carries only hashes, is written again with the JDK and compared.
- **No test of this module clears an array right after comparing it.** On the JVM of a Mac the compiled comparison was not reliable then. Android's runtime has another compiler. Whoever writes such code tests it with many rounds.
- **Names in an object are the same when their characters are, one by one.** `{"é":1,"e\u0301":2}` has two names, on the iPhone too.
- **Half a surrogate pair becomes U+FFFD** in a text that a person typed. A Swift text cannot hold one. In JSON it is refused, as on the iPhone.
- **`\r` and `\t` are written as `\u000d` and `\u0009`.** Both read the same. What is signed is the text that was sent, never one that is written again.
- **`ShownName.bare` counts characters of ASCII,** because handles are ASCII.
- **Not ported:** `sameValue` and `withoutNotes`, which only the iPhone's tests use. `mention_ranges` and `mention_words` of `text-rules.json` came with M2.4.

**Unicode on Android 15 to 17.** The app has no table of its own (owner, OQ-51), and phones differ: Android 15 has Unicode 15.1 (developer.android.com). Google's pages name no version for 16 and 17.

- **What is written out in the code is the same everywhere:** the characters that a text loses, White_Space, the skin tones, flags, keycaps, tags and the joiner. What has the shape of an emoji sequence is one character, so a reaction needs no table of graphemes.
- **The phone is asked for three things:** whether a character is an emoji, whether it takes a tone, and where the first character of a received reaction ends (`EmojiProperties`, `GraphemeSegmenter`). Compared in Unicode's own files, 15.1 with 16 and 17: no character that 15.1 knows gained or lost one of the first two, or its place in NFC.
- **A reaction that arrives may be newer than the phone:** a character of U+1F000 to U+1FAFF that the phone does not know counts as an emoji, with a skin tone too. Otherwise an Android 15 phone would lose what a newer iPhone sends rightly. The other way costs nothing: a tone on an emoji that takes none (U+1FAE9 with a tone) is taken by an Android 15 phone and refused by an iPhone, and no keyboard writes it.
- **A reaction that a person sends must be an emoji that this phone knows,** judged as the iPhone judges it.
- **Uses are counted by the lenient rule** (`reaction_uses`, M2.8): what is shown as received also counts. A phone with an older Unicode must keep the uses that a newer phone of the same person wrote. A use still has to be one single emoji. The quick row offers only what this phone's own sending rule accepts: an emoji it does not know yet stays counted and is passed over when the row is drawn.
- **What can still differ:** a new symbol there that is no emoji is taken by an older phone, and a text with a character newer than the phone keeps the spelling it came in. Neither touches a signature or a hash: those are made of the bytes that were sent.
- **The Android half is `PhoneCharacters` in `:engine:messages-android`:** `android.icu`, one object for all three questions. The tests of the core use tables of their own (`PhoneTables.kt`), since the JVM has none; `PhoneCharactersTests` compares these with a phone's for every character of Unicode, and runs the cases of `text-rules.json` there. A phone with a version of Unicode that the tables do not know fails that test, so that somebody looks. Passed on 2026-12-28 on a phone with Android 17 (Unicode 17.0) and on the emulator with Android 15 (Unicode 15.1).
- **43 characters of the iPhone's are not on Android 15,** none is missing on 17. 14 are emoji (seven of Unicode 16, as U+1FAE9, and seven of 17, as U+1FAEA), 29 are arrows, chess pieces and signs. What the owner of such a phone meets: a friend's reaction with one of the 14 arrives, is kept and counts; it cannot be sent from there. How it looks depends on the font, not on these rules: if neither the phone's font nor `emoji2`'s has it, an empty box. Drawing is MS-326's and is not built, so nobody has looked at it yet.

## 2026-12-27: Messages: keys, device lists, prekeys and trust (M2.2)

- **Bouncy Castle 1.87 is linked into `:core:messages-core`** (SP-2), its lightweight API only, with no JCA provider. SHA-256 and SHA-512 come from the platform. Everything goes through one object, `Crypto`. There is no way to give a signature or a seal its random number.
- **`Crypto.verify` says what CryptoKit says,** also to keys and signatures that no honest signer makes: `OddSignatures` judges those. The 35 cases of `signatures.json` hold, and Bouncy Castle alone differs in 9. If a new version agrees with all, the test says so and the check can go.
- **A private key is a `Secret`:** no getter, no copy, no text, and `close` clears its bytes. Closing it while it is read is a mistake of ours and throws; the bytes are cleared when the read ends. Bouncy Castle and the JVM make copies that nobody can clear.
- **A pin never changes.** `ContactTrust` is a value, and each step gives the next one with its outcome. On the iPhone it changes in place. So a step that is refused cannot leave half a change. The collections in it, and in every other value of the module, are copies that nobody can change, as Swift's are.
- **A stored pin has a format of its own** (`plain.android.pin.v1`, MS-012 allows it): canonical bytes, not the iPhone's JSON. It never leaves the phone. Reading checks each signature and link again and that the parts agree. Bytes that are not exactly what would be written are refused, and the caller then builds the pin from the stored lists, as the iPhone does.
- **Numbers above what a time can be are refused.** A prekey whose window would end after that is refused, a list cannot follow version 2^64 - 1, and the windows to make end there.
- **The places of a removal and of a list are one type,** `Place`. The iPhone has two of the same shape.
- **`init(snapshotHead:)` is not ported:** Android has no snapshot file (MS-033).
- **Left to later steps:** who gets a message (`AudiencePlanner`, `ResendRules`) to M2.5 with two of the iPhone's trust tests (`aMemberWithNoUsablePrekeyIsWaitedFor`, `audienceExcludesChangedAccountsAndSkipsDormantDevices`), sealing to M2.3, the storage of keys to M6.1, `trust-check.json` to M11.2.
- **The walk over the trust rule is the iPhone's:** every pin that can be reached, with every event and every entry of the record, against its statements 1 to 8. The own account and the first contact without a chat are not in that walk and have small tests of their own.

## 2026-12-27: Design tokens (P3-01)

- **The iPhone's palette is asked, not read.** `tools/parity/palette.py` builds the pinned Swift into a small Mac Catalyst program and writes what each colour is in each of the eight looks (light or dark, private or not, higher contrast or not) to `contract/generated/palette.json`. A reader of Swift text would have been a second guess at what the code means. `label` and `secondaryLabel` are the system's and Catalyst gives the Mac's, so a simulator run writes them, in the four looks, to `contract/vectors/browser/system-colors.json`, and `PaletteTests` holds ours to it.
- **`Palette.x[look]` is a read of an array.** A `Look` is a number with three bits. Views and Compose use the same object.
- **Higher contrast begins at 0.5** of Android's setting, which runs from 0 to 1. The iPhone has one switch.
- **Private colours belong to the design system.** `sourceRules` refuses `Palette.coal…`, `Palette.private…` and Coal's numbers anywhere else. A screen asks for a role; `Context.withPrivateLook(true)` or `PlainTheme(isPrivate = true)` makes it Coal's.
- **Private wins.** A `PlainTheme` is private when a private view is around it, or a private `PlainTheme`, also the one that opened the dialog or sheet it stands in. It hands its views a context with the private look. The one way out is to say it: `PlainTheme(isPrivate = false)` or `withPrivateLook(false)`. The iPhone's trait goes down to everything by itself; here a window made by Compose has a context of its own, so its content begins with `PlainTheme`.
- **A surface follows the phone while its window stays** (`View.followLook`, `Paper.applyTo(view)`): it listens to its context's configuration and to the contrast setting while it is attached. A drawable cannot hear of either. Becoming private is not such a change: private parts are made with a private context.
- **The paper tile is made on a thread and kept as a software bitmap that is sent to the graphics chip at once.** The plan says `HARDWARE`; a `HARDWARE` bitmap needs a second copy, and `prepareToDraw` sends this one ahead of its first frame too. Not measured yet (P3-06, F5.4).
- **Glyphs: Google's Material Symbols Rounded, where one shows what the iPhone's sign shows.** The table is `scripts/glyphs.tsv`; the closed-eye P is the iPhone's own drawing, in its three scales.
- **Signs that Material draws in another way are drawn by us** (`own(…)` in `scripts/glyphs.tsv`, `scripts/gen_glyphs.py`), so that a sign looks the same on both phones: a slanted chain, a star on two squares, two bubbles, a chevron in a square, a steep check, a pin, a bell, a pencil. Each is made from the plain idea of the thing and from numbers of our own. Apple's licence does not let an SF Symbol be copied or traced for another system. All have the lines of the set, 1.5 and 2 dp.
- **A sign is as large as on the iPhone, and its lines are as thick.** `scripts/glyphs.tsv` records the larger side of each sign's ink there and how thick its lines are, and `scripts/gen_glyphs.py` makes ours so. The page sheet shows its signs 1.222 times as large, where the iPhone's lines are hardly thicker, so each of them has a second drawing with finer lines (`_button`). `tools/tests/test_glyphs.py` measures every drawing against the table. Translate and Read Later are wider there than a glyph's box, so ours end at it.
- **A glyph's size is taken from the text's size in pixels,** then the box and the symbol's scale, as the iPhone does. Android makes large text grow less than small text, so a box in sp would come out too small: 36 for 41 dp beside body text at 200%.
- **The serif is called Plain Serif.** Adobe's licence keeps the name "Source" for unchanged files, and ours is cut to Latin, Greek and Cyrillic and to weights from 400 up (552 KB). The licence texts of the font and the glyphs are assets, because the release build takes unused resources away.
- **The serif's weight and drawing are fitted to the iPhone's titles.** Weight 620, and of the font's drawings for a size the one for 0.7 of the drawn size, 16 at most: strokes and widths are then within 3 % at 17, 22, 28 and 36 dp, in Spanish too, without letter spacing. The drawing for the same size is up to 6 % narrower and 10 % thinner.
- **The launcher icon is a drawing of the iPhone's icon without its glass rim.** Android cuts its own shape and has no such light. `scripts/gen_android_icon.py` makes it from `Brand/` and compares: 0.43 of 255 apart on average.
- **Whose words they are decides the side a text begins on.** Plain's own labels follow the screen's direction; text from outside (page titles, messages, names) follows its own words; centred text stays centred. A `TextView` left alone goes by its words, so the mirrored token screen had Compose's text on the right and the Views' on the left. `setTextStyle` does not set it: `viewStart` would undo a centred text. How to write it: plan 03, 2.5 item 10.
- **`androidx.activity` is 1.13.1 in every variant.** Material alone asks for 1.8.2, so the release had an older one than the debug build that is tested, in the part that does back gestures and restored state. A constraint in `plain.android.compose` sets it, and `sourceRules` reads the lock files and refuses a library with another version by build type.
- **Compose brings one native library,** `libandroidx.graphics.path.so`, so `browser-mlkit-off.txt` names it. The lists of the other builds name it when they are written.
- **Plain Dev opens with the design tokens until there is a browser.** The screen is in `app/src/devFullDebug`, so no other build has its code. `verifyComposition` refuses it in every build that may leave our machines, should somebody move it. Step A1.1 takes its launcher entry.

## 2026-12-27: Address and search rules (C1.5)

- **Addresses are read by Plain's own `WebAddress`,** which cuts, repairs and writes an address as Foundation's `URL(string:)` and `URLComponents` do. The iPhone's rules lean on what those repair: `java.net.URI` refuses such text and `java.net.URL` keeps it as it is. A probe on the iPhone's Foundation and the pinned rules recorded 1,730,334 lines of answers. 1,709,637 are compared with ours and none differs. 20,697 are left out, each only where ours really differs: 15,286 with a sign that is private or newer than the JVM's Unicode, 5,374 addresses without a scheme, 33 with empty brackets, 4 with an empty port after an IPv6 address. In the lists of letters and digits 14,827 code points that the JVM's older Unicode knows differently are counted too. `AddressTraceTests` compares ours with them, and counts what it does not compare by its reason. A sample is in the test resources, the long files are read from the folder in `ADDRESS_RULES_PROOF`. They were recorded before an engine of one's own with `%s` in front of its path was refused, so such lines need a new recording first.
- **International hosts have a table of our own** (`Idna.kt`, `IdnaData.kt`): UTS #46 with Unicode 17, as the pinned app's system has it. `java.net.IDN` follows the rules of 2003 ("faß.de" becomes another site), and Android's newer class has the Unicode version of the phone and is not there in a JVM module. So `HostNames`, the seam of the links (C3.1), needs no ICU: `HostNames(Idna::toAscii)` gives every host the iPhone's answer (`HostNamesTests`), and the router (A1.5) passes that. A name can be hostile: a host past the 2048 bytes that Foundation has room for is refused, and a label too long for 63 signs is refused before it is encoded, which takes the square of its length. The table is data of Unicode, Inc. under the Unicode License v3, and `tools/parity/idna-data.py` makes it. A newer Unicode is taken with a new pin, not before: one host must be one host on both phones.
- **No e-mail address, login or long number goes to the suggestion service,** wherever it stands in the text (`SuggestionPolicy.hasPersonalText`): a word with
  something before its `@`, or nine digits that only spaces, dashes, round brackets and single dots part. A bare `@name`, a date and a range of years are searches.
- **What may be sent is decided by Swift's characters** (`Graphemes.kt`, Unicode 17, from the same script), not by Java's `\X` or a list of signs that extend others: a sign that nobody sees must not make a search of a machine's name, on no version of Android. A letter newer than the phone's Unicode counts as a letter, so in doubt nothing is sent.
- **The public suffix list is code of ours made from the copy in `contract/`** (`tools/parity/public-suffix.py`), as three sorted texts that are searched where they lie, without unpacking. MPL-2.0; its notice is in the file.
- **`Frecency` counts with `StrictMath`:** `Math.exp` may differ in its last bit from phone to phone, and a key is saved and synced.
- **`:core:browser-core` uses kotlinx-coroutines-core,** for `SuggestionClient` alone. A request that a newer key press ends is what coroutines are for. `TabStore` still has none (C1.2).
- **`SuggestionClient` gets its `HttpLoader` and its clock.** The app's clock must go on while the phone sleeps, as the iPhone's does, or yesterday's suggestions stay fresh. A request is given up when its time is over even if the loader does not stop. The iPhone's client is an actor; ours numbers its calls under a lock, and only the newest number may ask or show anything. Loaders run on `Dispatchers.IO` whatever dispatcher the app's scope has, never under the lock; the scope only says how long they live, and a failed request does not end it.
- **The cache of suggestions compares the typed text with its 64 answers** instead of making a key for every beginning of the text, as iOS does. The answer is the same: the longest beginning wins.
- **Rules that differ from the iPhone's, all in text that nobody types:** text without a scheme is no address where the caller has a page's address in hand; `withHost` drops an empty port after an IPv6 address, where the iPhone keeps its colon, and no such address is ever corrected; empty brackets (`[]`) are a host without a name instead of none; and signs newer than the phone's own Unicode count as letters in what may be sent, and as none elsewhere.

## 2026-12-27: Layout and chrome rules (C1.4)

- **A window is regular from 600 dp wide and 480 dp high** (`WindowClass`). iOS has size classes; these are the medium classes of Android. A window of 620 by 900 is regular and has the phone bar all the same: the top bar needs 640.
- **No window has a status corner.** Android's status bar spans the width. `StatusCorner` and everything that follows from a corner stay for the shared cases, and the shell passes none. A desktop window's own buttons are `occlusions`: the bar and the row keep clear of them on the side where they are.
- **A fold that separates is a gutter, a hinge flat too,** and several folds are allowed (`DuoLayoutInput.withFolds`): the one nearest the window's middle divides two pages, and the bar crosses none of the others. The iPhone Duo has one fold.
- **What is drawn on every scroll frame is one number for each call,** not a pair or a transform as on iOS, and makes no garbage. `RulesAllocationTests` counts it.
- **A number that is none goes the way it goes in Swift.** A page or a window without a size gives one. The ported guards say what has to hold, as Swift's do, and `swiftMax` and `swiftMin` stand for `kotlin.math`'s, which answer otherwise.
- **The records of the frameless hint and tip are values.** iOS keeps them in stores over its user defaults; here `:core:storage` writes them. iOS also moves an old key (`retiredKey`); no Android build ever wrote one.
- **Moments are a `Duration` since the phone started, sleep counted,** as in the other rules. A push's delivery time is an `Instant`: the system gives a date.
- **A launch is decided once, in `LaunchDecision`.** iOS spreads the same table over three files. A first run waits for its pictures 0.35 s as on iOS, but never past 300 ms from the start of the process, less one frame: Android counts a launch from there.
- **The sticker's life is a class of its own, `InAppNoticeStand`.** On iOS it is part of the view controller, so its tests are new. How a card on its way out ages is drawing, and stays with the view.
- **What a push is comes to these rules ready made** (`InAppPush`). Reading its payload belongs to Messages.
- **A window is recorded until the system says that it is not** (`ScreenRecording`): registering can fail on Android, and then only the neutral words show.
- **`PrivatePixels` has no counterpart on iOS.** There the app draws the picture for the app switcher; here the system takes it. Each thing that draws is an owner of its own. It is off before the first private frame, and back two whole frames after the last owner left, never while the window is away. An owner that never leaves keeps it off.
- **`WindowTable` closes tabs only on a proof** (plan 03, 2.3 item 7). iOS says when a window is discarded; Android does not. The person's own finish, no task in two looks a second apart, and another window open: otherwise the window keeps every tab and is offered in the list of windows. A window closed before the read closes with its own tabs and no stored ones (see "Stored tabs (E4)"). When the last one goes, or all at once, nothing closes. A task keeps the window it claimed; where its first intent and the record of an earlier process name two, neither is the task's, and both are offered in the list. The class holds ids only; `WindowRegistry` (P3-29) carries the answers out.
- **`ChatLinkRules` answers with the page's `PageAsk` too,** so a comment's page keeps the side pane's width and a chat's link narrows it, as on iOS.

## 2026-12-27: Launch arguments and test isolation (F4.1)

- **An isolated run is decided once per process.** The first question to `TestIsolation` fixes the answer. A second start with other arguments,
  or with a fresh reset, ends the app: half a process on a person's store and half on a test's is the one thing that must not happen.
- **A name a build does not know ends the launch,** with the number of values behind each name checked too. `debug` takes every name.
- **`verifyTestCode` reads the finished app,** the code and R8's list of names (the APK's here, a bundle's in `nativeTrafficCheck`): no class of `measure`, `debug`, `traffic` or `benchmark`
  and none of their words. The same look must find them in `benchmark` and `traffic`, or it fails: a look that finds nothing proves nothing.
- **`gradle/isolation.tsv` replaces iOS's `check-isolation.zsh`,** as a table that `sourceRules` reads. A row that names a file no longer there fails.
- **`-PlainTestServer` is accepted by `debug` and `traffic`,** and read in the source set `testServer` that only those two have (C5.1, below).
- **UiAutomator 2.4.1** drives the UI tests: the one library that reaches other apps and the system's own screens.

## 2026-12-27: The UI test app and its server (F4.2)

- **`TestServer` answers from the iPhone's saved answers,** and builds the pages with state from the same texts. Its tests compare every route,
  every kind of request and every sequence of `contract/test-pages/index.json`.
- **It runs inside the test's process on the device.** The app reaches it as `localhost`, so a run needs no port of the Mac and no `adb reverse`.
- **What the tests' windows need beyond the app** (notifications) is in the manifest of `measure`, never in a release.

## 2026-12-27: `check.sh` in three tiers (F4.3)

- **UI tests run with `am instrument`, not with Gradle's connected tasks.** One build serves every emulator, a failure is tried alone in seconds,
  and the run sees each test start and end, so a crash has its test.
- **The choice needs no Gradle.** `gradle/module-graph.json` is committed, because `check.sh` starts on a Mac where nothing may be built.
- **A test says which crash it wants** (`startThatEnds`). iOS needs no such thing: there a wrong launch argument does not end the app.
- **"Don't keep activities" is switched by the test process,** through Android's hidden call: the setting alone is read only at the start of the system.
- **`--status` knows a tree, not a branch,** in a file of the shared git folder, as on iOS. Uncommitted files are never recorded.

## 2026-12-28: Motion (P3-02)

- **The iPhone's motion is asked, not read.** `tools/parity/motion.py` builds the pinned `Motion` and `SpringDriver` into a small Mac Catalyst program and writes `contract/generated/motion.json`: every token, when SwiftUI's `Spring` says it is over, and what the driver shows frame by frame at 60, 90 and 120 Hz. The curves are therefore Apple's answers. `MotionTests` and `SpringDriverTests` hold the Kotlin to them.
- **A message's sticker leaves as on the iPhone, to a third of a point** (`NoticePaper`): one pixel of its sharpest screen. Measured over the 84 cases of `contract/vectors/browser/notice-paper.json`, eight of them in a low or a tall room: the last corner lets go and the sheet ends at the same time, as many points stick in each sampled frame,
  and no sampled point is more than 0.19 points away in space. The last digits differ. The cross product and the root are written to the bit all the same, for a fall magnifies their last digits: with plain ones one case ended a frame later. The file was made on test Mac 1.
- **One value for each motion.** The iPhone has most springs twice, `content` for SwiftUI and `contentSpring` for its driver. `Motion.content` serves both. `sidebarTrack` has no twin: on Android the finger sets the width itself.
- **`sourceRules` refuses motion with numbers of its own** outside `Motion.kt`, and Compose's animations without a `Motion` spec, which would take Material's.
- **When a spring is over is found by asking.** Apple does not say how `settlingDuration` works. `Spring.settling` gives its answer in each of 95 saved cases, and gave it in some 1,000 more that were asked once.
- **The speed of a flat spring (a bounce below 0) is worked out here,** not compared with SwiftUI's. The app has no such spring.
- **A turn in flight goes on from the frame on the screen.** After a stall of more than 1/30 s it counts from the call.
- **A release begins with the frame it came in.** Android hands out input inside a frame whose time is a little earlier than the call. Counted from the call, the first step would be too short.
- **The clock is `Choreographer`'s frame time,** never the time of the call, for Views and Compose alike.
- **A frame that was asked for is never taken back.** `Choreographer` takes all callbacks of a frame out before it calls the first, so one that is cancelled inside a frame comes all the same. A driver at rest ignores it.
- **In Compose the driver writes a retained `GraphicsLayer`,** not state. State would make an object in every frame, and so does a refresh of `Modifier.graphicsLayer` (a snapshot, a flag, a function; Compose 1.13.1). But Compose finds touches by that usual layer only, so it holds the values at rest, and state changes when a motion begins and ends.
- **What a finger holds or catches is a View.** During a motion Compose finds a part where it is laid out, not where it is seen, and a value set at rest is a change of state.
- **A number that is not finite gets into no motion.** The value goes to its target if that is a number, else it stays, and the completion is called.
- **A crossfade runs on `CurveDriver`.** With animations off, Android's and Compose's animators jump to their end, and the crossfade is exactly what must be seen then.
- **A crossfade is a true dissolve.** The old look is a list of drawing commands of the nearest opaque group, as far as the host reaches, in a view of its own over it; only that view's alpha moves. With nothing opaque around, both looks are weighed in a layer of the host. One that starts during another keeps what is left of it, also over bitmaps of the graphics chip, which Android refuses in a layer of the main memory.
- **While the private shield goes, contents change at once** (`MotionPolicy.holdCrossfades`), as on the iPhone. Here it also ends the fades under way: their pictures may show a private page.
- **A driver on a view that is gone or hidden ends on its target** with the next frame and tells whoever waits (AP-033). So `MotionEnsured`, the iPhone's fallback for a lost completion, has no twin.
- **Not ported:** `RenderedMotion`, `follow`, `catchUp` and the timing curves for Core Animation. They run a spring in the render server, and Android has none for apps (TD-110).

### What an app may ask of the display's rate

- A view votes when it is drawn or moved, and the highest vote wins ([adaptive refresh rate](https://developer.android.com/develop/ui/views/animations/adaptive-refresh-rate)). `setRequestedFrameRate` takes a number of Hz or one of `NO_PREFERENCE`, `LOW`, `NORMAL`, `HIGH` ([View](https://developer.android.com/reference/android/view/View#setRequestedFrameRate(float))). There is no category for animations.
- Most views ask for `NORMAL`, 60 Hz, unless they move. A parent's vote does not reach its children; API 36 added `ViewGroup.propagateRequestedFrameRate` ([differences](https://developer.android.com/sdk/api_diff/36/changes/android.view.View)). Between 35 and 37 nothing else changed for `View`. API 36 has `Display.hasArrSupport()` and `getSuggestedFrameRate(int)` ([differences](https://developer.android.com/sdk/api_diff/36/changes/android.view.Display)).
- A touch raises the rate for a while by itself (`Window.setFrameRateBoostOnTouchEnabled`, on by default). It stays on, as Google advises.
- `Window.setFrameRatePowerSavingsBalanced(false)` turns the adaptive rate off for the window. Google advises against it, and it would cost battery on every screen.
- In Android's source a moved view votes for a "high hint", a weaker wish than the `HIGH` that it asks for by name, and a new window is raised to `HIGH` for 3 s. So the 83 Hz seen in a warm start is probably not a missing vote. Frames that came late are the likelier reason. A trace on the phone must say which: not done.
- Compose has `Modifier.preferredFrameRate` ([reference](https://developer.android.com/reference/kotlin/androidx/compose/ui/preferredFrameRate.modifier)), which counts while Compose draws. A `ComposeStage` moves a layer without that, so the view around Compose's own votes instead, and only while something moves.

## 2026-12-27: Storage skeleton (C2.3, one work with 04 E2)

- **The schema is iOS's to the letter.** A test compares a new database with `contract/storage/schema.json` and names the table that differs. No table of
  the iPhone is left out, also those that Android does not fill yet. The five Android tables and two migrations are listed in the test by name.
- **Every database has all tables, as on iOS.** In a profile's, those of the tabs and Android's five stay empty.
- **`v20.requeuePackages` and `v21.archiveOneWeek` count as done and did not run.** They repair what older versions left.
- **One object opens every database** (`Databases`). On iOS the app, `ProfileDatabases` and `ProfileDataLocation` share this. An opening belongs to no
  caller: whoever is cancelled ends his own wait only. A failed one is forgotten, and the next caller tries again.
- **An isolated run that is given a folder outside its own opens nothing.**
- **An isolated run always has files,** also with `-PlainInMemoryStore`: they lie in a folder of that launch. iOS uses a database in memory there. So a
  test runs the same pool as the app.
- **A deleted profile is marked first, then closed, then its folder goes.** The close waits for a read that has begun. Nothing opens it again in this process.
  `remove` says when files are left. Who remembers that over a restart comes with E7.
- **The first open of the main database has no mark of its own,** because the iPhone has none. A profile's has `profile.dataOpen`, as there.
- **A database that is missing or empty beside a log that is not is refused as damaged,** and nothing is touched. SQLite would take it for a new one and
  delete the log, with commits that may still be saved. No state of ours leads there: a new database has its first page
  before it has a log, and `deleteTree` deletes the log first. The tests cut both at every step.
- **A database of a newer version is refused before anything is written** (`NewerDatabaseException`), and its files stay as they are. Newer means that it
  names a migration that is neither one of this build nor one of the iPhone's that we recorded. The Play
  Store installs no older version over a newer one, so a person does not meet this in normal use. A later screen can say that Plain needs an update.
- **A connection whose setup fails leaves the log as it is** (`keepLog` in `:core:sqlite-native`). SQLite's own close would write it into the database.
- **An isolated run follows no link out of its folder,** and `File.deleteTree` replaces `deleteRecursively` in the app: a link goes, never what it leads to.
- **A release of memory opens nothing.** The look for an open database and the use of it are one step under one lock. A failed release is not reported:
  nobody waits for it.
- **`RestoreGate` is only a place** until E13. It is asked before each file, off the main thread, and nothing opens when it throws.
- **`plain_sync_tracking()` answers no.** Every connection has it, or the triggers would refuse each favorite.
- **First open, on an M-series Mac's JVM, until the first row is read** (medians of 30; `OpenTimeTests`): a new file with all migrations 4.0 ms, an empty
  database 1.1 ms, one with 100,000 pages and 300,000 visits (126 MB) 1.0 ms. The very first in a process took 5.9 ms.
  The checks for a lost and for a newer database cost less than can be told from noise: three rounds with and three without them, the medians of an empty
  database 1.41 and 1.37 ms, of the large one 1.18 and 1.16 ms, of a new file 4.64 and 4.82 ms.
- **Target for the open on a phone: with a profile, the first open in a process at most 50 ms, a second one at most 30 ms** (medians, an existing file, until
  the first read is answered). Measured on a Pixel 9 Pro XL with Android 17 (API 37) on 2026-12-28, each open in a process of its own that a test app bound
  as a service. The medians of 15 opens, for a new file of 5:

  | State of the code | First open | Second | A new file, first | Without the early load: first, new file |
  |---|---|---|---|---|
  | With a profile of all our core code and coroutines | 44.0 ms | 27.0 ms | 98.9 ms | 49.2 ms, 109.0 ms |
  | All compiled (`speed`) | 82.2 ms | 26.8 ms | 142.5 ms | 86.9 ms, 151.4 ms |
  | Right after a plain install (`verify`) | 82.5 ms | 36.2 ms | 162.1 ms | 89.4 ms, 171.9 ms |

  The target is the median with a profile and 6 ms more, about what medians moved between runs. The size does not matter: 300,000 visits took as long as none.
  - **These are numbers of small cores at a low clock.** The process could not use the fastest core, and the long steps ran nearly always on cores 0 to 3 at
    820 MHz. We expect an app that comes to the screen to get more. That is not measured.
  - **The start of the real app decides.** It gets a number of its own with F5.4, whose profile must cover this open; without one it takes nearly twice as long.
    Why a build that is compiled in full is no faster than one just installed is not known.
  - **The first frame never waits for the store.** It needs `LaunchMemory` alone (plan 01, 2.3). The open runs beside the engine's start, never on the main
    thread, and the first step that waits for it is the session with its tabs. A new file is made once; it too only must not hold up the frame.
- **SQLite's library loads on a thread of its own as the first opening begins** (`loadSQLiteEarly`): 5 to 10 ms less in every state, see the table. It goes
  through `SQLiteNative`, as a connection does. A first version began with the loader. On a JVM that thread and a connection can wait for each other for good,
  because the library looks up that class while it loads.
- **The writer's parse of the schema costs three to four times a reader's** (15.4 and 4.1 ms there, nearly all of it processor time), on every open. A connection that
  only reads skips the triggers (`WHERE type<>'trigger'` in `sqlite3InitOne`), and the schema has 32. Without them the writer is as fast: 0.16 against 0.5 ms on
  a Mac. They are the iPhone's, so they stay. **Possible later, not built:** the first read through a reader while the writer still parses.
- **Tried and left out:** the whole open in one turn of one thread, one look at the migrations in place of three, and a higher priority for the process gained
  nothing that stands out from the noise. Without the table that is made and dropped to begin a log, an open after a clean close is 5 to 10 ms shorter. That
  rarely happens to the main database, and no test has killed a process there, so it stays as on the iPhone.
- **The library is built with `-O2`** for the phone too: the compile command has `-O3 … -O2`, and the last one counts.
- **A measuring harness must hold the binder of the process it watches.** The notice of its death did not come in 15 of 15 opens in which the binder was let go,
  though Android had noted the end of each. That reproduces the "process did not end" of the first run, which left no exit reason of its own.
- **`StressTests` failed in about 2 % of its runs, also before this step.** The case was `observationsStartAndStopUnderWrites` on a file, and the fault was the test's: it
  compared its list while a last value could still be added, and counted readers while one was on its way back. iOS's test waits for the readers.

## 2026-12-28: Page scripts (7.0a)

- **The scripts are the iPhone's texts.** `tools/web-scripts/web-scripts.py` makes the changes of plan 02, 3.7 and nothing else, and its check stands in the
  lint and before every build. Row 37 is in no app ("Pop-ups that were held back"). Row 9, the relay of a refused passkey, is in none either: its event has one name for all
  documents, so Plain's own script in the page's world passes that word on.
- **Fewer worlds than the iPhone's eight:** the page's; AutoFill's, alone, because it sees what a person fills in; one for all other scripts of ours; and those of third
  parties, the consent engine and the reader's library. Those two have a world each on GeckoView and share one on WebView, where every world is paid for in every frame.
  A handler answers only its own world. Rows 28 and 29 left the consent engine's world, because they run on every page.
- **AutoFill's script comes only into a document with a field,** or when the app calls it. On GeckoView its world comes with it. WebView makes a world in every frame
  from the start or not at all, so there only the script waits.
- **`WorldChannel` alone runs a script on WebView, always with a receiver.** A source rule keeps it so. A test on a phone may call `evaluateJavascript`, which needs no receiver, to play the page.
- **A document on WebView is known by a token** that Plain's world makes and never shows to the page's. The page's world makes a key of its own. It is good for
  three things: to tell of a refused window, to tell of a refused passkey, and to say which document the page's world belongs to.
- **The page's world says hello only when the app asks,** which it does for a consent `eval`. A page that is not asked costs one message at its start.
- **What Plain has to know of its engine, WebView:** a message comes with its origin and whether it is the main frame, and our token says which document it is. What a script says as its page goes to
  another origin is lost, so what a form held is told by the app ("What a form held is told once its page has gone"). No script runs in a frame's empty first document. A script in the page's world that throws looks like one without a value, a result
  that JSON cannot carry comes as nothing or as `{}`, and one nested deeper than 200 is told as a failure. A world cannot be made only where it is needed, so the consent engine and the reader's library share one.
- **What the scripts cost,** on a Pixel, medians of 30 rounds against a tab without scripts: 4.7 ms to the first script of a page, 5.7 ms to its load and 34.5 ms with
  10 frames. That is 3.5 ms for a frame. **The aim of 3 ms for a frame is missed;** the perf pass takes it up.
- **What the page can do with the key is what it may do anyway:** it can call `window.open` or ask for a passkey itself, and the answer to a consent `eval` in its
  world is its own word. It gets no token, no message in the name of Plain's world, no other origin, tab or profile. The scripts that rest on the page's own word are row 31 (`cookie-eval`), row 36 (`popup-watch`) and row 8 (`passkey-fallback`).
- **The step that builds the reader treats the HTML it gets as untrusted once more,** because the cleaning runs in the same world as the library.

## 2026-12-28: Reads and writes that fail (E3)

- **One queue for every write that must not be lost: `KeptBatches`.** iOS has the same rules twice, in `TabSessionWriter` and in `HistoryRecorder`. Here the buffer, the order, the kept
  batch, the retry and the deletes are written and tested once. The tab session (E4) and the history (E5) give it their size, their delay, their number of tries and their transaction.
- **A kept batch also goes with the next change,** after that change's own delay, so little is lost when Plain is killed meanwhile.
- **A newer tab session takes the place of an older one in a kept batch too,** not only in the buffer. No closed tab is lost by it: every session holds the whole stack of recently closed tabs, and archive changes are never replaced.
- **A delete reaches a batch between its tries.**
- **A delete is one step:** `after(removes) { }` takes the waiting changes out and gets its place among the writes under one lock. iOS's actor gives the same, since nothing suspends
  between its `remove` and its place in the chain. Two calls would lose a visit that comes between them, or bring a deleted one back.
- **A write that ended in a cancellation is kept,** and a read that did has failed. Nobody can cancel them from outside: a database that closes does it.
- **What a database refuses because it is closed for good is not kept.** That is a deleted profile's. A profile's database that only rests opens for the write.
  Nor is it read again.
- **`LaunchRead` gets the scope of its store.** The read runs where the store lives, on the phone's main thread, and suspends for the database. When the scope ends, no retry comes.
- **A failed read is logged by `ReadFailures`, by the name of its place and the code alone,** as a failed write. `ReadSite` is a closed type like `WriteSite`, and the lint holds the list.

## 2026-12-28: Stored tabs (E4)

- **One writer for all that hangs on a tab or a window: `TabSessionWriter`.** The session, the marks of windows without a task, the windows' last tasks, a tab's post and its chat change in the
  same transaction, so no death leaves one without the other.
- **The tasks' ids are one value of the `setting` table, `androidWindowTasks`** (plan 04, D8). A new table or a column would change the schema of version 21; a file would not change with the
  windows. The iPhone's reader passes over names it does not know, and no trigger of the sync names it.
- **An id counts in the start of the phone in which it was given, and in no other.** Android numbers tasks anew after a restart, so the same number is then another task. The text for the start comes
  from the shell (P3-29) and has to differ after each restart and on another phone. A text that is damaged anywhere is no ids: a wrong id gives a window another window's tabs, no id only the first stored one.
- **Such an id only offers a window; it never closes, joins or hides one.** The offered window stands in Other Windows until somebody claims it. A window offered once too often is a smaller harm than a closed tab.
- **A window closed before the session could be read closes its own tabs and no stored ones.** The stored window goes on in the next window that has no id, or joins the one on screen, or stands in
  Other Windows. The same holds for a window with a saved id: the stored one of that id stays, and is offered. Whoever closed the window never saw those tabs and cannot have meant them.
- **What the archive gets or loses is one step with the session that follows,** in one transaction, also when it is tried again. So no moment has a tab in neither place.
- **The end of a tab is a change of its own.** A session that has the tab again, because it was reopened at once, takes the place of the one without it; the end stays, so the post and the chat go.
- **While a failed write waits, nobody can say how many tabs the archive holds** (`archivedTabCount` is null), and the archive pass waits too.
- **After a write that failed, the next one compares with the rows,** not with what was written last. It costs one read of the ids and is right whatever the failure left.
- **A window that is claimed before the read keeps the id it claimed, always.** iOS renames it at an ordinary start. Here its Activity has saved that id already.
- **`AppTabs` starts with one empty window that is nobody's** and goes with the first claim, or with a read that comes before any window. Otherwise each start without a window would store one more.
- **Nothing closes or joins before the session is read.** It names the private tabs' windows too.
- **Private tabs show once the session is in.** A tab that shows before its row is read could be written over.
- **`WindowTable` says what closes or joins, and `AppTabs` does it in the same step,** for regular and private tabs, seen or not. No write stands between the two.
- **An id that was closed in this process is given to no window again.** Android may still name it for a task that it brings back; that one gets a fresh id.
- **All of it is held by one random walk over the whole** (`TabsWalkTests`): tasks, reads, writes, files and keys that fail or wait, deaths and losses of power anywhere. It keeps the person's truth and never asks the code.
  Links that open a private tab, also one that is stored already, come at any time. A start after a death has to be ONE moment of that truth, for windows, regular and private tabs together, and none older than the last flush that was answered as done.
  Against the code before the rows it found three of the four faults that a review had found by reading. The fourth, a window that joins another which was closed and claimed again while a file does not open, no random walk has met
  (150,000, and two longer searches that ran out of time). Its steps are a test of their own there (`aWindowJoinsOneThatWasClosedAndClaimedAgain`), with the same model and verdict. In today's form it cannot come up: a closed id is not given again, and closes leave no record.
  **One green play of a seed is no cure.** That code read its session on another thread, and its walk did not wait for that, so a seed was not one story there. With today's model it fell at seeds 173361 and 237640 in 2,000 of 2,000 plays,
  and at 208842 in 1,666: which write a fault met depended on the thread. The steps of the fourth fault made it fall in 56 of 400 plays, because the start in the middle of them has dice of its own, and most starts give a window to the wrong task.
  So did the walk itself until 2026-12-29: about 1,140 of 2,000 seeds told two stories. Now it waits until every thread is quiet, `aSeedIsOneStory` plays each seed twice, and a seed is a witness. A cure is still
  proved by a small test of its own that fails without it.
  **What the walk excuses is where it is blind.** A review found three faults that the walk had called "lost". It keeps the windows a tab may be in instead, and compares pages, lists, order and the files after each clean
  save. With one cure taken out at a time it fell in 4, 23, 5 and 7 of 12,000 seeds.
- **Rows of posts and chats go at the end of each batch with a session:** every row whose tab is not open. That covers a close, an archive pass, a deleted profile and a closed window with one rule.
  A note that comes before its tab's own row stays if both are in one batch.

## 2026-12-28: History, lists, choices and their clear (E5)

- **`HistoryRecorder` is told, and never asked who tells it.** It knows no tabs, and neither do `SiteChoices` and the settings. Whoever tells them about a private tab breaks the rule, so the callers guard, as on the iPhone. Where a
  row has one place of birth the rule stands there: `DownloadEntry.of` gives no entry for a private or a handed-off download.
- **What happened before a delete and is told after it is not written.** The recorder remembers its last 100 deletes for that, and one that says the same again takes the older one's place.
- **A clock that was set back stops no history.** While it stands before a delete, new visits have earlier dates than the delete and are written. A visit that is dated later than now always counts as older than the delete.
- **A pick from before a clear of the last hour is written only if its page is there.** The clear may have ended the page, and the pick alone would offer its address again.
- **A title names the visit of exactly its date.** Dates are kept in whole milliseconds.
- **A damaged value in history is read as SQLite converts it.** It spoils its own row, never the search, and never ends the app.
- **A change of the settings writes only what changed.** A value that this version does not understand stays stored until the person changes that very setting. A value that is no text falls to its default alone and is logged once.
- **A site is added to one of the lists that are one value** (pop-ups, pages opened anyway) by reading and writing it in one transaction.
- **Each kind of choice has its own queue (`KeptBatches`),** and in a batch that fails each choice is tried alone. So one that cannot be written holds up no other. A change takes its place in the queue before anybody hears of it, and a clear does both in one step: the last choice is the stored one.
- **Every name in the table `setting` is a `SettingKey`,** and every table has its place in `BrowsingDataTables`. Each says whether Clear History and Data takes it. A new table without a side fails a test, and a new name without one does not compile.
- **A compaction that is owed is noted in the transaction that empties the history** (`androidCompactionDue`). It goes when the file is written anew and `tabSearch` is made anew. So a kill between the two, or a full disk, is made good at the next start.
  `VACUUM` keeps its temporary data in a file, for this one statement: in memory it would need as much as the database.
- **A saved article is packed with Deflate behind one byte that names the packing.** Android has no LZFSE, and copies leave the phone only in its own backup.
- **Clear History and Data is a list of parts on the disk (`clear-in-progress`),** and `BrowsingDataClearer` cannot be built without all that lies outside the databases: `ClearedElsewhere` has no default for any of it. So the row in Settings cannot be offered before every part is there.
- **A clear that cannot begin leaves what an earlier one still owed.** All that needs room on the disk is done before the new mark takes the place of the old one, so there is nothing to put back.
- **While a clear runs it takes everything, whatever its date,** for a clock that was set back must leave nothing. So does the start after a process that ended in the middle. Only a clear that was reported as failed goes up to its own time at the next start, and a page that was seen on both sides of it
  ranks by its later visits and picks alone. Which of the two it is, is the name of the file (`clear-in-progress` or `clear-failed`): a rename needs no room on the disk.
  There is a small window: a second window browses while the clear runs, and the process ends. The next start takes that too. Rather a little more than too little.
- **A part of a clear is done once it is on the disk** (`makeDurable()`), and no database is done while icon fetches cannot be stopped. A loss of power must not bring back what no mark names any more.
- **A download that ends beside a clear has one order with it:** the list writes its saves and its clears one after another. Clear History and Data takes the rows with the rest of the database, and then the list takes what ended since (`Downloads.forget`), before the clear counts as done. What still ran then is kept when it ends.
- **Saves to the reading list go one after another,** in the order of their calls, through one lock around packing and writing. A comparison of dates would depend on the clock, and an article that takes long to pack must not undo a later save.
- **The picks of the address bar have their own date of ageing** (`androidPicksAged`), written with the ageing itself, and the daily pass is noted as made when all of it is done. So a pass that is cut short comes again and ages nothing twice.
- **Only the main database gets the daily pass, as on the iPhone.**

## 2026-12-28: The chrome's parts (P3-06)

- **The rules are plain Kotlin, the views draw.** `ToastTurns`, `ToastVoice`, `ToastLayout`, `LoadLine`, `CircleTurn`, `WaitingRhythm`, `WaitingClock`, `Pulse`, `PlaceSight` and `GlassConditions` run on the JVM with a clock of the test's own. What a toast shows and what waits stays in `ToastPlace` and `WaitingToasts` (C1.3). `scripts/chrome-parts-mutants.py` breaks them.
- **A toast's view covers its host and takes only the paper's touches.** The capsule can then grow and move without a layout of the host. Over a screen in Compose the window's content view holds it, not an `AndroidView`, which would take every finger.
- **A swipe sends a toast away after 24 dp down.** The iPhone leaves that to the system's own swipe. Here a longer way would end in Android's gesture zone at the bottom.
- **TalkBack hears a toast through a live region of its own,** one change with the whole sentence, never the lines it is drawn on. The iPhone posts an announcement, which Android 16 has deprecated. The phone's "Time to take action" may lengthen a toast's time, never shorten it. Android does not tell when TalkBack has finished, so the time that a sentence takes is guessed: 1 s and 70 ms for each character.
- **The view that speaks tells of new words and of nothing else.** Android reports a view's first description as a change of the views around it, which no live region speaks, so the first toast of a window was silent. It also reports a view that comes into sight, which would be heard a second time.
- **A toast's shadow needs a host that does not cut it.** It reaches 33 dp past the capsule and the line is 8 dp under it: the host is the whole window, or it and what holds it do not clip their children.
- **In a button wider than its glyph and words, both stand together in the middle,** as the iPhone's do. Android would leave the glyph at the button's edge.
- **Messages' glyph in a bar grows from 17 to 21 dp and no further** (`GlyphSize.Bar`, `applyTextSize` in ButtonBar.swift), because its disc never grows.
- **A toast's button stands under its words from the iPhone's first accessibility size on, that size included:** 25 for 15 (`isAccessibilityCategory` in Toast.swift). Android's step of one and a half gives 22.5 and is still a usual size.
- **So does a button that would leave the words less than 88 dp, and less than they need, at every text size.**
- **A row's value stands under its name from body text of 28 dp on, also a short one** (`valueStandsUnder`). That is the iPhone's first accessibility size, and Android's step of 200 %: 180 % gives 26.8. A sheet's header ends at the same 28 (`headerDensity`).
- **A toast button's glyph is laid out by its ink.** A Material glyph leaves 4 of its 24 empty at each side, an SF Symbol nothing, so the capsule had more room beside the glyph than beside the words.
- **A press belongs to the toast it began on,** also for a key, TalkBack, a switch, a swipe and an open menu, and it does nothing once another toast's words are there (`ToastTurns.owns`).
- **Out of sight a toast's time stands still,** nothing is felt or heard, and what waits stays. Seen again it has its whole time.
- **With TalkBack a toast's time begins as its words are spoken,** and stands still while TalkBack's focus is on it.
- **A toggle's circle ends on its place if its window goes away.** The iPhone goes on when the view comes back. Nobody sees the difference, and nothing waits.
- **What waits beats at 60 frames a second at most,** on one clock for all of it, whatever the display's rate, and asks for no frame between two beats. Out of sight it is dropped.
- **Glass has three tiers and one rule** (`GlassConditions.tier`): opaque with blurs turned off, Battery Saver, severe heat or higher contrast; blurred where Plain draws what lies behind; else firm, with a glow under it and light at its edge ("The phone's bar"). The phone tells of each change; nothing asks again and again. Plain listens as long as a window with glass shows, also while the glass is covered: signing up anew cost the closing of the search its second frame. No drawing is kept for glass that is not seen. Where what lies behind cannot be drawn, that frame's glass is opaque.
- **Opaque glass over a page keeps frost's light and shade,** as the iPhone's does with Reduce Transparency: the bar does not change its form as Battery Saver comes and goes.
- **Higher contrast has a clear line.** The glass has the colour of the paper around it there, so whoever asked for contrast would not see where a button ends. Ours is one dp wide, takes the place of light and shade, and has 3:1 and more against the glass and the paper (WCAG 1.4.11, `GlassEdge.line`), outside private and in it.
- **Blurred glass is one node.** `GlassBackdrop` keeps its drawing in a `RenderNode` while glass lies over it; the glass draws that node once more through a blur of 20 dp and colours 1.4 times as strong. A page cannot be a backdrop: the engine draws it in another process. Glass there never blurs.
- **Neighbours in one piece of glass are joined where they meet, with no liquid neck** between them, and the rim bends no light. Both are the system's own on the iPhone. A shader could do the second; spike SP-8 decides.
- **A glow is the shadow of a clear shape.** Android's hardware layers draw no `BlurMaskFilter`, but they draw a soft shadow, with the same bell curve as Core Animation: `shadowBlur` turns the iPhone's radius into Android's.
- **A place mark's wash lies in the view's overlay,** so it takes no finger and no layout. Marking a row of a menu waits for `PlainMenu` (P3-05), as the toast's menu does.

## 2026-12-28: Menus, headers, rows and questions (P3-05)

- **One menu view for the window, in the window** (`PlainMenu`). Its rules are plain Kotlin (`MenuTurns`, `MenuPlacement`, `MenuPresence`, `LargeLabelTurns`), and `scripts/sheet-parts-mutants.py` breaks them.
- **A menu is glass with the iPhone's look** (P3-67): its ground shows through, blurred. As the menu opens, the phone copies the last frame of the window, page included, at one pixel for 2 dp (`PixelCopy`); beside the main thread the copy is blurred and toned once (`MenuBlur`, `MenuTone`), and the card draws it enlarged. No frame blurs anything.
- **The picture behind a menu stands still.** A video goes on beside the menu and not in it: Android has no blur of a web page that holds from frame to frame.
- **The menu never waits for the picture.** Until it is there, and where the phone wants no blurs (`GlassConditions`), the glass has the tone that it has over Plain's cards. Higher contrast keeps the glass and makes it firmer, as on the iPhone.
- **The picture is of one opening, in memory only.** It goes with the menu, and when the look or the size of the window changes. One that comes too late is thrown away before it is blurred. A window that has no surface to copy leaves the glass opaque. Where one menu takes another's place, the copy waits for a frame without the old one, and a card's copy after a change of size waits until the window under it has that size and has drawn (`afterNextFrame`).
- **Row words have 4.5 to 1 over a page of any colour.** For that the glass at night over a white page is 114 where the iPhone's is 121. Second lines, dimmed rows and red have the iPhone's tone, which is under that.
- **A menu lies over its button, as on the iPhone:** its foot on the button's foot, or from the button's top down where that fits, 12 dp from the window's sides at least, and it grows out of the button's middle. The finger that holds lies on it then, and chooses nothing until it has moved (`HeldFinger`). Beside what it belongs to stands only the menu of a row or a tile that was held in a list (`isBeside`).
- **At the largest text a menu's rows have no signs,** only words and check marks, and the card goes to 16 dp from a phone's sides, as on the iPhone.
- **A menu's row is 42 dp high, as on the iPhone.** Android's 48 dp for a finger are advice, and the rows lie close together in one card, so a menu keeps the iPhone's height. While TalkBack explores by touch a row has 48.
- **A held row's menu dims the window, and a button's does not.** Everything but the row grows darker, the sheet under it once more, by the phone's own day or night; the row keeps its light and gets round corners and a shadow: the card's corner for a row at the card's end, a smaller one between others (`ofRow`). The menu stands 16 dp from it, its glass takes its tone from the dimmed window, and the signs of the status bar count this veil like the sheet's (`StatusSigns`).
- **A question has two forms, as on the iPhone** (`AskQuestion`). With an anchor it is the iPhone's `confirmationDialog`: a card 240 dp wide, of the menus' glass, that points at what asked. It stands over a row where it fits, else under it, and at the side of a small button; at the largest text it stands under the button too. It darkens nothing and has no Cancel: a touch beside it, Back, and for TalkBack an action on each of its parts are the way out. Without an anchor it is the iPhone's `alert`, in the middle, on the card of the pages' questions (`CardDialog`), with its Cancel. With larger text the pointed card grows, to 366 dp wide where its words need more than two lines, and scrolls where the window ends. It takes the second's form (`changesForm`) only where the iPhone's is an `AccessibleQuestion`.
- **The pointed question is the window's one menu** (`Menu.asking`), so a menu that led to it goes first, and the rules of its glass and its end are the menu's. It grows out of the tip of its pointer from nearly nothing, as on the iPhone (`AskMotion`). In a window made anew it waits until what asked has been in sight and stands still: no place yet is no answer. Out of sight after that is one, as is a touch, a scroll or a key in the sheet before it was seen: no card comes up later by itself.
- **A menu keeps its order wherever it opens.** The iPhone's bar menus do the same (`preferredMenuElementOrder = .fixed`), so a finger finds a row where it was.
- **A menu counts as open until it is gone from the screen,** its fade included, so nothing takes its place in the middle of it.
- **What lies under a menu or a sheet is taken from TalkBack and from the key focus by us** (`Cover`). Android does that only for a window of its own, and one window keeps the keyboard, the insets and Back in one place.
- **The finger that opened a menu with a long press may go on to a row and lift there,** as on the iPhone, also from a toast's button.
- **It chooses where it lifts, alone:** the way counts from its press (`HeldFinger`, from the down on), a second finger anywhere ends the hold, the end of its menu too, and the row is found in the card as it is drawn, also while that still grows. The large label's lift counts the same way.
- **A menu goes with what it opened from.** A button that leaves the window, or a row that leaves its list or its sight, closes that opening and no later one (`PlainMenu.Opening`), and nothing is done. While a row moves in its list, the card, its pointer and the bright part move in the same frames.
- **Two long buttons share a sheet's header:** each gets what the other leaves, at least half, and what does not fit ends in an ellipsis. TalkBack says all of it.
- **A question's answers scroll too where even they need more than there is,** and a third of the room stays for the words (`QuestionPlace`).
- **The large label answers from 1.35 times the text on,** the most that a bar's own words grow to. An open menu wins over it.
- **A question becomes a sheet from 1.5 times the text on** (FE-333). The iPhone switches at its accessibility sizes, which Android does not have.
- **Only the first answer of a question counts, and it happens at the tap.** The card's way out carries nothing, so a window that ends meanwhile loses no answer, and the next window asks only what has none. What an answer opens takes the card's place at once.
- **A page's question is a card in the middle of the window** (`CardDialog`), beside a fold in the middle of the clear half. Its title says who asks. A title alone is what is asked; it stands in the middle while it is one line, and begins at the side when it is longer. At the largest text the card is wider and its answers stand under each other, and the words of a sheet's answers have the sheet's tint: all as on the iPhone. Long words scroll between the title and the answers. Where a low window leaves less than two lines of each, title, words and fields scroll together over the answers, which keep their place and take half of the card at most, as on the iPhone. A sign-in does so as soon as its words do not fit. As on the iPhone it then begins at its warning, with the title rolled out above, and stays there until the person does something, so that the server's name is seen before a password is typed; the first letter, a tap on a field and Next roll that field's line into sight; a card whose title is a site's name begins at that. Over a keyboard both answers are whole, and the field gives way. In a window of compact height a card that does not fit takes the status bar's line too, up to 4 dp from the edge, but never a camera's place: the iPhone has no status bar on its side. Upright it stays under the clock however long its words are. No field of a card lets Android's keyboard cover the whole window. The signs of the status bar stay as they were under the card, also at night over a light page, as on the iPhone. The window's own title, which the system keeps and TalkBack reads first, is never a page's words.
- **A value in a row is broken inside a word only at the largest text, and only if all its words are letters and one has ten or more.** Android switches that for a whole text, the iPhone for one word; an address or a number is never broken.
- **`:ui:design-system` uses coroutines** (`kotlinx-coroutines-core`, on the class path of every module above it already): what must wait for a menu to close waits in `MenuPresence.untilClosed`.
- **The search field is 36 dp high and grows only with its line,** as the iPhone's (`frame(minHeight: 36)`). At 200 % the line still fits, so the words nearly fill it.
- **A title too long for the header shrinks to four fifths, then is cut,** at large text too, as on the iPhone (`titleScaleFloor`, one line).
- **The question's Delete is the iPhone's red on the same red, thinned to 18 %** (`passportSecondButton`, `BorderedButton`), measured by day on a card.
- **In higher contrast the word that deletes is ours:** a quarter of the way to black by day and to white by night, so it has 4.5 to 1 and more on its button and on paper. On menus and cards it stays the iPhone's red.
- **A toast's long action keeps the iPhone's 8 dp to the paper's edge,** where the sentence has 16. No action of the iPhone is long enough to show it.
- **The iPhone's palette row in Listen's menu is not in our menu yet.** It comes with Listen.
- **A lift past half of a row does what the button at its start says,** and from there on the row resists. The button at its end, which deletes, does that only after a pull over nearly the whole row (`SwipeRules.END_ACTS_FROM`), and its word goes to the row's side where the lift would do it. A button as wide as half of a narrow row moves these lines, or the open row would act at the next touch.
- **A row's button comes in its own time,** once the finger has pulled the row 50 dp, and grows with the row after that. A lift from 20 dp on opens a shut row, with or without the button in sight.
- **Nothing lies over a row that stands open.** It takes the closing tap itself, and its button is one of its own for TalkBack, Switch Access and Voice Access. A surface over the row would hide both from them.

## 2026-12-28: Our own sheet (SP-11, P3-05)

- **Decision: `PlainSheet`, a View of our own with Compose content, not Material's `ModalBottomSheet`.** Measured with `spikes/sheet` on one Pixel 9 Pro XL at 120 Hz, three openings of each kind, so small differences mean little. Milliseconds after the finger left, median:

  | Opening, half a window high | Ours moves, content seen | Material's | Ours at rest | Material's |
  |---|---|---|---|---|
  | Compiled, first in the process | 106 | 114 | 514 | 480 |
  | Compiled, after a hidden composition at idle | 50 | 89 | 489 | 457 |
  | Not compiled, first in the process | 110 | 131 | 540 | 513 |

- **The proposed mark is not wholly met.** Content within 100 ms holds after a hidden composition (50), not for the first opening in a process (106 and 110). The first frame after the tap does move the sheet, but that frame reaches the display only when the content in it is made.
- **Late frames:** none in the drag of either. With the keyboard ours had one, 30 ms, at the keyboard's first rise, and none as the sheet was dragged with it, as it went, and as it came and went again from the middle stop.
- **Not measured:** Material's sheet with the keyboard at its large stop. In three phases the keyboard was not up or the sheet was gone, perhaps by a fault of our driver, and they do not count against it. The decision does not rest on them. No foldable and no slower phone was measured.
- **Material's is at rest about 30 ms sooner.** The length of our spring is the iPhone's, so it stays.
- **The empty sheet first, content a frame later, was tried and left out:** it moves after 56 ms and shows its content after 107, so it would come up empty.
- **The sheet's spring begins a 60th of a second on its way.** From its beginning the first frame would show nothing of it.
- **Every stop of a sheet is a whole pixel** (`SheetStops.place`). Its top edge comes from dp and may lie between two, and there every line and letter in the sheet was blurred.
- **Paper sheets write in ink; the search sheet, a search without a hit and the share card write in the system's text colours** (`Palette.ink`, `Palette.textPrimary` and `textSecondary`), as on the iPhone, with its contrast: 3.3:1 for supporting text by day, more with higher contrast.
- **The lists in sheets take their tones and their air from the iPhone's pictures** (`SheetRows.kt`, `Palette.inkHalf`, `Palette.textTertiary`). A row's second line, its time and its value are ink at half strength, 3.2:1 on a card by day and 4.6:1 at night;
  with more contrast they are no darker, as there. A line is as high as in the iPhone's face (1.193), or a row would be a point lower.
- **A sheet that is only ever whole has no handle** (`PlainSheet`). A search without a hit says so in Apple's words, which stand in `tools/strings/android.json` because the iPhone's catalogue does not hold them.
- **Proposal for the perf pass (P3-49), not built:** a hidden Compose content made once while Plain is idle, after the first page has loaded. It brought the first opening from 106 to 50 ms compiled and from 110 to 90 uncompiled, and took 25 to 29 ms of the main thread in one piece on that Pixel. What it costs in memory, and on a slow phone, is not known. It must never run before the first page.
- **The sheet goes no further than the finger, whatever its list asks for** (`FingerTravel`). Under touches without a source Android's `ScrollView` counted the sheet's own way again at each event: 900 pixels of
  a finger became 19,600. The speed at the lift is the sheet's own measure too, from every event, for a list keeps the later ones to itself.
- **A spring that takes over from a finger begins at the finger's last move,** not at the lift. A lift that comes after its frame's time brings no new place, and the sheet stood still for that frame: 3 of 502 on that Pixel.
- **The sheet's edge starts under the finger with no jump.** Of a pull it takes all beyond the slop at once, also when that comes in one event, and not the slop itself. Caught past an end it stays where it is, for what the finger wants is found back from what
  it sees. Where it goes is decided by the finger's speed; the spring gets the paper's, which past an end is less.
- **One opening leaves nothing to the next** (`PlainSheet.endAll`). A sheet opened again while it leaves ends first, tells so, and comes from below to its first stop, with no keyboard, no finger and no frame rate vote of the last. Its content is told too
  (`SheetContent.gone`): Compose ends its effects there, and is composed anew with the next opening.
- **The page sheet floats as on the iPhone** (`SheetForm.Floating`): 8 from both sides and from the foot, also on a phone on its side, corners of 20, its own handle, and a fine dark line around it, at its sides stronger than at its ends and at night at its sides alone. Dragged down it goes whole; pulled up past its height it grows while its foot stays, 51 for 150 of the finger. The numbers were read from stills and a film of an iPhone 17. What the system takes at the foot, a gesture line or three buttons, lies over the card's paper, and every row ends above it. A tap in the strip around the card closes it, like one on the page. Not seen on the iPhone, so this app's own: the speed of a flick and the height from which a slow release closes, and the handle's grey in private. The share card stands on the window's edges (`SheetForm.Share`), with the iPhone's corners of 20 and its handle 6 under the edge.
- **A leaving sheet takes every touch for as long as any of it is seen, and none after that** (`PlainSheet.isPastTheEnd`). Only a throw close to the foot has it out of sight before its spring rests; all else of its end waits for the rest.
- **The page under a sheet stays covered until the sheet is out of sight.** Then the focus goes back to what had it, and no keyboard comes with it. Layers over one window share what they cover (`Covers`): a view is given back with the last of them, as it was before the first. A view that comes under an open layer is covered as it comes, by the host's one
  hierarchy listener. The end has one order for sheet and menu (`Cover.end`): all of the opening is over, then the focus goes back, then `closed` and `changed` run.
- **A sheet stands in one clear rectangle** (`SheetRoom`): each side's bars and cutouts for themselves, and beside a fold the half that its host names (`clearPart`). `BrowserScreen` names it for its own sheet and lays the search out by it; the others follow with P3-29.
- **Back moves the sheet down by a quarter of its height at most** (plan 03, 2.6 item 2). 2.2 item 7 there speaks of a scale to 0.9; the newer and closer rule holds.
- **The content gets its room once for each move of the keyboard, never in each frame and never under a finger** (FE-018, `KeyboardFittingSheet`). Plan 03's 5.6 asks for padding frame by frame; the pinned iPhone app wins.

## 2026-12-28: The content blocker, first form (7.0b)

- **`adblock` 0.14.0 (MPL-2.0) in three engines, as plan 02 2.4 says.** Its licence and those of the 28 crates it brings are in
  `engine/content-blocking/rust/crates.tsv`, checked against `gradle/licenses.tsv` in the lint. A crate that only helps the build has to name a
  licence and no more. The library's notices belong on the app's licence screen when it ships.
- **No Unicode table in the library.** `idna_adapter` is held at 1.0.0, the form its authors offer for programs that bring their own. Browsers name a
  host in its ASCII form already, and the two sites in the lists that are not ASCII are written so when the lists are shared out. It saves 20 crates.
- **The JNI edge is written by hand** (`rust/jni/src/env.rs`): eight functions need seven entries of the table, checked by number against the NDK's `jni.h`.
  It has all `unsafe` code but one call: the crate `blocker` lets several engines read one copy of the rules (`shared.rs`). A panic is caught there. The crate's lock is unusable after one, so the same rules are made anew from the set's own memory
  and asked again. At a second panic that one load goes through, and the rules stay.
- **Bytes cross the edge, not Java strings.** Half a surrogate goes over as U+FFFD, which is what a browser sends for it, so it frees no load.
- **Nothing that a page controls ends in "load everything".** Only a page's origin is handed over (`PageOrigin`), a long address is judged by its first 64 KiB,
  and a source that nobody can read is an unknown source. The table stands at `Blocker`.
- **One name for a build** (`tools/blocklists/identity.py`): a hash over the matcher's sources, the tool that writes the engines, `Cargo.lock`, the compiler's version and
  the raw lists. It is in the library and in the index. Gradle compares both with the checkout before it packs them, and the library refuses engines of another build.
- **No app without its files (7.8).** They come from one folder of the main checkout, named by the checksum of what they were built from. A build that misses them stops. `-Pplain.blocker=none` is for debug
  alone. This Mac or the Linux box may build them, and their bytes may differ: the name is that of the
  inputs. What ships takes those of the computer that builds it: every build but debug refuses
  the box's, and the workflow of Google Play makes its own. The library is also built for x86_64, for the emulators of the Linux box; only debug builds hold it.
- **Hiding goes by the frame's own address, the switches by the site in the tab (7.8).** The frame's own is what the lists mean.
- **The engine files' sha256 is checked at packing and not at every start.** The plan had it at every start. There it proves nothing more: the index lies beside the
  files in the same signed app, and the crate has a checksum over the whole file, which found one changed byte in each of four places tried. It is one of the steps the first page
  waited for. The raw lists have no checksum of their own and keep the sha256.
- **The app maps the engine files instead of unpacking them,** so they are packed without compression. A store compresses the download by itself; on the phone the app takes
  about 5.9 MB more.
- **Eight lanes over one copy of the rules.** The crate holds a lock for a whole match, so eight threads did half of what one does alone; now they do five times as much. Not a changed
  crate, which would have to be kept up with. The price is about 50 ms of a worker at each start (an estimate, the phone will say) and 2 MB.
- **One compiler:** `build.sh` refuses any Rust but the one in `Cargo.toml`. No `rust-toolchain.toml`, because `rustup` would then download by itself.
- **Site choices for blocking follow the iPhone's `SiteKey`** (`core/browser-core`), held to its recorded answers: `www.` is dropped, and an entry covers its subdomains.
- **Taking a site out of a list takes out every entry that covers it** (`SiteOverlay`), or the switch would do nothing on a subdomain. A private session sees the stored lists, also when
  they change later; its own choices go over them and are never written.
- **The first page of a launch waits for the rules and for the choices, and for nothing else of the blocker** (`PageBlocker`). Both are read beside the engine's start, and
  of the choices only those that say how a page is asked for, what it may load and open, and how it looks (`SiteChoices.loadFirst`). The question itself waits, away from the main thread, so a page, a worker and a preview cannot go past it. The main thread hears
  "not known yet", which counts as no answer: the request that follows asks again.
- **A service worker has the blocker from the moment Plain takes its profile** (`WebViewProfiles`), in every launch,
  since an earlier one may have left it. It has the regular tabs' rules until a private view gets the profile. Its loads say themselves where it is. One that does not say has no
  exception. The loads of a preview are blocked as those of a tab; the reader's and a post's pages are Plain's own.
- **A page's first loads can come before the engine's word that the page is there,** and a load that names no page is nobody's until then: what is allowed on one page must not reach the next. If only
  the person's choice for the page on its way would let it through, the load waits for that word (`PageLineage.stops`), on the engine's thread. All loads of one navigation have the same 100 ms: the engine has few threads for them, and other loads need those too. Without such a choice nothing waits. The last loads of the page before look the same, and go out if the next page comes while they wait.
- **A stopped load fails as one without a network,** for a script, a picture, `fetch` and a worker alike, as on the iPhone. A page could take an answer with a status for the site's own, and sign the person out on a 403. WebView has no
  such answer for an app; a body that cannot be opened gives it (`NoWay`). A page and a frame get an empty document instead: for an error WebView shows a page of its own, in a frame too.
  What tells a frame from a `fetch` is the header `Upgrade-Insecure-Requests` beside an `Accept` for HTML, because WebView shows an app no `Sec-Fetch-Dest` (it is asked first).
- **A page that a service worker fetches is judged as a page** (`WebViewWorkers`). WebView does not name it one, so its headers do, and they are the same for a frame of the worker's own site.
  So a frame is judged as a page where the worker of its own site answers for it. An advert's frame on somebody's page meets this only if the advert's site has a worker of its own; without one it is
  judged as a frame. The other way would stop pages that a worker brings, which costs more. Only a GET and a POST count, and `Sec-Fetch-Dest` decides
  wherever WebView shows it: one that says it is a frame is judged as a load, and still gets an empty document.
- **While a page is on its way, a load that names neither page has nobody's exceptions** (`PageLineage`). WebView tells of the new page a moment after its first loads, and a load too many
  that is stopped on the page before is the smaller harm. One that names nobody keeps those of the site that a link stays in. After a form it does not: WebView shows no redirect of one, and the page that comes may be of any site.
- **A page that the rules stopped is a page that failed** (`LoadFailure.BlockedByPlain`), with the page before still there or with an entry of its own, so Back needs no way of its own.
- **A stopped page has Go Back and Open Anyway, and no Try Again,** as on the iPhone: the same rule would stop it again. Without a page to go back to Open Anyway stands alone. It holds for the site from then on, and
  only for its pages: what is on them is judged as before. It loads the address and does not reload, because a reload of a page that came from a form would ask to send the form again.
  The switches in Site Settings do the same on such a page. The empty page of a window that a link opened is no page to go back to (`EngineTab.hasShown`): Go Back closes the window.
- **What stands in a page's place looks as on the iPhone** (`PageStateView`, one look for every reason): the button and the quieter one in `accent`, the same blue by day and at night, with `onAccent` and `textPrimary` for the words. The quiet button has 3.9:1 on the paper by day and at night, as on the iPhone. It stands 48 above the middle of the safe area, which goes on under Plain's bar. The buttons are seen 44 high and take a finger on 48. Lines are filled, not balanced, up to 896 dp: the readable width that an iPad gives a wide view.
- **Every window says what holds for its site** (`AppServices.blockingChanges`), also in an open menu and wherever it was chosen. Only the tab in which it was chosen loads again: a page that somebody reads in another window stays as it is.
- **Hide rules come by a question from each document** (`hide.js`, `PageHides`): first for the rules of its site, then for the classes and ids that are on it, and at each picture for new ones. WebView has no list of its own for
  this. The 28,913 rules for all sites in a script would be 525 KB in every frame.
- **A document without content asks nothing:** an empty `about:blank` or `srcdoc`, and one that the blocker stopped, which comes as plain text. An `about:` document asks once something is in it, as part of the page around it, because WebKit hides
  there too. What the person chose for the page in the tab holds in all its frames.
- **Without an answer nothing is hidden,** nor in the frames of a page whose address nobody knows, because nobody can tell then what was switched off for it. A page in a sandbox says its address itself, before its frames are there.
- **A page that makes new names without an end keeps the app busy only up to a limit.** A document has one question open at a time and asks about 400,000 names at most (`hideNamesPerPage`), more than five times as many as the largest page that was measured.
- **A page that threw our sheet out gets it back ten times** (`hideSheetReturns`): when its content is ready, when all of it is there, and at each change.
- **The Privacy Report counts what the iPhone's can count** (`TrackerJudge`), so the numbers of both phones compare: images, scripts, styles and media that the network rules stopped,
  named by the iPhone's index. Fetches, pings, fonts and frames are left out. A load whose kind WebView leaves open counts without a type, so a few fetches are among them.
- **A page is counted by what its own document asks for** (`PageTrackerCount`, `PageLineage.pageOf`). The blocker hears every load of the tab, and a frame of another site names itself, so its loads are left out. A load that
  names nobody, and one of a frame of the page's own site, is taken for the page's. Each address counts once, 100 of them at most; they are judged together half a second after the first, away from the main thread and from the thread that lets pages in.
  WebView tells of a page a moment after its first loads: those wait for that navigation and that site. If it comes to nothing or is redirected to another site, they go back to the page before, if that is of the same site. A page that Back brings from the engine's cache goes on with its count (`trackerPagesKept`).
- **What a page had stopped goes into the profile's report once, with the time of the stop** (`StoppedTrackers`). Judging comes later, and a clear made in between takes what was stopped before it. What still waits when a page goes, or its tab is closed,
  is judged then. A page that the rules refuse counts nothing, and while they are asked it waits. The counting of a private tab ends with the tab: no thread holds anything of it after that.
- **Every open report of a profile reads again after each change of its rows,** in whichever window it was made. A delete empties them at once (`HistoryRecorder.deletes`); after new trackers (`trackerWrites`) what is there stays until the next answer.
  Only the newest read counts, and one that fails leaves nothing old on the screen. The list of the page itself stays: it is that page's memory, as the page is.
- **The page's report is always one page's** (`PageReport`): its site is the one whose page had the trackers. Until a load has brought its page, and once it failed, Site Settings has no row for it, because the trackers are still the page's before.
  An open sheet keeps the report that it was opened with, in its row and behind it, wherever the tab goes. It also says whether its page was private: then it has no way to the last 30 days, whatever the window shows by then.
- **The page's report is not kept with the window.** It says what was stopped on a page, so it lives as long as that page does, and its sheet does not come back after the process ended. The last 30 days are in the profile's database, without private tabs.
- **The report has a matcher of its own** (`AddressExpression`). A page chooses its addresses, and `java.util.regex` goes back at every `.*`: one of 4,096 characters, made for a rule with four of them, keeps it busy for seconds.
  The index is written with seven signs, and for these a matcher that never goes back finds the same: its work ends at the address times the expression. So there is no limit to choose, and no case that is given up.
  Reads cannot be counted in a `CharSequence`, since Android's `Matcher` takes a copy.
  Expressions are not kept: on `cloudfront.net`, the host with the most rules (55), a load takes 0.035 ms on a JVM, with 466 characters 0.077 ms, and building the rules is 0.02 ms of it.
- **The licence of the lists** stands beside them (`tools/blocklists/raw/NOTICE.txt`) and goes into the app with them.
- **The snapshot is of 2026-12-28 and not the iPhone's** (`sameAsIOS: false`), because the raw files of its run of 2026-11-28 were not kept. Checks 5 and 6
  compare with our own record until the iPhone's next refresh. **Open: that refresh and ours should take one snapshot of the same day.**
- **Lines in no engine, on purpose:** what puts another file or header in place of a load, expressions that WebKit cannot read, and styles or scripts
  instead of hiding. The iPhone has no rule for any of them. `blocklists left` counts them and stops the build at a line that nobody expected.
- **Nine lines are written otherwise than in the list,** because the crate would refuse them or never match: one `$~document`, one host with a port (as an anchored expression), two sites
  that are not ASCII, and five network rules for a site under any ending (`domain=name.*`), written out for 44 endings. A test holds that the crate still needs it.
- **A hide rule for a whole public suffix (`gov.br##`) hides on every site below it.** The crate asks only the suffix right above the site (`sp.gov.br`), so those above it are asked as pages of their own.
- **A load that WebView names no type for is asked as both types that its method leaves:** a GET as a script and a fetch, a POST as a fetch and a beacon. Any other method is a fetch. Each type is judged by itself.
  An important rule for one of them stops the load. Else an exception for one frees it, and else a rule for one stops it. An exception for a type that it cannot be says nothing.
- **What may be a fetch or a beacon is stopped only when it would be stopped as a fetch.** Nothing that WebView shows tells the two apart, and a page can break without its fetch.
- **What a list means decides.** `$script,subdocument` is scripts and iframes. WebView does not say in which frame a script runs, so nothing else can be done there.

## 2026-12-28: The app's shell: manifest and services (A1.1, A1.2)

- **`gradle/manifest.tsv` says what the finished manifest may hold, and which step brings it.** `verifyManifest` reads the merged manifest of every build, because a
  library's entries come in unseen: a kind of entry nobody listed, one whose step is not done and a missing one all fail. It is part of `plainLint`.
- **The launcher's entry comes with A1.3.** It needs the activity it starts, and Android does not install an alias without one. Until then only Plain Dev's debug build has
  an icon, for the design tokens.
- **Nothing leaves the phone by the third way either.** Android 16 QPR2 can hand an app's data to an iPhone (`cross-platform-transfer`), and a way that the rules do not name
  is open. The plan named two.
- **Android does not say whether it has asked.** "Never asked" and "denied for good" look the same, so `SystemAccess` remembers the question and the first refusal, in the folder
  that no backup takes. A permission that Android took back by itself counts as never asked. "Denied for good" decides words, never whether to ask: a person can put "ask every
  time" back, and asking in vain shows nothing.
- **WorkManager is in the `full` edition alone.** The browser has no work without a window. Its foreground service and that permission are taken out: from Android 12 on urgent
  work is a job.
- **The core is one shared start of the process** (`SharedStart`). A caller that gives up stops only its own wait; a failure is forgotten before anybody hears of it; a time limit
  inside is a failure, or it would look like the caller's own end. The databases outlive a failed start, so no file is opened twice.
- **What a start costs,** measured on a phone (API 37) with the debug build, median of 11, in two runs of two builds: 260 and 284 ms until `onCreate`, the runtime and the code's loading included, and 59 and 54 ms from there to the
  first work of a receiver. A start with nothing owed leaves neither Plain's store nor WorkManager's behind. From a tap's broadcast to a dead process until the reply is sent: 1.7 s, with a test's reader and sender
  that answer at once and an app whose data was just cleared.
- **`PlainApplication` opens nothing.** It installs the marks and the guards, and calls the push seam, which is empty until 05 M7.3 has a Firebase project.
- **The rules of replies and answers are in `:engine:messages`** (`OwedWork`), without Android, so a JVM can be ended at every place where something was written, read, sent or
  shown. The real store takes the place of the test's with 05 M7.2.
  - **An answer's read is ordered by a number, not a clock:** a read counts for the taps that were kept before it began, a whole one for good. One tapped during it waits for the next.
  - **An answer whose countdown message does not come is looked for again and again, but not for ever.** `outbox-waiting` reads the queue once more in each of its runs: the server may get that message
    later than the tap. After 4 h 15 min (`tapLife`: the longest countdown and its three extensions) every countdown the person can have seen is over, so the answer is dropped like every
    other one after the end, by a run or by the next start of Plain, without a network too. After a restart of the phone only the time since that restart counts, so none goes early.
    The same end holds for an answer that no read could judge. One whose countdown is over goes sooner, right behind a run's read, whether that read worked or not. Not before it: 5 more minutes may wait in the queue.
  - **No text waits for an answer** (`holdsUp`), as on the iPhone (`drainDue`: its countdown rows "never block regular messages"). An answer is a mark on its message, so nobody sees when it left; a
    text that waited for it would be missed by everybody. An answer does wait for the texts before it in its chat, and answers leave one at a time in the order they were tapped.
  - **What may go is asked at the last moment.** Each claim of a message drops the answers whose countdown is over by then. `MessageSender` must ask `mayGo` again right before each request, behind the
    sealing and any wait, as the iPhone asks `mayPost`: is the same account signed in, is the message still there, does the countdown still run? What has left the phone cannot be called back.
    What came of a try is written only while the message is still there and its account signed in, so a failed send brings nothing back after a sign-out.
  - **A send ends in one of five ways, as on the iPhone** (`SendOutcome`). It has no kind of its own for "no network": no answer means that this message waits and its chat with it (`NOT_NOW`), and the
    other chats go on, or one message that is too big for a weak network would hold all of them up. Only a session that is over or an app that must be updated ends the run (`STOPPED`), and
    then nothing asks for another: the rows stay, and each start of Plain tries once, the first one after an update too. When a session comes back without a new start, whoever brings it back asks (05 M5.4).
    What the server refuses for good (`REFUSED`) is not sent again by itself and holds nobody up; the message stays for "Not Delivered" with Retry (05 M9.3), an answer is undone (05 M19.1).
  - **The outbox never backs off itself.** A work that backs off is not an urgent one any more, and every later message would be sent by it. `outbox-waiting` tries again.
  - **Every start of the process takes up what is owed at once,** whoever woke it, with a fresh urgent work that replaces the old one of its name. Appended, as the plan first had it, it
    waited behind the dead process's work: that one is tried again after 30 s at the earliest and no longer as an urgent one, so a second reply behind it could miss its
    60 s and become a draft. Nothing goes out twice: a reply's try is stored before its read (`TRIED`), a message keeps its id, and in the one process two locks let one read or send at a time.
  - **A process that Android starts for a work alone looks for what is owed too.** Seen on a phone (API 37) and read in WorkManager 2.12.0: if the last process died in a work, WorkManager's
    start (`ForceStopRunnable`) sets that work back to "enqueued" and schedules its job again, which stops a job that is just starting. The work has a counted run by then, so it must wait
    30 s, and `WorkerWrapper` returns before it makes a worker: nothing of ours ran. The job then stood for 60 s and more in a frozen process. So the core also starts where WorkManager asks for
    its configuration (`EditionApplication`). That happens only when WorkManager starts, off the main thread, and the scan's fresh work comes after WorkManager's own cleaning. A start of Plain
    with nothing owed never gets there. If the core fails there, it is tried once more after 1 s.
  - **Android does not hurry to start a process again whose job died with it.** Read in JobScheduler's source for Android 15, 16 and 17, seen on a phone with 17: `onJobCompletedLocked` tracks the job again,
    ready and without a delay after a first death, and asks nobody to look at it. It runs when JobScheduler next looks at all jobs, for example when the charger is put in or doze ends, or when
    something this job waits for changes. An urgent job is no exception. On the phone,
    awake and on the charger, it had not run after 140 s in 3 of 3 tries, and each time the next start of Plain sent the message once.
    So Android alone gives no fixed time, and what we promise is: not lost, not sent twice, and sent by the next start of Plain at the latest. The iPhone at the pin does the same.
  - **A timed work beside the urgent one helps and is no bound.** With one that may run after 30 s, the message went 52.7 s and 52.8 s after the death in two tries. In the third, the first after the
    install, it had not gone after 140 s: that job was 110 s past its earliest time and Android had not yet noticed. The timed work comes with the direct sending (next section), as a help and not a promise.
    In nine runs on that phone, awake and on the charger, six messages went by themselves 53 to 68 s after the death, and three had not gone after 140 s. The next start of Plain sent each of those three once.
  - **What ends the process is not tried at once for ever.** Each try is counted in the store before it begins, and a try that Plain outlives sets the count back. After two deaths in a row only
    `outbox-waiting` touches it, whose wait doubles from 30 s, and no start sets that wait back. It holds up its own chat, no other. In a test with WorkManager's times a message that kills
    Plain each time is tried at most 8 times in the first 10 minutes. On the phone, started 26 times in 400 s, it ended Plain 7 times, and a reply to another chat went out. A notice that did it twice is given up: its words are in the draft.
  - **A store that fails while the start looks for what is owed ends nothing.** Plain lives on, a reply written meanwhile is told as "Reply not sent" with its words, and the next start whose store
    is well sends what was kept before.
  - **A replaced work ends the read or the message it is at.** The new one waits for that, so replacing costs no try. It stops between two messages. The count of a try
    belongs to that try: they are one piece, or a stop between them would look like a dead process.
  - **Dead after the send and before it was noted, a message goes a second time with the same id,** and the server keeps one (MS-043).
  - **Every reply is stored before it is sent,** to a chat that is not known too, and Android or any start of Plain goes on with it. What found no chat is a draft, never sent later by itself, with the words "Reply not sent". A reply that waits is not told.
  - **Only something new of the person's sets the wait of `outbox-waiting` back** (`keepsItsWait`). What a start finds never does, nor what is left of a work that a start asked for, through a settled reply too. Otherwise a
    server that is down would be asked every 30 s all day, because `outbox-waiting` starts a process each time.
  - **A work never answers "failed"**: what is owed would then wait for the next start of Plain. When the disk refuses, the settling of replies answers "again" too, also after `TRIED` is stored: plan
    01 said never, for fear of a second try, but the state itself rules that out, and the next run only makes the draft and its notice.
  - **A work of the person's that Android starts inside a test's process answers "again"**: the test's store owes nothing, so the work would end as done.
- **It holds on Android 15 too.** On an emulator with API 35, the lowest that Plain runs on, `SystemAccess` passed its 6 tests, and the groups "starts" and "offline" of `scripts/app-services-phone.sh` passed with 9 cases
  and no failure. "offline" turns the network off, so it runs on an emulator alone. The build was the one before the direct sending (`7b020bb`).
  With the direct sending the groups "starts", "replies", "answers" and "bounds" passed there too, 15 and 9 cases in two runs and no failure (the app code of `f5f1bb8a`); "offline" passed there too, 2 cases.
- **A receiver of ours cannot run code in `onReceive`.** `HeldReceiver` closes it. The first receiver asked for `filesDir` there, and on a phone StrictMode ended the debug build 60 ms after
  the start, with the reply unsaved.
- **Whether a reply was kept in time is one decision** (`Keeping`). `HeldReceiver` gives a receiver 8 s. A transaction that has not begun to write by then may not write any more, and the person is told.
  One that has begun gets half a second to end. If nobody knows by then how it ends, Plain says nothing, gives Android its receiver back, and tells only if it fails after all. If Plain said "not sent" and the
  commit still held, the person would write the reply again and it would go twice, under two ids.

## 2026-12-28: A reply also goes out directly, beside its work

- **As on the iPhone, the process that took the reply sends it.** The iPhone (3c617c6c9, `replyFromNotification`, `sendDueNow(within:)`) stores the message, sends in the same process for 15 s at most, begins nothing
  new after that, and leaves the rest in the outbox. One drain runs at a time. Here the receiver keeps the reply, then two things begin at the same time: the works are asked for, and the process runs `OwedWork` itself (`OwedDelivery`).
  The store and the work are the promise; the direct way is only faster. It has no rules of its own: the same `settleReplies` and `runOutbox`, the same two locks, the same count of tries, the same id.
- **Keeping and asking are one step that nobody can stop,** and from then on both ways belong to the process. Android stops a receiver after 8 s, and a stop right at the commit would otherwise lose the works of a reply that is stored.
- **The receiver ends early, as soon as something else holds the process:** when no direct run is under way and the works are stored, or when its own urgent work has begun to run; 8 s at most. Android brings a process its next broadcast only when the last
  receiver has ended (seen on a phone, API 37), so a slow send would keep the next reply from being stored. "Begun" is what the worker says itself, by its own name: a work that is only stored holds nothing, and one that ran before was stopped by
  the new one.
- **Something always holds the process while the direct run sends.** WorkManager stops a replaced work at once and starts the new one later.
  - A second reply replaces the work of the first: its own receiver is there until the new work runs. If the network has gone and that work must wait, it is there until the first reply's direct run is over too.
  - The work that settles replies hands over to `outbox`: no work ends while a direct run is under way.
  - The start of the process finds the reply that a receiver has just kept: `found` never replaces a work that this process has asked for itself, and it looks behind the same lock under which works are asked for.
- **A timed work goes in beside the urgent one:** `outbox-waiting`, after 30 s. It is for a process that died, and no bound. The process it starts looks for everything that is owed, so waiting replies need no timed work of
  their own. When nothing is owed any more it is cancelled, or every reply would start Plain once more for nothing. Asking whether something is owed and cancelling are under one lock with asking for works:
  a reply that was kept meanwhile either is seen, or asks for its timed work after the cancel. If the session is over the timed work stays, and starts Plain once for nothing.
- **Without a network the direct run begins nothing.** It asks `hasNetwork` first. What is to be sent is left to works that wait for a network. `outbox-reply-settle` alone waits for none (plan 01, 2.3): a reply to an unknown chat
  that was kept with a network and has none at its try becomes a draft, and the person hears at once that it did not go. If the network goes after that look,
  the sender answers `NOT_NOW`, and a try that Plain outlives does not count.
- **Whether a read is needed is asked behind the lock.** It was asked before it, and with both ways running each answer would have been read for twice.
- **The claim, the read and the settlement of a reply to an unknown chat are one piece, behind the lock.** Whoever is stopped while it waits for a slow send has begun nothing. The 60 s are looked at when the turn has come, so such a reply can
  become a draft by waiting behind a slow send. A reply to a known chat never does.
- **The time is taken in the same transaction as the replies.** Taken before it, a reply that a receiver kept in between would be from later than "now", and so a draft without its try.
- **One try to send has an end, 180 s (`owedSendLimit`).** Nobody can stop a try, and nothing else is sent, settled or read meanwhile. The sender's own limits come first: 4 rounds with a request for keys and one for the message, 20 s
  each, 160 s together. So only a sender that hangs meets it. Then the message stays with its id, counts as "not now", and the other chats go on. Android gives a work 10 minutes.
- **A message waits for an earlier reply of its chat that is not settled yet,** if the chat is known by now. Otherwise the second text of a person could leave before the first.
- **`outbox-waiting` settles replies too.** The queue may have refused their own work, and a process that lives on is not scanned again.
- **What can go wrong:**
  - *The direct run and the work start together.* One gets the lock. The other waits, then finds the message gone and ends. Two requests with one message are never under way at the same moment. If the first try did not get
    through, the second follows at once, and then `outbox-waiting` has it. If the server named a wait, the second ends without a request: the sender keeps the wait in its own row.
  - *The process ends after the reply was stored and before the works were.* The next start of Plain sends it, as today. New: the send itself can now be what ends the process before the works are stored, and then Android
    has nothing to start. The try is counted before it begins, so that end is bounded as every other.
  - *The process ends after the works were stored.* Before the send: the message goes with a work or the next start. In it, or before it was noted: it goes again with the same id, and the server keeps one. A reply to an unknown
    chat whose one read had begun becomes a draft and says so, as today.
  - *Signed out in between.* `mayGo` is asked right before the request, and what came of a try is written only for the account that is signed in. The direct run changes neither.
  - *The receiver's time runs out in the send.* Then the urgent work has not begun for 8 s. Android gets its receiver back, the direct run goes on, and nobody is told "not sent", because the reply is kept. The process may be frozen or
    ended in the try, and the case above holds.
  - *The direct run fails, or asking for the works does.* Neither stops the other.
- **Why the timed work can be so late.** Read in Android 17's source (`TimeController`, `AlarmManagerService`). JobScheduler has one alarm for the delays of all apps' jobs, and it is inexact: it may ring late by 75% of the time it was
  set ahead, an hour at most. 30 s and 75% are 52.5 s, and we measured 52.7 and 52.8 s.
  In two of the three late runs the phone script saw what the job waited for: for its time alone, which was over for 113 s. The one alarm stood 11 min 40 s and 9 min 8 s ahead, so it was set for something else. A job's time counts as over only when
  that alarm rings or something else makes Android look again. The source has a way there: a job that Android would not start yet for another reason, at the moment it is stored or looked at, is passed over when the alarm is set. That this
  happened to ours is likely and not proven, and which reason it was is not known. Everything else that the job asks for was there, the network too. In the third late run the log does not hold the alarm.
- **The limits are in `FixedChoicesAndroid.kt`,** the 30 s too, each with its reason and its row in `parity/fixed-choices-overrides.json`.
- **How it is checked:** every place where a process can end, with both ways running; both ways at once, in each order; a sign-out right before the request; a receiver that is stopped in a send and at the commit; a second reply in a slow send. On the phone, before and after, from the tap to "sent", to a dead
  process of an app that has run before.

## 2026-12-28: Messages: envelopes, sealing and opening (M2.3)

- **HPKE is Bouncy Castle's, in base mode, with a new `HPKE` and context for each seal** (SP-2). `Crypto.seal` takes the plaintext, the key and `info`, and nothing else: an ephemeral key or a nonce cannot be given. The tests that need a fixed ephemeral key call Bouncy Castle themselves with our plaintext and our `info`, and get the iPhone's bytes.
- **The padded plaintext is only lent** (`Envelope.padded`, `Envelope.decrypted`) and cleared on every way out. What cannot be cleared: Bouncy Castle's copies of the keys, its context, and the text of the message itself, which the caller holds.
- **What a refusal tells.** All that HPKE refuses is `Undecryptable`, all that is no plaintext is `Malformed`, without a cause. The later outcomes are named as on the iPhone, for our own store (`OpenFailure`). Nothing of them goes to the sender or the server: whoever builds the acknowledgement (M5) says only that the envelope was taken.
- **The order of the checks is the iPhone's,** since the first that fails decides what becomes of an envelope. One thing is stricter in time, not in outcome: the body is not looked at before the header fits this device and the row. A wrong recipient, sender's device, conversation or prekey stops before the body is read as one. The membership comes after the body, as on the iPhone, but only an accepted envelope hands out anything of it.
- **An unsend is the one look into a body before the signature is checked:** its `target_seq` must be the one the server took away, whoever sent it, as on the iPhone.
- **The checks get a body from a `BodyReader`,** which M2.4 brings. All 46 cases of `opening.json` hold with it.
- **A push is opened with a `PushView`** (MS-033, MS-034), the fields of the iPhone's snapshot that decide something, read from the store at one moment. The file, its MAC and `snapshot_mac` have no twin. The iPhone's steps 4 and 7 are one check here, and a resend is refused by the same line as everything that is not shown: all failures look the same there. That a chat with hidden messages rebuilds nothing after an unsend is the rule of the notification, as on the iPhone (`NotificationPlan`), not of the opening.
- **A time near 2^64 is judged without a sum that could pass the end.** At the largest time an envelope of today is stale, and one of that moment is in time.
- **A `PushView` that does not agree with itself is refused** when it is made: the list of another account as one's own, or a contact's list of another account or another pinned key. As the iPhone refuses such a file.
- **Every exception of Bouncy Castle about a key, a length or a tag is `Undecryptable`,** `RuntimeCryptoException` included, which is no `GeneralSecurityException` and no `IllegalArgumentException`.
- **A prekey in another writing** (its unused top bit set, or a number past the prime) goes into the shared secret as it was written (`other_writings` in `hpke-seal.json`), so that all apps make the same bytes.

## 2026-12-28: Messages: the bodies (M2.4)

- **`Bodies` reads a body, `BodyEncoder` writes one,** as the pinned iPhone does, member for member and byte for byte. `Body` has no public constructor that checks anything: what is read is checked by the reader, what is sent is built by the writer.
- **A number with a point or an exponent anywhere refuses the whole body,** also in a member that nobody knows, as on the iPhone. So the readers of `countdown`, `team` and `mention_ranges` see whole numbers only.
- **The optional members never drop a message.** `mention_ranges`, `mention`, `countdown`, `countdown_change`, `answer` and `team` are read on their own (`MessageMentions`, `CardMention`, `CountdownBody`, `TeamMark`), after the body holds. What is wrong in them is as if it were not there.
- **`OpenedEnvelope` has the body and the ranges that hold.** Whether a `ping` stays is decided from those same ranges, so what alerts is what shows. Who was a member when the message was sent is asked by the caller, who has the commits (`MessageMentions.ofMembers`).
- **The addresses in a text are found by our own rules** (`WebAddresses`), for one question: does a mention stand over an address that is written with its scheme. The iPhone asks `NSDataDetector`; Android's `Patterns` and `Linkify` answer otherwise, and by version. The rules were read from the detector's answers to 672 texts (`links` in `text-rules.json`), and all of them hold but for the two named below. Texts that are not among them can differ. What differs then is whether a name inside an address is shown as a mention and alerts. The length at which the detector stops (2,048 here) is a guess between 13 and 3,014. Two things are not copied, and in both a mention is left out: before `https://b.com`, `a.b/c/` counts to the address as `a.com/` does, and an address behind one whose host is a `%` or `^` is still an address.
- **The address of a card is read by `:core:browser-core`** (`SecureWebAddress`), whose reader of addresses was compared with Foundation's. `card_urls` has the pin's word on each kind.
- **Names are compared by full case folding** (`CaseFolding`), made from Java's own small and large letters: "ß" is "SS", "ı" is not "i". In Unicode 13 this puts the same characters together as the table of the standard, checked for every one. A script with small and large letters that is newer than the phone's Unicode is compared as it is written.
- **A typed `@handle` is found by the same folding,** as the iPhone finds it: `@groß` is the handle `gross`, and the range covers the words as they stand in the text (`handle_ranges`).
- **Noncharacters are taken out of every text that is sent,** before it is counted (U+FDD0 to U+FDEF and the last two of each plane): strict JSON has no place for them. What nobody types, as the name of a file, loses them when the body is written.
- **The thumb of a photo is read as the pinned iPhone's Foundation reads base64,** which is no rule but a table (`bodies.json`): too much padding is taken, `====` is one byte of zero, and `QR=/` is two bytes, the second of them the last character. Everything else in a body, and every other base64, has one spelling only.
- **At most 32 mentions go out,** the typed `@handle`s left out first and then the names, each from the end. A reader takes none of 33. The iPhone has the same rule in its engine; here it stands beside the rule for the bytes.
- **Where Swift compares characters and we compare UTF-16 units.** A mark that follows a sign makes another character of it. That is asked for where it decides something: the last slash of a card's `https://`, the `@` of a typed handle, the clock in front of a countdown's line, and both ends of a range. The name of a file is stricter on purpose (below). In the other places it cannot differ: the wire names of kinds, states and members are compared whole and are plain ASCII, which no other spelling equals; the prefix `plain.` stands in handles, which the server keeps to ASCII; line breaks and controls join with nothing; blanks are trimmed scalar by scalar on both sides.
- **The name of a file is refused for a `/`, `\`, `:` or line feed anywhere and a `.` in front, whatever follows it:** a file system does not see an accent on a `/`.
- **How much text fits** (`TextSize`): 4,000 scalars and 15,000 bytes of body, and one number for the composer, the smaller of what is left of both, a character counted as four bytes. Mentions are left out before text is, and the thumbs of photos from the last one on.
- **A report to Plain Team carries Android's name in the member `ios`,** which its mail prints as it is. The capability `device-rows` is not said, and nothing is told of the phone: Plain Team knows only Apple's.

## 2026-12-28: Measuring (F5.2, F5.3, one work with P3-03)

- **Macrobenchmark 1.5.0 measures, its own trace reader reads, nothing else.** `StartupTimingMetric`, `TraceSectionMetric` (mode `First`: a section that is
  not there gives no number, while `Sum` would give 0 and pass every budget), `FrameTimingMetric`, `MemoryUsageMetric`, and two `TraceMetric`s of ours.
- **A hitch is what a frame is later than the one before it,** per second from the first frame to the last. A row of equally late frames moves evenly. A
  frame that was never shown lasts until the next one that was ready after it. The next by deadline is not enough: Android draws a press ripple without the main
  thread, so frames go on in time while the main thread stands still, and one of them hid a hold of 34 ms (seen on a phone, in 4 of 9 runs).
  Frames that two surfaces draw for one refresh count once, as late as the later one. Their deadlines are not always equal: on the phone up to 81 ns apart, so
  what lies within 1 ms is one refresh. The 12 recorded runs give the same lateness and hitch as before that rule.
  The iPhone's number comes from Apple's tool; this is the same idea, not the same code.
- **Hitches are judged by our reader, not by `frameOverrunMs`:** Macrobenchmark's own number missed that hold in 3 of 9 runs. It stands beside ours, as a report.
- **The main thread** (plan 01, 2.3): the longest outermost slice that is no frame and no input, and the calls to other processes it waited for. Work
  that nobody named in the trace is in no slice and stays unseen. Logged in every run; a gate after SP-5.
- **`memoryMB` is the anonymous memory of the app's process,** the last value of the run (proposal; F5.5 checks what it holds).
- **The verdict of an A/B is the iPhone's `perf_ab.py`, unchanged.** Each test runs for both builds back to back, each time on a fresh install.
- **The order of the two builds turns with the rounds that count,** not with the round's number: a dropped round is made up for in its own order. With the
  number, three counted rounds could all have had the same build second.
- **Our recordings are known by their command and our files by Macrobenchmark's names,** not by "was not there before": others use the phone too. Generic
  names (`config.pb`, `trace_output.pb` in `/data/local/tmp`) are only reported. An app is uninstalled only when its APK's sum is the one we installed.
- **An A/A says "no difference" only when every metric is "same".** "Inconclusive" is no such word. Its own rounds are then judged again with base and
  candidate changed over in every combination: at most 5% may come out worse or better (accepted by the lead). Three rounds have 8 combinations, so there it is none.
- **What Macrobenchmark leaves on a phone** was read in its source. A measurement only cancels a running background compile job
  (`bg-dexopt-job --cancel`); Android's job service then runs it again by itself. `--disable` stands only in `SideEffectRunListener`, which also
  switches 40 apps off and puts both back at the end of a run, never of a killed one. We do not pass it. `cmd package` cannot show the job, the job scheduler
  can (`cmd jobscheduler get-job-state android 27873780`, the number from ART's source). `perf.drop_caches` goes back to 0 by Android's own init.
  Our scripts look at all of it before and after, put back what differs and say so.
- **We give Perfetto our own list of sources** (`perf/trace-config.txtpb`): Macrobenchmark's, without `track_event`. On a person's phone another app may have
  registered for that source and never answer. Perfetto then waits 30 s at each start and 2.5 s at each end (57 s for one measured start, 33 s of it this).
  Plain has no Perfetto library inside, so nothing of ours is lost. The public way is `ExperimentalConfig`, marked experimental by the library.
- **What a run costs without that:** about 8 s for each of the four process ends of the warm-up, of which Macrobenchmark sleeps 6, and 7 to 8 s for each measured start.
- **On a phone it may end no recording but its own** (`killExistingPerfettoRecordings=false`); by default it ends every one the shell may end.
- **No metric of the seven hitch ratios is in an A/B:** `perf_ab.py` leaves out what is marked `deviceOnly`, also on a device. The gate has them.

**On the browser's own window (P3-03, 2026-12-29).**

- `launchWarmMs` stands beside `launchDisplayMs`: the same start with the process alive. The iPhone has no such number. It has no budget yet.
- `WindowProofs` runs each way of the harness (interaction, motion, memory) on the browser's window, because its own metrics wait for their screens. It proves the harness and gives no number.
- The gate's verdict says how many metrics it measured. A metric whose screen is not there has passed nothing.
- The kept logcat names the main thread's work of 1 ms and more, so that a slow start has a name without opening a trace.

## 2026-12-29: What a shrunk build must keep

- The rules stand in the module whose native code looks the names up, as `META-INF/proguard/*.pro` in its jar: whoever takes the module takes them along. They name single members, and cost 1.3 KB of code in `prodBrowserRelease`.
- `scripts/smoke.sh` runs the shrunk build, since neither unit tests nor debug builds can show this fault. It writes its row through the test's own provider, which no release build has.
- Looked at in `devFullBenchmark`: all 19 class names of its merged manifest are kept. `OwedWorker` keeps its name by WorkManager's own rule, so a work that is stored survives an update. No class of
  Bouncy Castle is held yet, and we use its plain classes, no provider that is found by name. `BlockerNative` is not reached yet and its library is not packed; Android's standard rule keeps
  the names of native methods. These three are read from R8's lists and have not run in a shrunk build.

## 2026-12-28: The first window (A1.3)

- **Plain Dev now opens the bare screen:** a field, and a sheet with a second one. The launcher starts it through the alias `IconDawn`. The screen of the design tokens has lost its place in the launcher; `scripts/token-shots.sh` starts it by its name.
- **`TestEntry` leads to the browser's window and asks for DUMP,** as each other window of the tests does.
- **A window works before any file is read.** `AppTabs` (E4) claims its id at once, in memory. The database opens after the first frame of the first window. Stored tabs join the window whenever they come, and what it shows and holds by then stays.
- **`WindowRegistry` calls `AppTabs`:** a look and a load at each return to the front, a flush each time a window leaves, and further looks while a window that the person closed is still there. Android says nothing when a task goes. The first look comes after a second, and each later one waits as long as they have taken by then, so a task that stays costs less and less. Two looks a second apart without the task close the window, as before.
- **Until E6 no private tab outlives the process.** `AppTabs` has stand-ins for their file. A window that was private then comes back private and empty, or with its ordinary tabs if it has any.
- **Up to Android 16 a window from the launcher has no lasting bundle** (03, 2.3 item 6). Android 17 gives it one where a switch of the system is on: seen on one phone (API 37); 35 and 36 are read in source. So nothing in Plain may count on that bundle, or on its not being there. Both of Android's ways to save are written with the same rule, and either is enough. A window with neither is a new, ordinary one, even if its card in Recents was private. We do not hand a window over to a second task to get the bundle: the person would see it start twice.
- **Of a private window Android gets its id and the word "private",** in either bundle. A window whose mode the store does not know is saved as private.
- **Android saves nothing by itself.** The screen tells it not to ask its views, and `PlainComposeHost` gives Compose a registry of our own: both would hand over typed texts. What Compose remembered goes to the window's memory, and nowhere else, as the host leaves or its Activity ends (`HostState`: the newest value wins), so it comes back in an Activity made anew and is gone with the process.
- **A private screen goes with the window's last private tab,** with its field, its sheet and what was typed there, even when the next private tab opens in the same moment. The window then gets a new screen (`WindowRegistry.nextScreen`); a window without a tab keeps its mode.
- **Plain tells the phone's content capture as little as it can.** The Views of a private screen are kept from it (`importantForContentCapture`), and Compose's own reporting is off for the whole app, in both modes, before the first composition (`PlainComposeHost`). Compose does not go by what its views say, so it needs its switch; read in the version we ship, each thing it sends asks that switch first. What stays is the text of a web page, and Views that we do not keep out.
- **Recents gets a picture again only once the ordinary screen has been drawn** (`RecentsPicture`): a picture asked for before that would show the private one. The commit of the frame says so, and it counts only for the screen that asked.
- **A sheet's content is composed from one place in the source.** Compose names what it remembers by that place: the same sheet shown from two places would lose its texts.
- **A field's text goes into the bundle up to 8,192 characters** (`savedTextLimit`), else not at all: Android ends an app that hands over more than 1 MB from all its windows, and half an address is worth nothing.
- **In private browsing no field is learned from or filled.** The View says so itself. Compose has no such setting, so the host adds the flag to what Compose tells the keyboard. An address field asks AutoFill for nothing in either mode.
- **A change of language or text size builds the screen anew in the same Activity.** Everything else is a layout, or a change of colours.
- **`phoneStart` is `PhoneStart.line()`:** the kernel's own `boot_id`, which every app may read, is new after each restart and differs on another phone. If it cannot be read, the process makes up a line of its own, so that a stored number never counts by mistake. It goes into no log and never leaves the phone. That it changes with a
  restart is the kernel's promise and is not tested here.
- **Before the first frame** run only: reading the bundle, claiming the window, four Views and the ground behind them. The claim asks Android for Plain's own tasks twice, each time one call and one more for each task; nobody has measured them yet. The database, the core, the browser's services, Compose and a sheet that was open come after the frame.
- **Left to their steps,** as they have nothing to save yet: Find text (P3-19), the sidebar and the side pane's string (P3-25, P3-27).
- **How it is checked on a device:** `scripts/first-window-phone.sh` runs the 19 tests that need one, in five processes: both bundles searched whole, with an ordinary window as the control, recreation, the old Activity collected, the keys, the Compose guard and memory, the line of this start in two processes, and a window that comes back with both its tabs
  after `am force-stop` while the database is late. `scripts/first-window-mutants.py` breaks each rule that a JVM test holds.

## 2026-12-28: The engine is Android's System WebView (gate G1)

Decided on measurements of the frames and the bars of both engines.
GeckoView is out of the app. What the entries above say of it is the record of that time. Since 2026-12-29 the spike (`spikes/engine/`) has
WebView alone too.

**Why GeckoView lost**

- **Its blocker is an extension.** The first page of every launch waits about 0.35 to 0.5 s for it, WebView 0 to 1 ms. Each load costs 9 ms by the median, WebView 0.13.
- **Memory:** 466 to 693 MB with six light test pages, by the way they are kept, against 210 to 265.
- **Cold start:** 497 ms against 402 (12 starts each).
- **Sign-ins:** without help it loses every session cookie at each start. WebView keeps them with one public call.
- **Frameless mode:** the line being read jumps by 66 dp in 60 of 60 motions where the page has to scroll. On WebView it stays still in 84 of 84.

- **Its price in the app:** about 94 MB for each processor type, a new version every two weeks, and four closed Google libraries to keep out.

**What we give up with it:** the page behind the bar and the pill, a fixed footer that rides on the bar, blocking of redirect hops and WebSockets, a world of its own for each
third party's script, the last words of a page that goes away, and private tabs that write nothing to the disk.

**What the repo keeps of two engines**

- **`:engine:web` and `:engine:web-webview` stay two modules.** So the UI never sees a class of `android.webkit`, and the rules of frames, calls and held pop-ups are tested without a phone.
- **`ScriptHost` stays an interface with one implementation,** for that layer rule alone. What only GeckoView called is gone: `EarlyDocuments`, `PlacedDocuments`, and the parts of
  `FrameBook`, `OpenCalls`, `OpenReplies` and `WaitingActs` that WebView never used.
- **`plain.engine` is no switch any more.** A build that still passes it fails and says so.

## 2026-12-29: Messages: the cases that the next steps must pass (M1.2)

- **The pinned iPhone tests say what is right.** For the lifecycle, 35 tests of `AccountLifecyclePlanTests` run as they are, with their own checks, and each question they ask the planner is written down with its answer (`lifecycle/account-lifecycle.json`). Beside them stand seeded states and scripts, answered by the same pinned code. No expected value is written by hand.
- **The rules are recorded, the engine's tests are not.** Tests that play a whole phone against a server (`AcceptProofTests`, `NewDeviceJoinTests`, `AccountLifecycleTests`) are ported by the step that builds the engine they need: M5.4, M4.2 with M4.3, and M6.2 name them with their count (plan 05, section 4).
- **A file whose rule Kotlin does not have yet is read whole and checks nothing else** (`CaseFilesTests`): every member, every name, every count. Its real test is a row that waits in `uitests/plans/suites.tsv`, suite Contract. The lint fails when that step is done and the row still waits, or when a row is on and the test is not there.
- **The trust rule has both.** `TrustRuleVectorTests` plays the iPhone's walks through `TrustRule.decide` and compares the whole pin after each step.
- **The quick row is recorded as the iPhone shows it.** That Android leaves out an emoji the phone cannot send, and counts by the lenient rule (above), is not in the file.

## 2027-01-01: The lock of the private tabs (P3-17, second part)

- **One lock for the app.** It closes when no window of Plain is on the screen any more and when the last window leaves private, and only while a private tab has an address and the phone has a screen lock. A turn, a fold and a window made anew are no leaving. Sound that can be heard, or a small window, holds it off until the next time that Plain is left or comes back.
- **The cover that Recents gets is the locked screen.** It is up before the window leaves the screen, so the first frame back is locked already. The page is taken off the screen under it: what it asks then ends as for a tab that nobody sees. Dialogs of Plain's own are made clear and take neither fingers nor keys.
- **Nobody is locked out.** Only Android's plain word that no secure lock is set (`isDeviceSecure` false) opens it without a question; taking the screen lock off needs the PIN itself. Every error, too many tries among them, leaves it closed.
- **Android's question is no leaving.** With a yes, the window is neither paused nor stopped (real PIN, Android 15 and 17). Home and a phone that is locked meanwhile end the question as a no. After five wrong PINs Android ends it by itself.
- **The locked screen asks by itself once each time it comes.** After a no, only the button asks. Leaving the private tabs needs nobody, and shows the ordinary tab seen last if that is empty, else a new one.
- **A link from outside never opens behind the lock.** It gets an ordinary tab, and the window goes over to it.
- **An assistant is given no words of a private window,** for Android hands it those under the locked screen as well (`dispatchProvideStructure`).
- **In a low window the disc goes first, then the number of tabs, then the title.** Both buttons stay.
- **A picker and the camera are other apps, so they lock too.** Nothing tells them from Home. What was chosen waits behind the lock (`BehindLock`): the page gets it with the unlock, and leaving the private tabs takes it back and deletes the camera's picture.
- **Plain asks a locked page's site for nothing by itself.** A reload that a choice for the site owes, a page whose process has ended, and a typed address that waits for the internet or was corrected all wait for the unlock. Only a permission that is taken back reloads the page at once, for until then the page keeps it. A load that was under way, with its try without https, goes on, as does what the page itself does.

## 2026-12-30: The cover of a private window (P3-17, first part)

- **Recents draws its card from the living window.** With the gesture, the button and the key, Android 17 pauses nothing and tells the window nothing but the loss of the focus, for as long as Recents is open. `setRecentsScreenshotEnabled(false)` is about the picture that Android keeps after Plain was left. So a private window covers itself.
- **The sign is Android's word that dialogs close** (`ACTION_CLOSE_SYSTEM_DIALOGS`) with the reason "recentapps" or "homekey". It comes before the card begins to shrink, or within its first two frames. A Pixel 9 Pro XL gave it in all 11 swipes to Recents and to Home that were logged, and lost the focus 17 to 40 ms later; an emulator took 30 to 240 ms. Four pulls at the shade gave no word. The reasons are not documented.
- **Not the focus.** It goes for the shade, for each dialog and for a tap into the other half of a split screen too. A cover at each look at the time would make the page blink.
- **The word is taken from the system alone** (`RECEIVER_NOT_EXPORTED`): another app could make the window dark otherwise. It is asked for only while the window is private and after its first frame.
- **The cover goes** when the focus is back, when the window resumes, or when the focus was not lost within 0.5 s of the word. A phone that loses it later, up to 2 s, covers the window again. When the other half of a split screen comes into use, the cover goes after 0.5 s without a pause.
- **It covers the whole window at once and fades out in 0.25 s,** as on the iPhone. The keyboard goes with it and comes back to whoever was typing. A dialog of Plain's own is a window of its own and lies above the cover, so it is made clear for that time.
- **A screenshot or a recording that the person makes still shows the page.**

## 2026-12-29: The phone's bar (P3-07)

- **The iPhone's glass was measured in pictures, not guessed from its tokens.** iOS draws its glass itself, and what comes out is not the tint that goes in. Over a white page its middle is `#FFF6E6` by day, `#0D2437` by night and `#212121` in private, and over the dark start screen it is two steps darker: nearly nothing shows through. So glass over a page has colours of its own (`Frost`), and the tokens of `Palette` stay the iPhone's. The card that offers a page appearance has its own pair (`Frost.card`): gold over a dark page, blue over a light one.
- **The light at the edge is the same all round the top and the bottom**, not a line from the top left. By night 40 % white at the very edge, a fifth after 1 dp, nothing after 6; by day 90 %, seen as a pale glow inside a fine warm line. At the ends of a capsule there is little of it. Below lies a shadow of 3 in 255, gone after 9 dp.
- **Over dark ground the night's edge is a fine blue line,** gone after 2 dp. The iPhone's takes its colour from what lies behind it: blue over Plain's night paper (2.16:1), nearly white over a dark web page (2.35:1). Ours has one colour, between the two.
- **It is drawn once and stretched** (`GlassSkin`): the ends stand as they are and one column between them is drawn as wide as needed. Pieces that meet have one outline and a plain fill.
- **A capsule's end is no half circle.** The iPhone's straight part begins to bend earlier (row by row in `GlassTests.aCapsulesEndIsTheIPhones`). A capsule with no room for that, a round button, has plain half circles.
- **Back, Forward, More and Reload are Plain's own drawings** in the size and weight that the iPhone's have in its bar. Material's chevron is little more than half as high.
- **The glow under the glass is a finished picture, stretched** (`ChromeScrim`), not a blur by the graphics chip. After an install or an update the first frame has to build a program for each new kind of drawing, and that
  blur was most of 13 of them, 44 ms on the Pixel. Now there are 4, 8 ms. A picture is made once for each size and look, blurred by the exact bell curve (`GaussianBlur`); Android's in-memory blur was 5 of 255 away. A test
  compares it with the chip at eight densities: no pixel is further away than 3 of 255 and a fifth of the step to its neighbour. The chip needs the fifth. It blurs in a smaller picture, and its glow stands up to a quarter
  of a pixel off its place, on each side another way; ours stands the same on all sides. At 640 the chip is 0.37 off, so the test allows two fifths there. Enlarged and side by side nobody can tell the two apart.
- **Another thread makes the glass's drawings while the window is made** (`PhoneBarView.drawAhead`). In the first layout they took 3 ms, and the chip's first picture 6 more, for which the first frame waited.
- **No hidden frame builds the remaining programs ahead.** One was built and taken out again. On the Pixel it gained nothing that can be told from the scatter (docs/perf-log.md), it once hung the app, and it used the thread that every
  phone's first picture needs.
- **What the phone allows of glass is asked before the first frame, and listened to after it** (`GlassSystem`). Glass that turned opaque one frame after each start, as long as Battery Saver is on, would be a flicker. The three
  questions cost 0.4 ms of a cold start on the Pixel and the listening 2 ms.
- **The bar never asks for the engine before the first frame.** One such question made the first frame wait about 9 ms for a lock of Android's, held while the WebView's library loaded. `FirstFrameOnThePhoneTest` hears who asks.
- **A Back while the keyboard slides out may be lost, and Plain does nothing about it.** When the field closes in that time, the keyboard takes Back once more, from 14 to 32 ms after the closing until 152 to 197 ms after it; on the emulator (Android 17, Google's keyboard) 15 of 16 Backs sent
  21 to 55 ms after it never came to Plain. On the Pixel (Google's keyboard) all 8 that came 79 to 120 ms after the first were lost: Plain stayed, on the failed page with its sentence, and a later Back led to the page before. The cure would be to hold back the focus for everybody, for a press that nobody makes that fast. The same is expected, not measured, when a touch beside the field closes it. Other makers' keyboards may slide longer: that is looked at on a OnePlus (plan 06, 7.2).
- **A Back by gesture does what it began on, or nothing** (`BackHold`). A page, a sheet or a menu that comes under the finger ends the gesture. A button and a key have no such time in between and take what is there. A cover on
  its way out takes a second Back, which was meant for it.
- **TalkBack hears the whole address, whatever the pill has room for,** as on the iPhone. Before it stands what the page is: Reader, Translated, Post View as there, and Not Secure too: who sees the pill reads the warning, so who hears it gets it too.
- **While the address is typed, TalkBack and the Tab key do not reach the page.** A finger there only closes the field, so nothing on the page can be used.
- **Reload and Stop change under a finger, and the buttons beside the pill do not.** So it is on the iPhone: its Reload does not go through the gate of the bar. Whoever lifts asks for what the control says then.
- **A field that closes is emptied.** Its view stays for the next time, and a private word would stay in it for whoever reads the window's views.
- **A window that nobody sees tells its bar nothing.** Its tab may go on, and the store may show a private one by then. The bar takes only what is of its own mode.

## 2026-12-29: Messages: membership, bundles, the ledger and attachments (M2.5)

- **A chain is a value, a ledger is not.** `MembershipChain` gives the next chain with the outcome of each step, as `ContactTrust` does, so that a caller stores both or neither. `ConversationLedger` changes in place, for one caller at a time, and hands out copies: it is the model that the store of M6 is tested against, and holds a whole conversation in memory only there.
- **A `Commit` in hand keeps the rules of its bytes:** the counts, the order, nobody twice, and version 0 with 32 zero bytes for a create and only for it. Whether the change is allowed is `CommitRules`, which computes the one list of members that a commit may carry and compares. Both are the iPhone's, and so is the order in which the refusals come.
- **Whose signature counts depends on where a commit came from,** and the types say which (protocol 5 "Verification over time", 10 rule 4). A row of the queue gets the key as of its place there. The commits that a conversation begins with (`bootstrap`) are its past and may be signed by any device the account ever had: `BootstrapKeys`, without a pin whose own key is the question for what a server sends, and with it for the chain this phone stored. Commits that are fetched and move a chain this phone has (`fillGap`, `handleStale`) count only from a device in the accepted list of now: `CurrentKeys`. They have no place in the queue, so nothing shows that they were signed before their device was removed, and a stolen phone could add somebody. Both are made from pins alone, and neither can be given for the other.
- **One commit moves a chain by the key of a removed device, too: the one this phone has just signed.** No stranger can put a commit there, and if this phone was removed from the list at the same moment, the chain would break for good over an honest commit. Here `CurrentKeys.ofThisDevice` says exactly that much: this account, this device, this key.
- **What the caller must bound:** how many commits it fetches for a gap, whose end is a number from the server, and how long a row waits for the list of an account.
- **`MembershipVerdict` has `Admin`** beside `Member`. Opening takes both alike; what only an admin may do is asked by who applies the body.
- **An attachment is sealed with a key that nobody gives.** The nonces are the indices of the parts and begin at 0, so a key may seal one object only. The call that takes a key is internal, for the recorded objects. A key is a `Bytes32`, so the iPhone's `badKey` cannot come up.
- **Values own their lists.** What a body, a message of the ledger or a chain was made of may change afterwards, and what it hands out cannot be changed, as with the iPhone's structs. Kotlin's data classes keep the list they are given, so none of them has one, nor a map or bytes; a test looks through all classes for it.
- **The address of a card is compared as a text** (`sameText` of `:core:browser-core`), because "é" may be one character or two and Swift takes both for the same. It is the only place here where that matters. Member names of JSON and the texts that a mention counts in are compared exactly, on the iPhone too; ids, keys, kinds and types are ASCII and have one spelling; names and words of a mention were already compared in one.
- **Files go through one buffer of a part.** The size and the framing are checked first, then SHA-256 over the whole object, and only then is the destination made. A part is written after its tag was right. What fails leaves no destination, for sealing also. Another file that could not be opened for writing is not deleted. The length is read from the file that is open, not from its name, and a file that is longer or shorter at its end than at its beginning is refused. An object is read to the length that was named and no further. A file is not sealed or opened onto itself, by whatever name or link.
- **Bouncy Castle writes a part before it knows that the tag is right.** Where that is wrong the buffer is cleared and nothing of it is returned. Its own copies of the key cannot be cleared.
- **`AudiencePlanner` and `ResendRules` came here,** with the two trust tests that M2.2 left.
- **Times at the end of the numbers are subtracted, not added,** so nothing turns over.

## 2026-12-29: The start of the app (SP-4, A1.4)

- **Everything of the engine starts after the first frame.** Its background preparation, begun in `BrowserActivity.onCreate`, made the first frame 7.5 ms later (55.2 to 62.7 ms) and the page's first paint 31 ms
  earlier (351 to 320 ms). The mark asked for 50. A key pressed 300 ms after the frame showed equally soon. **Asked again** on a phone two to three times slower, or when a WebView comes whose background start no longer costs the frame.
- **No field of Plain has Android's stock line** (`editTextBackground` in every theme and overlay). It cost 7 ms of the first frame after an install and about 3 ms of an everyday one. Not kept: a field made after the frame, and paper
  filled in another way. Together with the first cure they gained 1.6 ms more, less than a run can show, and the first one leaves a frame without a field.
- **The App Startup provider stays.** It takes 0.4 ms.
- **The doors for links and rows are clear and have no starting window** (`Theme.Plain.Door`). With one of their own a link opened twice: first the door, then Plain sliding over it for 0.4 s. `Theme.NoDisplay` cannot be used, because
  a door finishes one turn after `onResume`. Android's own translucent theme cannot either: with five quick links its coloured bar moved over Plain as a black band.
- **The clear door stays, although a second tap right after a cold link can still reach the app below.** The old door's icon screen covered that app early; the clear door leaves it its taps until Plain's process has started.
  Measured on the Pixel (2026-12-29, link-router `ccf4b22e` with and without the clear theme): a link, or Plain's launcher entry as the ordinary window, over the Settings app, and one tap 5 to 75 ms after the command. Times count from
  the moment Android began to open the door or window.

  | What opens | Starts | Taps that Settings took | The latest of them, cold | Warm |
  |---|---|---|---|---|
  | An ordinary window | 16 cold, 16 warm | 10 of 32 | 27 ms | 32 ms |
  | The old door | 8 cold, 8 warm | 3 of 16 | 11 ms | 0 ms |
  | The clear door | 8 cold, 8 warm | 9 of 16 | 77 ms | 31 ms |

  The taps fell at uneven times and the log does not show where each one went, so the counts are no rates. With the clear door every tap that Settings took came before Plain's window had resumed, the closest 8 ms before.
  What the person sees then: in 6 of the 9 (3 cold, 3 warm) the next screen of their app stayed in front, and in 3 cold ones Plain came over it 0.2 s after the link. Why it stays: everybody sees a double opening, at every link; the gap
  needs a second tap within 0.08 s, and on a warm link it is that of an ordinary window. On a phone two to three times slower the cold gap would be 150 to 230 ms: calculated, not measured.
  **Looked at again** on a phone whose cold gap is above 150 ms (the list for a OnePlus and the first slower phone: plan 06, 7.2).
- **A cold link takes 18.5 ms more through the door than Plain opened directly,** and that is accepted: the price of one more Activity. Measured on the Pixel (`b4b2a32a`, a benchmark build): 108.5 ms (96 to 129) and 90 ms (81 to 98), middle
  of 20 each, in turn, from the making of the first Activity to the window's first frame. Measured again on the phones of plan 06, 7.2.
- **Black before a woken window: the cause was never found.** One film of a link on an Android 15 emulator showed about 0.15 s of it, before the clear door; on the Pixel 0 of 11 films with the clear door do.
- **The home screen's icons over Plain's paper for 0.1 s, and the last page of a warm window for 0.15 s, stay.** The first is Android's own opening, the same when Plain is opened by its icon; the second is as on the iPhone.
- **A text field of Plain's own has the AutoFill type "none".** The mark "not important for AutoFill" does not hold: from Android 15 on a switch of Android's, on by default, asks about marked fields all the same, and the
  request describes the whole window, a private one too. In a View it is `getAutofillType() = AUTOFILL_TYPE_NONE`, in Compose `contentDataType = ContentDataType.None`; the mark stays beside it. The exception is a field whose row in the
  plan gives it a content type because AutoFill should help there (the email address, the emailed code, the sign-in of a site); the address field of a private window never is one. Text fields inside web pages are not Plain's and stay as they are.
  `scripts/autofill-emulator.sh` proves it for the address field and a site's sign-in. The fields in sheets are still open: the steps that build them check theirs (plan 03: P3-09, 23, 43, 57; plan 05: M9.2, M10.1, M10.2).
- **Medians of warm starts wander by several milliseconds, and that is Android's doing.** In about half of the starts, of `dev` and of this step alike, resuming a window takes 9 to 19 ms and not 4: the call that adds the window
  (`addToDisplayAsUser`) waits for the lock of the window manager while Android's animation thread holds it. A comparison looks at the share of such starts before it looks for a cause in Plain (`docs/perf-log.md`).
- **A cold link shows the mark while Plain opens,** as a start from the launcher does. That is Android's way; iOS shows bare paper for a link.
- **What the first frame shows is a file of its own for each window** (`LaunchMemory`), read on a thread while the window is made and waited for 40 ms at most (`launchPictureWait`). A private window leaves one word. A window
  whose name Android lost gets what was left last; a known window without a record opens to search, never to another window's page.
- **A window writes that file as it is left** (`LaunchRecords`): the tab, its address, the time and the state of its bar. The process writes, one after the other, so a write outlives its window. What cannot be written deletes the
  record of before. A split and the reader leave the search, a private tab takes the page's record away at once, and a closed tab takes its own. 25 windows are kept (`launchWindows`). Until the page is drawn, paper lies under the bar.
- **The window that was left last is a name, not a second copy.** While that name changes there is none, so an end of the process between two steps gives the search and never an older page.
- **Every window decides its own launch, once in a process** (`LaunchScreens`): an Activity made anew before it is over goes on with the same one. Only the first window of the process is measured.
- **A window without a tab on the screen shows the ordinary one seen last** (`seenLast`), as after private tabs or when its own tab is gone. After private tabs the search lies over it from its first frame. Only without any tab the
  search opens by itself.
- **The search of a launch is empty, and what is entered there gets a tab of its own,** with the page under it as its opener. The mark for that is the window's (`WindowValues.isFreshSearch`) and goes with the search.
  That holds for words typed before the stored tabs are read, too: the page that comes under them is not theirs to replace.
- **Clear History and Data takes the records** as a part of its own (`ClearedElsewhere.clearLaunchRecords`), behind the writes that are under way; what could not go is done at the next start.
- **Coal without a private tab:** private tabs do not come back yet (04, E6), so a window that was private opens on bare Coal, turns to the ordinary one when the stored tabs are read, and is ready then.
- **A start without a window is told by the empty queue.** Android hands over the window while `Application.onCreate` runs, so if the main thread has nothing left to do before a window came, a push or a worker started the process, and no launch is measured.

## 2026-12-29: The way of a link to its window (A1.5)

- **The living windows are asked first, then Android's list of our tasks, and no file.** The plan had a file that names the last window. Nobody needs it: a living process knows which window
  was last in front, and otherwise Android lists its tasks. Its reference promises no order there (its source has the newest first), so nothing depends on it: a wrong order means another window
  of Plain's, never a lost link or a second tab. The door does all of it before its first frame and leaves, so it has nothing to save.
- **A task without an Activity is woken by `moveToFront()`,** not by an intent of ours. The reference promises that its Activity is made again, with its state. So no copy of a link
  reaches a window that may be private. The price: a process that dies in the 3 s between that call and the window loses the link.
- **A link that has no window gets its tab without one, and that is written at once** (`WindowRegistry.keep`): when the person went home before a window was asked for, when none has come after 3 s, and when a window leaves before its first
  frame. It goes to the window that was claimed last, selected, so it is there at the next opening, also if the process has ended. Plain does not come forward for it. A window that comes while the process lives takes the link as ever; if it
  is another one, the tab moves there. Before, such a link was in memory alone. **Not taken:** a file of waiting links, a second store for what is a tab anyway.
- **A task that was woken and does not come within 3 s is not woken again** (`windowWakeWait`): `moveToFront()` may do nothing and says nothing. A link that came with the first one or within these 3 s only waits and keeps its tab; the next one
  opens a new window, and all are in it, once each. Before, each tap for 10 s did nothing, and the one after that woke the same task again. A window that takes longer than 3 s to wake may find a second one beside it.
- **Only a new window's intent has a copy, and only of a web link:** the address, the id, who asked. The other commands show a screen, and a tap brings that back.
- **One queue.** `CommandInbox` is gone: a second queue for the same job. Its rules (one at a time, in order, what waits goes to the next window) are `CommandQueue`'s now.
- **A door ends first and asks for the window then; in a burst the window waits until the links have stopped for 100 ms** (`DoorKeeper`). Android drops the links that wait for a covered door
  when that door ends. Links that came, while the door asked first: 27 of 50 from another app on Android 17. With the door ending first: all on Android 17, but 65 of 151 on Android 15 (emulator).
  With the wait: 150 of 150 from another app on both, and all 340 that Plain sent itself, 0 to 160 ms apart, in order.
- **The door itself asks for a new window, though it has just ended** (`TaskOpener.openNew`). Asked for by the application, the window could be refused: then the link opened nothing, and Plain was not told. Android 15 refuses a new task
  (result 102, `[ASM] Abort Launching` in its log) when nobody is named who asks, the app has nothing on the screen and the home screen alone is visible. A door that Android has not shown yet is nothing on the screen. An Activity that
  asks counts even after it has ended (`checkTopActivityForAsm` in the sources of Android 15, 16 and later). Proved on an Android 15 emulator with one link over the home screen, the app fresh, the door made to draw 600 ms late: 0 of 5
  windows before, 5 of 5 after, in turn. With the door as fast as it is here both opened 5 of 5, so a slower phone is where it would have shown. Once a start had succeeded on the same data the old way was let through too; why is not known.
  Never seen on Android 17 (6 of 6 the old way). **Not taken:** the window first and the door after it, in one turn. That opened too, but lost 1 link of 400 in a flood, the one that came between the two. This way 0 of 1,200: 800 on Android 15, 400 on Android 17.
- **Known limit: Home within about 0.1 s of a link that starts Plain takes the link away.** The door is not in Recents, and Android removes such a task as soon as nobody sees it (`recent-task-trimmed` in its events log). Plain's process is
  still starting then, so the door is never made and nothing in Plain hears of the link. As long as no door is in Recents, no code of ours can keep it. Android 17 emulator, Home 0.02 to 0.1 s after the link: 13 of 13 gone; on a loaded one also at 0.4 s, 10 of 10. With Home done before Plain's process ended, 0 of 200 on Android 17 (108 under load) and 0 of 100 on Android 15; `ColdLinkTests` keeps that order. A run
  that lost 1 link of 16 before had the same signs, but its log is gone: very likely this, not proved. With the door made the link stays (A1.6). Android 17 emulator, the process ended after Home: of 36 links whose door was
  made, Home 0.4 to 1.2 s after the link, all were there at the next opening; without a door 6 of 6 gone. In a build where no window is ever asked for, 6 of 6 were lost before and 0 of 6 after.
- **A kept link's tab that is closed in its window before the queue comes to it stays closed** (`WindowRegistry.wasClosed`). One that went with a closed window was not seen, and opens in the next.
- **A link that was kept without a window stays in Plain,** also when an app of the phone owns it. Whoever went home and opens Plain later wants Plain, and once the process has ended the link is a tab there anyway. The price: a
  window that takes longer than 3 s to come (`windowWakeWait`) shows the page instead of the app.
- **Whether a page lies in the local network is the engine's to say,** not Plain's to guess. Without Android 17's permission a WebView ends such a load at once with an error of its own (measured on 149, read in Chromium's source for 147, the oldest that Plain takes), and a grant reaches it without a restart. So Plain looks up no name and holds no page back. One guess is left: a `.local` name that was not found while the permission is missing.
- **A living window comes forward by itself,** with an intent from its own Activity. After `AppTask.moveToFront()` Back led to the home screen; now it leads to the app that had the link
  (Android 15). A task without an Activity can only be woken by `moveToFront()`; where Back leads from there is not tested.
- **No limit for a flood of links.** Many tabs, one window.
- **A window that comes later than 10 s after its launch may find a second one beside it,** when Android listed no task for it by then. Each link still has one tab, in one of them.
- **An empty tab that Plain made does not take the link yet,** as it does on the iPhone (`tabForArrivingContent`): there is none before 03 P3-16, which also shows the other commands.
- **A flood that never pauses gets its window after a fixed time** (`doorWait`, 200 ms), counted from its first link; the rest comes behind. **The door stays then,** and ends once it is quiet: ended while links still came, it took some along on Android 15 (up to
  5 of 60). With the door left, 60 of 60 came at 10 to 80 ms apart, also with 100 ms. Why 200 ms and not 100: a door that
  stays has to be brought forward once more to end, and with 100 ms that happens in more bursts. Only bursts wait; a single link does not. A refused address lengthens
  no wait, and its door ends at once. What a door takes is read on another thread, one address after the other: the first host of a process with a letter outside ASCII
  unpacks a table, 43 ms on a Pixel in a debug build. The table is unpacked after the first frame.
- **What comes through the open door counts as another app's, `plainbrowser:` links too.** Plain's widgets, tiles, fixed shortcuts and rows have the closed door, and only they count as the person's own. The price: `open?url=`
  from another app may be offered to the app that claims the page.
- **A link from outside of more than 65,536 characters opens nothing** (`doorAddressLimit`), and says nothing. Android copies the address into its lists of
  tasks, which have no room for much more. A link of more than 8,192 characters opens as every other, but its new window's intent has no
  copy of it: if the process ends before the window took it, it is lost.
- **Order holds within a window, not across them.** A link in one window may open before an earlier one that waits for a sheet in another. A window that waits must not hold up
  the others.
- **The next link goes to the window the person uses,** the top resumed one of two side by side, not the one that was started last. Otherwise a link could land in a private window
  because the ordinary one was touched last.
- **If the person has left Plain, nothing comes up over the app they are in.** The permission to come forward belongs to each delivery (`Waiting.mayCome`) and stays with it when its window
  closes. It is given while a window of Plain's or a door is the top resumed Activity: a door that is only resumed may stand beside the app that the person uses. Android says "top" a
  moment after "resumed", so a link waits for that word, at most 500 ms (`doorTopWait`). On an emulator with Android 15 an ordinary
  single link waited 2.6 ms for it on a warm start (median of 40, longest 10.1) and 8.4 ms on a cold one (median of 15, longest 11.2); the address is read meanwhile. Without permission the link opens in a window that is there. If there is none it waits, its door stays,
  and when the person comes to the door or sends another link, its window comes.
- **A door ends only in front.** Android hands a door what waited for it before it says that the door is in front. A covered door may have a link waiting that Plain does not know of, even
  if all it brought so far was refused. So it stays, without a word, until Plain is used again: then it comes forward for a moment, brings what it has, and goes.
- **A window that leaves before its first frame opens no database.** Its links are still in the queue, and that of a new window has its copy in the intent. A tab that exists all the same is written.
- **A window that comes with a command shows bare paper first,** never the last tab's picture and never the field with its keyboard: both would flash before the linked page. The queue knows before
  anything is drawn whether a command waits for the next window or lies in its intent (`CommandQueue.awaits`). A window that is there, or is woken, may have the field open: a command closes it, else
  the keyboard stands over the linked page and the first Back only closes that. What the person had typed is thrown away, as on the iPhone: there `endAddressEditing` keeps nothing, and the field
  opens with the page's address the next time, in the old tab too. The iPhone decides the same in `launchPlan`. Such a start is no launch that is measured:
  the door comes first, so the main thread rests before the window is there.
- **Commands run after the window's first frame,** at most 8 in one turn of the main thread (`commandsPerTurn`). Of links that come together only the last loads its page at once.
- **A window made anew by Android for a change of settings keeps its commands**, and no other window takes them; if it has not come after 10 s, they are given back. A window that ends for any
  other reason gives them back at once, also if it never arrived. One on its way out gets none. A screen that is replaced answers those who wait for its sheet (`ClearableScreen.replaced`).
- **A link's tab always has the link's id,** also when the stored tabs could not be read. If the stored session has it too, they become one tab (`TabStore.joining`). The queue remembers the
  last 100 ids (`knownDeliveries`), and apart from them the ids whose copy is in the intent of a window that has not come yet: that window may come after any number of links.
- **How it is checked on a device:** `scripts/link-router-phone.sh`. `scripts/link-router-mutants.py` breaks each rule that a JVM test holds. `DoorWalkTests` plays doors, keeper,
  queue and windows together in 3,000 random orders.

## 2026-12-29: Messages: accept proofs (M2.6)

- **`AcceptMark` is one object for the whole app, with a file in `noBackupFilesDir`,** and it does not know accounts. It looks for its file once in a run, at the first question, as the iPhone does; a write that fails goes again at the next question. It takes the phone's own clock and nothing else.
- **The verdict has a fourth case, `UnknownDevice`.** The iPhone fetches the friend's lists in the middle of its check. Here the check is pure: it says which statement needs lists, the caller fetches and asks once more, and until then it is no accept.
- **A fifth, `KeyInQuestion`, for a friend whose own key waits for a person.** The statement may be right, but nobody can say who signed it, so it is no accept now and is asked about again once the change is settled. That holds for a pin that is held for review, and also for one that is stored as changed while the change itself is not there: `TrustRule` treats the two alike.
- **Every news of an accept after the date sets the mark,** whatever its statement is worth, as the recorded cases say.
- **`judge` looks at the chat first, also when no statement came.** The server's bare word counts, before the date, only for the chat of exactly these two accounts, and never for an account that is gone.
- **Whether a chat waits is a value, `StoredChat`, computed from five facts.** The store's SQL (M5.2, M5.4) is tested against it. `StoredMessageKind` has the iPhone's numbers, because the question "did the friend write here" is asked of them.
- **`mayPost` takes the reading of the store as a function,** so text needs no store and a photo needs none before the date. When the store cannot be read, or has no such chat, a name, and past the date a photo or a file, stays.
- **Left to M5.4:** the statement that stays owed after a 204, what clears it, and the iPhone's 34 tests with a server.

## 2026-12-29: Messages: what the account keeps on the server, pushes, reports, joining (M2.7)

- **The profile, the settings and the history have one form,** so one object seals and opens it (`AccountSeal`). What comes back is `Read`, `OtherKey`, `NewerVersion` or `Unreadable`, and never an exception: a server can give back anything. A record of the history must have the id that its content makes, and an envelope in it must agree with its header. Its signature is checked by who reads the log (M5.6), who has the lists.
- **The ids of keys and records are `ID16`,** as they have 16 bytes. An id of another length is no id already for the reader of the wire.
- **Keys are derived once and closed.** `AccountData` holds three keys until `close`; the profile, which is sealed rarely, derives its key for each call. No call takes a nonce. The tests that make the bytes of a recorded blob put it together themselves.
- **The iPhone's exporter now writes `profile-seal.json`,** which was missing, and `push-request-seal.json` has its chat id in small letters. With capitals the iPhone refused every case for that alone, so the file said nothing about handles. The capitals stay as a case of their own.
- **A closed key is a mistake of the caller and always throws,** also when the server's bytes or a wrong code would have ended the call before the key was needed. The key comes before the plaintext is written down, and the parts that a plaintext is made of are cleared with it. A name or a JSON that was a string before stays until the collector takes it.
- **`PushInfo` reads the member `p` and no more.** The rest of a push of Apple's has no meaning here. The members have to fit the kind, as on the iPhone.
- **A sealed request is read by our strict JSON.** The server writes three members and no other form. A member that is there twice is one: we refuse it on purpose, because two readers could take two different ones.
- **A report's note has two rules:** `ReportNote.typed` for what somebody types (a line break becomes a space, and what is too long is cut) and `ReportNote.checked` for what is signed, which refuses. What the first gives, the second takes as it is; a test says so.
- **The secret of a join code and the seed in its answer are `Secret`s.** The text of the code is a string, which cannot be cleared, so it is made only when it is drawn. The answer is sealed in the PSK mode of HPKE by Bouncy Castle; its answers open on both sides. A test works the recorded steps out again by RFC 9180, with nothing of the code under test.
- **What is signed is what is sent.** Our JSON leaves noncharacters out (M2.1), so a text that is also signed or hashed by itself is cleaned before that, by the one rule `MessageText.written`. There are two such texts, the note and the profile name of a report. A body is hashed as the bytes that are sent.
- **Left to later steps:** the record of the settings and its merge, the snapshot of a message and reading the log (M5.6), the choice of what a report holds (M12.2), and the routes and events of joining (M4.1).

## 2026-12-29: Messages: the server's time, countdowns, what is covered, quick reactions (M2.8)

- **All four are pure and hold still.** `ServerClock`, `CoverRule` and `ReactionUses` are values: a change makes a new one, and whoever keeps the newest is one owner (M5, M9.1). None of them asks for the time; it is handed over.
- **A sum that would turn over stays at the largest number,** in the clock and in the fold. No server sends such times; a wrong one is then far away, never long ago.
- **The clock knows the boot it runs in, and a sample of any other boot is never taken,** stored or new. A higher boot count is no newer boot on Android: a phone that was set up from another one's backup may have a stored sample with a higher count, and then no fresh sample would ever count again. Whoever stores the sample (M5) keeps it out of the backup, because two phones can also have the same count.
- **What a device can repeat without end is gathered in one list that grows,** not copied for each piece: the uses of one emoji under many names, and the effects that wait for a message. Two tests count the bytes that are taken from the heap, so they do not depend on how fast a machine is.
- **The `Date` header has one form.** A leap second is refused, which only skips one sample. The day of the week is not compared with the date.
- **Of two events with one place in the chat the first handed over counts,** as on the iPhone. The server gives each place once, and the store will hold it once, so the order in which events arrive changes nothing.
- **`CoverRule` asks by itself whether a line can be hidden at all.** On the iPhone its caller does. What carries media is decided where the lines of a chat are made (M9.1), because a card can come from the words of a message.
- **`ReactionUses` counts by `ReactionEmoji.counted`:** one single emoji, also one newer than this phone. The row, its ranking and one's own reaction in the row leave out what this phone cannot send. Ties go by code points, as on the iPhone, not by the units of a Java string.
- **The row of a given size is only the menu's.** The iPhone's rule can also make a shorter row, which no screen asks for.

## 2026-12-29: What a tab tells the bars (before 7.4 and 7.5)

- **A row of the history menu opens the page that it names, or nothing.** WebView gives its entries no identity, so `PageHistory` follows the list at every change and gives each entry an object of its own. A row holds that object, and is good only in the view that it came from. In doubt an entry is new.
- **An entry that may have become another one is not offered.** The engine tells nothing of a frame's own steps, and what they add has the page's own address. So of several entries in a row with this page's address, up to the end of the list, only the first is sure; in a full list (50) that holds nothing else, none is. The iPhone lists them: WebKit has an identity for each. They would all have the title and address of the page that is open.
- **WebView's own `goBackOrForward` counts past entries** that a page left without a touch (Chromium, `GetIndexForOffsetWithSkipping`; seen on the Pixel, WebView 159): "two back" can be a third page. So it is used only where WebView can go the whole way in that direction. Else `history.go` runs in our own world, which counts every entry. Back and Forward themselves stay WebView's: passing such pages by is what they are for.
- **That script goes in two steps** (`PagePick`), since one that was sent cannot be taken back and a busy page runs it late. The first asks the page for the name of its entry (`navigation.currentEntry.key`), if its address and `history.length` are those of the pick. Every newer command, load or change of the list ends the pick until the answer is there. The second moves only if address, length and name are still the same, and not later than `historyStepWait`. A page that is busy for longer opens nothing.
- **A person's pick wins over a load that the page began by itself** in the same moment, as long as the list is still the one of the pick: the row opens the page that it names.
- **What that cannot tell apart:** a frame that adds an entry in the few milliseconds between the second script's sending and its run, when there was exactly one page ahead or the list was full (then neither address, length nor name change); and a command of the person in the same milliseconds, which that step may still overtake.
- **Where no script of ours runs, such a pick opens nothing.** That is the engine's own error page today, and a site with JavaScript off once there is such a setting. To load the address instead would drop the pages ahead and turn a form's answer into another request.
- **Reload Without Cache** is WebView's cache mode `LOAD_NO_CACHE` for that one load, and `clearCache(false)` before it: with the mode alone, pictures and scripts came from memory and the server was not asked. That call empties memory alone, but for the whole app: pictures of other tabs may come from the disk once more. The files of all sites stay, and no page is lost.
- **The mode stands from the wish on** (`PageRefresh`): set at the word that the load begins, it came too late for the page's own request (seen on the Pixel). It is put back at every end, also of a load that never begins, as a form that is not sent again.
- **The progress of a load that is under way stays when another is asked for**, until the engine says that another page's load begins: it may be a place in the page that is coming.
- **An insecure part never makes a secure page "Not Secure".** WebKit loads some insecure pictures and Plain says so. WebView refuses them all here (`MIXED_CONTENT_NEVER_ALLOW`), and tells of none.
- **The page tests' key** is made by the build (`pageTestCertificate`), so none lies in the repository. That test app alone trusts it.

## 2026-12-29: Custody of the keys of Messages (E14)

- **One file for each secret, sealed by the Keystore itself, under one key for what a push needs and one for the account.** The iPhone's Keychain has classes for this; here the two keys are the classes. The account's
  opens on an unlocked phone alone. No secret stays in memory for that, and each read asks the Keystore: 15.5 ms on the Pixel (a write 35 ms), 2 to 4 ms on the emulator. So never on the main thread or before the first frame.
- **Four answers, where the iPhone has three.** Android can lose a wrapping key and keep the file. "Lost" needs two starts, an unlocked phone and a Keystore that works otherwise; the file stays until the server has taken a list that
  the serving key signed. Before the first unlock after a start every answer is "unavailable", also for what nobody expects, because the folder looks empty then.
- **A key's origin is in its file's name.** The iPhone has one place for its own copy of an account key, and two marks beside it that say where it came from, so it needs rules for a mark that names another key and for a key that must make room.
  Here one write says it all, no key is written over, and `replaced-account-key`, `made-account-key-id` and `kept-account-key` have no twin.
- **A server's list alone retires no key.** Only this phone's own Start Fresh does, and only the key that it says it replaced. To make room in Block Store an entry may go whose account's list, read at that moment, is signed by another key.
- **What goes to the next phone is decided by where a key came from, and the cloud is a second question.** `joinedAccountKeyReach` is the one value for the owner's answer to OQ-65: "Yes, as on iPhone" (2026-12-29), so a scanned key
  goes to Block Store without a cloud copy.
- **A copy in Block Store that must go is written down before its key goes.** The iPhone deletes a Keychain item and it is gone; a call to Play services can fail, or end after its caller has. Sign Out does not wait for it. The record goes when a
  later start finds no copy. A store of a dead process that arrives later still is not seen (04, D3; open for G8).
- **What two starts saw may count although one between them found the key good:** when the disk refused both to write the note and to delete it, and that process then ended. Accepted, because "lost" destroys nothing: the file is kept,
  asked again each time the key is expected, and put back when it opens (`SealedSecretsTests.aLossThatWasNoneGivesTheSecretBack`).
- **The order of all this is proved by a walk, not by reading** (`KeyCustodyWalkTests`): two reviews each found faults of order. With any of their cures taken out the walk finds the fault by itself (`scripts/custody-mutants.py walk:`).
- **A Start Fresh key that was sent on two lists replaces "nobody knows which".** On the iPhone it then names itself; here its name has no replaced key. Neither retires anything.
- **`play-services-auth-blockstore` 16.4.0** (closed, from Google; in `:google:credentials` alone, so the edition without Google's libraries does not have it). Google now recommends Restore Credentials for signing in again, which plan 04 uses for that; it carries no key of ours, so the
  account's key still needs Block Store.
- **At Sign Out the keys go last,** after the session file and the store (05, 2.24): a key that nobody expects is a leftover, a session without its key looks like a loss.

## 2026-12-29: Sealed files, private tabs and their lock (E6)

- **A file of private tabs that does not open is kept, and today's tabs go beside it.** Android needs it, because a key of the Keystore can fail for a while or for good, and makers differ in how. Its tabs join behind the lock as soon as it opens. Plan 04, D8, "A file aside" has the rules.
- **Which private tabs there are stands in a table with the windows, `androidPrivateTab`; what they are, only in sealed files.** The iPhone writes one file over, and a close is what the next write leaves out. Here a file may open
  days later, or never, so what is closed has to be known without a key. First a record beside the files said that. It and the session were two truths, and each review found another order in which they parted. One transaction cannot part.
- **The table gives away how many private tabs there were, in which windows.** Its ids are random, and it has no address, title or time. Whoever can read it has the phone's storage open already. The iPhone's file says less, because it is one sealed whole.
- **A loss of power may bring a just closed window back, behind the lock; an ordinary death of the process may not.** A commit is there for the next process as soon as it is made, and for a phone without power only once it is synced. The gap is the
  milliseconds between the two. To close it the window would have to stay on the screen until the disk answers, which everybody would feel, against a case that hardly anybody meets and that the lock covers.
- **Only a commit that changes the private rows is synced,** with `synchronous = FULL` around that one transaction: "an additional sync operation of the WAL file happens after each transaction commit"
  (https://www.sqlite.org/pragma.html#pragma_synchronous). It covers all commits before it. The other way, a checkpoint after the save, syncs the log and the database and copies pages between them (https://www.sqlite.org/wal.html).
  On the Pixel the first took 1.1 ms and the second 1.5 (release build, 2026-12-29). With it a save takes 10 ms with 3 private tabs and 12 with 100; the form before, without rows, took 12 and 13. A start is as long as it was.
- **A start asks for a checkpoint once, and only if a file is to be deleted.** The process before it may have died between a commit and its sync, and then the rows are read but not yet safe.
- **A private change is written 2 seconds after the first one, and not 1 second after the last.** A save is two synced files here, so there are never two within 2 seconds.
- **Close All Private Tabs also ends the tabs in such a file.** It is a wish for all of them, those that nobody can see too.
- **A key that fails is never replaced under its own name.** The next one has the next number, so an old file opens again if its key ever does.
- **Lost only at the second start, and only for a clear reason.** A failure that does not say why is no reason, however often it comes.
- **The Keystore's keys need an unlocked phone and nothing else:** no question to the person, for the lock does that, and no StrongBox, which is slow and not in every phone. Android fixed keys of this kind in version 15, our lowest.
  `androidx.security:security-crypto` is deprecated and not used; what is here is the platform's own `Cipher` and `KeyStore`.
- **A file key stays in memory while the process lives.** Otherwise nothing could be saved after the phone locked, which is just when Plain leaves the front. A dump of the whole memory would hold it, and the tabs beside it.
- **A list of a private tab's pages comes back; what websites stored in it does not.** The private session ends with the process.

## 2026-12-29: Messages: the client, the session and the stream (M5.1)

- **One client for one session, one stream for one client.** `LiveMessages` makes a client when somebody signs in and closes it when the session ends, so an answer to the last account cannot reach the next. What is owed for an account asks through `callsOf(account)`, which asks nothing while another one is signed in. A sign-out is told through a client of its own.
- **A new session begins when all of the last one has ended,** its stream and its receiver included. An end that the server has said does not wait for itself: whoever begins the next one waits.
- **One operation is one job.** The HTTP client sends once. `Operations` repeats: the key and the bytes are made and kept before the first try and stay the same until the outcome is known. Tries, waits and the reading of the answer are one job, and whoever wants the same meanwhile joins it. It asks only as long as somebody waits: when the last one has left, a try that is under way ends, but no body is made and nothing is sent.
- **What the server has done is settled when somebody has the answer, and not when the server has said it.** Between the two whoever asked may leave. The answer then stays in memory and the key in the store, and the next one who wants the same gets it, without a request. Nothing suspends between the moment at which a caller takes the outcome and the return to them. The disk hears of it after that: if the process ends in between, the next wish gets this answer again, and nothing is done twice.
- **A refusal that nobody waits for is settled at once.** The server did nothing, so nothing can be done twice, and an old no says nothing of hours later. The next one who wants the same asks anew, with a new body and a new key.
- **What ends an operation is a list of what is allowed.** Its answer was read by the decoder of its kind, or the server refused it with a code that the contract names as a refusal of the thing itself, with the status that the contract gives it (`Operations.Next`, `TOLD`). Everything else leaves the outcome unknown and the key kept: an answer that nobody can read, a page of a proxy, an unknown code in good JSON at any status, 426 too, a ban, no session. An earlier try may have done it, and the word may come from something on the way.
- **23 hours after its first try an operation is not sent again.** The server remembers a key for 24. The time goes on while the phone sleeps, and another start of the phone counts as too long. Whoever asked hears that the outcome is unknown, and nothing is sent with a new key until `forget`. A wait that the server names beyond that time is not waited for, by nobody who asks again either.
- **A 409 makes a new body only for the codes that docs/messages-api.md §14 names:** `membership_stale`, `devices_changed`, `prekey_stale` and `revision_conflict` up to 4 bodies, `version_conflict`, `exists` and `identity_exists` once. The others are told at once.
- **`SessionState` knows how the session stands, and numbers it.** The number rises with a ban, a lift, an opened stream, a new reason to ask, another session and an end. A question about the account carries the number it was asked under, and an answer from before is thrown away and stays owed. A refusal of a call that was sent before the last good news (a stream that opened, a ban that was lifted) says nothing of the token, and of a ban it only says that the status is to be asked. An end that names its reason and a version that is too old always count.
- **A question about the account stays owed until it is answered,** also when no stream runs: on the ladder, and never before the time that the server named. One question is one try. Whoever waits for it hears of that try alone, so a server that refuses again and again keeps nobody waiting. The question why an account is banned stays owed as every other.
- **Behind, nobody asks for the status.** A refusal that comes then leaves the question owed, and coming back to the front asks it.
- **Behind, a refused token is tried three times.** Nobody learns there why it was refused, so each further try would only keep the phone awake. After the third bare 401 nothing more is sent for this session until Plain comes to the front or something is known of the session (`SessionState.isAtRest`). An operation that waits then ends as unknown and keeps its key.
- **The receiver hears one thing after the other.** `connected` returns before the first row of that connection is given to it, so it starts what needs the network and does not wait for it.
- **The `servers` rows of `reconnect.json` are not checked.** They record which server the iPhone reads from the id and the kind of a build. Android reads it from the build's own host (`MessagesServer.of`), and `AppVariantsTest` holds every build with its server. The `server` rows, with the address, the web host and the store of each server, are checked.
- **The 401 ends the session, and the status only says why.** The recorded cases say so, and MS-054 and MS-185 were corrected. Whoever asked gets the refusal itself. A session that the server has ended never begins again in this process, whatever the disk says, and what the disk refused is written later.
- **A stream begins in one place,** which looks at that moment whether there may be one: on the screen, not banned, set up, not too old. A lock is held from before its first question until its connection is closed, so there are never two.
- **After the first `upgrade_required` this process sends nothing more,** by any way: `ThisVersion` is one value for all who ask, the client of the restore too. Sign-outs that are owed stay stored for the next version.
- **Each owed sign-out has a client of its own.** Over one connection the server would see that two accounts were used on one phone.
- **The server's word on the stream:** after `revoked` with an active account the stream waits until Plain comes to the front again; `replaced` too.
- **Waits.** The ladder is the iPhone's. A time that the server names counts for the stream too, as the longer of the two. It belongs to the account and not to the run of the stream (`SessionState.Named`): neither front and back nor another session of the same account shortens it. `rollover` and `resync` connect at once, without a random delay, because docs/messages-api.md asks for that; the next one of a stream that was up for less than 60 s waits on the ladder. A network that comes back ends a wait, but never its first 0.4 s and never what the server asked for.
- **How often a bad network is asked:** with a stream that breaks at once, about 7 connects in the first minute and 2 in each minute after it. Beside the stream only an owed question about the account is asked, and that ends when a stream opens. Nothing is asked by itself while no window of Plain is on the screen.
- **Bounds of what is read:** 1 MiB for an answer unless whoever asks says another number, 1 MiB for one line and for one event, 16 MiB for one stream, and OkHttp's 256 KiB for a head over HTTP/1.1. Over HTTP/2 the head has no proved bound but the time of the call. A server that sends without an end is left and waits on the ladder.
- **A log line is a method, the first word of a route and a status or a kind.** No text of the server's and none of ours is in it.
- **An isolated test run has no server unless it names one** (`-PlainTestServer`), and says so by ending. A source rule keeps `PlainServer.of` out of tests.
- **The traffic part `api` still waits for M6.3.** Nobody can be signed in before, so the app makes no `LiveMessages` yet: M6.3 makes it with the one `ThisVersion` and the clock that runs while the phone sleeps, gives it the stored session and follows `AppForeground` with `MessagesBackend.follow`. The client of the restore routes is there for plan 04's E16.
- **Left to later steps:** a process that is killed between the sending and the answer (M5.4, with the store of M5.2), and the errors, codes and unread counts of `wire-more.json` (M5.4, M5.5).

## 2026-12-29: The view that is made ahead for a new tab stays (7.3)

- **It saves about 32 ms of the main thread.** From the tab's making until its view is in the window, on a Pixel 9 Pro XL (WebView 159), 20 tabs of each kind, by turns: median 23.8 ms with the view made ahead (15.9 to 32.7) and 55.9 ms with one of its own (41.1 to 64.5). At 120 Hz that is about four frames. Not shrunk, engine's part only (`WebViewCosts#ofANewTab`, release build).
- **Every tab was measured after the same rest of 1.2 s.** A first measure had the second tab right behind the first, and there both took the same (22.0 and 23.3 ms). So two tabs opened at once do not suffer from it.
- **Its price is memory, and that was not measured here.** It is one view, and it goes when memory is short (`EnginePool.giveBackMemory`).
- **There is no budget yet.** The journey of step P3-09 sets it, with the shell's part and from a shrunk build. `Profile.warmUpRendererProcess` is not used: nobody has measured what it would gain.

## 2026-12-29: Views for pages that are no tab's (7.3; WE-030)

- **The pool hands them out by slot,** as on the iPhone: one for each pane that shows such a page, a new one replaces the old. They count among no tabs, and the memory rules leave them alone.
- **They have a tab's settings and none of its scripts,** and only the worlds of their kind. What the reader answers and what a preview allows comes with their steps, and so does the call that loads their page: `nativeTrafficCheck` asks for the row of the data safety list that such a call belongs to, and today there is none.
- **A released view ends its load at once and itself only when it has left its window,** so that a pane can let it fade out. A dead process empties the slot and tells the pane; a view that was released before is nobody's any more.
- **Other profiles are refused until they come. A private one is there only while the private session has its profile,** and goes with it.

## 2026-12-29: One feature takes each script handler (7.4)

`ScriptFeatures` holds which feature hears which handler of the shipped scripts. Two never share one. What a page says to a handler that nobody takes is dropped in a release. A debug build stops as soon as such a view is made, so a forgotten feature is noticed on the first page. The scripts of later steps run already: their handlers stand in `ScriptFeatures.AWAITED` with the step, and each step takes its own out. The pop-up of the page's own world is none of them: it comes through `heldBack`.

## 2026-12-29: What a form held is told once its page has gone (7.4; WE-105)

On the iPhone AutoFill's script says at a page's end what its forms hold. On Android a page that the engine keeps for Back can say nothing at that moment: such a word is lost, and the page is thrown out of the cache for it. So the script says it earlier, as the page sets out, and `FormWords` holds it until the page has gone.

- **In memory only,** one entry for each page. The script never puts a password in it, as on the iPhone.
- **Dropped when the page stays after all:** a download, an answer without a page (204). Dropped too when the tab closes or its process dies.
- **A new try replaces the old one,** so what counts is what the form held in the end.

**Which words of a page are lost, and why that is enough.** Android's page hears that it sets out only where it leaves by itself or by Back. When the app loads an address or reloads, it hears nothing, and at its end it must be silent (the cache for Back) or is not heard (another origin). Nothing is lost by it: the last word of a main page counts only if the next page answers a form (docs/plan/02, 2.19). So no load asks the page first and none is held up. Step 7.24 must keep that rule: a word alone is no reason to offer.

| How the page ends | The word on Android | On the iPhone |
|---|---|---|
| The page's own form or link | Comes, as the page sets out. Measured, WebView 149 and 159 | Offered only if the next page answers a form. Read |
| A typed address, a link from outside into this tab | Does not come with the cache. Measured, 159. Without it, only before the same origin. Measured, 149 and 159 | Dropped. Read |
| Reload | Does not come with the cache. Measured, 159 | Dropped. Read |
| Back | Comes, with the cache, to the same origin. Measured, 159. To another origin: not measured | Dropped. Read |
| Forward | Not measured | Dropped. Read |
| The tab is closed, or given up beyond the pool's limit | Nothing is told. A closed tab: measured, 149 and 159. A tab that is given up closes its view the same way: read | Nothing is told: its handlers go first (`tearDown`). Read |
| The tab is taken out of the window, the app is left | The page does not end. Read | The same. Read |
| The page takes a frame away | Comes. Measured, 159 | Offered at once, whatever comes next (396). Read |
| A frame goes with its page | Comes, because Plain asks the frame (below). Measured, 159, for the page's own form and a load of the app, to the same origin and to another | The same. Read |

**A frame with a form is asked, for it hears nothing.** The iPhone offers for a frame at once, so its words may not be lost: a payment provider's form stands in such a frame. But a frame does not hear that the page around it sets out, and in the cache it must be silent.

- **A frame says once that somebody typed in it,** and once more when it comes back from the cache for Back, since the app knows it as a new one then. Only such frames are asked, so a page without one costs nothing.
- **They are asked right before a load of the app goes out, and when one of the page has begun. No load waits for that.** The old page still answers until the next one commits. Measured with the question at the start of every load, on a Pixel 9 Pro XL, WebView 159, with a server on the phone and, for a load of the app, the next page straight from the browser's cache: the words came in 95 of 96 tries, 24 of 24 of them with every core busy and 24 of 24 with the frame itself busy. The one that was lost was a load of the app. What a person loses then: Plain does not offer to save what they had typed in that frame, and they type it again the next time. A slower phone and another maker's are not measured. A question that comes too late loses the words, and the page is not kept for Back. On an emulator under load one of the page's own loads lost them too. So the contract's case tries each load up to three times and wants the word once; on a phone more than one repeat in all is a fault.
- **An answer counts for the load it was asked for alone.** One that comes after its load ended with nothing, or after another load began, is dropped. If that other load then ends before its own answer, the words are lost: older words would be wrong ones.
- **An answer is held like the other words:** in memory, dropped when the page stays, told once when the frame has gone. A form that is sent meanwhile is told at once and not a second time.
- **A page may forbid its own move or make it itself without leaving.** The script sees that (the `signal` of `navigate`, and `navigatesuccess`; `navigateerror` is not told in our world) and what it had said is dropped.
- **A word at the very end, for Plain to drop if the page comes back, was not taken:** Chromium drops a message from a page that is in the cache and throws the page out for it.

## 2026-12-29: The engine keeps pages for Back and Forward (7.4)

**On in every tab,** where the WebView has the feature (`BACK_FORWARD_CACHE`). A page that comes back is as it was: its scripts, what somebody typed, its place. Measured on a Pixel 9 Pro XL with WebView 159; another maker's phone may give other times:

| | With | Without |
|---|---|---|
| Back to a long page | 18 ms | 67 ms |
| Back to a slow page | 21 ms | 469 ms, and its place was lost |
| Forward | 19 ms | 61 to 63 ms |

**What throws the kept pages away** (Chromium's source, 147 to 159; the first three also measured on 159). It is a rule for the pool:

- The view leaves the window. Out of sight but in the window keeps them. A switch between two tabs leaves the view in, so nothing had to change; a view that the pool takes out loses them. What it would cost to leave more views in is measured in 7.10.
- `keepDrawn` changes (`offscreenPreRaster`).
- Reload Without Cache, or any other change of the cache mode.
- The user agent changes, or a script or a listener is added to the view. So both are set before the first load.
- The app runs a script in a page that is in the cache, or the page sends the app a word from there. So the bridge is silent from a kept page's `pagehide` until it is back, and then says hello again.
- **A page says a word just before its `pagehide`.** The browser has the next page by then, so the word comes from a page in the cache. It happened to every page left for another site while one of its fields had the keys: the engine takes the keys first, and our script told that the field had lost them, 0.2 to 0.5 ms before `pagehide`. Measured on an emulator with WebView 149: 0 of 5 such pages were kept, 5 of 5 with that word silent, 5 of 5 that nobody had touched. The Pixel with WebView 159 lost one of two in one run and none in another. So after somebody had typed, Back could be slow on any phone. With the cure below both kept all four ways of the case.

**What a page says as it loses the keys waits 100 ms** (`pageBlurWait`), in one place for all our scripts (`bridge.js`). A page that goes takes it along to sleep. A page that stays says it then, in its order, and at once when another field takes the keys or the page sets out by itself. So nothing of a form is held up. The words of two frames had no fixed order before either, for they may be two processes: whoever hears that a field has lost the keys looks at the document it came from. A word that another script of ours says by chance in the same moment can still cost the page its place; no page can know that moment when the app loads an address.

These scripts speak without a person's doing, and each new one adds to that chance:

| Script | When it speaks by itself |
|---|---|
| `ground.js` | The colour of the page changed: at most once in 250 ms |
| `dark-pages.js` | Its verdict or the page's ground changed: after a change of the page and at some late looks |
| `media.js` | A sound or a film begins, stops, or changes its volume |
| `cookie-probe.js`, `cookie-frame.js` | Only in the first 5 seconds of a page |
| `language.js`, `readerable.js`, `fields.js` | As the page is read, and a field that comes later: once |
| `translate-start.js` | While a page is translated, at each text that is new |

A new script that speaks at every tick of a clock would lose pages. It speaks when something changed, and seldom.

**A page with a frame of another origin in which somebody was is not always kept.** Measured before the wait of 100 ms below, which may cure a part of it: it came back from the cache in 82 of 96 tries in which Plain asked the frame, and in 23 of 24 in which nobody had typed and nothing was asked. So the question may have a part in it, but is not the only cause. The engine gives no more than "masked" as its reason. Such a page is then loaded anew, as without the cache. What somebody typed is there again in the page and in a frame that is written in it. In a frame that a script made, as payment providers often do, it is gone: Chromium does not give it back (WebView 159, `backGivesTypedTextAgainWithoutTheCache`). Before the cache that was so at every Back.

**With the words of a page told after its end (7.5), on an emulator with WebView 149:** Back to a long page took 21 ms and to a slow one 19 ms (medians). In 48 of 48 tries the words of a frame somebody had typed in were told and the page came back from the cache. **Open:** one frame of those 48 was gone only after 3,017 ms, the others after 19 to 75. Its page came back from the cache all the same. The cause is not known.

**What it costs in memory:** all WebView processes together, three runs each by turns, had 362, 381 and 393 MB with the cache and one page, and 292, 413 and 381 MB without it. So one page costs nothing that can be told from chance. After six pages it was 397, 431 and 426 MB against 375, 388 and 422. Step 7.10 measures it with real pages.

## 2026-12-29: With JavaScript off nothing of Plain's runs in a page (7.4)

Measured on WebView 159 in a view with `javaScriptEnabled = false`: no world says hello, so the app has no document, no script and no call reaches the page, and the colour under it is not told. On the iPhone Plain's own scripts run on there. Plain for Android has no such setting for a site, so nothing is built for it. A view that needs our scripts (the reader, hidden pages) must keep JavaScript on and stop the page's own scripts by its CSP (docs/plan/02, WE-054).

## 2026-12-29: Page rules are asked beside the main thread, and what keeps the order (7.4)

`PageDecisions` asks the `PageRules` of a tab's pages. They are the content blocker's (`PageBlocker`). An app without its files has none: nothing is asked then, and no load waits for a thread.

**A load of the app waits for its answer before WebView hears of it.** In that moment WebView still works on what came before. So this order must hold, and step 7.5 builds on it:

1. **Only a newer command takes a waiting load back:** another load, Back, Forward, Reload, a pick from the history, Stop, or the end of the tab (`PageDecisions.command`). Each counts up, and an answer counts only for its own number.
2. **What becomes of the navigation before never does.** It may commit, fail or end with nothing while the rules are asked about the next one. The spike kept one number for both, so a page that committed in that moment made the load that the person had asked for vanish, without a word.
3. **The new navigation begins when WebView is told of it,** not when it is asked for: until then everything that loads belongs to the page before (`PageLineage`).
4. **A question about a page that is there** has a number of its own. A new page, Stop or the end of the tab drops it; the end of its cover does not, so a late "no" still counts.

**A page that comes back from the cache for Back makes no request,** so it looks like a hop that nobody showed. It is asked again, since the rules may be others by now, but without a cover: it was allowed once, and a cover would cost the instant that the cache is for.

**While what is said of a stop stands, no start of a load takes it away** (`PageFailures.isQuiet`). WebView may tell of the stopped one only after its first redirects, and so after the stop, and nothing tells it from a load that the page sends out by itself. The sentence goes at once when Plain leads somewhere or a link does that the rules let through: the page before is seen until the next one comes. Else it goes when a page has come, when a load has failed for a reason of its own, and when the person leaves it. One that stands for an entry stays until the next page. Accepted limit: a form that the page under it sends by itself shows no loading line until its page is there. A load that was still on its way when the next one is stopped is ended with it, for its page would take the place of the sentence about the stop. WebView can end only everything at once, so then, and only then, the page that is there loads no further either.

**A stop in the place of the engine's error page** (`HttpsTry`) ends the replacement: its cover goes, and the sentence stands for that entry, so Back leads to the page before.

**WebView's own error page is never shown,** nor a page behind the cover of the rules. A failure that comes while one of them is the entry stands for that entry: Back leads to the page before it, where the iPhone's view still is, and Reload asks for the address that failed.

**A move within the page that the page makes by itself leaves the sentence,** also its own `history.back()`. One that the person asked for takes it away.

**An empty answer is a page.** What the interceptor refuses still commits, as an entry of the history. So the refusal is told at that commit and not before; else Back would start from the wrong entry.

## 2026-12-30: Links that lead out of Plain (7.5; WE-016)

- **A link to mail, messages or the phone opens at a tap, every other one is asked about.** The first kind only fills in what the person then sends or calls (`ACTION_SENDTO`, `ACTION_DIAL`).
- **Accepted limit:** a script that goes to `mailto:` within a second after a tap cannot be told from a tapped link. WebView says for both that a person touched the page. The mail app
  opens with what the page filled in, and sends nothing.
- **A page writes an `intent:` as it likes.** It names no part of an app, carries no rights and does not lead into Plain, and nothing in it may end Plain: Android's own reader throws a
  `NumberFormatException` for a number that is none (seen on Android 17).
- **Until the shell has the question (03, P3-15) the answer is no,** and the web page that an `intent:` names loads instead, as on the iPhone.

## 2026-12-30: An http address goes over https first (7.5; WE-017)

- **As on the iPhone, Plain goes back to `http:` by itself and asks nobody.** The pinned app sets `.automaticFallbackToHTTP`, and WebKit counts a wrong certificate, a refused connection, silence of 3 s, an
  unknown name and no network among the failures it goes back from (`ResourceErrorCocoa.mm`, `errorRecoveryMethod`). This was read in WebKit's main branch on 2026-12-30, not in the version of the pinned iOS. Whoever stands on the way can bring that about too, but only where
  `http:` was asked for: before the try such a page would have come in the clear anyway.
- **An address that was asked for with `https:` never falls back,** and WebKit does the same: it goes back only from an address that it had changed itself (`wasSchemeOptimisticallyUpgraded`). A name typed without
  a scheme is such an address, because the app writes `https:` before it (`AddressBarInput`, the same on both). Only `localhost` and an IPv4 address get `http:`. The bar says "Not Secure" as soon as the page is there, and nothing about the connection before. The second request is a new one: a GET with
  the cookies that the site gives to its `http:` pages, and none that are kept for its secure ones.
- **One entry in the tab's list.** On WebView 149 a refused connection leaves the engine's error page there; Plain lays its paper over it and replaces it. A wrong certificate and a stopped load leave none.
- **A tapped link is sent on by its page, not by the app,** so that the engine still knows who leads there. A load of the app has no origin, and a site's strict cookies would go along.
- **Not tried:** the hosts at home of the iPhone's list; a link to the host of an `http:` page that is there, as in WebKit (`m_shouldSkipHTTPSUpgradeForSameSiteNavigation`); a redirect, because the server has
  answered (WebView may tell of it before it says that the load has begun, and that ends the try all the same: a slow page behind it does not come in the clear); and a form that is sent by POST. WebView does not show a POST before it goes out. It goes as its page says.

## 2026-12-29: The colour under a page (7.9, early)

- **A tab tells the colour that lies under its page** (`PageState.ground`), because the rim of the bars differs over a dark page and a light one. WebKit has `underPageBackgroundColor`; WebView has nothing like it.
- **It is the background of the page, and `theme-color` is not used.** That one names the colour of a browser's bar, and may be dark over a white page. Nobody reads the pixels of the page.
- **The body is laid over the root, and both over the empty canvas,** also when they are half clear: that is what is drawn. The canvas is white, or Chromium's `#121212` when the page's colour scheme is dark.
- **Our script `ground.js` reads it,** in our own world and in the main frame alone. It looks again when an attribute of the root or the body changes, at the end of their transitions and animations, when another body takes the place, at the first paint and at the end of the load, and when the system goes light or dark.
- **At most once in 250 ms** (`pageGroundWait`), and in an idle moment of the page: some pages change their root at every frame. What changed last is always told.
- **The app takes one opaque colour or nothing,** and only from our world of the main document.
- **There is none while a page is on its way.** Whoever draws by the colour keeps the last look until the new page has told its own; otherwise the rim would blink at every load. The same holds for a page in which no script of ours runs, as the engine's own error page.
- **What it gets wrong, and that is accepted:** a page whose dark look is an element of full size over a white body counts as light; a picture under the bar is not seen; it is one colour for the whole page, not that of the place under the bar; and a style sheet that changes without any of the signs above is seen at the next one.
- **What the script costs, and a limit that was missed.** The worst page there is changes its ground at every frame, without end. On a Pixel 9 Pro XL (120 Hz, WebView 159, four rounds of 8 s) the script took 8.4 to 11.2 ms in a round, so 1.05 to 1.4 ms per second. The limit was 1. No look took longer than 0.6 ms, and the median gap between frames was 8.3 ms with and without the script. On the emulator (60 Hz) it was at most 0.4 ms per second.
- **It was accepted,** because the limit stood for "the page does not feel it", and this page does not. To look less often would make the bars follow late, which a person sees, to save something that nobody does. Look at it again if a real page is found that does this, or if a slower phone shows it in its frames.

## 2026-12-29: Haptics (P3-04)

- **`Haptics` is the one way to the motor.** Its gate, figures and cues are the iPhone's rules (`HapticGate`, `HapticFigure`, `HapticCue`), its tables those of plan 03, 2.9.15 (`MotorPlay`). Sheet, menu, toast and round buttons play by themselves.
- **What a phone gets hangs on what its motor says of itself,** never on its maker:

  | The phone | Gets |
  |---|---|
  | All three primitives and strengths (the Pixel) | Everything, each tap with its strength |
  | No primitives, or no strengths, but a click or a tick of its own | Every kind and figure as one of Android's effects. The crackle, the dive and the opening of the first run are silent; burst and landing are one blow each |
  | Neither: Android buzzes for a moment | The eight kinds, the firm tap of the private fold and of frameless, the splash's landing. Soft taps are left out, so none turns into a buzz |
  | Touch vibration off, battery saver, Plain in the background | Nothing: Android leaves it out, because each call says that it answers a touch (`USAGE_TOUCH`; a test on the phone looks at every kind) |
  | No motor | Nothing |

- **Android's effects and not the maker's constants** where there are no primitives. In Android's own table most constants are the same tick, so a gesture could not be told from its way back, and they keep no order with a cancel. **This was read
  (Android 15 and 17) and not felt.** A maker may have tuned the constants better: a OnePlus decides, with the trial build (plan 06, 7.2).
- **Only the first row was tried,** on the Pixel 9 Pro XL, and only as what Android says it played. No hand has judged any of it, and no other motor was there.
- **Every call to Android is made on one thread of its own,** because it waits for the answer. Each vibration goes there with its owner and the moment it was meant for (`MotorThread`), and the thread asks both directly before it plays. So a tap has one
  deadline for both threads, 33 ms after its moment (`hapticLatest`): a late tap is worse than none. A motion that turns back takes back what has not begun. The end of the cues ends only a vibration of theirs. A cue that was dropped holds no tap back.
- **Active means that a window of Plain is resumed,** as the iPhone asks `applicationState`. Under another app's question Plain is still seen and is silent; running cues end when the last window pauses. In a split screen both windows are resumed.
- **The first tap of a process** reaches Android's service 8 ms after the call (middle of 10 starts, 5 to 18), a later one after 3 to 4 ms. So the motor is asked what it is right after the first frame; then the first takes 5 ms (3 to 7). The call holds
  the main thread for 2.0 ms the first time (2.5 when nothing was asked before; at most 4.7) and 1.2 ms later, 0.3 ms more than before each vibration had an owner and a deadline (measured in one visit, one after the other). A debug build, on the Pixel;
  Android needs about 30 ms more until a click is at its strongest (SP-9).
- **A cue is handed over just before its first tap** (`introHapticsLead`), because what a motor is given ends what it plays: given with the press, the burst would have cut the crackle.
  One of Android's effects cannot wait inside the motor, so the thread waits until the tap's own moment. A whole cue goes by its start and is dropped at any lateness, as on the iPhone.
- **A primitive is used only where it ends before the next tap.** A motor whose click is too long for a row plays the whole row as ticks, and fewer of them where even a tick is too long. Written for motors that nobody here has felt.
- **Keys and the mouse are never felt:** Escape on a sheet that may not close, and a mouse that goes over a menu's rows.
- **A page cannot move the phone,** as in WebKit. Two parts:
  - *The lock* is `PlainApplication.checkCallingOrSelfPermission`: it denies `VIBRATE`. WebView asks for that permission before a page's `navigator.vibrate` or its cancel reaches the motor (read in Chromium 140 to 160). Plain's own calls are checked by Android itself.
  - *`page.js`* removes the function, so that `'vibrate' in navigator` is false and a page takes its other way. Pages, `srcdoc`, `data:`, sandboxed frames and other sites have none.
  - *What stays open:* an empty frame, `about:blank` and a frame that a page writes itself still have the function, and a page can borrow it. It answers "true" and nothing moves. Proven on Android 17 with WebView 159; without the lock the same page did
    move the phone. `HapticsOnThePhoneTest.noPageMovesThePhone` fails when a later WebView asks in another way.
  - *Not proven:* Android 15 with an engine from 147 on. The emulator with Android 15 has WebView 124, in which Plain opens no page, so the test is skipped there. It is on the list for the OnePlus (plan 06, 7.2).
- **Android vibrates by itself in these places,** so Plain adds nothing there, or takes the place of it:

  | Place | Who does it | For Plain |
  |---|---|---|
  | A long press that a view answers with `OnLongClickListener` | `View`, `LONG_PRESS` | None of ours; or `onLongClickUseDefaultHapticFeedback` says false and ours plays |
  | A long press on `combinedClickable`, so on a row with a menu (`CardRow`) | Compose | None of ours, or `hapticFeedbackEnabled = false` |
  | A long press in a text field, a text handle that moves | `TextView`, `Editor` | None |
  | A long press in a page on a link, a picture or text, and the text handles there | WebView | None at the opening of the page's menu |
  | The Back gesture at its turning point | The system, on phones that do so | No `threshold` for Back |
  | The keys | The keyboard, by its own setting | None |

## 2026-12-29: Plain's paper lies over a view until its first page is drawn (WE-001)

A WebView without a page shows a surface of its own, black at night and white by day. The shell may show a new tab before it says what to load, and then a film of the phone had 0.15 s of black between Return and the page.

- **The cover belongs to the empty view, not to the load.** `EnginePool` puts it up whenever a view without a page is on the screen, in whichever order a tab is opened, shown and told its address. It goes on the engine's word that the page is drawn.
- **A new page has time for that word until its load is over, and a second more.** One that waits for its style is there and draws nothing, and under the paper is the empty view's own white, in private too. The word is asked for anew whenever Plain is back in sight, for it may have been lost meanwhile. `PageGroundOnThePhoneTest` reads each picture of the window.
- **One rule for each way before the eyes** (`PageSlot.hasDrawn`): a view has drawn a page there before, or it lies under the paper until it has. So also a page that came behind another tab, and one whose tab left before it was drawn.
- **A load that failed is no page to look at** (`PageSlot.hasSight`), also after a page that was there and not drawn. Under Plain's words lies the engine's own white, and the next load takes the words away before its page is drawn: a tab that has shown no page yet keeps the paper there until one is. After a good page too, where the engine's error page took its place (`PageFailure.isOverPage` is false). Where the page before is still in the view it stays to be seen.
- **What is drawn belongs to the document that is in the view** (`PageSlot.loses`). Where an empty one or the engine's error page takes its place, or it fails before it was drawn, all that was drawn, asked for and counted for it is void, and the paper lies there in the same turn. The engine tells of each document in the turn in which it comes (`pageHasGone`), also of the error page of a first try over https, of which nobody hears else: from then on a word owed for the one before changes nothing, and the next one has a whole time of its own. Whoever waits is told once, at the end of the load.
- **A limit:** text that the on-screen keyboard commits is no key event. It still reaches a page that was never drawn, if one of its fields has the keys already.
- **There is no other limit, by day or at night.** A load can go on for ever, but the word comes with the drawing, not with the load's end. WebKit has a word of its own for which the iPhone waits 5 s at most; a limit here would only show the empty view's white.
- **A load that comes to nothing leaves the paper:** a download as the first load, an answer without a page, Stop. Nobody waits then: the state says that nothing loads, and whoever waited for the cover, such as the launch's picture, is told. The paper keeps the fingers, the keys and TalkBack from the page, for nobody can have meant a link that they do not see. Plain's own keys go on, and Tab leads past it. The short cover of a page that comes back lets the keys through: who types there goes on.
- **The trace counts a cover only while something loads** (`tabCover`). An empty tab may lie under it for hours.
- **Not a background colour of the WebView:** it would be drawn under every page.

## 2026-12-29: The lifecycle cases move to the real windows (F4.4)

- **On since today,** on the browser's own window: made anew in its place, two windows and the stored tabs after the end of the process, the search of what a private window hands to Android,
  and a receiver and a worker in a process that had ended. Each was seen to fail against an app with that one thing broken.
- **The private case claims no more than it looks at:** nothing that was typed leaves the window, and it comes back empty. Private tabs that come back are E6's, behind the lock.
- **A door for the tests** (`TestDoor`) does what has no control yet. It is in Plain Dev's debug build alone, open to the shell in an isolated run. `verifyManifest`, `verifyComposition` and
  `verifyTestCode` refuse it elsewhere.
- **Of two windows the second comes back through the door,** not through Recents: both cards bear the same name, and nothing tells a test which is which.
- **The receiver's and the worker's case run on an emulator alone:** Android starts those processes without a test's arguments, so they are ordinary ones with a person's store.
- **No tier ran the tests inside the app,** and tier 2 could not have: it looked for their APK where no build leaves it. Now `check.sh` runs their scripts (`uitests/plans/app-phone.tsv`), because these
  already know the order and the processes; a second runner would have to learn both. A lane runs the scripts that its files touch, and all of them run once before a release.
- **What their first run on `phone:35` found:** the picture of the launch waits for ever where the web view is too old, until 7.5 says so; and Android 15 gives no window a lasting bundle.

## 2026-12-29: The Baseline Profile (F5.4)

- **Recorded on an emulator, by our own script.** Macrobenchmark's rule saves the profile of every process of the app and fails at the renderer of a WebView, which saves none. `scripts/profile.sh` runs the drives, asks Plain to save its
  profile and lets Android write it out. An emulator, because a recording on a person's phone would take the app's place there. No plugin for it: Android's own packs the two files and R8 gives the methods their short names (seen in the finished APK).
- **Every method that a drive ran is marked hot.** Android marked only 20 of 4,566 so. The Pixel compiles those of a start as well; whether Android 15 does is not known.
- **A measurement fails without Plain's own profile.** The libraries bring profiles too, so "a profile is there" is not enough: `Journeys` asks Android for a method of Plain. Seen red on the Pixel with an APK that had only theirs.
- **What it brings on the Pixel** (`docs/perf-log.md`): an everyday start is 10.7 ms faster than with no profile at all (95% interval 1.4 to 20.1), and an empty main database opens in 13 ms and not 17 (the gate cannot tell). When the phone's file cache is empty the start is neither faster nor slower: Plain's own
  code gets to its first frame about 7 ms sooner, and opening the larger compiled file takes about 7 ms more. So a smaller profile was not tried.
- **SP-4's order stays: everything of the engine after the first frame.** With the profile the other order brings the page 46 ms earlier (interval 27 to 65) and the mark asks for 50. It may cost the first frame some milliseconds (5.4, interval -2 to 13). This is close,
  so it is asked again on a slower phone, as SP-4 says.
- **SP-3: rows are read by column, as all of Plain does today.** Batches save 9 to 13% at 20 rows and 24 to 25% at 1,000, and the rule wants 20% at both. So the second way (`fetchAllInBatches`, with its C) is gone: only tests called it.
- **Assumed, not measured:** a slower phone gains more, because there the code that is saved takes longer.
- **What a phone gets, by the way Plain came to it:** the store's installation compiles by the profile (read in Google's documents, not tried). `adb install` compiles nothing on the Pixel (Android 17): `verify`. With the `.dm` file beside the APK it
  compiles as the store does: `speed-profile`. Whether a OnePlus does the same is on its list (plan 06, 7.2).

## 2026-12-29: Messages: the store (M5.2)

- **The schema is the iPhone's after its migration `m28.reaction-evidence`,** made by one migration and compared with the recorded one. Android's own four tables come in a second migration and begin with `android_`.
- **A store opens for its own account and the key of this device alone** (`StoreFolder.open`). One of another account is refused, and nothing of it is written or deleted. The question is asked at the opening and again in the transaction that enrolls. Sign Out is the only way out, and it empties the folder also when the store never opened. 
- **A lost device key costs no message.** The phone enrolls as a new device, and `enroll` makes the kept store of the same account the new device's, in one transaction, with the iPhone's list of what goes, what is sealed anew and what is queued for the log. Drafts and messages that were not sent stay.
- **The session names the key of its device** (`StoredSession.deviceKeyHash`, the SHA-256 of the public half), written before the key itself is stored. `StoreFolder` asks the phone's secrets in its own turn which key is here, and nobody who calls says it: what a caller has seen may be old. An enrollment whose key never came is begun again before anything goes to the server (`StoreFolder.enrollment`).
- **No store is deleted for a key.** If the key on the phone is not the named one, or is lost, or the store of the same account is another key's, the phone enrolls anew, and the new device takes the store over with its drafts and unsent messages. On Android the store is in no backup and no move to another phone (`messagesFolder`, `nothing_leaves.xml`, `verifyManifest`). A key that cannot be read now opens nothing and changes nothing.
- **A message that the old device sent without an answer is not sent again by itself.** It may have arrived. It is "Not Delivered" with Retry, under its old client id, by which a recipient's Plain knows a repeat (`outbox.last_error` = `plain.may_have_arrived`). Edits, reactions and unsends go again: they do nothing twice, and an unsend that is missing would leave a removed text with the others. Whoever unsends such a message must treat it as one that may have arrived (M5.4). What the row knows of the try without an answer (`no_answer` or this word in `last_error`) stays when the queue or Retry puts it back "to be sealed", until the server has answered. So a second lost device does not send it by itself either.
- **What was taken in stays known** when a store is taken over, and all that belonged to the old device goes: its place in the queue, its held rows and its prekeys. A store that is lost knows nothing of it any more, so its successor always has a new key.
- **Each enrollment makes a new key** (`beginEnrollment`), also when one is here. A store that was damaged or is gone knew which envelopes were taken in for the old one.
- **Whoever is signed in is a file, `session.json`.** No file means nobody. A file that cannot be read means that it is not known, and then nothing is erased and nothing begins.
- **An erase that was cut short is owed:** a mark is written first and deleted last, and no store opens in between. The session file goes before the rest, so what is left without a mark is nobody's. Files that nobody owns go at the next start and before a sign-in (`StoreFolder.settle`).
- **An erase takes what lies outside the folder first, then the files, then the secrets** (`SessionSecrets.tracesGo`, `signOut`). Each is tried whatever became of the one before: a file that cannot be deleted must keep no name on the lock screen and no key on the phone. If one failed, the mark stays, nobody signs in, and the next start does all three again. The custody's keys do not need the files to be gone; they need the mark on the disk or `session.json` gone, which is the first step in any case.
- **The token is stored before the session file names it** (`StoreFolder.signIn`, `keep`). A death between the two leaves a token without a session, which the next start finds and ends at the server. The other way round the server would keep a session that nobody can end.
- **`StoreFolder.facts` tells a session file that the disk did not give (later it may) from one that was read and is wrong (it never heals).** Both are never "nobody". With the mark of an erase the mark wins over either.
- **Every write is on the disk when it returns** (`synchronous = FULL`), but for a short list that a loss of power may take back (`Write.LIGHT`), because the next start or the next sweep does it again: a notification row stands as wanted (`RowLedger.confirm`), a countdown's card stands as wanted (`CountdownLines.confirm`), how far the queue is acknowledged (`QueueDrain.hear`), and the sweeps of both tables. The end of the process takes none of them back.
- **A removed text is in no file of the store when its write returns** (`Write.WIPING`). `secure_delete` overwrites it in the database, and the log, which still has the old page, is emptied right after the commit. Two cases are later. A read with an older view that lasts longer than 2 s keeps the log: then the next write empties it. A process that ends between the commit and the emptying leaves it: then the next opening does.
- **Everything names the sign-in it acts for** (`SignIn`, made and ended by `StoreFolder` alone). Opening, enrolling, signing out and each change of `session.json` ask in one turn of the folder's gate whether that sign-in is still the present one, and act in the same turn. Otherwise a slow caller of the account before could change what belongs to the next one. Two sign-ins of one account are two. The secrets of a sign-in hold the same object (`SessionLease`) and go in that turn too, before anybody can sign in.
- **What runs in the folder's turn cannot ask the folder.** It would wait for itself, and Sign Out behind it. The folder calls three fixed operations (`SessionSecrets`) that get all they need, and whoever asks in the turn is refused at once. A caller that is cancelled while it waits for its turn does nothing; what has begun goes to its end.
- **A person can always sign out.** The session ends once the first step is on the disk: the mark, or on a full disk the deletion of `session.json`, which needs no room. If not even that works, nothing has happened, the session goes on, and Sign Out can be tried again. In the same way signing in again ends the sign-in before only when the new one is stored.
- **The owner is asked in the writer's turn,** in which the store changes hands too. A look before that could miss a commit that was about to make the store somebody else's.
- **Sign Out needs no store that opens.** It works with one that is damaged, newer, of another account, of another key or unreadable, and when `session.json` does not say who is signed in.
- **A session's work ends with the session** (`AccountStore`). It is asked inside each transaction, at its start and before its commit. When `retire` returns, no write of that session is under way and none will come.
- **What must not come back outlives what is on the screen.** A line of the row ledger keeps read, swiped and unsent for 8 days after they last changed, and for as long as a job for the row is open. A clock that was set back does not keep it longer.
- **A countdown's line and its reminder are written together,** and so are the mark that it rang and the card that says so. The mark names the end it rang for, so a new end rings again and the same one does not.
- **What was posted and never confirmed counts as shown once its message is over** (`RowLedger`), also in place of an older message that was confirmed. It is cancelled or replaced, by the next start too. To take back a row that never stood costs nothing, and a removed text must not stay on a lock screen.
- **The later change says the end of a countdown** (`CountdownLines`): the higher number, and of one number the later end. A reminder keeps the number it was made for, so it does not matter whether the line or the reminder hears of a change first. On the iPhone a change adds exactly five minutes and nothing shortens a countdown (`MessagesCore/Countdown.swift`), and Android offers nothing else.
- **What the system does not say is an error** (`File.facts`, `File.names`). `File.exists`, `length`, `lastModified` and `list` answer "no", 0 or null then, and a store that could not be asked would look empty or damaged.
- **A fault of Plain's is not owed.** A wrong statement or row is wrong at each try: `OwedWrites` gives it up, notes the place and the code (`WriteFailures`), and throws nothing, since a throw from its timer would end the app.
- **What the disk refuses is kept in memory** (`OwedWrites`) and written after 15, 30, 60, 120, 240 and 480 s, then every 480 s, at a connect and when Plain comes to the front. Of one key the newest counts, and a send that landed takes the draft given before it. A write gets its number in the same step in which its key learns of it. The end of the process loses what is owed.
- **A damaged store is never taken for an empty one.** After three starts in a row that met damage the whole database is put aside, the session stays without a device, and the phone enrolls with a new key before a new store is made. The old store knew which envelopes had been taken in. Without it an old envelope for the old key could be taken in a second time. The same holds for a store whose file is gone. A putting-aside that was cut short is noted (`damaged-move`); no store opens before it has ended, and nothing touches the copy. What goes anyway goes before anything is written, since the disk may be full, and the count of starts goes with the end. Plan 05 spoke of a damaged table. Its tables refer to each other, so the whole store goes. A full or busy disk is no damage. The whole store is looked through only after a start that met damage.
- **The copy of a damaged store holds messages, so it lives as short as it can.** It goes with Sign Out and the account's deletion, when the new store has everything (`StoreFolder.isWhole`), with the first write that removes a text, and at the latest at the first start after 7 days. One that cannot be deleted is owed and tried again at each write and each start; the write that removed a text stands, since a queue that stops would cost messages. A copy stays only with a word that lets it (`damaged-keep`), written when it is made. To owe it means to delete that word, which needs no room on a full disk. Nothing reads it yet. What was only in the damaged store, drafts and messages that were not sent, does not come back by itself.
- **The store and the last sample of the server's clock lie under `noBackupFilesDir`.** The clock lies beside the folder that Sign Out empties.
- **Left to later steps:** who calls all this (M5.3, M6.3, M6.4), the retries of history and the three tries to seal a row (M5.6, with the history they belong to). The enrollment that calls `beginEnrollment` and `enroll` is M6.3.

## 2026-12-30: The queue of Messages (M5.3, first part)

- **Everything that a batch of rows does is in one transaction with their place** (`QueueDrain`, `account.queue_committed`), and only then the server hears of them: it deletes what is acknowledged. A row that cannot be stored now stops all that come after it. The rows before it are stored first.
- **A row that needs the server asks between two transactions** (`Errand`), and begins again after it. How often it may ask has a limit (`MOST_ERRANDS`, second part). A row that is content with no answer stays in the queue and is tried at the next connect.
- **A row of the stream counts only behind a queue that was read to its end.** Otherwise its place would step over the missing one, and that one would be lost.
- **Acknowledgements run beside the rows** and are joined together, so a slow server holds up no message. One that fails is silent, and comes again with the next batch and the next connection.
- **A row of the stream that cannot be read ends the stream,** and the queue is read again from the last stored place. The next row would step over it, and the server would delete it unread. Only rows have an `id`, and it is their place, so an event with an `id` that nobody knows counts as one that cannot be read: a name in another case, or none. So does a row without `data`.
- **The rows of a page are put in the order of their places** before they are stored, though the server promises that order. One that stood behind a later row would be acknowledged with it, unread.
- **An acknowledgement never crosses a queue that begins anew** (`QueuePlaces.hearing`). Nothing of the new queue is read before the one on its way has come back: the same number in the next queue would delete rows that nobody has. When the server answers an acknowledgement with `ack_ahead`, the queue has begun anew, so the places go and the queue is read again; the stream is ended for that, since it waits behind a place that never comes.
- **A queue that ends before this phone's place has begun anew,** as after a restore of the server. The server answers such a question with an empty page, and only its `head` says it, so that is looked at before anything of the page counts. Otherwise the page would pass for the end, and the old place would be acknowledged as soon as the new queue has grown past it.
- **A page with a row at or below the place that was asked for is no answer,** nor is one with a row that the same page counts as deleted by its age (`expired_through`). Such a row would be passed as one that is here already, and acknowledged with the rest. The server reads a page, its head and that number in one snapshot and deletes and counts in one transaction, so it never sends the two together. The drain ends as one that failed, so a server that says the same page for ever is asked again only after a wait. **A hole between two rows is passed:** the server gives the places without one and deletes only from the front. If one came all the same, a queue that never goes on would be worse than the row that is missing.
- **The word that the queue began anew is not forgotten** (`QueueBeginning`), whether a page, the stream or an acknowledgement brought it. It belongs to the store and not to a session, for the next sign-in to the account has the same store and the same place. It is counted when it is heard, also when whoever asked was cancelled meanwhile, and both places become 0 on the disk at once: that write waits neither for what a page or a row is asking the server nor for whoever leaves. Whatever was asked for before the word is of another queue. `QueuePlaces` owns the places, and `QueueDrain` has no store of its own. Each transaction about the queue compares the count first and last and is undone when it changed, and what a row tells is told after that. An acknowledgement compares it right before each sending. There is no lock, so nothing can lock up: whoever hears the word raises a number and waits for nothing. A word after the last look is like one after the commit, for the store has one writer, also for what a person does, and the reset is one more transaction after it.
- **Each session has a receiver of its own** (`QueueReceivers`). What it knows of the queue, and the store it writes to, end with the session. A store that does not open is tried again at the pace of a connection that fails.
- **Rows that were deleted at the server before this phone had them are not spoken of.** `QueueListener.missed` stays for what has to be read again then, the list of blocked people.
- **The shipped engine of the iPhone decides what an envelope does, not its recorded ledger** (`StoreLedger`). People see the engine; the ledger is a model that it left behind. `ShippedLedger` in the tests says those rules a second time, in memory, and is compared with the tables after every step of the recorded scripts and of random walks through two conversations. Where the engine differs from the recorded ledger:
  - Delete Conversation is about the conversation that it names, and counts only from another device of the account: it travels in any chat, and the phone that deletes has done it already.
  - Nothing at or below the cleared place is applied or waits, effects included: an old edit would bring back words that were deleted.
  - A deletion has an id (`chat_delete`), so that a second one at the same place also ends a chat that began again in between.
  - Delete for Me writes the message's name down (`message_deleted`), and no message, placeholder or waiting effect of that name comes again, whichever device sent it. It writes no replay key.
  - A message from a snapshot refuses the edits that the snapshot has already (`snapshot_seq`).
  - An edit that says it is older than its message is refused (MS-209), and the edit that wins brings its own names (`mentions`).
  - A card may be filled while it has no title, no caption and no author, however often that was tried (MS-210). Its address, its page and whether it is a mention stay.
  - A placeholder is a message for whatever comes after it: it is taken back, and an edit of it is refused. What waited before it came goes on waiting, so that an edit is there when the words are. Only a row that the server calls a message leaves one, never in a deleted chat, and the time in its name decides nothing.
  - That somebody scanned a code (`met`) is no message: it shows nothing and brings back no deleted chat. Without a valid code it is a message of a later version.
  - The deletion of a chat on this phone says and writes down the last place that is known here.
  - A resend leaves its replay key and fills nothing, since nobody asks for one (MS-220).
- **What nobody can see any more is not kept.** A message that was taken back while it could not be opened gets no words when it opens. What waits at or below a cleared place goes with the deletion, since it could never count, and what waits for a message goes when that is taken back. A message that was taken back keeps neither names nor the place of its last edit. What waited for a placeholder is applied when the message opens.
- **What the judge does not see.** `ShippedLedger` leaves out of `MessagesEngine+Apply.swift`: evidence for reports, unread and the time in the list, replies, receipts, names and photos of people and groups with their lines, `mark_unread` and `prefs`, attachments and pictures, countdowns, Plain Team, the history log and what it brings, proven accepts, and own edits and reactions that show before their copy comes. Plan 05 names the step of each with its lines. The states "request" and "left" of a chat have a case of their own and are not in the walks.
- **`receive_failure` has an index of its own here** (`android.2.failures`). For each row that does not open the failure is asked for without naming the chat. With 10,000 failures in the table such a row took 0.32 ms instead of 0.07 on a test Mac; with the index it takes 0.07.
- **An effect that waited is wiped when it is used** (`Write.WIPING`): it held words, and one that comes too late is thrown away with them.
- **`replay` needs no index by account and client id.** Each question that the shipped engine asks names the device too, which is the table's key.
- **An edit is no removal.** What was there before stays in `message_edit`.

## 2026-12-30: The server's rows and the commits of members (M5.3, second part)

- **All that a row decides, it decides in its transaction** (`ServerRows`). What it lacks it fetches between two attempts (`RowFacts`), and each attempt begins with all that was fetched. Nothing is asked twice for one row.
- **One row may ask 25 times** (`MOST_ERRANDS`). All that it needs of one kind it asks for at once, however many people it is about, so the largest group needs no more than a small one, and the kinds can be counted: 20 for a chat that is new here, and for a commit after a gap that puts this account back in. The limit ends what would go on without an end; it must never be reached by a row that is in order, for such a row would hold the queue for ever.
- **What is not known is never decided: an answer is whole or it is none.** The server's own `not_found` is an answer (`ServerError.isNone`, for all requests). Another 404 or a 403 may come from anything on the way, and `device_required` is about this phone, so the row waits, as it does without a network. The same holds for an answer that lacks something of what was asked for: lists count only when none is missing between the first and the last that are owed (`RowFacts.lists`), a page of commits only when it is in order, and an answer about another account or chat is none. A list or a commit that is there and that this version of Plain cannot read stops no queue, since asking again would bring the same, and neither do commits that end too early: the commit is held with its chat, and tried again at each end of the queue. `AnswerTable.kt` in the tests names what a row does for each request and each kind of answer, and one test walks through every cell.
- **What only helps does not wait.** The lists of members who signed nothing are asked for with a new chat, and it is made without them. A friend's key that differs from the account's record is judged without the lists, and compared again with the next record.
- **There is no chat with whoever is no member any more.** Somebody was added and taken out again while this phone was away. When the server answers `not_found`, that is for good, and the row ends without a chat. When it shows the group as of the commit that took the account out, the chat is one that was left from its first row on (`StoreChains.close`): the process may end before the row of the removal, and nobody may accept a chat that they are no longer in. Nobody is told of it. The later commits say which it is, since a group that all others have left looks the same (`ServerRows.standing`): all of them up to the version that the server names, and checked, whoever else the answer names. As long as one is missing the row waits; when they are all there and do not hold, there is no chat. When the row itself takes this account out of a chat that is not here, there is none.
- **A new chat waits for what this Plain cannot read or check** (`ServerRows.begin`). A later version may read it, a list may come, and a person may accept the new key of whoever signed it, so the commit that brought the chat is held like others whose signer is unknown, and tried again at each end of the queue. Until then there is no chat, and nobody is told. It ends when all of it can be read, when it is there and does not hold, when the server says that this account is no member, or after 30 days. A new key keeps what waits for longer only while a chat that is here asks the person about it (`StoreChains.dropStale`): a question that nobody sees is never answered.
- **Whoever is put back into a group is asked as at first** (`ServerRows.back`). The server says whether it accepted the one who added them; otherwise, and when it finds nothing, the group is a request. That also brings back a group that a person left on this phone, which is held as deleted. When a later commit took them out again, it stays closed, so it is never open between the two rows. It is asked once for each time that this account comes back, whether a row, a gap or a commit that waited brought it.
- **What the server does not say of a member is not said, and no accept.** A chat without this account's own state is a request, unless this account made it.
- **A new chat ends only when all that it needs was answered,** and it is told whether something was missing (`RowNews.Dropped`): commits that the server does not have, a list or a commit that could not be had or read for 30 days, or a chain that does not hold. A signer who is known here by an older list is asked for as one who is not known at all, for no row brings the newer list when no chat was shared.
- **A gap whose signers are unknown waits for their lists,** the signer of the row included. A chat becomes unverifiable for what somebody signed, never for a network that was away. **What lacks something blames nobody:** a commit that is missing or cannot be read, or a device that is in no list here. Unknown is not removed. The commit is held, the queue goes on, and after 30 days the chat cannot be verified. A device that is known here as removed is refused at once.
- **A stored chain is read whole or not at all** (`StoreChains.Stored`). What is saved after it replaces it, so a commit that was left out would be lost: one of a chat of two whose device no list here names, one that is ahead of its row, or one that is damaged. As long as it cannot be read, new commits are held and nothing of it is touched. One commit is a way out: the one that puts this account back into a group, or out of it. It begins the chat anew from the server's commits, if every commit that is stored here is among them, and if it is newer than all of them: an old one that is sent again would bring back a group that the person has left. An old place in the chat is refused as if the chain could be read.
- **A chat begins in one way only** (`ServerRows.decide`): when its row comes, and each time that a waiting one is tried again. Without a chain that can be read, the commit of a row is first stored with those that wait there, and one of them all is chosen. In a group it is the newest, because it brings all commits before it: so the order in which the rows came changes nothing, and an add never counts without the removal behind it. In a chat of two each first commit stands for itself, and the one with the first place comes first. What still waits is applied after it, and goes when there is no chat for this account. A commit that is wrong takes no other with it: it goes, and the next one is tried by itself, so that many of them stop no queue. That the server knows no such chat is said of all of them at once. `theOrderOfTheRowsChangesNothing` walks all orders. The place 0 in an answer makes it none: it stands here for a commit whose row has not come.
- **What counts as a fault of the queue, and what as a limit.** The server is not trusted, but it can always keep a row back. A wrong end is a limit when only a server that mixes or invents answers can bring it about, and when it gains no more by it than by keeping the row back. It is a fault when something shows as verified that is not, when what a person writes goes to somebody it is not meant for, when an honest server or a member behind one can bring it about, or when it stops the queue for the other chats.
- **What is written in a group after somebody was removed** is refused by every member who has the removal, whatever the order of the rows was (`whatIsWrittenAfterARemovalIsRefused`). Two commits of one version are a fork, and the chat cannot be verified.
- **The waiting line of a changed key comes with the chat** (`StorePins.noteWaiting`): when a request is accepted, when somebody comes in, and with a new chat.
- **A person's own act goes on without a settings record that cannot be read,** as if nobody had chosen before; a list waits. Choices that wait for the server and cannot be read are put aside.
- **When nothing is new nothing is written.** A drain without rows leaves the files as they are and wakes no acknowledgement.
- **Commits that wait go on right after the `device_list` row that may settle them,** each in a transaction of its own and before the next row (`QueueBatch.then`), and at each end of a queue that was read whole (`RowWorks.atHead`). Without an answer they stay as they are, and no row waits for them. One question without an answer ends the questions of that drain. **After a person's answer about a key all that waits in the chat begins anew,** also what stands behind a commit of theirs and what others signed, whether they are a member here yet or not.
- **What a row changed is told once it is on the disk** (`RowNews`). The process may end in between, so it only says what the store holds. Who acts on it comes with its own step.

## 2026-12-30: What people send (M5.3, third part)

- **An envelope is opened before the transaction and judged in it** (`ServerRows.envelope`). The checks read the pins, the members and the replay keys that the transaction sees, so nothing is decided on what a row before it has changed.
- **A row that is refused for good is filed,** and those behind it go on: one that came whole and does not read, one whose values the store refuses, and one that needs what the server says is not
  there, in its own words (`not_found`). All that a row asks for today is decided with that answer, so the last one is for what a later step asks. A message then shows as one that did not open. A commit of the store that fails is about none of its rows. Everything else waits, and the log names the row's place, its kind and the class of the error (`QueueFailures`).
- **A key that cannot be read now leaves the row in the queue,** and all behind it (`KeyNotReadable`). A key that is lost is lost for good, and the message shows as one that did not open.
- **What waits is kept as its sender signed it,** `H || body || sig`, as what waits for its message is. The iPhone writes two lengths before the parts. The header says the lengths already.
- **A version no server can have is refused** (above 2^53 - 1), and nobody is asked for it. When the server says that the commits which an envelope names do not exist (400, 403 or 404, in its
  own words, not those of something in front of it, and not for a ban), the envelope is refused too, also one that has waited. Without an answer it waits. The same when the server's own last version is below the one that is named. When it is not, and
  a commit is left out, that is no answer.
- **What is said in a chat whose commits cannot be read now waits with them,** at most 1,000 envelopes in a chat: behind a commit that waits, in a group that is not here yet, in a chat whose stored
  commits cannot be read, and when a commit that it needs is there but cannot be read. Nothing of it shows. It is looked at once the commits are, in the order of the queue, and after the chat was
  made.
- **A chat that is closed for good or was deleted keeps nothing that waits,** whatever it waits for: a commit, a list, or a person's answer about a key (`ServerRows.giveUp`, `StoreLedger.clear`). In a chat that cannot be verified nothing begins to wait either. A
  deletion takes the envelopes that wait up to its place. What came later stays, and so do commits that wait, since the group is made of them. No replay key is written for what goes that way: nobody has checked who sent it, and a member could close the place of somebody else's message with it.
- **A deletion is about the group by the server's id, whether the group is here or not** (`StoreLedger.noteDelete`, `deletedThrough`). One made on another phone counts up to the place that it names. One made on this phone counts up to the last place that is here, also of what waits, because a person sees the
  chat go with all of it. Nothing up to that place is stored or waits any more, and a group that begins later begins behind it. Whoever was put into the group up to that place finds it deleted, without news; what is said later, or a later invitation, brings it back. When this account is out of the group by then, it comes back as one that was left.
  - The place is kept as one line in `chat_delete`, also when the group never begins. Only the account's own phones can write such a line, one for each deletion. It has no words in it, and it stays for as long as the account's store does. Of groups that are not here the newest 1,000 are kept, and beside them those of groups of which something waits. The name of a line begins with its time. One without a name, from an earlier app, is kept before the others. A group whose line was forgotten and that begins after all shows what the server still has of it.
- **What is said in a group of which nothing is here waits for the group,** whoever says it: the invitation may come later, or not be read yet, and what is not known is not decided. It is checked when the group begins. The server is not asked for such an envelope, and nothing of it
  shows. At most 1,000 wait for the commits of a group. Whoever has the most there loses the newest, a stranger before a friend, and it is counted as one that did not open. The queue goes on. A group that is closed or was deleted up to there keeps nothing, and one that was left keeps only what waits for the list of its sender, since that may be from before.
  - **A group that is not here and goes loses its commits only** (`StoreChains.dropHeld`): for want of room, for its age, or because it does not begin with what is known. What people said there stays under their own limits and their own age, 30 days, so nobody loses words for what somebody else did with the group. Without the group it asks the server nothing, and it opens when the group begins after all.
- **What waits asks the server seldom** (`ServerRows.tryAll`). Each end of the queue tries at most 20 chats, the longest untried first, and each of them once an hour. The times are kept in memory only, so a start tries each chat once, 20 at each end of the queue.
  - **One attempt is one thing of its own** (`Attempts`), and nothing else says that a chat was tried. It takes the last turn off when it begins, with the transaction that lets the chat go on. Each of its steps tells it how it ended, and when all of them have come to an end the chat has had its turn. A step that the store cut off, that nobody answered, that threw or that never ran leaves the chat untried, and it has its turn at the next end of the queue. A chat where nothing waits any more is forgotten in the transaction that took the last of it away, whatever that was about.
  - An answer of the server ends a step, whatever it says: a refusal, one that cannot be read, and one that has less than was asked for. The chat gives its place to the next one, and its age may count.
  - Every way into an attempt is `ServerRows.wake`. Beside the 20 four things let a chat go on at once: a list of somebody whose key it waits for, a person's word about that key, a new commit of the chat, and commits that were fetched for another envelope. Whoever stores a
    person's word runs `ServerRows.afterAccept` right after it.
  - **For whom something waits is said by the row that waits** (`StoreWaiting.note`, `android_held_commit_for`, `android_held_envelope_for`), and the store deletes it with the row. A look that has read all that this row needs says it anew. One that lacks something only adds to it. Whether a row waits for
    somebody's key has one answer (`StoreWaiting.waitsFor`), for who goes on with a list, for what has more time than its age, and for what begins its age anew: whoever sent the envelope, whom its own look found, and all that the commits wait for that wait in its chat, since those go first. A commit that waits has more time also while a person is asked about the key of any present member of its chat, whoever signed it: its age closes the group for good, and that would be worse than a longer wait.
  - **In one look a chat asks each thing once** (`Answers`). There is one question about its commits: all above the last one on the disk, up to the server's newest. A page of them counts only as the server makes it (`CommitPage`): the first has the version behind the one that was asked for, each next one the version behind that, and a later place. The server reads them so from a table with one line for each version of a chat, for whoever is a member and up to the removing commit for whoever was one (`HandleCommits`, `commitsAbove`, `docs/messages-api.md` §5). Any other page did not come. The answer is one value, kept once for the chat (`Commits`): what follows without a gap, and how it ended: complete, short, at a commit that cannot be read (with its place), refused, or not now. A page that fails takes nothing of the pages before it away. All that is
    asked later in the look is answered from that value, also after rows have gone. What is kept is what the server said and no verdict, so a transaction that is undone leaves nothing wrong behind.
  - **An envelope is judged at the membership of its place** (`ServerRows.filled`): by every commit that stands before it, on the disk or in the answer, whatever version it names itself. One that names an earlier membership than that is refused, in whatever order the look comes to it. An edit, a reaction and an unsend are such envelopes too. It waits as long as a commit before its place may be missing; one that
    cannot be read and stands behind it keeps nobody back. The server is asked as soon as this envelope, or any that waits behind commits in the chat, names a version above the one on the disk (`StoreChains.isNamedAbove`), and a row that has just come is judged the same way. So without a network such a row stays in the queue also for what another one names.
  - **A row that goes on waiting has one way out of its step, and that says for whom it waits** (`note`, `looked`). It is taken as judged on less than it needs until one place says that it had all, so nothing that was forgotten to be said can take a name away. The signers of what can be read are noted also when the rest is missing.
  - **An answer about commits that ends too early lets the queue go on.** What came is true, and what needs more waits, a row of the queue as much as one that was held before, until its next try or its age. A queue that stood still for one chat would hold up all others. Only a page that did not come keeps a row in the queue.
  - When what waits is tried, a list that the server refuses counts as not said, so whoever else the row waits for is noted in the same look, also those who could be named before anybody was asked.
  - When a look brings somebody's list, all that they sent and that waits for a device in it is judged in the same look.
- **What waits has limits, counted by account** (`StoreWaiting`, numbers and reasons in `FixedChoicesAndroid`). Nobody has checked it yet, so the account is the one that the server names: whoever sent an envelope, and whoever put this account into a group.
  - **Friends and strangers have rooms of their own,** so nobody of one ever costs somebody of the other anything. The account's own phones are friends. Envelopes: 4 MiB for each account, 24 MiB for friends and 8 MiB for strangers, whatever they wait for. Groups that are not here: 20 for each account, 70 for friends and 30 for strangers.
  - In a full room whoever would hold the most loses the newest, and among equals the one who comes. In what order they came plays no part. All that has to go is worked out before anything is deleted: when the newcomer does not get in, nobody loses anything.
  - Room is made only when something new comes. Somebody who becomes a friend, or is none any more, counts in the other room from then on, and nothing goes for that alone. A group counts once it was tried, so one that can begin is never counted out.
  - A group in which 1,000 wait is a room too, counted by number (`StoreWaiting.placeIn`). A friend takes the place of a stranger there first, of whoever has the most.
  - The bytes of each account are kept beside the envelopes by triggers. Each process counts them anew once, at its start or in the first transaction that uses them, and has done so only when that is on the disk. So a wrong number costs nobody anything.
  - Every envelope and every commit waits for 30 days at most, and that is looked at last: only after an attempt that began and ended in this very drain, since what lets it go on may have come meanwhile. An envelope of a group that is not here, and of which no commit waits, has nothing to try. It waits longer only while a person is asked about a key that it or its chat waits for, also when that is the key of somebody who signed long before the last commit. Their
    answer makes the age of all that waited for it new, in the same transaction. What came while the clock was ahead has come now. What waited in a store from before these limits begins its 30 days with the first look, since nobody had noted for whom it waits. Of the reasons that nobody sees the newest 1,000 of each account stay in such a store, and the others are counted.
  - **What is dropped is counted, never silently gone, and nobody fills the store with that** (`ServerRows.miss`, one function for all of it). In a chat that is here one message says that something did not open, and its line in `android_unopened` has the number of all of them. When that message opens after all or is taken back, the next one that does not open has the number. Whoever deletes the message or the chat has seen it, and the number goes with it. A deletion that ends between two of them leaves a number that may say too many, never too few: only their last place is known.
    Whatever has no message to say so is counted in one line for all: in chats that are not here or were deleted. Nothing shows that line yet. What waited in a deleted chat whose commits show that this account is out is counted there too.
    What did not open in one chat says nothing of the same row in another: each chat has its own message for it, since the server may put one envelope into two chats and a loss must show where it is. Envelopes that show nowhere leave 1,000 reasons for each account, also when their messages were deleted, and after that only the number.
  - **An envelope whose stored bytes are damaged never opens** (`StoreChains.envelope`, the one reader of what waits). It goes at the next look in a transaction of its own and is counted. An error of the store is no damage, and is tried again.
  - What waits is known by its chat, its sender, their device and its name: nobody has checked it, so it hides nothing in another chat. What was opened is known by its name alone, in all chats.
  - One that waits, has a reason, is here or was deleted is not counted again. A known limit: beyond the reasons that are kept a repeat may count twice.
  - **A group that a limit or its age dropped comes back whole with its next commit,** since that asks the server for all commits before it. What was said there and waits still opens then. Nothing else brings it back: no message, no list, no start and no time. A message that comes meanwhile waits for the group as any other does.
  - The words are wiped as all that waited is (below), and a test looks for them in all files of the store, the log too.
  - The sender is the one that the server names, and a wrong name can only cost somebody a share. That is no more than a row that was kept back.
- **What waited ends as its row would have** (`ServerRows.end`, one function for both): it is a message, it is filed with its reason, or it waits on because of a failure of the moment. When the store refuses the values of one, it is filed as a refused row is (`RowWork.refused`), and when the store refuses that too, it goes (`RowWork.dropped`).
  A commit that waited and is refused goes in the same way, and the next one is tried.
- **A place or a count is read strictly** (`QueuePlaces.single`, `Row.place`): a whole number from 0 to 2^53 - 1, in exactly one row. Otherwise nothing is asked and nothing is stored.
- **Each envelope that waited is checked in a transaction of its own,** at its own place. A thousand of them never hold up a row. Those whose chat still has a commit that waits are not even read.
- **What waits asks again as its row did** (`ServerRows.open`). One that stood behind a commit may come from somebody whose list is not here: it is asked for once in a look for all that they sent. When the server has no list with that device, its row or the next look at everything is
  waited for. Before anything is asked the store says that this one asks again (`BEHIND_COMMITS`), so no answer is no end. When all commits that it could need are here and do not lead to it, it is refused as it would have been without the wait.
- **What goes on by itself is done only when all of it has run** (`QueueDrain.unfinished`). A list, a person's answer or a start lets many small transactions follow. Whoever drains may leave in the middle, and the disk may refuse one of them. So a mark is made when the first
  transaction is on the disk, for a person's answer before anything else, and it goes when the last one has run. While there is a mark, the next end of the queue looks at all that waits; else only at what waits for an answer of the server. A process begins with a mark. A
  question without an answer leaves none, since what asked it says so in the store.
- **A missing commit does what its row would have done** (`ServerRows.filled`): it brings the account back into a group or takes it out, asks the server what the group is then, tells who is in it, and asks about a changed key.
  Commits that come together are gone through one by one, in the store (`StoreChains.save`) and in the news (`tellMembers`), never by comparing the first members with the last. So a removal between two of them forgets the name and the picture of the group, and a name that was given before that removal does not come back. The server's
  word that this account is out does the same through the same function (`StoreChains.leave`).
- **A removal holds in every later queue** (`Place.Row`, `android_queue`). A new sign-in, a restore or the server's own word begin the queue anew at 1, so a number says nothing about a row of another queue. The store counts how
  often its queue has begun anew (`QueuePlaces.beginAnew`, the one way to do it), and the count goes with the number: with each removal in a contact's record, and with each commit and envelope that waits (`android_held_commit`, `android_held_envelope`). The earlier queue comes first, then the lower number. So
  what waited since before the removal still counts, and what came after it does not, for envelopes as for whoever signs commits.
  - A store from before has no counts. Everything in it is of queue 0, and the store itself goes on with 1, so every row from then on comes after every removal that is known. Its places in the queue stay. A store that holds rows and removals of two queues without counts cannot exist, for no app has used one yet, and what waits there is not judged against them.
  - A removal that is known only by the time at which this phone asked has no place in any queue. It is compared with the clock alone, in whatever queue: 30 days after that time the device counts as removed for every row. Until then its rows count, unless the row of the removal comes and gives it a place.
  - Up to where a retired prekey is needed (`own_prekey.watermark`) is a place of the old queue too. It is forgotten with it, and the server says it again; `retired_at` stays. Whoever deletes a private prekey (M6.3) reads the watermark and the committed place in one transaction, the one that marks the prekey as deleted, so that no new beginning comes between them.
  - The places go back to 0 in one function, `QueuePlaces.beginAnew`, which counts too, and a test looks through the sources for any other way. A place that cannot be read is an error and never 0.
  - Places in a chat (`seq`) only grow, also after a restore, so they are compared as they are. The places that are committed and acknowledged, and those of a page, are only compared within one queue. `queue_hold` is not used; whoever uses it has to keep the count with it.
- **Words that waited and go are wiped from the files** (`HeldWords.drop`, `Write.WIPING`). There is one way to delete them, and it says that the write has to wipe: a sign-in with another device, a deleted chat or message, a group that never began, one that failed or became too old. An envelope that is a message now needs no
  wipe: its words are here, and whatever deletes the message wipes the files. The same goes for what a group was called and the key of its picture when this account is out of it, and for the proof of a reaction that is taken back or changed. SQLite overwrites what is deleted (`secure_delete`), and the log, which still
  has the old pages, is written back and emptied. The tests look for the words in all files of the store. **What it costs:** 1,000 envelopes that all come to nothing took 1.8 s on a Linux machine, and 1,000 that became messages 2.2 s, one transaction each. A reader with an older view holds the
  wipe up for as long as it reads, 2 s at most for each; with one that read for 5 s the 1,000 took 6.4 s. On a phone it is not measured yet.
- **Evidence for a report is kept as the iPhone keeps it:** 30 days, of other people's messages, edits, card details, whole reactions, and lines of a group's name and photo. A message that did not open and is filled later has none, on both. At a start what is older goes, from the messages too and whether there is a network or not (`RowWorks.atStart`).
- **A message that did not open counts as unread** like any other, also when the number is worked out again.
- **The time of a chat and what is unread are worked out from its messages** (`StoreChat`), and again whenever one goes.
- **Only the word about a photo is stored here,** with the row that says where the picture lies. M8.3 fetches it.

## 2026-12-29: Saved packages (E8)

- **`PackagesModel` is in `:core:storage`, beside `SettingsStore`.** It holds what every screen of packages asks: the list, the saved keys, a read that failed, a name that was refused. It draws nothing, so plain JVM tests hold it, and the shell and the sheets share one for each profile.
- **It takes no interface over the store, as the iPhone's does.** Its tests refuse a write with a trigger in the real database and a read by giving no database.
- **A package without a name gets one from the caller** (`unnamed`): its carrier's, in the person's language. The iPhone's store looks that up itself; here the module with the database has no strings.
- **What a screen began is finished when the screen is gone** (`NonCancellable`). On the iPhone a task lives on by itself; a coroutine ends with its scope, and the name typed last would be lost.
- **A code's own rules came with C1.** The weak ones are still recognized only when a reader agrees, and Android has none until SP-50: chats and pages leave them out, and typing them works.

## 2026-12-29: Import (C3.2, E10)

- **Every picked file is copied, and the copy is read 64 KB at a time.** Not mapped into memory: a mapped file that shrinks ends the process. The copy is ours alone, in a folder that is deleted when the read ends. What an ended process left goes after the first frame of the next launch, off the main thread.
- **The JSON reader is our own** (`JsonFile`). kotlinx.serialization reads whole values into memory; an entry may have 256 MB, and an app's heap has as much. Ours keeps places in the file. It answers as the iPhone's `JSONSerialization` does (contract vectors) but for one thing: Foundation reads a number of more than 18 digits as a `Decimal` and refuses the file when its power of ten is beyond 127 or below -128. No browser writes one, and Plain for Android reads it. And a test compares it with kotlinx.serialization over 10,000 made texts in every run. The app's import module has no kotlinx.serialization, only its tests do.
- **What an import keeps in memory has a limit of its own, about 128 MB** (`importMaxKeptBytes`). It passes a million visits to 100,000 pages within the last year. Ten years of history cost no more than the last one, for Plain keeps a year. Whatever grows with a file is counted there, and what is dropped again counts no longer. Files made to hold the most for what is counted took 115 MB, and a test ends at 160 (`HeldTests`). The iPhone and Plain both read at most the first million entries of a file.
- **A zip inside a zip inside a zip is not opened.** A zip can hold itself.
- **An import has a limit of work, 8 GB read, looked at or written** (`importMaxWorkBytes`), in place of a rule for each trick: files of a zip that all lie in one place, tags that reach through one another, lists in lists. A real file takes less than ten times its size, and the largest one has 512 MB.
- **A stranger's database runs nothing, and not for long.** `readStrangersFile` opens it read-only and unchangeable, defensive, without triggers, views and trusted functions of its schema, with one megabyte as the longest value. SQLite asks every hundred steps whether to go on: 5,000 steps for the schema, which is read inside the opening where no cancel is heard, and then a minute of the thread's own work. Each of the three tables has to be a plain table with `id` as its INTEGER PRIMARY KEY, no column that is worked out and none that is called rowid. Anything else is a file that Plain cannot read. No row is sorted by SQLite, and the rows are counted.
- **A title is folded while it is read,** however long it is, so that a word behind 65,536 spaces is found as on the iPhone. Not found is a word behind more than 64 KB of white space that is written as entities (`&#32;`).
- **Changes that Firefox still had in its log are not in `places.sqlite`,** and nobody can tell from the file whether there were any. The result says how much was added and never that it was everything. The screen (P3-56) says to quit Firefox first.
- **A title in Firefox's own files is plain text.** "<b>" in it stays, while a bookmark file and a history export are read as the iPhone reads them, without tags.
- **Each reader is tried with made files in every run** (`ReaderFuzzTests`): pieces of its format in any number, then damaged, with limits at a 64th of the real ones, and every 200th a hundred times as large with the real ones. The long run of a release (`testing.md`) reads 100 MB of each single piece that a format may repeat, too. Nothing but an `ImportException`, an end within seconds, nothing left on the disk.
- **Files with passwords are not opened,** by their names: any `.csv`, and Firefox's `logins.json`, `key4.db` and their older forms.
- **The Firefox fixtures come from real Firefox programs,** the current one (162.0.2) and the one with long support (153.9.0), filled with made-up data by `tools/firefox-fixtures/`. The version is in `made.json` beside them.

## 2026-12-30: The address field (P3-08)

- **A completion is drawn after the text and is never part of it,** as on the iPhone. So a clip, an autofill service, a saved state and the keyboard cannot get it, and a keyboard that composes is never out of step with the field.
- **The script of the composing text decides whether a completion shows,** not that something composes. The iPhone shows none while an input method composes, but there only those do that need it. Android's compose plain words too, to correct them later:

  | The keyboard's language | What composes | A completion |
  |---|---|---|
  | Any | Nothing, or digits and signs alone | Yes |
  | In Latin, Cyrillic or Greek letters | Letters of that alphabet | Yes |
  | In Latin, Cyrillic or Greek letters | Letters of another alphabet | No |
  | Not told by the keyboard | Latin, Cyrillic or Greek letters, one alphabet | Yes |
  | Japanese, Chinese, Korean, an Indian language, any other | Latin letters: they are on their way to others | No |
  | Any | Kana, Hangul, Indian and all other scripts, or two scripts at once | No |

- **While the keyboard is up, Plain changes the text by ordinary edits** (`AddressText.fill`): a completion that is taken, Clear, a suggestion that fills the field. `setText` gives the keyboard a new session, and Android drops a key that still comes over the old one. A Return right after it was lost that way.
- **Every field has one caret** (`Caret`): 2 dp wide, 1.29 of the text high, round ends, the accent of its ground (`accent` in the bar, `accentOnPaper` in a sheet), half a second there and half a second away, and still while somebody types. Compose's own can be neither round nor higher than its line, so
  `PlainTextField` draws it, and every field in Compose is one of these.
- **The hint stands where the caret is,** in both directions. Android puts a hint in Latin letters at the left of a mirrored layout, away from the caret. It ends with dots where it does not fit, and TalkBack gets all of it.
- **"Dictation is off…" is not used.** Android has no such switch for the whole phone.
- **An address copied in a private window is marked as sensitive** (`Clips`). Since Android 13 the system shows what was copied, which the iPhone does not; the mark hides the text there and in a keyboard's list. It is a wish and no protection: the clip can be
  pasted as ever, and a keyboard may keep it. A copy from an ordinary window has no mark.

- **The search's card and field have the colours of the iPhone's picture** (`SearchGround`), opaque and without the paper's texture. A page cannot be blurred under them, and nearly nothing of it shows through the iPhone's.

  | | The iPhone's token | In its pictures | Ours |
  |---|---|---|---|
  | Field, day | `#FCF4E2` | `#FFF6E6` | `#FFF6E6` |
  | Card, day | `#FFFBF4` at 80 % | `#FCF9F2` over our paper, `#FCF9F4` over a light page | `#FCF9F3` |
  | Field, night | `#092031` | `#0B2235` over a light page and over our paper | `#0B2235` |
  | Card, night | `#11293D` at 78 % | `#1C2F3E` over a light page, `#152939` over our paper | the same two |
  | Field, private | `#212121` | `#212121` | `#212121` |
  | Card, private | `#121212` at 96 % | `#131313` over our paper | `#121212` |
  | Card in higher contrast | `#FFFBF4`, `#11293D` at night, `#121212` in private | the same by day and at night | the same |

  By night the card goes by what lies under it: the lighter one over a page whose ground is light (`PageGround`), the darker one over our paper, a dark page and a page that has not told its ground. While the next page of a tab is on its way the ground before
  it counts: the old page is still there to see. The choice is made as the search opens and stays while it is there; only a change of the look reaches an open card. What the card has over a dark page is worked out from the other two, and no picture shows it;
  the same goes for private over a page, where it is about one step.

  The upper corners of a sheet on the window's edges have the same curve as the search's card, with a corner of 37: within half a point of the iPhone's from top to side. The share card and a card in a wide window are parts of a circle.
- **The quiet signs at the field's end have a colour of their own** (`SearchGround.sign`): Clear, and the microphone and Browse for Me once they are there. The iPhone mixes the system's quiet colour with the field's glass: 102 under the field by day, 77 over it at night and in private. In
  higher contrast they have the system's colour as it is. By day a sign is 2.9 to 1 against the field, at night and in private 3.1.

- **Glass fades by its own `ink`, never by the view's `alpha`** (`GlassView`). Android makes the layer for `alpha` as large as the view and cuts the shadow off, which then jumps in at the end. Without a layer the rim and the ground fade each for itself: over a black page the rim
  is up to 45 of 255 off by day.

## 2026-12-30: Visits and titles (WE-011)

- **The iPhone's rule, told by the entries of `PageHistory`.** Each entry is a visit once, when its load has ended, also when it was stopped or broke off half way; Back to another page is one again. A page that only moves to a place in itself, rewrites its
  entry or is loaded again is none (`PageVisits`).
- **A page that failed has an entry in WebView and none in WebKit.** So the engine's error page is never told, Back from it to the page before is no visit, and the entry is owed until its page comes. The same holds for an expired answer to a form.
  Plain's own try over https is not even read from the list. A page that the rules stopped at its commit lies under a cover and is not told.
- **The page of a tab from before is no visit.** The iPhone brings it back out of WebKit's own state; Plain loads its address, so the pool says which loads are such. A tab counts as new if it was opened in this process and never had a visit.
- **A page without a title has its address for one in WebView** (`PageTitle` takes it away): it is stored without a title, as on the iPhone. An insecure page whose title is just its own address counts as one without.
- **A full list of 50 looks the same after a new entry.** The pages before the current one tell the two apart. Where all 50 have one address nothing does, and it counts as new.
- **Nothing of a private tab is written.** The rule stands in `Visits`, the one way from the pages to history, for visits and for titles.

## 2026-12-30: Share saves (E9)

- **`ShareSaves` is one for the process, and knows for each open share where its page was stored.** Try Again after a failed `makeDurable()` therefore syncs and stores nothing: a page
  removed meanwhile stays away. The share's screen keeps `stored(share)` in its saved state, gives it back with `restore` when it is made anew, and calls `forget` when the person closes it.
- **What the process still knows and what the screen brings are put together.** A screen made anew while its page is being written may bring a note from before.
- **Each place counts for itself.** After Read Later failed to become durable, a tap on Add to Favorites stores the page there too: that is another wish.
- **A second share of the same page is a wish of its own,** also when its time is the same: the note hangs on the share, not on the address.
- **A save that began is finished when its screen goes** (`NonCancellable`), one after another, so that two taps store once.
- **`SharedPage` is made in `:core:browser-core`,** where addresses are read, and is null for what cannot be kept. The sheet (P3-39) hides both buttons then, as the iPhone's, and says
  nothing.

## 2026-12-30: Signing in, signing out and deleting the account (E15)

- **`AccountLifecycle` (`:core:messages-core`) says what happens, `AccountLife` (`:engine:messages`) does it.** The planner and its runner are the iPhone's, and every recorded plan and run passes. `StoreAccountFolder` joins
  `StoreFolder` (M5.2) to it. What an account left outside its folder (`AccountTraces`) and the server (`EndedSessions`) are interfaces with stand-ins in the tests, until M6.4. `AccountLifeTests` runs twice, on a folder without a database and on the real one; the walk runs on the first.
- **What was not sent is read in the folder's own turn and changes nothing** (`StoreFolder.unsent`), whether the store is in use or closed: it is not brought up to date, no lease ends, no damage counts, and no store or key is made. A closed one is only read (`readAtRest`): no byte of it changes, no file comes or goes beside it, the log of a process that died counts,
  and a full disk does not stop it. Of a damaged store what comes before the damage counts.
- **Only what waiting can heal keeps a person signed in** (`UnsentRows.mayHeal`): a disk, a lock or memory that fails now, a session or a key that cannot be read now. Damage, and a table or a column of a newer Plain that is not there, never heals: that table gives nothing, every other one what it has, and the person can leave. An account
  row whose id is none is damage too. `history_out` holds plain records, so each is sealed with the account's key before it is in the note: the one that the store trusts for its own account, else the one here that the record's id comes from, never one that waits for the server. When
  that key is lost the records are of no use to anybody and stay behind; the ids to forget need no key.
- **A new session is a new device,** as on the iPhone: whoever signs in again keeps the store, the name and the picture, and enrolls anew. `StoreFolder.signIn` itself takes away what an enrollment before has come to, finished or not.
- **Whoever signs somebody out ends the stream of the session first** (M6.4): what it wrote between the reading and the erase would be in no note. Records that still have to be made (`history_seed`), changes of the settings, name and picture come into the note with M5.6.
- **One order of all locks of Messages:** the gate of `AccountLife`, for a whole plan; the gate of the folder of Messages; `KeyCustody.turn`; what `SealedSecrets` holds. Nobody asks for one that stands earlier while holding a later one, so nothing is asked of the folder in its own turn.
  `KeyCustody.copies` (Block Store) stands apart: it is never taken inside the first two, and may take `turn`. So does `AccountLife.asking`, one for each account: it comes before the gate, and is held while the server answers a deletion, so a payment never waits for it. **None of the first four is held while something waits for a server, Block Store or a person.** Waiting for a lock can be cancelled; what has begun under it goes to its end.
- **A question to the server lets the gate go,** so anybody may have signed in or out meanwhile. Each step that destroys something looks again right before, at the session, its token and a number that goes up with each change (`epoch`).
- **What was not sent when a person signs out is one sealed file.** `signout-<id of the token>.note` holds the ids of history records to forget, records that are already sealed under the account's key, changes of the settings, and the name and picture. The whole note is sealed
  (ChaCha20-Poly1305, its place bound), with a key of its own among the secrets of the phone. Whoever reads the file, or a backup of it, learns the id of a token. No backup and no move to another phone takes the folder along: it lies beside the keys (`owedFolder`). The key is there before the note, and the note before the token is owed; at the end the key goes first.
- **A second note, `later-<random id>.note`, waits for the account's next session on this phone,** when the first one's session takes nothing more: it has no device, the account is banned, or the server has ended it. It holds the forgets and the sealed records alone, for a name or a setting may be
  older than what the account has by then. One for each account, merged by id. It has no limit of time: a message that a person deleted must not come back because they were away. The session that is on takes it with every payment (`payOwed`), so it is started after a sign-in too. It ends when that has sent it, when the account is deleted, or with its key.
- **At the server's 401 the forgets and the records are kept too** (moved to the second note). Only "this account is deleted" ends both notes.
- **A signs in again while a note is still owed:** it goes with the session it came from, as before, and that one is then ended (`AccountLifeTests.aNoteThatIsOwedWhileItsPersonIsBackGoesWithItsOwnSession`). **B is signed in:** the same, with A's token alone, and nothing of it shows.
- **A deletion is written down before it is sent, and takes nothing away until the server's yes.** An answer that never came is neither yes nor no: the same request goes again with the same id, nobody can call it back, and the person can go on or sign out meanwhile.
- **`deletions.json` that is damaged is never an empty one.** Three starts have to find it so; then it is put aside and every whole entry of it counts. A damaged `signouts.json` is made anew at once, for the tokens themselves say what is owed.
- **A session file that was read and is wrong can be signed out of** (`Who.Damaged`): the token and what was not sent are kept as always. The file is not touched before that is on the disk and was read back, and goes with the erase. What was not sent goes with that token only when the vault names the same account for it as the store names for itself. Else nobody knows whose the token is: it is ended without the note, and the note waits for its own account (the second note). Without a readable token the server cannot be told: no sign-out is owed then, and what was not sent waits in the second note too. A locked phone, a full disk or a read that failed is not that, and nothing goes then.
- **A step of the iPhone that does nothing here:** the look at the marks of a joined key. Here the key's own name says it, and the erase of the folder takes it.
- **No token is forgotten while its session may be on.** What the vault still has to ask about for somebody else becomes a sign-out that is owed before it goes: the token of a sign-in that was cut short, or of the first of two sign-ins of one person.
- **The session file may name a token that never came to its place** (`SecretItem.Session`), when the disk failed between the two. Only the vault has it then. An erase keeps that one as owed first, and once it is owed it stands for the token of the session: a sign-out is decided then, as with any other.
- **A sign-out that is decided wins over everything the server says later.** A late 401 changes nothing here, for the erase that is still owed has to find what it needs.
- **The token of a deletion that was sent stays until the deletion has its answer,** whoever signs in and whatever the server says of the session. When it is gone for good all the same nobody can ask, and that is no answer (`DeletionAnswer.Unknown`): the wish stays, and when the person signs in again, the account is there. Wanting it once more is the same request, with the new session.
- **A token's copy in the vault that is lost for good is written anew while the original opens.** One that cannot be read now is waited for: it counts as lost at the second start that finds it so (`KeyLosses`).
- **A note of a later version of Plain is never destroyed by this one,** nor its key: it is known by its first byte (2 to 31). The session it is to go with waits, and what else was not sent goes to the second note.
- **The account key that was made here stays when a session that has signed out already hears that its account was deleted.** It lies sealed among the phone's secrets (`KeyCustody`), and in Block Store if it had gone there. It opens nothing: the server has deleted everything of the
  account, and the id is never given again. No later step of the plan takes it away.
- **A Sign Out that has to wait is remembered,** as on the iPhone (`leaving.json`, `Who.Leaving`). It holds the id of the session's token, never the token, so it ends no other session. One that cannot be read is neither yes nor no: nothing shows, and nobody is signed out by it. A damaged one signs nobody out either, and
  the next Sign Out writes over it. If the disk refuses it, it holds in this process alone: when that ends, the person is still signed in.
- **One order more:** `LiveMessages`' own turn stands before the gate of `AccountLife`. `LiveMessages.change` ends all that runs for the session, and then the work asks for the gate.
- **The first 401 stops the key of a scan** (`AccountLife.stopJoinedKey`), as on the iPhone: at a refusal without a reason too, and before the status is asked, in one write of the session file. The key goes from the phone and from Block Store. **If the server then says that the session lives, which it can after a revoked stream, the key does not come back;** a new
  scan brings it. A person notices that: this phone reads and writes no history until then. A refusal of an older token stops nothing. Nothing else goes before the server's word.
  - **A refusal goes in one order.** At once, and waiting for nobody, the token is marked: from then on the key seals nothing in its session, and no sign-in takes it over. Then the stop is written, which nobody can cancel, then the end of the session, and only then does the next sign-in or
    Sign Out run (`LiveMessages.change`). A refused Delete Account goes the same way (`LiveMessages.hears`).
  - **A word from outside names its session, its account and its token, and there is one door for it** (`LiveMessages.heard`), whichever client asked and whether a session is open or not. A stop always counts. A doubt is kept by token and is asked when that session opens again. That the
    account is deleted counts for the account, under whatever token it was said, and no session of the account opens before that is written.
  - **A stop that meets a sign-in is not lost between two sessions.** The new file is prepared and on the disk first. Then, under one lock with the stop, the mark is asked for once more and the file takes its place by a rename. One that comes between the rename and the end of the sign-in goes over to the
    new session in the same turn. So a sign-in without a stop costs one more look in memory, and only one that meets a stop in that moment writes twice. A stop waits for the rename at most, never for a flush, and `LiveMessages` says it on a thread of its own, never on the main thread. A file that was
    prepared by a process that then died counts for nothing, and the next start removes it.
  - **A stop that the disk refuses holds in this process alone,** and each payment tries again. When the process ends first, the next one uses the key until the next refusal. Nothing else depends on the mark: whoever is signed in, or is deleted, goes by the token and the account.
  - **A scan writes its list first and its key after that** (`StoreFolder.scanned`, `settleStop`). It says itself that it is a scan and ends the stop, also when it brings the list that was there. So a key without a list is one that was stopped, and goes, in the same turn of the folder in which the list was looked for: a new scan never loses its key to a payment. A death between the two leaves a
    list without a key. That serves nobody, and the person scans again.
  - Records that wait to be sealed cannot be sealed any more, so a Sign Out after it keeps the ids to forget and leaves those records out, as on the iPhone.
  - Of a damaged session nobody can say which key its scan brought. Each key of a scan serves its note then, but for one that was to go.
- **A 401 without a reason ends the session once the status has answered,** also when it says that the account is well, as on the iPhone (`streamConnectBare401AsksStatusOnceAndFallsBack`): the person signs in again, and what is here stays. Without an answer it goes on and asks again. A stream that was revoked is a question only: when the
  account is well, the session goes on, without the key of its scan.
- **A yes to Delete Account is about the account, not the session that asked.** The number of an account is never given twice, so when the same person has signed in again meanwhile, that session is over on the server too, and everything goes from here at once.
- **A sign-in belongs to the moment it was asked for** (`Standing`). `AccountLife` gives it out under its gate and asks for it in the turn that carries out. It ends with a later beginning, at the tap on Sign Out, and in the step that makes a Sign Out or
  the person's own deletion durable: the write of the token that is owed, whatever is refused after it, or the debt of the deletion. So does a Sign Out that has to wait. What is begun after that step stands, though the erase is still to come. Without a token there is nothing to owe, and the erase itself is that step. What the server says by itself, also that the account was deleted, ends none: whoever signs in after such a word begins anew. The question whether to change the account is in memory alone and an object of its own with its token: yes and no name it.
- **The first answer uses up a beginning,** a sign-in as well as a question. Every other token that comes for it is ended at the server, and the same token once more changes nothing: which ones were taken is known from memory, so no file has to be readable for that. An answer of which nothing came, for the
  disk refused, may be given again.
- **What the server has done for something that is over is not lost.**
  - A session that it gave to a sign-in that no longer stands is owed to it as a sign-out, written down in the turn that ends the sign-in. If the disk refuses, the person's act goes on, and the token is ended from memory with each payment. A death before that leaves the session on at the server until
    it ends there by itself: nobody can use it, for its token is gone.
  - A deletion that it has confirmed counts for its account, whoever is signed in by then, and also when the word comes by another way than the answer. The yes closes the session at once. It is said to be done only when it is on the disk, and until then it is tried again without a new question.
    The deletion of an account is asked for once at a time: whoever comes second has the same answer, and a payment leaves it to the next one.
  - What it says of an end only gets stronger: the account is deleted, a proof, any other reason, none. The strongest is kept until all of it is on the disk (`LiveMessages.ends`), also when the session was marked as over before. An answer that has come is heard though whoever asked is gone. What shows while no session is open is worked out from the disk and from that, in one place (`stand`).
    Whether a deletion is news is decided once, before anything of it is written (`AccountLife.isNews`), and the word waits while that cannot be read. It is news for whoever is signed in until then, also when the word comes before Plain could read who that is, and none for somebody who has left, also while their Sign Out waits. A wish that was written down and never sent has deleted nothing, so that word comes from elsewhere.
    Whether it is the person's own is read there too: a wish of this account that was sent. So whichever question brings the word, whoever deleted the account here reads of no news from elsewhere.
  - A start that could not read all that it plans by, on a locked phone or for a moment, runs again when Plain comes to the front.
  - Whoever takes a secret over closes it on every way out, and gives back what it had reserved, also when it is cancelled. Whoever only needs it works on a copy.
  - A Sign Out that no longer stands has asked the server for nothing.
  - An answer about a note counts only for what is still in that note. After a deletion there is none.
- **A deletion is done by the server's yes, or by a 401 `session_invalid` that says `account_deleted`.** The first time any other refusal is a no. Asked again after an answer that never came, a 426 or a 429 says nothing of the first time, and the wish stays.
- **"It cannot be read now" is an answer of its own.** `FolderFacts.here()` throws then, so nobody takes it for "nobody" or "somebody else": no sign-in passes a remembered Sign Out, no payment goes out, and the server's word is kept and said again. A session that is on stays on meanwhile, and what the server says ends it as ever (`LiveMessages.refresh`). With none on, `LOADING` shows, and each question looks again, as does coming to the front. Each decision goes by one reading of all it needs (`AccountLife.Reading`), where a fact is there or known not to be readable. What is known to be owed ends the session whatever else is hidden, a reason that the server gave stays until something newer is known, and a start that missed anything is not done. To ask whether somebody may be signed out changes nobody (`SessionVault.changes`). Nothing is written down or sent in the name of a session that somebody may be leaving: it waits (`AccountLife.current`). Only who opens the session gets its token.
- **The order is proved by a walk** (`AccountLifeWalkTests`): three people on one phone, with deaths, a full disk, a silent server and somebody else's work in between. What each has left is written down by the walk itself and compared with every file. With a rule broken it finds the fault
  by itself (`scripts/account-life-mutants.py walk:`).

## 2026-12-30: The widget's file (E11)

- **One path and one form for the app and the widget.** `SharedFavoritesFile` in `:core:shared` writes and reads `filesDir/widget/favorites.json` and the icons beside it, in the iPhone's
  form. `widgetFavorites(context)` gives it to both. No backup takes it. An isolated run has a list of its own.
- **A list that cannot be read is not an empty one.** `widget(last)` gives back what was shown before, and says when to read again. Without a file yet the list is empty.
- **`SystemSync` opens Personal's database itself and takes no other.** So nothing of another profile gets into the file, also when both have the same site or the same picture.
- **The favorites are the only addresses whose icon is ever asked for.** Tabs and visits never reach the queue. A page that somebody makes a favorite from a private tab is a favorite like
  any other from then on, as on the iPhone.
- **The icons that the file gets are always read from the database,** also those that were just loaded. So the icon that a visit stored meanwhile wins, and there is no second way for the
  app to know them, which the iPhone has to save reads.
- **A clear has two halves,** `stopIcons` before the rows go and `loadIconsAgain` at the end: `ClearedElsewhere` asks for both (D15).
- **There is no loader yet.** A site without an icon has none, and nothing tries again. The queue is tested with a stand-in.

## 2026-12-30: What sites take Plain for (WE-007)

- **Chrome's own text on a phone, with the version of the WebView** (`PageAgent`). It names no system and no model, like Chrome's. WebView's own text says that an app shows the page (`; wv`, `Version/4.0`), and sign-ins such as Google's refuse that. The iPhone does the same with Safari's. No sign-in was tried yet: that is for a person.
- **The brands beside it say "Chromium" and no longer "Android WebView".** "Google Chrome" would not be true.
- **Set before the first load** in every view of ours, and changed only for a site whose desktop page somebody chose: a change throws away the pages kept for Back.
- **Known gap: a service worker still says `; wv`.** Its script and what it asks for go out with WebView's own text; AndroidX has no setting for it, on its main branch neither. A site that compares the two can see that the page and its worker differ, and one that refuses embedded pages can refuse what the worker asks for. `X-Requested-With` names Plain in any case.

## Desktop Site (WE-048)

- **The mode belongs to a load, the engine's agent to a view** (`PageModes`, `WebViewMode`). So the view turns right before a load goes out, and back to that of the page there once nothing is on its way. A change in the middle of a load would bring the page before in its place.
- **The agent alone widens no page:** `wide.js` gives it the width of a desktop page (`FixedChoices.desktopPageWidth`).
- **A link to a site of the other mode** is refused and gone to once more by the page itself (`goes` in `bridge.js`), in the place of its page where it wanted that. What asks nobody, as a redirect, is loaded again when it is there, each host once on one way. A form's page never.
- **The second request tells no more of who leads there than the link allows:** `rel=noreferrer` and `referrerpolicy` are read as the page sets out, and count at most as the browser's own default (only the origin for another site). Without a word of the link the page's policy counts. Of a way that no script of ours saw begin, nobody is named. The same holds for a link that goes over https first.
- **A desktop page that `m.` sends on to `www.` stays one.** A phone's agent would be sent back.
- **Each site's choice is kept under its host without `www.`** (`SiteModes`); the phone's page is what comes by itself, so choosing it forgets the site. A private choice ends with its session.
- **The row says how the page there came,** not what is chosen: another window may have chosen since.

## 2026-12-30: A profile of the engine that nobody knows (probe 7)

- **A profile is known by the mark in it, never by its name.** A new name is never taken for empty: its mark is read, then it is wiped if it is nobody's, and only then a page loads (docs/plan/02, 2.5; built with 7.6).
- **The regular profiles are in their place before a private name is made.** No spare profile is needed for a clear. A regular name is never made a second time.
- **Known: a site could be called `profile.invalid` only by a phone whose own name server answers for it.** Then Plain loads that page as any other. It is no page of ours, and the mark is `HttpOnly`, so its script reads nothing; its server would see the name of a profile, which says nothing of the person.
- **A name that the note and the engine's list both have is right without a mark.** The mark is a cookie and can go without any damage: it ends 400 days after it was set, and an engine with many cookies drops old ones. Setting it again counts anew; reading it does not. Plain sets it when a mark is 7 days old, so Plain can stay closed for about three weeks. The age is told by `getCookieInfo`. An engine without it gives no age, which means "write it again" and never "there is none".
- **A mark is never written over while it is the only one,** so a write that fails costs none. There are three places.
- **What a search without a note finds gets a second mark with a new count.** What is in use has to say so on the disk.
- **A profile that is not in its place and has no mark is nobody's.** Logins are never guessed: the person signs in anew.
- **What each profile costs** is about 1 MB until the process ends.
- **A private name is never used again.** What a private session leaves is wiped and its profile deleted.
- **The search for a mark has a bound, and past it the person signs in anew, once.** Nothing is said, because nobody can do anything about it.
- **An engine that does not answer has 15 s, all tries together.** Three wipes with five names each were five minutes without a page. Whoever waits then gets the engine's page state and its Try Again, which starts Plain anew.
- **Nobody asks for the stores of the default profile** (`CookieManager.getInstance()` and the like): lint refuses it. A tab of another profile would get the wrong cookies, or keep what was to be cleared.

## 2026-12-30: AutoFill's store (E12)

- **An address is a row of `androidAddress`, its eleven fields as JSON with the iPhone's names.** A change keeps its place in the list. `AutoFillAddresses` is the only one that writes there.
- **One damaged address is left out, kept, and counted for the limit,** as on the iPhone. When there are addresses and none of them can be read, the answer is an error and not an empty list.
- **`AutoFillFailure` has a reason and nothing else,** no text and no cause: those of a database or a parser can name what a person saved.
- **`CardStore` owns the card files and the list, `CardVault` only the key pair and the question for a screen lock.** So every death and every failure is tested with real files on the JVM.
- **The list of cards has four answers:** some, none, gone, unreadable now. Gone is said once, by the next read of the list, also when a fill, a delete or a failed save found it out. That is kept in memory: when the process dies in between, the next read says none. After a save that worked nobody is told, because the new card is there to show. A list without cards has no file, so a person who deleted the last card is never told that cards are gone.
- **A version is a random number.** A counter could give a card that was deleted and saved again the version of an offer that is still on the screen.
- **All cards go: a file that cannot be deleted holds nothing up,** because no key opens it any more. The list has to go before the pair: else it would show cards that a new pair cannot open.
- **"No screen lock" alone deletes no card; the pair has to be gone too.** `KeyguardManager.isDeviceSecure()` also says no when the call into the system fails (it swallows the error), always for an app on a virtual device (a phone's app streamed to another screen), and when Android cannot read its own record of the lock. When a person takes the lock away, Android deletes such keys before it says no (`LockSettingsService.setLockCredentialWithSpLocked`). A work profile answers for its own lock, or for the phone's when they share one; there the pair can go a moment after the answer, and that one read says "unreadable now". Another user of the phone has a store and an answer of their own.
- **A save that finds the pair gone says nothing about the old cards.** They leave the list at once, because no pair can open them. A tap before that says "This card is no longer saved."
- **A brand that no longer fits its card stops no fill.** The list keeps the brand told at the save; a later version of Plain may tell it better. The last four digits and the expiry must fit.
- **Nothing of ours runs before the first unlock after a restart,** when every file looks as if it were not there. `gradle/manifest.tsv` lists what Android may start then (`before-unlock`), and an entry that is not listed fails the build.
- **What is opened is wiped, as far as Java lets us.** The arrays are. The texts of a `PaymentCard` and the copy that `SecretKeySpec` makes of its key stay until the memory is used again.

## 2026-12-30: Every regular profile has a name of its own (7.6)

- **Personal does not use the engine's default profile.** Clear History and Data must leave nothing that names a site. So a clear turns to a new profile; the old one is wiped at once and deleted at the next start. The default profile cannot be deleted.
- **A clear makes the new profile while the old pages stand, and then moves every regular page in one turn of the main thread.** A view cannot leave its profile. The pages on the screen load again at once, the
  others when they are shown next, each by its address, at the same place of its scroll, and Back and Forward stay. A page that answered a form says that it has expired: a clear sends nothing again. Without a new profile no page is touched, and
  the clear has failed. Private tabs keep their pages and data; what was chosen or answered in them is asked anew.
- **The note of the profiles names the new one and the one that is over in the same write.** So an old one is never taken in again, and one that could not be emptied is tried again, at the next clear or the next start.
- **The number of a clear is raised at its beginning and again right before the new profile is made.** What the pages kept until then is old, in memory and in the file of a tab that was closed meanwhile, and what they tell from then on is not kept. If the number cannot be raised, no profile is made: a later finish leaves a new one alone, and the number with it. What has the present number came after the clear, and stays.
- **After an end in the middle the first page waits** until the clear is finished or has failed again (`EnginePool.prepare`). A profile that was made after that clear began stays as it is.
- **Each profile has a name of its own, and no name is used twice.** `WebViewWipeTests` reads each store of a profile before and after the wipe.
- **The engine's own list of answers about the location stays empty.** The engine writes there only what an app tells it to keep (`retain`), and Plain keeps its answers itself, for each site. The lint refuses the list in the app's code.
- **The price is about 9 ms at the first page of a cold start** (`docs/perf-log.md`), and nothing at Plain's own first picture.

## 2026-12-31: The private session (7.6)

- **A private session is a profile on the disk, in Plain's own storage,** because the engine has none that lives in memory alone. When its last tab closes it is emptied at once; the folder itself, with what may be left in it, goes at Plain's next start, within about 10 s of it. Where a page leaves the main thread no idle turn, each folder takes up to 0.2 s more, and a start that ends sooner leaves them to the next. When Plain is ended, killed or the phone restarts, nothing of Plain runs at that moment, so what the session stored lies there until somebody opens Plain, and that start empties it. No page can reach it meanwhile, since its name is never loaded again.
- **What could shorten that, and is not built:** a start of Plain's process without a window, as a job of the system, that empties it. It costs an engine start in the background, in memory and battery (not measured), after every run that ended with private tabs open. Android decides when it comes, and it would not run at all for an app that the person stopped by force. A window that opens meanwhile shares its main thread.
- **The end of the session is the store's word, not the pool's.** A private tab that was never shown has no page, and it still belongs to the session.
- **Nobody gets another profile in place of a private one that cannot be made,** neither a used one nor a regular one. The tab stays empty.

## 2026-12-30: Questions of a page, and windows it opens (7.5)

- **Every question gets one answer, whatever happens** (`PageAsks`). A tab that closes, a new page or a dead renderer takes it back, and the page gets the answer of somebody who is not there. WebView stops the page until it has one.
- **The shell gets the question and a way to take it away.** `PageQuestion` knows its own answer for when nobody is asked, so the engine and the shell cannot differ.
- **A page that asks to be kept is left all the same: this follows the iPhone,** which has no public way to ask. A person can lose a half-filled form by it, where Chrome would ask first.
- **A new window's empty page has none of our scripts,** and its first link goes on from that page, so that the new one keeps its opener.
- **A tap on a link into a new window goes along with it, once and with its first time.** WebView says nothing of a tap in the new view, and a link to mail or an app would be refused there. The tap is then
  spent in the page before. If the link led out of Plain, the window has no page and closes; the iPhone opens none for such a link.
- **While a page and the window it opens wait for each other, the pool drops neither,** also when there are more views than it keeps. It settles once the window has reported.
- **The limits for questions, windows and links that lead out count for the tab,** so a page gets no new ones when its view is made again.
- **"In the clear" is said when any address on the way is `http:`, or none is known.** Android names the host that asks, but not how it was reached. So a secure sign-in that an `http:` page leads to can be called
  open; the reverse cannot happen.
- **What was asked for in the clear is kept load by load** (`LoadAddresses`), until the engine tells of the end of that load. The word comes late: with one list for all, the end of an older load
  took the address of the new one with it, and 31 of 40 questions behind an `http:` hop did not say "in clear" (`WebViewEarlyWordsTests`, WebView 149). In doubt an address stays, and the question says it once too often.
- **A wrong certificate that the engine tells of before the start of its load** would be told to nobody, by reading (`PageFailures`, `HttpsTry`). Not seen in 40 loads behind a redirect (the same tests), so nothing is built for it.
- **While a server's question is open, the time of the try over https stands still.** The question is no proof that https works, for Android does not say who asked.
- **An open list, calendar or colour field closes with Escape, sent to the engine's own window** (`Pickers.kt`), when its page leaves the screen or the window. The page hears what it hears when a person goes Back.
  Taking the focus away would run the page's own handlers, also where nothing is open. Only a list that opens in the very moment its page leaves can still stand there.

## 2026-12-30: A network that is closed to Plain (7.5; WE-023)

- **Only Android's own word counts** (`onBlockedStatusChanged`). It is asked after a load has failed for want of a network, never before, and nothing is guessed from silence. In doubt the page says "You're offline."
- **A VPN names no network.** What closes it may be the VPN's own lock, and "Mobile data is off" would send the person to the wrong switch.
- **Android says nothing before its first callback,** some milliseconds after the first look. The sentence may change once from "You're offline."

## 2026-12-30: The test tools without a stand-in (F4.6)

- **What proves the test tools is the browser's own window.** Every case of the old stand-in screen has one there, with the same check that it fails when its deed is left out (`Deeds`).
- **The pool's cases ask the server, not the screen alone:** a page that was kept shows its first load, and the next one gets the number two. The first load on the screen would not tell of
  one that nobody saw.
- **One window of the tests is left, behind DUMP.** `PerfReferenceActivity`, which a launch
  is compared with, does work of a known length when a start asks for it (`MadeUpWork`), and the readers of the speed runs are proved on that. Without such a start it does nothing more than before.
- **A launch by another app without the test's arguments opens Plain Dev as a person's,** so its case runs on an emulator alone.
- **A phone is as it was when it goes by its old values, not when its rows are back.** Android keeps the last scale of motion after its row is deleted: 0.3719 stayed in `dumpsys window -a | grep 'Animation settings'`.
  So a put-back sets the usual value first, and `phone_in_use` (`scripts/lib/phone-state.zsh`) reads what holds; the contrast has no command, so `PhoneInUseTest` does. A new process without a window calls the scale 1.0 whatever it is.

## 2026-12-30: Google's closed libraries (F3.1, SP-6)

Source: `spikes/google`, on emulators with API 35 and 37.2, without a Google account. Plan 02 has the table of what ML Kit sends, below its steps.

- **The lists of 2.4 are the resolved graphs,** held against them both ways by `spikes/google/driver/lists.py`. A host that a closed library names and `hosts.txt` does not know fails the build: that is how code of Firebase showed inside Translate, which no graph tells. A host that code puts together from pieces does not show, such as `firebaselogging.googleapis.com`; only the traffic does.
- **`hosts.txt` leaves out no file but texts named as a licence, and what Android's build tools and R8 read.** Translate's language data cites 32 sites, and it is in the same native library as the code that calls. Read are also UTF-16 and UTF-32, and ZIP and gzip inside a
  file; a library packed more than 5 deep, or with more than 512 MB in it, fails the build. An address with a bare IPv6 host is not found.
- **ML Kit never tells a page's language.** One sentence is enough for a report, and Google's page names the languages found among what it collects.
- **No switch turns ML Kit's reports off,** by its documentation or its manifests. Without the `datatransport` entry they would stop, but the Google APIs Terms say "You will not interfere with this monitoring", and ML Kit's terms include them. So the choice is to use a feature or not.
- **ML Kit needs a keep rule of ours in the shrunk app** (`spikes/google/keep.pro`): R8 drops the constructors of Firebase's `ComponentRegistrar` classes, and every call ends in a `NullPointerException`.
- **`appcompat`, `fragment` and DataStore are in the app as somebody's closure, never for us:** a check refuses them in our code. Google's libraries and Glance bring them.
- **`play-services-identity-credentials` is an alpha** because the stable `credentials-play-services-auth` asks for it. No stable version exists; plan 06 looks again before the freeze.
- **Passkey and Sign in with Google reach the system's provider** on both versions; Back comes back as `…CancellationException`. That a sign-in is accepted is proved in 05 M6.5 and 04 E16.
- **`USE_FINGERPRINT` is taken out of the merged manifest;** `USE_BIOMETRIC` is enough. Without it the passkey page and Android's own prompt open on both versions, and a PIN answers the prompt. A finger was not tried: the emulator has none.
- **A restore key works without an account, silently:** made, read, read by the backup agent in restricted mode with Android's own `Application`, and cleared. With `isCloudBackupEnabled` and no backup with a screen lock it is refused as `E2eeUnavailableException`; then it is asked for again without.
- **For the server: `publicKey` in the answer of a new restore key is a COSE key.** The same key is in `attestationObject`. Flags are user present and backup eligible, never user verified; the origin is `android:apk-key-hash:` and the hash of the signing certificate.
- **Firebase set up by hand misses its mark on the main thread:** 2.73 ms, and 2 are allowed ("Measure first"). On a thread of its own it leaves the main thread 0.20 ms.
  Measured on the Pixel with `spikes/google/driver/start-phone.sh`: a bare app with the libraries of `full` and ML Kit, 19 to 21 cold starts of each way, in turn, in milliseconds, middle and 90th percentile:

  | Way | On the main thread | The work itself | First frame, **not proved** |
  |---|---|---|---|
  | Neither | 0 | - | 47.0, 53.0 |
  | Firebase in `Application.onCreate`, main thread | 2.73, 3.45 | the same | 53.5, 61.0 |
  | Firebase from there on a thread | 0.20, 0.25 | 6.91, 9.89 | 50.5, 54.0 |
  | ML Kit after the frame, main thread | 1.08, 2.02 | the same | 46.5, 50.0 |
  | ML Kit after the frame, on a thread | not measured | 1.40, 3.27, once 16.0 | 48.0, 52.0 |

  **The notification shade was very likely open over the app during this run,** and the script could not see it. The times of the work are taken in our own process and stand. "First frame" is Android's word that our
  window's first frame was handed over (`registerFrameCommitCallback`), not that it was seen; what the shade did to its time nobody knows, so that column decides nothing.
  The three ways that do nothing before the frame differ by 1.5 ms. Firebase on a thread after the frame was not measured, nor any of it inside Plain.
  **So:** Firebase on a background thread after the first frame, or at once in a process that a push started, by one shared start that runs once; ML Kit at the first use, on a background thread. That Firebase before the frame,
  on a thread, delays it, and after it does not, is inferred, not measured. **Looked at again** in 05 M7.3 with `Journeys`, and in SP-13: does Google's push receiver bear a Firebase that is not there yet?

## 2026-12-30: The window's input (W1, P3-24)

- **`FoldingFeature.isSeparating` alone says whether something may lie across a fold.** In `androidx.window` 1.5.1 it is true for a half-opened fold and always for a hinge. `occlusionType` is `FULL` for every fold with a width and a height, so a bending screen that lies flat can be called occluding though it hides nothing.
- **The keyboard is no part of the input,** as on the iPhone: the bar and the panes must not change while somebody types.
- **A fold counts as far as it lies in the window, and only if it is as long as the window** (`WindowFacts`). Folds come in the window's coordinates. Android cuts them to the window, in split screen too, but each maker ships that part itself, and the library checks a fold's length and not its place. A fold on the window's edge divides nothing. One of another length is the fold of the window before a turn or a new size.
- **A phone that says it has a hinge (`FEATURE_SENSOR_HINGE_ANGLE`) is asked for its folds as the window is made,** and stands beside the fold from its first frame. Every other one is asked after the first frame, for the library cost a cold start 4 ms on the Pixel (`perf-log.md`). The question is answered inside the process on Android 17 (`SystemFeaturesCache`); on 15 it is one call to the system in the life of a process, and on 16 it is one or the other. It stays on the main thread, for a thread of its own costs about as much as the call: judged, not measured.
- **Known limit: Android obliges no maker to say it** (its compatibility document, 7.3.12: "If device implementations support a hinge angle sensor"). A folding phone that does not, started half open, stands across the fold for its first frames (three on the emulator) and is corrected once, without an animation: the bar's buttons change first and its sides last, which puts everything at rest.
- **The window's last known folds stay in `WindowMemory`,** for an Activity made anew.
- **A caption counts by its buttons alone** (`getBoundingRects`): they are `occlusions`.
- **In a turn the new fold is told before the first layout in the new size,** so the bar moves once: 12 turns on the folding emulator (API 37), bent and flat, 0 frames each. A maker's own part may tell it later; `WindowOnAFoldTest` is red then. No folding phone was measured.
- **`androidx.window` 1.5.1 is in `:ui:shell`,** and `WindowReader` is the one file that uses it.

## 2026-12-30: The splash's pictures (P3-31)

- **The pressed paper is worked out in plain Kotlin and no maps ship.** Relief, imprint and grain are float code without Android, held against samples of the pinned iPhone's own pictures (at most 3 steps of 8 bits). The two widest blurs run on a quarter of the pixels, which takes most of the time away and nothing from the samples.
- **What a canvas paints differs from Core Graphics on outlines only.** Inside at most 3 steps; of an outline's pixels the two cover shares that differ by up to 16 steps, and by 40 at the dawn's edge, which lies under the ring. The planet is drawn as points, because Android's own circle of that size sits beside the horizon.
- **The number of a recipe is held by the pixels.** `SplashRecipeTests` (JVM) and `SplashArtTest` (Android 17, for the canvas) keep the hash of every picture beside the number of its kind. The app's version is not in the name: most updates change no picture, and each would cost every phone a start without its splash.
- **One set of bitmaps.** A view draws the same bitmap that is uploaded as a texture, and `atIdle` frees them all. Nothing is written while the splash plays.
- **The first frame is drawn without the app under the splash.** Nobody sees the app there, and drawn with it a start was 13 ms later than without a splash (40 starts each, in turns, a release-like build on the emulator); now it is not later. The next frame has the app again, before anything moves.
- **A launch without a splash makes nothing before its first frame.** What the next start lacks is drawn at idle by one thread of low priority.

## 2026-12-31: The search's drawings are made ahead (P3-09)

- **Android makes the GPU's program for a kind of drawing as it is first drawn, in the middle of that frame.** It keeps the programs in a store on the disk, over an update of the app too. An install, "Clear cache" and another graphics driver empty it. So the
  first opening of the search after an installation was late on the Pixel, and which drawings are dear depends on the GPU.
- **No plainer drawing with the same pixels was found** for the three that were late there: the soft ends of the border's glow, the selection, and the glyph that the field's round end cuts while the field is narrower. A selection on whole pixels is a common kind,
  but text does not lie on them; the glyph is cut on the iPhone too, and cutting its outline by hand would be work in every frame.
- **So Plain draws each kind once where nobody sees it** (`SearchDrawings`, `SearchAhead`), all of them and not those three. Android has no call that makes a program without a drawing, so each piece is drawn into a small buffer, by the same thread that draws the window.
- **A round clip hides kinds.** The card once cut its content, and its drawings ahead covered by chance what the field's round end cuts. Android leaves a clip out where a drawing does not reach it, so a drawing ahead has to reach the round part. Whoever changes a shape here counts the programs again.
- **Only a window at rest does it:** a piece is drawn when for three seconds no finger, no key and no page's load came, and no keyboard is up. The first frame begins that time too. Each of these ends the row, and it goes on with the piece that was next.
- **Who taps before that gets the opening as it was,** with the programs made in its frames. What is made then is not lost.
- **Once per installation:** a note lies beside Android's store, so that both are emptied together. It names the build of Android and the app's last update, since either may bring other kinds. It is written ten seconds after the last piece, because Android writes its store
  late and a process may end before. Short of space, Android takes single files out of a cache, the oldest first, so the note counts only while a file of the store is there. Where Android keeps no store, as on an emulator, they are made
  once in each process.
- **A graphics driver that comes without a new build of Android is a limit.** Android then empties the store but leaves its file, so the note still counts, and the next opening of the search makes its programs in its frames.
- **The first launch shows the search with the keyboard, before anything is made ahead.** All eight of its programs are made while Android's splash still covers the window, on the emulator and on the Pixel, and none in the keyboard's motion. On the Pixel the last
  one is ready at least 47 ms before the splash uncovers the window, counted with the 83 ms that Android's own source waits before that; on the emulator at least 21 ms. So nothing is moved.

## 2026-12-31: The rows under the search field (P3-09)

- **What this phone knows comes from one read of the profile's store for each text,** off the main thread. Only the newest text is answered. Nothing goes to the network yet: the engine's suggestions come with their own part of the step.
- **Open tabs are compared on the main thread, their words are folded off it** (`OpenTabRows`), so a key never waits for a new or renamed tab. A private field finds the private tabs of its own window alone, and a regular one never a private tab.
- **A private tab teaches the field nothing:** its pick is not recorded, as on the iPhone.
- **Nothing slides while somebody types** (`RowTurn`). A row that stays at its place keeps its view; every other change fades in place in 0.12 s. The first list is there at once.
- **A row is one view that draws itself** (`SuggestionRow`), in a plain scroll view: ten at most, so nothing has to be recycled.
- **The first row and Return are always the same page:** the page of the completion stands nearest the field, and a completion that cannot stand there is not offered.
- **As the field opens, the index of first words is read once on a reader's thread, then one search is made** (`readAddressSearchAhead`), so that the first letter does not wait for the phone's storage. It ends with the field. The numbers are in `perf-log.md`.
- **`focusMs` ends with Android's own trace section of the keyboard's motion.** An app learns of that end only through a `WindowInsetsAnimation.Callback`, and a window that has one gets the keyboard moved on its main thread. The shipped app does not pay for a
  number: it marks the tap and the moment the keyboard begins to rise (`urlBar.keyboardStart`).

## 2026-12-31: Plain in the share sheet of other apps (P3-39)

- **`ShareActivity` stands in a task of its own, once, and Recents does not show it.** In the other app's task it would be that app's picture in Recents. The next share takes the card; a
  person who goes home closes it, since nobody would find it again.
- **It asks neither for a window nor for the engine,** and for the database only once the card is on its way.
- **`SharedInput` reads what came,** in `:core:browser-core`, against the iPhone's recorded cases. An Intent has one title and one text, so a text that is only an address is what the
  iPhone gets as a link, and its title counts.
- **The one exception to those cases: one address among words is the link,** and the words are dropped ("a text with a link in it" is a text on the iPhone). There the other app hands the
  link over beside its words; an Intent has no place for it, so without this neither button would show. Two different addresses among words are a text.
- **A list is two or more addresses,** each on a line of its own or after a number; other lines are passed over. It goes through the import's own writer, as one transaction, and
  `ShareSaves` keeps what that counted, so that another try says the same.
- **The path under a link without a title stands as it is written:** a decoded one may hold signs that nobody sees.
- **The card's header is the system's, not a paper sheet's** (`SheetHeaderLook`): the headline in the system's face, 48 high from 4 under the edge, Cancel in `Palette.accent`, and no line under it. Its words grow up to 23 for 17, so the name has room at every size of text.
- **There is no Try Again button, as on the iPhone:** both buttons stay under the line that says what went wrong, and `ShareSaves` knows what is stored already.

## 2026-12-31: A tab comes back as the page it showed (7.6)

- **Plain keeps the list, the scroll place and the `sessionStorage` of a regular tab itself,** in a sealed file for each tab. The page that comes back gets the last two before its own scripts run. They are for that one load: if no page comes of it, or Plain refuses the page, they are over. Once the page has them they are the site's own, and the engine keeps them as long as the view.
- **A new view gets the size of its pane before its page loads,** since a page cannot be scrolled without one.
- **A page that answered a form is not asked for again:** Plain says that it has expired. A tab whose file cannot be read opens at its address.
- **An entry of a form whose answer the engine does not have has expired:** at Reload, at Back to it and at the next start. So it is where its page came by the address alone while the file was late, and where an error page stands in its place. Its address alone would be another request than the form was, so a form's page is never asked for again without the person's yes. The person's Reload of an answer that the engine has sends the form once more.
- **The file of a tab is in one of four states** (`TabFile`): waited for, late, not to be opened, here. Only in the last one is anything written, and until then nothing of the tab takes the place of what the file holds.
- **A file that comes after the wait joins the pages that the tab has by then** (`TabHistory.comesInto`). The page that came by the address is the entry that the file has of it, with its kind: the answer of a form stays one. What the person asked for meanwhile comes behind the page that the tab stood on. Nothing loads again.
- **What stands in for a file that did not open takes its place only once the person goes on:** by the address bar, Back, a tapped link or a form that a tap sent. A page loaded again, a redirect and what a page does by itself leave the file as it is, as on the iPhone. A step belongs to one navigation and ends with it, also when that leads to no page; what another navigation does changes nothing in it. A try over https and the way back from it are the same step.
- **What a load is stays with it** until another takes its place: it stands in for a page of the file, or the person asked for it. A failure and a Reload change nothing: Reload after a failure repeats the load that failed, whoever began it, and one that failed as a page was loaded again is judged by what its entry is by then. A load that the person stops is none any more: the tab is back on what it stood on, and Reload repeats that. A step to a page that the engine does not have is a wish until its own page comes: what comes before that goes to the list as it stands. The page of a load for an entry of the list stands at that entry, also when something else was asked for meanwhile. A page that came by its address and wrote another one over it is still that entry. Where a server sent it on, it is another page in that place.
- **Going on inside a page is no going on, as on the iPhone:** only another document counts. Known limit: a site that changes its address by itself after each tap (`history.pushState`) never counts, so a tab whose file does not open stays unwritten there.
- **What kept a file from opening may be over in the same run.** It is read again when the window comes to the front and when its tab has something to write, and then joins the tab like a late one.
- **Only a file that was read and is damaged is given up, and at the second start that finds it so.** A locked phone, a slow or failing Keystore, a key that is gone, a folder or disk that fails and the file of a later Plain never cost a tab: it stays until the person goes on. The whole table stands at `TabStateFiles`. A file that will not open in this run is asked once, and goes with its tab. Clear History and Data still gives up a file whose key is gone for good, or the clear could never end.
- **A state that is not on the disk waits in one place** (`TabStateFiles`), and who reads looks there first. It leaves when it is written, or when a newer one of its tab takes its place. A write that failed is tried again with the next save, when the window goes or comes back, and after another file could be read or written. Such a reason is counted, so that one which comes as the last try ends is not lost. No timer does it.
- **A tab's file has at most 8 MB** (`tabStateFileLimit`). A larger one is damaged and is not read into memory, unless its header says that a later Plain wrote it: then it stays. Plain writes none: the pages farthest from the one that shows are left out.
- **Reload after a form that Plain's rules stopped asks for the address of the stopped page.** No answer to the form is there, so nothing is lost by it. Who sent the form on hears nothing again. It holds only while the refused page is the one that is there: every other page of a form is asked for neither by its form nor by its address.
- **Of what Plain does, only the person's own Reload sends a form again, and each sends it once.** The engine asks before it sends, a moment after the call, and gets a yes only if nothing else was asked for and no load has begun since. So there is no wait and no limit of time: a question that comes late gets a no. A page's own reload is the page's doing; Plain does not stop it. Back and Forward bring the page from what the engine keeps.
- **A switch in Site Settings sends no form.** The page stays, and the choice counts from its next load.
- **A form's page that loses a permission it was given has expired.** Plain ends the page with its camera, microphone or watch of the place, since another load would send the form. A page that was not given this one stays as it is.
- **A permission is taken back at once, also under a load.** What Plain has asked for by its address is asked for once more in a new view, and the page before goes with the old one. A load that the page began may be a form on its way, and it would end with its page: so that page has 5 seconds (`lostPermissionWait`) for the next one to come. Then it goes, and the load with it. An ordinary page loads anew in its view and has the same 5 seconds, so that no slow server leaves it the camera. What was taken back belongs to the document that had it: Back to one that the engine has kept ends that one too.
- **A file that can be read wins over the address of the stored tab.** The address says neither whether the page answered a form nor which one of the list it was. At a hard end the last half second may be lost, one page perhaps, with the list whole. The address counts where there is no file or it does not open.
- **The page of a form is written at once,** so that nothing asks for it again.
- **An address that a page made for itself is never loaded in a tab that comes back.** Without its file it is a page that has expired.
- **What a page kept goes to that page alone,** at its address and in the load that brings the tab back. Whatever is asked for anew gets nothing.
- **A load counts as a form's if one was sent to its address while it was under way, or up to 30 s before it began.** The engine does not say which request belongs to which load, and every rule that paired or counted them missed a form in some order. So a link to that address within 30 s counts as a form as well, and has expired if Plain ends. A load that a server sent on to a page is none, as long as it ran alone.
- **Of a `data:` page only its kind and title are stored,** never its address, which is the page itself.

## 2026-12-31: The page sheet (P3-10)

- **One rule for More: a sheet without a single row is not offered, and then the bar has no More** (`MoreSheet.isThere`). On the phone's bar New Tab is always behind it, also on a start screen.
- **The whole order of the iPhone's sheet is in the model from the start.** An item whose part is missing names the step that builds it (`waitsFor`). Tests check the full order and what stands today, so a step changes one line and one case.
- **The sheet keeps the model and the page it opened with,** as on the iPhone: nothing in it changes under a finger, also when another page comes beneath it. Favorite, Copy Link, Share and Site
  Settings act on that page (`HeldPage`); Back, Forward, Reload and Stop act on the tab.
- **A tap is saved at once,** and only what is seen and felt of it waits for the sheet to go: Android may make the window anew in between. The reload that a choice in Site Settings brings is then
  owed by the tab, and comes once (`EngineTab.reloadOwed`). Only a page that came pays it: a load that ends in a file or in nothing does not. A permission is felt once it is written, and
  otherwise as what could not be done. Marks that could not be read show no chip.
- **What a tap leads to waits until the sheet has gone. The address field does not:** it starts as the sheet begins to go, and has the keys from that moment (`PlainSheet.handOver`). The sheet still lies over it and takes no touch.
- **The sheet has one size of text, the phone's usual one** (`gridLimit` in PageSheet.swift). A finger that rests on a cell shows it large, as in the bar.
- **Tests of the window have a field behind More** (`-PlainFieldSheet`, debug and measured builds): what is typed in a sheet must come back, and the page sheet has nothing to type in.
- **On a wide window it is a popover at More** (`PlainSheet.anchor`, `PopoverShape`): 360 dp, paper with an arrow, over or under the button. The iPhone's motion and numbers. It is a third
  place of the one sheet, not a view of its own: a window that is folded with it open keeps its content, its focus and its Back. No finger drags it, and Back closes it without a preview.
- **The words of a row of tiles or chips shrink together to 0.85** (`pageSheetChipScale`) before one is cut, and only then: many Android phones are 360 dp wide.
- **Site Settings is a menu over the sheet, at its row** (`SiteSettingsMenu`). A step of the zoom shows in the open menu, whose rows stay the same views, so the keys and TalkBack keep their
  place. Every other choice is saved at once and closes the menu and the sheet; the page changes once the sheet has gone.
- **A choice in Site Settings counts only for the origin that it was opened for,** scheme and port included, and goes on together with it (`BrowserActions.site`). Whoever keeps it writes to that
  one, never to the page on screen by then. A page can go elsewhere by itself while the menu is open; then nothing changes.
- **A feature's sheet has a name, and that name is all that Android keeps of it** (`FeatureSheets`, `BrowserScreen.present`). After Android has ended Plain it opens on its first page. In a window
  that is only rebuilt it also has what its content remembers as unfinished, such as a name half typed (`rememberRowDraft`), if it is
  still on the same profile.
  The iPhone keeps nothing. A name that a version does not know opens nothing, and there is never a second sheet over the first: the place is taken before anything that ends
  for it can ask for another.
- **A sheet that leaves goes,** whatever ends its motion on the way: a new size or shape of the window takes it out of sight at once.


## 2026-12-31: The paper layer (P3-55)

- **`PaperLayer` plays one figure once.** What it draws is a `PaperFigure`; the splash's fold and dive are the first, the frame and the sticker follow with their steps. Each owns no surface, thread or clock.
- **The main thread never waits for the paper thread.** The layer has a `SurfaceControl` of its own under the window's, not a `SurfaceView`, whose `surfaceDestroyed` has to wait until nobody draws any more. Its end takes the surface off the screen at once; the paper thread lets go of its own things when it comes back, and whoever lets go last frees what both use. A driver that hangs costs its thread and nothing else. Tests hold that thread still while it gets ready and midway.
- **What comes and goes changes in one frame:** the layer is shown, hidden and faded by a transaction that goes along with the next drawing of the views under it. Another size of the window ends it.
- **A caller takes the view out and has nothing else to remember,** and it hears one answer: played, or play without me. Tests play twenty in a row and count what stays.
- **Not ready is no end.** `play()` says no, the views play alone, and the layer is there for the next touch.
- **The comparison with the iPhone goes through our own buffer,** which every driver has and a test can read. No pixel lies more than 1 dp from the iPhone's edges; `PaperPosesTest` is red at the first.
- **Who leaves while it gets ready does not pay for all of it:** the paper thread asks before each program, each texture and the first picture whether it was stopped.
- **The iPhone's frames are kept as two pictures,** in `contract-android/paper/`: the edges of fold and dive in full size as four flat colours, the looks of all poses at a sixth. iOS's own drawing code made them; `tools/parity/paper-poses.py` names its commit and packs them.
- **The corner needs no depth buffer.** Its strip is drawn in two parts, first the rows that face the viewer and then those that are turned over, each from the ring outward, so the later one always lies on top.

## The launch animation (P3-33)

- **Press, burst, fold and dive are one figure in one layer.** On the iPhone the press and the burst are Core Animation's. Here the first view of the engine holds the main thread soon after the first frame, and views would stand still for it; the paper thread does not.
- **The layer is not waited for.** The first frame is the same picture as a view (`SplashPicture`). Right before the first movement the layer is asked once whether it is ready, and only then it is shown; if it is not ready, the views play all of it, plainer: the corner fades into its fold, and the opening has no depth. No layer joins later. One that is lost while it plays ends the animation.
- **The shadow of the mark while it is up is a closed form,** not a blurred picture: the ring's and the stem's own blurs, added. In the corner between the two it is up to 12 of 255 too light, for a tenth of a second; a true blur costs a pass over the window for each frame.
- **The app lies under it, whole, from the first frame.** The first touch, key or Back ends the animation and does nothing else, as on the iPhone; from then on the app gets everything. Only a letter for the field that has the focus is also written.
- **It has one end, and that end is final** (`SplashRun`): timers, haptics, the app's size, the layer and the pictures go together, once. A link, Back or a window that goes ends it also before the first frame, and then it never shows. If whoever plays never reports back, it goes half a second after its time. `SplashWalkTests` walks through the orders in which all of this can come.
- **With TalkBack there is none:** what it reads lies under the picture.
- **Only the launcher's start of a new process has it.** A link, a share, a shortcut and a second window show their page at once, and so does a start whose pictures are not in the cache: nobody waits for an animation, and they are drawn for the next start when nobody waits.
- **The keyboard comes once, 0.45 s into the dive,** and the signs of the status bar turn with it. The field has the focus from the first frame, so what is typed arrives. Android brings the keyboard by itself to a window whose field has the focus, so the window asks it to stay hidden until then. It stays owed while the window does not have the focus.
- **Animations removed:** the folded mark stands still and fades in 0.2 s. Battery Saver and a hot phone leave out the press.

## 2026-12-31: Pop-ups that were held back (7.21; WE-104)

How `HeldPopups` works here:

- **Each notice holds its own pop-up.** Open opens what the notice was shown for, or nothing.
- **An allowed site's pop-up opens by itself wherever it leads, from an empty page.** An address that Plain loads itself is the person's own wish for its server: `SameSite=Strict` cookies go along (`Sec-Fetch-Site: none`). So the empty page of the new tab goes there (`loadFromNobody`), as in the window of a tapped link: Strict cookies stay behind, the server hears `cross-site`, and there is no opener and no referrer. The empty page is not in the tab's list, and the tab says from the start where it goes. Tried on 149 only. `WebViewHeldPopupsTests` holds all of it for each new WebView; if one fails, `FixedChoices.popupsLeadAnywhere` becomes false, and a pop-up to another site gets the notice.
- **A tapped Open loads the address:** it is the person's wish.
- **A tab whose first page never came forgets with the process that nobody asked for it.** It loads when the person looks at it, and then it is their wish.
- **A pop-up is not opened again from its page, so it has no opener (SP-41).** The trial ran in WebView 149: the setting on, a script of Plain's opens a window at a random address, and that address tells it from any other. That much worked: opener and referrer are the page's, nothing of a strange window reached the network, no window came after the setting was off, and the page got no gesture. But against a frame that asks all the time, that frame came first in 14 of 40 rounds, and in 23 of 40 the second time. Looked at then, it had held a real window in each of the 23 until Plain closed it, and a script that it wrote into the window ran. A page without a tap must get nothing at all, so the plain new tab is the only way.

## 2026-12-31: Messages: a body on its way out and its bundle (M5.4, first part)

- **There is one way to a sealed bundle: body, `Outgoing`, `BundlePlanner`, `BundleSealer`.** The constructors in between are not public, so nothing else is sealed for a chat. The class of an envelope, the
  `notify` of each recipient and the message that is taken back come from the body, never from a caller.
- **`Outgoing` refuses what no phone would take,** by the same reader that opens what comes in. A test holds each body that it lets through against the table of `EnvelopeMatrix`.
- **No countdown leaves this phone before M19.1.** A body with `countdown`, `countdown_change` or `answer` is refused, also one whose member does not hold. A plain reaction with the sign of an answer
  has no such member and passes here: whoever makes reactions refuses it on a countdown (M5.4, fourth part).
- **A message for one is the copy for whoever was left out of it.** The account's own devices get it, and each other member is named as left out. When that one cannot be sealed to, or the bundle leaves
  them out, the copy waits for their key and goes to nobody. When all of that one's phones are away for long, or the server has nothing of them, it waits for a prekey.
- **A message for all is sealed to the phones that the server requires,** as the protocol (8) says: a phone that has had no prekey for long is not one of them.
- **A receipt with a place in the chat goes to `Others`,** those who were there when it was queued, without who is blocked. One without a place goes to one: the writer of the messages it names.
- **What a person tells Plain Team is sealed for Plain Team's account alone.** A kind that this app does not know is not sent at all.
- **To one means to another member.** This account's own id is refused like that of somebody who left.
- **Plain Team's chat takes no message, no edit and no reaction,** already in the plan, and is sealed to only under the key that this app ships. Without that key nothing goes to it, whatever a list says.
- **Prekeys are chosen by the phone's own clock first.** The server's time, or ten minutes when it is not known, is asked only about those who would have to wait. Whoever was found by the
  first clock stays, with the same prekey.
- **A bundle cannot get too large:** 32 members with 5 devices each are the 160 envelopes that the server takes. So the plan has no word for it, and `BundleHashInput` still counts.
- **`SealedBundle.request` is the body of the request, always the same bytes.** Sealed anew it is another bundle with another hash. What becomes of the old one is for the outbox to decide (second part).
- **A group's name or picture names the commit that it is sealed at,** so it is written into the body when it is sealed, not when somebody typed it.
- **Not shown by a case:** that the copy of the body in `BundleSealer` is cleared after use.

## 2026-12-31: Files (WE-059)

- **Plain asks for a file itself, once more, by GET.** The engine says that a file has come, and its address, but not its bytes. So the second request has what the first one had: the cookies of the tab's profile, its languages, its name of the browser and the page it came from. No library of the system does it: `DownloadManager` knows no profile and no private tab.
- **Files of forms.** The engine does not say how a file was asked for, and a GET in place of a form's POST brings another file, or does something twice. `FormRecord` notes what a tab sends by forms, and a file that may answer one is not asked for: its row says so, without Retry. In doubt it counts as a form's. The doubt ends with the page that came, or after a time (`downloadFormWaitMain`, `downloadFormWaitFrame`, `downloadFormGrace`), so an ordinary file is held back for seconds at most.
- **The second request says no more than the first.** Cookies with `SameSite=Strict` stay at home when another site has asked for the file or has led there, on the engine's way or on Plain's. `LoadWay` says that a file is the person's, or its site's own, only where it is sure: exactly one load can have come to the file's address, and it stands there by a word of the engine. Two loads that have been at one address, by a start, a redirect or a word that the client heard, are both unsure to their end. Any other load does not count while the engine has named where it is, for it names each redirect before the file. One of which nobody told how it began, and a form that has not started, may be anywhere. An unsure file is the page's and another site's. The price: where a page's load stands at the same address, Plain asks before it saves, and no strict cookie goes along. What the person wants while a page still loads stays theirs. Only where its redirect is heard before its start, in the middle of the redirects of the load before, Plain may ask once too often. Whoever changes `LoadWay` runs all orders of two loads once (`-Pplain.loadOrders=1`, docs/testing.md).
- **A link with `download` is its page's own** though the engine tells nobody of it, where the page says within a second that it has such a link for exactly this address. The row is there meanwhile, and the request waits. No answer is a no. A tab that closes first asks for nothing more.
- **In another site's frame only cookies with `SameSite=None` go along,** and none where the engine gives such frames none. Where no page asks, the site is that of the first
  address. Where the WebView cannot say what a cookie allows, another site's request has none. The referrer is the one that the engine named (`PageRequests`). Where nobody saw the engine's request, as with a link's `download`, the page's own site hears its origin and another site hears nothing. A site for this is the scheme and the registered name.
- **What an answer sets on the way of a download goes to the tab's profile,** as with the engine's own requests, and the next address has it already. Save Image sets nothing.
- **Nobody asks the cookies of a private session after its end** (`SessionCookies`), and nothing is set there any more. A private file that still comes has for its first address what was read when the file came, kept in memory with the download, and nothing for a later address.
- **Once a server has led to another origin, no page is named any more.** What the page allows there is not known.
- **A server leads a file neither from https to http, nor from another host into the phone or its network** (`FaviconRules.isLocal`). A page at home may offer files from its own host. The name decides.
- **Only 200 is a whole file,** for no part was asked for. A page is no file either, where the engine was given a file for the same address: it is that of a sign-in, or of a link that works once. The download fails, and nothing is saved under the file's name.
- **A link that is tried over https first is asked for in the clear only if nobody answered there.** A cut or a refusal after an answer ends the download.
- **A link's `download` names its file** when the server does not, before the last part of the address. The engine says no such name, so `bridge.js` hears it at the click, from the browser's own event alone, and keeps it for that address (`LinkNames`): for one file, 30 seconds (`downloadNameWait`) and the page's own site. A page names no file of its frame, and a frame none of its page. A file that stands in its address may be anybody's: where two documents have a word for it and do not agree, it has no name. A document without an origin names nothing, and neither does a click that the page refused. It goes through the same cleaning as a server's. The file is taken on at once, in the order in which the engine tells of it, and its row is seen once the page has answered, a second later at most (`downloadNameAnswer`). A page that is busy or gone says no name. Every file that a page brought uses up the name that its link gave, also where the server's goes before. What the person asked for themselves asks no page.
- **A file that a page made is read in that page,** and one that stands in its address (`data:`) is read there. Neither is asked of anybody. Both go to the disk in pieces (`downloadPieceBytes`). The page's file is held from the click (`bridge.js`), for as long as a link's name, since most pages let go of its address in the next turn.
- **Three files come at a time** (`downloadsAtOnce`), and the others wait in the order of their clicks as rows that run. Each holds the connections of its session from its click to its end, so a private one comes also when the last private tab has closed meanwhile. A page's own file that is gone by its click waits for no turn.
- **A frame saves only what its server calls a file** (`Content-Disposition: attachment`). What else it cannot show is dropped without a word.
- **A tab with a file on its way is busy:** it is not given back, for a second try needs the tab as it is. One whose page is read from does not pause either, and its process keeps its rank. What can be tried again is forgotten when the tab closes.
- **It is written under a random name in the cache, and comes to `Download/Plain` when it is whole.** Until then only Plain sees it. The system gives a second file of the same name a number.
- **Plain deletes only the file that it saved:** number, owner, name, size and folder have to be the same (`DownloadEntry.isFile`). One that was moved is the person's, and its row goes as if the file were gone. A row without a number goes alone.
- **A file that was cancelled too late and cannot be taken back keeps its row,** or nobody could delete it.
- **A private download is in no database.** Its row goes with the private session, the file stays where the person has put it.
- **A tab that comes back saves nothing,** also when its address answers with a file by now: the person has opened Plain, and not a file.
- **Files come also when Plain is left:** one user-initiated job for all that run (`DownloadJobs`), with the notification that Android asks of such a job. The job does no work itself, so a phone that refuses it
  loses nothing while the process lives, and the job is asked for again when a window comes to the front. The notification comes after a second (`downloadNoticeDelay`).
- **Job, notification and Cancel belong to one batch of files with a number** (`DownloadBatches`): the last file takes the job with it in whatever state Android has it, and a button cancels the files that it was
  shown for, none that began later and none that the list hides by now. Android chooses the order of these, so a test tries every one. Who ends Plain in
  the phone's own list of what is at work ends the files, and no job comes again for them.
- **A notification names a file only if it is the one that runs. Of a private one it has neither name nor numbers,** and none at all as soon as one is among them, for they could be had from the sum.
- **Private files are in the list of every window while the private tabs are open, and in none while they are locked** (`Downloads.privateTabsAreLocked`). Clear List, the row in More, toasts and notifications go by the
  same list. A window whose list has shown one is kept out of Recents like a private one until the list closes, and a toast names one on a private screen alone. What runs goes on behind the lock, under a notification that says "Downloads" and has no button.
- **Whether notifications may show is asked once in the whole app** (`NoticesQuestion`), at the first file that takes longer than a moment (`downloadQuestionDelay`), in its window and once that is in front. That it
  was asked is kept (`SystemAccess`). Files come without it too.
- **The end of a file is told in the window that began it,** with the way to the list. A private one is not named after its session: the toast asks as it is shown, and goes with its row.
- **More has a Downloads row while the list has one.** In the list a tap opens the file in another app, which gets this one file to read and nothing else. Delete File asks first, on the row it is about.
- **A file is looked up right before it is opened, shared or deleted:** number, name, size, owner, folder, and whole. Another file under that number goes to nobody and is not deleted, and the row goes. Android compares and
  deletes in one step. When the phone does not answer, the tap shows the folder.
- **Plain installs no apps and asks for no right to.** A tap on one shows the folder, where the phone's own file manager can: asked by Plain to open one,
  Android 17 shows no window at all. A certificate goes to Android, which asks by itself.
- **Before the kept list is read the screen says nothing,** for nobody knows then that it is empty. Who asks for the list while it is being read waits for that one read.

## 2026-12-31: The pictures of tabs (WE-064, WE-029)

- **A tab's picture is taken as its page leaves the screen,** before the page is taken out: 260 dp wide at up to 3 px per dp, in the page's own proportions, opaque, a hardware bitmap. Who shows it cuts it.
- **A window that has shown a private page is never copied for a regular tab.** A copy of a window is of its last frame, which after a change is the page of before, and Android says "drawn" also of a frame that it left out. So nothing is concluded from frames: such a page draws itself, in software and on the main thread, into a bitmap that holds nothing else. The note lies on the window's own view (`PageArea.showsPrivate`), set before the private screen's first frame, and is not taken back. Android gives the surface back when an Activity stops, but not while it makes one anew, and after that a later stop may leave it too; the view goes along with the surface.
- **The gallery takes one as it opens,** of every page on the screen and before anything lies over them, and so does a window that Android stops. A tab is then on its card as it was left, also after Android ended the app.
- **A window that is left has the pages taken that changed since their last picture:** by another document or address, a touch, a key, or a return to the screen. It is done as the window pauses (`PictureMoment.WindowPauses`), while it still has its surface: a copy or nothing, for a pause comes often and draws no page. The stop takes one only where that came to nothing or is still on its way, and there the page may draw itself. Nothing waits for either. One that is cut short, or flat, leaves the one of before. A window that has shown a private page takes none.
- **`WindowEngines` has pages of one mode alone,** that of its first page.
- **In other windows a picture is copied once two frames with the page in its place are in the window** (`PageFrames`), counted anew after each change of pages, places or what lies over them. That keeps one regular tab's page out of another's picture. Before that there is none, except of the page that leaves in the very turn of the change: the window still shows it. A page under something of ours draws itself too, so no bar, no toast and no sheet is in it. What lies over a page is looked at after each layout of the window and as a picture is taken, never before each frame; where something slid away without a layout, the page draws itself once. Only an `android.widget.Space` itself may lie over a page that is copied: it draws nothing by its contract. Any other view may show something, also one without a background. The values that tests read are such spaces.
- **A picture is of the page that its tab shows,** the one that the stored tab names (`EngineTab.shownPage`). While another is on its way, or has failed over it, that is the page before. Once another document is there under another address the picture goes, also behind another tab, and the next one is taken only once the new document is drawn. A reload keeps it, and so does a page that gives itself another address. What is on the disk after a start is of the page that the tab was left at, and the engine's own error page is in no picture.
- **A page that draws itself never takes the place of a copy of the same page.** What the graphics chip draws, a canvas or a video, is white in such a picture; a copy has every part. So while a tab has a copy of the page at its address, that page is not even drawn. Without one the drawn picture is taken as it is: a person still knows the page by it. Where less than a twentieth of it is anything but the colour of its middle (`drawnPictureShare`), as of a map or a game, the tab has none and its card shows the site. After a start nothing says whether a file is a copy.
- **A picture that is one flat colour is not kept** (`BlankPicture`): it is a page that had not been drawn, and the tab has none then. A picture that could not be taken leaves the one of before, and one of the same page that is still on its way. A tab that is left before its page was before the eyes loses it (`PageSlot.hasDrawn`), and its card shows the site.
- **A private picture is never a file.** `TabPictures` looks for none and writes none, and the writer itself refuses one. It goes with the private session, also when it was still being taken. The app makes no backup, the folder is in the cache, and a capture says nothing of itself in an error's text.
- **The number in the tab moves only once the picture can be had,** so who hears it needs no second try. `cached` answers on the main thread from memory; `picture` reads the file.
- **Memory holds 40 MB of them, and at least the last.** Those that wait for their files count too. The one that nobody asked for longest goes first, then the oldest that waits: its tab has no picture then, for its file would show the one of before. Short memory takes all but the one that is being written.
- **While a picture waits for its file nobody reads that file.** Who asks waits until it is written.
- **The files of tabs that no row names go some seconds after the start,** once the stored tabs are in, and only those older than the process.
- **The cover over a page that comes back shows its picture** (`PageArea`), as wide as the pane and from its upper edge. Without a page on its way there is the paper alone: a picture would be taken for a page that answers to no finger.

## 2026-12-31: The tab gallery

- **One view for each list.** Its context is dark whatever the phone's look is, and private views have a look of their own, so the other list is another `TabGalleryView` and not a repainted one.
- **It stands beside `BrowserScreen` in the window, over it,** because every change of mode makes a new screen. The new one comes in under the gallery.
- **Cards have no scrolled container.** Each stands at its place in the window by translation and scale, so a card that flies away stays in its place while the rest scrolls. A card swallows `requestLayout`: nothing in it
  has another size without the gallery saying so.
- **It fades in and out.** Behind the regular cards lies the page they came from, blurred and dimmed as on the iPhone: made once of the tab's own picture, at one pixel for 6 dp, and drawn large, so neither the opening
  nor a scroll blurs anything. Its numbers are measured on the iPhone (`galleryGroundBlur` and its neighbours). A tab without a picture has the page's paper there, dimmed the same. Behind private cards it is Coal.
- **A phone on its side shows the cascade, the largest ones the grid** (`galleryGridHeight`), as iOS's width classes give it. A window needs both the width and the height for the grid.
- **A card of the cascade is shorter than the page by the status bar,** as on the iPhone, which counts that bar in the page's covered top too (`pageTopInset`). The page's last lines are left out of its picture.
- **New Tab and Done stand at the bar's end from the start,** where they are beside the switch between Private and Tabs, so that nothing moves when it comes. The bar's two colours (`Frost.onPaper`) are those of the iPhone's glass in a picture.
- **A control of the bar fades where it stands,** and after 0.1 s the glass takes the width of what it holds and what comes fades in (`BarTurn`). A change that comes under a finger, and one where motion is reduced, is there at once.
- **A swipe up closes a card by the iPhone's numbers** (`CardSwipe`), measured in the card's own size. The direction is found after Android's own touch slop, and the card pays that way back over the next 12 dp.
- **While the old picture fades over new places the cards take no finger.** Where motion is reduced a tap would else close the tab that came under it. While cards slide, a tap counts where the card shows, as on the iPhone.
- **One touch does one thing,** however many fingers it has: no group of the gallery splits a touch.
- **TalkBack goes on with the next card after a close,** else with the one before, and with the empty list's button after the last. Android gives the focus to no neighbour by itself.
- **A held card's page is what stays bright,** and the row over it is dimmed with the rest. A card of the stack comes to the middle as its menu opens, and lies over the others until it is back. `HeldPlace`
  says how the page makes room for the menu: the menu alone never gives way while there is room for both.
- **The finger that held a card does nothing more:** it chooses no row, as on the iPhone, where going on with it takes the card along.
- **On its way out the gallery is a picture:** out of TalkBack's tree, and without actions, before the page gets its access back.
- **After the last card the window is at rest without a tab.** On the iPhone an empty tab of Plain's own stands there; the two look alike.
- **A long press on More opens the tabs menu.** New Private Tab, the closing rows and the second lines that name a gesture come with
  what they open.
- **A card shows its tab's picture** (`TabPictures`), and its site while there is none. It asks again only when the picture's number moves. Private cards count as a private page: from then on their window is not copied for a regular tab.
- **A private list hides the window from Recents as a private page does,** also over a regular page, by `RecentsPicture` and `PrivateCover`.

## 2026-12-31: Pages ask for the camera, the microphone, the location and for files

- **A question belongs to its page, and one shows at a time.** It stays as long as the page keeps its place in the window: behind another app, under the lock, in a split screen. On Android a turned or
  unfolded phone may make the window anew, and the question comes back in the next one.
- **Only what the person says is an answer, and it is kept for the site,** also when the page that asked is gone by then: that page gets a no. A question that ends without one is a no for this once, and
  nothing is remembered: its page went, broke off or gave its place to another tab, its tab closed, it could not be shown, or the person went Back, which leaves a dialog on Android without a choice.
- **That no is for all that the site has asked for by then,** in every window, also for a request that still reads the stored answers. Else the next question would open at once. What is allowed already
  stays allowed, and the site may ask again. Nothing more is asked, told or noted for these requests: no question of Android's and no line that something is off.
  A yes that was read before the person cleared the answers does not count there.
- **Where the phone's location is off, an allowed site may miss the line that says so once:** when another question of the site ends without an answer while its request still looks at the phone. The page gets a no either
  way, and the next request shows the line.
- **A request that looks only later gets what the site may by then.** Where the person has allowed the site after an end without an answer, a request from before that end is allowed too.
- **A request of a page that is not there yet counts from the moment when its page is.** An end before that is none for it, and at worst there is one more question.
- **"Open this link in another app?" that ends without the person is no Cancel,** and the page may ask again. Back is a Cancel there and no answer for a permission: a Cancel only keeps the page quiet until
  the person goes on, so that it cannot ask again at once, while a "Don't Allow" would be kept for the site.
- **The site stands in the message, never in the title.** Android cuts a title after a few lines, and a site that is cut can look like another one.
- **From another app a page gets only addresses that came with a grant to read in that very answer.** An address that Plain can read anyway, such as a file of its own, would hand a page what the person
  never chose.
- **The whole decision is asked again right before the page gets anything** (`SitePermissions.stillMay`): the site's answer for each thing and Android's. A question may stand open for long, and the person can take something back in another window meanwhile. Then the page gets a no.
- **A question goes to a page that is seen.** When its window leaves sight, a page of the same site that waits for the same answer, and is seen, asks in its place. That is no end: the one answer is for
  both pages, and so is an end without one. An answer that the person has given is never asked for again, also while it is still being written, and a page that read just before that reads again. Only when the answer cannot be written, as on a full disk, may such a page ask once more: nothing knows of the answer then.
- **One tap answers for both pages of a site,** also for the one whose window is out of sight by then. A page is seen as long as its tab stands in front of its window.
- **A question that comes before its page waits for the page.** A page that asks as it loads is heard before the engine says that the page is there, and until then no name for the question is certain. It waits for the end of
  that load, not of one that began later, and is asked in the name of the page that stands there then. If that is another site or a page that failed, or the view or its process goes, the page hears no, and nothing is kept as a person's answer.
- **A file input that wants the camera at once asks Android alone.** No site is asked about: the person sees the picture that they take, and hands it over. Without the grant the picker opens.
- **"Location is off" is about the whole phone.** Plain's own page in the settings cannot change it, so the notice has no button, says where to go, and stays as long as an instruction. In Site Settings
  the row is dimmed and does nothing.
- **Android's answer waits for the window.** A window that is made anew under Android's question gets the answer before it has its page. So the page is told once the page is there again; if another tab
  is there instead, it is a no for this once.
- **A window has one place for what another app answers.** The answer names no request, so a second request meanwhile gets nothing, and the answer to one that was withdrawn is dropped. The place is free
  again when the window is in front without an answer, for an app may never give one.
- **The camera's right to the picture ends with its answer,** and the file is known for its removal before it is made.

## 2026-12-31: The button of a page that did not load says Reload

- **Every failed page and Did You Mean say Reload,** also when Plain may use the local network by now. "Try Again" stays where no page failed: an engine that did not start, a saved copy.

## 2026-12-31: What pages say and ask stands in dialogs

- **The site stands whole above a page's words, in a line of Plain's own.** A dialog's own title is cut after a few lines, and a message scrolls away. The words of the page are never in the place of the site.
- **A frame without a site, such as `data:`, speaks as the page around it.** The person knows that address from the address bar. A page without a site speaks as the one that opened it, else as what the
  address bar shows. A question without a name could pass for one of Plain's own.
- **A question belongs to the tab, and a window only shows it.** Another size of the text, another language or a new Activity shows it again with what was typed. That stays in memory alone, with the
  question: never in Android's saved state. A window that ends for good answers at once, as one that nobody is there for.
- **A page that is wanted in another window ends an open message as Cancel.** All pages of a profile share one process, and while a message waits none of them loads or answers (measured on Android 17).
- **At most 10,000 letters of a page go into a dialog** or into what another app is asked. More would hold up the screen, or be too much for Android to carry.
- **A tap beside a dialog does nothing.** It is easily made while a page scrolls, and it would answer. Back is the answer of one who was not asked: no, nothing typed, no sign-in.
- **"Open this link in another app?" names no app.** Any app may take a scheme, so a name would be a promise about who opens. It waits in the same line as the page's other questions: one at a time.
  When nobody can answer any more, a window that was opened for this link alone closes.
- **AutoFill is told the server's address with the fields of a sign-in,** so that it offers what belongs to that server and not a password of Plain's own. In a private tab it is told nothing, and the keyboard
  is asked not to learn.

## 2026-12-31: Plain as the default browser (P3-34, part 1)

- **Android's own question, and its list of default apps where it shows none.** The question's result is only yes or not yes. From the second time on it offers "Don't ask again", and with that ticked Android answers no at once and shows nothing. A question that
  shows takes the window's focus, so a no without a loss of focus opens the list (`QuestionWatch`, for all of Android's questions). So does a no within 300 ms (`androidQuestionShortest`): nobody answers so fast, and a silent answer can take the focus for a moment. A phone that cannot ask at all opens it at once. Nothing of it is remembered.
- **The role is read again whenever a window is used again and after each answer,** off the main thread (`DefaultBrowser`): Android tells nobody that it changed.
- **Android's list lies in Plain's own task,** so Back leads to Plain.
- **The reminder is a row in the empty field** (`ReminderRow`): after one day, again 14 days after the first one has ended, then every 30 days, in days of the calendar (`DefaultBrowserAsks`). It stands in an empty regular tab and in the
  search that a start opens, never in private and never in a field opened from a page. Its dates are the app's, for every window and profile, in a small file that Clear History and Data leaves (`StoredBrowserAsks`). Without that file the days begin; one that
  cannot be read whole is written anew with the longest wait, so that no ask comes sooner than its dates said. What cannot be written is kept for the next change and for the next window that leaves.
  The last two words of its sentence are drawn with a no-break space between them, so no short word is left alone on the last line.
- **The row is decided as the field opens and from then on only taken away,** so that none comes under a finger. A start that opens the search reads the dates, and the role where they allow the reminder, on a thread
  of its own. Neither the first frame nor the picture in it waits for that: what is read later shows at the next opening.
- **An ask ends with its Close, with Android's question or list before the person, or after the last day on which it was seen,** and its row leaves every window. A question that reached nobody ends nothing, and neither does the one that Settings asks. A day counts when more than half of the row was in sight for a second
  without a break: in a window in use, in a search that stands open, with nothing over it. While Plain is the default the asks begin anew.
- **The answer stands in the same row, which is as tall with it,** until something is typed or the field closes. It belongs to the window and outlives its Activity: a turn, an unfolding or another size of text may come while the question stands. A no takes the row away without a word.

## 2026-12-31: The clock over a page (SH-163)

- **The strip under the status bar belongs to the page:** it has the page's own ground (`PageState.ground`), so a dark page has a dark strip in a light Plain. Before a tab's first page has told its ground, and where Plain says something in a page's place, the window's ground is there. Between two pages of one tab it stays as it is.
- **The signs of the status bar follow what is seen behind them** (`BrowserScreen.signsChanged`): light below the white of `darkGroundWhite`, else dark, also in a private window. The dimming of a sheet and of the open address field counts as strong as it is in that frame, also under a finger: they turn where the ground behind them does. The navigation bar stands on the window's ground and follows its look.
- The page begins under the strip and does not pass through it: a header in another colour than the page's ground ends there.
- **A sheet dims the page as the iPhone's system does** (`Palette.sheetDim`): black, 0.20 by day and 0.48 at night, measured in pictures of the page sheet and of a large one, the same with higher contrast. In a private window it goes by the phone's day or night, not by the window's dark look (`Look.ofPhone`). It is whole where the sheet rests, and follows the sheet on its way. The address field alone has `Palette.sheetScrim`, the iPhone's own colour for it. The signs of the status bar count each of the two as what it is.

## 2027-01-01: The picture of the start

- **Android's own picture of the start is bare paper,** by day or at night as chosen in Plain's Appearance, which Android keeps. The iPhone's launch screen has the mark pressed into it. Android cuts a picture there to the icon's shape inside 192 dp, and in a circle the stem's foot is outside: also faded out before that edge, the mark looked cut off.
- **Plain fades it off in 0.15 s** (`fadeStartPicture`). Android hands it over after the window's first frame, and touches go through it to the window. Under the launch animation it is off before the paper layer comes, which lies over the whole window: handed over late, it fades in the time that is left. With animations off it is gone at once. A start by a link looks the same.

## 2027-01-01: Settings (P3-40)

- **The chosen look is Android's to keep** (`setApplicationNightMode`), so the splash and the first frame of the next launch have it before Plain has read anything. Each process tells it once again what the
  settings say, for they are the ones that count.
- **Words wait for the engine that was chosen,** however slow the settings are to read: a search in the first moment of a cold start would otherwise go to Plain's own. Only a read that failed leaves them to
  that one. They belong to the tab where they were entered and to its mode, and are dropped when it is closed; the next thing that is entered takes their place until they load (`Entered`). An address waits for nothing.
- **Nothing can be chosen before the settings are read,** and the rows are faint until then. A choice counts in the whole app at the tap (`SettingsStore.current`): in every window,
  and for the next search. It is written after the ones before it. One that cannot be saved goes back to what is stored, and the window where it was made says so.
- **What was typed as an engine's address waits in the field while the sheet is open,** as on the iPhone, and is written nowhere.
- **"Set as Default Browser" stands there only while Plain can be chosen and is not** (`BrowserRole.Open`), and leaves as soon as Android says that Plain has the role.
- **Large text grows as the phone has it.** Android enlarges large letters less than small ones: at 200 % a row's 17 sp are 29 dp, its footer's 13 are 25. The person chose that in the phone, so Plain adds
  nothing to it, and the iPhone's sizes above that have no counterpart.
- **A part that is not built has no row.**
- **One Clear History and Data for the whole app:** it goes on without its sheet and its window, and the Settings of every window shows that it runs. It clears what all windows share, so none of them can start
  a second one meanwhile. That something is left is said once and in one window: the one that started it, or the next Settings if that one has gone (`ClearModel`). With one window it is as on the iPhone.

## 2027-01-01: Page appearance (7.14)

- **The script is the iPhone's, and most pages never start with it.** WebView runs a start script in every page that an address rule names. So the rules name the sites that were chosen, and a default for all sites names every page. A page without a choice gets the script once, after its load and while nobody touches it, only to say whether it could be converted. Rules hold for the page itself: a frame gets the script from its page, when it is of the same origin and asks.
- **A rule names a host without a port.** A chosen site on another port, or whose name no rule can take, gets the script as its page begins.
- **A choice that changes rebuilds nothing.** The colours that a page is asked for follow the view's context, which is changed in place, so forms, films and the place on the page stay. A page that is kept for Back hears the newest choice when it returns.
- **The page changes at the tap, while the menu is still leaving,** as on the iPhone, under a picture of itself that then fades. The page is drawn for it once more by a renderer of its own, without what lies over it: a copy of the window would have the menu in it. If no picture comes in time, or the page moved meanwhile, it changes without a fade.
- **The choices are read before the first page**, beside the content blocker's. The suggestion is offered only once the settings and its own notes are read.

## 2027-01-01: Uploads to Google Play come from GitHub

- **As on the iPhone:** a push to `dev` gives a test build, a run on `release/<version>` a draft in the store after the owner's approval. `development.md`, "Google Play", has the whole way.
- **The build and the key are in two jobs.** Gradle, its plugins and the crates run where there is no secret and no way to Google; the job with both looks into the bundle again with its own checkout, signs and uploads it.
- **The uploader is ours,** with Python's standard library: the few calls are less to read than an action or a plugin that would hold the key and the token.
- **Google is asked not to review and not to cancel a review** (`changesNotSentForReview`, `ERROR_IF_IN_REVIEW`). By its default a commit takes the changes that are in review back and sends everything anew. Where Google Play refuses the first word the run stops: no switch sends a release that may be reviewed.
- **Two service accounts,** because Google Play's permission for a production draft is also the one to roll it out.
- **The number comes before the build and is asked from no store:** the job that builds has no way to Google. Time and the tags make it rise, and the highest number of all tracks at Google Play is compared right before the upload. A build there without its tag stops every other one: the tags are all we know of what people have.
- **The lint of the workflow is the sum of the file,** not a reader of YAML or a list of lines: each of those could be led around. A change has to be read again, and that is all a lint here can ask for.

## 2027-01-01: Dictation in the search field (SH-016)

- **Speech stays on the phone.** Plain uses `createOnDeviceSpeechRecognizer` alone. The other creator with `EXTRA_PREFER_OFFLINE` only wishes for that. A phone without a recogniser of its own, or whose recogniser
  does not know Plain's language, has no microphone in the field. The call is marked as deprecated for an Android after 17; once a target needs another one, it must give the same promise.
- **The recogniser says what it can do, and nothing else does.** It is made and asked after the window's first frame, as the field opens and closes and as Plain comes back, until the language is there. A recogniser that does not
  answer within 2 s (`dictationAnswerWait`) counts as one that may work: the tap shows it.
- **A language that is missing is downloaded with the first tap,** and no question comes with it: Android's question for the microphone comes with the first tap that can listen. A download may end without a word, so the
  microphone never waits for its end: each look asks the phone again. One download of a language runs for all windows, and one that says nothing for 2 min (`dictationDownloadWait`) is given up.
- **No open microphone without a stop button in sight:** a search that is pulled down, a sheet, a menu, a page's question and the private cover end it. Nor does one stay open while the person uses another window, though Plain is still seen. The shade
  ends nothing. Android's question comes before anything listens, and an Allow listens once the window is back from it.
- **An installed language of another region is taken before a download of the exact one.**
- **Plain's clock ends it, not the recogniser's.** A recogniser ends after a pause and another one goes on, with the words kept (`DictationTranscript`). Two in a row that last no time end it.
- **Each start has a recogniser of its own.** Android gives a late call of the session before to whatever listener the recogniser has by then, so the same one started again could hear old words as new.
- **What a recogniser marks as over stays.** Android gives no times with its words, and a segment that begins with the words of the one before may be new speech: a word shown twice can be deleted.
- **A call ends it.** Android gives an app silence while a call has the microphone, and no error; Plain sees the call by the audio mode. Another app that takes the microphone is not seen, and ends in the 8 s and the 30 s.
- **Other sound goes low while Plain listens,** and not for a tap during a call. That it is taken from Plain ends nothing: the recogniser may ask for it itself.
- **Leaving Plain ends it,** since Plain may play sound unseen. Android's question does not: an Allow listens at once, in the field that opens again if it closed.
- **A question belongs to the tap that asked.** Once that tap is over, its question does not come and its answer opens nothing. What is typed after an Allow stays: from the window's return on, it ends the tap.
