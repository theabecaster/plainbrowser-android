#!/usr/bin/env python3
"""Breaks the rules of the sealed files, the private tabs with their lock, the tab state files and the launch hint one by one, in a copy, and checks that
the tests of their module notice each.

scripts/sealed-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

SEALED, LOSSES, PRIVATE, STATES = "SealedFiles.kt", "KeyLosses.kt", "PrivateTabsFiles.kt", "TabStateFiles.kt"
KEEPER, APP, WRITER, DURABLE = "PrivateTabsKeeper.kt", "AppTabs.kt", "TabSessionWriter.kt", "../" * 8 + "browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/DurableFile.kt"
TABS, WRAPPING = "Tabs.kt", "WrappingKeys.kt"

# Name, file, the line as it is, the line broken.
STORAGE = [
    ("answer: a locked phone is a refusal", SEALED, "if (!wasUnlocked || !check.holds) return", "if (!check.holds) return"),
    ("answer: lost at the first start", SEALED, "if (!losses.wasSeenBefore(item(name), reason)) return Answer.Refused", ""),
    ("answer: a key without a reason is damage", SEALED, "refusal.reason.takeIf { it != Reason.NotNow }?.name", "refusal.reason.name"),
    ("answer: damage counts while the Keystore is down", WRAPPING, "    works\n} catch (_: KeyRefusal) {\n    false", "    works\n} catch (_: KeyRefusal) {\n    true"),
    ("answer: a file of a later Plain is damaged", SEALED, "if (form > FORM) throw NewerFormException()", "if (form > FORM) return null"),
    ("answer: what opened later is not forgotten", SEALED, "        known += name\n        losses.forget(item(name))\n    }\n\n    private fun damaged", "        known += name\n    }\n\n    private fun damaged"),
    ("write: over a file that was not read", SEALED, "if (!replacesUnread && name !in known && !Files.notExists(file(name).toPath())) throw UnreadException()", ""),
    ("seal: the file's name is not bound", SEALED, "updateAAD(item(name).encodeToByteArray())", ""),
    ("seal: the text is written as it is", SEALED, "file(name).replaceBytes(header + nonce + sealed)", "file(name).replaceBytes(header + nonce + sealed + content)"),
    ("key: a new one has the number of a file", SEALED, "            while (next in named) next += 1\n", ""),
    ("key: one of a wrong length opens", SEALED, "            if (secret.size != KEY) throw KeyRefusal(Reason.NotNow)\n", ""),
    ("key: an old one seals again", SEALED, "current == null && key.number == newest", "current == null"),
    ("answer: once is enough", SEALED, "!second.isFirm || first.loss != second.loss", "!second.isFirm"),
    ("key: goes beside a header nobody can read", SEALED, "if (headers.any { it == null }) return", ""),
    ("key: the newest goes too", SEALED, "if (number !in used && number != numbers.max())", "if (number !in used)"),
    ("key: goes while a file names it", SEALED, "if (number !in used && number != numbers.max())", "if (number != numbers.max())"),
    ("key: counts before it opened anything", SEALED, "if (!keys.open(keyName(number), wrapped, bound(number)).contentEquals(secret)) throw KeyRefusal(Reason.WrongSeal)", ""),
    ("key: not kept for the next write", SEALED, "val key = current ?: newFileKey().also { current = it }", "val key = newFileKey()"),
    ("loss: another reason counts too", LOSSES, "if (known?.reason == reason) return known.start != start", "if (known != null) return known.start != start"),
    ("loss: the same start counts", LOSSES, "return known.start != start", "return true"),
    # Private tabs
    ("private: a website's storage is kept", PRIVATE, "states[tab] = it.withoutSiteData().copied()", "states[tab] = it.copied()"),
    ("private: a split does not come back", APP, "for (split in saved.splits) {", "for (split in saved.splits.take(0)) {"),
    ("private: joins in front of somebody", KEEPER, "val may = !isLate || lock.mayRestoreLate", "val may = true"),
    ("private: comes before the lock", KEEPER, "try { lock.restoring(restore) }", "try { restore(); lock.restoring { } }"),
    ("private: a change is not written", KEEPER, "            app.privateTabsChanged()\n", ""),
    ("private: a window without them asks for a key", KEEPER, " && listOf(window.before, window.after).any { it?.privateTabIDs.orEmpty().isNotEmpty() }", ""),
    ("private: more than two aside", PRIVATE, "while (refused.size > FixedChoices.privateFilesAside)", "while (refused.size > 99)"),
    ("private: the newest of three goes", PRIVATE, "val oldest = refused.min()", "val oldest = refused.max()"),
    ("private: a dropped file is not counted", PRIVATE, "            note(KeyRefusal(KeyRefusal.Reason.NotNow))\n            val oldest", "            val oldest"),
    ("private: a state goes twice", PRIVATE, "= restored.remove(tab)", "= restored[tab]"),
    ("private: a late file is never asked", APP, " && privateTabs?.hasUnseen != true) return", ") return"),
    # The rows
    ("rows: a tab without a file has one", PRIVATE, "sealed[tab.id]?.let { rows[tab.id] = PrivateRow(window, it) }", "rows[tab.id] = PrivateRow(window, sealed[tab.id] ?: last)"),
    ("rows: a close leaves what nobody saw", APP, "        if (privateTabs?.closed(window) == true) owesDelete = true\n", ""),
    ("rows: a close leaves the file", APP, "if (privateTabs?.closed(window) == true) owesDelete = true", "val _ = privateTabs?.closed(window)"),
    ("rows: a close waits for the writer's delay", APP, "        if (changes.closes.isNotEmpty()) writeNow()\n", ""),
    ("rows: Close All waits for the writer's delay", APP, "        store.save()\n        writeNow()\n", "        store.save()\n"),
    ("rows: Close All before the read is forgotten", PRIVATE, "        if (!isIn) endsAll = true\n", ""),
    ("rows: a lost file keeps its rows", PRIVATE, "Answer.Absent, Answer.Lost -> gone += number", "Answer.Absent, Answer.Lost -> Unit"),
    ("rows: a refused file loses its rows", PRIVATE, "Answer.Refused, Answer.Shut -> if (unseen.values.any { it.file == number }) refused += number", "Answer.Refused, Answer.Shut -> gone += number"),
    ("rows: tabs in two files stay there", PRIVATE, "holdsClosed || sealed.values.distinct().size > 1", "holdsClosed"),
    ("rows: a closed tab stays in its file", PRIVATE, "if (!isIn(number, tab.id)) holdsClosed = true else {", "if (isIn(number, tab.id)) {"),
    ("rows: a tab that came back during a save is forgotten", PRIVATE, "sealed.keys.removeAll(were)", "sealed.clear()"),
    ("rows: a file is owed no more after a failed save", APP, "owesFile = owesFile || !isSaved || files.needsSave", "owesFile = owesFile || files.needsSave"),
    ("rows: the keys are never tidied", PRIVATE, "            if (!isTidy) disk.tidy()\n", ""),
    ("rows: they are written as they are", WRITER, "if (rows == null || rows == storedRows) {", "if (rows == null) {"),
    ("rows: a new folder is not synced", DURABLE, "Files.createDirectories(toPath()) }\n    syncFolder()", "Files.createDirectories(toPath()) }"),
    ("rows: the content is not synced", DURABLE, "            step(DiskStep.Sync, next) { out.fd.sync() }\n", ""),
    ("rows: the name is not synced", DURABLE, "REPLACE_EXISTING) } }\n    file.syncFolder()", "REPLACE_EXISTING) } }"),
    ("rows: rows that a loss of power takes back count", WRITER, "        if (!isSafe) database.makeDurable()\n", ""),
    ("rows: rows that were read count as synced", WRITER, "            isSafe = false\n            session", "            isSafe = true\n            session"),
    ("rows: a delete forgets what a close owed meanwhile", APP, "= files.deleteOthers().also { if (!it) owesDelete = true }", "= files.deleteOthers().also { owesDelete = !it }"),
    ("rows: a delete forgets what a close owed while the rows were written", APP, "                val isDeleted = !owed || delete(files)\n", "                if (owed) owesDelete = false\n                val isDeleted = !owed || delete(files)\n"),
    ("rows: a closed tab leaves its file on a full disk", APP, "files.tabClosed(tab.id)) owesDelete = true", "files.tabClosed(tab.id)) Unit"),
    ("rows: a tab that is a regular one now leaves its file on a full disk", APP, "                    owesDelete = true\n                    privateTabsChanged()\n", "                    privateTabsChanged()\n"),
    ("rows: Close All leaves files on a full disk", APP, "if (privateTabs?.endUnseen() == true) owesDelete = true", "val _ = privateTabs?.endUnseen()"),
    ("rows: a file found lost later stays", APP, "                store.save()\n                owesDelete = true\n            }\n", "                store.save()\n            }\n"),
    ("rows: a closed tab leaves its pages to its link", PRIVATE, "        restored -= tab\n", ""),
    ("rows: a closed tab leaves its row to its link", PRIVATE, "(sealed.remove(tab) != null)", "(sealed[tab] != null)"),
    ("rows: a tab closed during its save leaves its file to its link", PRIVATE, "if (tab.id in closed) holdsClosed = true else sealed[tab.id] = number", "sealed[tab.id] = number"),
    ("rows: a file that nobody waits for counts as aside", PRIVATE, "        refused.retainAll(named(unseen))\n", ""),
    ("rows: a new file takes the place of one that lies there", PRIVATE, "        if (!isCounted) last = maxOf(last, disk.numbers().maxOrNull() ?: 0)\n", ""),
    ("rows: a link that comes again leaves the old row", PRIVATE, "        unseen = unseen - tab\n        if (isPrivate)", "        if (isPrivate)"),
    ("rows: a link that comes again has no file until the next save", PRIVATE, "        if (isPrivate) sealed[tab] = row.file\n", ""),
    ("rows: a link's tab that closed before the read comes back", PRIVATE, "        if (!isIn) endedEarly += tab\n", ""),
    ("rows: a link's tab that is regular now comes back", PRIVATE, "            if (!isPrivate) endedEarly += tab\n", ""),
    ("rows: a link that comes again is told to nobody before the read", PRIVATE, "        for (tab in openTabs()) { val _ = isOpenAgain(tab, isPrivate = true) }\n", ""),
    ("rows: a link that comes again keeps its old window on the disk", APP, "                    this.store.save()\n", ""),
    # No mutant for a split whose halves have rows in two windows: `TabStore.pair` refuses it too, so nobody could notice.
    ("rows: what moved to a new file is moved again", TABS, "TreeMap<Int, Int>(reverseOrder())", "TreeMap<Int, Int>()"),
    # No mutant for the 0 in `moves`: with another number the rows end the same, by one more write for each tab.
    ("rows: a lower number is a new file too", TABS, "next <= file }", "next == 0 }"),
    ("rows: a move into another window is not written", TABS, "was?.window == row.window && ", "was != null && "),
    # Tab state
    ("state: a private tab has a file", STATES, "if (isPrivate) return@synchronized", ""),
    # No mutant for the null beside it: a file without a number holds no site data, since none is written then.
    ("number: site data of before a clear counts", STATES, "if (now != null && capturedAt == now) state", "if (now != null) state"),
    ("number: nobody knows it, and site data counts", STATES, "if (now != null && capturedAt == now) state", "if (capturedAt == now) state"),
    ("number: what waits without one is of none", STATES, "found(state, capturedAt ?: generation.first)", "found(state, capturedAt)"),
    ("number: the writer does not ask for it", STATES, "if (generation.current == null) generation.load()", ""),
    ("number: what is written without one is of none", STATES, "(save.capturedAt ?: generation.first) == number", "save.capturedAt == number"),
    ("number: what was captured before a clear is written with it", STATES, "if (number != null && (save.capturedAt ?: generation.first) == number) save.state", "if (number != null) save.state"),
    ("number: who reads is not told", STATES, ".apply { at = now }", ""),
    ("number: a page speaks before it is known", STATES, "            inTurn { }\n", ""),
    ("number: what waits is given before it is known", STATES, "(if (generation.current == null) null else waits(tab))", "waits(tab)"),
    ("number: what a clear deleted stays shut", STATES, '            synchronized(lock) { shut.clear() }\n', ''),
    ("state: what waits behind a file that stays shut is not seen", STATES, 'tab in shut && tab !in waiting', 'tab in shut'),
    ("try: a save that changes nothing wakes nobody", STATES, "        reasons++\n        if (worker == null", "        if (worker == null"),
    ("try: a read that works wakes nothing", STATES, "        if (read != Read.Unreadable) triesAgain()\n", ""),
    ("try: the key that is ready wakes nothing", STATES, "            note(error)\n        }\n        triesAgain()\n", "            note(error)\n        }\n"),
    ("try: a write that works wakes nothing", STATES, "            // Writing works: what failed before has another try.\n            reasons++\n", ""),
    ("try: what failed is tried without an end", STATES, "if (!inTurn { write(tab) }) failed += save", "val _ = inTurn { write(tab) }"),
    ("try: the last reason is not seen", STATES, "                if (seen != reasons) failed.clear()\n", ""),
    ("size: a file of any size is read", SEALED, "if (Files.size(path) > largest)", "if (Files.size(path) < 0)"),
    ("size: a large file of a later Plain is damaged", SEALED, ".also { val _ = headerOf(path.toFile()) }", ""),
    ("key: one that opened nothing counts", SEALED, "\"AES\")).also { secret.fill(0) }\n        }\n        val from", "\"AES\")).also { secret.fill(0) }.also { opened[wrapped] = it }\n        }\n        val from"),
    ("state: a clear leaves the files", STATES, "if (save.state.holdsSiteData && !isOfNow(save.capturedAt)) encode(", "if (false) encode("),
    ("state: a clear takes what came after it", STATES, "save.state.holdsSiteData && !isOfNow(save.capturedAt)", "save.state.holdsSiteData"),
    ("state: a clear leaves what a cut write left", STATES, "            sealed.removeUnfinished()\n", ""),
    ("state: a clear says done beside an unread file", STATES, "if (answers.any { it == Answer.NotNow || it == Answer.Refused }) throw SealedFiles.UnreadException()", ""),
    ("state: a failed write is dropped", STATES, "            note(error)\n            return false\n        }\n        synchronized", "            note(error)\n        }\n        synchronized"),
    ("state: a key that is gone costs the tab", SEALED, "first.isKeys && !losesWithKey", "false"),
    ("state: a file that stays shut is asked at each save", STATES, "synchronized(lock) { shut += tab }", ""),
    ("state: what was written anew stays shut", STATES, "            shut -= tab\n", ""),
    ("state: a list of any length is written", STATES, "state.fitting(sealed.room)", "state"),
    ("state: the nearest pages go first", STATES, "if (current - from >= to - 1 - current) sizes[from++] else sizes[--to]", "if (current - from < to - 1 - current) sizes[from++] else sizes[--to]"),
    ("key: a start reads whole files", SEALED, "DataInputStream(file.inputStream()).use { header(headOf(it)) }", "header(Files.readAllBytes(file.toPath()))"),
    ("state: an orphan stays", STATES, "if (tab == null || synchronized(lock) { tab !in saved }) sealed.delete(name)", ""),
    ("state: what was saved now is an orphan", STATES, "if (tab == null || synchronized(lock) { tab !in saved }) sealed", "sealed"),
]

# These the walk through many starts has to find alone.
WALK = [
    ("walk: a taken window is not said", APP, "            privateTabs?.moved(stored, window)\n", ""),
    ("walk: a joined window is not said", APP, "            privateTabs?.moved(window, into)\n", ""),
    ("walk: a window taken at the read is not said", APP, "        for ((window, from) in changes.takes) files?.moved(from, window)\n", ""),
    ("walk: Close All leaves what nobody saw", APP, "        if (privateTabs?.endUnseen() == true) owesDelete = true\n", ""),
    ("walk: a closed tab in an old file counts", PRIVATE, "for (tab in kept.tabs) if (isIn(number, tab.id)) windows.getOrPut(unseen.getValue(tab.id).window, ::ArrayList)", "for (tab in kept.tabs) windows.getOrPut((unseen[tab.id] ?: unseen.values.first()).window, ::ArrayList)"),
    ("walk: what was not shown counts as seen", PRIVATE, "if (areIn) for ((number, kept)", "for ((number, kept)"),
    ("walk: files nobody saw go with a save", PRIVATE, "        if (sealed.isEmpty()) return unseen\n        val rows = HashMap(unseen)", "        if (sealed.isEmpty()) return unseen\n        val rows = HashMap<TabID, PrivateRow>()"),
    # No mutant for the highest number of the rows alone: `next` counts the files as well, and no row outlives its file.
    ("walk: the row comes before the file", PRIVATE, "                if (kept.tabs.isNotEmpty()) disk.write(number, kept)\n", "                for (tab in kept.tabs) sealed[tab.id] = number\n                if (kept.tabs.isNotEmpty()) disk.write(number, kept)\n"),
    ("walk: old files go before the rows are written", PRIVATE, "in others - named(stored() ?: return@noting false)) disk", "in others) disk"),
    ("walk: the rows' commit is not synced", WRITER, "database.writeDurably { db ->", "database.write { db ->"),
    ("walk: the rows wait for the next session", WRITER, "if (it is TabChange.Session) privateRows?.invoke() else null", "null"),
    ("walk: unknown rows are not compared", WRITER, "storedRows ?: readPrivateRows(db)", "storedRows.orEmpty()"),
    ("walk: rows of a failed write count as stored", WRITER, "            storedPrivate = null\n            written = database.writeDurably", "            storedPrivate = rows\n            written = database.writeDurably"),
]

LOCK = [
    ("lock: an old yes opens a new lock", "PrivateLock.kt", "if (asked != number) return Outcome.Cancelled", ""),
    ("lock: any yes or no opens", "PrivateLock.kt", "if (outcome != Outcome.Unlocked) return outcome", ""),
    ("lock: sound does not hold it", "PrivateLock.kt", "if (waitsForMedia && mediaPlays() && hasPages())", "if (false)"),
    ("lock: what sound held off is forgotten", "PrivateLock.kt", "            isOwed = true\n", ""),
    ("lock: the engine is not asked again", "PrivateLock.kt", "            refreshMedia()\n", ""),
    ("lock: sound holds it at a start", "PrivateLock.kt", 'lock("relaunch", waitsForMedia = false)', 'lock("relaunch")'),
    ("lock: closes after the tabs are there", "PrivateLock.kt", '            lock("relaunch", waitsForMedia = false)\n            restore()', '            restore()\n            lock("relaunch", waitsForMedia = false)'),
    ("lock: outlives the last private page", "PrivateLock.kt", "if (locked && (!hasPages() || !owner.canAsk)) set(false)", "if (locked && !owner.canAsk) set(false)"),
    ("lock: locks out a phone without a screen lock", "PrivateLock.kt", "if (locked && (!hasPages() || !owner.canAsk)) set(false)", "if (locked && !hasPages()) set(false)"),
    ("lock: a yes that nobody wants opens", "PrivateLock.kt", "if (!isWanted() || asked != number || !locked)", "if (asked != number || !locked)"),
    ("lock: left while it is asked whether it is wanted", "PrivateLock.kt", "if (!isWanted() || asked != number || !locked)", "if (!isWanted() || !locked)"),
    ("lock: a no is not told", "PrivateLock.kt", "            if (locked) onChange()\n", ""),
    ("lock: entering does not try again", "PrivateLock.kt", "        if (showing.isEmpty()) retry()\n        return isLocked", "        return isLocked"),
    ("lock: who is quick is not asked", "PrivateLock.kt", "        checkLeaving()\n        if (showing", "        if (showing"),
    ("lock: a check that was made is made again", "PrivateLock.kt", "        if (!isLeaveCheckDue) return\n", ""),
    ("lock: a window that leaves counts as one that stays", "PrivateLock.kt", "(showing - setOfNotNull(leaving)).isEmpty()", "showing.isEmpty()"),
    ("lock: between two tabs", "PrivateLock.kt", 'if (showing.isEmpty()) lock("left private")', 'lock("left private")'),
    ("lock: late tabs come at any time", "PrivateLock.kt", "isLocked || !hasPages() || !owner.canAsk", "true"),
    ("lock: a second question", "PrivateLock.kt", "if (isUnlocking) return Outcome.Cancelled", ""),
]

SEALING, PRIVATELY = "SealedFilesTests", "PrivateTabsStoredTests"
STORAGE_TESTS = {
    SEALED: [SEALING, PRIVATELY, "TabStateFilesTests"], LOSSES: [SEALING], WRAPPING: [SEALING], PRIVATE: [PRIVATELY, "StoredWindowsTests"], KEEPER: [PRIVATELY], APP: [PRIVATELY, "StoredWindowsTests"],
    WRITER: [PRIVATELY, "StoredWindowsTests"], TABS: [PRIVATELY], DURABLE: [PRIVATELY], STATES: ["TabStateFilesTests", "BrowsingDataClearerTests"],
}
ONLY = [SEALING, PRIVATELY, "StoredWindowsTests", "TabStateFilesTests"]
WALKS = {file: ["TabsWalkTests"] for file in (APP, PRIVATE, WRITER, DURABLE)}
SETS = [(STORAGE, STORAGE_TESTS, "core/storage", ONLY), (WALK, WALKS, "core/storage", ["TabsWalkTests"]), (LOCK, {"PrivateLock.kt": ["PrivateLockTests"]}, "core/browser-core", ["PrivateLockTests"])]
if __name__ == "__main__":
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("sealed-mutants", rules, tests, module=module, only=[f"*{name}" for name in only]) for rules, tests, module, only in chosen], default=1))
