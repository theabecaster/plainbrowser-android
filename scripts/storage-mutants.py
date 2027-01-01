#!/usr/bin/env python3
"""Breaks the rules of the databases one by one, in a copy, and checks that the tests of their module notice each: :core:storage, and what
its rules need of :core:sqlite, :core:browser-core and :core:signposts.

scripts/storage-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

BASE, INDEX, NEXT, FLAGS, OPEN, ALL, MEMORY = (
    "Baseline.kt", "HistorySearchIndex.kt", "Migrations.kt", "SyncFlags.kt", "AppDatabase.kt", "Databases.kt", "MemoryRelease.kt")
READ, KEPT, DBFILE, UPKEEP, PICKS = "LaunchRead.kt", "KeptBatches.kt", "DatabaseFile.kt", "Maintenance.kt", "InputHistory.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    # The schema
    ("a column has another type", BASE, '"copyLength" INTEGER', '"copyLength" TEXT'),
    ("an index is missing", BASE, "tables() + searchTables() + indexes() + triggers()", "tables() + searchTables() + indexes().drop(1) + triggers()"),
    ("a trigger is missing", BASE, "tables() + searchTables() + indexes() + triggers()", "tables() + searchTables() + indexes() + triggers().dropLast(1)"),
    ("an iPhone migration does not count as done", BASE, "for (migration in iosMigrations) db", "for (migration in iosMigrations.dropLast(1)) db"),
    ("a step of the frecency is another", INDEX, '"67108864.0"', '"6.7108864E7"'),
    ("the first word has other ends", INDEX, "HistoryQuery.LEAD_ENDS.map", "HistoryQuery.LEAD_ENDS.drop(1).map"),
    ("an Android table is missing", NEXT, 'db.execute("""CREATE TABLE "androidWindowWithoutTask" ("windowID" TEXT PRIMARY KEY NOT NULL)""")', ""),
    ("a tab has two posts", NEXT, '"tabID" TEXT NOT NULL UNIQUE,', '"tabID" TEXT NOT NULL,'),
    ("Android's tables come first", NEXT, '    register("android.baseline.v21", ::createBaseline)\n    register("android.1.tables", ::createAndroidTables)',
     '    register("android.1.tables", ::createAndroidTables)\n    register("android.baseline.v21", ::createBaseline)'),
    ("every database marks changes for sync", FLAGS, "{ isTracking }", "{ true }"),
    ("no database marks changes for sync", FLAGS, "{ isTracking }", "{ false }"),
    # Opening
    ("the gate is not asked", ALL, "        gate.pass()\n", ""),
    ("the gate is asked after the folder", ALL, "        gate.pass()\n", "        check(folder().path.isNotEmpty())\n        gate.pass()\n"),
    ("the folder is asked for on the caller's thread", ALL, "private suspend fun place(of: (File) -> File): File = withContext(Dispatchers.IO) {",
     "private suspend fun place(of: (File) -> File): File = withContext(Dispatchers.Unconfined) {"),
    ("an isolated run opens any folder", ALL, ".also(TestIsolation::requireInside)", ""),
    ("the library waits for the first connection", ALL, "            loadLibrary()\n", ""),
    ("the library loads after the opening began", ALL, "            loadLibrary()\n            scope.async { openMain() }.also { opening = it }", "            scope.async { openMain() }.also { opening = it }.also { it.invokeOnCompletion { loadLibrary() } }"),
    ("each caller opens a database", ALL, "opening ?: run {", "run {"),
    ("a failed start is final", ALL, "synchronized(lock) { opening = null }", ""),
    ("the first caller takes the opening along", ALL, "    }.await()\n", "    }.let { work -> try { work.await() } catch (error: kotlinx.coroutines.CancellationException) { work.cancel(); throw error } }\n"),
    ("Personal has a database of its own", ALL, "if (profile == Profile.defaultID) return main()", ""),
    ("a profile's folder has small letters", ALL, '"Profiles").resolve(profile.iosText)', '"Profiles").resolve(profile.toString())'),
    ("the main database has another name", ALL, 'const val FILE = "plain.sqlite"', 'const val FILE = "Plain.sqlite"'),
    ("the first open has no signpost", ALL, "Signposter.interval(Signposts.profileDataOpen) {", "run {"),
    # Deleting a profile
    ("a deleted profile opens again", ALL, "if (profile in removed) null else profiles", "profiles"),
    ("a deleted profile stays open", ALL, "            database?.close()\n", ""),
    ("a deletion can be cut short", ALL, "return withContext(NonCancellable) {", "return withContext(Dispatchers.Default) {"),
    ("Personal can be deleted", ALL, "require(profile != Profile.defaultID)", "require(true)"),
    ("only the file goes", ALL, "gone.deleteTree()", "gone.resolve(FILE).delete()"),
    ("a profile's linked folder is refused, not deleted", ALL, "place { profileFolder(it, profile).parentFile }.resolve(profile.iosText)", "place { profileFolder(it, profile) }"),
    ("a deletion goes through a link", ALL, "gone.deleteTree()", "gone.deleteRecursively()"),
    ("the iPhone's migrations are not known", OPEN, "::registerMigrations), iosMigrations)", "::registerMigrations), emptyList())"),
    # Daily upkeep
    ("upkeep begins unasked", ALL, "opened.add(profile) && isMaintained", "opened.add(profile)"),
    ("upkeep forgets what was open before", ALL, "            opened.toList()\n", "            emptyList<ProfileID>()\n"),
    ("a profile that opens later gets no upkeep", ALL, "onOpened = { hasOpened(profile) }", "onOpened = {}"),
    ("the main database gets no upkeep", ALL, "            hasOpened(Profile.defaultID)\n", ""),
    ("each opening asks for upkeep", ALL, "opened.add(profile) && isMaintained", "opened.add(profile).let { isMaintained }"),
    ("each start asks for upkeep", ALL, "            if (isMaintained) return\n", ""),
    ("upkeep runs beside a deletion", ALL, "profile !in removed && opened.add(profile)", "opened.add(profile)"),
    ("upkeep uses up the turn of one that rests", ALL, "                opened -= profile\n", "                if (profile == Profile.defaultID) opened -= profile\n"),
    ("upkeep opens one that rests, and keeps it open", OPEN, "if (writer is RestingDatabase) writer.whileOpen(work) else work(writer)", "work(writer)"),
    ("upkeep does not hear of a deletion", ALL, "isWanted = { synchronized(lock) { profile !in removed } }", "isWanted = { true }"),
    ("a deletion waits for the compaction", UPKEEP, '            proceed()\n            db.execute("VACUUM")', '            db.execute("VACUUM")'),
    ("a deletion waits for the look for old pages", UPKEEP, "        proceed()\n        return db.fetchAll", "        return db.fetchAll"),
    ("a deletion waits for the count of pages", UPKEEP, "    proceed()\n    val excess", "    val excess"),
    ("a deletion waits for the old pages", UPKEEP, "                proceed()\n                delete.execute", "                delete.execute"),
    ("a deletion waits for the ageing of picks", PICKS, "        proceed()\n        db.execute(\"UPDATE", "        db.execute(\"UPDATE"),
    ("a deletion waits for the faint picks", PICKS, "        proceed()\n        db.execute(\"DELETE", "        db.execute(\"DELETE"),
    ("a deletion waits for the icons", UPKEEP, "    proceed()\n    db.execute(\"DELETE FROM favicon", "    db.execute(\"DELETE FROM favicon"),
    ("a deletion waits for the blocked trackers", UPKEEP, "    proceed()\n    PrivacyReportRows", "    PrivacyReportRows"),
    ("a deletion waits for the search index", UPKEEP, "            proceed()\n            db.execute(\"INSERT", "            db.execute(\"INSERT"),
    ("a deletion is a failure of the upkeep", UPKEEP, "catch (_: NoLongerWanted) {", "catch (_: NoSuchElementException) {"),
    ("upkeep does not wait for the start", ALL, "            pause(FixedChoices.maintenanceLaunchDelay)\n", ""),
    ("upkeep that fails says nothing", UPKEEP, "if (!error.isClosedForGood) WriteFailures.note(WriteSites.storageDailyMaintenance, error)", ""),
    ("upkeep of a closed database is a failure", UPKEEP, "if (!error.isClosedForGood) WriteFailures.note(WriteSites.storageDailyMaintenance, error)", "WriteFailures.note(WriteSites.storageDailyMaintenance, error)"),
    # Memory
    ("the main database keeps its memory", ALL, "listOfNotNull(main) + profiles.values", "profiles.values.toList()"),
    ("the profiles keep their memory", ALL, "listOfNotNull(main) + profiles.values", "listOfNotNull(main)"),
    ("a burst is lost", MEMORY, "if (running != null) again = true else", "if (running == null)"),
    ("a burst never ends", MEMORY, "            again = false\n", ""),
    ("one failed release ends them all", MEMORY, "            synchronized(lock) { running = null }\n", ""),
    # A failed read
    ("a failed read is not tried again", READ, "if (failure != null && !failure.isClosedForGood) retry = scope.launch {", "if (false) retry = scope.launch {"),
    ("a read that worked is tried again", READ, "if (failure != null && !failure.isClosedForGood) retry = scope.launch {", "retry = scope.launch {"),
    ("a closed database is read for ever", READ, "failure != null && !failure.isClosedForGood", "failure != null"),
    ("a late retry reads", READ, "if (isActive) claim(read) else null", "if (isActive) claim(read) else claim(read).takeIf { true }"),
    ("every read says that it worked", READ, "attempt.worked = failure == null", "attempt.worked = true"),
    ("a read reads again without a rest", READ, "                pause()\n", ""),
    ("a failed read is not logged", READ, "if (failure != null) ReadFailures.note(site, failure)", ""),
    ("a cancelled read counts as done", READ, "catch (error: Exception) {", "catch (error: kotlinx.coroutines.CancellationException) { null } catch (error: Exception) {"),
    ("two loads read twice", READ, "return reading ?: Attempt()", "return Attempt()"),
    ("a store never reads a second time", READ, "            reading = null\n", ""),
    ("the retry stays beside a load", READ, "        retry?.cancel()\n", ""),
    ("a read runs on any thread", READ, "scope.launch(start = CoroutineStart.LAZY)", "scope.launch(kotlinx.coroutines.Dispatchers.Default, start = CoroutineStart.LAZY)"),
    ("a read that ends in the call blocks the next", READ, "scope.launch(start = CoroutineStart.LAZY)", "scope.launch"),
    ("a store that is gone logs its read's end", READ, "            currentCoroutineContext().ensureActive()\n", ""),
    # A failed write
    ("a failed batch is dropped", KEPT, "        kept = batch.changes\n", ""),
    ("a kept batch goes last", KEPT, "(if (newer.any(replaces)) kept.filterNot(replaces) else kept) + newer", "newer + (if (newer.any(replaces)) kept.filterNot(replaces) else kept)"),
    ("a kept batch is written twice", KEPT, "+ newer\n            kept = emptyList()\n", "+ newer\n"),
    ("a kept batch waits for a change", KEPT, "if (kept.isNotEmpty() && batches.last() === batch) retry = later(FixedChoices.storeWriteRetryDelay)", ""),
    ("a retry stands beside a waiting batch", KEPT, " && batches.last() === batch", ""),
    ("a late wait starts a batch", KEPT, "if (isActive) startBatch()", "startBatch()"),
    ("a timer with nothing left goes on", KEPT, "        if (buffer.isEmpty()) endTimer()\n", ""),
    ("a retry with nothing left goes on", KEPT, "        if (kept.isEmpty()) retry?.cancel()\n", ""),
    ("a delete gets its place later", KEPT, "operation: suspend () -> T): Deferred<T> = synchronized(lock) {\n        takeOut(removes)\n", "operation: suspend () -> T): Deferred<T> {\n        synchronized(lock) { takeOut(removes) }\n        Thread.sleep(2)\n        return begin(operation)\n    }\n\n    private fun <T> begin(operation: suspend () -> T): Deferred<T> = synchronized(lock) {\n"),
    ("a kept batch waits as long as a tab", KEPT, "later(FixedChoices.storeWriteRetryDelay)", "later(delay)"),
    ("a kept batch keeps its old retry", KEPT, "        retry?.cancel()\n        val batch", "        val batch"),
    ("a flush leaves the kept batch", KEPT, "if (buffer.isEmpty() && kept.isEmpty()) return", "if (buffer.isEmpty()) return"),
    ("a batch is tried once", KEPT, "for (attempt in 1..attempts) {", "for (attempt in attempts..attempts) {"),
    ("a batch is tried again at once", KEPT, "pause(FixedChoices.tabWriteRetryDelay)", ""),
    ("each try is logged", KEPT, "                if (attempt < attempts && !isLost) {", "                if (attempt < attempts && !isLost) {\n                    WriteFailures.note(site, error)"),
    ("a failed write is not logged", KEPT, "WriteFailures.note(site, error)", ""),
    ("batches do not wait for each other", KEPT, "            previous?.join()\n            write(batch)", "            write(batch)"),
    ("an operation does not wait for the batches", KEPT, "            previous?.join()\n            operation()", "            operation()"),
    ("a batch does not wait for an operation", KEPT, "}.also { last = it }\n    }\n", "}\n    }\n"),
    ("a delete leaves the buffer", KEPT, "        buffer.removeAll(removes)\n", ""),
    ("a delete leaves the kept batch", KEPT, "        kept = kept.filterNot(removes)\n", ""),
    ("a delete leaves the batches on their way", KEPT, "for (batch in batches) batch.changes = batch.changes.filterNot(removes)", ""),
    ("a try does not hear of a delete", KEPT, "        for (attempt in 1..attempts) {\n            val changes = synchronized(lock) { batch.changes }\n", "        val changes = synchronized(lock) { batch.changes }\n        for (attempt in 1..attempts) {\n"),
    ("an empty batch is written", KEPT, "            if (changes.isEmpty()) return\n", ""),
    ("the delay counts from the last change", KEPT, "else if (timer == null) timer = later(delay)", "else {\n            timer?.cancel()\n            timer = later(delay)\n        }"),
    ("a full buffer waits", KEPT, "if (buffer.size >= size) startBatch() else if", "if"),
    ("a flush leaves the timer", KEPT, "        timer?.cancel()\n", ""),
    ("there is one timer in all", KEPT, "        timer = null\n", ""),
    ("both sessions are written", KEPT, "        if (changes.any(replaces)) buffer.removeAll(replaces)\n", ""),
    ("a kept session is written before the newer one", KEPT, "(if (newer.any(replaces)) kept.filterNot(replaces) else kept) + newer", "kept + newer"),
    ("a closed database is asked for ever", KEPT, "if (!isLost) keep(batch)", "keep(batch)"),
    ("a closed database is tried three times", KEPT, "attempt < attempts && !isLost", "attempt < attempts"),
    ("a cancelled write is lost", KEPT, "catch (error: Exception) {", "catch (error: kotlinx.coroutines.CancellationException) { return } catch (error: Exception) {"),
    ("a flush returns before the write", KEPT, "        }?.join()\n", "        }?.start()\n"),
    ("a caller takes his operation along", KEPT, "startAfter(removes, operation).await()", "startAfter(removes, operation).let { work -> try { work.await() } catch (error: kotlinx.coroutines.CancellationException) { work.cancel(); throw error } }"),
]

SCHEMA, FILES = ["SchemaTests", "MigrationTests"], ["DatabasesTests", "DailyMaintenanceTests", "SchemaTests", "FilesTests", "MigrationTests"]
TESTS = {BASE: SCHEMA, INDEX: SCHEMA, NEXT: SCHEMA, FLAGS: FILES, OPEN: FILES, ALL: FILES, MEMORY: ["MemoryReleaseTests"], READ: ["LaunchReadTests"], KEPT: ["KeptBatchesTests"], UPKEEP: ["DailyMaintenanceTests"], PICKS: ["DailyMaintenanceTests"]}


RESTING, CONNECTION, EARLY, TREE, ISOLATION = "RestingDatabase.kt", "Connection.kt", "EarlyLoad.kt", "DeleteTree.kt", "TestIsolation.kt"
SQLITE = [
    ("a failed migration leaves the file open", DBFILE, "runCatching { close() }", "runCatching { }"),
    ("a log without its database is thrown away", DBFILE, "size(file) == 0L && size", "false && size"),
    ("only a missing database is refused", DBFILE, "size(file) == 0L && size", "!file.exists() && size"),
    ("an empty log is refused", DBFILE, 'size(File("${file.path}-wal")) > 0L', 'File("${file.path}-wal").exists()'),
    ("a newer version's database opens", DBFILE, "if (!isKnown) refuseNewer(db)", ""),
    ("the names that a baseline wrote down are not known", DBFILE, "(others + migrator.identifiers)", "migrator.identifiers"),
    ("the early load takes the loader's lock first", EARLY, "SQLiteNative.version()", "com.plainbrowser.core.sqlitenative.NativeLibraryLoader.load()"),
    ("a refused database gets its log written in", CONNECTION, 'if (role == ConnectionRole.WRITER && File("$path-wal").length() > 0L) SQLiteNative.keepLog(out[0])', ""),
    ("a release of memory opens a database", RESTING, "        } ?: return\n        try {\n            present.releaseMemory()", "        } ?: enter()\n        try {\n            present.releaseMemory()"),
    ("who does not count opens a database", RESTING, "{ database?.also { guests++ } } ?: return", "{ database?.also { guests++ } } ?: enter()"),
    ("a file closes under who does not count", RESTING, "            if (guests > 0) {\n", "            if (false) {\n"),
    ("a file stays open behind who does not count", RESTING, "if (guests == 0) overdue?.let", "if (false) overdue?.let"),
    ("a release of memory is no use", RESTING, "            database?.also { beginUse() }\n        } ?: return", "            database?.also { users++ }\n        } ?: return"),
    ("the end of an earlier idle time closes the file", RESTING, "            if (period != ends) return@withLock\n", "            if (users > 0) return@withLock\n"),
    ("an opening is told before the file is there", RESTING, "                    synchronized(lock) { database = it }\n                    onOpened()\n", "                    onOpened()\n                    synchronized(lock) { database = it }\n"),
    ("who does not count begins an idle time", RESTING, "{ database?.also { guests++ } } ?: return\n        try {\n            body(present)\n        } finally {\n", "{ database?.also { guests++; beginUse() } } ?: return\n        try {\n            body(present)\n        } finally {\n            leave()\n"),
]
BROWSER = [
    ("a log goes after its database", TREE, '.sortedByDescending { it.fileName.toString().endsWith("-wal") }', '.sortedBy { it.fileName.toString().endsWith("-wal") }'),
    ("the run's folder may be a link", ISOLATION, "if (Files.isSymbolicLink(place.toPath())) Files.delete(place.toPath())", ""),
    ("a reset goes through a link", ISOLATION, "folder.deleteTree()", "folder.deleteRecursively()"),
    ("a link is taken for a folder inside", ISOLATION, "path.toRealPath()", "path.toAbsolutePath().normalize()"),
]
FAILURES = "WriteFailures.kt"
SIGNPOSTS = [
    ("a failed read says what went wrong", FAILURES, 'log.write("read failed at ${site.text}: ${named(error)}", true)', 'log.write("read failed at ${site.text}: ${error.message}", true)'),
    ("a failed read passes for a cancelled one", FAILURES, 'log.write("read failed at ${site.text}: ${named(error)}", true)', 'log.write("read failed at ${site.text}: ${named(error)}", false)'),
    ("a failed write says what went wrong", FAILURES, "return \"${domain.text} ${coded?.code ?: 0}\"", "return error.message.orEmpty()"),
]
SETS = [
    (BREAKS, TESTS, "core/storage"),
    (SQLITE, {RESTING: ["RestingDatabaseTests"], CONNECTION: ["LifecycleTests"], EARLY: ["EarlyLoadTests"], DBFILE: ["DatabaseFileTests"]}, "core/sqlite"),
    (BROWSER, {TREE: ["DeleteTreeTests"], ISOLATION: ["TestIsolationTests"]}, "core/browser-core"),
    (SIGNPOSTS, {FAILURES: ["WriteFailuresTests"]}, "core/signposts"),
]
if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("storage-mutants", rules, tests, module=module) for rules, tests, module in chosen], default=1))
