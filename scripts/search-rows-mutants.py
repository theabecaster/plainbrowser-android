#!/usr/bin/env python3
"""Breaks the rules of the rows under the search field one by one, in a copy, and checks that the tests notice each: which tabs and pages are offered, what a row does,
what a pick teaches, which row stands nearest the field, and how one list becomes the next (docs/plan/03, P3-09).

scripts/search-rows-mutants.py [part of a name ...]

Runs in the job queue, half a minute for each rule: ask for "app:", "shell:" or "store:". Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

SEARCH, PAGES, TABS, WINDOWS, ROWS, TURN, HISTORY = "WindowSearch.kt", "LocalPages.kt", "OpenTabRows.kt", "WindowRegistry.kt", "SearchRow.kt", "RowTurn.kt", "HistorySearch.kt"

APP = [
    ("app: a private tab's pick is learned", SEARCH, "typed.takeIf { !isPrivate() }", "typed"),
    ("app: tabs are told before there are pages", SEARCH, "pages ?: return", "pages.orEmpty()"),
    ("app: the pages of the text before stay", SEARCH, "        this.typed = typed\n        pages = null\n", "        this.typed = typed\n"),
    ("app: an emptied field still listens", SEARCH, "        typed = null\n        pages = null\n        matches", "        pages = null\n        matches"),
    ("app: a closed field reads on", SEARCH, "        matches = emptyList()\n        local.stop()\n", "        matches = emptyList()\n"),
    ("app: nothing is read ahead", SEARCH, "try { readAhead(profile) }", "try { }"),
    ("app: the reading ahead outlives the field", SEARCH, "        stop()\n        ahead?.cancel()\n", "        stop()\n"),
    ("app: a reading ahead that fails ends the app", SEARCH, "throw stopped } catch (_: Exception) { }", "throw stopped }"),
    ("app: the stored tabs are not asked again", SEARCH, "        typed?.let(::find)\n", ""),
    ("app: the empty tab stays behind", SEARCH, "store.discard(left)", "Unit"),
    ("app: a page that is there goes with the switch", SEARCH, "places.isEmpty(it) && ", ""),
    ("app: a tab that is gone is opened", SEARCH, "val now = tabs?.stillOffered(tab)", "val now: OpenTabSearch.Candidate? = tab"),
    ("app: the other window stays behind", SEARCH, "if (!places.comeForward(home)) places.windowIsGone()", ""),
    ("app: an older read answers too", PAGES, "        asked?.cancel()\n        asked = scope", "        asked = scope"),
    ("app: a broken database ends the app", PAGES, "throw stopped } catch (_: Exception) { null }", "throw stopped }"),
    ("app: a regular field offers private tabs", TABS, "return of(store.tabs(window), isElsewhere = false) +", "return of(store.tabs(window) + store.tabs(window, isPrivate = true), isElsewhere = false) +"),
    ("app: a private field offers regular tabs", TABS, "if (isPrivate) return of(store.tabs(window, isPrivate = true), isElsewhere = false)", ""),
    ("app: another profile's tabs are offered", TABS, "it.id != window && it.profileID == here.profileID", "it.id != window"),
    ("app: the tab on the screen is offered", TABS, "url == null || tab.id in here.panes", "url == null"),
    ("app: the words are folded once", TABS, "            tellIfOthers()\n            fold()\n", "            tellIfOthers()\n"),
    ("app: the rows do not hear of the folded words", TABS, "            tellIfOthers()\n            fold()\n", "            fold()\n"),
    ("app: a closed field folds on", TABS, "        field?.folding?.cancel()\n", ""),
    ("app: the store before folds on", SEARCH, "        leave?.invoke()\n        tabs?.close()\n", "        leave?.invoke()\n"),
    ("app: a window comes forward under its search", WINDOWS, "        scope.launch { activity.clearScreen() }\n        activity.comeForward()\n", "        activity.comeForward()\n"),
]
SHELL = [
    ("shell: a private tab is completed", ROWS, "if (isPrivate) emptyList() else tabs", "tabs"),
    ("shell: the completion's row stays where it is", ROWS, "if (at <= 0) rows else", "if (true) rows else"),
    ("shell: a completion of another page stands", ROWS, "found.takeIf { isSame }", "found"),
    ("shell: rows move for a completion that is not shown", ROWS, "if (found == null || shown != null) rows else rows(null)", "rows"),
    ("shell: a row that moved keeps its view", TURN, "RowPlace(identity, place).let { here[it] ?: going[it] }", "(shown + leaving).find { row -> at(row).identity == identity }"),
    ("shell: a row on its way out is made anew", TURN, " ?: going[it]", ""),
    ("shell: the list stays scrolled over another first row", TURN, "goesToTop = next.firstOrNull() != shown.firstOrNull()?.let { at(it).identity }", "goesToTop = false"),
    ("shell: each list goes to the top", TURN, "goesToTop = next.firstOrNull() != shown.firstOrNull()?.let { at(it).identity }", "goesToTop = true"),
    ("shell: the first rows fade in", TURN, "fadesIn = shown.isNotEmpty() || leaving.isNotEmpty()", "fadesIn = true"),
]
STORE = [
    ("store: the wrong index is read ahead", HISTORY, "count(substr(block, -1)) FROM historyLead_data", "count(*) FROM historyLead_idx"),
    ("store: no search is made ahead", HISTORY, "    val _ = writer.read { HistorySearch.matches(it, HistoryQuery(HistorySearch.AHEAD_TEXT), FixedChoices.maxPageSuggestions) }\n", ""),
    ("store: the search ahead leaves the large index alone", HISTORY, 'AHEAD_TEXT = "zq"', 'AHEAD_TEXT = "z"'),
    ("store: one block is read ahead", HISTORY, "count(substr(block, -1)) FROM historyLead_data", "count(substr(block, -1)) FROM (SELECT block FROM historyLead_data LIMIT 1)"),
]
SETS = [
    (APP, {SEARCH: ["WindowSearchTests"], PAGES: ["LocalPagesTests"], TABS: ["OpenTabRowsTests"], WINDOWS: ["WindowRegistryTests"]}, "app", "testDevFullDebugUnitTest"),
    (SHELL, {ROWS: ["FoundRowsTests"], TURN: ["RowTurnTests"]}, "ui/shell", "testDebugUnitTest"),
    (STORE, {HISTORY: ["HistorySearchTests"]}, "core/storage", "test"),
]
if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("search-rows-mutants", rules, tests, module=module, task=task, only=sum(tests.values(), [])) for rules, tests, module, task in chosen], default=1))
