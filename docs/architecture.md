# Architecture

Modules, layers and owners. Every module, with what it may use, is a row of `gradle/modules.tsv`.

## The plan

Android was planned on paper before it was built. The plan, the inventory of the iPhone app's features, the reviews and the records of measurements are working
papers of the maintainers and are not published. What holds today is in these docs and in the code. Comments and docs still name the papers, as a short mark of where a rule comes from:

| Mark | Points to |
|---|---|
| "plan 01, 2.3", `docs/plan/02, 2.5` | a section of the plan: 01 platform, 02 web engine, 03 shell and feel, 04 data and accounts, 05 Messages, 06 delivery |
| `SH-`, `FE-`, `TD-`, `WE-`, `DA-`, `MS-`, `SV-`, `AP-` with a number | a feature in the inventory |
| `OQ-` with a number, `SP-` with a number, gate `G1` | a question that was open, a trial build before the real one, a point where the work was judged |
| "step 7.6", F0.2, C5.1, M5.2 and the like | a step of the building |
| `docs/research/…`, `docs/reviews/…`, `docs/inventory/…` | a record |

A commit that a doc names by its first signs alone may be of the time before this repository was public, and then it is not in it. `docs/…` "of iOS" or "of the iPhone" is in the
[iPhone repo](https://github.com/theabecaster/plainbrowser), and so is the server.

## Built today

- `build-logic/`: the convention plugins `plain.*`, the dependency, licence and source checks (step F0.2).
- `gradle/`: the version catalog and the allowed dependencies (`development.md`).
- `scripts/check.sh --lint`.
- `:core:browser-core`: the values of `FixedChoices` (C1.1).
- `:core:signposts` and its half in `:platform:android` (F5.1), below.
- `:core:messages-core`: Messages' bytes, strict JSON, ids and text rules (M2.1), keys, device lists, prekeys and the trust rule (M2.2), envelopes, their sealing and the checks of their opening, also from a push (M2.3), and every body, read and written (M2.4), pure Kotlin with Bouncy Castle.
- `:engine:messages-android`: `PhoneCharacters`, the phone's own tables of emoji and characters for the rules above (M2.1).
- `:core:http`: the factory, the rules of the nine clients and the clients themselves (C5.1, C5.2), below.

## Modules (come with step F0.3)

One Gradle module for each target of the iOS package. A JVM module has no Android SDK, so it cannot break the layer rule.

```
:app                      thin: application, activities, manifest, AppServices
  :ui:*                   shell, tab-gallery, feature:*, design-system, design-system-compose, scanner, soundtrack, widget
  :engine:*               web, web-webview, content-blocking, reader, listen, messages, nearby, sync and more
  :core:storage           database (JVM)
    :core:sqlite          Plain's SQLite layer (JVM, with :core:sqlite-native)
      :core:browser-core  rules, models, TabStore, FixedChoices, ControlRules (JVM)
:core:shared, :core:signposts, :core:http      leaves
:platform:android, :platform:strings           Android bindings, Plain's words
:google:*                 the only modules with closed Google code
:testing:*, :uitests, :benchmark, :baselineprofile
```

## Layers and owners (the same rules as `AGENTS.md`)

- `ui` uses `engine`, which uses `:core:storage`, then `:core:sqlite`, then `:core:browser-core`. Never upward.
- An `-android` edge module implements the seams of its JVM engine module. Only `:app` and tests depend on it.
- Only `:engine:web-webview` names the engine, Android's System WebView (gate G1, 2026-12-28). `:engine:web` is what the rest of the app knows of it.
- No Compose in `:ui:shell`, `:ui:tab-gallery`, `:ui:design-system`, `:core:*` or `:engine:*`.
- `TabStore` owns tabs. `EnginePool` owns every engine view. `WindowRegistry` knows which window is live.
- The main thread is for UI only (plan 01, 2.3).
- HTTP clients come from `PlainHttp` in `:core:http` alone (plan 01, 2.5, "The HTTP clients").

## Databases (C2.3)

- **`Databases` opens every one.** The app has a single instance. `main()` is the main database, `database(profile)` that of a profile, which opens when it
  is used. `remove(profile)` deletes one, `releaseMemory()` frees what is open. Nothing here blocks the caller or needs the main thread.
- **`AppDatabase` holds the one writer and the readers.** Its features are extensions inside `:core:storage`; no other module writes SQL for it.
- **Before a file is opened** come `TestIsolation.prepare()`, the `RestoreGate`, and `storeFolder(context)`, in that order and off the main thread.
- **What must not be lost is written through `KeptBatches`:** `add` a change from any thread, `flush()` when the app leaves the front, `after { }` for work between the batches, a delete
  above all: it names the waiting changes that go with it. A batch that failed is kept and goes first.
- **What is read at launch is read through `LaunchRead`.** Its block throws when the read failed and leaves the store unloaded. `run` says whether it worked. An unloaded store writes at
  most single keys the person chose, never its whole state.
- **`AppTabs` holds the tabs of every window,** stored or not, on the main thread. The shell tells it `claim`, `destroyed`, `launching`, `look`, `load` at each return to the front and `flush` on
  leaving. `store` is another object once the session is in: `onLoaded` says so. Only `TabSessionWriter` writes tabs, their marks and tasks, and `TabPosts` (a tab's post and chat) goes through it.
- **History has one writer, `AppDatabase.history`.** Visits, titles, picks and trackers are told to it on any thread, never from a private tab. `addressBarCandidates(text)` is the address bar's one read.
- **`SettingsStore`, `SiteChoices` and `ClearGeneration`** are one each for the app. No page loads before `SiteChoices.load()` has returned.
- **At a start** `BrowsingDataClearer.finishAtStart()` comes before the first page loads. `Databases.maintainDaily()` is called once: the main database, and each
  profile's once it opens, then gets its daily upkeep 20 s later, at most once in a process. It opens no file: a profile's that rests by then gets its turn at the next opening. A profile that is being deleted gets none.
- **A name in the table `setting`** is a `SettingKey`, a table has a line in `BrowsingDataTables`, and data outside the databases that a clear must take is a parameter of `ClearedElsewhere`.
- **The secrets of Messages are in `SealedSecrets`,** one file each, sealed by the Keystore itself under a key for the device or one for the account. `KeyCustody` (`:engine:messages`) has the rules, `KeyBackup` is Block Store (`:google:credentials`).
  The answers are present, absent, unavailable and lost, and only absent and lost ever lead to a new key (plan 04, D3; 05, 2.3).
- **What only this phone may read is in `SealedFiles`,** one folder for each kind of file, under a key of the Keystore (`WrappingKeys`, on a phone `KeystoreKeys`). Reading gives one of
  five answers, and only "absent" and "lost" let a caller write as if nothing had been there.
- **`PrivateTabsFiles` alone says which stored private tabs there are.** Its rows go into the transaction of the session (`TabSessionWriter.privateRows`), and that is the only moment of a close, a join or a save. Files never
  change. `AppTabs` tells it what the person did, before the store does it.
- **A commit that must survive a loss of power** is `DatabaseWriter.writeDurably`. Use it only where something is deleted or promised on the strength of it.
- **Private tabs:** `PrivateTabsKeeper` joins `AppTabs`, `PrivateTabsFiles` and `PrivateLock`. It is made right after `AppTabs`, and `watch(store)` is called in `onLoaded`. Every way that
  closes all private tabs at once is `AppTabs.closeAllPrivateTabs`.
- **`PrivateLock` alone says whether private tabs may be seen.** The shell tells it `appLeft`, `appReturns` and which windows show them, and draws its cover from `isLocked` and `onChange`.
- **A regular tab's list, place and page storage** go to `TabStateFiles.save` with the clear generation that was current when the engine gave them.
- **A new migration** goes at the end of `registerMigrations`: `v22.…` for a copy of the iPhone's, `android.…` for one of our own. `Baseline.kt` never changes.

## HTTP (C5.1, C5.2)

- **`PlainHttp.api(server, name)` gives a `PlainApi`:** `send(call)` for a whole answer, `stream(call) { it.line() }` for the event stream. The engine sees that
  interface and can script it in its tests. Making one costs nothing; the first call builds the library's client, off the main thread. The account's session makes one, shares it and closes it at sign-out.
- **Every status is an answer. No usable answer is an `HttpFailure`** with its kind. Nothing is tried again in this layer. Cancelling the caller ends its call and no other.
- **A new client:** its row in `ClientRules`, its marker in `ClientMarkers.kt`, its owners in `gradle/http-clients.tsv`, its member in `PlainHttp`. Redirects go through `RedirectRunner`. What fetches for a tab asks a `GroupedClient`
  for the tab's group.
- **The other eight** are interfaces too, in `WebClients.kt` (`LinkPreviews`, `EmbedChecks`, `WebContent`, `Favicons`, `SuggestionLoader`) and `ServerClients.kt` (`PlainTransfer`, `CommentsReads`,
  `Reports`). Each call of `PlainHttp` makes a new one, so its owner keeps it. A rule of another module comes in as a function: `LinkFetchRules` for a card, the platform's rule for an embed.
- **`EmbedChecks`, `WebContent` and `Favicons` take a `ClientGroup`.** The engine makes the ids, a new one for each private session, and calls `close(group)` on each of the three when the last private tab closes and when a profile is deleted; the group is then over for good. `SuggestionLoader` is one for each profile, and `:app` closes it.
- **The network log** starts with `-PlainNetLog <part>` in the `traffic` build and nowhere else: `adb logcat -s PlainNet`. A name that the phone's DNS is asked for goes through no client, so `lookupOfBuild` writes its line.
- **The app's server is `plainServer()`,** which has one body in `app/src/testServer` (reads `-PlainTestServer`) and one in `app/src/ownServer`.

## The store of Messages (M5.2)

- **`StoreFolder` owns the folder and `session.json`,** and there is one object of it. `facts` says what a start finds, and changes nothing. `settle` at each start, then `signedIn` or `signIn`: both give the `SignIn` that every later call takes. `open` is for an enrolled device, `beginEnrollment`, `enrollment`, `openToEnroll` and `endEnrollment` are for a new one, `update` changes the session and `signOut` takes everything. Nothing takes the store alone.
- **The order of locks** is the folder's gate, then those of the secrets. The folder calls `SessionSecrets` inside the gate, and none of its functions may ask the folder for anything: that throws. Nothing that waits for the network runs there.
- **`NotEnrolled` always means the same:** ask `enrollment` for one to go on with, and without it begin one, which makes a new key. No caller says which key the store has to have: the session names it. What must outlive Sign Out never lies in the folder.
- **Work reaches the database through the `AccountStore` that `open` gives,** never through `MessagesStore`. It throws `StoreRetired` once the session is over.
- **A write that removes a person's text is `Write.WIPING`.** Everything else is `LASTING`, unless its loss cannot be seen; a new `LIGHT` write needs a line in docs/decisions.md, M5.2.
- **A new migration** goes at the end of `registerStoreMigrations`. `StoreBaseline.kt` never changes.
- **`RowLedger` and `CountdownLines` are used inside one transaction,** in the order that their comments say, with the lock of the row's tag held around it.
- **What the disk may refuse and a person must not lose** goes through `OwedWrites`.
- **Rows of the queue go through `QueueDrain` alone.** A row's `RowWork.store` writes with the `Database` of its batch and opens no transaction of its own. What needs the server is an `Errand` that it returns, what only tells of the result is `QueueBatch.afterwards`, and it sets `wipes` when it removed words (`StoreLedger.hasRemoved`).
- **What an envelope does to a conversation goes through `StoreLedger`,** in the order of the queue. Its rules are those of the shipped iPhone; `ShippedLedger` in its tests says them a second time, so a rule changes in both.

## Marks and guards (F5.1)

- **`Signposter` marks what a person waits for, under a name of `Signposts`.** `begin` gives an `Interval`, `end` wants it back, from any thread;
  `event` is one moment; `interval { }` is a block. A detail is an enum's constant. `OpenIntervals` is for an end that may never come.
- **`installSignposts()`** is the first line of each process of the app; marks before it are lost. **`installDebugGuards()`** comes with it, on the main thread.
- **An entry point that can block calls `MainThreadGuard.check()` first.** A failed write goes to `WriteFailures.note(WriteSites.place, error)`; a new place is added to that list. A failed read at launch goes to `ReadFailures.note(ReadSites.place, error)`.
- **Debug builds only:** StrictMode ends the app at disk or network work on the main thread, the guard at a blocking entry point, `CheckedSink`
  at a second end or one under another name. `IdleProbe` says what still draws. Other builds have an empty function in the same place.

## The app's shell (A1.1 to A1.3)

- **A new permission, component, query or initializer gets a row in `gradle/manifest.tsv`** with the step that brings it, in the same change.
- **`AppServices` is the one place where services are made.** `core()` is for everyone, `browser()` for a window after its first frame. `PlainApplication` holds it and opens nothing.
- **What differs between the editions is in `Edition.kt`,** one in `app/src/full` and one in `app/src/browser`, with the same names.
- **Every receiver of ours extends `HeldReceiver`** (the lint `sourceRules` checks it): `onReceive` is closed, so nothing of it runs on the main thread. What it cannot finish it hands to a
  work through `OwedQueue`.
- **What must survive the end of the process is a record in the store.** A work only wakes Plain up; `OwedWork.scan` finds what no work knows of.
- **One `BrowserActivity` is one window, and it owns nothing that must outlive it.** `WindowRegistry` (from `AppServices.windows`, main thread) says which window an Activity is and which windows are open, and is the one that calls `AppTabs`. Its `store` is another object once the stored tabs are in: ask for it each time. `WindowMemory`
  holds what a window shows and no store holds. `WindowState` alone writes what Android keeps of it: of a private window the id and the word "private".
- **Tabs reach a screen as flows from `TabFlows`,** the one adapter over `TabStore`. A View follows one with `whileStarted`. A model of a screen, which names nothing of Android, follows its store itself from `load()` to `close()`.
- **Compose stands in `PlainComposeHost`,** after the window's first frame, and its dialogs and popups in `PlainDialog` and `PlainPopup`. `sourceRules` checks this and the two rules above it.
- **`SystemAccess` answers whether Plain may use the camera, the microphone, location, the network and dictation;** `-PlainSystemAccess` scripts it in a debug build.

## Where to read more

| Topic | Place |
|---|---|
| What was chosen and why | `decisions.md` |
| Commands, flavors, build types, signing | `development.md` |
| Tests | `testing.md` |
| How a feature is ported, reading the iPhone app | `porting.md` |
| The bytes of Messages, the server's answers | `contract/docs/`, `contract/vectors/` |
