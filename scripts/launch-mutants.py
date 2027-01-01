#!/usr/bin/env python3
"""Breaks the rules of a launch one by one, in a copy, and checks that the tests notice each (docs/plan/01, 2.3 and A1.4).

scripts/launch-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

TIMES, MEMORY, EARLY, SCREEN = "LaunchIntervals.kt", "LaunchMemory.kt", "EarlyResult.kt", "LaunchScreen.kt"
WRITER, OPENED, CLEARER = "LaunchRecords.kt", "LaunchTabs.kt", "BrowsingDataClearer.kt"
ENTERED, ENGINE = "Entered.kt", "SettingsOfApp.kt"
REGISTRY, LATE, STORE = "WindowRegistry.kt", "LateSession.kt", "TabStore.kt"

SECTIONS = [
    ("the first frame ends twice", TIMES, "if (hasFrame) return", ""),
    ("the launch ends twice", TIMES, "if (isReady) return", ""),
    ("a push is a launch", TIMES, "        hasFrame = true\n        isReady = true\n", ""),
    ("a window's launch is given up when nothing is left to do", TIMES, "if (isWindows) return", ""),
    ("the launch has no name", TIMES, "Signposter.end(Signposts.launch, launch, label)", "Signposter.end(Signposts.launch, launch)"),
]
RECORD = [
    ("another window's page is shown", MEMORY, "record is LaunchRecord.LastTab && record.hint.windowID != asked", "false"),
    ("a window finds only its own", MEMORY, "        if (!isLast) put(last, framed(\"$window\"))\n", ""),
    ("a record without its end counts", MEMORY, " || lines.last() != END", ""),
    ("a record of another form counts", MEMORY, " || lines.first() != FORM", ""),
    ("a picture lies anywhere", MEMORY, "hint.picture.takeIf(::isPicture)?.let(folder::resolve)", "folder.resolve(hint.picture)"),
    ("a record may name any file", MEMORY, "said[3].takeIf { it.isEmpty() || isPicture(it) } ?: return null", "said[3]"),
    ("a record with a line too many counts", MEMORY, "said.size != 10", "said.size < 10"),
    ("a file that cannot be read is a private window", MEMORY, "catch (_: IOException) { return LaunchRecord.Search }", "catch (_: IOException) { return LaunchRecord.Private }"),
]
KEPT = [
    ("the page of before stays when a write fails", MEMORY, "catch (_: IOException) { file.delete() }", "catch (_: IOException) { }"),
    ("every window's record stays", MEMORY, ".drop(FixedChoices.launchWindows - 1)", ".drop(FixedChoices.launchWindows + 100)"),
    ("the newest records go", MEMORY, "sortedByDescending(File::lastModified)", "sortedBy(File::lastModified)"),
    ("another window is the last one meanwhile", MEMORY, "        if (!isLast) try { last.deleteForGood() } catch (_: IOException) { }\n", ""),
    ("the one just written may go", MEMORY, "windows().filter { it != file(window) }.sortedBy", "windows().sortedBy"),
    ("a clock that was set back makes the newest the oldest", MEMORY, "if (file(window).lastModified() <= it) file(window).setLastModified(it + 1)", "Unit"),
    ("what stays is not said", MEMORY, "file.deleteForGood()\n", "file.delete()\n"),
    ("any closed tab takes the records along", MEMORY, " && isClosed(record.hint.tabID)", ""),
    ("clearing leaves the pictures", MEMORY, "for (file in folder.listFiles() ?: throw IOException(\"the folder cannot be read\"))", "for (file in windows() + last)"),
]
LEFT = [
    ("a private page is written", WRITER, "if (isPrivate || tab?.isPrivate == true) return LaunchRecord.Private", ""),
    ("the screen's mode does not count", WRITER, "if (isPrivate || tab", "if (tab"),
    ("a window that knows no tab yet forgets its page", WRITER, "if (tab == null && !isLoaded) return null", ""),
    ("the record says nothing of the bar", WRITER, "canGoBack = bar.canGoBack, ", ""),
    ("a closed tab's record stays", WRITER, "if (closed.isNotEmpty()) run { memory.forget { it in closed } }", ""),
    ("a page that the stored tabs do not have stays", WRITER, "            run { memory.forget { it !in open } }\n", ""),
    ("the empty store of the first moment says which pages are gone", WRITER, "if (stop != null) {", "if (store.windows.isNotEmpty()) {"),
    ("the page stays when a private tab comes", WRITER, "run { memory.turnedPrivate(window.id) }", "Unit"),
    ("the old store is still heard", WRITER, "        stop?.invoke()\n", ""),
    ("a split is a page", WRITER, " && window(window)?.split(tab.id) == null", ""),
    ("the reader is a page", WRITER, "!bar.isReaderOpen && ", ""),
    ("a clear goes before the writes", WRITER, "run { val _ = done.completeWith(runCatching { memory.clear() }) }", "val _ = done.completeWith(runCatching { memory.clear() })"),
    ("the disk is written on the window's thread", WRITER, "= run { memory.write(window, record) }", "= memory.write(window, record)"),
]
WAIT = [
    ("nobody waits", EARLY, "answer.get(limit.inWholeNanoseconds, TimeUnit.NANOSECONDS)", "answer.getNow(null)"),
    ("one that is late is never told", EARLY, "{ val _ = answer.thenAccept(act) }", "{ if (answer.isDone) act(answer.get()) }"),
]
SHOWN = [
    ("a private window is read", SCREEN, "        if (isPrivate) {\n", "        if (false) {\n"),
    ("a private window has the keys at once", SCREEN, "get() = opening != OpeningScreen.LastTab && !isCoal", "get() = opening != OpeningScreen.LastTab"),
    ("Coal is ready before its mode is known", SCREEN, "if (isCoal) isSettled && isTyping else", ""),
    ("search is ready without its keys", SCREEN, "!opensToSearch || isTyping", "true"),
    ("the last tab waits for keys", SCREEN, "!opensToSearch || isTyping", "isTyping"),
    ("ready before the first frame", SCREEN, "        if (!isDrawn) return\n", ""),
    ("a late picture never comes", SCREEN, "            late(it)\n", ""),
    ("a memory that fails ends the app", SCREEN, "catch (_: Exception) {\n                // A memory", "catch (_: IllegalMonitorStateException) {\n                // A memory"),
    ("a start to the last tab reads for the search", SCREEN, "LaunchRules.opening(hint, now) != OpeningScreen.LastTab) run {", "true) run {"),
    ("the picture waits for what the search reads", SCREEN, "OpeningScreen.LastTab) run {", "OpeningScreen.LastTab) {"),
    ("the search's read that fails ends the app", SCREEN, "try { besideSearch() } catch (_: Exception) { }", "besideSearch()"),
    ("a search reads nothing beside it", SCREEN, "try { besideSearch() } catch (_: Exception) { }", ""),
    ("a private window reads for the search", SCREEN, "said != LaunchRecord.Private && ", ""),
    ("a failure is waited for", SCREEN, "            decoded.give(found)\n        }", "            if (found != null) decoded.give(found)\n        }"),
    ("any tab counts as the picture's", SCREEN, "hint != null && hint.tabID == tab", "hint != null"),
]
TABS = [
    ("the last tab of the list is the one seen last", OPENED, "maxByOrNull { it.lastActiveAt }", "lastOrNull()"),
    ("a fresh search takes the page's tab", OPENED, "!isFreshSearch || ", "true || "),
    ("every address gets a tab", OPENED, "!isFreshSearch || ", ""),
    ("what comes late goes to the tab in front", OPENED, "(place.tab == null || place.tab == shown)", "true"),
    ("what comes late follows the window's mode", OPENED, "if (isPrivate == place.isPrivate && (", "if (("),
    ("what comes late replaces a page that came meanwhile", OPENED, " || place.tab != shown", ""),
    ("what comes late takes a fresh tab's page", OPENED, " && (!place.isFreshSearch || isEmpty(it))", ""),
    ("words that were replaced go too", ENTERED, "fun replaced() { waiting?.cancel() }", "fun replaced() { }"),
    ("words wait on after something else", ENTERED, "        replaced()\n        val place", "        val place"),
    ("words go where the person is by then", ENTERED, "EnteredLoad(found, place,", "EnteredLoad(found, here(),"),
    ("words of a closed tab go to it when it is opened again", ENTERED, "                    itself.cancel()\n", ""),
    ("words before the first frame do not wait for it", ENTERED, "            drawn()\n", ""),
    ("words leave the address of before to be searched for", ENTERED, "        if (!place.isFreshSearch) place.tab?.let(forget)\n", ""),
    ("words entered afresh end what the tab looks for", ENTERED, "if (!place.isFreshSearch) place.tab", "place.tab"),
    ("words do not wait for the settings", ENGINE, "        source.load()\n        return now\n", "        return now\n"),
    ("an empty tab stays behind", OPENED, " || isEmpty(shown)", ""),
    ("Back does not lead to the page", OPENED, "opener = shown, ", ""),
    ("the second window has no launch", SCREEN, "if (kept == Kept.Anothers || !isFirst && kept == Kept.Nothing)", "if (kept == Kept.Anothers || !isFirst)"),
    ("a new window takes the page left last", SCREEN, "kept == Kept.Anothers || !isFirst && kept == Kept.Nothing", "kept == Kept.Anothers"),
    ("another window's name counts", SCREEN, "kept == Kept.Anothers || ", ""),
    ("whose the name is, is not said", REGISTRY, "if (own == null) Kept.Anothers else Kept.Own", "Kept.Own"),
    ("what is entered early has no page to go back to", OPENED, "if (shown == null && isFreshSearch) markOverStoredPage(it)", "Unit"),
    ("an Activity made anew has no launch", SCREEN, "return underWay[window]", "return null"),
    ("a launch never ends", SCREEN, "fun ended(window: WindowID) { underWay -= window }", "fun ended(window: WindowID) { underWay.keys.size + window.hashCode() }"),
    ("every window is measured", SCREEN, "if (isFirst) measured else LaunchIntervals().apply { withoutWindow() }", "measured"),
    ("the words of before come over a page", SCREEN, "get() = said == LaunchRecord.Search", "get() = true"),
]
# The join is in :core:browser-core, and the search that it is for is the app's.
JOINED = [
    ("the stored page is nobody's opener", LATE, "?.let { joined.openedLate(tab, opener = it) }", ""),
    ("every early tab has the stored page for its opener", LATE, " if (tab in overStoredPage) {", " {"),
    ("only a page on the screen is under the search", LATE, " ?: seenLast)", ")"),
    ("a window that took a stored one has no page", LATE, "takes.homeOf(it.id) == takes.homeOf(window.id)", "it.id == window.id"),
    ("whoever went on has a page to go back to", STORE, "        overStoredPage -= of\n", ""),
    ("the tab stands last", STORE, "insertInList(index, false, id, placeForNewTab(index, false, opener))", "insertInList(index, false, id, windows[index].tabIDs.size)"),
]
CLEAR = [
    ("the records stay in a clear", CLEARER, "Kind.LaunchRecords -> elsewhere.clearLaunchRecords()", "Kind.LaunchRecords -> Unit"),
]
SETS = [
    (SECTIONS, {TIMES: ["LaunchIntervalsTests"]}, "core/signposts", "test", None),
    (RECORD, {MEMORY: ["LaunchMemoryTests"]}, "core/storage", "test", None),
    (KEPT, {MEMORY: ["LaunchMemoryTests"]}, "core/storage", "test", None),
    (LEFT, {WRITER: ["LaunchRecordsTests"]}, "app", "testDevFullDebugUnitTest", None),
    (TABS, {OPENED: ["LaunchTabsTests"], ENTERED: ["EnteredTests"], ENGINE: ["EnteredTests"], SCREEN: ["LaunchScreenTests"], REGISTRY: ["WindowRegistryTests"]}, "app", "testDevFullDebugUnitTest", None),
    (JOINED, {LATE: ["LaunchTabsTests"], STORE: ["LaunchTabsTests"]}, "app", "testDevFullDebugUnitTest", "core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/"),
    (CLEAR, {CLEARER: ["BrowsingDataClearerTests"]}, "core/storage", "test", None),
    (WAIT, {EARLY: ["EarlyResultTests"]}, "core/browser-core", "test", None),
    (SHOWN, {SCREEN: ["LaunchScreenTests"]}, "app", "testDevFullDebugUnitTest", None),
]
if __name__ == "__main__":
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("launch-mutants", rules, tests, module=module, task=task, sources=sources) for rules, tests, module, task, sources in chosen], default=1))
