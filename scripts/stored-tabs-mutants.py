#!/usr/bin/env python3
"""Breaks the rules of the stored tabs one by one, in a copy, and checks that the tests of their module notice each: the session writer, the
windows' marks and tasks, a tab's post and chat, and the join with a session that was read late.

scripts/stored-tabs-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

ROWS, TASKS, WRITER, ARCHIVE, POSTS, APP = "Tabs.kt", "WindowTasks.kt", "TabSessionWriter.kt", "TabArchive.kt", "TabPosts.kt", "AppTabs.kt"

# Name, file, the line as it is, the line broken.
STORAGE = [
    # Rows
    ("rows: the archive counts as open", ROWS, '''WHERE "isArchived" = ? ORDER BY "position"""", arguments(false)''', '''WHERE "isArchived" >= ? ORDER BY "position"""", arguments(false)'''),
    ("rows: the tabs come in any order", ROWS, '''= ? ORDER BY "position"""", arguments(false)''', '''= ? ORDER BY "id"""", arguments(false)'''),
    ("rows: a batch is torn", ROWS, "if (last?.id == row.batchID)", "if (last?.id == row.batchID && batches.isEmpty())"),
    ("rows: an old tab has no date", ROWS, "row.decodeOrNull(DatabaseType.instant, 10) ?: lastActiveAt", "row.decodeOrNull(DatabaseType.instant, 10) ?: Instant.fromEpochSeconds(0)"),
    ("rows: the archive of one profile is everybody's", ROWS, "if (profile == null) arguments(true) else arguments(true, profile.iosText)", "if (profile == null) arguments(true) else arguments(true, com.plainbrowser.core.browsercore.Profile.defaultID.iosText)"),
    # Tasks
    ("tasks: an older start counts", TASKS, "if (lines[0] != phoneStart) return emptyMap()", "if (lines[0].isEmpty()) return emptyMap()"),
    ("tasks: a damaged line is passed over", TASKS, "uuidOrNull(line.substringBefore(' ')) ?: return emptyMap()", "uuidOrNull(line.substringBefore(' ')) ?: continue"),
    ("tasks: a task has two windows", TASKS, " && it !in tasks.values }", " }"),
    ("tasks: a window has two tasks", TASKS, "if (tasks.put(window, task) != null) return emptyMap()", "tasks[window] = task"),
    ("tasks: a number below nothing counts", TASKS, "it >= 0 && ", ""),
    ("tasks: the last one stays when none is left", TASKS, "if (tasks.isEmpty()) SettingKey.WindowTasks.delete(db) else", "if (tasks.isEmpty()) Unit else"),
    # The writer
    ("writer: what a failed write left is taken for known", WRITER, "        written = null\n        if (rows == null", "        if (rows == null"),
    ("writer: nothing is compared", WRITER, "if (before == null || before[id] != row) TabRecord", "if (true) TabRecord"),
    ("writer: a closed tab stays", WRITER, "            deleteTabs(db, stored.filter { it !in open }, isArchived = false)\n", ""),
    ("writer: an old row is not known", WRITER, 'db.fetchAll("SELECT id FROM tab WHERE NOT isArchived") { it.text(0)!! }', "emptyList<String>()"),
    ("writer: a read does not count as written", WRITER, "            written = session\n            storedPrivate", "            storedPrivate"),
    ("writer: a read does not wait", WRITER, "suspend fun load(phoneStart: String): TabSession = queue.after {", "suspend fun load(phoneStart: String): TabSession = run {"),
    ("writer: one try", WRITER, "attempts = FixedChoices.tabWriteAttempts", "attempts = 1"),
    ("writer: every session is written", WRITER, "replaces = { it is Change.Tabs && it.change is TabChange.Session }", "replaces = { false }"),
    ("writer: a newer session replaces an archive", WRITER, "it is Change.Tabs && it.change is TabChange.Session }, pause", "it is Change.Tabs }, pause"),
    ("writer: an archived tab is still an open row", WRITER, "return written?.copy(tabs = written.tabs.filter { it.id !in archived })", "return written"),
    ("writer: the newest archived goes", WRITER, "ORDER BY archivedAt DESC LIMIT -1", "ORDER BY archivedAt LIMIT -1"),
    ("writer: a restored tab stays in the archive", WRITER, "is TabChange.Unarchive -> deleteTabs(db, change.ids.map { it.iosText }, isArchived = true)", "is TabChange.Unarchive -> Unit"),
    ("writer: the archive is never emptied", WRITER, '?: deleteArchived(db, "SELECT id FROM tab WHERE isArchived")', "?: Unit"),
    ("writer: old archived tabs stay", WRITER, "isArchived AND (archivedAt < ?", "isArchived AND (archivedAt < ? AND 0"),
    ("writer: a deleted profile takes every archive", WRITER, "isArchived AND profileID = ?", "isArchived AND profileID IS NOT ?"),
    ("writer: profiles stay as they were", WRITER, "if (old?.profiles != session.profiles) writeProfiles(session, db)", "if (old == null) writeProfiles(session, db)"),
    ("writer: a deleted profile stays", WRITER, 'db.execute("DELETE FROM profile WHERE id NOT IN (${questionMarks(ids.size)})", StatementArguments.of(ids))', ""),
    ("writer: a mark stays", WRITER, 'for (window in wereMarked - marked) db.execute("DELETE FROM androidWindowWithoutTask WHERE windowID = ?", arguments(window))', ""),
    ("writer: a mark is not written", WRITER, 'for (window in marked - wereMarked) db.execute("INSERT OR IGNORE INTO androidWindowWithoutTask VALUES (?)", arguments(window))', ""),
    ("writer: tasks stay as they were", WRITER, "if (old == null || tasks(old) != tasks(windows))", "if (old == null)"),
    ("writer: the closed stack is only added to", WRITER, "old != null && old.filter { it.id in keptIDs } == kept", "old != null"),
    ("writer: the closed stack is written anew each time", WRITER, "            if (isInOrder) {\n", "            if (isInOrder && false) {\n"),
    ("writer: rows of closed tabs stay", WRITER, "TabPosts.deleteOrphans(db)", "Unit"),
    ("writer: rows go before their tab came", WRITER, "if (batch.any { it is Change.Tabs && it.change is TabChange.Session })", "if (true)"),
    ("writer: an end is not written", WRITER, "TabPosts.delete(it, ended) }) + steps", "}) + steps"),
    # The archive's reads
    ("archive: a read does not write first", ARCHIVE, "): List<ArchivedTab> {\n    val pattern = ArchiveSearch.pattern(text) ?: return archivedTabs(profile, limit)\n    flush()", "): List<ArchivedTab> {\n    val pattern = ArchiveSearch.pattern(text) ?: return archivedTabs(profile, limit)"),
    ("archive: the oldest comes first", ARCHIVE, '''ORDER BY "archivedAt" DESC LIMIT $limit''', '''ORDER BY "archivedAt" LIMIT $limit'''),
    ("archive: open tabs are found", ARCHIVE, "MATCH ? AND tab.isArchived AND", "MATCH ? AND"),
    ("archive: every profile is searched", ARCHIVE, "(? IS NULL OR tab.profileID = ?)", "(? IS NULL OR tab.profileID IS NOT ? OR 1)"),
    ("archive: a closed tab is not named", ARCHIVE, "SELECT id FROM tab UNION SELECT id FROM closedTab", "SELECT id FROM tab"),
    ("archive: a count after a failed write counts", ARCHIVE, "        if (queue.holdsFailed) return@after null\n", ""),
    # Posts
    ("posts: a private tab has one", POSTS, "        if (isPrivate) return\n", ""),
    ("posts: there is no limit", POSTS, "ORDER BY number DESC LIMIT 1 OFFSET ?", "ORDER BY number DESC LIMIT 1 OFFSET 9 * ?"),
    ("posts: one noted again stays the oldest", POSTS, '"INSERT OR REPLACE INTO androidPostFrame (tabID, post, showsPost) VALUES (?, ?, ?)"', '"INSERT INTO androidPostFrame (tabID, post, showsPost) VALUES (?, ?, ?) ON CONFLICT(tabID) DO UPDATE SET post = excluded.post, showsPost = excluded.showsPost"'),
    ("posts: one that is gone stays", POSTS, 'if (post == null) return@noteIn db.execute("DELETE FROM androidPostFrame WHERE tabID = ?", arguments(tab.iosText))', "if (post == null) return@noteIn"),
    ("posts: what is stored wins", POSTS, "stored.filter { it.first !in noted } + noted.mapNotNull { (tab, value) -> value?.let { tab to it } }", "noted.mapNotNull { (tab, value) -> value?.let { tab to it } } + stored"),
    ("posts: 200 chats are too many", POSTS, "if (stored.size > FixedChoices.tabPostLimit)", "if (stored.size >= FixedChoices.tabPostLimit)"),
    ("posts: too many chats take this run's along", POSTS, ".filter { it !in openers }", ""),
    ("posts: an end stays in memory", POSTS, "            posts[tab] = null\n            openers[tab] = null\n", ""),
    ("posts: an end leaves the chat", POSTS, "for (table in tables) {\n                db.execute(\"DELETE FROM $table WHERE tabID IN", "for (table in tables.take(1)) {\n                db.execute(\"DELETE FROM $table WHERE tabID IN"),
    # The app's tabs
    ("app: a claimed window is not in the store", APP, "if (store.window(claimed) == null) store.addWindow(claimed)", ""),
    ("app: a window that only a row names is not in the store", APP, "if (store.window(window) == null) store.addWindow(window)", ""),
    ("app: the first empty window stays", APP, "            placeholder?.let { store.mergeWindow(it, claimed) }\n", ""),
    ("app: tasks are not noted", APP, "        store.noteTasks(table.tasks, table.withoutTask)\n        if (changes", "        if (changes"),
    ("app: a window's take is not carried out", APP, "            store.renameWindow(stored, window)\n", ""),
    ("app: an emptied window stays for ever", APP, "        if (store.window(window) != null) placeholder = window\n", ""),
    ("app: stored tabs that nobody saw close", APP, "closedEarly.remove(window)?.let {", "closedEarly.remove(window)?.takeIf { false }?.let {"),
    ("app: a claimed window still closes its early tabs", APP, "        closedEarly -= window\n", ""),
    ("app: a lost window's tabs stay behind", APP, "            store.mergeWindow(window, into)\n", ""),
    ("app: private tabs are read without the session", APP, "        if (isLoaded) readPrivateTabs()\n", "        readPrivateTabs()\n"),
    ("app: a mark stays for ever", APP, "        tabs.forgetLostMarks()\n", ""),
    ("app: a tab ends unheard before the session is read", APP, "            if (ends.isNotEmpty()) writer.enqueue(emptyList(), ends.toSet())\n", ""),
    ("app: what ended before the database opened is forgotten", APP, "                enqueue(emptyList(), emptySet())\n", ""),
    ("app: the start of the phone is asked for again", APP, "val start = start ?: withContext", "val start = withContext"),
    ("app: the start of the phone is asked for on the main thread", APP, "withContext(Dispatchers.IO) { phoneStart() }", "phoneStart()"),
    ("app: two loads read twice", APP, "reading?.takeIf { it.isActive } ?: scope", "scope"),
    ("app: leaving does not read", APP, "{ load() }\n        readingSession", "{ }\n        readingSession"),
    ("app: a caller takes the write along", APP, "suspend fun flush() = scope.launch {", "suspend fun flush() = kotlinx.coroutines.CoroutineScope(currentCoroutineContext()).launch {"),
    ("app: a failed read is not logged", APP, "            ReadFailures.note(ReadSites.tabSession, error)\n", ""),
    ("app: a failed read is final", APP, "            table.readFailed()\n            hasFailed = true\n            return false", "            writer = database().tabs\n            return false"),
    ("app: nobody hears of the session", APP, "        onLoaded(store)\n", ""),
    ("app: what was opened early waits for a change", APP, "        store.save()\n        tabs.forget", "        tabs.forget"),
    ("app: the first window stands beside the stored ones", APP, "placeholder?.let { store.mergeWindow(it, first) }.also", "Unit.also"),
    ("app: a deletion is owed for ever", APP, "return owedDeletions.also { owedDeletions = emptySet() }", "return owedDeletions"),
    ("app: a deletion is owed at once", APP, "if (!isLoaded) return emptySet()", "if (!isLoaded) return store.deletedProfileIDs"),
]
SAVED, POST, LOAD = ["TabSessionTests"], ["TabPostTests"], ["AppTabsLoadTests", "StoredWindowsTests", "TabsWalkTests"]
ALL = SAVED + POST + LOAD
STORAGE_TESTS = {ROWS: ALL, TASKS: ["StoredWindowsTests"], WRITER: ALL, ARCHIVE: SAVED, POSTS: POST, APP: LOAD + POST}

STORE, TABLE, LATE, SEARCH, SESSIONS = "TabStore.kt", "WindowTable.kt", "LateSession.kt", "ArchiveSearch.kt", "SavedSession.kt"
BROWSER = [
    ("store: the emptied window forgets its task", STORE, "TabWindow(id, task = window.task)", "TabWindow(id)"),
    ("store: a renamed window goes last", STORE, "insertWindow(index, window.copy(id = to))", "insertWindow(windows.size, window.copy(id = to))"),
    ("store: a renamed window's tabs stay behind", STORE, "for (tab in window.tabIDs + window.privateTabIDs) windowOfTab[tab] = to", "for (tab in window.tabIDs) windowOfTab[tab] = to"),
    ("store: a renamed window's closed tabs stay behind", STORE, "recentlyClosed = recentlyClosed.movedToWindow { if (it == id) to else it }", "Unit"),
    ("store: two windows under one id", STORE, "if (index < 0 || windowIndex(to) >= 0) return", "if (index < 0) return"),
    ("store: every look writes", STORE, "            if (noted == window) continue\n", ""),
    ("store: a noted task is not written", STORE, "        if (isNew) saveSession()\n", ""),
    ("session: a task is not saved", SESSIONS, "window.task, window.isWithoutTask,", "null, window.isWithoutTask,"),
    ("table: a task has two windows", TABLE, "if (claims[id]?.isUnbound != true) lastTasks.values.removeAll { it == task }", ""),
    ("table: a number counts for whoever comes", TABLE, "if (claimedFrom[task] == window) named", "named"),
    ("table: a number names its task", TABLE, "else if (task.window == null) hasUnnamed = true", "else if (task.window == null && lastTasks.values.none { it == task.id }) hasUnnamed = true"),
    ("join: a link's tab goes to the window that stands first", LATE, "val new = window.tabIDs.filter { it !in twice }", "val new = whole.tabIDs"),
    ("join: a link's tab stays in the pane where it came", LATE, "val window = whole.without(away)", "val window = whole"),
    ("join: a link's tab is not chosen at home", LATE, "!= true) joined.select(tab)", "!= true) Unit"),
    ("join: a link's tab hides what was opened after it", LATE, "?.let { it.createdAt > now.getValue(tab).createdAt } != true) joined", "?.let { it.createdAt > now.getValue(tab).createdAt } != null) joined"),
    ("table: a number speaks for one window alone", TABLE, "                hinted += all\n", ""),
    ("table: a stored window hides the one its task has now", TABLE, "        lastTasks += claimed\n", "        for ((window, task) in claimed) if (task !in lastTasks.values) lastTasks[window] = task\n"),
    ("table: a number owns its window", TABLE, "hinted += listOfNotNull(task.window)\n", "owned += listOfNotNull(last, task.window)\n"),
    ("table: hints that differ leave the window to anybody", TABLE, "else hinted += listOfNotNull(task.window)\n", "\n"),
    ("table: hints that differ offer the window", TABLE, "            offers.values.removeAll(disputed)\n", ""),
    ("table: a waiting window is out of reach", TABLE, "known.filterTo(LinkedHashSet()) { hasClaimed && it !in owned }", "known.filterTo(LinkedHashSet()) { hasClaimed && it !in owned && it !in orphans }"),
    ("table: a closing window is out of reach", TABLE, "known.filterTo(LinkedHashSet()) { hasClaimed && it !in owned }", "known.filterTo(LinkedHashSet()) { hasClaimed && it !in owned && it !in closing }"),
    ("table: a window that a hint names closes", TABLE, "if (window in owned || window in named.hinted) proof", "if (window in owned) proof"),
    ("table: an offered window joins", TABLE, "it in owned || it in named.hinted || it in closing", "it in owned || it in closing"),
    ("table: a closing window joins", TABLE, "it in owned || it in named.hinted || it in closing", "it in owned || it in named.hinted"),
    ("table: closes and joins before the read", TABLE, "        if (!mayWrite) return Changes()\n", ""),
    ("table: a closed window's id is given again", TABLE, "        over += closed\n", ""),
    ("table: a claim leaves the proof", TABLE, "        closing -= id\n", ""),
    ("table: the last window closes", TABLE, "        if (closing.keys.containsAll(owned)) closing.clear()\n", ""),
    ("table: a window closed before the read takes the stored one along", TABLE, "            closing[window.id]?.hasStored = true\n", ""),
    ("table: a number used again keeps the old window", TABLE, "        claimedFrom.entries.removeAll { (task, window) -> window !in live && tasks.none { it.id == task } }\n", ""),
    ("table: nobody looks at the end of a launch", TABLE, " + launches.values.map { it + FixedChoices.windowLaunchWait }", ""),
    ("table: a look that is over is due for ever", TABLE, ".filter { it > lastLook }.minOrNull()", ".minOrNull()"),
    ("table: a window that went early keeps its tabs to itself", TABLE, "                if (claim.isUnbound && window !in live) orphans += window\n", ""),
    ("table: anybody takes an offered window", TABLE, "return free.firstOrNull { it !in named.hinted }", "return free.firstOrNull()"),
    ("table: a closed window takes a stored one", TABLE, "claim.isUnbound && window in live)", "claim.isUnbound)"),
    ("store: an archive's change comes before its session", STORE, "persistence?.enqueue(listOfNotNull(archive, TabChange.Session(session)), ended.toSet())", "archive?.let { persistence?.enqueue(it) }\n        persistence?.enqueue(listOf(TabChange.Session(session)), ended.toSet())"),
    ("store: a private tab's end is told", STORE, "if (!before.isPrivate) ended += id", "ended += id"),
    ("store: an end is told again and again", STORE, "        ended.clear()\n", ""),
    ("late: a take is not followed", LATE, "fold(window) { at, take -> if (at == take.stored) take.window else at }", "firstOrNull { it.stored == window }?.window ?: window"),
    ("search: a quote ends the phrase", SEARCH, '''clean.replace("\\"", "\\"\\"")''', "clean"),
    ("search: a sign alone is searched", SEARCH, ".filter(OpenTabSearch::hasLetterOrNumber)", ""),
    ("search: only whole words are found", SEARCH, '''+ "\\"*"''', '''+ "\\""'''),
]
RULES = ["StoredWindowRulesTests"]
BROWSER_TESTS = {STORE: RULES, TABLE: RULES + ["WindowTableTests", "WindowTableWalkTests"], LATE: RULES, SEARCH: RULES, SESSIONS: RULES}

# The join is in :core:browser-core, and its cases need a database: storage's tests hold it.
JOIN = [
    ("join: the stored tabs come last", LATE, "tabIDs = stored.tabIDs + new", "tabIDs = new + stored.tabIDs"),
    ("join: what a window shows is put away", LATE, "if (window.tabIDs.isNotEmpty() && id == window.id) window else stored", "stored"),
    ("join: an empty window hides the stored tab", LATE, "if (window.tabIDs.isNotEmpty() && id == window.id) window else stored", "window"),
    ("join: a window without stored tabs is lost", LATE, "            windows += window.copy(id = id, tabIDs = new)\n", ""),
    ("join: tabs closed early are lost", LATE, "(saved.recentlyClosed + early.recentlyClosed)", "(saved.recentlyClosed)"),
    ("join: a closed tab's window is another", LATE, ".movedToWindow(takes::homeOf)", ""),
    ("join: a profile made early is lost", LATE, "profiles + made,", "profiles,"),
    ("join: a name given early is lost", LATE, "names[it.id] ?: it.name", "it.name"),
    ("join: every early name wins", LATE, ".filter { it.id in namedProfileIDs }", ""),
    ("join: a deleted profile comes back", LATE, "for (profile in deletedProfileIDs) if (joined.profile(profile) != null) joined.deleteProfile(profile)", ""),
    ("join: two profiles have one name", LATE, "if (made.isNotEmpty() || profiles != saved.profiles) joined.applyRemoteProfiles(emptyList())", ""),
    ("join: private tabs are lost", LATE, "for (window in this.windows) joined.adoptPrivateTabs(window.id, this, takes.homeOf(window.id))", ""),
    ("join: a fallback is the person's", LATE, "    fallbackTabIDs.forEach(joined::markFallback)\n", ""),
    ("join: an empty half is the person's", LATE, "    joined.keepEmptyHalves(this)\n", ""),
]

BROWSER_FILES = "core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/"
SETS = [
    (STORAGE, STORAGE_TESTS, "core/storage", None), (JOIN, {LATE: ["AppTabsLoadTests"]}, "core/storage", BROWSER_FILES),
    (BROWSER, BROWSER_TESTS, "core/browser-core", None),
]
if __name__ == "__main__":
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("stored-tabs-mutants", rules, tests, module=module, sources=sources) for rules, tests, module, sources in chosen], default=1))
